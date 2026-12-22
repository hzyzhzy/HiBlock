package com.hzy.aidstudio.client.texture;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** 纯 CPU 解码工具：zlib 分块解压与 PNG→RGBA8 转换。全部无共享状态，设计为在工作线程调用。 */
public final class TextureDecoder {
    private TextureDecoder() {
    }

    /**
     * 把压缩块解压进目标数组的指定偏移，解压结果必须恰好是 expectedRawLength 字节且 zlib 流完整结束。
     * 只写目标范围，不临时分配整块缓冲。
     */
    public static void inflateInto(byte[] compressed, byte[] dest, int destOffset, int expectedRawLength) {
        if (compressed == null || compressed.length == 0) {
            throw new TextureProtocolException(TextureError.DECOMPRESS, "压缩块为空");
        }
        if (expectedRawLength < 0 || destOffset < 0 || destOffset + expectedRawLength > dest.length) {
            throw new TextureProtocolException(TextureError.CHUNK_BOUNDS, "解压目标范围越界");
        }
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            int pos = 0;
            byte[] probe = null;
            while (pos < expectedRawLength) {
                int n = inflater.inflate(dest, destOffset + pos, expectedRawLength - pos);
                if (n == 0) {
                    if (inflater.finished() || inflater.needsInput() || inflater.needsDictionary()) {
                        throw new TextureProtocolException(TextureError.DECOMPRESS,
                                "zlib 流被截断或停滞，已解压 " + pos + "/" + expectedRawLength + " 字节");
                    }
                }
                pos += n;
            }
            if (!inflater.finished()) {
                if (probe == null) probe = new byte[1];
                int extra = inflater.inflate(probe);
                if (extra > 0) {
                    throw new TextureProtocolException(TextureError.DECOMPRESS, "zlib 流解压后超出声明的块长度");
                }
            }
            if (!inflater.finished()) {
                throw new TextureProtocolException(TextureError.DECOMPRESS, "zlib 流未完整结束");
            }
            if (inflater.getRemaining() != 0) {
                throw new TextureProtocolException(TextureError.DECOMPRESS, "zlib 流之后存在多余字节 " + inflater.getRemaining());
            }
        } catch (DataFormatException e) {
            throw new TextureProtocolException(TextureError.DECOMPRESS, "zlib 数据损坏：" + e.getMessage(), e);
        } finally {
            inflater.end();
        }
    }

    /** 只解析 PNG 签名与 IHDR 的宽高，用于在编码前拒掉尺寸不符的 PNG。 */
    public static int[] peekPngDimensions(byte[] png) {
        if (png == null || png.length < 24) {
            throw new TextureProtocolException(TextureError.PNG_DECODE, "PNG 文件过短");
        }
        int[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < signature.length; i++) {
            if ((png[i] & 255) != (signature[i] & 255)) {
                throw new TextureProtocolException(TextureError.PNG_DECODE, "载荷不是 PNG 签名");
            }
        }
        if (png[12] != 'I' || png[13] != 'H' || png[14] != 'D' || png[15] != 'R') {
            throw new TextureProtocolException(TextureError.PNG_DECODE, "PNG 缺少 IHDR");
        }
        int width = ((png[16] & 255) << 24) | ((png[17] & 255) << 16) | ((png[18] & 255) << 8) | (png[19] & 255);
        int height = ((png[20] & 255) << 24) | ((png[21] & 255) << 16) | ((png[22] & 255) << 8) | (png[23] & 255);
        if (width <= 0 || height <= 0 || width > TextureProtocol.MAX_SIZE || height > TextureProtocol.MAX_SIZE) {
            throw new TextureProtocolException(TextureError.PNG_SIZE_MISMATCH, "PNG 尺寸非法 " + width + "x" + height);
        }
        return new int[]{width, height};
    }

    /** 在工作线程把整张 PNG 解码为尺寸恰好为 expectedSize 的 RGBA8（行从顶到底）。 */
    public static byte[] decodePng(byte[] png, int expectedSize) {
        if (!TextureProtocol.isAllowedSize(expectedSize)) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "非法通道尺寸 " + expectedSize);
        }
        int[] dims = peekPngDimensions(png);
        if (dims[0] != expectedSize || dims[1] != expectedSize) {
            throw new TextureProtocolException(TextureError.PNG_SIZE_MISMATCH,
                    "PNG IHDR " + dims[0] + "x" + dims[1] + " 与声明尺寸 " + expectedSize + " 不一致");
        }
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(png))) {
            if (iis == null) throw new TextureProtocolException(TextureError.PNG_DECODE, "无法打开 PNG 输入流");
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("png");
            if (!readers.hasNext()) throw new TextureProtocolException(TextureError.PNG_DECODE, "当前 JVM 没有 PNG ImageReader");
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width != expectedSize || height != expectedSize) {
                    throw new TextureProtocolException(TextureError.PNG_SIZE_MISMATCH,
                            "PNG 解码尺寸 " + width + "x" + height + " 与声明尺寸 " + expectedSize + " 不一致");
                }
                BufferedImage image = reader.read(0);
                if (image == null) throw new TextureProtocolException(TextureError.PNG_DECODE, "PNG 解码结果为空");
                return toRgba(image);
            } finally {
                reader.dispose();
            }
        } catch (TextureProtocolException e) {
            throw e;
        } catch (IOException e) {
            throw new TextureProtocolException(TextureError.PNG_DECODE, "PNG 解码失败：" + e.getMessage(), e);
        }
    }

    static byte[] toRgba(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] out = new byte[width * height * TextureProtocol.RGBA_BYTES];
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            int base = y * width * TextureProtocol.RGBA_BYTES;
            for (int x = 0; x < width; x++) {
                int argb = row[x];
                int at = base + x * TextureProtocol.RGBA_BYTES;
                out[at] = (byte) (argb >>> 16);
                out[at + 1] = (byte) (argb >>> 8);
                out[at + 2] = (byte) argb;
                out[at + 3] = (byte) (argb >>> 24);
            }
        }
        return out;
    }
}
