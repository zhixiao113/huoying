"""Optional end-to-end check against an already running local v1 backend and UI."""

import asyncio
import os
import re

from playwright.async_api import async_playwright, expect


async def run():
    async with async_playwright() as playwright:
        browser = await playwright.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "msedge"))
        page = await browser.new_page(viewport={"width": 1280, "height": 900})
        page.set_default_timeout(5000)
        failures = []
        page.on("pageerror", lambda error: failures.append(str(error)))
        await page.goto("http://127.0.0.1:4173/")
        elem = page.locator
        start = elem("#startTimer")
        clear = elem("#clearTimer")
        await expect(start).to_be_disabled()
        await elem("#createSessionButton").click()
        await expect(start).to_be_enabled()
        await expect(elem("#createSessionButton")).to_be_disabled()
        await expect(elem("#chakraPercent")).to_have_text("—")

        for count, percent in [(4, "100%"), (3, "75%"), (0, "0%"), ("", "0%")]:
            await expect(elem("#substitutionConfidence")).to_be_hidden()
            await elem(f'[data-count="{count}"]').click()
            await expect(elem("#substitutionConfidence")).to_have_value("0")
            async with page.expect_request("**/observations") as sent:
                await elem("#observationButton").click()
            body = (await sent.value).post_data_json
            assert body["substitutionConfidence"] == 0
            if count == "":
                assert body["chakra"] is None
            else:
                assert body["chakra"]["fillRatio"] == count / 4
            await expect(elem("#chakraPercent")).to_have_text(percent)
            if count == 3:
                await expect(start).to_be_disabled()
                await expect(clear).to_be_enabled()
                assert float(await elem("#timerValue").inner_text()) > 0
                await clear.click()
            await expect(start).to_be_enabled()
        await expect(elem("#timerValue")).to_have_text("00.0")

        # Delay a real pre-correction GET until the POST response has rendered.
        captured, release, delivered = asyncio.Event(), asyncio.Event(), asyncio.Event()

        async def delay_snapshot(route):
            response = await route.fetch()
            captured.set()
            await release.wait()
            await route.fulfill(response=response)
            delivered.set()

        await page.route(re.compile(r"/sessions/[^/]+$"), delay_snapshot, times=1)
        await elem("#refreshButton").click()
        await asyncio.wait_for(captured.wait(), 5)
        async with page.expect_request("**/correction") as sent:
            await start.click()
        duration = int(await elem("#correctionMs").get_attribute("max"))
        assert (await sent.value).post_data_json == {"remainingMs": duration}
        await expect(clear).to_be_enabled()
        release.set()
        await asyncio.wait_for(delivered.wait(), 5)
        await page.wait_for_timeout(200)
        await expect(start).to_be_disabled()
        assert float(await elem("#timerValue").inner_text()) > 0
        await clear.click()
        await expect(elem("#timerValue")).to_have_text("00.0")

        for width in (1280, 390, 320):
            await page.set_viewport_size({"width": width, "height": 850})
            assert await page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
        await elem("#opponentInput").fill("Test")
        await elem('[data-count="2"]').click()
        await elem("#nextRoundButton").click()
        await expect(elem("#roundLabel")).to_have_text("第 2 回合")
        await expect(elem("#opponentInput")).to_have_value("")
        await expect(elem("#chakraFill")).to_have_value("")
        await expect(elem('[data-count=""]')).to_have_attribute("aria-pressed", "true")
        await expect(elem("#chakraPercent")).to_have_text("—")
        # Lose the first final snapshot after DELETE and verify read-only recovery.
        async def lose_final_snapshot(route):
            if route.request.method == "GET":
                await route.abort()
            else:
                await route.continue_()

        endpoint = re.compile(r"/sessions/[^/]+$")
        await page.route(endpoint, lose_final_snapshot)
        await elem("#closeSessionButton").click()
        await expect(elem("#errorPanel")).to_be_visible()
        await expect(start).to_be_disabled()
        await expect(elem("#nextRoundButton")).to_be_disabled()
        await page.unroute(endpoint, lose_final_snapshot)
        await elem("#refreshButton").click()
        await expect(elem("#sessionState")).to_contain_text("CLOSED")
        await expect(start).to_be_disabled()
        await expect(clear).to_be_disabled()
        await expect(elem("#createSessionButton")).to_be_enabled()
        await expect(elem("#errorPanel")).to_be_hidden()
        assert not failures, failures
        await browser.close()
        print("UI smoke: ok")


if __name__ == "__main__":
    asyncio.run(run())
