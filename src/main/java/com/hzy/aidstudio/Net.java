package com.hzy.aidstudio;

import com.hzy.aidstudio.program.ProgramDef;
import com.hzy.aidstudio.program.ProgramLimits;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** Server-to-client definition mirror. No client-only classes are referenced here. */
public final class Net {
    /** v2 adds CapacityS2C; both sides must run the matching build. */
    private static final String PROTOCOL = "2";
    public static final ResourceLocation CHANNEL_ID = new ResourceLocation(AIStudio.MOD_ID, "main");
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder.named(CHANNEL_ID)
            .networkProtocolVersion(() -> PROTOCOL)
            .clientAcceptedVersions(PROTOCOL::equals)
            .serverAcceptedVersions(PROTOCOL::equals)
            .simpleChannel();
    private static int nextMessageId = 0;
    private static boolean registered = false;

    private Net() {
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        CHANNEL.registerMessage(nextMessageId++, ClearDesignsS2C.class,
                ClearDesignsS2C::encode, ClearDesignsS2C::decode, ClearDesignsS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, RemoveDesignS2C.class,
                RemoveDesignS2C::encode, RemoveDesignS2C::decode, RemoveDesignS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, DesignS2C.class,
                DesignS2C::encode, DesignS2C::decode, DesignS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, ProgramS2C.class,
                ProgramS2C::encode, ProgramS2C::decode, ProgramS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, RemoveProgramS2C.class,
                RemoveProgramS2C::encode, RemoveProgramS2C::decode, RemoveProgramS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, ClearProgramsS2C.class,
                ClearProgramsS2C::encode, ClearProgramsS2C::decode, ClearProgramsS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, OpenUiS2C.class,
                OpenUiS2C::encode, OpenUiS2C::decode, OpenUiS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, RefreshUiS2C.class,
                RefreshUiS2C::encode, RefreshUiS2C::decode, RefreshUiS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, CloseUiS2C.class,
                CloseUiS2C::encode, CloseUiS2C::decode, CloseUiS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextMessageId++, UiEventC2S.class,
                UiEventC2S::encode, UiEventC2S::decode, UiEventC2S::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(nextMessageId++, CapacityS2C.class,
                CapacityS2C::encode, CapacityS2C::decode, CapacityS2C::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void syncTo(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        DesignSavedData data = DesignSavedData.get(server);
        PacketDistributor.PacketTarget target = PacketDistributor.PLAYER.with(() -> player);
        CHANNEL.send(target, ClearDesignsS2C.INSTANCE);
        CHANNEL.send(target, new CapacityS2C(data.activeCapacity()));
        for (DesignDef def : data.designs()) CHANNEL.send(target, new DesignS2C(def));
    }

    /** Broadcasts a validated active capacity after a world-side change (currently expansion happens at load/login). */
    public static void broadcastCapacity(int activeCapacity) {
        MaterialSlotPolicy.requireValidCapacity(activeCapacity);
        CHANNEL.send(PacketDistributor.ALL.noArg(), new CapacityS2C(activeCapacity));
    }

    public static void broadcastDesign(DesignDef def) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new DesignS2C(def));
    }

    public static void broadcastRemoveDesign(String id) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new RemoveDesignS2C(id));
    }

    public static void syncProgramsTo(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        ProgramSavedData data = ProgramSavedData.get(server);
        PacketDistributor.PacketTarget target = PacketDistributor.PLAYER.with(() -> player);
        CHANNEL.send(target, ClearProgramsS2C.INSTANCE);
        for (ProgramDef def : data.programs()) CHANNEL.send(target, new ProgramS2C(def.id, def.revision, def.screens));
    }

    public static void broadcastProgram(ProgramDef def) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new ProgramS2C(def.id, def.revision, def.screens));
    }

    public static void broadcastRemoveProgram(String id) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new RemoveProgramS2C(id));
    }

    public static void sendOpenUi(ServerPlayer player, BlockPos pos, String programId, long programRevision, String uiId,
                                  String designId, Map<String, String> state) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenUiS2C(pos, programId, programRevision, uiId, designId, state));
    }

    public static void sendRefreshUi(ServerPlayer player, BlockPos pos, String programId, long programRevision, String uiId, Map<String, String> state) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new RefreshUiS2C(pos, programId, programRevision, uiId, state));
    }

    public static void sendCloseUi(ServerPlayer player, BlockPos pos, String uiId) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new CloseUiS2C(pos, uiId));
    }

    /** Client helper: submit a declarative UI control event; the server validates the open session. */
    public static void sendUiEvent(BlockPos pos, String uiId, String control, String action, String value) {
        CHANNEL.sendToServer(new UiEventC2S(pos, uiId == null ? "" : uiId, control == null ? "" : control,
                action == null ? "" : action, value == null ? "" : value));
    }

    private static void writeMap(FriendlyByteBuf buf, Map<String, String> map) {
        buf.writeVarInt(map.size());
        for (Map.Entry<String, String> entry : map.entrySet()) {
            buf.writeUtf(entry.getKey(), 64);
            buf.writeUtf(entry.getValue(), 1024);
        }
    }

    private static Map<String, String> readStateMap(FriendlyByteBuf buf, int maxEntries, int keyMax, int valueMax) {
        int size = buf.readVarInt();
        if (size < 0 || size > maxEntries) throw new DecoderException("aidstudio 状态映射过大：" + size);
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) out.put(buf.readUtf(keyMax), buf.readUtf(valueMax));
        return out;
    }

    private static final class ClearDesignsS2C {
        static final ClearDesignsS2C INSTANCE = new ClearDesignsS2C();

        void encode(FriendlyByteBuf buf) {
        }

        static ClearDesignsS2C decode(FriendlyByteBuf buf) {
            return INSTANCE;
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(DesignRuntime::clearClientDesignsFromServer);
            ctx.get().setPacketHandled(true);
        }
    }

    private record CapacityS2C(int activeCapacity) {
        void encode(FriendlyByteBuf buf) {
            MaterialSlotPolicy.requireValidCapacity(activeCapacity);
            buf.writeVarInt(activeCapacity);
        }

        static CapacityS2C decode(FriendlyByteBuf buf) {
            int capacity = buf.readVarInt();
            if (!MaterialSlotPolicy.isValidCapacity(capacity)) {
                throw new DecoderException("aidstudio 非法材质槽活跃容量：" + capacity);
            }
            return new CapacityS2C(capacity);
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            int capacity = activeCapacity;
            ctx.get().enqueueWork(() -> DesignRuntime.acceptCapacityFromServer(capacity));
            ctx.get().setPacketHandled(true);
        }
    }

    private record RemoveDesignS2C(String id) {
        void encode(FriendlyByteBuf buf) {
            buf.writeUtf(id, 64);
        }

        static RemoveDesignS2C decode(FriendlyByteBuf buf) {
            return new RemoveDesignS2C(buf.readUtf(64));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            String designId = id;
            ctx.get().enqueueWork(() -> DesignRuntime.removeDesignFromServer(designId));
            ctx.get().setPacketHandled(true);
        }
    }

    private record DesignS2C(DesignDef def) {
        private static final int MAX_STRING_BYTES = 131072;

        void encode(FriendlyByteBuf buf) {
            buf.writeUtf(def.id, 64);
            buf.writeUtf(def.label, 256);
            buf.writeBoolean(def.kind == DesignDef.Kind.OBJECT);
            buf.writeVarInt(def.grid);
            buf.writeVarInt(def.width);
            buf.writeVarInt(def.height);
            buf.writeVarInt(def.depth);
            buf.writeVarInt(def.materialCount);
            buf.writeByteArray(def.rgba);
            buf.writeByteArray(def.normals);
            buf.writeByteArray(def.pbrs);
            buf.writeByteArray(def.cells);
            buf.writeUtf(def.reason, MAX_STRING_BYTES);
            DesignDef.Interaction interaction = def.interaction;
            buf.writeBoolean(interaction != null);
            if (interaction != null) {
                buf.writeBoolean(interaction.message() != null);
                if (interaction.message() != null) buf.writeUtf(interaction.message(), MAX_STRING_BYTES);
                buf.writeBoolean(interaction.sound() != null);
                if (interaction.sound() != null) buf.writeUtf(interaction.sound(), MAX_STRING_BYTES);
                buf.writeFloat(interaction.volume());
                buf.writeFloat(interaction.pitch());
            }
            buf.writeLong(def.revision);
        }

        static DesignS2C decode(FriendlyByteBuf buf) {
            String id = buf.readUtf(64);
            String label = buf.readUtf(256);
            boolean object = buf.readBoolean();
            int grid = buf.readVarInt();
            int width = buf.readVarInt();
            int height = buf.readVarInt();
            int depth = buf.readVarInt();
            int materials = buf.readVarInt();
            byte[] rgba = buf.readByteArray(DesignDef.MAX_MATERIALS * DesignDef.TEXTURE_BYTES);
            byte[] normals = buf.readByteArray(DesignDef.MAX_MATERIALS * DesignDef.TEXTURE_BYTES);
            byte[] pbrs = buf.readByteArray(DesignDef.MAX_MATERIALS * DesignDef.TEXTURE_BYTES);
            byte[] cells = buf.readByteArray(DesignDef.MAX_SAMPLES);
            String reason = buf.readUtf(MAX_STRING_BYTES);
            DesignDef.Interaction interaction = null;
            if (buf.readBoolean()) {
                String message = buf.readBoolean() ? buf.readUtf(MAX_STRING_BYTES) : null;
                String sound = buf.readBoolean() ? buf.readUtf(MAX_STRING_BYTES) : null;
                float volume = buf.readFloat();
                float pitch = buf.readFloat();
                interaction = new DesignDef.Interaction(message, sound, volume, pitch);
            }
            long revision = buf.readLong();
            DesignDef def = new DesignDef(id, label, object ? DesignDef.Kind.OBJECT : DesignDef.Kind.MATERIAL,
                    grid, width, height, depth, materials, rgba, normals, pbrs, cells, reason, interaction, revision);
            return new DesignS2C(def);
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            DesignDef received = def;
            ctx.get().enqueueWork(() -> DesignRuntime.acceptDesignFromServer(received));
            ctx.get().setPacketHandled(true);
        }
    }

    // ---------- interaction program screens & UI packets ----------

    private record ProgramS2C(String programId, long revision, Map<String, String> screens) {
        void encode(FriendlyByteBuf buf) {
            buf.writeUtf(programId, 64);
            buf.writeLong(revision);
            buf.writeVarInt(screens.size());
            for (Map.Entry<String, String> entry : screens.entrySet()) {
                buf.writeUtf(entry.getKey(), 64);
                buf.writeUtf(entry.getValue(), 8192);
            }
        }

        static ProgramS2C decode(FriendlyByteBuf buf) {
            String id = buf.readUtf(64);
            long revision = buf.readLong();
            int size = buf.readVarInt();
            if (size < 0 || size > ProgramLimits.MAX_SCREENS) throw new DecoderException("aidstudio 程序屏幕数越界：" + size);
            Map<String, String> screens = new LinkedHashMap<>();
            for (int i = 0; i < size; i++) screens.put(buf.readUtf(64), buf.readUtf(8192));
            return new ProgramS2C(id, revision, screens);
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            String id = programId;
            long rev = revision;
            Map<String, String> data = screens;
            ctx.get().enqueueWork(() -> ProgramUiBus.acceptProgramFromServer(id, rev, data));
            ctx.get().setPacketHandled(true);
        }
    }

    private record RemoveProgramS2C(String id) {
        void encode(FriendlyByteBuf buf) {
            buf.writeUtf(id, 64);
        }

        static RemoveProgramS2C decode(FriendlyByteBuf buf) {
            return new RemoveProgramS2C(buf.readUtf(64));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            String programId = id;
            ctx.get().enqueueWork(() -> ProgramUiBus.removeProgramFromServer(programId));
            ctx.get().setPacketHandled(true);
        }
    }

    private static final class ClearProgramsS2C {
        static final ClearProgramsS2C INSTANCE = new ClearProgramsS2C();

        void encode(FriendlyByteBuf buf) {
        }

        static ClearProgramsS2C decode(FriendlyByteBuf buf) {
            return INSTANCE;
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(ProgramUiBus::clearProgramsFromServer);
            ctx.get().setPacketHandled(true);
        }
    }

    private record OpenUiS2C(BlockPos pos, String programId, long programRevision, String uiId, String designId, Map<String, String> state) {
        void encode(FriendlyByteBuf buf) {
            buf.writeBlockPos(pos);
            buf.writeUtf(programId, 64);
            buf.writeLong(programRevision);
            buf.writeUtf(uiId, 64);
            buf.writeUtf(designId, 64);
            writeMap(buf, state);
        }

        static OpenUiS2C decode(FriendlyByteBuf buf) {
            return new OpenUiS2C(buf.readBlockPos(), buf.readUtf(64), buf.readLong(), buf.readUtf(64), buf.readUtf(64),
                    readStateMap(buf, ProgramLimits.MAX_VARS, 32, 1024));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            OpenUiS2C ui = this;
            ctx.get().enqueueWork(() -> ProgramUiBus.openLocal(new ProgramUiBus.Open(ui.pos, ui.programId, ui.programRevision, ui.uiId, ui.designId, ui.state)));
            ctx.get().setPacketHandled(true);
        }
    }

    private record RefreshUiS2C(BlockPos pos, String programId, long programRevision, String uiId, Map<String, String> state) {
        void encode(FriendlyByteBuf buf) {
            buf.writeBlockPos(pos);
            buf.writeUtf(programId, 64);
            buf.writeLong(programRevision);
            buf.writeUtf(uiId, 64);
            writeMap(buf, state);
        }

        static RefreshUiS2C decode(FriendlyByteBuf buf) {
            return new RefreshUiS2C(buf.readBlockPos(), buf.readUtf(64), buf.readLong(), buf.readUtf(64),
                    readStateMap(buf, ProgramLimits.MAX_VARS, 32, 1024));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            RefreshUiS2C ui = this;
            ctx.get().enqueueWork(() -> ProgramUiBus.refreshLocal(new ProgramUiBus.Refresh(ui.pos, ui.programId, ui.programRevision, ui.uiId, ui.state)));
            ctx.get().setPacketHandled(true);
        }
    }

    private record CloseUiS2C(BlockPos pos, String uiId) {
        void encode(FriendlyByteBuf buf) {
            buf.writeBlockPos(pos);
            buf.writeUtf(uiId, 64);
        }

        static CloseUiS2C decode(FriendlyByteBuf buf) {
            return new CloseUiS2C(buf.readBlockPos(), buf.readUtf(64));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            CloseUiS2C ui = this;
            ctx.get().enqueueWork(() -> ProgramUiBus.closeLocal(new ProgramUiBus.Close(ui.pos, ui.uiId)));
            ctx.get().setPacketHandled(true);
        }
    }

    private record UiEventC2S(BlockPos pos, String uiId, String control, String action, String value) {
        void encode(FriendlyByteBuf buf) {
            buf.writeBlockPos(pos);
            buf.writeUtf(uiId, 64);
            buf.writeUtf(control, 128);
            buf.writeUtf(action, 64);
            buf.writeUtf(value, 1024);
        }

        static UiEventC2S decode(FriendlyByteBuf buf) {
            return new UiEventC2S(buf.readBlockPos(), buf.readUtf(64), buf.readUtf(128), buf.readUtf(64), buf.readUtf(1024));
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context context = ctx.get();
            UiEventC2S event = this;
            context.enqueueWork(() -> {
                ServerPlayer sender = context.getSender();
                if (sender != null) ProgramRuntime.handleUiEvent(sender, event.pos, event.uiId, event.control, event.action, event.value);
            });
            context.setPacketHandled(true);
        }
    }
}
