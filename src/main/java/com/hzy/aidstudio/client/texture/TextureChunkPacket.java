package com.hzy.aidstudio.client.texture;

/**
 * 一个压缩分块。payload 是 zlib 封装的 Deflate 流，解压后恰为通道载荷中对应的一段；
 * 接收方约定不在入队后修改 payload 数组。
 */
public record TextureChunkPacket(long transferId, TextureChannelType channel, int chunkIndex, byte[] payload) {
    public TextureChunkPacket {
        if (transferId <= 0) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "分块 transferId 必须为正数");
        }
        if (channel == null) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "分块通道不能为空");
        }
        if (chunkIndex < 0) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "分块序号不能为负");
        }
        if (payload == null || payload.length == 0 || payload.length > TextureProtocol.MAX_COMPRESSED_CHUNK_BYTES) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS,
                    "分块压缩载荷长度非法：" + (payload == null ? "null" : payload.length));
        }
    }
}
