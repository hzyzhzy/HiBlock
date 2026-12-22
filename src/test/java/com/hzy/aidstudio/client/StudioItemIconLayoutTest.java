package com.hzy.aidstudio.client;

/** 纯 JVM 测试 StudioItemIconLayout（不依赖 Minecraft/LWJGL）：整砖/半砖/楼梯 GUI 轮廓、UV 取值、绕序与零分配共享。 */
public final class StudioItemIconLayoutTest {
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

    private static float area(float[] layout, int quadIndex) {
        int base = quadIndex * 16;
        float sum = 0f;
        for (int v = 0; v < 4; v++) {
            int a = base + v * 4;
            int b = base + ((v + 1) % 4) * 4;
            sum += layout[a] * layout[b + 1] - layout[b] * layout[a + 1];
        }
        return sum * 0.5f;
    }

    private static void checkUvRange(float[] layout, String label) {
        check(layout.length % 16 == 0, label + " layout multiple of 16 floats");
        for (int i = 0; i < layout.length; i += 4) {
            float u = layout[i + 2], v = layout[i + 3];
            check(u >= 0f && u <= 1f, label + " u in [0,1]");
            check(v >= 0f && v <= 1f, label + " v in [0,1]");
        }
    }

    private static void checkCCW(float[] layout, String label) {
        for (int q = 0; q < layout.length / 16; q++) {
            check(area(layout, q) > 0f, label + " quad " + q + " CCW from +Z");
        }
    }

    private static void checkSharedReadOnly(float[] a, float[] b, String label) {
        check(a == b, label + " returns shared static array (no per-frame allocation)");
    }

    public static void main(String[] args) {
        float[] full = StudioItemIconLayout.layout("full");
        float[] slab = StudioItemIconLayout.layout("slab");
        float[] stairs = StudioItemIconLayout.layout("stairs");

        // 整砖：1 quad、14×14 方形、全 UV
        check(StudioItemIconLayout.quadCount("full") == 1, "full quadCount=1");
        check(StudioItemIconLayout.vertexCount("full") == 4, "full vertexCount=4");
        check(full.length == 16, "full layout 16 floats");
        near(full[0], StudioItemIconLayout.INSET, 1e-7f, "full BL x inset");
        near(full[1], StudioItemIconLayout.INSET, 1e-7f, "full BL y inset");
        near(full[2], 0f, 1e-7f, "full BL u=0");
        near(full[3], 1f, 1e-7f, "full BL v=1");
        near(full[4], StudioItemIconLayout.INNER_MAX, 1e-7f, "full BR x innerMax");
        near(full[6], 1f, 1e-7f, "full BR u=1");
        near(full[9], StudioItemIconLayout.INNER_MAX, 1e-7f, "full TR y innerMax");
        near(full[11], 0f, 1e-7f, "full TR v=0");
        near(full[12], StudioItemIconLayout.INSET, 1e-7f, "full TL x inset");
        near(area(full, 0), 0.875f * 0.875f, 1e-5f, "full area 14x14 px equivalent");
        checkUvRange(full, "full");
        checkCCW(full, "full");

        // 半砖：1 quad、14×8 下半矩形、UV 取贴图下半
        check(StudioItemIconLayout.quadCount("slab") == 1, "slab quadCount=1");
        check(StudioItemIconLayout.vertexCount("slab") == 4, "slab vertexCount=4");
        near(slab[0], StudioItemIconLayout.INSET, 1e-7f, "slab BL x inset");
        near(slab[1], StudioItemIconLayout.INSET, 1e-7f, "slab BL y inset");
        near(slab[4], StudioItemIconLayout.INNER_MAX, 1e-7f, "slab BR x innerMax");
        near(slab[5], StudioItemIconLayout.INSET, 1e-7f, "slab BR y bottom");
        near(slab[9], StudioItemIconLayout.SLAB_TOP, 1e-7f, "slab TR y = SLAB_TOP");
        near(slab[13], StudioItemIconLayout.SLAB_TOP, 1e-7f, "slab TL y = SLAB_TOP");
        near(area(slab, 0), 0.875f * 0.5f, 1e-5f, "slab area half of full-block width * 8px");
        near(slab[3], 1f, 1e-7f, "slab bottom v=1 (texture bottom half)");
        near(slab[11], 0.5f, 1e-7f, "slab top v=0.5");
        near(slab[7], 1f, 1e-7f, "slab BR v=1");
        near(slab[15], 0.5f, 1e-7f, "slab TL v=0.5");
        check(StudioItemIconLayout.SLAB_TOP < StudioItemIconLayout.INNER_MAX, "slab silhouette does not reach top");
        checkUvRange(slab, "slab");
        checkCCW(slab, "slab");

        // 楼梯：2 quads、L 形台阶（下宽 + 右上），seam 精确衔接、无重叠、无越界
        check(StudioItemIconLayout.quadCount("stairs") == 2, "stairs quadCount=2");
        check(StudioItemIconLayout.vertexCount("stairs") == 8, "stairs vertexCount=8");
        check(stairs.length == 32, "stairs layout 32 floats");
        int lower = 0, upper = 16;
        near(stairs[lower + 0], StudioItemIconLayout.INSET, 1e-7f, "stairs lower BL x inset");
        near(stairs[lower + 1], StudioItemIconLayout.INSET, 1e-7f, "stairs lower BL y inset");
        near(stairs[lower + 4], StudioItemIconLayout.INNER_MAX, 1e-7f, "stairs lower BR x innerMax");
        near(stairs[lower + 8], StudioItemIconLayout.INNER_MAX, 1e-7f, "stairs lower TR x innerMax");
        near(stairs[lower + 9], StudioItemIconLayout.SLAB_TOP, 1e-7f, "stairs lower TR y seam");
        near(stairs[upper + 0], 0.5f, 1e-7f, "stairs upper BL x starts at half");
        near(stairs[upper + 1], StudioItemIconLayout.SLAB_TOP, 1e-7f, "stairs upper BL y seam");
        near(stairs[upper + 4], StudioItemIconLayout.INNER_MAX, 1e-7f, "stairs upper BR x innerMax");
        near(stairs[upper + 9], StudioItemIconLayout.INNER_MAX, 1e-7f, "stairs upper TR y innerMax");
        near(stairs[upper + 12], 0.5f, 1e-7f, "stairs upper TL x half");
        near(stairs[upper + 13], StudioItemIconLayout.INNER_MAX, 1e-7f, "stairs upper TL y innerMax");
        check(stairs[upper + 1] >= stairs[lower + 9] - 1e-7f, "stairs upper starts at/above lower top (no overlap)");
        near(stairs[upper + 1], stairs[lower + 9], 1e-7f, "stairs seams meet exactly");
        near(stairs[upper + 4] - stairs[upper + 0], 0.5f * (StudioItemIconLayout.INNER_MAX - StudioItemIconLayout.INSET), 1e-6f, "stairs upper width half of lower width");
        near(area(stairs, 0) + area(stairs, 1), 0.875f * 0.5f + 0.4375f * 0.375f, 1e-5f, "stairs L area");
        near(stairs[upper + 3], 0.5f, 1e-7f, "stairs upper bottom v=0.5");
        near(stairs[upper + 11], 0f, 1e-7f, "stairs upper top v=0");
        near(stairs[upper + 2], 0.5f, 1e-7f, "stairs upper BL u=0.5");
        near(stairs[lower + 3], 1f, 1e-7f, "stairs lower BL v=1");
        near(stairs[lower + 11], 0.5f, 1e-7f, "stairs lower top v=0.5");
        checkUvRange(stairs, "stairs");
        checkCCW(stairs, "stairs");
        for (int i = 0; i < stairs.length; i += 4) {
            check(stairs[i] >= StudioItemIconLayout.INSET - 1e-7f && stairs[i] <= StudioItemIconLayout.INNER_MAX + 1e-7f, "stairs x within inset bounds");
            check(stairs[i + 1] >= StudioItemIconLayout.INSET - 1e-7f && stairs[i + 1] <= StudioItemIconLayout.INNER_MAX + 1e-7f, "stairs y within inset bounds");
        }

        // 不同 variant 轮廓不同；未知/null 按整砖
        check(full != slab && slab != stairs && full != stairs, "variant layouts are distinct static arrays");
        check(!java.util.Arrays.equals(full, slab), "full and slab silhouettes differ");
        check(!java.util.Arrays.equals(slab, stairs), "slab and stairs silhouettes differ");
        check(StudioItemIconLayout.layout(null) == full, "null variant falls back to full");
        check(StudioItemIconLayout.layout("object") == full, "unknown variant falls back to full");
        checkSharedReadOnly(StudioItemIconLayout.layout("full"), StudioItemIconLayout.layout("full"), "full layout");
        checkSharedReadOnly(StudioItemIconLayout.layout("slab"), StudioItemIconLayout.layout("slab"), "slab layout");
        checkSharedReadOnly(StudioItemIconLayout.layout("stairs"), StudioItemIconLayout.layout("stairs"), "stairs layout");
        check(StudioItemIconLayout.Z == 0.5f, "GUI quad depth z=0.5");

        System.out.println("SUMMARY pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
