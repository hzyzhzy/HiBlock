package com.hzy.aidstudio.client.texture;

import java.util.EnumMap;
import java.util.Map;

/**
 * 服务端准备流式发送的材质源：每个已声明通道一份载荷（RAW RGBA8 或整张 PNG 字节）。
 * 构造时按同一套协议规则校验并预先检查 PNG 头部尺寸，不持有调用方之外的可变状态。
 */
public final class TextureSource {
    private final String materialId;
    private final long revision;
    private final int chunkRawBytes;
    private final ChannelSpec[] specs = new ChannelSpec[3];
    private final byte[][] payloads = new byte[3][];
    private final int channelMask;

    private TextureSource(Builder b) {
        this.materialId = b.materialId;
        this.revision = b.revision;
        this.chunkRawBytes = b.chunkRawBytes;
        int mask = 0;
        for (TextureChannelType type : TextureChannelType.values()) {
            int ord = type.ordinal();
            if (b.payloads[ord] == null) continue;
            ChannelSpec spec = new ChannelSpec(b.sizes[ord], b.encodings[ord], b.payloads[ord].length);
            if (spec.encoding() == TextureEncoding.PNG_RGBA8_DEFLATE) {
                int[] dims = TextureDecoder.peekPngDimensions(b.payloads[ord]);
                if (dims[0] != spec.size() || dims[1] != spec.size()) {
                    throw new TextureProtocolException(TextureError.PNG_SIZE_MISMATCH,
                            "PNG 实际尺寸 " + dims[0] + "x" + dims[1] + " 与声明尺寸 " + spec.size() + " 不一致");
                }
            }
            specs[ord] = spec;
            payloads[ord] = b.payloads[ord];
            mask |= type.maskBit();
        }
        this.channelMask = mask;
        // 复用头校验：覆盖尺寸集合、块对齐、mask、材质键、载荷上下限。
        new TextureTransferHeader(TextureProtocol.PROTOCOL_VERSION, 1L, materialId, revision, mask, chunkRawBytes,
                specs[0], specs[1], specs[2]);
        if (mask == 0) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "至少需要一个贴图通道");
        }
    }

    public static Builder builder(String materialId, long revision) {
        return new Builder(materialId, revision);
    }

    public String materialId() {
        return materialId;
    }

    public long revision() {
        return revision;
    }

    public int channelMask() {
        return channelMask;
    }

    public int chunkRawBytes() {
        return chunkRawBytes;
    }

    public ChannelSpec spec(TextureChannelType type) {
        return specs[type.ordinal()];
    }

    public byte[] payload(TextureChannelType type) {
        return payloads[type.ordinal()];
    }

    public TextureTransferHeader header(long transferId) {
        return new TextureTransferHeader(TextureProtocol.PROTOCOL_VERSION, transferId, materialId, revision,
                channelMask, chunkRawBytes, specs[0], specs[1], specs[2]);
    }

    public static final class Builder {
        private final String materialId;
        private final long revision;
        private int chunkRawBytes = TextureProtocol.DEFAULT_CHUNK_RAW_BYTES;
        private final int[] sizes = new int[3];
        private final TextureEncoding[] encodings = new TextureEncoding[3];
        private final byte[][] payloads = new byte[3][];

        private Builder(String materialId, long revision) {
            this.materialId = materialId;
            this.revision = revision;
        }

        public Builder chunkRawBytes(int bytes) {
            this.chunkRawBytes = bytes;
            return this;
        }

        public Builder channel(TextureChannelType type, int size, TextureEncoding encoding, byte[] payload) {
            if (type == null || encoding == null || payload == null) {
                throw new TextureProtocolException(TextureError.PROTOCOL, "通道类型/编码/载荷不能为空");
            }
            sizes[type.ordinal()] = size;
            encodings[type.ordinal()] = encoding;
            payloads[type.ordinal()] = payload;
            return this;
        }

        public Builder raw(TextureChannelType type, int size, byte[] rgba) {
            return channel(type, size, TextureEncoding.RAW_RGBA8_DEFLATE, rgba);
        }

        public Builder png(TextureChannelType type, int size, byte[] pngFileBytes) {
            return channel(type, size, TextureEncoding.PNG_RGBA8_DEFLATE, pngFileBytes);
        }

        public TextureSource build() {
            return new TextureSource(this);
        }
    }
}
