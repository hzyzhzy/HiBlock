package com.hzy.aidstudio;

import net.minecraft.core.BlockPos;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Common bridge between the server UI packets and the Dist.CLIENT screen implementation.
 * The screen JSON is never interpreted here: the server only validates/forwards it and the client
 * registers {@link Hooks} on its main thread. All packet entry points arrive on the client main thread.
 */
public final class ProgramUiBus {
    public record Open(BlockPos pos, String programId, long programRevision, String uiId, String designId, Map<String, String> state) {
        public Open {
            pos = pos.immutable();
            state = Collections.unmodifiableMap(new LinkedHashMap<>(state));
        }
    }

    public record Refresh(BlockPos pos, String programId, long programRevision, String uiId, Map<String, String> state) {
        public Refresh {
            pos = pos.immutable();
            state = Collections.unmodifiableMap(new LinkedHashMap<>(state));
        }
    }

    public record Close(BlockPos pos, String uiId) {
        public Close {
            pos = pos.immutable();
        }
    }

    public interface Hooks {
        void open(Open ui);

        void refresh(Refresh ui);

        void close(Close ui);
    }

    public record ProgramScreens(String programId, long revision, Map<String, String> screens) {
    }

    private static volatile Hooks hooks;
    private static final Map<String, ProgramScreens> PROGRAMS = new ConcurrentHashMap<>();
    private static final AtomicLong EPOCH = new AtomicLong();

    private ProgramUiBus() {
    }

    public static void setHooks(Hooks next) {
        hooks = next;
    }

    public static Hooks hooks() {
        return hooks;
    }

    public static void openLocal(Open ui) {
        Hooks current = hooks;
        if (current == null) return;
        try {
            current.open(ui);
        } catch (RuntimeException e) {
            AIStudio.LOGGER.error("aidstudio 客户端界面打开回调失败", e);
        }
    }

    public static void refreshLocal(Refresh ui) {
        Hooks current = hooks;
        if (current == null) return;
        try {
            current.refresh(ui);
        } catch (RuntimeException e) {
            AIStudio.LOGGER.error("aidstudio 客户端界面刷新回调失败", e);
        }
    }

    public static void closeLocal(Close ui) {
        Hooks current = hooks;
        if (current == null) return;
        try {
            current.close(ui);
        } catch (RuntimeException e) {
            AIStudio.LOGGER.error("aidstudio 客户端界面关闭回调失败", e);
        }
    }

    // ----- client-side mirror of program screens (filled by Net handlers on the client main thread) -----

    public static void acceptProgramFromServer(String programId, long revision, Map<String, String> screens) {
        if (programId == null) return;
        PROGRAMS.put(programId, new ProgramScreens(programId, revision,
                Collections.unmodifiableMap(new LinkedHashMap<>(screens == null ? Map.of() : screens))));
        EPOCH.incrementAndGet();
    }

    public static void removeProgramFromServer(String programId) {
        if (programId != null && PROGRAMS.remove(programId) != null) EPOCH.incrementAndGet();
    }

    public static void clearProgramsFromServer() {
        PROGRAMS.clear();
        EPOCH.incrementAndGet();
    }

    public static ProgramScreens program(String programId) {
        return programId == null ? null : PROGRAMS.get(programId);
    }

    /** Raw declarative screen JSON for (programId, uiId), or null if not synced / not declared. */
    public static String findScreen(String programId, String uiId) {
        ProgramScreens entry = program(programId);
        return entry == null ? null : entry.screens().get(uiId);
    }

    public static Map<String, ProgramScreens> programs() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(PROGRAMS));
    }

    public static long epoch() {
        return EPOCH.get();
    }
}
