package com.hzy.aidstudio.program;

/** Immutable compiled instruction. Operand meaning depends on {@link Op}. */
public record Instruction(Op op, long number, String text, int arity) {
    public enum Op {
        PUSH_INT, PUSH_STR, LOAD_VAR, STORE_VAR, PUSH_EVENT, TO_INT,
        DROP, DUP, ADD, SUB, MUL, DIV, MOD, NEG, CAT,
        EQ, NE, LT, LE, GT, GE, NOT, AND, OR,
        JMP, JZ, JNZ, HALT, ACT, SCHEDULE, CANCEL, CANCEL_ALL
    }

    public static Instruction simple(Op op) {
        return new Instruction(op, 0, "", 0);
    }

    public static Instruction text(Op op, String text) {
        return new Instruction(op, 0, text, 0);
    }

    public static Instruction number(Op op, long number) {
        return new Instruction(op, number, "", 0);
    }

    public static Instruction action(String actionId, int arity) {
        return new Instruction(Op.ACT, 0, actionId, arity);
    }

    public static Instruction schedule(long delay, String tag) {
        return new Instruction(Op.SCHEDULE, delay, tag, 0);
    }
}
