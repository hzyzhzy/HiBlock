package com.hzy.aidstudio.client.ui;

import java.util.List;

/**
 * 时间函数动画：tick 是界面打开后的客户端 tick 数（20/s）。所有动画都是时间的纯函数，
 * 无状态、可重放，也能在普通 JVM 里测试。
 */
public final class UiAnimation {
    private UiAnimation() {}

    public static final class Effect {
        public float alpha = 1f;
        public float dx = 0f;
        public float dy = 0f;
        public float bright = 1f;
        /** 文本可见比例（typewriter 用它截断文本）。 */
        public float reveal = 1f;
        /** 只在控件框内水平滚动的文本位移（marquee 用，不移动控件命中和边框）。 */
        public float textDx = 0f;
    }

    public static Effect evaluate(List<UiModel.Anim> animations, String controlId, int tick) {
        Effect out = new Effect();
        if (animations == null || animations.isEmpty()) return out;
        for (UiModel.Anim anim : animations) {
            if (!"*".equals(anim.target) && !anim.target.equals(controlId)) continue;
            apply(out, anim, tick);
        }
        out.alpha = clamp(out.alpha, 0f, 1f);
        out.bright = clamp(out.bright, 0f, 1f);
        out.reveal = clamp(out.reveal, 0f, 1f);
        return out;
    }

    private static void apply(Effect eff, UiModel.Anim anim, int tick) {
        int elapsed = tick - anim.delay;
        if (elapsed < 0) return;
        int duration = Math.max(1, anim.duration);
        long total = anim.repeat == 0 ? Long.MAX_VALUE : (long) duration * anim.repeat;
        boolean finished = anim.repeat != 0 && elapsed >= total;
        double raw = anim.repeat == 0 ? (elapsed % duration) / (double) duration
                : finished ? 1.0 : (elapsed % duration) / (double) duration;
        double eased = ease(raw, anim.easing);

        switch (anim.type) {
            case "pulse" -> {
                double wave = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * (raw + anim.phase));
                eff.alpha *= (float) (0.55 + 0.45 * wave);
            }
            case "blink" -> eff.alpha *= raw < 0.5 ? 1f : 0.35f;
            case "breathe" -> {
                double wave = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * (raw + anim.phase));
                eff.alpha *= (float) (0.70 + 0.30 * wave);
            }
            case "fade" -> {
                double from = anim.hasFrom ? anim.from : 0.0;
                double to = anim.hasTo ? anim.to : 1.0;
                eff.alpha *= (float) clamp(from + (to - from) * eased, 0.0, 1.0);
            }
            case "slide" -> {
                double value;
                if (anim.hasFrom || anim.hasTo) {
                    double from = anim.hasFrom ? anim.from : 0.0;
                    double to = anim.hasTo ? anim.to : 0.0;
                    value = from + (to - from) * eased;
                } else {
                    // 入场：从位移 dist 缓动回 0
                    value = anim.dist * (1.0 - eased);
                }
                switch (anim.dir) {
                    case "left" -> eff.dx -= (float) value;
                    case "right" -> eff.dx += (float) value;
                    case "up" -> eff.dy -= (float) value;
                    default -> eff.dy += (float) value;
                }
            }
            case "typewriter" -> eff.reveal = Math.min(eff.reveal, (float) clamp(finished ? 1.0 : raw, 0.0, 1.0));
            case "marquee" -> {
                double span = Math.max(8.0, anim.dist);
                double advance = (Math.min(elapsed, finished ? (double) total : (double) elapsed)) * anim.speed;
                eff.textDx -= (float) (advance % span);
            }
            // scanline 是整屏叠加层，由 Screen 用 tick 直接画，不修饰单个控件
            case "scanline" -> {
            }
            default -> {
            }
        }
    }

    static double ease(double p, String easing) {
        double x = clamp(p, 0.0, 1.0);
        if (easing == null) return x;
        return switch (easing) {
            case "in" -> x * x;
            case "out" -> 1.0 - (1.0 - x) * (1.0 - x);
            case "inout" -> x < 0.5 ? 2 * x * x : 1.0 - Math.pow(-2 * x + 2, 2) / 2.0;
            case "sine" -> 0.5 - 0.5 * Math.cos(Math.PI * x);
            default -> x;
        };
    }

    private static double clamp(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }

    private static float clamp(float v, float min, float max) {
        return v < min ? min : Math.min(v, max);
    }
}
