package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 纯 JVM 测试 GlStateGuard：假 GL 后端记录所有状态，验证捕获不泄漏活动纹理，
 * 正常/action 抛异常/enterDrawState 抛异常时都在 finally 恢复全部状态（含 glBlendFunc 四因子），
 * 以及某一步恢复失败不阻止其余状态恢复与异常抑制关系。
 */
public final class GlStateGuardTest {
    private static int pass;
    private static int fail;

    private static void check(boolean ok, String label) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL " + label);
        }
    }

    private static final class FakeOps implements GlStateGuard.Ops {
        int program;
        int vao;
        int arrayBuffer;
        int activeTexture;
        boolean depth;
        boolean blend;
        boolean cull;
        int srcRgb;
        int dstRgb;
        int srcAlpha;
        int dstAlpha;
        final int[] tex = new int[3];
        final List<String> log = new ArrayList<>();
        Predicate<String> failWhen = label -> false;

        private void event(String label) {
            log.add(label);
            if (failWhen.test(label)) throw new IllegalStateException("injected: " + label);
        }

        private int unit() {
            if (activeTexture == GlStateGuard.GL_TEXTURE0) return 0;
            if (activeTexture == GlStateGuard.GL_TEXTURE1) return 1;
            if (activeTexture == GlStateGuard.GL_TEXTURE2) return 2;
            return -1;
        }

        @Override
        public int getInt(int pname) {
            event("getInt:" + pname);
            return switch (pname) {
                case GlStateGuard.GL_CURRENT_PROGRAM -> program;
                case GlStateGuard.GL_VERTEX_ARRAY_BINDING -> vao;
                case GlStateGuard.GL_ARRAY_BUFFER_BINDING -> arrayBuffer;
                case GlStateGuard.GL_ACTIVE_TEXTURE -> activeTexture;
                case GlStateGuard.GL_BLEND_SRC_RGB -> srcRgb;
                case GlStateGuard.GL_BLEND_DST_RGB -> dstRgb;
                case GlStateGuard.GL_BLEND_SRC_ALPHA -> srcAlpha;
                case GlStateGuard.GL_BLEND_DST_ALPHA -> dstAlpha;
                case GlStateGuard.GL_TEXTURE_BINDING_2D_ARRAY -> {
                    int u = unit();
                    if (u < 0) throw new IllegalStateException("probe on unknown unit");
                    yield tex[u];
                }
                default -> throw new IllegalArgumentException("unexpected pname " + pname);
            };
        }

        @Override
        public boolean isEnabled(int cap) {
            event("isEnabled:" + cap);
            return switch (cap) {
                case GlStateGuard.GL_DEPTH_TEST -> depth;
                case GlStateGuard.GL_BLEND -> blend;
                case GlStateGuard.GL_CULL_FACE -> cull;
                default -> throw new IllegalArgumentException("unexpected cap " + cap);
            };
        }

        @Override
        public void enable(int cap) {
            event("enable:" + cap);
            if (cap == GlStateGuard.GL_DEPTH_TEST) depth = true;
            else if (cap == GlStateGuard.GL_BLEND) blend = true;
            else if (cap == GlStateGuard.GL_CULL_FACE) cull = true;
            else throw new IllegalArgumentException("unexpected enable " + cap);
        }

        @Override
        public void disable(int cap) {
            event("disable:" + cap);
            if (cap == GlStateGuard.GL_DEPTH_TEST) depth = false;
            else if (cap == GlStateGuard.GL_BLEND) blend = false;
            else if (cap == GlStateGuard.GL_CULL_FACE) cull = false;
            else throw new IllegalArgumentException("unexpected disable " + cap);
        }

        @Override
        public void useProgram(int next) {
            event("useProgram:" + next);
            program = next;
        }

        @Override
        public void bindVertexArray(int array) {
            event("bindVao:" + array);
            vao = array;
        }

        @Override
        public void bindArrayBuffer(int buffer) {
            event("bindBuffer:" + buffer);
            arrayBuffer = buffer;
        }

        @Override
        public void activeTexture(int texture) {
            event("activeTexture:" + texture);
            activeTexture = texture;
        }

        @Override
        public void bindTexture2DArray(int texture) {
            event("bindTex:" + texture);
            int u = unit();
            if (u < 0) throw new IllegalStateException("bind on unknown unit");
            tex[u] = texture;
        }

        @Override
        public void blendFuncSeparate(int sRgb, int dRgb, int sAlpha, int dAlpha) {
            event("blendFunc:" + sRgb + "," + dRgb + "," + sAlpha + "," + dAlpha);
            srcRgb = sRgb;
            dstRgb = dRgb;
            srcAlpha = sAlpha;
            dstAlpha = dAlpha;
        }

        String snapshot() {
            return "program=" + program + ";vao=" + vao + ";arrayBuffer=" + arrayBuffer + ";active=" + activeTexture
                    + ";depth=" + depth + ";blend=" + blend + ";cull=" + cull
                    + ";blendFunc=" + srcRgb + "/" + dstRgb + "/" + srcAlpha + "/" + dstAlpha
                    + ";tex=" + tex[0] + "/" + tex[1] + "/" + tex[2];
        }
    }

    private static FakeOps seeded() {
        FakeOps ops = new FakeOps();
        ops.program = 77;
        ops.vao = 31;
        ops.arrayBuffer = 45;
        ops.activeTexture = GlStateGuard.GL_TEXTURE1;
        ops.depth = true;
        ops.blend = false;
        ops.cull = true;
        ops.srcRgb = 0x1111;
        ops.dstRgb = 0x2222;
        ops.srcAlpha = 0x3333;
        ops.dstAlpha = 0x4444;
        ops.tex[0] = 101;
        ops.tex[1] = 102;
        ops.tex[2] = 103;
        return ops;
    }

    public static void main(String[] args) {
        testConstants();
        testCapture();
        testSuccessRestoresEverything();
        testActionExceptionStillRestores();
        testEnterStateExceptionStillRestores();
        testRestoreContinuesAfterSingleFailure();
        testActionAndRestoreFailureSuppressed();
        testCaptureExceptionRestoresActiveTexture();
        testWorldDrawStateRestores();
        testWorldDrawStateRestoresDisabledFlags();
        testWorldDrawStateExceptionRestores();
        System.out.println("SUMMARY pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    private static void testConstants() {
        // 与 LWJGL 3.3.1 GL11/13/14/15/20/30 常量数值一致（javap -constants 核对）
        check(GlStateGuard.GL_CURRENT_PROGRAM == 35725, "GL_CURRENT_PROGRAM");
        check(GlStateGuard.GL_VERTEX_ARRAY_BINDING == 34229, "GL_VERTEX_ARRAY_BINDING");
        check(GlStateGuard.GL_ARRAY_BUFFER_BINDING == 34964, "GL_ARRAY_BUFFER_BINDING");
        check(GlStateGuard.GL_ACTIVE_TEXTURE == 34016, "GL_ACTIVE_TEXTURE");
        check(GlStateGuard.GL_TEXTURE_BINDING_2D_ARRAY == 35869, "GL_TEXTURE_BINDING_2D_ARRAY");
        check(GlStateGuard.GL_BLEND_DST_RGB == 32968, "GL_BLEND_DST_RGB");
        check(GlStateGuard.GL_BLEND_SRC_RGB == 32969, "GL_BLEND_SRC_RGB");
        check(GlStateGuard.GL_BLEND_DST_ALPHA == 32970, "GL_BLEND_DST_ALPHA");
        check(GlStateGuard.GL_BLEND_SRC_ALPHA == 32971, "GL_BLEND_SRC_ALPHA");
        check(GlStateGuard.GL_TEXTURE0 == 33984 && GlStateGuard.GL_TEXTURE1 == 33985 && GlStateGuard.GL_TEXTURE2 == 33986, "GL_TEXTURE0..2");
    }

    private static void testCapture() {
        FakeOps ops = seeded();
        String before = ops.snapshot();
        GlStateGuard.SavedState saved = GlStateGuard.capture(ops);
        check(ops.snapshot().equals(before), "capture leaves GL state unchanged (active texture restored)");
        check(ops.log.get(ops.log.size() - 1).equals("activeTexture:" + GlStateGuard.GL_TEXTURE1), "capture ends by re-activating previous texture unit");
        check(saved.program == 77 && saved.vertexArray == 31 && saved.arrayBuffer == 45, "captured program/vao/buffer");
        check(saved.activeTexture == GlStateGuard.GL_TEXTURE1, "captured active texture");
        check(saved.depthTest && !saved.blendEnabled && saved.cullFace, "captured enable bits");
        check(saved.blendSrcRgb == 0x1111 && saved.blendDstRgb == 0x2222 && saved.blendSrcAlpha == 0x3333 && saved.blendDstAlpha == 0x4444,
                "captured all four blend factors");
        check(saved.arrayTexture(0) == 101 && saved.arrayTexture(1) == 102 && saved.arrayTexture(2) == 103, "captured three array texture bindings");
    }

    private static void testSuccessRestoresEverything() {
        FakeOps ops = seeded();
        String before = ops.snapshot();
        String[] inside = new String[1];
        GlStateGuard.runWithSavedState(ops, 900, 201, 202, 203, () -> {
            inside[0] = ops.snapshot();
            // 模拟 draw 阶段继续改绑定/混合函数
            ops.bindVertexArray(555);
            ops.bindArrayBuffer(666);
            ops.activeTexture(GlStateGuard.GL_TEXTURE0);
            ops.bindTexture2DArray(999);
            ops.blendFuncSeparate(1, 2, 3, 4);
        });
        String expectedInside = "program=900;vao=31;arrayBuffer=45;active=33986;depth=false;blend=true;cull=false;"
                + "blendFunc=770/771/770/771;tex=201/202/203";
        check(expectedInside.equals(inside[0]), "enterDrawState sets program/blend/enable bits/three textures; got " + inside[0]);
        check(ops.snapshot().equals(before), "all GL state restored after successful draw; got " + ops.snapshot() + " want " + before);
        boolean blendRestoredAfter = ops.log.lastIndexOf("blendFunc:4369,8738,13107,17476") > ops.log.indexOf("blendFunc:770,771,770,771");
        check(blendRestoredAfter, "saved blend function restored after draw-time blend function");
    }

    private static void testActionExceptionStillRestores() {
        FakeOps ops = seeded();
        String before = ops.snapshot();
        RuntimeException thrown = null;
        try {
            GlStateGuard.runWithSavedState(ops, 900, 201, 202, 203, () -> {
                ops.bindVertexArray(555);
                ops.blendFuncSeparate(9, 9, 9, 9);
                throw new IllegalStateException("draw boom");
            });
        } catch (RuntimeException e) {
            thrown = e;
        }
        check(thrown != null && "draw boom".equals(thrown.getMessage()), "action exception propagated unchanged");
        check(ops.snapshot().equals(before), "all GL state restored in finally when action throws; got " + ops.snapshot());
    }

    private static void testEnterStateExceptionStillRestores() {
        FakeOps ops = seeded();
        ops.failWhen = label -> label.equals("bindTex:202");
        String before = ops.snapshot();
        boolean[] actionRan = {false};
        RuntimeException thrown = null;
        try {
            GlStateGuard.runWithSavedState(ops, 900, 201, 202, 203, () -> actionRan[0] = true);
        } catch (RuntimeException e) {
            thrown = e;
        }
        check(thrown != null && thrown.getMessage().contains("injected: bindTex:202"), "enterDrawState failure propagated");
        check(!actionRan[0], "action not executed after enterDrawState failure");
        ops.failWhen = label -> false;
        String after = ops.snapshot();
        // enter 时：depth/cull 已关、blend 已开、blendFuncSeparate 已改、program=900、unit0 已绑 201、unit1 失败；finally 必须全部还原
        check(after.equals(before), "all state restored when enterDrawState throws midway; got " + after);
    }

    private static void testRestoreContinuesAfterSingleFailure() {
        FakeOps ops = seeded();
        String before = ops.snapshot();
        ops.failWhen = label -> label.equals("bindTex:102");
        RuntimeException thrown = null;
        try {
            GlStateGuard.runWithSavedState(ops, 900, 201, 202, 203, () -> {
                ops.bindVertexArray(555);
                ops.blendFuncSeparate(1, 2, 3, 4);
            });
        } catch (RuntimeException e) {
            thrown = e;
        }
        check(thrown != null && thrown.getMessage().equals("GL 状态恢复失败") && thrown.getCause() != null
                && thrown.getCause().getMessage().contains("injected: bindTex:102"), "restore failure surfaced when action succeeded");
        ops.failWhen = label -> false;
        // unit0=101 恢复成功；unit1 的 bindTex 失败（保持 draw 值 202）；unit2 的 103 仍必须被恢复
        check(ops.tex[0] == 101, "unit0 texture restored before failing unit");
        check(ops.tex[2] == 103, "unit2 texture restored even though unit1 restore failed");
        check(ops.activeTexture == GlStateGuard.GL_TEXTURE1, "active texture restored despite earlier bind failure");
        check(ops.program == 77 && ops.vao == 31 && ops.arrayBuffer == 45, "program/vao/buffer restored after step failure");
        check(ops.srcRgb == 0x1111 && ops.dstRgb == 0x2222 && ops.srcAlpha == 0x3333 && ops.dstAlpha == 0x4444, "blend factors restored after step failure");
        check(ops.depth && !ops.blend && ops.cull, "enable bits restored after step failure");
        check(!ops.snapshot().equals(before), "only the injected failing texture slot differs from pre-state");
    }

    private static void testActionAndRestoreFailureSuppressed() {
        FakeOps ops = seeded();
        // 只在恢复时（原始因子 4369,...）让 blendFuncSeparate 失败；enter 时是 770/771... 不失败
        ops.failWhen = label -> label.startsWith("blendFunc:4369,");
        IllegalStateException thrown = null;
        try {
            GlStateGuard.runWithSavedState(ops, 900, 201, 202, 203, () -> {
                throw new IllegalStateException("draw boom");
            });
        } catch (IllegalStateException e) {
            thrown = e;
        }
        check(thrown != null && "draw boom".equals(thrown.getMessage()), "original action exception preserved");
        check(thrown != null && thrown.getSuppressed().length == 1
                && thrown.getSuppressed()[0].getMessage().contains("injected: blendFunc:4369"), "restore failure attached as suppressed");
        ops.failWhen = label -> false;
        check(ops.program == 77 && ops.vao == 31 && ops.arrayBuffer == 45, "program/vao/buffer restored despite action+restore failures");
        check(ops.tex[0] == 101 && ops.tex[1] == 102 && ops.tex[2] == 103 && ops.activeTexture == GlStateGuard.GL_TEXTURE1, "textures restored despite action+restore failures");
        check(ops.depth && !ops.blend && ops.cull, "enable bits restored despite action+restore failures");
    }

    private static void testCaptureExceptionRestoresActiveTexture() {
        FakeOps ops = seeded();
        ops.failWhen = label -> label.equals("getInt:" + GlStateGuard.GL_TEXTURE_BINDING_2D_ARRAY);
        RuntimeException thrown = null;
        try {
            GlStateGuard.capture(ops);
        } catch (RuntimeException e) {
            thrown = e;
        }
        check(thrown != null && thrown.getMessage().contains("injected"), "capture failure propagated");
        ops.failWhen = label -> false;
        check(ops.activeTexture == GlStateGuard.GL_TEXTURE1, "capture finally restores active texture when probing throws");
        check(ops.log.get(ops.log.size() - 1).equals("activeTexture:" + GlStateGuard.GL_TEXTURE1), "last capture call re-activates original unit");
    }

    private static void testWorldDrawStateRestores() {
        FakeOps ops = seeded();
        String before = ops.snapshot();
        String[] inside = new String[1];
        GlStateGuard.runWorldWithSavedState(ops, 900, 201, 202, 203, () -> {
            inside[0] = ops.snapshot();
            ops.blendFuncSeparate(1, 2, 3, 4);
            ops.useProgram(5);
        });
        String expectedInside = "program=900;vao=31;arrayBuffer=45;active=33986;depth=true;blend=true;cull=true;"
                + "blendFunc=770/771/770/771;tex=201/202/203";
        check(expectedInside.equals(inside[0]), "world enter keeps depth+cull enabled and binds three array layers; got " + inside[0]);
        check(ops.snapshot().equals(before), "world draw restores program/blend funcs/depth/cull/textures to pre-state; got " + ops.snapshot());
        check(ops.log.lastIndexOf("blendFunc:4369,8738,13107,17476") > ops.log.indexOf("blendFunc:770,771,770,771"),
                "world draw restores saved blend factors");
    }

    private static void testWorldDrawStateRestoresDisabledFlags() {
        FakeOps ops = seeded();
        ops.depth = false;
        ops.cull = false;
        ops.blend = true;
        ops.activeTexture = GlStateGuard.GL_TEXTURE0;
        String before = ops.snapshot();
        GlStateGuard.runWorldWithSavedState(ops, 900, 201, 202, 203, () -> {
            check(ops.depth && ops.cull && ops.blend, "world draw forces depth/cull/blend on regardless of pre-state");
        });
        String expectedAfter = "program=77;vao=31;arrayBuffer=45;active=33984;depth=false;blend=true;cull=false;"
                + "blendFunc=4369/8738/13107/17476;tex=101/102/103";
        check(expectedAfter.equals(ops.snapshot()), "flags previously off are restored to off after world draw; got " + ops.snapshot());
        check(ops.snapshot().equals(before), "world draw snapshot equality");
    }

    private static void testWorldDrawStateExceptionRestores() {
        FakeOps ops = seeded();
        String before = ops.snapshot();
        RuntimeException thrown = null;
        try {
            GlStateGuard.runWorldWithSavedState(ops, 900, 201, 202, 203, () -> {
                ops.blendFuncSeparate(9, 9, 9, 9);
                ops.enable(GlStateGuard.GL_CULL_FACE);
                throw new IllegalStateException("world draw boom");
            });
        } catch (RuntimeException e) {
            thrown = e;
        }
        check(thrown != null && "world draw boom".equals(thrown.getMessage()), "world action exception propagated");
        check(ops.snapshot().equals(before), "world draw exception still restores all GL state including blend funcs");
    }
}
