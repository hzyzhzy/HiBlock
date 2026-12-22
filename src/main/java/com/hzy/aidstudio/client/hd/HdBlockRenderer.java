package com.hzy.aidstudio.client.hd;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.client.StudioGeometry;
import com.hzy.aidstudio.client.texture.GpuSlot;
import com.hzy.aidstudio.client.texture.TextureBinding;
import com.hzy.aidstudio.client.texture.TextureChannel;
import com.hzy.aidstudio.client.texture.TextureChannelRuntime;
import com.hzy.aidstudio.client.texture.TextureChannelType;
import com.hzy.aidstudio.client.ui.GlStateGuard;
import com.hzy.aidstudio.client.ui.LwjglGlOps;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * v0.2 默认方块（整砖/半砖/楼梯与 OBJECT 表面）的高清数组层绘制（t19 优化版）。
 *
 * <p>选层规则与 t16 相同：每帧 existingChannel().bindingFor(key) 现取绑定（不缓存 binding），全部材质
 * 非占位 + albedo native + 三槽 texture&gt;0 才用统一 shader 画整个 mesh，否则返回 false 让旧 16×16 RenderType 路径继续。
 * 投影仍为 uMvpMat = RenderSystem.getProjectionMatrix() × poseStack.last().pose()；片元公式与 HdBlockShading 一致。
 *
 * <p>t19 性能路径：几何静态属性（Position/Normal/Tangent/Bitangent/UV/Tint，15 floats/顶点）按 StudioGeometry.Mesh
 * 身份缓存在 {@link HdGeometryCache}（LRU 字节/条目双上限，默认 16 MiB/1024 项），每个材质对应一个 VAO：
 * 静态 VBO（GL_STATIC_DRAW，仅缓存条目创建时上传一次）+ 光照 VBO（1 float/顶点，仅光照桶变化时 glBufferSubData）。
 * 标准方块所有 quad 使用同一 packedLight 光照桶（几乎不变，不触发上传）；OBJECT 仍每帧逐 quad 采样光照但只在桶变化时
 * 重写/上传 light VBO；steady-state 不再每帧分配顶点 float[]/direct FloatBuffer，也不再每帧 glBufferData 全量上传。
 * 超大 Mesh（估算字节 > maxBytes）不缓存，回退到旧式每帧流式顶点路径（共享 scratch direct buffer/VBO，不新建每帧缓冲对象）。
 * 缓存通过登出（{@link #onLogout()}）、资源重载（{@link #onResourceReload()}）或 LRU 淘汰时同步删除 VAO/VBO。
 * 完整 section 级跨 BE 合批/实例化不在本类范围内（每 BE 每材质仍一次 draw call）。
 */
public final class HdBlockRenderer {
    private static final int STRIDE = HdBlockShaders.FLOATS_PER_VERTEX;
    private static final int[] TRI = {0, 1, 2, 0, 2, 3};
    private static final float[] LIGHT_DIR = HdBlockShading.lightDir();
    private static final float[] HALF_DIR = HdBlockShading.halfDir();

    private static int program = -1;
    /** 流式回退（超大未缓存 Mesh）使用的 16-float 交错 VAO/VBO；正常缓存路径用每个材质的独立 VAO。 */
    private static int streamVao = -1;
    private static int streamVbo = -1;
    private static boolean broken;
    private static int uMvp = -1;
    private static int uAlbedoArray = -1;
    private static int uNormalArray = -1;
    private static int uPbrArray = -1;
    private static int uLayer = -1;
    private static int uLightDir = -1;
    private static int uHalfDir = -1;
    private static int uLightUniform = -1;
    private static int uLightLevel = -1;

    private static final IdentityHashMap<HdGeometryCache.MaterialMesh, GlMesh> GL_MESHES = new IdentityHashMap<>();
    private static final HdGeometryCache CACHE = new HdGeometryCache(configuredMaxBytes(), configuredMaxEntries(),
            HdBlockRenderer::onEntryEvicted);

    private static final Matrix4f MVP_SCRATCH = new Matrix4f();
    private static final float[] MVP_ARRAY = new float[16];
    private static FloatBuffer uploadScratch;
    private static final WorldLightSampler WORLD_SAMPLER = new WorldLightSampler();
    private static final DrawJob DRAW_JOB = new DrawJob();

    // 只读诊断计数（渲染线程写；供日志/文档/验收统计写入次数，不参与渲染判定）
    private static long statGlMeshCreates;
    private static long statStaticUploads;
    private static long statLightUploads;
    private static long statLightSkips;
    private static long statTransientUploads;
    private static long statDrawCalls;
    private static long statGlMeshDeletes;

    private static final Map<String, Long> LOGGED_GENERATION = new ConcurrentHashMap<>();
    private static final Set<String> ACTIVE_KEYS = ConcurrentHashMap.newKeySet();

    private HdBlockRenderer() {}

    private static final class GlMesh {
        final int vaoUniform;
        final int staticVbo;
        /** OBJECT（逐顶点光照属性）用的 VAO/光照 VBO，首次按需创建。 */
        int lightVbo = -1;
        int vaoLit = -1;

        GlMesh(int vaoUniform, int staticVbo) {
            this.vaoUniform = vaoUniform;
            this.staticVbo = staticVbo;
        }
    }

    private static final class WorldLightSampler implements HdGeometryCache.QuadLightSampler {
        Level level;
        BlockPos origin;
        int fallbackPackedLight;
        final BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();

        @Override
        public int packedLightAt(float localX, float localY, float localZ) {
            sample.set(origin.getX() + (int) Math.floor(localX),
                    origin.getY() + (int) Math.floor(localY),
                    origin.getZ() + (int) Math.floor(localZ));
            int sampled = LevelRenderer.getLightColor(level, sample);
            return sampled != 0 ? sampled : fallbackPackedLight;
        }
    }

    private static long configuredMaxBytes() {
        long value = Long.getLong("aidstudio.hd.geometryCacheBytes", HdGeometryCache.DEFAULT_MAX_BYTES);
        return Math.max(HdGeometryCache.MIN_MAX_BYTES, Math.min(HdGeometryCache.MAX_MAX_BYTES, value));
    }

    private static int configuredMaxEntries() {
        int value = Integer.getInteger("aidstudio.hd.geometryCacheEntries", HdGeometryCache.DEFAULT_MAX_ENTRIES);
        return Math.max(HdGeometryCache.MIN_MAX_ENTRIES, Math.min(HdGeometryCache.MAX_MAX_ENTRIES, value));
    }

    /**
     * 尝试整件 HD 绘制。返回 true 表示已画；false 表示必须走旧 16×16 路径。
     * materialKeys[m] 为 mesh 第 m 个材质键：标准 material_N、OBJECT designId#m。
     */
    public static boolean tryDraw(StudioGeometry.Mesh mesh, String[] materialKeys, PoseStack poseStack,
                                  Level level, BlockPos pos, int basePackedLight) {
        if (broken || mesh == null || materialKeys == null || poseStack == null) return false;
        int materials = mesh.materials;
        if (materials <= 0 || materialKeys.length < materials) return false;
        try {
            TextureChannel channel = TextureChannelRuntime.existingChannel();
            if (channel == null || channel.isClosed()) return false;
            DrawJob job = DRAW_JOB;
            job.ensureCapacity(materials);
            for (int m = 0; m < materials; m++) {
                String key = materialKeys[m];
                if (key == null || key.isEmpty()) {
                    noteFallback(materialKeys, materials, null);
                    return false;
                }
                TextureBinding binding = channel.bindingFor(key);
                if (binding == null) {
                    noteFallback(materialKeys, materials, null);
                    return false;
                }
                GpuSlot albedo = binding.slot(TextureChannelType.ALBEDO);
                GpuSlot normal = binding.slot(TextureChannelType.NORMAL);
                GpuSlot pbr = binding.slot(TextureChannelType.PBR);
                if (albedo == null || normal == null || pbr == null) {
                    noteFallback(materialKeys, materials, binding);
                    return false;
                }
                if (!HdBlockShading.hdEligible(true, binding.placeholder(), binding.isNative(TextureChannelType.ALBEDO),
                        albedo.texture(), normal.texture(), pbr.texture())) {
                    // 未就绪/上传中/失败/淘汰/登出：保留旧 16×16，不阻塞不等待
                    noteFallback(materialKeys, materials, binding);
                    return false;
                }
                job.texA[m] = albedo.texture();
                job.texN[m] = normal.texture();
                job.texP[m] = pbr.texture();
                job.layerA[m] = albedo.layer();
                job.layerN[m] = normal.layer();
                job.layerP[m] = pbr.layer();
                job.bindings[m] = binding;
            }
            if (!ensureProgram()) return false;
            for (int m = 0; m < materials; m++) noteActive(materialKeys[m], job.bindings[m]);
            MVP_SCRATCH.set(RenderSystem.getProjectionMatrix()).mul(poseStack.last().pose());
            MVP_SCRATCH.get(MVP_ARRAY);
            boolean perQuad = level != null && pos != null;
            WORLD_SAMPLER.level = level;
            WORLD_SAMPLER.origin = pos;
            WORLD_SAMPLER.fallbackPackedLight = basePackedLight;
            job.mesh = mesh;
            job.materials = materials;
            job.perQuad = perQuad;
            job.basePackedLight = basePackedLight;
            GlStateGuard.runWorldWithSavedState(LwjglGlOps.INSTANCE, program,
                    job.texA[0], job.texN[0], job.texP[0], job);
            return true;
        } catch (RuntimeException e) {
            AIStudio.LOGGER.warn("[aidstudio][hd-block] HD draw failed, fallback to 16x16 legacy path: {}", e.toString());
            return false;
        }
    }

    /** 渲染线程执行：统一 uniforms → 逐材质绑纹理/层号 → 缓存静态 VAO + 光照按桶更新 → draw。 */
    private static final class DrawJob implements GlStateGuard.DrawAction {
        StudioGeometry.Mesh mesh;
        int materials;
        boolean perQuad;
        int basePackedLight;
        TextureBinding[] bindings = new TextureBinding[8];
        int[] texA = new int[8];
        int[] texN = new int[8];
        int[] texP = new int[8];
        int[] layerA = new int[8];
        int[] layerN = new int[8];
        int[] layerP = new int[8];

        void ensureCapacity(int n) {
            if (texA.length >= n) return;
            int cap = Math.max(n, texA.length * 2);
            texA = new int[cap];
            texN = new int[cap];
            texP = new int[cap];
            layerA = new int[cap];
            layerN = new int[cap];
            layerP = new int[cap];
            bindings = new TextureBinding[cap];
        }

        @Override
        public void run() {
            GL20.glUniformMatrix4fv(uMvp, false, MVP_ARRAY);
            GL20.glUniform1i(uAlbedoArray, 0);
            GL20.glUniform1i(uNormalArray, 1);
            GL20.glUniform1i(uPbrArray, 2);
            GL20.glUniform3f(uLightDir, LIGHT_DIR[0], LIGHT_DIR[1], LIGHT_DIR[2]);
            GL20.glUniform3f(uHalfDir, HALF_DIR[0], HALF_DIR[1], HALF_DIR[2]);
            for (int m = 0; m < materials; m++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, texA[m]);
                GL13.glActiveTexture(GL13.GL_TEXTURE1);
                GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, texN[m]);
                GL13.glActiveTexture(GL13.GL_TEXTURE2);
                GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, texP[m]);
                GL20.glUniform3f(uLayer, layerA[m], layerN[m], layerP[m]);

                HdGeometryCache.Entry entry = CACHE.get(mesh);
                if (entry == null) entry = CACHE.getOrCreate(mesh);
                if (entry != null) {
                    HdGeometryCache.MaterialMesh mm = entry.material(m);
                    if (mm == null || mm.vertexCount == 0) continue;
                    GlMesh gm = GL_MESHES.get(mm);
                    if (gm == null) {
                        gm = createGlMesh(mm);
                        GL_MESHES.put(mm, gm);
                    }
                    if (perQuad) {
                        // OBJECT：仍逐 quad 采样世界光照，但只在光照桶变化时写/上传 1 float/顶点（旧路径 16 floats/顶点且每帧全量）
                        ensureLitGlMesh(mm, gm);
                        boolean changed = mm.updateLight(true, basePackedLight, WORLD_SAMPLER);
                        if (changed) {
                            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, gm.lightVbo);
                            FloatBuffer data = putUpload(mm.lightVertices, mm.lightVertices.length);
                            GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, data);
                            statLightUploads++;
                        } else {
                            statLightSkips++;
                        }
                        GL20.glUniform1f(uLightUniform, 0f);
                        GL30.glBindVertexArray(gm.vaoLit);
                    } else {
                        // 标准方块：整个 BE 只有一个光照桶，直接走上 shader uniform（零光照 VBO 上传、零数组写）
                        float level = HdBlockShading.bucketBrightness(HdBlockShading.lightBucket(basePackedLight));
                        GL20.glUniform1f(uLightUniform, 1f);
                        GL20.glUniform1f(uLightLevel, level);
                        GL30.glBindVertexArray(gm.vaoUniform);
                    }
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, mm.vertexCount);
                    statDrawCalls++;
                } else {
                    // 超过缓存上限的 Mesh：旧式每帧构顶点（复用 scrub direct buffer 与 stream VAO/VBO）
                    float[] vertices = buildTransientVertices(mesh, m, perQuad, basePackedLight);
                    if (vertices.length == 0) continue;
                    GL20.glUniform1f(uLightUniform, 0f);
                    GL30.glBindVertexArray(streamVao);
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, streamVbo);
                    FloatBuffer data = putUpload(vertices, vertices.length);
                    GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertices.length / STRIDE);
                    statTransientUploads++;
                    statDrawCalls++;
                }
            }
        }
    }

    /** 供诊断/测试查询：当前是否已进入过 HD（仅统计日志用，不参与渲染判定）。 */
    public static boolean isHdActive(String key) {
        return key != null && ACTIVE_KEYS.contains(key);
    }

    /** 只读诊断快照（渲染线程语义；日志/全链路验收用）。 */
    public static String stats() {
        return "cacheEntries=" + CACHE.entryCount() + " cacheUsedBytes=" + CACHE.usedBytes() + "/" + CACHE.maxBytes()
                + " cacheMaxEntries=" + CACHE.maxEntries()
                + " cacheHits=" + CACHE.hitCount() + " cacheMisses=" + CACHE.missCount()
                + " cacheEvictions=" + CACHE.evictionCount() + " cacheOversized=" + CACHE.oversizedRejectCount()
                + " glMeshes=" + GL_MESHES.size() + " glMeshCreates=" + statGlMeshCreates + " glMeshDeletes=" + statGlMeshDeletes
                + " staticUploads=" + statStaticUploads + " lightUploads=" + statLightUploads + " lightSkips=" + statLightSkips
                + " transientUploads=" + statTransientUploads + " drawCalls=" + statDrawCalls;
    }

    /** 登出清理：删除全部缓存 VAO/VBO，条目清零。 */
    public static void onLogout() {
        clearCache("logout");
    }

    /** 资源重载清理：释放全部缓存 VAO/VBO（下次绘制按需重建）；不改变 t8 通道绑定与 shader 程序。 */
    public static void onResourceReload() {
        clearCache("resource-reload");
    }

    private static void clearCache(String reason) {
        try {
            CACHE.clear();
            if (!GL_MESHES.isEmpty()) {
                for (GlMesh gm : new ArrayList<>(GL_MESHES.values())) deleteGlMesh(gm);
                GL_MESHES.clear();
            }
            LOGGED_GENERATION.clear();
            ACTIVE_KEYS.clear();
            AIStudio.LOGGER.info("[aidstudio][hd-block] geometry cache cleared ({}): {}", reason, stats());
        } catch (RuntimeException e) {
            AIStudio.LOGGER.warn("[aidstudio][hd-block] geometry cache clear failed ({}): {}", reason, e.toString());
        }
    }

    private static void onEntryEvicted(HdGeometryCache.Entry entry) {
        if (entry == null) return;
        for (HdGeometryCache.MaterialMesh mm : entry.materials) {
            GlMesh gm = GL_MESHES.remove(mm);
            if (gm != null) deleteGlMesh(gm);
        }
    }

    private static void deleteGlMesh(GlMesh gm) {
        try {
            GL30.glDeleteVertexArrays(gm.vaoUniform);
            GL15.glDeleteBuffers(gm.staticVbo);
            if (gm.vaoLit != -1) GL30.glDeleteVertexArrays(gm.vaoLit);
            if (gm.lightVbo != -1) GL15.glDeleteBuffers(gm.lightVbo);
            statGlMeshDeletes++;
        } catch (RuntimeException e) {
            AIStudio.LOGGER.warn("[aidstudio][hd-block] delete cached GL mesh failed: {}", e.toString());
        }
    }

    private static void noteActive(String key, TextureBinding binding) {
        Long previous = LOGGED_GENERATION.get(key);
        if (previous == null || previous.longValue() != binding.generation()) {
            LOGGED_GENERATION.put(key, binding.generation());
            AIStudio.LOGGER.info("[aidstudio][hd-block] HD active key={} rev={} gen={}", key, binding.revision(), binding.generation());
        }
        ACTIVE_KEYS.add(key);
    }

    private static void noteFallback(String[] keys, int materials, TextureBinding binding) {
        for (int m = 0; m < materials && m < keys.length; m++) {
            String key = keys[m];
            if (key == null) continue;
            if (ACTIVE_KEYS.remove(key)) {
                LOGGED_GENERATION.remove(key);
                AIStudio.LOGGER.info("[aidstudio][hd-block] fallback to 16x16 key={} placeholder={}",
                        key, binding == null || binding.placeholder());
            }
        }
    }

    // ----- GL mesh / upload helpers -----

    private static FloatBuffer putUpload(float[] data, int length) {
        if (uploadScratch == null || uploadScratch.capacity() < length) {
            int cap = Math.max(length, uploadScratch == null ? 4096 : Math.max(uploadScratch.capacity() * 2, length));
            uploadScratch = BufferUtils.createFloatBuffer(cap);
        }
        uploadScratch.clear();
        uploadScratch.put(data, 0, length);
        uploadScratch.flip();
        return uploadScratch;
    }

    /** 为一个缓存材质建静态几何 VAO：15-float VBO（一次 GL_STATIC_DRAW），属性 6（Light）关闭供 uniform 光照模式使用。 */
    private static GlMesh createGlMesh(HdGeometryCache.MaterialMesh mm) {
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int vaoId = 0;
        int staticVbo = 0;
        try {
            vaoId = GL30.glGenVertexArrays();
            staticVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(vaoId);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, staticVbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, putUpload(mm.staticVertices, mm.staticVertices.length), GL15.GL_STATIC_DRAW);
            statStaticUploads++;
            int stride = HdGeometryCache.FLOATS_PER_STATIC_VERTEX * Float.BYTES; // 15 floats = 60 B
            attrib(0, 3, stride, 0L);
            attrib(1, 3, stride, 3L * Float.BYTES);
            attrib(2, 3, stride, 6L * Float.BYTES);
            attrib(3, 3, stride, 9L * Float.BYTES);
            attrib(4, 2, stride, 12L * Float.BYTES);
            attrib(5, 1, stride, 14L * Float.BYTES);
            statGlMeshCreates++;
            return new GlMesh(vaoId, staticVbo);
        } catch (RuntimeException | Error e) {
            if (staticVbo != 0) GL15.glDeleteBuffers(staticVbo);
            if (vaoId != 0) GL30.glDeleteVertexArrays(vaoId);
            throw e;
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevBuf);
        }
    }

    /**
     * OBJECT 逐顶点光照 VAO：与静态 VAO 共用同一个 staticVbo，额外启用属性 6 指向专用 lightVbo（1 float/顶点，动态）。
     * 仅首次以 OBJECT 模式绘制该缓存几何时创建/初始上传；之后只在该 Mesh 的光照桶变化时 glBufferSubData。
     */
    private static void ensureLitGlMesh(HdGeometryCache.MaterialMesh mm, GlMesh gm) {
        if (gm.vaoLit != -1) return;
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int vao = 0;
        int lightVbo = 0;
        try {
            vao = GL30.glGenVertexArrays();
            lightVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, gm.staticVbo);
            int stride = HdGeometryCache.FLOATS_PER_STATIC_VERTEX * Float.BYTES; // 15 floats = 60 B
            attrib(0, 3, stride, 0L);
            attrib(1, 3, stride, 3L * Float.BYTES);
            attrib(2, 3, stride, 6L * Float.BYTES);
            attrib(3, 3, stride, 9L * Float.BYTES);
            attrib(4, 2, stride, 12L * Float.BYTES);
            attrib(5, 1, stride, 14L * Float.BYTES);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, lightVbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, putUpload(mm.lightVertices, mm.lightVertices.length), GL15.GL_DYNAMIC_DRAW);
            attrib(6, 1, Float.BYTES, 0L);
            statLightUploads++;
            gm.lightVbo = lightVbo;
            gm.vaoLit = vao;
        } catch (RuntimeException | Error e) {
            if (lightVbo != 0) GL15.glDeleteBuffers(lightVbo);
            if (vao != 0) GL30.glDeleteVertexArrays(vao);
            throw e;
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevBuf);
        }
    }

    /**
     * 仅用于“超过缓存字节上限而不缓存”的 Mesh 的回退路径：与旧版相同的每帧 16-float 交错顶点（静态 + 连续亮度）。
     * 一般缓存命中路径不会调用。光照桶与连续亮度同为原版等级/15，数值一致。
     */
    private static float[] buildTransientVertices(StudioGeometry.Mesh mesh, int material, boolean perQuad, int basePackedLight) {
        int quads = 0;
        for (int face = 0; face < StudioGeometry.FACE_COUNT; face++) {
            StudioGeometry.Part part = mesh.part(material, face);
            if (part != null) quads += part.count;
        }
        if (quads == 0) return new float[0];
        float[] out = new float[quads * 6 * STRIDE];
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
                int packed = perQuad
                        ? WORLD_SAMPLER.packedLightAt(data[base + 20], data[base + 21], data[base + 22])
                        : basePackedLight;
                float light = HdBlockShading.packedLightBrightness(packed);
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

    private static boolean ensureProgram() {
        if (program != -1) return true;
        if (broken) return false;
        int vs = 0;
        int fs = 0;
        int prevVao = 0;
        int prevArrayBuffer = 0;
        boolean bindingsSaved = false;
        try {
            vs = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
            GL20.glShaderSource(vs, HdBlockShaders.VERTEX_SOURCE);
            GL20.glCompileShader(vs);
            if (GL20.glGetShaderi(vs, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException("vertex shader: " + GL20.glGetShaderInfoLog(vs, 1024));
            }
            fs = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
            GL20.glShaderSource(fs, HdBlockShaders.FRAGMENT_SOURCE);
            GL20.glCompileShader(fs);
            if (GL20.glGetShaderi(fs, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException("fragment shader: " + GL20.glGetShaderInfoLog(fs, 1024));
            }
            int prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vs);
            GL20.glAttachShader(prog, fs);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_POSITION, HdBlockShaders.ATTR_POSITION);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_NORMAL, HdBlockShaders.ATTR_NORMAL);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_TANGENT, HdBlockShaders.ATTR_TANGENT);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_BITANGENT, HdBlockShaders.ATTR_BITANGENT);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_UV, HdBlockShaders.ATTR_UV);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_TINT, HdBlockShaders.ATTR_TINT);
            GL20.glBindAttribLocation(prog, HdBlockShaders.LOC_LIGHT, HdBlockShaders.ATTR_LIGHT);
            GL20.glLinkProgram(prog);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                String log = GL20.glGetProgramInfoLog(prog, 1024);
                GL20.glDeleteProgram(prog);
                throw new IllegalStateException("link: " + log);
            }
            GL20.glDetachShader(prog, vs);
            GL20.glDetachShader(prog, fs);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            vs = 0;
            fs = 0;

            int mvp = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_MVP);
            int albedo = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_ALBEDO_ARRAY);
            int normal = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_NORMAL_ARRAY);
            int pbr = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_PBR_ARRAY);
            int layer = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_LAYER);
            int lightDir = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_LIGHT_DIR);
            int halfDir = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_HALF_DIR);
            int lightUniform = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_LIGHT_UNIFORM);
            int lightLevel = GL20.glGetUniformLocation(prog, HdBlockShaders.UNIFORM_LIGHT_LEVEL);
            if (mvp < 0 || albedo < 0 || normal < 0 || pbr < 0 || layer < 0 || lightDir < 0 || halfDir < 0
                    || lightUniform < 0 || lightLevel < 0) {
                GL20.glDeleteProgram(prog);
                throw new IllegalStateException("uniform 缺失（mvp=" + mvp + " albedo=" + albedo + " normal=" + normal
                        + " pbr=" + pbr + " layer=" + layer + " lightDir=" + lightDir + " halfDir=" + halfDir
                        + " lightUniform=" + lightUniform + " lightLevel=" + lightLevel + "）");
            }

            prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            prevArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            bindingsSaved = true;
            int newVao = GL30.glGenVertexArrays();
            int newVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(newVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, newVbo);
            int stride = STRIDE * Float.BYTES;
            attrib(0, 3, stride, 0L);
            attrib(1, 3, stride, 3L * Float.BYTES);
            attrib(2, 3, stride, 6L * Float.BYTES);
            attrib(3, 3, stride, 9L * Float.BYTES);
            attrib(4, 2, stride, 12L * Float.BYTES);
            attrib(5, 1, stride, 14L * Float.BYTES);
            attrib(6, 1, stride, 15L * Float.BYTES);

            program = prog;
            streamVao = newVao;
            streamVbo = newVbo;
            uMvp = mvp;
            uAlbedoArray = albedo;
            uNormalArray = normal;
            uPbrArray = pbr;
            uLayer = layer;
            uLightDir = lightDir;
            uHalfDir = halfDir;
            uLightUniform = lightUniform;
            uLightLevel = lightLevel;
            AIStudio.LOGGER.info("[aidstudio][hd-block] unified shader ready program={}", prog);
            return true;
        } catch (Throwable t) {
            AIStudio.LOGGER.warn("[aidstudio][hd-block] shader compile failed, default blocks continue with 16x16 legacy textures: {}", t.toString());
            if (vs != 0) GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
            broken = true;
            return false;
        } finally {
            if (bindingsSaved) {
                try {
                    GL30.glBindVertexArray(prevVao);
                } catch (Throwable ignored) {
                }
                try {
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuffer);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void attrib(int index, int size, int strideBytes, long offsetBytes) {
        GL20.glEnableVertexAttribArray(index);
        GL20.glVertexAttribPointer(index, size, GL11.GL_FLOAT, false, strideBytes, offsetBytes);
    }
}
