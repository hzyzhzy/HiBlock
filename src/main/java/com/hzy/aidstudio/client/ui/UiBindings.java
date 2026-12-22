package com.hzy.aidstudio.client.ui;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 绑定解析：只支持 "变量名" / "state.x" / "local.x" / 固定白名单的只读数据路径，
 * 再加 {path} 文本模板。没有算术、函数调用或任何求值，解析不了的路径显示 "?"。
 */
public final class UiBindings {
    private UiBindings() {}

    public static final Set<String> DATA_PATHS = Set.of(
            "player.name", "player.hp", "player.max_hp", "player.absorption", "player.hunger",
            "player.saturation", "player.armor", "player.air", "player.max_air",
            "player.x", "player.y", "player.z", "player.yaw", "player.pitch",
            "player.xp_level", "player.xp_progress", "player.gamemode", "player.dimension",
            "player.facing", "player.sprinting", "player.sneaking", "player.swimming",
            "player.flying", "player.on_ground",
            "world.time", "world.day", "world.rain", "world.thunder", "world.dimension", "world.light",
            "inv.items", "inv.empty", "inv.slot", "inv.held", "inv.held_count",
            "ui.program", "ui.id", "ui.revision"
    );

    private static final Pattern PATH = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z0-9_]+){0,2}");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z][a-z0-9_.]{0,47})\\}");

    public static boolean isValidPath(String expr) {
        return expr != null && PATH.matcher(expr.trim()).matches();
    }

    public static String resolve(String expr, Map<String, String> state, Map<String, String> local,
                                 UiDataSnapshot data, String programId, String uiId, long revision) {
        if (expr == null) return null;
        String path = expr.trim();
        if (!PATH.matcher(path).matches()) return null;

        if (path.startsWith("local.")) return local != null ? local.get(path.substring(6)) : null;
        if (path.startsWith("ui.")) {
            return switch (path) {
                case "ui.program" -> programId;
                case "ui.id" -> uiId;
                case "ui.revision" -> Long.toString(revision);
                default -> null;
            };
        }
        boolean dataPath = path.startsWith("player.") || path.startsWith("world.")
                || path.startsWith("inv.");
        if (!dataPath) {
            String name = path.startsWith("state.") ? path.substring(6) : path;
            if (state != null && state.containsKey(name)) return state.get(name);
            if (local != null && local.containsKey(name)) return local.get(name);
            if (path.startsWith("state.")) return null;
        }
        if (!DATA_PATHS.contains(path)) return null;
        return data == null ? null : data.get(path);
    }

    public static String template(String text, Map<String, String> state, Map<String, String> local,
                                  UiDataSnapshot data, String programId, String uiId, long revision) {
        if (text == null || text.isEmpty() || text.indexOf('{') < 0) return text == null ? "" : text;
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find() && sb.length() < 512) {
            sb.append(text, last, m.start());
            String value = resolve(m.group(1), state, local, data, programId, uiId, revision);
            sb.append(value != null ? value : "?");
            last = m.end();
        }
        sb.append(text, last, text.length());
        return UiParser.clip(sb.toString(), 240);
    }

    public static Double asDouble(String value) {
        if (value == null) return null;
        try {
            double d = Double.parseDouble(value.trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String formatNumber(double d) {
        if (!Double.isFinite(d)) return "?";
        if (Math.rint(d) == d && Math.abs(d) < 1e15) return Long.toString((long) d);
        String s = String.format(Locale.ROOT, "%.2f", d);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
