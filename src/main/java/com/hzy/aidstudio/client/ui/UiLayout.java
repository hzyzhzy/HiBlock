package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.List;

/** 纯几何辅助：九宫格切片（目标矩形 + 源 UV 子矩形）计算。 */
public final class UiLayout {
    private UiLayout() {}

    public static final class Rect {
        public final float x;
        public final float y;
        public final float w;
        public final float h;
        public final float u0;
        public final float v0;
        public final float u1;
        public final float v1;

        Rect(float x, float y, float w, float h, float u0, float v0, float u1, float v1) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.u0 = u0;
            this.v0 = v0;
            this.u1 = u1;
            this.v1 = v1;
        }
    }

    /**
     * 九个切片：角固定、边与中心拉伸。margins = {left, top, right, bottom} 为源图比例（0..0.45）。
     * 当目标尺寸小于边距和时自动压缩边距以免重叠。
     */
    public static List<Rect> nineSlice(float x, float y, float w, float h, double[] margins, double[] uv) {
        if (margins == null || margins.length != 4 || w <= 0 || h <= 0) return List.of();
        double u0 = uv != null && uv.length == 4 ? uv[0] : 0.0;
        double v0 = uv != null && uv.length == 4 ? uv[1] : 0.0;
        double u1 = uv != null && uv.length == 4 ? uv[2] : 1.0;
        double v1 = uv != null && uv.length == 4 ? uv[3] : 1.0;
        if (u1 <= u0 || v1 <= v0) return List.of();
        float l = (float) margin(margins[0], w);
        float r = (float) margin(margins[2], w);
        if (l + r > w) {
            float k = w / (l + r);
            l *= k;
            r *= k;
        }
        float t = (float) margin(margins[1], h);
        float b = (float) margin(margins[3], h);
        if (t + b > h) {
            float k = h / (t + b);
            t *= k;
            b *= k;
        }
        float[] xs = {x, x + l, x + w - r, x + w};
        float[] ys = {y, y + t, y + h - b, y + h};
        // 源 UV 边界按同一比例切分（用原始比例，不随目标尺寸压缩而变）
        double sl = clamp01(margins[0]), sr = clamp01(margins[2]);
        double st = clamp01(margins[1]), sb = clamp01(margins[3]);
        if (sl + sr > 0.98) {
            double k = 0.98 / (sl + sr);
            sl *= k;
            sr *= k;
        }
        if (st + sb > 0.98) {
            double k = 0.98 / (st + sb);
            st *= k;
            sb *= k;
        }
        double du = u1 - u0, dv = v1 - v0;
        double[] us = {u0, u0 + du * sl, u1 - du * sr, u1};
        double[] vs = {v0, v0 + dv * st, v1 - dv * sb, v1};
        List<Rect> out = new ArrayList<>(9);
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                float rw = xs[col + 1] - xs[col];
                float rh = ys[row + 1] - ys[row];
                if (rw <= 0f || rh <= 0f) continue;
                out.add(new Rect(xs[col], ys[row], rw, rh,
                        (float) us[col], (float) vs[row], (float) us[col + 1], (float) vs[row + 1]));
            }
        }
        return out;
    }

    private static double margin(double value, float total) {
        if (!(value > 0)) return 0;
        return Math.min(0.45, value) * total;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1);
    }
}
