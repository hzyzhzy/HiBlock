package com.hzy.aidstudio.client.texture;

/**
 * {@link TextureNetworkBridge} 自身的调用计数（累计；通道内部计数另见 TextureChannelStats）。
 * headerRejected = headerCalls - headerAccepted；chunkRejected = chunkCalls - chunkAccepted。
 */
public record TextureBridgeStats(
        long headerCalls,
        long headerAccepted,
        long headerRejected,
        long chunkCalls,
        long chunkAccepted,
        long chunkRejected,
        long protocolErrors,
        long channelExceptions,
        long resets,
        long logouts,
        long forgottenKeys,
        long retainedClearedKeys) {

    public static TextureBridgeStats empty() {
        return new TextureBridgeStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
