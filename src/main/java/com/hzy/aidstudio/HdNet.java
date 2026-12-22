package com.hzy.aidstudio;

import com.hzy.aidstudio.client.texture.TextureNetworkBridge;
import com.hzy.aidstudio.client.texture.TextureProtocol;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Dedicated S2C channel for high-definition texture stream bodies. Uses the same header/chunk
 * byte format as TextureStreamCodec; HD data never rides inside DesignS2C or the main channel.
 */
public final class HdNet {
    public static final String PROTOCOL = "1";
    public static final ResourceLocation CHANNEL_NAME = new ResourceLocation(AIStudio.MOD_ID, "texture");
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder.named(CHANNEL_NAME)
            .networkProtocolVersion(() -> PROTOCOL)
            .clientAcceptedVersions(PROTOCOL::equals)
            .serverAcceptedVersions(PROTOCOL::equals)
            .simpleChannel();
    private static int nextMessageId = 0;
    private static boolean registered = false;

    private HdNet() {
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        CHANNEL.registerMessage(nextMessageId++, ResetS2C.class,
                ResetS2C::encode, ResetS2C::decode, ResetS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, HeaderS2C.class,
                HeaderS2C::encode, HeaderS2C::decode, HeaderS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, ChunkS2C.class,
                ChunkS2C::encode, ChunkS2C::decode, ChunkS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void sendReset(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), ResetS2C.INSTANCE);
    }

    public static void sendHeader(ServerPlayer player, byte[] body) {
        checkLength(body, TextureProtocol.MAX_HEADER_BYTES, "头");
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new HeaderS2C(body));
    }

    public static void sendChunk(ServerPlayer player, byte[] body) {
        checkLength(body, TextureProtocol.MAX_CHUNK_FRAME_BYTES, "分块");
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new ChunkS2C(body));
    }

    private static void checkLength(byte[] body, int max, String kind) {
        if (body == null || body.length == 0 || body.length > max) {
            throw new IllegalArgumentException("高清" + kind + "包体长度非法：" + (body == null ? 0 : body.length) + "（允许 1.." + max + "）");
        }
    }

    private static byte[] readBody(FriendlyByteBuf buf, int max, String kind) {
        byte[] body = buf.readByteArray(max);
        if (body == null || body.length == 0 || body.length > max) {
            throw new DecoderException("高清" + kind + "包体长度非法：" + (body == null ? 0 : body.length));
        }
        return body;
    }

    private static final class ResetS2C {
        static final ResetS2C INSTANCE = new ResetS2C();

        void encode(FriendlyByteBuf buf) {
        }

        static ResetS2C decode(FriendlyByteBuf buf) {
            return INSTANCE;
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                TextureNetworkBridge.reset();
            }));
            ctx.get().setPacketHandled(true);
        }
    }

    private record HeaderS2C(byte[] body) {
        void encode(FriendlyByteBuf buf) {
            checkLength(body, TextureProtocol.MAX_HEADER_BYTES, "头");
            buf.writeByteArray(body);
        }

        static HeaderS2C decode(FriendlyByteBuf buf) {
            return new HeaderS2C(readBody(buf, TextureProtocol.MAX_HEADER_BYTES, "头"));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            byte[] payload = body;
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                TextureNetworkBridge.header(payload);
            }));
            ctx.get().setPacketHandled(true);
        }
    }

    private record ChunkS2C(byte[] body) {
        void encode(FriendlyByteBuf buf) {
            checkLength(body, TextureProtocol.MAX_CHUNK_FRAME_BYTES, "分块");
            buf.writeByteArray(body);
        }

        static ChunkS2C decode(FriendlyByteBuf buf) {
            return new ChunkS2C(readBody(buf, TextureProtocol.MAX_CHUNK_FRAME_BYTES, "分块"));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            byte[] payload = body;
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                TextureNetworkBridge.chunk(payload);
            }));
            ctx.get().setPacketHandled(true);
        }
    }
}
