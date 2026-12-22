package com.hzy.aidstudio.client.texture;

/**
 * 通道预算参数。显存预算按 RGBA8 逻辑内容字节计（每层 width*height*4，不含 mipmap）；
 * 后端按页分配时物理占用可能大于逻辑预算，差异在 statistics().physicalBytes() 如实报告。
 */
public record TextureChannelConfig(
        long gpuBudgetBytes,
        int sliceBytes,
        long uploadBytesPerTick,
        int maxSlicesPerTick,
        long transferTimeoutNanos,
        int maxQueuedChunks) {

    public TextureChannelConfig {
        if (gpuBudgetBytes < 1024L * 1024L) throw new IllegalArgumentException("gpuBudgetBytes 过小");
        if (sliceBytes < 256 || sliceBytes > 16 * 1024 * 1024) throw new IllegalArgumentException("sliceBytes 越界");
        if (uploadBytesPerTick < 256) throw new IllegalArgumentException("uploadBytesPerTick 过小");
        if (maxSlicesPerTick < 1) throw new IllegalArgumentException("maxSlicesPerTick 必须 >= 1");
        if (transferTimeoutNanos < 1_000_000L) throw new IllegalArgumentException("transferTimeoutNanos 过小");
        if (maxQueuedChunks < 1) throw new IllegalArgumentException("maxQueuedChunks 必须 >= 1");
    }

    /** 96 MiB 显存预算；每片最多 256 KiB，每 tick 最多 1 MiB / 8 片；30 秒无分块超时；接收队列 384 块。 */
    public static TextureChannelConfig defaults() {
        return new TextureChannelConfig(
                96L * 1024 * 1024,
                256 * 1024,
                1024L * 1024,
                8,
                30_000_000_000L,
                384);
    }

    public TextureChannelConfig withGpuBudgetBytes(long value) {
        return new TextureChannelConfig(value, sliceBytes, uploadBytesPerTick, maxSlicesPerTick, transferTimeoutNanos, maxQueuedChunks);
    }

    public TextureChannelConfig withSliceBytes(int value) {
        return new TextureChannelConfig(gpuBudgetBytes, value, uploadBytesPerTick, maxSlicesPerTick, transferTimeoutNanos, maxQueuedChunks);
    }

    public TextureChannelConfig withUploadBytesPerTick(long value) {
        return new TextureChannelConfig(gpuBudgetBytes, sliceBytes, value, maxSlicesPerTick, transferTimeoutNanos, maxQueuedChunks);
    }

    public TextureChannelConfig withMaxSlicesPerTick(int value) {
        return new TextureChannelConfig(gpuBudgetBytes, sliceBytes, uploadBytesPerTick, value, transferTimeoutNanos, maxQueuedChunks);
    }

    public TextureChannelConfig withTransferTimeoutNanos(long value) {
        return new TextureChannelConfig(gpuBudgetBytes, sliceBytes, uploadBytesPerTick, maxSlicesPerTick, value, maxQueuedChunks);
    }

    public TextureChannelConfig withMaxQueuedChunks(int value) {
        return new TextureChannelConfig(gpuBudgetBytes, sliceBytes, uploadBytesPerTick, maxSlicesPerTick, transferTimeoutNanos, value);
    }
}
