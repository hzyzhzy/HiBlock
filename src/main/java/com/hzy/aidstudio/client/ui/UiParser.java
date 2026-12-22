package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 把 ProgramUiBus 送来的原始屏幕 JSON 解析为 {@link UiModel.ScreenDef}。
 * 未知字段/未知控件类型不会崩：字段取默认值，未知控件在画面上画占位框。
 */
public final class UiParser {
    public static final String SCHEMA = "aidstudio.screen/1";
    public static final int MAX_CONTROLS = 48;
    public static final int MAX_ANIMS = 16;

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.-]{1,24}");
    private static final Pattern PATH = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z0-9_]+){0,2}");
    private static final Pattern RESOURCE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern HD_KEY = Pattern.compile("[A-Za-z0-9_./:#-]{1,64}");
    private static final Pattern LOCAL_VAR = Pattern.compile("[a-z][a-z0-9_]{0,15}");
    private static final Set<String> ALIGN = Set.of("left", "center", "right");
    private static final Set<String> CHARTS = Set.of("bar", "line");
    private static final Set<String> DIRECTIONS = Set.of("left", "right", "up", "down");
    private static final Set<String> EASINGS = Set.of("linear", "in", "out", "inout", "sine");
    private static final Set<String> LOOPING = Set.of("pulse", "breathe", "blink", "marquee", "scanline");

    private UiParser() {}

    public static UiModel.ScreenDef parse(String raw) {
        Object parsed = UiJson.parse(raw);
        if (!(parsed instanceof Map<?, ?>)) throw new UiJson.ParseException("屏幕定义必须是 JSON 对象");
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) parsed;
        UiModel.ScreenDef def = new UiModel.ScreenDef();

        def.title = text(root, "title", "", 160).trim();
        if (def.title.isEmpty()) def.title = "程序界面";
        // 同时接受短名 w/h 与 t9 预设/外部约定使用的 width/height；w/h 优先
        def.width = (int) Math.round(root.containsKey("w")
                ? number(root, "w", 320, 120, 480) : number(root, "width", 320, 120, 480));
        def.height = (int) Math.round(root.containsKey("h")
                ? number(root, "h", 200, 72, 420) : number(root, "height", 200, 72, 420));

        Map<String, Object> theme = map(root, "theme");
        if (theme != null) parseTheme(theme, def.theme);

        parseLocalVars(root, def);

        if (root.get("pages") instanceof List<?> rawPages) {
            for (Object o : rawPages) {
                if (def.pages.size() >= 8) break;
                if (!(o instanceof Map<?, ?> pageMap)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> p = (Map<String, Object>) pageMap;
                String id = text(p, "id", "", 24);
                if (!ID.matcher(id).matches() || def.page(id) != null) continue;
                UiModel.Page page = new UiModel.Page();
                page.id = id;
                page.title = text(p, "title", id, 24);
                if (page.title.isBlank()) page.title = id;
                def.pages.add(page);
            }
        }

        Set<String> usedIds = new HashSet<>();
        if (root.get("controls") instanceof List<?> rawControls) {
            int index = 0;
            for (Object o : rawControls) {
                if (def.controls.size() >= MAX_CONTROLS) break;
                if (!(o instanceof Map<?, ?> controlMap)) {
                    index++;
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> c = (Map<String, Object>) controlMap;
                UiModel.Control control = parseControl(c, index, usedIds);
                def.controls.add(control);
                index++;
            }
        }

        if (def.pages.isEmpty()) {
            LinkedHashSet<String> ids = new LinkedHashSet<>();
            for (UiModel.Control c : def.controls) {
                String page = c.page.isEmpty() ? "main" : c.page;
                if (ID.matcher(page).matches() && ids.size() < 8) ids.add(page);
            }
            if (ids.isEmpty()) ids.add("main");
            boolean first = true;
            for (String id : ids) {
                UiModel.Page p = new UiModel.Page();
                p.id = id;
                p.title = first ? def.title : id;
                def.pages.add(p);
                first = false;
            }
        }
        String firstPage = def.pages.get(0).id;
        for (UiModel.Control c : def.controls) {
            if (c.page.isEmpty() || def.page(c.page) == null) c.page = firstPage;
        }
        parseAnimations(root, def);
        return def;
    }

    private static UiModel.Control parseControl(Map<String, Object> c, int index, Set<String> usedIds) {
        UiModel.Control out = new UiModel.Control();
        String type = text(c, "type", "label", 24).toLowerCase(Locale.ROOT).trim();
        if (type.isEmpty()) type = "label";
        if (type.equals("text")) type = "label";
        out.type = type;

        String id = text(c, "id", "", 24);
        if (!ID.matcher(id).matches()) id = "c" + index;
        String base = id;
        int suffix = 2;
        while (!usedIds.add(id)) {
            String tail = "_" + suffix++;
            id = base.substring(0, Math.min(base.length(), 24 - tail.length())) + tail;
        }
        out.id = id;
        out.page = ID.matcher(text(c, "page", "", 24)).matches() ? text(c, "page", "", 24) : "";

        float defaultW = switch (type) {
            case "image" -> 32f;
            case "label" -> 80f;
            default -> 80f;
        };
        float defaultH = switch (type) {
            case "label" -> 10f;
            case "button", "input" -> 18f;
            case "progress" -> 14f;
            case "list", "chart" -> 64f;
            case "image" -> 32f;
            case "panel" -> 40f;
            default -> 16f;
        };
        out.x = (float) number(c, "x", 8, -200, 600);
        out.y = (float) number(c, "y", 8, -200, 500);
        out.w = (float) number(c, "w", defaultW, 1, 480);
        out.h = (float) number(c, "h", defaultH, 1, 420);
        out.text = text(c, "text", "", 160);
        String bind = text(c, "bind", "", 64).trim();
        if (PATH.matcher(bind).matches()) out.bind = bind;
        out.action = text(c, "action", "", 40).trim();
        out.value = text(c, "value", "", 160);
        String visible = text(c, "visible", "", 64).trim();
        if (PATH.matcher(visible).matches()) out.visible = visible;
        out.placeholder = text(c, "placeholder", "", 48);
        String align = text(c, "align", "left", 8).toLowerCase(Locale.ROOT);
        if (ALIGN.contains(align)) out.align = align;
        String chart = text(c, "chart", "bar", 8).toLowerCase(Locale.ROOT);
        if (CHARTS.contains(chart)) out.chart = chart;

        Integer color = color(c, "color");
        if (color != null) {
            out.color = color;
            out.hasColor = true;
        }
        Integer bg = color(c, "bg");
        if (bg != null) {
            out.bg = bg;
            out.hasBg = true;
        }
        Integer border = color(c, "border");
        if (border != null) {
            out.border = border;
            out.hasBorder = true;
        }

        if (c.containsKey("min")) {
            out.min = number(c, "min", 0, -1e6, 1e6);
            out.hasMin = true;
        }
        if (c.containsKey("max")) {
            out.max = number(c, "max", 100, -1e6, 1e6);
            out.hasMax = true;
        }
        out.tw = (int) Math.round(number(c, "tw", 16, 1, 1024));
        out.th = (int) Math.round(number(c, "th", 16, 1, 1024));
        out.maxlen = (int) Math.round(number(c, "maxlen", 32, 1, 160));
        out.rowh = (int) Math.round(number(c, "rowh", 11, 8, 24));
        out.pad = (int) Math.round(number(c, "pad", 4, 0, 16));
        out.dist = number(c, "dist", 60, 0, 200);
        out.speed = number(c, "speed", 1, 0.1, 8);

        if (c.get("items") instanceof List<?> list) {
            for (Object item : list) {
                if (out.items.size() >= 24) break;
                if (item instanceof String s) out.items.add(clip(s, 48));
                else if (item instanceof Double d) out.items.add(formatNumber(d));
            }
        } else if (c.get("items") instanceof String s) {
            for (String part : s.split("[,\\n]")) {
                if (out.items.size() >= 24) break;
                String t = part.trim();
                if (!t.isEmpty()) out.items.add(clip(t, 48));
            }
        }
        out.series = numbers(c, "series", -1e9, 1e9);
        out.uv = numbers(c, "uv", 0, 1);
        if (out.uv != null && out.uv.length != 4) out.uv = null;
        out.nine = numbers(c, "nine", 0, 0.45);
        if (out.nine != null && out.nine.length != 4) out.nine = null;

        String image = text(c, "image", "", 120).trim();
        if (image.startsWith("hd:")) {
            String key = image.substring(3);
            if (HD_KEY.matcher(key).matches()) {
                out.hd = true;
                out.hdMaterial = key;
                out.image = image;
            }
        } else if (RESOURCE.matcher(image).matches() && !image.contains("://")) {
            out.image = image;
        }
        return out;
    }

    private static void parseTheme(Map<String, Object> theme, UiModel.Theme out) {
        Integer v;
        if ((v = color(theme, "bg")) != null) out.bg = v;
        if ((v = color(theme, "panel")) != null) out.panel = v;
        if ((v = color(theme, "text")) != null) out.text = v;
        if ((v = color(theme, "muted")) != null) out.muted = v;
        if ((v = color(theme, "accent")) != null) out.accent = v;
        if ((v = color(theme, "border")) != null) out.border = v;
        if ((v = color(theme, "danger")) != null) out.danger = v;
        if ((v = color(theme, "ok")) != null) out.ok = v;
    }

    private static void parseLocalVars(Map<String, Object> root, UiModel.ScreenDef def) {
        Map<String, Object> vars = map(root, "vars");
        if (vars == null) return;
        for (Map.Entry<String, Object> e : vars.entrySet()) {
            if (def.localVars.size() >= 16) break;
            if (!LOCAL_VAR.matcher(e.getKey()).matches()) continue;
            Object v = e.getValue();
            if (v instanceof String s) def.localVars.put(e.getKey(), clip(s, 160));
            else if (v instanceof Double d) def.localVars.put(e.getKey(), formatNumber(d));
            else if (v instanceof Boolean b) def.localVars.put(e.getKey(), b ? "1" : "0");
        }
    }

    private static void parseAnimations(Map<String, Object> root, UiModel.ScreenDef def) {
        if (!(root.get("animations") instanceof List<?> list)) return;
        for (Object o : list) {
            if (def.animations.size() >= MAX_ANIMS) break;
            if (!(o instanceof Map<?, ?> animMap)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> a = (Map<String, Object>) animMap;
            String type = text(a, "type", "", 16).toLowerCase(Locale.ROOT);
            boolean known = switch (type) {
                case "pulse", "breathe", "blink", "fade", "slide", "typewriter", "marquee", "scanline" -> true;
                default -> false;
            };
            if (!known) continue;
            String target = text(a, "target", "*", 24);
            if (target.isEmpty()) target = "*";
            if (!"*".equals(target) && !"screen".equals(target) && def.control(target) == null) continue;
            UiModel.Anim anim = new UiModel.Anim();
            anim.type = type;
            anim.target = target;
            anim.duration = (int) Math.round(number(a, "duration", 20, 1, 400));
            anim.delay = (int) Math.round(number(a, "delay", 0, 0, 400));
            anim.repeat = LOOPING.contains(type) ? 0 : 1;
            if (a.containsKey("repeat")) anim.repeat = (int) Math.round(number(a, "repeat", anim.repeat, 0, 1000));
            String easing = text(a, "easing", "", 8).toLowerCase(Locale.ROOT);
            if (EASINGS.contains(easing)) anim.easing = easing;
            else anim.easing = (LOOPING.contains(type)) ? "sine" : ("slide".equals(type) ? "out" : "linear");
            String dir = text(a, "dir", "right", 8).toLowerCase(Locale.ROOT);
            if (DIRECTIONS.contains(dir)) anim.dir = dir;
            String when = text(a, "when", "", 64).trim();
            if (PATH.matcher(when).matches()) anim.when = when;
            if (a.containsKey("from")) {
                anim.from = number(a, "from", 0, -1e6, 1e6);
                anim.hasFrom = true;
            }
            if (a.containsKey("to")) {
                anim.to = number(a, "to", 1, -1e6, 1e6);
                anim.hasTo = true;
            }
            anim.dist = number(a, "dist", 12, 0, 200);
            anim.speed = number(a, "speed", 1, 0.1, 8);
            anim.phase = number(a, "phase", 0, 0, 1);
            def.animations.add(anim);
        }
    }

    // ----- typed getters -----

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> obj, String key) {
        Object v = obj.get(key);
        return v instanceof Map<?, ?> ? (Map<String, Object>) v : null;
    }

    private static String text(Map<String, Object> obj, String key, String fallback, int maxLen) {
        Object v = obj.get(key);
        if (v instanceof String s) return clip(s, maxLen);
        if (v instanceof Double d) return formatNumber(d);
        if (v instanceof Boolean b) return b ? "1" : "0";
        return fallback;
    }

    private static double number(Map<String, Object> obj, String key, double fallback, double min, double max) {
        Object v = obj.get(key);
        if (!(v instanceof Double d) || !Double.isFinite(d)) return fallback;
        return Math.max(min, Math.min(max, d));
    }

    private static Integer color(Map<String, Object> obj, String key) {
        Object v = obj.get(key);
        if (!(v instanceof String s)) return null;
        s = s.trim();
        if (!s.startsWith("#")) return null;
        String hex = s.substring(1);
        if (!hex.matches("[0-9a-fA-F]{6}|[0-9a-fA-F]{8}")) return null;
        try {
            long value = Long.parseLong(hex, 16);
            if (hex.length() == 6) value |= 0xFF000000L;
            return (int) value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static double[] numbers(Map<String, Object> obj, String key, double min, double max) {
        Object v = obj.get(key);
        if (v instanceof List<?> list) {
            if (list.isEmpty() || list.size() > 32) return null;
            double[] out = new double[list.size()];
            for (int i = 0; i < out.length; i++) {
                if (!(list.get(i) instanceof Double d) || !Double.isFinite(d)) return null;
                out[i] = Math.max(min, Math.min(max, d));
            }
            return out;
        }
        if (v instanceof String s && !s.isBlank()) {
            String[] parts = s.split("[,\\s]+");
            if (parts.length > 32) return null;
            List<Double> values = new ArrayList<>();
            for (String part : parts) {
                if (part.isEmpty()) continue;
                try {
                    double d = Double.parseDouble(part);
                    if (!Double.isFinite(d)) return null;
                    values.add(Math.max(min, Math.min(max, d)));
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            if (values.isEmpty()) return null;
            double[] out = new double[values.size()];
            for (int i = 0; i < out.length; i++) out[i] = values.get(i);
            return out;
        }
        return null;
    }

    static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    static String formatNumber(double d) {
        if (Math.rint(d) == d && Math.abs(d) < 1e15) return Long.toString((long) d);
        String s = String.format(Locale.ROOT, "%.2f", d);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
