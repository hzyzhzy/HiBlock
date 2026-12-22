package com.hzy.aidstudio;

import com.hzy.aidstudio.program.ProgramException;
import com.hzy.aidstudio.program.ProgramLimits;
import com.hzy.aidstudio.program.ProgramState;
import com.hzy.aidstudio.program.Value;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Private server-side serialization for per-instance variables and pending timers (never sent in update tags). */
final class ProgramStateNbt {
    private ProgramStateNbt() {
    }

    static CompoundTag toTag(ProgramState state) {
        CompoundTag root = new CompoundTag();
        ListTag vars = new ListTag();
        for (Map.Entry<String, Value> entry : state.vars().entrySet()) {
            CompoundTag saved = new CompoundTag();
            saved.putString("name", entry.getKey());
            Value value = entry.getValue();
            saved.putBoolean("s", value.isString());
            if (value.isString()) saved.putString("v", value.text());
            else saved.putLong("v", value.number());
            vars.add(saved);
        }
        root.put("vars", vars);
        ListTag timers = new ListTag();
        for (ProgramState.Timer timer : state.timers()) {
            CompoundTag saved = new CompoundTag();
            saved.putLong("id", timer.id());
            saved.putLong("fireAt", timer.fireAt());
            saved.putString("tag", timer.tag());
            timers.add(saved);
        }
        root.put("timers", timers);
        root.putLong("nextId", state.nextTimerId());
        return root;
    }

    static ProgramState fromTag(CompoundTag root) {
        Map<String, Value> vars = new LinkedHashMap<>();
        ListTag varList = root.getList("vars", Tag.TAG_COMPOUND);
        for (int i = 0; i < varList.size() && vars.size() < ProgramLimits.MAX_VARS; i++) {
            CompoundTag saved = varList.getCompound(i);
            String name = saved.getString("name");
            if (!name.matches(ProgramLimits.VAR_PATTERN)) continue;
            try {
                Value value = saved.getBoolean("s") ? Value.of(saved.getString("v")) : Value.of(saved.getLong("v"));
                vars.put(name, value);
            } catch (ProgramException ignored) {
            }
        }
        List<ProgramState.Timer> timers = new ArrayList<>();
        ListTag timerList = root.getList("timers", Tag.TAG_COMPOUND);
        for (int i = 0; i < timerList.size(); i++) {
            CompoundTag saved = timerList.getCompound(i);
            String tag = saved.getString("tag");
            if (tag.length() > 32) tag = tag.substring(0, 32);
            timers.add(new ProgramState.Timer(saved.getLong("id"), saved.getLong("fireAt"), tag));
        }
        ProgramState state = new ProgramState();
        state.loadRaw(vars, timers, root.getLong("nextId"));
        return state;
    }
}
