package com.hzy.aidstudio.client.texture;

/** 通道运行统计快照。 */
public record TextureChannelStats(
        long transfersStarted,
        long chunksAccepted,
        long chunksRejected,
        long duplicateChunks,
        long chunksStaged,
        long bytesStaged,
        long uploadSlices,
        long uploadBytes,
        long uploadCalls,
        long materialsCommitted,
        long staleLateChunkTasks,
        long evictions,
        long failures,
        long timeouts,
        long logouts,
        long usedGpuBytes,
        long peakUsedGpuBytes,
        int residentMaterials,
        int inFlightTransfers,
        long physicalBytes) {

    /** 通道尚未创建时的全零快照（供 TextureNetworkBridge.channelStats() 使用）。 */
    public static TextureChannelStats empty() {
        return new TextureChannelStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0L, 0L, 0, 0, 0L);
    }
}
