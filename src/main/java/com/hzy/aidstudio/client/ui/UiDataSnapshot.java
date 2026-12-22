package com.hzy.aidstudio.client.ui;

/**
 * 客户端只读数据快照。实现方只回答 {@link UiBindings#DATA_PATHS} 白名单中的路径，
 * 未授权路径或不可用数据返回 null；界面层不会拿到 Player/Level 对象。
 */
public interface UiDataSnapshot {
    String get(String path);

    UiDataSnapshot EMPTY = path -> null;
}
