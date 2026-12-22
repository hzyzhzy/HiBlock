package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 声明式界面的纯数据模型（不含任何 Minecraft 类型，可在普通 JVM 中测试）。 */
public final class UiModel {
    private UiModel() {}

    public static final class ScreenDef {
        public String title = "";
        public int width = 320;
        public int height = 200;
        public final Theme theme = new Theme();
        public final List<Page> pages = new ArrayList<>();
        public final List<Control> controls = new ArrayList<>();
        public final List<Anim> animations = new ArrayList<>();
        public final Map<String, String> localVars = new LinkedHashMap<>();

        public Page page(String id) {
            if (id == null) return null;
            for (Page p : pages) if (p.id.equals(id)) return p;
            return null;
        }

        public Page firstPage() {
            return pages.isEmpty() ? null : pages.get(0);
        }

        public Control control(String id) {
            if (id == null) return null;
            for (Control c : controls) if (c.id.equals(id)) return c;
            return null;
        }
    }

    public static final class Page {
        public String id = "main";
        public String title = "main";
    }

    public static final class Theme {
        public int bg = 0xF2101420;
        public int panel = 0xFF1B2233;
        public int text = 0xFFE6EDF3;
        public int muted = 0xFF8B98A9;
        public int accent = 0xFF4DA3FF;
        public int border = 0xFF33415C;
        public int danger = 0xFFFF6B6B;
        public int ok = 0xFF3DDC97;
    }

    public static final class Control {
        public String id = "";
        public String type = "label";
        public String page = "";
        public String text = "";
        public String bind = "";
        public String action = "";
        public String value = "";
        /** 非空时只有绑定值为真（非空且不是 0/false）才显示并可点击，用于开合/折叠。 */
        public String visible = "";
        public String image = "";
        public String placeholder = "";
        public String align = "left";
        public String chart = "bar";
        public String hdMaterial = "";
        public boolean hd;
        public float x = 8f;
        public float y = 8f;
        public float w = 80f;
        public float h = 16f;
        public int color;
        public int bg;
        public int border;
        public boolean hasColor;
        public boolean hasBg;
        public boolean hasBorder;
        public double min = 0;
        public double max = 100;
        public boolean hasMin;
        public boolean hasMax;
        public final List<String> items = new ArrayList<>();
        public double[] series;
        public double[] uv;
        public double[] nine;
        public int tw = 16;
        public int th = 16;
        public int maxlen = 32;
        public int rowh = 11;
        public int pad = 4;
        public double dist = 60;
        public double speed = 1;
    }

    public static final class Anim {
        public String type = "";
        public String target = "";
        public String easing = "linear";
        public String dir = "right";
        /** 非空时只有绑定值为真才播放该动画；点击 ui:toggle 可开关。 */
        public String when = "";
        public int duration = 20;
        public int delay = 0;
        /** 0 表示无限循环。 */
        public int repeat = 1;
        public double from = 0;
        public double to = 1;
        public double dist = 12;
        public double speed = 1;
        public double phase = 0;
        public boolean hasFrom;
        public boolean hasTo;
    }
}
