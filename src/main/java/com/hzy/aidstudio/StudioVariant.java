package com.hzy.aidstudio;

/** 方块自带的材质槽和形态，服务端与渲染器都只读这一份约定。 */
public interface StudioVariant {
    /** 标准材质槽 0–63（物理注册；世界内活跃前缀由 MaterialSlotPolicy 决定）；非标准方块返回 -1。 */
    int materialSlot();

    /** full / slab / stairs / object / void。 */
    String variantName();
}
