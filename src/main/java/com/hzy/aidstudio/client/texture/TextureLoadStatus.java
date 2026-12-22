package com.hzy.aidstudio.client.texture;

/** 材质当前的加载/驻留状态。前四种为进行中，后四种为稳定态（READY 可被后续 LRU 淘汰为 EVICTED）。 */
public enum TextureLoadStatus {
    /** 已收到头，仍在接收/解压分块。 */
    RECEIVING,
    /** 分块已到齐，工作线程正在解压/解码（PNG 时包括 ImageIO 解码）。 */
    DECODING,
    /** 解码完成，等待主线程在 tick 上传预算内分配显存并分片上传。 */
    WAITING_FOR_GPU,
    /** 已分配显存，正在按每 tick 预算分片上传，尚未提交绑定（仍显示占位或上一修订）。 */
    UPLOADING,
    /** 已提交绑定，渲染自动使用新纹理。 */
    READY,
    /** 失败；绑定保持占位或上一修订，error/message 给出原因。 */
    FAILED,
    /** 曾就绪，因字节预算 LRU 被淘汰并释放显存；绑定回到占位，可按需重新请求。 */
    EVICTED,
    /** 被新请求/登出/主动释放取消。 */
    CANCELLED;

    public boolean inFlight() {
        return this == RECEIVING || this == DECODING || this == WAITING_FOR_GPU || this == UPLOADING;
    }
}
