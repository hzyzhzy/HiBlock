package com.hzy.aidstudio.program;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dependency-free self-test for the sandboxed program kernel (run with plain java, no Minecraft bootstrap). */
public final class ProgramEngineTest {
    private static int total = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        total++;
        if (condition) {
            System.out.println("PASS " + name);
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void expectDefinitionRejected(String name, String json) {
        try {
            ProgramCodec.parse(json);
            check(name, false);
        } catch (ProgramException expected) {
            check(name, true);
        } catch (RuntimeException wrong) {
            System.out.println("  unexpected " + wrong);
            check(name, false);
        }
    }

    private static Map<String, String> params(String... pairs) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
        return out;
    }

    private static String header(String id, String vars, String handlers, String extra) {
        return "{\"schema\":\"aidstudio.program/1\",\"id\":\"" + id + "\",\"why\":\"security self test program\",\"vars\":{" + vars + "},\"handlers\":[" + handlers + "]" + extra + "}";
    }

    private static final class RecordingHost implements ProgramHost {
        final List<String> messages = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        final List<String> sounds = new ArrayList<>();
        final List<String> particles = new ArrayList<>();
        final List<String> ui = new ArrayList<>();
        final List<String> changes = new ArrayList<>();
        final List<String> projectiles = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        boolean allowPlace = true;
        boolean allowProjectile = true;

        @Override public void message(ProgramContext ctx, String text) { messages.add(text); }
        @Override public void title(ProgramContext ctx, String title, String subtitle) { titles.add(title + "|" + subtitle); }
        @Override public void sound(ProgramContext ctx, String id, float volume, float pitch) { sounds.add(id + "|" + volume + "|" + pitch); }
        @Override public void particle(ProgramContext ctx, String id, int count, double dx, double dy, double dz) { particles.add(id + "|" + count + "|" + dx + "|" + dy + "|" + dz); }
        @Override public void openUi(ProgramContext ctx, String uiId) { ui.add("open|" + uiId); }
        @Override public void refreshUi(ProgramContext ctx) { ui.add("refresh"); }
        @Override public void closeUi(ProgramContext ctx) { ui.add("close"); }
        @Override public boolean placeOwn(ProgramContext ctx, String ref, int dx, int dy, int dz) {
            if (!allowPlace) return false;
            changes.add("place|" + ref + "|" + dx + "|" + dy + "|" + dz);
            return true;
        }
        @Override public boolean setOwnBlock(ProgramContext ctx, String ref, int dx, int dy, int dz) {
            if (!allowPlace) return false;
            changes.add("set|" + ref + "|" + dx + "|" + dy + "|" + dz);
            return true;
        }
        @Override public boolean launchProjectile(ProgramContext ctx, String type, double vx, double vy, double vz) {
            if (!allowProjectile) return false;
            projectiles.add(type + "|" + vx + "|" + vy + "|" + vz);
            return true;
        }
        @Override public void onError(ProgramContext ctx, String message) { errors.add(message); }
    }

    public static void main(String[] args) {
        BuiltinActions.install();
        testDefinitionWhitelist();
        testArithmeticBranchingAndState();
        testRuntimeAbortsRollback();
        testActionWhitelistAndBounds();
        testExtensionRegistry();
        testTimers();
        testStatePersistenceAndSnapshots();
        testScreens();
        System.out.println("SUMMARY total=" + total + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testDefinitionWhitelist() {
        String good = header("good_prog", "a:0,b:\"x\"", "{\"on\":\"use\",\"do\":[[\"load\",\"a\"],[\"drop\"]]}", "");
        check("valid v1 program parses", ProgramCodec.parse(good).handlers.containsKey("use"));
        expectDefinitionRejected("missing schema", "{\"id\":\"bad_prog\",\"why\":\"security self test\",\"handlers\":[{\"on\":\"use\",\"do\":[[\"halt\"]]}]}");
        expectDefinitionRejected("unsupported schema version", good.replace("aidstudio.program/1", "aidstudio.program/2"));
        expectDefinitionRejected("unknown top-level field rejected", good.replace("\"vars\"", "\"code\":\"java.lang.Runtime.getRuntime()\",\"vars\""));
        expectDefinitionRejected("top-level eval field rejected", good.replace("\"vars\"", "\"eval\":\"1\",\"vars\""));
        expectDefinitionRejected("missing why rejected", good.replace("\"why\":\"security self test program\",", ""));
        expectDefinitionRejected("short why rejected", good.replace("security self test program", "short"));
        expectDefinitionRejected("invalid program id rejected", good.replace("\"good_prog\"", "\"Bad-Id\""));
        expectDefinitionRejected("unknown handler field", good.replace("\"do\":", "\"script\":\"x\",\"do\":"));
        expectDefinitionRejected("unknown event rejected", good.replace("\"on\":\"use\"", "\"on\":\"chat\""));
        expectDefinitionRejected("empty handler rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[]"));
        expectDefinitionRejected("unknown opcode eval rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"eval\",\"1\"]]"));
        expectDefinitionRejected("unknown opcode js rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"js\",\"alert(1)\"]]"));
        expectDefinitionRejected("unknown opcode call rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"call\",\"0\"]]"));
        expectDefinitionRejected("unknown opcode import rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"import\",\"os\"]]"));
        expectDefinitionRejected("wrong operand count rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"load\",\"a\",\"b\"]]"));
        expectDefinitionRejected("undeclared variable rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"load\",\"missing\"],[\"drop\"]]"));
        expectDefinitionRejected("unknown event parameter rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"event\",\"password\"],[\"drop\"]]"));
        expectDefinitionRejected("jump out of bounds rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"jmp\",99]]"));
        expectDefinitionRejected("negative jump rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"jz\",-1]]"));
        expectDefinitionRejected("unregistered action rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"act\",\"run_command\",0]]"));
        expectDefinitionRejected("action arity mismatch rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"const\",\"x\"],[\"act\",\"message\",2]]"));
        expectDefinitionRejected("unknown action with eval name rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"act\",\"system.eval\",0]]"));
        expectDefinitionRejected("schedule zero delay rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"schedule\",0],[\"drop\"]]"));
        expectDefinitionRejected("schedule over max delay rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"schedule\",72001],[\"drop\"]]"));
        expectDefinitionRejected("schedule overlong tag rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"schedule\",10,\"has space\"],[\"drop\"]]"));
        expectDefinitionRejected("overlong string constant rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"const\",\"" + "x".repeat(161) + "\"],[\"drop\"]]"));
        expectDefinitionRejected("decimal const rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"const\",1.5],[\"drop\"]]"));
        expectDefinitionRejected("bool const rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[\"const\",true],[\"drop\"]]"));
        expectDefinitionRejected("non-string opcode rejected", good.replace("[[\"load\",\"a\"],[\"drop\"]]", "[[1,2]]"));
        expectDefinitionRejected("malformed json rejected", "{not json");
        expectDefinitionRejected("non-object root rejected", "[1,2,3]");
        StringBuilder manyVars = new StringBuilder();
        for (int i = 0; i < 17; i++) manyVars.append(i == 0 ? "" : ",").append("v").append(i).append(":0");
        expectDefinitionRejected("too many vars rejected", header("many_vars", manyVars.toString(), "{\"on\":\"use\",\"do\":[[\"halt\"]]}", ""));
        StringBuilder manyOps = new StringBuilder();
        for (int i = 0; i < 257; i++) manyOps.append(i == 0 ? "" : ",").append("[\"halt\"]");
        expectDefinitionRejected("too many instructions per handler rejected", header("many_ops", "", "{\"on\":\"use\",\"do\":[" + manyOps + "]}", ""));
        expectDefinitionRejected("overlong json rejected", header("big_json", "", "{\"on\":\"use\",\"do\":[[\"drop\"]]}", "".repeat(1)).replace("security self test program", "security " + "x".repeat(16400)));
    }

    private static void testArithmeticBranchingAndState() {
        // acc = (2 + 3) * 4 - 6 / 2 = 17; message = "n=17"
        String json = header("arith_prog", "acc:0,msg:\"\"", "{\"on\":\"use\",\"do\":["
                + "[\"const\",2],[\"const\",3],[\"add\"],[\"const\",4],[\"mul\"],[\"const\",6],[\"const\",2],[\"div\"],[\"sub\"],[\"store\",\"acc\"],"
                + "[\"const\",\"n=\"],[\"load\",\"acc\"],[\"cat\"],[\"store\",\"msg\"],[\"load\",\"msg\"],[\"act\",\"message\",1]]}", "");
        ProgramDef def = ProgramCodec.parse(json);
        ProgramState state = ProgramState.initial(def);
        RecordingHost host = new RecordingHost();
        ProgramVm.execute(def, state, "use", null, host, 0);
        check("arithmetic precedence result", state.get("acc").number() == 17);
        check("string cat stored", "n=17".equals(state.get("msg").text()));
        check("message action receives state text", host.messages.equals(List.of("n=17")));
        check("no errors on happy path", host.errors.isEmpty());

        // loop i from 0 to 5
        String loop = header("loop_prog", "i:0,res:0", "{\"on\":\"use\",\"do\":["
                + "[\"const\",0],[\"store\",\"i\"],"
                + "[\"load\",\"i\"],[\"const\",5],[\"lt\"],[\"jz\",11],"
                + "[\"load\",\"i\"],[\"const\",1],[\"add\"],[\"store\",\"i\"],[\"jmp\",2],"
                + "[\"load\",\"i\"],[\"store\",\"res\"],"
                + "[\"const\",\"done\"],[\"load\",\"res\"],[\"cat\"],[\"act\",\"message\",1]]}", "");
        ProgramDef loopDef = ProgramCodec.parse(loop);
        ProgramState loopState = ProgramState.initial(loopDef);
        RecordingHost loopHost = new RecordingHost();
        ProgramVm.execute(loopDef, loopState, "use", null, loopHost, 0);
        check("bounded loop computes i=5", loopState.get("i").number() == 5 && loopState.get("res").number() == 5);
        check("loop message result", loopHost.messages.equals(List.of("done5")));
        check("loop no errors", loopHost.errors.isEmpty());

        // if/else based on event param
        String branch = header("branch_prog", "mode:\"off\"", "{\"on\":\"ui\",\"do\":["
                + "[\"event\",\"value\"],[\"const\",\"1\"],[\"eq\"],[\"jz\",7],"
                + "[\"const\",\"on\"],[\"store\",\"mode\"],[\"jmp\",9],"
                + "[\"const\",\"off\"],[\"store\",\"mode\"],"
                + "[\"load\",\"mode\"],[\"act\",\"message\",1]]}", "");
        ProgramDef branchDef = ProgramCodec.parse(branch);
        ProgramState branchState = ProgramState.initial(branchDef);
        RecordingHost branchHost = new RecordingHost();
        ProgramVm.execute(branchDef, branchState, "ui", params("value", "1"), branchHost, 0);
        check("branch true stores on", "on".equals(branchState.get("mode").text()) && branchHost.messages.equals(List.of("on")));
        ProgramVm.execute(branchDef, branchState, "ui", params("value", "0"), branchHost, 0);
        check("branch false stores off", "off".equals(branchState.get("mode").text()) && branchHost.messages.equals(List.of("on", "off")));

        // typed string cast + comparisons + logic + mod/neg/dup
        String math = header("math_prog", "a:0,b:0,c:0,txt:\"\"", "{\"on\":\"ui\",\"do\":["
                + "[\"const\",-7],[\"const\",3],[\"mod\"],[\"store\",\"a\"],"
                + "[\"const\",7],[\"neg\"],[\"const\",2],[\"mul\"],[\"store\",\"b\"],"
                + "[\"event\",\"value\"],[\"to_int\"],[\"dup\"],[\"const\",9],[\"gt\"],[\"const\",9],[\"eq\"],[\"or\"],[\"store\",\"c\"]]}", "");
        ProgramDef mathDef = ProgramCodec.parse(math);
        ProgramState mathState = ProgramState.initial(mathDef);
        RecordingHost mathHost = new RecordingHost();
        ProgramVm.execute(mathDef, mathState, "ui", params("value", "10"), mathHost, 0);
        check("mod negative and neg/mul values", mathState.get("a").number() == -1 && mathState.get("b").number() == -14);
        check("to_int + dup + compare + logic", mathState.get("c").number() == 1 && mathHost.errors.isEmpty());

        // handler order and independent handlers
        String multi = header("multi_prog", "x:0", "{\"on\":\"use\",\"do\":[[\"const\",1],[\"store\",\"x\"],[\"const\",\"a\"],[\"act\",\"message\",1]]},"
                + "{\"on\":\"use\",\"do\":[[\"load\",\"x\"],[\"const\",1],[\"add\"],[\"store\",\"x\"],[\"const\",\"b\"],[\"act\",\"message\",1]]}", "");
        ProgramDef multiDef = ProgramCodec.parse(multi);
        ProgramState multiState = ProgramState.initial(multiDef);
        RecordingHost multiHost = new RecordingHost();
        ProgramVm.execute(multiDef, multiState, "use", null, multiHost, 0);
        check("multiple handlers run in order", multiHost.messages.equals(List.of("a", "b")) && multiState.get("x").number() == 2);
        check("unregistered event returns false without action", !ProgramVm.execute(multiDef, multiState, "attack", null, multiHost, 0));
    }

    private static void testRuntimeAbortsRollback() {
        // infinite loop bounded by step budget and state rolled back
        ProgramDef infinite = ProgramCodec.parse(header("infinite_loop", "x:1", "{\"on\":\"use\",\"do\":[[\"const\",99],[\"store\",\"x\"],[\"jmp\",2]]}", ""));
        ProgramState st = ProgramState.initial(infinite);
        RecordingHost host = new RecordingHost();
        long start = System.nanoTime();
        ProgramVm.execute(infinite, st, "use", null, host, 0);
        long millis = (System.nanoTime() - start) / 1_000_000;
        check("infinite loop terminates by step budget", host.errors.size() == 1 && host.errors.get(0).contains("预算") && st.get("x").number() == 1);
        check("infinite loop is fast (<100ms)", millis < 100);

        // stack overflow
        StringBuilder pushes = new StringBuilder();
        for (int i = 0; i < 34; i++) pushes.append(i == 0 ? "" : ",").append("[\"const\",1]");
        ProgramDef overflow = ProgramCodec.parse(header("stack_overflow", "", "{\"on\":\"use\",\"do\":[" + pushes + "]}", ""));
        RecordingHost h1 = new RecordingHost();
        ProgramVm.execute(overflow, ProgramState.initial(overflow), "use", null, h1, 0);
        check("stack overflow aborted", h1.errors.size() == 1 && h1.errors.get(0).contains("栈溢出"));

        // stack underflow
        ProgramDef underflow = ProgramCodec.parse(header("stack_underflow", "", "{\"on\":\"use\",\"do\":[[\"drop\"]]}", ""));
        RecordingHost h2 = new RecordingHost();
        ProgramVm.execute(underflow, ProgramState.initial(underflow), "use", null, h2, 0);
        check("stack underflow aborted", h2.errors.size() == 1 && h2.errors.get(0).contains("栈下溢"));

        // divide by zero rollback
        ProgramDef divzero = ProgramCodec.parse(header("div_zero", "x:5", "{\"on\":\"use\",\"do\":[[\"const\",9],[\"store\",\"x\"],[\"const\",4],[\"const\",0],[\"div\"],[\"drop\"]]}", ""));
        ProgramState dz = ProgramState.initial(divzero);
        RecordingHost h3 = new RecordingHost();
        ProgramVm.execute(divzero, dz, "use", null, h3, 0);
        check("division by zero aborts and rolls back state", h3.errors.size() == 1 && h3.errors.get(0).contains("除数为 0") && dz.get("x").number() == 5);

        // type mismatch store
        ProgramDef typed = ProgramCodec.parse(header("typed_store", "n:3,s:\"\"", "{\"on\":\"use\",\"do\":[[\"const\",\"str\"],[\"store\",\"n\"]]}", ""));
        ProgramState ts = ProgramState.initial(typed);
        RecordingHost h4 = new RecordingHost();
        ProgramVm.execute(typed, ts, "use", null, h4, 0);
        check("type mismatch store rejected and rolled back", h4.errors.size() == 1 && ts.get("n").number() == 3);

        // string concatenation over limit rollback
        String big = "a".repeat(100);
        ProgramDef concat = ProgramCodec.parse(header("concat_over", "s:\"init\"", "{\"on\":\"use\",\"do\":[[\"const\",\"" + big + "\"],[\"const\",\"" + big + "\"],[\"cat\"],[\"store\",\"s\"]]}", ""));
        ProgramState cs = ProgramState.initial(concat);
        RecordingHost h5 = new RecordingHost();
        ProgramVm.execute(concat, cs, "use", null, h5, 0);
        check("overlong string cat aborted and rolled back", h5.errors.size() == 1 && "init".equals(cs.get("s").text()));

        // handler 1 success survives handler 2 failure
        ProgramDef two = ProgramCodec.parse(header("two_handlers", "x:0,y:0", "{\"on\":\"use\",\"do\":[[\"const\",2],[\"store\",\"x\"],[\"schedule\",10,\"keep\"],[\"drop\"]]},"
                + "{\"on\":\"use\",\"do\":[[\"const\",7],[\"store\",\"y\"],[\"const\",1],[\"const\",0],[\"mod\"]]}", ""));
        ProgramState tw = ProgramState.initial(two);
        RecordingHost h6 = new RecordingHost();
        ProgramVm.execute(two, tw, "use", null, h6, 0);
        check("failed handler rolls back only its own changes", tw.get("x").number() == 2 && tw.get("y").number() == 0 && tw.timers().size() == 1);

        // to_int invalid aborted
        ProgramDef toint = ProgramCodec.parse(header("to_int_bad", "", "{\"on\":\"ui\",\"do\":[[\"event\",\"value\"],[\"to_int\"],[\"drop\"]]}", ""));
        RecordingHost h7 = new RecordingHost();
        ProgramVm.execute(toint, ProgramState.initial(toint), "ui", params("value", "12abc"), h7, 0);
        check("to_int invalid text aborted", h7.errors.size() == 1 && h7.errors.get(0).contains("to_int"));

        // unknown event params are dropped, long params clipped
        ProgramDef events = ProgramCodec.parse(header("events_prog", "s:\"\"", "{\"on\":\"use\",\"do\":[[\"event\",\"player\"],[\"store\",\"s\"],[\"load\",\"s\"],[\"act\",\"message\",1]]}", ""));
        ProgramState ev = ProgramState.initial(events);
        RecordingHost h8 = new RecordingHost();
        ProgramVm.execute(events, ev, "use", params("player", "P".repeat(300), "secret", "leak"), h8, 0);
        check("event params sanitized to 160 chars and unknown keys dropped", ev.get("s").text().length() == 160 && !h8.messages.get(0).contains("secret"));
    }

    private static void testActionWhitelistAndBounds() {
        String all = header("all_actions", "count:0,msg:\"\"", "{\"on\":\"use\",\"do\":["
                + "[\"load\",\"count\"],[\"const\",1],[\"add\"],[\"store\",\"count\"],[\"const\",\"count=\"],[\"load\",\"count\"],[\"cat\"],[\"store\",\"msg\"],"
                + "[\"load\",\"msg\"],[\"act\",\"message\",1],"
                + "[\"const\",\"标题\"],[\"const\",\"副标题\"],[\"act\",\"title\",2],"
                + "[\"const\",\"minecraft:block.bell.use\"],[\"const\",1],[\"const\",2],[\"act\",\"sound\",3],"
                + "[\"const\",\"minecraft:flame\"],[\"const\",8],[\"const\",0],[\"const\",0],[\"const\",0],[\"act\",\"particle\",5],"
                + "[\"const\",\"main\"],[\"act\",\"open_ui\",1],[\"act\",\"refresh_ui\",0],[\"act\",\"close_ui\",0],"
                + "[\"const\",\"material_2:slab\"],[\"const\",1],[\"const\",0],[\"const\",0],[\"act\",\"place_own\",4],"
                + "[\"const\",\"material_2:full\"],[\"const\",0],[\"const\",1],[\"const\",0],[\"act\",\"set_own_block\",4],"
                + "[\"const\",\"minecraft:arrow\"],[\"const\",0],[\"const\",1],[\"const\",0],[\"act\",\"launch_projectile\",4]]}", "");
        ProgramDef def = ProgramCodec.parse(all);
        ProgramState st = ProgramState.initial(def);
        RecordingHost host = new RecordingHost();
        ProgramVm.execute(def, st, "use", null, host, 0);
        check("all builtin actions successful without errors", host.errors.isEmpty());
        check("message action", host.messages.equals(List.of("count=1")) && st.get("count").number() == 1);
        check("title action", host.titles.equals(List.of("标题|副标题")));
        check("sound action args/order", host.sounds.equals(List.of("minecraft:block.bell.use|1.0|2.0")));
        check("particle action args/order", host.particles.equals(List.of("minecraft:flame|8|0.0|0.0|0.0")));
        check("ui actions order", host.ui.equals(List.of("open|main", "refresh", "close")));
        check("place_own and set_own_block args/order", host.changes.equals(List.of("place|material_2:slab|1|0|0", "set|material_2:full|0|1|0")));
        check("launch_projectile args/order", host.projectiles.equals(List.of("minecraft:arrow|0.0|1.0|0.0")));

        // action arg rejection + rollback
        ProgramDef badVol = ProgramCodec.parse(header("bad_volume", "x:0", "{\"on\":\"use\",\"do\":[[\"const\",1],[\"store\",\"x\"],[\"const\",\"minecraft:block.bell.use\"],[\"const\",5],[\"const\",1],[\"act\",\"sound\",3]]}", ""));
        ProgramState bv = ProgramState.initial(badVol);
        RecordingHost bh = new RecordingHost();
        ProgramVm.execute(badVol, bv, "use", null, bh, 0);
        check("sound volume bound rejects and rolls back", bh.errors.size() == 1 && bh.errors.get(0).contains("volume") && bh.sounds.isEmpty() && bv.get("x").number() == 0);

        ProgramDef badUi = ProgramCodec.parse(header("bad_ui", "", "{\"on\":\"use\",\"do\":[[\"const\",\"../Main\"],[\"act\",\"open_ui\",1]]}", ""));
        RecordingHost bu = new RecordingHost();
        ProgramVm.execute(badUi, ProgramState.initial(badUi), "use", null, bu, 0);
        check("open_ui uiId syntax rejects", bu.errors.size() == 1 && bu.ui.isEmpty());

        ProgramDef badPlace = ProgramCodec.parse(header("bad_place", "", "{\"on\":\"use\",\"do\":[[\"const\",\"material_2:wall\"],[\"const\",0],[\"const\",0],[\"const\",0],[\"act\",\"place_own\",4]]}", ""));
        RecordingHost bp = new RecordingHost();
        ProgramVm.execute(badPlace, ProgramState.initial(badPlace), "use", null, bp, 0);
        check("place_own rejects invalid design ref/self offset", bp.errors.size() == 1 && bp.changes.isEmpty());

        ProgramDef tooFar = ProgramCodec.parse(header("too_far", "", "{\"on\":\"use\",\"do\":[[\"const\",\"material_2:full\"],[\"const\",2],[\"const\",2],[\"const\",2],[\"act\",\"place_own\",4]]}", ""));
        RecordingHost tf = new RecordingHost();
        ProgramVm.execute(tooFar, ProgramState.initial(tooFar), "use", null, tf, 0);
        check("place_own rejects offset beyond radius", tf.errors.size() == 1 && tf.changes.isEmpty());

        ProgramDef tooFast = ProgramCodec.parse(header("too_fast", "", "{\"on\":\"use\",\"do\":[[\"const\",\"minecraft:arrow\"],[\"const\",3],[\"const\",3],[\"const\",0],[\"act\",\"launch_projectile\",4]]}", ""));
        RecordingHost tfa = new RecordingHost();
        ProgramVm.execute(tooFast, ProgramState.initial(tooFast), "use", null, tfa, 0);
        check("launch_projectile rejects velocity beyond bounds", tfa.errors.size() == 1 && tfa.projectiles.isEmpty());

        RecordingHost denyHost = new RecordingHost();
        denyHost.allowPlace = false;
        ProgramDef denied = ProgramCodec.parse(header("denied_place", "", "{\"on\":\"use\",\"do\":[[\"const\",\"material_2:full\"],[\"const\",1],[\"const\",0],[\"const\",0],[\"act\",\"place_own\",4]]}", ""));
        ProgramVm.execute(denied, ProgramState.initial(denied), "use", null, denyHost, 0);
        check("host denial surfaces as runtime error", denyHost.errors.size() == 1 && denyHost.errors.get(0).contains("place_own 被宿主拒绝"));

        RecordingHost denyProj = new RecordingHost();
        denyProj.allowProjectile = false;
        ProgramDef denyLaunch = ProgramCodec.parse(header("denied_launch", "", "{\"on\":\"use\",\"do\":[[\"const\",\"minecraft:tnt\"],[\"const\",0],[\"const\",1],[\"const\",0],[\"act\",\"launch_projectile\",4]]}", ""));
        ProgramVm.execute(denyLaunch, ProgramState.initial(denyLaunch), "use", null, denyProj, 0);
        check("launch_projectile host whitelist denial errors", denyProj.errors.size() == 1 && denyProj.projectiles.isEmpty());

        // message text is data only (never interpreted as command/code)
        ProgramDef literal = ProgramCodec.parse(header("literal", "", "{\"on\":\"use\",\"do\":[[\"const\",\"$(rm -rf /) ; /op @a\"],[\"act\",\"message\",1]]}", ""));
        RecordingHost lh = new RecordingHost();
        ProgramVm.execute(literal, ProgramState.initial(literal), "use", null, lh, 0);
        check("command-like text stays literal message data", lh.messages.size() == 1 && lh.messages.get(0).equals("$(rm -rf /) ; /op @a") && lh.errors.isEmpty());
    }

    private static void testExtensionRegistry() {
        String usesCustom = header("custom_action", "n:0", "{\"on\":\"use\",\"do\":[[\"const\",41],[\"act\",\"test_ping\",1]]}", "");
        expectDefinitionRejected("custom action unusable before registration", usesCustom);
        List<String> received = new ArrayList<>();
        ActionRegistry.register("test_ping", 1, (ctx, args) -> {
            received.add(args.get(0).display());
            ctx.host.message(ctx, "pong:" + args.get(0).display());
        });
        ProgramDef def = ProgramCodec.parse(usesCustom);
        RecordingHost host = new RecordingHost();
        ProgramVm.execute(def, ProgramState.initial(def), "use", null, host, 0);
        check("registered extension action executes", received.equals(List.of("41")) && host.messages.equals(List.of("pong:41")));
        boolean duplicateRejected = false;
        try {
            ActionRegistry.register("test_ping", 1, (ctx, args) -> { });
        } catch (ProgramException e) {
            duplicateRejected = true;
        }
        check("duplicate action registration rejected", duplicateRejected);
        expectDefinitionRejected("custom action wrong arity rejected", usesCustom.replace("[\"act\",\"test_ping\",1]", "[\"act\",\"test_ping\",2]"));
    }

    private static void testTimers() {
        String json = header("timer_prog", "tok:0,fired:0", "{\"on\":\"use\",\"do\":[[\"schedule\",20,\"a\"],[\"store\",\"tok\"]]},"
                + "{\"on\":\"timer\",\"do\":[[\"load\",\"fired\"],[\"const\",1],[\"add\"],[\"store\",\"fired\"],[\"const\",\"timer:\"],[\"load\",\"fired\"],[\"cat\"],[\"act\",\"message\",1]]}", "");
        ProgramDef def = ProgramCodec.parse(json);
        ProgramState st = ProgramState.initial(def);
        RecordingHost host = new RecordingHost();
        ProgramVm.execute(def, st, "use", null, host, 100);
        check("schedule pushes token and stores fireAt", st.get("tok").number() == 1 && st.timers().size() == 1 && st.timers().get(0).fireAt() == 120);
        check("cancelled/non-due timer does not fire", st.takeDue(119).isEmpty());
        List<ProgramState.Timer> due = st.takeDue(120);
        check("timer due at exact tick once", due.size() == 1 && due.get(0).id() == 1 && due.get(0).tag().equals("a") && st.timers().isEmpty());
        ProgramVm.execute(def, st, "timer", params("token", "1", "tag", "a"), host, 120);
        check("timer event updates state and message", st.get("fired").number() == 1 && host.messages.equals(List.of("timer:1")));

        String cancelJson = header("cancel_prog", "tok1:0,tok2:0", "{\"on\":\"use\",\"do\":["
                + "[\"schedule\",10,\"a\"],[\"store\",\"tok1\"],[\"schedule\",30,\"b\"],[\"store\",\"tok2\"],"
                + "[\"load\",\"tok1\"],[\"cancel\"]]}", "");
        ProgramDef cancelDef = ProgramCodec.parse(cancelJson);
        ProgramState cs = ProgramState.initial(cancelDef);
        RecordingHost ch = new RecordingHost();
        ProgramVm.execute(cancelDef, cs, "use", null, ch, 200);
        check("cancel removes only matching token", cs.timers().size() == 1 && cs.timers().get(0).tag().equals("b") && cs.timers().get(0).fireAt() == 230 && cs.get("tok2").number() == 2 && ch.errors.isEmpty());
        check("cancelled timer never becomes due", cs.takeDue(210).isEmpty());
        check("remaining timer still fires", cs.takeDue(230).size() == 1);

        String cancelAll = header("cancel_all_prog", "tok:0", "{\"on\":\"use\",\"do\":[[\"schedule\",10,\"a\"],[\"store\",\"tok\"],[\"schedule\",20,\"b\"],[\"drop\"],[\"cancel_all\"]]}", "");
        ProgramDef ca = ProgramCodec.parse(cancelAll);
        ProgramState cas = ProgramState.initial(ca);
        ProgramVm.execute(ca, cas, "use", null, new RecordingHost(), 0);
        check("cancel_all clears pending timers", cas.timers().isEmpty());

        StringBuilder nine = new StringBuilder();
        for (int i = 0; i < 9; i++) nine.append(i == 0 ? "" : ",").append("[\"schedule\",5,\"t\"],[\"drop\"]");
        ProgramDef overflow = ProgramCodec.parse(header("timer_overflow", "x:0", "{\"on\":\"use\",\"do\":[[" + "\"const\",1],[\"store\",\"x\"]" + (nine.length() > 0 ? "," + nine : "") + "]}", ""));
        ProgramState os = ProgramState.initial(overflow);
        RecordingHost oh = new RecordingHost();
        ProgramVm.execute(overflow, os, "use", null, oh, 0);
        check("ninth pending timer rejected and all rolled back", oh.errors.size() == 1 && oh.errors.get(0).contains("待触发定时器已达上限") && os.timers().isEmpty() && os.get("x").number() == 0);

        ProgramState direct = new ProgramState();
        ProgramDef empty = ProgramCodec.parse(header("direct_state", "", "{\"on\":\"use\",\"do\":[[\"halt\"]]}", ""));
        direct.reconcile(empty);
        for (int i = 0; i < 8; i++) direct.schedule(0, 10, "t" + i);
        boolean ninthRejected = false;
        try {
            direct.schedule(0, 10, "t8");
        } catch (ProgramException e) {
            ninthRejected = true;
        }
        check("state enforces max timer count directly", ninthRejected && direct.timers().size() == 8);
    }

    private static void testStatePersistenceAndSnapshots() {
        ProgramDef def = ProgramCodec.parse(header("state_prog", "n:2,s:\"ab\",tok:0", "{\"on\":\"use\",\"do\":[[\"const\",9],[\"store\",\"n\"],[\"const\",\"hello\"],[\"store\",\"s\"],[\"schedule\",5,\"x\"],[\"store\",\"tok\"]]}", ""));
        ProgramState a = ProgramState.initial(def);
        ProgramVm.execute(def, a, "use", null, new RecordingHost(), 50);
        ProgramState b = a.copy();
        ProgramVm.execute(def, a, "use", null, new RecordingHost(), 50);
        check("instances have independent copies", a.get("n").number() == 9 && b.get("n").number() == 9 && a.timers().size() == 2 && b.timers().size() == 1 && a.nextTimerId() != b.nextTimerId());
        Map<String, String> snap = a.snapshot();
        check("snapshot contains stringified vars only", snap.get("n").equals("9") && snap.get("s").equals("hello") && snap.get("tok").equals("2") && !snap.containsKey("timers"));
        ProgramState c = new ProgramState();
        c.loadRaw(Map.of("n", Value.of(42), "ghost", Value.of("x")), List.of(new ProgramState.Timer(5, 999, new String(new char[40]).replace('\0', 't')), new ProgramState.Timer(0, 1, "bad")), 0);
        check("loadRaw sanitizes ids/tag and next token", c.timers().size() == 1 && c.timers().get(0).tag().length() == 32 && c.nextTimerId() == 6);
        c.reconcile(def);
        check("reconcile resets missing/typed vars and drops stale names", c.get("n").number() == 42 && c.get("s").text().equals("ab") && c.vars().size() == 3 && c.get("tok").number() == 0);
        c.set("n", Value.of(7));
        ProgramState backup = c.copy();
        c.set("n", Value.of(100));
        c.restoreFrom(backup);
        check("restoreFrom restores vars/timers/token", c.get("n").number() == 7 && c.nextTimerId() == 6 && c.timers().size() == 1);
        boolean longStringRejected = false;
        try {
            Value.of("z".repeat(161));
        } catch (ProgramException e) {
            longStringRejected = true;
        }
        check("Value rejects strings beyond 160 chars", longStringRejected);
    }

    private static void testScreens() {
        String okScreen = header("screen_prog", "count:0", "{\"on\":\"use\",\"do\":[[\"const\",\"main\"],[\"act\",\"open_ui\",1]]}",
                ",\"screens\":{\"main\":{\"title\":\"控制台\",\"controls\":[{\"id\":\"inc\",\"type\":\"button\",\"text\":\"+1\",\"x\":8,\"y\":8,\"action\":\"inc\",\"bind\":\"count\"}]}}");
        ProgramDef def = ProgramCodec.parse(okScreen);
        check("valid screen stored as raw JSON keyed by uiId", def.screens.containsKey("main") && def.screens.get("main").contains("\"controls\"") && def.screens.get("main").contains("\"bind\":\"count\""));
        check("withRevision preserves screens", def.withRevision(2).screens.equals(def.screens) && def.withRevision(2).revision == 2);

        String base = header("screen_bad", "", "{\"on\":\"use\",\"do\":[[\"halt\"]]}", ",\"screens\":SCREENS}");
        expectDefinitionRejected("screens must be object", base.replace("SCREENS", "\"not-object\""));
        expectDefinitionRejected("screen value must be object not code string", base.replace("SCREENS", "{\"main\":\"alert(1)\"}"));
        expectDefinitionRejected("invalid uiId rejected", base.replace("SCREENS", "{\"Main UI\":{\"title\":\"x\"}}"));
        expectDefinitionRejected("unknown UI key rejected", base.replace("SCREENS", "{\"main\":{\"title\":\"x\",\"bad key\":1}}"));
        expectDefinitionRejected("denied script key rejected", base.replace("SCREENS", "{\"main\":{\"title\":\"x\",\"script\":\"alert(1)\"}}"));
        expectDefinitionRejected("denied command key rejected", base.replace("SCREENS", "{\"main\":{\"title\":\"x\",\"command\":\"/op @a\"}}"));
        expectDefinitionRejected("denied url key rejected", base.replace("SCREENS", "{\"main\":{\"title\":\"x\",\"url\":\"http://example.com\"}}"));
        expectDefinitionRejected("denied __proto__ key rejected", base.replace("SCREENS", "{\"main\":{\"__proto__\":{\"x\":1}}}"));
        expectDefinitionRejected("UI null value rejected", base.replace("SCREENS", "{\"main\":{\"title\":null}}"));
        expectDefinitionRejected("UI string over 160 rejected", base.replace("SCREENS", "{\"main\":{\"title\":\"" + "x".repeat(161) + "\"}}"));
        expectDefinitionRejected("UI array over 32 rejected", base.replace("SCREENS", "{\"main\":{\"items\":[" + "1,".repeat(32) + "1]}}"));
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 10; i++) deep.append("{\"a\":");
        deep.append("1");
        for (int i = 0; i < 10; i++) deep.append("}");
        expectDefinitionRejected("UI nesting depth over 8 rejected", base.replace("SCREENS", "{\"main\":" + deep + "}"));
        StringBuilder many = new StringBuilder("{\"main\":{\"x\":[");
        for (int i = 0; i < 32; i++) {
            if (i > 0) many.append(',');
            many.append('[');
            for (int j = 0; j < 32; j++) many.append(j == 0 ? "1" : ",1");
            many.append(']');
        }
        many.append("]}}");
        expectDefinitionRejected("UI node count over 512 rejected", base.replace("SCREENS", many.toString()));
        StringBuilder nineScreens = new StringBuilder("{");
        for (int i = 0; i < 9; i++) nineScreens.append(i == 0 ? "" : ",").append("\"ui").append(i).append("\":{\"title\":\"x\"}");
        nineScreens.append("}");
        expectDefinitionRejected("more than 8 screens rejected", base.replace("SCREENS", nineScreens.toString()));
        expectDefinitionRejected("screen JSON over 4096 chars rejected", base.replace("SCREENS", "{\"main\":{\"items\":[" + "\"" + "y".repeat(120) + "\",".repeat(34) + "\"end\"]}}"));
        // open_ui existence check is enforced by the authoritative host (see ProgramHost.openUi); syntax is checked by the action
        check("screens are absent when omitted", ProgramCodec.parse(header("no_screen", "", "{\"on\":\"use\",\"do\":[[\"halt\"]]}", "")).screens.isEmpty());
    }
}
