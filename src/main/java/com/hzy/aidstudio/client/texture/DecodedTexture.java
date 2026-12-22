package com.hzy.aidstudio.client.texture;

import java.util.EnumMap;
import java.util.Map;

/** 解码完成的单套材质：每个已声明通道持有从第 0 行到 size-1 行的 RGBA8（每像素 R,G,B,A）。 */
public final class DecodedTexture {
    public static final class Channel {
        private final int size;
        private final byte[] rgba;

        public Channel(int size, byte[] rgba) {
            if (!TextureProtocol.isAllowedSize(size)) {
                throw new TextureProtocolException(TextureError.PROTOCOL, "非法通道尺寸 " + size);
            }
            if (rgba == null || rgba.length != size * size * TextureProtocol.RGBA_BYTES) {
                throw new TextureProtocolException(TextureError.PAYLOAD_SIZE,
                        "通道 RGBA 长度应为 " + (size * size * TextureProtocol.RGBA_BYTES));
            }
            this.size = size;
            this.rgba = rgba;
        }

        public int size() {
            return size;
        }

        /** 直接暴露底层数组以避免多拷贝；只读约定，上传阶段不会再写入。 */
        public byte[] rgba() {
            return rgba;
        }

        public long bytes() {
            return (long) size * size * TextureProtocol.RGBA_BYTES;
        }
    }

    private final String materialId;
    private final long revision;
    private final long transferId;
    private final int channelMask;
    private final Channel[] channels = new Channel[3];

    DecodedTexture(TextureTransferHeader header, Channel[] channels) {
        this.materialId = header.materialId();
        this.revision = header.revision();
        this.transferId = header.transferId();
        this.channelMask = header.channelMask();
        for (TextureChannelType type : TextureChannelType.declared(channelMask)) {
            Channel channel = channels[type.ordinal()];
            if (channel == null || channel.size() != header.spec(type).size()) {
                throw new TextureProtocolException(TextureError.PAYLOAD_SIZE, "通道 " + type.key() + " 解码缺失或尺寸不符");
            }
            this.channels[type.ordinal()] = channel;
        }
    }

    public String materialId() {
        return materialId;
    }

    public long revision() {
        return revision;
    }

    public long transferId() {
        return transferId;
    }

    public int channelMask() {
        return channelMask;
    }

    public boolean has(TextureChannelType type) {
        return channels[type.ordinal()] != null;
    }

    public Channel channel(TextureChannelType type) {
        return channels[type.ordinal()];
    }

    public Map<TextureChannelType, Channel> channels() {
        EnumMap<TextureChannelType, Channel> map = new EnumMap<>(TextureChannelType.class);
        for (TextureChannelType type : TextureChannelType.values()) {
            if (channels[type.ordinal()] != null) map.put(type, channels[type.ordinal()]);
        }
        return map;
    }

    public long totalBytes() {
        long n = 0;
        for (Channel channel : channels) {
            if (channel != null) n += channel.bytes();
        }
        return n;
    }
}
