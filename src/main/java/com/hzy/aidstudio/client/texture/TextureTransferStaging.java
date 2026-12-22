package com.hzy.aidstudio.client.texture;

import java.util.BitSet;

/**
 * 一次传输的接收暂存：按块解压写入各通道载荷缓冲。只在工作线程被调用；
 * apply 与 finishDecode 的调用由 {@link TextureChannel} 的“只有补齐最后一块的任务负责解码”保证不重叠。
 */
final class TextureTransferStaging {
    enum ApplyResult { DUPLICATE, APPLIED, COMPLETE_NOW }

    record ApplyOutcome(ApplyResult result, long bytesStaged, int chunksReceived) {
    }

    private final TextureTransferHeader header;
    private final BitSet[] received = new BitSet[3];
    private final byte[][] buffers = new byte[3][];
    private final int[] receivedPerChannel = new int[3];
    private int totalReceived;
    private long bytesStaged;
    private boolean full;

    TextureTransferStaging(TextureTransferHeader header) {
        this.header = header;
        for (TextureChannelType type : TextureChannelType.declared(header.channelMask())) {
            received[type.ordinal()] = new BitSet(header.chunksFor(type));
        }
    }

    synchronized ApplyOutcome apply(TextureChunkPacket packet) {
        if (full) {
            return new ApplyOutcome(ApplyResult.DUPLICATE, bytesStaged, totalReceived);
        }
        TextureChannelType type = packet.channel();
        if (!header.has(type)) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "分块指向未声明的通道 " + type.key());
        }
        int ord = type.ordinal();
        int chunks = header.chunksFor(type);
        int index = packet.chunkIndex();
        if (index < 0 || index >= chunks) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS,
                    "块序号越界 " + index + "（通道 " + type.key() + " 共 " + chunks + " 块）");
        }
        BitSet seen = received[ord];
        if (seen.get(index)) {
            return new ApplyOutcome(ApplyResult.DUPLICATE, bytesStaged, totalReceived);
        }
        int rawLength = header.rawChunkLength(type, index);
        byte[] buffer = buffers[ord];
        if (buffer == null) {
            buffer = new byte[header.spec(type).payloadBytes()];
            buffers[ord] = buffer;
        }
        int offset = index * header.chunkRawBytes();
        TextureDecoder.inflateInto(packet.payload(), buffer, offset, rawLength);
        seen.set(index);
        receivedPerChannel[ord]++;
        totalReceived++;
        bytesStaged += rawLength;
        if (totalReceived == header.totalChunks()) {
            full = true;
            return new ApplyOutcome(ApplyResult.COMPLETE_NOW, bytesStaged, totalReceived);
        }
        return new ApplyOutcome(ApplyResult.APPLIED, bytesStaged, totalReceived);
    }

    /**
     * 仅在 apply 返回 COMPLETE_NOW 的同一任务里调用。RAW 通道直接移交暂存数组（零拷贝），
     * PNG 通道在此处解码为 RGBA8 并丢弃 PNG 文件字节。成功后会清空暂存引用，失败则向外抛。
     */
    DecodedTexture finishDecode() {
        byte[][] rawBuffers;
        synchronized (this) {
            if (!full) throw new IllegalStateException("尚有分块未到齐");
            rawBuffers = buffers.clone();
        }
        DecodedTexture.Channel[] channels = new DecodedTexture.Channel[3];
        try {
            for (TextureChannelType type : TextureChannelType.declared(header.channelMask())) {
                ChannelSpec spec = header.spec(type);
                int ord = type.ordinal();
                byte[] bytes;
                if (spec.encoding() == TextureEncoding.RAW_RGBA8_DEFLATE) {
                    bytes = rawBuffers[ord];
                } else {
                    bytes = TextureDecoder.decodePng(rawBuffers[ord], spec.size());
                }
                channels[ord] = new DecodedTexture.Channel(spec.size(), bytes);
            }
        } finally {
            synchronized (this) {
                for (int i = 0; i < 3; i++) buffers[i] = null;
            }
        }
        return new DecodedTexture(header, channels);
    }
}
