package com.hzy.aidstudio.program;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** t11 hardening checks: shared per-event step budget and pure UI event policy helpers. */
public final class ProgramHardeningTest {
    private static int total = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        total++;
        if (condition) System.out.println("PASS " + name);
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static final class Host implements ProgramHost {
        final List<String> errors = new ArrayList<>();
        final List<String> events = new ArrayList<>();

        public void message(ProgramContext ctx, String text) { events.add("message:" + text); }
        public void title(ProgramContext ctx, String t, String s) { }
        public void sound(ProgramContext ctx, String id, float v, float p) { }
        public void particle(ProgramContext ctx, String id, int n, double x, double y, double z) { }
        public void openUi(ProgramContext ctx, String uiId) { }
        public void refreshUi(ProgramContext ctx) { }
        public void closeUi(ProgramContext ctx) { }
        public boolean placeOwn(ProgramContext ctx, String ref, int dx, int dy, int dz) { return false; }
        public boolean setOwnBlock(ProgramContext ctx, String ref, int dx, int dy, int dz) { return false; }
        public boolean launchProjectile(ProgramContext ctx, String type, double vx, double vy, double vz) { return false; }
        public void onError(ProgramContext ctx, String message) { errors.add(message); }
    }

    private static String pairSteps(int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (out.length() > 0) out.append(',');
            out.append("[\"const\",1],[\"drop\"]");
        }
        return out.toString();
    }

    private static String handler(String var, int pairs) {
        String body = pairSteps(pairs);
        return "{\"on\":\"use\",\"do\":[[\"const\",1],[\"store\",\"" + var + "\"]" + (body.isEmpty() ? "" : "," + body) + "]}";
    }

    private static String program(String handlers) {
        return "{\"schema\":\"aidstudio.program/1\",\"id\":\"step_budget_test\",\"why\":\"shared event budget regression test\","
                + "\"vars\":{\"a\":0,\"b\":0,\"c\":0,\"d\":0},\"handlers\":[" + handlers + "]}";
    }

    public static void main(String[] args) {
        testSharedStepBudget();
        testUiEventSanitizerAndLogEscape();
        testUiRateLimiter();
        System.out.println("SUMMARY total=" + total + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testSharedStepBudget() {
        // Handler instruction counts: H1 202, H2 200, H3 200, H4 2 (each <= 256; total 604 <= 1024).
        // H1+H2 consume 402 steps. H3 needs 200 but only 110 remain in the shared 512-step event budget,
        // so H3 must fail and roll back; H4 must never run. The old per-handler budget would pass all four.
        String json = program(handler("a", 100) + "," + handler("b", 99) + "," + handler("c", 99) + "," + handler("d", 0));
        ProgramDef def = ProgramCodec.parse(json);
        check("budget program parses with 4 handlers and 604 instructions", def.handlers.get("use").size() == 4 && def.totalInstructions == 604);
        ProgramState state = ProgramState.initial(def);
        Host host = new Host();
        ProgramVm.execute(def, state, "use", Map.of(), host, 0);
        check("handlers within shared budget keep their state", state.get("a").number() == 1 && state.get("b").number() == 1);
        check("third handler exceeding shared budget rolls back", state.get("c").number() == 0);
        check("handler after budget exhaustion is not executed", state.get("d").number() == 0);
        check("exactly one budget error recorded with 512 wording", host.errors.size() == 1 && host.errors.get(0).contains("预算") && host.errors.get(0).contains("512"));

        // Same shapes each individually taking <= 200 steps now fail as an event, not per handler.
        String single = program(handler("a", 100));
        ProgramDef singleDef = ProgramCodec.parse(single);
        ProgramState singleState = ProgramState.initial(singleDef);
        Host singleHost = new Host();
        ProgramVm.execute(singleDef, singleState, "use", Map.of(), singleHost, 0);
        check("single handler within 512 still succeeds", singleState.get("a").number() == 1 && singleHost.errors.isEmpty());

        // Error text from a malicious UI value is escaped before reaching the host/log boundary.
        String hostile = "{\"schema\":\"aidstudio.program/1\",\"id\":\"hardening_ui\",\"why\":\"escape UI values in errors\","
                + "\"vars\":{},\"handlers\":[{\"on\":\"ui\",\"do\":[[\"event\",\"value\"],[\"to_int\"],[\"drop\"]]}]}";
        ProgramDef hostileDef = ProgramCodec.parse(hostile);
        Host hostileHost = new Host();
        ProgramVm.execute(hostileDef, ProgramState.initial(hostileDef), "ui", Map.of("value", "1\nFAKE LOG\r\u0000"), hostileHost, 0);
        check("VM error message has no raw newline/CR/control", hostileHost.errors.size() == 1
                && hostileHost.errors.get(0).indexOf('\n') < 0 && hostileHost.errors.get(0).indexOf('\r') < 0 && hostileHost.errors.get(0).indexOf('\u0000') < 0);
        check("VM error shows escaped newline marker", hostileHost.errors.size() == 1 && hostileHost.errors.get(0).contains("\\nFAKE LOG"));
    }

    private static void testUiEventSanitizerAndLogEscape() {
        check("cleanText strips ASCII controls but keeps printable ASCII/Chinese",
                "abctUVde中".equals(UiEventPolicy.cleanText("abc\ntU\rV\tde\u0000\u001f\u007f中")));
        check("cleanText handles null and empty", "".equals(UiEventPolicy.cleanText(null)) && "".equals(UiEventPolicy.cleanText("")));
        check("cleanText keeps spaces and symbols", "a b!#中".equals(UiEventPolicy.cleanText("a b!#中")));
        String escaped = UiEventPolicy.escapeForLog("line1\nline2\r\t\u0000end");
        check("escapeForLog escapes CR/LF/TAB/NUL", escaped.equals("line1\\nline2\\r\\t\\u0000end"));
        check("escapeForLog emits no raw ASCII controls", escaped.chars().noneMatch(c -> c < 0x20 || c == 0x7F));
        String again = UiEventPolicy.escapeForLog(escaped);
        check("escapeForLog is idempotent for already escaped text", again.equals(escaped));
        String longText = "x".repeat(300) + "\n" + "y".repeat(300);
        String truncated = UiEventPolicy.escapeForLog(longText, UiEventPolicy.LOG_MAX_CHARS);
        check("escapeForLog truncates within limit plus ellipsis and never leaks newline",
                truncated.length() <= UiEventPolicy.LOG_MAX_CHARS + 1 && truncated.endsWith("…") && truncated.indexOf('\n') < 0);
        check("escapeForLog default handles null", "".equals(UiEventPolicy.escapeForLog(null)));
        String boundary = "a".repeat(UiEventPolicy.LOG_MAX_CHARS - 1) + "\nZZZ";
        String boundaryOut = UiEventPolicy.escapeForLog(boundary);
        check("escapeForLog never appends partial escaped newline past limit", boundaryOut.indexOf('\n') < 0 && boundaryOut.length() <= UiEventPolicy.LOG_MAX_CHARS + 2);
    }

    private static void testUiRateLimiter() {
        UiEventPolicy.RateLimiter limiter = new UiEventPolicy.RateLimiter();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        int accepted = 0;
        for (int i = 0; i < UiEventPolicy.RATE_BURST; i++) if (limiter.tryAcquire(alice, 100L)) accepted++;
        check("burst accepts exactly capacity 8 at same tick", accepted == UiEventPolicy.RATE_BURST);
        check("ninth and tenth spam events are dropped", !limiter.tryAcquire(alice, 100L) && !limiter.tryAcquire(alice, 101L));
        check("other player has an independent bucket", limiter.tryAcquire(bob, 101L));
        check("no token before a full 4-tick refill interval", !limiter.tryAcquire(alice, 103L));
        check("one token refilled at 4 ticks", limiter.tryAcquire(alice, 104L) && !limiter.tryAcquire(alice, 104L));
        check("clock moving backwards grants no free token", !limiter.tryAcquire(alice, 50L));
        check("token available again 4 ticks later", limiter.tryAcquire(alice, 54L));
        // Drain, then verify idle refill caps at burst capacity.
        long t = 200L;
        for (int i = 0; i < UiEventPolicy.RATE_BURST; i++) limiter.tryAcquire(alice, t);
        check("exhausted burst after idle refill", !limiter.tryAcquire(alice, t));
        long later = t + 1000L;
        int refilledBurst = 0;
        for (int i = 0; i < UiEventPolicy.RATE_BURST + 2; i++) if (limiter.tryAcquire(alice, later)) refilledBurst++;
        check("refill is capped at capacity 8", refilledBurst == UiEventPolicy.RATE_BURST);
        limiter.remove(alice);
        check("remove resets a player's bucket", limiter.tryAcquire(alice, later + 1L));
        limiter.clear();
        check("clear resets all buckets and null id is rejected", !limiter.tryAcquire(null, 0L) && limiter.tryAcquire(alice, 1L));
    }
}
