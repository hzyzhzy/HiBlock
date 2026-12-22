package com.hzy.aidstudio.client;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.DesignRuntime;
import com.hzy.aidstudio.client.hd.HdBlockRenderer;
import com.hzy.aidstudio.client.ui.StudioUiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** 客户端注册事件：BER、动态贴图重载失效、地形模型兜底、程序界面 hooks。 */
@Mod.EventBusSubscriber(modid = AIStudio.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetupEvents {
    private ClientSetupEvents() {}

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(AIStudio.STUDIO_BE.get(), StudioRenderer::new);
    }

    @SubscribeEvent
    public static void clientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            StudioUiRuntime.install();
            DesignRuntime.setCapacityChangeHook(ClientSetupEvents::rebuildCreativeTabs);
        });
    }

    /** Capacity sync arrives on the render thread; force a creative tab rebuild so newly active slots appear. */
    private static void rebuildCreativeTabs() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) return;
        FeatureFlagSet features = minecraft.level.enabledFeatures();
        HolderLookup.Provider registries = minecraft.level.registryAccess();
        boolean hasPermissions = minecraft.player.hasPermissions(2);
        // tryRebuildTabContents only rebuilds when cached parameters differ; toggle and restore to force one rebuild.
        CreativeModeTabs.tryRebuildTabContents(features, !hasPermissions, registries);
        CreativeModeTabs.tryRebuildTabContents(features, hasPermissions, registries);
    }

    @SubscribeEvent
    public static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Void>() {
            @Override
            protected Void prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
                return null;
            }

            @Override
            protected void apply(Void unused, ResourceManager resourceManager, ProfilerFiller profiler) {
                // 原版重载已经关闭并清空了 TextureManager，这里只丢引用，下个 tick 由 DesignRuntime 快照重建
                ClientDesignStore.get().invalidateForReload();
                HdBlockRenderer.onResourceReload();
            }
        });
    }

    @SubscribeEvent
    public static void blankWorldModels(ModelEvent.ModifyBakingResult event) {
        event.getModels().replaceAll((location, model) ->
                isWorldBlockModel(location) ? EmptyBakedModel.INSTANCE : model);
    }

    /** 只压方块状态模型；aidstudio:item/*#inventory 留给物品栏，不在这里清。 */
    private static boolean isWorldBlockModel(ResourceLocation location) {
        if (!AIStudio.MOD_ID.equals(location.getNamespace())) return false;
        if (location instanceof ModelResourceLocation mrl) {
            return !"inventory".equals(mrl.getVariant());
        }
        return location.getPath().startsWith("block/");
    }
}
