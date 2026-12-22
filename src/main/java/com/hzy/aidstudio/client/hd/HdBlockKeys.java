package com.hzy.aidstudio.client.hd;

/** 默认方块各材质在图8/高清通道中的材质键约定（与 TextureNetworkBridge/服务端 hdput 对齐）。 */
public final class HdBlockKeys {
    private HdBlockKeys() {}

    /** 标准材质槽 0..15 的键：material_0 … material_15（与 DesignDef.id 一致）；非法槽返回 null。 */
    public static String standard(int slot) {
        return slot >= 0 ? "material_" + slot : null;
    }

    /** OBJECT 第 materialIndex 张材质（0-based，cells 中值 = materialIndex+1）的键：designId + "#" + materialIndex。 */
    public static String object(String designId, int materialIndex) {
        if (designId == null || designId.isEmpty() || materialIndex < 0) return null;
        return designId + "#" + materialIndex;
    }

    /** 某设计/槽的材质键数组；标准用 material_N，对象用 designId#i。 */
    public static String[] forMesh(boolean object, String designId, int slot, int materialCount) {
        int n = Math.max(0, materialCount);
        String[] keys = new String[n];
        if (object) {
            for (int i = 0; i < n; i++) keys[i] = object(designId, i);
        } else {
            String key = standard(slot);
            for (int i = 0; i < n; i++) keys[i] = key;
        }
        return keys;
    }

    /** 供外部/测试确认 key 是否符合 t15 协议字符集（[A-Za-z0-9_.:/#-]{1,96}）。 */
    public static boolean isValidKey(String key) {
        return key != null && key.matches("[A-Za-z0-9_.:/#-]{1,96}");
    }
}
