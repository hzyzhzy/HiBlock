package com.hzy.aidstudio.client.hd;

import com.hzy.aidstudio.client.StudioGeometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 纯 JVM 测试 HdGeometryCache（不依赖 Minecraft/LWJGL）：
 * 静态顶点布局与旧逐帧 16-float 构建逐值一致；光照桶无损/只在变化时更新；OBJECT 逐 quad 采样；
 * LRU 字节/条目上限、超大回退、clear 回调与内存上界。
 */
public final class HdGeometryCacheTest {
    private static int pass;
    private static int fail;

    private static void check(boolean ok, String label) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL " + label);
        }
    }

    private static void eq(long actual, long expected, String label) {
        check(actual == expected, label + " expected=" + expected + " actual=" + actual);
    }

    private static void near(float actual, float expected, float eps, String label) {
        check(Math.abs(actual - expected) <= eps, label + " expected=" + expected + " actual=" + actual);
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

    private static StudioGeometry.Mesh twoVoxelsOneMaterial() {
        return StudioGeometry.build(new byte[]{1, 1}, 2, 1, 1, 1, 0.5);
    }

    private static StudioGeometry.Mesh twoVoxelsTwoMaterials() {
        return StudioGeometry.build(new byte[]{1, 2}, 2, 1, 1, 2, 0.5);
    }

    private static StudioGeometry.Mesh cubicVoxels(int n, int cellsCount) {
        // n^3 网格中前 cellsCount 个体素为实体（用于制造不同大小条目/压力测试）
        int volume = n * n * n;
        byte[] cells = new byte[volume];
        int placed = 0;
        for (int i = 0; i < volume && placed < cellsCount; i++) {
            // 稀疏隔一个放一个，制造大量暴露面
            if ((i & 1) == 0) {
                cells[i] = 1;
                placed++;
            }
        }
        return StudioGeometry.build(cells, n, n, n, 1, 1.0 / n);
    }

    /** 与旧 HdBlockRenderer.buildVertices 相同的 16-float 交错顶点（含连续 light 浮点）。 */
    private static float[] legacyVertices(StudioGeometry.Mesh mesh, int material, float light) {
        int quads = HdGeometryCache.quadCount(mesh, material);
        float[] out = new float[quads * 6 * 16];
        int[] tri = {0, 1, 2, 0, 2, 3};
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
                    int v = tri[i];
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

    public static void main(String[] args) {
        testStaticLayoutMatchesLegacy();
        testUniformLight();
        testPerQuadLight();
        testBucketEquivalence();
        testLRUAndCallbacks();
        testMaxEntries();
        testOversizedReject();
        testMemoryBoundStress();
        testEstimateAndEmptyMaterial();
        System.out.println("SUMMARY pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    private static void testStaticLayoutMatchesLegacy() {
        StudioGeometry.Mesh[] meshes = {cube(), slab(), stairs(), twoVoxelsOneMaterial(), twoVoxelsTwoMaterials()};
        for (StudioGeometry.Mesh mesh : meshes) {
            for (int m = 0; m < mesh.materials; m++) {
                HdGeometryCache.MaterialMesh mm = HdGeometryCache.buildMaterial(mesh, m);
                float light = 0.8f;
                float[] legacy = legacyVertices(mesh, m, light);
                eq(legacy.length, mm.vertexCount * 16, "legacy length = vertices*16");
                eq(mm.staticVertices.length, mm.vertexCount * 15, "static length = vertices*15");
                eq(mm.lightVertices.length, mm.vertexCount, "light length = vertices");
                eq(mm.quadCount, HdGeometryCache.quadCount(mesh, m), "quad count");
                int mismatches = 0;
                for (int v = 0; v < mm.vertexCount; v++) {
                    for (int f = 0; f < 15; f++) {
                        if (Float.floatToIntBits(mm.staticVertices[v * 15 + f]) != Float.floatToIntBits(legacy[v * 16 + f])) mismatches++;
                    }
                }
                eq(mismatches, 0, "static vertex floats bit-identical to legacy 16-float prefix (material " + m + ")");
                for (int q = 0; q < mm.quadCount; q++) {
                    eq(mm.lightBuckets[q], -1, "initial bucket -1");
                    check(!mm.hasLight(q), "initial hasLight false");
                    eq(Float.floatToIntBits(mm.lightVertices[q * 6]), Float.floatToIntBits(0f), "initial light zero");
                }
                // centers 与 StudioGeometry Part 的 quad 中心一致（按面遍历顺序）
                int qIndex = 0;
                int centerMismatch = 0;
                for (int face = 0; face < 6; face++) {
                    StudioGeometry.Part part = mesh.part(m, face);
                    if (part == null) continue;
                    for (int q = 0; q < part.count; q++) {
                        int base = q * StudioGeometry.STRIDE;
                        for (int k = 0; k < 3; k++) {
                            if (Float.floatToIntBits(mm.quadCenters[qIndex * 3 + k]) != Float.floatToIntBits(part.data[base + 20 + k])) centerMismatch++;
                        }
                        qIndex++;
                    }
                }
                eq(centerMismatch, 0, "quad centers copied exactly from geometry");
                eq(qIndex, mm.quadCount, "quad index count");
            }
        }
        eq(cube().quadCount() >= 6 ? 1 : 0, 1, "cube mesh built");
        check(cube().quadCount() == 6, "cube has 6 merged quads, got " + cube().quadCount());
        check(slab().quadCount() == 6, "slab has 6 quads");
    }

    private static void testUniformLight() {
        StudioGeometry.Mesh cube = cube();
        HdGeometryCache.MaterialMesh mm = HdGeometryCache.buildMaterial(cube, 0);
        check(mm.updateLight(false, pack(15, 15), null), "first uniform update uploads");
        for (int q = 0; q < mm.quadCount; q++) {
            eq(mm.bucketAt(q), 15, "bucket 15");
            eq(Float.floatToIntBits(mm.lightAt(q)), Float.floatToIntBits(1.0f), "light level 15 -> 1.0");
            check(mm.hasLight(q), "hasLight true after update");
        }
        check(!mm.updateLight(false, pack(15, 15), null), "same uniform light -> no upload");
        check(mm.updateLight(false, pack(7, 0), null), "block 7 change -> upload");
        for (int q = 0; q < mm.quadCount; q++) {
            eq(mm.bucketAt(q), 7, "bucket 7");
            near(mm.lightAt(q), 7f / 15f, 1e-7f, "light = 7/15");
            for (int v = 0; v < 6; v++) near(mm.lightVertices[q * 6 + v], 7f / 15f, 1e-7f, "all 6 vertices get quad light");
        }
        check(mm.updateLight(false, pack(0, 12), null), "sky 12 change -> upload");
        eq(mm.bucketAt(0), 12, "bucket 12 from sky");
        near(mm.lightAt(0), 0.8f, 1e-6f, "12/15 = 0.8");
        check(!mm.updateLight(false, pack(0, 12), null), "unchanged again -> no upload");
        check(mm.updateLight(false, pack(0, 0), null), "dark change -> upload");
        eq(mm.bucketAt(0), 0, "bucket 0");
        eq(Float.floatToIntBits(mm.lightAt(0)), Float.floatToIntBits(0f), "dark light 0");
    }

    private static void testPerQuadLight() {
        StudioGeometry.Mesh mesh = twoVoxelsOneMaterial();
        HdGeometryCache.MaterialMesh mm = HdGeometryCache.buildMaterial(mesh, 0);
        int quads = mm.quadCount;
        final int[] calls = {0};
        final int[] mode = {0};
        HdGeometryCache.QuadLightSampler sampler = (x, y, z) -> {
            calls[0]++;
            int idx = Math.min(quads - 1, Math.max(0, (int) Math.floor(x * 2f))); // x 0..0.5 / 0.5..1 → 0/1
            if (mode[0] == 0) return pack(4 + (idx % 2) * 8, 0); // 4 or 12
            // 只让 x<0.5 的 quad 跳到 15，其余保持原值
            return x < 0.5f ? pack(15, 0) : pack((4 + (idx % 2) * 8), 0);
        };
        check(mm.updateLight(true, 0, sampler), "first per-quad update uploads");
        eq(calls[0], quads, "sampler called once per quad");
        int[] firstBuckets = new int[quads];
        float[] firstLights = new float[quads];
        for (int q = 0; q < quads; q++) {
            firstBuckets[q] = mm.bucketAt(q);
            firstLights[q] = mm.lightAt(q);
        }
        calls[0] = 0;
        check(!mm.updateLight(true, 0, sampler), "same per-quad lights -> no upload");
        eq(calls[0], quads, "sampler still called once per quad on compare");
        calls[0] = 0;
        mode[0] = 1;
        check(mm.updateLight(true, 0, sampler), "one quad bucket changed -> upload");
        eq(calls[0], quads, "sampler called per quad after change");
        int changed = 0;
        for (int q = 0; q < quads; q++) {
            float cx = mm.quadCenters[q * 3];
            int expected = cx < 0.5f ? 15 : firstBuckets[q];
            eq(mm.bucketAt(q), expected, "per-quad bucket updated only where sampler changed");
            near(mm.lightAt(q), expected / 15f, 1e-6f, "per-quad light value");
            if (mm.bucketAt(q) != firstBuckets[q]) changed++;
        }
        check(changed > 0, "at least one quad changed bucket");
        boolean threw = false;
        try {
            mm.updateLight(true, 0, null);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "perQuad update requires sampler");
    }

    private static void testBucketEquivalence() {
        for (int block = 0; block <= 15; block++) {
            for (int sky = 0; sky <= 15; sky++) {
                int packed = pack(block, sky);
                float original = HdBlockShading.packedLightBrightness(packed);
                int bucket = HdBlockShading.lightBucket(packed);
                float quantized = HdBlockShading.bucketBrightness(bucket);
                near(quantized, original, 1e-6f, "bucket brightness equals original packed brightness (" + block + "," + sky + ")");
                eq(bucket, Math.max(block, sky), "bucket equals max(block,sky) light level");
            }
        }
        eq(HdBlockShading.lightBucket(pack(0, 0)), 0, "dark bucket 0");
        eq(HdBlockShading.lightBucket(0x00F000F0), 15, "FULL_BRIGHT bucket 15");
        near(HdBlockShading.bucketBrightness(-5), 0f, 1e-7f, "bucket clamp low");
        near(HdBlockShading.bucketBrightness(99), 1f, 1e-7f, "bucket clamp high");
    }

    private static void testLRUAndCallbacks() {
        StudioGeometry.Mesh a = cube();
        StudioGeometry.Mesh b = slab();
        StudioGeometry.Mesh c = stairs();
        long ea = HdGeometryCache.estimateBytes(a);
        long eb = HdGeometryCache.estimateBytes(b);
        long ec = HdGeometryCache.estimateBytes(c);
        check(ea > 0 && eb > 0 && ec > 0, "estimates positive");
        List<StudioGeometry.Mesh> evicted = new ArrayList<>();
        // 容量够放 a + 最大者，但放不下 a+b+c；插入 c 时只需并只会淘汰 LRU 的 b
        HdGeometryCache cache = new HdGeometryCache(ea + Math.max(eb, ec) + 10, 100, e -> evicted.add(e.mesh));
        check(cache.get(a) == null, "miss before insert");
        HdGeometryCache.Entry eaEntry = cache.getOrCreate(a);
        check(eaEntry != null && eaEntry.bytes == ea, "entry a bytes estimate");
        check(cache.getOrCreate(b) != null, "entry b created");
        eq(cache.usedBytes(), ea + eb, "used = a + b");
        check(cache.get(a) == eaEntry, "hit returns same entry");
        eq(cache.hitCount(), 1, "hit count 1");
        eq(cache.missCount(), 2, "miss count 2");
        HdGeometryCache.Entry ecEntry = cache.getOrCreate(c);
        check(ecEntry != null, "entry c created after eviction");
        check(evicted.size() == 1 && evicted.get(0) == b, "LRU evicted b (a was accessed more recently)");
        eq(cache.evictionCount(), 1, "eviction count 1");
        check(cache.get(b) == null, "b no longer cached");
        check(cache.get(c) == ecEntry && cache.get(a) == eaEntry, "a and c still cached");
        check(cache.usedBytes() == ea + ec, "used = a + c after eviction");
        check(cache.usedBytes() <= cache.maxBytes(), "used within maxBytes");
        cache.clear();
        eq(cache.usedBytes(), 0, "clear resets usedBytes");
        eq(cache.entryCount(), 0, "clear resets entries");
        eq(cache.clearCount(), 1, "clear counter");
        check(evicted.size() == 3, "clear callback invoked for remaining entries (a and c)");
    }

    private static void testMaxEntries() {
        StudioGeometry.Mesh a = cube();
        StudioGeometry.Mesh b = slab();
        StudioGeometry.Mesh c = stairs();
        List<StudioGeometry.Mesh> evicted = new ArrayList<>();
        HdGeometryCache cache = new HdGeometryCache(1024 * 1024, 2, e -> evicted.add(e.mesh));
        cache.getOrCreate(a);
        cache.getOrCreate(b);
        cache.get(b); // refresh b
        cache.getOrCreate(c);
        eq(cache.entryCount(), 2, "entry count capped at 2");
        check(evicted.size() == 1 && evicted.get(0) == a, "maxEntries eviction removes LRU a");
        check(cache.get(a) == null && cache.get(b) != null && cache.get(c) != null, "b,c retained");
    }

    private static void testOversizedReject() {
        StudioGeometry.Mesh cube = cube();
        long cubeBytes = HdGeometryCache.estimateBytes(cube);
        HdGeometryCache cache = new HdGeometryCache(cubeBytes - 1, 100, null);
        check(cache.getOrCreate(cube) == null, "entry larger than maxBytes rejected");
        eq(cache.oversizedRejectCount(), 1, "oversized counter");
        eq(cache.usedBytes(), 0, "nothing cached");
        eq(cache.entryCount(), 0, "no entries");
        check(cache.get(cube) == null, "rejected entry absent");
        HdGeometryCache exact = new HdGeometryCache(cubeBytes, 100, null);
        check(exact.getOrCreate(cube) != null, "entry equal to maxBytes accepted");
        eq(exact.usedBytes(), cubeBytes, "used bytes exact");
    }

    private static void testMemoryBoundStress() {
        long maxBytes = 24 * 1024;
        int maxEntries = 40;
        final int[] evictedCount = {0};
        HdGeometryCache cache = new HdGeometryCache(maxBytes, maxEntries, e -> evictedCount[0]++);
        int inserted = 0;
        for (int i = 0; i < 160; i++) {
            int n = 2 + (i % 4);
            int voxels = 1 + (i % 9);
            StudioGeometry.Mesh mesh = cubicVoxels(n, voxels);
            HdGeometryCache.Entry e = cache.getOrCreate(mesh);
            if (e != null) {
                inserted++;
                check(e.bytes == HdGeometryCache.estimateBytes(mesh), "entry bytes equals estimate");
                long sum = HdGeometryCache.OVERHEAD_PER_ENTRY;
                for (HdGeometryCache.MaterialMesh mm : e.materials) sum += mm.bytes;
                eq(sum, e.bytes, "estimateBytes equals sum of material estimates + entry overhead");
            }
            check(cache.usedBytes() <= maxBytes, "usedBytes <= maxBytes after insert " + i);
            check(cache.entryCount() <= maxEntries, "entryCount <= maxEntries after insert " + i);
        }
        check(inserted > 10, "stress inserted enough entries: " + inserted);
        check(cache.evictionCount() > 0 || evictedCount[0] > 0, "stress exercised evictions");
        eq(cache.entryCount() + evictedCount[0] + cache.oversizedRejectCount(), cache.missCount(), "entries + evicted + oversized == misses");
        int before = cache.entryCount();
        cache.clear();
        eq(evictedCount[0], cache.missCount() - cache.oversizedRejectCount(), "clear callback delivered all inserted entries exactly once");
        eq(before + cache.evictionCount() - cache.evictionCount(), before, "sanity");
    }

    private static void testEstimateAndEmptyMaterial() {
        eq(HdGeometryCache.estimateMaterialBytes(0), HdGeometryCache.OVERHEAD_PER_MATERIAL, "zero quads overhead");
        eq(HdGeometryCache.estimateMaterialBytes(6), 6 * 397L + 160, "6 quads bytes");
        StudioGeometry.Mesh cube = cube();
        eq(HdGeometryCache.estimateBytes(cube), 64 + 6 * 397L + 160, "cube entry bytes formula");
        // 一个空材质（全部为另一材质）不会崩溃
        StudioGeometry.Mesh twoMat = twoVoxelsTwoMaterials();
        HdGeometryCache.MaterialMesh m0 = HdGeometryCache.buildMaterial(twoMat, 0);
        HdGeometryCache.MaterialMesh m1 = HdGeometryCache.buildMaterial(twoMat, 1);
        check(m0.quadCount > 0 && m1.quadCount > 0, "two materials both have quads");
        eq(m0.quadCount + m1.quadCount, twoMat.quadCount(), "per-material quads sum to mesh quads");
        HdGeometryCache.Entry e = new HdGeometryCache(1024 * 1024, 16, null).getOrCreate(twoMat);
        check(e != null && e.materials.length == 2, "multi-material entry");
        eq(e.bytes, 64 + m0.bytes + m1.bytes, "multi-material entry bytes");
    }
}
