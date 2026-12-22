package com.hzy.aidstudio.client.hd;

/**
 * 默认方块 HD 的唯一统一着色程序（一个 program 服务所有材质/方块/面；不按材质或方块编译）。
 * 顶点格式 16 floats：Position3 Normal3 Tangent3 Bitangent3 UV0(2) Tint(1) Light(1)。
 * 片元数学与 {@link HdBlockShading#shade} 逐项一致：albedo+normal N·L、PBR 近似（AO/roughness/metalness/emissive）、
 * 面方向亮度与世界光照。纯 Java 字符串常量，可在普通 JVM 测试中做结构断言；GLSL 实际编译只在 GPU 客户端发生。
 */
public final class HdBlockShaders {
    private HdBlockShaders() {}

    public static final int FLOATS_PER_VERTEX = 16;
    public static final String ATTR_POSITION = "Position";
    public static final String ATTR_NORMAL = "Normal";
    public static final String ATTR_TANGENT = "Tangent";
    public static final String ATTR_BITANGENT = "Bitangent";
    public static final String ATTR_UV = "UV0";
    public static final String ATTR_TINT = "Tint";
    public static final String ATTR_LIGHT = "Light";
    public static final int LOC_POSITION = 0;
    public static final int LOC_NORMAL = 1;
    public static final int LOC_TANGENT = 2;
    public static final int LOC_BITANGENT = 3;
    public static final int LOC_UV = 4;
    public static final int LOC_TINT = 5;
    public static final int LOC_LIGHT = 6;

    public static final String UNIFORM_MVP = "uMvpMat";
    public static final String UNIFORM_ALBEDO_ARRAY = "uAlbedoArray";
    public static final String UNIFORM_NORMAL_ARRAY = "uNormalArray";
    public static final String UNIFORM_PBR_ARRAY = "uPbrArray";
    public static final String UNIFORM_LAYER = "uLayer";
    public static final String UNIFORM_LIGHT_DIR = "uLightDir";
    public static final String UNIFORM_HALF_DIR = "uHalfDir";
    /** 1.0 = 顶点光照取标量 uLightLevel（标准方块每 BE 统一光照桶，无需光照 VBO 上传）；0.0 = 取逐顶点 Light 属性（OBJECT）。 */
    public static final String UNIFORM_LIGHT_UNIFORM = "uLightUniform";
    public static final String UNIFORM_LIGHT_LEVEL = "uLightLevel";

    public static final String VERTEX_SOURCE = """
            #version 150 core
            in vec3 Position;
            in vec3 Normal;
            in vec3 Tangent;
            in vec3 Bitangent;
            in vec2 UV0;
            in float Tint;
            in float Light;
            uniform mat4 uMvpMat;
            uniform float uLightUniform;
            uniform float uLightLevel;
            out vec2 vUv;
            out vec3 vNormal;
            out vec3 vTangent;
            out vec3 vBitangent;
            out float vTint;
            out float vLight;
            void main() {
                gl_Position = uMvpMat * vec4(Position, 1.0);
                vUv = UV0;
                vNormal = Normal;
                vTangent = Tangent;
                vBitangent = Bitangent;
                vTint = Tint;
                vLight = uLightUniform > 0.5 ? uLightLevel : Light;
            }
            """;

    public static final String FRAGMENT_SOURCE = """
            #version 150 core
            uniform sampler2DArray uAlbedoArray;
            uniform sampler2DArray uNormalArray;
            uniform sampler2DArray uPbrArray;
            uniform vec3 uLayer;
            uniform vec3 uLightDir;
            uniform vec3 uHalfDir;
            in vec2 vUv;
            in vec3 vNormal;
            in vec3 vTangent;
            in vec3 vBitangent;
            in float vTint;
            in float vLight;
            out vec4 fragColor;
            void main() {
                vec2 uv = fract(vUv);
                vec4 albedo = texture(uAlbedoArray, vec3(uv, uLayer.x));
                if (albedo.a < 0.1) discard;
                vec3 nTS = texture(uNormalArray, vec3(uv, uLayer.y)).xyz * 2.0 - 1.0;
                vec4 pbr = texture(uPbrArray, vec3(uv, uLayer.z));
                vec3 N = normalize(vNormal);
                vec3 T = normalize(vTangent);
                vec3 B = normalize(vBitangent);
                vec3 Nw = normalize(T * nTS.x + B * nTS.y + N * nTS.z);
                float ao = clamp(pbr.r, 0.0, 1.0);
                float rough = clamp(pbr.g, 0.04, 1.0);
                float metal = clamp(pbr.b, 0.0, 1.0);
                float emissiveK = clamp(pbr.a, 0.0, 1.0);
                float lambert = max(dot(Nw, uLightDir), 0.0);
                float nl = mix(0.55, 1.0, lambert);
                float aoMul = mix(0.65, 1.0, ao);
                vec3 diffuseColor = albedo.rgb * (1.0 - metal * 0.7);
                vec3 diffuse = diffuseColor * nl * aoMul;
                vec3 F0 = mix(vec3(0.04), albedo.rgb, metal);
                float specPower = mix(96.0, 6.0, rough);
                float spec = pow(max(dot(Nw, uHalfDir), 0.0), specPower) * mix(1.0, 0.35, rough);
                vec3 specular = F0 * spec * 0.8;
                float faceLight = mix(0.55, 1.0, clamp(vLight, 0.0, 1.0));
                vec3 lit = (diffuse + specular) * vTint * faceLight;
                vec3 col = mix(lit, albedo.rgb, emissiveK * 0.85);
                fragColor = vec4(col, albedo.a);
            }
            """;
}
