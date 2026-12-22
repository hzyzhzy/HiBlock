package com.hzy.aidstudio.client.ui;

import com.hzy.aidstudio.Net;
import com.hzy.aidstudio.ProgramUiBus;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Minecraft Screen 外壳：把渲染与输入委托给纯逻辑 {@link UiController}。
 * 普通控件用 GuiGraphics 画矩形/文本/原版资源图；{@code image:"hd:..."} 走 {@link HdTexturePainter}
 * 的 t8 独立纹理数组通道，不注册默认图集。解析失败时显示可读的错误面板，ESC 可关，绝不崩溃。
 */
public final class StudioProgramScreen extends Screen {
    private static final int BACKDROP = 0x99000000;
    private static final int TEXT_DARK = 0xFF0A111A;

    private final ProgramUiBus.Open open;
    private final UiController controller;
    private int originX;
    private int originY;
    private float scale = 1f;
    private String lastRaw;

    public StudioProgramScreen(ProgramUiBus.Open open) {
        super(Component.literal("AID Studio " + open.uiId()));
        this.open = open;
        this.controller = new UiController(new UiController.EventSink() {
            @Override
            public void sendEvent(String control, String action, String value) {
                Net.sendUiEvent(open.pos(), open.uiId(), control, action, value);
            }

            @Override
            public void closeRequested() {
                StudioUiRuntime.closeFromUi(StudioProgramScreen.this);
            }
        });
        this.controller.setData(new ClientUiData());
        String raw = ProgramUiBus.findScreen(open.programId(), open.uiId());
        this.lastRaw = raw;
        this.controller.load(raw, open.state(), open.programRevision(), open.programId(), open.uiId(),
                open.designId(), open.pos().toShortString());
    }

    boolean matches(BlockPos pos, String uiId) {
        return open.pos().equals(pos) && open.uiId().equals(uiId);
    }

    boolean matches(BlockPos pos, String uiId, String programId) {
        return matches(pos, uiId) && open.programId().equals(programId);
    }

    void refresh(long revision, Map<String, String> state) {
        String raw = ProgramUiBus.findScreen(open.programId(), open.uiId());
        if (raw == null) raw = lastRaw;
        lastRaw = raw;
        controller.refreshState(revision, raw, state);
    }

    UiController controllerForTests() {
        return controller;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        controller.tick();
    }

    @Override
    public void removed() {
        super.removed();
        StudioUiRuntime.screenRemoved(this);
    }

    @Override
    public void onClose() {
        StudioUiRuntime.screenClosed(this);
        super.onClose();
    }

    private void updateLayout() {
        UiModel.ScreenDef def = controller.screen();
        int cw = def != null ? def.width : 320;
        int ch = def != null ? def.height : 96;
        float fitW = (this.width - 8f) / cw;
        float fitH = (this.height - 8f) / ch;
        scale = Math.max(0.25f, Math.min(1f, Math.min(fitW, fitH)));
        int sw = Math.round(cw * scale);
        int sh = Math.round(ch * scale);
        originX = Math.max(0, (this.width - sw) / 2);
        originY = Math.max(0, (this.height - sh) / 2);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        updateLayout();
        g.fill(0, 0, this.width, this.height, BACKDROP);
        UiModel.ScreenDef def = controller.screen();
        if (def == null) {
            drawError(g);
            return;
        }
        UiModel.Theme t = def.theme;
        int cw = Math.max(1, Math.round(def.width * scale));
        int ch = Math.max(1, Math.round(def.height * scale));
        g.fill(originX - 1, originY - 1, originX + cw + 1, originY + ch + 1, t.border);
        g.fill(originX, originY, originX + cw, originY + ch, t.bg);
        String title = clipWidth(def.title, cw - 12);
        g.drawString(font, title, originX + 6, originY + Math.max(3, Math.round(5 * scale)), t.text, false);
        drawTabs(g, def);
        float mouseCx = (mouseX - originX) / scale;
        float mouseCy = (mouseY - originY) / scale;
        for (UiModel.Control c : controller.visibleControls()) {
            UiAnimation.Effect eff = controller.effectFor(c);
            drawControl(g, def, c, eff, mouseCx, mouseCy);
        }
        drawScanline(g, def, originX, originY, cw, ch);
    }

    /** 屏幕级 scanline 动画：在画布内上下移动的一条半透明亮线（20 Hz tick 驱动）。 */
    private void drawScanline(GuiGraphics g, UiModel.ScreenDef def, int ox, int oy, int cw, int ch) {
        for (UiModel.Anim a : def.animations) {
            if (!"scanline".equals(a.type) || !("screen".equals(a.target) || "*".equals(a.target))) continue;
            int elapsed = controller.ticks() - a.delay;
            if (elapsed < 0 || ch <= 0) continue;
            int period = Math.max(1, a.duration);
            long total = a.repeat == 0 ? Long.MAX_VALUE : (long) period * a.repeat;
            if (a.repeat != 0 && elapsed >= total) continue;
            float phase = (float) ((elapsed % period) / (double) period);
            int y = oy + Math.min(ch - 1, Math.round(phase * (ch - 1)));
            g.fill(ox, y, ox + cw, y + 1, 0x3358A6FF);
            if (y + 1 < oy + ch) g.fill(ox, y + 1, ox + cw, Math.min(oy + ch, y + 3), 0x1458A6FF);
        }
    }

    // ----- tabs -----

    private List<int[]> tabRects(UiModel.ScreenDef def) {
        List<int[]> out = new ArrayList<>();
        if (def.pages.size() <= 1) return out;
        int tx = originX + 6;
        int ty = originY + Math.round(17 * scale);
        for (int i = 0; i < def.pages.size(); i++) {
            String label = def.pages.get(i).title;
            int tw = Math.max(24, font.width(label) + 8);
            out.add(new int[]{tx, ty, tx + tw, ty + 13, i});
            tx += tw + 3;
        }
        return out;
    }

    private void drawTabs(GuiGraphics g, UiModel.ScreenDef def) {
        UiModel.Theme t = def.theme;
        for (int[] r : tabRects(def)) {
            UiModel.Page page = def.pages.get(r[4]);
            boolean active = page.id.equals(controller.activePage());
            g.fill(r[0], r[1], r[2], r[3], active ? t.accent : t.panel);
            g.drawString(font, page.title, r[0] + 4, r[1] + 2, active ? TEXT_DARK : t.text, false);
        }
    }

    private int tabAt(UiModel.ScreenDef def, double mouseX, double mouseY) {
        for (int[] r : tabRects(def)) {
            if (mouseX >= r[0] && mouseX < r[2] && mouseY >= r[1] && mouseY < r[3]) return r[4];
        }
        return -1;
    }

    // ----- controls -----

    private void drawControl(GuiGraphics g, UiModel.ScreenDef def, UiModel.Control c, UiAnimation.Effect eff,
                             float mouseCx, float mouseCy) {
        UiModel.Theme t = def.theme;
        int ax = originX + Math.round((c.x + eff.dx) * scale);
        int ay = originY + Math.round((c.y + eff.dy) * scale);
        int aw = Math.max(1, Math.round(c.w * scale));
        int ah = Math.max(1, Math.round(c.h * scale));
        float alpha = eff.alpha;
        switch (c.type) {
            case "panel" -> {
                int bg = c.hasBg ? c.bg : t.panel;
                int bd = c.hasBorder ? c.border : t.border;
                box(g, ax, ay, aw, ah, fade(bg, alpha, eff.bright), fade(bd, alpha, eff.bright));
                if (!c.text.isEmpty()) {
                    String s = clipWidth(controller.template(c.text), Math.max(4, aw - 2 * c.pad));
                    g.drawString(font, s, ax + c.pad, ay + c.pad,
                            fade(c.hasColor ? c.color : t.muted, alpha, eff.bright), false);
                }
            }
            case "label" -> {
                String s = controller.display(c);
                if (s.isEmpty() && c.bind.isEmpty()) return;
                s = reveal(s, eff.reveal);
                int color = fade(c.hasColor ? c.color : t.text, alpha, eff.bright);
                int tx = switch (c.align) {
                    case "center" -> ax + (aw - font.width(s)) / 2;
                    case "right" -> ax + aw - font.width(s);
                    default -> ax;
                };
                tx += Math.round(eff.textDx);
                int ty = ay + Math.max(0, (ah - font.lineHeight) / 2);
                g.enableScissor(ax, ay, ax + aw, ay + ah);
                g.drawString(font, s, tx, ty, color, false);
                g.disableScissor();
            }
            case "button" -> {
                float ex = c.x + eff.dx;
                float ey = c.y + eff.dy;
                boolean hover = mouseCx >= ex && mouseCx < ex + c.w && mouseCy >= ey && mouseCy < ey + c.h;
                int bg = c.hasBg ? c.bg : (hover ? t.accent : t.panel);
                int tc = c.hasColor ? c.color : (hover && !c.hasBg ? TEXT_DARK : t.text);
                int bd = c.hasBorder ? c.border : (hover ? t.accent : t.border);
                box(g, ax, ay, aw, ah, fade(bg, alpha, eff.bright), fade(bd, alpha, eff.bright));
                String s = controller.display(c);
                if (s.isEmpty()) s = c.id;
                s = clipWidth(reveal(s, eff.reveal), Math.max(4, aw - 6));
                g.drawString(font, s, ax + Math.max(2, (aw - font.width(s)) / 2) + Math.round(eff.textDx), ay + Math.max(1, (ah - 8) / 2),
                        fade(tc, alpha, eff.bright), false);
            }
            case "input" -> drawInput(g, c, eff, ax, ay, aw, ah);
            case "progress" -> {
                float frac = controller.progress(c);
                box(g, ax, ay, aw, ah, fade(t.panel, alpha, eff.bright), fade(t.border, alpha, eff.bright));
                int fw = Math.round(Math.max(0, aw - 2) * frac);
                if (fw > 0) {
                    g.fill(ax + 1, ay + 1, ax + 1 + fw, ay + ah - 1,
                            fade(c.hasColor ? c.color : t.accent, alpha, eff.bright));
                }
                int pct = Math.round(frac * 100f);
                String label = c.bind.isEmpty() ? controller.template(c.text) : controller.display(c);
                label = label.isEmpty() ? (pct + "%") : (label + " " + pct + "%");
                label = clipWidth(reveal(label, eff.reveal), Math.max(4, aw - 4));
                g.drawString(font, label, ax + Math.max(1, (aw - font.width(label)) / 2),
                        ay + Math.max(0, (ah - 8) / 2), fade(t.text, alpha, eff.bright), false);
            }
            case "list" -> drawList(g, def, c, eff, ax, ay, aw, ah, mouseCy);
            case "chart" -> drawChart(g, def, c, eff, ax, ay, aw, ah);
            case "image" -> drawImage(g, def, c, eff, ax, ay, aw, ah);
            default -> placeholder(g, ax, ay, aw, ah, t, "?" + clip(c.type, 14));
        }
    }

    private void drawInput(GuiGraphics g, UiModel.Control c, UiAnimation.Effect eff, int ax, int ay, int aw, int ah) {
        UiModel.Theme t = controller.screen().theme;
        boolean focused = controller.inputFocused(c);
        String s = controller.inputText(c);
        boolean empty = s.isEmpty();
        String show = empty ? c.placeholder : s;
        box(g, ax, ay, aw, ah, fade(c.hasBg ? c.bg : 0xFF0E1524, eff.alpha, eff.bright),
                fade(focused ? t.accent : (c.hasBorder ? c.border : t.border), eff.alpha, eff.bright));
        int pad = Math.max(2, c.pad);
        int visibleW = Math.max(4, aw - pad * 2 - 4);
        if (!empty) {
            while (show.length() > 1 && font.width(show) > visibleW) show = show.substring(1);
        }
        int tx = ax + pad;
        int ty = ay + Math.max(1, (ah - 8) / 2);
        g.enableScissor(ax + 2, ay + 1, ax + aw - 2, ay + ah - 1);
        g.drawString(font, show, tx, ty, fade(empty ? t.muted : t.text, eff.alpha, eff.bright), false);
        if (focused && ((controller.ticks() / 10) % 2 == 0)) {
            int cx = tx + Math.min(visibleW, font.width(empty ? "" : show)) + 1;
            g.fill(cx, ty, cx + 1, ty + 9, fade(t.text, eff.alpha, eff.bright));
        }
        g.disableScissor();
    }

    private void drawList(GuiGraphics g, UiModel.ScreenDef def, UiModel.Control c, UiAnimation.Effect eff,
                          int ax, int ay, int aw, int ah, float mouseCy) {
        UiModel.Theme t = def.theme;
        List<String> items = controller.listItems(c);
        int rows = controller.listRows(c);
        int scroll = Math.min(controller.listScroll(c.id), Math.max(0, items.size() - rows));
        box(g, ax, ay, aw, ah, fade(c.hasBg ? c.bg : t.panel, eff.alpha, eff.bright),
                fade(c.hasBorder ? c.border : t.border, eff.alpha, eff.bright));
        int padPx = Math.max(2, Math.round(c.pad * scale));
        int rh = Math.max(1, Math.round(c.rowh * scale));
        int hoverRow = (int) Math.floor((mouseCy - c.y - eff.dy - c.pad) / c.rowh);
        g.enableScissor(ax + 1, ay + 1, ax + aw - 1, ay + ah - 1);
        if (items.isEmpty()) {
            g.drawString(font, "（空）", ax + padPx, ay + padPx, fade(t.muted, eff.alpha, eff.bright), false);
        } else {
            for (int r = 0; r < rows; r++) {
                int idx = scroll + r;
                if (idx >= items.size()) break;
                int ry = ay + padPx + r * rh;
                if (r == hoverRow) {
                    g.fill(ax + 1, ry, ax + aw - 1, ry + rh, fade(t.accent, 0.16f * eff.alpha, eff.bright));
                }
                String item = clipWidth(items.get(idx), Math.max(6, aw - padPx * 2 - 7));
                g.drawString(font, item, ax + padPx, ry + Math.max(0, (rh - 8) / 2),
                        fade(c.hasColor ? c.color : t.text, eff.alpha, eff.bright), false);
            }
        }
        g.disableScissor();
        if (items.size() > rows) {
            int trackX = ax + aw - 4;
            int top = ay + 2;
            int bottom = ay + ah - 2;
            int trackH = Math.max(1, bottom - top);
            int thumbH = Math.max(4, trackH * rows / items.size());
            int maxScroll = items.size() - rows;
            int thumbY = top + (trackH - thumbH) * scroll / Math.max(1, maxScroll);
            g.fill(trackX, top, trackX + 2, bottom, fade(t.border, eff.alpha, eff.bright));
            g.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, fade(t.accent, eff.alpha, eff.bright));
        }
    }

    private void drawChart(GuiGraphics g, UiModel.ScreenDef def, UiModel.Control c, UiAnimation.Effect eff,
                           int ax, int ay, int aw, int ah) {
        UiModel.Theme t = def.theme;
        box(g, ax, ay, aw, ah, fade(c.hasBg ? c.bg : t.panel, eff.alpha, eff.bright),
                fade(c.hasBorder ? c.border : t.border, eff.alpha, eff.bright));
        double[] vals = controller.chartValues(c);
        if (vals.length == 0) {
            String s = "（无数据）";
            g.drawString(font, s, ax + Math.max(2, (aw - font.width(s)) / 2), ay + Math.max(0, (ah - 8) / 2),
                    fade(t.muted, eff.alpha, eff.bright), false);
            return;
        }
        int pad = 3;
        int ix = ax + pad;
        int iy = ay + pad;
        int iw = Math.max(1, aw - pad * 2);
        int ih = Math.max(1, ah - pad * 2);
        double minV = vals[0];
        double maxV = vals[0];
        for (double d : vals) {
            minV = Math.min(minV, d);
            maxV = Math.max(maxV, d);
        }
        double lo = c.hasMin ? c.min : Math.min(0.0, minV);
        double hi = c.hasMax ? c.max : Math.max(lo + 1e-9, maxV);
        if (hi <= lo) hi = lo + 1.0;
        int color = fade(c.hasColor ? c.color : t.accent, eff.alpha, eff.bright);
        if ("line".equals(c.chart)) {
            int prevX = -1;
            int prevY = -1;
            for (int i = 0; i < vals.length; i++) {
                float fx = vals.length <= 1 ? 0.5f : i / (float) (vals.length - 1);
                int px = ix + Math.round(fx * (iw - 1));
                double norm = Math.max(0.0, Math.min(1.0, (vals[i] - lo) / (hi - lo)));
                int py = iy + ih - 1 - Math.round((float) (norm * (ih - 1)));
                if (prevX >= 0) drawLine(g, prevX, prevY, px, py, color);
                g.fill(px, py, px + 2, py + 2, color);
                prevX = px;
                prevY = py;
            }
        } else {
            float slot = iw / (float) vals.length;
            int slotPx = Math.max(1, Math.round(slot));
            int barW = Math.max(1, slotPx - 2);
            for (int i = 0; i < vals.length; i++) {
                double norm = Math.max(0.0, Math.min(1.0, (vals[i] - lo) / (hi - lo)));
                int bh = Math.max(1, Math.round((float) (norm * ih)));
                int px = ix + Math.round(i * slot) + Math.max(0, (slotPx - barW) / 2);
                g.fill(px, iy + ih - bh, px + barW, iy + ih, color);
            }
        }
    }

    private void drawImage(GuiGraphics g, UiModel.ScreenDef def, UiModel.Control c, UiAnimation.Effect eff,
                           int ax, int ay, int aw, int ah) {
        UiModel.Theme t = def.theme;
        if (c.hd) {
            // 之前排队的 GuiGraphics 文本/矩形必须先落地，再切到 t8 独立 GL 通道
            g.flush();
            boolean ok = drawHd(c, eff, ax, ay, aw, ah);
            if (!ok) placeholder(g, ax, ay, aw, ah, t, "HD图不可用");
            return;
        }
        if (c.image.isEmpty()) {
            placeholder(g, ax, ay, aw, ah, t, "无图");
            return;
        }
        ResourceLocation rl = ResourceLocation.tryParse(c.image);
        if (rl == null) {
            placeholder(g, ax, ay, aw, ah, t, "图源非法");
            return;
        }
        try {
            if (net.minecraft.client.Minecraft.getInstance().getResourceManager().getResource(rl).isEmpty()) {
                placeholder(g, ax, ay, aw, ah, t, "缺图 " + clip(c.image, 16));
                return;
            }
        } catch (Throwable ignored) {
            placeholder(g, ax, ay, aw, ah, t, "缺图");
            return;
        }
        double[] uv = c.uv != null ? c.uv : new double[]{0, 0, 1, 1};
        int tw = Math.max(1, c.tw);
        int th = Math.max(1, c.th);
        if (c.nine != null) {
            for (UiLayout.Rect r : UiLayout.nineSlice(ax, ay, aw, ah, c.nine, uv)) {
                int sx = Math.round((float) (r.u0 * tw));
                int sy = Math.round((float) (r.v0 * th));
                int sw = Math.max(1, Math.round((float) ((r.u1 - r.u0) * tw)));
                int sh = Math.max(1, Math.round((float) ((r.v1 - r.v0) * th)));
                g.blit(rl, Math.round(r.x), Math.round(r.y), Math.max(1, Math.round(r.w)),
                        Math.max(1, Math.round(r.h)), (float) sx, (float) sy, sw, sh, tw, th);
            }
        } else {
            int sx = Math.round((float) (uv[0] * tw));
            int sy = Math.round((float) (uv[1] * th));
            int sw = Math.max(1, Math.round((float) ((uv[2] - uv[0]) * tw)));
            int sh = Math.max(1, Math.round((float) ((uv[3] - uv[1]) * th)));
            g.blit(rl, ax, ay, aw, ah, (float) sx, (float) sy, sw, sh, tw, th);
        }
    }

    private boolean drawHd(UiModel.Control c, UiAnimation.Effect eff, int ax, int ay, int aw, int ah) {
        double[] uv = c.uv != null ? c.uv : new double[]{0, 0, 1, 1};
        if (c.nine != null) {
            List<UiLayout.Rect> rects = UiLayout.nineSlice(ax, ay, aw, ah, c.nine, uv);
            boolean ok = !rects.isEmpty();
            for (UiLayout.Rect r : rects) {
                if (!HdTexturePainter.drawRect(c.hdMaterial, r.x, r.y, r.w, r.h, r.u0, r.v0, r.u1, r.v1,
                        this.width, this.height, eff.bright)) ok = false;
            }
            return ok;
        }
        return HdTexturePainter.drawRect(c.hdMaterial, ax, ay, aw, ah, (float) uv[0], (float) uv[1],
                (float) uv[2], (float) uv[3], this.width, this.height, eff.bright);
    }

    // ----- error / placeholder -----

    private void drawError(GuiGraphics g) {
        UiModel.Theme t = new UiModel.Theme();
        int pw = Math.min(Math.max(180, this.width - 16), 320);
        int ph = 78;
        int x = (this.width - pw) / 2;
        int y = (this.height - ph) / 2;
        g.fill(x - 1, y - 1, x + pw + 1, y + ph + 1, t.border);
        g.fill(x, y, x + pw, y + ph, t.bg);
        g.drawString(font, "界面定义不可用", x + 8, y + 8, t.danger, false);
        int ty = y + 24;
        for (String line : wrap(controller.parseError(), pw - 16, 3)) {
            g.drawString(font, line, x + 8, ty, t.text, false);
            ty += 10;
        }
        g.drawString(font, "按 ESC 关闭", x + 8, y + ph - 14, t.muted, false);
    }

    private void placeholder(GuiGraphics g, int x, int y, int w, int h, UiModel.Theme t, String text) {
        box(g, x, y, w, h, 0xCC1A1622, t.border);
        String s = clipWidth(text, Math.max(4, w - 6));
        g.drawString(font, s, x + Math.max(2, (w - font.width(s)) / 2), y + Math.max(1, (h - 8) / 2), t.muted, false);
    }

    // ----- helpers -----

    private static void box(GuiGraphics g, int x, int y, int w, int h, int bg, int border) {
        g.fill(x, y, x + w, y + h, border);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, bg);
    }

    private static int fade(int color, float alpha, float bright) {
        float b = Math.max(0f, Math.min(1f, bright));
        int r = Math.round(((color >> 16) & 255) * b);
        int gg = Math.round(((color >> 8) & 255) * b);
        int bl = Math.round((color & 255) * b);
        int a = (color >>> 24) & 255;
        int na = Math.max(0, Math.min(255, Math.round(a * Math.max(0f, Math.min(1f, alpha)))));
        return (na << 24) | (r << 16) | (gg << 8) | bl;
    }

    private String clipWidth(String text, int maxWidth) {
        if (text == null) return "";
        if (maxWidth <= 0) return "";
        if (font.width(text) <= maxWidth) return text;
        int end = text.length();
        while (end > 0 && font.width(text.substring(0, end)) > maxWidth) end--;
        return text.substring(0, end);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String reveal(String text, float fraction) {
        if (text == null || text.isEmpty() || fraction >= 1f) return text == null ? "" : text;
        int count = (int) Math.ceil(text.length() * Math.max(0f, fraction));
        return text.substring(0, Math.max(0, Math.min(text.length(), count)));
    }

    private List<String> wrap(String text, int maxWidth, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String rest = text;
        while (!rest.isEmpty() && out.size() < maxLines) {
            int end = 0;
            while (end < rest.length() && font.width(rest.substring(0, end + 1)) <= maxWidth) end++;
            if (end == 0) end = Math.min(1, rest.length());
            if (out.size() == maxLines - 1 && end < rest.length()) {
                out.add(clipWidth(rest, Math.max(4, maxWidth - 6)) + "…");
                break;
            }
            out.add(rest.substring(0, end));
            rest = rest.substring(end);
        }
        return out;
    }

    private static void drawLine(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps == 0) {
            g.fill(x0, y0, x0 + 1, y0 + 1, color);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int x = x0 + Math.round((x1 - x0) * (i / (float) steps));
            int y = y0 + Math.round((y1 - y0) * (i / (float) steps));
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    // ----- input -----

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        updateLayout();
        UiModel.ScreenDef def = controller.screen();
        if (def == null) return true;
        if (button == 0) {
            int tab = tabAt(def, mouseX, mouseY);
            if (tab >= 0) {
                controller.switchPage(def.pages.get(tab).id);
                return true;
            }
        }
        controller.onClick((float) ((mouseX - originX) / scale), (float) ((mouseY - originY) / scale), button);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        updateLayout();
        if (controller.screen() == null) return true;
        controller.handleScroll((float) ((mouseX - originX) / scale), (float) ((mouseY - originY) / scale), delta);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) {
            this.onClose();
            return true;
        }
        if (controller.handleKey(keyCode)) return true;
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return controller.handleChar(codePoint) || super.charTyped(codePoint, modifiers);
    }
}
