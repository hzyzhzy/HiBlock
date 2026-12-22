package com.hzy.aidstudio.client.texture;

/** 可查询的材质加载状态快照（不可变）。 */
public record TextureProgress(
        String materialId,
        long revision,
        long transferId,
        TextureLoadStatus status,
        long bytesReceived,
        long bytesTotal,
        int chunksReceived,
        int chunksTotal,
        long bytesUploaded,
        long bytesToUpload,
        TextureError error,
        String message,
        boolean placeholder) {

    public boolean failed() {
        return status == TextureLoadStatus.FAILED;
    }

    public boolean ready() {
        return status == TextureLoadStatus.READY;
    }

    /** 接收/解码进度（按解压后的载荷字节计，PNG 通道按其文件字节计）。 */
    public double receiveFraction() {
        if (bytesTotal <= 0) return 0.0;
        return clamp((double) bytesReceived / (double) bytesTotal);
    }

    /** 上传进度（按 RGBA8 字节计）。 */
    public double uploadFraction() {
        if (bytesToUpload <= 0) return 0.0;
        return clamp((double) bytesUploaded / (double) bytesToUpload);
    }

    private static double clamp(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }
}
