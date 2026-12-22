package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 声明式界面控制器的全部状态与逻辑（纯 Java，可脱离 Minecraft 测试）。
 *
 * <p>它持有服务端同步来的只读状态、界面局部变量、当前页、输入缓冲、滚动量与 tick 计数器；
 * 输入只产生两类结果：界面本地动作（切页、改局部变量、关闭）或调用 {@link EventSink#sendEvent}
 * 把约定好的 control/action/value 字符串交给服务端程序，不存在任意代码/命令执行路径。
 */
public final class UiController {
    public interface EventSink {
        void sendEvent(String control, String action, String value);

        default void closeRequested() {
        }
    }

    private static final int KEY_BACKSPACE = 259;
    private static final int KEY_ENTER = 257;
    private static final int KEY_KP_ENTER = 335;
    private static final int KEY_TAB = 258;

    private final EventSink sink;
    private UiModel.ScreenDef screen;
    private String parseError = "";
    private String rawJson = "";
    private final Map<String, String> state = new LinkedHashMap<>();
    private final Map<String, String> local = new LinkedHashMap<>();
    private final Map<String, String> inputBuffers = new LinkedHashMap<>();
    private final Map<String, Integer> scroll = new LinkedHashMap<>();
    private UiDataSnapshot data = UiDataSnapshot.EMPTY;
    private String activePage = "";
    private String focusedInput;
    private int ticks;
    private String programId = "";
    private String uiId = "";
    private String designId = "";
    private String posKey = "";
    private long programRevision;
    private String lastActionError = "";

    public UiController(EventSink sink) {
        this.sink = sink;
    }

    /** 首次打开：重置本地变量、输入、滚动与动画时钟，并解析屏幕 JSON。 */
    public boolean load(String raw, Map<String, String> state, long revision, String programId, String uiId,
                        String designId, String posKey) {
        this.programId = programId == null ? "" : programId;
        this.uiId = uiId == null ? "" : uiId;
        this.designId = designId == null ? "" : designId;
        this.posKey = posKey == null ? "" : posKey;
        this.programRevision = revision;
        setState(state);
        ticks = 0;
        focusedInput = null;
        inputBuffers.clear();
        scroll.clear();
        return parse(raw);
    }

    private boolean parse(String raw) {
        rawJson = raw == null ? "" : raw;
        try {
            if (rawJson.isEmpty()) throw new UiJson.ParseException("尚未收到屏幕定义（" + uiId + "）");
            UiModel.ScreenDef parsed = UiParser.parse(rawJson);
            screen = parsed;
            parseError = "";
            local.clear();
            local.putAll(parsed.localVars);
            activePage = parsed.firstPage() != null ? parsed.firstPage().id : "";
            return true;
        } catch (RuntimeException e) {
            screen = null;
            parseError = e.getMessage() == null ? "屏幕定义解析失败" : e.getMessage();
            local.clear();
            activePage = "";
            return false;
        }
    }

    /** Refresh：只更新程序状态；若程序 revision 带来新屏幕 JSON 则重解析，尽量保留用户输入与局部变量。 */
    public void refreshState(long revision, String raw, Map<String, String> state) {
        setState(state);
        programRevision = revision;
        if (raw == null) return;
        if (raw.equals(rawJson) && screen != null) return;
        Map<String, String> oldLocal = new LinkedHashMap<>(local);
        String oldPage = activePage;
        Map<String, String> oldBuffers = new LinkedHashMap<>(inputBuffers);
        rawJson = raw;
        try {
            UiModel.ScreenDef parsed = UiParser.parse(raw);
            screen = parsed;
            parseError = "";
            local.clear();
            local.putAll(parsed.localVars);
            for (Map.Entry<String, String> e : oldLocal.entrySet()) {
                if (local.containsKey(e.getKey())) local.put(e.getKey(), e.getValue());
            }
            activePage = parsed.page(oldPage) != null ? oldPage
                    : (parsed.firstPage() != null ? parsed.firstPage().id : "");
            inputBuffers.clear();
            for (Map.Entry<String, String> e : oldBuffers.entrySet()) {
                UiModel.Control c = parsed.control(e.getKey());
                if (c != null && "input".equals(c.type)) {
                    inputBuffers.put(e.getKey(), UiParser.clip(e.getValue(), c.maxlen));
                }
            }
            if (focusedInput != null && parsed.control(focusedInput) == null) focusedInput = null;
        } catch (RuntimeException e) {
            screen = null;
            parseError = e.getMessage() == null ? "屏幕定义解析失败" : e.getMessage();
            local.clear();
            activePage = "";
            focusedInput = null;
            inputBuffers.clear();
        }
    }

    public void setState(Map<String, String> next) {
        state.clear();
        if (next == null) return;
        for (Map.Entry<String, String> e : next.entrySet()) {
            if (state.size() >= 32) break;
            String k = e.getKey();
            if (k == null || !k.matches("[a-z][a-z0-9_]{0,15}")) continue;
            state.put(k, UiParser.clip(e.getValue() == null ? "" : e.getValue(), 160));
        }
    }

    public void setData(UiDataSnapshot data) {
        this.data = data == null ? UiDataSnapshot.EMPTY : data;
    }

    public void tick() {
        ticks++;
    }

    public UiModel.ScreenDef screen() {
        return screen;
    }

    public String parseError() {
        return parseError;
    }

    public boolean isUsable() {
        return screen != null;
    }

    public String activePage() {
        return activePage;
    }

    public String focusedInput() {
        return focusedInput;
    }

    public String programId() {
        return programId;
    }

    public String uiId() {
        return uiId;
    }

    public String designId() {
        return designId;
    }

    public String posKey() {
        return posKey;
    }

    public long programRevision() {
        return programRevision;
    }

    public int ticks() {
        return ticks;
    }

    public Map<String, String> stateSnapshot() {
        return new LinkedHashMap<>(state);
    }

    public Map<String, String> localSnapshot() {
        return new LinkedHashMap<>(local);
    }

    public String lastActionError() {
        return lastActionError;
    }

    public List<UiModel.Control> visibleControls() {
        List<UiModel.Control> out = new ArrayList<>();
        if (screen == null) return out;
        for (UiModel.Control c : screen.controls) {
            if (activePage.equals(c.page) && isVisible(c)) out.add(c);
        }
        return out;
    }

    public boolean isVisible(UiModel.Control c) {
        if (c == null) return false;
        if (c.visible == null || c.visible.isEmpty()) return true;
        return truthy(resolve(c.visible));
    }

    public static boolean truthy(String value) {
        return value != null && !value.isEmpty() && !"0".equals(value) && !"false".equalsIgnoreCase(value);
    }

    public String resolve(String expr) {
        return UiBindings.resolve(expr, state, local, data, programId, uiId, programRevision);
    }

    public String template(String text) {
        return UiBindings.template(text, state, local, data, programId, uiId, programRevision);
    }

    /** 标签/按钮显示的文本：有 bind 用绑定值，否则对 text 做 {path} 模板替换。 */
    public String display(UiModel.Control c) {
        if (c == null) return "";
        if (!c.bind.isEmpty()) {
            String v = resolve(c.bind);
            return v != null ? v : "?";
        }
        return template(c.text);
    }

    public float progress(UiModel.Control c) {
        if (c == null || c.bind.isEmpty()) return 0f;
        Double v = UiBindings.asDouble(resolve(c.bind));
        if (v == null) return 0f;
        double min = c.hasMin ? c.min : 0.0;
        double max = c.hasMax ? c.max : 100.0;
        if (max <= min) return 0f;
        double f = (v - min) / (max - min);
        return (float) (f < 0 ? 0 : Math.min(f, 1));
    }

    public List<String> listItems(UiModel.Control c) {
        if (c == null) return List.of();
        if (!c.items.isEmpty()) return c.items;
        if (c.bind.isEmpty()) return List.of();
        String raw = resolve(c.bind);
        if (raw == null || raw.isEmpty()) return List.of();
        List<String> parsed = new ArrayList<>();
        for (String part : raw.split("[,\\n]")) {
            if (parsed.size() >= 24) break;
            String t = part.trim();
            if (!t.isEmpty()) parsed.add(UiParser.clip(t, 48));
        }
        return parsed;
    }

    public double[] chartValues(UiModel.Control c) {
        if (c == null) return new double[0];
        if (c.series != null) return c.series.clone();
        if (c.bind.isEmpty()) return new double[0];
        String raw = resolve(c.bind);
        if (raw == null || raw.isBlank()) return new double[0];
        String[] parts = raw.split("[,\\s]+");
        List<Double> values = new ArrayList<>();
        for (String part : parts) {
            if (values.size() >= 24) break;
            Double d = UiBindings.asDouble(part);
            if (d != null) values.add(d);
        }
        double[] out = new double[values.size()];
        for (int i = 0; i < out.length; i++) out[i] = values.get(i);
        return out;
    }

    public UiAnimation.Effect effectFor(UiModel.Control c) {
        if (screen == null || c == null) return new UiAnimation.Effect();
        if (screen.animations.isEmpty()) return new UiAnimation.Effect();
        List<UiModel.Anim> active = new ArrayList<>();
        for (UiModel.Anim a : screen.animations) {
            if (a.when == null || a.when.isEmpty() || truthy(resolve(a.when))) active.add(a);
        }
        return UiAnimation.evaluate(active, c.id, ticks);
    }

    public int listRows(UiModel.Control c) {
        return Math.max(1, (int) Math.floor((c.h - 2.0 * c.pad) / c.rowh));
    }

    public int listScroll(String id) {
        return scroll.getOrDefault(id, 0);
    }

    public String inputText(UiModel.Control c) {
        if (c == null) return "";
        return inputBuffers.computeIfAbsent(c.id, id -> initialInput(c));
    }

    private String initialInput(UiModel.Control c) {
        String value = "";
        if (!c.bind.isEmpty()) {
            String resolved = resolve(c.bind);
            if (resolved != null) value = resolved;
        } else if (!c.value.isEmpty()) {
            value = template(c.value);
        } else if (!c.text.isEmpty()) {
            value = template(c.text);
        }
        return UiParser.clip(value, c.maxlen);
    }

    public boolean inputFocused(UiModel.Control c) {
        return c != null && "input".equals(c.type) && c.id.equals(focusedInput);
    }

    public boolean switchPage(String id) {
        if (screen == null || screen.page(id) == null || activePage.equals(id)) return false;
        activePage = id;
        focusedInput = null;
        scroll.clear();
        return true;
    }

    /** 点击坐标已换算为画布局部坐标。返回是否消费了这次点击。 */
    public boolean onClick(float cx, float cy, int button) {
        if (screen == null || button != 0) return false;
        List<UiModel.Control> visible = visibleControls();
        for (int i = visible.size() - 1; i >= 0; i--) {
            UiModel.Control c = visible.get(i);
            boolean interactive = "button".equals(c.type) || "input".equals(c.type) || "list".equals(c.type)
                    || !c.action.isEmpty();
            if (!interactive) continue;
            UiAnimation.Effect eff = effectFor(c);
            float bx = c.x + eff.dx;
            float by = c.y + eff.dy;
            if (cx < bx || cy < by || cx >= bx + c.w || cy >= by + c.h) continue;

            if ("input".equals(c.type)) {
                focusedInput = c.id;
                inputText(c);
                return true;
            }
            if ("list".equals(c.type)) {
                List<String> items = listItems(c);
                int row = (int) Math.floor((cy - by - c.pad) / (double) c.rowh);
                int index = row + listScroll(c.id);
                if (row >= 0 && row < listRows(c) && index >= 0 && index < items.size()) {
                    sendAction(c, items.get(index), "select");
                }
                focusedInput = null;
                return true;
            }
            sendAction(c, c.value, "");
            return true;
        }
        focusedInput = null;
        return false;
    }

    public boolean commitInput() {
        if (screen == null || focusedInput == null) return false;
        UiModel.Control c = screen.control(focusedInput);
        if (c == null || !"input".equals(c.type)) {
            focusedInput = null;
            return false;
        }
        sendAction(c, inputText(c), "submit");
        return true;
    }

    public boolean handleChar(char ch) {
        if (screen == null || focusedInput == null) return false;
        UiModel.Control c = screen.control(focusedInput);
        if (c == null || !"input".equals(c.type)) return false;
        if (Character.isISOControl(ch)) return false;
        String current = inputText(c);
        if (current.codePointCount(0, current.length()) >= c.maxlen) return false;
        inputBuffers.put(c.id, current + ch);
        return true;
    }

    /** 返回 true 表示按键被输入框消费；ESC 等其余按键交还 Screen 处理。 */
    public boolean handleKey(int keyCode) {
        if (screen == null || focusedInput == null) return false;
        UiModel.Control c = screen.control(focusedInput);
        if (c == null || !"input".equals(c.type)) return false;
        if (keyCode == KEY_BACKSPACE) {
            String current = inputText(c);
            if (!current.isEmpty()) {
                int cut = current.offsetByCodePoints(current.length(), -1);
                inputBuffers.put(c.id, current.substring(0, cut));
            }
            return true;
        }
        if (keyCode == KEY_ENTER || keyCode == KEY_KP_ENTER) {
            commitInput();
            return true;
        }
        if (keyCode == KEY_TAB) {
            focusNextInput();
            return true;
        }
        return false;
    }

    public void focusNextInput() {
        if (screen == null) return;
        List<UiModel.Control> inputs = new ArrayList<>();
        for (UiModel.Control c : visibleControls()) if ("input".equals(c.type)) inputs.add(c);
        if (inputs.isEmpty()) {
            focusedInput = null;
            return;
        }
        int at = -1;
        for (int i = 0; i < inputs.size(); i++) if (inputs.get(i).id.equals(focusedInput)) at = i;
        UiModel.Control next = inputs.get((at + 1) % inputs.size());
        focusedInput = next.id;
        inputText(next);
    }

    public boolean handleScroll(float cx, float cy, double delta) {
        if (screen == null || delta == 0) return false;
        List<UiModel.Control> visible = visibleControls();
        for (int i = visible.size() - 1; i >= 0; i--) {
            UiModel.Control c = visible.get(i);
            if (!"list".equals(c.type)) continue;
            UiAnimation.Effect eff = effectFor(c);
            float bx = c.x + eff.dx, by = c.y + eff.dy;
            if (cx < bx || cx >= bx + c.w || cy < by || cy >= by + c.h) continue;
            int rows = listRows(c);
            int maxScroll = Math.max(0, listItems(c).size() - rows);
            int current = listScroll(c.id);
            int next = current + (delta > 0 ? -1 : 1);
            scroll.put(c.id, Math.max(0, Math.min(maxScroll, next)));
            return true;
        }
        return false;
    }

    private void sendAction(UiModel.Control c, String value, String defaultAction) {
        String action = c.action.isEmpty() ? (defaultAction == null ? "" : defaultAction) : c.action;
        if (action.isEmpty()) return;
        String val = UiParser.clip(value == null ? "" : value, 160);
        if (action.startsWith("ui:")) {
            String body = action.substring(3);
            if ("close".equals(body)) {
                sink.closeRequested();
                return;
            }
            if (body.startsWith("page:")) {
                switchPage(body.substring(5));
                return;
            }
            if (body.startsWith("toggle:")) {
                toggleLocal(body.substring(7));
                return;
            }
            if (body.startsWith("set:")) {
                String rest = body.substring(4);
                int eq = rest.indexOf('=');
                if (eq < 0) setLocal(rest, val);
                else setLocal(rest.substring(0, eq), rest.substring(eq + 1));
                return;
            }
            lastActionError = "未知的界面本地动作：" + UiParser.clip(action, 24);
            return;
        }
        if (action.length() > 24) {
            lastActionError = "action 超过 24 字符，未发送";
            return;
        }
        lastActionError = "";
        sink.sendEvent(UiParser.clip(c.id, 48), action, val);
    }

    private void setLocal(String var, String value) {
        if (var == null || !var.matches("[a-z][a-z0-9_]{0,15}")) return;
        if (local.size() >= 32 && !local.containsKey(var)) return;
        local.put(var, UiParser.clip(value == null ? "" : value, 160));
    }

    private void toggleLocal(String var) {
        if (var == null || !var.matches("[a-z][a-z0-9_]{0,15}")) return;
        String current = local.get(var);
        boolean on = current != null && !current.isEmpty() && !"0".equals(current) && !"false".equalsIgnoreCase(current);
        setLocal(var, on ? "0" : "1");
    }
}
