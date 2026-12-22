package com.hzy.aidstudio.client;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.DesignDef;
import com.hzy.aidstudio.DesignRuntime;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 客户端动态贴图、RenderType 与 OBJECT 网格缓存。只在渲染线程访问。
 *
 * <p>每个材质注册三张 16×16 动态贴图：albedo、切线空间法线、打包 PBR（R=AO, G=roughness, B=metalness, A=emissive）。
 * 当前渲染管线是原版 RenderType：只有 albedo 真正参与表面着色；法线/PBR 贴图已注册并可按 {@link Entry} 访问，
 * 但粗糙度、金属度、AO 与逐像素法线不改变原版着色结果，留给外部着色器读取；emissive 只做整材质全亮近似。
 */
public final class ClientDesignStore {
    private static final ClientDesignStore INSTANCE = new ClientDesignStore();
    private static final long FORCE_SYNC = Long.MIN_VALUE;
    private static final ResourceLocation FALLBACK_LOCATION =
            ResourceLocation.fromNamespaceAndPath(AIStudio.MOD_ID, "textures/dynamic/_missing.png");

    private final Map<String, Entry> entries = new HashMap<>();
    private Entry fallback;
    private long syncedEpoch = FORCE_SYNC;

    private ClientDesignStore() {}

    public static ClientDesignStore get() {
        return INSTANCE;
    }

    /** 由客户端 tick 调用：把服务端同步来的设计快照对账到本地贴图。 */
    public synchronized void syncFromRuntime() {
        long epoch = DesignRuntime.clientEpoch();
        if (epoch == syncedEpoch) return;
        Map<String, DesignDef> snapshot;
        try {
            snapshot = DesignRuntime.clientDesigns();
        } catch (Throwable t) {
            AIStudio.LOGGER.error("读取客户端设计缓存失败", t);
            return;
        }
        syncSnapshot(snapshot);
        // 只记读取快照时的 epoch；若期间又有定义到达，下一个 tick 会再对账
        syncedEpoch = epoch;
    }

    synchronized void syncSnapshot(Map<String, DesignDef> snapshot) {
        if (snapshot == null) snapshot = Collections.emptyMap();
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Entry> e = it.next();
            DesignDef def = snapshot.get(e.getKey());
            if (def == null || !e.getValue().matches(def)) {
                e.getValue().release();
                it.remove();
            }
        }
        for (DesignDef def : snapshot.values()) {
            if (def == null) continue;
            try {
                Entry current = entries.get(def.id);
                if (current == null || !current.matches(def)) {
                    if (current != null) {
                        current.release();
                        entries.remove(def.id);
                    }
                    entries.put(def.id, createEntry(def));
                }
            } catch (Throwable t) {
                AIStudio.LOGGER.error("创建设计 {} 的动态贴图失败，渲染将使用兜底贴图", def.id, t);
            }
        }
    }

    /** 渲染时取条目；tick 尚未对账或同步晚于渲染一帧也能即时补建。 */
    public synchronized Entry entry(DesignDef def) {
        if (def == null) return fallback();
        Entry current = entries.get(def.id);
        if (current != null && current.matches(def)) return current;
        if (current != null) {
            current.release();
            entries.remove(def.id);
        }
        try {
            Entry created = createEntry(def);
            entries.put(def.id, created);
            return created;
        } catch (Throwable t) {
            AIStudio.LOGGER.error("创建设计 {} 的动态贴图失败，渲染将使用兜底贴图", def.id, t);
            return fallback();
        }
    }

    /** 无设计来源（含缺定义、贴图创建失败）时使用的紫黑棋盘格。 */
    public synchronized Entry fallback() {
        if (fallback == null) {
            try {
                fallback = new Entry(null, "_missing", missingAlbedo(), flatNormals(1), defaultPbr(1), 1);
            } catch (Throwable t) {
                AIStudio.LOGGER.error("创建兜底贴图失败", t);
                fallback = null;
            }
        }
        return fallback;
    }

    /** 资源重载会清空 TextureManager 的全部条目，旧纹理已由原版关闭；这里只丢掉引用并在下个 tick 重建。 */
    public synchronized void invalidateForReload() {
        entries.clear();
        fallback = null;
        syncedEpoch = FORCE_SYNC;
    }

    /** 断开服务器时释放动态贴图。 */
    public synchronized void clear() {
        for (Entry entry : entries.values()) entry.release();
        entries.clear();
        if (fallback != null) {
            fallback.release();
            fallback = null;
        }
        // 断开后客户端缓存可能保留到下次登录的清空包，不主动把旧设计重建回主菜单
        syncedEpoch = DesignRuntime.clientEpoch();
    }

    private static Entry createEntry(DesignDef def) {
        int expected = def.materialCount * DesignDef.TEXTURE_BYTES;
        byte[] normals = def.normals != null && def.normals.length == expected
                ? def.normals : flatNormals(def.materialCount);
        byte[] pbrs = def.pbrs != null && def.pbrs.length == expected
                ? def.pbrs : defaultPbr(def.materialCount);
        return new Entry(def, def.id, def.rgba, normals, pbrs, def.materialCount);
    }

    private static byte[] missingAlbedo() {
        byte[] rgba = new byte[DesignDef.TEXTURE_BYTES];
        for (int y = 0; y < DesignDef.TEXTURE; y++) {
            for (int x = 0; x < DesignDef.TEXTURE; x++) {
                boolean bright = ((x >> 2) + (y >> 2)) % 2 == 0;
                int at = (y * DesignDef.TEXTURE + x) * 4;
                rgba[at] = (byte) (bright ? 248 : 24);
                rgba[at + 1] = 0;
                rgba[at + 2] = (byte) (bright ? 248 : 24);
                rgba[at + 3] = (byte) 255;
            }
        }
        return rgba;
    }

    /** 中性法线：指向物体表面外侧的切线空间 (0,0,1)。 */
    private static byte[] flatNormals(int materials) {
        byte[] out = new byte[materials * DesignDef.TEXTURE_BYTES];
        for (int i = 0; i < materials; i++) {
            for (int p = 0; p < DesignDef.TEXTURE * DesignDef.TEXTURE; p++) {
                int at = i * DesignDef.TEXTURE_BYTES + p * 4;
                out[at] = (byte) 128;
                out[at + 1] = (byte) 128;
                out[at + 2] = (byte) 255;
                out[at + 3] = (byte) 255;
            }
        }
        return out;
    }

    /** 中性 PBR：AO 1、粗糙度 0.8、金属度 0、不自发光。 */
    private static byte[] defaultPbr(int materials) {
        byte[] out = new byte[materials * DesignDef.TEXTURE_BYTES];
        for (int i = 0; i < materials; i++) {
            for (int p = 0; p < DesignDef.TEXTURE * DesignDef.TEXTURE; p++) {
                int at = i * DesignDef.TEXTURE_BYTES + p * 4;
                out[at] = (byte) 255;
                out[at + 1] = (byte) 204;
                out[at + 2] = 0;
                out[at + 3] = 0;
            }
        }
        return out;
    }

    /** 设计字节序为 R,G,B,A；NativeImage 的纹理内存按小端 RGBA 排布，需要打包成 ABGR 整数。 */
    static int abgr(byte[] rgba, int offset) {
        int r = rgba[offset] & 255;
        int g = rgba[offset + 1] & 255;
        int b = rgba[offset + 2] & 255;
        int a = rgba[offset + 3] & 255;
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    static boolean hasPartialAlpha(byte[] rgba, int offset) {
        for (int i = 0; i < DesignDef.TEXTURE * DesignDef.TEXTURE; i++) {
            int a = rgba[offset + i * 4 + 3] & 255;
            if (a > 0 && a < 255) return true;
        }
        return false;
    }

    /** PBR 的 A 通道是 emissive；任一像素非零就视为该材质需要全亮近似。 */
    static boolean hasEmissive(byte[] pbrs, int offset) {
        for (int i = 0; i < DesignDef.TEXTURE * DesignDef.TEXTURE; i++) {
            if ((pbrs[offset + i * 4 + 3] & 255) > 0) return true;
        }
        return false;
    }

    private static DynamicTexture registerTexture(TextureManager textureManager, ResourceLocation location,
                                                  byte[] rgba, int offset) {
        DynamicTexture texture = new DynamicTexture(DesignDef.TEXTURE, DesignDef.TEXTURE, true);
        try {
            NativeImage image = texture.getPixels();
            for (int y = 0; y < DesignDef.TEXTURE; y++) {
                for (int x = 0; x < DesignDef.TEXTURE; x++) {
                    int at = offset + (y * DesignDef.TEXTURE + x) * 4;
                    image.setPixelRGBA(x, y, abgr(rgba, at));
                }
            }
            // upload 会把该纹理绑定到当前纹理单元，随后设置 nearest 才作用在它身上
            texture.upload();
            texture.setFilter(false, false);
            textureManager.register(location, texture);
            return texture;
        } catch (Throwable t) {
            try {
                texture.close();
            } catch (Throwable ignored) {
            }
            throw t;
        }
    }

    public static final class Entry {
        public final DesignDef def;
        public final String id;
        private final DynamicTexture[] albedoTextures;
        private final DynamicTexture[] normalTextures;
        private final DynamicTexture[] pbrTextures;
        private final ResourceLocation[] albedoLocations;
        private final ResourceLocation[] normalLocations;
        private final ResourceLocation[] pbrLocations;
        private final RenderType[] renderTypes;
        private final RenderType[] itemRenderTypes;
        private final boolean[] emissive;
        private boolean released;
        private StudioGeometry.Mesh mesh;
        private boolean meshTried;

        private Entry(DesignDef def, String id, byte[] albedo, byte[] normals, byte[] pbrs, int materialCount) {
            this.def = def;
            this.id = id;
            TextureManager textureManager = Minecraft.getInstance().getTextureManager();
            this.albedoTextures = new DynamicTexture[materialCount];
            this.normalTextures = new DynamicTexture[materialCount];
            this.pbrTextures = new DynamicTexture[materialCount];
            this.albedoLocations = new ResourceLocation[materialCount];
            this.normalLocations = new ResourceLocation[materialCount];
            this.pbrLocations = new ResourceLocation[materialCount];
            this.renderTypes = new RenderType[materialCount];
            this.itemRenderTypes = new RenderType[materialCount];
            this.emissive = new boolean[materialCount];
            List<ResourceLocation> registered = new ArrayList<>(materialCount * 3);
            try {
                for (int i = 0; i < materialCount; i++) {
                    int offset = i * DesignDef.TEXTURE_BYTES;
                    ResourceLocation albedoLocation = def == null && i == 0
                            ? FALLBACK_LOCATION
                            : ResourceLocation.fromNamespaceAndPath(AIStudio.MOD_ID, "textures/dynamic/" + id + "_" + i + ".png");
                    ResourceLocation normalLocation =
                            ResourceLocation.fromNamespaceAndPath(AIStudio.MOD_ID, "textures/dynamic/" + id + "_" + i + "_n.png");
                    ResourceLocation pbrLocation =
                            ResourceLocation.fromNamespaceAndPath(AIStudio.MOD_ID, "textures/dynamic/" + id + "_" + i + "_pbr.png");

                    albedoTextures[i] = registerTexture(textureManager, albedoLocation, albedo, offset);
                    registered.add(albedoLocation);
                    normalTextures[i] = registerTexture(textureManager, normalLocation, normals, offset);
                    registered.add(normalLocation);
                    pbrTextures[i] = registerTexture(textureManager, pbrLocation, pbrs, offset);
                    registered.add(pbrLocation);

                    albedoLocations[i] = albedoLocation;
                    normalLocations[i] = normalLocation;
                    pbrLocations[i] = pbrLocation;
                    boolean partialAlpha = hasPartialAlpha(albedo, offset);
                    renderTypes[i] = partialAlpha
                            ? RenderType.entityTranslucent(albedoLocation)
                            : RenderType.entityCutout(albedoLocation);
                    itemRenderTypes[i] = partialAlpha
                            ? RenderType.entityTranslucent(albedoLocation)
                            : RenderType.entityCutoutNoCull(albedoLocation);
                    emissive[i] = hasEmissive(pbrs, offset);
                }
            } catch (Throwable t) {
                for (ResourceLocation location : registered) {
                    try {
                        textureManager.release(location);
                    } catch (Throwable ignored) {
                    }
                }
                throw t;
            }
        }

        boolean matches(DesignDef other) {
            if (def == null || other == null) return false;
            return def == other || (def.id.equals(other.id) && def.revision == other.revision
                    && def.materialCount == other.materialCount);
        }

        public int textureCount() {
            return renderTypes.length;
        }

        public ResourceLocation albedoLocation(int material) {
            return albedoLocations[clamp(material)];
        }

        /** 切线空间法线贴图的动态位置；原版 RenderType 不采样它，仅供外部着色器或调试读取。 */
        public ResourceLocation normalLocation(int material) {
            return normalLocations[clamp(material)];
        }

        /** 打包 PBR（R=AO,G=roughness,B=metalness,A=emissive）的动态位置；原版 RenderType 不采样它。 */
        public ResourceLocation pbrLocation(int material) {
            return pbrLocations[clamp(material)];
        }

        public DynamicTexture normalTexture(int material) {
            return normalTextures[clamp(material)];
        }

        public DynamicTexture pbrTexture(int material) {
            return pbrTextures[clamp(material)];
        }

        public RenderType renderType(int material) {
            RenderType type = renderTypes[clamp(material)];
            return type != null ? type : renderTypes[0];
        }

        /** 物品栏/手持动态渲染用的无剔除 RenderType；与 {@link #renderType(int)} 共用同一张独立 albedo 动态贴图，不进默认图集。 */
        public RenderType itemRenderType(int material) {
            RenderType type = itemRenderTypes[clamp(material)];
            return type != null ? type : itemRenderTypes[0];
        }

        /** 仅表示 PBR emissive 通道非零；渲染器据此把整个材质用全亮光照近似，不是逐像素自发光。 */
        public boolean isEmissive(int material) {
            return emissive.length > 0 && emissive[clamp(material)];
        }

        private int clamp(int material) {
            if (renderTypes.length == 0) return 0;
            if (material < 0) return 0;
            return Math.min(material, renderTypes.length - 1);
        }

        /** OBJECT 的暴露面网格，按设计定义懒构建一次；缺定义或构建失败返回 null 由渲染器兜底。 */
        public synchronized StudioGeometry.Mesh objectMesh() {
            if (def == null || def.kind != DesignDef.Kind.OBJECT) return null;
            if (!meshTried) {
                meshTried = true;
                try {
                    mesh = StudioGeometry.build(def.cells, def.width * def.grid, def.height * def.grid,
                            def.depth * def.grid, def.materialCount, 1.0 / def.grid);
                } catch (Throwable t) {
                    AIStudio.LOGGER.error("构建设计 {} 的体素网格失败", def.id, t);
                }
            }
            return mesh;
        }

        synchronized void release() {
            if (released) return;
            released = true;
            if (albedoLocations.length == 0) return;
            try {
                TextureManager textureManager = Minecraft.getInstance().getTextureManager();
                for (int i = 0; i < albedoLocations.length; i++) {
                    releaseQuietly(textureManager, albedoLocations[i]);
                    releaseQuietly(textureManager, normalLocations[i]);
                    releaseQuietly(textureManager, pbrLocations[i]);
                }
            } catch (Throwable ignored) {
            }
        }

        private static void releaseQuietly(TextureManager textureManager, ResourceLocation location) {
            if (location == null) return;
            try {
                textureManager.release(location);
            } catch (Throwable ignored) {
            }
        }
    }
}
