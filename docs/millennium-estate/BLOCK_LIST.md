# 幸福里小区 · 新方块与材质清单（BLOCK_LIST）

> 与 `E2E_DESIGN.md`（设计冻结 v1.0）配套。清单以**最终修正后蓝图**（7,817 命令）与服务器实测 `aidstudio list` / `aidstudio hdlist` 为准。
> 世界：隔离新世界 `verify/out/millennium-estate/server-run/world`，种子 `xmj1998`，场址 `ox=-166, oz=116, Y0=100`。

## 1. 新材质（11 套，均为 aidstudio 标准材质：每套同时提供 full 整砖 / slab 半砖 / stairs 楼梯，PBR 三图 16×16 默认）

| 设计 id | 中文名 | 默认贴图 | opt-in HD | 设计用途（为何需要新材质） | 实测放置数 |
| --- | --- | --- | --- | --- | ---: |
| `material_0` | 世纪红砖·褪色 | 16×16 三图 | **96 px** | 1–4 号楼外墙大面积褪色红砖、灰缝发白；原版砖块偏鲜红、深板岩瓦偏冷灰 | 1,351 |
| `material_1` | 水刷石墙裙 | 16×16 三图 | **160 px** | 首层墙裙、压顶、腰线带、花坛边石、阳台板；原版石纹无露石颗粒 | 696 |
| `material_2` | 旧白瓷小方砖 | 16×16 三图 | **96 px** | 6 号楼通贴外墙、5 号楼腰线带、门卫室、公告栏展示面白格 | 697 |
| `material_3` | 米黄外墙涂料 | 16×16 三图 | 否（默认 16） | 4/5 号楼、活动室外墙；原版黄陶瓦/桦木纹理不符，涂料水渍细裂 16 已够 | 596 |
| `material_4` | 补丁抹灰 | 16×16 三图 | 否 | 山墙封堵窗/修补抹灰（13 处薄补丁，面积小） | 13 |
| `material_5` | 小区水泥地砖 | 16×16 三图 | **80 px** | 中心广场、前庭大面积铺地；图案简单，80 与 96/160 一起实测任意整数边长 | 267 |
| `material_6` | 旧红灰小方砖 | 16×16 三图 | 否 | 人行道、楼前散水、广场镶边（409 处，近景少） | 409 |
| `material_7` | 墨绿旧漆铁艺 | 16×16 三图 | 否 | 单元门、自行车棚柱/檐、垃圾亭、晾衣架、路灯柱、信箱等铁件 | 94 |
| `material_8` | 沥青屋面 | 16×16 三图 | 否 | 6 栋平屋面防水层（752 处）及车行环路/主路 | 752 |
| `material_9` | 陶土屋面瓦 | 16×16 三图 | 否 | 女儿墙压顶半砖（317 处）与棚顶；原版陶瓦色偏橙、无波形旧肋 | 317 |
| `material_10` | 磨白水磨石 | 16×16 三图 | 否 | 圆桌凳面/凳、3 组长椅（stairs×6）、门槛与部分镶边 | 28 |

- 各材质登记命令回执：`logs/define-receipt.jsonl`（`definefile material_0 … material_10` 全部成功，设计文本均带 `why`）。
- 标准三态实际使用统计（全小区施工）：**full 4,380 / slab 734 / stairs 6 / OBJECT 16 = 5,236**（stairs 仅 `material_10` 长椅 6 块；住宅为平屋面方正立面，铺装/压顶以整砖+半砖为主）。
- HD 源（`logs/readback-sample.json` → `hdlist` 原文）：**4 个，估算逻辑显存 0.58/64.00 MiB**
  - `material_0 r1`：albedo/normal/pbr 各 96 px，PNG 17,912 / 17,277 / 7,356 B，估算 0.11 MiB
  - `material_1 r1`：各 160 px，35,029 / 47,666 / 7,826 B，估算 0.29 MiB
  - `material_2 r1`：各 96 px，13,877 / 8,156 / 8,173 B，估算 0.11 MiB
  - `material_5 r1`：各 80 px，11,478 / 6,683 / 5,086 B，估算 0.07 MiB
  - 上传命令：`aidstudio hdput <key> material_N__albedo.png material_N__normal.png material_N__pbr.png`；HD 源文件在 `assets/hd/`，部署副本在 `server-run/world/aidstudio/hd/`。三图必选；边长取 17–1024 任意整数（本设计用了 80/96/160 三个非 2 次幂）。

## 2. OBJECT 自由体素设计（3 个，均为可放置/可整件清理的逻辑对象）

| 设计 id | 中文名 | 尺寸 | 精度/占用 | 材质槽 | 交互 | 实测放置数 |
| --- | --- | --- | --- | --- | --- | ---: |
| `xmj_round_table` | 磨石圆桌 | 1×1×1 格 | 16 体素/格，724/4096 | 水磨石等 2 槽 | 无 | 2（广场 (-141,101,151)、(-134,101,152)） |
| `xmj_notice_board` | 幸福里公告栏 | 3×2×1 格 | 8 体素/格，2892/3072 | 3 槽（红砖框/白瓷展示面/水刷石压顶） | 简单 interaction（message+sound）+ 主屏绑定程序 `xmj_notice` | 2（广场 (-139,101,147) 锚点，占 x -139..-137、y 101..102、z 147；前庭 (-135,101,159)） |
| `xmj_access_panel` | 单元门禁面板 | 1×1×1 格 | 16 体素/格，329/4096 | 3 槽（薄壳/绿色 LED/按键面，含 emissive） | 简单 interaction（message+sound） | 12（每栋两单元门旁，y=102，北排 z=125 / 南排 z=142） |

- 放置命令均成功（`aidstudio place <id> <x> <y> <z> [variant]`），`aidstudio list` 回读 `xmj_round_table 2 / xmj_notice_board 2 / xmj_access_panel 12` 与计划一致；抽样 41 点全部回读为 `aidstudio:studio_anchor`/对应标准块。
- 多格公告栏：锚点格为 `studio_anchor`，其余 5 格为 `studio_void`（实测 `(-134,101,159)` 与 `(-133,102,159)` 均回读 `Test passed`）。

## 3. 交互程序 `xmj_notice`

| 项 | 值（来自 `aidstudio programs` / `state` 实测） |
| --- | --- |
| 定义 | `programfile xmj_notice` → r1，指令 3，handlers `[use×1]`，screens `[notice]`，vars 10 |
| 绑定 | `aidstudio bind xmj_notice -139 101 147` → 「已绑定交互程序 xmj_notice r1 到实例 -139 101 147」 |
| vars | board_title=「幸福里小区 · 社区公告栏（1998）」；notice_a/b/c=义诊、清洗水池、3 号楼加装电梯意见征询；service_a/b/c=物业值班室内线101、老年活动室开放时间、便民维修内线102/垃圾分类督导员103；green_a/b/c=厨余/可回收/有害投放时间 |
| handler | 常量 `notice` → `open_ui notice` → `halt` |
| screen | `notice` 320×200，3 页（notice / service / green），20 个控件：标签绑定 state 变量 + 按钮 action `ui:page:…` 本地翻页；puzzle 主题（米黄/砖红） |
| 简单 interaction | 公告栏与门禁面板各带 `message` + `sound: minecraft:block.bell.use`；见验收报告实测截图 |

## 4. 原版方块（不新造，直接 `setblock`；最终蓝图 setblock 计数）

| 方块 | 数量 | 用途 |
| --- | ---: | --- |
| `minecraft:air` | 770 | 先清出立面窗洞/门洞/阳台等标准件放置格 |
| `minecraft:light_blue_stained_glass` | 1,217 | 旧蓝绿玻璃窗、玻璃栏板/玻璃阳台 |
| `minecraft:iron_bars` | 126 | 铁艺阳台栏杆、大门铁门叶、健身角杆件 |
| `minecraft:oak_leaves` | 368 | 10 棵乔木树冠与绿篱 |
| `minecraft:oak_log` | 35 | 10 根树干（y 101–104，含 1 格余量） |
| `minecraft:lantern` | 10 | 10 根路灯灯头（实际光源） |
| `minecraft:dirt` | 12 | 花坛内部种植土（整平回填已是 dirt，setblock 为幂等无操作） |
| `minecraft:poppy` / `dandelion` / `cornflower` / `oxeye_daisy` | 5 / 3 / 3 / 1 | 花坛花卉（实测共 12 株） |
| `minecraft:white_concrete` | 6 | 垃圾分类亭桶位标签/分类牌底 |
| `minecraft:oak_sign`（立式） | 2 | 健身角牌、垃圾分类投放点牌 |
| `minecraft:oak_wall_sign`（壁挂） | 16 | 12 块单元楼牌 + 2 块大门欢迎牌 + 门卫室牌 + 活动室南门上方牌 |
| **原版非空气放置合计** | **1,804** | 加上 770 air = 2,574 条原版 setblock；另有 7 条整平 fill（清空 5 + 回填泥土 2）与 1 条草坪 replace（2,110 块） |

- 告示牌 NBT 采用 1.20.1 的 `front_text:{messages:[…],color:"black"},back_text:{…}`；最终蓝图 18 块牌全部为可读中文（实测抽样 `data get block`：`1号楼 / 1单元 / 幸福里 / 1998`、`健身角 / 文明锻炼 · 量力而行`、`社区老年活动室 / 便民服务站 · 无障碍通道`）。
- **未使用**任何其它模组方块；`aidstudio` 自身方块注册名：标准件 `aidstudio:mN_full|slab|stairs`，OBJECT 锚点 `aidstudio:studio_anchor`、占位 `aidstudio:studio_void`（由模组按设计自动生成，不是新增设计）。
