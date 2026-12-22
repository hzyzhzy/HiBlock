package com.hzy.aidstudio.program;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Extension point: actions are server-side registered handlers, never code from design JSON. */
public final class ActionRegistry {
    @FunctionalInterface
    public interface ActionHandler {
        void execute(ProgramContext ctx, java.util.List<Value> args);
    }

    public record Entry(String id, int arity, ActionHandler handler) {
    }

    private static final Map<String, Entry> ACTIONS = new ConcurrentHashMap<>();

    private ActionRegistry() {
    }

    public static void register(String id, int arity, ActionHandler handler) {
        if (id == null || !id.matches(ProgramLimits.ACTION_PATTERN)) {
            throw new ProgramException("动作 id 须匹配 " + ProgramLimits.ACTION_PATTERN);
        }
        if (arity < 0 || arity > ProgramLimits.MAX_ACTION_ARITY) {
            throw new ProgramException("动作参数个数须为 0–" + ProgramLimits.MAX_ACTION_ARITY);
        }
        if (handler == null) throw new ProgramException("动作 handler 不能为空");
        Entry existing = ACTIONS.get(id);
        if (existing != null) {
            if (existing.arity() == arity && existing.handler() == handler) return;
            throw new ProgramException("动作已注册：" + id);
        }
        if (ACTIONS.size() >= ProgramLimits.MAX_REGISTERED_ACTIONS) throw new ProgramException("动作注册表已满");
        ACTIONS.put(id, new Entry(id, arity, handler));
    }

    public static Entry get(String id) {
        return id == null ? null : ACTIONS.get(id);
    }

    public static Set<String> ids() {
        return Collections.unmodifiableSet(ACTIONS.keySet());
    }
}
