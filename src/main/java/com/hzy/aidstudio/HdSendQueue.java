package com.hzy.aidstudio;

import com.hzy.aidstudio.client.texture.TextureChunkPacket;
import com.hzy.aidstudio.client.texture.TextureProtocol;
import com.hzy.aidstudio.client.texture.TextureSource;
import com.hzy.aidstudio.client.texture.TextureStreamCodec;
import com.hzy.aidstudio.client.texture.TextureStreamEncoder;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Pure-Java per-player HD stream scheduler: bounded per-tick chunks/bytes, header-before-chunk
 * ordering, reset-first sessions, same-key replacement and disconnect cleanup.
 */
public final class HdSendQueue {
    public static final int MAX_CHUNKS_PER_TICK = 2;
    public static final long MAX_BYTES_PER_TICK = 384L * 1024;
    public static final int LOGIN_DELAY_TICKS = 20;
    public static final int MAX_PENDING_STREAMS = 32;

    /** Immutable encoded protocol bodies for one complete source revision. */
    public record EncodedStream(String key, long revision, byte[] headerBody, byte[][] chunkBodies) {
        public EncodedStream {
            if (key == null || key.isEmpty() || revision < 1) throw new IllegalArgumentException("非法高清流标识");
            if (headerBody == null || headerBody.length == 0 || headerBody.length > TextureProtocol.MAX_HEADER_BYTES) {
                throw new IllegalArgumentException("高清头包体长度非法：" + (headerBody == null ? 0 : headerBody.length));
            }
            if (chunkBodies == null) throw new IllegalArgumentException("分块数组为空");
            for (int i = 0; i < chunkBodies.length; i++) {
                byte[] body = chunkBodies[i];
                if (body == null || body.length == 0 || body.length > TextureProtocol.MAX_CHUNK_FRAME_BYTES) {
                    throw new IllegalArgumentException("高清分块包体长度非法（#" + i + "）：" + (body == null ? 0 : body.length));
                }
            }
        }
    }

    /** Receives protocol bodies for one player on the server thread. Runtime exceptions abort that player's queue. */
    public interface Sink {
        void reset();

        void header(byte[] body);

        void chunk(byte[] body);
    }

    private static final class Cursor {
        final EncodedStream stream;
        boolean headerSent;
        int nextChunk;

        Cursor(EncodedStream stream) {
            this.stream = stream;
        }
    }

    private static final class PlayerState {
        final UUID playerId;
        final ArrayDeque<Cursor> pending = new ArrayDeque<>();
        boolean resetPending;
        long readyAtTick;

        PlayerState(UUID playerId) {
            this.playerId = playerId;
        }
    }

    private final Map<UUID, PlayerState> players = new LinkedHashMap<>();

    /** Uses TextureStreamEncoder + TextureStreamCodec to build bounded header/chunk protocol bodies. */
    public static EncodedStream encode(TextureSource source, long transferId) {
        if (source == null) throw new IllegalArgumentException("TextureSource 不能为空");
        if (transferId <= 0) throw new IllegalArgumentException("transferId 必须为正数");
        TextureStreamEncoder.EncodedStream encoded = TextureStreamEncoder.encode(source, transferId);
        byte[] headerBody = TextureStreamCodec.encodeHeader(encoded.header());
        if (headerBody.length == 0 || headerBody.length > TextureProtocol.MAX_HEADER_BYTES) {
            throw new IllegalArgumentException("高清头包体长度非法：" + headerBody.length);
        }
        List<TextureChunkPacket> packets = encoded.chunks();
        byte[][] chunkBodies = new byte[packets.size()][];
        for (int i = 0; i < packets.size(); i++) {
            byte[] body = TextureStreamCodec.encodeChunk(packets.get(i));
            if (body.length == 0 || body.length > TextureProtocol.MAX_CHUNK_FRAME_BYTES) {
                throw new IllegalArgumentException("高清分块包体长度非法（#" + i + "）：" + body.length);
            }
            chunkBodies[i] = body;
        }
        return new EncodedStream(source.materialId(), source.revision(), headerBody, chunkBodies);
    }

    /** Starts a fresh session (reset first) for a player, optionally staggered by delayTicks. */
    public synchronized void startSession(UUID playerId, long nowTick, int delayTicks, List<EncodedStream> streams) {
        if (playerId == null) return;
        PlayerState state = new PlayerState(playerId);
        state.resetPending = true;
        state.readyAtTick = nowTick + Math.max(0, delayTicks);
        if (streams != null) {
            for (EncodedStream stream : streams) {
                if (stream == null) continue;
                if (state.pending.size() >= MAX_PENDING_STREAMS) break;
                state.pending.addLast(new Cursor(stream));
            }
        }
        players.put(playerId, state);
    }

    /** Enqueues a full stream, replacing any not-yet-completed stream with the same key for this player. */
    public synchronized boolean queueStream(UUID playerId, long nowTick, EncodedStream stream) {
        if (playerId == null || stream == null) return false;
        PlayerState state = players.get(playerId);
        if (state == null) {
            state = new PlayerState(playerId);
            state.readyAtTick = nowTick;
            state.resetPending = false;
            players.put(playerId, state);
        }
        replaceKey(state, stream);
        return true;
    }

    private static void replaceKey(PlayerState state, EncodedStream stream) {
        state.pending.removeIf(cursor -> cursor.stream.key().equals(stream.key()));
        if (state.pending.size() >= MAX_PENDING_STREAMS) state.pending.pollFirst();
        state.pending.addLast(new Cursor(stream));
    }

    public synchronized boolean removePlayer(UUID playerId) {
        return playerId != null && players.remove(playerId) != null;
    }

    public synchronized void clear() {
        players.clear();
    }

    public synchronized int playerCount() {
        return players.size();
    }

    public synchronized boolean hasPlayer(UUID playerId) {
        return playerId != null && players.containsKey(playerId);
    }

    public synchronized int pendingStreams(UUID playerId) {
        PlayerState state = playerId == null ? null : players.get(playerId);
        return state == null ? 0 : state.pending.size();
    }

    /**
     * Drains at most MAX_CHUNKS_PER_TICK chunks and MAX_BYTES_PER_TICK bytes per ready player.
     * A null Sink from the factory means the player is gone and its queue is removed.
     * Any Sink runtime exception drops that player's queue without affecting other players.
     */
    public synchronized void tick(long nowTick, Function<UUID, Sink> sinkFactory) {
        Iterator<Map.Entry<UUID, PlayerState>> iterator = players.entrySet().iterator();
        while (iterator.hasNext()) {
            PlayerState state = iterator.next().getValue();
            if (nowTick < state.readyAtTick) continue;
            Sink sink = sinkFactory.apply(state.playerId);
            if (sink == null) {
                iterator.remove();
                continue;
            }
            boolean abort = false;
            if (state.resetPending) {
                try {
                    sink.reset();
                    state.resetPending = false;
                } catch (RuntimeException error) {
                    abort = true;
                }
            }
            int chunksSent = 0;
            long bytesSent = 0;
            while (!abort && chunksSent < MAX_CHUNKS_PER_TICK && !state.pending.isEmpty()) {
                Cursor cursor = state.pending.peekFirst();
                EncodedStream stream = cursor.stream;
                if (!cursor.headerSent) {
                    if (bytesSent > 0 && bytesSent + stream.headerBody().length > MAX_BYTES_PER_TICK) break;
                    try {
                        sink.header(stream.headerBody());
                    } catch (RuntimeException error) {
                        abort = true;
                        break;
                    }
                    cursor.headerSent = true;
                    bytesSent += stream.headerBody().length;
                }
                while (cursor.nextChunk < stream.chunkBodies().length && chunksSent < MAX_CHUNKS_PER_TICK) {
                    byte[] body = stream.chunkBodies()[cursor.nextChunk];
                    if (chunksSent > 0 && bytesSent + body.length > MAX_BYTES_PER_TICK) break;
                    try {
                        sink.chunk(body);
                    } catch (RuntimeException error) {
                        abort = true;
                        break;
                    }
                    cursor.nextChunk++;
                    chunksSent++;
                    bytesSent += body.length;
                }
                if (abort) break;
                if (cursor.nextChunk >= stream.chunkBodies().length) {
                    state.pending.pollFirst();
                    continue;
                }
                break; // chunk count or byte budget reached for this tick
            }
            if (abort) iterator.remove();
        }
    }
}
