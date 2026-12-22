package com.hzy.aidstudio;

import com.hzy.aidstudio.client.texture.TextureChannelType;
import com.hzy.aidstudio.client.texture.TextureChunkPacket;
import com.hzy.aidstudio.client.texture.TextureProtocol;
import com.hzy.aidstudio.client.texture.TextureSource;
import com.hzy.aidstudio.client.texture.TextureStreamCodec;
import com.hzy.aidstudio.client.texture.TextureStreamEncoder;
import com.hzy.aidstudio.client.texture.TextureTransferHeader;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** Pure-JVM checks for t14 HD source storage, PNG validation, protocol encoding and per-player send queue. */
public final class HdStreamTest {
    private static int total = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        total++;
        if (condition) System.out.println("PASS " + name);
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void checkIllegal(String name, String expectedPart, ThrowingRunnable action) {
        try {
            action.run();
            check(name, false);
        } catch (IllegalArgumentException expected) {
            check(name, expected.getMessage() != null && expected.getMessage().contains(expectedPart));
        } catch (Exception wrong) {
            System.out.println("  wrong exception: " + wrong);
            check(name, false);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    public static void main(String[] args) {
        try {
            testStoreValidationPersistenceAndCap();
            testEncodingRoundTrip();
            testQueueBudgetAndLifecycle();
        } catch (Throwable error) {
            error.printStackTrace();
            failed++;
            total++;
        }
        System.out.println("SUMMARY total=" + total + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static Path tempDir(String prefix) throws IOException {
        return Files.createTempDirectory(prefix);
    }

    private static void writePng(Path path, int width, int height, int argb) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, (x == 0 && y == 0) ? argb : (argb ^ ((x & 1) == 0 ? 0 : 0x00010101)));
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", bytes)) throw new IOException("no PNG writer");
        Files.write(path, bytes.toByteArray());
    }

    /** Same PNG chunks with patched IHDR width/height and a recomputed IHDR CRC (for out-of-range dimension tests). */
    private static byte[] withPngDimensions(byte[] png, int width, int height) {
        byte[] out = png.clone();
        writeInt(out, 16, width);
        writeInt(out, 20, height);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(out, 12, 17); // "IHDR" + 13 data bytes
        long value = crc.getValue();
        out[29] = (byte) (value >>> 24);
        out[30] = (byte) (value >>> 16);
        out[31] = (byte) (value >>> 8);
        out[32] = (byte) value;
        return out;
    }

    private static void writeInt(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    private static void testStoreValidationPersistenceAndCap() throws Exception {
        Path root = tempDir("aidstudio-hd-store");
        try {
            writePng(root.resolve("albedo64.png"), 64, 64, 0xFF804020);
            writePng(root.resolve("normal64.png"), 64, 64, 0xFF8080FF);
            writePng(root.resolve("pbr64.png"), 64, 64, 0xFFFF8C14);
            writePng(root.resolve("albedo256.png"), 256, 256, 0xFF557799);
            writePng(root.resolve("normal512.png"), 512, 512, 0xFF8080FF);
            writePng(root.resolve("pbr1024.png"), 1024, 1024, 0xFFFF0000);
            writePng(root.resolve("rect.png"), 64, 32, 0xFFFFFFFF);
            Files.writeString(root.resolve("not_png.png"), "this is not a png");
            byte[] valid = Files.readAllBytes(root.resolve("albedo64.png"));
            Files.write(root.resolve("bad16.png"), withPngDimensions(valid, 16, 16));
            Files.write(root.resolve("bad0.png"), withPngDimensions(valid, 0, 0));
            Files.write(root.resolve("bad1025.png"), withPngDimensions(valid, 1025, 1025));
            Files.write(root.resolve("bad2048.png"), withPngDimensions(valid, 2048, 2048));
            byte[] badCrc = valid.clone();
            badCrc[41] ^= 0x5A; // first byte of IDAT data (signature 8 + IHDR 25 + length/type 8)
            Files.write(root.resolve("bad_crc.png"), badCrc);
            byte[] trailing = new byte[valid.length + 1];
            System.arraycopy(valid, 0, trailing, 0, valid.length);
            Files.write(root.resolve("trailing.png"), trailing);
            Files.write(root.resolve("oversize.png"), new byte[TextureProtocol.MAX_PNG_PAYLOAD_BYTES + 1]);
            Files.writeString(root.resolve("albedo.txt"), "not png extension");

            HdSourceStore store = new HdSourceStore(root);
            check("empty directory lists no HD sources", store.entries().isEmpty() && store.totalVramBytes() == 0L);
            check("valid keys include material_N, designId#i and paths; unsafe keys rejected",
                    HdSourceStore.isValidKey("material_0") && HdSourceStore.isValidKey("desk_3#0")
                            && HdSourceStore.isValidKey("blocks/clay") && !HdSourceStore.isValidKey("../evil")
                            && !HdSourceStore.isValidKey(".hidden") && !HdSourceStore.isValidKey("/root")
                            && !HdSourceStore.isValidKey("has space") && !HdSourceStore.isValidKey("")

            );
            check("input filename whitelist rejects paths/traversal/uppercase extension",
                    HdSourceStore.isValidInputFile("albedo64.png") && !HdSourceStore.isValidInputFile("../albedo64.png")
                            && !HdSourceStore.isValidInputFile("dir/albedo64.png") && !HdSourceStore.isValidInputFile("albedo64.PNG")
                            && !HdSourceStore.isValidInputFile(".hidden.png") && !HdSourceStore.isValidInputFile("a..png"));

            HdSourceStore.Entry first = store.put("material_0", "albedo64.png", "normal64.png", "pbr64.png");
            check("first put revision 1 with three 64px channels", first.revision() == 1 && first.albedoSize() == 64 && first.normalSize() == 64 && first.pbrSize() == 64);
            check("VRAM estimate is three RGBA8 maps", first.vramBytes() == 3L * 64 * 64 * 4);
            check("put persisted manifest and managed files", Files.isRegularFile(root.resolve("manifest.json"))
                    && Files.isRegularFile(root.resolve("sources").resolve(sha("material_0")).resolve("r1").resolve("albedo.png")));

            HdSourceStore.Entry mixed = store.put("desk_3#0", "albedo256.png", "normal512.png", "pbr1024.png");
            long mixedVram = 256L * 256 * 4 + 512L * 512 * 4 + 1024L * 1024 * 4;
            check("channels may use independent 256/512/1024 sizes", mixed.revision() == 1 && mixed.albedoSize() == 256 && mixed.normalSize() == 512 && mixed.pbrSize() == 1024 && mixed.vramBytes() == mixedVram);
            HdSourceStore.Entry pathKey = store.put("blocks/clay", "albedo64.png", "normal64.png", "pbr64.png");
            check("key with slash stored via hashed directory", pathKey.revision() == 1 && Files.isDirectory(root.resolve("sources").resolve(sha("blocks/clay")).resolve("r1")));
            long totalAfterThree = first.vramBytes() + mixedVram + pathKey.vramBytes();
            check("global VRAM total sums all keys", store.totalVramBytes() == totalAfterThree);

            HdSourceStore reloaded = new HdSourceStore(root);
            check("manifest reload restores entries and sizes", reloaded.entries().size() == 3 && reloaded.get("material_0") != null
                    && reloaded.get("desk_3#0").albedoSize() == 256 && reloaded.get("desk_3#0").pbrSize() == 1024
                    && reloaded.totalVramBytes() == totalAfterThree);
            TextureSource loadedSource = reloaded.loadSource(reloaded.get("desk_3#0"));
            check("loadSource builds full three-channel TextureSource", loadedSource.materialId().equals("desk_3#0") && loadedSource.revision() == 1
                    && loadedSource.channelMask() == 7 && loadedSource.spec(TextureChannelType.ALBEDO).size() == 256
                    && loadedSource.spec(TextureChannelType.NORMAL).size() == 512 && loadedSource.spec(TextureChannelType.PBR).size() == 1024);

            HdSourceStore.Entry second = store.put("material_0", "albedo256.png", "normal64.png", "pbr64.png");
            long newMaterialVram = 256L * 256 * 4 + 2L * 64 * 64 * 4;
            check("re-put increments revision and replaces geometry/bytes", second.revision() == 2 && second.albedoSize() == 256 && second.normalSize() == 64 && second.pbrSize() == 64);
            check("replacing key does not double-count VRAM", store.totalVramBytes() == mixedVram + pathKey.vramBytes() + newMaterialVram);
            check("old revision directory removed after successful replacement", !Files.exists(root.resolve("sources").resolve(sha("material_0")).resolve("r1"))
                    && Files.isDirectory(root.resolve("sources").resolve(sha("material_0")).resolve("r2")));

            // Every negative put must leave the material_0 entry at revision 2 and total unchanged.
            long totalBeforeBad = store.totalVramBytes();
            checkIllegal("missing server file rejected", "找不到", () -> store.put("material_0", "missing.png", "normal64.png", "pbr64.png"));
            checkIllegal("traversal input filename rejected", "文件名非法", () -> store.put("material_0", "../albedo256.png", "normal64.png", "pbr64.png"));
            checkIllegal("absolute-like path rejected", "文件名非法", () -> store.put("material_0", "/albedo256.png", "normal64.png", "pbr64.png"));
            checkIllegal("non-png extension rejected", "文件名非法", () -> store.put("material_0", "albedo.txt", "normal64.png", "pbr64.png"));
            checkIllegal("invalid key rejected", "非法高清 key", () -> store.put("../evil", "albedo64.png", "normal64.png", "pbr64.png"));
            checkIllegal("non PNG bytes rejected", "有效 PNG", () -> store.put("material_0", "not_png.png", "normal64.png", "pbr64.png"));
            checkIllegal("16x16 rejected (below HD range; stays default 16x16)", "17..1024", () -> store.put("material_0", "bad16.png", "normal64.png", "pbr64.png"));
            checkIllegal("0x0 rejected", "17..1024", () -> store.put("material_0", "bad0.png", "normal64.png", "pbr64.png"));
            checkIllegal("1025x1025 rejected", "17..1024", () -> store.put("material_0", "bad1025.png", "normal64.png", "pbr64.png"));
            checkIllegal("2048x2048 rejected", "17..1024", () -> store.put("material_0", "bad2048.png", "normal64.png", "pbr64.png"));
            checkIllegal("rectangular PNG rejected", "尺寸须为", () -> store.put("material_0", "rect.png", "normal64.png", "pbr64.png"));
            checkIllegal("bad chunk CRC rejected", "CRC", () -> store.put("material_0", "bad_crc.png", "normal64.png", "pbr64.png"));
            checkIllegal("trailing bytes rejected", "多余字节", () -> store.put("material_0", "trailing.png", "normal64.png", "pbr64.png"));
            checkIllegal("file over 8 MiB rejected before decode", "大小非法", () -> store.put("material_0", "oversize.png", "normal64.png", "pbr64.png"));
            checkIllegal("invalid normal file rolls back whole put", "文件名非法", () -> store.put("material_0", "albedo64.png", "bad normal.png", "pbr64.png"));
            check("failed puts never bump revision or VRAM", store.get("material_0").revision() == 2 && store.totalVramBytes() == totalBeforeBad
                    && !Files.exists(root.resolve("sources").resolve(sha("material_0")).resolve("r3")));

            HdSourceStore.Entry reloaded2 = new HdSourceStore(root).get("material_0");
            check("manifest reflects revision 2", reloaded2 != null && reloaded2.revision() == 2 && reloaded2.albedoSize() == 256);
            check("remove deletes entry and managed dir", store.remove("material_0") && store.get("material_0") == null
                    && !Files.exists(root.resolve("sources").resolve(sha("material_0"))) && !store.remove("material_0"));
            HdSourceStore afterRemove = new HdSourceStore(root);
            check("remove persisted in manifest", afterRemove.get("material_0") == null && afterRemove.entries().size() == 2
                    && afterRemove.totalVramBytes() == mixedVram + pathKey.vramBytes());

            // HD accepts any square integer size 17..1024 (including non-powers of two and odd sizes);
            // each channel size is independent. 16 and below stay on the default 16x16 path.
            Path rangeRoot = tempDir("aidstudio-hd-range");
            try {
                writePng(rangeRoot.resolve("good32.png"), 32, 32, 0xFF225588);
                writePng(rangeRoot.resolve("good100.png"), 100, 100, 0xFF774422);
                writePng(rangeRoot.resolve("good384.png"), 384, 384, 0xFF2468AC);
                HdSourceStore range = new HdSourceStore(rangeRoot);
                HdSourceStore.Entry e32 = range.put("nonpow_32", "good32.png", "good32.png", "good32.png");
                check("32x32 HD accepted under 17..1024 rule", e32.revision() == 1 && e32.albedoSize() == 32
                        && e32.normalSize() == 32 && e32.pbrSize() == 32 && e32.vramBytes() == 3L * 32 * 32 * 4);
                HdSourceStore.Entry e100 = range.put("nonpow_100", "good100.png", "good100.png", "good100.png");
                check("non-power 100x100 accepted", e100.albedoSize() == 100 && e100.normalSize() == 100
                        && e100.pbrSize() == 100 && e100.vramBytes() == 3L * 100 * 100 * 4);
                HdSourceStore.Entry e384 = range.put("nonpow_384", "good384.png", "good384.png", "good384.png");
                check("non-power 384x384 accepted", e384.albedoSize() == 384 && e384.normalSize() == 384
                        && e384.pbrSize() == 384 && e384.vramBytes() == 3L * 384 * 384 * 4);
                HdSourceStore.Entry mixedNp = range.put("nonpow_mixed", "good100.png", "good32.png", "good384.png");
                long mixedNpVram = (100L * 100 + 32L * 32 + 384L * 384) * 4;
                check("mixed non-power channels 100/32/384 accepted with general VRAM formula",
                        mixedNp.albedoSize() == 100 && mixedNp.normalSize() == 32 && mixedNp.pbrSize() == 384
                                && mixedNp.vramBytes() == mixedNpVram);
                check("range keys total VRAM is sum of per-channel sizes squared",
                        range.totalVramBytes() == 3L * 32 * 32 * 4 + 3L * 100 * 100 * 4 + 3L * 384 * 384 * 4 + mixedNpVram);
                HdSourceStore rangeReloaded = new HdSourceStore(rangeRoot);
                check("non-power entries persist via manifest reload", rangeReloaded.entries().size() == 4
                        && rangeReloaded.get("nonpow_384").pbrSize() == 384 && rangeReloaded.get("nonpow_mixed").normalSize() == 32);
                TextureSource rangeSource = rangeReloaded.loadSource(rangeReloaded.get("nonpow_384"));
                check("non-power 384 Entry builds TextureSource", rangeSource.channelMask() == 7
                        && rangeSource.spec(TextureChannelType.ALBEDO).size() == 384);
            } finally {
                deleteTree(rangeRoot);
            }

            // Global 64 MiB VRAM cap using 1024 three-channel sources (12 MiB each).
            Path capRoot = tempDir("aidstudio-hd-cap");
            try {
                writePng(capRoot.resolve("solid1024.png"), 1024, 1024, 0xFF00FF00);
                HdSourceStore cap = new HdSourceStore(capRoot);
                for (int i = 0; i < 5; i++) {
                    HdSourceStore.Entry entry = cap.put("cap_" + i, "solid1024.png", "solid1024.png", "solid1024.png");
                    check("cap key " + i + " uses 12 MiB", entry.vramBytes() == 12L * 1024 * 1024);
                }
                check("five 1024 three-map keys total 60 MiB", cap.totalVramBytes() == 60L * 1024 * 1024);
                checkIllegal("sixth 1024 source exceeds 64 MiB cap", "总显存估算超限", () -> cap.put("cap_5", "solid1024.png", "solid1024.png", "solid1024.png"));
                check("rejected source not stored and total unchanged", cap.get("cap_5") == null && cap.totalVramBytes() == 60L * 1024 * 1024);
                HdSourceStore.Entry replaced = cap.put("cap_0", "solid1024.png", "solid1024.png", "solid1024.png");
                check("replacing existing key at cap allowed (old VRAM excluded)", replaced.revision() == 2 && cap.totalVramBytes() == 60L * 1024 * 1024);
            } finally {
                deleteTree(capRoot);
            }
        } finally {
            deleteTree(root);
        }
    }

    private static String sha(String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) out.append(String.format("%02x", b));
            return out.toString();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static void testEncodingRoundTrip() throws Exception {
        Path root = tempDir("aidstudio-hd-encode");
        try {
            writePng(root.resolve("albedo.png"), 64, 64, 0xFF336699);
            writePng(root.resolve("normal.png"), 64, 64, 0xFF8080FF);
            writePng(root.resolve("pbr.png"), 64, 64, 0xFFCC8822);
            HdSourceStore store = new HdSourceStore(root);
            HdSourceStore.Entry entry = store.put("material_0", "albedo.png", "normal.png", "pbr.png");
            TextureSource source = store.loadSource(entry);
            HdSendQueue.EncodedStream encoded = HdSendQueue.encode(source, 4242L);
            byte[] headerBody = encoded.headerBody();
            check("encoded header body within MAX_HEADER_BYTES and decodes", headerBody.length >= 25 && headerBody.length <= TextureProtocol.MAX_HEADER_BYTES
                    && TextureStreamCodec.decodeHeader(headerBody).transferId() == 4242L);
            TextureTransferHeader header = TextureStreamCodec.decodeHeader(headerBody);
            check("decoded header carries key/revision/mask and three chunks", header.materialId().equals("material_0") && header.revision() == 1
                    && header.channelMask() == 7 && header.chunkRawBytes() == TextureProtocol.DEFAULT_CHUNK_RAW_BYTES && header.totalChunks() == 3);
            check("encoded chunk bodies match header totalChunks", encoded.chunkBodies().length == header.totalChunks());
            byte[][] expected = {
                    Files.readAllBytes(root.resolve("albedo.png")),
                    Files.readAllBytes(root.resolve("normal.png")),
                    Files.readAllBytes(root.resolve("pbr.png"))
            };
            TextureChannelType[] order = {TextureChannelType.ALBEDO, TextureChannelType.NORMAL, TextureChannelType.PBR};
            boolean allOk = encoded.chunkBodies().length == 3;
            for (int i = 0; i < encoded.chunkBodies().length && allOk; i++) {
                byte[] body = encoded.chunkBodies()[i];
                if (body.length == 0 || body.length > TextureProtocol.MAX_CHUNK_FRAME_BYTES) allOk = false;
                TextureChunkPacket packet = TextureStreamCodec.decodeChunk(body);
                if (packet.transferId() != 4242L || packet.channel() != order[i] || packet.chunkIndex() != 0) allOk = false;
                int rawLength = header.rawChunkLength(packet.channel(), packet.chunkIndex());
                byte[] inflated = new byte[rawLength];
                com.hzy.aidstudio.client.texture.TextureDecoder.inflateInto(packet.payload(), inflated, 0, rawLength);
                if (!java.util.Arrays.equals(inflated, expected[i])) allOk = false;
            }
            check("chunks decode in ALBEDO/NORMAL/PBR order and inflate byte-equal to original PNGs", allOk);
            check("encode rejects non-positive transferId", throwsIllegal(() -> HdSendQueue.encode(source, 0L)));

            // Queue forwards exact encoded bodies header-first with per-tick budget and reset first.
            HdSendQueue queue = new HdSendQueue();
            UUID player = UUID.randomUUID();
            List<String> events = new ArrayList<>();
            List<byte[]> capturedHeaders = new ArrayList<>();
            List<byte[]> capturedChunks = new ArrayList<>();
            HdSendQueue.Sink sink = new HdSendQueue.Sink() {
                public void reset() { events.add("reset"); }
                public void header(byte[] body) { events.add("header"); capturedHeaders.add(body); }
                public void chunk(byte[] body) { events.add("chunk"); capturedChunks.add(body); }
            };
            queue.startSession(player, 100L, HdSendQueue.LOGIN_DELAY_TICKS, List.of(encoded));
            for (int tick = 100; tick < 100 + HdSendQueue.LOGIN_DELAY_TICKS; tick++) queue.tick(tick, id -> sink);
            check("login session waits for stagger ticks before reset", events.isEmpty());
            for (int tick = 120; tick < 130 && queue.pendingStreams(player) > 0; tick++) queue.tick(tick, id -> sink);
            check("queue sends reset then exact header and chunk bodies", events.size() == 5 && events.get(0).equals("reset")
                    && events.get(1).equals("header") && java.util.Arrays.equals(capturedHeaders.get(0), encoded.headerBody())
                    && capturedChunks.size() == 3 && java.util.Arrays.equals(capturedChunks.get(0), encoded.chunkBodies()[0])
                    && java.util.Arrays.equals(capturedChunks.get(1), encoded.chunkBodies()[1]) && java.util.Arrays.equals(capturedChunks.get(2), encoded.chunkBodies()[2]));
        } finally {
            deleteTree(root);
        }
    }

    private static boolean throwsIllegal(ThrowingRunnable action) {
        try {
            action.run();
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        } catch (Exception wrong) {
            return false;
        }
    }

    private static HdSendQueue.EncodedStream fake(String key, long rev, int headerLength, int... chunkLengths) {
        byte[] header = new byte[headerLength];
        header[0] = (byte) key.charAt(0);
        header[1] = (byte) rev;
        byte[][] chunks = new byte[chunkLengths.length][];
        for (int i = 0; i < chunks.length; i++) {
            chunks[i] = new byte[chunkLengths[i]];
            chunks[i][0] = (byte) key.charAt(0);
            chunks[i][1] = (byte) rev;
        }
        return new HdSendQueue.EncodedStream(key, rev, header, chunks);
    }

    private static final class RecordingSink implements HdSendQueue.Sink {
        final List<String> events = new ArrayList<>();

        public void reset() { events.add("reset"); }
        public void header(byte[] body) { events.add("h:" + (char) body[0] + ":" + body[1]); }
        public void chunk(byte[] body) { events.add("c:" + (char) body[0] + ":" + body[1]); }
    }

    private static void testQueueBudgetAndLifecycle() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        UUID dave = UUID.randomUUID();
        UUID erin = UUID.randomUUID();
        UUID frank = UUID.randomUUID();
        UUID grace = UUID.randomUUID();

        HdSendQueue queue = new HdSendQueue();
        HdSendQueue.EncodedStream a = fake("a", 1, 6, 5, 5, 5);
        HdSendQueue.EncodedStream b = fake("b", 1, 6, 5, 5);
        RecordingSink aliceSink = new RecordingSink();
        Map<UUID, RecordingSink> sinks = new HashMap<>();
        sinks.put(alice, aliceSink);
        int[] factoryCalls = {0};
        queue.startSession(alice, 100L, HdSendQueue.LOGIN_DELAY_TICKS, List.of(a, b));
        for (long tick = 100L; tick < 120L; tick++) queue.tick(tick, id -> { factoryCalls[0]++; return sinks.get(id); });
        check("staggered session sends nothing and does not call sink before readyAtTick", aliceSink.events.isEmpty() && factoryCalls[0] == 0);
        queue.tick(120L, id -> sinks.get(id));
        check("first ready tick sends reset, header and at most 2 chunks", aliceSink.events.equals(List.of("reset", "h:a:1", "c:a:1", "c:a:1")));
        check("stream remains pending while chunks remain", queue.pendingStreams(alice) == 2);
        queue.tick(121L, id -> sinks.get(id));
        check("next tick completes stream a then starts b header + one chunk", aliceSink.events.equals(List.of("reset", "h:a:1", "c:a:1", "c:a:1", "c:a:1", "h:b:1", "c:b:1")));
        check("b remains with one chunk", queue.pendingStreams(alice) == 1);
        queue.tick(122L, id -> sinks.get(id));
        check("third tick completes b", aliceSink.events.get(aliceSink.events.size() - 1).equals("c:b:1") && queue.pendingStreams(alice) == 0);
        int sizeBefore = aliceSink.events.size();
        queue.tick(123L, id -> sinks.get(id));
        check("idle queue emits nothing further", aliceSink.events.size() == sizeBefore);

        // Byte budget: two max-size compressed chunks cannot both fit in 384 KiB with a 100-byte header.
        UUID heavy = UUID.randomUUID();
        HdSendQueue bigQueue = new HdSendQueue();
        HdSendQueue.EncodedStream big = fake("z", 1, 100, TextureProtocol.MAX_CHUNK_FRAME_BYTES, TextureProtocol.MAX_CHUNK_FRAME_BYTES);
        RecordingSink bigSink = new RecordingSink();
        bigQueue.startSession(heavy, 0L, 0, List.of(big));
        bigQueue.tick(0L, id -> bigSink);
        check("byte budget limits a tick to one max chunk after header+reset", bigSink.events.equals(List.of("reset", "h:z:1", "c:z:1")) && bigQueue.pendingStreams(heavy) == 1);
        bigQueue.tick(1L, id -> bigSink);
        check("second max chunk sent on following tick", bigSink.events.equals(List.of("reset", "h:z:1", "c:z:1", "c:z:1")) && bigQueue.pendingStreams(heavy) == 0);

        // Replacement: partially sent old revision stops, new full revision header/chunks sent; other key preserved.
        RecordingSink carolSink = new RecordingSink();
        HdSendQueue.EncodedStream oldK = fake("k", 1, 6, 4, 4, 4, 4);
        HdSendQueue.EncodedStream other = fake("m", 1, 6, 4);
        HdSendQueue.EncodedStream newK = fake("k", 2, 6, 4);
        queue.startSession(carol, 0L, 0, List.of(oldK, other));
        queue.tick(0L, id -> carolSink);
        check("old k partially sent with other key queued", carolSink.events.equals(List.of("reset", "h:k:1", "c:k:1", "c:k:1")) && queue.pendingStreams(carol) == 2);
        queue.queueStream(carol, 0L, newK);
        check("replacement keeps other key and pending count 2", queue.pendingStreams(carol) == 2);
        queue.tick(1L, id -> carolSink);
        check("next tick finishes other then sends new revision header+chunk, old remaining chunks dropped",
                carolSink.events.equals(List.of("reset", "h:k:1", "c:k:1", "c:k:1", "h:m:1", "c:m:1", "h:k:2", "c:k:2")));
        check("replacement queue drained", queue.pendingStreams(carol) == 0);

        // queueStream without session creates immediate queue without reset.
        RecordingSink graceSink = new RecordingSink();
        queue.queueStream(grace, 50L, fake("g", 1, 6, 4));
        queue.tick(50L, id -> id.equals(grace) ? graceSink : sinks.get(id));
        check("update-only queue starts directly with header (no reset)", graceSink.events.equals(List.of("h:g:1", "c:g:1")));

        // Disconnected player: factory returns null -> queue dropped.
        queue.startSession(dave, 0L, 0, List.of(a));
        queue.tick(0L, id -> id.equals(dave) ? null : sinks.get(id));
        check("null sink removes disconnected player's queue", queue.pendingStreams(dave) == 0 && !queue.hasPlayer(dave));

        // Sink exception drops only that player's queue.
        HdSendQueue.EncodedStream efStream = fake("e", 1, 6, 4, 4);
        RecordingSink frankSink = new RecordingSink();
        queue.startSession(erin, 0L, 0, List.of(efStream));
        queue.startSession(frank, 0L, 0, List.of(efStream));
        HdSendQueue.Sink throwingSink = new HdSendQueue.Sink() {
            public void reset() { throw new IllegalStateException("sink offline"); }
            public void header(byte[] body) { }
            public void chunk(byte[] body) { }
        };
        queue.tick(0L, id -> id.equals(erin) ? throwingSink : (id.equals(frank) ? frankSink : sinks.get(id)));
        check("sink exception drops failing player only", !queue.hasPlayer(erin) && queue.hasPlayer(frank) && frankSink.events.equals(List.of("reset", "h:e:1", "c:e:1", "c:e:1")));

        // Disconnect API and cap.
        check("removePlayer clears only the requested queue", queue.removePlayer(frank) && !queue.hasPlayer(frank));
        UUID capPlayer = UUID.randomUUID();
        for (int i = 0; i < HdSendQueue.MAX_PENDING_STREAMS + 8; i++) {
            queue.queueStream(capPlayer, 0L, fake("cap" + i, 1, 6, 4));
        }
        check("pending streams capped at MAX_PENDING_STREAMS", queue.pendingStreams(capPlayer) == HdSendQueue.MAX_PENDING_STREAMS);

        check("EncodedStream rejects oversize header/chunk bodies", throwsIllegal(() -> new HdSendQueue.EncodedStream("x", 1, new byte[TextureProtocol.MAX_HEADER_BYTES + 1], new byte[][]{new byte[4]}))
                && throwsIllegal(() -> new HdSendQueue.EncodedStream("x", 1, new byte[4], new byte[][]{new byte[TextureProtocol.MAX_CHUNK_FRAME_BYTES + 1]})));
    }
}
