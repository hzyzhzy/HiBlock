package com.hzy.aidstudio.client.hd;

import com.hzy.aidstudio.client.StudioGeometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Consumer;

/**
 * HD 默认方块静态几何缓存 + 光照桶状态（纯 Java，不依赖 Minecraft/LWJGL，可普通 JVM 测试/基准）。
 *
 * <p>旧路径每个 BE 每材质每帧都从 StudioGeometry.Mesh 重建 16-float 顶点数组、创建 direct FloatBuffer 并 glBufferData 全量上传。
 * 这里的静态部分（Position/Normal/Tangent/Bitangent/UV0/Tint = 15 floats/顶点）只从 Mesh 构建一次；
 * 每 quad 记录中心点（OBJECT 逐 quad 采样世界光照用）与 0..15 光照桶（原版 packed light 的 block/sky 等级本来就是 0..15，
 * bucket/15 与原亮度在浮点误差内一致，不降级画面）。光照属性 1 float/顶点只在桶变化时重填，并返回是否需要上传 light VBO。
 *
 * <p>缓存键是 StudioGeometry.Mesh 对象身份：设计 revision 变化会产生新 Mesh 对象（新条目），旧条目由 LRU/登出/资源重载淘汰；
 * 标准形态的 Mesh 由 StandardShapes 固定复用。以 bytes 与条目数双重上限约束；单个条目超过 maxBytes 时拒绝缓存（调用方走流式回退），
 * 因此 usedBytes 恒 ≤ maxBytes、entryCount 恒 ≤ maxEntries（严格内存上界 = maxBytes + 调用方临时流式顶点）。
 */
public final class HdGeometryCache {
    /** 静态顶点：Position3 + Normal3 + Tangent3 + Bitangent3 + UV0(2) + Tint(1) = 15 floats（光照单独 1 float/顶点）。 */
    public static final int FLOATS_PER_STATIC_VERTEX = 15;
    public static final int VERTICES_PER_QUAD = 6;
    public static final int STATIC_FLOATS_PER_QUAD = FLOATS_PER_STATIC_VERTEX * VERTICES_PER_QUAD;
    public static final int LIGHT_FLOATS_PER_QUAD = VERTICES_PER_QUAD;
    /** 每 quad：static 90 floats + light 6 floats + center 3 floats = 99*4=396 B，再加 1 B 光照桶 = 397 B。 */
    public static final long BYTES_PER_QUAD = 397L;
    public static final long OVERHEAD_PER_MATERIAL = 160;
    public static final long OVERHEAD_PER_ENTRY = 64;

    public static final long DEFAULT_MAX_BYTES = 16L * 1024 * 1024;
    public static final int DEFAULT_MAX_ENTRIES = 1024;
    public static final long MIN_MAX_BYTES = 32L * 1024;
    public static final long MAX_MAX_BYTES = 256L * 1024 * 1024;
    public static final int MIN_MAX_ENTRIES = 8;
    public static final int MAX_MAX_ENTRIES = 16384;

    private static final int[] TRI = {0, 1, 2, 0, 2, 3};

    /** OBJECT 逐 quad 光照采样器（生产实现见 HdBlockRenderer，用可复用 MutableBlockPos 避免每 quad 分配 BlockPos）。 */
    public interface QuadLightSampler {
        /** @param localX/localY/localZ 相对 BE 原点的局部坐标（方块单位） */
        int packedLightAt(float localX, float localY, float localZ);
    }

    public static final class MaterialMesh {
        public final int material;
        public final int quadCount;
        public final int vertexCount;
        /** 15 floats/顶点：Position3 Normal3 Tangent3 Bitangent3 UV0(2) Tint(1)。 */
        public final float[] staticVertices;
        /** 1 float/顶点：光照桶亮度 bucket/15，仅在桶变化时由 updateLight 重写。 */
        public final float[] lightVertices;
        /** 3 floats/quad：局部中心（相对 BE 原点，方块单位）。 */
        public final float[] quadCenters;
        /** 每 quad 当前光照桶；-1 表示尚未写入。 */
        public final byte[] lightBuckets;
        public final long bytes;

        MaterialMesh(int material, int quadCount, float[] staticVertices, float[] lightVertices,
                     float[] quadCenters, byte[] lightBuckets) {
            this.material = material;
            this.quadCount = quadCount;
            this.vertexCount = quadCount * VERTICES_PER_QUAD;
            this.staticVertices = staticVertices;
            this.lightVertices = lightVertices;
            this.quadCenters = quadCenters;
            this.lightBuckets = lightBuckets;
            this.bytes = estimateMaterialBytes(quadCount);
        }

        public boolean hasLight(int quad) {
            int b = lightBuckets[quad] & 0xFF;
            return b <= 15;
        }

        public int bucketAt(int quad) {
            return lightBuckets[quad] & 0xFF;
        }

        public float lightAt(int quad) {
            return lightVertices[quad * VERTICES_PER_QUAD];
        }

        /**
         * 重新计算光照桶并返回“是否需要上传 light VBO”。不分配任何数组/sampler 仅 perQuad 时调用。
         * perQuad=false：所有 quad 使用同一个 basePackedLight（标准方块）。perQuad=true：用 quadCenters 调 sampler（OBJECT）。
         * 只有至少一个 quad 的桶变化时才重写 lightVertices（每 quad 6 顶点同值），否则完全不触碰数组。
         */
        public boolean updateLight(boolean perQuad, int basePackedLight, QuadLightSampler sampler) {
            boolean changed = false;
            if (!perQuad) {
                int bucket = HdBlockShading.lightBucket(basePackedLight);
                for (int q = 0; q < quadCount; q++) {
                    if ((lightBuckets[q] & 0xFF) != bucket) {
                        lightBuckets[q] = (byte) bucket;
                        changed = true;
                    }
                }
            } else {
                if (sampler == null) throw new IllegalArgumentException("perQuad light update requires sampler");
                for (int q = 0; q < quadCount; q++) {
                    int c = q * 3;
                    int packed = sampler.packedLightAt(quadCenters[c], quadCenters[c + 1], quadCenters[c + 2]);
                    int bucket = HdBlockShading.lightBucket(packed);
                    if ((lightBuckets[q] & 0xFF) != bucket) {
                        lightBuckets[q] = (byte) bucket;
                        changed = true;
                    }
                }
            }
            if (!changed) return false;
            for (int q = 0; q < quadCount; q++) {
                float value = HdBlockShading.bucketBrightness(lightBuckets[q] & 0xFF);
                int base = q * VERTICES_PER_QUAD;
                for (int i = 0; i < VERTICES_PER_QUAD; i++) lightVertices[base + i] = value;
            }
            return true;
        }
    }

    public static final class Entry {
        public final StudioGeometry.Mesh mesh;
        public final MaterialMesh[] materials;
        public final long bytes;
        long lastAccess;

        Entry(StudioGeometry.Mesh mesh, MaterialMesh[] materials, long bytes) {
            this.mesh = mesh;
            this.materials = materials;
            this.bytes = bytes;
        }

        public MaterialMesh material(int m) {
            return m >= 0 && m < materials.length ? materials[m] : null;
        }
    }

    private final IdentityHashMap<StudioGeometry.Mesh, Entry> entries = new IdentityHashMap<>();
    private final Consumer<Entry> onEvict;
    private final long maxBytes;
    private final int maxEntries;
    private long usedBytes;
    private long accessClock;
    private long hits;
    private long misses;
    private long evictions;
    private long oversizedRejects;
    private long clears;

    /** 生产默认：16 MiB / 1024 条，无淘汰回调（便于测试）；带回调的构造供渲染器删除 GL 资源。 */
    public HdGeometryCache(long maxBytes, int maxEntries, Consumer<Entry> onEvict) {
        if (maxBytes < 1) throw new IllegalArgumentException("maxBytes 必须 > 0");
        if (maxEntries < 1) throw new IllegalArgumentException("maxEntries 必须 > 0");
        this.maxBytes = maxBytes;
        this.maxEntries = maxEntries;
        this.onEvict = onEvict;
    }

    public long maxBytes() {
        return maxBytes;
    }

    public int maxEntries() {
        return maxEntries;
    }

    public long usedBytes() {
        return usedBytes;
    }

    public int entryCount() {
        return entries.size();
    }

    public long hitCount() {
        return hits;
    }

    public long missCount() {
        return misses;
    }

    public long evictionCount() {
        return evictions;
    }

    public long oversizedRejectCount() {
        return oversizedRejects;
    }

    public long clearCount() {
        return clears;
    }

    public void resetStats() {
        hits = 0;
        misses = 0;
        evictions = 0;
        oversizedRejects = 0;
        clears = 0;
    }

    /** 命中：刷新 LRU 访问序并返回已有条目；不创建/不分配数组。 */
    public Entry get(StudioGeometry.Mesh mesh) {
        Entry existing = entries.get(mesh);
        if (existing != null) {
            existing.lastAccess = ++accessClock;
            hits++;
        }
        return existing;
    }

    /**
     * 取缓存，不存在则按 LRU 淘汰足够条目后构建；单条目 > maxBytes 或在 maxEntries 约束下无法容纳时返回 null
     * （调用方必须走不缓存的流式回退，本缓存保证 usedBytes ≤ maxBytes 且 entryCount ≤ maxEntries）。
     */
    public Entry getOrCreate(StudioGeometry.Mesh mesh) {
        Entry existing = entries.get(mesh);
        if (existing != null) {
            existing.lastAccess = ++accessClock;
            hits++;
            return existing;
        }
        misses++;
        long need = estimateBytes(mesh);
        if (need > maxBytes || maxEntries < 1) {
            oversizedRejects++;
            return null;
        }
        while (!entries.isEmpty() && (usedBytes + need > maxBytes || entries.size() + 1 > maxEntries)) {
            Entry victim = null;
            for (Entry candidate : entries.values()) {
                if (victim == null || candidate.lastAccess < victim.lastAccess) victim = candidate;
            }
            if (victim == null) break;
            entries.remove(victim.mesh);
            usedBytes -= victim.bytes;
            evictions++;
            if (onEvict != null) onEvict.accept(victim);
        }
        if (usedBytes + need > maxBytes || entries.size() + 1 > maxEntries) {
            oversizedRejects++;
            return null;
        }
        MaterialMesh[] mats = new MaterialMesh[mesh.materials];
        for (int m = 0; m < mats.length; m++) mats[m] = buildMaterial(mesh, m);
        Entry created = new Entry(mesh, mats, need);
        created.lastAccess = ++accessClock;
        entries.put(mesh, created);
        usedBytes += need;
        return created;
    }

    /** 清空全部条目（登出/资源重载）；同步回调 onEvict 供渲染器删除 VAO/VBO。 */
    public void clear() {
        clears++;
        if (entries.isEmpty()) return;
        List<Entry> all = new ArrayList<>(entries.values());
        entries.clear();
        usedBytes = 0;
        accessClock = 0;
        if (onEvict != null) {
            for (Entry entry : all) onEvict.accept(entry);
        }
    }

    // ----- pure builders / estimators -----

    public static long estimateMaterialBytes(int quadCount) {
        long q = Math.max(0, quadCount);
        return q * BYTES_PER_QUAD + OVERHEAD_PER_MATERIAL;
    }

    public static long estimateBytes(StudioGeometry.Mesh mesh) {
        if (mesh == null) return OVERHEAD_PER_ENTRY;
        long bytes = OVERHEAD_PER_ENTRY;
        for (int m = 0; m < mesh.materials; m++) bytes += estimateMaterialBytes(quadCount(mesh, m));
        return bytes;
    }

    public static int quadCount(StudioGeometry.Mesh mesh, int material) {
        int quads = 0;
        for (int face = 0; face < StudioGeometry.FACE_COUNT; face++) {
            StudioGeometry.Part part = mesh.part(material, face);
            if (part != null) quads += part.count;
        }
        return quads;
    }

    /**
     * 从 StudioGeometry.Mesh 构建一个材质的静态顶点（15 floats/顶点，与旧 16-float 布局的前 15 个 float 完全同序同值）
     * + 每 quad 中心 + 零初始化光照缓冲（光照桶初始 -1，首次 updateLight 必定需要上传）。不采样世界光照。
     */
    public static MaterialMesh buildMaterial(StudioGeometry.Mesh mesh, int material) {
        int quads = quadCount(mesh, material);
        float[] staticVertices = new float[quads * STATIC_FLOATS_PER_QUAD];
        float[] lightVertices = new float[quads * LIGHT_FLOATS_PER_QUAD];
        float[] centers = new float[quads * 3];
        byte[] buckets = new byte[quads];
        Arrays.fill(buckets, (byte) -1);
        int at = 0;
        int qIndex = 0;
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
                centers[qIndex * 3] = data[base + 20];
                centers[qIndex * 3 + 1] = data[base + 21];
                centers[qIndex * 3 + 2] = data[base + 22];
                for (int i = 0; i < 6; i++) {
                    int v = TRI[i];
                    int p = base + v * 3;
                    int uv = base + 12 + v * 2;
                    staticVertices[at++] = data[p];
                    staticVertices[at++] = data[p + 1];
                    staticVertices[at++] = data[p + 2];
                    staticVertices[at++] = n[0];
                    staticVertices[at++] = n[1];
                    staticVertices[at++] = n[2];
                    staticVertices[at++] = t[0];
                    staticVertices[at++] = t[1];
                    staticVertices[at++] = t[2];
                    staticVertices[at++] = b[0];
                    staticVertices[at++] = b[1];
                    staticVertices[at++] = b[2];
                    staticVertices[at++] = data[uv];
                    staticVertices[at++] = data[uv + 1];
                    staticVertices[at++] = tint;
                }
                qIndex++;
            }
        }
        return new MaterialMesh(material, quads, staticVertices, lightVertices, centers, buckets);
    }
}
