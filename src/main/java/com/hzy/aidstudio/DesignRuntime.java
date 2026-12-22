package com.hzy.aidstudio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-side design registry facade and the client mirror filled by {@link Net}.
 * Client renderers read {@link #find(String)}, {@link #clientDesigns()} and {@link #clientEpoch()}.
 */
public final class DesignRuntime {
    private static final Map<String, DesignDef> CLIENT_CACHE = new ConcurrentHashMap<>();
    private static final AtomicLong CLIENT_EPOCH = new AtomicLong();
    private static volatile Map<String, DesignDef> serverSnapshot = Collections.emptyMap();
    private static final ThreadLocal<Boolean> CLEANING = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static volatile int clientActiveCapacity = MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY;
    private static volatile Runnable capacityChangeHook = () -> { };

    private DesignRuntime() {
    }

    public record PlaceOutcome(boolean ok, String message, int affected) {
        static PlaceOutcome fail(String message) {
            return new PlaceOutcome(false, message, 0);
        }
    }

    // ---------- shared/client read side ----------

    /** Client mirror first; on an integrated server the authoritative snapshot is a fallback. */
    public static DesignDef find(String id) {
        if (id == null || id.isEmpty()) return null;
        // Integrated servers share a JVM with the client mirror; the authoritative snapshot must win there.
        DesignDef authoritative = serverSnapshot.get(id);
        if (authoritative != null) return authoritative;
        return CLIENT_CACHE.get(id);
    }

    public static DesignDef clientDesign(String id) {
        return id == null ? null : CLIENT_CACHE.get(id);
    }

    /** Immutable point-in-time copy safe to iterate from the render thread. */
    public static Map<String, DesignDef> clientDesigns() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(CLIENT_CACHE));
    }

    public static long clientEpoch() {
        return CLIENT_EPOCH.get();
    }

    /** Client mirror of this world's logical active material capacity (default 16 until login sync). */
    public static int clientActiveCapacity() {
        return clientActiveCapacity;
    }

    /** Client-only hook (creative tab refresh) invoked on the render thread when synced capacity changes. */
    public static void setCapacityChangeHook(Runnable hook) {
        capacityChangeHook = hook == null ? () -> { } : hook;
    }

    /** Accepts a validated capacity packet from Net; keeps the last valid value if a malformed packet arrives. */
    public static boolean acceptCapacityFromServer(int capacity) {
        if (!MaterialSlotPolicy.isValidCapacity(capacity)) return false;
        int previous = clientActiveCapacity;
        clientActiveCapacity = capacity;
        if (previous != capacity) {
            CLIENT_EPOCH.incrementAndGet();
            refreshCreativeTabs();
        }
        return true;
    }

    public static int activeCapacity(MinecraftServer server) {
        return DesignSavedData.get(server).activeCapacity();
    }

    public static void acceptDesignFromServer(DesignDef def) {
        if (def == null) return;
        if (def.kind == DesignDef.Kind.MATERIAL) {
            int slot = MaterialSlotPolicy.parseMaterialSlot(def.id);
            if (!MaterialSlotPolicy.isSlotActive(slot, clientActiveCapacity)) return;
        }
        CLIENT_CACHE.put(def.id, def);
        CLIENT_EPOCH.incrementAndGet();
        refreshCreativeTabs();
    }

    public static void removeDesignFromServer(String id) {
        if (id != null && CLIENT_CACHE.remove(id) != null) {
            CLIENT_EPOCH.incrementAndGet();
            refreshCreativeTabs();
        }
    }

    public static void clearClientDesignsFromServer() {
        CLIENT_CACHE.clear();
        clientActiveCapacity = MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY;
        CLIENT_EPOCH.incrementAndGet();
        refreshCreativeTabs();
    }

    private static void refreshCreativeTabs() {
        try {
            capacityChangeHook.run();
        } catch (RuntimeException error) {
            AIStudio.LOGGER.warn("客户端材质或容量同步后刷新创造页失败：{}", error.getMessage());
        }
    }

    static void publishSnapshot(DesignSavedData data) {
        serverSnapshot = Collections.unmodifiableMap(new LinkedHashMap<>(data.designMap()));
    }

    public static void clearServerSnapshot() {
        serverSnapshot = Collections.emptyMap();
    }

    // ---------- definitions ----------

    /**
     * Registers or revises a definition. A live placement pins kind/grid/dimensions so
     * already-placed blocks cannot be left with mismatched geometry or occupancy.
     */
    public static DesignDef define(MinecraftServer server, String json) {
        DesignSavedData data = DesignSavedData.get(server);
        DesignDef checked = DesignCodec.parse(json, 0L, data.activeCapacity());
        if (checked.interaction != null && checked.interaction.sound() != null) {
            ResourceLocation soundId = ResourceLocation.tryParse(checked.interaction.sound());
            if (soundId == null || ForgeRegistries.SOUND_EVENTS.getValue(soundId) == null) {
                throw new IllegalArgumentException("交互音效未注册：" + checked.interaction.sound() + "（只接受已注册的 SoundEvent）");
            }
        }
        DesignDef old = data.design(checked.id);
        long revision = 1L;
        if (old != null) {
            boolean geometryChanged = old.kind != checked.kind || old.grid != checked.grid
                    || old.width != checked.width || old.height != checked.height || old.depth != checked.depth;
            if (geometryChanged && data.hasPlacements(checked.id)) {
                throw new IllegalArgumentException("设计 " + checked.id + " 仍有放置，不能修改 kind/grid/占地尺寸；请先 remove 该设计的全部放置");
            }
            revision = old.revision + 1;
        }
        DesignDef def = checked.withRevision(revision);
        data.putDesign(def);
        publishSnapshot(data);
        Net.broadcastDesign(def);
        return def;
    }

    public static PlaceOutcome deleteDesign(MinecraftServer server, String id) {
        DesignSavedData data = DesignSavedData.get(server);
        DesignDef old = data.design(id);
        if (old == null) return PlaceOutcome.fail("未定义设计 id：" + id);
        int placed = data.placementsOf(id).size();
        if (placed > 0) {
            return PlaceOutcome.fail("设计 " + id + " 仍有 " + placed + " 处施工，请先 /aidstudio remove 它们再删除定义");
        }
        data.removeDesign(id);
        publishSnapshot(data);
        Net.broadcastRemoveDesign(id);
        return new PlaceOutcome(true, "已删除定义 " + id + "；该 id 可重新定义", 0);
    }

    // ---------- placement ----------

    /**
     * Runs a design's declarative interaction on the server. The client only predicts a swing
     * when its synced definition carries an interaction; no code is ever accepted from JSON.
     */
    public static InteractionResult tryInteract(BlockState state, Level level, BlockPos pos, Player player, net.minecraft.world.InteractionHand hand) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof StudioBlockEntity studio)) return InteractionResult.PASS;
        DesignDef def = studio.getDesign();
        boolean simpleInteraction = def != null && def.interaction != null;
        // A bound program lives on the instance's anchor/standard BE; OBJECT placeholder cells must
        // resolve to that owning instance before deciding whether a program handles this use.
        StudioBlockEntity programInstance = null;
        BlockPos programOrigin = null;
        if (studio.hasProgram()) {
            programInstance = studio;
            programOrigin = studio.getBlockPos();
        } else if (level instanceof ServerLevel ownerLevel) {
            DesignSavedData.Placement placement = DesignSavedData.get(ownerLevel.getServer()).placementAt(pos);
            if (placement != null && !placement.origin.equals(pos)
                    && level.getBlockEntity(placement.origin) instanceof StudioBlockEntity owner && owner.hasProgram()) {
                programInstance = owner;
                programOrigin = placement.origin;
            }
        }
        boolean programBound = programInstance != null;
        if (!simpleInteraction && !programBound) return InteractionResult.PASS;
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        if (simpleInteraction) {
            DesignDef.Interaction interaction = def.interaction;
            if (interaction.message() != null && !interaction.message().isBlank()) {
                player.displayClientMessage(Component.literal(interaction.message()), false);
            }
            if (interaction.sound() != null && !interaction.sound().isBlank()) {
                ResourceLocation soundId = ResourceLocation.tryParse(interaction.sound());
                SoundEvent event = soundId == null ? null : ForgeRegistries.SOUND_EVENTS.getValue(soundId);
                if (event != null) server.playSound(null, pos, event, SoundSource.BLOCKS, interaction.volume(), interaction.pitch());
            }
        }
        if (programBound && player instanceof ServerPlayer serverPlayer) {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("player", serverPlayer.getScoreboardName());
            params.put("hand", hand == net.minecraft.world.InteractionHand.MAIN_HAND ? "main_hand" : "off_hand");
            params.put("sneaking", serverPlayer.isShiftKeyDown() ? "1" : "0");
            params.put("block", coords(programOrigin));
            ProgramRuntime.dispatch(server, programOrigin, "use", params, serverPlayer);
        }
        return InteractionResult.CONSUME;
    }

    /**
     * Places a standard variant or a multi-block object. The anchor is the minimum corner
     * and geometry extends towards +x/+y/+z. Every target cell must be air and loaded;
     * any failure leaves the world untouched. Existing blocks are never replaced.
     */
    public static PlaceOutcome place(ServerLevel level, String requestedId, BlockPos pos, String variantArg) {
        if (level.dimension() != Level.OVERWORLD) return PlaceOutcome.fail("原型暂只支持主世界施工（施工记录索引未分维度）");
        if (requestedId == null || requestedId.isBlank()) return PlaceOutcome.fail("缺少设计 id");
        String id = requestedId;
        String suffix = "";
        int colon = requestedId.indexOf(':');
        if (colon > 0) {
            id = requestedId.substring(0, colon);
            suffix = requestedId.substring(colon + 1).toLowerCase(Locale.ROOT);
        }
        String variant = variantArg == null ? "" : variantArg.trim().toLowerCase(Locale.ROOT);
        if (!suffix.isEmpty()) {
            if (variant.isEmpty()) variant = suffix;
            else if (!variant.equals(suffix)) return PlaceOutcome.fail("id 后缀 :" + suffix + " 与 variant 参数 " + variant + " 不一致");
        }
        MinecraftServer server = level.getServer();
        DesignSavedData data = DesignSavedData.get(server);
        DesignDef def = data.design(id);
        if (def == null) return PlaceOutcome.fail("未定义设计 id：" + id + "；先用 /aidstudio define 注册");
        if (def.kind == DesignDef.Kind.MATERIAL) {
            int slot = MaterialSlotPolicy.parseMaterialSlot(def.id);
            if (!data.isActiveMaterialSlot(slot)) {
                return PlaceOutcome.fail("材质槽 " + def.id + " 当前未启用（activeCapacity=" + data.activeCapacity()
                        + "，允许 material_0..material_" + (data.activeCapacity() - 1) + "；隐藏槽位需等待下次世界/服务重启扩容）");
            }
            if (variant.isEmpty()) variant = "full";
            if (!variant.equals("full") && !variant.equals("slab") && !variant.equals("stairs")) {
                return PlaceOutcome.fail("variant 只能是 full、slab 或 stairs");
            }
        } else if (!variant.isEmpty()) {
            return PlaceOutcome.fail("OBJECT 定义 " + id + " 不接受 variant");
        }
        BlockPos origin = new BlockPos(pos.getX(), pos.getY(), pos.getZ());
        int w = def.kind == DesignDef.Kind.MATERIAL ? 1 : def.width;
        int h = def.kind == DesignDef.Kind.MATERIAL ? 1 : def.height;
        int d = def.kind == DesignDef.Kind.MATERIAL ? 1 : def.depth;

        for (int dy = 0; dy < h; dy++) {
            for (int dz = 0; dz < d; dz++) {
                for (int dx = 0; dx < w; dx++) {
                    BlockPos cell = origin.offset(dx, dy, dz);
                    if (cell.getY() < level.getMinBuildHeight() || cell.getY() >= level.getMaxBuildHeight()) {
                        return PlaceOutcome.fail("超出世界高度范围 [" + level.getMinBuildHeight() + ", " + level.getMaxBuildHeight() + ")：" + coords(cell));
                    }
                    if (!level.getWorldBorder().isWithinBounds(cell)) return PlaceOutcome.fail("超出世界边界：" + coords(cell));
                    if (!level.hasChunkAt(cell)) return PlaceOutcome.fail("区块尚未加载：" + coords(cell) + "；请靠近目标后重试");
                    BlockState existing = level.getBlockState(cell);
                    if (!existing.isAir()) {
                        return PlaceOutcome.fail("位置已有方块，不自动替换：" + coords(cell) + " (" + BuiltInRegistries.BLOCK.getKey(existing.getBlock()) + ")");
                    }
                    if (data.placementAt(cell) != null) return PlaceOutcome.fail("位置已被 aidstudio 施工记录占用：" + coords(cell));
                    if (level.getBlockEntity(cell) != null) return PlaceOutcome.fail("位置存在方块实体，不自动替换：" + coords(cell));
                }
            }
        }

        boolean wasCleaning = CLEANING.get();
        CLEANING.set(Boolean.TRUE);
        try {
            if (def.kind == DesignDef.Kind.MATERIAL) {
                int slot = materialSlotOf(def.id);
                Block block = AIStudio.standardBlock(slot, variant);
                if (block == null) return PlaceOutcome.fail("没有可用的标准方块：slot=" + slot + "，variant=" + variant);
                if (!level.setBlock(origin, block.defaultBlockState(), Block.UPDATE_ALL)) {
                    return PlaceOutcome.fail("放置失败：世界拒绝写入 " + coords(origin));
                }
                if (!(level.getBlockEntity(origin) instanceof StudioBlockEntity be)) {
                    level.setBlock(origin, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    return PlaceOutcome.fail("放置失败：方块实体未创建，已回滚 " + coords(origin));
                }
                be.setDesignId(def.id);
                DesignSavedData.Placement placement = new DesignSavedData.Placement(def.id, def.kind, origin, 1, 1, 1, variant);
                if (!data.linkPlacement(placement)) {
                    level.setBlock(origin, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    return PlaceOutcome.fail("放置失败：施工记录占用冲突，已回滚");
                }
                data.setDirty();
                publishSnapshot(data);
                return new PlaceOutcome(true, "已放置 " + def.id + " 的标准 " + variant + " @ " + coords(origin), 1);
            }

            List<BlockPos> written = new ArrayList<>();
            String failure = "";
            for (int dy = 0; dy < h && failure.isEmpty(); dy++) {
                for (int dz = 0; dz < d && failure.isEmpty(); dz++) {
                    for (int dx = 0; dx < w; dx++) {
                        BlockPos cell = origin.offset(dx, dy, dz);
                        boolean anchorCell = dx == 0 && dy == 0 && dz == 0;
                        Block target = anchorCell ? AIStudio.STUDIO_ANCHOR.get() : AIStudio.STUDIO_VOID.get();
                        if (!level.setBlock(cell, target.defaultBlockState(), Block.UPDATE_ALL)) {
                            failure = "放置失败：世界拒绝写入 " + coords(cell);
                            break;
                        }
                        written.add(cell);
                        if (!(level.getBlockEntity(cell) instanceof StudioBlockEntity be)) {
                            failure = "放置失败：方块实体未创建 " + coords(cell);
                            break;
                        }
                        be.setDesignId(def.id);
                        be.setObjectCellOffset(dx, dy, dz);
                    }
                }
            }
            DesignSavedData.Placement placement = new DesignSavedData.Placement(def.id, def.kind, origin, w, h, d, "object");
            if (failure.isEmpty() && !data.linkPlacement(placement)) failure = "放置失败：施工记录占用冲突";
            if (!failure.isEmpty()) {
                for (BlockPos p : written) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                return PlaceOutcome.fail(failure + "，已回滚 " + written.size() + " 格");
            }
            data.setDirty();
            publishSnapshot(data);
            return new PlaceOutcome(true, "已放置对象 " + def.id + " @ " + coords(origin)
                    + "（最小角锚点，占 " + w + "×" + h + "×" + d + " 格：1 格 studio_anchor + " + (w * h * d - 1) + " 格 studio_void）", w * h * d);
        } finally {
            CLEANING.set(wasCleaning);
        }
    }

    /** Removes the whole placement owning {@code pos}; accepts the anchor or any placeholder cell. */
    public static PlaceOutcome remove(ServerLevel level, BlockPos pos) {
        if (level.dimension() != Level.OVERWORLD) return PlaceOutcome.fail("原型暂只支持在主世界移除施工记录");
        DesignSavedData data = DesignSavedData.get(level.getServer());
        DesignSavedData.Placement placement = data.placementAt(pos);
        if (placement == null) return PlaceOutcome.fail("此处没有 aidstudio 施工记录：" + coords(pos));
        return removeInternal(level, data, placement);
    }

    /** Called by studio block break/replace hooks; cleans the remaining cells of the same placement. */
    public static void onStudioBlockBroken(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server) || CLEANING.get()) return;
        if (server.dimension() != Level.OVERWORLD) return;
        DesignSavedData data = DesignSavedData.get(server.getServer());
        DesignSavedData.Placement placement = data.placementAt(pos);
        if (placement == null) return;
        removeInternal(server, data, placement);
    }

    private static PlaceOutcome removeInternal(ServerLevel level, DesignSavedData data, DesignSavedData.Placement placement) {
        for (int dy = 0; dy < placement.height; dy++) {
            for (int dz = 0; dz < placement.depth; dz++) {
                for (int dx = 0; dx < placement.width; dx++) {
                    BlockPos cell = placement.origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(cell)) {
                        return PlaceOutcome.fail("无法移除 " + placement.designId + "：施工范围区块尚未加载（" + coords(cell) + "）");
                    }
                }
            }
        }
        ProgramRuntime.onInstanceBroken(level, placement.origin);
        boolean wasCleaning = CLEANING.get();
        CLEANING.set(Boolean.TRUE);
        int removed = 0;
        int kept = 0;
        try {
            if (placement.kind == DesignDef.Kind.MATERIAL) {
                Block expected = AIStudio.standardBlock(materialSlotOf(placement.designId), placement.variant);
                BlockState current = level.getBlockState(placement.origin);
                boolean sameDesign = level.getBlockEntity(placement.origin) instanceof StudioBlockEntity ownBe
                        && placement.designId.equals(ownBe.getDesignId());
                if (expected != null && current.getBlock() == expected && sameDesign) {
                    if (level.setBlock(placement.origin, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)) removed++;
                    else kept++;
                } else {
                    kept++;
                }
            } else {
                for (int dy = 0; dy < placement.height; dy++) {
                    for (int dz = 0; dz < placement.depth; dz++) {
                        for (int dx = 0; dx < placement.width; dx++) {
                            BlockPos cell = placement.origin.offset(dx, dy, dz);
                            BlockState current = level.getBlockState(cell);
                            boolean anchorCell = dx == 0 && dy == 0 && dz == 0;
                            boolean oursBlock = anchorCell ? current.is(AIStudio.STUDIO_ANCHOR.get()) : current.is(AIStudio.STUDIO_VOID.get());
                            boolean sameDesign = false;
                            if (oursBlock && level.getBlockEntity(cell) instanceof StudioBlockEntity cellBe) {
                                sameDesign = placement.designId.equals(cellBe.getDesignId());
                            }
                            if (!oursBlock || !sameDesign) {
                                kept++;
                            } else if (level.setBlock(cell, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)) {
                                removed++;
                            } else {
                                kept++;
                            }
                        }
                    }
                }
            }
        } finally {
            CLEANING.set(wasCleaning);
        }
        data.unlinkPlacement(placement);
        data.setDirty();
        publishSnapshot(data);
        String tail = kept > 0 ? "，保留被外部替换/已变更的 " + kept + " 格" : "";
        return new PlaceOutcome(true, "已移除 " + placement.designId + " @" + coords(placement.origin) + "：清理 " + removed + " 格" + tail, removed);
    }

    private static int materialSlotOf(String id) {
        return MaterialSlotPolicy.parseMaterialSlot(id);
    }

    public static String coords(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }
}
