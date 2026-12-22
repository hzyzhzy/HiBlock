package com.hzy.aidstudio.client.texture;

import java.util.Collection;
import java.util.concurrent.atomic.AtomicLong;

/**
 * v0.2 高清贴图网络入口桥：把 S2C 消息的 byte[] 包体解析后交给独立贴图通道入队。
 * 纯 Java，不引用 Minecraft/Forge/LWJGL 类；不创建线程、不做上传、不触碰 GL。
 *
 * <p><b>线程契约</b>：{@link #header(byte[])}、{@link #chunk(byte[])}、{@link #reset()}、{@link #onLogout()}
 * 必须在客户端主渲染线程调用（Forge 网络 handler 用 {@code ctx.get().enqueueWork(...)} 投递后再调）。
 * 原因：首次 header/chunk 会委托 {@link TextureChannelRuntime#channel()} 懒创建 GL 纹理数组通道并上传 3 张
 * 16×16 占位层，这要求 GL 上下文当前可用；通道创建之后的 {@code beginTransfer}/{@code acceptChunk} 本身线程安全
 * （只做 O(1) 校验与入队），解压在 worker 线程、显存分配与上传只在 {@code ClientTickEvent} 的 tickUploads。
 * {@code reset()/onLogout()} 只清理已存在的通道（{@link TextureChannelRuntime#existingChannel()}），不会创建通道。
 *
 * <p><b>职责边界</b>：桥只负责字节长度上限检查、调用 {@link TextureStreamCodec} 解析头/分块、
 * 把合法结果交给 {@link TextureChannel#beginTransfer(TextureTransferHeader)} /
 * {@link TextureChannel#acceptChunk(TextureChunkPacket)}，并容忍所有非法输入与异常：任何失败只累计
 * {@link #stats()} 计数并记录 {@link #lastError()}，绝不向调用方抛出，返回 {@code false}。
 * 重复头（同 transferId）、未知/已取消 transfer 的分块、重复块均由通道按既有幂等/失败规则处理，桥不额外改写状态。
 *
 * <p>公共入口：{@link #header(byte[])}、{@link #chunk(byte[])}、{@link #reset()}、{@link #onLogout()}、
 * {@link #forget(String)}、{@link #retainOnly(Collection)}、{@link #memoryStats()}、{@link #channelStats()}、
 * {@link #stats()}、{@link #lastError()}。
 */
public final class TextureNetworkBridge {
    /** 供运行时取通道的间接层；生产实现委托 TextureChannelRuntime，测试可注入假通道/抛异常访问器。 */
    interface ChannelAccess {
        TextureChannel channel();

        TextureChannel existingChannel();
    }

    private static final ChannelAccess PRODUCTION = new ChannelAccess() {
        @Override
        public TextureChannel channel() {
            return TextureChannelRuntime.channel();
        }

        @Override
        public TextureChannel existingChannel() {
            return TextureChannelRuntime.existingChannel();
        }
    };

    private static volatile ChannelAccess access = PRODUCTION;

    private static final AtomicLong C_HEADER_CALLS = new AtomicLong();
    private static final AtomicLong C_HEADER_ACCEPTED = new AtomicLong();
    private static final AtomicLong C_CHUNK_CALLS = new AtomicLong();
    private static final AtomicLong C_CHUNK_ACCEPTED = new AtomicLong();
    private static final AtomicLong C_PROTOCOL_ERRORS = new AtomicLong();
    private static final AtomicLong C_CHANNEL_EXCEPTIONS = new AtomicLong();
    private static final AtomicLong C_RESETS = new AtomicLong();
    private static final AtomicLong C_LOGOUTS = new AtomicLong();
    private static final AtomicLong C_FORGOTTEN_KEYS = new AtomicLong();
    private static final AtomicLong C_RETAINED_CLEARED_KEYS = new AtomicLong();
    private static volatile String lastError;

    private TextureNetworkBridge() {
    }

    /**
     * 解析一个高清头包体并开始对应材质的传输。必须在客户端主渲染线程调用。
     *
     * @param body {@link TextureStreamCodec#encodeHeader(TextureTransferHeader)} 的包体（不含 frame 的 4 字节前缀）
     * @return true = 通道已接受并开始/取代本次传输；false = 非法长度/解析失败/重复 transferId/通道已关闭或异常（不抛）
     */
    public static boolean header(byte[] body) {
        C_HEADER_CALLS.incrementAndGet();
        if (body == null || body.length == 0 || body.length > TextureProtocol.MAX_HEADER_BYTES) {
            return rejectProtocol("header body length invalid: " + (body == null ? "null" : body.length));
        }
        final TextureTransferHeader header;
        try {
            header = TextureStreamCodec.decodeHeader(body);
        } catch (TextureProtocolException e) {
            return rejectProtocol("header decode: " + e.getMessage());
        } catch (Throwable t) {
            return rejectUnexpected("header decode", t);
        }
        try {
            boolean accepted = access.channel().beginTransfer(header);
            if (accepted) {
                C_HEADER_ACCEPTED.incrementAndGet();
                return true;
            }
            lastError = "header rejected by channel (duplicate transferId or channel closed): transferId=" + header.transferId();
            return false;
        } catch (Throwable t) {
            return rejectChannel("header->channel", t);
        }
    }

    /**
     * 解析一个压缩分块包体并交给通道入队。必须在客户端主渲染线程调用。
     * 重复块可重复调用（通道幂等）；未知 transferId / 越界块由通道拒绝或标记对应传输失败，桥只返回 false。
     *
     * @param body {@link TextureStreamCodec#encodeChunk(TextureChunkPacket)} 的包体（不含 frame 前缀）
     * @return true = 已入队；false = 非法长度/解析失败/通道拒绝或异常（不抛）
     */
    public static boolean chunk(byte[] body) {
        C_CHUNK_CALLS.incrementAndGet();
        if (body == null || body.length == 0 || body.length > TextureProtocol.MAX_CHUNK_FRAME_BYTES) {
            return rejectProtocol("chunk body length invalid: " + (body == null ? "null" : body.length));
        }
        final TextureChunkPacket chunk;
        try {
            chunk = TextureStreamCodec.decodeChunk(body);
        } catch (TextureProtocolException e) {
            return rejectProtocol("chunk decode: " + e.getMessage());
        } catch (Throwable t) {
            return rejectUnexpected("chunk decode", t);
        }
        try {
            boolean accepted = access.channel().acceptChunk(chunk);
            if (accepted) {
                C_CHUNK_ACCEPTED.incrementAndGet();
                return true;
            }
            lastError = "chunk rejected by channel: transferId=" + chunk.transferId() + " channel=" + chunk.channel()
                    + " index=" + chunk.chunkIndex();
            return false;
        } catch (Throwable t) {
            return rejectChannel("chunk->channel", t);
        }
    }

    /**
     * 清空当前高清通道会话状态（取消全部进行中传输、释放全部驻留显存、清空状态表、淘汰记录与 transfer 终态历史；
     * 保留占位层与通道实例），供服务端全量高清同步开始时调用。通道未创建时为空操作且不触发创建。不重置桥的累计计数器。
     */
    public static void reset() {
        C_RESETS.incrementAndGet();
        try {
            TextureChannel channel = access.existingChannel();
            if (channel != null && !channel.isClosed()) channel.resetSession();
        } catch (Throwable t) {
            recordChannelException("reset", t);
        }
    }

    /** 登出清理：同 {@link #reset()} 的通道清理语义，另计 logouts；通道未创建时为空操作。 */
    public static void onLogout() {
        C_LOGOUTS.incrementAndGet();
        try {
            TextureChannel channel = access.existingChannel();
            if (channel != null && !channel.isClosed()) channel.onLogout();
        } catch (Throwable t) {
            recordChannelException("onLogout", t);
        }
    }

    /**
     * 清除单个旧 key：取消它的进行中传输、释放它的驻留层，并删除它的进度状态、transfer 历史与淘汰记录，
     * 之后 {@code statusOf(key)==null}、{@code bindingFor(key).placeholder()==true}、{@code trackedKeys()} 不再包含它。
     *
     * @return true 表示确实清除了该 key 的某些状态/驻留/进行中传输；key 为 null、通道未创建或该 key 不存在时返回 false
     */
    public static boolean forget(String materialKey) {
        if (materialKey == null || materialKey.isEmpty()) return false;
        try {
            TextureChannel channel = access.existingChannel();
            if (channel == null || channel.isClosed()) return false;
            boolean cleared = channel.forgetKey(materialKey);
            if (cleared) C_FORGOTTEN_KEYS.incrementAndGet();
            return cleared;
        } catch (Throwable t) {
            recordChannelException("forget", t);
            return false;
        }
    }

    /**
     * 只保留 {@code keepKeys} 中的 key：对其余所有已被通道跟踪的 key（进行中、驻留、进度状态、transfer 历史、淘汰记录）
     * 调用 forget 语义清除。{@code keepKeys} 为 null 视为空集（清除全部已跟踪 key）；仅清理，不调用 reset 的全局会话清理。
     *
     * @return 实际被清除的 key 数量
     */
    public static int retainOnly(Collection<String> keepKeys) {
        try {
            TextureChannel channel = access.existingChannel();
            if (channel == null || channel.isClosed()) return 0;
            int cleared = channel.retainOnly(keepKeys);
            if (cleared > 0) C_RETAINED_CLEARED_KEYS.addAndGet(cleared);
            return cleared;
        } catch (Throwable t) {
            recordChannelException("retainOnly", t);
            return 0;
        }
    }

    /** 当前显存/队列快照；通道尚未创建时返回 {@link TextureMemoryStats#notCreated()}，不触发创建。 */
    public static TextureMemoryStats memoryStats() {
        try {
            TextureChannel channel = access.existingChannel();
            if (channel == null) return TextureMemoryStats.notCreated();
            return channel.memoryStats();
        } catch (Throwable t) {
            recordChannelException("memoryStats", t);
            return TextureMemoryStats.notCreated();
        }
    }

    /** 通道内部累计统计快照；通道尚未创建时返回全零（{@link TextureChannelStats#empty()}），不触发创建。 */
    public static TextureChannelStats channelStats() {
        try {
            TextureChannel channel = access.existingChannel();
            return channel == null ? TextureChannelStats.empty() : channel.statistics();
        } catch (Throwable t) {
            recordChannelException("channelStats", t);
            return TextureChannelStats.empty();
        }
    }

    /** 桥自身的累计计数快照（始终可用）。 */
    public static TextureBridgeStats stats() {
        long headerCalls = C_HEADER_CALLS.get();
        long headerAccepted = C_HEADER_ACCEPTED.get();
        long chunkCalls = C_CHUNK_CALLS.get();
        long chunkAccepted = C_CHUNK_ACCEPTED.get();
        return new TextureBridgeStats(headerCalls, headerAccepted, Math.max(0L, headerCalls - headerAccepted),
                chunkCalls, chunkAccepted, Math.max(0L, chunkCalls - chunkAccepted),
                C_PROTOCOL_ERRORS.get(), C_CHANNEL_EXCEPTIONS.get(), C_RESETS.get(), C_LOGOUTS.get(),
                C_FORGOTTEN_KEYS.get(), C_RETAINED_CLEARED_KEYS.get());
    }

    /** 最近一次拒绝/异常原因的简短描述；尚未发生任何错误时为 null。 */
    public static String lastError() {
        return lastError;
    }

    /**
     * 测试/嵌入注入：替换通道访问器（同包内可见，非运行时公共 API）。传 null 恢复生产访问器
     * （TextureChannelRuntime.channel()/existingChannel()）。测试结束必须恢复，避免影响其它测试。
     */
    static void installAccessForTesting(ChannelAccess testAccess) {
        access = testAccess == null ? PRODUCTION : testAccess;
    }

    private static boolean rejectProtocol(String reason) {
        C_PROTOCOL_ERRORS.incrementAndGet();
        lastError = reason;
        return false;
    }

    private static boolean rejectChannel(String where, Throwable t) {
        C_CHANNEL_EXCEPTIONS.incrementAndGet();
        lastError = where + ": " + describe(t);
        return false;
    }

    private static boolean rejectUnexpected(String where, Throwable t) {
        C_PROTOCOL_ERRORS.incrementAndGet();
        lastError = where + ": " + describe(t);
        return false;
    }

    private static void recordChannelException(String where, Throwable t) {
        C_CHANNEL_EXCEPTIONS.incrementAndGet();
        lastError = where + ": " + describe(t);
    }

    private static String describe(Throwable t) {
        String message = t.getMessage();
        return t.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }
}
