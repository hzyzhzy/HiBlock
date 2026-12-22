package com.hzy.aidstudio.client.texture;

import com.hzy.aidstudio.client.texture.TextureTestSupport.Checks;

import java.util.Arrays;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static com.hzy.aidstudio.client.texture.TextureChannelType.ALBEDO;
import static com.hzy.aidstudio.client.texture.TextureChannelType.NORMAL;
import static com.hzy.aidstudio.client.texture.TextureChannelType.PBR;

/**
 * t15：v0.2 网络入口桥 {@link TextureNetworkBridge} 的纯 Java 测试（无 Minecraft/GL 依赖，注入内存后端通道）。
 * 覆盖协议长度/截断/重复头/重复块/未知 transfer/随机垃圾容忍、访问器抛异常与关闭通道容忍、
 * reset/onLogout 会话清理、forget/retainOnly 清除旧 key、内存统计与 t6 HdTexturePainter 绑定契约。
 */
public final class TextureNetworkBridgeCheck {
    private TextureNetworkBridgeCheck() {
    }

    public static void main(String[] args) {
        System.out.println("== aidstudio texture network bridge check ==");
        long start = System.nanoTime();
        int total = 0;
        total += notCreatedAndProductionAccessor();
        total += normalFlowAndBindingContract();
        total += duplicateHeaderAndChunk();
        total += malformedInputs();
        total += channelExceptions();
        total += resetAndLogout();
        total += forgetAndRetainOnly();
        total += memoryStatsAndCounters();
        TextureNetworkBridge.installAccessForTesting(null);
        total += productionNoChannelAfterRestore();
        System.out.println("ALL PASS  断言=" + total + "  总耗时=" + (System.nanoTime() - start) / 1_000_000L + " ms");
    }

    private static final class Fixture implements AutoCloseable {
        final MemoryTextureBackend gpu = new MemoryTextureBackend(8);
        final ManualExecutor ex = new ManualExecutor();
        final AtomicLong clock = new AtomicLong(1_000_000_000L);
        final TextureChannelConfig cfg = TextureTestSupport.config();
        final TextureChannel ch;

        Fixture() {
            ch = new TextureChannel(cfg, gpu, ex, clock::get);
            TextureNetworkBridge.installAccessForTesting(new TextureNetworkBridge.ChannelAccess() {
                @Override
                public TextureChannel channel() {
                    return ch;
                }

                @Override
                public TextureChannel existingChannel() {
                    return ch;
                }
            });
        }

        UploadTickResult tick() {
            return ch.tickUploads(clock.addAndGet(16_000_000L));
        }

        @Override
        public void close() {
            TextureNetworkBridge.installAccessForTesting(null);
            ch.close();
        }
    }

    private static int report(Checks c, String name, long start) {
        System.out.println("[PASS] " + name + "  断言=" + c.count + "  耗时=" + (System.nanoTime() - start) / 1_000_000L + " ms");
        return c.count;
    }

    private static byte[] headerBody(TextureSource src, long transferId) {
        return TextureStreamCodec.encodeHeader(src.header(transferId));
    }

    private static byte[] chunkBody(TextureStreamEncoder.EncodedStream enc, int index) {
        return TextureStreamCodec.encodeChunk(enc.chunks().get(index));
    }

    private static TextureStreamEncoder.EncodedStream loadReady(Fixture f, TextureSource src, long transferId) {
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, transferId);
        if (!TextureNetworkBridge.header(TextureStreamCodec.encodeHeader(enc.header()))) {
            throw new AssertionError("loadReady: header rejected for " + src.materialId());
        }
        for (TextureChunkPacket p : enc.chunks()) {
            if (!TextureNetworkBridge.chunk(TextureStreamCodec.encodeChunk(p))) {
                throw new AssertionError("loadReady: chunk rejected for " + src.materialId());
            }
        }
        f.ex.runAll();
        f.tick();
        TextureProgress p = f.ch.statusOf(src.materialId());
        if (p == null || p.status() != TextureLoadStatus.READY) {
            throw new AssertionError("loadReady: not READY for " + src.materialId() + ": " + p);
        }
        return enc;
    }

    // ------------------------------------------------------------------ 1. 未创建通道 / 生产访问器
    private static int notCreatedAndProductionAccessor() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureNetworkBridge.installAccessForTesting(null);
        c.ok(TextureChannelRuntime.existingChannel() == null, "初始通道未创建（未触碰 GL）");
        TextureMemoryStats ms = TextureNetworkBridge.memoryStats();
        c.eq(TextureMemoryStats.notCreated(), ms, "未创建通道 memoryStats=notCreated");
        c.ok(!ms.channelCreated() && ms.gpuBudgetBytes() == 0L && ms.usedGpuBytes() == 0L && ms.physicalBytes() == 0L
                && ms.residentMaterials() == 0 && ms.maxQueuedWorkerChunks() == 0, "notCreated 各字段为 0");
        c.eq(0.0, ms.budgetUsage(), "notCreated budgetUsage=0");
        c.ok(!ms.hasResident(), "notCreated hasResident=false");
        c.eq(TextureChannelStats.empty(), TextureNetworkBridge.channelStats(), "未创建通道 channelStats=empty");
        c.ok(TextureChannelStats.empty().residentMaterials() == 0 && TextureChannelStats.empty().physicalBytes() == 0L
                && TextureChannelStats.empty().uploadBytes() == 0L, "empty 统计全零");
        TextureBridgeStats b0 = TextureNetworkBridge.stats();
        TextureNetworkBridge.reset();
        TextureNetworkBridge.onLogout();
        c.ok(TextureChannelRuntime.existingChannel() == null, "reset/onLogout 不创建通道（无 GL 分配）");
        c.eq(0, TextureNetworkBridge.retainOnly(Set.of("k")), "未创建通道 retainOnly=0");
        c.ok(!TextureNetworkBridge.forget("k"), "未创建通道 forget=false");
        c.ok(!TextureNetworkBridge.forget(null), "forget(null)=false");
        TextureBridgeStats b1 = TextureNetworkBridge.stats();
        c.eq(b0.resets() + 1, b1.resets(), "resets 增量 1");
        c.eq(b0.logouts() + 1, b1.logouts(), "logouts 增量 1");
        c.eq(b0.forgottenKeys(), b1.forgottenKeys(), "未命中 forget 不增 forgottenKeys");
        c.eq(b0.channelExceptions(), b1.channelExceptions(), "空通道操作不产生 channelExceptions");
        c.ok(TextureChannelRuntime.existingChannel() == null, "仍然未创建通道");
        return report(c, "未创建通道：memoryStats/channelStats/reset/onLogout 安全空操作", start);
    }

    // ------------------------------------------------------------------ 2. 正常流 + HdTexturePainter 绑定契约
    private static int normalFlowAndBindingContract() {
        Checks c = new Checks();
        long start = System.nanoTime();
        Fixture f = new Fixture();
        try {
            String key = "blocks/clay#0"; // 含 '/' 与 '#'：对齐 t6 UI HD_KEY
            TextureSource src = TextureTestSupport.sourceRawAll(key, 7L, 64, 21);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 100L);
            c.eq(7, src.channelMask(), "key 含 / 的 TextureSource 构造成功（协议放宽与 UI 对齐）");
            TextureBridgeStats bs0 = TextureNetworkBridge.stats();
            TextureMemoryStats ms0 = TextureNetworkBridge.memoryStats();
            c.ok(ms0.channelCreated() && ms0.usedGpuBytes() == 0L && ms0.residentMaterials() == 0, "注入通道：memoryStats 已创建且零占用");
            c.eq(f.cfg.gpuBudgetBytes(), ms0.gpuBudgetBytes(), "gpuBudgetBytes=配置 64MiB");
            c.eq(8192L, ms0.physicalBytes(), "初始物理=占位页 8KiB");
            c.eq(1024, ms0.maxQueuedWorkerChunks(), "worker 队列上限 1024");
            c.eq(0, ms0.queuedWorkerChunks(), "初始 queuedWorkerChunks=0");
            c.eq(0, ms0.queuedUploads(), "初始 queuedUploads=0");
            c.eq(0.0, ms0.budgetUsage(), "budgetUsage=0");
            c.ok(!ms0.hasResident(), "初始无驻留");

            // HdTexturePainter 在无流时看到的占位绑定
            TextureBinding ph = f.ch.bindingFor(key);
            c.ok(ph != null && ph.placeholder(), "未加载 key 返回非 null 占位绑定");
            c.ok(ph.materialId() == null && ph.revision() == -1L && ph.generation() == 0L && ph.channelMask() == 0, "占位 binding 元数据 materialId=null/revision=-1/generation=0/mask=0");
            for (TextureChannelType type : TextureChannelType.values()) {
                GpuSlot s = ph.slot(type);
                c.ok(s != null && s.texture() > 0 && s.layer() >= 0 && s.width() == 16 && s.height() == 16,
                        "占位槽 " + type + " 满足 HdTexturePainter texture()>0 / layer>=0 / 16x16");
                c.ok(!ph.isNative(type), "占位 binding " + type + " isNative=false");
            }
            c.ok(f.ch.bindingFor(null) == ph, "null key 共享占位绑定");
            c.ok(f.ch.bindingFor("unknown/key") == ph, "未知 key 共享占位绑定");
            c.ok(f.ch.bindingFor("").placeholder(), "空字符串 key 也是占位");

            // 正常头（重复头被拒且不取消）、乱序 + 重复块
            c.ok(TextureNetworkBridge.header(headerBody(src, 100L)), "合法头（64 三图，key=blocks/clay#0）被接受");
            c.ok(!TextureNetworkBridge.header(headerBody(src, 100L)), "进行中重复头返回 false（不重启/不取消）");
            TextureProgress p = f.ch.statusOf(key);
            c.ok(p != null && p.status() == TextureLoadStatus.RECEIVING && p.transferId() == 100L && p.revision() == 7L, "RECEIVING transferId=100 revision=7");
            c.eq(3, p.chunksTotal(), "64 三图共 3 块");
            c.ok(p.placeholder(), "接收中 progress.placeholder=true");
            c.ok(f.ch.bindingFor(key).placeholder(), "接收中 binding 仍占位");

            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 2)), "chunk 2 入队");
            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 0)), "chunk 0 入队");
            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 0)), "chunk 0 重复再次入队（幂等）");
            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 1)), "chunk 1 入队");
            TextureMemoryStats msQueued = TextureNetworkBridge.memoryStats();
            c.eq(1, msQueued.inFlightTransfers(), "inFlightTransfers=1");
            c.eq(4, msQueued.queuedWorkerChunks(), "queuedWorkerChunks=4（4 个入队任务占信号量）");
            c.eq(0, msQueued.queuedUploads(), "尚无等待上传项");
            c.eq(4, f.ex.pending(), "4 个 worker 任务在手动队列");
            c.eq(TextureLoadStatus.RECEIVING, f.ch.statusOf(key).status(), "worker 未执行：仍 RECEIVING");
            c.eq(0L, f.ch.statusOf(key).bytesReceived(), "桥只入队：未执行 worker 前 bytesReceived=0");
            c.eq(4, f.ex.runAll(), "drain 4 个 worker 任务");
            TextureProgress waiting = f.ch.statusOf(key);
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, waiting.status(), "worker 完成后 WAITING_FOR_GPU");
            c.eq(49152L, waiting.bytesReceived(), "64 三图 RAW 载荷 49152 字节");
            c.eq(3, waiting.chunksReceived(), "有效块计数=3（重复块不重复计）");
            c.eq(0L, waiting.bytesUploaded(), "未 tick 不上传");
            c.eq(1L, f.ch.statistics().duplicateChunks(), "duplicateChunks=1");
            TextureMemoryStats msWait = TextureNetworkBridge.memoryStats();
            c.eq(0, msWait.queuedWorkerChunks(), "worker 排空后 queuedWorkerChunks=0");
            c.eq(1, msWait.queuedUploads(), "queuedUploads=1（WAITING 上传队列项）");
            c.eq(1, msWait.inFlightTransfers(), "WAITING 时 inFlightTransfers=1");
            c.eq(0L, msWait.usedGpuBytes(), "尚未分配 GPU 槽：usedGpu=0");

            UploadTickResult r = f.tick();
            c.eq(1, r.completedMaterials(), "一 tick 完成（48KiB < 1MiB 预算）");
            TextureProgress ready = f.ch.statusOf(key);
            c.ok(ready.status() == TextureLoadStatus.READY && !ready.placeholder(), "READY 且 placeholder=false");
            TextureBinding b = f.ch.bindingFor(key);
            c.ok(b != null && !b.placeholder(), "READY binding 非占位");
            c.eq(key, b.materialId(), "binding.materialId=去 hd: 前缀后的原 key");
            c.eq(7L, b.revision(), "binding.revision=头 revision=7");
            c.eq(7, b.channelMask(), "channelMask=7");
            long gen1 = b.generation();
            c.ok(gen1 > 0L, "generation>0");
            for (TextureChannelType type : new TextureChannelType[]{ALBEDO, NORMAL, PBR}) {
                GpuSlot s = b.slot(type);
                c.ok(b.isNative(type), "READY " + type + " isNative=true");
                c.ok(s != null && s.texture() > 0 && s.layer() >= 0 && s.width() == 64 && s.height() == 64,
                        "READY 槽 " + type + " 满足 HdTexturePainter 三槽检查（64x64, texture>0, layer>=0）");
            }
            c.ok(Arrays.equals(src.payload(ALBEDO), f.gpu.pixelsOf(b.slot(ALBEDO))), "albedo 像素与源逐字节一致");
            c.ok(Arrays.equals(src.payload(NORMAL), f.gpu.pixelsOf(b.slot(NORMAL))), "normal 像素与源逐字节一致");
            c.ok(Arrays.equals(src.payload(PBR), f.gpu.pixelsOf(b.slot(PBR))), "pbr 像素与源逐字节一致");
            c.ok(f.ch.bindingFor(key) == b, "同一 key 反复 bindingFor 返回同一不可变绑定对象");
            c.eq(gen1, f.ch.bindingFor(key).generation(), "无新提交 generation 不变");

            TextureBridgeStats bs1 = TextureNetworkBridge.stats();
            c.eq(bs0.headerCalls() + 2, bs1.headerCalls(), "headerCalls +2（1 合法 + 1 重复）");
            c.eq(bs0.headerAccepted() + 1, bs1.headerAccepted(), "headerAccepted +1");
            c.eq(bs1.headerCalls() - bs1.headerAccepted(), bs1.headerRejected(), "headerRejected=calls-accepted");
            c.eq(bs0.chunkCalls() + 4, bs1.chunkCalls(), "chunkCalls +4");
            c.eq(bs0.chunkAccepted() + 4, bs1.chunkAccepted(), "chunkAccepted +4（重复块也入队接受）");
            c.eq(bs0.protocolErrors(), bs1.protocolErrors(), "合法/重复包无 protocolErrors");
            c.eq(bs0.channelExceptions(), bs1.channelExceptions(), "合法包无 channelExceptions");

            TextureMemoryStats msReady = TextureNetworkBridge.memoryStats();
            c.ok(msReady.channelCreated(), "channelCreated=true");
            c.eq(49152L, msReady.usedGpuBytes(), "usedGpu=48KiB");
            c.eq(49152L, msReady.peakUsedGpuBytes(), "peakUsedGpu=48KiB");
            c.eq(8192L + 64L * 64 * 4 * 8, msReady.physicalBytes(), "物理=占位页 8KiB + 64 桶页（8 层）");
            c.eq(1, msReady.residentMaterials(), "residentMaterials=1");
            c.eq(0, msReady.inFlightTransfers(), "提交后 inFlightTransfers=0");
            c.eq(0, msReady.queuedUploads(), "queuedUploads=0");
            c.eq(0, msReady.queuedWorkerChunks(), "queuedWorkerChunks=0");
            c.ok(Math.abs(msReady.budgetUsage() - 49152.0 / f.cfg.gpuBudgetBytes()) < 1e-12, "budgetUsage=48KiB/64MiB");
            c.ok(msReady.hasResident(), "hasResident=true");
            c.eq(f.ch.statistics(), TextureNetworkBridge.channelStats(), "channelStats() 与 channel.statistics() 一致");

            // mask=1（仅 albedo）：未声明通道的槽指向 16x16 占位层，满足 HdTexturePainter 三槽可绑定
            TextureSource albedoOnly = TextureTestSupport.sourceRawMixed("albedo/only", 3L, 64, 0, 0, 5);
            TextureStreamEncoder.EncodedStream encOnly = TextureStreamEncoder.encode(albedoOnly, 200L);
            c.ok(TextureNetworkBridge.header(headerBody(albedoOnly, 200L)), "albedo-only 头接受");
            for (int i = 0; i < encOnly.chunks().size(); i++) {
                c.ok(TextureNetworkBridge.chunk(chunkBody(encOnly, i)), "albedo-only 块接受 " + i);
            }
            f.ex.runAll();
            f.tick();
            TextureBinding bOnly = f.ch.bindingFor("albedo/only");
            c.ok(!bOnly.placeholder() && bOnly.revision() == 3L && bOnly.channelMask() == 1, "albedo-only READY mask=1 revision=3");
            c.ok(bOnly.isNative(ALBEDO) && !bOnly.isNative(NORMAL) && !bOnly.isNative(PBR), "仅 ALBEDO native，NORMAL/PBR 非 native");
            c.ok(bOnly.slot(ALBEDO).width() == 64, "ALBEDO 槽 64x64");
            c.ok(bOnly.slot(NORMAL).width() == 16 && bOnly.slot(PBR).width() == 16, "未声明 NORMAL/PBR 槽为 16x16 占位层");
            c.ok(bOnly.slot(NORMAL).texture() > 0 && bOnly.slot(NORMAL).layer() >= 0 && bOnly.slot(NORMAL).layer() < 8,
                    "NORMAL 占位槽 texture>0 且 layer 在页内（HdTexturePainter 可绑定）");
            c.ok(bOnly.slot(PBR).texture() > 0 && bOnly.slot(PBR).layer() >= 0 && bOnly.slot(PBR).layer() < 8, "PBR 占位槽同样可绑定");
            c.ok(f.ch.placeholderBinding().slot(NORMAL).handle() == bOnly.slot(NORMAL).handle(), "未声明通道槽句柄与通道占位层一致");
            c.ok(Arrays.equals(albedoOnly.payload(ALBEDO), f.gpu.pixelsOf(bOnly.slot(ALBEDO))), "albedo-only 像素一致");

            // revision 自动替换：提交前仍返回旧绑定，提交后返回新 revision/generation
            TextureSource revNext = TextureTestSupport.sourceRawMixed("albedo/only", 4L, 64, 0, 0, 6);
            TextureStreamEncoder.EncodedStream encNext = TextureStreamEncoder.encode(revNext, 201L);
            c.ok(TextureNetworkBridge.header(headerBody(revNext, 201L)), "同 key rev4 头接受");
            c.ok(f.ch.bindingFor("albedo/only") == bOnly, "rev4 提交前仍返回旧绑定");
            c.eq(TextureLoadStatus.RECEIVING, f.ch.statusOf("albedo/only").status(), "进行中状态显示新传输");
            for (int i = 0; i < encNext.chunks().size(); i++) {
                c.ok(TextureNetworkBridge.chunk(chunkBody(encNext, i)), "rev4 块接受 " + i);
            }
            f.ex.runAll();
            f.tick();
            TextureBinding bNext = f.ch.bindingFor("albedo/only");
            c.ok(!bNext.placeholder() && bNext.revision() == 4L, "rev4 提交后自动换成新绑定");
            c.ok(bNext.generation() > bOnly.generation(), "rev4 generation 递增");
            c.ok(Arrays.equals(revNext.payload(ALBEDO), f.gpu.pixelsOf(bNext.slot(ALBEDO))), "rev4 像素正确");
            c.ok(!f.ch.bindingFor(key).placeholder() && f.ch.bindingFor(key).revision() == 7L, "其它已就绪 key 不受 revision 替换影响");
        } finally {
            f.close();
        }
        return report(c, "正常流经桥端到端 + 占位/READY 绑定契约（HdTexturePainter）+ revision 替换", start);
    }

    // ------------------------------------------------------------------ 3. 重复头/重复块幂等
    private static int duplicateHeaderAndChunk() {
        Checks c = new Checks();
        long start = System.nanoTime();
        Fixture f = new Fixture();
        try {
            String key = "repeat/test";
            TextureSource src = TextureTestSupport.sourceRawAll(key, 2L, 64, 30);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(src, 300L);
            byte[] hb = headerBody(src, 300L);
            c.ok(TextureNetworkBridge.header(hb), "首次头接受");
            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 0)), "chunk 0 入队（未 drain）");
            c.ok(!TextureNetworkBridge.header(hb), "进行中重复头返回 false");
            TextureProgress afterDup = f.ch.statusOf(key);
            c.ok(afterDup != null && afterDup.status() == TextureLoadStatus.RECEIVING && afterDup.transferId() == 300L,
                    "重复头未取消/替换正在进行的传输（状态与 transferId 不变）");
            c.eq(1, f.ex.pending(), "worker 队列仍为 1（重复头未重新入队/重启）");
            c.eq(0L, afterDup.bytesReceived(), "重复头不清零/推进进度");
            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 1)), "chunk 1 入队");
            c.ok(TextureNetworkBridge.chunk(chunkBody(enc, 2)), "chunk 2 入队");
            c.eq(3, f.ex.runAll(), "drain 3 个块任务");
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, f.ch.statusOf(key).status(), "等待 GPU");
            f.tick();
            TextureBinding b1 = f.ch.bindingFor(key);
            c.ok(!b1.placeholder() && b1.revision() == 2L, "完成后 READY rev2");
            long gen1 = b1.generation();
            c.ok(Arrays.equals(src.payload(PBR), f.gpu.pixelsOf(b1.slot(PBR))), "首次完成像素正确");

            // 已完成后再收到同 transferId 头：通道已把该 transfer 移出进行中表，会视作同 key 同 revision 的新请求；
            // 旧 resident 继续显示直到新提交，提交后 generation 递增。桥只计数不崩。
            c.ok(TextureNetworkBridge.header(hb), "已完成后同 transferId 头被通道接受为同 key 新请求");
            c.ok(f.ch.bindingFor(key) == b1, "新请求提交前旧绑定仍显示");
            c.eq(TextureLoadStatus.RECEIVING, f.ch.statusOf(key).status(), "新请求进行中状态");
            for (int i = 0; i < enc.chunks().size(); i++) {
                c.ok(TextureNetworkBridge.chunk(chunkBody(enc, i)), "重传块接受 " + i);
            }
            f.ex.runAll();
            f.tick();
            TextureBinding b2 = f.ch.bindingFor(key);
            c.ok(!b2.placeholder() && b2.revision() == 2L && b2.generation() > gen1, "重传完成 generation 递增 revision 仍为 2");
            c.ok(Arrays.equals(src.payload(ALBEDO), f.gpu.pixelsOf(b2.slot(ALBEDO))), "重传像素一致");
            c.eq(48L * 1024, f.ch.statistics().usedGpuBytes(), "重传后显存保持单份 48KiB");
            c.eq(2L, f.ch.statistics().materialsCommitted(), "commits=2（两次都完成）");

            long stagedBefore = f.ch.statistics().chunksStaged();
            c.ok(!TextureNetworkBridge.chunk(chunkBody(enc, 0)), "已提交 transferId 的分块被通道拒绝（未知 transfer）");
            c.eq(stagedBefore, f.ch.statistics().chunksStaged(), "被拒分块不改变暂存计数");
            c.ok(TextureNetworkBridge.lastError() != null && TextureNetworkBridge.lastError().contains("chunk rejected by channel"),
                    "桥 lastError 说明分块被通道拒绝");
            c.eq(TextureLoadStatus.READY, f.ch.statusOf(key).status(), "被拒的迟到分块不影响 READY 状态");
            c.ok(f.ch.bindingFor(key) == b2, "被拒的迟到分块不改变绑定");
        } finally {
            f.close();
        }
        return report(c, "重复头/重复块/已完成 transferId 重用/迟到分块容忍", start);
    }

    // ------------------------------------------------------------------ 4. 非法长度/格式/垃圾输入
    private static int malformedInputs() {
        Checks c = new Checks();
        long start = System.nanoTime();
        Fixture f = new Fixture();
        try {
            loadReady(f, TextureTestSupport.sourceRawAll("healthy", 1L, 64, 41), 400L);
            TextureBinding healthyBinding = f.ch.bindingFor("healthy");
            TextureBridgeStats before = TextureNetworkBridge.stats();

            c.ok(!TextureNetworkBridge.header(null), "header(null) 返回 false");
            c.ok(!TextureNetworkBridge.header(new byte[0]), "header(空数组) 返回 false");
            c.ok(!TextureNetworkBridge.header(new byte[TextureProtocol.MAX_HEADER_BYTES + 1]), "header(513 字节超限) 返回 false");
            c.ok(!TextureNetworkBridge.header(new byte[]{1, 2, 3}), "header(过短) 返回 false");
            TextureTransferHeader okHeader = TextureTransferHeader.builder(401L, "temp", 0L).raw(ALBEDO, 64).build();
            byte[] good = TextureStreamCodec.encodeHeader(okHeader);
            c.ok(!TextureNetworkBridge.header(Arrays.copyOf(good, good.length - 1)), "header 截断 1 字节返回 false");
            byte[] withTail = Arrays.copyOf(good, good.length + 1);
            c.ok(!TextureNetworkBridge.header(withTail), "header 尾随字节返回 false");
            byte[] badVer = good.clone();
            badVer[0] = 9;
            c.ok(!TextureNetworkBridge.header(badVer), "header version=9 返回 false");
            byte[] badMask = good.clone();
            badMask[1 + 8 + 2 + "temp".length() + 8] = 0;
            c.ok(!TextureNetworkBridge.header(badMask), "header mask=0 返回 false");
            byte[] badKey = good.clone();
            badKey[11] = ' ';
            c.ok(!TextureNetworkBridge.header(badKey), "header 材质键含空格返回 false");

            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(
                    TextureTestSupport.sourceRawAll("chunk_src", 0L, 64, 42), 402L);
            byte[] goodChunk = chunkBody(enc, 0);
            c.ok(!TextureNetworkBridge.chunk(null), "chunk(null) 返回 false");
            c.ok(!TextureNetworkBridge.chunk(new byte[0]), "chunk(空数组) 返回 false");
            c.ok(!TextureNetworkBridge.chunk(new byte[TextureProtocol.MAX_CHUNK_FRAME_BYTES + 1]), "chunk(超 MAX_CHUNK_FRAME_BYTES) 返回 false");
            c.ok(!TextureNetworkBridge.chunk(new byte[]{1, 2}), "chunk(过短) 返回 false");
            c.ok(!TextureNetworkBridge.chunk(Arrays.copyOf(goodChunk, goodChunk.length - 1)), "chunk 截断返回 false");
            byte[] badChan = goodChunk.clone();
            badChan[8] = 7;
            c.ok(!TextureNetworkBridge.chunk(badChan), "chunk 通道序号=7 返回 false");
            byte[] badLen = goodChunk.clone();
            badLen[16] ^= 1;
            c.ok(!TextureNetworkBridge.chunk(badLen), "chunk 载荷长度字段不符返回 false");
            c.ok(!TextureNetworkBridge.chunk(Arrays.copyOf(goodChunk, goodChunk.length + 2)), "chunk 尾随字节返回 false");
            c.ok(!TextureNetworkBridge.chunk(goodChunk), "合法格式但未知 transferId 的分块被通道拒绝（返回 false）");

            int junkTrials = 48;
            for (int i = 0; i < junkTrials; i++) {
                Random rnd = new Random(1000 + i);
                byte[] junkHeader = new byte[1 + rnd.nextInt(100)];
                rnd.nextBytes(junkHeader);
                c.ok(!TextureNetworkBridge.header(junkHeader), "随机垃圾 header 被拒 #" + i);
                byte[] junkChunk = new byte[1 + rnd.nextInt(160)];
                rnd.nextBytes(junkChunk);
                c.ok(!TextureNetworkBridge.chunk(junkChunk), "随机垃圾 chunk 被拒 #" + i);
            }
            TextureBridgeStats after = TextureNetworkBridge.stats();
            c.eq(after.headerCalls() - after.headerAccepted(), after.headerRejected(), "headerRejected=headerCalls-headerAccepted");
            c.eq(after.chunkCalls() - after.chunkAccepted(), after.chunkRejected(), "chunkRejected=chunkCalls-chunkAccepted");
            c.ok(after.headerRejected() >= before.headerRejected() + 8 + junkTrials, "非法 header 全部计入 headerRejected");
            c.ok(after.chunkRejected() >= before.chunkRejected() + 8 + junkTrials, "非法/未知 chunk 全部计入 chunkRejected");
            c.ok(after.protocolErrors() > before.protocolErrors(), "protocolErrors 增长（解码/长度错误）");
            c.eq(before.channelExceptions(), after.channelExceptions(), "非法包不产生 channelExceptions");
            c.ok(TextureNetworkBridge.lastError() != null && !TextureNetworkBridge.lastError().isEmpty(), "lastError 记录最近拒绝原因");
            c.ok(f.ch.statusOf("temp") == null && f.ch.statusOf("chunk_src") == null, "被拒的非法头/块不产生材质状态");
            c.ok(f.ch.bindingFor("healthy") == healthyBinding && f.ch.bindingFor("healthy").revision() == 1L, "已有 READY key 不受非法包影响");
            c.eq(48L * 1024, f.ch.statistics().usedGpuBytes(), "显存不变");
            c.eq(Set.of("healthy"), f.ch.trackedKeys(), "trackedKeys 仍只有 healthy");
        } finally {
            f.close();
        }
        return report(c, "协议长度/截断/尾随/坏字段/随机垃圾/未知 transfer 容忍", start);
    }

    // ------------------------------------------------------------------ 5. 通道访问器抛异常 / 关闭通道
    private static int channelExceptions() {
        Checks c = new Checks();
        long start = System.nanoTime();
        TextureTransferHeader header = TextureTransferHeader.builder(500L, "exc/key", 0L).raw(ALBEDO, 64).build();
        byte[] hb = TextureStreamCodec.encodeHeader(header);
        TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(
                TextureTestSupport.sourceRawAll("exc/key", 0L, 64, 51), 500L);
        byte[] cb = chunkBody(enc, 0);

        TextureNetworkBridge.installAccessForTesting(new TextureNetworkBridge.ChannelAccess() {
            @Override
            public TextureChannel channel() {
                throw new IllegalStateException("模拟 GL 初始化失败");
            }

            @Override
            public TextureChannel existingChannel() {
                throw new IllegalStateException("模拟通道查询失败");
            }
        });
        TextureBridgeStats s0 = TextureNetworkBridge.stats();
        c.ok(!TextureNetworkBridge.header(hb), "通道访问抛 IllegalStateException：header 返回 false 不抛");
        c.eq(s0.channelExceptions() + 1, TextureNetworkBridge.stats().channelExceptions(), "channelExceptions +1");
        c.ok(TextureNetworkBridge.lastError() != null && TextureNetworkBridge.lastError().contains("模拟 GL 初始化失败"), "lastError 包含异常信息");
        c.ok(!TextureNetworkBridge.chunk(cb), "通道访问抛异常：chunk 返回 false 不抛");
        c.eq(s0.channelExceptions() + 2, TextureNetworkBridge.stats().channelExceptions(), "channelExceptions +2");
        TextureNetworkBridge.reset();
        c.eq(s0.channelExceptions() + 3, TextureNetworkBridge.stats().channelExceptions(), "reset 异常被容忍并计数");
        TextureNetworkBridge.onLogout();
        c.eq(s0.channelExceptions() + 4, TextureNetworkBridge.stats().channelExceptions(), "onLogout 异常被容忍并计数");
        c.ok(!TextureNetworkBridge.forget("exc/key"), "forget 异常返回 false");
        c.eq(s0.channelExceptions() + 5, TextureNetworkBridge.stats().channelExceptions(), "forget 异常计数");
        c.eq(0, TextureNetworkBridge.retainOnly(Set.of("a")), "retainOnly 异常返回 0");
        c.eq(s0.channelExceptions() + 6, TextureNetworkBridge.stats().channelExceptions(), "retainOnly 异常计数");
        c.eq(TextureMemoryStats.notCreated(), TextureNetworkBridge.memoryStats(), "memoryStats 异常返回 notCreated");
        c.eq(s0.channelExceptions() + 7, TextureNetworkBridge.stats().channelExceptions(), "memoryStats 异常计数");
        c.eq(TextureChannelStats.empty(), TextureNetworkBridge.channelStats(), "channelStats 异常返回 empty");
        c.eq(s0.channelExceptions() + 8, TextureNetworkBridge.stats().channelExceptions(), "channelStats 异常计数");
        c.eq(s0.protocolErrors(), TextureNetworkBridge.stats().protocolErrors(), "通道异常不计为 protocolErrors");
        c.ok(!TextureNetworkBridge.header(null), "异常访问器下 header(null) 仍按协议错拒绝");
        c.eq(s0.channelExceptions() + 8, TextureNetworkBridge.stats().channelExceptions(), "协议层拒绝不触碰访问器、不增 channelExceptions");
        c.eq(s0.protocolErrors() + 1, TextureNetworkBridge.stats().protocolErrors(), "header(null) 计入 protocolErrors");

        // Throwable 中的 Error 也被捕获（不让客户端崩）
        TextureNetworkBridge.installAccessForTesting(new TextureNetworkBridge.ChannelAccess() {
            @Override
            public TextureChannel channel() {
                throw new AssertionError("模拟严重错误");
            }

            @Override
            public TextureChannel existingChannel() {
                return null;
            }
        });
        TextureBridgeStats s1 = TextureNetworkBridge.stats();
        c.ok(!TextureNetworkBridge.header(hb), "通道访问抛 Error 时 header 仍返回 false");
        c.eq(s1.channelExceptions() + 1, TextureNetworkBridge.stats().channelExceptions(), "Error 也计入 channelExceptions");
        TextureNetworkBridge.installAccessForTesting(null);

        // 已关闭的通道：桥只返回 false / no-op，不抛
        Fixture f = new Fixture();
        f.ch.close();
        long excBefore = TextureNetworkBridge.stats().channelExceptions();
        c.ok(!TextureNetworkBridge.header(hb), "已关闭通道 header 返回 false");
        c.ok(!TextureNetworkBridge.chunk(cb), "已关闭通道 chunk 返回 false");
        TextureNetworkBridge.reset();
        TextureNetworkBridge.onLogout();
        c.ok(!TextureNetworkBridge.forget("x"), "已关闭通道 forget=false");
        c.eq(0, TextureNetworkBridge.retainOnly(Set.of("x")), "已关闭通道 retainOnly=0");
        c.ok(!TextureNetworkBridge.header(hb), "已关闭通道再次 header 仍 false");
        c.eq(excBefore, TextureNetworkBridge.stats().channelExceptions(), "关闭通道被拒按通道返回 false 处理，不算抛出异常");
        f.close();
        return report(c, "通道访问器抛异常/Error 与已关闭通道的容忍计数", start);
    }

    // ------------------------------------------------------------------ 6. reset / onLogout
    private static int resetAndLogout() {
        Checks c = new Checks();
        long start = System.nanoTime();
        Fixture f = new Fixture();
        try {
            TextureSource a = TextureTestSupport.sourceRawAll("reset/a", 1L, 64, 61);
            TextureSource b = TextureTestSupport.sourceRawAll("reset/b", 2L, 64, 62);
            loadReady(f, a, 600L);
            loadReady(f, b, 601L);
            TextureSource cs = TextureTestSupport.sourceRawAll("reset/c", 3L, 64, 63);
            TextureStreamEncoder.EncodedStream encC = TextureStreamEncoder.encode(cs, 602L);
            c.ok(TextureNetworkBridge.header(headerBody(cs, 602L)), "C 头接受");
            c.ok(TextureNetworkBridge.chunk(chunkBody(encC, 0)), "C 首块入队（未 drain）");
            c.ok(!f.ch.bindingFor("reset/a").placeholder() && f.ch.statusOf("reset/a").status() == TextureLoadStatus.READY, "reset 前 A READY");
            c.eq(9, f.gpu.allocatedSlotCount(), "reset 前 9 槽（3 占位 + A/B 各 3）");
            c.eq(2, f.ch.statistics().residentMaterials(), "reset 前 2 材质驻留");
            c.ok(f.ch.trackedKeys().containsAll(Set.of("reset/a", "reset/b", "reset/c")), "reset 前 trackedKeys 含 A/B/C");

            long resetsBefore = TextureNetworkBridge.stats().resets();
            TextureNetworkBridge.reset();
            c.eq(resetsBefore + 1, TextureNetworkBridge.stats().resets(), "resets +1");
            c.ok(f.ch.bindingFor("reset/a").placeholder() && f.ch.bindingFor("reset/b").placeholder(), "reset 后 A/B 回占位");
            c.ok(f.ch.statusOf("reset/a") == null && f.ch.statusOf("reset/b") == null && f.ch.statusOf("reset/c") == null, "reset 后状态表清空");
            c.ok(f.ch.statusOfTransfer(600L) == null && f.ch.statusOfTransfer(602L) == null, "reset 清空 transfer 终态历史（比 onLogout 更彻底）");
            c.ok(f.ch.trackedKeys().isEmpty(), "reset 后 trackedKeys 为空");
            c.eq(3, f.gpu.allocatedSlotCount(), "reset 释放全部材质槽仅剩 3 个占位槽");
            c.eq(8192L, f.gpu.physicalBytes(), "reset 后物理显存仅占位页 8KiB");
            TextureMemoryStats ms = TextureNetworkBridge.memoryStats();
            c.eq(0L, ms.usedGpuBytes(), "reset 后 usedGpu=0");
            c.eq(0, ms.residentMaterials(), "reset 后 residentMaterials=0");
            c.eq(0, ms.inFlightTransfers(), "reset 后 inFlightTransfers=0");
            c.eq(0, ms.queuedUploads(), "reset 后 queuedUploads=0");
            c.eq(1, ms.queuedWorkerChunks(), "C 已入队的 1 个 worker 任务仍占信号量");
            c.eq(1, f.ex.pending(), "reset 不丢弃手动队列任务（由 late 丢弃）");
            c.eq(1, f.ex.runAll(), "late worker 任务执行不抛异常");
            c.ok(f.ch.trackedKeys().isEmpty() && f.ch.statusOf("reset/c") == null, "late 任务不回写 reset 后的状态");
            c.eq(3, f.gpu.allocatedSlotCount(), "late 任务不泄漏槽");
            c.ok(f.ch.bindingFor("reset/a").placeholder(), "late 任务后仍为占位");
            c.eq(0, TextureNetworkBridge.memoryStats().queuedWorkerChunks(), "late 任务完成后 worker 信号量归零");

            // reset 后通道仍可接收新流
            TextureSource a2 = TextureTestSupport.sourceRawAll("reset/a", 5L, 64, 64);
            loadReady(f, a2, 603L);
            TextureBinding afterReset = f.ch.bindingFor("reset/a");
            c.ok(!afterReset.placeholder() && afterReset.revision() == 5L, "reset 后同 key 新 revision READY");
            c.ok(Arrays.equals(a2.payload(ALBEDO), f.gpu.pixelsOf(afterReset.slot(ALBEDO))), "reset 后重载像素正确");

            // onLogout：通道清理但保留 transfer 终态历史
            long logoutsBefore = TextureNetworkBridge.stats().logouts();
            TextureNetworkBridge.onLogout();
            c.eq(logoutsBefore + 1, TextureNetworkBridge.stats().logouts(), "logouts +1");
            c.ok(f.ch.bindingFor("reset/a").placeholder() && f.ch.statusOf("reset/a") == null, "onLogout 后占位/状态空");
            TextureProgress history = f.ch.statusOfTransfer(603L);
            c.ok(history != null && history.status() == TextureLoadStatus.READY, "onLogout 保留已结束 transfer 历史（与 reset 清历史区分）");
            c.eq(3, f.gpu.allocatedSlotCount(), "onLogout 释放材质槽");
            c.ok(f.ch.trackedKeys().contains("reset/a"), "onLogout 后 trackedKeys 可含历史 key（区分 resetSession）");
            loadReady(f, TextureTestSupport.sourceRawAll("reset/a", 6L, 64, 65), 604L);
            c.ok(!f.ch.bindingFor("reset/a").placeholder() && f.ch.statusOf("reset/a").status() == TextureLoadStatus.READY, "onLogout 后重新接收 READY");
        } finally {
            f.close();
        }
        return report(c, "reset（resetSession 彻底清空）与 onLogout 清理/重新接收", start);
    }

    // ------------------------------------------------------------------ 7. forget / retainOnly
    private static int forgetAndRetainOnly() {
        Checks c = new Checks();
        long start = System.nanoTime();
        Fixture f = new Fixture();
        try {
            TextureSource keyA = TextureTestSupport.sourceRawAll("old/key#0", 1L, 64, 71);
            TextureSource keyB = TextureTestSupport.sourceRawAll("keep_a", 1L, 256, 72);
            TextureSource keyC = TextureTestSupport.sourceRawAll("keep_b", 1L, 64, 73);
            loadReady(f, keyA, 700L);
            loadReady(f, keyB, 701L);
            loadReady(f, keyC, 702L);

            TextureSource failedSrc = TextureTestSupport.sourceRawAll("failed_key", 1L, 64, 74);
            TextureStreamEncoder.EncodedStream encF = TextureStreamEncoder.encode(failedSrc, 703L);
            c.ok(TextureNetworkBridge.header(headerBody(failedSrc, 703L)), "failed_key 头接受");
            byte[] corrupted = chunkBody(encF, 0);
            corrupted[17 + (corrupted.length - 17) / 2] ^= 0x5A;
            c.ok(TextureNetworkBridge.chunk(corrupted), "failed_key 损坏块入队（压缩层无法预检）");

            TextureSource pendingSrc = TextureTestSupport.sourceRawAll("pending_upload", 1L, 64, 75);
            TextureStreamEncoder.EncodedStream encP = TextureStreamEncoder.encode(pendingSrc, 704L);
            c.ok(TextureNetworkBridge.header(headerBody(pendingSrc, 704L)), "pending_upload 头接受");
            for (int i = 0; i < encP.chunks().size(); i++) {
                c.ok(TextureNetworkBridge.chunk(chunkBody(encP, i)), "pending_upload 块入队 " + i);
            }
            TextureSource receivingSrc = TextureTestSupport.sourceRawAll("pending_recv", 1L, 64, 76);
            c.ok(TextureNetworkBridge.header(headerBody(receivingSrc, 705L)), "pending_recv 头接受（未喂块）");
            f.ex.runAll();
            c.eq(TextureLoadStatus.FAILED, f.ch.statusOf("failed_key").status(), "failed_key FAILED");
            c.eq(TextureLoadStatus.WAITING_FOR_GPU, f.ch.statusOf("pending_upload").status(), "pending_upload WAITING_FOR_GPU");
            c.eq(TextureLoadStatus.RECEIVING, f.ch.statusOf("pending_recv").status(), "pending_recv RECEIVING");
            c.eq(12, f.gpu.allocatedSlotCount(), "3 占位 + A/B/C 各 3 = 12 槽");
            long usedBefore = 48L * 1024 + 768L * 1024 + 48L * 1024;
            c.eq(usedBefore, f.ch.statistics().usedGpuBytes(), "usedGpu=864KiB");
            c.ok(f.ch.trackedKeys().containsAll(Set.of("old/key#0", "keep_a", "keep_b", "failed_key", "pending_upload", "pending_recv")),
                    "trackedKeys 含 6 个 key");

            TextureBridgeStats s0 = TextureNetworkBridge.stats();
            c.ok(TextureNetworkBridge.forget("old/key#0"), "forget(old/key#0) 返回 true（含 / 的旧 key）");
            c.eq(s0.forgottenKeys() + 1, TextureNetworkBridge.stats().forgottenKeys(), "forgottenKeys +1");
            c.ok(f.ch.bindingFor("old/key#0").placeholder(), "旧 key binding 回占位");
            c.ok(f.ch.statusOf("old/key#0") == null, "旧 key 状态被删除");
            c.ok(!f.ch.trackedKeys().contains("old/key#0"), "trackedKeys 不再含旧 key");
            c.eq(9, f.gpu.allocatedSlotCount(), "释放旧 key 的 3 个材质槽（12→9）");
            c.eq(usedBefore - 48L * 1024, f.ch.statistics().usedGpuBytes(), "usedGpu 减少 48KiB");
            c.ok(f.ch.statusOfTransfer(700L) == null, "旧 key 的 transfer 终态历史被清除");
            c.ok(!TextureNetworkBridge.forget("old/key#0"), "重复 forget 同一 key 返回 false");
            TextureBridgeStats s1 = TextureNetworkBridge.stats();
            c.ok(!TextureNetworkBridge.forget(null) && !TextureNetworkBridge.forget(""), "forget(null)/forget(\"\") 返回 false");
            c.eq(s1.forgottenKeys(), TextureNetworkBridge.stats().forgottenKeys(), "未命中 forget 不增 forgottenKeys");

            TextureMemoryStats msBefore = TextureNetworkBridge.memoryStats();
            c.eq(1, msBefore.queuedUploads(), "forget 前 queuedUploads=1（pending_upload）");
            c.eq(2, msBefore.inFlightTransfers(), "forget 前 inFlight=2（pending_upload + pending_recv）");
            c.ok(TextureNetworkBridge.forget("pending_upload"), "forget(WAITING 未上传) 返回 true");
            c.ok(f.ch.statusOf("pending_upload") == null && f.ch.statusOfTransfer(704L) == null, "pending_upload 状态与历史清除");
            TextureMemoryStats msAfter = TextureNetworkBridge.memoryStats();
            c.eq(0, msAfter.queuedUploads(), "forget 后 queuedUploads=0（移出上传队列）");
            c.eq(1, msAfter.inFlightTransfers(), "forget 后 inFlight=1（pending_recv）");
            c.eq(usedBefore - 48L * 1024, msAfter.usedGpuBytes(), "forget pending_upload 不改变已驻留显存");
            f.tick();
            c.ok(f.ch.statusOf("pending_upload") == null && f.ch.bindingFor("pending_upload").placeholder(), "forget 后 tick 不复活 pending_upload");

            c.ok(TextureNetworkBridge.forget("failed_key"), "forget(FAILED 纯状态) 返回 true");
            c.ok(f.ch.statusOf("failed_key") == null && f.ch.statusOfTransfer(703L) == null, "failed_key 状态与历史清除");
            c.ok(!f.ch.trackedKeys().contains("failed_key"), "failed_key 不在 trackedKeys");

            c.ok(TextureNetworkBridge.forget("pending_recv"), "forget(RECEIVING 进行中) 返回 true");
            c.ok(f.ch.statusOf("pending_recv") == null && f.ch.statusOfTransfer(705L) == null, "pending_recv 状态与历史清除");
            TextureStreamEncoder.EncodedStream encRecv = TextureStreamEncoder.encode(receivingSrc, 705L);
            c.ok(!TextureNetworkBridge.chunk(chunkBody(encRecv, 0)), "已 forget 的 transfer 分块被拒（返回 false）");
            c.ok(f.ch.statusOf("pending_recv") == null, "迟到块不复活已 forget 的 key");

            c.eq(Set.of("keep_a", "keep_b"), f.ch.trackedKeys(), "forget 后 trackedKeys={keep_a, keep_b}");
            TextureBridgeStats s2 = TextureNetworkBridge.stats();
            int cleared = TextureNetworkBridge.retainOnly(Set.of("keep_a"));
            c.eq(1, cleared, "retainOnly(keep_a) 清除 1 个 key（keep_b）");
            c.eq(s2.retainedClearedKeys() + 1, TextureNetworkBridge.stats().retainedClearedKeys(), "retainedClearedKeys +1");
            c.ok(f.ch.bindingFor("keep_b").placeholder() && f.ch.statusOf("keep_b") == null, "keep_b 被清除");
            c.ok(!f.ch.bindingFor("keep_a").placeholder() && f.ch.statusOf("keep_a").status() == TextureLoadStatus.READY, "keep_a 保留 READY");
            c.eq(Set.of("keep_a"), f.ch.trackedKeys(), "trackedKeys 仅 keep_a");
            c.eq(6, f.gpu.allocatedSlotCount(), "只剩 3 占位 + keep_a 3 = 6 槽");
            c.eq(768L * 1024, f.ch.statistics().usedGpuBytes(), "usedGpu=768KiB");
            TextureMemoryStats msOnly = TextureNetworkBridge.memoryStats();
            c.eq(1, msOnly.residentMaterials(), "memoryStats.residentMaterials=1");
            c.eq(768L * 1024, msOnly.usedGpuBytes(), "memoryStats.usedGpu=768KiB");
            c.eq(0, msOnly.inFlightTransfers(), "memoryStats.inFlight=0");
            c.ok(f.ch.statusOfTransfer(702L) == null, "keep_b 历史已清除");
            c.ok(f.ch.statusOfTransfer(701L) != null, "keep_a 历史保留");

            c.eq(1, TextureNetworkBridge.retainOnly(null), "retainOnly(null) 视为空集清除 keep_a");
            c.ok(f.ch.trackedKeys().isEmpty(), "全部清除后 trackedKeys 为空");
            c.ok(f.ch.bindingFor("keep_a").placeholder() && f.ch.statusOf("keep_a") == null, "keep_a 占位/状态空");
            c.eq(3, f.gpu.allocatedSlotCount(), "仅剩 3 个占位槽");
            c.eq(8192L, f.gpu.physicalBytes(), "物理显存回占位页 8KiB");
            c.eq(0L, TextureNetworkBridge.memoryStats().usedGpuBytes(), "usedGpu=0");
            c.eq(0, f.ch.statistics().residentMaterials(), "residentMaterials=0");
            c.eq(0, TextureNetworkBridge.retainOnly(Set.of("whatever")), "无被跟踪 key 时 retainOnly 返回 0");

            loadReady(f, TextureTestSupport.sourceRawAll("keep_b", 2L, 64, 77), 706L);
            c.ok(!f.ch.bindingFor("keep_b").placeholder() && f.ch.bindingFor("keep_b").revision() == 2L, "清除后可重用旧 key（新 revision 2 READY）");
            c.eq(6, f.gpu.allocatedSlotCount(), "重新加载后 3 占位 + 3 材质 = 6 槽");
        } finally {
            f.close();
        }
        return report(c, "forget/retainOnly 清除旧 key（驻留/逐级状态/进行中/历史）与重载", start);
    }

    // ------------------------------------------------------------------ 8. 内存统计与计数
    private static int memoryStatsAndCounters() {
        Checks c = new Checks();
        long start = System.nanoTime();
        Fixture f = new Fixture();
        try {
            TextureSource s = TextureTestSupport.sourceRawAll("stats/mat", 1L, 256, 81);
            TextureStreamEncoder.EncodedStream enc = TextureStreamEncoder.encode(s, 800L);
            TextureBridgeStats b0 = TextureNetworkBridge.stats();
            c.ok(TextureNetworkBridge.header(headerBody(s, 800L)), "stats 材质头接受");
            for (int i = 0; i < enc.chunks().size(); i++) {
                c.ok(TextureNetworkBridge.chunk(chunkBody(enc, i)), "stats 材质块入队 " + i);
            }
            TextureMemoryStats ms1 = TextureNetworkBridge.memoryStats();
            c.eq(1, ms1.inFlightTransfers(), "接收中 inFlight=1");
            c.eq(12, ms1.queuedWorkerChunks(), "256 三图 12 块全部占 worker 信号量");
            c.eq(0, ms1.queuedUploads(), "接收中 queuedUploads=0");
            c.eq(0L, ms1.usedGpuBytes(), "接收中 usedGpu=0");
            c.eq(0L, ms1.peakUsedGpuBytes(), "接收中 peakUsedGpu=0");
            f.ex.runAll();
            TextureMemoryStats ms2 = TextureNetworkBridge.memoryStats();
            c.eq(0, ms2.queuedWorkerChunks(), "worker 排空后 queuedWorkerChunks=0");
            c.eq(1, ms2.queuedUploads(), "WAITING 时 queuedUploads=1");
            c.eq(1, ms2.inFlightTransfers(), "WAITING 时 inFlight=1");
            c.eq(0L, ms2.usedGpuBytes(), "WAITING 时 usedGpu=0");
            UploadTickResult r = f.tick();
            c.eq(1, r.completedMaterials(), "一 tick 完成 768KiB 上传");
            TextureMemoryStats ms3 = TextureNetworkBridge.memoryStats();
            c.eq(0, ms3.inFlightTransfers(), "提交后 inFlight=0");
            c.eq(0, ms3.queuedUploads(), "提交后 queuedUploads=0");
            c.eq(1, ms3.residentMaterials(), "提交后 residentMaterials=1");
            c.eq(768L * 1024, ms3.usedGpuBytes(), "usedGpu=768KiB");
            c.eq(768L * 1024, ms3.peakUsedGpuBytes(), "peakUsedGpu=768KiB");
            c.eq(8192L + 2L * 1024 * 1024, ms3.physicalBytes(), "物理=占位 8KiB + 256 桶一页 2MiB = 2105344");
            c.ok(ms3.budgetUsage() > 0.0 && ms3.budgetUsage() < 0.02, "budgetUsage≈768KiB/64MiB=0.0117");
            TextureBridgeStats b1 = TextureNetworkBridge.stats();
            c.eq(1L, b1.headerCalls() - b0.headerCalls(), "headerCalls +1");
            c.eq(1L, b1.headerAccepted() - b0.headerAccepted(), "headerAccepted +1");
            c.eq(0L, b1.headerRejected() - b0.headerRejected(), "headerRejected 不变");
            c.eq(12L, b1.chunkCalls() - b0.chunkCalls(), "chunkCalls +12");
            c.eq(12L, b1.chunkAccepted() - b0.chunkAccepted(), "chunkAccepted +12");
            c.eq(0L, b1.chunkRejected() - b0.chunkRejected(), "chunkRejected 不变");
            c.eq(b1.headerCalls() - b1.headerAccepted(), b1.headerRejected(), "headerRejected 恒等式");
            c.eq(b1.chunkCalls() - b1.chunkAccepted(), b1.chunkRejected(), "chunkRejected 恒等式");
            c.eq(f.ch.statistics(), TextureNetworkBridge.channelStats(), "channelStats() 与通道 statistics() 相等");
            c.eq(768L * 1024, TextureNetworkBridge.channelStats().usedGpuBytes(), "channelStats.usedGpu=768KiB");
            c.ok(TextureNetworkBridge.forget("stats/mat"), "forget 清理统计材质");
            TextureMemoryStats ms4 = TextureNetworkBridge.memoryStats();
            c.eq(0, ms4.residentMaterials(), "清理后 residentMaterials=0");
            c.eq(0L, ms4.usedGpuBytes(), "清理后 usedGpu=0");
            c.eq(0, ms4.inFlightTransfers(), "清理后 inFlight=0");
            c.eq(8192L, ms4.physicalBytes(), "清理后物理=占位页 8KiB");
            c.ok(ms4.peakUsedGpuBytes() >= 768L * 1024, "peakUsedGpuBytes 保留历史峰值");
        } finally {
            f.close();
        }
        return report(c, "memoryStats 各阶段（接收/待上传/驻留/清理）与桥计数核对", start);
    }

    // ------------------------------------------------------------------ 9. 恢复生产访问器后的空状态
    private static int productionNoChannelAfterRestore() {
        Checks c = new Checks();
        long start = System.nanoTime();
        c.ok(TextureChannelRuntime.existingChannel() == null, "恢复生产 access 后仍未创建通道（注入期间未触发 GL）");
        c.eq(TextureMemoryStats.notCreated(), TextureNetworkBridge.memoryStats(), "恢复后 memoryStats=notCreated");
        c.eq(TextureChannelStats.empty(), TextureNetworkBridge.channelStats(), "恢复后 channelStats=empty");
        c.eq(TextureBridgeStats.empty().resets(), 0L, "TextureBridgeStats.empty 可用");
        return report(c, "恢复生产访问器：未创建通道仍为 notCreated/empty", start);
    }
}
