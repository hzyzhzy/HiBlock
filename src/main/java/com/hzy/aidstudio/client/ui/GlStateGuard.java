package com.hzy.aidstudio.client.ui;

import java.util.Objects;

/**
 * HdTexturePainter 改动过的 GL 状态的纯 Java 快照/恢复封装（不引用 LWJGL）。
 * 真实 GL 调用由 {@link Ops} 适配器转发；普通 JVM 测试用假后端即可验证：
 * 捕获/恢复程序、VAO、VBO、活动纹理单元与三个 2D 数组纹理绑定、深度/剔除/混合开关，
 * 以及 <b>glBlendFunc 的四个因子</b>；任何异常路径都在 finally 里恢复全部已捕获状态。
 */
public final class GlStateGuard {
    private GlStateGuard() {}

    // OpenGL 枚举值（与 LWJGL GL11/13/14/15/20/30 常量一致，此处写常量以便纯 Java 测试）
    public static final int GL_CURRENT_PROGRAM = 0x8B8D;
    public static final int GL_VERTEX_ARRAY_BINDING = 0x85B5;
    public static final int GL_ARRAY_BUFFER_BINDING = 0x8894;
    public static final int GL_ACTIVE_TEXTURE = 0x84E0;
    public static final int GL_TEXTURE_BINDING_2D_ARRAY = 0x8C1D;
    public static final int GL_DEPTH_TEST = 0x0B71;
    public static final int GL_BLEND = 0x0BE2;
    public static final int GL_CULL_FACE = 0x0B44;
    public static final int GL_TEXTURE0 = 0x84C0;
    public static final int GL_TEXTURE1 = 0x84C1;
    public static final int GL_TEXTURE2 = 0x84C2;
    public static final int GL_BLEND_SRC_RGB = 0x80C9;
    public static final int GL_BLEND_DST_RGB = 0x80C8;
    public static final int GL_BLEND_SRC_ALPHA = 0x80CB;
    public static final int GL_BLEND_DST_ALPHA = 0x80CA;
    public static final int GL_SRC_ALPHA = 0x0302;
    public static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;

    /** GL 操作适配器；真实实现见 HdTexturePainter.LIVE_OPS。 */
    public interface Ops {
        int getInt(int pname);

        boolean isEnabled(int cap);

        void enable(int cap);

        void disable(int cap);

        void useProgram(int program);

        void bindVertexArray(int array);

        void bindArrayBuffer(int buffer);

        void activeTexture(int texture);

        void bindTexture2DArray(int texture);

        void blendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha);
    }

    @FunctionalInterface
    public interface DrawAction {
        void run();
    }

    public static final class SavedState {
        public final int program;
        public final int vertexArray;
        public final int arrayBuffer;
        public final int activeTexture;
        public final boolean depthTest;
        public final boolean blendEnabled;
        public final boolean cullFace;
        public final int blendSrcRgb;
        public final int blendDstRgb;
        public final int blendSrcAlpha;
        public final int blendDstAlpha;
        private final int[] arrayTextures;

        SavedState(int program, int vertexArray, int arrayBuffer, int activeTexture,
                   boolean depthTest, boolean blendEnabled, boolean cullFace,
                   int blendSrcRgb, int blendDstRgb, int blendSrcAlpha, int blendDstAlpha,
                   int[] arrayTextures) {
            this.program = program;
            this.vertexArray = vertexArray;
            this.arrayBuffer = arrayBuffer;
            this.activeTexture = activeTexture;
            this.depthTest = depthTest;
            this.blendEnabled = blendEnabled;
            this.cullFace = cullFace;
            this.blendSrcRgb = blendSrcRgb;
            this.blendDstRgb = blendDstRgb;
            this.blendSrcAlpha = blendSrcAlpha;
            this.blendDstAlpha = blendDstAlpha;
            this.arrayTextures = arrayTextures.clone();
        }

        /** unit 为 0..2（对应 GL_TEXTURE0..2）。 */
        public int arrayTexture(int unit) {
            return arrayTextures[unit];
        }

        public int[] arrayTextures() {
            return arrayTextures.clone();
        }
    }

    /** 捕获 HdTexturePainter 会改动的全部状态。探测纹理绑定临时切换的活动纹理单元在 finally 中切回。 */
    public static SavedState capture(Ops ops) {
        Objects.requireNonNull(ops, "ops");
        int program = ops.getInt(GL_CURRENT_PROGRAM);
        int vertexArray = ops.getInt(GL_VERTEX_ARRAY_BINDING);
        int arrayBuffer = ops.getInt(GL_ARRAY_BUFFER_BINDING);
        int activeTexture = ops.getInt(GL_ACTIVE_TEXTURE);
        boolean depthTest = ops.isEnabled(GL_DEPTH_TEST);
        boolean blendEnabled = ops.isEnabled(GL_BLEND);
        boolean cullFace = ops.isEnabled(GL_CULL_FACE);
        // glBlendFunc / glBlendFuncSeparate 的四个因子都要保存，不能只恢复混合开关
        int blendSrcRgb = ops.getInt(GL_BLEND_SRC_RGB);
        int blendDstRgb = ops.getInt(GL_BLEND_DST_RGB);
        int blendSrcAlpha = ops.getInt(GL_BLEND_SRC_ALPHA);
        int blendDstAlpha = ops.getInt(GL_BLEND_DST_ALPHA);
        int[] arrayTextures = new int[3];
        try {
            for (int unit = 0; unit < 3; unit++) {
                ops.activeTexture(GL_TEXTURE0 + unit);
                arrayTextures[unit] = ops.getInt(GL_TEXTURE_BINDING_2D_ARRAY);
            }
        } finally {
            ops.activeTexture(activeTexture);
        }
        return new SavedState(program, vertexArray, arrayBuffer, activeTexture, depthTest, blendEnabled, cullFace,
                blendSrcRgb, blendDstRgb, blendSrcAlpha, blendDstAlpha, arrayTextures);
    }

    /** 进入 HdTexturePainter 绘制状态：关深度/剔除、开混合、四因子 SRC_ALPHA/ONE_MINUS_SRC_ALPHA、绑程序与三张数组纹理。 */
    public static void enterDrawState(Ops ops, int programId, int albedoTexture, int normalTexture, int pbrTexture) {
        ops.disable(GL_DEPTH_TEST);
        ops.disable(GL_CULL_FACE);
        ops.enable(GL_BLEND);
        ops.blendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        ops.useProgram(programId);
        ops.activeTexture(GL_TEXTURE0);
        ops.bindTexture2DArray(albedoTexture);
        ops.activeTexture(GL_TEXTURE1);
        ops.bindTexture2DArray(normalTexture);
        ops.activeTexture(GL_TEXTURE2);
        ops.bindTexture2DArray(pbrTexture);
    }

    /**
     * 进入世界方块 HD 绘制状态：与 UI 不同，世界几何必须保持深度测试与背面剔除开启（按深度与地形/其它方块正确遮挡），
     * 混合用 SRC_ALPHA/ONE_MINUS_SRC_ALPHA（albedo.a=1 时不透明、半透明像素混合、alpha&lt;0.1 由片元 discard）。
     */
    public static void enterWorldDrawState(Ops ops, int programId, int albedoTexture, int normalTexture, int pbrTexture) {
        ops.enable(GL_DEPTH_TEST);
        ops.enable(GL_CULL_FACE);
        ops.enable(GL_BLEND);
        ops.blendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        ops.useProgram(programId);
        ops.activeTexture(GL_TEXTURE0);
        ops.bindTexture2DArray(albedoTexture);
        ops.activeTexture(GL_TEXTURE1);
        ops.bindTexture2DArray(normalTexture);
        ops.activeTexture(GL_TEXTURE2);
        ops.bindTexture2DArray(pbrTexture);
    }

    /**
     * 恢复捕获的全部状态。每一步单独 try/catch：某一步失败也继续恢复其余状态。
     *
     * @return 第一个恢复异常；全部成功返回 null
     */
    public static Throwable restore(Ops ops, SavedState state) {
        Objects.requireNonNull(ops, "ops");
        Objects.requireNonNull(state, "state");
        Throwable first = null;
        for (int unit = 0; unit < 3; unit++) {
            try {
                ops.activeTexture(GL_TEXTURE0 + unit);
                ops.bindTexture2DArray(state.arrayTexture(unit));
            } catch (Throwable t) {
                if (first == null) first = t;
            }
        }
        try {
            ops.activeTexture(state.activeTexture);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            ops.bindArrayBuffer(state.arrayBuffer);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            ops.bindVertexArray(state.vertexArray);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            ops.useProgram(state.program);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            ops.blendFuncSeparate(state.blendSrcRgb, state.blendDstRgb, state.blendSrcAlpha, state.blendDstAlpha);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            setEnabled(ops, GL_DEPTH_TEST, state.depthTest);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            setEnabled(ops, GL_BLEND, state.blendEnabled);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        try {
            setEnabled(ops, GL_CULL_FACE, state.cullFace);
        } catch (Throwable t) {
            if (first == null) first = t;
        }
        return first;
    }

    private static void setEnabled(Ops ops, int cap, boolean enabled) {
        if (enabled) ops.enable(cap);
        else ops.disable(cap);
    }

    /**
     * 捕获 → 进入绘制状态 → 执行 action → finally 恢复（action 或 enterDrawState 抛出也恢复）。
     * 若 action 成功但恢复失败抛出 IllegalStateException；若 action 失败且恢复也失败，把恢复异常 addSuppressed 到原异常。
     */
    public static void runWithSavedState(Ops ops, int programId, int albedoTexture, int normalTexture,
                                         int pbrTexture, DrawAction action) {
        run(ops, programId, albedoTexture, normalTexture, pbrTexture, false, action);
    }

    /** 世界方块 HD 版本：捕获→enterWorldDrawState→action→finally 恢复，语义同 {@link #runWithSavedState}。 */
    public static void runWorldWithSavedState(Ops ops, int programId, int albedoTexture, int normalTexture,
                                              int pbrTexture, DrawAction action) {
        run(ops, programId, albedoTexture, normalTexture, pbrTexture, true, action);
    }

    private static void run(Ops ops, int programId, int albedoTexture, int normalTexture, int pbrTexture,
                            boolean world, DrawAction action) {
        Objects.requireNonNull(ops, "ops");
        Objects.requireNonNull(action, "action");
        SavedState saved = capture(ops);
        Throwable actionFailure = null;
        try {
            if (world) enterWorldDrawState(ops, programId, albedoTexture, normalTexture, pbrTexture);
            else enterDrawState(ops, programId, albedoTexture, normalTexture, pbrTexture);
            action.run();
        } catch (RuntimeException | Error t) {
            actionFailure = t;
            throw t;
        } finally {
            Throwable restoreFailure = restore(ops, saved);
            if (restoreFailure != null) {
                if (actionFailure != null) actionFailure.addSuppressed(restoreFailure);
                else throw new IllegalStateException("GL 状态恢复失败", restoreFailure);
            }
        }
    }
}
