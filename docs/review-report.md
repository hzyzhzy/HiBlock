# 独立验收与发布审阅报告（t4）

> **历史快照提示**：本报告是 t4 当时（t5 程序引擎/修复前）的独立审阅记录，保留原文不改写。M1、L1、L2、L3、L4 的当前修复状态与新增交互程序/高清通道/GUI 边界见 [增补：当前实现分层、交互程序 v1 与未接入边界](INTERACTION_AND_BOUNDARIES_ADDENDUM.md) §6；勿把本报告中的旧限制当作当前实现状态。

- 审阅人：release-reviewer（独立验收，不参与实现）
- 审阅时间：2026-12-22 02:14–02:31（Asia/Shanghai）
- 审阅对象：`aidstudio-forge` 的 t1–t3 基线（运行时、客户端渲染、离线工具与文档）。锁定快照：非 `program` 源码最后修改时间为 02:07:51 及之前；构建日志 `build/compile-check.log` 为 02:05:48；服务端冒烟结果 `build/t1-smoke/*` 为 02:10–02:11。
- 不在本次范围：审阅期间 t5 正在新增的 `com.hzy.aidstudio.program` 包及其后续改动（02:19–02:31）、t6/t7 的交互引擎与界面。`build/classes` 在审阅期间被 t5 重编译，本次不改任何 Java，也不写联机服。
- 方法：只读源码；核对留档证据；独立重跑离线工具测试与样例校验；在系统临时目录复制纯 Java 的 `StudioGeometry` 做独立几何校核；用编译期 classpath 调用 `DesignCodec.parse` 做三项行为实测；用 `javap` 反汇编 Forge 47.4.15 mapped jar 核对渲染 API 行为。

## 1. 结论

**有条件通过（Conditional Pass）**：t1–t3 基线未发现阻断级（Blocker）或高危缺陷；服务端编译与 92 条真实专用服务器冒烟的留档证据可信；离线工具 35/35 通过；文档中的关键数字、上限、链接与源码一致。存在 **1 项中等能力边界**（多格 OBJECT 的碰撞/轮廓与渲染范围不一致，文档已披露但属于未达成目标）和 **若干低风险校验/文案问题**（建议发布前修或明确写入已知限制）。**发布仍需补齐：可分发 jar 尚未产出、无客户端实机验证证据**（见 §4）。

## 2. 验证命令与独立复核结果

| 复核项 | 方法/命令 | 结果 |
| --- | --- | --- |
| 编译 | 读取 `build/compile-check.log`；核对非 `program` 源码 mtime 均早于该日志 | `BUILD SUCCESSFUL in 19s`，`1 actionable task: 1 executed`；仅 6 条 deprecation/removal 警告（`ResourceLocation(String,String)` 等），无 error。日志对应基线源码 |
| t1 冒烟结果 | `node` 统计 `build/t1-smoke/smoke1-result.json`、`smoke2-result.json` | 57 条全过（失败 0）+ 35 条全过（失败 0）= 92 条；`smoke1.mjs` 经 RCON 真实发命令并按回显/`data get block` 断言，非硬编码结果 |
| 服务器日志 | 检索 `server-run1-clean.log`、`server-run2.log` 的 ERROR/Exception | 未命中 aidstudio 抛出的异常；命中的是原版/Mixin/Netty 调试噪音（如 `No key layers`、Netty Unsafe 反射提示、`Incorrect key server.removeErroring…` 配置纠正） |
| 离线工具测试 | `cd aidstudio-forge/tools; npm test`（Node v24.12.0） | `tests 35 / pass 35 / fail 0` |
| 样例一致性 | `npm run check-examples` | `一致：7 个蓝图/示例文件` |
| 文档链接 | 脚本遍历 5 个 Markdown 的相对链接（`](../…)`、`](…)`） | 40 条，0 条失效 |
| 样例数字 | `validateDesign` 重算 `tools/examples` 实测指标 | 与 PERM/README/USAGE 表格一致：material_0 2174 字符、PNG 558/416/529、runs 0；material_1 2168、562/417/524；clay_corbel 2550、558/416/529、runs 29、4096 体素；lake_arch_screen 6765、562/558、417/416、524/529、runs 402、2048 体素 |
| 几何网格（独立） | 复制 `client/StudioGeometry.java` 到 `%TEMP%`，自写 harness 编译运行（JDK 17.0.2） | `GEOCHECK checks=179441 fails=0`。覆盖：全满 2³/16³（16³ 合并为 6 个 quad）、单格、相邻双格、双材质相邻、4³ 空心壳与棋盘、非立方维度、200 组随机多材质稀疏/稠密形状；逐面核对暴露面面积、四边形绕序与面法线一致、平行四边形成立、顶点在尺寸范围内、quad 数 ≤ 暴露格数 |
| DesignCodec 行为实测 | 临时 classpath 调用 `DesignCodec.parse`（未改工程文件） | `volume:"NaN"` 被接受（`volume=NaN isNaN=true`）；`kind=object` + `id=material_0` 被接受；未知顶层字段被接受（详见 §3） |
| `shouldRenderOffScreen` 行为 | `javap -p -c` 反汇编 `forge-1.20.1-47.4.15_mapped_official_1.20.1.jar` | `ChunkRenderDispatcher$RenderChunk$RebuildTask.handleBlockEntity` 调用 `BlockEntityRenderer.shouldRenderOffScreen`，为 true 时加入 `globalBlockEntities`；`LevelRenderer.updateGlobalBlockEntities` 接收该集合；渲染循环用 `frustum.isVisible(be.getRenderBoundingBox())` 筛选。详见 §3 I1 |

> 临时校验产物均位于系统 `%TEMP%`（`aidstudio-review-geo`、`aidstudio-review-codec` 等），未写入工程源码；工作区内仅新增本报告。

## 3. 发现清单（按严重度）

严重度：Blocker（阻断发布）> High（高）> Medium（中）> Low（低）> Info（提示/纠偏）。**Blocker：无；High：无。**

### M1（中｜功能边界，已文档披露）：多格 OBJECT 的渲染范围与碰撞/轮廓/交互范围不一致

- 位置：`StudioAnchorBlock.getShape/getCollisionShape` → `StudioBlockEntity.getAnchorShapeLocal()`/`buildAnchorShape()`（只遍历锚点格内 `0..grid` 的体素）；`StudioVoidBlock.getShape/getCollisionShape` 返回 `Shapes.empty()`；渲染端 `StudioRenderer.renderObject` + `ClientDesignStore.Entry.objectMesh()` 用 `StudioGeometry.build(cells, width*grid, height*grid, depth*grid, …)` 绘制整件 `width×height×depth` 格。
- 事实：**单格 OBJECT（1×1×1）**的碰撞/轮廓与渲染取同一份 `cells`/`grid`，一致；**多格 OBJECT** 的渲染覆盖整件，而碰撞/选中轮廓只在锚点 1×1×1 格内按锚点体素裁剪，非锚点占位格无碰撞、不可选中、不承重。若锚点格内没有任何非空体素（`cells` 在其他格有体素），锚点格形状为空 → 整件不可碰撞、不可被射线选中、`use()` 交互也不可从正常客户端触达（只能 `/aidstudio remove` 清理）。
- 文档一致性：README L93、`PERFORMANCE_AND_LIMITS.md` §5.2 L86–87、`PROTOCOL.md` L207 均如实披露了"碰撞只在锚点格"，**文档与代码一致**，不是隐藏缺陷。但对照"高级任意体素/多格对象渲染碰撞一致"的验收目标，这属于**未达成的能力**，不能当作已一致放行。
- 建议：发布说明与技术验收表保留为"已知限制"；不要把多格 OBJECT 用于需要整件阻挡/承重/完整物理外形的场景。下一阶段若要求完整碰撞，应按每个占位格生成对应局部体素形状（同时保持占位格可清理），并处理锚点格为空时的交互可达性。

### L1（低）：`removeInternal` 的"仍属本件"判定只看方块类型，未核对 BE `designId`

- 位置：`DesignRuntime.java` L315–341（标准：`current.getBlock() == expected`；OBJECT：`current.is(STUDIO_ANCHOR/VOID)`）。
- 事实：标准方块每个槽有独立 Block 实例，因此换成其它槽/其它变体的方块会被保留；但 OBJECT 的锚点/占位格所有设计共用 `studio_anchor`/`studio_void` 两个 Block。若外部（如 `/setblock`、其它模组）把某占用格替换成**另一设计的** `studio_anchor`（其 BE `designId` 不同），本件清理仍会把它当自己的方块设回空气。`PROTOCOL.md` L178 写"只删除仍是本件自己的方块"不完全精确。
- 触发面很窄：`studio_anchor`/`studio_void` 没有物品形态，创造物品栏拿不到，需管理员命令或外部模组；t1 冒烟只覆盖了"外部替换为石头/空气"（不同类型），未覆盖此同类型替换。
- 建议（非阻断）：清理前加 `level.getBlockEntity(cell) instanceof StudioBlockEntity be && placement.designId.equals(be.getDesignId())`（同时保留锚点/占位角色判断）；清理时对于没有 BE 或 designId 不匹配的格一律计入 `kept`。

### L2（低）：`interaction.volume` 在服务端可被 `NaN` 绕过范围校验（工具拒绝，服务端接受）

- 位置：`DesignDef.java` L18（`if (volume < 0.05f || volume > 4.0f || pitch < 0.5f || pitch > 2.0f)`）；`DesignCodec.java` L84–86 直接 `getAsFloat()`。
- 事实：Gson 的 `getAsFloat()` 对 JSON 字符串 `"NaN"` 解析为 `Float.NaN`；`NaN` 与上下界的两次比较均为 false → 通过。实测：`volume:"NaN"` 经 `DesignCodec.parse` 返回 `interaction.volume()=NaN`。工具 `validateInteraction` 用 `Number.isFinite` 拒绝 → 两端不一致。
- 后果有限：仅权限 2 管理员/控制台可提交；NaN 音量到达 `ServerLevel.playSound` / `ClientboundSoundPacket`，属未定义表现（可能无声或客户端音量计算异常），不是权限绕过或注入。pitch 同理。
- 建议（非阻断）：服务端改为 `if (!Float.isFinite(volume) || volume < 0.05f || volume > 4.0f || …)`；`DesignDef.Interaction` 与 `DesignCodec.parseInteraction` 都覆盖。

### L3（低）：`kind=object` 可以用 `material_0…15` 作为 id，占用标准槽保留名

- 位置：`DesignDef.java` L64 的 id 正则对 OBJECT 未排除保留前缀；`DesignCodec.java` L39–43 只在 `kind=material` 分支限制 `^material_([0-9]|1[0-5])$`；`tools/lib/design.mjs` L186 同样只在 material 分支检查。
- 事实：实测 `DesignCodec.parse` 接受 `kind=object` 且 `id=material_0`（`OBJECT_RESERVED_ID_ACCEPTED id=material_0 kind=OBJECT cells=8`）。在 `material_0` 尚无放置时，这会覆盖该槽的 MATERIAL 定义（`define` 的 `geometryChanged` 保护仅在已有放置时生效）；随后该槽标准方块实体的 `designId="material_0"` 会查到 OBJECT 定义（kind 与槽位语义错位），`/aidstudio place material_0` 也会走 OBJECT 分支。不会崩溃（渲染仍有 entry/fallback），但破坏 `PROTOCOL.md` L15 "material_N 仅标准材质 / OBJECT 为世界内唯一 id"的契约。
- 建议（非阻断）：服务端与工具在 OBJECT 分支拒绝 `^material_([0-9]|1[0-5])$`（或保留 `material_` 前缀），并补一条回归测试。

### L4（低）：服务端交互读取定义时优先命中同 JVM 的 `CLIENT_CACHE`

- 位置：`DesignRuntime.find` L51–56（先查静态 `CLIENT_CACHE`）；`StudioBlockEntity.getDesign()` L53–59 先调用 `find(designId)`，未命中才查 `DesignSavedData`；`DesignRuntime.tryInteract` L146–161 通过 `studio.getDesign()` 取 `interaction`。
- 事实：专用服务器 `CLIENT_CACHE` 始终为空，无影响；单人/集成服务器中客户端 Net handler 与服务器在同一 JVM，`CLIENT_CACHE` 由 `acceptDesignFromServer` 异步填充，服务端逻辑可能短暂读到旧的客户端镜像（或已被客户端移除的定义），而不是服务端权威 `SavedData`。属架构混用的小风险，不会越权（交互字段同样来自服务端广播的定义）。
- 建议（非阻断）：`ServerLevel` 分支直接读 `DesignSavedData.get(server.getServer()).design(designId)`，渲染/客户端读侧保留 `CLIENT_CACHE` 优先。

### L5（低｜文档/校验一致性）：顶层未知字段与"工具更严格"的表述

- 实测：`DesignCodec.parse` 接受未知顶层字段（`UNKNOWN_TOP_FIELD_ACCEPTED`）；`tools/lib/design.mjs` 的 `validateDesign` 也只拒绝 `interaction` 内的未知字段（L111–113），不枚举顶层未知键。`PROTOCOL.md` L3/L96 的"工具对……未知字段等可能比服务端更严格"只对 `interaction` 成立。
- 建议：低优先级；要么在工具拒绝未知顶层字段，要么把文档限定为"interaction 内的未知字段"。

### L6（低｜文档表述精度）

1. `PROTOCOL.md` L144 / `USAGE.md` L106："多格对象右键其他占位格也会触发整件的交互"。但 `StudioVoidBlock.getShape()/getCollisionShape()/getInteractionShape()` 均为 `Shapes.empty()`，正常客户端射线检测选中不到 `studio_void`；`use()` 虽委托 `tryInteract`，常规右键只会命中锚点（与 `PROTOCOL.md` L86 自述"占位格不可作为独立方块右键选中"不一致）。建议改为"占位格 BE 的 `use` 同样委托交互逻辑；正常客户端射线仅能命中锚点（占位格无轮廓）"。
2. `PROTOCOL.md` L171：`getRenderBoundingBox` "扩到 `width,height,depth+0.25`" 实为 `new AABB(worldPosition).expandTowards(width, height, depth).inflate(0.25)`，即向 +x/+y/+z 展到各尺寸且六方向再外扩 0.25（负方向到 -0.25）。建议：写精确。
3. `PERFORMANCE_AND_LIMITS.md` §5.1 L80 "48 个标准方块的 BlockItem，加入原版建筑分类"与 `AIStudio` 一致（48 个 BlockItem，`CreativeModeTabs.BUILDING_BLOCKS`）。已核对无误。

### I1（提示｜纠偏依赖结果）：t2 报告"`shouldRenderOffScreen` 在 Forge 1.20.1 客户端类无调用方"不成立

- 字节码证据（Forge 47.4.15 mapped jar，客户端类）：`net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask.handleBlockEntity` 中 `invokeinterface BlockEntityRenderer.shouldRenderOffScreen`，为 true 时把该 BE 加入 `CompileResults.globalBlockEntities`；`ChunkRenderDispatcher$RenderChunk.updateGlobalBlockEntities` → `LevelRenderer.updateGlobalBlockEntities`；`LevelRenderer` 渲染循环对 BE 用 `frustum.isVisible(be.getRenderBoundingBox())` 筛选，并在 `BlockEntityRenderDispatcher` 中准备/渲染。
- 结论：`StudioRenderer.shouldRenderOffScreen(be)` 对 `"object".equals(be.getVariant())`（仅 `studio_anchor`）返回 true 是**生效**的，锚点 BE 会在区块重建时进入全局渲染列表，`StudioBlockEntity.getRenderBoundingBox()` 扩到 `width/height/depth + 0.25` 供视锥裁剪；`PERFORMANCE_AND_LIMITS.md` §3.3 L63 的陈述与字节码一致。t2 报告中的边界（1）（锚点 section 视锥外导致延伸部分被剔除）应撤回，不应再作为已知限制写入发布说明。此纠偏**不改变**"无客户端实机目测"的证据缺口；也建议在真实客户端对跨 section 大对象确认一次。

### I2（提示｜低）：定义总数与客户端动态贴图条目无显式上限

- `DesignCodec`/`DesignDef` 只限制单定义体积（`grid/占格/体素/材质数/PNG/JSON`），不限定义个数；每新增一个 OBJECT 定义在客户端 tick 会创建 `materialCount×3` 张 `DynamicTexture`（16×16）并缓存网格，`DesignSavedData`/`CLIENT_CACHE` 线性增长；`Net.syncTo` 登录时逐个发包。`PERFORMANCE_AND_LIMITS.md` §2.2 已披露"没有按需拉取/压缩/缓存复用、未大规模压测"，但未给数量上限或软告警。所有变更都要求权限 2，风险限于管理员误操作/大型整合场景。
- 建议（非阻断）：可选地增加定义总数软上限或 `/aidstudio list` 的数量提示；至少在文档"管理规模建议"中写明。

### I3（提示｜低）：`/aidstudio list` 与 `/aidstudio placements` 输出无截断

- `AiStudioCommand.list` L123–139 把全部定义的 `summary()` + `why`（每定义最多约 28 KB 文本）拼成一条消息；`placements` 同理无上限。定义/放置很多时单条命令反馈可能极大的聊天负载。权限 2 限定，非安全问题。建议分页或截断（非阻断）。

## 4. 证据缺口与未覆盖项（发布前须知）

1. **无 jar 产物**：审阅时点 `aidstudio-forge/build/libs/` 不存在，`build/` 下无任何 `.jar`（`Test-Path` 为 False）；README L46 所述可安装产物 `build/libs/aidstudio-0.1.0.jar` 尚未生成；只有 `compileJava` 输出与 `build/compile-check.log`。`gradlew build`（含 `reobfJar`）尚未成功执行；发布前需主代理完成打包并核对 jar 内 `META-INF/mods.toml` 替换值、类清单与 reobf 产物。
2. **无客户端实机证据**：t2 报告与 t3 报告均明示未实机目测；动态贴图上传/UV 重复（`StudioGeometry.UV_SHIFT` 依赖 `DrawableTexture` 的默认 `GL_REPEAT` 与 `entityCutout/entityTranslucent` RenderType）、BER 多材质 `RenderType` 混排、`DynamicTexture` 资源重载/断线释放、登录全量同步、右键消息与 `SoundSource.BLOCKS` 音效实际呈现，均**未被真实 Forge 客户端验证**。`DesignS2C` 客户端解码路径也只做了代码审阅。发布前必须补一次真实客户端（独立客户端 + 专用服务器，至少含一轮 F3+T 资源重载、退出重进、跨 section 多格对象视角）验收。
3. **未落盘的子测试**：t2 自述的 `StudioGeometry PASS=245261 FAIL=0` 没有在任何 `build/` 或 `src/verify` 留档（无脚本/输出）；t1 的 `ProtocolCheck`（`src/verify/java/.../ProtocolCheck.java`，`protocolTest` Gradle task）也未见留档输出。本次已用独立 harness（179441 检查）和 `DesignCodec.parse` 实测补强对应核心点，但建议把两类测试纳入 `build/` 证据目录随发布归档。
4. **无性能基准**：无 TPS/FPS/内存/同步耗时实测；文档已如实声明。`PERFORMANCE_AND_LIMITS.md` 的数值均为源码常量或离线样例实测：`MAX_SAMPLES=65536`、`MAX_MATERIALS=8`、`MAX_BLOCKS=8`、`TEXTURE=16`/`1024 B`、PNG `4096 B`、JSON `28000` 字符、`definefile` `262144 B`、`getViewDistance()=96`、16 槽 × 3 形态 = 48 方块 + 2 辅助方块，已逐一与源码核对一致。
5. **无 WorldEdit/批量/跨维度/存档损坏恢复**：文档 §5 已列为不支持/未测试；`DesignSavedData.load` 跳过无效定义/记录后，对应世界里的残留 `studio_anchor/studio_void` 方块会成为无记录占位（`/aidstudio remove` 找不到记录），属损坏恢复边界，文档 §5.4 已声明未系统测试。

## 5. 分项核对结论（对照 t4 重点）

| 重点 | 结论 | 证据 |
| --- | --- | --- |
| 标准方块优先及理由 | **流程/文档引导 + 形式校验达标；无可执行的语义强制**。三层路线（复用原版三态 → 新增标准材质套系 → 才用 OBJECT）+ `why` 必填（trim 后 ≥8 字符，服务端 `DesignDef` L67 与工具 `validateDesign` L160–162 一致）+ 示例 01 仅决策记录（非 define 输入）；离线测试覆盖三条路线。但 `why` 只校验长度/非空，无法从技术验证是否真检查过标准方块；这只能靠流程与评审把关。 | 源码；`tools/examples/01_reuse_vanilla.plan.json`；`tools/test/examples.test.mjs` 通过 |
| 新材质优先标准三形态 | **达标**。`material_N` 强制 1 套 `textures/normals/pbrs`，服务端构造固定 `grid=16, 1×1×1`，同一套贴图供整砖/半砖/楼梯；注册 48 个标准方块 + 48 个 BlockItem + 1 种 BE。工具 `material` 构造器只产出 `material_<slot>`，三图必选平行。 | `DesignCodec` L39–43；`DesignDef` L116–119；`AIStudio` L54–98；tools 测试与样例复算 |
| 高级任意体素 / 多格对象：渲染与碰撞一致 | **单格一致；多格不一致（M1）**。标准三态（full/slab/stairs）的碰撞来自原版 `StudioFullBlock`/`SlabBlock`/`StairBlock`，渲染用 `StandardShapes` 取同 `facing/half/shape/type` 的原版参照形状体素化到 16³；几何构建经独立校验正确。单格 OBJECT 碰撞/轮廓与渲染同源体素。多格 OBJECT 仅锚点格有局部体素碰撞/轮廓（整件渲染）——文档一致披露，但目标未达。 | `StudioBlockEntity.buildAnchorShape`；`StudioVoidBlock`；`StandardShapes`；独立几何校验 `179441/0` |
| 单逻辑实例占位清理 | **达标（有 L1 窄边界）**。`place` 预检覆盖高度/世界边界/区块加载/严格空气/无 BE/无施工记录重叠；失败全量回滚。OBJECT 一次写入 1 个施工记录 + 全部占位格 BE；`remove` 任一占用格清整件（t1 冒烟验证）；`delete` 有放置时拒绝；外部替换为石头不被 remove 删除（冒烟验证）。边界：清理归属只看 Block 类型（L1，需管理员/外部放入另一个 anchor/void 才触发）。 | `DesignRuntime.place/removeInternal`；`DesignSavedData.linkPlacement/unlinkPlacement`；smoke1/2 结果 |
| 命令输入安全、长度与贴图校验 | **基本达标，有 L2/L3 两个校验缺口**。权限 2；JSON ≤28000 字符；PNG ≤4096 字节、16×16、ImageIO 解码、每材质 3 图必选等长（1–8 套）；`definefile` 名称正则 + 不含 `..` + 256 KiB + 限定服务端存档目录；`place` 坐标/变体校验；`remove` 两种坐标语法；桥接 `spawn(..., {shell:false})` 仅写 stdin。缺口：NaN volume/pitch 绕过（L2，实测）；OBJECT 占用 `material_N` id（L3，实测）；顶层未知字段接受（L5）。PNG 约束以 ImageIO 能解码的 16×16 图片为准（工具只生成/接受 PNG 严格格式，服务端可接受 ImageIO 可解码的其它 16×16 格式——不构成安全风险，但"必须是 PNG"在服务端是"ImageIO 可解码"）。 | `AiStudioCommand`；`DesignCodec`；`DesignDef.Interaction`；`tools/aidstudio-design.mjs` L273；实测输出 |
| 持久化与同步 | **服务端持久化已验证；客户端同步仅代码审阅**。`DesignSavedData("aidstudio_designs")` 存主世界 `DataStorage`，NBT 字段与 `PROTOCOL.md` §8.1 一致；`setDirty()` 在每个变更处调用；t1 冒烟实测停服重启保留定义（r2）、3 条放置、被删/被拒项不存在。`Net` 仅 S2C 三类消息、`PROTOCOL="1"`、长度上限与字段顺序与文档一致；`OnDatapackSyncEvent` 登录全量（Clear+逐条 Design）；`define` 广播新 revision，`delete` 广播 Remove；`StudioBlockEntity.setDesignId` 通过 `sendBlockUpdated` 下发 `designId`（`material_N` 默认构造值不需额外包）。未实测：真实客户端收包、顺序、重连/断线、动态纹理重建。 | `DesignSavedData`；`Net`；`AIStudio.onDatapackSync`；smoke2 结果；报告 §4.2 |
| 性能与兼容边界 | **文档与源码一致，未压测（已声明）**。常量核对一致（见 §4.4）；OBJECT 按整件占地创建 BE（最多 8×8×8=512 个 BE/对象）；`StandardShapes` 网格种类有限并缓存（slab 3 类 + stairs 4×2×5=40 类 + cube，静态 `ConcurrentHashMap`）；OBJECT 网格按设计缓存、暴露面贪心合并（独立验证正确）；非 emissive 的 OBJECT 每 quad 中心调用 `getLightColor`；`getViewDistance()=96`。PBR 三图必选但原版 RenderType 仅 albedo 参与着色、PBR A 通道非零 → 整材质全亮近似（非逐像素自发光）；normal/pbr 已注册但不影响原版光照。`shouldRenderOffScreen` 实际生效（I1 纠偏）。仅主世界施工；旧无 PBR 存储不兼容（跳过并记日志）；未安装模组的原版客户端不支持；无任意注册名/旋转镜像/脚本。 | `PERFORMANCE_AND_LIMITS.md` 对照源码；`DesignDef` 常量；`StudioGeometry` 校验；字节码反汇编 |
| 文档与真实证据一致 | **主体一致、少量 nit（L5/L6/I1）**。README/USAGE/PROTOCOL/PERFORMANCE 中上限、数字、命令、协议字段、NBT 字段、同步顺序与源码一致；样例实测数字与表格一致；40 条链接全有效；工具 35/35；t1 92 条冒烟为真实服务器执行。不一致处：顶层未知字段"工具更严格"仅限 interaction；占位格"右键可触发"在正常客户端射线不可达；renderBoundingBox 扩展描述不精确；t2 报告的 shouldRenderOffScreen 无调用方说法错误（已被字节码否决）；文档声称产物在 `build/libs/aidstudio-0.1.0.jar` 但目前尚无 jar。 | 本次复核命令与结果（§2） |

## 6. 建议的处理顺序（交主代理）

1.（发布前必做，非本次可写范围）完成 `gradlew build` 产出并校验 `build/libs/aidstudio-0.1.0.jar`；随后按 §4.2 做一次真实客户端实机验收（关联 t7 或主线集成）。在此之前不应对外宣称"客户端已验证/可发布"。
2.（发布前建议修，改服务端两处小校验）L2：`DesignDef.Interaction` 加 `Float.isFinite`；L3：OBJECT 拒绝 `material_N` 保留 id。两处改动都很小，可与 t5 合并一并编译/回归。
3.（可随后修）L1：清理归属核对 BE `designId`（OBJECT 的 anchor/void 格）；L4：服务端交互直读 `DesignSavedData`。
4.（文档顺手修）L5、L6（占位格交互表述、renderBoundingBox 精度）；撤回 t2 报告中 shouldRenderOffScreen 边界（I1）；在 README 或 PERFORMANCE 中补 I2 定义总数提示。
5. 保留 M1 为显著"已知限制"；只有当多格 OBJECT 的目标包含整件阻挡/承重/完整物理外形时才需要在下阶段实现按占位格的完整碰撞。
