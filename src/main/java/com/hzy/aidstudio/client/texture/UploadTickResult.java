package com.hzy.aidstudio.client.texture;

/** 一次 {@link TextureChannel#tickUploads()} 的结果，可据此核对每 tick 预算。 */
public record UploadTickResult(long bytesUploaded, int slices, int completedMaterials, int evictedMaterials, int queuedTransfers) {
}
