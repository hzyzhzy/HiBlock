package com.hzy.aidstudio.client;

/**
 * 标准方块物品的 GUI 平面图标轮廓（纯 Java，不依赖 Minecraft/LWJGL，可在普通 JVM 测试）。
 * 每个 quad 16 个 float = 4 个顶点 × (x, y, u, v)，顶点顺序 BL → BR → TR → TL（面向 +Z）。
 * 模型坐标 0..1，ItemRenderer 在调用 BEWLR 前已 translate(-0.5,-0.5,-0.5)，渲染时 z 用 {@link #Z}。
 * 布局数组是静态共享只读常量，绘制时直接迭代，不按物品/帧新建数组。
 *
 * <p>整砖：14×14 正方形铺满 inset 区域，UV 全贴图；半砖：14×8 下半矩形，UV 取贴图下半；楼梯：下半宽矩形 + 右上
 * 半宽矩形组成 L 形台阶轮廓，UV 分别取贴图下半与右上四分之一。三个 variant 轮廓不同但都来自同一张 albedo。
 */
public final class StudioItemIconLayout {
    public static final float Z = 0.5f;
    public static final float INSET = 0.0625f;
    public static final float INNER_MAX = 0.9375f;
    public static final float SLAB_TOP = 0.5625f;

    private static final float[] FULL = buildFull();
    private static final float[] SLAB = buildSlab();
    private static final float[] STAIRS = buildStairs();

    private StudioItemIconLayout() {}

    /** 返回共享只读布局；未知 variant 按整砖处理。 */
    public static float[] layout(String variant) {
        if ("slab".equals(variant)) return SLAB;
        if ("stairs".equals(variant)) return STAIRS;
        return FULL;
    }

    public static int quadCount(String variant) {
        return layout(variant).length / 16;
    }

    public static int vertexCount(String variant) {
        return layout(variant).length / 4;
    }

    /**
     * @param vTop    模型上方 (y1) 对应的纹理 v（纹理 v=0 是贴图顶行）
     * @param vBottom 模型下方 (y0) 对应的纹理 v
     */
    private static float[] quad(float x0, float y0, float x1, float y1, float u0, float vTop, float u1, float vBottom) {
        return new float[]{
                x0, y0, u0, vBottom,
                x1, y0, u1, vBottom,
                x1, y1, u1, vTop,
                x0, y1, u0, vTop
        };
    }

    private static float[] buildFull() {
        return quad(INSET, INSET, INNER_MAX, INNER_MAX, 0f, 0f, 1f, 1f);
    }

    private static float[] buildSlab() {
        return quad(INSET, INSET, INNER_MAX, SLAB_TOP, 0f, 0.5f, 1f, 1f);
    }

    private static float[] buildStairs() {
        float[] lower = quad(INSET, INSET, INNER_MAX, SLAB_TOP, 0f, 0.5f, 1f, 1f);
        float[] upper = quad(0.5f, SLAB_TOP, INNER_MAX, INNER_MAX, 0.5f, 0f, 1f, 0.5f);
        float[] out = new float[lower.length + upper.length];
        System.arraycopy(lower, 0, out, 0, lower.length);
        System.arraycopy(upper, 0, out, lower.length, upper.length);
        return out;
    }
}
