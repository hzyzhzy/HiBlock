package com.hzy.aidstudio;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.hzy.aidstudio.program.ProgramDef;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** /aidstudio — all mutations run on the server thread and are persisted in DesignSavedData. */
public final class AiStudioCommand {
    private AiStudioCommand() {
    }

    private static final SuggestionProvider<CommandSourceStack> ID_SUGGESTIONS = (context, builder) -> {
        String prefix = builder.getRemaining().toLowerCase(Locale.ROOT);
        DesignSavedData data = DesignSavedData.get(context.getSource().getServer());
        for (DesignDef def : data.designs()) {
            if (def.id.startsWith(prefix)) builder.suggest(def.id);
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> VARIANT_SUGGESTIONS = (context, builder) -> {
        String prefix = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (String variant : AIStudio.STANDARD_VARIANTS) {
            if (variant.startsWith(prefix)) builder.suggest(variant);
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> PROGRAM_SUGGESTIONS = (context, builder) -> {
        String prefix = builder.getRemaining().toLowerCase(Locale.ROOT);
        ProgramSavedData data = ProgramSavedData.get(context.getSource().getServer());
        for (ProgramDef def : data.programs()) {
            if (def.id.startsWith(prefix)) builder.suggest(def.id);
        }
        return builder.buildFuture();
    };

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("aidstudio")
                .requires(source -> source.hasPermission(2))
                .executes(AiStudioCommand::guide)
                .then(Commands.literal("guide")
                        .executes(AiStudioCommand::guide))
                .then(Commands.literal("define")
                        .then(Commands.argument("json", StringArgumentType.greedyString())
                                .executes(AiStudioCommand::define)))
                .then(Commands.literal("definefile")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(AiStudioCommand::defineFile)))
                .then(Commands.literal("list")
                        .executes(AiStudioCommand::list))
                .then(Commands.literal("capacity")
                        .executes(AiStudioCommand::capacity))
                .then(Commands.literal("delete")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests(ID_SUGGESTIONS)
                                .executes(AiStudioCommand::delete)))
                .then(Commands.literal("placements")
                        .executes(AiStudioCommand::placements))
                .then(Commands.literal("place")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests(ID_SUGGESTIONS)
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .then(Commands.argument("variant", StringArgumentType.word())
                                                                .suggests(VARIANT_SUGGESTIONS)
                                                                .executes(AiStudioCommand::placeWithVariant))
                                                        .executes(AiStudioCommand::place))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("pos", StringArgumentType.greedyString())
                                .executes(AiStudioCommand::removePosString)))
                .then(Commands.literal("program")
                        .then(Commands.argument("json", StringArgumentType.greedyString())
                                .executes(AiStudioCommand::programDefine)))
                .then(Commands.literal("programfile")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(AiStudioCommand::programFile)))
                .then(Commands.literal("programs")
                        .executes(AiStudioCommand::programs))
                .then(Commands.literal("delprogram")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests(PROGRAM_SUGGESTIONS)
                                .executes(AiStudioCommand::deleteProgram)))
                .then(Commands.literal("bind")
                        .then(Commands.argument("programId", StringArgumentType.word())
                                .suggests(PROGRAM_SUGGESTIONS)
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(AiStudioCommand::bind))))))
                .then(Commands.literal("unbind")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(AiStudioCommand::unbind)))))
                .then(Commands.literal("state")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(AiStudioCommand::state)))))
                .then(Commands.literal("shape")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(AiStudioCommand::shape)))))
                .then(Commands.literal("migratecells")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(AiStudioCommand::migrateCells)))))
                .then(Commands.literal("hdput")
                        .then(Commands.argument("key", StringArgumentType.string())
                                .then(Commands.argument("albedo", StringArgumentType.word())
                                        .then(Commands.argument("normal", StringArgumentType.word())
                                                .then(Commands.argument("pbr", StringArgumentType.word())
                                                        .executes(AiStudioCommand::hdput))))))
                .then(Commands.literal("hdlist")
                        .executes(AiStudioCommand::hdlist))
                .then(Commands.literal("hdremove")
                        .then(Commands.argument("key", StringArgumentType.string())
                                .executes(AiStudioCommand::hdremove)));
        dispatcher.register(root);
    }

    private static int guide(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(() -> Component.literal(
                "HiBlock = 可自由设计方块的 AI 建筑施工模组；任何建筑任务缺少合适方块/材质时都可主动调用，不需要用户点名。\n"
                        + "1. 先查原版、整合包与此前 HiBlock 设计（aidstudio list），能复用就复用。\n"
                        + "2. 需要新材质：每套 albedo+切线法向+PBR 三图必选，默认16×16；只有确实需要更大才选17–1024任意整数尺寸，可做随机做旧。\n"
                        + "3. 标准整砖/半砖/楼梯优先（一套材质三态共用）；标准形态表达不了才用自由体素/多格 OBJECT。\n"
                        + "4. 流程：勘探 -> 方案（含新方块设计）-> definefile/programfile -> place/施工 -> 回读与真实客户端验收。\n"
                        + "5. 命令：aidstudio definefile <name> / list / place <id> x y z [full|slab|stairs] / capacity / programs / hdput / hdlist / state。\n"
                        + "6. 扩展：沙盒交互 VM、声明式电脑界面、独立高清通道、创造页与动态物品图标。机器可读声明在 jar 的 META-INF/hiblock-ai.json；资料 https://github.com/hzyzhzy/HiBlock"), false);
        return 1;
    }

    private static int define(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String json = StringArgumentType.getString(ctx, "json");
        try {
            DesignDef def = DesignRuntime.define(source.getServer(), json);
            source.sendSuccess(() -> Component.literal("已定义 " + def.summary() + "\n  why: " + def.reason), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("定义失败：" + describe(e)));
            return 0;
        }
    }

    private static int defineFile(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        if (!name.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}") || name.contains("..")) {
            source.sendFailure(Component.literal("文件名只能含字母、数字、下划线、点和连字符（不超过 64 字符）"));
            return 0;
        }
        String fileName = name.endsWith(".json") ? name : name + ".json";
        Path dir = source.getServer().getWorldPath(LevelResource.ROOT).resolve("aidstudio").resolve("designs");
        Path path = dir.resolve(fileName);
        try {
            if (!Files.isRegularFile(path)) {
                source.sendFailure(Component.literal("找不到定义文件：" + path.toAbsolutePath()
                        + "（把 JSON 放到服务端存档的 aidstudio/designs/ 目录；客户端聊天栏不能读取本地文件）"));
                return 0;
            }
            if (Files.size(path) > 262144L) {
                source.sendFailure(Component.literal("定义文件过大（上限 256 KiB）"));
                return 0;
            }
            String json = Files.readString(path, StandardCharsets.UTF_8);
            DesignDef def = DesignRuntime.define(source.getServer(), json);
            source.sendSuccess(() -> Component.literal("已从 " + fileName + " 定义 " + def.summary() + "\n  why: " + def.reason), false);
            return 1;
        } catch (IOException e) {
            source.sendFailure(Component.literal("读取定义文件失败：" + describe(e)));
            return 0;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("定义失败：" + describe(e)));
            return 0;
        }
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        DesignSavedData data = DesignSavedData.get(source.getServer());
        if (data.designs().isEmpty()) {
            source.sendSuccess(() -> Component.literal("尚无设计定义。用 /aidstudio define <json> 或 /aidstudio definefile <name> 添加。"), false);
            return 1;
        }
        StringBuilder out = new StringBuilder("aidstudio 设计定义（").append(data.designs().size()).append("）：");
        for (DesignDef def : data.designs()) {
            out.append('\n').append(def.summary())
                    .append(" · 已放置 ").append(data.placementsOf(def.id).size()).append(" 处")
                    .append("\n  why: ").append(def.reason);
        }
        String message = out.toString();
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int capacity(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        DesignSavedData data = DesignSavedData.get(source.getServer());
        int active = data.activeCapacity();
        int defined = data.definedActiveMaterialSlots();
        int unused = data.unusedActiveSlots();
        boolean pending = data.pendingExpansion();
        String advice;
        if (active >= MaterialSlotPolicy.MAX_MATERIAL_SLOTS) {
            advice = pending
                    ? "已达物理上限 " + MaterialSlotPolicy.MAX_MATERIAL_SLOTS + "，但 pending 状态异常"
                    : "已达物理上限 " + MaterialSlotPolicy.MAX_MATERIAL_SLOTS + "，不再扩容；耗尽后请删除不用的材质定义或复用槽位";
        } else if (pending) {
            advice = "已记录 pendingExpansion：下次世界/服务重启自动 +" + MaterialSlotPolicy.EXPANSION_BATCH
                    + "（上限 " + MaterialSlotPolicy.MAX_MATERIAL_SLOTS + "；重复触发只加一批）";
        } else {
            advice = "未触发扩容（剩余未设计 " + unused + " 个，阈值 <" + MaterialSlotPolicy.EXPANSION_THRESHOLD + " 才排队）";
        }
        String message = "材质槽：active=" + active + "/" + MaterialSlotPolicy.MAX_MATERIAL_SLOTS
                + "，已定义=" + defined + "，未设计=" + unused + "，pendingExpansion=" + pending + "；" + advice;
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int placements(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        DesignSavedData data = DesignSavedData.get(source.getServer());
        if (data.placements().isEmpty()) {
            source.sendSuccess(() -> Component.literal("尚无 aidstudio 施工记录。"), false);
            return 1;
        }
        StringBuilder out = new StringBuilder("aidstudio 施工记录（").append(data.placements().size()).append("）：");
        for (DesignSavedData.Placement placement : data.placements()) {
            out.append('\n').append(placement.designId).append(" @ ").append(DesignRuntime.coords(placement.origin));
            if (placement.kind == DesignDef.Kind.MATERIAL) {
                out.append(" [标准 ").append(placement.variant).append(']');
            } else {
                out.append(" [对象 ").append(placement.width).append('×').append(placement.height).append('×').append(placement.depth)
                        .append("，占 ").append(placement.width * placement.height * placement.depth).append(" 格]");
            }
        }
        String message = out.toString();
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String id = StringArgumentType.getString(ctx, "id");
        try {
            return feedback(source, DesignRuntime.deleteDesign(source.getServer(), id));
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("删除定义失败：" + describe(e)));
            return 0;
        }
    }

    private static int place(CommandContext<CommandSourceStack> ctx) {
        return doPlace(ctx, "");
    }

    private static int placeWithVariant(CommandContext<CommandSourceStack> ctx) {
        return doPlace(ctx, StringArgumentType.getString(ctx, "variant"));
    }

    private static int doPlace(CommandContext<CommandSourceStack> ctx, String variant) {
        CommandSourceStack source = ctx.getSource();
        String id = StringArgumentType.getString(ctx, "id");
        int x = IntegerArgumentType.getInteger(ctx, "x");
        int y = IntegerArgumentType.getInteger(ctx, "y");
        int z = IntegerArgumentType.getInteger(ctx, "z");
        return feedback(source, DesignRuntime.place(source.getLevel(), id, new BlockPos(x, y, z), variant));
    }

    private static int removePosString(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String raw = StringArgumentType.getString(ctx, "pos").trim();
        String[] parts = raw.split("\\s*,\\s*|\\s+");
        if (parts.length != 3) {
            source.sendFailure(Component.literal("坐标格式应为 x y z 或 x,y,z，例如：/aidstudio remove 10 64 -3"));
            return 0;
        }
        try {
            BlockPos pos = new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            return feedback(source, DesignRuntime.remove(source.getLevel(), pos));
        } catch (NumberFormatException e) {
            source.sendFailure(Component.literal("坐标必须是整数：" + raw));
            return 0;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("移除失败：" + describe(e)));
            return 0;
        }
    }

    private static int feedback(CommandSourceStack source, DesignRuntime.PlaceOutcome result) {
        if (result.ok()) {
            source.sendSuccess(() -> Component.literal(result.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal(result.message()));
        return 0;
    }

    // ---------- interaction program commands ----------

    private static int programDefine(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String json = StringArgumentType.getString(ctx, "json");
        try {
            ProgramDef def = ProgramRuntime.defineProgram(source.getServer(), json);
            source.sendSuccess(() -> Component.literal("已定义交互程序 " + programSummary(def)), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("程序定义失败：" + describe(e)));
            return 0;
        }
    }

    private static int programFile(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        if (!name.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}") || name.contains("..")) {
            source.sendFailure(Component.literal("文件名只能含字母、数字、下划线、点和连字符（不超过 64 字符）"));
            return 0;
        }
        String fileName = name.endsWith(".json") ? name : name + ".json";
        Path path = source.getServer().getWorldPath(LevelResource.ROOT).resolve("aidstudio").resolve("programs").resolve(fileName);
        try {
            if (!Files.isRegularFile(path)) {
                source.sendFailure(Component.literal("找不到程序文件：" + path.toAbsolutePath()
                        + "（把程序 JSON 放到服务端存档的 aidstudio/programs/ 目录）"));
                return 0;
            }
            if (Files.size(path) > 131072L) {
                source.sendFailure(Component.literal("程序文件过大（上限 128 KiB）"));
                return 0;
            }
            ProgramDef def = ProgramRuntime.defineProgram(source.getServer(), Files.readString(path, StandardCharsets.UTF_8));
            source.sendSuccess(() -> Component.literal("已从 " + fileName + " 定义交互程序 " + programSummary(def)), false);
            return 1;
        } catch (IOException e) {
            source.sendFailure(Component.literal("读取程序文件失败：" + describe(e)));
            return 0;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("程序定义失败：" + describe(e)));
            return 0;
        }
    }

    private static int programs(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ProgramSavedData data = ProgramSavedData.get(source.getServer());
        if (data.programs().isEmpty()) {
            source.sendSuccess(() -> Component.literal("尚无交互程序定义。用 /aidstudio program <json> 或 /aidstudio programfile <name> 添加。"), false);
            return 1;
        }
        StringBuilder out = new StringBuilder("aidstudio 交互程序（").append(data.programs().size()).append("）：");
        for (ProgramDef def : data.programs()) out.append('\n').append(programSummary(def));
        String message = out.toString();
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static String programSummary(ProgramDef def) {
        return def.id + " r" + def.revision + " · 指令 " + def.totalInstructions
                + " · vars [" + String.join(", ", def.initialVars.keySet()) + "]"
                + " · handlers [" + String.join(", ", def.handlerSummary()) + "]"
                + " · screens [" + String.join(", ", def.screens.keySet()) + "]"
                + "\n  why: " + def.why;
    }

    private static int deleteProgram(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String id = StringArgumentType.getString(ctx, "id");
        try {
            return feedback(source, ProgramRuntime.deleteProgram(source.getServer(), id));
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("删除程序失败：" + describe(e)));
            return 0;
        }
    }

    private static int bind(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String programId = StringArgumentType.getString(ctx, "programId");
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        try {
            return feedback(source, ProgramRuntime.bind(source.getLevel(), pos, programId));
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("绑定程序失败：" + describe(e)));
            return 0;
        }
    }

    private static int unbind(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        try {
            return feedback(source, ProgramRuntime.unbind(source.getLevel(), pos));
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("解绑程序失败：" + describe(e)));
            return 0;
        }
    }

    private static int state(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        try {
            String description = ProgramRuntime.describeState(source.getLevel(), pos);
            if (description == null) {
                source.sendFailure(Component.literal("此处没有 aidstudio 施工记录：" + DesignRuntime.coords(pos)));
                return 0;
            }
            source.sendSuccess(() -> Component.literal(description), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal("读取状态失败：" + describe(e)));
            return 0;
        }
    }

    private static int feedback(CommandSourceStack source, ProgramRuntime.Result result) {
        if (result.ok()) {
            source.sendSuccess(() -> Component.literal(result.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal(result.message()));
        return 0;
    }

    /** Read-only geometry probe used by smoke tests to confirm per-cell collision shapes. */
    private static int shape(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        BlockState state = source.getLevel().getBlockState(pos);
        // Use the three-argument queries: the two-argument collision overload hits vanilla's cache computed without a world/BlockEntity.
        VoxelShape collision = state.getCollisionShape(source.getLevel(), pos, CollisionContext.empty());
        VoxelShape outline = state.getShape(source.getLevel(), pos, CollisionContext.empty());
        StringBuilder out = new StringBuilder("block=").append(state.getBlock()).append(" @ ").append(DesignRuntime.coords(pos));
        appendShape(out.append("\ncollision "), collision);
        appendShape(out.append("\noutline "), outline);
        String message = out.toString();
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int migrateCells(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        if (!(source.getLevel().getBlockEntity(pos) instanceof StudioBlockEntity blockEntity)) {
            source.sendFailure(Component.literal("此处没有 StudioBlockEntity：" + DesignRuntime.coords(pos)));
            return 0;
        }
        if (!blockEntity.hasPendingLegacyCellMigration()) {
            source.sendSuccess(() -> Component.literal("该方块实体没有待迁移的旧 OBJECT 占位偏移（已是当前格式或非旧占位格）：" + DesignRuntime.coords(pos)), false);
            return 1;
        }
        if (blockEntity.migrateLegacyCellOffset()) {
            source.sendSuccess(() -> Component.literal("已迁移旧 OBJECT 占位格偏移：" + DesignRuntime.coords(pos) + "（cell="
                    + blockEntity.getCellDx() + "," + blockEntity.getCellDy() + "," + blockEntity.getCellDz() + "；由所属施工记录锚点计算，已同步形状）"), false);
            return 1;
        }
        source.sendFailure(Component.literal("无法可靠迁移旧 OBJECT 占位格 " + DesignRuntime.coords(pos)
                + "：所属施工记录缺失或不是有效 OBJECT 占位，碰撞/选取保持为空以避免静默错误。"
                + "请记录原 OBJECT 锚点后执行 /aidstudio remove <锚点x> <锚点y> <锚点z>，再重新 /aidstudio place 原设计；"
                + "若施工记录已缺失，请先手动清理该占位格（如 /setblock x y z air）再重放。"));
        return 0;
    }

    // ---------- high-definition source commands (server files under <world>/aidstudio/hd) ----------

    private static int hdput(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String key = StringArgumentType.getString(ctx, "key");
        String albedo = StringArgumentType.getString(ctx, "albedo");
        String normal = StringArgumentType.getString(ctx, "normal");
        String pbr = StringArgumentType.getString(ctx, "pbr");
        try {
            HdSourceStore store = HdStreamService.store(source.getServer());
            HdSourceStore.Entry entry = store.put(key, albedo, normal, pbr);
            try {
                HdStreamService.onHdPut(source.getServer(), entry);
            } catch (RuntimeException error) {
                AIStudio.LOGGER.warn("高清源已保存但广播排队失败 {}：{}", key, error.getMessage());
            }
            String message = "已保存高清源 " + entry.key() + " r" + entry.revision()
                    + "：albedo=" + entry.albedoSize() + "px normal=" + entry.normalSize() + "px pbr=" + entry.pbrSize() + "px"
                    + "，估算显存 " + HdSourceStore.formatMib(entry.vramBytes()) + " MiB"
                    + "，全局 " + HdSourceStore.formatMib(store.totalVramBytes()) + "/" + HdSourceStore.formatMib(HdSourceStore.MAX_TOTAL_VRAM_BYTES) + " MiB"
                    + "；在线客户端将收到完整新 revision 流";
            source.sendSuccess(() -> Component.literal(message), false);
            return 1;
        } catch (IOException | RuntimeException error) {
            source.sendFailure(Component.literal("高清源保存失败：" + describe(error)));
            return 0;
        }
    }

    private static int hdlist(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        try {
            HdSourceStore store = HdStreamService.store(source.getServer());
            var entries = store.entries();
            if (entries.isEmpty()) {
                source.sendSuccess(() -> Component.literal("尚无高清源。默认材质为 16×16；按 AI 判断可选 17–1024 任意整数边长，三通道可独立选尺寸。请把 albedo/normal/pbr 三张正方形 PNG 放到服务端 <world>/aidstudio/hd/ 后执行 /aidstudio hdput <key> <albedoFile> <normalFile> <pbrFile>"), false);
                return 1;
            }
            StringBuilder out = new StringBuilder("高清源（").append(entries.size()).append(" 个，估算显存 ")
                    .append(HdSourceStore.formatMib(store.totalVramBytes())).append("/")
                    .append(HdSourceStore.formatMib(HdSourceStore.MAX_TOTAL_VRAM_BYTES)).append(" MiB）：");
            for (HdSourceStore.Entry entry : entries) {
                out.append('\n').append(entry.key()).append(" r").append(entry.revision())
                        .append(" · albedo ").append(entry.albedoSize()).append("px · normal ").append(entry.normalSize())
                        .append("px · pbr ").append(entry.pbrSize()).append("px · PNG ")
                        .append(entry.albedoBytes()).append('/').append(entry.normalBytes()).append('/').append(entry.pbrBytes())
                        .append(" B · 估算 ").append(HdSourceStore.formatMib(entry.vramBytes())).append(" MiB");
            }
            String message = out.toString();
            source.sendSuccess(() -> Component.literal(message), false);
            return 1;
        } catch (RuntimeException error) {
            source.sendFailure(Component.literal("读取高清源列表失败：" + describe(error)));
            return 0;
        }
    }

    private static int hdremove(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String key = StringArgumentType.getString(ctx, "key");
        try {
            HdSourceStore store = HdStreamService.store(source.getServer());
            if (!store.remove(key)) {
                source.sendFailure(Component.literal("未找到高清源：" + key));
                return 0;
            }
            try {
                HdStreamService.onHdRemove(source.getServer(), key);
            } catch (RuntimeException error) {
                AIStudio.LOGGER.warn("高清源已删除但通知客户端失败 {}：{}", key, error.getMessage());
            }
            source.sendSuccess(() -> Component.literal("已删除高清源 " + key + "；已通知在线客户端重置并重发剩余高清源"), false);
            return 1;
        } catch (IOException | RuntimeException error) {
            source.sendFailure(Component.literal("高清源删除失败：" + describe(error)));
            return 0;
        }
    }

    private static void appendShape(StringBuilder out, VoxelShape shape) {
        out.append("empty=").append(shape.isEmpty()).append(" boxes=").append(shape.toAabbs().size());
        for (AABB box : shape.toAabbs()) {
            out.append(" [").append(fmt(box.minX)).append(',').append(fmt(box.minY)).append(',').append(fmt(box.minZ)).append(" -> ")
                    .append(fmt(box.maxX)).append(',').append(fmt(box.maxY)).append(',').append(fmt(box.maxZ)).append(']');
        }
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
