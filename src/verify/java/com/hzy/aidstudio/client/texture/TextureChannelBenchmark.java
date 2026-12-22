package com.hzy.aidstudio.client.texture;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import static com.hzy.aidstudio.client.texture.TextureChannelType.ALBEDO;
import static com.hzy.aidstudio.client.texture.TextureChannelType.NORMAL;
import static com.hzy.aidstudio.client.texture.TextureChannelType.PBR;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.KIB;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.MIB;

/**
 * 独立高清贴图通道的可复跑 CPU 基准。测量真实耗时（中位数）：服务端编码+zlib 分块、客户端接收解压+解码、
 * PNG 解码、每 tick 上传调度（MemoryTextureBackend 模拟显存，真实 GL 上传未纳入）、字节预算 LRU 压力。
 * 输出人类可读行与 BENCH_METRIC key=value 行，数值是本机 JVM 实测，不代表游戏内帧率。
 */
public final class TextureChannelBenchmark {
    // t21 起 HD 支持 17..1024 任意整数边长（非固定档位）；基准取边界与若干非 2 次幂尺寸作为代表。
    private static final int[] SIZES = {17, 48, 100, 256, 512, 777, 1024};
    private static final int[] PNG_SIZES = {100, 256, 512, 777};
    private static final int ROUNDS = 5;

    private TextureChannelBenchmark() {
    }

    public static void main(String[] args) {
        System.out.println("== aidstudio texture channel benchmark ==");
        System.out.println("environment java=" + System.getProperty("java.version")
                + " vendor=" + System.getProperty("java.vendor")
                + " os=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " arch=" + System.getProperty("os.arch")
                + " cpus=" + Runtime.getRuntime().availableProcessors()
                + " maxHeapMB=" + (Runtime.getRuntime().maxMemory() / MIB));
        benchmarkEncode();
        benchmarkDecode();
        benchmarkPng();
        benchmarkUpload();
        benchmarkLru();
        System.out.println("== benchmark done ==");
    }

    private static void metric(String key, Object value) {
        System.out.println("BENCH_METRIC " + key + "=" + value);
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static long median(long[] values) {
        long[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    private static String mibPerSecond(long bytes, long nanos) {
        if (nanos <= 0) return "n/a";
        return String.format(Locale.ROOT, "%.1f", bytes / (nanos / 1e9) / MIB);
    }

    // ------------------------------------------------------------------ 1. 编码
    private static void benchmarkEncode() {
        System.out.println("-- [1] 服务端编码 + zlib 分块（三图 RAW，pattern 数据，deflateLevel=6，%d 轮中位数） --".formatted(ROUNDS));
        for (int size : SIZES) {
            TextureSource src = TextureTestSupport.sourceRawAll("bench_enc_" + size, 1L, size, 300 + size % 97);
            long rawBytes = src.payload(ALBEDO).length + src.payload(NORMAL).length + src.payload(PBR).length;
            for (int w = 0; w < 2; w++) TextureStreamEncoder.encode(src, 1L + w);
            long[] nanos = new long[ROUNDS];
            long compressedBytes = 0;
            int chunks = 0;
            for (int r = 0; r < ROUNDS; r++) {
                long t0 = System.nanoTime();
                TextureStreamEncoder.EncodedStream encoded = TextureStreamEncoder.encode(src, 100L + r);
                nanos[r] = System.nanoTime() - t0;
                chunks = encoded.chunks().size();
                long sum = 0;
                for (TextureChunkPacket p : encoded.chunks()) sum += p.payload().length;
                compressedBytes = sum;
            }
            long med = median(nanos);
            System.out.println(String.format(Locale.ROOT,
                    "ENC size=%d raw_bytes=%d compressed_bytes=%d ratio=%.3f chunks=%d median_ms=%.3f raw_mib_per_s=%s",
                    size, rawBytes, compressedBytes, (double) compressedBytes / rawBytes, chunks, med / 1e6, mibPerSecond(rawBytes, med)));
            metric("enc_" + size + "_raw_bytes", rawBytes);
            metric("enc_" + size + "_compressed_bytes", compressedBytes);
            metric("enc_" + size + "_chunks", chunks);
            metric("enc_" + size + "_median_ms", round(med / 1e6));
            metric("enc_" + size + "_raw_mib_per_s", mibPerSecond(rawBytes, med));
        }
    }

    // ------------------------------------------------------------------ 2. 接收解压 + 解码（模拟 worker 串行）
    private static void benchmarkDecode() {
        System.out.println("-- [2] 客户端接收入队 + 工作线程解压/解码（手动单线程执行，不含 GPU 上传，%d 轮中位数） --".formatted(ROUNDS));
        for (int size : SIZES) {
            TextureSource src = TextureTestSupport.sourceRawAll("bench_dec_" + size, 1L, size, 400 + size % 97);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 500L);
            long rawBytes = src.payload(ALBEDO).length + src.payload(NORMAL).length + src.payload(PBR).length;
            long[] nanos = new long[ROUNDS];
            for (int r = 0; r < ROUNDS + 2; r++) { // 前 2 轮预热不计入
                ManualExecutor ex = new ManualExecutor();
                TextureChannel ch = new TextureChannel(TextureTestSupport.config(), new MemoryTextureBackend(8), ex, System::nanoTime);
                long t0 = System.nanoTime();
                ch.beginTransfer(enc.header());
                for (TextureChunkPacket p : enc.chunks()) ch.acceptChunk(p);
                ex.runAll();
                long t1 = System.nanoTime();
                if (r >= 2) nanos[r - 2] = t1 - t0;
                if (ch.statusOf(src.materialId()) == null || ch.statusOf(src.materialId()).status() != TextureLoadStatus.WAITING_FOR_GPU) {
                    throw new AssertionError("benchmark decode 未达到 WAITING_FOR_GPU: " + ch.statusOf(src.materialId()));
                }
                ch.close();
            }
            long med = median(nanos);
            System.out.println(String.format(Locale.ROOT,
                    "DECODE size=%d raw_bytes=%d chunks=%d median_ms=%.3f rgba_mib_per_s=%s",
                    size, rawBytes, enc.chunks().size(), med / 1e6, mibPerSecond(rawBytes, med)));
            metric("decode_" + size + "_raw_bytes", rawBytes);
            metric("decode_" + size + "_median_ms", round(med / 1e6));
            metric("decode_" + size + "_rgba_mib_per_s", mibPerSecond(rawBytes, med));
        }
    }

    // ------------------------------------------------------------------ 3. PNG 解码
    private static void benchmarkPng() {
        System.out.println("-- [3] PNG 解码为 RGBA8（ImageIO，工作线程内执行的纯 CPU 部分，%d 轮中位数） --".formatted(ROUNDS));
        for (int size : PNG_SIZES) {
            byte[] rgba = TextureTestSupport.patternAlbedo(size, 5);
            byte[] png = TextureTestSupport.encodePng(rgba, size);
            TextureDecoder.decodePng(png, size);
            long[] nanos = new long[ROUNDS];
            for (int r = 0; r < ROUNDS; r++) {
                long t0 = System.nanoTime();
                byte[] decoded = TextureDecoder.decodePng(png, size);
                nanos[r] = System.nanoTime() - t0;
                if (decoded.length != rgba.length) throw new AssertionError("decode length");
            }
            long med = median(nanos);
            long rgbaBytes = (long) size * size * 4;
            System.out.println(String.format(Locale.ROOT,
                    "PNG size=%d png_bytes=%d rgba_bytes=%d median_ms=%.3f rgba_mib_per_s=%s",
                    size, png.length, rgbaBytes, med / 1e6, mibPerSecond(rgbaBytes, med)));
            metric("png_" + size + "_file_bytes", png.length);
            metric("png_" + size + "_median_ms", round(med / 1e6));
            metric("png_" + size + "_rgba_mib_per_s", mibPerSecond(rgbaBytes, med));
        }
    }

    // ------------------------------------------------------------------ 4. 上传调度
    private static void benchmarkUpload() {
        System.out.println("-- [4] 每 tick 上传调度（1024 三图 12MiB，MemoryTextureBackend 模拟 arraycopy 上传；含 begin/入队/解压后的 tick 循环） --");
        TextureSource src = TextureTestSupport.sourceRawAll("bench_upload", 1L, 1024, 77);
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 700L);
        long total = 12L * MIB;
        for (int variant = 0; variant < 2; variant++) {
            TextureChannelConfig cfg = variant == 0
                    ? TextureTestSupport.config() // 1MiB/tick, 256KiB slice, max 8 slices
                    : TextureTestSupport.config().withSliceBytes(64 * 1024).withUploadBytesPerTick(64 * 1024).withMaxSlicesPerTick(1);
            String name = variant == 0 ? "default_1mib_per_tick" : "controlled_64kib_per_tick";
            long[] totalNanos = new long[ROUNDS];
            long[] maxTickNanos = new long[ROUNDS];
            int ticks = 0;
            long uploaded = 0;
            for (int r = 0; r < ROUNDS + 1; r++) { // 第 0 轮预热，不计入
                ManualExecutor ex = new ManualExecutor();
                MemoryTextureBackend gpu = new MemoryTextureBackend(8);
                AtomicLong clock = new AtomicLong(1_000_000_000L);
                TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
                ch.beginTransfer(enc.header());
                for (TextureChunkPacket p : enc.chunks()) ch.acceptChunk(p);
                ex.runAll();
                long t0 = System.nanoTime();
                int t = 0;
                long max = 0;
                long sum = 0;
                int guard = 0;
                while (ch.statusOf("bench_upload").status().inFlight() && guard++ < 1000) {
                    long s = System.nanoTime();
                    UploadTickResult res = ch.tickUploads(clock.addAndGet(50_000_000L));
                    long d = System.nanoTime() - s;
                    if (d > max) max = d;
                    if (res.bytesUploaded() > cfg.uploadBytesPerTick()) throw new AssertionError("超过每 tick 预算");
                    sum += res.bytesUploaded();
                    t++;
                }
                long elapsed = System.nanoTime() - t0;
                if (sum != total || ch.statusOf("bench_upload").status() != TextureLoadStatus.READY) {
                    throw new AssertionError("benchmark upload 未完整上传: " + ch.statusOf("bench_upload"));
                }
                if (r > 0) {
                    totalNanos[r - 1] = elapsed;
                    maxTickNanos[r - 1] = max;
                }
                ticks = t;
                uploaded = sum;
                ch.close();
            }
            long med = median(totalNanos);
            long medMaxTick = median(maxTickNanos);
            System.out.println(String.format(Locale.ROOT,
                    "UPLOAD variant=%s bytes=%d ticks=%d simulated_median_ms=%.3f max_tick_median_us=%.1f simulated_mib_per_s=%s note=MemoryTextureBackend_arraycopy_not_real_GL",
                    name, uploaded, ticks, med / 1e6, medMaxTick / 1e3, mibPerSecond(total, med)));
            metric("upload_" + name + "_bytes", uploaded);
            metric("upload_" + name + "_ticks", ticks);
            metric("upload_" + name + "_bytes_per_tick", cfg.uploadBytesPerTick());
            metric("upload_" + name + "_slice_bytes", cfg.sliceBytes());
            metric("upload_" + name + "_median_total_ms", round(med / 1e6));
            metric("upload_" + name + "_median_max_tick_us", round(medMaxTick / 1e3));
            metric("upload_" + name + "_simulated_mib_per_s", mibPerSecond(total, med));
        }
    }

    // ------------------------------------------------------------------ 5. LRU 压力
    private static void benchmarkLru() {
        System.out.println("-- [5] 字节预算 LRU 压力：40 个 256 三图材质（各 768KiB），预算 8MiB（可驻留 10 个），每加载一个访问上一个 --");
        int materials = 40;
        int budget = (int) (8 * MIB);
        long materialBytes = 768L * KIB;
        TextureChannelConfig cfg = TextureTestSupport.config()
                .withGpuBudgetBytes(budget).withSliceBytes(256 * 1024).withUploadBytesPerTick(MIB).withMaxSlicesPerTick(8);
        TextureStreamEncoder.EncodedStream[] streams = new TextureStreamEncoder.EncodedStream[materials];
        TextureSource[] sources = new TextureSource[materials];
        for (int i = 0; i < materials; i++) {
            sources[i] = TextureTestSupport.sourceRawAll("lru_bench_" + i, 1L, 256, 500 + i);
            streams[i] = TextureStreamEncoder.encode(sources[i], 20_000L + i);
        }
        long[] totalNanos = new long[ROUNDS];
        int lastEvictions = 0;
        int lastResidents = 0;
        long lastUsed = 0;
        long lastReleasedSlots = 0;
        long lastPhysical = 0;
        for (int r = 0; r < ROUNDS + 1; r++) {
            ManualExecutor ex = new ManualExecutor();
            MemoryTextureBackend gpu = new MemoryTextureBackend(8);
            AtomicLong clock = new AtomicLong(1_000_000_000L);
            TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
            long t0 = System.nanoTime();
            for (int i = 0; i < materials; i++) {
                ch.beginTransfer(streams[i].header());
                for (TextureChunkPacket p : streams[i].chunks()) ch.acceptChunk(p);
                ex.runAll();
                UploadTickResult res = ch.tickUploads(clock.addAndGet(50_000_000L));
                if (res.completedMaterials() != 1) throw new AssertionError("LRU benchmark 第 " + i + " 个未完成: " + res);
                if (ch.statistics().usedGpuBytes() > budget) throw new AssertionError("usedGpu 超预算");
                if (i >= 1) {
                    TextureBinding prev = ch.bindingFor("lru_bench_" + (i - 1));
                    if (prev.placeholder()) throw new AssertionError("上一个材质不应被淘汰: " + (i - 1));
                }
            }
            long elapsed = System.nanoTime() - t0;
            TextureChannelStats st = ch.statistics();
            if (r > 0) totalNanos[r - 1] = elapsed;
            lastEvictions = (int) st.evictions();
            lastResidents = st.residentMaterials();
            lastUsed = st.usedGpuBytes();
            lastReleasedSlots = gpu.slotsReleased();
            lastPhysical = gpu.physicalBytes();
            if (st.evictions() != materials - 10 || st.residentMaterials() != 10 || st.usedGpuBytes() != 10 * materialBytes) {
                throw new AssertionError("LRU benchmark 结果异常: " + st);
            }
            if (gpu.doubleReleases() != 0) throw new AssertionError("重复释放");
            // 最终驻留 30..39；检查最后一个材质绑定完整
            TextureBinding last = ch.bindingFor("lru_bench_" + (materials - 1));
            if (last.placeholder() || !Arrays.equals(sources[materials - 1].payload(PBR), gpu.pixelsOf(last.slot(PBR)))) {
                throw new AssertionError("LRU benchmark 最终材质像素不符");
            }
            ch.close();
        }
        long med = median(totalNanos);
        System.out.println(String.format(Locale.ROOT,
                "LRU materials=%d material_bytes=%d budget=%d evictions=%d residents=%d used_gpu=%d released_slots=%d physical_bytes=%d median_total_ms=%.3f avg_per_material_us=%.1f",
                materials, materialBytes, budget, lastEvictions, lastResidents, lastUsed, lastReleasedSlots, lastPhysical,
                med / 1e6, med / 1e3 / materials));
        metric("lru_materials", materials);
        metric("lru_material_bytes", materialBytes);
        metric("lru_budget", budget);
        metric("lru_evictions", lastEvictions);
        metric("lru_residents", lastResidents);
        metric("lru_used_gpu", lastUsed);
        metric("lru_released_slots", lastReleasedSlots);
        metric("lru_physical_bytes", lastPhysical);
        metric("lru_median_total_ms", round(med / 1e6));
        metric("lru_avg_per_material_us", round(med / 1e3 / materials));
    }
}
