package com.hzy.aidstudio.program;

/** Program value: a long integer or a length-bounded string. */
public record Value(boolean isString, long number, String text) {
    public Value {
        if (isString) {
            if (text == null) text = "";
            if (text.length() > ProgramLimits.MAX_STRING) throw new ProgramException("字符串超过 " + ProgramLimits.MAX_STRING + " 字符");
            number = 0;
        } else {
            text = "";
        }
    }

    public static Value of(long number) {
        return new Value(false, number, "");
    }

    public static Value of(String text) {
        return new Value(true, 0, text);
    }

    public boolean truthy() {
        return isString ? !text.isEmpty() : number != 0;
    }

    public String display() {
        return isString ? text : Long.toString(number);
    }
}
