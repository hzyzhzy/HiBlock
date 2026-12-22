# 幸福里小区 · 端到端验收报告（t23 / release-reviewer）

> 结论先行：**在 §0 所述快照与范围内，阶段①勘探 → ②设计冻结 → ③AI 全自动整群施工 → ④真实探针客户端验收 全链路通过（有界通过）**。
> 未发现本链路内的 Blocker/High；有 1 项 Low 界面排版观察、若干未覆盖边界；**最终 HiBlock（10:21）包不在本次实机快照内**（见 §0 / §7）。

## 0. 被测对象（快照钉死）

- **实机/施工运行代码**：隔离 dev 副本 `src/main` 201 个文件（服务端副本建于 09:06、客户端副本建于 09:31），对应成品 `build/libs/aidstudio-0.2.0.jar` **2026-12-22 09:00:06 / 449,020 B / 305 条目 / SHA-256 `23280D925A50CD4D758DE1789619BCE662849AC28AAE7E822D6EC6672B6DBFCD`**（含 t19 `HdGeometryCache`、t21 任意分辨率协议 `TextureProtocol`；`mods.toml 0.2.0`）。
- **端口/实例**：`127.0.0.1:25731`（游戏）、`25730`（RCON，密码仅本机隔离 server.properties）；客户端 runClient 探针读 `client-run/mcdev-probe.json`（三次会话 port 59079 → 56297 → 53168）；世界日志 `server-run/logs/latest.log`、客户端 `client-run/logs/latest.log`。
- **新世界**：`server-run/world`（种子 `xmj1998`；开始前 `aidstudio list/hdlist/programs/placements` 均空、0 玩家）。与生产服及 `verify/out/fullchain` 展示世界/预置/程序/方块完全隔离。
- **⚠️ 仓库快照之后的变动（必须由发布负责人处理）**：验收进行中仓库继续改动——09:27:27 `aidstudio-0.2.0.jar` 又被重打（448,965 B / `BC296D7A…`）；09:54 产出 `dist/aidstudio-forge-0.2.0-source.zip`；**10:12–10:21 改名 HiBlock**：新增 `StudioBlockItem.java`、`lang/en_us.json`、`lang/zh_cn.json`，`AIStudio.java` 增加 `CreativeModeTab` 注册并改物品注册（当前 `src/main` 204 文件）；产出 `build/libs/HiBlock-0.2.0.jar` 与 `dist/HiBlock-0.2.0.jar`（**452,051 B / 10:21:52 / SHA-256 前缀 `F29D62C638F4B268…`**）。本报告**未**加载这些后续构建。检查时 `docs/REAL_CLIENT_VALIDATION.md` 第 48 行写的是「HiBlock 448,981 B / `2874EC2F…`」，与 10:21 实际产物（452,051 B / `F29D62C6…`）不一致，属文档滞后/再重打漂移，发布前必须同步并补一次最终包短实机冒烟。

## 1. 阶段① 勘探（摘要）

详见 `E2E_DESIGN.md` §1 与 `../../verify/out/millennium-estate/survey/survey-record.json`（原始 `survey/*.json`）。
- 草甸/山地丘陵；粗测 2 片（156+169 列，共 6,568 次探测）后选草甸场址中心 (-136,140)，细测 60×48（步长 2，720 列，12,240 次 RCON 探测）：**高度 91–105（中位 98），无树、无水体、无人工结构**。
- 定址 **ox=-166, oz=116, Y0=100, gy=101**；整平清空 y84–128 后回填 y84–100 泥土（7 条 fill 分片），院内草坪用 grass_block 替换 2,110 块。

## 2. 阶段② 设计冻结

`E2E_DESIGN.md`（设计冻结 v1.0）＋ `BLOCK_LIST.md`。要点：60×48 小区；6 栋 16×7×5 层两排住宅（1998–2003 六种立面/阳台/屋顶设备差异）；大门+门卫室+活动室+健身角+垃圾亭+车棚+晾衣架+路灯+广场；11 套标准材质（7 套默认 16；4 套 opt-in HD **96/160/96/80**，逻辑显存 0.58 MiB）；3 个确需 OBJECT；2 个简单 interaction；1 个声明式公告屏程序（3 页 20 控件 10 vars）。

## 3. 阶段③ AI 全自动施工（摘要）

详见 `CONSTRUCTION_RECEIPT.md`。最终蓝图 **7,817 条**（5,236 aidstudio 放置 + 1,804 非空气原版 + 770 air 清空 + 7 fill）。首轮 7,816 条经本地 RCON 自动顺序发送，**122.043 s**；**修复类失败 0**（12 条 `setblock dirt` 为幂等无操作，已复核目标状态正确）。施工后修正：17 块告示牌 NBT（含先清空 34 条全部 OK；回读中文正确）、草坪 2,110 块、补设活动室壁挂牌 1 条（原位置被花坛边石覆盖的蓝图缺陷，已修正设计并回读 NBT）。程序绑定主公告栏成功（状态显示 `xmj_notice r1` 与全部 vars）。
**Readback**：`aidstudio list` 逐设计放置数求和 **5,236 = 计划 5,236**；系统抽样 **41/41 个方块回读一致**；hdlist 4 源 96/160/96/80；定点回读墙/窗/阳台/屋面/门禁/圆桌/公告栏锚点与 void/铺装/草坪均通过。

## 4. 阶段④ 真实探针客户端验收

真实 GPU 客户端：隔离 dev `runClient`，854×480 隐藏探针窗口，`guiScale=2.0`，原版客户端 + aidstudio + mcdev_probe；启动时客户端日志 `[aidstudio][hd-block] geometry cache cleared (resource-reload)`；三会话均通过探针本地 HTTP（`X-Mcdev-Token`）操作：`/connect`、`/status`、`/screenshot`、`/input/key|tap|mouse`、`/ui/click`、`/command`（注：DSH 的 `mcdev_use` 工具走 `/player/use` 在本探针版本 404，故右键用 `/input/mouse {button:1,action:1→0}` 真实事件完成）。

### 4.1 会话与 HD 通道证据

| 会话 | 启动/进入 | 结果（客户端 latest.log 原文摘要） |
| --- | --- | --- |
| S1 | 09:32:13 启动；首次 `/connect` 在 ConnectScreen 等约 30 s 后回 DisconnectedScreen（服务端日志显示已发出 22 条 FML 握手 ticking 包后 `Dev lost connection`——一次性握手超时，未定位到根因；随后重试即成功） | 09:37:47 Connected to a modded server；**09:38:54 `unified shader ready program=15`**；`HD active key=material_5 rev=1 gen=4`、`material_1 rev=1 gen=2`、`material_2 rev=1 gen=3`、`material_0 rev=1 gen=1` |
| S2 | 重启客户端（清除探针 tap 残留按键），10:20:09 起；重新 `/connect` | 10:20:20 再次 `unified shader ready program=15`；**重连后 4 个 HD key 重新上传/激活**（gen 4/3/2/1）。证明登录同步/重连路径可用 |
| S3 | 再次重启用于干净 FPS 采样；新探针 port 53168 pid 38908 | 10:30:26–27 `unified shader ready program=15` + 4 条 `HD active key=…`；本次日志 **aidstudio WARN/ERROR = 0** |

→ t21 的任意整数 HD 边长在此真实 GPU 上被实际走通：**80 / 96 / 160 px 三组（material_0 96、material_1 160、material_2 96、material_5 80）全部激活并出现在目视截图中**（红砖/水刷石/白瓷小方砖/水泥地砖近景纹理清晰）。

### 4.2 真实截图（已用探针 `/screenshot` 保存于 `../../verify/out/millennium-estate/manual/`）

**已亲目视核对**（read_image）：`accept-01-gate-approach.png`（从南入口穿门望入：广场地砖、公告栏、5 号楼米黄+白砖带+玻璃阳台+蓝绿窗、绿铁艺单元门、门禁面板、楼牌、花坛、圆桌椅、绿篱）、`shot-11-overview-south.png` / 同机位重拍 `accept-16-overview-south.png`（高空俯瞰：6 栋两排不同立面/阳台/屋顶女儿墙/太阳能，广场、前庭、大门、围墙、草坪与周边山地草甸）、`diag-z162.png` / 同机位 `accept-02-plaza-from-forecourt.png`、`accept-19-activity-room-with-sign.png`（活动室立面、双开门、平屋顶与南门上方新壁挂牌——牌部分被教程提示遮挡）、`ui-01-after-rightclick.png`、`ui-03-green-page.png`、`ui-06-access-panel-chat.png`。
**其余已采集且文件尺寸正常（未逐张目视，作为原始证据留档）**：`accept-03-gate-from-plaza.png`(406,503 B)、`accept-04-rowS-b5-facade.png`(509,866)、`accept-06-rowS-east-b6.png`(261,692)、`accept-07-rowN-redbrick-b2.png`(601,512)、`accept-10-activity-room.png`(612,860)、`accept-11-fitness-corner.png`(429,483)、`accept-12-tables-stools.png`(393,995)、`accept-13-guard-gate.png`(627,668；首轮 shot-09 同机位已目视：门卫室、红砖/白砖住宅、公告栏、花坛、路灯、车棚与垃圾亭)、`accept-14-garbage-station.png`(186,409)、`accept-15-bike-shed.png`(321,150)、`accept-17-overview-southeast.png`(599,306)、`accept-18-overview-north.png`(298,255)、`diagnostic/diag-B`（5 号楼立面含门禁面板与楼牌）、`diag-E/H/z162` 等。
**不推荐作为展示图的机位**（相机贴到长椅/棚柱/花坛边石等近物，画面为大块材质特写；属机位选择问题，非渲染缺陷）：`accept-05`、`accept-08`、`accept-09` 及对应 `retake-08/dbg-shed-b` 等，仍留档。

![高空俯瞰：六栋两排 + 广场/前庭/大门/围墙](../../verify/out/millennium-estate/manual/accept-16-overview-south.png)
![前庭望广场与 5 号楼立面](../../verify/out/millennium-estate/manual/accept-02-plaza-from-forecourt.png)
![社区公告屏页面切换后的垃圾分类页](../../verify/out/millennium-estate/manual/ui-03-green-page.png)

### 4.3 交互验收（真实右键/键盘/UI 点击）

| 项 | 操作 | 实测结果 |
| --- | --- | --- |
| 公告栏简单交互 + 打开程序屏 | 站于 (-137.5,101,150.5) 面向公告栏；`/input/mouse` 右键按下→松开 | `/status.screen = "StudioProgramScreen"`；截图背景 chat 可见简单 interaction 提示「幸福里社区公告栏：本周六上午9点义诊…周三 8:00–11:00 清洗水池…」；证明 `use` handler `open_ui notice` 打开界面 |
| 公告屏翻页 | `/ui/click`（**space:"pixel"**，guiScale 2）：点「便民服务 →」像素 (216,384) → 再点「垃圾分类 →」(416,384) → 点「← 社区公告」(216,384) | 三次 `clicked:true`；截图 34,033 B（SHA-256 前缀 `DA11455839A1`）→ 33,237 B（`641AAB5E47CF`）→ 34,706 B（`5ED2F4D80E64`）各不相同；**目视 ui-03** 显示垃圾分类三行文案（厨余 7:00–9:00/18:00–20:00、可回收周二五、有害每月第一个周六）与「← 社区公告」「← 便民服务」按钮；翻页真实生效 |
| ESC 关闭 | `/input/tap {key:"ESCAPE",ms:120}` → 返回 key 256 | `/status.screen=""，inWorld=true`；恢复第一人称世界 |
| 门禁面板简单交互 | 站于 1 号楼 1 单元门旁 (−159.5,101,127.3) 面向面板；右键按下→松开 | 不开界面（仍 inWorld、screen 空）；**目视 ui-06**：近景为墨绿薄壳+绿色发光 LED 屏+三枚按键的水磨石框面板，聊天栏显示「幸福里 3 单元门禁：滴——请刷卡或按铃（演示）。访客请呼叫门卫室 101。」 |
| 音效（2 个 interaction 的 `minecraft:block.bell.use`） | 服务端 `playSound` 已随交互触发 | **未做听感验证**（探针只能截图/读日志，无法录音）；按未验证项如实列边界，不宣称"听了正常" |

**界面观察（Low，非阻塞）**：`ui-01` 与 `ui-03` 中公告屏左上角的标题标签「幸福里小区 · 社区公告栏」与页签行「社区公告/便民服务/垃圾分类」有字体重叠（我们程序的 title 标签 y=8 与组件绘制的页签区相压）。文案与按钮功能不受影响。建议出最终包前把 title 下移或删除该独立标题标签，使页签独占首行。

### 4.4 可步行动线 / 碰撞 / 门槛（`logs/functional-tests.json`，坐标来自 `/data get entity Dev Pos`）

| 测试 | 操作与观测 | 结论 |
| --- | --- | --- |
| 从场外穿大门走到广场 | `tp Dev -137.5 101 164.5 180 0`，真实 `W` 键前行；位置序列 z：**164.5 → 156.34 → 148.30**，y 恒 **101.0**，x 恒 -137.5；最终停在 z=148.3（被广场公告栏 OBJECT 实体格挡住，公告栏实体在 z=147..148、玩家半宽 0.3 → 148.3 正好贴合） | **通过**：大门洞口可通过、广场铺装连续无掉落；同时验证了多格 OBJECT 的**实体碰撞** |
| 正对 5 号楼南墙直走 | 起点 (-137.5,101,143.3)，持续 W 1.5 s 后仍 **(-137.5,101,143.3)**（南墙实体在 z=142..143，玩家半宽 0.3） | **通过**：被墙体正确阻挡，未穿墙 |
| 入户水磨石门槛半砖（顶 y=100.5） | ① 自动走：从铺装面 y=101 前行至 1 号楼 1 单元门前，终态 **(-160.5, 100.5, 126.3)**：y 从 101 降到 100.5（站上半砖），z 被关闭的单元门挡在 ≈126.3（门在 z=125..126 + 0.3）；② 无按键复核：`tp … -160.5 101 126.63` 后 2 s 读 **(-160.5,100.5,126.63)** | **通过**：半砖碰撞顶面 y=100.5、可自动从铺装下行至门槛、门/墙阻挡有效（门槛仅差 0.5 格，无卡滞） |

**工具学备注**：探针 `/input/tap` 的 W 键释放不彻底——同一客户端进程内按下后继续前行（我们通过重启客户端会话解决；`/input/key {action:0}` 未能清除）。这是探针输入注入的局限，不是模组/世界问题；行走/碰撞数据仍为真实键盘事件驱动的物理位移，测试脚本已按实际观测记录。

### 4.5 性能采样与小规模压力（`logs/fps-stress.json`，S3 会话，14×250 ms `/status.fps` 采样）

环境：854×480 隐藏探针客户端；`options.txt`：`fov 0.0`、`renderDistance 4`、`guiScale 3`(实测 2)、60 FPS 上限；dev runClient + 最终 0.2 源码快照；服务端同机隔离服。**这些数字只代表该小窗口/低视距/单玩家/短采样条件，不外推到全屏、高视距、多玩家或长时间。**

| 场景 | 样本（fps） | min / 中位 / max / 均值 |
| --- | --- | --- |
| 基线 A：大门内前庭望广场与 5 号楼 | 38,38,38,43,43,43,43,42,42,42,41,41,41,41 | 38 / 42 / 43 / **41.1** |
| 基线 B：广场中轴望 5 号楼+公告栏 | 49,48,48,48,48,43,43,43,44,44,44,44,49,49 | 43 / 48 / 49 / **46.0** |
| 基线 C：广场北侧重望南排立面 | 52×6,54×4,59×4 | 52 / 54 / 59 / **54.4** |
| **压力**：基线 A 机位 + 临时追加 **400 个**标准方块（20×20 悬空层 y=119，material_0/1/2/5 full 循环；`place` 400/400 成功，共 6,207 ms） | 36,40,40,40,42,42,42,42,39,39,39,39,33,33 | 33 / 40 / 42 / **39.0** |
| **恢复**：`aidstudio remove` 400/400 成功（6,338 ms）后同机位 | 42,42,38,38,38,42,42,42,42,43,43,43,43,45 | 38 / 42 / 45 / **41.6** |

- `aidstudio list` 合计：压力中 **5,636**（=5,236+400）→ 清理后 **5,236**，世界恢复原始设计。
- 观察：此整群场景在 854×480 下约 **40–55 fps**（比之前空场景/小样本的 58–60 低，属预期负载变大）；追加 400 个标准件后本机位均值 41.1→39.0（约 −5%），恢复后 41.6，未见崩溃、卡死或花屏。采样截图：`manual/fps-baseline-view_gate_plaza.png`、`…plaza_board.png`、`…plaza_north_rowS.png`、`manual/stress-01-plus400-blocks.png`。
- 未测：>400 追加、全屏分辨率、远视距/光影、多玩家、多小时稳定性、逐帧重建基准。

## 5. 覆盖矩阵（需求 → 证据）

| 验收点 | 结果 | 证据 |
| --- | --- | --- |
| 阶段①勘探：新世界测绘并记录 | 通过 | `survey/*.json`、`survey-record.json`、`E2E_DESIGN.md` §1 |
| 阶段②设计冻结：主题/分区/6 栋差异/材质策略/标准件优先/HD opt-in 理由/OBJECT 理由/交互目的 | 通过 | `E2E_DESIGN.md`、`BLOCK_LIST.md` |
| 阶段③全自动整群施工：定义→HD→绑定→批量放置→修正→readback | 通过 | `CONSTRUCTION_RECEIPT.md`、`plan/*`、`logs/*` |
| 新世界初始空 → 最终 14 设计 / 4 HD / 1 程序 / 5,236 放置 | 通过 | `logs/readback-sample.json`、`aidstudio list` 原文 |
| HD 任意整数尺寸 80/96/160 真实 GPU 激活 | 通过 | 三会话 `HD active key` + `unified shader ready program=15`；目视纹理 |
| 可步行/碰撞/门槛（适老平进平出） | 通过 | `logs/functional-tests.json` + 截图 |
| 社区公告屏程序：右键打开、3 页本地翻页、ESC 关闭 | 通过（Low 排版观察） | `manual/ui-01…ui-05`、`logs/functional-tests.json` |
| 简单 interaction：公告栏 + 门禁面板 | 消息通过；音效未听测 | `manual/ui-06-access-panel-chat.png`、`ui-01` 背景 chat |
| 截图/目视主要组团 | 通过（hero 图已目视） | §4.2 |
| FPS 采样 + 小规模压力 + 清理恢复 | 通过（带条件） | `logs/fps-stress.json` |

## 6. 未实现边界与已知限制（不夸大）

1. **最终包范围**：本报告绑定 09:00/09:06–09:31 源码快照（`23280D…`）；09:27 重打 `BC296D7A…`、10:12–10:21 的 HiBlock 改名 + 创造模式标签页/`StudioBlockItem`/语言文件改动**未在本次实机验证**。发布前：对最终 `HiBlock-0.2.0.jar` 做一次短冒烟（进世界看 HD 激活 + 右键公告屏 + 创造物品栏可见），并同步 README/FINAL_STATUS 中的名字/大小/hash（检查时文档写的 `448,981 B/2874EC…` 与实际 10:21 `452,051 B/F29D62C6…` 不一致）。
2. **输入注入局限**：探针 tap 会粘住 W；`/ui/click` 默认像素坐标需传 guiScale=2 后的像素；`mcdev_use` 调用的 `/player/use` 在本探针 jar 404。我们以真实 `/input/mouse`、`/input/tap`、`/ui/click` 完成交互；音效只验证到服务端触发/互动截图，**未做真实听感验证**。
3. **界面 Low**：公告屏独立 title 标签与组件页签行重叠（见 §4.3 建议）。
4. **建筑表达边界**：住宅仅外立面/屋面/阳台/首层门窗为实体表达，无室内楼层、无可上人楼梯/楼梯间（标准 stairs 仅 6 块长椅）；门/窗为装饰块不可开合；公告栏第二块（前庭）未绑定程序，仅 OBJECT 外观；无红石/实体居民/真实门禁锁控；健身器材、晾衣架、车棚为静态构件；照明 10 灯笼仅路灯，室内无光源。
5. **地形/规模**：场址为天然草甸缓坡，整平削填高差 14 格（平台边缘可见填方/削坡）；整群约 60×48、6 栋、5,236 studio 放置；未做更大规模/多小区/联机多人。
6. **性能范围**：见 §4.5；仅 854×480、renderDistance 4、60 上限、短采样；整群场景 ~40–55 fps 而非 60；未做 GPU 耗时归因。
7. **资源/格式**：HD 仅 4 个 key；其余 7 套及所有原版玻璃/告示牌/植物等走默认 16×16；三图 PNG 经 `hdput` 接收（t18 已注 PNG 颜色类型等边界）；逻辑显存估算 0.58 MiB，未测物理显存峰值/长时间 LRU。
8. **单机隔离**：所有测试仅 `127.0.0.1` 高位端口隔离服与新世界；未连接生产服，未触碰 `verify/out/fullchain` 世界/预置/程序/方块（仅取其 `options.txt` 布局与探针 jar）。
9. **发布审阅提醒**：首次 `/connect` 握手超时一次（重试随即成功、之后三次会话稳定），未定位根因；仅记录现象，不阻塞但建议最终包冒烟时留意。

## 7. 最终判定与建议

- **t23 验收判定**：对 `aidstudio-0.2.0`（09:00:06 / `23280D92…`）快照：**通过（Pass，有界）**。端到端链路真实可用：空世界 → 测绘设计 → 自动批量施工 5,236 个模组对象与 1,804 个原版方块 → 读回一致 → 真实客户端看到成品、HD 80/96/160 激活、行走/碰撞/门槛正确、公告屏三页可翻、门禁面板提示可读、压力后清理恢复。
- **发布前必须补齐（由主负责人/发布负责人执行，非本审阅角色可改）**：
  1. 对最终 `HiBlock-0.2.0.jar`（10:21 / 452,051 B / `F29D62C6…`）做一次真实客户端实机冒烟并归档新日志/截图；
  2. 同步 `README.md`、`FINAL_STATUS.md`、`REAL_CLIENT_VALIDATION.md` 中的产品名/文件大小/完整 SHA-256 与本报告快照边界说明（可用本报告 §0 的原文）；
  3. 视时间修正公告屏 title 与页签重叠（Low）；其余 Low/边界已列 §6，不影响本轮通过。
