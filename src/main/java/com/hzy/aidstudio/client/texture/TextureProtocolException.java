package com.hzy.aidstudio.client.texture;

/** 协议或解码错误；{@link #error()} 会进入可查询的失败状态。 */
public final class TextureProtocolException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final TextureError error;

    public TextureProtocolException(TextureError error, String message) {
        super(message);
        this.error = error;
    }

    public TextureProtocolException(TextureError error, String message, Throwable cause) {
        super(message, cause);
        this.error = error;
    }

    public TextureError error() {
        return error;
    }
}
