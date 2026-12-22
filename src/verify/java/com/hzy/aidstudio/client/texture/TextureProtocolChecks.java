package com.hzy.aidstudio.client.texture;

import com.hzy.aidstudio.client.texture.TextureTestSupport.Checks;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static com.hzy.aidstudio.client.texture.TextureChannelType.ALBEDO;
import static com.hzy.aidstudio.client.texture.TextureChannelType.NORMAL;
import static com.hzy.aidstudio.client.texture.TextureChannelType.PBR;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.patternAlbedo;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.patternNormal;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.patternPbr;

/** 纯函数测试：协议头/规格校验、线格式编解码、编码器分块切分。 */
final class TextureProtocolChecks {
    private TextureProtocolChecks() {
    }

    static int run() {
        Checks c = new Checks();
        long start = System.nanoTime();
        headers(c);
        illegalHeaders(c);
        wireFormat(c);
        encoderChunking(c);
        System.out.println("[PASS] 协议/线格式/编码分块  断言=" + c.count + "  耗时=" + ms(start) + " ms");
        return c.count;
    }

    private static void headers(Checks c) {
        TextureTransferHeader mixed = TextureTransferHeader.builder(7L, "material_0", 3L)
                .raw(ALBEDO, 64).raw(NORMAL, 256).raw(PBR, 1024).build();
        c.eq(7, mixed.channelMask(), "三通道 mask");
        c.eq(3, mixed.channelCount(), "三通道数");
        c.eq(1, mixed.chunksFor(ALBEDO), "64 图 1 块");
        c.eq(4, mixed.chunksFor(NORMAL), "256 图 4 块");
        c.eq(64, mixed.chunksFor(PBR), "1024 图 64 块");
        c.eq(69, mixed.totalChunks(), "总块数");
        long expectedRgba = 64L * 64 * 4 + 256L * 256 * 4 + 1024L * 1024 * 4;
        c.eq(expectedRgba, mixed.totalRgbaBytes(), "RGBA 总字节");
        c.eq(expectedRgba, mixed.totalPayloadBytes(), "RAW payload 总字节");
        c.eq(16384, mixed.rawChunkLength(ALBEDO, 0), "64 图最后一块 16384 字节");
        c.eq(65536, mixed.rawChunkLength(PBR, 0), "1024 图首块 65536 字节");
        c.eq(65536, mixed.rawChunkLength(PBR, 63), "1024 图末块 65536 字节");
        c.ok(mixed.has(PBR) && !TextureTransferHeader.builder(8L, "x", 0L).raw(ALBEDO, 64).build().has(PBR),
                "has() 与 mask 一致");

        for (int size : new int[]{64, 256, 512, 1024}) {
            TextureTransferHeader h = TextureTransferHeader.builder(1L, "size_" + size, 0L).raw(ALBEDO, size).build();
            c.eq(1, h.channelMask(), "单通道 mask=1");
            c.eq(((long) size * size * 4 + 65535) / 65536, (long) h.chunksFor(ALBEDO), size + " 图块数");
            c.eq((long) h.chunksFor(ALBEDO), (long) h.totalChunks(), size + " 总块数");
            c.eq((long) size * size * 4, h.totalRgbaBytes(), size + " RGBA 字节");
        }
        // t21：HD 通道允许 17..1024 内任意整数方形边长（含非 2 次幂），不再是固定档位。
        c.ok(TextureProtocol.MIN_SIZE == 17 && TextureProtocol.MAX_SIZE == 1024, "HD 范围常量 17..1024");
        c.ok(!TextureProtocol.isAllowedSize(0) && !TextureProtocol.isAllowedSize(16) && !TextureProtocol.isAllowedSize(1025),
                "0/16/1025 不在 HD 范围");
        c.ok(TextureProtocol.isAllowedSize(17) && TextureProtocol.isAllowedSize(1024), "边界 17 与 1024 合法");
        int[] arbitrarySizes = {17, 18, 48, 100, 127, 255, 257, 384, 777, 1023};
        for (int size : arbitrarySizes) {
            c.ok(TextureProtocol.isAllowedSize(size), size + " 在 HD 范围");
            TextureTransferHeader h = TextureTransferHeader.builder(1L, "odd_" + size, 0L).raw(ALBEDO, size).build();
            long rgba = (long) size * size * 4;
            c.eq(rgba, h.totalRgbaBytes(), size + " 任意尺寸 RGBA 字节=size^2*4");
            c.eq((rgba + 65535) / 65536, (long) h.chunksFor(ALBEDO), size + " 任意尺寸 64KiB 线性分块数");
            long chunks = h.chunksFor(ALBEDO);
            c.eq(rgba - (chunks - 1) * 65536, (long) h.rawChunkLength(ALBEDO, (int) chunks - 1), size + " 任意尺寸末块长度");
        }
        TextureTransferHeader pngOdd = TextureTransferHeader.builder(12L, "png_odd", 1L)
                .png(ALBEDO, 777, 12345).raw(NORMAL, 100).png(PBR, 48, 64).build();
        c.eq(1, pngOdd.chunksFor(ALBEDO), "PNG 777 小文件 1 块");
        c.eq(3, pngOdd.totalChunks(), "PNG 777(1 块)+RAW 100(1 块)+PNG 48(1 块) 共 3 块");
        c.eq(777L * 777 * 4 + 100L * 100 * 4 + 48L * 48 * 4, pngOdd.totalRgbaBytes(), "PNG/RAW 混合任意尺寸 RGBA 容量");
        c.eq(12345L + 40000L + 64L, pngOdd.totalPayloadBytes(), "PNG/RAW 混合任意尺寸载荷字节");
        // 分块是载荷的线性字节切块，不要求 chunkRawBytes 按行对齐：块可起止于行中间。
        TextureTransferHeader linear = TextureTransferHeader.builder(13L, "linear_chunks", 0L)
                .chunkRawBytes(1024).raw(ALBEDO, 777).build();
        long linearBytes = 777L * 777 * 4;
        long linearChunks = (linearBytes + 1023) / 1024;
        c.eq(linearChunks, (long) linear.chunksFor(ALBEDO), "777 图 + 1024B 线性块数");
        c.eq(1024, linear.rawChunkLength(ALBEDO, 0), "跨行线性首块 1024 字节");
        c.eq(linearBytes - (linearChunks - 1) * 1024, (long) linear.rawChunkLength(ALBEDO, (int) linearChunks - 1), "线性末块长度");
        c.ok(1024 % (777 * 4) != 0, "1024 不是 777 图行字节的整数倍（不再要求按行对齐）");
        TextureTransferHeader nonAligned = TextureTransferHeader.builder(14L, "non_aligned", 0L)
                .chunkRawBytes(1536).raw(ALBEDO, 256).raw(NORMAL, 777).build();
        c.eq((262144L + 1535) / 1536, (long) nonAligned.chunksFor(ALBEDO), "1536B 块 256 图线性块数（原固定档假设下的非法项现合法）");
        c.eq(1024, nonAligned.rawChunkLength(ALBEDO, nonAligned.chunksFor(ALBEDO) - 1), "256 图末块 1024 字节（262144 = 170×1536 + 1024）");
        c.eq((777 * 777 * 4 + 1535) / 1536, nonAligned.chunksFor(NORMAL), "777 图 + 1536B 线性块数（块边界与行边界无关）");
        TextureTransferHeader two = TextureTransferHeader.builder(9L, "obj_1#0", 12L)
                .raw(ALBEDO, 512).raw(NORMAL, 64).build();
        c.eq(3, two.channelMask(), "albedo+normal mask=3");
        c.eq(2, two.channelCount(), "两通道");
        c.ok(two.normal() != null && two.pbr() == null && two.spec(NORMAL) != null, "未声明通道 spec 为空");

        TextureTransferHeader png = TextureTransferHeader.builder(11L, "png_mat", 1L)
                .png(ALBEDO, 256, 12345).raw(NORMAL, 64).png(PBR, 1024, 5_000_000).build();
        c.eq(1, png.chunksFor(ALBEDO), "PNG 12345 字节 1 块");
        c.eq((12345 + 65535) / 65536, png.chunksFor(ALBEDO), "PNG 块数公式");
        c.eq(77, png.chunksFor(PBR), "PNG 5MB 块数");
        c.eq(png.chunksFor(ALBEDO) + png.chunksFor(NORMAL) + png.chunksFor(PBR), png.totalChunks(), "PNG 总块数");
        c.eq(256L * 256 * 4 + 64L * 64 * 4 + 1024L * 1024 * 4, png.totalRgbaBytes(), "PNG 头的 RGBA 容量");
        c.eq(12345L + 16384 + 5_000_000L, png.totalPayloadBytes(), "PNG 头载荷字节");
        c.eq(TextureEncoding.PNG_RGBA8_DEFLATE, png.spec(ALBEDO).encoding(), "PNG 编码标注");

        TextureTransferHeader bigChunk = TextureTransferHeader.builder(5L, "big_chunk", 0L)
                .chunkRawBytes(128 * 1024).raw(ALBEDO, 1024).build();
        c.eq(32, bigChunk.chunksFor(ALBEDO), "128KiB 块 1024 图 32 块");
        TextureTransferHeader smallChunk = TextureTransferHeader.builder(6L, "small_chunk", 0L)
                .chunkRawBytes(4096).raw(ALBEDO, 512).build();
        c.eq(256, smallChunk.chunksFor(ALBEDO), "4KiB 块 512 图 256 块（一行一块）");

        c.eq(1, IndieTextureShaders.shaderProgramCount(0), "统一 shader：0 材质 1 个程序");
        c.eq(1, IndieTextureShaders.shaderProgramCount(10_000), "统一 shader：1 万材质仍 1 个程序（不按材质建 shader）");
        c.ok(IndieTextureShaders.FRAGMENT_SOURCE.contains("uniform sampler2DArray uAlbedoArray")
                && IndieTextureShaders.FRAGMENT_SOURCE.contains("uniform sampler2DArray uNormalArray")
                && IndieTextureShaders.FRAGMENT_SOURCE.contains("uniform sampler2DArray uPbrArray"), "统一片元 shader 三个 sampler2DArray");
        c.throwsError(IllegalArgumentException.class, null, () -> IndieTextureShaders.shaderProgramCount(-1), "shaderProgramCount 负数被拒");
    }

    private static void illegalHeaders(Checks c) {
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureTransferHeader(2, 1L, "a", 0L, 1, 65536,
                new ChannelSpec(64, TextureEncoding.RAW_RGBA8_DEFLATE, 16384), null, null), "协议版本不符");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureTransferHeader(1, 0L, "a", 0L, 1, 65536,
                new ChannelSpec(64, TextureEncoding.RAW_RGBA8_DEFLATE, 16384), null, null), "transferId=0");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureTransferHeader(1, 1L, null, 0L, 1, 65536,
                new ChannelSpec(64, TextureEncoding.RAW_RGBA8_DEFLATE, 16384), null, null), "材质键 null");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "", 0L).raw(ALBEDO, 64).build(), "材质键空");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "has space", 0L).raw(ALBEDO, 64).build(), "材质键含空格");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "x".repeat(97), 0L).raw(ALBEDO, 64).build(), "材质键过长");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "a", 0L).build(), "空通道 mask=0");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureTransferHeader(1, 1L, "a", 0L, 8, 65536,
                null, null, null), "mask=8 越界");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureTransferHeader(1, 1L, "a", 0L, 1, 65536,
                ChannelSpec.raw(64), ChannelSpec.raw(64), null), "mask=1 却多给 normal");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureTransferHeader(1, 1L, "a", -1L, 1, 65536,
                ChannelSpec.raw(64), null, null), "revision 为负");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "a", 0L).chunkRawBytes(1000).raw(ALBEDO, 64).build(), "chunkRawBytes 非 256 倍数");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "a", 0L).chunkRawBytes(512).raw(ALBEDO, 64).build(), "chunkRawBytes 过小");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureTransferHeader.builder(1L, "a", 0L).chunkRawBytes(300 * 1024).raw(ALBEDO, 64).build(), "chunkRawBytes 过大");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(0), "分辨率 0 不在 HD 范围");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(-1), "分辨率负数不在 HD 范围");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(16), "16 及以下不进入 HD 通道（走默认 16×16 路径）");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(15), "15 不在 HD 范围");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(1025), "1025 超过 HD 上限 1024");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(2048), "2048 超过 HD 上限 1024");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(Integer.MAX_VALUE), "Integer.MAX_VALUE 超过 HD 上限");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.png(16, 100), "PNG 通道 16 及以下不进入 HD");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.png(1025, 100), "PNG 通道 1025 超上限");
        c.eq(128, ChannelSpec.raw(128).size(), "128 合法（不再被当作固定档位外的非法值）");
        c.eq(32, ChannelSpec.raw(32).size(), "32 在 17..1024 内合法");
        c.eq(17 * 17 * 4, ChannelSpec.raw(17).rgbaBytes(), "17 边界合法");
        c.eq(1024 * 1024 * 4, ChannelSpec.raw(1024).rgbaBytes(), "1024 边界合法");
        c.eq(777 * 777 * 4, ChannelSpec.raw(777).rgbaBytes(), "777 奇数尺寸合法");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new ChannelSpec(64, TextureEncoding.RAW_RGBA8_DEFLATE, 16387), "RAW payload 长度非 size^2*4");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new ChannelSpec(64, TextureEncoding.RAW_RGBA8_DEFLATE, 0), "RAW payload 为 0");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.png(64, 7), "PNG payload 小于签名长度");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.png(64, TextureProtocol.MAX_PNG_PAYLOAD_BYTES + 1), "PNG payload 超过上限");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new ChannelSpec(64, null, 16384), "通道编码为空");
        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS, () -> TextureTransferHeader.builder(1L, "a", 0L).raw(ALBEDO, 64).build().rawChunkLength(NORMAL, 0), "未声明通道取块长度");
        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS, () -> TextureTransferHeader.builder(1L, "a", 0L).raw(ALBEDO, 64).build().rawChunkLength(ALBEDO, 1), "块序号越界");

        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS, () -> new TextureChunkPacket(1L, ALBEDO, 0, new byte[0]), "空分块载荷");
        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS, () -> new TextureChunkPacket(1L, ALBEDO, -1, new byte[]{1}), "负块序号");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new TextureChunkPacket(0L, ALBEDO, 0, new byte[]{1}), "分块 transferId=0");
        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS, () -> new TextureChunkPacket(1L, ALBEDO, 0,
                new byte[TextureProtocol.MAX_COMPRESSED_CHUNK_BYTES + 1]), "压缩块超过全局上限");
    }

    private static void wireFormat(Checks c) {
        TextureTransferHeader mixed = TextureTransferHeader.builder(42L, "material_7", 9L)
                .chunkRawBytes(128 * 1024)
                .png(ALBEDO, 256, 20000).raw(NORMAL, 64).png(PBR, 1024, 3_000_000).build();
        byte[] headerBody = TextureStreamCodec.encodeHeader(mixed);
        c.ok(headerBody.length <= TextureProtocol.MAX_HEADER_BYTES, "头包体不超过上限");
        TextureTransferHeader back = TextureStreamCodec.decodeHeader(headerBody);
        c.eq(mixed, back, "头包体 roundtrip 相等");
        byte[] frame = TextureStreamCodec.frame(headerBody);
        c.ok(Arrays.equals(headerBody, TextureStreamCodec.unframe(frame, TextureProtocol.MAX_HEADER_BYTES)), "帧封装/拆封一致");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeHeader(Arrays.copyOf(headerBody, headerBody.length - 1)), "头包体截断被拒");
        byte[] withTrailing = Arrays.copyOf(headerBody, headerBody.length + 1);
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeHeader(withTrailing), "尾随字节被拒");
        byte[] zeroMask = headerBody.clone();
        int keyLen = "material_7".length();
        zeroMask[1 + 8 + 2 + keyLen + 8] = 0;
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeHeader(zeroMask), "mask=0 被拒");
        byte[] badVersion = headerBody.clone();
        badVersion[0] = 9;
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeHeader(badVersion), "版本 9 被拒");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeHeader(new byte[10]), "过短头被拒");
        byte[] malformedKey = headerBody.clone();
        // key 起始于偏移 11，把首字节改成空格
        malformedKey[11] = ' ';
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeHeader(malformedKey), "非法材质键字符被拒");
        byte[] wrongFrameLen = frame.clone();
        wrongFrameLen[3] ^= 1;
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.unframe(wrongFrameLen, TextureProtocol.MAX_HEADER_BYTES), "帧长不符被拒");

        byte[] payload = new byte[100];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 7 + 1);
        TextureChunkPacket packet = new TextureChunkPacket(42L, PBR, 17, payload);
        byte[] chunkBody = TextureStreamCodec.encodeChunk(packet);
        TextureChunkPacket backChunk = TextureStreamCodec.decodeChunk(chunkBody);
        c.eq(packet.transferId(), backChunk.transferId(), "分块 transferId");
        c.eq(packet.channel(), backChunk.channel(), "分块通道");
        c.eq(packet.chunkIndex(), backChunk.chunkIndex(), "分块序号");
        c.ok(Arrays.equals(payload, backChunk.payload()), "分块载荷一致");
        byte[] badLen = chunkBody.clone();
        // 载荷长度字段位于 8 + 1 + 4 = 13
        badLen[16] ^= 1;
        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS,
                () -> TextureStreamCodec.decodeChunk(badLen), "分块载荷长度字段不符被拒");
        c.throwsError(TextureProtocolException.class, TextureError.CHUNK_BOUNDS,
                () -> TextureStreamCodec.decodeChunk(Arrays.copyOf(chunkBody, chunkBody.length - 1)), "分块截断被拒");
        byte[] badChannel = chunkBody.clone();
        badChannel[8] = 7;
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureStreamCodec.decodeChunk(badChannel), "未知通道序号被拒");
    }

    private static void encoderChunking(Checks c) {
        // 自带 UTF-8 key 测试（ASCII 协议键）；验证编码器块序、长度与 zlib 完整性。
        TextureSource src = TextureTestSupport.sourceRawMixed("mixed_enc", 5L, 64, 256, 512, 11);
        TextureStreamEncoder.EncodedStream encoded = TextureStreamEncoder.encode(src, 100L);
        TextureTransferHeader h = encoded.header();
        c.eq(100L, h.transferId(), "编码头 transferId");
        c.eq(7, h.channelMask(), "编码头三通道");
        c.eq(1 + 4 + 16, encoded.chunks().size(), "64/256/512 三图共 21 块");
        int at = 0;
        for (TextureChannelType type : new TextureChannelType[]{ALBEDO, NORMAL, PBR}) {
            for (int idx = 0; idx < h.chunksFor(type); idx++) {
                TextureChunkPacket p = encoded.chunks().get(at++);
                c.eq(type, p.channel(), "编码顺序通道 " + type);
                c.eq(idx, p.chunkIndex(), "编码顺序块号");
                c.ok(p.payload().length > 0 && p.payload().length <= h.chunkRawBytes() + 1024, "压缩块长度合理");
            }
        }
        // 每个块独立解压应还原对应原始段
        for (TextureChunkPacket p : encoded.chunks()) {
            int rawLen = h.rawChunkLength(p.channel(), p.chunkIndex());
            byte[] expected = Arrays.copyOfRange(src.payload(p.channel()),
                    p.chunkIndex() * h.chunkRawBytes(), p.chunkIndex() * h.chunkRawBytes() + rawLen);
            byte[] raw = new byte[rawLen];
            TextureDecoder.inflateInto(p.payload(), raw, 0, rawLen);
            c.ok(Arrays.equals(expected, raw), "块解压还原 " + p.channel() + "#" + p.chunkIndex());
        }
        long rawTotal = src.payload(ALBEDO).length + src.payload(NORMAL).length + src.payload(PBR).length;
        long compressedTotal = encoded.chunks().stream().mapToLong(p -> p.payload().length).sum();
        c.ok(compressedTotal > 0 && compressedTotal < rawTotal, "规律数据压缩后小于原始字节");
        // 流式回调与 encode 等价
        StringBuilder order = new StringBuilder();
        TextureStreamEncoder.stream(src, 100L, TextureStreamEncoder.DEFAULT_DEFLATE_LEVEL, new TextureStreamEncoder.ChunkSink() {
            @Override
            public void onHeader(TextureTransferHeader header) {
                order.append("H;");
            }

            @Override
            public void onChunk(TextureChunkPacket chunk) {
                order.append(chunk.channel().key()).append('#').append(chunk.chunkIndex()).append(';');
            }
        });
        c.ok(order.toString().startsWith("H;albedo#0;normal#0;"), "流式回调先头后块按通道顺序");
        c.ok(order.toString().endsWith("pbr#15;"), "流式回调以最后通道最后一块结束");

        // 1024 三图分块数（不在此节解压，只验证头与块数）
        TextureSource big = TextureTestSupport.sourceRawAll("big_enc", 1L, 1024, 3);
        TextureStreamEncoder.EncodedStream bigEncoded = TextureStreamEncoder.encode(big, 101L);
        c.eq(192, bigEncoded.chunks().size(), "1024 三图共 192 块");
        c.eq(64, bigEncoded.header().chunksFor(PBR), "1024 PBR 64 块");
        c.ok(bigEncoded.chunks().get(0).payload().length <= 65536 + 1024, "1024 块压缩长度不超过上界");

        // 编码参数
        c.throwsError(IllegalArgumentException.class, null, () -> TextureStreamEncoder.encode(src, 100L, 10), "deflateLevel 超范围");
        // TextureSource 校验
        byte[] png64 = TextureTestSupport.encodePng(patternAlbedo(64, 1), 64);
        c.throwsError(TextureProtocolException.class, TextureError.PNG_SIZE_MISMATCH,
                () -> TextureSource.builder("p", 0L).png(ALBEDO, 256, png64).build(), "PNG 实际 64 声明 256 被拒");
        c.throwsError(TextureProtocolException.class, TextureError.PNG_DECODE,
                () -> TextureSource.builder("p", 0L).png(ALBEDO, 64, "not a png file at all".getBytes(StandardCharsets.UTF_8)).build(), "非 PNG 载荷被拒");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL,
                () -> TextureSource.builder("p", 0L).raw(ALBEDO, 64, new byte[16383]).build(), "RAW 载荷长度不符被拒");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureSource.builder("p", 0L).build(), "无通道 source 被拒");
        TextureSource mixedEncoded = TextureSource.builder("mixed_enc_formats", 2L)
                .png(ALBEDO, 64, png64).raw(NORMAL, 64, patternNormal(64, 3)).raw(PBR, 256, patternPbr(256, 4)).build();
        c.eq(7, mixedEncoded.channelMask(), "混合编码 source 三通道");
        c.eq(TextureEncoding.PNG_RGBA8_DEFLATE, mixedEncoded.spec(ALBEDO).encoding(), "albedo 用 PNG");
        c.eq(64L * 64 * 4, (long) mixedEncoded.spec(ALBEDO).rgbaBytes(), "PNG 通道容量按像素尺寸");
    }

    private static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
