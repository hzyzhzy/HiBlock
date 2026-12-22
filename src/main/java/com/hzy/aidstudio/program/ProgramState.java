package com.hzy.aidstudio.program;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Per-instance mutable variables and pending timer queue; copy/restore gives rollback on runtime errors. */
public final class ProgramState {
    public record Timer(long id, long fireAt, String tag) {
    }

    private final LinkedHashMap<String, Value> vars = new LinkedHashMap<>();
    private final ArrayList<Timer> timers = new ArrayList<>();
    private long nextTimerId = 1L;

    public static ProgramState initial(ProgramDef def) {
        ProgramState state = new ProgramState();
        state.reconcile(def);
        return state;
    }

    /** Keeps type-compatible runtime values, fills missing declarations and drops stale names. */
    public void reconcile(ProgramDef def) {
        vars.keySet().removeIf(name -> !def.initialVars.containsKey(name));
        for (Map.Entry<String, Value> entry : def.initialVars.entrySet()) {
            Value current = vars.get(entry.getKey());
            if (current == null || current.isString() != entry.getValue().isString()) vars.put(entry.getKey(), entry.getValue());
        }
        if (nextTimerId < 1L) nextTimerId = 1L;
    }

    public void reset(ProgramDef def) {
        vars.clear();
        timers.clear();
        nextTimerId = 1L;
        reconcile(def);
    }

    public Value get(String name) {
        return vars.getOrDefault(name, Value.of(0L));
    }

    public void set(String name, Value value) {
        if (!vars.containsKey(name)) throw new ProgramException("未声明变量：" + name);
        vars.put(name, value);
    }

    public Map<String, Value> vars() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(vars));
    }

    /** Snapshot sent to clients for UI data-binding; only declared variables, never timers. */
    public Map<String, String> snapshot() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Value> entry : vars.entrySet()) out.put(entry.getKey(), entry.getValue().display());
        return Collections.unmodifiableMap(out);
    }

    public long schedule(long nowTick, long delayTicks, String tag) {
        if (timers.size() >= ProgramLimits.MAX_TIMERS) throw new ProgramException("待触发定时器已达上限 " + ProgramLimits.MAX_TIMERS);
        long fireAt = nowTick > Long.MAX_VALUE - delayTicks ? Long.MAX_VALUE : nowTick + delayTicks;
        long token = nextTimerId++;
        if (nextTimerId < 1L) nextTimerId = 1L;
        timers.add(new Timer(token, fireAt, tag == null ? "" : tag));
        return token;
    }

    public boolean cancel(long token) {
        return timers.removeIf(timer -> timer.id() == token);
    }

    public void cancelAll() {
        timers.clear();
    }

    public List<Timer> takeDue(long nowTick) {
        List<Timer> due = new ArrayList<>();
        timers.removeIf(timer -> {
            if (timer.fireAt() <= nowTick) {
                due.add(timer);
                return true;
            }
            return false;
        });
        return due;
    }

    public List<Timer> timers() {
        return Collections.unmodifiableList(new ArrayList<>(timers));
    }

    public long nextTimerId() {
        return nextTimerId;
    }

    public ProgramState copy() {
        ProgramState copy = new ProgramState();
        copy.vars.putAll(vars);
        copy.timers.addAll(timers);
        copy.nextTimerId = nextTimerId;
        return copy;
    }

    public void restoreFrom(ProgramState other) {
        vars.clear();
        vars.putAll(other.vars);
        timers.clear();
        timers.addAll(other.timers);
        nextTimerId = other.nextTimerId;
    }

    /** Raw loader used for persisted state; callers must reconcile against the current definition. */
    public void loadRaw(Map<String, Value> savedVars, List<Timer> savedTimers, long savedNextTimerId) {
        vars.clear();
        timers.clear();
        vars.putAll(savedVars);
        for (Timer timer : savedTimers) {
            if (timers.size() >= ProgramLimits.MAX_TIMERS) break;
            if (timer.id() < 1L) continue;
            String tag = timer.tag() == null ? "" : timer.tag();
            if (tag.length() > 32) tag = tag.substring(0, 32);
            timers.add(new Timer(timer.id(), timer.fireAt(), tag));
        }
        nextTimerId = Math.max(1L, savedNextTimerId);
        for (Timer timer : timers) {
            if (timer.id() >= nextTimerId) nextTimerId = timer.id() + 1L;
        }
    }
}
