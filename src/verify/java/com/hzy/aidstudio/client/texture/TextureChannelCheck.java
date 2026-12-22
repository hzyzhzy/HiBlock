package com.hzy.aidstudio.client.texture;

import com.hzy.aidstudio.client.texture.TextureTestSupport.Checks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static com.hzy.aidstudio.client.texture.TextureChannelType.ALBEDO;
import static com.hzy.aidstudio.client.texture.TextureChannelType.NORMAL;
import static com.hzy.aidstudio.client.texture.TextureChannelType.PBR;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.KIB;
import static com.hzy.aidstudio.client.texture.TextureTestSupport.MIB;

/**
 * 独立高清贴图通道的纯 CPU 测试：状态机、占位降级、每 tick 上传预算、按字节预算 LRU 淘汰/释放、
 * revision 自动替换、失败恢复、取消/登出清理、真实线程池并发与 64/256/512/1024（含混合）端到端。
 * 显存用 MemoryTextureBackend 模拟；真实 GL 后端只参与编译验证。
 */
public final class TextureChannelCheck {
    private TextureChannelCheck() {
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== aidstudio texture channel check ==");
        long start = System.nanoTime();
        int total = TextureProtocolChecks.run();
        total += asyncStateMachine();
        total += uploadBudget();
        total += pngChannel();
        total += lruBudget();
        total += revisionReplacement();
        total += failureAndRetry();
        total += cancelAndLogout();
        total += realThreads();
        total += allSizes();
        System.out.println("ALL PASS  断言=" + total + "  总耗时=" + ms(start) + " ms");
    }

    private static int report(Checks c, String name, long start) {
        System.out.println("[PASS] " + name + "  断言=" + c.count + "  耗时=" + ms(start) + " ms");
        return c.count;
    }

    private static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static byte[] randomRgba(int size, int seed) {
        Random random = new Random(seed);
        byte[] data = new byte[size * size * 4];
        random.nextBytes(data);
        return data;
    }

    private static TextureChunkPacket corrupt(TextureChunkPacket p) {
        byte[] bad = p.payload().clone();
        bad[bad.length / 2] ^= 0x5A;
        return new TextureChunkPacket(p.transferId(), p.channel(), p.chunkIndex(), bad);
    }

    private static void autoLoad(TextureChannel ch, ManualExecutor ex, TextureSource src, long transferId) {
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, transferId);
        if (!ch.beginTransfer(enc.header())) throw new AssertionError("beginTransfer 被拒: " + src.materialId());
        for (TextureChunkPacket p : enc.chunks()) {
            if (!ch.acceptChunk(p)) throw new AssertionError("acceptChunk 被拒: " + p.chunkIndex());
        }
        ex.runAll();
    }

    private static UploadTickResult tickOnce(TextureChannel ch, AtomicLong clock) {
        return ch.tickUploads(clock.addAndGet(16_000_000L));
    }

    // ------------------------------------------------------------------ D: 异步状态机与占位
    private static int asyncStateMachine() {
        Checks c = new Checks();
        long start = System.nanoTime();
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(TextureTestSupport.config(), gpu, ex, clock::get);

        c.eq(3, gpu.allocatedSlotCount(), "启动只分配 3 个占位槽");
        c.eq(8192L, gpu.physicalBytes(), "16x16×8 层占位页物理字节");
        c.eq(3, gpu.uploadCalls(), "占位层上传调用 3 次");
        TextureBinding ph = ch.placeholderBinding();
        c.ok(ph.placeholder() && ph.channelMask() == 0 && ph.slot(ALBEDO).width() == 16, "占位绑定 16x16 且 placeholder=true");
        byte[] placeholderAlbedo = gpu.pixelsOf(ph.slot(ALBEDO));
        c.ok(placeholderAlbedo[0] == (byte) 156 && placeholderAlbedo[1] == (byte) 39 && placeholderAlbedo[2] == (byte) 176 && placeholderAlbedo[3] == (byte) 255,
                "占位 albedo 亮格紫黑棋盘色 (156,39,176,255)");
        byte[] placeholderNormal = gpu.pixelsOf(ph.slot(NORMAL));
        c.ok(placeholderNormal[0] == (byte) 128 && placeholderNormal[1] == (byte) 128 && placeholderNormal[2] == (byte) 255 && placeholderNormal[3] == (byte) 255,
                "占位 normal 中性 (128,128,255,255)");
        byte[] placeholderPbr = gpu.pixelsOf(ph.slot(PBR));
        c.ok(placeholderPbr[0] == (byte) 255 && placeholderPbr[1] == (byte) 204 && placeholderPbr[2] == 0 && placeholderPbr[3] == 0,
                "占位 PBR AO=255 rough=204 metal=0 emissive=0");
        c.ok(ch.bindingFor("never_requested").placeholder(), "未知材质立即返回占位");
        c.ok(ch.bindingFor(null).placeholder(), "null 材质返回占位");
        c.ok(ch.statusOf("never_requested") == null, "未请求材质状态为 null");

        TextureSource src = TextureTestSupport.sourceRawAll("material_0", 1L, 256, 5);
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 1001L);
        c.ok(ch.beginTransfer(enc.header()), "beginTransfer 接受新头");
        c.ok(!ch.beginTransfer(enc.header()), "重复 transferId 的头被忽略");
        TextureProgress p = ch.statusOf("material_0");
        c.eq(TextureLoadStatus.RECEIVING, p.status(), "初始状态 RECEIVING");
        c.eq(12, p.chunksTotal(), "256 三图共 12 块");
        c.eq(0, p.chunksReceived(), "未处理时 chunksReceived=0");
        c.eq(768L * KIB, p.bytesTotal(), "bytesTotal=768KiB");
        c.eq(768L * KIB, p.bytesToUpload(), "bytesToUpload=768KiB");
        c.ok(ch.bindingFor("material_0").placeholder(), "接收中显示占位");
        c.ok(p.placeholder(), "progress.placeholder=true");

        TextureChunkPacket first = enc.chunks().get(0);
        c.ok(ch.acceptChunk(first), "网络线程接受首块");
        c.eq(1, ex.pending(), "首块只入队，worker 尚未执行");
        c.eq(TextureLoadStatus.RECEIVING, ch.statusOf("material_0").status(), "未执行 worker 前仍 RECEIVING");
        c.eq(0L, ch.statusOf("material_0").bytesReceived(), "Netty 线程不做解压：bytesReceived 仍 0");
        c.eq(3L, gpu.uploadCalls(), "网络线程不触发任何上传");
        c.ok(ch.bindingFor("material_0").placeholder(), "未就绪仍占位");
        c.ok(!ch.acceptChunk(new TextureChunkPacket(999_999L, ALBEDO, 0, first.payload())), "未知 transferId 分块被拒");
        c.eq(1L, ch.statistics().chunksRejected(), "未知分块计入 rejected");

        for (TextureChunkPacket chunk : TextureTestSupport.shuffled(enc.chunks().subList(1, enc.chunks().size()), 3)) {
            c.ok(ch.acceptChunk(chunk), "接受块 " + chunk.channel() + "#" + chunk.chunkIndex());
        }
        c.eq(12, ex.pending(), "全部 12 块（含首块）在队列中等待");
        c.eq(0L, ch.statusOf("material_0").bytesReceived(), "worker 未跑仍 0 解压字节");
        c.eq(12, ex.runAll(), "手动驱动 12 个后台任务");
        TextureProgress waiting = ch.statusOf("material_0");
        c.eq(TextureLoadStatus.WAITING_FOR_GPU, waiting.status(), "worker 完成后 WAITING_FOR_GPU");
        c.eq(768L * KIB, waiting.bytesReceived(), "worker 解压全部载荷");
        c.eq(12, waiting.chunksReceived(), "全部 12 块已暂存");
        c.eq(0L, waiting.bytesUploaded(), "主线程未 tick 前未上传");
        c.eq(1.0, waiting.receiveFraction(), "接收进度 100%");
        c.ok(ch.bindingFor("material_0").placeholder(), "等待 GPU 时仍占位");
        c.eq(3, gpu.allocatedSlotCount(), "tick 前不分配材质槽");

        UploadTickResult r1 = tickOnce(ch, clock);
        c.eq(768L * KIB, r1.bytesUploaded(), "一 tick 上传 768KiB（3 片×256KiB）");
        c.eq(3, r1.slices(), "3 次 backend.upload 调用");
        c.eq(1, r1.completedMaterials(), "1 个材质完成");
        c.eq(0, r1.evictedMaterials(), "未淘汰");
        TextureProgress ready = ch.statusOf("material_0");
        c.eq(TextureLoadStatus.READY, ready.status(), "提交后 READY");
        c.eq(768L * KIB, ready.bytesUploaded(), "已上传字节=全量");
        c.eq(768L * KIB, ready.bytesToUpload(), "上传总量=RGBA 字节");
        c.eq(1.0, ready.uploadFraction(), "上传进度 100%");
        c.ok(!ready.placeholder(), "READY 后 placeholder=false");
        TextureBinding b = ch.bindingFor("material_0");
        c.ok(!b.placeholder(), "binding 自动切到新纹理");
        c.eq(1L, b.revision(), "binding revision");
        c.ok(b.generation() >= 1L, "binding generation 递增");
        c.eq(7, b.channelMask(), "binding channelMask=7");
        c.ok(b.isNative(ALBEDO) && b.isNative(NORMAL) && b.isNative(PBR), "三通道均原生");
        c.ok(b.slot(ALBEDO).width() == 256 && b.slot(NORMAL).width() == 256 && b.slot(PBR).width() == 256, "三通道尺寸 256");
        c.ok(Arrays.equals(src.payload(ALBEDO), gpu.pixelsOf(b.slot(ALBEDO))), "GPU albedo 像素与源逐字节一致");
        c.ok(Arrays.equals(src.payload(NORMAL), gpu.pixelsOf(b.slot(NORMAL))), "GPU normal 像素与源逐字节一致");
        c.ok(Arrays.equals(src.payload(PBR), gpu.pixelsOf(b.slot(PBR))), "GPU pbr 像素与源逐字节一致");
        c.eq(6L, gpu.uploadCalls(), "3 占位 + 3 通道上传");
        c.eq(768L * KIB + 3L * 16 * 16 * 4, gpu.uploadBytes(), "累计上传字节含占位");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "逻辑显存=768KiB");
        c.eq(768L * KIB, ch.statistics().peakUsedGpuBytes(), "峰值显存记录");
        c.eq(1, ch.statistics().residentMaterials(), "驻留材质 1");
        c.eq(0, ch.statistics().inFlightTransfers(), "无进行中传输");
        c.eq(2, gpu.pageCount(), "16 占位页 + 256 材质页");
        c.eq(8192L + 256L * 256 * 4 * 8, gpu.physicalBytes(), "256 桶页物理占用 8 层");
        c.eq(6, gpu.allocatedSlotCount(), "总槽位=3 占位+3 材质");

        UploadTickResult idle = tickOnce(ch, clock);
        c.eq(0L, idle.bytesUploaded(), "无待上传时 tick 不做工");
        c.ok(b == ch.bindingFor("material_0"), "无变化时渲染拿到同一个不可变绑定对象");
        c.eq(1L, ch.residentRevision("material_0"), "residentRevision=1");
        c.eq(-1L, ch.residentRevision("other"), "非驻留 revision=-1");
        c.eq(1, ch.allStatuses().size(), "allStatuses 每个材质一条");
        c.eq(TextureLoadStatus.READY, ch.statusOfTransfer(1001L).status(), "按 transferId 查最近终态 READY");

        ch.close();
        c.eq(0, gpu.allocatedSlotCount(), "close 后全部槽释放（含占位）");
        c.eq(0L, gpu.physicalBytes(), "close 后物理显存归零");
        c.eq(0L, ch.statistics().usedGpuBytes(), "close 后逻辑显存归零");
        c.ok(ch.bindingFor("material_0").placeholder(), "close 后返回占位");
        c.ok(ch.isClosed(), "isClosed=true");
        c.ok(!ch.beginTransfer(TextureTransferHeader.builder(1002L, "late", 0L).raw(ALBEDO, 64).build()), "关闭后拒绝新传输");
        c.eq(0L, ch.tickUploads(clock.get()).bytesUploaded(), "关闭后 tick 不做工");
        return report(c, "异步状态机/占位/自动替换(256)", start);
    }

    // ------------------------------------------------------------------ E: 每 tick 上传预算
    private static int uploadBudget() {
        Checks c = new Checks();
        long start = System.nanoTime();

        // 场景 1：256 三图，片 64KiB、预算 192KiB、最多 3 片：每 tick 恰好 3 片×64KiB
        {
            TextureChannelConfig cfg = TextureTestSupport.config()
                    .withSliceBytes(64 * 1024).withUploadBytesPerTick(192 * 1024).withMaxSlicesPerTick(3);
            MemoryTextureBackend gpu = new MemoryTextureBackend(8);
            ManualExecutor ex = new ManualExecutor();
            AtomicLong clock = new AtomicLong(1_000_000_000L);
            TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
            gpu.drainTickUploadCounters(); // 清零占位层上传的初始计数
            TextureSource src = TextureTestSupport.sourceRawAll("budget_a", 1L, 256, 21);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 2001L);
            TextureTestSupport.feed(ch, enc);
            ex.runAll();
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, ch.statusOf("budget_a").status(), "预算场景1 解码完成等待 GPU");
            long totalUploaded = 0;
            int ticks = 0;
            while (ch.statusOf("budget_a").status().inFlight() && ticks < 20) {
                UploadTickResult r = ch.tickUploads(clock.addAndGet(50_000_000L));
                long[] counters = gpu.drainTickUploadCounters();
                c.ok(r.bytesUploaded() <= 192L * 1024, "单 tick 上传字节不超过 192KiB 预算");
                c.eq(192L * 1024, r.bytesUploaded(), "预算填满 192KiB（3 片×64KiB）");
                c.eq(3, r.slices(), "每 tick 恰好 3 片");
                c.eq(r.bytesUploaded(), counters[0], "MemoryBackend 本 tick 实际上传字节与返回值一致");
                c.eq(r.slices(), (int) counters[1], "MemoryBackend 本 tick upload 调用数=片数");
                c.eq(64L * 1024, counters[0] / counters[1], "每片 64KiB");
                totalUploaded += r.bytesUploaded();
                ticks++;
                if (ticks < 4) {
                    c.eq(TextureLoadStatus.UPLOADING, ch.statusOf("budget_a").status(), "第 " + ticks + " tick 后仍 UPLOADING");
                    c.ok(ch.bindingFor("budget_a").placeholder(), "上传未完成绑定仍为占位");
                    c.eq(totalUploaded, ch.statusOf("budget_a").bytesUploaded(), "进度 bytesUploaded 逐步累加");
                    c.eq(totalUploaded / (double) (768L * KIB), ch.statusOf("budget_a").uploadFraction(), "上传进度比例正确");
                }
            }
            c.eq(4, ticks, "768KiB / 192KiB = 4 ticks 完成");
            c.eq(768L * KIB, totalUploaded, "累计上传=768KiB");
            c.eq(TextureLoadStatus.READY, ch.statusOf("budget_a").status(), "预算场景1 READY");
            c.ok(!ch.bindingFor("budget_a").placeholder(), "预算场景1 绑定已替换");
            c.ok(Arrays.equals(src.payload(PBR), gpu.pixelsOf(ch.bindingFor("budget_a").slot(PBR))), "预算场景1 PBR 像素完整");
            ch.close();
        }

        // 场景 2：片上限 256KiB 但每 tick 预算仅 64KiB：按预算削片（256 图行 1KiB → 64 行/片）
        {
            TextureChannelConfig cfg = TextureTestSupport.config()
                    .withSliceBytes(256 * 1024).withUploadBytesPerTick(64 * 1024).withMaxSlicesPerTick(8);
            MemoryTextureBackend gpu = new MemoryTextureBackend(8);
            ManualExecutor ex = new ManualExecutor();
            AtomicLong clock = new AtomicLong(1_000_000_000L);
            TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
            TextureSource src = TextureTestSupport.sourceRawMixed("budget_b", 1L, 256, 0, 0, 22);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 2002L);
            TextureTestSupport.feed(ch, enc);
            ex.runAll();
            int ticks = 0;
            while (ch.statusOf("budget_b").status().inFlight() && ticks < 20) {
                UploadTickResult r = ch.tickUploads(clock.addAndGet(50_000_000L));
                c.eq(64L * 1024, r.bytesUploaded(), "预算 64KiB 时每 tick 只传 64KiB（64 行）");
                c.eq(1, r.slices(), "64KiB 预算下每 tick 仅 1 片");
                c.ok(r.bytesUploaded() <= cfg.uploadBytesPerTick(), "不超过每 tick 字节预算");
                ticks++;
            }
            c.eq(4, ticks, "单通道 256KiB / 64KiB = 4 ticks");
            c.eq(TextureLoadStatus.READY, ch.statusOf("budget_b").status(), "预算场景2 READY");
            TextureBinding b = ch.bindingFor("budget_b");
            c.eq(1, b.channelMask(), "budget_b 仅 albedo 原生");
            c.ok(b.isNative(ALBEDO) && !b.isNative(NORMAL) && !b.isNative(PBR), "未声明通道绑定到占位层");
            c.ok(b.slot(NORMAL).width() == 16 && b.slot(PBR).width() == 16, "normal/pbr 槽位是 16x16 占位层");
            c.ok(ch.placeholderBinding().slot(NORMAL).handle() == b.slot(NORMAL).handle(), "未声明通道句柄指向占位槽");
            c.ok(Arrays.equals(src.payload(ALBEDO), gpu.pixelsOf(b.slot(ALBEDO))), "预算削片上传后像素完整");
            c.eq(256L * KIB, ch.statistics().usedGpuBytes(), "仅按 albedo 计显存 256KiB");
            ch.close();
        }

        // 场景 3：1024 三图 12MiB，默认 256KiB 片 / 1MiB 每 tick / 8 片上限 → 12 ticks，每 tick 4 片
        {
            TextureChannelConfig cfg = TextureTestSupport.config();
            MemoryTextureBackend gpu = new MemoryTextureBackend(8);
            ManualExecutor ex = new ManualExecutor();
            AtomicLong clock = new AtomicLong(1_000_000_000L);
            TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
            gpu.drainTickUploadCounters(); // 清零占位层上传的初始计数
            TextureSource src = TextureTestSupport.sourceRawAll("material_big", 4L, 1024, 31);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 2003L);
            c.eq(192, enc.chunks().size(), "1024 三图 192 个压缩块");
            c.eq(192, TextureTestSupport.feed(ch, enc), "192 块全部接受");
            ex.runAll();
            TextureProgress wp = ch.statusOf("material_big");
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, wp.status(), "1024 三图解码完成");
            c.eq(192, wp.chunksReceived(), "192 块全部暂存");
            c.eq(12L * MIB, wp.bytesReceived(), "12MiB 原始 RGBA 全部到位");
            c.ok(ch.bindingFor("material_big").placeholder(), "GPU 尚未上传：占位");
            c.eq(3, gpu.allocatedSlotCount(), "解码完成不分配 GPU 槽");
            long total = 0;
            int ticks = 0;
            while (ch.statusOf("material_big").status().inFlight() && ticks < 30) {
                long before = clock.addAndGet(50_000_000L);
                UploadTickResult r = ch.tickUploads(before);
                long[] counters = gpu.drainTickUploadCounters();
                c.eq(MIB, r.bytesUploaded(), "每 tick 恰好上传 1MiB");
                c.eq(4, r.slices(), "每 tick 4 片（每片 256KiB=64 行）");
                c.eq(r.bytesUploaded(), counters[0], "本 tick 实际字节=返回值");
                c.ok(r.bytesUploaded() <= cfg.uploadBytesPerTick(), "不超过每 tick 1MiB 预算");
                total += r.bytesUploaded();
                ticks++;
                if (ticks < 12) {
                    TextureProgress mid = ch.statusOf("material_big");
                    c.eq(TextureLoadStatus.UPLOADING, mid.status(), "第 " + ticks + " tick 后仍 UPLOADING");
                    c.ok(mid.placeholder(), "未提交时 placeholder=true");
                    c.ok(ch.bindingFor("material_big").placeholder(), "未提交时绑定为占位");
                    c.eq(total, mid.bytesUploaded(), "上传进度累加");
                } else {
                    c.eq(TextureLoadStatus.READY, ch.statusOf("material_big").status(), "第 12 tick 后 READY");
                    TextureBinding b = ch.bindingFor("material_big");
                    c.ok(!b.placeholder(), "READY 后绑定非占位");
                    c.ok(b.slot(ALBEDO).width() == 1024 && b.slot(NORMAL).width() == 1024 && b.slot(PBR).width() == 1024, "1024 三通道尺寸");
                    c.ok(Arrays.equals(src.payload(ALBEDO), gpu.pixelsOf(b.slot(ALBEDO))), "1024 albedo 像素一致");
                    c.ok(Arrays.equals(src.payload(NORMAL), gpu.pixelsOf(b.slot(NORMAL))), "1024 normal 像素一致");
                    c.ok(Arrays.equals(src.payload(PBR), gpu.pixelsOf(b.slot(PBR))), "1024 pbr 像素一致");
                    c.eq(64, gpu.pixelsOf(b.slot(ALBEDO)).length / 65536, "1024 albedo 槽内 4MiB");
                }
            }
            c.eq(12, ticks, "12MiB / 1MiB = 12 ticks");
            c.eq(12L * MIB, total, "累计上传 12MiB");
            c.eq(12L * MIB, ch.statistics().usedGpuBytes(), "1024 三图逻辑显存 12MiB");
            c.eq(48L, ch.statistics().uploadSlices(), "48 次分片上传调用");
            ch.close();
        }
        return report(c, "每 tick 上传预算与削片(256 两场景 + 1024 三图)", start);
    }

    // ------------------------------------------------------------------ C: PNG 通道
    private static int pngChannel() {
        Checks c = new Checks();
        long start = System.nanoTime();
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(TextureTestSupport.config(), gpu, ex, clock::get);

        int size = 256;
        byte[] albedoRgba = randomRgba(size, 77);
        int normalSize = 64;
        byte[] normalRgba = TextureTestSupport.patternNormal(normalSize, 4);
        int pbrSize = 64;
        byte[] pbrRgba = TextureTestSupport.patternPbr(pbrSize, 6);
        byte[] albedoPng = TextureTestSupport.encodePng(albedoRgba, size);
        byte[] pbrPng = TextureTestSupport.encodePng(pbrRgba, pbrSize);
        c.ok(albedoPng.length > 65536, "随机 256 albedo PNG 大于一个 64KiB 块（验证跨块 PNG 重组）");
        TextureSource src = TextureSource.builder("png_mat", 3L)
                .png(ALBEDO, size, albedoPng)
                .raw(NORMAL, normalSize, normalRgba)
                .png(PBR, pbrSize, pbrPng)
                .build();
        TextureTransferHeader header = src.header(3001L);
        c.eq((albedoPng.length + 65535) / 65536, header.chunksFor(ALBEDO), "PNG albedo 按文件字节分块");
        c.eq(1, header.chunksFor(NORMAL), "RAW normal 64 图 1 块");
        c.ok(header.chunksFor(ALBEDO) >= 2, "PNG albedo 跨至少两个块");
        c.eq(header.chunksFor(ALBEDO) + header.chunksFor(NORMAL) + header.chunksFor(PBR), header.totalChunks(), "PNG 总块数");

        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 3001L);
        TextureTestSupport.feed(ch, enc);
        ex.runAll();
        TextureProgress wp = ch.statusOf("png_mat");
        c.eq(TextureLoadStatus.WAITING_FOR_GPU, wp.status(), "PNG 在工作线程解码完成");
        c.eq(header.totalPayloadBytes(), wp.bytesTotal(), "进度按 PNG 文件+RAW 载荷字节");
        c.eq(1.0, wp.receiveFraction(), "PNG 接收进度 100%");
        c.eq(0L, wp.bytesUploaded(), "PNG 解码完成前不上传");
        UploadTickResult r = tickOnce(ch, clock);
        c.eq(256L * KIB + 16L * KIB + 16L * KIB, r.bytesUploaded(), "PNG 通道按解码后 RGBA 字节上传：288KiB");
        c.eq(3, r.slices(), "三通道各一片");
        c.eq(TextureLoadStatus.READY, ch.statusOf("png_mat").status(), "PNG 材质 READY");
        TextureBinding b = ch.bindingFor("png_mat");
        c.ok(!b.placeholder(), "PNG 材质绑定非占位");
        c.ok(b.slot(ALBEDO).width() == 256 && b.slot(NORMAL).width() == 64 && b.slot(PBR).width() == 64, "三通道可变分辨率：256/64/64");
        c.ok(Arrays.equals(albedoRgba, gpu.pixelsOf(b.slot(ALBEDO))), "PNG 解码后 albedo 逐字节等于原始 RGBA");
        c.ok(Arrays.equals(normalRgba, gpu.pixelsOf(b.slot(NORMAL))), "RAW normal 与源一致");
        c.ok(Arrays.equals(pbrRgba, gpu.pixelsOf(b.slot(PBR))), "PNG 解码后 pbr 逐字节等于原始 RGBA");
        c.eq(288L * KIB, ch.statistics().usedGpuBytes(), "PNG 材质显存按解码后 RGBA 计 288KiB");

        c.throwsError(TextureProtocolException.class, TextureError.PNG_SIZE_MISMATCH,
                () -> TextureDecoder.decodePng(albedoPng, 64), "decodePng 尺寸不符拒绝");
        c.throwsError(TextureProtocolException.class, TextureError.PNG_DECODE,
                () -> TextureDecoder.decodePng(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0}, 64), "过短 PNG 拒绝");

        // 损坏 PNG（保留 IHDR 的截断文件在 worker 解码失败 → FAILED + 占位）
        byte[] truncatedPng = Arrays.copyOf(albedoPng, Math.max(64, albedoPng.length / 2));
        TextureSource badPng = TextureSource.builder("png_broken", 1L).png(ALBEDO, size, truncatedPng).build();
        TextureStreamEncoder.EncodedStream badEnc = TextureStreamEncoder.encode(badPng, 3002L);
        TextureTestSupport.feed(ch, badEnc);
        ex.runAll();
        TextureProgress broken = ch.statusOf("png_broken");
        c.eq(TextureLoadStatus.FAILED, broken.status(), "截断 PNG 解码失败");
        c.eq(TextureError.PNG_DECODE, broken.error(), "失败原因 PNG_DECODE");
        c.ok(ch.bindingFor("png_broken").placeholder(), "PNG 失败显示占位");
        c.eq(0L, broken.bytesUploaded(), "失败材质不上传");
        c.eq(3, gpu.allocatedSlotCount() - 3, "失败 PNG 未留下材质槽");
        ch.close();
        return report(c, "PNG 通道解码/损坏降级/可变尺寸", start);
    }

    // ------------------------------------------------------------------ F: 字节预算 LRU
    private static int lruBudget() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config()
                .withGpuBudgetBytes(1536 * KIB) // 正好容纳两个 256 三图材质
                .withSliceBytes(256 * 1024).withUploadBytesPerTick(MIB).withMaxSlicesPerTick(8);
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);

        TextureSource[] sources = new TextureSource[4];
        long nextTransfer = 4000L;
        for (int i = 0; i < 4; i++) sources[i] = TextureTestSupport.sourceRawAll("lru_" + i, 1L, 256, 40 + i);

        autoLoad(ch, ex, sources[0], nextTransfer++);
        c.eq(TextureLoadStatus.WAITING_FOR_GPU, ch.statusOf("lru_0").status(), "A 解码完成");
        UploadTickResult ta = tickOnce(ch, clock);
        c.eq(1, ta.completedMaterials(), "A 提交");
        c.eq(TextureLoadStatus.READY, ch.statusOf("lru_0").status(), "A READY");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "A 占 768KiB");

        autoLoad(ch, ex, sources[1], nextTransfer++);
        tickOnce(ch, clock);
        c.eq(TextureLoadStatus.READY, ch.statusOf("lru_1").status(), "B READY");
        c.eq(1536L * KIB, ch.statistics().usedGpuBytes(), "A+B 占满 1.5MiB 预算");
        c.eq(9, gpu.allocatedSlotCount(), "3 占位 + A3 + B3 共 9 槽");

        TextureBinding bindingB = ch.bindingFor("lru_1"); // 先读 B（刷新 B）
        TextureBinding bindingA = ch.bindingFor("lru_0"); // 再读 A，使 A 比 B 更新 → B 成为最久未用
        c.ok(!bindingA.placeholder() && !bindingB.placeholder(), "A/B 都非占位");
        GpuSlot bPbrSlot = bindingB.slot(PBR);

        autoLoad(ch, ex, sources[2], nextTransfer++);
        UploadTickResult tc = tickOnce(ch, clock);
        c.eq(1, tc.evictedMaterials(), "载入 C 淘汰 1 个材质");
        c.eq(1, tc.completedMaterials(), "C 上传提交");
        c.eq(TextureLoadStatus.EVICTED, ch.statusOf("lru_1").status(), "最久未用的 B 被淘汰（EVICTED）");
        c.ok(ch.statusOf("lru_1").placeholder(), "被淘汰材质 progress.placeholder=true");
        c.ok(ch.statusOf("lru_1").message() != null && ch.statusOf("lru_1").message().contains("lru_2"), "EVICTED 消息说明淘汰诱因");
        c.ok(ch.bindingFor("lru_1").placeholder(), "被淘汰后绑定立即回占位");
        c.ok(ch.bindingFor("lru_0") == bindingA, "未淘汰的 A 绑定对象不变");
        c.ok(!ch.bindingFor("lru_2").placeholder(), "C 非占位");
        c.eq("lru_1", ch.evictionHistory().get(ch.evictionHistory().size() - 1), "淘汰记录为 lru_1");
        c.eq(1536L * KIB, ch.statistics().usedGpuBytes(), "淘汰后逻辑显存在预算内=1.5MiB");
        c.eq(1L, ch.statistics().evictions(), "淘汰计数 1");
        c.eq(9, gpu.allocatedSlotCount(), "B 的 3 槽释放后 C 复用 3 槽：3+3+3");
        c.eq(2, gpu.pageCount(), "占位页 + 256 桶一页");
        c.eq(8192L + 2L * 1024 * 1024, gpu.physicalBytes(), "物理占用=占位页+一个 256 页（2MiB）");
        c.eq(3L, gpu.slotsReleased(), "MemoryBackend slotsReleased=3（B 的 3 个槽）");
        c.eq(12L, gpu.uploadCalls(), "上传调用 3 占位 + A/B/C 各 3 = 12");
        c.ok(gpu.pixelsOf(bPbrSlot) == null, "B 旧槽像素已被清空释放");

        // 访问 C（最近），再请求 B 重载：现在最久未用的是 A → 淘汰 A
        TextureBinding bindingC = ch.bindingFor("lru_2");
        TextureSource bRev2 = TextureSource.builder("lru_1", 2L)
                .raw(ALBEDO, 256, sources[1].payload(ALBEDO)).raw(NORMAL, 256, sources[1].payload(NORMAL)).raw(PBR, 256, sources[1].payload(PBR)).build();
        autoLoad(ch, ex, bRev2, nextTransfer++);
        UploadTickResult tb2 = tickOnce(ch, clock);
        c.eq(1, tb2.evictedMaterials(), "重载 B 淘汰 1 个材质");
        c.eq(TextureLoadStatus.EVICTED, ch.statusOf("lru_0").status(), "A 最久未用被淘汰");
        c.eq(TextureLoadStatus.READY, ch.statusOf("lru_1").status(), "B 重载 READY");
        c.eq(2L, ch.statusOf("lru_1").revision(), "B 重载后 revision=2");
        c.ok(ch.bindingFor("lru_0").placeholder(), "A 回占位");
        c.ok(ch.bindingFor("lru_2") == bindingC, "C 绑定仍有效");
        c.ok(Arrays.equals(bRev2.payload(ALBEDO), gpu.pixelsOf(ch.bindingFor("lru_1").slot(ALBEDO))), "重载 B 像素正确");
        c.eq(1536L * KIB, ch.statistics().usedGpuBytes(), "驻留字节守恒");
        c.eq(2, ch.evictionHistory().size(), "两次淘汰均记录");
        c.eq("lru_0", ch.evictionHistory().get(1), "第二次淘汰 lru_0");

        ch.releaseMaterial("lru_2");
        c.ok(ch.bindingFor("lru_2").placeholder(), "releaseMaterial 后占位");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "释放一个后剩 768KiB");
        ch.releaseMaterial("lru_1");
        c.eq(0L, ch.statistics().usedGpuBytes(), "全部释放后逻辑显存 0");
        c.eq(3, gpu.allocatedSlotCount(), "只剩 3 个占位槽");
        c.eq(8192L, gpu.physicalBytes(), "256 页整页删除，只剩占位页 8KiB");
        c.eq(1, gpu.pageCount(), "页数 1（占位）");
        c.eq(1L, gpu.pagesReleased(), "整页释放次数 1（256 桶单页）");
        c.eq(0L, gpu.doubleReleases(), "无重复释放");
        ch.close();

        // 单材质超过总预算：直接失败，不驱逐任何驻留材质
        TextureChannelConfig small = TextureChannelConfig.defaults()
                .withGpuBudgetBytes(MIB).withSliceBytes(256 * 1024).withUploadBytesPerTick(MIB).withMaxSlicesPerTick(8);
        MemoryTextureBackend gpu2 = new MemoryTextureBackend(8);
        ManualExecutor ex2 = new ManualExecutor();
        TextureChannel ch2 = new TextureChannel(small, gpu2, ex2, clock::get);
        TextureSource resident = TextureTestSupport.sourceRawMixed("resident", 1L, 256, 0, 0, 50); // 256KiB
        autoLoad(ch2, ex2, resident, 4100L);
        tickOnce(ch2, clock);
        c.eq(TextureLoadStatus.READY, ch2.statusOf("resident").status(), "驻留材质 READY");
        TextureBinding residentBinding = ch2.bindingFor("resident");
        TextureSource tooBig = TextureTestSupport.sourceRawAll("too_big", 1L, 1024, 51); // 12MiB > 1MiB
        autoLoad(ch2, ex2, tooBig, 4101L);
        UploadTickResult r = ch2.tickUploads(clock.addAndGet(50_000_000L));
        c.eq(0L, r.bytesUploaded(), "超预算材质不被上传");
        c.eq(0, r.evictedMaterials(), "单材质超预算时不淘汰其他材质");
        TextureProgress p = ch2.statusOf("too_big");
        c.eq(TextureLoadStatus.FAILED, p.status(), "超预算材质 FAILED");
        c.eq(TextureError.BUDGET_EXCEEDED, p.error(), "错误码 BUDGET_EXCEEDED");
        c.ok(p.message() != null && p.message().contains("12582912") && p.message().contains("1048576"), "错误消息含需求字节与预算");
        c.ok(ch2.bindingFor("too_big").placeholder(), "超预算材质显示占位");
        c.ok(ch2.bindingFor("resident") == residentBinding, "驻留材质不受影响");
        c.eq(256L * KIB, ch2.statistics().usedGpuBytes(), "驻留显存未变");
        c.eq(4, gpu2.allocatedSlotCount(), "没有为超预算材质分配槽（3 占位+1 resident）");
        c.eq(0L, ch2.statistics().evictions(), "未发生淘汰");
        ch2.close();
        return report(c, "字节预算 LRU 淘汰/显存释放/超预算降级", start);
    }

    // ------------------------------------------------------------------ G: revision 自动替换
    private static int revisionReplacement() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config();
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);

        TextureSource rev1 = TextureTestSupport.sourceRawAll("material_0", 1L, 256, 61);
        TextureSource rev2 = TextureTestSupport.sourceRawAll("material_0", 2L, 256, 62);
        autoLoad(ch, ex, rev1, 5001L);
        tickOnce(ch, clock);
        TextureBinding b1 = ch.bindingFor("material_0");
        c.ok(!b1.placeholder() && b1.revision() == 1L, "rev1 READY");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "rev1 显存 768KiB");
        GpuSlot oldAlbedo = b1.slot(ALBEDO);
        GpuSlot oldNormal = b1.slot(NORMAL);
        GpuSlot oldPbr = b1.slot(PBR);
        int oldSlots = gpu.allocatedSlotCount();

        // rev2 到达：旧版继续显示，直到新版完整上传并原子替换
        TextureStreamEncoder.EncodedStream enc2 = TextureStreamEncoder.encode(rev2, 5002L);
        c.ok(ch.beginTransfer(enc2.header()), "rev2 新传输开始");
        c.eq(TextureLoadStatus.RECEIVING, ch.statusOf("material_0").status(), "新版本进行中优先展示其状态");
        c.ok(ch.bindingFor("material_0") == b1, "rev2 接收期间渲染仍拿 rev1 绑定");
        TextureTestSupport.feedChunks(ch, enc2);
        ex.runAll();
        c.eq(TextureLoadStatus.WAITING_FOR_GPU, ch.statusOf("material_0").status(), "rev2 解码完等待上传");
        c.ok(ch.statusOf("material_0").placeholder() == false, "已有 rev1 时新版本等待期间 placeholder=false");
        c.ok(ch.bindingFor("material_0") == b1, "rev2 等待 GPU 期间仍显示 rev1");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "rev2 尚未分配 GPU 槽");

        UploadTickResult r2 = tickOnce(ch, clock);
        c.eq(1, r2.completedMaterials(), "rev2 上传完成并提交");
        TextureBinding b2 = ch.bindingFor("material_0");
        c.ok(!b2.placeholder(), "rev2 READY 非占位");
        c.eq(2L, b2.revision(), "绑定 revision=2");
        c.ok(b2.generation() > b1.generation(), "绑定 generation 递增");
        c.eq(7, b2.channelMask(), "rev2 mask 仍为 7");
        c.ok(Arrays.equals(rev2.payload(ALBEDO), gpu.pixelsOf(b2.slot(ALBEDO))), "rev2 albedo 像素正确");
        c.ok(Arrays.equals(rev2.payload(NORMAL), gpu.pixelsOf(b2.slot(NORMAL))), "rev2 normal 像素正确");
        c.ok(Arrays.equals(rev2.payload(PBR), gpu.pixelsOf(b2.slot(PBR))), "rev2 pbr 像素正确");
        c.ok(gpu.pixelsOf(oldAlbedo) == null && gpu.pixelsOf(oldNormal) == null && gpu.pixelsOf(oldPbr) == null, "rev1 三槽已释放");
        c.eq(oldSlots, gpu.allocatedSlotCount(), "槽数不变：rev2 复用被释放后空出的层");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "显存仍是单份 768KiB，不是两倍");
        c.eq(2L, ch.residentRevision("material_0"), "residentRevision=2");
        c.eq(3L, gpu.slotsReleased(), "rev1 释放了 3 个槽");
        c.eq(2L, ch.statusOf("material_0").revision(), "statusOf 为 rev2 READY");

        // rev3 失败：旧 rev2 保留显示，progress 报 FAILED 且 placeholder=false
        TextureSource rev3 = TextureTestSupport.sourceRawAll("material_0", 3L, 256, 63);
        TextureStreamEncoder.EncodedStream enc3 = TextureStreamEncoder.encode(rev3, 5003L);
        c.ok(ch.beginTransfer(enc3.header()), "rev3 传输开始");
        TextureChunkPacket bad = corrupt(enc3.chunks().get(0));
        c.ok(ch.acceptChunk(bad), "损坏块入队");
        ex.runAll();
        TextureProgress failed = ch.statusOf("material_0");
        c.eq(TextureLoadStatus.FAILED, failed.status(), "rev3 失败 FAILED");
        c.eq(TextureError.DECOMPRESS, failed.error(), "rev3 错误码 DECOMPRESS");
        c.ok(!failed.placeholder(), "已有旧版可显示时 failed.placeholder=false");
        c.ok(ch.bindingFor("material_0") == b2, "rev3 失败后保留 rev2 绑定");
        c.eq(2L, ch.residentRevision("material_0"), "驻留仍是 rev2");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "rev3 失败不改变显存");

        TextureSource rev4 = TextureTestSupport.sourceRawAll("material_0", 4L, 256, 64);
        autoLoad(ch, ex, rev4, 5004L);
        tickOnce(ch, clock);
        TextureBinding b4 = ch.bindingFor("material_0");
        c.ok(!b4.placeholder() && b4.revision() == 4L, "rev4 重试成功 READY");
        c.ok(b4.generation() > b2.generation(), "rev4 generation 更新");
        c.ok(gpu.pixelsOf(b2.slot(ALBEDO)) == null, "rev4 替换后 rev2 槽释放");
        c.eq(768L * KIB, ch.statistics().usedGpuBytes(), "rev4 显存仍单份");
        c.ok(Arrays.equals(rev4.payload(ALBEDO), gpu.pixelsOf(b4.slot(ALBEDO))), "rev4 albedo 像素正确");
        ch.close();
        return report(c, "revision 自动替换/失败保留旧版", start);
    }

    // ------------------------------------------------------------------ H: 失败降级与重试
    private static int failureAndRetry() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config();
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);

        TextureSource src = TextureTestSupport.sourceRawAll("bad_mat", 1L, 256, 71);
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 6001L);
        c.ok(ch.beginTransfer(enc.header()), "坏图传输开始");
        TextureChunkPacket bad = corrupt(enc.chunks().get(2));
        c.ok(ch.acceptChunk(bad), "损坏块被接受入队（压缩层无法预检）");
        ex.runAll();
        TextureProgress p = ch.statusOf("bad_mat");
        c.eq(TextureLoadStatus.FAILED, p.status(), "zlib 损坏 → FAILED");
        c.eq(TextureError.DECOMPRESS, p.error(), "错误码 DECOMPRESS");
        c.ok(p.message() != null && !p.message().isEmpty(), "失败消息可读");
        c.ok(ch.bindingFor("bad_mat").placeholder(), "失败显示占位");
        c.ok(ch.statusOfTransfer(6001L).failed(), "按 transferId 可查到 FAILED 快照");
        c.eq(0L, ch.statistics().usedGpuBytes(), "失败材质不占显存");
        c.eq(3, gpu.allocatedSlotCount(), "失败不分配材质槽");
        c.ok(!ch.acceptChunk(enc.chunks().get(0)), "已失败的 transfer 不再接受分块");
        c.eq(0, ex.pending(), "失败后没有残留 worker 任务");

        TextureStreamEncoder.EncodedStream encRetry = TextureStreamEncoder.encode(src, 6002L);
        TextureTestSupport.feed(ch, encRetry);
        ex.runAll();
        tickOnce(ch, clock);
        c.eq(TextureLoadStatus.READY, ch.statusOf("bad_mat").status(), "重试 READY");
        c.ok(!ch.bindingFor("bad_mat").placeholder(), "重试后 binding 非占位");
        c.ok(Arrays.equals(src.payload(ALBEDO), gpu.pixelsOf(ch.bindingFor("bad_mat").slot(ALBEDO))), "重试像素正确");
        c.eq(6, gpu.allocatedSlotCount(), "重试成功后 3 占位 + 3 材质槽");
        ch.close();

        // 协议越界：未声明通道 / 块序号越界
        {
            MemoryTextureBackend g2 = new MemoryTextureBackend(8);
            ManualExecutor e2 = new ManualExecutor();
            TextureChannel c2 = new TextureChannel(cfg, g2, e2, clock::get);
            TextureTransferHeader h = TextureTransferHeader.builder(7001L, "only_albedo", 1L).raw(ALBEDO, 64).build();
            c.ok(c2.beginTransfer(h), "仅 albedo 头开始");
            c.ok(!c2.acceptChunk(new TextureChunkPacket(7001L, NORMAL, 0, new byte[]{1, 2, 3})), "未声明通道分块被拒");
            TextureProgress p2 = c2.statusOf("only_albedo");
            c.eq(TextureLoadStatus.FAILED, p2.status(), "未声明通道使整次传输失败");
            c.eq(TextureError.CHUNK_BOUNDS, p2.error(), "错误码 CHUNK_BOUNDS");
            c.ok(c2.bindingFor("only_albedo").placeholder(), "失败显示占位");
            c.eq(0L, c2.statistics().chunksAccepted(), "越界块不计 accepted");

            TextureTransferHeader h2 = TextureTransferHeader.builder(7002L, "idx_oob", 1L).raw(ALBEDO, 64).build();
            c.ok(c2.beginTransfer(h2), "idx_oob 开始");
            c.ok(!c2.acceptChunk(new TextureChunkPacket(7002L, ALBEDO, 1, new byte[]{1, 2, 3})), "块序号越界被拒");
            c.eq(TextureError.CHUNK_BOUNDS, c2.statusOf("idx_oob").error(), "块序号越界错误码");
            c.eq(0, e2.pending(), "越界块不入 worker 队列");
            // 压缩载荷超过该传输声明的块上限
            TextureTransferHeader h3 = TextureTransferHeader.builder(7011L, "payload_too_big", 1L).chunkRawBytes(4096).raw(ALBEDO, 64).build();
            c.ok(c2.beginTransfer(h3), "小 chunkRawBytes 头开始");
            c.ok(!c2.acceptChunk(new TextureChunkPacket(7011L, ALBEDO, 0, new byte[6000])), "载荷超过声明块上限+1024 被拒");
            c.eq(TextureError.CHUNK_BOUNDS, c2.statusOf("payload_too_big").error(), "超限载荷错误码");
            c2.close();
        }

        // GPU 分配失败：FAILED(GPU_ERROR)、占位、无泄漏
        {
            MemoryTextureBackend g2 = new MemoryTextureBackend(8);
            ManualExecutor e2 = new ManualExecutor();
            TextureChannel c2 = new TextureChannel(cfg, g2, e2, clock::get);
            autoLoad(c2, e2, TextureTestSupport.sourceRawAll("gpu_alloc_fail", 1L, 256, 72), 7003L);
            g2.failNextAllocate();
            UploadTickResult r = c2.tickUploads(clock.addAndGet(50_000_000L));
            c.eq(0L, r.bytesUploaded(), "分配失败不上传");
            c.eq(TextureLoadStatus.FAILED, c2.statusOf("gpu_alloc_fail").status(), "GPU 分配失败 → FAILED");
            c.eq(TextureError.GPU_ERROR, c2.statusOf("gpu_alloc_fail").error(), "错误码 GPU_ERROR");
            c.ok(c2.bindingFor("gpu_alloc_fail").placeholder(), "GPU 分配失败显示占位");
            c.eq(3, g2.allocatedSlotCount(), "分配失败未泄漏槽（仍 3 占位）");
            c.eq(0L, c2.statistics().usedGpuBytes(), "usedGpu 不变");
            // 同一通道重试成功
            autoLoad(c2, e2, TextureTestSupport.sourceRawAll("gpu_alloc_fail", 2L, 256, 72), 7012L);
            tickOnce(c2, clock);
            c.eq(TextureLoadStatus.READY, c2.statusOf("gpu_alloc_fail").status(), "分配失败后重试 READY");
            c2.close();
        }

        // GPU 上传失败：释放已分配的全部 3 个槽并回退占位
        {
            MemoryTextureBackend g2 = new MemoryTextureBackend(8);
            ManualExecutor e2 = new ManualExecutor();
            TextureChannel c2 = new TextureChannel(cfg, g2, e2, clock::get);
            TextureSource s = TextureTestSupport.sourceRawAll("gpu_upload_fail", 1L, 256, 73);
            autoLoad(c2, e2, s, 7004L);
            c.ok(c2.bindingFor("gpu_upload_fail").placeholder(), "上传前占位");
            g2.failUploadAfter(g2.uploadBytes()); // 下一次 upload 必失败（累计字节阈值=当前值）
            UploadTickResult r = c2.tickUploads(clock.addAndGet(50_000_000L));
            c.eq(0L, r.bytesUploaded(), "上传失败的 tick 不报告成功字节");
            TextureProgress pUpload = c2.statusOf("gpu_upload_fail");
            c.eq(TextureLoadStatus.FAILED, pUpload.status(), "上传失败 → FAILED");
            c.eq(TextureError.GPU_ERROR, pUpload.error(), "上传失败错误码 GPU_ERROR");
            c.ok(c2.bindingFor("gpu_upload_fail").placeholder(), "上传失败显示占位");
            c.eq(3, g2.allocatedSlotCount(), "上传失败释放已分配的 3 个材质槽");
            c.eq(0L, c2.statistics().usedGpuBytes(), "上传失败 usedGpu 归零");
            c.eq(8192L, g2.physicalBytes(), "物理显存仅剩占位页");
            autoLoad(c2, e2, TextureTestSupport.sourceRawAll("gpu_upload_fail", 2L, 256, 74), 7005L);
            tickOnce(c2, clock);
            c.eq(TextureLoadStatus.READY, c2.statusOf("gpu_upload_fail").status(), "上传失败后重试 READY");
            c.ok(!c2.bindingFor("gpu_upload_fail").placeholder(), "重试后非占位");
            c2.close();
        }

        // 接收队列背压 OVERPRESSURE
        {
            TextureChannelConfig tinyQueue = cfg.withMaxQueuedChunks(2);
            MemoryTextureBackend g2 = new MemoryTextureBackend(8);
            ManualExecutor e2 = new ManualExecutor();
            TextureChannel c2 = new TextureChannel(tinyQueue, g2, e2, clock::get);
            TextureSource s = TextureTestSupport.sourceRawAll("overpressure", 1L, 256, 75);
            TextureStreamEncoder.EncodedStream enc2 = TextureStreamEncoder.encode(s, 7006L);
            c.ok(c2.beginTransfer(enc2.header()), "背压测试开始");
            c.ok(c2.acceptChunk(enc2.chunks().get(0)), "第 1 块入队");
            c.ok(c2.acceptChunk(enc2.chunks().get(1)), "第 2 块入队（达到上限 2）");
            c.ok(!c2.acceptChunk(enc2.chunks().get(2)), "第 3 块触发背压被拒");
            TextureProgress pQueue = c2.statusOf("overpressure");
            c.eq(TextureLoadStatus.FAILED, pQueue.status(), "背压使本次传输 FAILED");
            c.eq(TextureError.OVERPRESSURE, pQueue.error(), "错误码 OVERPRESSURE");
            c.eq(2, e2.pending(), "已入队的 2 块仍在 worker 队列");
            c.eq(2, e2.runAll(), "排空旧任务不抛异常");
            c.eq(TextureLoadStatus.FAILED, c2.statusOf("overpressure").status(), "late 任务不复活失败传输");
            c.ok(c2.bindingFor("overpressure").placeholder(), "背压失败显示占位");
            c.ok(c2.statistics().staleLateChunkTasks() >= 2, "late 任务被计数");
            c.ok(!c2.acceptChunk(enc2.chunks().get(3)), "背压失败后的其余块被拒");
            c.eq(3, g2.allocatedSlotCount(), "背压失败不分配 GPU 槽");
            c.eq(0, g2.allocatedSlotCount() - 3, "无材质槽泄漏");
            c2.close();

            // 重试使用较大队列配置的通道，逐步喂入/排空，完整重载成功
            MemoryTextureBackend g3 = new MemoryTextureBackend(8);
            ManualExecutor e3 = new ManualExecutor();
            TextureChannel c3 = new TextureChannel(cfg.withMaxQueuedChunks(16), g3, e3, clock::get);
            TextureStreamEncoder.EncodedStream retry = TextureStreamEncoder.encode(
                    TextureTestSupport.sourceRawAll("overpressure", 2L, 256, 76), 7007L);
            c.ok(c3.beginTransfer(retry.header()), "背压后新通道重试开始");
            for (TextureChunkPacket chunk : retry.chunks()) {
                c.ok(c3.acceptChunk(chunk), "重试块入队");
                e3.runAll();
            }
            TextureProgress rp = c3.statusOf("overpressure");
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, rp.status(), "重试解码完成");
            c.eq(2L, rp.revision(), "重试 revision=2");
            tickOnce(c3, clock);
            c.eq(TextureLoadStatus.READY, c3.statusOf("overpressure").status(), "背压失败后重新请求 READY");
            c3.close();
        }

        // 超时：只对 RECEIVING 生效；已解码等待 GPU 的材质不会因主线程晚 tick 而超时
        {
            TextureChannelConfig shortTimeout = cfg.withTransferTimeoutNanos(50_000_000L);
            MemoryTextureBackend g2 = new MemoryTextureBackend(8);
            ManualExecutor e2 = new ManualExecutor();
            AtomicLong clk = new AtomicLong(1_000_000_000L);
            TextureChannel c2 = new TextureChannel(shortTimeout, g2, e2, clk::get);
            TextureTransferHeader h = TextureTransferHeader.builder(7009L, "slow_mat", 1L).raw(ALBEDO, 64).build();
            c2.beginTransfer(h);
            c2.tickUploads(clk.get() + 20_000_000L);
            c.eq(TextureLoadStatus.RECEIVING, c2.statusOf("slow_mat").status(), "未超时前仍 RECEIVING");
            c2.tickUploads(clk.get() + 60_000_000L);
            TextureProgress pTimeout = c2.statusOf("slow_mat");
            c.eq(TextureLoadStatus.FAILED, pTimeout.status(), "超时 → FAILED");
            c.eq(TextureError.TIMEOUT, pTimeout.error(), "错误码 TIMEOUT");
            c.eq(1L, c2.statistics().timeouts(), "timeouts 计数 1");
            c.ok(c2.bindingFor("slow_mat").placeholder(), "超时显示占位");

            TextureSource s = TextureTestSupport.sourceRawAll("wait_mat", 1L, 64, 78);
            TextureStreamEncoder.EncodedStream encWait = TextureStreamEncoder.encode(s, 7010L);
            c2.beginTransfer(encWait.header());
            long t0 = clk.addAndGet(60_000_000L);
            for (TextureChunkPacket chunk : encWait.chunks()) c2.acceptChunk(chunk);
            e2.runAll();
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, c2.statusOf("wait_mat").status(), "wait_mat 解码完成");
            c2.tickUploads(t0 + 5_000_000_000L); // 远超 50ms 超时之后才 tick
            c.eq(TextureLoadStatus.READY, c2.statusOf("wait_mat").status(), "已解码材质不受接收超时影响");
            c2.close();
        }
        return report(c, "失败降级/损坏分块/背压/超时/GPU 失败重试", start);
    }

    // ------------------------------------------------------------------ I: 取代、取消、登出清理
    private static int cancelAndLogout() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config();
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);

        // 取代（接收阶段）
        TextureSource src1 = TextureTestSupport.sourceRawAll("swap_mat", 1L, 256, 81);
        TextureSource src2 = TextureTestSupport.sourceRawAll("swap_mat", 2L, 256, 82);
        TextureStreamEncoder.EncodedStream e1 = TextureStreamEncoder.encode(src1, 8001L);
        TextureStreamEncoder.EncodedStream e2 = TextureStreamEncoder.encode(src2, 8002L);
        c.ok(ch.beginTransfer(e1.header()), "旧传输开始");
        for (int i = 0; i < 5; i++) c.ok(ch.acceptChunk(e1.chunks().get(i)), "旧传输块入队 " + i);
        c.eq(5, ex.pending(), "5 个旧任务未执行");
        c.ok(ch.beginTransfer(e2.header()), "同材质新传输开始");
        TextureProgress oldP = ch.statusOfTransfer(8001L);
        c.ok(oldP != null && oldP.status() == TextureLoadStatus.CANCELLED, "旧传输被取消 CANCELLED");
        c.ok(ch.statusOf("swap_mat") != null && ch.statusOf("swap_mat").transferId() == 8002L, "材质状态指向新传输");
        c.eq(5, ex.runAll(), "旧入队任务晚到执行");
        TextureProgress fresh = ch.statusOf("swap_mat");
        c.eq(TextureLoadStatus.RECEIVING, fresh.status(), "late 任务不影响新传输状态");
        c.eq(0L, fresh.bytesReceived(), "late 任务不写入新传输进度");
        c.ok(ch.statistics().staleLateChunkTasks() >= 5, "late 任务计数");
        c.ok(!ch.acceptChunk(e1.chunks().get(6)), "已取消 transfer 的后续块被拒");
        TextureTestSupport.feedChunks(ch, e2);
        ex.runAll();
        tickOnce(ch, clock);
        c.eq(TextureLoadStatus.READY, ch.statusOf("swap_mat").status(), "新传输 READY");
        c.ok(Arrays.equals(src2.payload(ALBEDO), gpu.pixelsOf(ch.bindingFor("swap_mat").slot(ALBEDO))), "新传输像素正确（非旧数据）");
        ch.releaseMaterial("swap_mat");
        c.ok(ch.bindingFor("swap_mat").placeholder(), "主动释放后占位");
        c.eq(3, gpu.allocatedSlotCount(), "主动释放后只剩占位槽");
        c.eq(0L, ch.statistics().usedGpuBytes(), "主动释放后逻辑显存 0");
        ch.close();

        // 取代（上传阶段）：已分配槽必须回滚，旧数据不提交
        {
            TextureChannelConfig tinyBudget = cfg.withSliceBytes(64 * 1024).withUploadBytesPerTick(64 * 1024).withMaxSlicesPerTick(1);
            MemoryTextureBackend g = new MemoryTextureBackend(8);
            ManualExecutor e = new ManualExecutor();
            TextureChannel c3 = new TextureChannel(tinyBudget, g, e, clock::get);
            TextureSource u1 = TextureTestSupport.sourceRawAll("upload_swap", 1L, 256, 83);
            TextureSource u2 = TextureTestSupport.sourceRawAll("upload_swap", 2L, 256, 84);
            autoLoad(c3, e, u1, 8004L);
            UploadTickResult r1 = tickOnce(c3, clock);
            c.eq(64L * 1024, r1.bytesUploaded(), "取消测试：第一 tick 上传 64KiB");
            c.eq(TextureLoadStatus.UPLOADING, c3.statusOf("upload_swap").status(), "处于 UPLOADING");
            c.eq(768L * KIB, c3.statistics().usedGpuBytes(), "上传中已计入显存");
            c.eq(6, g.allocatedSlotCount(), "上传中 3 材质槽已分配");
            c.ok(c3.bindingFor("upload_swap").placeholder(), "未提交仍占位");
            TextureStreamEncoder.EncodedStream enc2 = TextureStreamEncoder.encode(u2, 8005L);
            c.ok(c3.beginTransfer(enc2.header()), "上传中途收到新 revision");
            TextureProgress cancelled = c3.statusOfTransfer(8004L);
            c.eq(TextureLoadStatus.CANCELLED, cancelled.status(), "旧上传被取消");
            c.eq(0L, c3.statistics().usedGpuBytes(), "取消释放已分配槽：usedGpu=0");
            c.eq(3, g.allocatedSlotCount(), "取消后只剩占位槽");
            c.ok(c3.bindingFor("upload_swap").placeholder(), "取消后仍占位");
            TextureTestSupport.feedChunks(c3, enc2);
            e.runAll();
            int ticks = 0;
            while (c3.statusOf("upload_swap").status().inFlight() && ticks < 30) {
                tickOnce(c3, clock);
                ticks++;
            }
            c.eq(12, ticks, "tiny 预算下新版本需 12 ticks");
            c.eq(TextureLoadStatus.READY, c3.statusOf("upload_swap").status(), "新版本 READY");
            c.ok(Arrays.equals(u2.payload(ALBEDO), g.pixelsOf(c3.bindingFor("upload_swap").slot(ALBEDO))), "新版本像素正确");
            c.eq(768L * KIB, c3.statistics().usedGpuBytes(), "最终显存 768KiB");
            c3.close();
        }

        // 登出清理
        gpu = new MemoryTextureBackend(8);
        ex = new ManualExecutor();
        TextureChannel logoutCh = new TextureChannel(cfg, gpu, ex, clock::get);
        TextureSource la = TextureTestSupport.sourceRawAll("logout_a", 1L, 256, 85);
        TextureSource lb = TextureTestSupport.sourceRawAll("logout_b", 1L, 256, 86);
        autoLoad(logoutCh, ex, la, 8101L);
        tickOnce(logoutCh, clock);
        autoLoad(logoutCh, ex, lb, 8102L);
        tickOnce(logoutCh, clock);
        c.eq(TextureLoadStatus.READY, logoutCh.statusOf("logout_a").status(), "登出前 A READY");
        c.eq(TextureLoadStatus.READY, logoutCh.statusOf("logout_b").status(), "登出前 B READY");
        c.eq(1536L * KIB, logoutCh.statistics().usedGpuBytes(), "登出前显存 1.5MiB");
        c.eq(9, gpu.allocatedSlotCount(), "登出前 3 占位+6 材质槽");
        c.eq(8192L + 2L * 1024 * 1024, gpu.physicalBytes(), "登出前物理占用");

        TextureSource lc = TextureTestSupport.sourceRawAll("logout_c", 1L, 256, 87);
        TextureStreamEncoder.EncodedStream encC = TextureStreamEncoder.encode(lc, 8103L);
        logoutCh.beginTransfer(encC.header());
        for (int i = 0; i < 3; i++) logoutCh.acceptChunk(encC.chunks().get(i));
        c.eq(3, ex.pending(), "登出时 3 个旧任务仍排在手动队列");

        logoutCh.onLogout();
        c.eq(0, logoutCh.statistics().residentMaterials(), "登出后驻留材质 0");
        c.eq(0L, logoutCh.statistics().usedGpuBytes(), "登出后逻辑显存 0");
        c.eq(0, logoutCh.statistics().inFlightTransfers(), "登出后进行中传输 0");
        c.ok(logoutCh.bindingFor("logout_a").placeholder() && logoutCh.bindingFor("logout_b").placeholder(), "登出后全部回占位");
        c.eq(null, logoutCh.statusOf("logout_a"), "登出后状态表清空");
        c.eq(null, logoutCh.statusOf("logout_c"), "登出后进行中状态清空");
        TextureProgress cancelledC = logoutCh.statusOfTransfer(8103L);
        c.ok(cancelledC != null && cancelledC.status() == TextureLoadStatus.CANCELLED && cancelledC.error() == TextureError.CANCELLED, "登出取消记录可按 transferId 查");
        c.eq(3, gpu.allocatedSlotCount(), "登出释放 6 个材质槽，仅保留 3 个占位槽");
        c.eq(8192L, gpu.physicalBytes(), "登出后物理显存仅占位页 8KiB");
        c.eq(6L, gpu.slotsReleased(), "slotsReleased=6");
        c.eq(1L, logoutCh.statistics().logouts(), "logouts 计数 1");
        c.ok(!logoutCh.acceptChunk(encC.chunks().get(3)), "登出后旧 transfer 的块被拒");
        c.eq(3, ex.runAll(), "登出后晚到任务执行完不抛异常");
        c.eq(0L, logoutCh.statistics().usedGpuBytes(), "late 任务不回写显存");
        c.eq(3, gpu.allocatedSlotCount(), "late 任务不泄漏槽");
        c.eq(TextureLoadStatus.FAILED, logoutCh.statusOf("logout_c") == null ? TextureLoadStatus.FAILED : TextureLoadStatus.READY, "登出 late 任务不产生新的失败/就绪状态");

        autoLoad(logoutCh, ex, la, 8104L);
        tickOnce(logoutCh, clock);
        c.eq(TextureLoadStatus.READY, logoutCh.statusOf("logout_a").status(), "登出后重新加载 READY");
        c.eq(768L * KIB, logoutCh.statistics().usedGpuBytes(), "重新加载后显存 768KiB");
        c.eq(6, gpu.allocatedSlotCount(), "重新加载后 6 槽");
        c.eq(1L, logoutCh.statistics().logouts(), "logouts 仍为 1");

        logoutCh.close();
        c.eq(0, gpu.allocatedSlotCount(), "close 释放占位槽");
        c.eq(0L, gpu.physicalBytes(), "close 后物理显存 0");
        c.eq(0L, logoutCh.statistics().usedGpuBytes(), "close 后逻辑显存 0");
        return report(c, "取代/取消/登出清理/重登", start);
    }

    // ------------------------------------------------------------------ J: 真实线程池并发
    private static int realThreads() throws Exception {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config().withMaxQueuedChunks(512);
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        TextureChannel ch = new TextureChannel(cfg, gpu); // 拥有 2 个后台线程
        int count = 4;
        int size = 256;
        TextureSource[] sources = new TextureSource[count];
        TextureStreamEncoder.EncodedStream[] streams = new TextureStreamEncoder.EncodedStream[count];
        for (int i = 0; i < count; i++) {
            sources[i] = TextureTestSupport.sourceRawAll("thread_mat_" + i, 1L, size, 100 + i);
            streams[i] = TextureStreamEncoder.encode(sources[i], 9001L + i);
            c.eq(12, streams[i].chunks().size(), "线程材质 " + i + " 块数");
        }
        ExecutorService senders = Executors.newFixedThreadPool(count);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final int idx = i;
            futures.add(senders.submit(() -> {
                gate.await();
                if (!ch.beginTransfer(streams[idx].header())) return -1;
                int accepted = 0;
                for (TextureChunkPacket p : TextureTestSupport.shuffled(streams[idx].chunks(), 31 + idx)) {
                    if (!ch.acceptChunk(p)) return -2;
                    accepted++;
                    if ((accepted & 3) == 0) Thread.yield();
                }
                return accepted;
            }));
        }
        long acceptStart = System.nanoTime();
        gate.countDown();
        for (int i = 0; i < count; i++) {
            c.eq(12L, futures.get(i).get(15, TimeUnit.SECONDS).longValue(), "发送线程 " + i + " 的 12 块全部被接受");
        }
        long acceptMs = (System.nanoTime() - acceptStart) / 1_000_000L;
        senders.shutdownNow();
        c.ok(acceptMs < 5000, "48 个分块网络入队调用在 5 秒内完成（实测 " + acceptMs + " ms）");

        int ticks = 0;
        while (ticks < 400) {
            boolean allDone = true;
            for (int i = 0; i < count; i++) {
                TextureProgress p = ch.statusOf("thread_mat_" + i);
                if (p == null || p.status().inFlight()) {
                    allDone = false;
                    break;
                }
            }
            if (allDone) break;
            Thread.sleep(2);
            ch.tickUploads();
            ticks++;
            for (TextureProgress p : ch.allStatuses()) {
                if (p.bytesUploaded() > p.bytesToUpload()) throw new AssertionError("进度超过总量");
            }
        }
        for (int i = 0; i < count; i++) {
            TextureProgress p = ch.statusOf("thread_mat_" + i);
            c.eq(TextureLoadStatus.READY, p.status(), "并发材质 " + i + " READY");
            TextureBinding b = ch.bindingFor("thread_mat_" + i);
            c.ok(!b.placeholder(), "并发材质 " + i + " 非占位");
            c.ok(Arrays.equals(sources[i].payload(ALBEDO), gpu.pixelsOf(b.slot(ALBEDO))), "并发材质 " + i + " albedo 像素正确");
            c.ok(Arrays.equals(sources[i].payload(NORMAL), gpu.pixelsOf(b.slot(NORMAL))), "并发材质 " + i + " normal 像素正确");
            c.ok(Arrays.equals(sources[i].payload(PBR), gpu.pixelsOf(b.slot(PBR))), "并发材质 " + i + " pbr 像素正确");
        }
        TextureChannelStats st = ch.statistics();
        c.eq(4L * 768L * KIB, st.usedGpuBytes(), "并发加载后显存=4×768KiB");
        c.ok(st.usedGpuBytes() <= cfg.gpuBudgetBytes(), "显存不超过预算");
        c.eq(4L * 768L * KIB, st.uploadBytes(), "累计上传字节=4×768KiB");
        c.eq(48L, st.chunksStaged(), "解码暂存块计数=48");
        c.eq(0L, st.failures(), "并发加载无失败");
        c.ok(ticks >= 3, "4×768KiB 在 1MiB/tick 预算下至少 3 tick（实测 " + ticks + "）");
        c.ok(st.peakUsedGpuBytes() <= cfg.gpuBudgetBytes(), "峰值显存不超预算");
        c.eq(0L, st.duplicateChunks(), "无重复块");
        ch.close();
        c.eq(0, gpu.allocatedSlotCount(), "并发测试 close 后无泄漏槽");
        c.eq(0L, gpu.physicalBytes(), "并发测试 close 后物理显存 0");
        c.eq(0L, gpu.doubleReleases(), "无重复释放");
        return report(c, "真实线程池并发乱序加载(4 材质)", start);
    }

    // ------------------------------------------------------------------ K: 全尺寸支持
    private static int allSizes() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureChannelConfig cfg = TextureTestSupport.config();
        MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        ManualExecutor ex = new ManualExecutor();
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        TextureChannel ch = new TextureChannel(cfg, gpu, ex, clock::get);
        long transferId = 10_000L;
        long expectedUsed = 0;
        int[] sizes = {64, 256, 512, 1024};
        int[] expectedChunks = {3, 12, 48, 192};
        int[] expectedTicks = {1, 1, 3, 12};
        for (int k = 0; k < sizes.length; k++) {
            int size = sizes[k];
            String id = "size_" + size;
            TextureSource src = TextureTestSupport.sourceRawAll(id, 1L, size, 200 + k);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, transferId++);
            c.eq(expectedChunks[k], enc.chunks().size(), size + " 三图块数");
            c.eq(expectedChunks[k], TextureTestSupport.feed(ch, enc), size + " 块全部接受");
            ex.runAll();
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, ch.statusOf(id).status(), size + " 解码完成");
            c.ok(ch.bindingFor(id).placeholder(), size + " 上传前占位");
            int ticks = 0;
            while (ch.statusOf(id).status().inFlight() && ticks < 40) {
                UploadTickResult r = tickOnce(ch, clock);
                c.ok(r.bytesUploaded() <= cfg.uploadBytesPerTick(), size + " 单 tick 不超预算");
                ticks++;
            }
            c.eq(expectedTicks[k], ticks, size + " 预期 tick 数（1MiB/tick）");
            c.eq(TextureLoadStatus.READY, ch.statusOf(id).status(), size + " READY");
            TextureBinding b = ch.bindingFor(id);
            c.ok(!b.placeholder(), size + " 非占位");
            c.ok(b.slot(ALBEDO).width() == size && b.slot(NORMAL).width() == size && b.slot(PBR).width() == size, size + " 三通道尺寸");
            c.ok(Arrays.equals(src.payload(ALBEDO), gpu.pixelsOf(b.slot(ALBEDO))), size + " albedo 像素一致");
            c.ok(Arrays.equals(src.payload(NORMAL), gpu.pixelsOf(b.slot(NORMAL))), size + " normal 像素一致");
            c.ok(Arrays.equals(src.payload(PBR), gpu.pixelsOf(b.slot(PBR))), size + " pbr 像素一致");
            expectedUsed += 3L * size * size * 4;
            c.eq(expectedUsed, ch.statistics().usedGpuBytes(), size + " 后累计逻辑显存");
        }

        // 混合尺寸：albedo 1024 / normal 512 / pbr 64
        TextureSource mixed = TextureTestSupport.sourceRawMixed("mixed_sizes", 2L, 1024, 512, 64, 9);
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(mixed, transferId++);
        c.eq(64 + 16 + 1, enc.chunks().size(), "混合尺寸块数 81");
        c.eq(81, TextureTestSupport.feed(ch, enc), "混合尺寸全部块接受");
        ex.runAll();
        int ticks = 0;
        while (ch.statusOf("mixed_sizes").status().inFlight() && ticks < 40) {
            UploadTickResult r = tickOnce(ch, clock);
            c.ok(r.bytesUploaded() <= cfg.uploadBytesPerTick(), "混合尺寸单 tick 不超预算");
            ticks++;
        }
        long mixedBytes = 1024L * 1024 * 4 + 512L * 512 * 4 + 64L * 64 * 4;
        c.eq(6, ticks, "混合尺寸 5.016MiB 需 6 ticks（1MiB/tick）");
        c.eq(TextureLoadStatus.READY, ch.statusOf("mixed_sizes").status(), "混合尺寸 READY");
        TextureBinding bm = ch.bindingFor("mixed_sizes");
        c.ok(bm.slot(ALBEDO).width() == 1024 && bm.slot(NORMAL).width() == 512 && bm.slot(PBR).width() == 64, "三图分辨率各自独立 1024/512/64");
        c.ok(Arrays.equals(mixed.payload(ALBEDO), gpu.pixelsOf(bm.slot(ALBEDO))), "混合尺寸 albedo 一致");
        c.ok(Arrays.equals(mixed.payload(NORMAL), gpu.pixelsOf(bm.slot(NORMAL))), "混合尺寸 normal 一致");
        c.ok(Arrays.equals(mixed.payload(PBR), gpu.pixelsOf(bm.slot(PBR))), "混合尺寸 pbr 一致");
        expectedUsed += mixedBytes;
        c.eq(expectedUsed, ch.statistics().usedGpuBytes(), "全尺寸累计逻辑显存");
        c.ok(expectedUsed <= cfg.gpuBudgetBytes(), "累计显存在 64MiB 预算内");
        c.ok(gpu.physicalBytes() >= expectedUsed, "物理页占用按页粒度不小于逻辑占用（碎片如实统计）");
        c.eq(5, gpu.pageCount(), "16/64/256/512/1024 五个尺寸桶各一页");
        c.eq(0L, gpu.doubleReleases(), "无重复释放");
        ch.close();
        c.eq(0L, gpu.physicalBytes(), "全尺寸测试 close 后物理显存 0");
        return report(c, "64/256/512/1024 全尺寸与混合分辨率端到端", start);
    }
}
