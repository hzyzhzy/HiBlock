package com.hzy.aidstudio.client.ui;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * {@link GlStateGuard.Ops} 的真实 LWJGL 适配器（仅客户端渲染线程）。世界方块 HD 与 UI HD 共用同一份转发，
 * 恢复逻辑仍全部在纯 Java 的 GlStateGuard 中，可用假后端测试。
 */
public final class LwjglGlOps implements GlStateGuard.Ops {
    public static final LwjglGlOps INSTANCE = new LwjglGlOps();

    private LwjglGlOps() {}

    @Override
    public int getInt(int pname) {
        return GL11.glGetInteger(pname);
    }

    @Override
    public boolean isEnabled(int cap) {
        return GL11.glIsEnabled(cap);
    }

    @Override
    public void enable(int cap) {
        GL11.glEnable(cap);
    }

    @Override
    public void disable(int cap) {
        GL11.glDisable(cap);
    }

    @Override
    public void useProgram(int program) {
        GL20.glUseProgram(program);
    }

    @Override
    public void bindVertexArray(int array) {
        GL30.glBindVertexArray(array);
    }

    @Override
    public void bindArrayBuffer(int buffer) {
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
    }

    @Override
    public void activeTexture(int texture) {
        GL13.glActiveTexture(texture);
    }

    @Override
    public void bindTexture2DArray(int texture) {
        GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, texture);
    }

    @Override
    public void blendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        GL14.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
    }
}
