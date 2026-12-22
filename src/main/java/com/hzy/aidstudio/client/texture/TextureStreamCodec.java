package com.hzy.aidstudio.client.texture;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 独立于 Minecraft 的线格式编解码，便于单测以及主代理在 FriendlyByteBuf 里用 byte[] 收发。
 *
 * <p>头包体：version(u8) transferId(i64) keyLen(u16)+UTF8 key revision(i64) mask(u8)
 * chunkRawBytes(i32)，然后按 ALBEDO/NORMAL/PBR 顺序为每个已声明通道写 encoding(u8) size(i32) payloadBytes(i32)。
 * 分块包体：transferId(i64) channel(u8) chunkIndex(i32) compressedLen(i32) payload。
 * 帧 = 4 字节大端长度 + 包体。整数一律大端。
 */
public final class TextureStreamCodec {
    private TextureStreamCodec() {
    }

    public static byte[] encodeHeader(TextureTransferHeader header) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(96);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(header.protocolVersion());
            out.writeLong(header.transferId());
            byte[] key = header.materialId().getBytes(StandardCharsets.UTF_8);
            out.writeShort(key.length);
            out.write(key);
            out.writeLong(header.revision());
            out.writeByte(header.channelMask());
            out.writeInt(header.chunkRawBytes());
            for (TextureChannelType type : TextureChannelType.declared(header.channelMask())) {
                ChannelSpec spec = header.spec(type);
                out.writeByte(spec.encoding().wireId());
                out.writeInt(spec.size());
                out.writeInt(spec.payloadBytes());
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static TextureTransferHeader decodeHeader(byte[] body) {
        if (body == null || body.length < 25 || body.length > TextureProtocol.MAX_HEADER_BYTES) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "头包体长度非法");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            int version = in.readUnsignedByte();
            long transferId = in.readLong();
            int keyLen = in.readUnsignedShort();
            if (keyLen < 1 || keyLen > TextureProtocol.MAX_MATERIAL_KEY_LENGTH * 4) {
                throw new TextureProtocolException(TextureError.PROTOCOL, "材质键长度非法 " + keyLen);
            }
            byte[] key = new byte[keyLen];
            in.readFully(key);
            String materialId = new String(key, StandardCharsets.UTF_8);
            long revision = in.readLong();
            int mask = in.readUnsignedByte();
            if (mask < 1 || mask > 7) {
                throw new TextureProtocolException(TextureError.PROTOCOL, "channelMask 非法 " + mask);
            }
            int chunkRawBytes = in.readInt();
            ChannelSpec[] specs = new ChannelSpec[3];
            for (TextureChannelType type : TextureChannelType.declared(mask)) {
                int encodingId = in.readUnsignedByte();
                int size = in.readInt();
                int payloadBytes = in.readInt();
                TextureEncoding encoding = TextureEncoding.fromWire(encodingId);
                specs[type.ordinal()] = new ChannelSpec(size, encoding, payloadBytes);
            }
            if (in.available() != 0) {
                throw new TextureProtocolException(TextureError.PROTOCOL, "头包体含多余字节");
            }
            return new TextureTransferHeader(version, transferId, materialId, revision, mask, chunkRawBytes,
                    specs[0], specs[1], specs[2]);
        } catch (EOFException e) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "头包体被截断", e);
        } catch (IOException e) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "读取头包体失败", e);
        }
    }

    public static byte[] encodeChunk(TextureChunkPacket packet) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(24 + packet.payload().length);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeLong(packet.transferId());
            out.writeByte(packet.channel().protocolIndex());
            out.writeInt(packet.chunkIndex());
            out.writeInt(packet.payload().length);
            out.write(packet.payload());
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static TextureChunkPacket decodeChunk(byte[] body) {
        if (body == null || body.length < 17 + 1 || body.length > TextureProtocol.MAX_CHUNK_FRAME_BYTES) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "分块包体长度非法");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            long transferId = in.readLong();
            TextureChannelType channel = TextureChannelType.byOrdinal(in.readUnsignedByte());
            int chunkIndex = in.readInt();
            int length = in.readInt();
            if (length <= 0 || length > TextureProtocol.MAX_COMPRESSED_CHUNK_BYTES || length != in.available()) {
                throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "分块载荷长度非法 " + length);
            }
            byte[] payload = new byte[length];
            in.readFully(payload);
            return new TextureChunkPacket(transferId, channel, chunkIndex, payload);
        } catch (EOFException e) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "分块包体被截断", e);
        } catch (IOException e) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "读取分块包体失败", e);
        }
    }

    /** 加 4 字节长度前缀，适合直接投进管道。 */
    public static byte[] frame(byte[] body) {
        byte[] out = new byte[body.length + 4];
        out[0] = (byte) (body.length >>> 24);
        out[1] = (byte) (body.length >>> 16);
        out[2] = (byte) (body.length >>> 8);
        out[3] = (byte) body.length;
        System.arraycopy(body, 0, out, 4, body.length);
        return out;
    }

    public static byte[] unframe(byte[] frame, int maxBodyBytes) {
        if (frame == null || frame.length < 4) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "帧过短");
        }
        int length = ((frame[0] & 255) << 24) | ((frame[1] & 255) << 16) | ((frame[2] & 255) << 8) | (frame[3] & 255);
        if (length < 0 || length > maxBodyBytes || length != frame.length - 4) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "帧长度非法 " + length);
        }
        byte[] body = new byte[length];
        System.arraycopy(frame, 4, body, 0, length);
        return body;
    }
}
