package dev.huoying.recognition;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.huoying.recognition.NinjaCatalog.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class NinjaCatalogTest {
    private static final Map<String, NinjaCatalog.Strategy> STRATEGIES = Map.of("ignore", params -> {
        if (!params.isEmpty()) throw new IllegalArgumentException("unexpected parameters");
        return () -> sample -> null;
    });

    private NinjaCatalog.Entry entry(String id, String name, boolean enabled) {
        return new NinjaCatalog.Entry(id, name, "test", List.of(), "ignore", Map.of(), enabled, "test", "test");
    }

    @Test void productionMustStayEmptyUntilTheFirstVerifiedFighter() {
        assertEquals(0, NinjaCatalog.production().size());
        assertEquals("", NinjaCatalog.production().error());
        assertEquals(EMPTY, NinjaCatalog.production().status(null));
    }

    @Test void onlyTheFinalNicknameIsRemoved() {
        var catalog = NinjaCatalog.load(List.of(entry("a", "大蛇丸", true),
                entry("b", "大蛇丸[百战]", false), entry("c", "带土·卡卡西", true)), STRATEGIES);
        assertEquals(3, catalog.size());
        assertEquals(UNCONFIRMED, catalog.status(null));
        assertEquals(MATCHED, catalog.status(NinjaName.fromBattleLine("大蛇丸（玩家甲）").orElseThrow()));
        assertEquals(DISABLED, catalog.status(NinjaName.fromBattleLine(" 大蛇丸［百战］（玩家甲） ").orElseThrow()));
        assertEquals("b", catalog.find(new NinjaName(" 大蛇丸［百战］ ")).orElseThrow().id());
        assertEquals(MATCHED, catalog.status(NinjaName.fromBattleLine("带土·卡卡西(大蛇丸)").orElseThrow()));
        assertEquals(UNKNOWN, catalog.status(NinjaName.fromBattleLine("带土卡卡西（玩家乙）").orElseThrow()));
        assertEquals(UNKNOWN, catalog.status(NinjaName.fromBattleLine("大蛇丸[其他](甲)").orElseThrow()));
        assertEquals("测试（版本）", NinjaName.fromBattleLine("测试（版本）(乙)").orElseThrow().key());
        for (String line : List.of("大蛇丸［百…", "大蛇丸", "大蛇丸（甲", "大蛇丸［百（甲）",
                "大蛇丸…（乙）", "（甲）", "大蛇丸（甲）其他", "大蛇丸（甲(乙)）", "大蛇丸（甲)")) {
            assertTrue(NinjaName.fromBattleLine(line).isEmpty(), line);
        }
    }

    @Test void invalidEntriesNeverSilentlyReplaceEachOther() {
        invalid(entry("a", "不同名称", true), "duplicate id");
        invalid(entry("b", " 测试［版本］ ", false), "duplicate name");
        invalid(entry(" ", "不同名称", true), "invalid id");
        invalid(entry("b", "　", true), "empty ninja name");
        invalid(new NinjaCatalog.Entry("b", "乙", "", List.of(), "missing", Map.of(), true, "", ""),
                "unknown strategy");
        invalid(new NinjaCatalog.Entry("b", "乙", "", List.of(), "ignore", Map.of("wait", "-1"), true, "", ""),
                "unexpected parameters");
    }

    private void invalid(NinjaCatalog.Entry other, String reason) {
        var catalog = NinjaCatalog.load(List.of(entry("a", "测试[版本]", true), other), STRATEGIES);
        assertTrue(catalog.error().contains(reason), catalog.error());
        assertEquals(INVALID, catalog.status(new NinjaName("测试[版本]")));
        assertEquals(0, catalog.size());
    }
}
