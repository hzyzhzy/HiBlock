package com.hzy.aidstudio;

import com.hzy.aidstudio.client.texture.TextureSource;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-side HD stream coordinator: encodes TextureSource streams into protocol bodies and
 * feeds HdSendQueue per player. Login/reload sessions are staggered after other sync packets;
 * hdput replaces pending streams for that key; hdremove resets viewers and resends the rest.
 */
public final class HdStreamService {
    private static final HdSendQueue QUEUE = new HdSendQueue();
    private static final AtomicLong NEXT_TRANSFER_ID = new AtomicLong(1L);

    private HdStreamService() {
    }

    public static HdSourceStore store(MinecraftServer server) {
        Path root = server.getWorldPath(LevelResource.ROOT).resolve("aidstudio").resolve(HdSourceStore.HD_DIR_NAME);
        return HdSourceStore.getAt(root);
    }

    private static long nextTransferId() {
        long id = NEXT_TRANSFER_ID.getAndIncrement();
        if (id <= 0L) {
            NEXT_TRANSFER_ID.set(2L);
            id = 1L;
        }
        return id;
    }

    public static HdSendQueue.EncodedStream encode(HdSourceStore store, HdSourceStore.Entry entry) {
        try {
            TextureSource source = store.loadSource(entry);
            return HdSendQueue.encode(source, nextTransferId());
        } catch (IOException | RuntimeException error) {
            AIStudio.LOGGER.warn("无法编码高清源 {} r{}：{}", entry.key(), entry.revision(), error.getMessage());
            return null;
        }
    }

    /** Called on login or /reload sync; sends Reset then all current sources after a short stagger. */
    public static void onPlayerSync(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        HdSourceStore store = store(server);
        List<HdSendQueue.EncodedStream> streams = new ArrayList<>();
        for (HdSourceStore.Entry entry : store.entries()) {
            HdSendQueue.EncodedStream stream = encode(store, entry);
            if (stream != null) streams.add(stream);
        }
        QUEUE.startSession(player.getUUID(), server.getTickCount(), HdSendQueue.LOGIN_DELAY_TICKS, streams);
    }

    /** Called after a successful hdput; queues the complete new revision to every online player. */
    public static void onHdPut(MinecraftServer server, HdSourceStore.Entry entry) {
        HdSourceStore store = store(server);
        HdSendQueue.EncodedStream stream = encode(store, entry);
        if (stream == null) return;
        long now = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            QUEUE.queueStream(player.getUUID(), now, stream);
        }
    }

    /** Called after hdremove: resets online clients and resends all remaining sources with fresh transfer ids. */
    public static void onHdRemove(MinecraftServer server, String key) {
        HdSourceStore store = store(server);
        List<HdSendQueue.EncodedStream> remaining = new ArrayList<>();
        for (HdSourceStore.Entry entry : store.entries()) {
            HdSendQueue.EncodedStream stream = encode(store, entry);
            if (stream != null) remaining.add(stream);
        }
        long now = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            QUEUE.startSession(player.getUUID(), now, 0, remaining);
        }
    }

    public static void onPlayerLogout(UUID playerId) {
        QUEUE.removePlayer(playerId);
    }

    public static void onServerStopping() {
        QUEUE.clear();
        NEXT_TRANSFER_ID.set(1L);
        HdSourceStore.clearCache();
    }

    public static void onServerTick(MinecraftServer server) {
        if (server == null) return;
        QUEUE.tick(server.getTickCount(), id -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) return null;
            return new HdSendQueue.Sink() {
                @Override
                public void reset() {
                    try {
                        HdNet.sendReset(player);
                    } catch (RuntimeException error) {
                        warnSend(player, "reset", error);
                        throw error;
                    }
                }

                @Override
                public void header(byte[] body) {
                    try {
                        HdNet.sendHeader(player, body);
                    } catch (RuntimeException error) {
                        warnSend(player, "header", error);
                        throw error;
                    }
                }

                @Override
                public void chunk(byte[] body) {
                    try {
                        HdNet.sendChunk(player, body);
                    } catch (RuntimeException error) {
                        warnSend(player, "chunk", error);
                        throw error;
                    }
                }
            };
        });
    }

    private static void warnSend(ServerPlayer player, String kind, RuntimeException error) {
        AIStudio.LOGGER.warn("向玩家 {} 发送高清流 {} 失败，清理该玩家发送队列：{}", player.getScoreboardName(), kind, error.getMessage());
    }
}
