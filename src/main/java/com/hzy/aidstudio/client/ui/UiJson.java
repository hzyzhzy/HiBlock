package com.hzy.aidstudio.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 声明式界面 JSON 的严格只读解析器：只产出 Map/List/String/Double/Boolean，
 * 不做任何表达式求值。深度、节点数、字符串长度都有固定上限，避免恶意嵌套拖垮客户端。
 */
public final class UiJson {
    public static final int MAX_LENGTH = 8192;
    private static final int MAX_DEPTH = 16;
    private static final int MAX_NODES = 2048;
    private static final int MAX_STRING = 4096;

    public static final class ParseException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ParseException(String message) {
            super(message);
        }
    }

    private final String text;
    private int pos;
    private int nodes;

    private UiJson(String text) {
        this.text = text;
    }

    public static Object parse(String json) {
        if (json == null) throw new ParseException("JSON 为空");
        if (json.length() > MAX_LENGTH) throw new ParseException("JSON 过长（上限 " + MAX_LENGTH + " 字符）");
        UiJson parser = new UiJson(json);
        parser.skipWhitespace();
        Object value = parser.value(0);
        parser.skipWhitespace();
        if (parser.pos != json.length()) throw parser.error("JSON 末尾有多余内容");
        return value;
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH) throw error("JSON 嵌套过深");
        if (++nodes > MAX_NODES) throw error("JSON 节点过多");
        if (pos >= text.length()) throw error("JSON 意外结束");
        char c = text.charAt(pos);
        return switch (c) {
            case '{' -> object(depth);
            case '[' -> array(depth);
            case '"' -> string();
            case 't' -> literal("true", Boolean.TRUE);
            case 'f' -> literal("false", Boolean.FALSE);
            case 'n' -> literal("null", null);
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) yield number();
                throw error("JSON 出现非法字符 '" + c + "'");
            }
        };
    }

    private Map<String, Object> object(int depth) {
        expect('{');
        Map<String, Object> out = new LinkedHashMap<>();
        skipWhitespace();
        if (peek('}')) {
            pos++;
            return out;
        }
        while (true) {
            skipWhitespace();
            if (!peek('"')) throw error("对象的键必须是字符串");
            String key = string();
            if (key.length() > 128) throw error("对象的键过长");
            skipWhitespace();
            expect(':');
            skipWhitespace();
            Object value = value(depth + 1);
            out.put(key, value);
            skipWhitespace();
            if (peek(',')) {
                pos++;
                continue;
            }
            expect('}');
            return out;
        }
    }

    private List<Object> array(int depth) {
        expect('[');
        List<Object> out = new ArrayList<>();
        skipWhitespace();
        if (peek(']')) {
            pos++;
            return out;
        }
        while (true) {
            skipWhitespace();
            out.add(value(depth + 1));
            skipWhitespace();
            if (peek(',')) {
                pos++;
                continue;
            }
            expect(']');
            return out;
        }
    }

    private String string() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (pos < text.length()) {
            char c = text.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c < 0x20) throw error("字符串含未转义控制字符");
            if (c != '\\') {
                sb.append(c);
                if (sb.length() > MAX_STRING) throw error("字符串过长");
                continue;
            }
            if (pos >= text.length()) throw error("转义序列不完整");
            char esc = text.charAt(pos++);
            switch (esc) {
                case '"', '\\', '/' -> sb.append(esc);
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    if (pos + 4 > text.length()) throw error("\\u 转义不完整");
                    String hex = text.substring(pos, pos + 4);
                    try {
                        sb.append((char) Integer.parseInt(hex, 16));
                    } catch (NumberFormatException e) {
                        throw error("\\u 转义非法");
                    }
                    pos += 4;
                }
                default -> throw error("不支持的转义字符");
            }
            if (sb.length() > MAX_STRING) throw error("字符串过长");
        }
        throw error("字符串未闭合");
    }

    private Object literal(String word, Object value) {
        if (!text.startsWith(word, pos)) throw error("JSON 字面量非法");
        pos += word.length();
        return value;
    }

    private Double number() {
        int start = pos;
        if (peek('-')) pos++;
        if (peek('0')) {
            pos++;
        } else if (pos < text.length() && text.charAt(pos) >= '1' && text.charAt(pos) <= '9') {
            while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
        } else {
            throw error("数字格式非法");
        }
        if (peek('.')) {
            pos++;
            int digits = pos;
            while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
            if (pos == digits) throw error("数字小数部分为空");
        }
        if (peek('e') || peek('E')) {
            pos++;
            if (peek('+') || peek('-')) pos++;
            int digits = pos;
            while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
            if (pos == digits) throw error("数字指数部分为空");
        }
        double value;
        try {
            value = Double.parseDouble(text.substring(start, pos));
        } catch (NumberFormatException e) {
            throw error("数字格式非法");
        }
        if (!Double.isFinite(value)) throw error("数字必须有限");
        return value;
    }

    private void skipWhitespace() {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
            else break;
        }
    }

    private boolean peek(char c) {
        return pos < text.length() && text.charAt(pos) == c;
    }

    private void expect(char c) {
        if (!peek(c)) throw error("期望 '" + c + "'");
        pos++;
    }

    private ParseException error(String message) {
        return new ParseException(message + "（位置 " + pos + "）");
    }
}
