package com.hzy.aidstudio.client.texture;

/**
 * 通道显存与队列的紧凑快照（t15 新增，供网络桥/界面/调试查询）。
 * 所有字节都是逻辑字节；physicalBytes 为后端按页的真实物理占用（模拟或 GL 后端自报），不含驱动额外开销。
 */
public record TextureMemoryStats(
        boolean channelCreated,
        long usedGpuBytes,
        long gpuBudgetBytes,
        long peakUsedGpuBytes,
        long physicalBytes,
        int residentMaterials,
        int inFlightTransfers,
        int queuedUploads,
        int queuedWorkerChunks,
        int maxQueuedWorkerChunks) {

    /** 通道尚未创建（`TextureChannelRuntime.existingChannel()==null`，未触发任何 GL 分配）。 */
    public static TextureMemoryStats notCreated() {
        return new TextureMemoryStats(false, 0L, 0L, 0L, 0L, 0, 0, 0, 0, 0);
    }

    /** 逻辑显存已用比例（0..1）；通道未创建或预算为 0 时返回 0。 */
    public double budgetUsage() {
        if (gpuBudgetBytes <= 0) return 0.0;
        return Math.max(0.0, Math.min(1.0, (double) usedGpuBytes / (double) gpuBudgetBytes));
    }

    public boolean hasResident() {
        return residentMaterials > 0;
    }
}
