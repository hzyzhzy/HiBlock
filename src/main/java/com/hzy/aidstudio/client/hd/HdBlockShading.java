package com.hzy.aidstudio.client.hd;

/**
 * 默认方块 HD 着色与选择的纯数学层（不引用 Minecraft / LWJGL），GLSL（{@link HdBlockShaders}）与这里保持同一公式，
 * 普通 JVM 测试可核对切线基、UV 平铺、光照解码、选层条件与 N·L/PBR 近似数值。
 *
 * <p>面序与 {@link com.hzy.aidstudio.client.StudioGeometry} 一致：0=DOWN, 1=UP, 2=NORTH, 3=SOUTH, 4=WEST, 5=EAST。
 * 切线 T 沿 UV 的 u 增方向（dP/du），副切线 B 取使 T×B=N 的朝向（u/v 映射与世界轴的换算见各类常量）。
 */
public final class HdBlockShading {
    private HdBlockShading() {}

    public static final int DOWN = 0;
    public static final int UP = 1;
    public static final int NORTH = 2;
    public static final int SOUTH = 3;
    public static final int WEST = 4;
    public static final int EAST = 5;
    public static final int FACE_COUNT = 6;

    // 与 HdBlockShaders.FRAGMENT_SOURCE 中字面量一致的近似系数
    public static final float NL_AMBIENT = 0.55f;
    public static final float AO_MIN = 0.65f;
    public static final float METAL_DIFFUSE_CUT = 0.70f;
    public static final float F0_DIELECTRIC = 0.04f;
    public static final float SPEC_POWER_ROUGH = 96.0f;
    public static final float SPEC_POWER_SMOOTH = 6.0f;
    public static final float SPEC_ROUGH_FLOOR = 0.35f;
    public static final float SPEC_STRENGTH = 0.8f;
    public static final float EMISSIVE_MIX = 0.85f;
    public static final float LIGHT_FLOOR = 0.55f;
    public static final float ROUGH_MIN = 0.04f;

    /** 固定世界光方向（近似太阳斜射，与视角无关）。 */
    private static final float[] LIGHT_DIR = normalize(0.35f, 0.85f, 0.45f);
    /** 固定半角向量近似（L + 固定视向 (0, 0.45, 0.89) 归一化）；不随相机变化（见文档边界）。 */
    private static final float[] HALF_DIR = normalize(LIGHT_DIR[0], LIGHT_DIR[1] + 0.45f, LIGHT_DIR[2] + 0.89f);

    private static final float[][] NORMALS = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };
    /** dP/du：UP/DOWN u=+x；NORTH u=+x、SOUTH u=8-x；WEST u=+z、EAST u=8-z。 */
    private static final float[][] TANGENTS = {
            {1, 0, 0}, {1, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}
    };
    /** 取 T×B=N 的副切线朝向（副法线只影响法线贴图的细节倾斜方向，规则固定且可测试）。 */
    private static final float[][] BITANGENTS = {
            {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {0, -1, 0}, {0, 1, 0}, {0, 1, 0}
    };

    public static float[] faceNormal(int face) {
        return NORMALS[wrapFace(face)].clone();
    }

    public static float[] faceTangent(int face) {
        return TANGENTS[wrapFace(face)].clone();
    }

    public static float[] faceBitangent(int face) {
        return BITANGENTS[wrapFace(face)].clone();
    }

    public static float[] lightDir() {
        return LIGHT_DIR.clone();
    }

    public static float[] halfDir() {
        return HALF_DIR.clone();
    }

    private static int wrapFace(int face) {
        return Math.floorMod(face, FACE_COUNT);
    }

    public static float[] normalize(float x, float y, float z) {
        double len = Math.sqrt((double) x * x + (double) y * y + (double) z * z);
        if (len < 1e-9) return new float[]{0f, 0f, 0f};
        return new float[]{(float) (x / len), (float) (y / len), (float) (z / len)};
    }

    /** 把切线空间法线 (nx,ny,nz) 经 TBN 旋转到世界空间并归一化。 */
    public static float[] worldNormal(int face, float nx, float ny, float nz) {
        float[] n = NORMALS[wrapFace(face)];
        float[] t = TANGENTS[wrapFace(face)];
        float[] b = BITANGENTS[wrapFace(face)];
        return normalize(
                t[0] * nx + b[0] * ny + n[0] * nz,
                t[1] * nx + b[1] * ny + n[1] * nz,
                t[2] * nx + b[2] * ny + n[2] * nz);
    }

    /** 与 GLSL fract 相同的纹理平铺：取小数部分（通道数组用 CLAMP_TO_EDGE，必须先把 UV 折回 0..1）。 */
    public static float tileUv(float uv) {
        if (!Float.isFinite(uv)) return 0f;
        float r = uv - (float) Math.floor(uv);
        // 对负数极小值/舍入误差兜底到 [0,1)
        if (r < 0f || r >= 1f) r = 0f;
        return r;
    }

    /**
     * 从 MC packed light（block 与 sky 各占一个 16 位字段，字段值 = 光照 0..15 ×16）解出 0..1 亮度：
     * 取 block 与 sky 的最大值（未乘昼夜/雷暴/伽马，是原型近似）。
     */
    public static float packedLightBrightness(int packedLight) {
        int block = Math.max(0, Math.min(240, packedLight & 0xFFFF));
        int sky = Math.max(0, Math.min(240, (packedLight >>> 16) & 0xFFFF));
        return Math.max(block, sky) / 240.0f;
    }

    /**
     * 顶点光照压缩为 0..15 桶（等价于原版 block/sky 光照等级 0..15）：原版 packed light 的每个字段都是 等级×16，
     * 所以 bucket/15 与原 packedLightBrightness 在浮点误差内相同（桶化不丢光照等级，只把可变的 16 位 packed 值归一为 1 字节）。
     */
    public static int lightBucket(int packedLight) {
        return Math.round(packedLightBrightness(packedLight) * 15.0f);
    }

    /** 光照桶 → 0..1 顶点属性值（缓存光照 VBO 中存储的值）。 */
    public static float bucketBrightness(int bucket) {
        int b = Math.max(0, Math.min(15, bucket));
        return b / 15.0f;
    }

    /**
     * 是否对该材质切到 HD 数组层绘制：通道已创建、不是占位绑定、albedo 是协议声明的 native 通道且三槽 texture>0。
     * normal/pbr 可以不是 native（此时 slot 指向共享占位层，shader 仍真实采样三通道但对占位数据不做夸大）。
     */
    public static boolean hdEligible(boolean channelPresent, boolean placeholder, boolean albedoNative,
                                     int albedoTexture, int normalTexture, int pbrTexture) {
        return channelPresent && !placeholder && albedoNative
                && albedoTexture > 0 && normalTexture > 0 && pbrTexture > 0;
    }

    public static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(v, 1f);
    }

    /** N·L 原始余弦（切线空间法线经 TBN 到世界空间后与固定光方向的点积，下限 0）。 */
    public static float lambert(int face, float normalR, float normalG, float normalB) {
        float[] nw = worldNormal(face, normalR, normalG, normalB);
        float[] l = LIGHT_DIR;
        return Math.max(nw[0] * l[0] + nw[1] * l[1] + nw[2] * l[2], 0f);
    }

    /** 高光因子：pow(max(Nw·H,0), mix(96,6,rough)) * mix(1,0.35,rough)。 */
    public static float specularFactor(int face, float normalR, float normalG, float normalB, float roughness) {
        float rough = Math.max(ROUGH_MIN, clamp01(roughness));
        float[] nw = worldNormal(face, normalR, normalG, normalB);
        float[] h = HALF_DIR;
        float ndh = Math.max(nw[0] * h[0] + nw[1] * h[1] + nw[2] * h[2], 0f);
        float specPower = mix(SPEC_POWER_ROUGH, SPEC_POWER_SMOOTH, rough);
        return (float) Math.pow(ndh, specPower) * mix(1.0f, SPEC_ROUGH_FLOOR, rough);
    }

    /** 世界光照因子：mix(0.55, 1.0, clamp(worldLight,0,1))。 */
    public static float lightFactor(float worldLight) {
        return mix(LIGHT_FLOOR, 1.0f, clamp01(worldLight));
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    /**
     * 与 GLSL 片元着色器逐项一致的着色：albedo 经 normal(切线→世界 N·L) + PBR 近似（AO/roughness/metalness/emissive）
     * + 面方向亮度 vTint(faceTint) + 世界光照 vLight(worldLight)。
     *
     * @param normalR/G/B 切线空间法线（来自 normal 贴图解码后的 x,y,z，中性为 0,0,1）
     * @param ao          PBR.r
     * @param roughness   PBR.g
     * @param metalness   PBR.b
     * @param emissive    PBR.a
     * @param faceTint    顶点 Tint（StudioGeometry 的面方向亮度 0.5..1.0）
     * @param worldLight  顶点 Light（packedLightBrightness 0..1）
     * @return 线性空间 RGB（0..1 附近，可略超 1）
     */
    public static float[] shade(float albedoR, float albedoG, float albedoB,
                                int face, float normalR, float normalG, float normalB,
                                float ao, float roughness, float metalness, float emissive,
                                float faceTint, float worldLight) {
        float aoC = clamp01(ao);
        float rough = Math.max(ROUGH_MIN, clamp01(roughness));
        float metal = clamp01(metalness);
        float emissiveK = clamp01(emissive);

        float lambert = lambert(face, normalR, normalG, normalB);
        float nl = mix(NL_AMBIENT, 1.0f, lambert);
        float aoMul = mix(AO_MIN, 1.0f, aoC);
        float diffuseCut = 1.0f - metal * METAL_DIFFUSE_CUT;

        float spec = specularFactor(face, normalR, normalG, normalB, rough);
        float faceLight = lightFactor(worldLight);

        float r = mixShade(albedoR, aoMul, nl, diffuseCut, metal, spec, faceTint, faceLight, emissiveK);
        float g = mixShade(albedoG, aoMul, nl, diffuseCut, metal, spec, faceTint, faceLight, emissiveK);
        float b = mixShade(albedoB, aoMul, nl, diffuseCut, metal, spec, faceTint, faceLight, emissiveK);
        return new float[]{r, g, b};
    }

    private static float mixShade(float albedo, float aoMul, float nl, float diffuseCut, float metal,
                                  float spec, float faceTint, float faceLight, float emissiveK) {
        float diffuse = albedo * diffuseCut * nl * aoMul;
        float f0 = mix(F0_DIELECTRIC, albedo, metal);
        float specular = f0 * spec * SPEC_STRENGTH;
        float lit = (diffuse + specular) * faceTint * faceLight;
        return mix(lit, albedo, emissiveK * EMISSIVE_MIX);
    }
}
