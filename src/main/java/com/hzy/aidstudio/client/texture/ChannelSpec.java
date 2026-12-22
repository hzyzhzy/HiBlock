package com.hzy.aidstudio.client.texture;

import static com.hzy.aidstudio.client.texture.TextureProtocol.checkSize;

/**
 * 单个通道的规格。size 是该通道自己的分辨率边长；payloadBytes 是分块前的通道载荷字节数，
 * RAW 编码时固定为 size*size*4，PNG 编码时是 PNG 文件字节数。
 */
public record ChannelSpec(int size, TextureEncoding encoding, int payloadBytes) {
    public ChannelSpec {
        checkSize(size);
        if (encoding == null) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "通道编码不能为空");
        }
        if (encoding == TextureEncoding.RAW_RGBA8_DEFLATE) {
            int expected = size * size * TextureProtocol.RGBA_BYTES;
            if (payloadBytes != expected) {
                throw new TextureProtocolException(TextureError.PROTOCOL,
                        "RAW 通道载荷长度应为 " + expected + "，实际声明 " + payloadBytes);
            }
        } else {
            if (payloadBytes < TextureProtocol.PNG_SIGNATURE_LENGTH || payloadBytes > TextureProtocol.MAX_PNG_PAYLOAD_BYTES) {
                throw new TextureProtocolException(TextureError.PROTOCOL,
                        "PNG 通道载荷长度越界：" + payloadBytes);
            }
        }
    }

    public static ChannelSpec raw(int size) {
        return new ChannelSpec(size, TextureEncoding.RAW_RGBA8_DEFLATE, size * size * TextureProtocol.RGBA_BYTES);
    }

    public static ChannelSpec png(int size, int pngFileBytes) {
        return new ChannelSpec(size, TextureEncoding.PNG_RGBA8_DEFLATE, pngFileBytes);
    }

    /** 该通道解码成 RGBA8 后的字节数，也是它对 GPU 显存（不含 mipmap）与上传预算的计费字节。 */
    public int rgbaBytes() {
        return size * size * TextureProtocol.RGBA_BYTES;
    }
}
