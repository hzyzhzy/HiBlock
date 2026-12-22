package com.hzy.aidstudio.client;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.client.hd.HdBlockRenderer;
import com.hzy.aidstudio.client.texture.TextureChannelRuntime;
import com.hzy.aidstudio.client.ui.StudioUiRuntime;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Forge 总线事件：每个客户端 tick 把同步来的设计对账成动态贴图、推进 t8 高清上传队列，断开时释放。 */
@Mod.EventBusSubscriber(modid = AIStudio.MOD_ID, value = Dist.CLIENT)
public final class ClientGameEvents {
    private ClientGameEvents() {}

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ClientDesignStore.get().syncFromRuntime();
        // t8 通道未创建时为空操作；只有界面/渲染真正请求高清绑定时才会懒创建 GL 纹理数组
        TextureChannelRuntime.tick();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientDesignStore.get().clear();
        StudioUiRuntime.onLogout();
        TextureChannelRuntime.onLogout();
        HdBlockRenderer.onLogout();
    }
}
