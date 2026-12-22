# HiBlock 动态物品图标与手持渲染

## 已实现

- AI 定义或修订 `material_N` 后，创造物品栏、快捷栏物品图标与第一人称/第三人称手持模型读取 `ClientDesignStore` 当前 revision 的 16×16 albedo 动态贴图，不进入 Minecraft 默认方块图集。
- 整砖使用方形平面图标；半砖使用下半矩形；楼梯使用 L 形轮廓。非 GUI 上下文（手持、掉落物、展示框）使用对应标准形态的三维网格和同一动态贴图。
- 所有标准物品共用一个 `StudioItemClient` 扩展与 `StudioItemRenderer` 单例，不按物品/帧创建纹理；revision 改变或登录后下次渲染直接取新图，登出/资源重载后释放。
- 物品模型共 192 个 `m0_full`…`m63_stairs`，均继承 `aidstudio:item/studio_block_item`（`builtin/entity`），含 GUI、第一/第三人称左右手、掉落、展示框的显示变换。

## 证据

- 真实 Forge 1.20.1 客户端截图 `verify/out/t25-item/manual/t25-hand-r1.png`（归档 `docs/assets/hiblock-dynamic-hand-hotbar.png`）：手持烟熏陶土整砖已显示真实砖纹，快捷栏前三格显示整砖／半砖／楼梯的对应轮廓与材质颜色。
- 纯 Java 图标轮廓测试 `StudioItemIconLayoutTest` 114/114 通过。
- 完整 Gradle 构建（含重混淆）通过；最终包内包含 `StudioItemClient`、`StudioItemRenderer`、`StudioItemIconLayout` 与全部 192 个物品模型。

## 边界

- 物品渲染当前跟随 **16×16 动态 albedo 与 revision**；高清 `GL_TEXTURE_2D_ARRAY` 的 albedo/normal/PBR 三通道仍用于世界方块，尚未用于物品图标或手持模型。因此 AI 选大尺寸高清时，世界会升级为高清，但物品图标仍使用同一定义的16位基础外观。
- 本功能不改变配方、堆叠、方块放置逻辑；实际使用的方块材质由槽位和运行时设计定义决定。
- `t25` 上游会话在最终汇总前遇到网络中断；上述实现和构建由主代理落盘核对完成。
