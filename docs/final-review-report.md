# 最终独立审阅报告（t7：高级交互引擎、界面安全与 PBR 必选约束）

- 审阅人：release-reviewer（独立验收，不参与实现）
- 审阅时间：2026-12-22 03:54–04:12（Asia/Shanghai）
- 审阅对象：`aidstudio-forge` 完整当前产物（t1/t2/t3 基线 + t5 交互程序与审阅修复 + t6 界面运行时 + t8 纹理通道库/UI 绑定 + t9 兼容/预设 + t10 状态与成品 jar）。历史 t4 报告见 `review-report.md`（保留为 02:14–02:31 的基线快照，勿当作当前状态）。
- 范围与限制：只读审阅源码/文档/构建产物，不改实现；所有独立校验均在系统 `%TEMP%` 临时目录进行；唯一新增文件为本报告。

## 结论

**通过（Pass）**：在**代码、构建产物、校验链、服务端证据与文档边界**层面，t7 各项要求均满足；**未发现 Blocker 或 High 缺陷**。发现若干 Low / Info 级改进项（§5），不阻断本原型交付，建议按 §7 处理。

**发布口径（必须与文档一致）**：服务端命令/持久化/VM/定时器、离线工具、成品 jar 构建已得到真实 Forge 1.20.1 专用服务器 RCON 或纯 JVM 验证；**真实 Forge + GPU 客户端的 Screen 绘制、键鼠输入链、方块动态贴图/几何视觉、右键/左键/踩上输入、HD 直绘与真实上传均未验收**；**PBR 三图强制但默认方块仍只有 albedo 参与着色，非完整 PBR**；**t8 高清通道无服务端流发送、未接入默认方块渲染**，UI 的 `hd:` 图片在无数据流时只能显示占位。`FINAL_STATUS.md`、增补与 `UI_RUNTIME.md` §9 已如实写明，不得对外升级为“实机通过”“完整 PBR/高清可用”。

## 1. 成品 jar 独立复核（通过）

| 项目 | 实测 |
| --- | --- |
| 路径与大小 | `aidstudio-forge/build/libs/aidstudio-0.1.0.jar`，**359,751 字节**，mtime 2026-12-22 03:57:33 |
| SHA-256 | `EBE105FFDFEDECFA4984B223F8CDB87822AD8319EFE4C1FCF99B426F07482B12`（与主代理通知一致） |
| 条目/CRC | 共 **265 条目**（141 个 `.class`，含内部类；9 目录；51 blockstates 匹配含目录；55 models 匹配含目录；textures；META-INF 3 项；pack.mcmeta）。全部 248 个文件条目读取成功，**0 个读取/CRC 失败** |
| 元数据 | `META-INF/mods.toml` 占位符已替换：`modId="aidstudio"`、`version="0.1.0"`、forge `[47,)`、minecraft `[1.20.1,1.21)`、displayName `AI Block Studio`；`MANIFEST.MF` 含 `Implementation-Version: 0.1.0`、`Implementation-Timestamp: 2026-12-22T03:57:19+0800`；`pack.mcmeta` `pack_format: 15` |
| 包内容 | 除 `com/hzy/aidstudio/**` 与 `assets/aidstudio/**`、`META-INF/{MANIFEST.MF,mods.toml}`、`pack.mcmeta` 外无其它条目；无 `META-INF/*.SF/RSA/DSA` 签名、无源码、无第三方类被打入；含 `program/ProgramVm.class`、`client/ui/StudioProgramScreen.class`、`client/ui/UiParser.class`、`client/texture/**` |
| Java 字节码 | `javap -v`：`DesignDef`、`ProgramVm` 均 **major version 61**（Java 17） |
| **真实 reobf 证据** | `javap -p -c`（成品 jar）中 Minecraft 成员均为 SRG 名，例如 `DesignRuntime`：`ResourceLocation.m_135820_`、`Level.m_7702_`（getBlockEntity）、`Component.m_237113_`（literal）、`Player.m_5661_`（displayClientMessage）、`ServerLevel.m_5594_`（playSound）、`ServerPlayer.m_6302_`/`m_6144_`；`Net`：`ServerPlayer.m_20194_`（getServer）、`FriendlyByteBuf.m_130130_`/`m_130072_`/`m_130242_`；对 `DesignRuntime`/`Net`/`StudioBlockEntity`/`StudioRenderer` 反汇编结果检索 `getBlockState:`/`getBlockEntity:`/`sendBlockUpdated:`/`playSound:`/`displayClientMessage:`/`writeUtf:` 等官方名 **0 命中**。→ 产物确经 `reobfJar`，不是未重映射的开发类 |

> 说明：主代理的 ASCII buildDir 构建日志不在本目录；本次以“制品存在 + 哈希 + 条目 + 反汇编 SRG 名”独立确认成品属性。任何重新构建都会改变哈希，发布以最终产物的 SHA-256 为准。

## 2. 独立复跑与留档证据

| 证据 | 方式 | 结果 |
| --- | --- | --- |
| 编译 | `build/compile-check.log`（03:28） | `BUILD SUCCESSFUL in 15s`，`:compileJava UP-TO-DATE`；t6 报告 `compileJava`+`compileTestJava` 通过；成品 jar 反汇编证实所有类已重映射 |
| t5 程序冒烟（服务端） | `build/t5-smoke/smoke1-result.json`、`smoke2-result.json`；`smoke1.mjs` 头确认经 `Rcon` 真实发命令 | **80/80 + 39/39** 全过；`server-t5-final1d.log`/`server-t5-final2d.log` 中检索 aidstudio 异常/程序 WARN 命中 **0**。覆盖：define/非法程序拒绝、绑定/解绑、use/attack/neighbor/redstone/timer、timer 取消不再触发、重新装载只触发一次、重启持久化、M1 两格三参 collision/outline 及重启一致、L1 外部 designId 保留等 |
| `ProgramEngineTest`（纯 Java VM） | 把 `build/t5-core`+`build/t5-test` 复制到 `%TEMP%`，JDK 17.0.2 直接运行 | 独立复跑 **`SUMMARY total=112 failed=0`** |
| `UiRuntimeTest`（纯 JVM UI） | 按 `FINAL_STATUS.md` §4 命令以 8 个纯 Java `client/ui` 类 + 测试源码在 `%TEMP%` 编译运行 | 独立复跑 **`SUMMARY pass=293 fail=0`**；与 `build/t10-check/ui-test.out` 一致 |
| 离线工具 | `cd tools; npm test`；`npm run check-presets --silent`；`npm run check-examples --silent` | **45/45 pass**（原 35 + 新增 10，Node v24.12.0）；`一致：2 个程序/预设样例文件`；`一致：7 个蓝图/示例文件` |
| 文档链接 | `node build/t10-check/check-links.mjs aidstudio-forge`（含 FINAL_STATUS/增补/UI_RUNTIME/README/tools 等） | **11 篇 132 条本地 Markdown 链接，缺失 0** |
| t8 库断言 | `build/texture-check/check-final.log` 留档 | `ALL PASS 断言=836`（纯 CPU / 内存后端；GL 后端与 shader 未真实运行） |
| t9 样例服务端/VM | `build/t9-check/sample-check.out` 留档 | 真实 `ProgramCodec`+`ProgramVm` 跑终端预设 **18/18**；另有专用服务器导入/红石通断实测（增补 §8） |
| 服务端真实客户端 | 搜索工程内客户端日志/截图；`run/logs/` 仅服务器日志（最新 03:44） | **无真实客户端验收证据**（文档已如实声明，见 §6） |

## 3. 对照 t7 重点的分项结论

| 重点 | 结论 | 关键证据 |
| --- | --- | --- |
| **PBR 三图强制而非仅文档** | **通过（数据入口强制）**。`DesignCodec.parse` 对 `normals`、`pbrs` 必填校验（缺失/数量不等/非 16×16/单张 PNG>4096 B 均拒）；`DesignDef.validate` 要求 `rgba/normals/pbrs` 三者都等于 `materialCount×1024`；`DesignDef.fromTag` 缺 `normals`/`pbrs` 直接抛错（旧存档跳过并记日志，不静默补图）；`Net.DesignS2C` 必传三数组并做 8192 字节上限读取；工具 `validateDesign` 要求三数组 1–8 且等长，构造器 `materialDesign/objectDesign` 强制三图（不存在 `--no-pbr`）；t1 冒烟“缺 normals/pbrs 旧格式被拒”通过；tools 45 项含三图与旧格式拒绝回归。 | `DesignCodec.java` L34–37/66–74；`DesignDef.java` L112–116/186 附近；`Net.java` L185–188/212–215；`tools/lib/design.mjs`；`build/t1-smoke`、`build/t9-check/npm-test-final.out` |
| **实际着色边界（不夸大）** | **通过（与文档一致）**。默认渲染仍是 16×16 动态贴图 + 原版 RenderType：只有 albedo 进入着色；normal/pbr 虽被注册（每材质 3 张 DynamicTexture）但不被原版采样；PBR A 通道任一像素非零 → 整材质 `FULL_BRIGHT` 近似（非逐像素自发光）；roughness/metalness/AO 不参与。t8 HD painter 的 GLSL 仅是 albedo/AO/emissive 简化混合，normal 采样未入方程、roughness/metalness 未用，且**未接入默认方块渲染**。`FINAL_STATUS.md` 限制 2–3（§3.2）、增补 §3.1–3.2、`UI_RUNTIME.md` §9 如实声明。 | `ClientDesignStore.java`（`createEntry`/`renderTypes`/`hasEmissive`）；`StudioRenderer.java` L131–157；`HdTexturePainter.java` L23–24；`docs/FINAL_STATUS.md` 限制 2–3（§3.2） |
| **可选声明式交互与高级 UI 边界** | **通过**。顶层 `interaction` 可选（无程序实例时的消息/音效快捷字段，不执行代码）；高级逻辑是独立 `program` 定义 + `/aidstudio bind`（均权限 2），存 `ProgramSavedData`；`screens` 可选（≤8 屏），`open_ui` 的 uiId 必须在 `def.screens` 中，否则抛错回滚该 handler。`use` 路径：有 simple 先发消息/音效；绑定程序（当前 BE 有 programId）再派发 `use`；无二者返回 PASS 走原版。未附加任何自动执行的程序/界面；无程序时无 UI 打开路径。 | `DesignRuntime.tryInteract` L148–176；`ServerProgramHost.openUi` L92–97；`ProgramRuntime`；增补 §2.1/§5 |
| **客户端不越权 / 服务端权威** | **通过**。`Net.register` 唯一 C2S 包为 `UiEventC2S`（无程序定义/变量/定时器/动作 C2S）。`handleUiEvent` 校验：玩家存在、uiId 语法/长度、control≤48、action≤24、value≤160；存在 `open_ui` 登记的 `UI_SESSIONS` 且 dimension/pos/uiId/programId 全匹配；距离方块中心 ≤8（超出即关闭会话）；目标 BE 仍绑定同一 programId；程序定义存在且 `screens` 含该 uiId。通过后才在服务端 `dispatch("ui")`；变量、定时器、动作、`placeOwn/setOwnBlock/launchProjectile` 全部只在服务端执行，客户端只收 `Open/Refresh/Close`（state 仅声明变量快照，不含 timers）与 program `screens` 表。客户端 UI 仅本地 `ui:close/page/toggle/set` 改本地视图状态/本地变量（`setLocal` 校验变量名、≤32 个、≤160 字符），其它动作交 `Net.sendUiEvent`。`UiBindings` 只有固定 `DATA_PATHS` 白名单 + `state/local/ui` + `{path}` 模板，无算术/函数/表达式求值；`ClientUiData` 只读本地玩家/世界，不向服务端发送数据；`ProgramStateNbt` 状态不进入 `getUpdateTag`。 | `Net.java` L37–70/362–384；`ProgramRuntime.handleUiEvent` L350–386；`StudioBlockEntity.getUpdateTag` L266–276；`UiController.sendAction` L446–480；`UiBindings.java`；`ClientUiData.java` |
| **事件状态持久化与定时取消** | **通过**。`StudioBlockEntity` NBT 持久化 `programId/programState(vars+timers+nextId)/lastRedstone/cellX/Y/Z`；`ProgramStateNbt` 限制 16 变量、8 定时器、tag≤32、id≥1、nextId 自愈；`bind` 重置状态并 `setLastRedstonePower`，`unbind` 清状态/定时器；`cancel(token)`/`cancel_all` 有效；`tick` 先 `takeDue`（仅 fireAt≤gameTime，移出队列）并 `setProgramState` 再逐项派发 `timer`，失败回滚不会把已取出的定时器放回 → 到期只触发一次、重启后到期项补发一次；每 handler 失败 `restoreFrom(backup)` 并中止该事件剩余 handler（已发出的外部副作用不回滚，文档明确）。t5 冒烟覆盖 timer 触发、cancel 后不触发、re-arm、shutdown/重启仅触发一次、vars 持久化。 | `StudioBlockEntity` L238–276；`ProgramState` L61–130；`ProgramStateNbt.java`；`ProgramRuntime.tick` L169–189；`smoke1/2-result.json` |
| **输入校验 / 拒绝任意代码 / 命令注入** | **通过**。`ProgramCodec`：JSON≤16384、根/handler 字段白名单、schema 精确、id/why 限制、vars≤16 且初值仅有限整数/≤160 字符串、handlers≤12/单≤256/总≤1024、跳转目标 0..len、`event` 参数名白名单、`load/store` 必须已声明变量、`act` 必须已注册且 arity 匹配、`schedule` 1..72000、31 个操作码外一律拒绝；`screens` 做键白名单 + 危险键 denylist + 深度≤8/节点≤512/对象键≤32/数组≤32/字符串≤160/仅有限数，拒绝 null。`ActionRegistry` 仅 Java 代码可注册；`BuiltinActions` 10 个动作无命令/脚本/文件/网络动作；`message`/`title` 用 `Component.literal`；`sound`/`particle` 查 Forge 注册表，粒子仅无参数 `ParticleOptions`；`launch_projectile` 仅 5 个白名单类型且速度≤2.5/模长≤4；`designRef` 仅设计 id 或 `material_N:full/slab/stairs`，偏移每轴 ±2 且 `1≤dx²+dy²+dz²≤8`；`place_own`/`set_own_block` 仅 MATERIAL 且走严格 `DesignRuntime.place/remove`。`programfile` 文件名正则+无 `..`+≤128 KiB；`definefile` 同理 ≤256 KiB；全部命令权限 2。**未发现可执行任意 Java/JS/命令/脚本的路径**；字符串只作为数据/文本。 | `ProgramCodec.java` L18–163/176–309；`BuiltinActions.java`；`ServerProgramHost.java`；`AiStudioCommand.java` L270–345；`ProgramVm.java` |
| **标准方块优先且不默认替换既有方块** | **通过**。分层：复用原版 → 新标准材质套系（`material_0..15`，三态共用一张 16×16 三图，48 预注册方块+物品）→ 才用体素 OBJECT；`why` 必填 trim≥8；OBJECT id 不得占用 `material_` 前缀（实测拒绝）。`DesignRuntime.place` 仍仅写严格空气、世界高度/边界/区块加载/无 BE/无施工记录重叠，失败回滚；`place_own` 直接调用它；`set_own_block` 只允许“同 programId 的已绑定 MATERIAL 格”，先 `DesignRuntime.remove`（只清本实例自己的方块）再 `place`（仍要求空气）；外部替换的方块不会被覆盖或删除（t4 L1 已修：清理核对 BE `designId`；t5 冒烟验证外部 designId 保留）。**M1 多格 OBJECT 碰撞已修**：`StudioBlockEntity.getObjectCellShape()` 以 `cellDx/Y/Z` 裁剪本格局部体素形状并缓存，锚点与每个 `studio_void` 的 `getShape/getCollisionShape/getInteractionShape` 均返回本格形状；t5 冒烟 80/39 含两格薄墙三参 collision/outline 与重启一致（`buildObjectCellShape` 逐格遍历体素，逻辑正确）。 | `DesignRuntime.place` L183–294、`removeInternal` L315–374；`StudioBlockEntity` L170–224；`StudioVoidBlock` L50–70；`ServerProgramHost.placeOwn/setOwnBlock` L132–156；`build/t5-smoke` |
| **文档诚实区分已实现与规划** | **通过（少量 Low 偏差见 §5）**。`FINAL_STATUS.md`、增补、`UI_RUNTIME.md` §9、`texture-channel.md` §7 均明确：已验证=专用服务器 RCON/纯 Java VM/纯 JVM UI/CPU 纹理测试/编译/jar；未验证=真实 Forge/GPU 客户端画面、键鼠输入、GL 直绘与 shader 编译、真实 t8 上传、玩家输入事件与客户端音效/粒子呈现；PBR 不完整；HD 无服务端流、未接入默认方块；性能未压测；`FINAL_STATUS` 显式标注独立审阅 t7 待完成（由本报告补上；“通过”仅限本报告 §结论的发布口径）。README 与 11 篇文档链接 132 条全部有效（含新 FINAL_STATUS）。 | `FINAL_STATUS.md`；`INTERACTION_AND_BOUNDARIES_ADDENDUM.md` §1/§3/§5.3/§6.2/§8；`UI_RUNTIME.md` §9；`texture-channel.md` §0/§4.4/§7；链接检查 |

## 4. t4 历史发现当前状态（以当前源码复核）

| t4 条目 | 当前状态与证据 |
| --- | --- |
| M1 多格 OBJECT 仅锚点碰撞 | **已修复**（t5）：每格局部体素形状，`StudioVoidBlock` 三形状全接；t5 冒烟实测两格三参 collision/outline 及重启后一致。遗留升级提示见 §5 L5.4 |
| L1 清理只看方块类型 | **已修复**：`removeInternal` 的 MATERIAL 分支核对 `sameDesign = BE instanceof StudioBlockEntity && placement.designId.equals(getDesignId())`；OBJECT 分支每格核对 `oursBlock && sameDesign` |
| L2 volume/pitch NaN | **已修复并实测**：`DesignDef.Interaction` 加 `Float.isFinite`；用当前编译类复测 `volume:"NaN"` → `NAN_REJECTED … volume 0.05–4，pitch 0.5–2` |
| L3 OBJECT 用 material_ 保留名 | **已修复并实测**：`DesignDef` 对 `kind==OBJECT && id.startsWith("material_")` 拒绝；复测 → `OBJECT_RESERVED_ID_REJECTED … material_ 前缀保留给标准材质槽` |
| L4 服务端读 CLIENT_CACHE | **已修复**：`DesignRuntime.find` 先读 `serverSnapshot`，为空才回退 `CLIENT_CACHE`（L52–58）；客户端专用读取走 `clientDesign/clientDesigns` |
| L5 顶层未知设计字段 | **仍存在（Info）**：复测 `unknown_top_field` 仍被 `DesignCodec.parse` 接受；`FINAL_STATUS`/增补 §6.1 未声称已修，已如实保留说明 |
| L6 文档表述 nit | 旧 `PROTOCOL.md` L146 仍为历史基线（对**简单 interaction**在占位格成立：占位格如今有形状可选中，BE `designId` 可查定义）；文档顶部已标“以增补为准”。增补 L29 对“绑定程序后右键派发 use”在占位格不准确（见 §5 L5.3） |

## 5. t7 新发现（Blocker/High：无；均为 Low / Info）

### L5.1（Low｜文档口径 vs 实测）：步数预算实际是“每 handler 512 步”，不是“每事件 512 步”

- 源码：`ProgramVm.execute` 对同一事件的每个 handler 分别调用 `runHandler`，每次新建 `steps = 0`；`MAX_STEPS=512` 只在**单个 handler 内**计数；`ProgramCodec` 允许同一事件挂多个 handler（最多 12 个）。错误文案写“每事件 512 步”与实现不符。
- 独立实测（临时 `VmBudget2`，直接使用 `build/t5-core` + gson 2.10）：
  - 2 个 `use` handler 各 480 步 → `vars=[60,60] errors=0`（总计 960 步成功）；
  - 单个 handler 640 步 → `vars=[0] errors=1 first=指令预算超限（每事件 512 步）`（单 handler 回滚有效）；
  - **12 个 `use` handler 各 480 步 → 全部 `60`，`errors=0`（总计 5760 步成功）**。
- 影响：仍然是硬有界的（每事件最多 12×512=6144 步 + 动作与嵌套深度 4），不会无限循环/卡死；但文档 `增补 §4.5`（“单次事件执行 最多 512 步”）、`FINAL_STATUS.md` §3.7（“每事件 512 步”）与 t5 摘要低估了最坏单事件成本约 12 倍，与“文档不夸大”相关。
- 建议（非阻断）：VM 把步数计数提升到一次 `execute` 的 handler 循环外（共享 512 步事件预算，最贴近文档）；或全部文档改为“每 handler 512 步、每事件最多 12×512 步（另受嵌套 4 层）”。二选一保持一致。

### L5.2（Low｜安全加固建议）：UI 事件 C2S 无速率限制/冷却

- `ProgramRuntime.handleUiEvent` 只校验会话、距离、方块/程序/屏幕合法性；通过后每次都完整 `dispatch("ui")`（最坏 12×512 步，且动作可发 title/sound/particle、执行 `place_own`/`launch_projectile` 等），**没有每玩家/每方块的节流、令牌桶或冷却**。`Net.UiEventC2S.decode` 只限单包字符串长度（≤64/128/64/1024）。
- 影响：普通玩家（非 OP）在 8 格内打开过程序界面后，可用改包客户端高频发送 `UiEventC2S`，放大服务器 CPU/发包（尤其程序含 `particle/sound/title` 或重循环）。程序由管理员定义、每次有界、每会话单玩家，属**资源滥用面**而非权限绕过/任意代码执行。
- 建议（非阻断）：在 `handleUiEvent` 入口按玩家（或 player+pos）加最小间隔/每 tick 令牌桶（例如每玩家每 4 tick 至多 1 次 UI 事件，或每 20 tick 至多 8 次），超限静默丢弃；并在 `UI_RUNTIME.md` 写明。可选：把 `control` 限为 `[A-Za-z0-9_.:-]{0,48}`、`action` 限为 `[A-Za-z0-9_.:-]{0,24}`。

### L5.3（Low｜功能一致性）：多格 OBJECT 占位格可被选中/右键，但绑定程序的 `use` 事件只在锚点（承载绑定 BE 的格）触发

- `ProgramRuntime.bind` 只把程序绑到 `placement.origin` 的 BE；`tryInteract` 在 `level.getBlockEntity(pos)` 上判断 `studio.hasProgram()` 并以**当前 `pos`** `dispatch`。玩家在 `studio_void` 占位格右键（M1 修复后占位格有局部形状、可被射线选中并调用 `use`）：该格 BE `programId` 为空 → 不会派发 `use`；仅 `def.interaction` 的简单消息/音效仍触发（BE 有 `designId`）。`attack`（`fireAttack`→`boundInstance`）与 `step/leave`（`onServerTick` 把占位格解析到 origin）都能触达锚点实例，唯独 `use` 不会。`ServerProgramHost.placeOwn` 放置的新标准方块也会各自绑定程序。
- 影响：与增补 L29“同一实例可同时有简单 interaction 与绑定程序（右键时会先发简单消息/音效，再向程序派发 use 事件）”在**占位格**上不一致；玩家对占位格右键会得到简单交互却无程序反应。不是安全漏洞。
- 建议（非阻断）：`tryInteract` 对 OBJECT 的 `pos` 用 `DesignSavedData.placementAt(pos).origin` 解析到实例 BE 后再判断/派发 `use`（与 `fireAttack` 一致，事件 `block` 参数可保留点击格或统一改 origin）；若暂不改，在增补 L29 与 PROTOCOL 注明“绑定程序的 `use` 仅在锚点/标准方块承载格触发，占位格只触发简单 interaction；可用 attack/step/redstone/neighbor”。

### L5.4（Low｜升级兼容边界）：旧版已放置的多格 OBJECT 占位 BE 没有 `cellX/Y/Z`，升级后局部碰撞会错取锚点格形状

- t1–t4 基线的 `DesignRuntime.place` 只写 `designId`，没有 `cellX/Y/Z`；新 `StudioBlockEntity.load` 对缺失偏移默认 `(0,0,0)`。升级到当前版本后，旧存档中多格 OBJECT 的每个 `studio_void` BE 也会用 `cellDx=cellDy=cellDz=0` 计算形状 → 每格碰撞/轮廓都变成“锚点格体素形状”（可能为空或错误形状），而渲染仍正确；新放置的对象正常（冒烟只测了新放置）。
- 影响：本原型此前未正式发布，风险限于用 t1–t4 构建测过的本地存档；但若保留旧世界升级，需要删除重放 OBJECT 才能得到正确的逐格碰撞。
- 建议（非阻断）：在 `StudioBlockEntity.load`（或服务器启动后）发现 `variant=="void"` 且 `cellX/Y/Z` 均缺失时，按所属 placement 的 origin 重算偏移并 `setChanged()`；或至少在增补 §6.1/性能与边界中写明“旧版已放置 OBJECT 升级后需 `/aidstudio remove` 后重新放置”。

### L5.5（Low｜日志卫生）：服务端 UI 事件参数未过滤控制字符，运行时错误 WARN 可能被日志注入

- `handleUiEvent` 只限制 `value.length()≤160`、`control/action` 长度，不校验字符集；客户端 `UiController.handleChar` 虽拒绝 ISO 控制字符，但恶意客户端可直接发 `UiEventC2S`。当程序用 `to_int`/比较等令其失败时，`ProgramVm` 的错误消息会包含该值（如 `to_int 无法解析整数：<value>`），`ServerProgramHost.onError` 以 `AIStudio.LOGGER.warn(... error ...)` 记录 → 值中若含 `\n`/`\r` 可伪造日志行（仅日志内容，不是命令执行；值的显示类动作已用 `Component.literal`，安全）。`screens` 的字符串在服务端结构校验也不剥控制字符（客户端绘制为原版字体文本）。
- 建议（非阻断）：`UiEventC2S` 服务端处理时对 `value` 去除/拒绝 `<0x20` 与 `0x7F` 控制字符（或仅保留可打印字符 + `\t`）；`ProgramVm` 错误消息截短并替换换行；`onError` 记录前转义。

### I5.1（Info）：PBR 强制的唯一非强制入口是仍保留的 `@Deprecated` 11 参 `DesignDef` 构造器

- `DesignDef` 的旧 11 参构造器（`rgba + cells`，自动 `neutral()`/`packed()` 补 normal/pbr）仍为 `public`，注释称仅供本地迁移测试；`grep` 生产路径（`DesignCodec`、`DesignDef.material/withRevision/fromTag`、`Net`）**全部使用完整 14 参构造器**，旧构造器无生产调用；JSON/NBT/网络/工具入口均强制三图。建议后续将其降为包级/测试专用或删除，避免未来 Java 扩展误用绕过。

### I5.2（Info）：t4 的 L5（设计 JSON 顶层未知字段被接受）仍未改

- 复测 `DesignCodec.parse` 仍接受 `unknown_top_field`；工具 `validateDesign` 同样只拒绝 `interaction` 内未知字段。文档未声称已修，不影响当前“必填字段强制”。低优先级。

### I5.3（Info）：其它已由文档披露、无需升级为缺陷的边界

- `HdTexturePainter` 的 GL 状态恢复未保存/恢复 `glBlendFunc`（只恢复 blend 开关）；默认 GUI 混合函数同为 `SRC_ALPHA/ONE_MINUS_SRC_ALPHA`，当前无害；`broken` 后不重试直到重启。均需真实 GPU 客户端验收（`UI_RUNTIME.md` §9 已列）。
- UI 会话在玩家按 ESC 本地关屏后服务端不立即清除（文档 §5.1 L168 明确“无关闭 C2S”），将在距离超限、方块失效、重绑/解绑/删除、登出时清除；期间 `Refresh` 仍会发给该玩家但客户端忽略。可选后续补 `UiCloseC2S`。
- `ProgramRuntime.dispatch/tick` 每 tick 对已绑定程序的实例做 `ProgramSavedData.get + reconcile + takeDue`，每实例固定成本；未做大规模压测（文档已声明）。
- t6 `StudioUiRuntime.open` 会 `setScreen` 服务端请求的界面（仅由玩家触发事件路径的 `open_ui` 可打开，`open_ui` 在无玩家事件抛错），可打断当前其它 Screen；属功能设计边界。
- `ProgramVm` 数学运算使用 Java `long` 溢出语义（`add/sub/mul/neg/div(MIN/-1)` 不抛错），有界且无内存/执行风险；字符串 `cat` >160 抛错回滚。

## 6. 发布前缺口（独立审阅不能代替的实机项）

1. **真实 GPU Forge 1.20.1 客户端 0 验收**：工程内无客户端日志/截图；`run/logs/` 仅专用服务器日志。未验证：安装成品 jar 后启动客户端；方块动态贴图与 BER（含多格对象逐格碰撞体感/选中/破坏）；`use/attack/step/leave` 真实输入；`Open/Refresh/Close/UiEvent` 完整往返；`StudioProgramScreen` 绘制、键鼠/输入、动画；`HdTexturePainter` GLSL 编译、顶点/UV 方向、状态恢复；音效/粒子/标题实际呈现。
2. **t8 高清通道未端到端**：`grep` 全客户端生产代码，除 `ClientGameEvents` 的 `tick/onLogout` 与 `HdTexturePainter.bindingFor` 外，无任何生产代码提交纹理通道数据；`Net` 无高清流消息；`ClientDesignStore`/`StudioRenderer` 未接 `TextureChannelRuntime`。因此 `image:"hd:<key>"` 在无外部注入时只会显示占位层/「HD图不可用」；`GlTextureArrayBackend`/`IndieTextureShaders` 仅编译与内存后端测试，未真实 GPU 执行。文档已明确声明，**不得宣传为可用高清/完整 PBR**。
3. **性能**：无 TPS/FPS/内存/同步耗时压测（每 OBJECT 占位格都有 BE；每已绑定实例每 tick 固定开销；12 handler×512 步/事件的最坏 CPU；t8 显存 LRU 仅内存后端测试）。文档已声明。
4. **重新构建哈希会变化**：本报告对应 SHA-256 `EBE105FF…82B12` 的 359,751 B 成品；再次构建请重新记录哈希。

## 7. 建议处理顺序

1.（发布前，非代码）按 §6 做一次真实客户端实机验收并留截图/日志；在完成前所有对外表述保持“服务端/纯 JVM/构建已验证，真实客户端未验收”。
2.（建议尽快，均为小改）L5.1 统一步数预算口径（改 VM 共享 512 步/事件或改文档为每 handler 512）；L5.3 占位格 `use` 解析到实例（或改文档）；L5.2 加 UI 事件速率限制；L5.5 过滤事件参数控制字符。
3.（后续）L5.4 旧存档 cell 偏移迁移/文档提示；I5.1 收窄废弃构造器；I5.2 顶层未知字段策略统一（或文档说明）；可选 `UiCloseC2S`。

## 8. 审阅方法与关键复跑命令（临时目录，不改工程）

```powershell
# 成品 jar（复制到 ASCII 临时路径后检查；中文路径下 jar.exe 会乱码）
Get-FileHash aidstudio-forge\build\libs\aidstudio-0.1.0.jar -Algorithm SHA256   # EBE105FF…82B12
# 265 条目逐个读取：readFail=0；javap -p -c 反汇编见 m_135820_ / m_7702_ / m_237113_ 等 SRG 名；major version 61
# 独立复跑（系统 %TEMP%）
#  1) ProgramEngineTest: copy build/t5-core + build/t5-test → java -cp "<tmp>;gson-2.10.jar" com.hzy.aidstudio.program.ProgramEngineTest
#     → SUMMARY total=112 failed=0
#  2) UiRuntimeTest: javac -encoding UTF-8 -d %TEMP%\aidstudio-review-ui （8 个纯 Java client/ui 类 + UiRuntimeTest.java）
#     → java -cp %TEMP%\aidstudio-review-ui com.hzy.aidstudio.client.ui.UiRuntimeTest → SUMMARY pass=293 fail=0
#  3) 离线工具（aidstudio-forge\tools）：npm test → 45/45；npm run check-presets --silent → 一致 2；check-examples → 一致 7
#  4) 文档链接：node aidstudio-forge\build\t10-check\check-links.mjs aidstudio-forge → checked 132 local links in 11 docs; missing=0
#  5) DesignCodec 行为复测（临时 TestCodec，当前 build/classes + runServer classpath）：
#     volume:"NaN" → NAN_REJECTED；kind=object id=material_0 → OBJECT_RESERVED_ID_REJECTED；unknown_top_field → UNKNOWN_TOP_FIELD_ACCEPTED
#  6) 步数预算实测（临时 VmBudget2，build/t5-core + gson-2.10）：
#     2×480 步 → vars=[60,60] errors=0；单 handler 640 步 → vars=[0] errors=1；12×480 步 → 12 个 60 errors=0
```
