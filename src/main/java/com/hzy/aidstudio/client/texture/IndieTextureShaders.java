package com.hzy.aidstudio.client.texture;

/**
 * 统一自定义贴图着色器的采样约定与 GLSL 参考源码。
 *
 * <p>所有材质共用同一个着色程序（1 个 program 服务任意数量材质）：材质差异只体现在每绘制的 uniform
 * （三张数组的层号 uLayer、UV 子矩形 uUvRect、alpha 模式）与绑定的 GL 纹理对象上，不为每个材质编译 shader。
 * 每个材质需要三个 sampler2DArray（albedo/normal/pbr 各可能位于不同分辨率桶的纹理数组页）。
 *
 * <p>真实实现边界：这里只提供 GLSL 源码与 uniform 名称，尚未接入 Minecraft 的 RenderType/缓冲格式与渲染事件，
 * 也未经实机编译/渲染验证；接入方需按 {@code RenderSystem.setShader} 或自建 GL program 装载并对齐顶点属性。
 */
public final class IndieTextureShaders {
    public static final String VERTEX_UNIFORM_MODEL_VIEW = "uModelViewMat";
    public static final String VERTEX_UNIFORM_PROJECTION = "uProjMat";
    public static final String UNIFORM_ALBEDO_ARRAY = "uAlbedoArray";
    public static final String UNIFORM_NORMAL_ARRAY = "uNormalArray";
    public static final String UNIFORM_PBR_ARRAY = "uPbrArray";
    public static final String UNIFORM_LAYER = "uLayer";
    public static final String UNIFORM_UV_RECT = "uUvRect";
    public static final String UNIFORM_ALPHA_MODE = "uAlphaMode";

    /** 参考顶点着色器：属性为 MC 风格的 Position(vec3)/Color(vec4)/UV0(vec2)/UV2(vec2)。 */
    public static final String VERTEX_SOURCE = """
            #version 150 core
            in vec3 Position;
            in vec4 Color;
            in vec2 UV0;
            in vec2 UV2;
            uniform mat4 uModelViewMat;
            uniform mat4 uProjMat;
            out vec2 vUv;
            out vec4 vColor;
            out vec2 vLight;
            void main() {
                gl_Position = uProjMat * uModelViewMat * vec4(Position, 1.0);
                vUv = UV0;
                vColor = Color;
                vLight = UV2;
            }
            """;

    /**
     * 参考片元着色器：从三张纹理数组按层采样；albedo 参与输出，normal/pbr 采样并作为后续光照扩展的输入。
     * alphaMode: 0=不透明(忽略 alpha)，1=cutout(alpha<0.5 丢弃)，2=半透明输出 alpha。
     * 这里不做完整 PBR 光照方程，也不假装原版 RenderType 会使用 normal/pbr。
     */
    public static final String FRAGMENT_SOURCE = """
            #version 150 core
            uniform sampler2DArray uAlbedoArray;
            uniform sampler2DArray uNormalArray;
            uniform sampler2DArray uPbrArray;
            uniform vec3 uLayer;
            uniform vec4 uUvRect;
            uniform int uAlphaMode;
            in vec2 vUv;
            in vec4 vColor;
            in vec2 vLight;
            out vec4 fragColor;
            void main() {
                vec2 uv = uUvRect.xy + vUv * uUvRect.zw;
                vec4 albedo = texture(uAlbedoArray, vec3(uv, uLayer.x));
                if (uAlphaMode == 1 && albedo.a < 0.5) discard;
                vec3 normalTS = texture(uNormalArray, vec3(uv, uLayer.y)).xyz * 2.0 - 1.0;
                vec4 pbr = texture(uPbrArray, vec3(uv, uLayer.z));
                float ao = pbr.r;
                float emissive = pbr.a;
                vec3 lit = albedo.rgb * vColor.rgb * mix(1.0, ao, 0.5) * (0.35 + 0.65 * max(vLight.y, 0.0));
                lit = mix(lit, albedo.rgb, emissive);
                // normalTS 与 pbr.g/pbr.b 仅采样并留给接入方的光照扩展；未在此模板中计算完整 PBR。
                fragColor = vec4(lit, uAlphaMode == 2 ? albedo.a : 1.0);
            }
            """;

    private IndieTextureShaders() {
    }

    /** 无论材质多少，统一管线只需要一个着色程序；材质数不进入程序数量。 */
    public static int shaderProgramCount(int materialCount) {
        if (materialCount < 0) throw new IllegalArgumentException("materialCount");
        return 1;
    }
}
