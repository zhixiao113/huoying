package dev.huoying.recognition;

import dev.huoying.recognition.BattleEvidence.Health;
import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import static dev.huoying.recognition.BattleEvidence.Health.*;
import static dev.huoying.recognition.NinjaCatalog.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class BorutoMomoshikiRuleTest {
    private final NinjaCatalog catalog = NinjaCatalog.production();
    private final NinjaName name = NinjaName.fromBattleLine("漩涡博人［桃式显现］（玩家）").orElseThrow();

    @Test void borutoProductionEntryHasIndependentState() {
        assertEquals("",catalog.error());
        assertEquals(1,catalog.size());
        assertEquals(MATCHED,catalog.status(name));
        assertEquals(UNCONFIRMED,catalog.status(null));
        for (String other : new String[]{"漩涡博人", "漩涡博人[楔]", "漩涡博人[桃式]", "桃博"}) {
            assertEquals(UNKNOWN,catalog.status(new NinjaName(other)));
        }
        var entry = catalog.find(name).orElseThrow();
        assertTrue(entry.releaseNote().contains(name.key()));
        assertTrue(entry.mechanism().contains("大玉螺旋丸"));
        assertNotSame(catalog.newRule(name),catalog.newRule(name));
    }

    private NinjaRule.Sample frame(long time, Health health, int slots, long firstSeen) {
        var reading = new ChakraObservation(1,time,slots/4.0,1);
        var drop = firstSeen < 0 ? null : new CooldownTimer.Event(1,firstSeen,CooldownTimer.Side.OPPONENT,1);
        return new NinjaRule.Sample(time,reading,drop == null ? ChakraTracker.Decision.UPDATED
                : ChakraTracker.Decision.DECREASED,drop,new BattleEvidence(55,500,health));
    }

    @Test void bothFormsIgnoreUninjuredSpendsAndKeepTheNextOneEligible() {
        for (int slots : new int[]{3,2,1}) {
            var rule = catalog.newRule(name);
            assertNull(rule.observe(frame(120,STABLE,slots,100)));
            assertNull(rule.observe(frame(240,DECREASED,slots,-1)));
            var real = frame(300,STABLE,slots-1,275);
            assertSame(real.singleDrop(),rule.observe(real));
            assertNull(rule.observe(frame(360,STABLE,slots-1,-1)));
        }
    }

    @Test void damageDuringTheNextTransitionDoesNotConfirmTheEarlierSkill() {
        var rule = catalog.newRule(name);
        assertNull(rule.observe(frame(133,STABLE,2,100)));
        assertNull(rule.observe(new NinjaRule.Sample(166,null,ChakraTracker.Decision.RESET,
                null,new BattleEvidence(55,490,DECREASED))));
        var real = frame(199,STABLE,1,166);
        assertSame(real.singleDrop(),rule.observe(real));
    }

    @Test void damageBeforeTheFirstFrameIsBoundedAndUsedOnlyOnce() {
        for (int age : new int[]{250,251}) {
            var rule = catalog.newRule(name);
            assertNull(rule.observe(frame(400-age,DECREASED,3,-1)));
            assertNull(rule.observe(frame(300,STABLE,3,-1)));
            var spend = frame(433,STABLE,2,400);
            assertEquals(age == 250 ? spend.singleDrop() : null,rule.observe(spend));
            assertNull(rule.observe(frame(490,STABLE,1,470)));
        }
    }

    @Test void onlyConsecutiveHitsAllowALateSpendAndAGapCancelsIt() {
        for (int interval : new int[]{575,650,651}) {
            for (int age : new int[]{576,650,651}) {
                var rule = catalog.newRule(name);
                assertNull(rule.observe(frame(1000-interval,DECREASED,2,-1)));
                assertNull(rule.observe(frame(1000,DECREASED,2,-1)));
                var spend = frame(1040+age,STABLE,1,1000+age);
                assertSame(interval <= 650 && age <= 650 ? spend.singleDrop() : null,rule.observe(spend));
            }
        }
        var rule = catalog.newRule(name);
        rule.observe(frame(100,DECREASED,2,-1));
        rule.observe(frame(600,DECREASED,2,-1));
        rule.observe(frame(750,UNREADABLE,2,-1));
        assertNull(rule.observe(frame(1050,STABLE,1,1010)));
    }

    @Test void onlyConfirmedHeavyHitsExtendTheWindowUntilRefillOrGap() {
        for (int age : new int[]{1600, 1601}) {
            for (int action = 0; action < 3; action++) {
                var rule = catalog.newRule(name);
                var hit = new NinjaRule.Sample(100, new ChakraObservation(1,100,0.5,1),
                        ChakraTracker.Decision.UPDATED, null, new BattleEvidence(40,350,DECREASED,true));
                assertNull(rule.observe(hit));
                int slots = action == 1 ? 3 : 2;
                for (int time = 200; time < 100 + age; time += 100) {
                    assertNull(rule.observe(frame(time, action == 2 && time == 500 ? UNREADABLE : STABLE, slots,-1)));
                }
                var spend = frame(133+age,STABLE,slots-1,100+age);
                assertSame(age == 1600 && action == 0 ? spend.singleDrop() : null,rule.observe(spend));
                assertNull(rule.observe(frame(200+age,STABLE,slots-2,170+age)));
            }
        }
    }

    @Test void lateDamagePreservesOriginalTimeButExpiresAfter120ms() {
        for (int delay : new int[]{120,121}) {
            var rule = catalog.newRule(name);
            var spend = frame(133,STABLE,2,100);
            assertNull(rule.observe(spend));
            var confirmed = rule.observe(frame(100+delay,DECREASED,2,-1));
            assertSame(delay == 120 ? spend.singleDrop() : null,confirmed);
        }
    }

    @Test void unreadableBarGapRefillAndMultipleSpendsCancelPendingEvidence() {
        for (int action = 0; action < 4; action++) {
            var rule = catalog.newRule(name);
            assertNull(rule.observe(frame(130,STABLE,2,100)));
            switch (action) {
                case 0 -> assertNull(rule.observe(frame(150,UNREADABLE,2,-1)));
                case 1 -> rule.discardEvidence();
                case 2 -> assertNull(rule.observe(frame(150,STABLE,3,-1)));
                case 3 -> assertNull(rule.observe(new NinjaRule.Sample(150,
                        new ChakraObservation(1,150,0,1),ChakraTracker.Decision.DECREASED,
                        null,new BattleEvidence(50,400,STABLE))));
            }
            assertNull(rule.observe(frame(190,DECREASED,2,-1)));
            assertNull(rule.observe(frame(210,UNREADABLE,1,200)));
            assertNull(rule.observe(frame(260,BASELINE,0,240)));
        }
    }
}
