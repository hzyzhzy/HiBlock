package com.hzy.aidstudio.program;

import java.util.Set;

/** Fixed sandbox bounds shared by the codec, VM and live host. */
public final class ProgramLimits {
    public static final String SCHEMA = "aidstudio.program/1";
    public static final int MAX_JSON_CHARS = 16384;
    public static final int MAX_ID_LEN = 32;
    public static final int MAX_VARS = 16;
    public static final int MAX_HANDLERS = 12;
    public static final int MAX_CODE_PER_HANDLER = 256;
    public static final int MAX_TOTAL_CODE = 1024;
    public static final int MAX_ACTION_ARITY = 8;
    public static final int MAX_STACK = 32;
    public static final int MAX_STEPS = 512;
    public static final int MAX_TIMERS = 8;
    public static final int MAX_DELAY_TICKS = 72000;
    public static final int MAX_STRING = 160;
    public static final int MAX_ACTION_ID = 40;
    public static final long MAX_INT_CONST = 1_000_000_000L;
    public static final int MAX_UI_EVENT_CONTROL = 48;
    public static final int MAX_UI_EVENT_ACTION = 24;
    public static final int MAX_REGISTERED_ACTIONS = 64;
    public static final int MAX_SCREENS = 8;
    public static final int MAX_SCREEN_JSON_CHARS = 4096;
    public static final int MAX_UI_DEPTH = 8;
    public static final int MAX_UI_NODES = 512;
    public static final int MAX_UI_ARRAY = 32;
    public static final int MAX_UI_OBJECT_KEYS = 32;

    public static final String ID_PATTERN = "[a-z][a-z0-9_]{1,31}";
    public static final String VAR_PATTERN = "[a-z][a-z0-9_]{0,15}";
    public static final String ACTION_PATTERN = "[a-z][a-z0-9_.]{0,39}";
    public static final String UI_ID_PATTERN = "[a-z0-9_.-]{1,32}";
    public static final String TAG_PATTERN = "[a-z0-9_.-]{0,32}";
    public static final String RESOURCE_PATTERN = "[a-z0-9_.-]+:[a-z0-9_./-]+";
    public static final String UI_KEY_PATTERN = "[A-Za-z][A-Za-z0-9_-]{0,23}";
    public static final Set<String> UI_DENY_KEYS = Set.of(
            "eval", "script", "javascript", "js", "command", "cmd", "exec", "run",
            "import", "require", "class", "function", "url", "href", "src", "html",
            "__proto__", "prototype", "constructor");

    public static final Set<String> EVENTS = Set.of("use", "attack", "step", "leave", "neighbor", "redstone", "timer", "ui");
    public static final Set<String> EVENT_PARAMS = Set.of(
            "player", "entity", "entity_id", "block", "value", "control", "action", "tag",
            "token", "hand", "sneaking", "side", "power", "ui", "neighbor");
    public static final Set<String> VARIANTS = Set.of("full", "slab", "stairs");

    private ProgramLimits() {
    }
}
