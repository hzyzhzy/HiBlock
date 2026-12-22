package com.hzy.aidstudio.client.ui;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.client.texture.GpuSlot;
import com.hzy.aidstudio.client.texture.IndieTextureShaders;
import com.hzy.aidstudio.client.texture.TextureBinding;
import com.hzy.aidstudio.client.texture.TextureChannelRuntime;
import com.hzy.aidstudio.client.texture.TextureChannelType;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

/**
 * 界面里的高清图片只走 t8 的独立纹理通道：每帧调用 {@link TextureChannelRuntime#bindingFor(String)} 取绑定，
 * 把 {@link TextureBinding} 的三个 GL_TEXTURE_2D_ARRAY 槽位与层号交给 t8 的统一 GLSL（INDIE 参考着色器），
 * 直接用独立 GL program 画一个屏幕空间四边形。高清像素从不经过 TextureManager / 默认方块图集。
 *
 * <p>着色公式就是 t8 {@code FRAGMENT_SOURCE}：输出 albedo（含 emissive 与 AO 的简化混合），
 * 不做完整 PBR 光照，也没有实测过真实显卡驱动；编译失败或 GL 异常时返回 false 由调用方画占位框。
 *
 * <p>绘制前后改动的 GL 状态（程序、VAO、数组缓冲、活动纹理单元、三个数组纹理绑定、深度/剔除/混合开关与
 * 混合函数四因子）全部由 {@link GlStateGuard} 捕获并在 finally 中恢复；真实 GL 调用集中在 {@link LwjglGlOps}（与默认方块 HD 共用）。
 */
final class HdTexturePainter {
    private static final int FLOATS_PER_VERTEX = 11;
    private static int program = -1;
    private static int vao = -1;
    private static int vbo = -1;
    private static boolean broken;

    private HdTexturePainter() {}

    /**
     * 在 GuiGraphics 的 GUI 缩放像素坐标系里画一个矩形，uv 为 0..1 子矩形（v=0 为图像顶部）。
     * brightness 是界面动画的调光系数（0..1）；透明度来自 albedo 的 alpha 通道。
     */
    static boolean drawRect(String materialKey, float x, float y, float w, float h,
                            float u0, float v0, float u1, float v1,
                            int screenWidth, int screenHeight, float brightness) {
        if (broken || materialKey == null || materialKey.isEmpty() || w <= 0 || h <= 0
                || screenWidth <= 0 || screenHeight <= 0) return false;
        try {
            TextureBinding binding = TextureChannelRuntime.bindingFor(materialKey);
            if (binding == null) return false;
            GpuSlot albedo = binding.slot(TextureChannelType.ALBEDO);
            GpuSlot normal = binding.slot(TextureChannelType.NORMAL);
            GpuSlot pbr = binding.slot(TextureChannelType.PBR);
            if (albedo == null || normal == null || pbr == null
                    || albedo.texture() <= 0 || normal.texture() <= 0 || pbr.texture() <= 0) return false;
            if (!ensureProgram()) return false;
            float bright = Math.max(0f, Math.min(1f, brightness));

            float x0 = x / screenWidth * 2f - 1f;
            float x1 = (x + w) / screenWidth * 2f - 1f;
            float y0 = 1f - y / screenHeight * 2f;
            float y1 = 1f - (y + h) / screenHeight * 2f;
            float[] verts = new float[6 * FLOATS_PER_VERTEX];
            int at = 0;
            at = put(verts, at, x0, y0, u0, v0, bright);
            at = put(verts, at, x0, y1, u0, v1, bright);
            at = put(verts, at, x1, y1, u1, v1, bright);
            at = put(verts, at, x0, y0, u0, v0, bright);
            at = put(verts, at, x1, y1, u1, v1, bright);
            put(verts, at, x1, y0, u1, v0, bright);

            final int prog = program;
            final int vaoId = vao;
            final int vboId = vbo;
            final int albedoTex = albedo.texture();
            final int normalTex = normal.texture();
            final int pbrTex = pbr.texture();
            final int albedoLayer = albedo.layer();
            final int normalLayer = normal.layer();
            final int pbrLayer = pbr.layer();

            // enterDrawState 与 draw 内的绑定都在保护范围内；draw 或进入状态时抛异常，finally 仍恢复全部状态
            GlStateGuard.runWithSavedState(LwjglGlOps.INSTANCE, prog, albedoTex, normalTex, pbrTex, () -> {
                GL30.glBindVertexArray(vaoId);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);

                float[] identity = {1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f};
                GL20.glUniformMatrix4fv(uniform(IndieTextureShaders.VERTEX_UNIFORM_MODEL_VIEW), false, identity);
                GL20.glUniformMatrix4fv(uniform(IndieTextureShaders.VERTEX_UNIFORM_PROJECTION), false, identity);
                GL20.glUniform1i(uniform(IndieTextureShaders.UNIFORM_ALBEDO_ARRAY), 0);
                GL20.glUniform1i(uniform(IndieTextureShaders.UNIFORM_NORMAL_ARRAY), 1);
                GL20.glUniform1i(uniform(IndieTextureShaders.UNIFORM_PBR_ARRAY), 2);
                GL20.glUniform3f(uniform(IndieTextureShaders.UNIFORM_LAYER), albedoLayer, normalLayer, pbrLayer);
                GL20.glUniform4f(uniform(IndieTextureShaders.UNIFORM_UV_RECT), u0, v0, u1 - u0, v1 - v0);
                GL20.glUniform1i(uniform(IndieTextureShaders.UNIFORM_ALPHA_MODE), 2);

                FloatBuffer buffer = BufferUtils.createFloatBuffer(verts.length);
                buffer.put(verts).flip();
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, GL15.GL_DYNAMIC_DRAW);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            });
            return true;
        } catch (Throwable t) {
            AIStudio.LOGGER.warn("aidstudio 高清图片绘制失败（{}），降级为占位框", materialKey, t);
            return false;
        }
    }

    private static int put(float[] out, int at, float x, float y, float u, float v, float brightness) {
        out[at++] = x;
        out[at++] = y;
        out[at++] = 0f;
        out[at++] = brightness;
        out[at++] = brightness;
        out[at++] = brightness;
        out[at++] = 1f;
        out[at++] = u;
        out[at++] = v;
        out[at++] = 1f;
        out[at++] = 1f;
        return at;
    }

    private static int uniform(String name) {
        return GL20.glGetUniformLocation(program, name);
    }

    private static boolean ensureProgram() {
        if (program != -1) return true;
        if (broken) return false;
        int vs = 0;
        int fs = 0;
        int prevVao = 0;
        int prevArrayBuffer = 0;
        boolean bindingsSaved = false;
        try {
            vs = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
            GL20.glShaderSource(vs, IndieTextureShaders.VERTEX_SOURCE);
            GL20.glCompileShader(vs);
            if (GL20.glGetShaderi(vs, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException("vertex shader: " + GL20.glGetShaderInfoLog(vs, 1024));
            }
            fs = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
            GL20.glShaderSource(fs, IndieTextureShaders.FRAGMENT_SOURCE);
            GL20.glCompileShader(fs);
            if (GL20.glGetShaderi(fs, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException("fragment shader: " + GL20.glGetShaderInfoLog(fs, 1024));
            }
            int prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vs);
            GL20.glAttachShader(prog, fs);
            GL20.glBindAttribLocation(prog, 0, "Position");
            GL20.glBindAttribLocation(prog, 1, "Color");
            GL20.glBindAttribLocation(prog, 2, "UV0");
            GL20.glBindAttribLocation(prog, 3, "UV2");
            GL20.glLinkProgram(prog);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                String log = GL20.glGetProgramInfoLog(prog, 1024);
                GL20.glDeleteProgram(prog);
                throw new IllegalStateException("link: " + log);
            }
            GL20.glDetachShader(prog, vs);
            GL20.glDetachShader(prog, fs);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            vs = 0;
            fs = 0;

            // 首次建 VAO/VBO 也会临时绑定；保存旧绑定并在 finally 还原，初始化失败同样不泄漏绑定状态
            prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            prevArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            bindingsSaved = true;
            int newVao = GL30.glGenVertexArrays();
            int newVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(newVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, newVbo);
            int stride = FLOATS_PER_VERTEX * Float.BYTES;
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0L);
            GL20.glEnableVertexAttribArray(1);
            GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, stride, 3L * Float.BYTES);
            GL20.glEnableVertexAttribArray(2);
            GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, stride, 7L * Float.BYTES);
            GL20.glEnableVertexAttribArray(3);
            GL20.glVertexAttribPointer(3, 2, GL11.GL_FLOAT, false, stride, 9L * Float.BYTES);
            program = prog;
            vao = newVao;
            vbo = newVbo;
            return true;
        } catch (Throwable t) {
            AIStudio.LOGGER.warn("aidstudio 高清图片着色器不可用，HD 图片将显示占位框", t);
            if (vs != 0) GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
            broken = true;
            return false;
        } finally {
            if (bindingsSaved) {
                try {
                    GL30.glBindVertexArray(prevVao);
                } catch (Throwable ignored) {
                }
                try {
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuffer);
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
