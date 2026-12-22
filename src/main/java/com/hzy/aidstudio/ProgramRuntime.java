package com.hzy.aidstudio;

import com.hzy.aidstudio.program.BuiltinActions;
import com.hzy.aidstudio.program.ProgramCodec;
import com.hzy.aidstudio.program.ProgramDef;
import com.hzy.aidstudio.program.ProgramException;
import com.hzy.aidstudio.program.ProgramLimits;
import com.hzy.aidstudio.program.ProgramState;
import com.hzy.aidstudio.program.ProgramVm;
import com.hzy.aidstudio.program.UiEventPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative bridge between vanilla block events and the sandboxed ProgramVm.
 * Clients only send UI event requests; variables, timers and action execution never run on the client.
 */
public final class ProgramRuntime {
    private static final int MAX_DISPATCH_DEPTH = 4;
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    private record UiSession(ResourceKey<Level> dimension, BlockPos pos, String programId, String uiId) {
    }

    private record Standing(ResourceKey<Level> dimension, BlockPos pos) {
    }

    private static final Map<UUID, UiSession> UI_SESSIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, Standing> STANDING = new ConcurrentHashMap<>();
    private static final UiEventPolicy.RateLimiter UI_RATE_LIMITER = new UiEventPolicy.RateLimiter();

    public record Result(boolean ok, String message) {
        static Result fail(String message) {
            return new Result(false, message);
        }
    }

    private ProgramRuntime() {
    }

    /** Registers the fixed builtin action whitelist before any program is parsed or loaded. */
    public static void bootstrap() {
        BuiltinActions.install();
    }

    // ---------- program library ----------

    public static ProgramDef defineProgram(MinecraftServer server, String json) {
        ProgramSavedData data = ProgramSavedData.get(server);
        ProgramDef checked = ProgramCodec.parse(json, 1L);
        ProgramDef old = data.program(checked.id);
        long revision = old == null ? 1L : old.revision + 1L;
        ProgramDef def = checked.withRevision(revision);
        data.putProgram(def);
        closeSessionsOfProgram(server, def.id);
        Net.broadcastProgram(def);
        return def;
    }

    public static Result deleteProgram(MinecraftServer server, String id) {
        ProgramSavedData data = ProgramSavedData.get(server);
        if (data.program(id) == null) return Result.fail("未定义交互程序：" + id);
        data.removeProgram(id);
        closeSessionsOfProgram(server, id);
        Net.broadcastRemoveProgram(id);
        return new Result(true, "已删除交互程序 " + id + "；仍绑定该 id 的方块会变成惰性方块（不会执行任何逻辑），可重新 bind 或 unbind");
    }

    public static Result bind(ServerLevel level, BlockPos target, String programId) {
        DesignSavedData.Placement placement = DesignSavedData.get(level.getServer()).placementAt(target);
        if (placement == null) return Result.fail("此处没有 aidstudio 施工记录：" + DesignRuntime.coords(target));
        ProgramDef def = ProgramSavedData.get(level.getServer()).program(programId);
        if (def == null) return Result.fail("未定义交互程序：" + programId);
        if (!level.hasChunkAt(placement.origin)) return Result.fail("施工实例区块尚未加载：" + DesignRuntime.coords(placement.origin));
        if (!(level.getBlockEntity(placement.origin) instanceof StudioBlockEntity blockEntity)) {
            return Result.fail("施工实例缺少 StudioBlockEntity：" + DesignRuntime.coords(placement.origin));
        }
        closeSessionsAt(level, placement.origin);
        blockEntity.bindProgram(def.id, def);
        blockEntity.setLastRedstonePower(level.getBestNeighborSignal(placement.origin));
        return new Result(true, "已绑定交互程序 " + def.id + " r" + def.revision + " 到实例 " + DesignRuntime.coords(placement.origin)
                + "（位置 " + DesignRuntime.coords(target) + "；状态已重置）");
    }

    public static Result unbind(ServerLevel level, BlockPos target) {
        DesignSavedData.Placement placement = DesignSavedData.get(level.getServer()).placementAt(target);
        if (placement == null) return Result.fail("此处没有 aidstudio 施工记录：" + DesignRuntime.coords(target));
        if (!level.hasChunkAt(placement.origin)) return Result.fail("施工实例区块尚未加载：" + DesignRuntime.coords(placement.origin));
        if (!(level.getBlockEntity(placement.origin) instanceof StudioBlockEntity blockEntity) || !blockEntity.hasProgram()) {
            return Result.fail("施工实例未绑定交互程序：" + DesignRuntime.coords(placement.origin));
        }
        closeSessionsAt(level, placement.origin);
        String previous = blockEntity.getProgramId();
        blockEntity.unbindProgram();
        return new Result(true, "已解绑交互程序 " + previous + "（实例 " + DesignRuntime.coords(placement.origin) + "，状态与待触发定时器已清除）");
    }

    public static String describeState(ServerLevel level, BlockPos target) {
        DesignSavedData.Placement placement = DesignSavedData.get(level.getServer()).placementAt(target);
        if (placement == null) return null;
        BlockPos origin = placement.origin;
        if (!level.hasChunkAt(origin)) return "实例 " + DesignRuntime.coords(origin) + " 区块未加载";
        if (!(level.getBlockEntity(origin) instanceof StudioBlockEntity blockEntity)) return "实例 " + DesignRuntime.coords(origin) + " 缺少 StudioBlockEntity";
        if (!blockEntity.hasProgram()) return "实例 " + DesignRuntime.coords(origin) + "（" + placement.designId + "）未绑定交互程序";
        ProgramDef def = ProgramSavedData.get(level.getServer()).program(blockEntity.getProgramId());
        ProgramState state = blockEntity.getProgramState().copy();
        if (def != null) state.reconcile(def);
        StringBuilder out = new StringBuilder("实例 ").append(DesignRuntime.coords(origin)).append("（").append(placement.designId).append("）程序 ")
                .append(blockEntity.getProgramId()).append(def == null ? "（定义缺失，惰性）" : " r" + def.revision);
        out.append("\nvars: ");
        if (state.vars().isEmpty()) out.append("(无)");
        boolean first = true;
        for (Map.Entry<String, com.hzy.aidstudio.program.Value> entry : state.vars().entrySet()) {
            if (!first) out.append(", ");
            first = false;
            out.append(entry.getKey()).append(" = ").append(entry.getValue().display());
        }
        long now = level.getGameTime();
        out.append("\ntimers (").append(state.timers().size()).append("/").append(ProgramLimits.MAX_TIMERS).append("): ");
        if (state.timers().isEmpty()) out.append("(无)");
        for (ProgramState.Timer timer : state.timers()) {
            out.append("\n  #").append(timer.id()).append(" in ").append(Math.max(0L, timer.fireAt() - now)).append("t");
            if (!timer.tag().isEmpty()) out.append(" tag=").append(timer.tag());
        }
        return out.toString();
    }

    // ---------- events ----------

    public static boolean dispatch(ServerLevel level, BlockPos pos, String event, Map<String, String> params, ServerPlayer player) {
        if (!level.hasChunkAt(pos)) return false;
        if (!(level.getBlockEntity(pos) instanceof StudioBlockEntity blockEntity) || !blockEntity.hasProgram()) return false;
        int depth = DEPTH.get();
        if (depth >= MAX_DISPATCH_DEPTH) {
            AIStudio.LOGGER.warn("aidstudio 程序事件级联超过 {} 层，丢弃 {} @ {}", MAX_DISPATCH_DEPTH, event, DesignRuntime.coords(pos));
            return false;
        }
        ProgramDef def = ProgramSavedData.get(level.getServer()).program(blockEntity.getProgramId());
        if (def == null) return false;
        ProgramState state = blockEntity.getProgramState();
        state.reconcile(def);
        ServerProgramHost host = new ServerProgramHost(level, pos, blockEntity, def, player);
        DEPTH.set(depth + 1);
        try {
            boolean handled = ProgramVm.execute(def, state, event, params == null ? Map.of() : params, host, level.getGameTime());
            blockEntity.setProgramState(state);
            return handled;
        } catch (RuntimeException unexpected) {
            AIStudio.LOGGER.error("aidstudio 程序 {} 分发事件 {} 失败", def.id, event, unexpected);
            return false;
        } finally {
            DEPTH.set(depth);
        }
    }

    /** Server BE ticker: fires only due timers; unbound or definition-less instances are inert. */
    public static void tick(StudioBlockEntity blockEntity, ServerLevel level) {
        if (blockEntity.isRemoved() || !blockEntity.hasProgram()) return;
        if (DEPTH.get() >= MAX_DISPATCH_DEPTH) return;
        ProgramDef def = ProgramSavedData.get(level.getServer()).program(blockEntity.getProgramId());
        if (def == null) return;
        ProgramState state = blockEntity.getProgramState();
        state.reconcile(def);
        List<ProgramState.Timer> due = state.takeDue(level.getGameTime());
        if (due.isEmpty()) return;
        blockEntity.setProgramState(state);
        BlockPos pos = blockEntity.getBlockPos();
        for (ProgramState.Timer timer : due) {
            if (blockEntity.isRemoved() || level.getBlockEntity(pos) != blockEntity || !blockEntity.hasProgram()) break;
            Map<String, String> params = new LinkedHashMap<>();
            params.put("token", Long.toString(timer.id()));
            params.put("tag", timer.tag());
            params.put("value", Long.toString(timer.id()));
            params.put("player", "");
            dispatch(level, pos, "timer", params, null);
        }
    }

    public static void onNeighborChanged(Level rawLevel, BlockPos pos, Block neighborBlock, BlockPos fromPos, boolean isMoving) {
        if (!(rawLevel instanceof ServerLevel level) || DEPTH.get() >= MAX_DISPATCH_DEPTH) return;
        if (!level.hasChunkAt(pos)) return;
        if (!(level.getBlockEntity(pos) instanceof StudioBlockEntity blockEntity) || !blockEntity.hasProgram()) return;
        Map<String, String> params = new LinkedHashMap<>();
        params.put("neighbor", BuiltInRegistries.BLOCK.getKey(neighborBlock).toString());
        params.put("block", DesignRuntime.coords(pos));
        params.put("player", "");
        dispatch(level, pos, "neighbor", params, null);
        if (level.getBlockEntity(pos) instanceof StudioBlockEntity current && current == blockEntity && current.hasProgram()) {
            int power = level.getBestNeighborSignal(pos);
            int previous = current.getLastRedstonePower();
            if (previous == -1) {
                current.setLastRedstonePower(power);
            } else if (previous != power) {
                current.setLastRedstonePower(power);
                Map<String, String> redstone = new LinkedHashMap<>();
                redstone.put("value", Integer.toString(power));
                redstone.put("power", Integer.toString(power));
                redstone.put("block", DesignRuntime.coords(pos));
                redstone.put("player", "");
                dispatch(level, pos, "redstone", redstone, null);
            }
        }
    }

    public static void fireAttack(ServerLevel level, BlockPos clickedPos, ServerPlayer player) {
        StudioBlockEntity instance = boundInstance(level, clickedPos);
        if (instance == null) return;
        BlockPos pos = instance.getBlockPos();
        Map<String, String> params = playerParams(player, pos);
        params.put("hand", "main_hand");
        dispatch(level, pos, "attack", params, player);
    }

    public static void onServerTick(MinecraftServer server) {
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator()) continue;
            if (!(player.level() instanceof ServerLevel playerLevel)) continue;
            BlockPos onPos = player.getOnPos();
            BlockState below = playerLevel.getBlockState(onPos);
            Standing now = null;
            if (below.getBlock() instanceof StudioVariant) {
                BlockPos tracked = onPos.immutable();
                if (below.getBlock() == AIStudio.STUDIO_VOID.get()) {
                    DesignSavedData.Placement placement = DesignSavedData.get(server).placementAt(onPos);
                    if (placement != null) tracked = placement.origin;
                }
                now = new Standing(playerLevel.dimension(), tracked);
            }
            Standing previous = STANDING.get(player.getUUID());
            if (Objects.equals(previous, now)) continue;
            if (previous != null) {
                ServerLevel oldLevel = server.getLevel(previous.dimension());
                if (oldLevel != null) dispatch(oldLevel, previous.pos(), "leave", playerParams(player, previous.pos()), player);
            }
            if (now == null) {
                STANDING.remove(player.getUUID());
            } else {
                STANDING.put(player.getUUID(), now);
                dispatch(playerLevel, now.pos(), "step", playerParams(player, now.pos()), player);
            }
        }
    }

    public static void onPlayerLogout(UUID playerId) {
        if (playerId == null) return;
        UI_SESSIONS.remove(playerId);
        STANDING.remove(playerId);
        UI_RATE_LIMITER.remove(playerId);
    }

    public static void onServerStopping() {
        UI_SESSIONS.clear();
        STANDING.clear();
        UI_RATE_LIMITER.clear();
        DEPTH.remove();
    }

    private static StudioBlockEntity boundInstance(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof StudioBlockEntity direct && direct.hasProgram()) return direct;
        DesignSavedData.Placement placement = DesignSavedData.get(level.getServer()).placementAt(pos);
        if (placement != null && !placement.origin.equals(pos)
                && level.getBlockEntity(placement.origin) instanceof StudioBlockEntity owner && owner.hasProgram()) return owner;
        return null;
    }

    private static Map<String, String> playerParams(ServerPlayer player, BlockPos pos) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("player", player.getScoreboardName());
        params.put("entity", "minecraft:player");
        params.put("entity_id", Integer.toString(player.getId()));
        params.put("block", DesignRuntime.coords(pos));
        params.put("sneaking", player.isShiftKeyDown() ? "1" : "0");
        return params;
    }

    // ---------- UI bridge (server -> client Open/Refresh/Close, client -> server UiEvent) ----------

    static void openUi(ServerLevel level, BlockPos pos, String programId, long revision, String uiId,
                       String designId, ServerPlayer player, Map<String, String> state) {
        UiSession session = new UiSession(level.dimension(), pos.immutable(), programId, uiId);
        UI_SESSIONS.put(player.getUUID(), session);
        Net.sendOpenUi(player, pos, programId, revision, uiId, designId == null ? "" : designId, state);
    }

    static void refreshUi(ServerLevel level, BlockPos pos, String programId, long revision, Map<String, String> state) {
        ResourceKey<Level> dimension = level.dimension();
        for (Map.Entry<UUID, UiSession> entry : UI_SESSIONS.entrySet()) {
            UiSession session = entry.getValue();
            if (!session.dimension().equals(dimension) || !session.pos().equals(pos) || !session.programId().equals(programId)) continue;
            ServerPlayer target = level.getServer().getPlayerList().getPlayer(entry.getKey());
            if (target == null || !target.level().dimension().equals(dimension)) {
                UI_SESSIONS.remove(entry.getKey(), session);
                continue;
            }
            Net.sendRefreshUi(target, pos, programId, revision, session.uiId(), state);
        }
    }

    static void closeUi(ServerLevel level, BlockPos pos, String programId) {
        ResourceKey<Level> dimension = level.dimension();
        for (Map.Entry<UUID, UiSession> entry : UI_SESSIONS.entrySet()) {
            UiSession session = entry.getValue();
            if (!session.dimension().equals(dimension) || !session.pos().equals(pos) || !session.programId().equals(programId)) continue;
            if (UI_SESSIONS.remove(entry.getKey(), session)) {
                ServerPlayer target = level.getServer().getPlayerList().getPlayer(entry.getKey());
                if (target != null) Net.sendCloseUi(target, pos, session.uiId());
            }
        }
    }

    public static void onInstanceBroken(ServerLevel level, BlockPos origin) {
        closeSessionsAt(level, origin);
    }

    private static void closeSessionsAt(ServerLevel level, BlockPos origin) {
        ResourceKey<Level> dimension = level.dimension();
        for (Map.Entry<UUID, UiSession> entry : UI_SESSIONS.entrySet()) {
            UiSession session = entry.getValue();
            if (!session.dimension().equals(dimension) || !session.pos().equals(origin)) continue;
            if (UI_SESSIONS.remove(entry.getKey(), session)) {
                ServerPlayer target = level.getServer().getPlayerList().getPlayer(entry.getKey());
                if (target != null) Net.sendCloseUi(target, origin, session.uiId());
            }
        }
    }

    private static void closeSessionsOfProgram(MinecraftServer server, String programId) {
        for (Map.Entry<UUID, UiSession> entry : UI_SESSIONS.entrySet()) {
            UiSession session = entry.getValue();
            if (!session.programId().equals(programId)) continue;
            if (UI_SESSIONS.remove(entry.getKey(), session)) {
                ServerPlayer target = server.getPlayerList().getPlayer(entry.getKey());
                if (target != null) Net.sendCloseUi(target, session.pos(), session.uiId());
            }
        }
    }

    /** Client request entry point. Validates session ownership, dimension, block identity and reach (8 blocks). */
    public static void handleUiEvent(ServerPlayer player, BlockPos pos, String uiId, String control, String action, String value) {
        if (player == null || pos == null || uiId == null || control == null || action == null || value == null) return;
        String cleanControl = UiEventPolicy.cleanText(control);
        String cleanAction = UiEventPolicy.cleanText(action);
        String cleanValue = UiEventPolicy.cleanText(value);
        if (uiId.length() > 32 || !uiId.matches(ProgramLimits.UI_ID_PATTERN)
                || cleanControl.length() > ProgramLimits.MAX_UI_EVENT_CONTROL
                || cleanAction.length() > ProgramLimits.MAX_UI_EVENT_ACTION
                || cleanValue.length() > ProgramLimits.MAX_STRING) return;
        if (!(player.level() instanceof ServerLevel level)) return;
        UiSession session = UI_SESSIONS.get(player.getUUID());
        if (session == null) return;
        if (!session.dimension().equals(level.dimension()) || !session.pos().equals(pos) || !session.uiId().equals(uiId)) return;
        if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 64.0) {
            if (UI_SESSIONS.remove(player.getUUID(), session)) Net.sendCloseUi(player, pos, uiId);
            return;
        }
        if (!(level.getBlockEntity(pos) instanceof StudioBlockEntity blockEntity)
                || !blockEntity.hasProgram() || !blockEntity.getProgramId().equals(session.programId())) {
            if (UI_SESSIONS.remove(player.getUUID(), session)) Net.sendCloseUi(player, pos, uiId);
            return;
        }
        ProgramDef def = ProgramSavedData.get(level.getServer()).program(session.programId());
        if (def == null || !def.screens.containsKey(uiId)) {
            if (UI_SESSIONS.remove(player.getUUID(), session)) Net.sendCloseUi(player, pos, uiId);
            return;
        }
        // Per-player UI event budget: excess spam is dropped before any handler/action executes.
        if (!UI_RATE_LIMITER.tryAcquire(player.getUUID(), level.getGameTime())) return;
        Map<String, String> params = new LinkedHashMap<>();
        params.put("ui", uiId);
        params.put("control", cleanControl);
        params.put("action", cleanAction);
        params.put("value", cleanValue);
        params.put("player", player.getScoreboardName());
        params.put("block", DesignRuntime.coords(pos));
        dispatch(level, pos, "ui", params, player);
        UiSession latest = UI_SESSIONS.get(player.getUUID());
        if (latest != null && latest.equals(session) && level.getBlockEntity(pos) instanceof StudioBlockEntity current && current.hasProgram()) {
            Net.sendRefreshUi(player, pos, session.programId(), def.revision, uiId, current.getProgramState().snapshot());
        }
    }
}
