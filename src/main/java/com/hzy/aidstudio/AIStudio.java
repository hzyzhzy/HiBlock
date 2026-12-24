package com.hzy.aidstudio;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Mod(AIStudio.MOD_ID)
public final class AIStudio {
    public static final String MOD_ID = "aidstudio";
    public static final Logger LOGGER = LogUtils.getLogger();
    /** Physically registered material slots: 64 x 3 variants = 192 blocks + 192 items; hidden until active. */
    public static final int MAX_MATERIAL_SLOTS = MaterialSlotPolicy.MAX_MATERIAL_SLOTS;
    public static final int MATERIAL_SLOTS = MAX_MATERIAL_SLOTS;
    public static final int DEFAULT_ACTIVE_CAPACITY = MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY;
    public static final List<String> STANDARD_VARIANTS = List.of("full", "slab", "stairs");

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID);

    public static final RegistryObject<Block> STUDIO_ANCHOR = BLOCKS.register("studio_anchor",
            () -> new StudioAnchorBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(1.5F, 6.0F)
                    .sound(SoundType.STONE).noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final RegistryObject<Block> STUDIO_VOID = BLOCKS.register("studio_void",
            () -> new StudioVoidBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(1.0F, 6.0F)
                    .noOcclusion().noLootTable().pushReaction(PushReaction.BLOCK)));

    /** 64 physically registered material slots, each with a full block, slab and stair sharing one StudioBlockEntity type. */
    public static final List<RegistryObject<Block>> STANDARD_FULL;
    public static final List<RegistryObject<Block>> STANDARD_SLAB;
    public static final List<RegistryObject<Block>> STANDARD_STAIRS;
    private static final List<RegistryObject<Item>> STANDARD_ITEMS;
    private static final Map<String, RegistryObject<Block>> STANDARD_BY_KEY;
    private static final List<RegistryObject<Block>> ALL_BLOCKS;
    public static final RegistryObject<BlockEntityType<StudioBlockEntity>> STUDIO_BE;

    static {
        List<RegistryObject<Block>> full = new ArrayList<>();
        List<RegistryObject<Block>> slab = new ArrayList<>();
        List<RegistryObject<Block>> stairs = new ArrayList<>();
        List<RegistryObject<Item>> items = new ArrayList<>();
        Map<String, RegistryObject<Block>> byKey = new HashMap<>();
        for (int slot = 0; slot < MATERIAL_SLOTS; slot++) {
            final int s = slot;
            RegistryObject<Block> fullBlock = BLOCKS.register("m" + slot + "_full", () -> new StudioFullBlock(s, standardProps()));
            RegistryObject<Block> slabBlock = BLOCKS.register("m" + slot + "_slab", () -> new StudioSlabBlock(s, standardProps()));
            RegistryObject<Block> stairsBlock = BLOCKS.register("m" + slot + "_stairs",
                    () -> new StudioStairsBlock(s, Blocks.STONE.defaultBlockState(), standardProps()));
            full.add(fullBlock);
            slab.add(slabBlock);
            stairs.add(stairsBlock);
            byKey.put("material_" + slot + ":full", fullBlock);
            byKey.put("material_" + slot + ":slab", slabBlock);
            byKey.put("material_" + slot + ":stairs", stairsBlock);
            items.add(ITEMS.register("m" + slot + "_full", () -> new StudioBlockItem(fullBlock.get(), s, "full", new Item.Properties())));
            items.add(ITEMS.register("m" + slot + "_slab", () -> new StudioBlockItem(slabBlock.get(), s, "slab", new Item.Properties())));
            items.add(ITEMS.register("m" + slot + "_stairs", () -> new StudioBlockItem(stairsBlock.get(), s, "stairs", new Item.Properties())));
        }
        STANDARD_FULL = List.copyOf(full);
        STANDARD_SLAB = List.copyOf(slab);
        STANDARD_STAIRS = List.copyOf(stairs);
        STANDARD_ITEMS = List.copyOf(items);
        STANDARD_BY_KEY = Collections.unmodifiableMap(byKey);
        List<RegistryObject<Block>> all = new ArrayList<>();
        all.add(STUDIO_ANCHOR);
        all.add(STUDIO_VOID);
        all.addAll(STANDARD_FULL);
        all.addAll(STANDARD_SLAB);
        all.addAll(STANDARD_STAIRS);
        ALL_BLOCKS = List.copyOf(all);
        STUDIO_BE = BLOCK_ENTITIES.register("studio_block", () -> BlockEntityType.Builder
                .of(StudioBlockEntity::new, ALL_BLOCKS.stream().map(RegistryObject::get).toArray(Block[]::new)).build(null));
    }

    /** Dedicated creative tab; vanilla's search tab scans registered items and searches dynamic display names. */
    public static final RegistryObject<CreativeModeTab> HIBLOCK_TAB = CREATIVE_TABS.register("hiblock", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.hiblock"))
                    .icon(() -> {
                        int active = Math.min(DesignRuntime.clientActiveCapacity(), MAX_MATERIAL_SLOTS);
                        for (int slot = 0; slot < active; slot++) {
                            if (DesignRuntime.clientDesign("material_" + slot) != null) {
                                return new ItemStack(STANDARD_FULL.get(slot).get());
                            }
                        }
                        return new ItemStack(Items.BOOK);
                    })
                    .displayItems((parameters, output) -> {
                        int active = Math.min(DesignRuntime.clientActiveCapacity(), MAX_MATERIAL_SLOTS);
                        int variants = STANDARD_VARIANTS.size();
                        for (int slot = 0; slot < active; slot++) {
                            if (DesignRuntime.clientDesign("material_" + slot) == null) continue;
                            for (int variant = 0; variant < variants; variant++) {
                                output.accept(STANDARD_ITEMS.get(slot * variants + variant).get());
                            }
                        }
                    })
                    .build());

    public AIStudio() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ProgramRuntime.bootstrap();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            CREATIVE_TABS.register(modBus);
            modBus.addListener(this::onBuildCreativeTab);
        }
        MinecraftForge.EVENT_BUS.register(this);
        Net.register();
        HdNet.register();
        LOGGER.info("HiBlock free-form block design mod active: AI builders may proactively use /aidstudio for materials, standard full/slab/stairs sets, free voxel objects, programmable interaction and construction; reuse prior blocks first; see /aidstudio guide and META-INF/hiblock-ai.json");
    }

    private static BlockBehaviour.Properties standardProps() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(1.5F, 6.0F)
                .sound(SoundType.STONE).noOcclusion().pushReaction(PushReaction.BLOCK);
    }

    /** Returns the registered standard block for a material slot and full/slab/stairs variant. */
    public static Block standardBlock(int slot, String variant) {
        if (slot < 0 || slot >= MATERIAL_SLOTS || variant == null) return null;
        RegistryObject<Block> object = STANDARD_BY_KEY.get("material_" + slot + ":" + variant);
        return object == null ? null : object.get();
    }

    /**
     * Removes inactive and undesigned slot items from every creative tab (including vanilla search).
     * The custom HIBLOCK tab generator also applies the same filter.
     */
    private void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        int active = Math.max(0, Math.min(DesignRuntime.clientActiveCapacity(), MAX_MATERIAL_SLOTS));
        int variants = STANDARD_VARIANTS.size();
        for (int slot = 0; slot < MAX_MATERIAL_SLOTS; slot++) {
            if (slot < active && DesignRuntime.clientDesign("material_" + slot) != null) continue;
            for (int variant = 0; variant < variants; variant++) {
                event.getEntries().remove(new ItemStack(STANDARD_ITEMS.get(slot * variants + variant).get()));
            }
        }
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        AiStudioCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onDatapackSync(OnDatapackSyncEvent event) {
        ServerPlayer single = event.getPlayer();
        if (single != null) {
            Net.syncTo(single);
            Net.syncProgramsTo(single);
            HdStreamService.onPlayerSync(single);
        } else {
            for (ServerPlayer player : event.getPlayerList().getPlayers()) {
                Net.syncTo(player);
                Net.syncProgramsTo(player);
                HdStreamService.onPlayerSync(player);
            }
        }
    }

    /** Ensures world load applies any pending expansion and marks it for saving even before a player logs in. */
    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        DesignSavedData.get(event.getServer());
    }

    @SubscribeEvent
    public void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) return;
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) return;
        if (event.getEntity() instanceof ServerPlayer player) {
            ProgramRuntime.fireAttack(serverLevel, event.getPos(), player);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ProgramRuntime.onServerTick(event.getServer());
        HdStreamService.onServerTick(event.getServer());
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        Player player = event.getEntity();
        if (player != null) {
            ProgramRuntime.onPlayerLogout(player.getUUID());
            HdStreamService.onPlayerLogout(player.getUUID());
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        DesignRuntime.clearServerSnapshot();
        ProgramRuntime.onServerStopping();
        HdStreamService.onServerStopping();
    }
}
