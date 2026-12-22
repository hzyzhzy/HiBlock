package com.hzy.aidstudio.client.texture;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纯 Java 模拟显存后端：按尺寸分桶、每页固定层数（与 GL 纹理数组页一致的分配模型），
 * 保存每层像素并统计物理页字节、上传调用与释放，用于单测/基准；不接触真实 OpenGL。
 */
public final class MemoryTextureBackend implements TextureGpuBackend {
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
        byte[] pixels;

        SlotRecord(Page page, GpuSlot slot) {
            this.page = page;
            this.slot = slot;
            this.pixels = new byte[(int) slot.bytes()];
        }
    }

    private final int layersPerPage;
    private final Map<Long, List<Page>> pagesBySize = new LinkedHashMap<>();
    private final Map<Integer, SlotRecord> slots = new HashMap<>();
    private int nextHandle = 1;
    private int nextTexture = 1;
    private long physicalBytesAllocated;
    private long physicalBytesReleased;
    private long pagesAllocated;
    private long pagesReleased;
    private long slotsAllocated;
    private long slotsReleased;
    private long doubleReleases;
    private long uploadCalls;
    private long uploadSpanCalls;
    private long uploadBytes;
    private long uploadBytesThisTick;
    private long uploadCallsThisTick;
    private boolean failNextAllocate;
    private long failUploadAfterBytes = -1L;

    public MemoryTextureBackend(int layersPerPage) {
        if (layersPerPage < 1) throw new IllegalArgumentException("layersPerPage 必须 >= 1");
        this.layersPerPage = layersPerPage;
    }

    public synchronized int layersPerPage() {
        return layersPerPage;
    }

    @Override
    public synchronized GpuSlot allocate(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("非法纹理尺寸");
        if (failNextAllocate) {
            failNextAllocate = false;
            throw new IllegalStateException("模拟显存分配失败");
        }
        long key = ((long) width << 32) | (height & 0xffffffffL);
        Page page = null;
        List<Page> bucket = pagesBySize.computeIfAbsent(key, k -> new ArrayList<>());
        for (Page candidate : bucket) {
            if (candidate.usedCount < layersPerPage) {
                page = candidate;
                break;
            }
        }
        if (page == null) {
            page = new Page(nextTexture++, width, height);
            bucket.add(page);
            pagesAllocated++;
            physicalBytesAllocated += page.bytes(layersPerPage);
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

    @Override
    public synchronized void upload(GpuSlot slot, int firstRow, int rowCount, byte[] rgba) {
        SlotRecord record = activeRecord(slot);
        checkRows(slot, firstRow, rowCount);
        if (rgba == null || rgba.length != (long) slot.width() * slot.height() * TextureProtocol.RGBA_BYTES) {
            throw new IllegalArgumentException("RGBA 源长度与槽位尺寸不符");
        }
        int offset = firstRow * slot.width() * TextureProtocol.RGBA_BYTES;
        int length = rowCount * slot.width() * TextureProtocol.RGBA_BYTES;
        if (failUploadAfterBytes >= 0 && uploadBytes + length > failUploadAfterBytes) {
            failUploadAfterBytes = -1L;
            throw new IllegalStateException("模拟 GL 上传失败");
        }
        System.arraycopy(rgba, offset, record.pixels, offset, length);
        uploadCalls++;
        uploadBytes += length;
        uploadCallsThisTick++;
        uploadBytesThisTick += length;
    }

    @Override
    public synchronized void uploadSpan(GpuSlot slot, int x, int y, int width, byte[] rgba) {
        SlotRecord record = activeRecord(slot);
        if (x < 0 || y < 0 || width <= 0 || x + width > slot.width() || y >= slot.height()) {
            throw new IllegalArgumentException("子行段范围非法：x=" + x + " y=" + y + " width=" + width);
        }
        if (rgba == null || rgba.length != (long) slot.width() * slot.height() * TextureProtocol.RGBA_BYTES) {
            throw new IllegalArgumentException("RGBA 源长度与槽位尺寸不符");
        }
        int offset = (y * slot.width() + x) * TextureProtocol.RGBA_BYTES;
        int length = width * TextureProtocol.RGBA_BYTES;
        if (failUploadAfterBytes >= 0 && uploadBytes + length > failUploadAfterBytes) {
            failUploadAfterBytes = -1L;
            throw new IllegalStateException("模拟 GL 上传失败");
        }
        System.arraycopy(rgba, offset, record.pixels, offset, length);
        uploadCalls++;
        uploadSpanCalls++;
        uploadBytes += length;
        uploadCallsThisTick++;
        uploadBytesThisTick += length;
    }

    @Override
    public synchronized void release(GpuSlot slot) {
        if (slot == null) return;
        SlotRecord record = slots.remove(slot.handle());
        if (record == null) {
            doubleReleases++;
            return;
        }
        record.pixels = null;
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
            pagesReleased++;
            physicalBytesReleased += page.bytes(layersPerPage);
        }
    }

    public synchronized long physicalBytes() {
        return physicalBytesAllocated - physicalBytesReleased;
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

    /** 其中经由 uploadSpan 子行像素段上传的调用次数（用于验证奇数/任意边长小预算路径）。 */
    public synchronized long uploadSpanCalls() {
        return uploadSpanCalls;
    }

    public synchronized long uploadBytes() {
        return uploadBytes;
    }

    /** 当前槽位中保存的像素；槽已释放返回 null。测试用于核对分片上传后内容与源逐字节一致。 */
    public synchronized byte[] pixelsOf(GpuSlot slot) {
        SlotRecord record = slots.get(slot.handle());
        return record == null ? null : record.pixels;
    }

    /** 读取并清零自上次调用以来由 upload 累积的字节/调用计数。 */
    public synchronized long[] drainTickUploadCounters() {
        long[] out = {uploadBytesThisTick, uploadCallsThisTick};
        uploadBytesThisTick = 0;
        uploadCallsThisTick = 0;
        return out;
    }

    public synchronized void failNextAllocate() {
        failNextAllocate = true;
    }

    /** 当累计上传字节将超过 threshold 时让下一次 upload 抛错；-1 取消注入。 */
    public synchronized void failUploadAfter(long threshold) {
        failUploadAfterBytes = threshold;
    }

    private SlotRecord activeRecord(GpuSlot slot) {
        if (slot == null) throw new IllegalArgumentException("slot 为空");
        SlotRecord record = slots.get(slot.handle());
        if (record == null) throw new IllegalStateException("槽位已释放或不存在：" + slot.handle());
        return record;
    }

    private static void checkRows(GpuSlot slot, int firstRow, int rowCount) {
        if (firstRow < 0 || rowCount <= 0 || firstRow + rowCount > slot.height()) {
            throw new IllegalArgumentException("上传行范围非法：" + firstRow + "+" + rowCount);
        }
    }

    @Override
    public String backendName() {
        return "memory-sim";
    }
}
