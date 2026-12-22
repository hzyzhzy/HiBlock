package com.hzy.aidstudio.client.texture;

/** 通道载荷的线上编码。分块本身一律再用 zlib 封装压缩。 */
public enum TextureEncoding {
    /** 原始 RGBA8 逐行（从上到下）平铺，宽高均为通道尺寸；载荷长度固定为 size*size*4。 */
    RAW_RGBA8_DEFLATE(0, "raw-rgba8-deflate"),
    /** 整张 PNG 文件字节分块传输，I/O 与 ImageIO 解码在工作线程完成；宽高必须等于通道尺寸。 */
    PNG_RGBA8_DEFLATE(1, "png-rgba8-deflate");

    private final int wireId;
    private final String key;

    TextureEncoding(int wireId, String key) {
        this.wireId = wireId;
        this.key = key;
    }

    public int wireId() {
        return wireId;
    }

    public String key() {
        return key;
    }

    public static TextureEncoding fromWire(int wireId) {
        for (TextureEncoding encoding : values()) {
            if (encoding.wireId == wireId) return encoding;
        }
        throw new TextureProtocolException(TextureError.PROTOCOL, "未知贴图编码 " + wireId);
    }
}
