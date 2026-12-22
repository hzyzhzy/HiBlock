package com.hzy.aidstudio.client.hd;

import com.hzy.aidstudio.client.StudioGeometry;

/**
 * 纯 JVM 测试 HdBlockShading/HdBlockKeys/HdBlockShaders（不依赖 Minecraft / LWJGL / GPU）：
 * 切线基 T×B=N、UV 平铺 fract、packed light 解码、HD 选层条件、HdBlockKeys、着色数学（N·L / normal 贴图倾斜 /
 * roughness / metalness / AO / emissive / 世界光照）与 GLSL 结构一致性。
 */
public final class HdBlockShadingTest {
    private static int pass;
    private static int fail;

    private static void check(boolean ok, String label) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL " + label);
        }
    }

    private static void near(float actual, float expected, float eps, String label) {
        check(Math.abs(actual - expected) <= eps, label + " expected=" + expected + " actual=" + actual);
    }

    private static void near(double actual, double expected, double eps, String label) {
        check(Math.abs(actual - expected) <= eps, label + " expected=" + expected + " actual=" + actual);
    }

    private static float dot(float[] a, float[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static float[] cross(float[] a, float[] b) {
        return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static float len(float[] a) {
        return (float) Math.sqrt(dot(a, a));
    }

    public static void main(String[] args) {
        testTangentBasis();
        testUvTiling();
        testGeometryUv();
        testPackedLight();
        testEligibility();
        testKeys();
        testShaderStructure();
        testLightMath();
        testNormalMapping();
        testMaterialTerms();
        System.out.println("SUMMARY pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    private static void testTangentBasis() {
        float[][] expectedT = {{1, 0, 0}, {1, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int f = 0; f < 6; f++) {
            float[] n = HdBlockShading.faceNormal(f);
            float[] t = HdBlockShading.faceTangent(f);
            float[] b = HdBlockShading.faceBitangent(f);
            near(len(n), 1f, 1e-6, "face " + f + " N unit");
            near(len(t), 1f, 1e-6, "face " + f + " T unit");
            near(len(b), 1f, 1e-6, "face " + f + " B unit");
            near(dot(n, t), 0f, 1e-6, "face " + f + " N·T=0");
            near(dot(n, b), 0f, 1e-6, "face " + f + " N·B=0");
            near(dot(t, b), 0f, 1e-6, "face " + f + " T·B=0");
            float[] c = cross(t, b);
            near(c[0], n[0], 1e-5, "face " + f + " T×B=N.x");
            near(c[1], n[1], 1e-5, "face " + f + " T×B=N.y");
            near(c[2], n[2], 1e-5, "face " + f + " T×B=N.z");
            near(t[0], expectedT[f][0], 1e-6, "face " + f + " T.x matches geometry UV u");
            near(t[1], expectedT[f][1], 1e-6, "face " + f + " T.y");
            near(t[2], expectedT[f][2], 1e-6, "face " + f + " T.z");
            float[] wn = HdBlockShading.worldNormal(f, 0, 0, 1);
            near(wn[0], n[0], 1e-5, "neutral normal z -> face N x");
            near(wn[1], n[1], 1e-5, "neutral normal z -> face N y");
            near(wn[2], n[2], 1e-5, "neutral normal z -> face N z");
            float[] wt = HdBlockShading.worldNormal(f, 1, 0, 0);
            near(wt[0], t[0], 1e-5, "normal x -> T x");
            near(wt[1], t[1], 1e-5, "normal x -> T y");
            near(wt[2], t[2], 1e-5, "normal x -> T z");
            float[] wb = HdBlockShading.worldNormal(f, 0, 1, 0);
            near(wb[0], b[0], 1e-5, "normal y -> B x");
            near(wb[1], b[1], 1e-5, "normal y -> B y");
            near(wb[2], b[2], 1e-5, "normal y -> B z");
        }
        // 具体面核对：NORTH 面 T=+X、B=-Y、N=-Z；EAST 面 T=-Z、B=+Y、N=+X
        float[] en = HdBlockShading.worldNormal(HdBlockShading.EAST, 0, 1, 0);
        near(en[0], 0f, 1e-5, "EAST normal +Y -> +Y world x");
        near(en[1], 1f, 1e-5, "EAST normal +Y -> +Y world y");
        near(en[2], 0f, 1e-5, "EAST normal +Y -> +Y world z");
    }

    private static void testUvTiling() {
        near(HdBlockShading.tileUv(0.25f), 0.25f, 1e-7, "tile 0.25");
        near(HdBlockShading.tileUv(7.25f), 0.25f, 1e-6, "tile 7.25 -> 0.25");
        near(HdBlockShading.tileUv(8.0f), 0.0f, 1e-6, "tile 8.0 -> 0");
        near(HdBlockShading.tileUv(1.0f), 0.0f, 1e-7, "tile 1.0 -> 0");
        near(HdBlockShading.tileUv(0.999f), 0.999f, 1e-6, "tile 0.999");
        near(HdBlockShading.tileUv(-0.25f), 0.75f, 1e-6, "tile -0.25 -> 0.75");
        near(HdBlockShading.tileUv(16.5f), 0.5f, 1e-5, "tile 16.5 -> 0.5");
        check(HdBlockShading.tileUv(Float.NaN) == 0f, "tile NaN safe");
        check(HdBlockShading.tileUv(Float.POSITIVE_INFINITY) == 0f, "tile Inf safe");
    }

    private static void testGeometryUv() {
        // StudioGeometry 为纯 Java：构造两个相邻体素，检查生成的 UV 经 tileUv 后落在 [0,1) 且与按坐标 fract 一致
        byte[] cells = {1, 1};
        StudioGeometry.Mesh mesh = StudioGeometry.build(cells, 2, 1, 1, 1, 0.5);
        int quads = 0;
        for (int face = 0; face < 6; face++) {
            StudioGeometry.Part part = mesh.part(0, face);
            if (part == null) continue;
            for (int q = 0; q < part.count; q++) {
                quads++;
                int base = q * StudioGeometry.STRIDE;
                for (int v = 0; v < 4; v++) {
                    float tu = HdBlockShading.tileUv(part.data[base + 12 + v * 2]);
                    float tv = HdBlockShading.tileUv(part.data[base + 12 + v * 2 + 1]);
                    check(tu >= 0f && tu < 1f && tv >= 0f && tv < 1f, "geometry uv tiles into [0,1)");
                }
            }
        }
        check(quads == 6, "two adjacent voxels merge to 6 quads; got " + quads);

        // 满砖 16^3：每个面的 UV 范围应覆盖一个完整 0..1 贴图周期（fract 后两端可回到 0）
        byte[] full = new byte[16 * 16 * 16];
        java.util.Arrays.fill(full, (byte) 1);
        StudioGeometry.Mesh cube = StudioGeometry.build(full, 16, 16, 16, 1, 1.0 / 16);
        for (int face = 0; face < 6; face++) {
            StudioGeometry.Part part = cube.part(0, face);
            float minU = Float.MAX_VALUE, maxU = -Float.MAX_VALUE, minV = Float.MAX_VALUE, maxV = -Float.MAX_VALUE;
            for (int v = 0; v < 4; v++) {
                float u = part.data[12 + v * 2], vv = part.data[12 + v * 2 + 1];
                minU = Math.min(minU, u);
                maxU = Math.max(maxU, u);
                minV = Math.min(minV, vv);
                maxV = Math.max(maxV, vv);
            }
            near(maxU - minU, 1.0f, 1e-5, "cube face " + face + " spans one U tile");
            near(maxV - minV, 1.0f, 1e-5, "cube face " + face + " spans one V tile");
            check(minU >= 0f && minV >= 0f, "cube face UV non-negative (UV_SHIFT)");
        }
    }

    private static int packLight(int block, int sky) {
        return (block << 4) | (sky << 20);
    }

    private static void testPackedLight() {
        near(HdBlockShading.packedLightBrightness(packLight(15, 15)), 1.0f, 1e-6, "light 15/15 -> 1");
        near(HdBlockShading.packedLightBrightness(packLight(0, 0)), 0.0f, 1e-7, "light 0/0 -> 0");
        near(HdBlockShading.packedLightBrightness(packLight(15, 0)), 1.0f, 1e-6, "block 15 -> 1");
        near(HdBlockShading.packedLightBrightness(packLight(0, 15)), 1.0f, 1e-6, "sky 15 -> 1");
        near(HdBlockShading.packedLightBrightness(packLight(7, 0)), 112f / 240f, 1e-6, "block 7 -> 112/240");
        near(HdBlockShading.packedLightBrightness(packLight(0, 12)), 192f / 240f, 1e-6, "sky 12 -> 0.8");
        near(HdBlockShading.packedLightBrightness(packLight(7, 12)), 0.8f, 1e-6, "max(block,sky) used");
        near(HdBlockShading.packedLightBrightness(0x00F000F0), 1.0f, 1e-6, "FULL_BRIGHT 0x00F000F0 -> 1");
        near(HdBlockShading.packedLightBrightness(-1), 1.0f, 1e-6, "over-range fields clamp to 1");
    }

    private static void testEligibility() {
        check(HdBlockShading.hdEligible(true, false, true, 11, 22, 33), "eligible: all native good");
        check(!HdBlockShading.hdEligible(false, false, true, 11, 22, 33), "not eligible: channel absent");
        check(!HdBlockShading.hdEligible(true, true, true, 11, 22, 33), "not eligible: placeholder binding");
        check(!HdBlockShading.hdEligible(true, false, false, 11, 22, 33), "not eligible: albedo not native");
        check(!HdBlockShading.hdEligible(true, false, true, 0, 22, 33), "not eligible: albedo texture 0");
        check(!HdBlockShading.hdEligible(true, false, true, 11, 0, 33), "not eligible: normal texture 0");
        check(!HdBlockShading.hdEligible(true, false, true, 11, 22, 0), "not eligible: pbr texture 0");
        // normal/pbr 非 native 时 slot 仍指向占位层（texture>0），只要 albedo native 即可切 HD
        check(HdBlockShading.hdEligible(true, false, true, 11, 1, 2), "eligible: placeholder normal/pbr layers allowed");
    }

    private static void testKeys() {
        check("material_0".equals(HdBlockKeys.standard(0)), "standard key 0");
        check("material_15".equals(HdBlockKeys.standard(15)), "standard key 15");
        check(HdBlockKeys.standard(-1) == null, "standard invalid slot");
        check("desk_3#0".equals(HdBlockKeys.object("desk_3", 0)), "object key index0");
        check("desk_3#2".equals(HdBlockKeys.object("desk_3", 2)), "object key index2");
        String[] obj = HdBlockKeys.forMesh(true, "desk_3", -1, 3);
        check(obj.length == 3 && "desk_3#0".equals(obj[0]) && "desk_3#1".equals(obj[1]) && "desk_3#2".equals(obj[2]), "forMesh object keys");
        String[] std = HdBlockKeys.forMesh(false, "material_4", 4, 1);
        check(std.length == 1 && "material_4".equals(std[0]), "forMesh standard key");
        check(HdBlockKeys.isValidKey("material_0") && HdBlockKeys.isValidKey("desk_3#2"), "keys within t15 charset");
        check(!HdBlockKeys.isValidKey("bad key!"), "invalid key rejected");
        check(HdBlockKeys.object("", 0) == null && HdBlockKeys.object("x", -1) == null, "object invalid args null");
    }

    private static void testShaderStructure() {
        String vs = HdBlockShaders.VERTEX_SOURCE;
        String fs = HdBlockShaders.FRAGMENT_SOURCE;
        check(vs.startsWith("#version 150 core"), "vertex GLSL version");
        check(fs.startsWith("#version 150 core"), "fragment GLSL version");
        check(vs.contains("uniform mat4 uMvpMat") && vs.contains("uMvpMat * vec4(Position, 1.0)"), "vertex uses MVP * Position");
        check(vs.contains("uniform float uLightUniform") && vs.contains("uniform float uLightLevel"), "vertex has light uniform override for standard blocks");
        check(vs.contains("uLightUniform > 0.5 ? uLightLevel : Light"), "vertex selects uniform light bucket or per-vertex Light attribute");
        check(fs.contains("uniform sampler2DArray uAlbedoArray") && fs.contains("uniform sampler2DArray uNormalArray")
                && fs.contains("uniform sampler2DArray uPbrArray"), "fragment declares three sampler2DArray");
        check(fs.contains("texture(uAlbedoArray, vec3(uv, uLayer.x))"), "samples albedo layer");
        check(fs.contains("texture(uNormalArray, vec3(uv, uLayer.y))"), "really samples normal array layer");
        check(fs.contains("texture(uPbrArray, vec3(uv, uLayer.z))"), "really samples PBR array layer");
        check(fs.contains("vec2 uv = fract(vUv);"), "fract UV tiling for CLAMP_TO_EDGE arrays");
        check(fs.contains("if (albedo.a < 0.1) discard;"), "alpha cutout discard");
        check(fs.contains("dot(Nw, uLightDir)") && fs.contains("dot(Nw, uHalfDir)"), "N·L and N·H terms present");
        check(fs.contains("mix(0.55, 1.0, lambert)") && fs.contains("mix(0.65, 1.0, ao)"), "ambient and AO constants match Java");
        check(fs.contains("1.0 - metal * 0.7") && fs.contains("mix(96.0, 6.0, rough)") && fs.contains("mix(1.0, 0.35, rough)"), "PBR constants match Java");
        check(fs.contains("mix(lit, albedo.rgb, emissiveK * 0.85)"), "emissive mix present");
        check(HdBlockShaders.FLOATS_PER_VERTEX == 16, "16 floats/vertex layout");
        // 统一 shader：单 program 文本中没有按材质名/循环编译的痕迹
        check(!fs.contains("if (material") && !vs.contains("if (material"), "no per-material branching/programs");
        near(HdBlockShading.lightDir()[0] * HdBlockShading.lightDir()[0] + HdBlockShading.lightDir()[1] * HdBlockShading.lightDir()[1]
                + HdBlockShading.lightDir()[2] * HdBlockShading.lightDir()[2], 1f, 1e-5, "lightDir normalized");
        near(len(HdBlockShading.halfDir()), 1f, 1e-5, "halfDir normalized");
    }

    private static void testLightMath() {
        float[] l = HdBlockShading.lightDir();
        // UP 面中性法线：Nw=(0,1,0)，lambert = L.y
        float neutralLambert = HdBlockShading.lambert(HdBlockShading.UP, 0, 0, 1);
        near(neutralLambert, l[1], 1e-5, "UP neutral lambert = L.y");
        // DOWN 面中性法线：Nw=(0,-1,0)，lambert=0（背面不直接受光）
        near(HdBlockShading.lambert(HdBlockShading.DOWN, 0, 0, 1), 0f, 1e-6, "DOWN neutral lambert = 0");
        // 与 shade 公式一致的独立参考计算
        float ar = 0.8f, ag = 0.5f, ab = 0.3f;
        float ao = 0.4f, rough = 0.6f, metal = 0.25f, em = 0f, tint = 0.8f, light = 0.7f;
        float lambert = neutralLambert;
        float nl = 0.55f + (1.0f - 0.55f) * lambert;
        float aoMul = 0.65f + 0.35f * ao;
        float faceLight = 0.55f + 0.45f * light;
        float spec = HdBlockShading.specularFactor(HdBlockShading.UP, 0, 0, 1, rough);
        float[] expected = new float[3];
        float[] albedo = {ar, ag, ab};
        for (int i = 0; i < 3; i++) {
            float diff = albedo[i] * (1.0f - metal * 0.7f) * nl * aoMul;
            float f0 = 0.04f + (albedo[i] - 0.04f) * metal;
            float specular = f0 * spec * 0.8f;
            float lit = (diff + specular) * tint * faceLight;
            expected[i] = lit + (albedo[i] - lit) * (em * 0.85f);
        }
        float[] actual = HdBlockShading.shade(ar, ag, ab, HdBlockShading.UP, 0, 0, 1, ao, rough, metal, em, tint, light);
        near(actual[0], expected[0], 1e-5, "shade R matches reference");
        near(actual[1], expected[1], 1e-5, "shade G matches reference");
        near(actual[2], expected[2], 1e-5, "shade B matches reference");

        // worldLight 线性缩放入射部分
        float[] dim = HdBlockShading.shade(1f, 1f, 1f, HdBlockShading.UP, 0, 0, 1, 1f, 1f, 0f, 0f, 1f, 0f);
        float[] bright = HdBlockShading.shade(1f, 1f, 1f, HdBlockShading.UP, 0, 0, 1, 1f, 1f, 0f, 0f, 1f, 1f);
        near(bright[0] / dim[0], 1f / 0.55f, 1e-4, "worldLight 0 vs 1 scales by 1/0.55");
        near(HdBlockShading.lightFactor(0f), 0.55f, 1e-6, "lightFactor 0");
        near(HdBlockShading.lightFactor(1f), 1f, 1e-6, "lightFactor 1");
        near(HdBlockShading.lightFactor(2f), 1f, 1e-6, "lightFactor clamps");
    }

    private static void testNormalMapping() {
        // UP 面 normal 贴图 (1,0,0)：Nw 指向 +X；L.x < L.y → lambert 降低
        float[] tilted = HdBlockShading.worldNormal(HdBlockShading.UP, 1, 0, 0);
        near(tilted[0], 1f, 1e-5, "UP normal tilt x -> +X");
        near(tilted[1], 0f, 1e-5, "UP normal tilt x -> y=0");
        float lamNeutral = HdBlockShading.lambert(HdBlockShading.UP, 0, 0, 1);
        float lamTilt = HdBlockShading.lambert(HdBlockShading.UP, 1, 0, 0);
        near(lamTilt, HdBlockShading.lightDir()[0], 1e-5, "tilted lambert = L.x");
        check(lamTilt < lamNeutral, "tilted normal changes N·L");
        float[] a = HdBlockShading.shade(0.8f, 0.8f, 0.8f, HdBlockShading.UP, 0, 0, 1, 1f, 0.9f, 0f, 0f, 1f, 1f);
        float[] b = HdBlockShading.shade(0.8f, 0.8f, 0.8f, HdBlockShading.UP, 1, 0, 0, 1f, 0.9f, 0f, 0f, 1f, 1f);
        check(b[0] < a[0], "normal-map tilt affects shading (darker toward +X light)");

        // NORTH 面 normal 贴图 (0,1,0)：B=(0,-1,0) → Nw 朝 -Y，N·L 为 0
        float[] northDown = HdBlockShading.worldNormal(HdBlockShading.NORTH, 0, 1, 0);
        near(northDown[1], -1f, 1e-5, "NORTH +Y normal maps to world -Y (B=-Y)");
        near(HdBlockShading.lambert(HdBlockShading.NORTH, 0, 1, 0), 0f, 1e-6, "normal tilted away from light -> lambert 0");
        // 未归一化的 normal 贴图输入也会被归一化
        float[] un = HdBlockShading.worldNormal(HdBlockShading.UP, 0, 0, 5);
        near(un[1], 1f, 1e-5, "worldNormal normalizes input");
    }

    private static void testMaterialTerms() {
        // emissive=1：恒定趋近 albedo（mix 系数 0.85）
        float[] emissive = HdBlockShading.shade(0.8f, 0.4f, 0.2f, HdBlockShading.UP, 0, 0, 1, 0f, 1f, 0f, 1f, 0.5f, 0f);
        float[] base = HdBlockShading.shade(0.8f, 0.4f, 0.2f, HdBlockShading.UP, 0, 0, 1, 0f, 1f, 0f, 0f, 0.5f, 0f);
        near(emissive[0], base[0] + (0.8f - base[0]) * 0.85f, 1e-5, "emissive mix R formula");
        near(emissive[1], base[1] + (0.4f - base[1]) * 0.85f, 1e-5, "emissive mix G formula");
        near(emissive[2], base[2] + (0.2f - base[2]) * 0.85f, 1e-5, "emissive mix B formula");
        // emissive 1 且世界光为 0 时仍明显亮于 emissive 0
        check(emissive[0] > base[0] + 0.2f, "emissive brightens dark region");

        // metalness：F0 从 0.04 趋向 albedo，漫反射被削减；结果为 0.8 与 0.25 输入不同
        float[] metal0 = HdBlockShading.shade(0.9f, 0.7f, 0.2f, HdBlockShading.UP, 0, 0, 1, 1f, 0.3f, 0f, 0f, 1f, 1f);
        float[] metal1 = HdBlockShading.shade(0.9f, 0.7f, 0.2f, HdBlockShading.UP, 0, 0, 1, 1f, 0.3f, 1f, 0f, 1f, 1f);
        check(Math.abs(metal1[0] - metal0[0]) > 0.05f, "metalness affects shading");
        check(HdBlockShading.shade(0.9f, 0.7f, 0.2f, HdBlockShading.UP, 0, 0, 1, 1f, 0.3f, 0.5f, 0f, 1f, 1f)[1] != metal0[1], "metalness 0.5 differs");
        check(metal1[0] < metal0[0], "metalness suppresses diffuse-dominated red channel");
        check(metal1[2] != metal0[2], "metalness changes blue channel");

        // roughness：低粗糙度 exponent 96 的 ndh^p 与高粗糙度 exponent 6 不同（ndh=0.682 时前者更小），floor 也随 rough 变化
        float smooth = HdBlockShading.specularFactor(HdBlockShading.UP, 0, 0, 1, 0.04f);
        float rough = HdBlockShading.specularFactor(HdBlockShading.UP, 0, 0, 1, 1.0f);
        float ndh = 0.68206f;
        near(smooth, (float) Math.pow(ndh, 96.0) * 1.0f, 1e-4, "spec factor smooth (pow 96 * 1.0)");
        near(rough, (float) Math.pow(ndh, 6.0) * 0.35f, 1e-4, "spec factor rough (pow 6 * 0.35)");
        check(smooth < rough, "off-normal rough surface has broader highlight than smooth");

        // AO：ao=1 比 ao=0 亮（漫反射系数 1.0 vs 0.65）
        float[] ao0 = HdBlockShading.shade(1f, 0.5f, 0.2f, HdBlockShading.UP, 0, 0, 1, 0f, 1f, 0f, 0f, 1f, 1f);
        float[] ao1 = HdBlockShading.shade(1f, 0.5f, 0.2f, HdBlockShading.UP, 0, 0, 1, 1f, 1f, 0f, 0f, 1f, 1f);
        check(ao1[0] > ao0[0], "AO=1 brighter than AO=0");
        // faceTint（面方向亮度）线性缩放
        float[] tintHalf = HdBlockShading.shade(0.7f, 0.7f, 0.7f, HdBlockShading.UP, 0, 0, 1, 1f, 1f, 1f, 0f, 0.5f, 0f);
        float[] tintFull = HdBlockShading.shade(0.7f, 0.7f, 0.7f, HdBlockShading.UP, 0, 0, 1, 1f, 1f, 1f, 0f, 1f, 0f);
        near(tintHalf[0] * 2f, tintFull[0], 1e-4, "face tint scales linearly");
    }
}
