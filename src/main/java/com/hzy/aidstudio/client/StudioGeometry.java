package com.hzy.aidstudio.client;

import java.util.Arrays;

/**
 * 把体素占用网格转成只含暴露面的四边形网格：按面方向与平面分层后做二维贪心合并。
 * 纯 Java，不依赖 Minecraft 类，可直接在普通 JVM 中校验形状与面数。
 */
public final class StudioGeometry {
    private StudioGeometry() {}

    // 与 net.minecraft.core.Direction 的枚举顺序一致
    public static final int DOWN = 0;
    public static final int UP = 1;
    public static final int NORTH = 2;
    public static final int SOUTH = 3;
    public static final int WEST = 4;
    public static final int EAST = 5;
    public static final int FACE_COUNT = 6;

    private static final int[][] OFFSETS = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };
    private static final float[] SHADE = {0.5f, 1.0f, 0.8f, 0.8f, 0.6f, 0.6f};
    /** 整数个贴图周期，让反向 UV 保持非负且采样结果不变。 */
    private static final float UV_SHIFT = 8.0f;
    /** 每个四边形在 {@link Part#data} 中占用的 float 数：12 顶点坐标 + 8 UV + 3 中心点。 */
    public static final int STRIDE = 23;

    public static final class Mesh {
        public final int materials;
        public final double sizeX;
        public final double sizeY;
        public final double sizeZ;
        public final double unit;
        private final Part[][] parts;

        Mesh(int materials, double sizeX, double sizeY, double sizeZ, double unit, Part[][] parts) {
            this.materials = materials;
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.unit = unit;
            this.parts = parts;
        }

        public Part part(int material, int face) {
            if (material < 0 || material >= materials || face < 0 || face >= FACE_COUNT) return null;
            return parts[material][face];
        }

        public int quadCount() {
            int n = 0;
            for (Part[] byFace : parts) if (byFace != null) for (Part p : byFace) if (p != null) n += p.count;
            return n;
        }

        /** 合并前的暴露面格子数（以体素为单位），用于面积校验。 */
        public int surfaceCells() {
            int n = 0;
            for (Part[] byFace : parts) {
                if (byFace == null) continue;
                for (Part p : byFace) {
                    if (p == null) continue;
                    float[] d = p.data;
                    for (int q = 0; q < p.count; q++) {
                        int b = q * STRIDE;
                        float ax = d[b + 3] - d[b], ay = d[b + 4] - d[b + 1], az = d[b + 5] - d[b + 2];
                        float bx = d[b + 9] - d[b], by = d[b + 10] - d[b + 1], bz = d[b + 11] - d[b + 2];
                        double area = Math.sqrt(crossLengthSq(ax, ay, az, bx, by, bz));
                        n += (int) Math.round(area / (unit * unit));
                    }
                }
            }
            return n;
        }

        private static double crossLengthSq(float ax, float ay, float az, float bx, float by, float bz) {
            double cx = (double) ay * bz - (double) az * by;
            double cy = (double) az * bx - (double) ax * bz;
            double cz = (double) ax * by - (double) ay * bx;
            return cx * cx + cy * cy + cz * cz;
        }
    }

    public static final class Part {
        public final int material;
        public final int face;
        public final float shade;
        public final float[] data;
        public final int count;

        Part(int material, int face, float[] data) {
            this.material = material;
            this.face = face;
            this.shade = SHADE[face];
            this.data = data;
            this.count = data.length / STRIDE;
        }
    }

    private static final class Floats {
        float[] a;
        int n;

        Floats(int cap) {
            a = new float[Math.max(STRIDE * 4, cap)];
        }

        void add(float f) {
            if (n == a.length) a = Arrays.copyOf(a, a.length * 2);
            a[n++] = f;
        }

        float[] toArray() {
            return Arrays.copyOf(a, n);
        }
    }

    /**
     * @param cells    体素数据，索引 (y * nz + z) * nx + x，0 为空，1..materials 为材质
     * @param unit     单个体素的世界边长（方块单位，等于 1/grid）
     */
    public static Mesh build(byte[] cells, int nx, int ny, int nz, int materials, double unit) {
        if (nx <= 0 || ny <= 0 || nz <= 0) throw new IllegalArgumentException("体素尺寸必须为正");
        if (materials <= 0) throw new IllegalArgumentException("材质数必须为正");
        if (!(unit > 0.0) || Double.isNaN(unit)) throw new IllegalArgumentException("体素边长必须为正");
        long volume = (long) nx * ny * nz;
        if (volume > Integer.MAX_VALUE) throw new IllegalArgumentException("体素总量过大");
        if (cells == null || cells.length != (int) volume) throw new IllegalArgumentException("体素数据长度不符");

        Part[][] parts = new Part[materials][FACE_COUNT];
        for (int face = 0; face < FACE_COUNT; face++) {
            int[] dims = planeDimensions(face, nx, ny, nz);
            int width = dims[0], height = dims[1], layers = dims[2];
            byte[] layer = new byte[width * height];
            boolean[] used = new boolean[width * height];
            Floats[] acc = new Floats[materials];
            for (int m = 0; m < materials; m++) acc[m] = new Floats(64);
            int[] offset = OFFSETS[face];

            for (int k = 0; k < layers; k++) {
                Arrays.fill(layer, (byte) 0);
                Arrays.fill(used, false);
                for (int v = 0; v < height; v++) {
                    for (int u = 0; u < width; u++) {
                        // 三个面族的 (u, v, 层) 到体素坐标的映射不同
                        int x, y, z;
                        switch (face) {
                            case DOWN, UP -> { x = u; y = k; z = v; }
                            case NORTH, SOUTH -> { x = u; y = v; z = k; }
                            default -> { x = k; y = v; z = u; }
                        }
                        byte m = cells[(y * nz + z) * nx + x];
                        if (m == 0) continue;
                        if ((m & 255) > materials) throw new IllegalArgumentException("体素引用了不存在的材质 " + m);
                        int ax = x + offset[0], ay = y + offset[1], az = z + offset[2];
                        if (ax < 0 || ax >= nx || ay < 0 || ay >= ny || az < 0 || az >= nz
                                || cells[(ay * nz + az) * nx + ax] == 0) {
                            layer[v * width + u] = m;
                        }
                    }
                }

                for (int v = 0; v < height; v++) {
                    for (int u = 0; u < width; u++) {
                        int at = v * width + u;
                        byte m = layer[at];
                        if (m == 0 || used[at]) continue;
                        int w = 1;
                        while (u + w < width) {
                            int j = v * width + u + w;
                            if (used[j] || layer[j] != m) break;
                            w++;
                        }
                        int h = 1;
                        grow:
                        while (v + h < height) {
                            int row = (v + h) * width;
                            for (int uu = u; uu < u + w; uu++) {
                                int j = row + uu;
                                if (used[j] || layer[j] != m) break grow;
                            }
                            h++;
                        }
                        for (int vv = v; vv < v + h; vv++) {
                            Arrays.fill(used, vv * width + u, vv * width + u + w, true);
                        }
                        emit(acc[(m & 255) - 1], face, k, u, v, w, h, unit);
                    }
                }
            }
            for (int m = 0; m < materials; m++) {
                if (acc[m].n > 0) parts[m][face] = new Part(m, face, acc[m].toArray());
            }
        }
        return new Mesh(materials, nx * unit, ny * unit, nz * unit, unit, parts);
    }

    /** 返回 {面内宽, 面内高, 层数}。 */
    private static int[] planeDimensions(int face, int nx, int ny, int nz) {
        return switch (face) {
            case DOWN, UP -> new int[]{nx, nz, ny};
            case NORTH, SOUTH -> new int[]{nx, ny, nz};
            default -> new int[]{nz, ny, nx};
        };
    }

    private static void emit(Floats out, int face, int layer, int u, int v, int w, int h, double unit) {
        int u0 = u, u1 = u + w, v0 = v, v1 = v + h;
        // 顶点顺序都是“从外侧看逆时针”，保证法线与背面剔除一致
        int[][] verts = switch (face) {
            case UP -> new int[][]{{u0, layer + 1, v0}, {u0, layer + 1, v1}, {u1, layer + 1, v1}, {u1, layer + 1, v0}};
            case DOWN -> new int[][]{{u0, layer, v0}, {u1, layer, v0}, {u1, layer, v1}, {u0, layer, v1}};
            case NORTH -> new int[][]{{u0, v0, layer}, {u0, v1, layer}, {u1, v1, layer}, {u1, v0, layer}};
            case SOUTH -> new int[][]{{u0, v0, layer + 1}, {u1, v0, layer + 1}, {u1, v1, layer + 1}, {u0, v1, layer + 1}};
            case WEST -> new int[][]{{layer, v0, u0}, {layer, v0, u1}, {layer, v1, u1}, {layer, v1, u0}};
            default -> new int[][]{{layer + 1, v0, u0}, {layer + 1, v1, u0}, {layer + 1, v1, u1}, {layer + 1, v0, u1}};
        };

        float cx = 0, cy = 0, cz = 0;
        float[] uv = new float[8];
        float[] xyz = new float[12];
        for (int i = 0; i < 4; i++) {
            float bx = (float) (verts[i][0] * unit);
            float by = (float) (verts[i][1] * unit);
            float bz = (float) (verts[i][2] * unit);
            xyz[i * 3] = bx;
            xyz[i * 3 + 1] = by;
            xyz[i * 3 + 2] = bz;
            cx += bx;
            cy += by;
            cz += bz;
            float tu, tv;
            switch (face) {
                case UP, DOWN -> { tu = bx; tv = bz; }
                case NORTH -> { tu = bx; tv = UV_SHIFT - by; }
                case SOUTH -> { tu = UV_SHIFT - bx; tv = UV_SHIFT - by; }
                case WEST -> { tu = bz; tv = UV_SHIFT - by; }
                default -> { tu = UV_SHIFT - bz; tv = UV_SHIFT - by; }
            }
            uv[i * 2] = tu;
            uv[i * 2 + 1] = tv;
        }
        for (float f : xyz) out.add(f);
        for (float f : uv) out.add(f);
        out.add(cx * 0.25f);
        out.add(cy * 0.25f);
        out.add(cz * 0.25f);
    }
}
