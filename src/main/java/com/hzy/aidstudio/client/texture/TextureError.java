package com.hzy.aidstudio.client.texture;

/** 可查询的失败/取消原因码；成功路径为 null。 */
public enum TextureError {
    /** 协议头或帧字段非法。 */
    PROTOCOL,
    /** 分块序号/通道/长度越界。 */
    CHUNK_BOUNDS,
    /** zlib 解压失败、截断或长度不符。 */
    DECOMPRESS,
    /** PNG 文件无法解码。 */
    PNG_DECODE,
    /** PNG 实际尺寸与协议声明不一致。 */
    PNG_SIZE_MISMATCH,
    /** 收到的载荷总长与声明不符。 */
    PAYLOAD_SIZE,
    /** 显存后端分配或上传抛错。 */
    GPU_ERROR,
    /** 单材质需求已超过通道总预算，无法驻留。 */
    BUDGET_EXCEEDED,
    /** 传输超时。 */
    TIMEOUT,
    /** 接收队列达到上限，本次传输被放弃；上层可重试。 */
    OVERPRESSURE,
    /** 未知的 transferId。 */
    UNKNOWN_TRANSFER,
    /** 被新 revision/新请求或主动操作取消。 */
    CANCELLED,
    /** 内部异常。 */
    INTERNAL
}
