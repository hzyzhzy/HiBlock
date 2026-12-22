package com.hzy.aidstudio.program;

import java.util.List;

/** Registers the fixed server-side action whitelist. Hosts enforce registries and world permissions. */
public final class BuiltinActions {
    private static boolean installed = false;

    private BuiltinActions() {
    }

    public static synchronized void install() {
        if (installed) return;
        ActionRegistry.register("message", 1, (ctx, args) -> {
            String text = string(args, 0, "message");
            if (text.isBlank()) throw new ProgramException("message 文本不能为空");
            ctx.host.message(ctx, text);
        });
        ActionRegistry.register("title", 2, (ctx, args) -> {
            String title = boundedString(args, 0, 64, "title");
            String subtitle = boundedString(args, 1, 64, "subtitle");
            if (title.isBlank() && subtitle.isBlank()) throw new ProgramException("title 与 subtitle 不能同时为空");
            ctx.host.title(ctx, title, subtitle);
        });
        ActionRegistry.register("sound", 3, (ctx, args) -> {
            String soundId = resource(args, 0, "sound");
            float volume = (float) decimal(args, 1, 0.05, 4.0, "sound volume");
            float pitch = (float) decimal(args, 2, 0.5, 2.0, "sound pitch");
            ctx.host.sound(ctx, soundId, volume, pitch);
        });
        ActionRegistry.register("particle", 5, (ctx, args) -> {
            String particleId = resource(args, 0, "particle");
            int count = integer(args, 1, 1, 64, "particle count");
            double dx = decimal(args, 2, -4.0, 4.0, "particle spread");
            double dy = decimal(args, 3, -4.0, 4.0, "particle spread");
            double dz = decimal(args, 4, -4.0, 4.0, "particle spread");
            ctx.host.particle(ctx, particleId, count, dx, dy, dz);
        });
        ActionRegistry.register("open_ui", 1, (ctx, args) -> {
            String uiId = string(args, 0, "uiId");
            if (!uiId.matches(ProgramLimits.UI_ID_PATTERN)) throw new ProgramException("open_ui 的 uiId 须匹配 " + ProgramLimits.UI_ID_PATTERN);
            ctx.host.openUi(ctx, uiId);
        });
        ActionRegistry.register("refresh_ui", 0, (ctx, args) -> ctx.host.refreshUi(ctx));
        ActionRegistry.register("close_ui", 0, (ctx, args) -> ctx.host.closeUi(ctx));
        ActionRegistry.register("place_own", 4, (ctx, args) -> {
            String designRef = designRef(args);
            int[] offset = localOffset(args, 1);
            if (!ctx.host.placeOwn(ctx, designRef, offset[0], offset[1], offset[2])) {
                throw new ProgramException("place_own 被宿主拒绝（可能目标非空气、未定义、边界/区块/权限不满足）");
            }
        });
        ActionRegistry.register("set_own_block", 4, (ctx, args) -> {
            String designRef = designRef(args);
            int[] offset = localOffset(args, 1);
            if (!ctx.host.setOwnBlock(ctx, designRef, offset[0], offset[1], offset[2])) {
                throw new ProgramException("set_own_block 被宿主拒绝（只能有限范围内替换本程序实例自己的标准方块）");
            }
        });
        ActionRegistry.register("launch_projectile", 4, (ctx, args) -> {
            String entityType = resource(args, 0, "entityType");
            double vx = decimal(args, 1, -2.5, 2.5, "velocity x");
            double vy = decimal(args, 2, -2.5, 2.5, "velocity y");
            double vz = decimal(args, 3, -2.5, 2.5, "velocity z");
            if (vx * vx + vy * vy + vz * vz > 16.0) throw new ProgramException("发射速度过大（模长上限 4）");
            if (!ctx.host.launchProjectile(ctx, entityType, vx, vy, vz)) {
                throw new ProgramException("launch_projectile 被宿主拒绝（只允许已注册的发射物白名单）");
            }
        });
        installed = true;
    }

    private static Value arg(List<Value> args, int index, String what) {
        if (index < 0 || index >= args.size()) throw new ProgramException(what + " 缺少参数 #" + index);
        return args.get(index);
    }

    private static String string(List<Value> args, int index, String what) {
        Value value = arg(args, index, what);
        if (!value.isString()) throw new ProgramException(what + " 需要字符串参数");
        return value.text();
    }

    private static String boundedString(List<Value> args, int index, int max, String what) {
        String value = string(args, index, what);
        if (value.length() > max) throw new ProgramException(what + " 超过 " + max + " 字符");
        return value;
    }

    private static String resource(List<Value> args, int index, String what) {
        String value = string(args, index, what);
        if (value.length() > 96 || !value.matches(ProgramLimits.RESOURCE_PATTERN)) {
            throw new ProgramException(what + " 须为资源标识，例如 minecraft:block.bell.use");
        }
        return value;
    }

    private static long longArg(List<Value> args, int index, String what) {
        Value value = arg(args, index, what);
        if (value.isString()) throw new ProgramException(what + " 需要整数参数");
        return value.number();
    }

    private static int integer(List<Value> args, int index, int min, int max, String what) {
        long value = longArg(args, index, what);
        if (value < min || value > max) throw new ProgramException(what + " 超出范围 [" + min + ", " + max + "]");
        return (int) value;
    }

    private static double decimal(List<Value> args, int index, double min, double max, String what) {
        Value value = arg(args, index, what);
        if (value.isString()) throw new ProgramException(what + " 需要数值参数");
        double result = value.number();
        if (result < min || result > max) throw new ProgramException(what + " 超出范围 [" + min + ", " + max + "]");
        return result;
    }

    private static String designRef(List<Value> args) {
        String ref = string(args, 0, "designRef");
        if (ref.length() > 48 || !ref.matches("[a-z][a-z0-9_]{1,31}(?::(?:full|slab|stairs))?")) {
            throw new ProgramException("designRef 须为设计 id，或 material_N:full|slab|stairs");
        }
        return ref;
    }

    private static int[] localOffset(List<Value> args, int first) {
        int dx = integer(args, first, -2, 2, "dx");
        int dy = integer(args, first + 1, -2, 2, "dy");
        int dz = integer(args, first + 2, -2, 2, "dz");
        int squared = dx * dx + dy * dy + dz * dz;
        if (squared < 1 || squared > 8) throw new ProgramException("局部偏移必须在半径 2 内且不能指向自身（1 ≤ dx²+dy²+dz² ≤ 8）");
        return new int[]{dx, dy, dz};
    }
}
