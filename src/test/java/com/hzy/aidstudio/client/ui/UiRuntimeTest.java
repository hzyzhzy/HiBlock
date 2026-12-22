package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 纯 JVM 自测：javac 编译 ui 纯逻辑类 + 本文件后运行 main，不依赖 Minecraft。 */
public final class UiRuntimeTest {
    private static int pass, fail;

    private static void check(boolean ok, String label) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL " + label);
        }
    }

    private static void eq(Object actual, Object expected, String label) {
        check(java.util.Objects.equals(actual, expected), label + " expected=" + expected + " actual=" + actual);
    }

    private static final class RecordingSink implements UiController.EventSink {
        final List<String> events = new ArrayList<>();
        int closes;

        @Override
        public void sendEvent(String control, String action, String value) {
            events.add(control + "|" + action + "|" + value);
        }

        @Override
        public void closeRequested() {
            closes++;
        }
    }

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static final String COUNT_SCREEN = "{\"title\":\"计数面板\",\"controls\":["
            + "{\"id\":\"inc\",\"type\":\"button\",\"text\":\"+1\",\"action\":\"inc\",\"x\":8,\"y\":8,\"w\":48,\"h\":16},"
            + "{\"id\":\"count_label\",\"type\":\"label\",\"text\":\"count\",\"bind\":\"count\",\"x\":64,\"y\":8,\"w\":48,\"h\":16}"
            + "],\"animations\":[{\"type\":\"pulse\",\"target\":\"inc\",\"duration\":4}]}";

    private static final String NAV_SCREEN = "{\"title\":\"设置\",\"vars\":{\"who\":\"none\",\"on\":\"0\"},"
            + "\"pages\":[{\"id\":\"main\",\"title\":\"主页\"},{\"id\":\"settings\",\"title\":\"设置\"}],\"controls\":["
            + "{\"id\":\"go\",\"type\":\"button\",\"text\":\"去设置\",\"action\":\"ui:page:settings\",\"x\":4,\"y\":30,\"w\":80,\"h\":18},"
            + "{\"id\":\"back\",\"type\":\"button\",\"text\":\"返回\",\"action\":\"ui:page:main\",\"page\":\"settings\",\"x\":4,\"y\":30,\"w\":80,\"h\":18},"
            + "{\"id\":\"setname\",\"type\":\"button\",\"text\":\"改名\",\"action\":\"ui:set:who=alice\",\"x\":4,\"y\":52,\"w\":80,\"h\":18},"
            + "{\"id\":\"tog\",\"type\":\"button\",\"text\":\"开关\",\"action\":\"ui:toggle:on\",\"x\":4,\"y\":74,\"w\":80,\"h\":18},"
            + "{\"id\":\"who_label\",\"type\":\"label\",\"bind\":\"local.who\",\"x\":4,\"y\":96,\"w\":80,\"h\":10},"
            + "{\"id\":\"close\",\"type\":\"button\",\"text\":\"关闭\",\"action\":\"ui:close\",\"x\":4,\"y\":118,\"w\":80,\"h\":18},"
            + "{\"id\":\"send\",\"type\":\"button\",\"text\":\"发送\",\"action\":\"ping\",\"value\":\"hello\",\"x\":4,\"y\":140,\"w\":80,\"h\":18}"
            + "]}";

    public static void main(String[] args) {
        testJson();
        testCountSample();
        testBindings();
        testNavigationAndLocalActions();
        testInput();
        testListScroll();
        testChartProgress();
        testAnimations();
        testParserRobustness();
        testNineSlice();
        testFallbackAndRecovery();
        testHdImageParsing();
        testVisibilityAndAnimationGate();
        testExampleProgram();
        testTerminalPreset();
        System.out.println("SUMMARY pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    private static void testJson() {
        Object parsed = UiJson.parse("{\"a\":[1,-2.5,true,false,\"x\\n\\u0041\"],\"b\":{}}");
        check(parsed instanceof Map<?, ?>, "json object");
        Map<?, ?> m = (Map<?, ?>) parsed;
        List<?> list = (List<?>) m.get("a");
        eq(list.get(0), 1.0, "json int as double");
        eq(list.get(1), -2.5, "json negative double");
        eq(list.get(2), Boolean.TRUE, "json true");
        eq(list.get(4), "x\nA", "json escapes");
        boolean threw = false;
        try {
            UiJson.parse("{\"a\":1} trailing");
        } catch (UiJson.ParseException e) {
            threw = true;
        }
        check(threw, "json rejects trailing garbage");
        threw = false;
        try {
            UiJson.parse("[1,");
        } catch (UiJson.ParseException e) {
            threw = true;
        }
        check(threw, "json rejects truncated input");
        threw = false;
        try {
            UiJson.parse("{\"a\":" + "1.0,".repeat(2100) + "1}");
        } catch (UiJson.ParseException e) {
            threw = true;
        }
        check(threw, "json rejects node flood");
    }

    private static void testCountSample() {
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        check(c.load(COUNT_SCREEN, map("count", "5"), 1, "counter", "main", "material_0", "0,0,0"), "count screen loads");
        UiModel.ScreenDef def = c.screen();
        eq(def.title, "计数面板", "title");
        eq(def.width, 320, "default width");
        eq(def.height, 200, "default height");
        eq(def.pages.size(), 1, "auto page count");
        eq(def.pages.get(0).id, "main", "auto page id");
        eq(def.controls.size(), 2, "control count");
        UiModel.Control button = def.control("inc");
        eq(button.type, "button", "button type");
        eq(button.action, "inc", "button action");
        UiModel.Control label = def.control("count_label");
        eq(label.type, "label", "label type");
        eq(label.bind, "count", "label bind");
        eq(c.display(label), "5", "label shows state.count");
        eq(c.display(button), "+1", "button text literal");
        eq(def.animations.size(), 1, "animation parsed");
        UiModel.Anim anim = def.animations.get(0);
        eq(anim.type, "pulse", "anim type");
        eq(anim.target, "inc", "anim target");
        eq(anim.duration, 4, "anim duration 4 ticks");
        eq(anim.repeat, 0, "pulse repeats forever");
        eq(anim.easing, "sine", "pulse default sine");

        check(c.onClick(10.5f, 10.5f, 0), "click button consumed");
        eq(sink.events.size(), 1, "one event sent");
        eq(sink.events.get(0), "inc|inc|", "button event control/action/value");
        check(!c.onClick(10, 10, 1), "right click ignored");
        check(!c.onClick(300, 150, 0), "click empty canvas not consumed");

        c.refreshState(2, COUNT_SCREEN, map("count", "6"));
        eq(c.display(label), "6", "refresh updates bound label");
        eq(c.programRevision(), 2L, "refresh revision");
    }

    private static void testBindings() {
        UiDataSnapshot data = path -> switch (path) {
            case "player.hp" -> "20";
            case "player.max_hp" -> "20";
            case "world.time" -> "13000";
            case "inv.items" -> "7";
            default -> null;
        };
        Map<String, String> state = map("hp", "99", "count", "5");
        Map<String, String> local = map("count", "7", "who", "alice");
        eq(UiBindings.resolve("count", state, local, data, "p", "main", 3), "5", "state wins over local");
        eq(UiBindings.resolve("state.count", state, local, data, "p", "main", 3), "5", "explicit state");
        eq(UiBindings.resolve("local.count", state, local, data, "p", "main", 3), "7", "explicit local");
        eq(UiBindings.resolve("player.hp", state, local, data, "p", "main", 3), "20", "data path hp");
        eq(UiBindings.resolve("world.time", state, local, data, "p", "main", 3), "13000", "data path time");
        eq(UiBindings.resolve("player.secret", state, local, data, "p", "main", 3), null, "non-whitelisted path null");
        eq(UiBindings.resolve("eval(1)", state, local, data, "p", "main", 3), null, "expression rejected");
        eq(UiBindings.resolve("ui.program", state, local, data, "prog", "main", 3), "prog", "ui.program");
        eq(UiBindings.resolve("ui.revision", state, local, data, "prog", "main", 3), "3", "ui.revision");
        eq(UiBindings.resolve("ui.unknown", state, local, data, "prog", "main", 3), null, "unknown ui key");
        eq(UiBindings.template("HP {player.hp}/{player.max_hp} {missing} {player.hp}", state, local, data, "p", "main", 3),
                "HP 20/20 ? 20", "template substitution");
        eq(UiBindings.template("no placeholders", state, local, data, "p", "main", 3), "no placeholders", "template identity");
        eq(UiBindings.asDouble(" 1.5 "), 1.5, "parse double");
        eq(UiBindings.asDouble("NaN"), null, "NaN rejected");
        eq(UiBindings.asDouble("1e400"), null, "infinity rejected");
        eq(UiBindings.formatNumber(5.0), "5", "format int");
        eq(UiBindings.formatNumber(2.5), "2.5", "format half");
    }

    private static void testNavigationAndLocalActions() {
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        check(c.load(NAV_SCREEN, null, 1, "prog", "nav", "", "1,2,3"), "nav loads");
        eq(c.screen().pages.size(), 2, "two pages");
        eq(c.activePage(), "main", "first page active");
        eq(c.visibleControls().size(), 6, "main visible controls");
        eq(c.display(c.screen().control("who_label")), "none", "initial local var");

        check(c.onClick(10, 35, 0), "go settings");
        eq(c.activePage(), "settings", "page switched to settings");
        eq(c.visibleControls().size(), 1, "settings has only back");
        eq(c.visibleControls().get(0).id, "back", "back visible");
        check(c.onClick(10, 35, 0), "back to main");
        eq(c.activePage(), "main", "back on main");

        check(c.onClick(10, 56, 0), "setname click");
        eq(c.localSnapshot().get("who"), "alice", "ui:set local var");
        eq(c.display(c.screen().control("who_label")), "alice", "label sees local var");
        check(c.onClick(10, 78, 0), "toggle click 1");
        eq(c.localSnapshot().get("on"), "1", "toggle to 1");
        check(c.onClick(10, 78, 0), "toggle click 2");
        eq(c.localSnapshot().get("on"), "0", "toggle back to 0");
        check(c.onClick(10, 122, 0), "close click");
        eq(sink.closes, 1, "close requested");
        check(c.onClick(10, 144, 0), "send click");
        eq(sink.events.get(0), "send|ping|hello", "static button value sent");
        check(!c.switchPage("nope"), "unknown page rejected");
        eq(c.localSnapshot().size(), 2, "only declared local vars");
    }

    private static void testInput() {
        String json = "{\"controls\":["
                + "{\"id\":\"name\",\"type\":\"input\",\"action\":\"rename\",\"maxlen\":5,\"x\":4,\"y\":4,\"w\":100,\"h\":18},"
                + "{\"id\":\"name2\",\"type\":\"input\",\"text\":\"默认\",\"action\":\"ui:set:localcopy\",\"x\":4,\"y\":30,\"w\":100,\"h\":18},"
                + "{\"id\":\"copy\",\"type\":\"label\",\"bind\":\"local.localcopy\",\"x\":4,\"y\":56,\"w\":100,\"h\":10}"
                + "]}";
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        check(c.load(json, null, 1, "p", "in", "", "0"), "input screen loads");
        eq(c.inputText(c.screen().control("name")), "", "empty input");
        check(c.onClick(10, 10, 0), "focus name");
        eq(c.focusedInput(), "name", "focused name");
        for (char ch : "abcdef".toCharArray()) c.handleChar(ch);
        eq(c.inputText(c.screen().control("name")), "abcde", "input capped at maxlen 5");
        check(c.handleChar('\n') == false, "control char ignored");
        check(c.handleKey(259), "backspace consumed");
        eq(c.inputText(c.screen().control("name")), "abcd", "backspace removes last char");
        check(c.handleKey(257), "enter commits");
        eq(sink.events.get(0), "name|rename|abcd", "input commit event");
        check(c.handleKey(258), "tab moves focus");
        eq(c.focusedInput(), "name2", "focus next input");
        eq(c.inputText(c.screen().control("name2")), "默认", "input initial from text template");
        c.handleChar('!');
        eq(c.inputText(c.screen().control("name2")), "默认!", "unicode typed");
        check(c.onClick(10, 10, 0), "refocus name");
        for (char ch : "XYZ".toCharArray()) c.handleChar(ch);
        eq(c.inputText(c.screen().control("name")), "abcdX", "input buffer persists per field and caps at maxlen");
        check(c.onClick(200, 150, 0) == false, "click empty clears focus");
        eq(c.focusedInput(), null, "focus cleared");
        check(c.handleKey(259) == false, "no focus -> key not consumed");

        // 默认 action=submit；ui:set:var（无 =）把输入值写入局部变量
        String json2 = "{\"controls\":["
                + "{\"id\":\"q\",\"type\":\"input\",\"x\":4,\"y\":4,\"w\":100,\"h\":18},"
                + "{\"id\":\"v\",\"type\":\"input\",\"action\":\"ui:set:localcopy\",\"x\":4,\"y\":30,\"w\":100,\"h\":18}"
                + "]}";
        UiController d = new UiController(sink);
        d.load(json2, null, 1, "p", "in2", "", "0");
        d.onClick(10, 10, 0);
        d.handleChar('q');
        d.handleKey(257);
        eq(sink.events.get(1), "q|submit|q", "input default action submit");
        d.onClick(10, 35, 0);
        d.handleChar('!');
        d.handleKey(257);
        eq(d.localSnapshot().get("localcopy"), "!", "ui:set without equals takes input value");
        d.tick();
        d.tick();
        eq(d.ticks(), 2, "ticks advance");
    }

    private static void testListScroll() {
        String json = "{\"controls\":[{\"id\":\"lst\",\"type\":\"list\",\"bind\":\"items\",\"x\":4,\"y\":4,\"w\":100,\"h\":40,\"rowh\":10,\"pad\":4,\"action\":\"pick\"}]}";
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        c.load(json, map("items", "a,b,c,d,e,f,g,h,i,j"), 1, "p", "list", "", "0");
        UiModel.Control list = c.screen().control("lst");
        eq(c.listItems(list).size(), 10, "state csv split into 10 items");
        eq(c.listRows(list), 3, "3 visible rows");
        check(c.onClick(10, 18, 0), "list row click consumed");
        eq(sink.events.get(0), "lst|pick|b", "row index 1 selected");
        check(c.handleScroll(10, 10, -1.0), "scroll down in list");
        eq(c.listScroll("lst"), 1, "scroll offset 1");
        c.onClick(10, 18, 0);
        eq(sink.events.get(1), "lst|pick|c", "scroll shifts row selection");
        for (int i = 0; i < 20; i++) c.handleScroll(10, 10, -1.0);
        eq(c.listScroll("lst"), 7, "scroll clamped at maxScroll 7");
        c.tick();
        check(c.handleScroll(10, 10, 1.0), "scroll up");
        eq(c.listScroll("lst"), 6, "scroll offset 6");
        check(!c.handleScroll(10, 150, -1.0), "scroll outside list not consumed");
        eq(c.handleScroll(10, 10, 0.0), false, "zero delta ignored");

        String staticList = "{\"controls\":[{\"id\":\"s\",\"type\":\"list\",\"items\":[\"x\",\"y\",\"z\"],\"x\":4,\"y\":4,\"w\":50,\"h\":40}]}";
        UiController d = new UiController(sink);
        d.load(staticList, null, 1, "p", "list2", "", "0");
        eq(d.listItems(d.screen().control("s")), List.of("x", "y", "z"), "static items");
    }

    private static void testChartProgress() {
        String json = "{\"controls\":["
                + "{\"id\":\"p\",\"type\":\"progress\",\"bind\":\"hp\",\"min\":0,\"max\":200,\"x\":4,\"y\":4,\"w\":100,\"h\":14},"
                + "{\"id\":\"p2\",\"type\":\"progress\",\"bind\":\"hp\",\"x\":4,\"y\":20,\"w\":100,\"h\":14},"
                + "{\"id\":\"ch\",\"type\":\"chart\",\"series\":[1,2,3.5],\"x\":4,\"y\":38,\"w\":100,\"h\":60},"
                + "{\"id\":\"ch2\",\"type\":\"chart\",\"bind\":\"series\",\"chart\":\"line\",\"x\":4,\"y\":100,\"w\":100,\"h\":60}"
                + "]}";
        UiController c = new UiController(new RecordingSink());
        c.load(json, map("hp", "50", "series", "3, 9, bad, 6"), 1, "p", "stats", "", "0");
        eq(c.progress(c.screen().control("p")), 0.25f, "progress min/max");
        eq(c.progress(c.screen().control("p2")), 0.5f, "progress default 0..100");
        check(java.util.Arrays.equals(c.chartValues(c.screen().control("ch")), new double[]{1, 2, 3.5}), "chart static series");
        check(java.util.Arrays.equals(c.chartValues(c.screen().control("ch2")), new double[]{3, 9, 6}), "chart bound series skips invalid");
        eq(c.screen().control("ch2").chart, "line", "chart kind");
        c.refreshState(2, json, map("hp", "999"));
        eq(c.progress(c.screen().control("p")), 1.0f, "progress clamps above max");
        c.refreshState(3, json, map("hp", "-5"));
        eq(c.progress(c.screen().control("p")), 0.0f, "progress clamps below min");
    }

    private static void testAnimations() {
        String json = "{\"controls\":["
                + "{\"id\":\"a\",\"type\":\"button\",\"text\":\"A\",\"x\":0,\"y\":0,\"w\":20,\"h\":10},"
                + "{\"id\":\"b\",\"type\":\"label\",\"text\":\"hello world\",\"x\":0,\"y\":20,\"w\":80,\"h\":10}"
                + "],\"animations\":["
                + "{\"type\":\"pulse\",\"target\":\"a\",\"duration\":4},"
                + "{\"type\":\"fade\",\"target\":\"b\",\"duration\":10,\"from\":0,\"to\":1},"
                + "{\"type\":\"slide\",\"target\":\"b\",\"duration\":10,\"dir\":\"right\",\"dist\":20,\"easing\":\"out\"},"
                + "{\"type\":\"typewriter\",\"target\":\"b\",\"duration\":10}"
                + "]}";
        UiController c = new UiController(new RecordingSink());
        c.load(json, null, 1, "p", "anim", "", "0");
        UiModel.Control a = c.screen().control("a");
        UiModel.Control b = c.screen().control("b");

        UiAnimation.Effect e0 = c.effectFor(a);
        check(Math.abs(e0.alpha - 0.55f) < 1e-3f, "pulse tick0 alpha 0.55 got " + e0.alpha);
        c.tick();
        UiAnimation.Effect e1 = c.effectFor(a);
        check(Math.abs(e1.alpha - 0.775f) < 1e-3f, "pulse tick1 alpha 0.775 (quarter cycle) got " + e1.alpha);
        c.tick();
        UiAnimation.Effect e2 = c.effectFor(a);
        check(Math.abs(e2.alpha - 1.0f) < 1e-3f, "pulse tick2 peak alpha 1.0 got " + e2.alpha);
        check(e0.alpha <= 1f && e0.alpha >= 0.55f, "pulse alpha range");

        c.tick();
        c.tick();
        c.tick(); // tick 5
        UiAnimation.Effect f5 = c.effectFor(b);
        check(Math.abs(f5.alpha - 0.5f) < 1e-3f, "fade tick5 alpha 0.5 got " + f5.alpha);
        check(f5.dx > 0f && f5.dx < 20f, "slide offset mid-flight got " + f5.dx);
        check(Math.abs(f5.reveal - 0.5f) < 1e-3f, "typewriter reveal tick5 0.5 got " + f5.reveal);
        eq(c.effectFor(a).dx, 0f, "target isolation");

        for (int i = 0; i < 5; i++) c.tick(); // tick 10
        UiAnimation.Effect f10 = c.effectFor(b);
        check(Math.abs(f10.alpha - 1.0f) < 1e-3f, "fade tick10 alpha 1 got " + f10.alpha);
        check(Math.abs(f10.dx) < 1e-3f, "slide tick10 dx 0 got " + f10.dx);
        check(Math.abs(f10.reveal - 1.0f) < 1e-3f, "typewriter tick10 reveal 1 got " + f10.reveal);
        for (int i = 0; i < 30; i++) c.tick();
        check(Math.abs(c.effectFor(b).alpha - 1.0f) < 1e-3f, "fade default repeat once stays 1");
        check(Math.abs(c.effectFor(b).reveal - 1.0f) < 1e-3f, "typewriter stays fully revealed");

        List<UiModel.Anim> blink = List.of(anim("blink", 10));
        List<UiModel.Anim> breathe = List.of(anim("breathe", 20));
        check(Math.abs(UiAnimation.evaluate(blink, "x", 2).alpha - 1.0f) < 1e-3f, "blink first half alpha 1");
        check(Math.abs(UiAnimation.evaluate(blink, "x", 5).alpha - 0.35f) < 1e-3f, "blink second half alpha 0.35");
        double breathe0 = UiAnimation.evaluate(breathe, "x", 0).alpha;
        double breathe5 = UiAnimation.evaluate(breathe, "x", 5).alpha;
        check(breathe5 > breathe0 && breathe5 <= 1.0, "breathe rises");
        List<UiModel.Anim> wildcard = List.of(anim("pulse", 4));
        wildcard.get(0).target = "*";
        check(UiAnimation.evaluate(wildcard, "any", 2).alpha > 0.99f, "wildcard applies to any target");
        List<UiModel.Anim> delayed = List.of(anim("fade", 10));
        delayed.get(0).delay = 5;
        delayed.get(0).from = 0;
        delayed.get(0).to = 1;
        delayed.get(0).hasFrom = true;
        delayed.get(0).hasTo = true;
        check(Math.abs(UiAnimation.evaluate(delayed, "x", 2).alpha - 1.0f) < 1e-4f, "delay keeps neutral before start");
        check(Math.abs(UiAnimation.evaluate(delayed, "x", 10).alpha - 0.5f) < 1e-3f, "fade half-way after delay");
        List<UiModel.Anim> marquee = List.of(anim("marquee", 20));
        marquee.get(0).repeat = 0;
        marquee.get(0).target = "m";
        marquee.get(0).dist = 12;
        marquee.get(0).speed = 1;
        float dx0 = UiAnimation.evaluate(marquee, "m", 3).textDx;
        float dx1 = UiAnimation.evaluate(marquee, "m", 8).textDx;
        check(dx0 < 0 && dx0 >= -12f, "marquee negative offset in span got " + dx0);
        check(dx1 < 0 && dx1 >= -12f, "marquee wraps got " + dx1);
        check(dx0 != dx1, "marquee advances over time");
    }

    private static UiModel.Anim anim(String type, int duration) {
        UiModel.Anim a = new UiModel.Anim();
        a.type = type;
        a.target = "x";
        a.duration = duration;
        a.repeat = switch (type) {
            case "pulse", "breathe", "blink", "marquee" -> 0;
            default -> 1;
        };
        a.easing = "sine";
        return a;
    }

    private static void testParserRobustness() {
        boolean threw = false;
        try {
            UiParser.parse("{not json");
        } catch (UiJson.ParseException e) {
            threw = true;
        }
        check(threw, "invalid json rejected");

        String json = "{\"title\":\"t\",\"theme\":{\"bg\":\"#112233\",\"panel\":\"#80112233\",\"accent\":\"bad\"},"
                + "\"controls\":["
                + "{\"id\":\"dup\",\"type\":\"button\",\"x\":1,\"y\":2,\"w\":30,\"h\":12},"
                + "{\"id\":\"dup\",\"type\":\"weirdType\",\"x\":1,\"y\":2,\"w\":10,\"h\":10},"
                + "{\"id\":\"bad id!\",\"type\":\"label\"},"
                + "{\"type\":\"button\",\"action\":\"a_very_long_action_name_over_24_chars\"},"
                + "{\"id\":\"l\",\"type\":\"list\",\"items\":\"a, b ,,c\\nd\",\"x\":200,\"y\":100},"
                + "{\"id\":\"nine\",\"type\":\"image\",\"image\":\"aidstudio:textures/ui/panel.png\",\"nine\":[0.1,0.2,0.1,0.2],\"tw\":64,\"th\":32,\"uv\":[0,0,1,1],\"x\":200,\"y\":20}"
                + "]}";
        UiModel.ScreenDef def = UiParser.parse(json);
        eq(def.theme.bg, 0xFF112233, "theme #RRGGBB opaque");
        eq(def.theme.panel, 0x80112233, "theme #AARRGGBB kept");
        eq(def.theme.accent, 0xFF4DA3FF, "invalid theme color falls back");
        eq(def.controls.size(), 6, "controls kept even if malformed");
        eq(def.control("dup").type, "button", "first dup keeps id");
        eq(def.controls.get(1).id, "dup_2", "duplicate id renamed");
        eq(def.controls.get(1).type, "weirdtype", "unknown type kept for placeholder");
        eq(def.controls.get(2).id, "c2", "invalid id replaced");
        eq(def.controls.get(4).items, List.of("a", "b", "c", "d"), "string items split and trimmed");
        UiModel.Control nine = def.controls.get(5);
        eq(nine.tw, 64, "tw parsed");
        check(nine.nine != null && nine.nine.length == 4, "nine parsed");
        eq(nine.page, "main", "controls default to first page");
        eq(def.pages.size(), 1, "auto page");

        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        c.load(json, null, 1, "p", "robust", "", "0");
        UiModel.Control longAction = def.controls.get(3);
        check(c.onClick(longAction.x + 1, longAction.y + 1, 0), "long-action button clicked");
        eq(sink.events.size(), 0, "action over 24 chars not sent");
        check(!c.lastActionError().isEmpty(), "error recorded");
        eq(c.screen().title, "t", "short title kept");
    }

    private static void testNineSlice() {
        List<UiLayout.Rect> full = UiLayout.nineSlice(10, 20, 100, 50, new double[]{0.25, 0.25, 0.25, 0.25}, new double[]{0, 0, 1, 1});
        eq(full.size(), 9, "nine slices");
        double area = 0;
        for (UiLayout.Rect r : full) {
            area += (double) r.w * r.h;
            check(r.w <= 100 && r.h <= 50, "slice inside size");
            check(r.u1 > r.u0 && r.v1 > r.v0, "slice uv positive");
        }
        check(Math.abs(area - 5000.0) < 1e-3, "nine-slice covers whole rect, area=" + area);
        UiLayout.Rect topLeft = full.get(0);
        check(Math.abs(topLeft.w - 25f) < 1e-4 && Math.abs(topLeft.h - 12.5f) < 1e-4, "corner size matches margin fraction");
        check(Math.abs(topLeft.u0) < 1e-6 && Math.abs(topLeft.u1 - 0.25f) < 1e-6, "corner uv");
        List<UiLayout.Rect> tiny = UiLayout.nineSlice(0, 0, 10, 10, new double[]{0.4, 0.4, 0.4, 0.4}, null);
        double tinyArea = 0;
        for (UiLayout.Rect r : tiny) {
            tinyArea += (double) r.w * r.h;
            check(r.x >= -1e-4 && r.y >= -1e-4 && r.x + r.w <= 10.001f && r.y + r.h <= 10.001f, "tiny slice inside target");
        }
        check(Math.abs(tinyArea - 100.0) < 1e-3, "tiny target compressed margins still cover area");
        check(UiLayout.nineSlice(0, 0, 0, 10, new double[]{0.1, 0.1, 0.1, 0.1}, null).isEmpty(), "zero width yields nothing");
    }

    private static void testFallbackAndRecovery() {
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        check(!c.load(null, null, 1, "p", "missing", "", "0"), "missing raw -> unusable");
        check(!c.isUsable() && !c.parseError().isEmpty(), "parse error recorded");
        check(!c.onClick(1, 1, 0), "unusable screen ignores clicks");
        check(c.visibleControls().isEmpty(), "unusable screen has no controls");
        c.refreshState(2, COUNT_SCREEN, map("count", "8"));
        check(c.isUsable(), "refresh with screen json recovers");
        eq(c.display(c.screen().control("count_label")), "8", "recovered binding");
        c.refreshState(3, "{broken", map("count", "9"));
        check(!c.isUsable(), "broken refresh drops into error state");
        c.refreshState(4, COUNT_SCREEN, map("count", "10"));
        check(c.isUsable(), "valid refresh recovers again");
        eq(c.display(c.screen().control("count_label")), "10", "recovered state bound");

        // 保留局部变量与输入缓冲
        UiController d = new UiController(sink);
        d.load(NAV_SCREEN, null, 1, "p", "nav", "", "0");
        d.onClick(10, 56, 0); // who=alice
        String changed = NAV_SCREEN.replace("\"设置\"", "\"新设置\"");
        d.refreshState(2, changed, null);
        eq(d.screen().title, "新设置", "new raw re-parsed");
        eq(d.localSnapshot().get("who"), "alice", "local var preserved across refresh reparse");
    }

    private static void testHdImageParsing() {
        String json = "{\"controls\":["
                + "{\"id\":\"hd\",\"type\":\"image\",\"image\":\"hd:material_0#0\",\"nine\":[0.2,0.2,0.2,0.2],\"x\":4,\"y\":4,\"w\":64,\"h\":64},"
                + "{\"id\":\"bad\",\"type\":\"image\",\"image\":\"http://evil/x.png\"},"
                + "{\"id\":\"res\",\"type\":\"image\",\"image\":\"aidstudio:textures/ui/bg.png\"}"
                + "]}";
        UiModel.ScreenDef def = UiParser.parse(json);
        UiModel.Control hd = def.control("hd");
        check(hd.hd, "hd image flagged");
        eq(hd.hdMaterial, "material_0#0", "hd material key");
        eq(hd.image, "hd:material_0#0", "hd image raw kept");
        eq(def.control("bad").image, "", "external URL rejected");
        check(!def.control("bad").hd, "rejected image not hd");
        eq(def.control("res").image, "aidstudio:textures/ui/bg.png", "resource path kept");
        check(!def.control("res").hd, "resource image not hd");
    }

    private static void testVisibilityAndAnimationGate() {
        String json = "{\"vars\":{\"open\":\"0\",\"play\":\"0\"},\"controls\":["
                + "{\"id\":\"tog\",\"type\":\"button\",\"text\":\"开合\",\"action\":\"ui:toggle:open\",\"x\":2,\"y\":2,\"w\":40,\"h\":14},"
                + "{\"id\":\"play\",\"type\":\"button\",\"text\":\"动效\",\"action\":\"ui:toggle:play\",\"x\":44,\"y\":2,\"w\":40,\"h\":14},"
                + "{\"id\":\"fold\",\"type\":\"button\",\"text\":\"内容\",\"action\":\"ping\",\"visible\":\"local.open\",\"x\":2,\"y\":30,\"w\":40,\"h\":14}"
                + "],\"animations\":[{\"type\":\"pulse\",\"target\":\"tog\",\"duration\":4,\"when\":\"local.play\"}]}";
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        c.load(json, null, 1, "p", "vis", "", "0");
        eq(c.visibleControls().size(), 2, "hidden control excluded initially");
        check(!c.onClick(10, 35, 0), "hidden control not clickable");
        eq(sink.events.size(), 0, "hidden control sends nothing");
        eq(c.effectFor(c.screen().control("tog")).alpha, 1f, "animation gated off when local.play=0");
        check(c.onClick(10, 8, 0), "toggle open");
        eq(c.visibleControls().size(), 3, "control shown after ui:toggle:open");
        check(c.onClick(10, 35, 0), "shown control clickable");
        eq(sink.events.get(0), "fold|ping|", "shown control sends event");
        check(c.onClick(50, 8, 0), "toggle play");
        c.tick();
        check(c.effectFor(c.screen().control("tog")).alpha < 0.99f, "animation active after local.play toggled on");
        check(c.onClick(10, 8, 0), "toggle open again");
        eq(c.visibleControls().size(), 2, "control folds again");
    }

    private static void testExampleProgram() {
        java.nio.file.Path path = java.nio.file.Path.of("aidstudio-forge/docs/examples/program_desk_ui.json");
        if (!java.nio.file.Files.isRegularFile(path)) path = java.nio.file.Path.of("docs/examples/program_desk_ui.json");
        if (!java.nio.file.Files.isRegularFile(path)) {
            check(false, "example program file not found from cwd=" + java.nio.file.Path.of("").toAbsolutePath());
            return;
        }
        String raw;
        try {
            raw = java.nio.file.Files.readString(path);
        } catch (java.io.IOException e) {
            check(false, "example read failed: " + e);
            return;
        }
        Map<?, ?> program = (Map<?, ?>) UiJson.parse(raw);
        eq(program.get("schema"), "aidstudio.program/1", "example program schema");
        eq(program.get("id"), "desk_ui", "example program id");
        List<?> handlers = (List<?>) program.get("handlers");
        eq(handlers.size(), 2, "example handlers");
        for (Object h : handlers) {
            List<?> code = (List<?>) ((Map<?, ?>) h).get("do");
            for (Object ins : code) {
                List<?> instruction = (List<?>) ins;
                String op = (String) instruction.get(0);
                if (op.equals("jmp") || op.equals("jz") || op.equals("jnz")) {
                    long target = ((Double) instruction.get(1)).longValue();
                    check(target >= 0 && target <= code.size(), "example jump target in range");
                }
            }
        }
        Map<?, ?> screens = (Map<?, ?>) program.get("screens");
        String mainJson = toJson(screens.get("main"));
        check(mainJson.length() <= 4096, "example screen fits 4096 chars, got " + mainJson.length());

        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        check(c.load(mainJson, map("count", "7"), 1, "desk_ui", "main", "", "0"), "example screen loads");
        UiModel.ScreenDef def = c.screen();
        eq(def.title, "AI 控制台", "example title");
        eq(def.controls.size(), 21, "example control count");
        eq(def.pages.size(), 2, "example pages");
        eq(def.animations.size(), 3, "example animations");
        eq(c.display(def.control("cnt")), "7", "example count bind");
        eq(c.display(def.control("note_view")), "输入：", "example local template");

        check(c.onClick(80, 100, 0), "example inc click");
        eq(sink.events.get(0), "inc|inc|", "example inc event");
        eq(c.visibleControls().size(), 12, "example main visible count with fold open");
        check(c.onClick(180, 100, 0), "example fold click");
        eq(c.localSnapshot().get("fold"), "0", "example fold toggled");
        eq(c.visibleControls().size(), 11, "example detail hidden after fold");
        for (int i = 0; i < 7; i++) c.tick();
        check(c.effectFor(def.control("cnt")).alpha < 0.99f, "example pulse running while local.play=1");
        check(c.onClick(250, 100, 0), "example anim toggle click");
        eq(c.localSnapshot().get("play"), "0", "example play toggled off");
        eq(c.effectFor(def.control("cnt")).alpha, 1.0f, "example pulse off after toggle");

        check(c.switchPage("demo"), "example switch demo page");
        eq(c.visibleControls().size(), 9, "example demo controls");
        check(c.onClick(20, 40, 0), "example focus input");
        eq(c.focusedInput(), "note", "example note input focused");
        c.handleChar('h');
        c.handleChar('i');
        check(c.handleKey(257), "example input commit");
        eq(c.localSnapshot().get("note"), "hi", "example input local var");
        eq(c.display(def.control("note_view")), "输入：hi", "example input label updates");
        check(c.onClick(20, 67, 0), "example list row click");
        eq(c.localSnapshot().get("picked"), "红石", "example list local set");
        eq(c.display(def.control("picked")), "已选：红石", "example picked label");
        while (c.ticks() < 15) c.tick();
        eq(c.effectFor(def.control("hint")).reveal, 0.5f, "example typewriter halfway at tick 15");
        check(c.onClick(250, 160, 0), "example close button");
        eq(sink.closes, 1, "example close action");
    }

    private static String toJson(Object value) {
        if (value == null) return "null";
        if (value instanceof String s) {
            StringBuilder sb = new StringBuilder("\"");
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                switch (ch) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                        else sb.append(ch);
                    }
                }
            }
            return sb.append('"').toString();
        }
        if (value instanceof Boolean || value instanceof Double) return value.toString();
        if (value instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(toJson(list.get(i)));
            }
            return sb.append(']').toString();
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(toJson(e.getKey())).append(':').append(toJson(e.getValue()));
            }
            return sb.append('}').toString();
        }
        throw new IllegalArgumentException("unsupported json value " + value.getClass());
    }

    private static void testTerminalPreset() {
        java.nio.file.Path path = java.nio.file.Path.of("aidstudio-forge/tools/presets/computer_terminal.json");
        if (!java.nio.file.Files.isRegularFile(path)) path = java.nio.file.Path.of("tools/presets/computer_terminal.json");
        if (!java.nio.file.Files.isRegularFile(path)) {
            check(false, "terminal preset file not found from cwd=" + java.nio.file.Path.of("").toAbsolutePath());
            return;
        }
        String raw;
        try {
            raw = java.nio.file.Files.readString(path);
        } catch (java.io.IOException e) {
            check(false, "terminal preset read failed: " + e);
            return;
        }
        Map<?, ?> program = (Map<?, ?>) UiJson.parse(raw);
        eq(program.get("id"), "computer_terminal", "terminal preset id");
        Map<?, ?> screens = (Map<?, ?>) program.get("screens");
        String mainJson = toJson(screens.get("main"));
        check(mainJson.length() <= 4096, "terminal screen fits 4096 chars, got " + mainJson.length());

        Map<String, String> initial = map("power", "0", "powered", "offline", "ticks", "0", "ping", "0",
                "status", "booting", "heartbeat_token", "0", "refresh_token", "0", "last_ui_action", "", "boots", "0");
        RecordingSink sink = new RecordingSink();
        UiController c = new UiController(sink);
        check(c.load(mainJson, initial, 1, "computer_terminal", "main", "", "0"), "terminal preset screen loads");
        UiModel.ScreenDef def = c.screen();
        eq(def.title, "街角终端 TERM-01", "terminal title");
        eq(def.width, 320, "terminal width alias parsed");
        eq(def.height, 180, "terminal height alias parsed");
        eq(def.controls.size(), 10, "terminal control count");
        eq(def.animations.size(), 2, "terminal animations kept (scanline + led_pulse)");
        eq(def.pages.size(), 1, "terminal default page");
        check(def.animations.stream().anyMatch(a -> "scanline".equals(a.type) && "screen".equals(a.target)),
                "terminal scanline screen overlay parsed");
        check(def.animations.stream().anyMatch(a -> "pulse".equals(a.type) && "led".equals(a.target)),
                "terminal led pulse parsed");
        eq(c.visibleControls().size(), 10, "terminal all controls visible");
        eq(c.display(def.control("status")), "booting", "terminal status bound");
        eq(c.display(def.control("powered_label")), "offline", "terminal powered bound");
        eq(c.display(def.control("ping_label")), "0", "terminal ping bound");
        eq(c.display(def.control("ticks_label")), "0", "terminal ticks bound");

        check(c.onClick(20, 100, 0), "terminal ping button click");
        eq(sink.events.get(0), "ping_btn|ping|", "terminal ping event");
        check(c.onClick(100, 100, 0), "terminal input focus");
        eq(c.focusedInput(), "status_input", "terminal input focused");
        eq(c.inputText(def.control("status_input")), "状态输入", "terminal input initial text");
        c.handleChar('!');
        check(c.handleKey(257), "terminal input commit");
        eq(sink.events.get(1), "status_input|set_status|状态输入!", "terminal set_status event with input value");

        Map<String, String> refreshed = map("power", "12", "powered", "online", "ticks", "5", "ping", "1",
                "status", "relay online", "heartbeat_token", "7", "refresh_token", "3", "last_ui_action", "ping", "boots", "1");
        c.refreshState(2, mainJson, refreshed);
        eq(c.display(def.control("status")), "relay online", "terminal refresh status");
        eq(c.display(def.control("powered_label")), "online", "terminal refresh powered");
        eq(c.display(def.control("ping_label")), "1", "terminal refresh ping");
        eq(c.display(def.control("ticks_label")), "5", "terminal refresh ticks");
        eq(c.display(def.control("power_label")), "12", "terminal refresh power");
        eq(c.display(def.control("boots_label")), "1", "terminal refresh boots");
        eq(c.effectFor(def.control("led")).alpha, 0.55f, "terminal led pulse trough at tick 0");
        for (int i = 0; i < 10; i++) c.tick();
        eq(c.effectFor(def.control("led")).alpha, 1.0f, "terminal led pulse peak at tick 10");
        for (int i = 0; i < 10; i++) c.tick();
        eq(c.effectFor(def.control("led")).alpha, 0.55f, "terminal led pulse period 20 ticks");
        check(c.effectFor(def.control("led")).dx == 0f, "terminal scanline does not offset controls");

        // w/h 优先于 width/height
        UiModel.ScreenDef both = UiParser.parse("{\"w\":300,\"width\":100,\"h\":150,\"height\":80,\"controls\":[]}");
        eq(both.width, 300, "w takes precedence over width");
        eq(both.height, 150, "h takes precedence over height");
        UiModel.ScreenDef onlyLong = UiParser.parse("{\"width\":280,\"height\":160,\"controls\":[]}");
        eq(onlyLong.width, 280, "width alias");
        eq(onlyLong.height, 160, "height alias");
    }
}
