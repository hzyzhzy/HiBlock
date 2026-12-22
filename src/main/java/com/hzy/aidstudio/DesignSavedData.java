package com.hzy.aidstudio;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per-world definitions and an index from every occupied cell back to its placement anchor. */
public final class DesignSavedData extends SavedData {
    public static final String DATA_NAME = "aidstudio_designs";

    private final Map<String, DesignDef> designs = new LinkedHashMap<>();
    private final Map<BlockPos, Placement> placements = new LinkedHashMap<>();
    private final Map<BlockPos, BlockPos> occupants = new HashMap<>();
    private int activeCapacity = MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY;
    private boolean pendingExpansion = false;
    private transient boolean dirtyAfterLoad = false;

    public static final class Placement {
        public final String designId;
        public final DesignDef.Kind kind;
        public final BlockPos origin;
        public final int width;
        public final int height;
        public final int depth;
        /** full/slab/stairs for MATERIAL, object for OBJECT. */
        public final String variant;

        public Placement(String designId, DesignDef.Kind kind, BlockPos origin, int width, int height, int depth, String variant) {
            this.designId = designId;
            this.kind = kind;
            this.origin = origin;
            this.width = width;
            this.height = height;
            this.depth = depth;
            this.variant = variant;
        }

        boolean matches(DesignDef def) {
            if (def.kind != kind) return false;
            if (kind == DesignDef.Kind.MATERIAL) {
                return width == 1 && height == 1 && depth == 1
                        && ("full".equals(variant) || "slab".equals(variant) || "stairs".equals(variant));
            }
            return width == def.width && height == def.height && depth == def.depth && "object".equals(variant);
        }

        CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putString("design", designId);
            tag.putString("kind", kind.name());
            tag.putString("variant", variant);
            tag.putInt("x", origin.getX());
            tag.putInt("y", origin.getY());
            tag.putInt("z", origin.getZ());
            tag.putInt("width", width);
            tag.putInt("height", height);
            tag.putInt("depth", depth);
            return tag;
        }

        static Placement fromTag(CompoundTag tag) {
            DesignDef.Kind parsed;
            try {
                parsed = DesignDef.Kind.valueOf(tag.getString("kind"));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("未知 kind：" + tag.getString("kind"), e);
            }
            return new Placement(tag.getString("design"), parsed,
                    new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")),
                    tag.getInt("width"), tag.getInt("height"), tag.getInt("depth"), tag.getString("variant"));
        }
    }

    public DesignSavedData() {
    }

    public static DesignSavedData get(MinecraftServer server) {
        DesignSavedData data = server.overworld().getDataStorage()
                .computeIfAbsent(DesignSavedData::load, DesignSavedData::new, DATA_NAME);
        data.persistLoadChangesIfNeeded();
        DesignRuntime.publishSnapshot(data);
        return data;
    }

    public static DesignSavedData load(CompoundTag tag) {
        DesignSavedData data = new DesignSavedData();
        int storedCapacity = tag.contains("activeCapacity", Tag.TAG_INT)
                ? tag.getInt("activeCapacity") : MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY;
        data.activeCapacity = MaterialSlotPolicy.sanitizeLoadedCapacity(storedCapacity);
        boolean storedPending = tag.getBoolean("pendingExpansion");
        ListTag definitions = tag.getList("designs", Tag.TAG_COMPOUND);
        for (int i = 0; i < definitions.size(); i++) {
            try {
                DesignDef def = DesignDef.fromTag(definitions.getCompound(i));
                data.designs.put(def.id, def);
            } catch (RuntimeException e) {
                AIStudio.LOGGER.error("跳过损坏的 aidstudio 定义 #{}：{}", i, e.getMessage());
            }
        }
        int highestMaterialSlot = -1;
        for (DesignDef def : data.designs.values()) {
            if (def.kind != DesignDef.Kind.MATERIAL) continue;
            int slot = MaterialSlotPolicy.parseMaterialSlot(def.id);
            if (slot > highestMaterialSlot) highestMaterialSlot = slot;
        }
        int requiredCapacity = MaterialSlotPolicy.minCapacityCoveringHighestSlot(highestMaterialSlot);
        if (requiredCapacity > data.activeCapacity) {
            AIStudio.LOGGER.warn("材质槽容量 {} 低于已载入材质定义所需 {}，提升至 {} 以保留旧定义",
                    data.activeCapacity, highestMaterialSlot + 1, requiredCapacity);
            data.activeCapacity = requiredCapacity;
            data.dirtyAfterLoad = true;
        }
        int capacityBeforeRestart = data.activeCapacity;
        if (storedPending) {
            data.activeCapacity = MaterialSlotPolicy.applyPendingOnRestart(data.activeCapacity, true);
            if (data.activeCapacity != capacityBeforeRestart) {
                data.dirtyAfterLoad = true;
                AIStudio.LOGGER.info("材质槽自动扩容：{} → {}（仅应用一批 +{}，上限 {}；已定义活跃材质 {} 个）",
                        capacityBeforeRestart, data.activeCapacity, MaterialSlotPolicy.EXPANSION_BATCH,
                        MaterialSlotPolicy.MAX_MATERIAL_SLOTS, data.definedActiveMaterialSlots());
            }
        }
        boolean recomputedPending = MaterialSlotPolicy.shouldQueueExpansion(data.activeCapacity, data.definedActiveMaterialSlots());
        if (recomputedPending != storedPending) data.dirtyAfterLoad = true;
        data.pendingExpansion = recomputedPending;
        ListTag savedPlacements = tag.getList("placements", Tag.TAG_COMPOUND);
        for (int i = 0; i < savedPlacements.size(); i++) {
            try {
                Placement placement = Placement.fromTag(savedPlacements.getCompound(i));
                if (placement.width < 1 || placement.width > DesignDef.MAX_BLOCKS
                        || placement.height < 1 || placement.height > DesignDef.MAX_BLOCKS
                        || placement.depth < 1 || placement.depth > DesignDef.MAX_BLOCKS) {
                    throw new IllegalArgumentException("占地尺寸越界");
                }
                DesignDef def = data.designs.get(placement.designId);
                if (def == null) throw new IllegalArgumentException("引用了不存在的定义 " + placement.designId);
                if (!placement.matches(def)) throw new IllegalArgumentException("记录与定义 " + def.id + " 的 kind/尺寸/grid 不一致");
                if (!data.linkPlacement(placement)) throw new IllegalArgumentException("与其他施工记录重叠");
            } catch (RuntimeException e) {
                AIStudio.LOGGER.warn("跳过无效的 aidstudio 施工记录 #{}：{}", i, e.getMessage());
            }
        }
        if (!data.designs.isEmpty() || !data.placements.isEmpty()) {
            AIStudio.LOGGER.info("已载入 {} 个设计定义、{} 条施工记录", data.designs.size(), data.placements.size());
        }
        AIStudio.LOGGER.info("材质槽状态：active={}/{}，已定义活跃材质槽={}，未设计={}，pendingExpansion={}",
                data.activeCapacity, MaterialSlotPolicy.MAX_MATERIAL_SLOTS, data.definedActiveMaterialSlots(),
                data.unusedActiveSlots(), data.pendingExpansion);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putInt("activeCapacity", activeCapacity);
        tag.putBoolean("pendingExpansion", pendingExpansion);
        ListTag definitions = new ListTag();
        for (DesignDef def : designs.values()) definitions.add(def.toTag());
        tag.put("designs", definitions);
        ListTag savedPlacements = new ListTag();
        for (Placement placement : placements.values()) savedPlacements.add(placement.toTag());
        tag.put("placements", savedPlacements);
        return tag;
    }

    public Collection<DesignDef> designs() {
        return Collections.unmodifiableCollection(designs.values());
    }

    Map<String, DesignDef> designMap() {
        return designs;
    }

    public DesignDef design(String id) {
        return id == null ? null : designs.get(id);
    }

    void putDesign(DesignDef def) {
        designs.put(def.id, def);
        refreshExpansionState();
        setDirty();
    }

    void removeDesign(String id) {
        if (designs.remove(id) != null) {
            refreshExpansionState();
            setDirty();
        }
    }

    // ---------- material slot capacity (per-world logical active prefix of the physical 64-slot pool) ----------

    public int activeCapacity() {
        return activeCapacity;
    }

    public boolean pendingExpansion() {
        return pendingExpansion;
    }

    public int definedActiveMaterialSlots() {
        int count = 0;
        for (DesignDef def : designs.values()) {
            if (def.kind != DesignDef.Kind.MATERIAL) continue;
            int slot = MaterialSlotPolicy.parseMaterialSlot(def.id);
            if (slot >= 0 && slot < activeCapacity) count++;
        }
        return count;
    }

    public int unusedActiveSlots() {
        return MaterialSlotPolicy.unusedActiveSlots(activeCapacity, definedActiveMaterialSlots());
    }

    public boolean isActiveMaterialSlot(int slot) {
        return MaterialSlotPolicy.isSlotActive(slot, activeCapacity);
    }

    /** Recomputes pendingExpansion from current active-range definitions; repeated triggers remain a single boolean batch. */
    public void refreshExpansionState() {
        int defined = definedActiveMaterialSlots();
        boolean desired = MaterialSlotPolicy.shouldQueueExpansion(activeCapacity, defined);
        if (desired == pendingExpansion) return;
        pendingExpansion = desired;
        setDirty();
        if (desired) {
            AIStudio.LOGGER.info("材质槽剩余未设计 {} 个（<{}），已记录 pendingExpansion：下次世界/服务重启将 +{}（上限 {}）；重复触发只加一批",
                    MaterialSlotPolicy.unusedActiveSlots(activeCapacity, defined), MaterialSlotPolicy.EXPANSION_THRESHOLD,
                    MaterialSlotPolicy.EXPANSION_BATCH, MaterialSlotPolicy.MAX_MATERIAL_SLOTS);
        } else {
            AIStudio.LOGGER.info("材质槽 pendingExpansion 已清除（active={}/{}，已定义={}，未设计={}）",
                    activeCapacity, MaterialSlotPolicy.MAX_MATERIAL_SLOTS, defined,
                    MaterialSlotPolicy.unusedActiveSlots(activeCapacity, defined));
        }
    }

    private void persistLoadChangesIfNeeded() {
        if (!dirtyAfterLoad) return;
        dirtyAfterLoad = false;
        setDirty();
    }

    public Collection<Placement> placements() {
        return Collections.unmodifiableCollection(placements.values());
    }

    public Collection<Placement> placementsOf(String designId) {
        java.util.List<Placement> out = new java.util.ArrayList<>();
        for (Placement placement : placements.values()) {
            if (placement.designId.equals(designId)) out.add(placement);
        }
        return out;
    }

    public boolean hasPlacements(String designId) {
        for (Placement placement : placements.values()) {
            if (placement.designId.equals(designId)) return true;
        }
        return false;
    }

    public Placement placementAt(BlockPos pos) {
        BlockPos origin = occupants.get(pos);
        return origin == null ? null : placements.get(origin);
    }

    boolean linkPlacement(Placement placement) {
        if (placements.containsKey(placement.origin)) return false;
        for (int dy = 0; dy < placement.height; dy++) {
            for (int dz = 0; dz < placement.depth; dz++) {
                for (int dx = 0; dx < placement.width; dx++) {
                    if (occupants.containsKey(placement.origin.offset(dx, dy, dz))) return false;
                }
            }
        }
        placements.put(placement.origin, placement);
        for (int dy = 0; dy < placement.height; dy++) {
            for (int dz = 0; dz < placement.depth; dz++) {
                for (int dx = 0; dx < placement.width; dx++) {
                    occupants.put(placement.origin.offset(dx, dy, dz), placement.origin);
                }
            }
        }
        return true;
    }

    void unlinkPlacement(Placement placement) {
        if (!placements.remove(placement.origin, placement)) return;
        for (int dy = 0; dy < placement.height; dy++) {
            for (int dz = 0; dz < placement.depth; dz++) {
                for (int dx = 0; dx < placement.width; dx++) {
                    occupants.remove(placement.origin.offset(dx, dy, dz), placement.origin);
                }
            }
        }
    }
}
