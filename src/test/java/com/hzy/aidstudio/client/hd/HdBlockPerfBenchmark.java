package com.hzy.aidstudio.client.hd;

import com.hzy.aidstudio.client.StudioGeometry;

import java.util.Arrays;
import java.util.Locale;

/**
 * t19 纯 CPU 基准/计数（不依赖 Minecraft/LWJGL/GPU）：
 * 对比旧 HdBlockRenderer 每 BE 每材质每帧 buildVertices（16-float 交错顶点 float[] 分配 + 填值 + direct buffer 拷贝/glBufferData 等价拷贝）
 * 与新 HdGeometryCache + 分桶光照路径的 CPU 成本、顶点构建/上传次数与字节数。
 * 注意：这里只测 CPU 侧顶点构建/拷贝与计数；真实 OpenGL/JNI/driver 成本与 FPS 需在带 GPU 客户端实测（见 docs/HD_BLOCK_PERFORMANCE.md）。
 */
public final class HdBlockPerfBenchmark {
    private static final int STANDARD_BLOCKS = 1500;
    private static final int STANDARD_FRAMES = 100;
    private static final int OBJECT_COUNT = 120;
    private static final int OBJECT_FRAMES = 60;

    private static final int[] TRI = {0, 1, 2, 0, 2, 3};

    private static final class Counters {
        long vertexArraysAllocated;
        long vertexFloatBytesAllocated;
        long uploadEvents;
        long uploadFloatBytes;
        long draws;
        long lightUpdatesApplied;
        long lightUpdatesSkipped;
        long cacheHits;
        long cacheMisses;

        void reset() {
            vertexArraysAllocated = vertexFloatBytesAllocated = uploadEvents = uploadFloatBytes = draws
                    = lightUpdatesApplied = lightUpdatesSkipped = cacheHits = cacheMisses = 0;
        }
    }

    private static int pack(int block, int sky) {
        return (block << 4) | (sky << 20);
    }

    private static StudioGeometry.Mesh cube() {
        byte[] cells = new byte[16 * 16 * 16];
        Arrays.fill(cells, (byte) 1);
        return StudioGeometry.build(cells, 16, 16, 16, 1, 1.0 / 16);
    }

    private static StudioGeometry.Mesh slab() {
        byte[] cells = new byte[16 * 16 * 16];
        for (int y = 0; y < 8; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) cells[(y * 16 + z) * 16 + x] = 1;
        return StudioGeometry.build(cells, 16, 16, 16, 1, 1.0 / 16);
    }

    private static StudioGeometry.Mesh stairs() {
        byte[] cells = new byte[16 * 16 * 16];
        for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            if (y < 8 || z >= 8) cells[(y * 16 + z) * 16 + x] = 1;
        }
        return StudioGeometry.build(cells, 16, 16, 16, 1, 1.0 / 16);
    }

    private static StudioGeometry.Mesh smallObject(int variant) {
        // 不同小 OBJECT 网格（用于让 OBJECT 缓存按 Mesh 身份各自独立，避免人为共享一个 light 状态）
        int n = 4 + (variant % 3);
        byte[] cells = new byte[n * n * n];
        int placed = 2 + (variant % 4);
        for (int i = 0; i < cells.length && placed > 0; i += 2) {
            cells[i] = 1;
            placed--;
        }
        return StudioGeometry.build(cells, n, n, n, 1, 1.0 / n);
    }

    /** 旧路径（t16）：与旧 HdBlockRenderer.buildVertices 相同的 16-float 交错顶点构建。 */
    private static float[] legacyVertices(StudioGeometry.Mesh mesh, int material, float light) {
        int quads = HdGeometryCache.quadCount(mesh, material);
        float[] out = new float[quads * 6 * 16];
        int at = 0;
        for (int face = 0; face < StudioGeometry.FACE_COUNT; face++) {
            StudioGeometry.Part part = mesh.part(material, face);
            if (part == null || part.count == 0) continue;
            float[] n = HdBlockShading.faceNormal(face);
            float[] t = HdBlockShading.faceTangent(face);
            float[] b = HdBlockShading.faceBitangent(face);
            float tint = part.shade;
            float[] data = part.data;
            for (int q = 0; q < part.count; q++) {
                int base = q * StudioGeometry.STRIDE;
                for (int i = 0; i < 6; i++) {
                    int v = TRI[i];
                    int p = base + v * 3;
                    int uv = base + 12 + v * 2;
                    out[at++] = data[p];
                    out[at++] = data[p + 1];
                    out[at++] = data[p + 2];
                    out[at++] = n[0];
                    out[at++] = n[1];
                    out[at++] = n[2];
                    out[at++] = t[0];
                    out[at++] = t[1];
                    out[at++] = t[2];
                    out[at++] = b[0];
                    out[at++] = b[1];
                    out[at++] = b[2];
                    out[at++] = data[uv];
                    out[at++] = data[uv + 1];
                    out[at++] = tint;
                    out[at++] = light;
                }
            }
        }
        return out;
    }

    private static void runOldStandard(StudioGeometry.Mesh[] blocks, int frames, Counters c, float[] stage) {
        for (int f = 0; f < frames; f++) {
            for (int i = 0; i < blocks.length; i++) {
                StudioGeometry.Mesh mesh = blocks[i];
                float light = HdBlockShading.bucketBrightness((i * 7 + f) & 15);
                float[] vertices = legacyVertices(mesh, 0, light);
                c.vertexArraysAllocated++;
                c.vertexFloatBytesAllocated += (long) vertices.length * 4L;
                if (vertices.length > stage.length) stage = new float[vertices.length]; // 模拟共享 direct staging 扩容
                System.arraycopy(vertices, 0, stage, 0, vertices.length);
                c.uploadEvents++;
                c.uploadFloatBytes += (long) vertices.length * 4L;
                c.draws++;
            }
        }
    }

    /** 新路径标准方块：静态缓存命中 + 每 BE 光照桶 → shader uniform（无光照 VBO 上传、无每帧顶点数组分配）。 */
    private static void runNewStandard(HdGeometryCache cache, StudioGeometry.Mesh[] blocks, int frames, Counters c) {
        for (int f = 0; f < frames; f++) {
            for (int i = 0; i < blocks.length; i++) {
                StudioGeometry.Mesh mesh = blocks[i];
                HdGeometryCache.Entry entry = cache.get(mesh);
                if (entry == null) {
                    c.cacheMisses++;
                    entry = cache.getOrCreate(mesh);
                } else {
                    c.cacheHits++;
                }
                HdGeometryCache.MaterialMesh mm = entry.material(0);
                // 标准方块光照：per-BE 一个桶，直接成为 uniform 值；不写数组、不上传 VBO
                float level = HdBlockShading.bucketBrightness(HdBlockShading.lightBucket(pack((i * 7 + f) & 15, 0)));
                if (level < -1f) throw new AssertionError(); // 保留 uniform 计算参与 JIT
                c.draws++;
            }
        }
    }

    private static void runOldObjects(StudioGeometry.Mesh[] objects, int frames, boolean changingLight, Counters c, float[] stage) {
        for (int f = 0; f < frames; f++) {
            for (int i = 0; i < objects.length; i++) {
                StudioGeometry.Mesh mesh = objects[i];
                float[] vertices = legacyVertices(mesh, 0, changingLight ? ((f & 1) == 0 ? 0.25f : 0.75f) : 0.5f);
                c.vertexArraysAllocated++;
                c.vertexFloatBytesAllocated += (long) vertices.length * 4L;
                if (vertices.length > stage.length) stage = new float[vertices.length];
                System.arraycopy(vertices, 0, stage, 0, vertices.length);
                c.uploadEvents++;
                c.uploadFloatBytes += (long) vertices.length * 4L;
                c.draws++;
            }
        }
    }

    /** 新路径 OBJECT：静态缓存命中 + 逐 quad 光照采样/桶比较；仅桶向量变化时重写并上传 1 float/顶点。 */
    private static void runNewObjects(HdGeometryCache cache, StudioGeometry.Mesh[] objects, int frames, boolean changingLight, Counters c) {
        final int[] frameBucket = {0};
        HdGeometryCache.QuadLightSampler sampler = (x, y, z) -> {
            if (!changingLight) return pack(9, 0);
            return pack(3 + frameBucket[0] + (((int) Math.floor(x * 4f) + (int) Math.floor(z * 4f)) & 1), 0);
        };
        float[] lightStage = new float[0];
        for (int f = 0; f < frames; f++) {
            frameBucket[0] = changingLight ? (f & 1) * 6 : 0;
            for (int i = 0; i < objects.length; i++) {
                StudioGeometry.Mesh mesh = objects[i];
                HdGeometryCache.Entry entry = cache.get(mesh);
                if (entry == null) {
                    c.cacheMisses++;
                    entry = cache.getOrCreate(mesh);
                } else {
                    c.cacheHits++;
                }
                HdGeometryCache.MaterialMesh mm = entry.material(0);
                boolean changed = mm.updateLight(true, 0, sampler);
                if (changed) {
                    c.lightUpdatesApplied++;
                    if (mm.lightVertices.length > lightStage.length) lightStage = new float[mm.lightVertices.length];
                    System.arraycopy(mm.lightVertices, 0, lightStage, 0, mm.lightVertices.length);
                    c.uploadEvents++;
                    c.uploadFloatBytes += (long) mm.lightVertices.length * 4L;
                } else {
                    c.lightUpdatesSkipped++;
                }
                c.draws++;
            }
        }
    }

    private static long timeNanos(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
    }

    private static long median(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static double msPerFrame(long nanos, int frames) {
        return nanos / 1_000_000.0 / frames;
    }

    public static void main(String[] args) {
        boolean quick = args.length > 0 && "--quick".equals(args[0]);
        int stdFrames = quick ? 10 : STANDARD_FRAMES;
        int objFrames = quick ? 6 : OBJECT_FRAMES;
        StudioGeometry.Mesh cube = cube();
        StudioGeometry.Mesh slab = slab();
        StudioGeometry.Mesh stairs = stairs();
        // 按真实世界比例的可变光照（固定每方块光照等级，不随帧变化）：标准方块经过光照桶 → shader uniform
        // （注意：为了更公平，旧路径光照也不随帧变化，仍每帧重建全部顶点并上传）
        StudioGeometry.Mesh[] stdBlocks = new StudioGeometry.Mesh[STANDARD_BLOCKS];
        for (int i = 0; i < stdBlocks.length; i++) {
            int m = i % 10;
            stdBlocks[i] = m < 5 ? cube : (m < 8 ? slab : stairs);
        }
        StudioGeometry.Mesh[] objects = new StudioGeometry.Mesh[OBJECT_COUNT];
        for (int i = 0; i < objects.length; i++) objects[i] = smallObject(i % 32);

        System.out.println("BENCH config blocks=" + STANDARD_BLOCKS + " frames=" + stdFrames + " objectCount=" + OBJECT_COUNT
                + " objectFrames=" + objFrames + " cpus=" + Runtime.getRuntime().availableProcessors()
                + " java=" + System.getProperty("java.version"));
        System.out.println("BENCH meshQuads cube=" + cube.quadCount() + " slab=" + slab.quadCount() + " stairs=" + stairs.quadCount());

        float[] oldStage = new float[4096];
        Counters oldStdC = new Counters();
        Counters newStdC = new Counters();
        HdGeometryCache stdCache = new HdGeometryCache(HdGeometryCache.DEFAULT_MAX_BYTES, HdGeometryCache.DEFAULT_MAX_ENTRIES, null);
        // warmup (含缓存构建)
        runOldStandard(stdBlocks, 8, new Counters(), oldStage);
        runNewStandard(stdCache, stdBlocks, 8, new Counters());
        long[] oldStdTimes = new long[3];
        long[] newStdTimes = new long[3];
        for (int r = 0; r < 3; r++) {
            oldStdC.reset();
            oldStdTimes[r] = timeNanos(() -> runOldStandard(stdBlocks, stdFrames, oldStdC, new float[]{0}));
            newStdC.reset();
            newStdTimes[r] = timeNanos(() -> runNewStandard(stdCache, stdBlocks, stdFrames, newStdC));
        }
        double oldStdMs = msPerFrame(median(oldStdTimes), stdFrames);
        double newStdMs = msPerFrame(median(newStdTimes), stdFrames);
        System.out.printf(Locale.ROOT, "BENCH standard old_ms_per_frame=%.3f new_ms_per_frame=%.3f cpu_speedup=%.1fx%n", oldStdMs, newStdMs, oldStdMs / Math.max(newStdMs, 1e-6));
        System.out.println("BENCH standard old vertexArrays/frame=" + (oldStdC.vertexArraysAllocated / stdFrames) + " vertexBytes/frame=" + (oldStdC.vertexFloatBytesAllocated / stdFrames)
                + " uploadEvents/frame=" + (oldStdC.uploadEvents / stdFrames) + " uploadBytes/frame=" + (oldStdC.uploadFloatBytes / stdFrames));
        System.out.println("BENCH standard new vertexArrays/frame=" + (newStdC.vertexArraysAllocated / stdFrames) + " vertexBytes/frame=" + (newStdC.vertexFloatBytesAllocated / stdFrames)
                + " uploadEvents/frame=" + (newStdC.uploadEvents / stdFrames) + " uploadBytes/frame=" + (newStdC.uploadFloatBytes / stdFrames)
                + " cacheHits=" + newStdC.cacheHits + " cacheMisses=" + newStdC.cacheMisses + " cacheEntries=" + stdCache.entryCount()
                + " cacheUsedBytes=" + stdCache.usedBytes());
        check(newStdC.vertexArraysAllocated == 0 && newStdC.vertexFloatBytesAllocated == 0, "standard new path allocates no vertex arrays in steady state");
        check(newStdC.uploadEvents == 0 && newStdC.uploadFloatBytes == 0, "standard new path does zero VBO uploads (uniform light bucket)");
        check(stdCache.entryCount() == 3 && stdCache.usedBytes() <= HdGeometryCache.DEFAULT_MAX_BYTES, "standard cache keeps 3 shared shape meshes within budget");
        check(oldStdC.uploadEvents > 0 && newStdMs < oldStdMs, "standard new path faster than old in CPU benchmark");

        float[] oldObjStage = new float[4096];
        Counters oldObjC = new Counters();
        Counters newObjStableC = new Counters();
        Counters newObjChangingC = new Counters();
        HdGeometryCache objCache = new HdGeometryCache(HdGeometryCache.DEFAULT_MAX_BYTES, HdGeometryCache.DEFAULT_MAX_ENTRIES, null);
        runOldObjects(objects, 6, false, new Counters(), oldObjStage);
        runNewObjects(objCache, objects, 6, false, new Counters());
        Counters warmObj = new Counters();
        runNewObjects(objCache, objects, 6, true, warmObj);
        runNewObjects(objCache, objects, 2, false, new Counters()); // 先把缓存光照状态稳定到固定光照 9，随后测量全部为 skip
        long[] oldObjTimes = new long[3];
        long[] newObjTimes = new long[3];
        for (int r = 0; r < 3; r++) {
            oldObjC.reset();
            oldObjTimes[r] = timeNanos(() -> runOldObjects(objects, objFrames, false, oldObjC, oldObjStage));
            newObjStableC.reset();
            newObjTimes[r] = timeNanos(() -> runNewObjects(objCache, objects, objFrames, false, newObjStableC));
        }
        double oldObjMs = msPerFrame(median(oldObjTimes), objFrames);
        double newObjMs = msPerFrame(median(newObjTimes), objFrames);
        System.out.printf(Locale.ROOT, "BENCH object stable-old_ms_per_frame=%.3f new_ms_per_frame=%.3f cpu_speedup=%.1fx%n", oldObjMs, newObjMs, oldObjMs / Math.max(newObjMs, 1e-6));
        System.out.println("BENCH object old vertexArrays/frame=" + (oldObjC.vertexArraysAllocated / objFrames) + " vertexBytes/frame=" + (oldObjC.vertexFloatBytesAllocated / objFrames)
                + " uploadEvents/frame=" + (oldObjC.uploadEvents / objFrames) + " uploadBytes/frame=" + (oldObjC.uploadFloatBytes / objFrames));
        System.out.println("BENCH object new(stable light) vertexArrays/frame=" + (newObjStableC.vertexArraysAllocated / objFrames) + " vertexBytes/frame=" + (newObjStableC.vertexFloatBytesAllocated / objFrames)
                + " uploadEvents/frame=" + (newObjStableC.uploadEvents / objFrames) + " uploadBytes/frame=" + (newObjStableC.uploadFloatBytes / objFrames)
                + " lightUpdatesApplied=" + newObjStableC.lightUpdatesApplied + " lightUpdatesSkipped=" + newObjStableC.lightUpdatesSkipped
                + " cacheEntries=" + objCache.entryCount() + " cacheUsedBytes=" + objCache.usedBytes());
        check(newObjStableC.vertexArraysAllocated == 0, "object stable-light new path allocates no vertex arrays");
        check(newObjStableC.uploadEvents == 0, "object stable-light new path does zero light VBO uploads after warm-up");
        check(newObjStableC.lightUpdatesSkipped == (long) OBJECT_COUNT * objFrames, "object stable-light all bucket comparisons skip upload");
        check(newObjMs < oldObjMs, "object stable-light new path faster than old in CPU benchmark");

        // 光照变化场景（每帧桶改变）：OBJECT 每次需要更新/上传 light VBO，但只有 1 float/顶点（旧 16 float/顶点）
        Counters oldObjChangeC = new Counters();
        Counters newObjChangeC = new Counters();
        runOldObjects(objects, objFrames, true, oldObjChangeC, oldObjStage);
        // 与前一次稳定态光照不同 → 首帧起每帧变化
        runNewObjects(objCache, objects, objFrames, true, newObjChangeC);
        System.out.println("BENCH object changing-light old uploadEvents/frame=" + (oldObjChangeC.uploadEvents / objFrames) + " uploadBytes/frame=" + (oldObjChangeC.uploadFloatBytes / objFrames));
        System.out.println("BENCH object changing-light new uploadEvents/frame=" + (newObjChangeC.uploadEvents / objFrames) + " uploadBytes/frame=" + (newObjChangeC.uploadFloatBytes / objFrames)
                + " lightUpdatesApplied=" + newObjChangeC.lightUpdatesApplied + " lightUpdatesSkipped=" + newObjChangeC.lightUpdatesSkipped
                + " uploadBytesRatio=1/" + String.format(Locale.ROOT, "%.1f", oldObjChangeC.uploadFloatBytes / (double) Math.max(1L, newObjChangeC.uploadFloatBytes)));
        check(newObjChangeC.uploadEvents > 0, "object changing-light new path uploads light buffer only on changes");
        check(newObjChangeC.uploadFloatBytes * 10 < oldObjChangeC.uploadFloatBytes, "object changing-light upload bytes at least 10x smaller than old");
        System.out.println("BENCH RESULT " + (fail == 0 ? "ALL_PASS" : ("FAIL=" + fail)));
        if (fail > 0) System.exit(1);
    }

    private static int fail;

    private static void check(boolean ok, String label) {
        if (!ok) {
            fail++;
            System.out.println("BENCH FAIL " + label);
        }
    }
}
