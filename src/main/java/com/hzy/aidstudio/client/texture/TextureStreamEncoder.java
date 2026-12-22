package com.hzy.aidstudio.client.texture;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.Deflater;

/**
 * 把 {@link TextureSource} 切成压缩分块。无共享状态，可在服务端工作线程调用；
 * 大图不必一次性在内存里攒齐所有块——{@link #stream} 逐块回调发送。
 */
public final class TextureStreamEncoder {
    public static final int DEFAULT_DEFLATE_LEVEL = 6;

    private TextureStreamEncoder() {
    }

    /** 接收方：先收头再收块。 */
    public interface ChunkSink {
        void onHeader(TextureTransferHeader header);

        void onChunk(TextureChunkPacket chunk);
    }

    public record EncodedStream(TextureTransferHeader header, List<TextureChunkPacket> chunks) {
    }

    public static EncodedStream encode(TextureSource source, long transferId) {
        return encode(source, transferId, DEFAULT_DEFLATE_LEVEL);
    }

    public static EncodedStream encode(TextureSource source, long transferId, int deflateLevel) {
        List<TextureChunkPacket> chunks = new ArrayList<>();
        TextureTransferHeader header = stream(source, transferId, deflateLevel, new ChunkSink() {
            @Override
            public void onHeader(TextureTransferHeader h) {
            }

            @Override
            public void onChunk(TextureChunkPacket chunk) {
                chunks.add(chunk);
            }
        });
        return new EncodedStream(header, chunks);
    }

    /** 按 (通道 ALBEDO→NORMAL→PBR, 块序号升序) 顺序同步回调；回调返回后 encoder 不再引用该块缓冲。 */
    public static TextureTransferHeader stream(TextureSource source, long transferId, int deflateLevel, ChunkSink sink) {
        if (deflateLevel < 0 || deflateLevel > 9) {
            throw new IllegalArgumentException("deflateLevel 必须在 0..9");
        }
        TextureTransferHeader header = source.header(transferId);
        sink.onHeader(header);
        Deflater deflater = new Deflater(deflateLevel);
        try {
            for (TextureChannelType type : TextureChannelType.declared(header.channelMask())) {
                byte[] payload = source.payload(type);
                int chunks = header.chunksFor(type);
                for (int index = 0; index < chunks; index++) {
                    int offset = index * header.chunkRawBytes();
                    int length = Math.min(header.chunkRawBytes(), payload.length - offset);
                    byte[] compressed = compressChunk(deflater, payload, offset, length);
                    sink.onChunk(new TextureChunkPacket(transferId, type, index, compressed));
                }
            }
        } finally {
            deflater.end();
        }
        return header;
    }

    static byte[] compressChunk(Deflater deflater, byte[] data, int offset, int length) {
        deflater.reset();
        deflater.setInput(data, offset, length);
        deflater.finish();
        byte[] out = new byte[Math.max(64, Math.min(length + 64, 1024))];
        int total = 0;
        while (!deflater.finished()) {
            if (total == out.length) {
                out = Arrays.copyOf(out, out.length * 2);
            }
            int n = deflater.deflate(out, total, out.length - total);
            total += n;
            if (n == 0 && !deflater.finished()) {
                if (deflater.needsInput()) throw new IllegalStateException("Deflater 意外需要更多输入");
                out = Arrays.copyOf(out, out.length * 2);
            }
        }
        return Arrays.copyOf(out, total);
    }
}
