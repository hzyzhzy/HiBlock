package com.hzy.aidstudio.program;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable validated program definition. */
public final class ProgramDef {
    public final String id;
    public final String why;
    public final String sourceJson;
    public final long revision;
    public final Map<String, Value> initialVars;
    public final Map<String, List<Handler>> handlers;
    /** uiId → serialized declarative screen object; the server only validates structure and forwards it. */
    public final Map<String, String> screens;
    public final int totalInstructions;

    public static final class Handler {
        public final String event;
        public final Instruction[] code;

        public Handler(String event, List<Instruction> instructions) {
            this.event = event;
            this.code = instructions.toArray(new Instruction[0]);
        }
    }

    public ProgramDef(String id, String why, String sourceJson, long revision,
                      Map<String, Value> initialVars, Map<String, List<Handler>> handlers,
                      Map<String, String> screens, int totalInstructions) {
        this.id = id;
        this.why = why;
        this.sourceJson = sourceJson;
        this.revision = revision;
        this.initialVars = Collections.unmodifiableMap(new LinkedHashMap<>(initialVars));
        Map<String, List<Handler>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<Handler>> entry : handlers.entrySet()) {
            copy.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        this.handlers = Collections.unmodifiableMap(copy);
        this.screens = Collections.unmodifiableMap(new LinkedHashMap<>(screens));
        this.totalInstructions = totalInstructions;
    }

    public ProgramDef withRevision(long nextRevision) {
        Map<String, List<Handler>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<Handler>> entry : handlers.entrySet()) copy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        return new ProgramDef(id, why, sourceJson, nextRevision, initialVars, copy, screens, totalInstructions);
    }

    public List<String> handlerSummary() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, List<Handler>> entry : handlers.entrySet()) {
            out.add(entry.getKey() + "×" + entry.getValue().size());
        }
        return out;
    }
}
