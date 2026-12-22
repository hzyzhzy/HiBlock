package com.hzy.aidstudio.client.texture;

import com.hzy.aidstudio.client.texture.TextureTestSupport.Checks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static com.hzy.aidstudio.client.texture.TextureChannelType.ALBEDO;
import static com.hzy.aidstudio.client.texture.TextureChannelType.NORMAL;
import static com.hzy.aidstudio.client.texture.TextureChannelType.PBR;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.MIB;

/**
 * t21：任意整数方形边长（17..1024，含非 2 次幂/奇数）的 HD 通道测试（纯 CPU，MemoryTextureBackend）。
 * 覆盖范围边界（0/16/17/1024/1025）、非行对齐的线性分块重组、默认配置端到端、以及
 * 每 tick 预算/片大小小于一行时的子行像素段上传（uploadSpan）。
 */
public final class TextureArbitrarySizeCheck {
    private TextureArbitrarySizeCheck() {
    }

    public static void main(String[] args) {
        System.out.println("== aidstudio arbitrary HD size check (17..1024, non-power-of-two) ==");
        long start = System.nanoTime();
        int total = 0;
        total += protocolRange();
        total += linearChunkingNonAligned();
        total += defaultConfigEndToEnd();
        total += subRowUpload();
        System.out.println("ALL PASS  断言=" + total + "  总耗时=" + (System.nanoTime() - start) / 1_000_000L + " ms");
    }

    private static int report(Checks c, String name, long start) {
        System.out.println("[PASS] " + name + "  断言=" + c.count + "  耗时=" + (System.nanoTime() - start) / 1_000_000L + " ms");
        return c.count;
    }

    private record Result(int ticks, long spanCalls, long uploadCalls, long totalSlices, long maxTickBytes, int maxTickSlices) {
    }

    // ------------------------------------------------------------------ 1. 协议范围边界
    private static int protocolRange() {
        Checks c = new Checks();
        long start = System.nanoTime();
        c.eq(17, TextureProtocol.MIN_SIZE, "MIN_SIZE=17（16 及以下走默认 16×16 路径）");
        c.eq(1024, TextureProtocol.MAX_SIZE, "MAX_SIZE=1024");
        for (int okSize : new int[]{17, 18, 48, 100, 127, 255, 257, 384, 777, 1023, 1024}) {
            c.ok(TextureProtocol.isAllowedSize(okSize), okSize + " 在 HD 范围");
            ChannelSpec raw = ChannelSpec.raw(okSize);
            c.eq(okSize, raw.size(), okSize + " ChannelSpec.raw.size");
            c.eq(okSize * okSize * 4, raw.rgbaBytes(), okSize + " rgbaBytes=size^2*4");
            c.eq(okSize * okSize * 4, raw.payloadBytes(), okSize + " RAW payloadBytes");
        }
        for (int badSize : new int[]{0, 1, 8, 15, 16, -1, -64, 1025, 1026, 2048, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            c.ok(!TextureProtocol.isAllowedSize(badSize), badSize + " 不在 HD 范围");
            c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.raw(badSize),
                    badSize + " ChannelSpec.raw 拒绝（PROTOCOL）");
        }
        ChannelSpec pngOdd = ChannelSpec.png(777, 12345);
        c.eq(777, pngOdd.size(), "PNG 777 规格合法");
        c.eq(777 * 777 * 4, pngOdd.rgbaBytes(), "PNG 777 解码容量按声明边长");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.png(16, 100), "PNG 16 及以下不进入 HD");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> ChannelSpec.png(1025, 100), "PNG 1025 超上限");

        // DecodedTexture.Channel 也不接受 16 及以下、1025+，但接受任意 17..1024 与精确 size^2*4 长度。
        DecodedTexture.Channel ch17 = new DecodedTexture.Channel(17, new byte[17 * 17 * 4]);
        c.eq(17, ch17.size(), "DecodedTexture.Channel(17) 构造合法");
        DecodedTexture.Channel ch777 = new DecodedTexture.Channel(777, new byte[777 * 777 * 4]);
        c.eq(777L * 777 * 4, ch777.bytes(), "DecodedTexture.Channel(777) bytes");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new DecodedTexture.Channel(16, new byte[16 * 16 * 4]), "DecodedTexture.Channel 拒绝 16");
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> new DecodedTexture.Channel(1025, new byte[1025 * 1025 * 4]), "DecodedTexture.Channel 拒绝 1025");
        c.throwsError(TextureProtocolException.class, TextureError.PAYLOAD_SIZE, () -> new DecodedTexture.Channel(17, new byte[17 * 17 * 4 - 4]), "DecodedTexture.Channel 长度不等于 size^2*4 被拒");
        c.throwsError(TextureProtocolException.class, TextureError.PAYLOAD_SIZE, () -> new DecodedTexture.Channel(17, new byte[18 * 18 * 4]), "DecodedTexture.Channel 错尺寸载荷被拒");

        // PNG 解码：任意整数尺寸可用；16 被协议范围拒绝；尺寸不符被拒。
        byte[] png17 = TextureTestSupport.encodePng(TextureTestSupport.patternAlbedo(17, 3), 17);
        c.eq(17 * 17 * 4, TextureDecoder.decodePng(png17, 17).length, "PNG 17×17 解码为 17^2*4 字节");
        byte[] png100 = TextureTestSupport.encodePng(TextureTestSupport.patternAlbedo(100, 4), 100);
        c.ok(Arrays.equals(TextureTestSupport.patternAlbedo(100, 4), TextureDecoder.decodePng(png100, 100)), "PNG 100×100 往返像素一致（非 2 次幂）");
        byte[] png16 = TextureTestSupport.encodePng(TextureTestSupport.patternAlbedo(16, 5), 16);
        c.throwsError(TextureProtocolException.class, TextureError.PROTOCOL, () -> TextureDecoder.decodePng(png16, 16), "decodePng 拒绝 16");
        c.throwsError(TextureProtocolException.class, TextureError.PNG_SIZE_MISMATCH, () -> TextureDecoder.decodePng(png100, 99), "decodePng 声明尺寸与 PNG 实际 100 不符被拒");
        c.throwsError(TextureProtocolException.class, TextureError.PNG_SIZE_MISMATCH, () -> TextureDecoder.decodePng(png17, 18), "decodePng 声明 18 与实际 17 不符被拒");
        return report(c, "协议范围边界 17..1024 / 0·16·1025 拒绝 / Channel 与 PNG 任意尺寸", start);
    }

    // ------------------------------------------------------------------ 2. 非行对齐线性分块
    private static int linearChunkingNonAligned() {
        Checks c = new Checks();
        long start = System.nanoTime();
        int[] sizes = {17, 48, 100, 257, 777};
        for (int size : sizes) {
            int chunkRaw = 4096;
            c.ok(chunkRaw % (size * 4) != 0, size + " 行字节 " + (size * 4) + " 不整除 4096（块边界落在行内）");
            byte[] rgba = TextureTestSupport.patternAlbedo(size, 30 + size);
            TextureSource src = TextureSource.builder("linear_" + size, 1L)
                    .chunkRawBytes(chunkRaw).raw(ALBEDO, size, rgba).build();
            TextureTransferHeader header = src.header(1000L + size);
            long total = (long) size * size * 4;
            int expectedChunks = (int) ((total + chunkRaw - 1) / chunkRaw);
            c.eq(expectedChunks, header.chunksFor(ALBEDO), size + " 线性块数");
            c.eq(total, header.totalRgbaBytes(), size + " RGBA 总字节");
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 1000L + size);
            c.eq(expectedChunks, enc.chunks().size(), size + " 编码块数");
            byte[] assembled = new byte[(int) total];
            List<TextureChunkPacket> shuffled = new ArrayList<>(enc.chunks());
            Collections.shuffle(shuffled, new Random(77 + size));
            for (TextureChunkPacket p : shuffled) {
                int rawLen = header.rawChunkLength(ALBEDO, p.chunkIndex());
                int offset = p.chunkIndex() * chunkRaw;
                c.ok(offset + rawLen <= total, size + " 块偏移不回越界");
                TextureDecoder.inflateInto(p.payload(), assembled, offset, rawLen);
            }
            c.ok(Arrays.equals(rgba, assembled), size + " 非行对齐 4096B 分块乱序解压重组逐字节一致");
            TextureTransferHeader wireBack = TextureStreamCodec.decodeHeader(TextureStreamCodec.encodeHeader(header));
            c.eq(header, wireBack, size + " 头线格式往返");
        }
        // PNG 通道同样按文件字节线性切块（任意 100×100 PNG，chunk 边界与 PNG 内容无关）
        byte[] rgbaPng = TextureTestSupport.patternAlbedo(100, 61);
        byte[] pngBytes = TextureTestSupport.encodePng(rgbaPng, 100);
        TextureSource pngSrc = TextureSource.builder("linear_png_100", 1L)
                .chunkRawBytes(1024).png(ALBEDO, 100, pngBytes).build();
        TextureTransferHeader pngHeader = pngSrc.header(1100L);
        TextureStreamEncoder.EncodedStream pngEnc = TextureStreamEncoder.encode(pngSrc, 1100L);
        byte[] pngAssembled = new byte[pngBytes.length];
        for (int i = pngEnc.chunks().size() - 1; i >= 0; i--) {
            TextureChunkPacket p = pngEnc.chunks().get(i);
            int rawLen = pngHeader.rawChunkLength(ALBEDO, p.chunkIndex());
            TextureDecoder.inflateInto(p.payload(), pngAssembled, p.chunkIndex() * 1024, rawLen);
        }
        c.ok(Arrays.equals(pngBytes, pngAssembled), "PNG 100×100 文件字节按 1024B 块倒序重组一致");
        c.ok(Arrays.equals(rgbaPng, TextureDecoder.decodePng(pngAssembled, 100)), "重组后的 PNG 解码像素一致");
        return report(c, "17/48/100/257/777 非行对齐线性分块（4096B 与 PNG 1024B）乱序重组", start);
    }

    // ------------------------------------------------------------------ 3. 默认配置端到端
    private static int defaultConfigEndToEnd() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config();

        Result r17 = run(TextureTestSupport.sourceRawAll("odd/17", 1L, 17, 5), cfg, 2001L, 1, c, "17 三图");
        c.eq(1, r17.ticks(), "17 三图 1 tick（三通道各 1 片 1156B）");
        c.eq(0L, r17.spanCalls(), "17 三图走整行带，无子行段");

        Result r48 = run(TextureTestSupport.sourceRawAll("odd/48", 1L, 48, 6), cfg, 2002L, 2, c, "48 三图");
        c.eq(1, r48.ticks(), "48 三图 1 tick（三通道各 1 片 9216B）");
        c.eq(0L, r48.spanCalls(), "48 三图走整行带");

        Result r100 = run(TextureTestSupport.sourceRawAll("odd/100", 1L, 100, 7), cfg, 2003L, 3, c, "100 三图");
        c.eq(1, r100.ticks(), "100 三图 1 tick（三通道各 1 片 40000B）");
        c.eq(0L, r100.spanCalls(), "100 三图走整行带");
        c.eq(120_000L, r100.maxTickBytes(), "100 三图单 tick 上传 120000 字节");

        Result r257 = run(TextureTestSupport.sourceRawAll("odd/257", 1L, 257, 8), cfg, 2004L, 4, c, "257 三图");
        c.eq(1, r257.ticks(), "257 三图 1 tick（792588B ≤ 1MiB，每通道 2 片共 6 片 ≤ 8）");
        c.eq(0L, r257.spanCalls(), "257 三图走整行带");

        Result r777 = run(TextureTestSupport.sourceRawAll("odd/777", 2L, 777, 9), cfg, 2005L, 5, c, "777 三图（奇数）");
        c.ok(r777.spanCalls() > 0L, "777 三图默认配置下预算余数触发子行像素段（uploadSpanCalls=" + r777.spanCalls() + "）");
        c.ok(r777.ticks() >= 7 && r777.ticks() <= 12, "777 三图 7.24MiB 约 7-12 ticks（实测 " + r777.ticks() + "）");
        c.eq(MIB, r777.maxTickBytes(), "777 三图有 tick 用满 1MiB 预算");
        c.ok(r777.maxTickSlices() <= 8, "777 三图单 tick 切片数不超 8");

        Result rMixed = run(TextureTestSupport.sourceRawMixed("odd/mixed", 3L, 777, 100, 48, 10), cfg, 2006L, 6, c, "混合 777/100/48");
        c.ok(rMixed.ticks() >= 2 && rMixed.ticks() <= 8, "混合尺寸 2.35MiB 需 2-8 ticks（实测 " + rMixed.ticks() + "）");

        // PNG 通道任意尺寸：100 PNG + 33 RAW + 384 PNG
        byte[] png100 = TextureTestSupport.encodePng(TextureTestSupport.patternAlbedo(100, 11), 100);
        byte[] png384 = TextureTestSupport.encodePng(TextureTestSupport.patternAlbedo(384, 12), 384);
        TextureSource pngSrc = TextureSource.builder("odd/png_mixed", 4L)
                .png(ALBEDO, 100, png100)
                .raw(NORMAL, 33, TextureTestSupport.patternNormal(33, 13))
                .png(PBR, 384, png384)
                .build();
        c.ok(pngSrc.header(2007L).chunksFor(PBR) >= 1, "384 PNG 分块（按文件字节）");
        run(pngSrc, cfg, 2007L, 7, c, "PNG/RAW 混合 100/33/384");
        return report(c, "默认配置端到端：17/48/100/257/777 三图、混合 777/100/48、PNG 100/33/384", start);
    }

    // ------------------------------------------------------------------ 4. 子行像素段（预算或片小于一行）
    private static int subRowUpload() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig base = TextureTestSupport.config();

        // A) 每 tick 预算 256B < 一行 400B：按 64 像素/子行段推进，100×100 单通道需 157 ticks
        TextureChannelConfig tiny = base.withUploadBytesPerTick(256).withSliceBytes(256).withMaxSlicesPerTick(8);
        Result ta = run(TextureTestSupport.sourceRawMixed("tiny/budget_100", 1L, 100, 0, 0, 21), tiny, 3001L, 11, c, "100 单通道 256B/tick");
        c.eq(157, ta.ticks(), "100×100 单通道 256B/tick：10000 像素/64 每 tick = 157 ticks");
        c.eq(256L, ta.maxTickBytes(), "256B/tick 预算被用满（整倍数像素）");
        c.ok(ta.spanCalls() >= 157L, "全部经子行像素段上传（uploadSpanCalls=" + ta.spanCalls() + "）");

        // B) 片 256B < 一行 400B、预算 1MiB：100 三图每片 ≤256B、每 tick ≤8 片
        TextureChannelConfig smallSlice = base.withSliceBytes(256).withUploadBytesPerTick(MIB).withMaxSlicesPerTick(8);
        Result tb = run(TextureTestSupport.sourceRawAll("tiny/slice_100", 1L, 100, 22), smallSlice, 3002L, 12, c, "100 三图 slice=256B");
        c.ok(tb.spanCalls() > 0L, "片小于一行时使用子行段（uploadSpanCalls=" + tb.spanCalls() + "）");
        c.ok(tb.maxTickBytes() <= 8L * 256L, "每 tick 上传字节 ≤ 8 片 × 256B = 2048B（实测 " + tb.maxTickBytes() + "）");
        c.eq(8, tb.maxTickSlices(), "每 tick 用满 8 片上限");
        c.ok(tb.ticks() >= 59 && tb.ticks() <= 90, "100 三图 120000B 在 2048B/tick 下约 59-90 ticks（实测 " + tb.ticks() + "）");

        // C) 行=400B、片=400B、预算=1000B：同一 tick 内混合整行带与半个行段，严格 1000B/tick，共 40 ticks
        TextureChannelConfig mixed = base.withUploadBytesPerTick(1000).withSliceBytes(400).withMaxSlicesPerTick(8);
        Result tc = run(TextureTestSupport.sourceRawAll("tiny/mixed_100", 1L, 100, 23), mixed, 3003L, 13, c, "100 三图 1000B/tick slice=400B");
        c.eq(120, tc.ticks(), "100 三图共 120000B / 1000B per tick = 120 ticks（整行带与子行段混合）");
        c.ok(tc.spanCalls() > 0L, "混合整行带/子行段场景使用子行段（uploadSpanCalls=" + tc.spanCalls() + "）");
        c.eq(1000L, tc.maxTickBytes(), "1000B/tick 预算被用满");

        // D) 片 256B（最小）< 整行 192B? 否：48 图行 192B ≤ 256B → 走整行带，每次仅 1 行（bySlice=1），每 tick 8 行=1536B，共 18 ticks
        Result td = run(TextureTestSupport.sourceRawAll("tiny/rows_48", 1L, 48, 24), smallSlice, 3004L, 14, c, "48 三图 slice=256B");
        c.eq(18, td.ticks(), "48 三图：144 行 / 每 tick 8 行(1 行/片) = 18 ticks");
        c.eq(0L, td.spanCalls(), "48 图行 192B ≤ slice 256B：走整行带，无子行段");
        c.eq(1536L, td.maxTickBytes(), "每 tick 8 片 × 192B = 1536B");
        return report(c, "子行像素段与极小预算/片：256B per tick、slice=256B、混合 1000B/tick", start);
    }

    // ------------------------------------------------------------------ 工具
    private static Result run(TextureSource src, TextureChannelConfig cfg, long transferId, int shuffleSeed, Checks c, String label) {
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
        try {
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, transferId);
            TextureTransferHeader header = enc.header();
            c.ok(ch.beginTransfer(header), label + " beginTransfer");
            List<TextureChunkPacket> shuffled = new ArrayList<>(enc.chunks());
            Collections.shuffle(shuffled, new Random(shuffleSeed));
            int accepted = 0;
            for (TextureChunkPacket p : shuffled) {
                if (ch.acceptChunk(p)) accepted++;
            }
            c.eq(enc.chunks().size(), accepted, label + " 全部块接受（乱序）");
            ex.runAll();
            TextureProgress wp = ch.statusOf(src.materialId());
            c.ok(wp != null && wp.status() == TextureLoadStatus.WAITING_FOR_GPU, label + " 乱序块解码完成 WAITING_FOR_GPU");
            c.ok(ch.bindingFor(src.materialId()).placeholder(), label + " 上传前显示占位");
            int ticks = 0;
            long totalSlices = 0L;
            long totalBytes = 0L;
            long maxTickBytes = 0L;
            int maxTickSlices = 0;
            while (ch.statusOf(src.materialId()).status().inFlight() && ticks < 5000) {
                UploadTickResult r = ch.tickUploads(clock.addAndGet(16_000_000L));
                if (r.bytesUploaded() > cfg.uploadBytesPerTick()) {
                    throw new AssertionError(label + " 单 tick 上传字节超过预算：" + r.bytesUploaded() + " > " + cfg.uploadBytesPerTick());
                }
                if (r.slices() > cfg.maxSlicesPerTick()) {
                    throw new AssertionError(label + " 单 tick 切片数超过上限：" + r.slices());
                }
                c.ok(r.bytesUploaded() >= 0L && r.slices() >= 0, label + " tick 返回值非负");
                maxTickBytes = Math.max(maxTickBytes, r.bytesUploaded());
                maxTickSlices = Math.max(maxTickSlices, r.slices());
                totalSlices += r.slices();
                totalBytes += r.bytesUploaded();
                ticks++;
            }
            c.eq(TextureLoadStatus.READY, ch.statusOf(src.materialId()).status(), label + " READY（ticks=" + ticks + "）");
            TextureBinding b = ch.bindingFor(src.materialId());
            c.ok(!b.placeholder() && b.revision() == src.revision() && b.channelMask() == src.channelMask(), label + " binding 元数据（revision/mask）");
            long expectedBytes = 0L;
            for (TextureChannelType type : TextureChannelType.declared(src.channelMask())) {
                ChannelSpec spec = header.spec(type);
                GpuSlot slot = b.slot(type);
                c.ok(slot.width() == spec.size() && slot.height() == spec.size(), label + " " + type + " 槽尺寸=" + spec.size());
                c.ok(b.isNative(type), label + " " + type + " isNative");
                byte[] expected = spec.encoding() == TextureEncoding.RAW_RGBA8_DEFLATE
                        ? src.payload(type) : TextureDecoder.decodePng(src.payload(type), spec.size());
                c.ok(Arrays.equals(expected, gpu.pixelsOf(slot)), label + " " + type + " 像素逐字节一致（" + spec.size() + "x" + spec.size() + "）");
                expectedBytes += (long) spec.size() * spec.size() * 4;
            }
            c.eq(expectedBytes, totalBytes, label + " 累计上传字节=解码 RGBA 总字节");
            c.eq(expectedBytes, ch.statistics().uploadBytes(), label + " statistics.uploadBytes");
            c.eq(expectedBytes, ch.statistics().usedGpuBytes(), label + " statistics.usedGpuBytes");
            c.eq(totalSlices, ch.statistics().uploadSlices(), label + " totalSlices=statistics.uploadSlices");
            c.eq(totalSlices, gpu.uploadCalls() - 3L, label + " 后端 upload/uploadSpan 总调用数=切片数（另 3 次占位）");
            c.ok(gpu.uploadSpanCalls() <= totalSlices, label + " 子行段调用数 ≤ 总切片数");
            c.eq(expectedBytes + 3L * 16 * 16 * 4, gpu.uploadBytes(), label + " 后端累计上传字节（另 3 次占位上传）");
            return new Result(ticks, gpu.uploadSpanCalls(), gpu.uploadCalls(), totalSlices, maxTickBytes, maxTickSlices);
        } finally {
            ch.close();
            c.eq(0, gpu.allocatedSlotCount(), label + " close 后无槽泄漏");
            c.eq(0L, gpu.physicalBytes(), label + " close 后物理显存 0");
            c.eq(0L, gpu.doubleReleases(), label + " 无重复释放");
        }
    }
}
