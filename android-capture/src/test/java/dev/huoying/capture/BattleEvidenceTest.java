package dev.huoying.capture;

import dev.huoying.recognition.BattleEvidence.Health;
import dev.huoying.recognition.NinjaName;
import dev.huoying.recognition.NinjaCatalog;
import java.util.List;
import java.util.Map;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BattleEvidenceTest {
    private static final NinjaName TEST_FIGHTER = new NinjaName("带土·卡卡西");

    private CandidateCaptureSession healthSession(int width, int height) {
        var entry = new NinjaCatalog.Entry("test", TEST_FIGHTER.key(), "", List.of(),
                "health", Map.of(), true, "", "");
        var catalog = NinjaCatalog.load(List.of(entry), Map.of("health", p -> () -> s -> s.singleDrop()));
        return new CandidateCaptureSession(width, height, () -> 1000,
                CandidateCaptureSession.PlayerSide.LEFT, catalog);
    }

    @Test void borutoSkillThenOnePixelHitAndSubstitutionUseTheSecondSpendTime() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var session = new CandidateCaptureSession(w,h,()->600,
                CandidateCaptureSession.PlayerSide.LEFT);
        var name = new FighterLabel(true,294,40).consensus(
                new String[]{"漩涡博人【桃式显现】","漩涡博人[桃式显现]",null});
        assertNotNull(name);
        draw(view,true,660);
        draw(view,false,660);
        long now = 100;
        for (int n : new int[]{3,3,2,2,2,2,2,2}) {
            diamonds(view,n);
            now += 33;
            var sample = session.submit(plane,w*4,4,now,now == 133 ? name : null);
            assertEquals(0,sample.starts());
        }
        assertEquals(NinjaCatalog.Status.MATCHED,session.ninjaStatus());
        draw(view,false,659);
        diamonds(view,1);
        var first = session.submit(plane,w*4,4,now+33);
        assertEquals(0,first.starts());
        var confirm = session.submit(plane,w*4,4,now+66);
        assertEquals(2,confirm.singleDrops());
        assertEquals(1,confirm.confirmedSlots());
        assertEquals(1,confirm.healthDrops());
        assertEquals(1,confirm.starts());
        assertEquals(now+33+15_000,confirm.deadlineMs());
    }

    @Test void ordinaryDropIgnoresEvenAMisplacedOrMissingHealthBar() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        for (boolean visible : new boolean[]{true,false}) {
            var session = new CandidateCaptureSession(w,h,()->1000);
            long now = 100;
            for (int count : new int[]{3,3,2,2}) {
                if (visible) draw(view,false,660,118);
                battleDiamonds(view,count,138);
                var sample = session.submit(plane,w*4,4,now+=33,TEST_FIGHTER);
                assertEquals(Health.UNREADABLE, sample.battle().health());
                assertEquals(count, sample.lastSlots());
                assertEquals(now == 232 ? 1 : 0,sample.starts());
            }
            Arrays.fill(plane.array(), (byte)0x75);
        }
    }

    @Test void fullLabelRequiresBothPartsCorrectGeometryAndUniqueMatch() {
        var label = new FighterLabel(true,278,38);
        var name = new NinjaName("漩涡博人[桃式显现]");
        var catalog = NinjaCatalog.production().names();
        assertEquals(name,label.matchFullLabel(catalog,
                (base, version) -> base.equals("漩涡博人") && version.equals("桃式显现")));
        assertNull(label.matchFullLabel(catalog,(base, version) -> version.equals("其他版本")));
        assertNull(label.matchFullLabel(java.util.Set.of(name,new NinjaName("漩涡鸣人[桃式显现]")),
                (base, version) -> true));
        assertNull(new FighterLabel(false,278,38).matchFullLabel(catalog,(a,b) -> true));
        assertNull(new FighterLabel(true,316,38).matchFullLabel(catalog,(a,b) -> true));
        assertNull(new FighterLabel(true,139,19).matchFullLabel(catalog,(a,b) -> true));
    }

    @Test void obstructedNameNeedsTwoCompleteVersionsCorrectWidthAndIndependentGlyphs() {
        var label = new FighterLabel(true,322,44);
        var names = NinjaCatalog.production().names();
        var rows = new String[]{"漩涡人[桃式显现]", "漩涡人[桃式显现", null};
        var name = new NinjaName("漩涡博人[桃式显现]");
        assertNull(label.consensus(rows));
        assertEquals(name,label.obstructed(rows,names,"漩涡博人"::equals));
        assertNull(label.obstructed(rows,names,ignored -> false));
        assertNull(new FighterLabel(false,322,44).obstructed(rows,names,ignored -> true));
        assertNull(new FighterLabel(true,280,44).obstructed(rows,names,ignored -> true));
        assertNull(label.obstructed(rows,java.util.Set.of(name,new NinjaName("漩涡鸣人[桃式显现]")),
                ignored -> true));
        for (String line : new String[]{null, "桃式显现", "漩涡人[桃式]", "漩涡人[楔]",
                "漩涡博[桃式显现]", "漩涡鸣人[桃式显现]", "漩涡人[桃式显现](甲)"}) {
            assertNull(label.obstructed(new String[]{rows[0],line,null},names,ignored -> true));
        }
    }

    @Test void nicknameCurveSurvivesGlareButSquareBracketsCannotReplaceIt() {
        int w = 420, h = 44;
        int[] ink = new int[w*h];
        Arrays.fill(ink, 255);
        for (int y = 5; y < 39; y++) {
            int row = y*w;
            Arrays.fill(ink,row+24,row+168,0);
            Arrays.fill(ink,row+185,row+330,0);
            Arrays.fill(ink,row+360,row+397,0);
            boolean cap = y < 9 || y >= 35;
            Arrays.fill(ink,row+173,row+(cap ? 181 : 177),0);
            Arrays.fill(ink,row+(cap ? 333 : 337),row+341,0);
        }
        var expected = new FighterLabel.Span(24, new FighterLabel(true,322,h));
        assertNull(FighterLabel.locate(ink,w,h,false));
        for (int y = 5; y < 39; y++) {
            int left = y*w+346;
            boolean tip = y < 10 || y >= 34;
            Arrays.fill(ink,left+(tip ? 1 : 0),left+(tip ? 6 : 3),0);
        }
        assertEquals(expected,FighterLabel.locate(ink,w,h,false));
        for (int y = 0; y < 5; y++) Arrays.fill(ink,y*w+327,y*w+341,0);
        for (boolean left : new boolean[]{true,false}) {
            assertEquals(expected,FighterLabel.locate(ink,w,h,left));
        }
        for (int y = 0; y < h; y++) Arrays.fill(ink,y*w+333,y*w+341,255);
        assertNull(FighterLabel.locate(ink,w,h,false));
    }

    @Test void fullNameMustAgreeWithBoundaryAndTwoOcrViews() {
        var version = new FighterLabel(true, 192, 40);
        assertEquals(new NinjaName("大蛇丸[百战]"), version.consensus(
                new String[]{"大蛇丸［百战］", "大蛇丸[百战]", "大蛇丸"}));
        for (String bad : new String[]{"大蛇丸", "大蛇丸[百", "大蛇丸[百战", "大蛇丸[百]",
                "大蛇丸[百战](甲)", "大蛇丸百战", "大蛇丸\n[百战]"}) {
            assertNull(version.consensus(new String[]{bad, bad, bad}), bad);
        }
        assertNull(version.consensus(new String[]{"大蛇丸[百战]", "大蛇丸[百戈]", null}));
        var pair = new FighterLabel(false, 204, 40);
        assertEquals(new NinjaName("带土·卡卡西"), pair.consensus(
                new String[]{null, "带土·卡卡西", "带土·卡卡西"}));
        assertNull(pair.consensus(new String[]{"带土卡卡西","带土卡卡西",null}));
        assertNull(pair.consensus(new String[]{"大蛇丸[百战]", "大蛇丸[百战]", null}));
        assertEquals(new NinjaName("大蛇丸"), new FighterLabel(false, 102, 40)
                .consensus(new String[]{"大蛇丸","大蛇丸",null}));
    }

    @Test void letterboxedHudUsesOneOriginForNameHealthAndChakra() {
        int w = 2670, h = 1200, row = (w+96)*4;
        var plane = ByteBuffer.allocate((h+80)*row+11).position(11);
        for (int y = 40; y < h+40; y++) {
            Arrays.fill(plane.array(), 11+y*row+192, 11+y*row+192+4*w, (byte)0x75);
        }
        var view = BattleViewport.locate(plane,w+96,h+80,row,4);
        draw(view,true,500);
        draw(view,false,500);
        var session = healthSession(w+96,h+80);
        long now = 100;
        var name = TEST_FIGHTER;
        var first = session.submit(plane,row,4,now);
        assertNotNull(first.nameBand());
        assertEquals(Health.UNREADABLE,first.battle().health());
        assertEquals(40+101-59,first.nameBand().top());
        assertEquals(Health.BASELINE,session.submit(plane,row,4,now+=33,name).battle().health());
        for (int count : new int[]{3,3,2,2}) {
            diamonds(view,count);
            var sample = session.submit(plane,row,4,now+=33,name);
            assertEquals(48+2173,sample.firstSlotX());
            assertEquals(count,sample.lastSlots());
            assertEquals(Health.STABLE,sample.battle().health());
            assertNull(sample.nameBand());
        }
        var obscured = ByteBuffer.allocate(plane.capacity()).position(11);
        var hidden = session.submit(obscured,row,4,now+=33);
        assertEquals(name,hidden.fighter());
        assertEquals(Health.UNREADABLE,hidden.battle().health());
        assertEquals(0,hidden.reminderDeadline());
        draw(view,false,440);
        var restored = session.submit(plane,row,4,now+33);
        assertEquals(Health.BASELINE,restored.battle().health());
        assertEquals(name,restored.fighter());
        assertEquals(1,restored.starts());
        assertTrue(restored.reminderDeadline()>0);
        assertEquals(11,plane.position());
    }

    @Test void movingTheVisibleAreaCannotTurnDifferentSlotCountsIntoADrop() {
        int width = 2670, height = 1200, row = (width + 96) * 4;
        var plane = ByteBuffer.allocate(height * row);
        var session = new CandidateCaptureSession(width + 96, height, () -> 600);
        for (int offset : new int[]{0, 96}) {
            Arrays.fill(plane.array(), (byte)0);
            for (int y = 0; y < height; y++) {
                int base = y * row + 4 * offset;
                Arrays.fill(plane.array(), base, base + width * 4, (byte)0x75);
            }
            var view = BattleViewport.locate(plane, width + 96, height, row, 4);
            assertEquals(offset, view.left());
            draw(view, true, 500);
            draw(view, false, 500);
            diamonds(view, offset == 0 ? 3 : 2);
            if (offset == 0) {
                session.submit(plane, row, 4, 100);
                assertEquals(3, session.submit(plane, row, 4, 133).confirmedSlots());
            } else {
                for (int now = 166; now <= 500; now += 33) {
                    assertEquals(0, session.submit(plane, row, 4, now).starts());
                }
                assertEquals(2, session.submit(plane, row, 4, 533).confirmedSlots());
                diamonds(view, 1);
                session.submit(plane, row, 4, 566);
                assertEquals(1, session.submit(plane, row, 4, 599).starts());
            }
        }
    }

    private void diamonds(BattleViewport view, int count) {
        for (int i = 0; i < 4; i++) {
            int cx = 2173+34*i;
            for (int y = 130; y < 142; y++) for (int x = cx-5; x < cx+5; x++) {
                pixel(view,true,x,y,i < 4-count ? 0x1e305dff : 0x9bdbeeff);
            }
        }
    }

    @Test void nativeColumnDamageRequiresTwoFramesAndDoesNotCrossOcclusion() {
        for (int[] size : new int[][]{{2670,1200}, {1920,1080}, {1280,720}}) {
            int w = size[0], h = size[1], row = (w+48)*4+12;
            var plane = ByteBuffer.allocate((h+24)*row+11).position(11);
            for (int y = 12; y < h+12; y++) {
                Arrays.fill(plane.array(), 11+y*row+96, 11+y*row+96+4*w, (byte)0x75);
            }
            var view = BattleViewport.locate(plane,w+48,h+24,row,4);
            assertNotNull(view);
            assertEquals(w, view.width());
            assertEquals(h, view.height());
            assertEquals(24, view.left());
            assertEquals(12, view.top());
            for (boolean left : new boolean[]{true,false}) {
                HealthBar bar = new HealthBar(left);
                int edge = w/5;
                draw(view,left,edge);
                var initial = bar.read(view,15,100);
                assertEquals(Health.BASELINE, initial.health());
                assertEquals(Health.STABLE, bar.read(view,15,133).health());
                draw(view,left,edge-1);
                assertNotEquals(Health.DECREASED, bar.read(view,15,166).health());
                draw(view,left,edge);
                assertEquals(Health.STABLE, bar.read(view,15,199).health());
                draw(view,left,edge-1);
                bar.read(view,15,232);
                var changed = bar.read(view,15,265);
                assertEquals(Health.DECREASED, changed.health());
                assertEquals(2*view.scale(3)+1, initial.filledPixels()-changed.filledPixels());
                assertEquals(Health.STABLE, bar.read(view,15,298).health());
                for (int x = w*16/100; x < edge; x++) {
                    for (int y = view.scale(96); y <= view.scale(106); y++) {
                        pixel(view,left,x,y,0x101010ff);
                    }
                }
                assertEquals(Health.UNREADABLE, bar.read(view,15,331).health());
                draw(view,left,edge-20);
                assertEquals(Health.BASELINE, bar.read(view,15,364).health());
                assertEquals(Health.STABLE, bar.read(view,15,397).health());
                draw(view,left,edge-25);
                assertEquals(Health.BASELINE, bar.read(view,14,700).health());
                assertEquals(Health.STABLE, bar.read(view,14,733).health());
            }
            assertEquals(11, plane.position());
        }
    }

    @Test void chakraFlamesDoNotMoveTheHealthOriginOrHideTheEdgeOnEitherSide() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        for (boolean left : new boolean[]{true,false}) {
            for (int edge : new int[]{389,463,663}) {
                var bar = new HealthBar(left);
                int initial = -1;
                for (int i = 0; i < 6; i++) {
                    draw(view,left,edge - (i >= 4 ? 1 : 0));
                    if (i % 2 == 0) {
                        for (int y = 92; y <= 110; y++) {
                            for (int x = 376; x < 387; x++) pixel(view,left,x,y,0x4753aaff);
                        }
                    }
                    var b = bar.read(view,33,100+i*33);
                    if (i == 0) initial = b.filledPixels();
                    assertEquals(initial - (i >= 4 ? 7 : 0),b.filledPixels());
                    if (i == 5) assertEquals(Health.DECREASED,b.health());
                    else assertNotEquals(Health.DECREASED,b.health());
                }
                draw(view,left,edge);
                stripe(view,left,376,6,0x4753aaff);
                assertEquals(Health.UNREADABLE,bar.read(view,33,350).health());
            }
        }
    }

    @Test void duelFlashNeedsTrackedRowAndTwoDistinctDarkCenters() {
        int w = 2133, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(),(byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var reader = new AdaptiveChakraReader(w,h,true);
        for (int i = 0; i < 4; i++) {
            for (int y = 133; y < 145; y++) {
                for (int x = 331-i*34; x < 341-i*34; x++) {
                    pixel(view,true,x,y,i == 0 ? 0x1e315bff : 0xb1e6f6ff);
                }
            }
        }
        assertEquals(0.75,reader.read(plane,w*4,4,100).fillRatio());
        for (int y = 130; y < 156; y++) {
            for (int x = 221; x < 346; x++) pixel(view,true,x,y,0xffffffff);
        }
        assertNull(reader.read(plane,w*4,4,166));
        for (int y = 133; y < 145; y++) {
            for (int x = 297; x < 341; x++) {
                pixel(view,true,x,y,x < 307 ? 0x35537dff : x >= 331 ? 0x1b3157ff : 0x53a2a4ff);
            }
        }
        assertEquals(0.5,reader.read(plane,w*4,4,233).fillRatio());
        assertNull(new AdaptiveChakraReader(w,h,true).read(plane,w*4,4,233));
    }

    @Test void flareRequiresAConfirmedReplayAndTwoDistinctEmptyDiamonds() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var reader = new AdaptiveChakraReader(w,h,true);
        for (int i = 0; i < 4; i++) {
            for (int x = 415-i*34; x < 425-i*34; x++) {
                for (int y = 97; y < 109; y++) pixel(view,true,x,y,i == 0 ? 0x19315dff : 0x9be5ffff);
            }
        }
        for (int i = 0; i < 3; i++) reader.read(plane,w*4,4,100+i*40);
        assertEquals(420,reader.firstSlotX());
        for (int y = 95; y < 122; y++) {
            for (int x = 300; x < 430; x++) pixel(view,true,x,y,0xffffffff);
        }
        assertNull(reader.read(plane,w*4,4,220));
        for (int y = 104; y < 116; y++) {
            for (int x = 381; x < 425; x++) {
                pixel(view,true,x,y,x < 391 || x >= 415 ? 0x1d4168ff : 0x5094a0ff);
            }
        }
        assertEquals(0.5,reader.read(plane,w*4,4,260).fillRatio());
    }

    @Test void onlyHitConfirmedPairsWithinOneShortFrameCanOverlapExpiry() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var name = new NinjaName("漩涡博人[桃式显现]");
        for (int interval : new int[]{20,41,50,51}) {
            var clock = new java.util.concurrent.atomic.AtomicLong();
            var session = new CandidateCaptureSession(w,h,clock::get);
            for (int t : new int[]{800,840,900,940,15750,15790,15873,15873+interval}) {
                clock.set(t);
                int slots = t < 900 ? 3 : t < 15873 ? 2 : 1;
                draw(view,false,500+slots*4);
                diamonds(view,slots);
                var sample = session.submit(plane,w*4,4,t,name);
                if (t == 15873+interval) {
                    boolean overlap = interval >= 27 && interval <= 50;
                    assertEquals(overlap ? 2 : 1,sample.starts());
                    assertEquals(overlap ? 30900 : 15900,sample.deadlineMs());
                }
            }
        }
    }

    @Test void thinWhiteEdgeIsVisibleAtHighHealthOnEitherSide() {
        for (int[] size : new int[][]{{2670,1200}, {1920,1080}, {1280,720}, {1184,530}}) {
            int w = size[0], h = size[1];
            var plane = ByteBuffer.allocate(w*h*4);
            Arrays.fill(plane.array(), (byte)0x75);
            var view = BattleViewport.locate(plane,w,h,w*4,4);
            for (boolean left : new boolean[]{true,false}) {
                var bar = new HealthBar(left);
                int edge = w*26/100;
                draw(view,left,edge+1);
                bar.read(view,35,100);
                assertEquals(Health.STABLE,bar.read(view,35,133).health());
                draw(view,left,edge);
                stripe(view,left,edge,1,0xf2e1ecff);
                stripe(view,left,edge+1,1,0x9c949dff);
                assertNotEquals(Health.DECREASED,bar.read(view,35,166).health());
                assertTrue(bar.whiteTrail());
                draw(view,left,edge);
                assertEquals(Health.DECREASED,bar.read(view,35,199).health());
                assertFalse(bar.whiteTrail());
                assertEquals(Health.STABLE,bar.read(view,35,232).health());
            }
        }
    }

    @Test void partiallyDepletedDuelBarIgnoresOnePixelReboundsButStillDetectsLightHits() {
        int w = 2133, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var bar = new HealthBar(true);
        long now = 100;
        for (int edge : new int[]{499,500,499,500,499,498}) {
            draw(view,true,edge);
            assertNotEquals(Health.DECREASED,bar.read(view,36,now+=33).health());
            assertEquals(edge == 498 ? Health.DECREASED : Health.STABLE,bar.read(view,36,now+=33).health());
        }
    }

    @Test void duelHeavyHitNeedsTwoShorterFramesAndAWhiteTrail() {
        int w = 2133, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        for (boolean left : new boolean[]{true,false}) {
            for (int width : new int[]{0, 13, 14, 18, 35}) {
                var bar = new HealthBar(left);
                draw(view,left,500);
                bar.read(view,36,100);
                assertEquals(Health.STABLE,bar.read(view,36,133).health());
                int edge = 500 - (width == 0 ? 18 : width);
                draw(view,left,edge);
                stripe(view,left,edge,width,0xf5f2efff);
                assertFalse(bar.read(view,36,166).heavyHit());
                var hit = bar.read(view,36,199);
                assertEquals(width > 32 ? Health.UNREADABLE : Health.DECREASED,hit.health());
                assertEquals(width == 14 || width == 18,hit.heavyHit());
                assertFalse(bar.read(view,36,232).heavyHit());
            }
        }
    }

    @Test void duelSlopingTipRejectsOnePixelFlickerButConfirmsTwoPixelDamage() {
        int w = 2133, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var bar = new HealthBar(true);
        int limit = w*29/100 - 12;
        draw(view,true,limit);
        stripe(view,true,w*28/100,limit-w*28/100,0xec5f31ff);
        long now = 100;
        for (int loss : new int[]{0,1,0,2}) {
            for (int x = limit; x < limit+6; x++) {
                for (int y = 94; y <= 95; y++) {
                    pixel(view,true,x,y,x < limit+6-loss ? 0xa64435ff : 0x5b2611ff);
                }
            }
            assertNotEquals(Health.DECREASED,bar.read(view,55,now+=33).health());
            var sample = bar.read(view,55,now+=33);
            assertEquals(loss == 2 ? Health.DECREASED : Health.STABLE,sample.health());
            assertFalse(sample.heavyHit());
        }
    }

    @Test void isolatedFlashAndBroadGlareAreNotHits() {
        int w = 2670, h = 1200, edge = 660;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var bar = new HealthBar(false);
        draw(view,false,edge);
        bar.read(view,35,100);
        bar.read(view,35,133);
        stripe(view,false,edge+10,2,0xffffffff);
        assertEquals(Health.STABLE,bar.read(view,35,166).health());
        assertFalse(bar.whiteTrail());
        stripe(view,false,edge-10,1,0xffffffff);
        assertEquals(Health.UNREADABLE,bar.read(view,35,199).health());
        assertFalse(bar.whiteTrail());
        stripe(view,false,edge-10,28,0xffffffff);
        assertEquals(Health.UNREADABLE,bar.read(view,35,232).health());
        assertFalse(bar.whiteTrail());
        draw(view,false,edge);
        stripe(view,false,edge,1,0xf2e1ecff);
        assertEquals(Health.BASELINE,bar.read(view,35,265).health());
        assertTrue(bar.whiteTrail());
        assertEquals(Health.STABLE,bar.read(view,35,298).health());
    }

    private void stripe(BattleViewport view, boolean left, int start, int width, int color) {
        for (int x = start; x < start+width; x++) {
            for (int dy = -view.scale(3); dy <= view.scale(3); dy++) {
                pixel(view,left,x,view.scale(101)+dy,color);
            }
        }
    }

    @Test void whiteEdgeAloneNeverStartsTimerAndDiagnosticsSurviveTheFlash() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        var session = healthSession(w,h);
        draw(view,false,660);
        draw(view,true,660);
        diamonds(view,3);
        session.submit(plane,w*4,4,100,TEST_FIGHTER);
        session.submit(plane,w*4,4,133);
        draw(view,false,659);
        stripe(view,false,659,1,0xf2e1ecff);
        for (int t = 166; t <= 298; t += 33) {
            var sample = session.submit(plane,w*4,4,t);
            assertEquals(1,sample.whiteTrails());
            assertEquals(0,sample.starts());
        }
        draw(view,false,659);
        var later = session.submit(plane,w*4,4,400);
        assertEquals(1,later.whiteTrails());
        assertEquals(1,later.healthDrops());
        assertEquals(0,later.starts());
        assertEquals(0,later.singleDrops());
    }

    @Test void changingEnergyBarIsIgnoredEvenWhenItCoversTheUsualDiamondRow() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        draw(view,false,660,122);
        var session = new CandidateCaptureSession(w,h,()->1000);
        session.submit(plane,w*4,4,100);
        long now = 100;
        for (int slots : new int[]{-1,3}) {
            if (slots == 3) battleDiamonds(view,slots,159);
            for (int length : new int[]{380,380,165,165,0,0,380,380}) {
                for (int x = 340; x < 720; x++) {
                    int color = x-340 >= length ? 0x442318ff : x%34 < 12 ? 0xffb135ff : 0xffff65ff;
                    for (int y = 133; y <= 143; y++) pixel(view,false,x,y,color);
                }
                var sample = session.submit(plane,w*4,4,now+=33);
                assertEquals(Health.UNREADABLE,sample.battle().health());
                assertEquals(slots,sample.lastSlots());
                assertEquals(0,sample.whiteTrails());
                assertEquals(0,sample.healthDrops());
                assertEquals(0,sample.singleDrops());
                assertEquals(0,sample.starts());
            }
        }
    }

    private void battleDiamonds(BattleViewport view, int count, int centerY) {
        for (int i = 0; i < 4; i++) {
            int color = count == 4 ? 0xf5c946ff : i < 4-count ? 0x1e315bff : 0xb1e6f6ff;
            int cx = 2221+34*i;
            for (int y = centerY-6; y < centerY+6; y++) {
                for (int x = cx-5; x < cx+5; x++) pixel(view,true,x,y,color);
            }
        }
    }

    @Test void followsShiftedGoldRowButDoesNotBridgeAGapOrCountAFlicker() {
        int w = 2670, h = 1200;
        var plane = ByteBuffer.allocate(w*h*4);
        Arrays.fill(plane.array(), (byte)0x75);
        var view = BattleViewport.locate(plane,w,h,w*4,4);
        for (int gap : new int[]{33,251}) {
            var now = new java.util.concurrent.atomic.AtomicLong(200);
            var session = new CandidateCaptureSession(w,h,now::get);
            int previous = -1;
            for (int count : new int[]{4,4,3,4,4,3,3,3}) {
                int shift = count == 4 ? 21 : 0;
                Arrays.fill(plane.array(),75*w*4,180*w*4,(byte)0x75);
                draw(view,false,660,101+shift);
                battleDiamonds(view,count,138+shift);
                var sample = session.submit(plane,w*4,4,now.addAndGet(count < previous ? gap : 33));
                previous = count;
                assertEquals(count,sample.lastSlots());
                assertEquals(0,sample.healthDrops());
                if (count == 4) assertEquals(0,sample.starts());
            }
            var end = session.submit(plane,w*4,4,now.addAndGet(33));
            assertEquals(gap == 33 ? 1 : 0,end.starts());
            assertEquals(end.starts(),end.singleDrops());
        }
    }

    private void draw(BattleViewport view, boolean left, int edge) {
        draw(view,left,edge,view.scale(101));
    }

    private void draw(BattleViewport view, boolean left, int edge, int y) {
        int radius = view.scale(9);
        for (int x = view.width()*13/100; x < view.width()*28/100; x++) {
            for (int dy = -radius; dy <= radius; dy++) {
                pixel(view,left,x,y+dy,Math.abs(dy) == radius ? 0x330300ff :
                        x < edge ? 0xec5f31ff : 0x53231aff);
            }
        }
    }

    private void pixel(BattleViewport v, boolean left, int x, int y, int color) {
        int col = v.left() + (left ? x : v.width()-1-x);
        v.plane().putInt(v.plane().position() + (v.top()+y)*v.row() + col*v.pixel(),color);
    }

    @Test void clockRequiresRepeatedPlausibleReadings() {
        BattleClock clock = new BattleClock();
        assertEquals(-1, clock.confirm(43,0));
        assertEquals(43, clock.confirm(43,90));
        assertEquals(-1, clock.confirm(0,180));
        assertEquals(-1, clock.confirm(0,270));
        assertEquals(-1, clock.confirm(-1,360));
        assertEquals(-1, clock.confirm(1,5000));
        assertEquals(1, clock.confirm(1,5090));
        assertEquals(-1, clock.confirm(0,5180));
        assertEquals(0, clock.confirm(0,5270));
        clock.reset();
        assertEquals(-1, clock.confirm(0,5300));
        assertEquals(-1, clock.confirm(0,5800));
    }

    @Test void onlyConfirmedZeroInBattleCancelsAnActiveReminderAndClearsFighter() {
        int w = 2670, h = 1200;
        var buffer = ByteBuffer.allocate(w*h*4);
        Arrays.fill(buffer.array(), (byte)0x72);
        var view = BattleViewport.locate(buffer,w,h,w*4,4);
        // Synthetic decimal timer with three slanted rings and a decimal point.
        ring(view, 1258,150,96,118);
        ring(view, 1373,186,46,58);
        ring(view, 1426,186,46,58);
        for (int y = 194; y < 204; y++) for (int x = 1314; x < 1324; x++) pixel(view,true,x,y,0xee6644ff);
        var time = new java.util.concurrent.atomic.AtomicLong(100);
        var session = new CandidateCaptureSession(w,h,time::get);
        assertFalse(session.submit(buffer,w*4,4,100).leftBattle(100));
        time.set(200);
        assertFalse(session.submit(buffer,w*4,4,200).leftBattle(200));
        draw(view,true,500);
        draw(view,false,500);
        var name = new NinjaName("测试");
        long now = 300;
        for (int count : new int[]{3,3,2,2}) {
            diamonds(view,count);
            time.set(now += 15);
            var sample = session.submit(buffer,w*4,4,now,name);
            assertEquals(name, sample.fighter());
            if (count == 2 && now == 360) assertTrue(sample.reminderDeadline() > 0);
        }
        time.set(450);
        var end = session.submit(buffer,w*4,4,450,name);
        assertTrue(end.timedOut());
        assertTrue(end.leftBattle(450));
        assertNull(end.fighter());
        assertEquals(0,end.reminderDeadline());
        assertEquals(0,end.remainingMs(450));
        var restartClock = new BattleClock();
        for (int i = 1; i <= 20; i++) {
            time.set(450 + i * 100);
            assertFalse(restartClock.positive(buffer,w,h,w*4,4,time.get()));
            var frozen = session.submit(buffer,w*4,4,time.get(),name);
            assertTrue(frozen.timedOut());
            assertEquals(end.round(), frozen.round());
            assertNull(frozen.nameBand());
            assertNull(frozen.fighter());
            assertEquals(0, frozen.reminderDeadline());
        }
        assertEquals(-1, restartClock.confirm(60, time.get() + 200));
        assertEquals(60, restartClock.confirm(60, time.get() + 400));

        // The same side can start again on the same projection without inheriting old evidence.
        Arrays.fill(buffer.array(), (byte)0x72);
        draw(view,true,500);
        draw(view,false,500);
        var next = new CandidateCaptureSession(w,h,time::get);
        for (int slots : new int[]{1,1,4,4,3}) {
            diamonds(view, slots);
            var sample = next.submit(buffer,w*4,4,time.addAndGet(33));
            assertFalse(sample.timedOut());
            assertNull(sample.fighter());
            assertEquals(0, sample.starts());
        }
        assertEquals(1, next.submit(buffer,w*4,4,time.addAndGet(33)).starts());
    }

    private void ring(BattleViewport view, int cx, int cy, int width, int height) {
        // Slanted zero with a thick left stroke and a small opening near the lower right.
        var outer = new java.awt.Polygon(
                new int[]{57,75,86,90,100,98,94,90,84,72,35,12,0,0,6,18,31,42},
                new int[]{ 0, 0,11,22, 33,44,55,67,78,90,99,90,78,55,44,33,22,11},18);
        var hole = new java.awt.Polygon(
                new int[]{65,81,90,90,87,82,77,67,37,31,33,40,55},
                new int[]{24,25,33,44,55,67,78,87,87,78,67,55,33},13);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double u = 100.0*x/width, v = 100.0*y/height;
                if (outer.contains(u,v) && !hole.contains(u,v)) {
                    pixel(view,true,cx+x-width/2,cy+y-height/2,0xef6655ff);
                }
            }
        }
    }
}
