package com.hzy.aidstudio.client.texture;

/**
 * 自定义贴图通道的显存后端。所有方法都在渲染线程调用（由 {@link TextureChannel} 的主线程 tick 驱动）；
 * 实现必须不经过 Minecraft 默认方块图集，也不得在分配/上传里等待网络或解码。
 */
public interface TextureGpuBackend {
    GpuSlot allocate(int width, int height);

    /** 上传 rgba 整图中第 firstRow 行起的 rowCount 行到 slot 对应的数组层。 */
    void upload(GpuSlot slot, int firstRow, int rowCount, byte[] rgba);

    /**
     * 上传单行内的连续像素段（t21）：rgba 为整图数组，源数据位于偏移 (y*slot.width()+x)*RGBA_BYTES、长度 width*4 字节，
     * 写入 slot 的 (x, y) 位置。供上传预算或单次切片小于一整行时（任意边长/奇数边长）按子行推进；
     * 默认实现只支持整行段（委托 upload），其它宽度抛 UnsupportedOperationException，由调度器转成 GPU_ERROR。
     */
    default void uploadSpan(GpuSlot slot, int x, int y, int width, byte[] rgba) {
        if (x == 0 && width == slot.width()) {
            upload(slot, y, 1, rgba);
            return;
        }
        throw new UnsupportedOperationException("backend 不支持子行像素段上传");
    }

    void release(GpuSlot slot);

    /** 真实物理占用字节（含页内尚未使用的层）；不支持统计时返回 -1。 */
    default long physicalBytes() {
        return -1L;
    }

    default String backendName() {
        return getClass().getSimpleName();
    }
}
