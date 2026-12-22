package com.hzy.aidstudio.program;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Context passed to actions during one event dispatch. */
public final class ProgramContext {
    public final ProgramDef program;
    public final ProgramState state;
    public final String event;
    public final ProgramHost host;
    public final long nowTick;
    private final Map<String, String> params;

    ProgramContext(ProgramDef program, ProgramState state, String event, Map<String, String> params, ProgramHost host, long nowTick) {
        this.program = program;
        this.state = state;
        this.event = event;
        this.params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
        this.host = host;
        this.nowTick = nowTick;
    }

    public String param(String key) {
        return params.getOrDefault(key, "");
    }

    public Map<String, String> params() {
        return params;
    }
}
