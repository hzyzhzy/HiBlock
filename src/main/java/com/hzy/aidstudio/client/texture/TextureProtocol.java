package com.hzy.aidstudio.client.texture;

/** 协议常量与尺寸/材质键校验。 */
public final class TextureProtocol {
    public static final int PROTOCOL_VERSION = 1;
    public static final int RGBA_BYTES = 4;
    /** HD 通道最小边长：16 及以下不进入 HD 通道，仍走默认 16×16 路径（内部 16×16 占位层不经此校验）。 */
    public static final int MIN_SIZE = 17;
    /** HD 通道最大边长（含）；允许 17..1024 内任意整数方形边长，包括非 2 的幂。 */
    public static final int MAX_SIZE = 1024;
    public static final int DEFAULT_CHUNK_RAW_BYTES = 64 * 1024;
    public static final int MIN_CHUNK_RAW_BYTES = 1024;
    public static final int MAX_CHUNK_RAW_BYTES = 256 * 1024;
    public static final int MAX_COMPRESSED_CHUNK_BYTES = MAX_CHUNK_RAW_BYTES + 1024;
    public static final int MAX_PNG_PAYLOAD_BYTES = 8 * 1024 * 1024;
    public static final int PNG_SIGNATURE_LENGTH = 8;
    public static final int MAX_MATERIAL_KEY_LENGTH = 96;
    public static final int MAX_HEADER_BYTES = 512;
    public static final int MAX_CHUNK_FRAME_BYTES = MAX_COMPRESSED_CHUNK_BYTES + 32;
    public static final int MAX_REVISION = Integer.MAX_VALUE;

    private TextureProtocol() {
    }

    public static boolean isAllowedSize(int size) {
        return size >= MIN_SIZE && size <= MAX_SIZE;
    }

    static void checkSize(int size) {
        if (!isAllowedSize(size)) {
            throw new TextureProtocolException(TextureError.PROTOCOL,
                    "不支持的分辨率 " + size + "：HD 通道允许 " + MIN_SIZE + ".." + MAX_SIZE
                            + " 的任意整数方形边长（16 及以下走默认 16×16 路径）");
        }
    }

    static void checkMaterialKey(String materialId) {
        if (materialId == null || materialId.isEmpty() || materialId.length() > MAX_MATERIAL_KEY_LENGTH) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "材质键长度必须在 1.." + MAX_MATERIAL_KEY_LENGTH + " 之间");
        }
        for (int i = 0; i < materialId.length(); i++) {
            char c = materialId.charAt(i);
            // 与 t6 UI 的 hd: 图片 key（[A-Za-z0-9_./:#-]{1,64}）对齐；key 只作通道标识，不可直接当文件路径。
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == ':' || c == '#' || c == '/';
            if (!ok) {
                throw new TextureProtocolException(TextureError.PROTOCOL,
                        "材质键含非法字符 '" + c + "'（只允许字母数字与 _ - . : # /）");
            }
        }
    }

    static void checkChunkRawBytes(int chunkRawBytes) {
        if (chunkRawBytes < MIN_CHUNK_RAW_BYTES || chunkRawBytes > MAX_CHUNK_RAW_BYTES
                || (chunkRawBytes & 255) != 0) {
            throw new TextureProtocolException(TextureError.PROTOCOL,
                    "chunkRawBytes 必须在 " + MIN_CHUNK_RAW_BYTES + ".." + MAX_CHUNK_RAW_BYTES + " 之间且为 256 的倍数");
        }
    }
}
