package com.hzy.aidstudio.client.texture;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

/** 测试与基准共用的图像生成、PNG 编码、断言与驱动工具。 */
final class TextureTestSupport {
    static final long KIB = 1024L;
    static final long MIB = 1024L * 1024L;

    private TextureTestSupport() {
    }

    static final class Checks {        int count;

        void ok(boolean condition, String message) {
            count++;
            if (!condition) throw new AssertionError("断言失败：" + message);
        }

        void eq(long expected, long actual, String message) {
            count++;
            if (expected != actual) throw new AssertionError("断言失败：" + message + "（期望 " + expected + "，实际 " + actual + "）");
        }

        void eq(Object expected, Object actual, String message) {
            count++;
            if (expected == null ? actual != null : !expected.equals(actual)) {
                throw new AssertionError("断言失败：" + message + "（期望 " + expected + "，实际 " + actual + "）");
            }
        }

        <T extends Throwable> T throwsError(Class<T> type, TextureError expectedError, Runnable action, String message) {
            count++;
            try {
                action.run();
            } catch (Throwable t) {
                if (!type.isInstance(t)) {
                    throw new AssertionError("断言失败：" + message + "（期望异常类型 " + type.getSimpleName() + "，实际 " + t + "）", t);
                }
                if (expectedError != null && t instanceof TextureProtocolException pe && pe.error() != expectedError) {
                    throw new AssertionError("断言失败：" + message + "（期望错误码 " + expectedError + "，实际 " + pe.error() + "：" + t.getMessage() + "）", t);
                }
                return type.cast(t);
            }
            throw new AssertionError("断言失败：" + message + "（未抛出异常）");
        }
    }

    /** 确定性测试图：渐变 + 少量结构化噪声，保证逐像素可核对且压缩率合理。 */
    static byte[] patternRgba(int size, int seed, boolean partialAlpha) {
        byte[] data = new byte[size * size * 4];
        int mask = size - 1;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int at = (y * size + x) * 4;
                int r = ((x * 255) / Math.max(1, size - 1) + (seed * 17)) & 255;
                int g = ((y * 255) / Math.max(1, size - 1) + (seed * 29)) & 255;
                int b = (((x + y) * 127) / Math.max(1, size - 1) + ((x ^ y ^ seed) & 31)) & 255;
                int a = partialAlpha && ((x + y + seed) % 5 == 0) ? 128 : 255;
                data[at] = (byte) r;
                data[at + 1] = (byte) g;
                data[at + 2] = (byte) b;
                data[at + 3] = (byte) a;
            }
        }
        return data;
    }

    static byte[] patternAlbedo(int size, int seed) {
        return patternRgba(size, seed, true);
    }

    static byte[] patternNormal(int size, int seed) {
        byte[] data = new byte[size * size * 4];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int at = (y * size + x) * 4;
                data[at] = (byte) (128 + ((x + seed) & 7) - 3);
                data[at + 1] = (byte) (128 + ((y + seed) & 7) - 3);
                data[at + 2] = (byte) 255;
                data[at + 3] = (byte) 255;
            }
        }
        return data;
    }

    static byte[] patternPbr(int size, int seed) {
        byte[] data = new byte[size * size * 4];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int at = (y * size + x) * 4;
                data[at] = (byte) (255 - ((x >> 3) & 15));
                data[at + 1] = (byte) (204 + ((y + seed) & 7) % 16);
                data[at + 2] = (byte) ((x + y + seed) % 64 == 0 ? 255 : 0);
                data[at + 3] = (byte) ((x % 64 == 0 && y % 64 == 0) ? 255 : 0);
            }
        }
        return data;
    }

    static TextureSource sourceRawAll(String id, long revision, int size, int seed) {
        return TextureSource.builder(id, revision)
                .raw(TextureChannelType.ALBEDO, size, patternAlbedo(size, seed))
                .raw(TextureChannelType.NORMAL, size, patternNormal(size, seed + 1))
                .raw(TextureChannelType.PBR, size, patternPbr(size, seed + 2))
                .build();
    }

    static TextureSource sourceRawMixed(String id, long revision, int albedoSize, int normalSize, int pbrSize, int seed) {
        TextureSource.Builder b = TextureSource.builder(id, revision);
        if (albedoSize > 0) b.raw(TextureChannelType.ALBEDO, albedoSize, patternAlbedo(albedoSize, seed));
        if (normalSize > 0) b.raw(TextureChannelType.NORMAL, normalSize, patternNormal(normalSize, seed + 1));
        if (pbrSize > 0) b.raw(TextureChannelType.PBR, pbrSize, patternPbr(pbrSize, seed + 2));
        return b.build();
    }

    static byte[] encodePng(byte[] rgba, int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        int[] row = new int[size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int at = (y * size + x) * 4;
                int r = rgba[at] & 255;
                int g = rgba[at + 1] & 255;
                int b = rgba[at + 2] & 255;
                int a = rgba[at + 3] & 255;
                row[x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
            image.setRGB(0, y, size, 1, row, 0, size);
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "png", out)) throw new IllegalStateException("没有 PNG writer");
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static TextureChannelConfig config() {
        return TextureChannelConfig.defaults()
                .withGpuBudgetBytes(64L * MIB)
                .withSliceBytes(256 * (int) KIB)
                .withUploadBytesPerTick(MIB)
                .withMaxSlicesPerTick(8)
                .withTransferTimeoutNanos(10_000_000_000L)
                .withMaxQueuedChunks(1024);
    }

    /** 喂入整条编码流：先头，再逐块 acceptChunk；返回被接受的块数。 */
    static int feed(TextureChannel channel, TextureStreamEncoder.EncodedStream stream) {
        if (!channel.beginTransfer(stream.header())) throw new AssertionError("beginTransfer 被拒绝");
        return feedChunks(channel, stream);
    }

    static int feedChunks(TextureChannel channel, TextureStreamEncoder.EncodedStream stream) {
        int accepted = 0;
        for (TextureChunkPacket chunk : stream.chunks()) {
            if (channel.acceptChunk(chunk)) accepted++;
        }
        return accepted;
    }

    static List<TextureChunkPacket> shuffled(List<TextureChunkPacket> chunks, int seed) {
        List<TextureChunkPacket> copy = new ArrayList<>(chunks);
        Collections.shuffle(copy, new Random(seed));
        return copy;
    }

    /** 反复 tick 直到状态 READY/FAILED/CANCELLED 或达到上限；返回总 tick 数。 */
    static int pumpUntilDone(TextureChannel channel, String materialId, int maxTicks, long advanceNanosPerTick, AtomicLong clock) {
        int ticks = 0;
        while (ticks < maxTicks) {
            TextureProgress p = channel.statusOf(materialId);
            if (p != null && !p.status().inFlight()) break;
            long now = clock == null ? System.nanoTime() : clock.addAndGet(advanceNanosPerTick);
            channel.tickUploads(now);
            ticks++;
        }
        return ticks;
    }

}
