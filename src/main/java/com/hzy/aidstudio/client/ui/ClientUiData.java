package com.hzy.aidstudio.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;

/**
 * 客户端只读数据源：每次 get 都现读本地玩家/世界，不缓存玩家对象。
 * 只实现 {@link UiBindings#DATA_PATHS} 中固定的路径；其余一律返回 null。
 */
public final class ClientUiData implements UiDataSnapshot {
    @Override
    public String get(String path) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return null;
        Level level = player.level();
        Inventory inv = player.getInventory();
        return switch (path) {
            case "player.name" -> player.getGameProfile().getName();
            case "player.hp" -> num(player.getHealth());
            case "player.max_hp" -> num(player.getMaxHealth());
            case "player.absorption" -> num(player.getAbsorptionAmount());
            case "player.hunger" -> Integer.toString(player.getFoodData().getFoodLevel());
            case "player.saturation" -> num(player.getFoodData().getSaturationLevel());
            case "player.armor" -> Integer.toString(player.getArmorValue());
            case "player.air" -> Integer.toString(player.getAirSupply());
            case "player.max_air" -> Integer.toString(player.getMaxAirSupply());
            case "player.x" -> num(player.getX());
            case "player.y" -> num(player.getY());
            case "player.z" -> num(player.getZ());
            case "player.yaw" -> num(player.getYRot());
            case "player.pitch" -> num(player.getXRot());
            case "player.xp_level" -> Integer.toString(player.experienceLevel);
            case "player.xp_progress" -> num(player.experienceProgress);
            case "player.gamemode" -> gamemode(player);
            case "player.dimension" -> level.dimension().location().toString();
            case "player.facing" -> player.getDirection().getName();
            case "player.sprinting" -> bool(player.isSprinting());
            case "player.sneaking" -> bool(player.isCrouching());
            case "player.swimming" -> bool(player.isSwimming());
            case "player.flying" -> bool(player.getAbilities().flying);
            case "player.on_ground" -> bool(player.onGround());
            case "world.time" -> Long.toString(Math.floorMod(level.getDayTime(), 24000L));
            case "world.day" -> Long.toString(Math.floorDiv(level.getDayTime(), 24000L));
            case "world.rain" -> percent(level.getRainLevel(1.0F));
            case "world.thunder" -> percent(level.getThunderLevel(1.0F));
            case "world.dimension" -> level.dimension().location().toString();
            case "world.light" -> Integer.toString(level.getBrightness(LightLayer.BLOCK, player.blockPosition()));
            case "inv.items" -> {
                int total = 0;
                for (int i = 0; i < inv.getContainerSize(); i++) total += inv.getItem(i).getCount();
                yield Integer.toString(total);
            }
            case "inv.empty" -> {
                int empty = 0;
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).isEmpty()) empty++;
                yield Integer.toString(empty);
            }
            case "inv.slot" -> Integer.toString(inv.selected);
            case "inv.held" -> {
                ItemStack held = inv.getItem(inv.selected);
                yield held.isEmpty() ? "" : held.getHoverName().getString();
            }
            case "inv.held_count" -> Integer.toString(inv.getItem(inv.selected).getCount());
            default -> null;
        };
    }

    private static String num(double value) {
        if (!Double.isFinite(value)) return "0";
        return UiBindings.formatNumber(value);
    }

    private static String bool(boolean value) {
        return value ? "true" : "false";
    }

    private static String percent(float value) {
        int pct = Math.round(Math.max(0f, Math.min(1f, value)) * 100f);
        return Integer.toString(pct);
    }

    private static String gamemode(LocalPlayer player) {
        if (player.isCreative()) return "creative";
        if (player.isSpectator()) return "spectator";
        return "survival";
    }

}
