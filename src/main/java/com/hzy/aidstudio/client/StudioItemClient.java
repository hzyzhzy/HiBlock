package com.hzy.aidstudio.client;

import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

import java.util.function.Consumer;

/**
 * Forge IClientItemExtensions 桥（仅客户端加载）：所有 StudioBlockItem 共用同一份扩展与同一个 BEWLR 单例，
 * 不按物品创建渲染器/纹理。StudioBlockItem.initializeClient 在客户端分布才调用这里的 accept。
 */
public final class StudioItemClient {
    private static final IClientItemExtensions EXTENSIONS = new IClientItemExtensions() {
        @Override
        public BlockEntityWithoutLevelRenderer getCustomRenderer() {
            return StudioItemRenderer.instance();
        }
    };

    private StudioItemClient() {}

    public static void accept(Consumer<IClientItemExtensions> consumer) {
        consumer.accept(EXTENSIONS);
    }
}
