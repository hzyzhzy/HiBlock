package com.hzy.aidstudio.client.texture;

import static com.hzy.aidstudio.client.texture.TextureProtocol.checkChunkRawBytes;
import static com.hzy.aidstudio.client.texture.TextureProtocol.checkMaterialKey;

/**
 * 一次材质贴图传输的开头包。自描述：通道组合由 mask 给出，每个已声明通道带自己的分辨率/编码/载荷长度。
 * 构造时完整校验；网络上收到的非法头会被 {#decodeHeader} 拒绝。
 */
public record TextureTransferHeader(
        int protocolVersion,
        long transferId,
        String materialId,
        long revision,
        int channelMask,
        int chunkRawBytes,
        ChannelSpec albedo,
        ChannelSpec normal,
        ChannelSpec pbr) {

    public TextureTransferHeader {
        validate(protocolVersion, transferId, materialId, revision, channelMask, chunkRawBytes, albedo, normal, pbr);
    }

    private static void validate(int protocolVersion, long transferId, String materialId, long revision,
                                 int channelMask, int chunkRawBytes,
                                 ChannelSpec albedo, ChannelSpec normal, ChannelSpec pbr) {
        if (protocolVersion != TextureProtocol.PROTOCOL_VERSION) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "不支持的协议版本 " + protocolVersion);
        }
        if (transferId <= 0) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "transferId 必须为正数");
        }
        checkMaterialKey(materialId);
        if (revision < 0) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "revision 不能为负");
        }
        if (channelMask < 1 || channelMask > 7) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "channelMask 必须在 1..7 之间");
        }
        checkChunkRawBytes(chunkRawBytes);
        ChannelSpec[] specs = {albedo, normal, pbr};
        for (TextureChannelType type : TextureChannelType.values()) {
            ChannelSpec spec = specs[type.ordinal()];
            boolean declared = (channelMask & type.maskBit()) != 0;
            if (declared != (spec != null)) {
                throw new TextureProtocolException(TextureError.PROTOCOL,
                        "通道 " + type.key() + " 的声明与 channelMask 不一致");
            }
        }
        // 分块是对通道载荷的线性字节切块（块可跨行/起止于行中）；任意整数边长都不要求 chunkRawBytes 按行对齐。
    }

    public boolean has(TextureChannelType type) {
        return (channelMask & type.maskBit()) != 0;
    }

    public ChannelSpec spec(TextureChannelType type) {
        return switch (type) {
            case ALBEDO -> albedo;
            case NORMAL -> normal;
            case PBR -> pbr;
        };
    }

    /** 已声明通道数（与 mask 的置位数一致）。 */
    public int channelCount() {
        return Integer.bitCount(channelMask);
    }

    public int chunksFor(TextureChannelType type) {
        ChannelSpec spec = spec(type);
        if (spec == null) return 0;
        return (spec.payloadBytes() + chunkRawBytes - 1) / chunkRawBytes;
    }

    public int totalChunks() {
        int n = 0;
        for (TextureChannelType type : TextureChannelType.declared(channelMask)) {
            n += chunksFor(type);
        }
        return n;
    }

    /** 分块前通道载荷之和（RAW 为像素字节，PNG 为文件字节）。 */
    public long totalPayloadBytes() {
        long n = 0;
        for (TextureChannelType type : TextureChannelType.declared(channelMask)) {
            n += spec(type).payloadBytes();
        }
        return n;
    }

    /** 解码为 RGBA8 后的总字节数；不含 mipmap，等于提交后计入逻辑显存预算的字节数。 */
    public long totalRgbaBytes() {
        long n = 0;
        for (TextureChannelType type : TextureChannelType.declared(channelMask)) {
            n += spec(type).rgbaBytes();
        }
        return n;
    }

    /** 某通道第 chunkIndex 块解压后的原始字节数。 */
    public int rawChunkLength(TextureChannelType type, int chunkIndex) {
        ChannelSpec spec = spec(type);
        if (spec == null) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "通道未声明：" + type.key());
        }
        int chunks = chunksFor(type);
        if (chunkIndex < 0 || chunkIndex >= chunks) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS,
                    "块序号越界 " + chunkIndex + "（通道 " + type.key() + " 共 " + chunks + " 块）");
        }
        int offset = chunkIndex * chunkRawBytes;
        return Math.min(chunkRawBytes, spec.payloadBytes() - offset);
    }

    public static Builder builder(long transferId, String materialId, long revision) {
        return new Builder(transferId, materialId, revision);
    }

    public static final class Builder {
        private final long transferId;
        private final String materialId;
        private final long revision;
        private int protocolVersion = TextureProtocol.PROTOCOL_VERSION;
        private int chunkRawBytes = TextureProtocol.DEFAULT_CHUNK_RAW_BYTES;
        private final ChannelSpec[] specs = new ChannelSpec[3];
        private int mask;

        private Builder(long transferId, String materialId, long revision) {
            this.transferId = transferId;
            this.materialId = materialId;
            this.revision = revision;
        }

        public Builder chunkRawBytes(int bytes) {
            this.chunkRawBytes = bytes;
            return this;
        }

        public Builder protocolVersion(int version) {
            this.protocolVersion = version;
            return this;
        }

        public Builder channel(TextureChannelType type, ChannelSpec spec) {
            specs[type.ordinal()] = spec;
            if (spec == null) {
                mask &= ~type.maskBit();
            } else {
                mask |= type.maskBit();
            }
            return this;
        }

        public Builder raw(TextureChannelType type, int size) {
            return channel(type, ChannelSpec.raw(size));
        }

        public Builder png(TextureChannelType type, int size, int pngBytes) {
            return channel(type, ChannelSpec.png(size, pngBytes));
        }

        public TextureTransferHeader build() {
            return new TextureTransferHeader(protocolVersion, transferId, materialId, revision, mask, chunkRawBytes,
                    specs[0], specs[1], specs[2]);
        }
    }
}
