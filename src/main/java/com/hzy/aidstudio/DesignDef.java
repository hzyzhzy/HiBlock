package com.hzy.aidstudio;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Immutable server-authored definition shared by renderer, collision and persistence. */
public final class DesignDef {
    public enum Kind { MATERIAL, OBJECT }

    /** Optional declarative interaction; no executable code is accepted from a design. */
    public record Interaction(String message, String sound, float volume, float pitch) {
        public Interaction {
            if ((message == null || message.isBlank()) && (sound == null || sound.isBlank()))
                throw new IllegalArgumentException("interaction 至少需要 message 或 sound");
            if (message != null && message.length() > 160) throw new IllegalArgumentException("交互文字不超过 160 字符");
            if (sound != null && !sound.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("sound 须为资源标识，例如 minecraft:block.bell.use");
            if (!Float.isFinite(volume) || !Float.isFinite(pitch) || volume < 0.05f || volume > 4.0f || pitch < 0.5f || pitch > 2.0f) throw new IllegalArgumentException("volume 0.05–4，pitch 0.5–2");
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            if (message != null) tag.putString("message", message);
            if (sound != null) tag.putString("sound", sound);
            tag.putFloat("volume", volume);
            tag.putFloat("pitch", pitch);
            return tag;
        }

        public static Interaction fromTag(CompoundTag tag) {
            return new Interaction(tag.contains("message") ? tag.getString("message") : null,
                    tag.contains("sound") ? tag.getString("sound") : null, tag.getFloat("volume"), tag.getFloat("pitch"));
        }
    }

    public static final int TEXTURE = 16;
    public static final int TEXTURE_BYTES = TEXTURE * TEXTURE * 4;
    public static final int MAX_MATERIALS = 8;
    public static final int MAX_SAMPLES = 65536;
    public static final int MAX_BLOCKS = 8;

    public final String id;
    public final String label;
    public final Kind kind;
    public final int grid;
    public final int width;
    public final int height;
    public final int depth;
    public final int materialCount;
    /** Albedo, tangent-space normal map and packed PBR map per material: R=AO, G=roughness, B=metalness, A=emissive. */
    public final byte[] rgba;
    public final byte[] normals;
    public final byte[] pbrs;
    public final byte[] cells;
    public final String reason;
    public final Interaction interaction;
    public final long revision;

    private transient VoxelShape shape;

    public DesignDef(String id, String label, Kind kind, int grid, int width, int height, int depth,
                     int materialCount, byte[] rgba, byte[] normals, byte[] pbrs, byte[] cells,
                     String reason, Interaction interaction, long revision) {
        if (id == null || !id.matches("[a-z][a-z0-9_]{1,31}")) throw new IllegalArgumentException("id 须为 2–32 位小写字母、数字、下划线");
        if (label == null || label.isBlank() || label.length() > 48) throw new IllegalArgumentException("名称不能为空且不超过 48 字符");
        if (kind == null) throw new IllegalArgumentException("缺少 kind");
        if (kind == Kind.OBJECT && id.startsWith("material_")) throw new IllegalArgumentException("material_ 前缀保留给标准材质槽，OBJECT 不能占用");
        if (reason == null || reason.trim().length() < 8) throw new IllegalArgumentException("why 至少 8 个字符，说明已检查哪些标准方块及其不足");
        this.id = id;
        this.label = label.trim();
        this.kind = kind;
        this.grid = grid;
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.materialCount = materialCount;
        this.rgba = rgba == null ? new byte[0] : rgba.clone();
        this.normals = normals == null ? new byte[0] : normals.clone();
        this.pbrs = pbrs == null ? new byte[0] : pbrs.clone();
        this.cells = cells == null ? new byte[0] : cells.clone();
        this.reason = reason.trim();
        this.interaction = interaction;
        this.revision = revision;
        validate();
    }

    /** Kept for local migration tests; new definitions must use the full PBR constructor. */
    @Deprecated
    public DesignDef(String id, String label, Kind kind, int grid, int width, int height, int depth,
                     int materialCount, byte[] rgba, byte[] cells, String reason, long revision) {
        this(id, label, kind, grid, width, height, depth, materialCount, rgba, neutral(materialCount), packed(materialCount), cells, reason, null, revision);
    }

    private static byte[] neutral(int materials) {
        byte[] out = new byte[materials * TEXTURE_BYTES];
        for (int m = 0; m < materials; m++) for (int p = 0; p < TEXTURE * TEXTURE; p++) {
            int at = m * TEXTURE_BYTES + p * 4;
            out[at] = (byte) 128; out[at + 1] = (byte) 128; out[at + 2] = (byte) 255; out[at + 3] = (byte) 255;
        }
        return out;
    }

    private static byte[] packed(int materials) {
        byte[] out = new byte[materials * TEXTURE_BYTES];
        for (int m = 0; m < materials; m++) for (int p = 0; p < TEXTURE * TEXTURE; p++) {
            int at = m * TEXTURE_BYTES + p * 4;
            out[at] = (byte) 255; out[at + 1] = (byte) 204; out[at + 2] = 0; out[at + 3] = 0;
        }
        return out;
    }

    private void validate() {
        if (materialCount < 1 || materialCount > MAX_MATERIALS) throw new IllegalArgumentException("贴图数须为 1–8");
        int expected = materialCount * TEXTURE_BYTES;
        if (rgba.length != expected || normals.length != expected || pbrs.length != expected)
            throw new IllegalArgumentException("每个材质必须提供 albedo、normal、pbr 三张 16×16 RGBA 贴图（各 1024 字节）");
        if (kind == Kind.MATERIAL) {
            if (materialCount != 1) throw new IllegalArgumentException("标准材质只能有一张 16×16 材质套系；整砖、半砖、楼梯共用它");
            if (grid != 16 || width != 1 || height != 1 || depth != 1) throw new IllegalArgumentException("标准材质固定为一格");
            if (MaterialSlotPolicy.parseMaterialSlot(id) < 0) {
                throw new IllegalArgumentException("标准材质 id 须为 material_0 … material_" + (MaterialSlotPolicy.MAX_MATERIAL_SLOTS - 1));
            }
            return;
        }
        if (grid < 2 || grid > 16) throw new IllegalArgumentException("grid 须为 2–16 体素/方块");
        if (width < 1 || height < 1 || depth < 1 || width > MAX_BLOCKS || height > MAX_BLOCKS || depth > MAX_BLOCKS)
            throw new IllegalArgumentException("占地每轴须为 1–8 格");
        long volume = (long) width * grid * height * grid * depth * grid;
        if (volume > MAX_SAMPLES) throw new IllegalArgumentException("体素总数 " + volume + " 超过上限 " + MAX_SAMPLES);
        if (cells.length != volume) throw new IllegalArgumentException("体素占用长度与尺寸不符：" + cells.length + " / " + volume);
        for (byte b : cells) if ((b & 255) > materialCount) throw new IllegalArgumentException("体素索引引用了不存在的贴图");
    }

    public static DesignDef material(int slot, String label, byte[] rgba, byte[] normals, byte[] pbrs, String reason,
                                     Interaction interaction, long revision) {
        return new DesignDef(MaterialSlotPolicy.materialId(slot), label, Kind.MATERIAL, 16, 1, 1, 1, 1, rgba, normals, pbrs, new byte[0], reason, interaction, revision);
    }

    public DesignDef withRevision(long nextRevision) {
        return new DesignDef(id, label, kind, grid, width, height, depth, materialCount, rgba, normals, pbrs, cells, reason, interaction, nextRevision);
    }

    private int index(int x, int y, int z) {
        return (y * depth * grid + z) * width * grid + x;
    }

    /** Collision uses merged X spans, while rendering keeps exposed faces for exact silhouettes. */
    public synchronized VoxelShape shape() {
        if (kind != Kind.OBJECT) return Shapes.block();
        if (shape != null) return shape;
        VoxelShape out = Shapes.empty();
        int nx = width * grid, ny = height * grid, nz = depth * grid;
        double unit = 1.0 / grid;
        for (int y = 0; y < ny; y++) {
            for (int z = 0; z < nz; z++) {
                int x = 0;
                while (x < nx) {
                    if ((cells[index(x, y, z)] & 255) == 0) { x++; continue; }
                    int start = x;
                    while (x < nx && (cells[index(x, y, z)] & 255) != 0) x++;
                    out = Shapes.or(out, Shapes.box(start * unit, y * unit, z * unit, x * unit, (y + 1) * unit, (z + 1) * unit));
                }
            }
        }
        shape = out.optimize();
        return shape;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putString("label", label);
        tag.putString("kind", kind.name());
        tag.putInt("grid", grid);
        tag.putInt("width", width);
        tag.putInt("height", height);
        tag.putInt("depth", depth);
        tag.putInt("materials", materialCount);
        tag.putIntArray("rgba", unsigned(rgba));
        tag.putIntArray("normals", unsigned(normals));
        tag.putIntArray("pbrs", unsigned(pbrs));
        tag.putIntArray("cells", unsigned(cells));
        tag.putString("why", reason);
        if (interaction != null) tag.put("interaction", interaction.toTag());
        tag.putLong("revision", revision);
        return tag;
    }

    public static DesignDef fromTag(CompoundTag tag) {
        if (!tag.contains("normals") || !tag.contains("pbrs")) throw new IllegalArgumentException("存档缺少必需的法线或 PBR 贴图");
        int m = tag.getInt("materials");
        int size = m * TEXTURE_BYTES;
        byte[] cellsTag = bytes(tag.getIntArray("cells"), tag.getIntArray("cells").length);
        return new DesignDef(tag.getString("id"), tag.getString("label"), Kind.valueOf(tag.getString("kind")), tag.getInt("grid"),
                tag.getInt("width"), tag.getInt("height"), tag.getInt("depth"), m, bytes(tag.getIntArray("rgba"), size),
                bytes(tag.getIntArray("normals"), size), bytes(tag.getIntArray("pbrs"), size), cellsTag, tag.getString("why"),
                tag.contains("interaction") ? Interaction.fromTag(tag.getCompound("interaction")) : null, tag.getLong("revision"));
    }

    private static int[] unsigned(byte[] in) {
        int[] out = new int[in.length];
        for (int i = 0; i < in.length; i++) out[i] = in[i] & 255;
        return out;
    }

    private static byte[] bytes(int[] in, int expected) {
        if (in.length != expected) throw new IllegalArgumentException("NBT 字节数组长度不符");
        byte[] out = new byte[in.length];
        for (int i = 0; i < in.length; i++) out[i] = (byte) in[i];
        return out;
    }

    public String summary() {
        if (kind == Kind.MATERIAL) return id + "「" + label + "」标准整砖/半砖/楼梯 · PBR三图" + (interaction != null ? " · 交互" : "") + " r" + revision;
        long occupied = 0;
        for (byte b : cells) if (b != 0) occupied++;
        return id + "「" + label + "」" + width + "×" + height + "×" + depth + " 格，" + grid + " 体素/格，" + occupied + " 个占用体素 · PBR三图" + (interaction != null ? " · 交互" : "") + " r" + revision;
    }
}
