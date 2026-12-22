package com.hzy.aidstudio.program;

/** Any invalid program definition or aborted execution. Never escapes the server event loop. */
public final class ProgramException extends RuntimeException {
    public ProgramException(String message) {
        super(message);
    }
}
