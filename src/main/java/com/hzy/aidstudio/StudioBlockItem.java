package com.hzy.aidstudio;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/** Creative/search display follows the runtime material label, falling back to the stable registry name. */
public final class StudioBlockItem extends BlockItem {
    private final int materialSlot;
    private final String variant;

    public StudioBlockItem(Block block, int materialSlot, String variant, Properties properties) {
        super(block, properties);
        this.materialSlot = materialSlot;
        this.variant = variant;
    }

    public int getMaterialSlot() {
        return materialSlot;
    }

    public String getVariant() {
        return variant;
    }

    /** Forge 只在客户端分布（非 data）调用；客户端辅助类负责返回共用 BEWLR 单例。 */
    @Override
    public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
        com.hzy.aidstudio.client.StudioItemClient.accept(consumer);
    }

    @Override
    public Component getName(ItemStack stack) {
        DesignDef def = DesignRuntime.clientDesign("material_" + materialSlot);
        String suffix = switch (variant) {
            case "slab" -> "半砖";
            case "stairs" -> "楼梯";
            default -> "整砖";
        };
        if (def != null) return Component.literal("HiBlock · " + def.label + " · " + suffix);
        return Component.translatable("block.aidstudio.m" + materialSlot + "_" + variant);
    }
}
