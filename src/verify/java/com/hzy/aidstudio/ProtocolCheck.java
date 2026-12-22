package com.hzy.aidstudio;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.nbt.CompoundTag;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

/** Standalone protocol checks; no server or world is opened. */
public final class ProtocolCheck {
    private static int checks;

    public static void main(String[] args) throws Exception {
        byte[] png = png(16, 16, 0xff728780);
        String encoded = Base64.getEncoder().encodeToString(png);
        JsonObject material = base("material_4", "雾蓝灰砖", "material", "现有灰色系没有同色阶且能同时提供三形态的套系");
        JsonArray materialAlbedo = new JsonArray(); materialAlbedo.add(encoded);
        material.add("textures", materialAlbedo);
        JsonArray materialNormals = new JsonArray(); materialNormals.add(Base64.getEncoder().encodeToString(png(16, 16, 0xff8080ff)));
        JsonArray materialPbr = new JsonArray(); materialPbr.add(Base64.getEncoder().encodeToString(png(16, 16, 0xffcc00ff)));
        material.add("normals", materialNormals); material.add("pbrs", materialPbr);
        JsonObject interaction = new JsonObject();
        interaction.addProperty("message", "欢迎使用站务终端"); interaction.addProperty("sound", "minecraft:block.bell.use");
        material.add("interaction", interaction);
        DesignDef mat = DesignCodec.parse(material.toString(), 7);
        expect(mat.kind == DesignDef.Kind.MATERIAL && mat.materialCount == 1 && mat.rgba.length == 1024, "material decode");
        expect(mat.normals.length == 1024 && mat.pbrs.length == 1024 && mat.interaction != null, "mandatory PBR maps and optional interaction");
        expect(mat.grid == 16 && mat.width == 1 && mat.revision == 7, "material dimensions");
        CompoundTag matTag = mat.toTag();
        expect(DesignDef.fromTag(matTag).rgba.length == 1024 && DesignDef.fromTag(matTag).label.equals("雾蓝灰砖"), "material NBT roundtrip");

        JsonObject object = base("bench_back", "弧形靠背", "object", "整砖半砖楼梯无法形成连续凹曲面，现有家具没有此轮廓");
        object.addProperty("grid", 4);
        object.addProperty("width", 2);
        object.addProperty("height", 2);
        object.addProperty("depth", 1);
        JsonArray textures = new JsonArray();
        textures.add(encoded);
        textures.add(Base64.getEncoder().encodeToString(png(16, 16, 0xff4c5b60)));
        object.add("textures", textures);
        JsonArray normals = new JsonArray();
        for (int i = 0; i < 2; i++) normals.add(Base64.getEncoder().encodeToString(png(16, 16, 0xff8080ff)));
        JsonArray pbrs = new JsonArray();
        for (int i = 0; i < 2; i++) pbrs.add(Base64.getEncoder().encodeToString(png(16, 16, 0xffcc00ff)));
        object.add("normals", normals); object.add("pbrs", pbrs);
        JsonArray runs = new JsonArray();
        for (int y = 0; y < 8; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 8; x++) {
                    int materialIndex = (y < 3 && x >= 1 && x <= 6) || (x == 0 || x == 7) ? 1 + ((x + y) & 1) : 0;
                    JsonArray run = new JsonArray();
                    run.add(materialIndex);
                    run.add(1);
                    runs.add(run);
                }
            }
        }
        object.add("runs", runs);
        String objectJson = object.toString();
        expect(objectJson.length() < 28000, "fixture fits command budget");
        DesignDef def = DesignCodec.parse(objectJson, 12);
        expect(def.kind == DesignDef.Kind.OBJECT && def.cells.length == 256 && def.materialCount == 2, "voxel decode");
        expect(def.width == 2 && def.height == 2 && def.depth == 1 && def.grid == 4, "multi-block dimensions");
        int occupied = 0;
        for (byte b : def.cells) if (b != 0) occupied++;
        expect(occupied == 136, "occupancy palette values");
        expect(!def.shape().isEmpty(), "collision shape built");
        expect(DesignDef.fromTag(def.toTag()).cells.length == 256, "object NBT roundtrip");
        reserved("OBJECT may not occupy reserved material id", object.toString().replace("\"id\":\"bench_back\"", "\"id\":\"material_4\""));
        JsonObject outOfRangeSlot = material.deepCopy(); outOfRangeSlot.addProperty("id", "material_16");
        reserved("material_16", outOfRangeSlot.toString());
        JsonObject noPbr = material.deepCopy(); noPbr.remove("pbrs");
        reserved("missing required PBR map", noPbr.toString());
        JsonObject shortNormals = material.deepCopy();
        JsonArray tooFew = new JsonArray(); tooFew.add(encoded); tooFew.add(encoded); shortNormals.add("normals", tooFew);
        reserved("normal layer count mismatch", shortNormals.toString());
        JsonObject noWhy = base("garden_lamp_trim", "小灯笼饰边", "material", "");
        noWhy.add("textures", materialAlbedo.deepCopy());
        reserved("missing reason", noWhy.toString());
        JsonObject oversized = base("too_large", "测试超限", "object", "测试超过协议限制时的拒绝行为");
        oversized.addProperty("grid", 16);
        oversized.addProperty("width", 8);
        oversized.addProperty("height", 8);
        oversized.addProperty("depth", 8);
        JsonArray ts = new JsonArray(); ts.add(encoded); oversized.add("textures", ts); oversized.add("runs", new JsonArray());
        reserved("oversized voxel volume", oversized.toString());
        object.addProperty("grid", 17);
        reserved("grid range", object.toString());
        JsonObject badPng = base("bad_texture", "错误贴图", "material", "测试非十六像素贴图");
        JsonArray badAlbedo = new JsonArray(); badAlbedo.add(Base64.getEncoder().encodeToString(png(8, 8, 0xffffffff)));
        badPng.add("textures", badAlbedo);
        reserved("bad texture dimensions", badPng.toString());
        System.out.printf("PROTOCOL_CHECK_OK checks=%d material=%dB objectJson=%dB occupied=%d%n", checks, png.length, objectJson.length(), occupied);
    }

    private static JsonObject base(String id, String label, String kind, String why) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("label", label);
        o.addProperty("kind", kind);
        o.addProperty("why", why);
        return o;
    }

    private static void expect(boolean test, String message) {
        checks++;
        if (!test) throw new AssertionError(message);
    }

    private static void reserved(String message, String input) {
        checks++;
        try {
            DesignCodec.parse(input, 1);
        } catch (RuntimeException expected) {
            if (expected.getMessage() == null || expected.getMessage().isBlank()) throw new AssertionError("empty error message");
            return;
        }
        throw new AssertionError("accepted invalid input: " + message);
    }

    private static byte[] png(int w, int h, int argb) throws Exception {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int shade = ((x + y) & 1) == 0 ? argb : (argb & 0xff000000) | (((argb >> 16 & 255) * 9 / 10) << 16) | (((argb >> 8 & 255) * 9 / 10) << 8) | ((argb & 255) * 9 / 10);
            image.setRGB(x, y, shade);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
