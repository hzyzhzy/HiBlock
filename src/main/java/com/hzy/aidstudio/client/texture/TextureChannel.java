package com.hzy.aidstudio.client.texture;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 独立高清贴图通道的客户端门面（不经过默认方块图集）。
 *
 * <p>线程约定：
 * <ul>
 *   <li>{@link #beginTransfer}/{@link #acceptChunk} 可由网络线程调用：只做校验、入队，绝不解压/解码/上传。</li>
 *   <li>工作线程池解压分块、校验、PNG 解码，完成后把材质排入上传队列。</li>
 *   <li>{@link #tickUploads()} 只在客户端主线程每 tick 调用：按字节预算分片调用 {@link TextureGpuBackend} 上传，
 *       分配/释放显存与 LRU 淘汰都在这里完成；未提交前渲染始终拿到占位或上一修订。</li>
 *   <li>{@link #bindingFor} 供渲染线程每帧无锁读取：占位绑定是共享不可变对象，就绪后自动换成新绑定。</li>
 * </ul>
 * 所有跨线程共享状态由 {@code lock} 保护；{@code bindingFor} 只读 ConcurrentHashMap 与 volatile 字段。
 */
public final class TextureChannel implements AutoCloseable {
    private static final int PLACEHOLDER_SIZE = 16;

    private final TextureChannelConfig config;
    private final TextureGpuBackend backend;
    private final Executor worker;
    private final ExecutorService ownedWorker;
    private final LongSupplier nanoClock;
    private final Object lock = new Object();

    private final ConcurrentHashMap<String, Resident> residents = new ConcurrentHashMap<>();
    private final Map<Long, Transfer> transfers = new HashMap<>();
    private final Map<String, Transfer> activeByMaterial = new HashMap<>();
    private final Deque<Transfer> uploadQueue = new ArrayDeque<>();
    private final Map<String, TextureProgress> progressByMaterial = new HashMap<>();
    private final LinkedHashMap<Long, TextureProgress> recentFinishes =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, TextureProgress> eldest) {
                    return size() > 256;
                }
            };
    private final List<String> evictionLog = new ArrayList<>();
    private final Semaphore queuedChunks;
    private final GpuSlot[] placeholders = new GpuSlot[3];
    private final TextureBinding placeholderBinding;
    private final AtomicLong accessSeq = new AtomicLong();
    private final AtomicLong nextGeneration = new AtomicLong(1);

    private final AtomicLong cTransfersStarted = new AtomicLong();
    private final AtomicLong cChunksAccepted = new AtomicLong();
    private final AtomicLong cChunksRejected = new AtomicLong();
    private final AtomicLong cDuplicateChunks = new AtomicLong();
    private final AtomicLong cChunksStaged = new AtomicLong();
    private final AtomicLong cBytesStaged = new AtomicLong();
    private final AtomicLong cUploadSlices = new AtomicLong();
    private final AtomicLong cUploadBytes = new AtomicLong();
    private final AtomicLong cUploadCalls = new AtomicLong();
    private final AtomicLong cCommitted = new AtomicLong();
    private final AtomicLong cLateTasks = new AtomicLong();
    private final AtomicLong cEvictions = new AtomicLong();
    private final AtomicLong cFailures = new AtomicLong();
    private final AtomicLong cTimeouts = new AtomicLong();
    private final AtomicLong cLogouts = new AtomicLong();

    private long usedGpuBytes;
    private long peakUsedGpuBytes;
    private volatile boolean closed;

    private static final class Transfer {
        final TextureTransferHeader header;
        final TextureTransferStaging staging;
        long begunNanos;
        long lastActivityNanos;
        TextureLoadStatus status = TextureLoadStatus.RECEIVING;
        volatile boolean active = true;
        long bytesReceived;
        int chunksReceived;
        long bytesUploaded;
        DecodedTexture decoded;
        GpuSlot[] slots;
        int channelCursor = -1;
        int rowCursor;
        int colCursor;
        TextureError error;
        String message;
        TextureProgress lastPublished;

        Transfer(TextureTransferHeader header, TextureTransferStaging staging, long now) {
            this.header = header;
            this.staging = staging;
            this.begunNanos = now;
            this.lastActivityNanos = now;
        }
    }

    private static final class Resident {
        final String key;
        final TextureBinding binding;
        final long bytes;
        final TextureProgress readyProgress;
        volatile long lastAccess;

        Resident(String key, TextureBinding binding, long bytes, TextureProgress readyProgress, long lastAccess) {
            this.key = key;
            this.binding = binding;
            this.bytes = bytes;
            this.readyProgress = readyProgress;
            this.lastAccess = lastAccess;
        }
    }

    public TextureChannel(TextureChannelConfig config, TextureGpuBackend backend) {
        this(config, backend, newOwnedWorker(2), System::nanoTime, true);
    }

    /**
     * 注入式构造：不拥有 worker（close 不会关闭它），时钟可替换。
     * 构造必须在可调用 GPU 后端的线程（客户端初始化后的渲染线程）进行；会立即分配并上传三张 16×16 占位层。
     */
    public TextureChannel(TextureChannelConfig config, TextureGpuBackend backend, Executor worker, LongSupplier nanoClock) {
        this(config, backend, Objects.requireNonNull(worker), Objects.requireNonNull(nanoClock), false);
    }

    private TextureChannel(TextureChannelConfig config, TextureGpuBackend backend, Executor worker,
                           LongSupplier nanoClock, boolean ownWorker) {
        this.config = Objects.requireNonNull(config, "config");
        this.backend = Objects.requireNonNull(backend, "backend");
        this.worker = worker;
        this.nanoClock = nanoClock;
        if (ownWorker) {
            this.ownedWorker = (ExecutorService) worker;
        } else {
            this.ownedWorker = null;
        }
        this.queuedChunks = new Semaphore(config.maxQueuedChunks());
        try {
            for (TextureChannelType type : TextureChannelType.values()) {
                GpuSlot slot = backend.allocate(PLACEHOLDER_SIZE, PLACEHOLDER_SIZE);
                placeholders[type.ordinal()] = slot;
                backend.upload(slot, 0, PLACEHOLDER_SIZE, placeholderPixels(type));
            }
        } catch (Throwable t) {
            for (GpuSlot slot : placeholders) {
                if (slot != null) releaseQuietly(slot);
            }
            if (ownWorker) {
                ((ExecutorService) worker).shutdownNow();
            }
            throw t;
        }
        this.placeholderBinding = TextureBinding.placeholder(null, placeholders[0], placeholders[1], placeholders[2]);
    }

    private static ExecutorService newOwnedWorker(int threads) {
        AtomicInteger index = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "aidstudio-texture-" + index.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        return Executors.newFixedThreadPool(threads, factory);
    }

    private static byte[] placeholderPixels(TextureChannelType type) {
        int n = PLACEHOLDER_SIZE;
        byte[] px = new byte[n * n * TextureProtocol.RGBA_BYTES];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int at = (y * n + x) * TextureProtocol.RGBA_BYTES;
                switch (type) {
                    case ALBEDO -> {
                        boolean bright = ((x >> 1) + (y >> 1)) % 2 == 0;
                        px[at] = (byte) (bright ? 156 : 24);
                        px[at + 1] = (byte) (bright ? 39 : 24);
                        px[at + 2] = (byte) (bright ? 176 : 24);
                        px[at + 3] = (byte) 255;
                    }
                    case NORMAL -> {
                        px[at] = (byte) 128;
                        px[at + 1] = (byte) 128;
                        px[at + 2] = (byte) 255;
                        px[at + 3] = (byte) 255;
                    }
                    case PBR -> {
                        px[at] = (byte) 255;
                        px[at + 1] = (byte) 204;
                        px[at + 2] = (byte) 0;
                        px[at + 3] = (byte) 0;
                    }
                    default -> throw new IllegalStateException();
                }
            }
        }
        return px;
    }

    /** 网络层收到头包时调用。同一 transferId 重复头返回 false；同材质旧未完成请求被取消（旧已提交版本继续显示）。 */
    public boolean beginTransfer(TextureTransferHeader header) {
        Objects.requireNonNull(header, "header");
        long now = nanoClock.getAsLong();
        synchronized (lock) {
            if (closed) return false;
            if (transfers.containsKey(header.transferId())) return false;
            Transfer old = activeByMaterial.get(header.materialId());
            if (old != null && old.active) {
                cancelLocked(old, "superseded by transfer " + header.transferId());
            }
            Transfer t = new Transfer(header, new TextureTransferStaging(header), now);
            transfers.put(header.transferId(), t);
            activeByMaterial.put(header.materialId(), t);
            cTransfersStarted.incrementAndGet();
            return true;
        }
    }

    /**
     * 网络线程收到压缩分块时调用：只做边界校验与入队，立即返回；队列满时整次传输失败为 OVERPRESSURE（上层可重试）。
     * 块序号越界/通道未声明会使整次传输失败为 CHUNK_BOUNDS。
     */
    public boolean acceptChunk(TextureChunkPacket packet) {
        if (packet == null) return false;
        Transfer t;
        synchronized (lock) {
            if (closed) {
                cChunksRejected.incrementAndGet();
                return false;
            }
            t = transfers.get(packet.transferId());
            if (t == null || !t.active) {
                cChunksRejected.incrementAndGet();
                return false;
            }
            TextureTransferHeader header = t.header;
            if (!header.has(packet.channel())
                    || packet.chunkIndex() >= header.chunksFor(packet.channel())
                    || packet.payload().length > header.chunkRawBytes() + 1024) {
                cChunksRejected.incrementAndGet();
                failLocked(t, TextureError.CHUNK_BOUNDS,
                        "分块越界：channel=" + packet.channel() + " index=" + packet.chunkIndex()
                                + " payload=" + packet.payload().length);
                return false;
            }
            long now = nanoClock.getAsLong();
            if (now > t.lastActivityNanos) t.lastActivityNanos = now;
        }
        if (!queuedChunks.tryAcquire()) {
            synchronized (lock) {
                failLocked(t, TextureError.OVERPRESSURE, "接收队列已满（上限 " + config.maxQueuedChunks() + " 块）");
            }
            cChunksRejected.incrementAndGet();
            return false;
        }
        cChunksAccepted.incrementAndGet();
        try {
            worker.execute(() -> processChunk(t, packet));
        } catch (RejectedExecutionException e) {
            queuedChunks.release();
            synchronized (lock) {
                failLocked(t, TextureError.INTERNAL, "工作线程拒绝任务：" + e.getMessage());
            }
            return false;
        }
        return true;
    }

    private void processChunk(Transfer t, TextureChunkPacket packet) {
        try {
            if (!t.active) {
                cLateTasks.incrementAndGet();
                return;
            }
            TextureTransferStaging.ApplyOutcome outcome;
            try {
                outcome = t.staging.apply(packet);
            } catch (TextureProtocolException e) {
                synchronized (lock) {
                    failLocked(t, e.error(), e.getMessage());
                }
                return;
            } catch (Throwable e) {
                synchronized (lock) {
                    failLocked(t, TextureError.INTERNAL, "处理分块异常：" + e);
                }
                return;
            }
            switch (outcome.result()) {
                case DUPLICATE -> {
                    if (t.active) cDuplicateChunks.incrementAndGet();
                }
                case APPLIED, COMPLETE_NOW -> {
                    int rawLength = t.header.rawChunkLength(packet.channel(), packet.chunkIndex());
                    cChunksStaged.incrementAndGet();
                    cBytesStaged.addAndGet(rawLength);
                    boolean completeNow = outcome.result() == TextureTransferStaging.ApplyResult.COMPLETE_NOW;
                    long now = nanoClock.getAsLong();
                    synchronized (lock) {
                        if (!t.active) {
                            cLateTasks.incrementAndGet();
                            return;
                        }
                        // 同一 transfer 的多个块可能并发完成，进度只能前进不能回退。
                        if (outcome.bytesStaged() > t.bytesReceived) t.bytesReceived = outcome.bytesStaged();
                        if (outcome.chunksReceived() > t.chunksReceived) t.chunksReceived = outcome.chunksReceived();
                        if (now > t.lastActivityNanos) t.lastActivityNanos = now;
                        if (completeNow) t.status = TextureLoadStatus.DECODING;
                        else if (t.status != TextureLoadStatus.RECEIVING && t.status != TextureLoadStatus.DECODING) return;
                    }
                    if (completeNow) decodeAndDeliver(t);
                }
                default -> throw new IllegalStateException();
            }
        } finally {
            queuedChunks.release();
        }
    }

    private void decodeAndDeliver(Transfer t) {
        DecodedTexture decoded;
        try {
            decoded = t.staging.finishDecode();
        } catch (TextureProtocolException e) {
            synchronized (lock) {
                failLocked(t, e.error(), e.getMessage());
            }
            return;
        } catch (Throwable e) {
            synchronized (lock) {
                failLocked(t, TextureError.INTERNAL, "解码失败：" + e);
            }
            return;
        }
        synchronized (lock) {
            if (!t.active) {
                cLateTasks.incrementAndGet();
                return;
            }
            t.decoded = decoded;
            t.status = TextureLoadStatus.WAITING_FOR_GPU;
            long now = nanoClock.getAsLong();
            if (now > t.lastActivityNanos) t.lastActivityNanos = now;
            uploadQueue.addLast(t);
        }
    }

    /** 客户端 tick 调用：超时回收 + 在每 tick 字节预算与切片上限内推进 GPU 上传。 */
    public UploadTickResult tickUploads() {
        return tickUploads(nanoClock.getAsLong());
    }

    public UploadTickResult tickUploads(long nowNanos) {
        synchronized (lock) {
            if (closed) return new UploadTickResult(0L, 0, 0, 0, 0);
            if (!transfers.isEmpty()) {
                List<Transfer> timedOut = null;
                for (Transfer t : transfers.values()) {
                    if (t.active && t.status == TextureLoadStatus.RECEIVING
                            && nowNanos - t.lastActivityNanos > config.transferTimeoutNanos()) {
                        if (timedOut == null) timedOut = new ArrayList<>();
                        timedOut.add(t);
                    }
                }
                if (timedOut != null) {
                    for (Transfer t : timedOut) {
                        failLocked(t, TextureError.TIMEOUT,
                                "超过 " + (config.transferTimeoutNanos() / 1_000_000L) + " ms 未收到新分块");
                    }
                }
            }

            long remaining = config.uploadBytesPerTick();
            int slices = 0;
            long uploadedThisTick = 0L;
            int completed = 0;
            int evicted = 0;

            outer:
            while (slices < config.maxSlicesPerTick() && remaining > 0) {
                Transfer t = uploadQueue.pollFirst();
                if (t == null) break;
                if (!t.active || (t.status != TextureLoadStatus.WAITING_FOR_GPU && t.status != TextureLoadStatus.UPLOADING)) {
                    continue;
                }
                if (t.slots == null) {
                    int ev = reserveGpuLocked(t);
                    if (ev < 0) continue;
                    evicted += ev;
                }
                while (true) {
                    if (!t.active) break;
                    int ch = t.channelCursor;
                    if (ch >= 3) {
                        commitLocked(t);
                        completed++;
                        break;
                    }
                    TextureChannelType type = TextureChannelType.byOrdinal(ch);
                    DecodedTexture.Channel data = t.decoded.channel(type);
                    int size = data.size();
                    int rowBytes = size * TextureProtocol.RGBA_BYTES;
                    if (slices >= config.maxSlicesPerTick()) {
                        uploadQueue.addFirst(t);
                        break outer;
                    }
                    int bytes;
                    try {
                        if (t.colCursor == 0 && remaining >= rowBytes && rowBytes <= config.sliceBytes()) {
                            // 整行带（常规路径）：任意整数边长的行字节 = size×4；rows 行在源数组中连续。
                            int remainingRows = size - t.rowCursor;
                            int byBudget = (int) Math.min(Integer.MAX_VALUE, remaining / rowBytes);
                            int bySlice = Math.max(1, config.sliceBytes() / rowBytes);
                            int rows = Math.min(remainingRows, Math.min(byBudget, bySlice));
                            backend.upload(t.slots[ch], t.rowCursor, rows, data.rgba());
                            bytes = rows * rowBytes;
                            t.rowCursor += rows;
                        } else {
                            // 子行像素段：剩余预算或 sliceBytes 小于一行时按列推进（每像素 4 字节），任意配置都能前进。
                            if (remaining < TextureProtocol.RGBA_BYTES) {
                                uploadQueue.addFirst(t);
                                break outer;
                            }
                            long allowance = Math.min(remaining, (long) Math.max(config.sliceBytes(), TextureProtocol.RGBA_BYTES));
                            int cols = (int) Math.min(allowance / TextureProtocol.RGBA_BYTES, size - t.colCursor);
                            if (cols < 1) {
                                uploadQueue.addFirst(t);
                                break outer;
                            }
                            backend.uploadSpan(t.slots[ch], t.colCursor, t.rowCursor, cols, data.rgba());
                            bytes = cols * TextureProtocol.RGBA_BYTES;
                            t.colCursor += cols;
                            if (t.colCursor >= size) {
                                t.colCursor = 0;
                                t.rowCursor++;
                            }
                        }
                    } catch (Throwable e) {
                        failLocked(t, TextureError.GPU_ERROR,
                                "上传通道 " + type.key() + " 第 " + t.rowCursor + " 行第 " + t.colCursor + " 列失败：" + e);
                        break;
                    }
                    remaining -= bytes;
                    slices++;
                    uploadedThisTick += bytes;
                    t.bytesUploaded += bytes;
                    t.lastActivityNanos = nowNanos;
                    cUploadSlices.incrementAndGet();
                    cUploadBytes.addAndGet(bytes);
                    cUploadCalls.incrementAndGet();
                    if (t.rowCursor >= size) {
                        int next = ch + 1;
                        while (next < 3 && !t.header.has(TextureChannelType.byOrdinal(next))) next++;
                        t.channelCursor = next;
                        t.rowCursor = 0;
                        t.colCursor = 0;
                        if (next >= 3) {
                            commitLocked(t);
                            completed++;
                            break;
                        }
                    }
                }
            }
            return new UploadTickResult(uploadedThisTick, slices, completed, evicted, uploadQueue.size());
        }
    }

    /** 为队首传输分配各通道层；预算不足时按 LRU 淘汰已驻留材质。返回淘汰数量，失败返回 -1（已标记失败）。 */
    private int reserveGpuLocked(Transfer t) {
        TextureTransferHeader header = t.header;
        long need = header.totalRgbaBytes();
        long budget = config.gpuBudgetBytes();
        if (need > budget) {
            failLocked(t, TextureError.BUDGET_EXCEEDED,
                    "材质 " + header.materialId() + " 需要 " + need + " 字节显存，超过总预算 " + budget + " 字节");
            return -1;
        }
        int evicted = 0;
        while (usedGpuBytes + need > budget) {
            Resident victim = pickLruVictimLocked();
            if (victim == null) {
                failLocked(t, TextureError.BUDGET_EXCEEDED,
                        "淘汰后仍无法为 " + header.materialId() + " 腾出 " + need + " 字节");
                return -1;
            }
            evictResidentLocked(victim, "LRU 淘汰以容纳材质 " + header.materialId());
            evicted++;
        }
        GpuSlot[] allocated = new GpuSlot[3];
        try {
            for (TextureChannelType type : TextureChannelType.declared(header.channelMask())) {
                ChannelSpec spec = header.spec(type);
                allocated[type.ordinal()] = backend.allocate(spec.size(), spec.size());
            }
        } catch (Throwable e) {
            for (GpuSlot slot : allocated) {
                if (slot != null) releaseQuietly(slot);
            }
            failLocked(t, TextureError.GPU_ERROR, "分配显存失败：" + e);
            return -1;
        }
        t.slots = allocated;
        usedGpuBytes += need;
        if (usedGpuBytes > peakUsedGpuBytes) peakUsedGpuBytes = usedGpuBytes;
        t.status = TextureLoadStatus.UPLOADING;
        t.channelCursor = TextureChannelType.declared(header.channelMask())[0].ordinal();
        t.rowCursor = 0;
        t.colCursor = 0;
        return evicted;
    }

    private Resident pickLruVictimLocked() {
        Resident victim = null;
        for (Resident candidate : residents.values()) {
            if (victim == null || candidate.lastAccess < victim.lastAccess) victim = candidate;
        }
        return victim;
    }

    private void commitLocked(Transfer t) {
        if (!t.active) return;
        TextureTransferHeader header = t.header;
        String key = header.materialId();
        GpuSlot[] bindingSlots = new GpuSlot[3];
        for (TextureChannelType type : TextureChannelType.values()) {
            bindingSlots[type.ordinal()] = header.has(type) ? t.slots[type.ordinal()] : placeholders[type.ordinal()];
        }
        long generation = nextGeneration.getAndIncrement();
        TextureBinding binding = TextureBinding.resident(key, header.revision(), generation, header.channelMask(),
                bindingSlots[0], bindingSlots[1], bindingSlots[2]);
        long need = header.totalRgbaBytes();

        t.status = TextureLoadStatus.READY;
        // snapshot 的 placeholder 以 residents 为准，因此先把 READY 快照建出来再替换驻留表。
        t.slots = null; // 槽位所有权移交给 Resident，后续取消不再释放
        Resident newResident = new Resident(key, binding, need, buildProgress(t, false), accessSeq.incrementAndGet());
        Resident old = residents.put(key, newResident);
        if (old != null) {
            releaseResidentSlotsLocked(old);
            usedGpuBytes -= old.bytes;
        }
        t.decoded = null;
        t.active = false;
        transfers.remove(header.transferId());
        activeByMaterial.remove(key, t);
        cCommitted.incrementAndGet();
        publishProgressLocked(t, newResident.readyProgress);
    }

    private void evictResidentLocked(Resident resident, String reason) {
        if (!residents.remove(resident.key, resident)) return;
        releaseResidentSlotsLocked(resident);
        usedGpuBytes -= resident.bytes;
        cEvictions.incrementAndGet();
        evictionLog.add(resident.key);
        if (evictionLog.size() > 256) evictionLog.remove(0);
        TextureProgress ready = resident.readyProgress;
        TextureProgress evicted = new TextureProgress(resident.key, ready.revision(), ready.transferId(),
                TextureLoadStatus.EVICTED, ready.bytesReceived(), ready.bytesTotal(), ready.chunksReceived(),
                ready.chunksTotal(), ready.bytesUploaded(), ready.bytesToUpload(), null, reason, true);
        progressByMaterial.put(resident.key, evicted);
        recentFinishes.put(ready.transferId(), evicted);
    }

    private void releaseResidentSlotsLocked(Resident resident) {
        TextureBinding binding = resident.binding;
        for (TextureChannelType type : TextureChannelType.declared(binding.channelMask())) {
            releaseQuietly(binding.slot(type));
        }
    }

    private void releaseTransferSlotsLocked(Transfer t) {
        if (t.slots == null) return;
        for (TextureChannelType type : TextureChannelType.declared(t.header.channelMask())) {
            GpuSlot slot = t.slots[type.ordinal()];
            if (slot != null) releaseQuietly(slot);
        }
        usedGpuBytes -= t.header.totalRgbaBytes();
        if (usedGpuBytes < 0) usedGpuBytes = 0;
        t.slots = null;
    }

    private void releaseQuietly(GpuSlot slot) {
        try {
            backend.release(slot);
        } catch (Throwable ignored) {
            // 释放失败不改变材质状态；后端异常如实留给后端自身上报。
        }
    }

    private void cancelLocked(Transfer t, String message) {
        if (!t.active) return;
        t.active = false;
        releaseTransferSlotsLocked(t);
        t.decoded = null;
        transfers.remove(t.header.transferId());
        activeByMaterial.remove(t.header.materialId(), t);
        uploadQueue.remove(t);
        t.status = TextureLoadStatus.CANCELLED;
        t.error = TextureError.CANCELLED;
        t.message = message;
        publishProgressLocked(t, buildProgress(t, !residents.containsKey(t.header.materialId())));
    }

    private void failLocked(Transfer t, TextureError error, String message) {
        if (!t.active) return;
        t.active = false;
        releaseTransferSlotsLocked(t);
        t.decoded = null;
        transfers.remove(t.header.transferId());
        activeByMaterial.remove(t.header.materialId(), t);
        uploadQueue.remove(t);
        t.status = TextureLoadStatus.FAILED;
        t.error = error;
        t.message = message;
        cFailures.incrementAndGet();
        if (error == TextureError.TIMEOUT) cTimeouts.incrementAndGet();
        publishProgressLocked(t, buildProgress(t, !residents.containsKey(t.header.materialId())));
    }

    private void publishProgressLocked(Transfer t, TextureProgress progress) {
        t.lastPublished = progress;
        progressByMaterial.put(t.header.materialId(), progress);
        recentFinishes.put(t.header.transferId(), progress);
    }

    private TextureProgress buildProgress(Transfer t, boolean placeholder) {
        TextureTransferHeader header = t.header;
        return new TextureProgress(header.materialId(), header.revision(), header.transferId(), t.status,
                t.bytesReceived, header.totalPayloadBytes(), t.chunksReceived, header.totalChunks(),
                t.bytesUploaded, header.totalRgbaBytes(), t.error, t.message, placeholder);
    }

    // ------------------------------------------------------------------ 查询 / 生命周期

    /**
     * 渲染线程每帧调用：未就绪/失败/被淘汰都立即返回共享占位绑定（不阻塞、不触发上传、不加载资源）。
     * 命中常驻材质时刷新 LRU 访问序；就绪提交后同一 key 自动返回新绑定，无需资源重载。
     */
    public TextureBinding bindingFor(String materialId) {
        if (materialId == null) return placeholderBinding;
        Resident resident = residents.get(materialId);
        if (resident == null) return placeholderBinding;
        resident.lastAccess = accessSeq.incrementAndGet();
        return resident.binding;
    }

    /** 查询某材质当前最新状态；从未请求返回 null。线程安全。 */
    public TextureProgress statusOf(String materialId) {
        synchronized (lock) {
            Transfer t = activeByMaterial.get(materialId);
            if (t != null && t.active) return buildProgress(t, !residents.containsKey(materialId));
            TextureProgress published = progressByMaterial.get(materialId);
            if (published != null) return published;
            Resident resident = residents.get(materialId);
            return resident == null ? null : resident.readyProgress;
        }
    }

    /** 按 transferId 查询进行中传输或最近终态快照；不存在返回 null。 */
    public TextureProgress statusOfTransfer(long transferId) {
        synchronized (lock) {
            Transfer t = transfers.get(transferId);
            if (t != null && t.active) return buildProgress(t, !residents.containsKey(t.header.materialId()));
            return recentFinishes.get(transferId);
        }
    }

    /** 所有材质的最新状态快照（每个材质一条）。 */
    public List<TextureProgress> allStatuses() {
        synchronized (lock) {
            Map<String, TextureProgress> byKey = new HashMap<>(progressByMaterial);
            for (Transfer t : transfers.values()) {
                if (t.active) {
                    byKey.put(t.header.materialId(), buildProgress(t, !residents.containsKey(t.header.materialId())));
                }
            }
            return new ArrayList<>(byKey.values());
        }
    }

    /** 就绪材质当前驻留的 revision；不在驻留返回 -1。 */
    public long residentRevision(String materialId) {
        Resident resident = residents.get(materialId);
        return resident == null ? -1 : resident.binding.revision();
    }

    /** 主动释放某材质（设计被删除时由上层调用）：取消其进行中传输并淘汰已驻留层。 */
    public void releaseMaterial(String materialId) {
        if (materialId == null) return;
        synchronized (lock) {
            Transfer t = activeByMaterial.get(materialId);
            if (t != null && t.active) cancelLocked(t, "released by client");
            Resident resident = residents.get(materialId);
            if (resident != null) evictResidentLocked(resident, "released by client");
        }
    }

    /** 按 LRU 淘汰记录（最近 256 条）。 */
    public List<String> evictionHistory() {
        synchronized (lock) {
            return new ArrayList<>(evictionLog);
        }
    }

    /**
     * 彻底清除单个 key（t15）：取消其进行中传输并释放已分配槽、淘汰并释放其驻留层，同时删除该 key 的进度状态、
     * transfer 终态历史与淘汰记录。与 releaseMaterial 不同，之后 statusOf(key) == null、trackedKeys() 不含该 key。
     *
     * @return true 表示清除了该 key 的任何状态/驻留/进行中传输；null 或不存在的 key 返回 false
     */
    public boolean forgetKey(String materialId) {
        if (materialId == null) return false;
        synchronized (lock) {
            return forgetKeyLocked(materialId);
        }
    }

    private boolean forgetKeyLocked(String materialId) {
        boolean removed = false;
        Transfer t = activeByMaterial.get(materialId);
        if (t != null && t.active) {
            cancelLocked(t, "forgotten by client");
            removed = true;
        }
        Resident resident = residents.get(materialId);
        if (resident != null) {
            evictResidentLocked(resident, "forgotten by client");
            removed = true;
        }
        // cancel/evict 会临时写入进度与历史，这里一并按 key 清掉，保证“彻底清除”。
        if (progressByMaterial.remove(materialId) != null) removed = true;
        for (Iterator<Map.Entry<Long, TextureProgress>> it = recentFinishes.entrySet().iterator(); it.hasNext(); ) {
            if (materialId.equals(it.next().getValue().materialId())) {
                it.remove();
                removed = true;
            }
        }
        for (Iterator<String> it = evictionLog.iterator(); it.hasNext(); ) {
            if (materialId.equals(it.next())) {
                it.remove();
                removed = true;
            }
        }
        return removed;
    }

    /** 只保留给定 key 集合：对其余所有 trackedKeys 执行 forgetKey 语义；keepKeys 为 null 视为空集。返回清除的 key 数。 */
    public int retainOnly(Collection<String> keepKeys) {
        synchronized (lock) {
            Set<String> keep = new HashSet<>();
            if (keepKeys != null) {
                for (String key : keepKeys) {
                    if (key != null) keep.add(key);
                }
            }
            int cleared = 0;
            for (String key : trackedKeysLocked()) {
                if (!keep.contains(key) && forgetKeyLocked(key)) cleared++;
            }
            return cleared;
        }
    }

    /** 当前被通道跟踪的 key 快照：进行中传输、驻留材质、进度状态与最近 transfer 历史。 */
    public Set<String> trackedKeys() {
        synchronized (lock) {
            return trackedKeysLocked();
        }
    }

    private Set<String> trackedKeysLocked() {
        Set<String> keys = new HashSet<>();
        for (Transfer t : transfers.values()) {
            if (t.active) keys.add(t.header.materialId());
        }
        keys.addAll(activeByMaterial.keySet());
        keys.addAll(residents.keySet());
        keys.addAll(progressByMaterial.keySet());
        for (TextureProgress p : recentFinishes.values()) {
            if (p.materialId() != null) keys.add(p.materialId());
        }
        return keys;
    }

    /** 显存/队列紧凑快照（t15）：逻辑字节 + 后端物理字节 + 驻留/进行中/排队计数。 */
    public TextureMemoryStats memoryStats() {
        synchronized (lock) {
            return new TextureMemoryStats(true, usedGpuBytes, config.gpuBudgetBytes(), peakUsedGpuBytes,
                    backend.physicalBytes(), residents.size(), transfers.size(), uploadQueue.size(),
                    config.maxQueuedChunks() - queuedChunks.availablePermits(), config.maxQueuedChunks());
        }
    }

    /** 登出清理：取消所有进行中传输、丢弃上传队列、释放全部驻留材质的显存与状态；占位层保留供下次登录复用。 */
    public void onLogout() {
        synchronized (lock) {
            onLogoutLocked();
        }
    }

    /**
     * 完整重置会话（t15 网络桥 Reset）：与 {@link #onLogout()} 相同的通道清理，并额外清空 transfer 终态历史
     * （recentFinishes），使 {@link #trackedKeys()} 为空；占位层、累计统计与通道实例保留，下一次 beginTransfer 可重新接收。
     */
    public void resetSession() {
        synchronized (lock) {
            onLogoutLocked();
            recentFinishes.clear();
        }
    }

    private void onLogoutLocked() {
        for (Transfer t : new ArrayList<>(transfers.values())) {
            if (!t.active) continue;
            t.active = false;
            releaseTransferSlotsLocked(t);
            t.decoded = null;
            t.status = TextureLoadStatus.CANCELLED;
            t.error = TextureError.CANCELLED;
            t.message = "logout";
            TextureProgress snapshot = buildProgress(t, true);
            recentFinishes.put(t.header.transferId(), snapshot);
        }
        transfers.clear();
        activeByMaterial.clear();
        uploadQueue.clear();
        for (Resident resident : new ArrayList<>(residents.values())) {
            releaseResidentSlotsLocked(resident);
        }
        residents.clear();
        progressByMaterial.clear();
        evictionLog.clear();
        usedGpuBytes = 0;
        cLogouts.incrementAndGet();
    }

    public TextureChannelStats statistics() {
        synchronized (lock) {
            return new TextureChannelStats(
                    cTransfersStarted.get(), cChunksAccepted.get(), cChunksRejected.get(), cDuplicateChunks.get(),
                    cChunksStaged.get(), cBytesStaged.get(), cUploadSlices.get(), cUploadBytes.get(), cUploadCalls.get(),
                    cCommitted.get(), cLateTasks.get(), cEvictions.get(), cFailures.get(), cTimeouts.get(), cLogouts.get(),
                    usedGpuBytes, peakUsedGpuBytes, residents.size(), transfers.size(), backend.physicalBytes());
        }
    }

    public TextureChannelConfig config() {
        return config;
    }

    public TextureGpuBackend backend() {
        return backend;
    }

    /** 当前占位绑定（其 materialId 为 null，placeholder=true）。 */
    public TextureBinding placeholderBinding() {
        return placeholderBinding;
    }

    public boolean isClosed() {
        return closed;
    }

    /** 关闭通道：等同登出清理并释放占位层；若工作线程由本对象创建则一并关闭。之后所有请求被拒绝。 */
    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
        }
        onLogout();
        synchronized (lock) {
            for (GpuSlot slot : placeholders) {
                if (slot != null) releaseQuietly(slot);
            }
            evictionLog.clear();
        }
        if (ownedWorker != null) {
            ownedWorker.shutdownNow();
        }
    }
}
