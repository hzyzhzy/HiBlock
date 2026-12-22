package com.hzy.aidstudio.client.texture;

/**
 * 独立高清贴图通道中的三种材质图。ordinal 同时是协议里的通道序号，
 * 位序决定 {@link TextureTransferHeader#channelMask()} 的组合。
 */
public enum TextureChannelType {
    /** RGBA8 反照率，A 为透明度。 */
    ALBEDO(0, 1, "albedo"),
    /** RGBA8 切线空间法线，中性值 (128,128,255,255)。 */
    NORMAL(1, 2, "normal"),
    /** RGBA8 打包 PBR：R=AO，G=roughness，B=metalness，A=emissive。 */
    PBR(2, 4, "pbr");

    private static final TextureChannelType[] VALUES = values();

    private final int protocolIndex;
    private final int maskBit;
    private final String key;

    TextureChannelType(int protocolIndex, int maskBit, String key) {
        this.protocolIndex = protocolIndex;
        this.maskBit = maskBit;
        this.key = key;
    }

    public int protocolIndex() {
        return protocolIndex;
    }

    public int maskBit() {
        return maskBit;
    }

    public String key() {
        return key;
    }

    public static TextureChannelType byOrdinal(int ordinal) {
        if (ordinal < 0 || ordinal >= VALUES.length) {
            throw new TextureProtocolException(TextureError.PROTOCOL, "未知通道序号 " + ordinal);
        }
        return VALUES[ordinal];
    }

    /** 按 ALBEDO、NORMAL、PBR 顺序列出掩码中声明的通道。 */
    public static TextureChannelType[] declared(int channelMask) {
        TextureChannelType[] all = VALUES;
        int count = Integer.bitCount(channelMask & 7);
        TextureChannelType[] out = new TextureChannelType[count];
        int at = 0;
        for (TextureChannelType type : all) {
            if ((channelMask & type.maskBit) != 0) out[at++] = type;
        }
        return out;
    }
}
