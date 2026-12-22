package com.hzy.aidstudio;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hzy.aidstudio.client.texture.TextureChannelType;
import com.hzy.aidstudio.client.texture.TextureProtocol;
import com.hzy.aidstudio.client.texture.TextureSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java persistent high-definition source store under a world's aidstudio/hd/ directory.
 * Every key always has exactly three PNGs (albedo/normal/pbr); validation and storage do not
 * touch Minecraft classes, so this can be unit-tested on plain JVM.
 */
public final class HdSourceStore {
    public static final String HD_DIR_NAME = "hd";
    public static final String MANIFEST_FILE = "manifest.json";
    public static final int MANIFEST_VERSION = 1;
    public static final long MAX_TOTAL_VRAM_BYTES = 64L * 1024 * 1024;
    public static final String KEY_CHAR_PATTERN = "[A-Za-z0-9_.:/#-]{1,96}";
    private static final Pattern KEY_PATTERN = Pattern.compile(KEY_CHAR_PATTERN);
    private static final Pattern INPUT_FILE_PATTERN = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,59}\\.png");
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Logger LOGGER = LoggerFactory.getLogger("aidstudio.hd");
    private static final Map<Path, HdSourceStore> STORES = new ConcurrentHashMap<>();

    private final Path root;
    private final Path manifestPath;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public record Entry(String key, long revision, int albedoSize, int normalSize, int pbrSize,
                        int albedoBytes, int normalBytes, int pbrBytes, long vramBytes) {
    }

    private record PngInfo(int size, int bytes) {
    }

    /** root is the world's aidstudio/hd directory. Loads manifest.json when present. */
    public HdSourceStore(Path root) {
        this.root = root.toAbsolutePath().normalize();
        this.manifestPath = this.root.resolve(MANIFEST_FILE);
        loadManifest();
    }

    public static HdSourceStore getAt(Path hdRoot) {
        Path normalized = hdRoot.toAbsolutePath().normalize();
        return STORES.computeIfAbsent(normalized, HdSourceStore::new);
    }

    public static void clearCache() {
        STORES.clear();
    }

    public static boolean isValidKey(String key) {
        return key != null && !key.isEmpty() && key.length() <= TextureProtocol.MAX_MATERIAL_KEY_LENGTH
                && KEY_PATTERN.matcher(key).matches() && !key.contains("..")
                && key.charAt(0) != '.' && key.charAt(0) != '/';
    }

    public static boolean isValidInputFile(String name) {
        return name != null && name.length() <= 64 && INPUT_FILE_PATTERN.matcher(name).matches() && !name.contains("..");
    }

    public static String formatMib(long bytes) {
        return String.format(Locale.ROOT, "%.2f", bytes / (1024.0 * 1024.0));
    }

    public Path root() {
        return root;
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    public synchronized Entry get(String key) {
        return entries.get(key);
    }

    public synchronized long totalVramBytes() {
        long total = 0L;
        for (Entry entry : entries.values()) total += entry.vramBytes();
        return total;
    }

    /**
     * Validates three PNG files from the hd root, writes a new revision atomically and updates
     * manifest.json. All three inputs are validated before any managed file/manifest is changed.
     */
    public synchronized Entry put(String key, String albedoFile, String normalFile, String pbrFile) throws IOException {
        if (!isValidKey(key)) {
            throw new IllegalArgumentException("非法高清 key：" + key + "（须匹配 " + KEY_CHAR_PATTERN + "，且不以 . 或 / 开头、不含 ..）");
        }
        byte[] albedo = readInput("albedo", albedoFile);
        byte[] normal = readInput("normal", normalFile);
        byte[] pbr = readInput("pbr", pbrFile);
        PngInfo albedoInfo = validatePng("albedo", albedo);
        PngInfo normalInfo = validatePng("normal", normal);
        PngInfo pbrInfo = validatePng("pbr", pbr);
        long vram = vramOf(albedoInfo.size) + vramOf(normalInfo.size) + vramOf(pbrInfo.size);
        Entry old = entries.get(key);
        long otherVram = entries.values().stream().filter(e -> !e.key.equals(key)).mapToLong(Entry::vramBytes).sum();
        if (otherVram + vram > MAX_TOTAL_VRAM_BYTES) {
            throw new IllegalArgumentException("高清源总显存估算超限：已有其他 " + formatMib(otherVram) + " MiB + 本次 " + formatMib(vram)
                    + " MiB > 上限 " + formatMib(MAX_TOTAL_VRAM_BYTES) + " MiB；请先 /aidstudio hdremove 不用的 key");
        }
        long revision = old == null ? 1L : old.revision + 1L;
        if (revision > TextureProtocol.MAX_REVISION) throw new IllegalArgumentException("revision 已达协议上限");
        Path keyDir = keyDir(key);
        Path revDir = keyDir.resolve("r" + revision);
        Files.createDirectories(revDir);
        try {
            writeAtomic(revDir.resolve("albedo.png"), albedo);
            writeAtomic(revDir.resolve("normal.png"), normal);
            writeAtomic(revDir.resolve("pbr.png"), pbr);
        } catch (IOException | RuntimeException error) {
            deleteRecursively(revDir);
            throw error;
        }
        Entry entry = new Entry(key, revision, albedoInfo.size, normalInfo.size, pbrInfo.size,
                albedo.length, normal.length, pbr.length, vram);
        entries.put(key, entry);
        try {
            saveManifest();
        } catch (IOException error) {
            if (old == null) entries.remove(key);
            else entries.put(key, old);
            deleteRecursively(revDir);
            throw error;
        }
        if (old != null) deleteRevisionDir(keyDir, old.revision, revision);
        return entry;
    }

    /** Removes metadata then best-effort deletes managed files for the key. */
    public synchronized boolean remove(String key) throws IOException {
        if (!isValidKey(key)) throw new IllegalArgumentException("非法高清 key：" + key);
        Entry old = entries.remove(key);
        if (old == null) return false;
        try {
            saveManifest();
        } catch (IOException error) {
            entries.put(key, old);
            throw error;
        }
        deleteRecursively(keyDir(key));
        return true;
    }

    /** Reads the managed PNGs for an entry and builds the exact TextureSource for streaming. */
    public synchronized TextureSource loadSource(Entry entry) throws IOException {
        if (entry == null) throw new IOException("高清源条目为空");
        Path revDir = keyDir(entry.key).resolve("r" + entry.revision);
        byte[] albedo = readManaged(revDir.resolve("albedo.png"), entry.albedoBytes, "albedo");
        byte[] normal = readManaged(revDir.resolve("normal.png"), entry.normalBytes, "normal");
        byte[] pbr = readManaged(revDir.resolve("pbr.png"), entry.pbrBytes, "pbr");
        try {
            return TextureSource.builder(entry.key, entry.revision)
                    .chunkRawBytes(TextureProtocol.DEFAULT_CHUNK_RAW_BYTES)
                    .png(TextureChannelType.ALBEDO, entry.albedoSize, albedo)
                    .png(TextureChannelType.NORMAL, entry.normalSize, normal)
                    .png(TextureChannelType.PBR, entry.pbrSize, pbr)
                    .build();
        } catch (RuntimeException error) {
            throw new IOException("高清源 " + entry.key + " r" + entry.revision + " 无法构建 TextureSource：" + error.getMessage(), error);
        }
    }

    private Path keyDir(String key) {
        return root.resolve("sources").resolve(sha256Hex(key));
    }

    private byte[] readInput(String channel, String name) throws IOException {
        if (!isValidInputFile(name)) {
            throw new IllegalArgumentException(channel + " 文件名非法：" + name
                    + "（必须是 hd 目录下的纯文件名：字母数字/下划线/连字符/点，首字符非点，≤64 字符，以 .png 结尾，不含路径分隔符或 ..）");
        }
        Path path = root.resolve(name).normalize();
        if (!root.equals(path.getParent()) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("找不到服务端高清源文件：" + name + "（应位于 " + root + "，仅接受该目录下普通 PNG 文件，不跟随符号链接）");
        }
        long size = Files.size(path);
        if (size <= 0 || size > TextureProtocol.MAX_PNG_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(channel + " PNG 文件大小非法：" + size + " 字节（上限 " + TextureProtocol.MAX_PNG_PAYLOAD_BYTES + " 字节）");
        }
        byte[] bytes = Files.readAllBytes(path);
        if (bytes.length == 0 || bytes.length > TextureProtocol.MAX_PNG_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(channel + " PNG 文件大小非法：" + bytes.length + " 字节");
        }
        return bytes;
    }

    private static byte[] readManaged(Path path, int expectedBytes, String channel) throws IOException {
        if (!Files.isRegularFile(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("托管高清文件缺失：" + channel);
        }
        if (Files.size(path) != expectedBytes) throw new IOException("托管高清文件大小不一致：" + channel);
        byte[] bytes = Files.readAllBytes(path);
        if (bytes.length != expectedBytes || bytes.length > TextureProtocol.MAX_PNG_PAYLOAD_BYTES) {
            throw new IOException("托管高清文件大小不一致：" + channel);
        }
        return bytes;
    }

    private static long vramOf(int size) {
        return (long) size * size * TextureProtocol.RGBA_BYTES;
    }

    /** Verifies PNG signature, every chunk CRC, IHDR, IEND-at-EOF, square integer size 17..1024 (16 and below stay on the default 16x16 path) and ImageIO decode. */
    private static PngInfo validatePng(String channel, byte[] bytes) {
        if (bytes == null || bytes.length < 33) throw new IllegalArgumentException(channel + " 不是有效 PNG：文件过短");
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (bytes[i] != PNG_SIGNATURE[i]) throw new IllegalArgumentException(channel + " 不是有效 PNG：签名不匹配");
        }
        int pos = 8;
        boolean sawIhdr = false;
        boolean sawIend = false;
        int width = 0;
        int height = 0;
        while (pos < bytes.length) {
            if (pos + 12 > bytes.length) throw new IllegalArgumentException(channel + " PNG 块头截断");
            long length = ((bytes[pos] & 0xFFL) << 24) | ((bytes[pos + 1] & 0xFFL) << 16)
                    | ((bytes[pos + 2] & 0xFFL) << 8) | (bytes[pos + 3] & 0xFFL);
            if (length > bytes.length - pos - 12) throw new IllegalArgumentException(channel + " PNG 块长度越界");
            int dataStart = pos + 8;
            int dataLen = (int) length;
            int crcPos = dataStart + dataLen;
            String type = new String(bytes, pos + 4, 4, StandardCharsets.ISO_8859_1);
            CRC32 crc = new CRC32();
            crc.update(bytes, pos + 4, 4 + dataLen);
            long expectedCrc = ((bytes[crcPos] & 0xFFL) << 24) | ((bytes[crcPos + 1] & 0xFFL) << 16)
                    | ((bytes[crcPos + 2] & 0xFFL) << 8) | (bytes[crcPos + 3] & 0xFFL);
            if (crc.getValue() != expectedCrc) throw new IllegalArgumentException(channel + " PNG 块 CRC 校验失败（" + type + "）");
            if (!sawIhdr) {
                if (!"IHDR".equals(type) || dataLen != 13) throw new IllegalArgumentException(channel + " PNG 第一块必须是 13 字节 IHDR");
                width = ((bytes[dataStart] & 0xFF) << 24) | ((bytes[dataStart + 1] & 0xFF) << 16)
                        | ((bytes[dataStart + 2] & 0xFF) << 8) | (bytes[dataStart + 3] & 0xFF);
                height = ((bytes[dataStart + 4] & 0xFF) << 24) | ((bytes[dataStart + 5] & 0xFF) << 16)
                        | ((bytes[dataStart + 6] & 0xFF) << 8) | (bytes[dataStart + 7] & 0xFF);
                sawIhdr = true;
            } else if ("IHDR".equals(type)) {
                throw new IllegalArgumentException(channel + " PNG 含重复 IHDR");
            }
            pos = crcPos + 4;
            if ("IEND".equals(type)) {
                if (dataLen != 0) throw new IllegalArgumentException(channel + " PNG IEND 必须为空块");
                sawIend = true;
                if (pos != bytes.length) throw new IllegalArgumentException(channel + " PNG 末尾存在多余字节");
                break;
            }
        }
        if (!sawIhdr) throw new IllegalArgumentException(channel + " PNG 缺少 IHDR");
        if (!sawIend) throw new IllegalArgumentException(channel + " PNG 缺少 IEND");
        if (width != height || !TextureProtocol.isAllowedSize(width)) {
            throw new IllegalArgumentException(channel + " PNG 尺寸须为 17..1024 的整数正方形（默认 16×16 走默认材质路径，不进入 HD 通道），实际 " + width + "x" + height);
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) throw new IllegalArgumentException(channel + " PNG 无法解码");
            if (image.getWidth() != width || image.getHeight() != height) {
                throw new IllegalArgumentException(channel + " PNG 解码尺寸与 IHDR 不一致");
            }
        } catch (IOException error) {
            throw new IllegalArgumentException(channel + " PNG 解码失败：" + error.getMessage(), error);
        }
        return new PngInfo(width, bytes.length);
    }

    private void loadManifest() {
        if (!Files.isRegularFile(manifestPath)) return;
        try {
            JsonObject rootObject = JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8)).getAsJsonObject();
            if (rootObject.get("version").getAsInt() != MANIFEST_VERSION) throw new IllegalArgumentException("不支持的 manifest 版本");
            JsonArray array = rootObject.getAsJsonArray("sources");
            for (int i = 0; i < array.size(); i++) {
                JsonObject object = array.get(i).getAsJsonObject();
                String key = object.get("key").getAsString();
                long revision = object.get("revision").getAsLong();
                int albedoSize = object.get("albedoSize").getAsInt();
                int normalSize = object.get("normalSize").getAsInt();
                int pbrSize = object.get("pbrSize").getAsInt();
                int albedoBytes = object.get("albedoBytes").getAsInt();
                int normalBytes = object.get("normalBytes").getAsInt();
                int pbrBytes = object.get("pbrBytes").getAsInt();
                if (!isValidKey(key) || revision < 1 || revision > TextureProtocol.MAX_REVISION
                        || !TextureProtocol.isAllowedSize(albedoSize) || !TextureProtocol.isAllowedSize(normalSize)
                        || !TextureProtocol.isAllowedSize(pbrSize)
                        || !validByteCount(albedoBytes) || !validByteCount(normalBytes) || !validByteCount(pbrBytes)) {
                    throw new IllegalArgumentException("清单条目字段非法");
                }
                long vram = vramOf(albedoSize) + vramOf(normalSize) + vramOf(pbrSize);
                Path revDir = keyDir(key).resolve("r" + revision);
                if (Files.size(revDir.resolve("albedo.png")) != albedoBytes
                        || Files.size(revDir.resolve("normal.png")) != normalBytes
                        || Files.size(revDir.resolve("pbr.png")) != pbrBytes) {
                    throw new IllegalArgumentException("托管文件大小与清单不一致");
                }
                entries.put(key, new Entry(key, revision, albedoSize, normalSize, pbrSize, albedoBytes, normalBytes, pbrBytes, vram));
            }
        } catch (Exception error) {
            LOGGER.warn("无法加载高清源清单 {}：{}", manifestPath, error.getMessage());
            entries.clear();
        }
    }

    private static boolean validByteCount(int bytes) {
        return bytes >= 8 && bytes <= TextureProtocol.MAX_PNG_PAYLOAD_BYTES;
    }

    private void saveManifest() throws IOException {
        Files.createDirectories(root);
        JsonObject rootObject = new JsonObject();
        rootObject.addProperty("version", MANIFEST_VERSION);
        JsonArray array = new JsonArray();
        for (Entry entry : entries.values()) {
            JsonObject object = new JsonObject();
            object.addProperty("key", entry.key());
            object.addProperty("revision", entry.revision());
            object.addProperty("albedoSize", entry.albedoSize());
            object.addProperty("normalSize", entry.normalSize());
            object.addProperty("pbrSize", entry.pbrSize());
            object.addProperty("albedoBytes", entry.albedoBytes());
            object.addProperty("normalBytes", entry.normalBytes());
            object.addProperty("pbrBytes", entry.pbrBytes());
            object.addProperty("vramBytes", entry.vramBytes());
            array.add(object);
        }
        rootObject.add("sources", array);
        writeAtomic(manifestPath, GSON.toJson(rootObject).getBytes(StandardCharsets.UTF_8));
    }

    private static void writeAtomic(Path target, byte[] data) throws IOException {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, ".tmp-", ".bin");
        boolean moved = false;
        try {
            Files.write(temp, data);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) Files.deleteIfExists(temp);
        }
    }

    private void deleteRevisionDir(Path keyDir, long oldRevision, long newRevision) {
        if (oldRevision == newRevision) return;
        Path oldDir = keyDir.resolve("r" + oldRevision);
        try {
            Files.deleteIfExists(oldDir.resolve("albedo.png"));
            Files.deleteIfExists(oldDir.resolve("normal.png"));
            Files.deleteIfExists(oldDir.resolve("pbr.png"));
            Files.deleteIfExists(oldDir);
        } catch (IOException error) {
            LOGGER.warn("清理旧高清源版本目录失败 {}：{}", oldDir, error.getMessage());
        }
    }

    private static void deleteRecursively(Path directory) {
        if (directory == null || !Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> walk = Files.walk(directory)) {
            List<Path> paths = new ArrayList<>();
            walk.sorted(Comparator.reverseOrder()).forEach(paths::add);
            for (Path path : paths) Files.deleteIfExists(path);
        } catch (IOException error) {
            LOGGER.warn("删除高清源目录失败 {}：{}", directory, error.getMessage());
        }
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) out.append(String.format("%02x", b));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
