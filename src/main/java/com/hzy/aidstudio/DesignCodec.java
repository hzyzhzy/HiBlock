package com.hzy.aidstudio;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Parses the JSON sent by an AI builder or a test fixture. Images are validated before registration. */
public final class DesignCodec {
    private DesignCodec() {}

    public static DesignDef parse(String json, long revision) {
        return parse(json, revision, MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY);
    }

    /** Parses a definition and validates material_N against this world's active capacity (material_0..capacity-1). */
    public static DesignDef parse(String json, long revision, int activeCapacity) {
        MaterialSlotPolicy.requireValidCapacity(activeCapacity);
        if (json == null || json.length() > 28000) throw new IllegalArgumentException("定义 JSON 过长或为空（上限 28000 字符）");
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        String id = requiredString(root, "id");
        String label = requiredString(root, "label");
        String why = requiredString(root, "why");
        String kindName = requiredString(root, "kind").toLowerCase();
        DesignDef.Kind kind = switch (kindName) {
            case "material", "standard" -> DesignDef.Kind.MATERIAL;
            case "object", "voxel" -> DesignDef.Kind.OBJECT;
            default -> throw new IllegalArgumentException("kind 只能是 material 或 object");
        };
        if (!root.has("textures") || !root.get("textures").isJsonArray()) throw new IllegalArgumentException("需要 textures 数组（反照率）");
        JsonArray textures = root.getAsJsonArray("textures");
        if (textures.size() < 1 || textures.size() > DesignDef.MAX_MATERIALS) throw new IllegalArgumentException("textures 须为 1–8 张");
        byte[] normals = decodeLayer(root, "normals", textures.size());
        byte[] pbrs = decodeLayer(root, "pbrs", textures.size());
        byte[] rgba = new byte[textures.size() * DesignDef.TEXTURE_BYTES];
        for (int i = 0; i < textures.size(); i++) decodePng(textures.get(i).getAsString(), rgba, i * DesignDef.TEXTURE_BYTES);
        DesignDef.Interaction interaction = parseInteraction(root);
        if (kind == DesignDef.Kind.MATERIAL) {
            if (textures.size() != 1) throw new IllegalArgumentException("标准材质只能用一张贴图");
            int slot = MaterialSlotPolicy.parseMaterialSlot(id);
            if (slot < 0 || !MaterialSlotPolicy.isSlotActive(slot, activeCapacity)) {
                throw new IllegalArgumentException("标准材质 id 须为 material_0 … material_" + (activeCapacity - 1)
                        + "（当前启用材质槽 " + activeCapacity + "/" + MaterialSlotPolicy.MAX_MATERIAL_SLOTS
                        + "；隐藏槽位需等待下次重启自动扩容）");
            }
            return DesignDef.material(slot, label, rgba, normals, pbrs, why, interaction, revision);
        }
        int grid = integer(root, "grid", 16);
        int width = integer(root, "width", 1);
        int height = integer(root, "height", 1);
        int depth = integer(root, "depth", 1);
        long volumeLong = (long) width * grid * height * grid * depth * grid;
        if (volumeLong > DesignDef.MAX_SAMPLES) throw new IllegalArgumentException("体素总数超过 " + DesignDef.MAX_SAMPLES + "；降低 grid 或占地");
        int volume = (int) volumeLong;
        byte[] cells = new byte[volume];
        if (!root.has("runs") || !root.get("runs").isJsonArray()) throw new IllegalArgumentException("object 需要 runs: [[材质索引,连续格数],…]，索引 0 表示空");
        int cursor = 0;
        for (JsonElement element : root.getAsJsonArray("runs")) {
            JsonArray pair = element.getAsJsonArray();
            if (pair.size() != 2) throw new IllegalArgumentException("每个 run 必须为 [材质索引,格数]");
            int mat = pair.get(0).getAsInt();
            int count = pair.get(1).getAsInt();
            if (mat < 0 || mat > textures.size() || count < 0 || cursor + count > volume) throw new IllegalArgumentException("run 超出体素范围或贴图索引");
            for (int i = 0; i < count; i++) cells[cursor++] = (byte) mat;
        }
        if (cursor != volume) throw new IllegalArgumentException("runs 总长度 " + cursor + "，应为 " + volume);
        return new DesignDef(id, label, kind, grid, width, height, depth, textures.size(), rgba, normals, pbrs, cells, why, interaction, revision);
    }

    private static byte[] decodeLayer(JsonObject root, String field, int materials) {
        JsonElement element = root.get(field);
        if (element == null || !element.isJsonArray()) throw new IllegalArgumentException("缺少必填的 " + field + " 贴图数组（每个材质必须配法线图与 PBR 图）");
        JsonArray layer = element.getAsJsonArray();
        if (layer.size() != materials) throw new IllegalArgumentException(field + " 数量必须与 textures 一致");
        byte[] data = new byte[materials * DesignDef.TEXTURE_BYTES];
        for (int i = 0; i < materials; i++) decodePng(layer.get(i).getAsString(), data, i * DesignDef.TEXTURE_BYTES);
        return data;
    }

    private static DesignDef.Interaction parseInteraction(JsonObject root) {
        if (!root.has("interaction") || root.get("interaction").isJsonNull()) return null;
        JsonElement raw = root.get("interaction");
        if (!raw.isJsonObject()) throw new IllegalArgumentException("interaction 必须是对象（当前支持 message/sound；界面交互协议另行扩展）");
        JsonObject obj = raw.getAsJsonObject();
        String message = optionalText(obj, "message");
        String sound = optionalText(obj, "sound");
        if (message == null && sound == null) throw new IllegalArgumentException("interaction 至少提供 message 或 sound");
        float volume = obj.has("volume") ? obj.get("volume").getAsFloat() : 1.0f;
        float pitch = obj.has("pitch") ? obj.get("pitch").getAsFloat() : 1.0f;
        return new DesignDef.Interaction(message, sound, volume, pitch);
    }

    private static String optionalText(JsonObject root, String name) {
        if (!root.has(name) || root.get(name).isJsonNull()) return null;
        JsonElement e = root.get(name);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(name + " 必须是字符串");
        return e.getAsString();
    }

    private static String requiredString(JsonObject root, String name) {
        JsonElement e = root.get(name);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString() || e.getAsString().isBlank())
            throw new IllegalArgumentException("缺少字符串字段 " + name);
        return e.getAsString();
    }

    private static int integer(JsonObject root, String name, int fallback) {
        return root.has(name) ? root.get(name).getAsInt() : fallback;
    }

    private static void decodePng(String encoded, byte[] out, int offset) {
        try {
            int comma = encoded.indexOf(',');
            String payload = encoded.startsWith("data:") && comma >= 0 ? encoded.substring(comma + 1) : encoded;
            byte[] png = Base64.getDecoder().decode(payload);
            if (png.length > 4096) throw new IllegalArgumentException("单张 PNG 上限 4096 字节");
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            if (image == null || image.getWidth() != DesignDef.TEXTURE || image.getHeight() != DesignDef.TEXTURE)
                throw new IllegalArgumentException("每张贴图必须是 16×16 PNG");
            for (int y = 0; y < DesignDef.TEXTURE; y++) {
                for (int x = 0; x < DesignDef.TEXTURE; x++) {
                    int argb = image.getRGB(x, y);
                    int at = offset + (y * DesignDef.TEXTURE + x) * 4;
                    out[at] = (byte) (argb >> 16);
                    out[at + 1] = (byte) (argb >> 8);
                    out[at + 2] = (byte) argb;
                    out[at + 3] = (byte) (argb >>> 24);
                }
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("PNG 解码失败：" + e.getMessage(), e);
        }
    }
}
