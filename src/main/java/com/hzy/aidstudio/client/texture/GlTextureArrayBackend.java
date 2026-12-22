package com.hzy.aidstudio.client.texture;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 真实 OpenGL 显存后端：为每种实际边长（任意 17..1024 整数，含非 2 次幂；按 (w,h) 分桶）建立独立的
 * GL_TEXTURE_2D_ARRAY 页（固定 layersPerPage 层、RGBA8，GL 3.0 的 glTexImage3D 分配；GL 3.0+ 支持非 2 次幂尺寸），
 * 层内优先按整行带用 glTexSubImage3D 分片上传，预算/片小于一行时按单行像素段（uploadSpan：(x,y) 偏移 + width×1）
 * 上传。纹理对象由本后端自己创建、绑定和删除，不经过 Minecraft 默认方块图集，也不注册进 TextureManager。
 *
 * <p>线程约定：所有方法只能在客户端渲染线程（GL 上下文所属线程）调用，由 TextureChannel 的主线程 tick 驱动。
 * 传入数组 target 的绑定会在调用后恢复为调用前的值；不修改二维纹理绑定。仅编译验证过，未实机运行。
 */
public final class GlTextureArrayBackend implements TextureGpuBackend {
    // 枚举值只取自 LWJGL 3.3.1 符号，不手写魔数；package-private 供 GlConstantsCheck 逐项核对。
    static final int GL_TEXTURE_2D_ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    static final int GL_TEXTURE_BINDING_2D_ARRAY = GL30.GL_TEXTURE_BINDING_2D_ARRAY;
    static final int GL_RGBA8 = GL11.GL_RGBA8;
    static final int GL_RGBA = GL11.GL_RGBA;
    static final int GL_UNSIGNED_BYTE = GL11.GL_UNSIGNED_BYTE;
    static final int GL_TEXTURE_MIN_FILTER = GL11.GL_TEXTURE_MIN_FILTER;
    static final int GL_TEXTURE_MAG_FILTER = GL11.GL_TEXTURE_MAG_FILTER;
    static final int GL_TEXTURE_WRAP_S = GL11.GL_TEXTURE_WRAP_S;
    static final int GL_TEXTURE_WRAP_T = GL11.GL_TEXTURE_WRAP_T;
    static final int GL_NEAREST = GL11.GL_NEAREST;
    static final int GL_LINEAR = GL11.GL_LINEAR;
    static final int GL_CLAMP_TO_EDGE = GL12.GL_CLAMP_TO_EDGE;

    private static final class Page {
        final int texture;
        final int width;
        final int height;
        final BitSet used = new BitSet();
        int usedCount;

        Page(int texture, int width, int height) {
            this.texture = texture;
            this.width = width;
            this.height = height;
        }

        long bytes(int layersPerPage) {
            return (long) width * height * TextureProtocol.RGBA_BYTES * layersPerPage;
        }
    }

    private static final class SlotRecord {
        final Page page;
        final GpuSlot slot;

        SlotRecord(Page page, GpuSlot slot) {
            this.page = page;
            this.slot = slot;
        }
    }

    private final int layersPerPage;
    private final Map<Long, List<Page>> pagesBySize = new LinkedHashMap<>();
    private final Map<Integer, SlotRecord> slots = new HashMap<>();
    private int nextHandle = 1;
    private long physicalBytesAllocated;
    private long physicalBytesReleased;
    private long pagesAllocated;
    private long pagesReleased;
    private long slotsAllocated;
    private long slotsReleased;
    private long doubleReleases;
    private long uploadCalls;
    private long uploadBytes;

    public GlTextureArrayBackend(int layersPerPage) {
        if (layersPerPage < 1) throw new IllegalArgumentException("layersPerPage 必须 >= 1");
        this.layersPerPage = layersPerPage;
    }

    @Override
    public synchronized GpuSlot allocate(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("非法纹理尺寸");
        long key = ((long) width << 32) | (height & 0xffffffffL);
        List<Page> bucket = pagesBySize.computeIfAbsent(key, k -> new ArrayList<>());
        Page page = null;
        for (Page candidate : bucket) {
            if (candidate.usedCount < layersPerPage) {
                page = candidate;
                break;
            }
        }
        if (page == null) {
            page = createPage(bucket, width, height);
        }
        int layer = page.used.nextClearBit(0);
        page.used.set(layer);
        page.usedCount++;
        GpuSlot slot = new GpuSlot(nextHandle++, page.texture, layer, width, height,
                (long) width * height * TextureProtocol.RGBA_BYTES);
        slots.put(slot.handle(), new SlotRecord(page, slot));
        slotsAllocated++;
        return slot;
    }

    private Page createPage(List<Page> bucket, int width, int height) {
        int previousBinding = GL11.glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY);
        int texture = 0;
        boolean bound = false;
        drainGlErrors(); // 丢弃进入本方法前挂起的错误，避免归因到下面的分配调用
        try {
            texture = GL11.glGenTextures();
            if (texture == 0) throw new IllegalStateException("glGenTextures 返回 0");
            GL11.glBindTexture(GL_TEXTURE_2D_ARRAY, texture);
            bound = true;
            GL11.glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            GL11.glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            GL11.glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            // 不传像素数据只分配不可变存储；mipmap 未生成，采样器不使用 mip 过滤。
            GL12.glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_RGBA8, width, height, layersPerPage, 0,
                    GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            checkGlError("glTexImage3D(GL_TEXTURE_2D_ARRAY)");
            Page page = new Page(texture, width, height);
            bucket.add(page);
            pagesAllocated++;
            physicalBytesAllocated += page.bytes(layersPerPage);
            return page;
        } catch (RuntimeException e) {
            // 若新纹理仍是当前绑定，删除它会让该 target 回到 0；finally 随后恢复进入前的绑定。
            if (texture != 0) {
                GL11.glDeleteTextures(texture);
            }
            throw e;
        } finally {
            if (bound) GL11.glBindTexture(GL_TEXTURE_2D_ARRAY, previousBinding);
        }
    }

    @Override
    public synchronized void upload(GpuSlot slot, int firstRow, int rowCount, byte[] rgba) {
        SlotRecord record = activeRecord(slot);
        if (firstRow < 0 || rowCount <= 0 || firstRow + rowCount > slot.height()) {
            throw new IllegalArgumentException("上传行范围非法：" + firstRow + "+" + rowCount);
        }
        checkSourceLength(slot, rgba);
        int rowBytes = slot.width() * TextureProtocol.RGBA_BYTES;
        uploadRegion(record, slot, 0, firstRow, slot.width(), rowCount, rgba, firstRow * rowBytes);
    }

    @Override
    public synchronized void uploadSpan(GpuSlot slot, int x, int y, int width, byte[] rgba) {
        SlotRecord record = activeRecord(slot);
        if (x < 0 || y < 0 || width <= 0 || x + width > slot.width() || y >= slot.height()) {
            throw new IllegalArgumentException("子行段范围非法：x=" + x + " y=" + y + " width=" + width);
        }
        checkSourceLength(slot, rgba);
        uploadRegion(record, slot, x, y, width, 1, rgba, (y * slot.width() + x) * TextureProtocol.RGBA_BYTES);
    }

    private static void checkSourceLength(GpuSlot slot, byte[] rgba) {
        if (rgba == null || rgba.length != (long) slot.width() * slot.height() * TextureProtocol.RGBA_BYTES) {
            throw new IllegalArgumentException("RGBA 源长度与槽位尺寸不符");
        }
    }

    /**
     * 公共上传实现：把源数组 sourceOffset 起的连续 width×height 像素写到数组层 (x, y)。
     * 整行带调用时 width == slot.width()，各行首尾相接；子行段调用时 height == 1；两种情况下源数据都连续。
     */
    private void uploadRegion(SlotRecord record, GpuSlot slot, int x, int y, int width, int height, byte[] rgba, int sourceOffset) {
        int length = width * height * TextureProtocol.RGBA_BYTES;
        // Native GL upload needs off-heap storage; a heap-backed view crashes the NVIDIA driver.
        ByteBuffer buffer = MemoryUtil.memAlloc(length);
        try {
            buffer.put(rgba, sourceOffset, length).flip();
            int previousBinding = GL11.glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY);
            int previousAlignment = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
            int previousRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
            int previousSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
            int previousSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
            int previousImageHeight = GL11.glGetInteger(GL12.GL_UNPACK_IMAGE_HEIGHT);
            int previousSkipImages = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_IMAGES);
            drainGlErrors();
            GL11.glBindTexture(GL_TEXTURE_2D_ARRAY, record.page.texture);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL12.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            GL12.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            try {
                GL12.glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, x, y, slot.layer(), width, height, 1,
                        GL_RGBA, GL_UNSIGNED_BYTE, buffer);
                checkGlError("glTexSubImage3D(GL_TEXTURE_2D_ARRAY)");
                uploadCalls++;
                uploadBytes += length;
            } finally {
                GL11.glBindTexture(GL_TEXTURE_2D_ARRAY, previousBinding);
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, previousAlignment);
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, previousRowLength);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, previousSkipPixels);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, previousSkipRows);
                GL12.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, previousImageHeight);
                GL12.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, previousSkipImages);
            }
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    @Override
    public synchronized void release(GpuSlot slot) {
        if (slot == null) return;
        SlotRecord record = slots.remove(slot.handle());
        if (record == null) {
            doubleReleases++;
            return;
        }
        Page page = record.page;
        page.used.clear(slot.layer());
        page.usedCount--;
        slotsReleased++;
        if (page.usedCount == 0) {
            long key = ((long) page.width << 32) | (page.height & 0xffffffffL);
            List<Page> bucket = pagesBySize.get(key);
            if (bucket != null) {
                bucket.remove(page);
                if (bucket.isEmpty()) pagesBySize.remove(key);
            }
            // 只有被删页恰好是当前数组绑定时才需要先解绑；绑定的是其它页或 0 时保持不变。
            int previousBinding = GL11.glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY);
            if (previousBinding == page.texture) {
                GL11.glBindTexture(GL_TEXTURE_2D_ARRAY, 0);
            }
            GL11.glDeleteTextures(page.texture);
            pagesReleased++;
            physicalBytesReleased += page.bytes(layersPerPage);
        }
    }

    private SlotRecord activeRecord(GpuSlot slot) {
        if (slot == null) throw new IllegalArgumentException("slot 为空");
        SlotRecord record = slots.get(slot.handle());
        if (record == null) throw new IllegalStateException("槽位已释放或不存在：" + slot.handle());
        return record;
    }

    /** 消费挂起的 GL 错误标志（GL 不排队错误，单次 glGetError 即清标志；设上限防御异常驱动）。 */
    private static void drainGlErrors() {
        for (int i = 0; i < 32; i++) {
            if (GL11.glGetError() == GL11.GL_NO_ERROR) return;
        }
    }

    private static void checkGlError(String operation) {
        int error = GL11.glGetError();
        if (error != GL11.GL_NO_ERROR) {
            throw new IllegalStateException(operation + " 失败：0x" + Integer.toHexString(error));
        }
    }

    @Override
    public synchronized long physicalBytes() {
        return physicalBytesAllocated - physicalBytesReleased;
    }

    public synchronized int layersPerPage() {
        return layersPerPage;
    }

    public synchronized int pageCount() {
        int n = 0;
        for (List<Page> bucket : pagesBySize.values()) n += bucket.size();
        return n;
    }

    public synchronized int allocatedSlotCount() {
        return slots.size();
    }

    public synchronized long pagesAllocated() {
        return pagesAllocated;
    }

    public synchronized long pagesReleased() {
        return pagesReleased;
    }

    public synchronized long slotsAllocated() {
        return slotsAllocated;
    }

    public synchronized long slotsReleased() {
        return slotsReleased;
    }

    public synchronized long doubleReleases() {
        return doubleReleases;
    }

    public synchronized long uploadCalls() {
        return uploadCalls;
    }

    public synchronized long uploadBytes() {
        return uploadBytes;
    }

    @Override
    public String backendName() {
        return "gl-texture-2d-array";
    }
}
