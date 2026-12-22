package com.hzy.aidstudio.program;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deterministic stack VM. No threads, loops other than bounded jumps, calls or native code. */
public final class ProgramVm {
    private static final int MAX_STACK = ProgramLimits.MAX_STACK;
    private static final int MAX_STEPS = ProgramLimits.MAX_STEPS;

    private ProgramVm() {
    }

    /**
     * Runs all handlers of one event. Each handler is transactional for variables/timers:
     * a runtime error restores the pre-handler state and aborts remaining handlers.
     * External side effects already sent by actions are not undone.
     *
     * @return true if the program declared at least one handler for this event
     */
    public static boolean execute(ProgramDef def, ProgramState state, String event,
                                  Map<String, String> params, ProgramHost host, long nowTick) {
        List<ProgramDef.Handler> handlers = def.handlers.get(event);
        if (handlers == null || handlers.isEmpty()) return false;
        Map<String, String> safeParams = new LinkedHashMap<>();
        if (params != null) {
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                if (!ProgramLimits.EVENT_PARAMS.contains(entry.getKey())) continue;
                String value = entry.getValue();
                if (value.length() > ProgramLimits.MAX_STRING) value = value.substring(0, ProgramLimits.MAX_STRING);
                safeParams.put(entry.getKey(), value);
            }
        }
        // One shared budget for the whole event (all handlers), matching the documented 512-step event cap.
        int[] steps = {0};
        for (ProgramDef.Handler handler : handlers) {
            ProgramState backup = state.copy();
            ProgramContext ctx = new ProgramContext(def, state, event, safeParams, host, nowTick);
            try {
                runHandler(handler, ctx, steps);
            } catch (RuntimeException error) {
                state.restoreFrom(backup);
                String message = error instanceof ProgramException
                        ? error.getMessage()
                        : error.getClass().getSimpleName() + ": " + error.getMessage();
                host.onError(ctx, UiEventPolicy.escapeForLog(message == null ? "运行时错误" : message));
                break;
            }
        }
        return true;
    }

    private static void runHandler(ProgramDef.Handler handler, ProgramContext ctx, int[] steps) {
        Deque<Value> stack = new ArrayDeque<>();
        Instruction[] code = handler.code;
        ProgramState state = ctx.state;
        int pc = 0;
        while (pc < code.length) {
            if (++steps[0] > MAX_STEPS) throw new ProgramException("指令预算超限（每事件 " + MAX_STEPS + " 步）");
            Instruction in = code[pc++];
            switch (in.op()) {
                case PUSH_INT -> push(stack, Value.of(in.number()));
                case PUSH_STR -> push(stack, Value.of(in.text()));
                case LOAD_VAR -> {
                    Value declared = ctx.program.initialVars.get(in.text());
                    if (declared == null) throw new ProgramException("未声明变量：" + in.text());
                    Value current = state.get(in.text());
                    if (current.isString() != declared.isString()) current = declared;
                    push(stack, current);
                }
                case STORE_VAR -> {
                    Value declared = ctx.program.initialVars.get(in.text());
                    if (declared == null) throw new ProgramException("未声明变量：" + in.text());
                    Value value = pop(stack);
                    if (value.isString() != declared.isString()) throw new ProgramException("变量类型不匹配：" + in.text());
                    state.set(in.text(), value);
                }
                case PUSH_EVENT -> push(stack, Value.of(ctx.param(in.text())));
                case TO_INT -> {
                    Value value = pop(stack);
                    if (!value.isString()) {
                        push(stack, value);
                    } else {
                        try {
                            push(stack, Value.of(Long.parseLong(value.text().trim())));
                        } catch (NumberFormatException e) {
                            throw new ProgramException("to_int 无法解析整数：" + value.text());
                        }
                    }
                }
                case DROP -> pop(stack);
                case DUP -> push(stack, peek(stack));
                case ADD -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    push(stack, Value.of(number(a, "add") + number(b, "add")));
                }
                case SUB -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    push(stack, Value.of(number(a, "sub") - number(b, "sub")));
                }
                case MUL -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    push(stack, Value.of(number(a, "mul") * number(b, "mul")));
                }
                case DIV -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    long divisor = number(b, "div");
                    if (divisor == 0L) throw new ProgramException("div 除数为 0");
                    push(stack, Value.of(number(a, "div") / divisor));
                }
                case MOD -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    long divisor = number(b, "mod");
                    if (divisor == 0L) throw new ProgramException("mod 除数为 0");
                    push(stack, Value.of(number(a, "mod") % divisor));
                }
                case NEG -> push(stack, Value.of(-number(pop(stack), "neg")));
                case CAT -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    push(stack, Value.of(a.display() + b.display()));
                }
                case EQ -> pushBool(stack, valuesEqual(pop(stack), pop(stack)));
                case NE -> pushBool(stack, !valuesEqual(pop(stack), pop(stack)));
                case LT -> pushBool(stack, compare(pop(stack), pop(stack), 1));
                case LE -> pushBool(stack, compare(pop(stack), pop(stack), 2));
                case GT -> pushBool(stack, compare(pop(stack), pop(stack), 3));
                case GE -> pushBool(stack, compare(pop(stack), pop(stack), 4));
                case NOT -> pushBool(stack, !pop(stack).truthy());
                case AND -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    pushBool(stack, a.truthy() && b.truthy());
                }
                case OR -> {
                    Value b = pop(stack);
                    Value a = pop(stack);
                    pushBool(stack, a.truthy() || b.truthy());
                }
                case JMP -> pc = (int) in.number();
                case JZ -> {
                    if (!pop(stack).truthy()) pc = (int) in.number();
                }
                case JNZ -> {
                    if (pop(stack).truthy()) pc = (int) in.number();
                }
                case HALT -> {
                    return;
                }
                case ACT -> {
                    ActionRegistry.Entry entry = ActionRegistry.get(in.text());
                    if (entry == null) throw new ProgramException("动作未注册：" + in.text());
                    if (entry.arity() != in.arity()) throw new ProgramException("动作参数个数不符：" + in.text());
                    if (stack.size() < in.arity()) throw new ProgramException("栈下溢：动作 " + in.text() + " 需要 " + in.arity() + " 个参数");
                    List<Value> args = new ArrayList<>(in.arity());
                    for (int i = 0; i < in.arity(); i++) args.add(null);
                    for (int i = in.arity() - 1; i >= 0; i--) args.set(i, pop(stack));
                    entry.handler().execute(ctx, Collections.unmodifiableList(args));
                }
                case SCHEDULE -> {
                    long token = state.schedule(ctx.nowTick, in.number(), in.text());
                    push(stack, Value.of(token));
                }
                case CANCEL -> {
                    Value token = pop(stack);
                    if (token.isString()) throw new ProgramException("cancel 需要定时令牌整数");
                    state.cancel(token.number());
                }
                case CANCEL_ALL -> state.cancelAll();
                default -> throw new ProgramException("未实现的操作码：" + in.op());
            }
        }
    }

    private static long number(Value value, String op) {
        if (value.isString()) throw new ProgramException(op + " 需要整数，得到字符串");
        return value.number();
    }

    private static boolean valuesEqual(Value a, Value b) {
        if (a.isString() != b.isString()) return false;
        return a.isString() ? a.text().equals(b.text()) : a.number() == b.number();
    }

    /** kind: 1 lt, 2 le, 3 gt, 4 ge. Pops were (a=left, b=right). */
    private static boolean compare(Value right, Value left, int kind) {
        long a = number(left, "比较");
        long b = number(right, "比较");
        return switch (kind) {
            case 1 -> a < b;
            case 2 -> a <= b;
            case 3 -> a > b;
            default -> a >= b;
        };
    }

    private static void pushBool(Deque<Value> stack, boolean value) {
        push(stack, Value.of(value ? 1L : 0L));
    }

    private static void push(Deque<Value> stack, Value value) {
        if (stack.size() >= MAX_STACK) throw new ProgramException("栈溢出（上限 " + MAX_STACK + "）");
        stack.push(value);
    }

    private static Value pop(Deque<Value> stack) {
        if (stack.isEmpty()) throw new ProgramException("栈下溢");
        return stack.pop();
    }

    private static Value peek(Deque<Value> stack) {
        if (stack.isEmpty()) throw new ProgramException("栈下溢");
        return stack.peek();
    }
}
