package com.hzy.aidstudio.client.texture;

/**
 * 客户端运行时单例：默认配置 + GL 纹理数组后端（每页 8 层）+ 内置工作线程池。
 *
 * <p>只在物理客户端、GL 上下文就绪后使用。主代理接入时：
 * ClientTickEvent.END 调 {@link #tick()}；LoggingOut 调 {@link #onLogout()}；
 * 收到独立贴图通道消息时调 {@link #channel()} 的 beginTransfer/acceptChunk；渲染器每帧调 {@link #bindingFor(String)}。
 * 不要从专用服务器代码路径引用本类。
 */
public final class TextureChannelRuntime {
    public static final int GL_LAYERS_PER_PAGE = 8;

    private static volatile TextureChannel channel;

    private TextureChannelRuntime() {
    }

    /** 首次调用会创建 GL 纹理数组后端并上传三张占位层，必须在 GL 上下文可用的渲染线程调用。 */
    public static TextureChannel channel() {
        TextureChannel c = channel;
        if (c == null || c.isClosed()) {
            synchronized (TextureChannelRuntime.class) {
                c = channel;
                if (c == null || c.isClosed()) {
                    c = new TextureChannel(TextureChannelConfig.defaults(),
                            new GlTextureArrayBackend(GL_LAYERS_PER_PAGE));
                    channel = c;
                }
            }
        }
        return c;
    }

    /** 客户端 tick：仅当通道已被创建过才推进上传；不懒初始化，避免在服务器/主菜单触发 GL 调用。 */
    public static void tick() {
        TextureChannel c = channel;
        if (c != null && !c.isClosed()) c.tickUploads();
    }

    /** 登出：取消未完成传输并释放全部驻留纹理层；占位层保留供下次登录复用。 */
    public static void onLogout() {
        TextureChannel c = channel;
        if (c != null) c.onLogout();
    }

    /** 客户端关闭时调用：登出清理并删除 GL 纹理（含占位层），关闭工作线程池。 */
    public static void shutdown() {
        TextureChannel c;
        synchronized (TextureChannelRuntime.class) {
            c = channel;
            channel = null;
        }
        if (c != null) c.close();
    }

    /** 渲染用：当前材质绑定；未加载/未就绪/失败/被淘汰时返回共享占位绑定。 */
    public static TextureBinding bindingFor(String materialId) {
        return channel().bindingFor(materialId);
    }

    /** 只查询、不创建通道：未创建时返回 null。 */
    public static TextureChannel existingChannel() {
        return channel;
    }
}
