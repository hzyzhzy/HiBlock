package com.hzy.aidstudio.client.texture;

/**
 * 渲染端每帧读取的不可变绑定：三个通道各指向一个数组层（未声明或占位时指向占位层）。
 * placeholder=true 表示整个材质尚无可用纹理；渲染直接采样占位层，绝不等待加载。
 */
public final class TextureBinding {
    private final String materialId;
    private final long revision;
    private final long generation;
    private final boolean placeholder;
    private final int channelMask;
    private final GpuSlot[] slots;

    private TextureBinding(String materialId, long revision, long generation, boolean placeholder,
                           int channelMask, GpuSlot[] slots) {
        if (slots == null || slots.length != 3) throw new IllegalArgumentException("slots 必须含三个通道");
        for (GpuSlot slot : slots) {
            if (slot == null) throw new IllegalArgumentException("通道槽位为空");
        }
        this.materialId = materialId;
        this.revision = revision;
        this.generation = generation;
        this.placeholder = placeholder;
        this.channelMask = channelMask;
        this.slots = slots.clone();
    }

    public static TextureBinding placeholder(String materialId, GpuSlot albedo, GpuSlot normal, GpuSlot pbr) {
        return new TextureBinding(materialId, -1, 0, true, 0, new GpuSlot[]{albedo, normal, pbr});
    }

    public static TextureBinding resident(String materialId, long revision, long generation, int channelMask,
                                          GpuSlot albedo, GpuSlot normal, GpuSlot pbr) {
        return new TextureBinding(materialId, revision, generation, false, channelMask,
                new GpuSlot[]{albedo, normal, pbr});
    }

    public String materialId() {
        return materialId;
    }

    public long revision() {
        return revision;
    }

    /** 每次成功提交递增；渲染可据此判断绑定已自动替换，无需资源重载。 */
    public long generation() {
        return generation;
    }

    public boolean placeholder() {
        return placeholder;
    }

    /** 非占位绑定时为真实传入的通道组合；占位绑定为 0。 */
    public int channelMask() {
        return channelMask;
    }

    public GpuSlot slot(TextureChannelType type) {
        return slots[type.ordinal()];
    }

    /** 该通道是否携带真实纹理（否则槽位指向占位层）。 */
    public boolean isNative(TextureChannelType type) {
        return !placeholder && (channelMask & type.maskBit()) != 0;
    }

    @Override
    public String toString() {
        return "TextureBinding{" + materialId + "@" + revision + ", gen=" + generation
                + ", placeholder=" + placeholder + ", mask=" + channelMask + "}";
    }
}
