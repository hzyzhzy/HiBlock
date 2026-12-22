package com.hzy.aidstudio;

import com.hzy.aidstudio.program.ProgramContext;
import com.hzy.aidstudio.program.ProgramDef;
import com.hzy.aidstudio.program.ProgramException;
import com.hzy.aidstudio.program.ProgramHost;
import com.hzy.aidstudio.program.UiEventPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Locale;
import java.util.Set;

/** Live authoritative host. Every action is validated against Minecraft registries and world permissions here. */
final class ServerProgramHost implements ProgramHost {
    private static final Set<String> PROJECTILE_WHITELIST = Set.of(
            "minecraft:arrow", "minecraft:snowball", "minecraft:egg",
            "minecraft:experience_bottle", "minecraft:spectral_arrow");

    private record ResolvedDesign(String designId, String variant) {
    }

    private final ServerLevel level;
    private final BlockPos pos;
    private final StudioBlockEntity blockEntity;
    private final ProgramDef def;
    private final ServerPlayer player;
    private final String programId;

    ServerProgramHost(ServerLevel level, BlockPos pos, StudioBlockEntity blockEntity, ProgramDef def, ServerPlayer player) {
        this.level = level;
        this.pos = pos;
        this.blockEntity = blockEntity;
        this.def = def;
        this.player = player;
        this.programId = def.id;
    }

    private boolean instanceValid() {
        return !blockEntity.isRemoved() && level.hasChunkAt(pos)
                && level.getBlockEntity(pos) == blockEntity
                && blockEntity.hasProgram() && programId.equals(blockEntity.getProgramId());
    }

    @Override
    public void message(ProgramContext ctx, String text) {
        if (player == null || player.isRemoved()) return;
        player.displayClientMessage(Component.literal(text), false);
    }

    @Override
    public void title(ProgramContext ctx, String title, String subtitle) {
        if (player == null || player.isRemoved()) throw new ProgramException("title 需要玩家触发的事件（当前事件无触发玩家）");
        if (title != null && !title.isBlank()) player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(title)));
        if (subtitle != null && !subtitle.isBlank()) player.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(subtitle)));
    }

    @Override
    public void sound(ProgramContext ctx, String soundId, float volume, float pitch) {
        ResourceLocation id = ResourceLocation.tryParse(soundId);
        SoundEvent event = id == null ? null : ForgeRegistries.SOUND_EVENTS.getValue(id);
        if (event == null) throw new ProgramException("音效未注册：" + soundId);
        level.playSound(null, pos, event, SoundSource.BLOCKS, volume, pitch);
    }

    @Override
    public void particle(ProgramContext ctx, String particleId, int count, double dx, double dy, double dz) {
        ResourceLocation id = ResourceLocation.tryParse(particleId);
        ParticleType<?> type = id == null ? null : ForgeRegistries.PARTICLE_TYPES.getValue(id);
        if (type == null) throw new ProgramException("粒子未注册：" + particleId);
        if (!(type instanceof ParticleOptions options)) throw new ProgramException("该粒子类型需要额外参数，当前动作仅支持无参数粒子：" + particleId);
        emitParticles(options, count, dx, dy, dz);
    }

    private void emitParticles(ParticleOptions options, int count, double dx, double dy, double dz) {
        level.sendParticles(options, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, count, dx, dy, dz, 0.05);
    }

    @Override
    public void openUi(ProgramContext ctx, String uiId) {
        if (!def.screens.containsKey(uiId)) throw new ProgramException("屏幕未在程序 " + def.id + " 的 screens 中声明：" + uiId);
        if (player == null || player.isRemoved()) throw new ProgramException("open_ui 需要玩家触发的事件");
        if (!instanceValid()) throw new ProgramException("程序实例已不存在，无法打开界面");
        ProgramRuntime.openUi(level, pos, programId, def.revision, uiId, blockEntity.getDesignId(), player, ctx.state.snapshot());
    }

    @Override
    public void refreshUi(ProgramContext ctx) {
        if (!instanceValid()) return;
        ProgramRuntime.refreshUi(level, pos, programId, def.revision, ctx.state.snapshot());
    }

    @Override
    public void closeUi(ProgramContext ctx) {
        ProgramRuntime.closeUi(level, pos, programId);
    }

    private ResolvedDesign resolveOwnDesign(String ref) {
        String designId = ref;
        String variant = "full";
        int colon = ref.indexOf(':');
        if (colon > 0) {
            designId = ref.substring(0, colon);
            variant = ref.substring(colon + 1).toLowerCase(Locale.ROOT);
        }
        if (!variant.equals("full") && !variant.equals("slab") && !variant.equals("stairs")) return null;
        DesignDef design = DesignSavedData.get(level.getServer()).design(designId);
        if (design == null || design.kind != DesignDef.Kind.MATERIAL) return null;
        return new ResolvedDesign(designId, variant);
    }

    private boolean bindOwned(BlockPos target) {
        if (!(level.getBlockEntity(target) instanceof StudioBlockEntity placed)) return false;
        placed.bindProgram(programId, def);
        placed.setLastRedstonePower(level.getBestNeighborSignal(target));
        return true;
    }

    @Override
    public boolean placeOwn(ProgramContext ctx, String designRef, int dx, int dy, int dz) {
        if (!instanceValid()) return false;
        BlockPos target = pos.offset(dx, dy, dz);
        if (target.equals(pos) || !level.hasChunkAt(target)) return false;
        ResolvedDesign resolved = resolveOwnDesign(designRef);
        if (resolved == null) return false;
        DesignRuntime.PlaceOutcome placed = DesignRuntime.place(level, resolved.designId(), target, resolved.variant());
        return placed.ok() && bindOwned(target);
    }

    @Override
    public boolean setOwnBlock(ProgramContext ctx, String designRef, int dx, int dy, int dz) {
        if (!instanceValid()) return false;
        BlockPos target = pos.offset(dx, dy, dz);
        if (target.equals(pos) || !level.hasChunkAt(target)) return false;
        ResolvedDesign resolved = resolveOwnDesign(designRef);
        if (resolved == null) return false;
        DesignSavedData.Placement placement = DesignSavedData.get(level.getServer()).placementAt(target);
        if (placement == null || placement.kind != DesignDef.Kind.MATERIAL) return false;
        if (!(level.getBlockEntity(target) instanceof StudioBlockEntity owned) || !owned.hasProgram() || !programId.equals(owned.getProgramId())) return false;
        DesignRuntime.PlaceOutcome removed = DesignRuntime.remove(level, target);
        if (!removed.ok()) return false;
        DesignRuntime.PlaceOutcome placed = DesignRuntime.place(level, resolved.designId(), target, resolved.variant());
        return placed.ok() && bindOwned(target);
    }

    @Override
    public boolean launchProjectile(ProgramContext ctx, String entityTypeId, double vx, double vy, double vz) {
        if (!PROJECTILE_WHITELIST.contains(entityTypeId)) return false;
        ResourceLocation id = ResourceLocation.tryParse(entityTypeId);
        EntityType<?> type = id == null ? null : ForgeRegistries.ENTITY_TYPES.getValue(id);
        if (type == null) return false;
        Entity created = type.create(level);
        if (!(created instanceof Projectile projectile)) return false;
        if (player != null && !player.isRemoved()) projectile.setOwner(player);
        projectile.setPos(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        projectile.setDeltaMovement(vx, vy, vz);
        return level.addFreshEntity(projectile);
    }

    @Override
    public void onError(ProgramContext ctx, String message) {
        AIStudio.LOGGER.warn("aidstudio 程序 {} 事件 {} 已中止：{}（实例 {}）", def.id, ctx.event,
                UiEventPolicy.escapeForLog(message), DesignRuntime.coords(pos));
    }
}
