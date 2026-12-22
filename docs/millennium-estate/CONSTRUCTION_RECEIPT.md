# 幸福里小区 · 施工蓝图与执行回执（阶段③）

> 所有数字来自实际执行产物，不是估算。现场：隔离服务端 `127.0.0.1:25731`(RCON 25730)，新世界 `server-run/world`；`aidstudio-0.2.0.jar` 09:00:06 快照（`23280D92…`）。
> 工作目录：`aidstudio-forge/verify/out/millennium-estate/`

## 1. 蓝图（AI 程序化生成，施工前冻结 v1.0）

- 生成器：`verify/millennium/blueprint.mjs --ox -166 --oz 116 --y0 100`；输出 `plan/build-commands.json`（约 0.8 MB）与 `plan/build-blueprint.json`。
- 坐标：`ox=-166, oz=116, Y0=100, gy=101`；楼栋/分区/材质见 `E2E_DESIGN.md`、`BLOCK_LIST.md`。
- **最终蓝图 7,817 条命令**：
  - `aidstudio place …` 标准件/OBJECT：**5,236**
  - 原版 `setblock`：**2,574**（其中非空气 1,804 + 清空 air 770）
  - `fill`：**7**（pad 整平：5 片清空 air + 2 片回填泥土）
- 按施工组（`byGroup`）：pad 7 · paving 1,512 · boundary 392 · building_1 836 · building_2 841 · building_3 836 · building_4 841 · building_5 836 · building_6 841 · public 2 · gate 44 · guard_house 49 · activity_room 112 · bike_shed 52 · garbage 37 · furniture 46 · fitness 16 · drying 24 · green 475 · signs 18。
- 按设计（`aidstudio place` 数，合计 5,236）：

| 设计 | 数量 | 设计 | 数量 | 设计 | 数量 |
| --- | ---: | --- | ---: | --- | ---: |
| material_0 | 1,351 | material_5 | 267 | material_10 | 28 |
| material_1 | 696 | material_6 | 409 | xmj_round_table | 2 |
| material_2 | 697 | material_7 | 94 | xmj_notice_board | 2 |
| material_3 | 596 | material_8 | 752 | xmj_access_panel | 12 |
| material_4 | 13 | material_9 | 317 | **合计** | **5,236** |

- 形态分布：full 4,380 · slab 734 · stairs 6 · OBJECT 16。
- 蓝图生成耗时可忽略（Node 本地生成）；施工由 `verify/millennium/build-runner.mjs` 通过本地 RCON 顺序发送（`RconClient idleMs=2`）。

## 2. 资产部署与定义（RCON 回执 `logs/define-receipt.jsonl`）

1. `node verify/millennium/build-assets.mjs` → `assets/`（11 套材质三图、3 OBJECT、程序、HD 源、清单）。
2. 复制到 `server-run/world/aidstudio/{designs,programs,hd}`。
3. `aidstudio definefile material_0..10`、`xmj_round_table`、`xmj_notice_board`、`xmj_access_panel`（14 条，全部 OK）；`programfile xmj_notice`（OK）；`hdput` 4 条（m0 96 / m1 160 / m2 96 / m5 80，全部 OK）。
4. `logs/define-receipt.jsonl`：19 条命令全部 OK。

## 3. 施工执行回执（`logs/build-receipt.jsonl` / `build-receipt-summary.json`）

- 首轮按 09:00 冻结蓝图发送 **7,816 条**命令（与最终 7,817 的差异是活动室壁挂牌的修正，其后追加，见 §4）。
- 实测耗时 **122.043 s**（约 15.6 ms/条，含每 500 条进度日志）。
- 分类统计：
  - `aidstudio place`：全部「已放置」；
  - `setblock` / `fill`：全部「Changed the block」/「Successfully filled N block(s)」；
  - **12 条 `setblock … minecraft:dirt` 返回「Could not set the block」= 幂等无操作**（花坛内部地面在蓝图 Map 中被最终种植土覆盖，未先放 studio 铺装；整平回填时该格已是 dirt，故 setblock 说"已是该方块"）。逐条复核 `/execute if block … minecraft:dirt` 均 `Test passed`，其上的花全部放置成功。**修复类真失败 = 0**。
- 回执文件格式：`logs/build-receipt.jsonl` 每行 `{i, group, cmd, ok, ms, response|error}`；共 7,828 行 = 7,804 条一次成功 + 12 条无操作各重试一次的两条记录。摘要 JSON 已注明 `benignNoops:12, effectiveOk:7816`。

## 4. 施工后实测修正（均有独立回执）

| 次序 | 发现 | 处理 | 回执/证据 |
| --- | --- | --- | --- |
| 1 | 1.20.1 告示牌 BlockEntity NBT 使用 `front_text/back_text.messages`，旧 `Text1..4` 被忽略 → 17 块牌文字为空（`data get block` 实测） | 修改 `signText()`；对每块牌先 `setblock … air` 再放带新 NBT 的牌：17×2=34 条全部 OK | `logs/signs-receipt.jsonl`；回读 `data get block -160 103 126` → `1号楼 / 1单元 / 幸福里 / 1998` |
| 2 | 院内未铺装地面仍是整平回填的棕色泥土 | `fill -166 100 116 -107 100 163 minecraft:grass_block replace minecraft:dirt` → **Successfully filled 2,110 block(s)** | `logs/readback-2.jsonl` 首条 |
| 3 | 活动室原定立牌 `(39,gy,41)`（局部）被后布置的花坛边石同键覆盖，最终蓝图不含该牌 | 修正 `blueprint.mjs` 为南门上方壁挂牌 `oak_wall_sign[facing=south]` @ `(-125,104,157)`；重新生成蓝图（**7,817** 条）；补发 1 条 `setblock` → Changed；`data get block` 回读 `社区老年活动室 / 便民服务站 · 无障碍通道` | `plan/amendment-activity-sign.json`、`logs/amendment-activity-sign-receipt.jsonl`；截图 `manual/accept-19-activity-room-with-sign.png` |
| 4 | 程序绑定 | `aidstudio bind xmj_notice -139 101 147` → 已绑定 r1（状态重置） | `logs/readback-1.jsonl`；`logs/readback-sample.json` 中 `programStateAtNoticeBoard` |

**最终有效命令合计**：原 7,816 条（全执行成功或幂等）＋ 修正牌 1 条 ＋ 告示牌修正 34 条（替代原 17 条放置的 NBT）＋ 草坪 replace 1 条；与最终蓝图 7,817 条等价（其中 17 条告示牌 NBT 以修正版为准）。

## 5. 施工 readback（`logs/readback-sample.json`、`logs/readback-2.jsonl`、`logs/readback-1.jsonl`）

- `aidstudio list`：14 个设计定义齐备；按设计「已放置 N 处」求和 **5,236 = 蓝图 5,236**，逐设计计数与蓝图完全相同（见 §1 表）。此项在长响应里曾因 RCON 跨包截断汉字影响解析，已用完整响应复核并通过总数一致验证（游戏内数据本身无误）。
- **系统性抽样回读**：步长 130 取 41 个 studio 位置，用 `execute if block x y z <期望方块 id>` 回读 → **41/41 `Test passed`，0 不符**（期望 id：标准件 `aidstudio:mN_full|slab|stairs`，OBJECT `aidstudio:studio_anchor`）。
- 定点回读（`readback-2.jsonl`）：1 号楼墙裙 `m1_full`、二层砖墙 `m0_full`、玻璃窗 `light_blue_stained_glass`、阳台半砖板 `m1_slab`、屋面 `m8_full`+`m9_slab` 女儿墙、门禁面板/圆桌/公告栏 `studio_anchor`、公告栏占位格 `studio_void`、广场 `m5_full`、沥青路 `m8_full`、草坪 `grass_block` → 全部 `Test passed`（该文件中另 3 条为我猜错坐标的探针，已由 41 点系统抽样替代）。
- `aidstudio state -139 101 147`：`实例 -139 101 147（xmj_notice_board）程序 xmj_notice r1`，10 个 vars 文案正确，`timers (0/8)`。
- `aidstudio hdlist`：4 源，96/160/96/80，0.58/64.00 MiB（见 `BLOCK_LIST.md`）。
- 告示牌回读：`data get block -160 103 126`、`-129 101 147`、`-125 104 157` 等 NBT 文字正确；其余牌 NBT 由同一生成器/同一批 setblock 回执保证。

## 6. 施工后清理与恢复验证

- 性能压力时临时追加 400 个标准方块（`aidstudio place material_0/1/2/5 … full`，y=119 悬空层），全部成功；随后逐块 `aidstudio remove` **400/400 成功**；`aidstudio list` 放置总数由 5,636 回到 **5,236**（原始状态完全恢复）。详见 `E2E_ACCEPTANCE.md` §5 与 `logs/fps-stress.json`。

## 7. 关键路径索引

- 蓝图：`plan/build-blueprint.json`、`plan/build-commands.json`、`plan/define-commands.json`、`plan/readback-2-commands.json`、`plan/sign-fix.json`、`plan/amendment-activity-sign.json`
- 回执：`logs/define-receipt.jsonl`、`logs/build-receipt.jsonl`、`logs/build-receipt-summary.json`、`logs/signs-receipt.jsonl`、`logs/readback-1.jsonl`、`logs/readback-2.jsonl`、`logs/readback-sample.json`、`logs/amendment-activity-sign-receipt.jsonl`
- 服务器原始日志：`server-run/logs/latest.log`、`server-run/logs/debug.log`
