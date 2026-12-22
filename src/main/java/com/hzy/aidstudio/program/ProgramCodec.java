package com.hzy.aidstudio.program;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Strict parser for {@code aidstudio.program/1}. Only known fields, opcodes and registered actions are accepted. */
public final class ProgramCodec {
    private static final Set<String> ROOT_FIELDS = Set.of("schema", "id", "why", "vars", "handlers", "screens");
    private static final Set<String> HANDLER_FIELDS = Set.of("on", "do");
    private static final Set<String> NULLARY_OPS = Set.of(
            "to_int", "drop", "dup", "add", "sub", "mul", "div", "mod", "neg", "cat",
            "eq", "ne", "lt", "le", "gt", "ge", "not", "and", "or", "halt", "cancel", "cancel_all");

    private ProgramCodec() {
    }

    public static ProgramDef parse(String json) {
        return parse(json, 1L);
    }

    public static ProgramDef parse(String json, long revision) {
        if (json == null || json.isBlank() || json.length() > ProgramLimits.MAX_JSON_CHARS) {
            throw new ProgramException("程序 JSON 过长或为空（上限 " + ProgramLimits.MAX_JSON_CHARS + " 字符）");
        }
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) throw new ProgramException("程序 JSON 顶层必须是对象");
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new ProgramException("程序 JSON 解析失败：" + e.getMessage());
        }
        onlyFields(root, ROOT_FIELDS, "程序");
        String schema = requiredString(root, "schema", 64);
        if (!ProgramLimits.SCHEMA.equals(schema)) {
            throw new ProgramException("不支持的 schema：" + schema + "（当前为 " + ProgramLimits.SCHEMA + "）");
        }
        String id = requiredString(root, "id", 64);
        if (!id.matches(ProgramLimits.ID_PATTERN)) throw new ProgramException("程序 id 须匹配 " + ProgramLimits.ID_PATTERN);
        String why = requiredString(root, "why", 256).trim();
        if (why.length() < 8) throw new ProgramException("why 至少 8 个字符，说明该交互程序存在的必要性");

        Map<String, Value> vars = new LinkedHashMap<>();
        if (root.has("vars")) {
            JsonElement rawVars = root.get("vars");
            if (!rawVars.isJsonObject()) throw new ProgramException("vars 必须是对象");
            JsonObject object = rawVars.getAsJsonObject();
            if (object.size() > ProgramLimits.MAX_VARS) throw new ProgramException("变量数超过上限 " + ProgramLimits.MAX_VARS);
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                String name = entry.getKey();
                if (name.length() > ProgramLimits.MAX_ID_LEN || !name.matches(ProgramLimits.VAR_PATTERN)) {
                    throw new ProgramException("变量名须匹配 " + ProgramLimits.VAR_PATTERN + "：" + name);
                }
                vars.put(name, initialValue(name, entry.getValue()));
            }
        }

        JsonElement rawHandlers = root.get("handlers");
        if (rawHandlers == null || !rawHandlers.isJsonArray()) throw new ProgramException("handlers 必须是数组");
        JsonArray handlerArray = rawHandlers.getAsJsonArray();
        if (handlerArray.size() < 1 || handlerArray.size() > ProgramLimits.MAX_HANDLERS) {
            throw new ProgramException("handlers 数量须为 1–" + ProgramLimits.MAX_HANDLERS);
        }
        Map<String, List<ProgramDef.Handler>> byEvent = new LinkedHashMap<>();
        int totalInstructions = 0;
        for (int h = 0; h < handlerArray.size(); h++) {
            JsonElement rawHandler = handlerArray.get(h);
            if (!rawHandler.isJsonObject()) throw new ProgramException("handlers[" + h + "] 必须是对象");
            JsonObject handler = rawHandler.getAsJsonObject();
            onlyFields(handler, HANDLER_FIELDS, "handlers[" + h + "]");
            String event = requiredString(handler, "on", 32);
            if (!ProgramLimits.EVENTS.contains(event)) throw new ProgramException("不支持的事件：" + event);
            JsonElement rawCode = handler.get("do");
            if (rawCode == null || !rawCode.isJsonArray()) throw new ProgramException("handlers[" + h + "].do 必须是数组");
            JsonArray codeArray = rawCode.getAsJsonArray();
            if (codeArray.size() < 1 || codeArray.size() > ProgramLimits.MAX_CODE_PER_HANDLER) {
                throw new ProgramException("单个 handler 指令数须为 1–" + ProgramLimits.MAX_CODE_PER_HANDLER);
            }
            totalInstructions += codeArray.size();
            if (totalInstructions > ProgramLimits.MAX_TOTAL_CODE) {
                throw new ProgramException("程序总指令数超过上限 " + ProgramLimits.MAX_TOTAL_CODE);
            }
            List<Instruction> compiled = new ArrayList<>();
            List<Integer> jumpSites = new ArrayList<>();
            for (int i = 0; i < codeArray.size(); i++) {
                Instruction instruction = parseInstruction(codeArray.get(i), vars, "handlers[" + h + "].do[" + i + "]");
                if (instruction.op() == Instruction.Op.JMP || instruction.op() == Instruction.Op.JZ || instruction.op() == Instruction.Op.JNZ) {
                    jumpSites.add(i);
                }
                compiled.add(instruction);
            }
            for (int site : jumpSites) {
                long target = compiled.get(site).number();
                if (target < 0 || target > compiled.size()) {
                    throw new ProgramException("handlers[" + h + "].do[" + site + "] 跳转目标越界：" + target);
                }
            }
            byEvent.computeIfAbsent(event, ignored -> new ArrayList<>()).add(new ProgramDef.Handler(event, compiled));
        }
        Map<String, String> screens = new LinkedHashMap<>();
        if (root.has("screens")) {
            JsonElement rawScreens = root.get("screens");
            if (!rawScreens.isJsonObject()) throw new ProgramException("screens 必须是对象（uiId → 声明式 UI 对象）");
            JsonObject screenObject = rawScreens.getAsJsonObject();
            if (screenObject.size() > ProgramLimits.MAX_SCREENS) throw new ProgramException("screens 数量超过上限 " + ProgramLimits.MAX_SCREENS);
            int[] nodes = {0};
            for (Map.Entry<String, JsonElement> entry : screenObject.entrySet()) {
                String uiId = entry.getKey();
                if (!uiId.matches(ProgramLimits.UI_ID_PATTERN)) throw new ProgramException("screens 的 uiId 须匹配 " + ProgramLimits.UI_ID_PATTERN + "：" + uiId);
                if (!entry.getValue().isJsonObject()) throw new ProgramException("screens[" + uiId + "] 必须是声明式 UI 对象（不接受字符串或代码）");
                String serialized = entry.getValue().toString();
                if (serialized.length() > ProgramLimits.MAX_SCREEN_JSON_CHARS) throw new ProgramException("screens[" + uiId + "] 超过 " + ProgramLimits.MAX_SCREEN_JSON_CHARS + " 字符");
                validateUiNode(entry.getValue(), 0, nodes, uiId);
                screens.put(uiId, serialized);
            }
        }
        return new ProgramDef(id, why, json.trim(), revision, vars, byEvent, screens, totalInstructions);
    }

    /** Structural whitelist: finite node/depth/size bounds, identifier keys and an explicit dangerous-key denylist. */
    private static void validateUiNode(JsonElement element, int depth, int[] nodes, String uiId) {
        if (++nodes[0] > ProgramLimits.MAX_UI_NODES) throw new ProgramException("screens[" + uiId + "] UI 节点数超过上限 " + ProgramLimits.MAX_UI_NODES);
        if (depth > ProgramLimits.MAX_UI_DEPTH) throw new ProgramException("screens[" + uiId + "] UI 嵌套超过 " + ProgramLimits.MAX_UI_DEPTH + " 层");
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (object.size() > ProgramLimits.MAX_UI_OBJECT_KEYS) throw new ProgramException("screens[" + uiId + "] 单个 UI 对象键数超过 " + ProgramLimits.MAX_UI_OBJECT_KEYS);
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                String key = entry.getKey();
                if (!key.matches(ProgramLimits.UI_KEY_PATTERN)) throw new ProgramException("screens[" + uiId + "] UI 键不在白名单模式内：" + key);
                if (ProgramLimits.UI_DENY_KEYS.contains(key.toLowerCase(Locale.ROOT))) throw new ProgramException("screens[" + uiId + "] UI 键被禁止（声明式界面不允许代码/命令/URL）：" + key);
                validateUiNode(entry.getValue(), depth + 1, nodes, uiId);
            }
        } else if (element.isJsonArray()) {
            JsonArray array = element.getAsJsonArray();
            if (array.size() > ProgramLimits.MAX_UI_ARRAY) throw new ProgramException("screens[" + uiId + "] UI 数组超过 " + ProgramLimits.MAX_UI_ARRAY + " 项");
            for (JsonElement child : array) validateUiNode(child, depth + 1, nodes, uiId);
        } else if (element.isJsonPrimitive()) {
            var primitive = element.getAsJsonPrimitive();
            if (primitive.isString()) {
                if (primitive.getAsString().length() > ProgramLimits.MAX_STRING) throw new ProgramException("screens[" + uiId + "] UI 字符串超过 " + ProgramLimits.MAX_STRING + " 字符");
            } else if (primitive.isNumber()) {
                try {
                    if (!Double.isFinite(primitive.getAsDouble())) throw new ProgramException("screens[" + uiId + "] UI 数值必须是有限数");
                } catch (NumberFormatException e) {
                    throw new ProgramException("screens[" + uiId + "] UI 数值非法");
                }
            } else if (!primitive.isBoolean()) {
                throw new ProgramException("screens[" + uiId + "] UI 只允许字符串/有限数值/布尔");
            }
        } else {
            throw new ProgramException("screens[" + uiId + "] UI 只允许对象/数组/字符串/有限数值/布尔，不允许 null");
        }
    }

    private static Value initialValue(String name, JsonElement raw) {
        if (raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString()) {
            String text = raw.getAsString();
            if (text.length() > ProgramLimits.MAX_STRING) throw new ProgramException("变量 " + name + " 字符串超过 " + ProgramLimits.MAX_STRING + " 字符");
            return Value.of(text);
        }
        long number = requireLong(raw, "变量 " + name + " 初始值");
        if (Math.abs(number) > ProgramLimits.MAX_INT_CONST) throw new ProgramException("变量 " + name + " 数值超出 ±" + ProgramLimits.MAX_INT_CONST);
        return Value.of(number);
    }

    private static Instruction parseInstruction(JsonElement raw, Map<String, Value> vars, String where) {
        if (!raw.isJsonArray()) throw new ProgramException(where + " 必须是 [操作码, ...] 数组");
        JsonArray parts = raw.getAsJsonArray();
        if (parts.size() < 1 || !parts.get(0).isJsonPrimitive() || !parts.get(0).getAsJsonPrimitive().isString()) {
            throw new ProgramException(where + " 缺少字符串操作码");
        }
        String op = parts.get(0).getAsString();
        if ("const".equals(op)) {
            exactly(parts, 2, op);
            JsonElement value = parts.get(1);
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                String text = value.getAsString();
                if (text.length() > ProgramLimits.MAX_STRING) throw new ProgramException(where + " 字符串常量超过 " + ProgramLimits.MAX_STRING + " 字符");
                return Instruction.text(Instruction.Op.PUSH_STR, text);
            }
            long number = requireLong(value, where + " 的 const 数值");
            if (Math.abs(number) > ProgramLimits.MAX_INT_CONST) throw new ProgramException(where + " const 数值超出 ±" + ProgramLimits.MAX_INT_CONST);
            return Instruction.number(Instruction.Op.PUSH_INT, number);
        }
        if ("load".equals(op) || "store".equals(op)) {
            exactly(parts, 2, op);
            String name = requireString(parts.get(1), where + " 的变量名");
            if (!vars.containsKey(name)) throw new ProgramException(where + " 引用了未声明变量：" + name);
            return Instruction.text("load".equals(op) ? Instruction.Op.LOAD_VAR : Instruction.Op.STORE_VAR, name);
        }
        if ("event".equals(op)) {
            exactly(parts, 2, op);
            String key = requireString(parts.get(1), where + " 的事件参数名");
            if (!ProgramLimits.EVENT_PARAMS.contains(key)) throw new ProgramException(where + " 不允许读取事件参数：" + key);
            return Instruction.text(Instruction.Op.PUSH_EVENT, key);
        }
        if ("jmp".equals(op) || "jz".equals(op) || "jnz".equals(op)) {
            exactly(parts, 2, op);
            long target = requireLong(parts.get(1), where + " 的跳转目标");
            if (target < 0 || target > ProgramLimits.MAX_CODE_PER_HANDLER) throw new ProgramException(where + " 跳转目标越界：" + target);
            Instruction.Op jump = switch (op) {
                case "jmp" -> Instruction.Op.JMP;
                case "jz" -> Instruction.Op.JZ;
                default -> Instruction.Op.JNZ;
            };
            return Instruction.number(jump, target);
        }
        if ("act".equals(op)) {
            exactly(parts, 3, op);
            String actionId = requireString(parts.get(1), where + " 的动作名");
            if (actionId.length() > ProgramLimits.MAX_ACTION_ID || !actionId.matches(ProgramLimits.ACTION_PATTERN)) {
                throw new ProgramException(where + " 动作 id 须匹配 " + ProgramLimits.ACTION_PATTERN);
            }
            long arity = requireLong(parts.get(2), where + " 的动作参数个数");
            if (arity < 0 || arity > ProgramLimits.MAX_ACTION_ARITY) throw new ProgramException(where + " 动作参数个数须为 0–" + ProgramLimits.MAX_ACTION_ARITY);
            ActionRegistry.Entry entry = ActionRegistry.get(actionId);
            if (entry == null) throw new ProgramException(where + " 动作未注册：" + actionId);
            if (entry.arity() != arity) throw new ProgramException(where + " 动作 " + actionId + " 需要 " + entry.arity() + " 个参数，声明为 " + arity);
            return Instruction.action(actionId, (int) arity);
        }
        if ("schedule".equals(op)) {
            if (parts.size() < 2 || parts.size() > 3) throw new ProgramException(where + " schedule 需要 [\"schedule\", 延迟tick, 可选标签]");
            long delay = requireLong(parts.get(1), where + " 的 schedule 延迟");
            if (delay < 1 || delay > ProgramLimits.MAX_DELAY_TICKS) throw new ProgramException(where + " schedule 延迟须为 1–" + ProgramLimits.MAX_DELAY_TICKS + " tick");
            String tag = "";
            if (parts.size() == 3) {
                tag = requireString(parts.get(2), where + " 的 schedule 标签");
                if (!tag.matches(ProgramLimits.TAG_PATTERN)) throw new ProgramException(where + " schedule 标签须匹配 " + ProgramLimits.TAG_PATTERN);
            }
            return Instruction.schedule(delay, tag);
        }
        if (NULLARY_OPS.contains(op)) {
            exactly(parts, 1, op);
            return Instruction.simple(switch (op) {
                case "to_int" -> Instruction.Op.TO_INT;
                case "drop" -> Instruction.Op.DROP;
                case "dup" -> Instruction.Op.DUP;
                case "add" -> Instruction.Op.ADD;
                case "sub" -> Instruction.Op.SUB;
                case "mul" -> Instruction.Op.MUL;
                case "div" -> Instruction.Op.DIV;
                case "mod" -> Instruction.Op.MOD;
                case "neg" -> Instruction.Op.NEG;
                case "cat" -> Instruction.Op.CAT;
                case "eq" -> Instruction.Op.EQ;
                case "ne" -> Instruction.Op.NE;
                case "lt" -> Instruction.Op.LT;
                case "le" -> Instruction.Op.LE;
                case "gt" -> Instruction.Op.GT;
                case "ge" -> Instruction.Op.GE;
                case "not" -> Instruction.Op.NOT;
                case "and" -> Instruction.Op.AND;
                case "or" -> Instruction.Op.OR;
                case "halt" -> Instruction.Op.HALT;
                case "cancel" -> Instruction.Op.CANCEL;
                case "cancel_all" -> Instruction.Op.CANCEL_ALL;
                default -> throw new ProgramException(where + " 未知操作码：" + op);
            });
        }
        throw new ProgramException(where + " 未知操作码或被禁止的指令：" + op);
    }

    private static void exactly(JsonArray parts, int count, String op) {
        if (parts.size() != count) throw new ProgramException("操作码 " + op + " 需要 " + count + " 个元素，实际 " + parts.size());
    }

    private static void onlyFields(JsonObject object, Set<String> allowed, String what) {
        for (String key : object.keySet()) {
            if (!allowed.contains(key)) throw new ProgramException(what + " 含未知字段：" + key);
        }
    }

    private static String requiredString(JsonObject object, String key, int maxLength) {
        JsonElement raw = object.get(key);
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
            throw new ProgramException("缺少字符串字段 " + key);
        }
        String value = raw.getAsString();
        if (value.isBlank()) throw new ProgramException("字段 " + key + " 不能为空");
        if (value.length() > maxLength) throw new ProgramException("字段 " + key + " 超过 " + maxLength + " 字符");
        return value;
    }

    private static String requireString(JsonElement raw, String what) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) throw new ProgramException(what + " 必须是字符串");
        return raw.getAsString();
    }

    private static long requireLong(JsonElement raw, String what) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) throw new ProgramException(what + " 必须是整数");
        String text = raw.getAsString();
        if (!text.matches("-?[0-9]+")) throw new ProgramException(what + " 必须是整数，不能是小数或科学计数法");
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new ProgramException(what + " 超出 64 位整数范围");
        }
    }
}
