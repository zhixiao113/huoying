package dev.huoying.capture;

import dev.huoying.capture.CandidateCaptureSession.PlayerSide;
import dev.huoying.capture.LineupNames.Match;
import dev.huoying.recognition.NinjaCatalog;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MatchLineupTest {
    private static LineupNames withNames(String... fullNames) {
        var entries = Arrays.stream(fullNames).map(name -> new NinjaCatalog.Entry(
                name, name, "", List.of(), "test", Map.of(), true, "", "")).toList();
        var catalog = NinjaCatalog.load(entries, Map.of("test", params -> () -> sample -> null));
        assertEquals(fullNames.length, catalog.size(), catalog.error());
        return new LineupNames(catalog);
    }

    @Test void productionUsesOnlyTheConfirmedActiveOpponentAndNeverMovesOnNameScore() {
        var names = new LineupNames(NinjaCatalog.production());
        var cards = six();
        cards[2] = names.match("漩涡博人", "", false);
        cards[1] = names.match("漩涡博人", "桃式显现", true);
        cards[0] = names.match("漩涡博人", "其他版本", true);
        cards[3] = names.match("漩涡博人", "桃式显見", true);
        var lineup = new MatchLineup();
        lineup.loading(0);
        lineup.complete(lineup.request(), cards);
        assertNull(lineup.confirmedEnemy());
        lineup.select(PlayerSide.RIGHT);
        assertNull(lineup.confirmedEnemy());
        assertEquals(0, lineup.position());
        lineup.observe(false, true, 1);
        assertEquals("漩涡博人[桃式显现]", lineup.confirmedEnemy().key());
        assertTrue(lineup.describe(true, true).contains("掉血＋扣豆"));
        assertTrue(lineup.describe(true, true).contains("(100%)"));
        lineup.observe(true, false);
        assertNull(lineup.confirmedEnemy());
        lineup.observe(false, true, 2);
        assertEquals(2, lineup.position());
        assertNull(lineup.confirmedEnemy());
        lineup.select(PlayerSide.LEFT);
        assertEquals(88, cards[3].score());
        assertEquals("漩涡博人[桃式显现]", lineup.confirmedEnemy().key());
        lineup.clear();
        assertNull(lineup.confirmedEnemy());
    }

    @Test void emptyCatalogKeepsAllRawNamesAndPositions() {
        var names = withNames();
        var cards = six();
        cards[2] = names.match("旗木卡卡西", "万花筒写轮眼", true);
        cards[1] = names.match("奇粒比", "忍界大战", true,
                s -> fail("empty catalog should skip glyph checks"), s -> fail("no version to check"));
        cards[0] = names.match("大蛇丸", "百战", true);
        for (int i = 0; i < 3; i++) {
            assertNull(cards[i].confirmed());
            assertEquals(cards[i].raw(), cards[i].label());
            assertEquals(cards[i].raw() + " (0%)", cards[i].detail());
        }
        var lineup = new MatchLineup();
        lineup.loading(0);
        lineup.complete(lineup.request(), cards);
        lineup.select(PlayerSide.RIGHT);
        assertTrue(lineup.describe(false).contains("▶ 1  旗木卡卡西[万花筒写轮眼]"));
        lineup.observe(false, true, 1);
        assertTrue(lineup.describe(true).contains("▶ 2  奇粒比[忍界大战] (0%)"));
        lineup.observe(false, true, 2);
        assertTrue(lineup.describe(false).endsWith("▶ 3  大蛇丸[百战]"));
        assertEquals("未读到", names.match("", "", true).label());
    }

    @Test void onlyCatalogEntriesCanCorrectOcrAndUnmatchedNamesKeepTheirText() {
        var names = withNames("奇拉比[忍界大战]");
        var corrected = names.match("奇粒比", "忍界大战", true, "奇拉比"::equals, s -> false);
        assertEquals("奇拉比[忍界大战]", corrected.label());
        assertEquals("奇粒比[忍界大战] → 奇拉比[忍界大战] (86%) · 字形复核", corrected.detail());
        assertEquals("大蛇丸[百战] (0%)", names.match("大蛇丸", "百战", true).detail());
        assertEquals("甲·乙[第2代]", names.match("甲·乙", "第2代", true).label());
    }

    @Test void matchesOnlyInsideTheExactBaseName() {
        var names = withNames("千手柱间[秽土转生]", "宇智波佐助[万花筒写轮眼]", "佩恩·天道[超]");
        var m = names.match("千手柱间", "移土转生", true);
        assertEquals("千手柱间[秽土转生]", m.confirmed());
        assertEquals(88, m.score());
        assertEquals("千手柱间[移土转生]", m.raw());
        assertEquals("宇智波佐助[万花筒写轮眼]", names.match("宇智波佐助", "万花简写轮眼", true).confirmed());
        assertEquals("佩恩·天道[超]", names.match("佩恩天道", "超", true).confirmed());
        assertNull(names.match("千手柱问", "秽土转生", true).confirmed());
        assertNull(names.match("佩恩·天道", "画", true).confirmed());
        assertNull(names.match("千手柱间", "移士转生", true).confirmed());
        assertNull(names.match("千手柱间", "土转生", true).confirmed());
    }

    @Test void unreadableYellowDoesNotBecomeOrdinaryAndConflictsStayUnknown() {
        var names = withNames("波风水门");
        assertNull(names.match("波风水门", "", true).confirmed());
        assertNull(names.match("波风水门", "新版本", true).confirmed());
        assertEquals("波风水门", names.match("波风水门", "", false).confirmed());
        var rivals = withNames("甲[春夏秋冬]", "甲[春夏秋雨]");
        assertNull(rivals.match("甲","春夏秋风",true).confirmed());
        assertEquals("甲[春夏秋雨]",rivals.match("甲","春夏秋雨",true).confirmed());
    }

    @Test void aWrongBaseNeedsIndependentGlyphEvidenceAndFullVersion() {
        var names = withNames("神秘面具男", "千手柱间[秽土转生]", "千手扉间", "奇拉比[忍界大战]");
        assertNull(names.match("神秋面具男", "", false).confirmed());
        var m = names.match("神秋面具男", "", false, "神秘面具男"::equals, s -> false);
        assertEquals("神秘面具男", m.confirmed());
        assertTrue(m.visuallyChecked());
        assertEquals(80, m.score());
        assertNull(names.match("千手扉间","秽土转生",true,s -> true,s -> true).confirmed());
        assertNull(names.match("千手桂间","土转生",true,s -> true,s -> true).confirmed());
        assertNull(names.match("宇智波","秽土转生",true,s -> true,s -> true).confirmed());
        assertNull(names.match("神秋而具男","",false,s -> true,s -> true).confirmed());
        assertEquals("奇拉比[忍界大战]", names.match("奇拉粒比","忍界大战",true,
                "奇拉比"::equals,s -> false).confirmed());
    }

    @Test void shortVersionsRequireVisualConfirmationAndTiesStayUnconfirmed() {
        var names = withNames("佩恩[天道]");
        assertNull(names.match("佩恩","夭道",true).confirmed());
        assertEquals("佩恩[天道]",names.match("佩恩","夭道",true,s -> false,"天道"::equals).confirmed());
        assertNull(names.match("佩恩","天",true,s -> true,s -> true).confirmed());
        var rivals = withNames("千手柱间[秽土转生]", "千手扉间[秽土转生]");
        assertNull(rivals.match("千手桂间","秽土转生",true,s -> true,s -> true).confirmed());
    }

    static Match[] six() {
        return List.of("左三","左二","左一","右一","右二","右三").stream()
                .map(s -> new Match(s,s,100)).toArray(Match[]::new);
    }

    @Test void solveSideBeforeOrAfterAsyncReadAndReverseLeft() {
        var match = new MatchLineup();
        assertTrue(match.loading(80));
        long id = match.request();
        assertFalse(match.loading(280));
        assertEquals(-1, match.request());
        match.complete(id,six());
        assertFalse(match.describe(false).contains("左三"));
        match.select(PlayerSide.RIGHT);
        assertTrue(match.describe(false).endsWith("▶ 1  左一\n    2  左二\n    3  左三"));
        match.select(PlayerSide.LEFT);
        assertTrue(match.describe(true).contains("▶ 1  右一 → 右一 (100%)"));
    }

    @Test void onlyEnemyDefeatThenStableReturnAdvancesOnce() {
        var match = new MatchLineup();
        match.loading(10);
        long id = match.request();
        match.select(PlayerSide.LEFT);
        match.observe(false, true);
        match.observe(false, false);
        match.select(PlayerSide.LEFT);
        match.observe(false,true);
        match.complete(id,six());
        assertTrue(match.describe(false).contains("▶ 1  右一"));
        for (int i=0; i<3; i++) {
            match.observe(true,false);
            match.observe(true,false);
            match.select(PlayerSide.LEFT);
            match.observe(false,false);
            assertTrue(match.describe(false).contains(i == 2 ? "等结算" : "等换人"));
            match.observe(false,true);
            match.observe(false,true);
            if (i<2) assertTrue(match.describe(false).contains("▶ "+(i+2)));
        }
        assertFalse(match.describe(false).contains("▶"));
    }

    @Test void delayedResultsCannotLeakIntoTheNextGame() {
        var match = new MatchLineup();
        match.loading(100);
        long first = match.request();
        match.select(PlayerSide.RIGHT);
        assertTrue(match.loading(4000));
        long second = match.request();
        match.select(PlayerSide.LEFT);
        match.complete(first,six());
        assertFalse(match.describe(true).contains("右一"));
        match.complete(second,null);
        assertTrue(match.describe(true).contains("失败"));
        match.clear();
        match.complete(second,six());
        assertFalse(match.describe(true).contains("右一"));
    }

    @Test void twoBenchMarksRecoverMissedDefeatEvenWithZeroNameScore() {
        var match = new MatchLineup();
        match.loading(0);
        long id = match.request();
        match.select(PlayerSide.RIGHT);
        match.observe(true, false);
        match.observe(false, true, 1);
        var cards = six();
        cards[1] = new Match("奇粒比[忍界大战]", "奇拉比[忍界大战]", 86, true);
        cards[0] = new Match("大蛇丸[百战]", null, 0);
        match.complete(id, cards);
        assertTrue(match.describe(true).contains("▶ 2  奇粒比[忍界大战] → 奇拉比[忍界大战] (86%)"));
        match.observe(false, false);
        match.select(PlayerSide.RIGHT);
        match.observe(false, true, 2);
        match.observe(false, true, 2);
        match.observe(false, true, 1);
        match.observe(false, true, 0);
        assertTrue(match.describe(true).contains("▶ 3  大蛇丸[百战] (0%)"));
        match.select(PlayerSide.LEFT);
        assertTrue(match.describe(false).contains("▶ 1  右一"));
    }

    @Test void benchCorrectionWorksBeforeOcrAndDoesNotDoubleCountTheActiveCross() {
        var match = new MatchLineup();
        match.loading(0);
        long id = match.request();
        match.select(PlayerSide.LEFT);
        match.observe(true, false);
        match.observe(false, false, 1);
        match.observe(false, true, 1);
        match.complete(id, six());
        assertTrue(match.describe(false).contains("▶ 2  右二"));
        match.observe(false, false);
        match.observe(false, true, 1);
        assertTrue(match.describe(false).contains("▶ 2  右二"));
        match.clear();
        match.loading(4000);
        match.complete(match.request(), six());
        match.select(PlayerSide.LEFT);
        match.observe(false, true, 2);
        assertTrue(match.describe(false).contains("▶ 3  右三"));
    }

    @Test void onlyRepeatedMarksOnTheSelectedSideCountDuringBattle() {
        int width = 2670, height = 1200, row = width * 4 + 16;
        var image = ByteBuffer.allocate(11 + row * height).position(11);
        for (boolean enemyLeft : new boolean[]{true, false}) {
            var portraits = new OpponentPortrait(width, height, enemyLeft);
            int x1 = enemyLeft ? 950 : 1735;
            int x2 = enemyLeft ? 820 : 1865;
            drawMark(image, row, x1, 0xd85422ff);
            drawMark(image, row, x2, 0xd85422ff);
            var other = new OpponentPortrait(width, height, !enemyLeft);
            assertEquals(0, other.benchDefeats(image, row, 4, 0, true));
            assertEquals(0, other.benchDefeats(image, row, 4, 100, true));
            assertFalse(portraits.crossed(image, row, 4));
            assertEquals(0, portraits.benchDefeats(image, row, 4, 0, true));
            assertEquals(0, portraits.benchDefeats(image, row, 4, 100, false));
            assertEquals(0, portraits.benchDefeats(image, row, 4, 200, true));
            assertEquals(0, portraits.benchDefeats(image, row, 4, 600, true));
            assertEquals(2, portraits.benchDefeats(image, row, 4, 700, true));
            drawMark(image, row, x2, 0);
            assertEquals(0, portraits.benchDefeats(image, row, 4, 800, true));
            assertEquals(1, portraits.benchDefeats(image, row, 4, 900, true));
            drawMark(image, row, x1, 0);
        }
    }

    private static void drawMark(ByteBuffer image, int row, int x, int color) {
        for (int y = -30; y <= 24; y++) {
            int dx = y < 0 ? y * 5 / 4 : y;
            for (int i = -7; i <= 7; i++) {
                int center = image.position() + (148 + y) * row + (x + i) * 4;
                image.putInt(center + 4 * dx, color);
                image.putInt(center - 4 * dx, color);
            }
        }
    }
}
