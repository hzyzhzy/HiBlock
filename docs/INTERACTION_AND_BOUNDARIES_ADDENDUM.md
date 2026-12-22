# 增补：当前实现分层、交互程序 v1 与未接入边界

> **v0.2 状态更新（2026-12-22，先读；取代下文旧时点的“未接入/未实机”结论）**：本增补主体保留 t10 阶段的分层与交互程序记录。v0.2 已把端到端高清接通并在真实 Forge 1.20.1 GPU 探针小场景验收：服务端 `HdSourceStore`/`HdSendQueue`/`HdNet`（独立 `aidstudio:texture` v1）+ 客户端 `TextureNetworkBridge` 异步解码/上传 + 默认整砖/半砖/楼梯与 OBJECT 的 `HdBlockRenderer` 统一 shader（真实采样 albedo/normal/PBR；近似光照，**不是完整 PBR**）。真实截图/日志/VM 状态与两次崩溃根因修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)；最新最终口径见 [FINAL_STATUS.md](FINAL_STATUS.md)；v0.2 独立复核 [v0.2-review.md](v0.2-review.md) 已通过（Pass，无 Blocker/High，针对 08:04 F977 jar）。t6 声明式界面也已在真实客户端验证打开/PING/初始文本提交/ESC（输入单行 `maxlen` 1–160 码点，无 IME/粘贴/选区）。下文 §1/§3.2/§5.3/§6.2/§7/§8 中“无服务端高清流/未接入默认渲染/无真实 GPU 验收/t7 待完成”等旧句已按 v0.2 更新；t4/t7 历史报告保留原文不改写。t21 新规则：**默认材质仍 16×16；HD 仅按需 opt-in，允许 17–1024 任意整数方形（含非 2 次幂，各通道独立）**；真实 GPU 实机证据只覆盖旧 64/256/512/1024 四档，任意非旧档尺寸与子行上传目前仅纯 Java/编译验证，**真实 GPU 尚未完成验收**，最终重打后建议用 48/100/384/777 做一次 hdput→显示冒烟。
>
> 适用基线：`aidstudio-forge` 当前源码（t1 基础运行时、t2 客户端 16×16 渲染、t3 离线工具、t5 高级交互程序与审阅修复、t6 声明式界面运行时、t8/t14/t15/t16/t21 v0.2 高清链路；v0.2 最终文档同步）。
> 本增补用于补充并**覆盖**旧文档中已过时的能力描述：[使用指南](USAGE.md)、[协议约定](PROTOCOL.md)、[性能与边界](PERFORMANCE_AND_LIMITS.md) 与 [t4 审阅报告](review-report.md) 保留为各自时间点的记录，凡与本增补冲突处以本增补和当前源码为准。旧文档顶部的提示条也指向本文。

## 1. 先看结论

- **已实现的服务端能力**：标准材质槽三形态（16 槽 × 整砖/半砖/楼梯 = 48 个预注册方块）+ 自由体素/多格 `OBJECT`（锚点 + `studio_void` 占位）；`aidstudio.program/1` 版本化沙盒交互程序（服务端权威 VM、每实例状态、定时器、白名单动作、命令与持久化）；程序 `screens` 表的结构校验、保存、同步与 UI 数据包/桥接层。
- **PBR 三图强制，但不是完整 PBR 光照**：`textures`（albedo）、`normals`、`pbrs` 三个平行数组必填且等长，旧的无 PBR JSON 被拒绝。基础 16×16 路径仍走原版 `RenderType` + 动态贴图（只有 albedo 实际参与着色；emissive 整材质近似）；v0.2 在 HD 就绪时默认方块改由统一 shader 真实采样 albedo/normal/PBR 三通道数组（固定方向光/半角、AO/roughness/metalness/emissive 近似，**无阴影/环境反射/能量守恒 BRDF/真实 lightmap/昼夜/色调映射，不是完整 PBR**；详见 [HD_BLOCK_RENDERING.md](HD_BLOCK_RENDERING.md) 与 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)）。未就绪/失败/淘汰时回退 16×16。
- **t8 高清通道 v0.2 已端到端接通并真实 GPU 验收（旧四档）**：服务端 `HdSourceStore`（`<world>/aidstudio/hd/` 三图源存储、严格 PNG/显存校验、revision 替换）、`HdSendQueue`（每玩家每 tick 限速分块）与 `HdNet`（独立 `aidstudio:texture` v1）；客户端 `TextureNetworkBridge` 在主线程入队、worker 解码、按片上传、LRU/占位降级；默认标准整砖/半砖/楼梯与 OBJECT 由 `HdBlockRenderer` 统一 shader 采样三通道数组。真实 GPU 日志 90 条 `upload-ok`、`unified shader ready program=15`、三条 `HD active key=` 与截图/VM 状态见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。**`ClientDesignStore` 的基础 16×16 动态贴图路径尚未接入 t8**；默认方块 HD 走独立的 `HdBlockRenderer`/`TextureChannel`，不经过 `ClientDesignStore`，未就绪时回退到旧 16×16 路径。t21 新尺寸规则（默认 16、HD opt-in 任意 17–1024 整数方形）仅纯 CPU/编译验证，非旧档尺寸真实 GPU 尚未完成验收。详见 [texture-channel.md](texture-channel.md)、[HD_STREAM_SERVER.md](HD_STREAM_SERVER.md)。
- **t6 声明式 GUI 运行时已完成并已真实客户端验收（小场景）**。`client/ui` 已实现 `StudioProgramScreen`、`UiParser`、`UiController`、数据绑定与动画，`StudioUiRuntime` 注册 `ProgramUiBus.Hooks`；纯 JVM `UiRuntimeTest` **293 项断言全过**，t9 终端预设通过真实 `ProgramCodec`+`UiParser`/`UiController` 兼容校验（见 [UI_RUNTIME.md](UI_RUNTIME.md) §10）。v0.2 真实 GPU 探针已打开 `StudioProgramScreen`、点击 PING（`ping=1`）、提交初始文本（`status=状态输入`/`last_ui_action=set_status`）并 ESC 关闭；截图/VM 状态/限制见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。输入仍限单行 `maxlen` 1–160 码点（默认 32）、无 IME/粘贴/选区，全字符/IME/长文本/所有控件边界在真实客户端尚未完成验收。
- **高级交互程序只在服务端权威执行**：程序定义存独立 `ProgramSavedData`（`aidstudio_programs.dat`），通过 `/aidstudio bind` 绑定到具体放置实例；不修改 `DesignDef` 的简单 `interaction` 快捷字段。任何程序 JSON 都不会被当作 Java/JS/命令执行。

## 2. 当前设计分层与方块

| 层级 | 何时用 | 现状与要点 |
| --- | --- | --- |
| 0. 默认原版/整合包方块 | 已有整砖/半砖/楼梯或功能方块满足要求 | 直接复用，不定义任何东西；见 [复用计划样例](../tools/examples/01_reuse_vanilla.plan.json) |
| 1. 新标准材质三形态 | 需要新外观且整砖/半砖/楼梯可表达 | 用 `material_0`…`material_15` 之一登记一套三图材质；每槽自动对应 `aidstudio:mN_full`、`mN_slab`、`mN_stairs` 三个注册方块，三态共用同一套贴图；保留原版半砖/楼梯形状、水logged/朝向等状态。48 个方块均有对应创造物品 |
| 2. 自由体素 / 多格 `OBJECT` | 标准三态表达不了的异形/组合 | 每轴 1–8 格、`grid` 2–16、总体素 ≤65536、1–8 套三图材质；锚点 `studio_anchor` + 其余格 `studio_void`，每格各自带 `StudioBlockEntity`；渲染/碰撞按设计形状覆盖整件（见 §6 M1） |

- `why` 是必填字段（trim 后至少 8 字符），要求说明检查过哪些标准方块及为何不足；`kind=object` 不能占用 `material_` 前缀（保留给标准槽）。
- 施工只在主世界：`place`/`remove` 对非主世界有守卫（放置记录索引不分维度）。`place` 只写空气、要求区块已加载、不与已有施工记录重叠、失败回滚；不自动替换任何已有方块/流体。
- 命令 `define/definefile/list/placements/delete/place/remove` 的完整旧表见 [使用指南](USAGE.md)；新增程序命令见 §4.8。

### 2.1 简单 `interaction` 与高级程序的关系

- **简单快捷字段**：`DesignDef.interaction` 仍保留，仅用于“这个设计没有程序实例”时的右键消息/音效；字段 `message`（≤160 字符）、`sound`（资源标识，必须是已注册 `SoundEvent`）、`volume` 0.05–4、`pitch` 0.5–2（服务端已补 `Float.isFinite` 校验，NaN/Infinity 被拒）。它不执行代码，也不承担复杂逻辑。
- **高级逻辑**：独立程序定义（§4）通过 `/aidstudio bind <programId> <x> <y> <z>` 绑定到放置实例（任意占用格解析到该实例锚点/标准方块 BE）。一个程序可以有多个实例，每实例独立状态；同一实例可同时有简单 `interaction` 与绑定程序（右键时会先发简单消息/音效，再向程序派发 `use` 事件）。

## 3. PBR 三图与贴图通道边界

### 3.1 必填三图与实际着色

- 每个材质必须有三张 16×16 RGBA PNG（每张 PNG ≤4096 字节）：`textures[i]`=albedo（A 为透明度）、`normals[i]`=切线空间法线（中性 `(128,128,255,255)`）、`pbrs[i]`=打包 PBR（**R=AO，G=roughness，B=metalness，A=emissive**）。三个数组长度必须相等（=材质数 1–8）。
- 服务端 `DesignDef`/`DesignCodec` 强制三图；离线工具 `validateDesign` 同样强制并行三图，并拒绝非有限数值。缺失、缺项或旧无 PBR JSON 不再兼容。
- **实际画面**：基础 16×16 路径（`ClientDesignStore`/`StudioRenderer`）每套注册三张 16×16 动态贴图，几何用 BER + 原版 `RenderType`；只有 albedo 决定表面着色，normal/PBR 不参与原版着色，emissive 整材质近似。v0.2 HD 就绪时默认标准三形态与 OBJECT 由 `HdBlockRenderer` 统一 shader 直接采样三个独立数组层（normal 经 TBN 进入 N·L/高光、AO/roughness/metalness/emissive 近似，固定方向光/半角、无阴影/反射/真实 BRDF——近似而非完整 PBR）；部分材质未就绪整件回退 16×16。
- 高清通道库/HD 渲染的 CPU 测试与基准不等于实机验收；真实 GPU 实测仅覆盖 64/256/512/1024 旧四档小场景（[REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)），t21 任意非 2 次幂尺寸/子行上传仅纯 Java+编译验证。

### 3.2 t8 高清贴图通道现状（精确措辞）

- **库/服务端/客户端已落地（v0.2）**：`client/texture` 协议（t21 起 HD 合法边长 **17–1024 任意整数方形**，16 及以下走默认 16×16；各通道独立；RAW/PNG zlib 分块、乱序/重复容忍）、worker 解码、主线程按片上传、LRU/占位替换、`MemoryTextureBackend`、`GlTextureArrayBackend`（direct buffer + 像素状态保存恢复，实机修复）；`HdSourceStore`/`HdSendQueue`/`HdStreamService`/`HdNet`（`aidstudio:texture` v1，Reset/Header/Chunk；登录延迟 20t、每玩家每 tick ≤2 chunks/≤384 KiB）；`TextureNetworkBridge`（主线程 header/chunk/reset）；真实日志 90 条 `upload-ok`（含 1024×1024 页 64 行切片）。测试：t21 后 `TextureChannelCheck` 899、`TextureArbitrarySizeCheck` 1468、`TextureNetworkBridgeCheck` 439、`GlConstantsCheck` 57，共 2863 断言 PASS；v0.2 时点旧测试 836/439/57；服务端 `HdStreamTest` 75/75（t20 更新 17–1024 规则）、专用服务器 RCON 38/38。
- **默认方块与 UI 渲染（v0.2）**：`HdBlockRenderer` 用统一 shader 直接采样三个 `GL_TEXTURE_2D_ARRAY`（albedo/normal/PBR，支持标准整砖/半砖/楼梯与 OBJECT，每材质按 `material_N`/`designId#i` 每帧取 binding；未就绪/失败/淘汰/登出回退 16×16）；`HdTexturePainter` 继续服务 UI `hd:` 图片（独立简化 albedo/AO/emissive 公式，**不是世界 shader 的完整 PBR**）。`ClientDesignStore` 的基础 16×16 路径尚未接入 t8，默认方块 HD 不经过它。真实 GPU：`unified shader ready program=15`、`HD active key=material_0 rev=1 gen=1`、`lake_arch_screen#0/#1`，截图 [hd-forms-south.png](../verify/out/fullchain/manual/hd-forms-south.png)、[ui-probe-open3.png](../verify/out/fullchain/manual/ui-probe-open3.png)；两次实机崩溃根因（堆视图直传原生、遗留 `GL_UNPACK_SKIP_ROWS=21`）及修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。
- **边界/未完成验收**：**实机仅覆盖旧 64/256/512/1024 四档小场景（854×480 探针），任意非 2 次幂/奇数尺寸与子行 uploadSpan 只有纯 Java/编译测试，真实 GPU 尚未完成验收**；PBR 为固定方向光近似非完整 PBR；逻辑显存预算 ≠ 物理显存（8 层整页分配可放大）；规模/多玩家/长时间/其它驱动未压测；输入框无 IME/粘贴/选区（单行 maxlen 1–160 码点）。`hd:` UI 图片无流时仍显示占位框。

## 4. 高级交互程序 v1（服务端已实现）

### 4.1 定义、存储与校验

- 程序定义是独立的声明式 JSON，`schema` 固定为 **`aidstudio.program/1`**。顶层只允许：`schema`、`id`、`why`、`vars`、`handlers`、`screens`；未知顶层字段、未知 handler 字段、未知操作码、未声明变量、未注册动作/元数不符、越界跳转、非整数常量等都会被解析器拒绝。
- 定义保存在世界存档的 `ProgramSavedData`（`aidstudio_programs.dat`：源 JSON + `revision`）。同 id 重定义会令 `revision + 1`，关闭该程序的 UI 会话并重新广播屏幕表。程序定义与设计定义分离，不嵌入 `DesignDef`；`/aidstudio define` 不接收程序。
- 极简骨架：

```json
{
  "schema": "aidstudio.program/1",
  "id": "example_toggle",
  "why": "已检查原版按钮/拉杆仍不足，需要可保存状态并定时刷新",
  "vars": { "power": 0, "mode": "off" },
  "handlers": [
    { "on": "redstone", "do": [
      ["event","value"],["to_int"],["store","power"],
      ["load","power"],["const",8],["ge"],["jz",10],
      ["const","on"],["store","mode"],["halt"],
      ["const","off"],["store","mode"]
    ] }
  ],
  "screens": { "main": { "title": "示例面板", "controls": [] } }
}
```

（上例为最小的可读结构示意：`power>=8` 走 `mode="on"` 并 halt，否则跳到下标 10 写 `mode="off"`；完整可直接运行的样例见 [tools/presets/computer_terminal.json](../tools/presets/computer_terminal.json)。）

### 4.2 事件与事件参数

`handlers` 为数组：`{"on":"事件名","do":[指令数组,…]}`；同一事件可写多个 handler，按声明顺序执行。

| 事件 | 触发来源（服务端） | 重要参数 |
| --- | --- | --- |
| `use` | 玩家右键（`Block.use` → `DesignRuntime.tryInteract`），绑定程序即消费右键 | `player`、`hand`（main_hand/off_hand）、`sneaking`、`block` |
| `attack` | 玩家左键方块开始破坏（Forge `PlayerInteractEvent.LeftClickBlock` 的 `Action.START`） | `player`、`entity`、`entity_id`、`block`、`sneaking` |
| `step` / `leave` | 服务端每 tick 检测玩家支撑方块进入/离开 aidstudio 方块（OBJECT 子格映射到锚点实例） | `player`、`entity=minecraft:player`、`entity_id`、`block`、`sneaking` |
| `neighbor` | 方块 `neighborChanged` | `neighbor`（变化邻居的方块 id）、`block` |
| `redstone` | 同上钩子内，比较 `getBestNeighborSignal` 与上次记录；信号变化时触发（绑定/加载后首次只采样不发） | `value`/`power`（0–15）、`block` |
| `timer` | 服务端 BE ticker 处理到期定时器 | `token`（定时器 id）、`tag`、`value=token` |
| `ui` | 客户端提交 `UiEventC2S` 且服务端会话校验通过 | `ui`、`control`、`action`、`value`、`player`、`block` |

事件参数只在 `event` 白名单内可读（`player, entity, entity_id, block, value, control, action, tag, token, hand, sneaking, side, power, ui, neighbor`）；缺省为空串，服务器送入的单个参数值截断到 160 字符，未知键被丢弃。`use/attack/step/leave` 的真实玩家输入未由本仓库 RCON 文档测试覆盖（见 §8 边界）。

### 4.3 操作码表（31 个；指令形式 `[助记符, 参数…]`）

| 分组 | 助记符与语义 |
| --- | --- |
| 常量/变量/事件 | `const`（整数 ±1e9 或字符串≤160，压栈）；`load var`（压入当前值）；`store var`（弹出并存入，类型必须与初始声明一致）；`event key`（压入事件参数串）；`to_int`（字符串严格 `Long.parseLong`，失败中止）；`drop`；`dup` |
| 整数运算 | `add` `sub` `mul` `div` `mod` `neg`（仅整数；除/模零中止） |
| 字符串/比较/逻辑 | `cat`（两值 `display()` 拼接，结果≤160；数字转十进制文本）；`eq` `ne`（同类型比较，异类型为不等）；`lt` `le` `gt` `ge`（仅整数）；`not` `and` `or`（非零或非空串为真） |
| 控制流 | `jmp target`；`jz target`（弹条件，为假跳）；`jnz target`（为真跳）；`halt`；目标须为指令下标 `0..代码长度`；无函数调用/递归，只靠步数预算约束循环 |
| 扩展动作 | `act actionId arity`：从栈弹 `arity` 个参数（按压栈顺序作为参数表）调用注册表中的动作；解析时要求已注册且元数一致 |
| 定时 | `schedule delayTicks [tag]`（延迟 1–72000 tick，压入 token）；`cancel`（弹 token，取消匹配待发定时器，无匹配无操作）；`cancel_all` |

内部枚举还有 `PUSH_INT/PUSH_STR/LOAD_VAR/STORE_VAR/PUSH_EVENT/TO_INT/DROP/DUP/ADD/SUB/MUL/DIV/MOD/NEG/CAT/EQ/NE/LT/LE/GT/GE/NOT/AND/OR/JMP/JZ/JNZ/HALT/ACT/SCHEDULE/CANCEL/CANCEL_ALL` 共 31 项。

### 4.4 动作白名单（`act`）

动作通过 `ActionRegistry.register(id, arity, handler)` 注册；第三方模组可在服务端启动早期扩展。程序 JSON 只能引用已注册动作名，不能内联代码。内建动作：

| 动作 | 元数 | 参数（按压栈顺序）与限制 |
| --- | --- | --- |
| `message` | 1 | 文本（非空≤160）：发给触发玩家；**无触发玩家的 timer/neighbor/redstone 时静默跳过** |
| `title` | 2 | 主标题、副标题（各≤64，不能都空）；需要玩家触发，否则 `ProgramException` 中止该 handler |
| `sound` | 3 | `soundId`（注册音效资源 id）、`volume` 0.05–4、`pitch` 0.5–2；播放于方块位置（`SoundSource.BLOCKS`）；未注册 → 中止 |
| `particle` | 5 | `particleId`、`count` 1–64、`dx/dy/dz` 各 −4..4；仅支持无附加参数的粒子类型（如 `SimpleParticleType` 对应的 `ParticleOptions`），未注册/需要额外参数的粒子 → 中止；以方块中心发送 |
| `open_ui` | 1 | `uiId` `[a-z0-9_.-]{1,32}`；必须存在于当前程序的 `screens` 且需要玩家触发；向该玩家登记会话并发 `OpenUi`（不含屏幕 JSON 本身） |
| `refresh_ui` | 0 | 向所有已记录、仍查看本实例 UI 的玩家发 `RefreshUi`（当前变量快照） |
| `close_ui` | 0 | 关闭本实例所有 UI 会话并移除记录，发送 `CloseUi` |
| `place_own` | 4 | `designRef`（`material_N` 或 `material_N:full|slab|stairs`）、`dx,dy,dz`（各 −2..2，1≤dx²+dy²+dz²≤8，不能为 0 向量）；只允许已定义的 **MATERIAL** 设计放到空气格；经 `DesignRuntime.place` 全部校验（主世界、已加载、不覆盖、施工记录）；新方块自动绑定同一程序并初始化为新实例（默认 vars、无 timers） |
| `set_own_block` | 4 | 同 designRef/偏移约束；目标必须不是自身，且是同一 `programId` 拥有的 **MATERIAL** 单格实例；先移除该格再放置新标准形态并重置新实例状态；不能替换 OBJECT、不能覆盖非己方块 |
| `launch_projectile` | 4 | `entityTypeId` 仅白名单 `minecraft:arrow`、`snowball`、`egg`、`experience_bottle`、`spectral_arrow`；`vx,vy,vz` 各 −2.5..2.5 且模长²≤16；从方块上方生成，有触发玩家时设为其 owner，经 `level.addFreshEntity` 生成 |

### 4.5 限制速查

| 项目 | 上限/范围 |
| --- | --- |
| 程序 JSON | ≤16384 字符；`id` `[a-z][a-z0-9_]{1,31}`；`why` 8–256 字符 |
| 变量 | ≤16 个；名字 `[a-z][a-z0-9_]{0,15}`；初始值整数 ±1e9 或字符串≤160；运行期保持声明类型 |
| handlers | ≤12 个；单个 `do` 1–256 条指令；全部指令 ≤1024 条 |
| 单次事件执行 | 最多 512 步（每条指令计一步；含循环）；操作数栈 ≤32；字符串≤160；常量 int ±1e9 |
| 定时器 | 每实例待触发 ≤8；延迟整数 1–72000 tick；`tag` 默认空，匹配 `[a-z0-9_.-]{0,32}`；token 由实例单调递增 |
| 事件级联 | 同一线程内程序→方块更新→程序的事件嵌套深度 ≤4，超过丢弃并记 WARN |
| 动作数值 | title 每段≤64；sound vol .05–4/pitch .5–2；particle count 1–64、spread ±4；place/set 局部偏移半径 ≤√8≈2.83；projectile 分速≤2.5、总模长≤4 |
| screens | 见 §5.2（≤8 屏、每屏≤4096 字符、嵌套≤8、总节点≤512 等） |

### 4.6 安全与执行语义

- **无任意代码/命令**：不执行 Java/JS，`message` 等文本只作为显示数据；命令样字符串（如 `/op`、`$(...)`）不会被执行。动作只能调用服务端注册表里的固定 handler；新增动作须模组代码注册，不能来自 JSON。
- **事务性回滚**：每个 handler 执行前对实例的变量与待发定时器做快照；遇到 `ProgramException`/运行时错误时恢复该 handler 的快照并中止同一事件的剩余 handler。**已经发出的外部副作用（已发送消息/音效/粒子、已放置的方块、已生成实体、已打开的界面）不会撤销**。
- 错误不会崩服：VM 错误由宿主 `onError` 记录 WARN；单次事件/处理器的失败不影响其他事件、其他实例。
- 事件嵌套深度限制抑制方块更新/邻居连锁递归；值为空/超长按 §4.2 处理。
- `delprogram` 不强制解绑已放置方块：原绑定实例变为惰性（不执行、不建定时器），可再 `bind` 新程序或 `unbind`。

### 4.7 每实例状态、定时器与持久化

- 程序绑定在 `StudioBlockEntity`：NBT 保存 `programId`、`programState`（变量 `vars` + 待发定时器 `timers`/`nextId`）、`lastRedstone`、对象格 `cellX/Y/Z`。每个实例独立副本；重绑/解绑重置或清除状态与待发定时器；`place_own`/`set_own_block` 生成的新实例是全新状态。
- 网络 `getUpdateTag` 只带 `designId`、`programId` 与格偏移（用于渲染/碰撞/简单客户端判定），**不泄露程序变量与 timers**。
- `timer` 由方块实体 ticker 触发：到期队列只取出 `fireAt≤gameTime` 的项，逐项派发 `timer`（每项独立执行预算），恢复存档后到期项立即补发一次；过时/重复不会重复触发同一 token。定时器只在区块加载且服务端 tick 时运行。
- 性能注意：当前实现给全部标准方块与锚点 BE 提供了服务端 ticker（未绑定程序时快速返回），每个 OBJECT 占位格也有 BE；大规模施工下的 ticker/BE 开销未做压测，详见 [性能与边界](PERFORMANCE_AND_LIMITS.md)（该旧文的交互/碰撞条目以本增补为准）。

### 4.8 命令

所有 `/aidstudio` 子命令仍要求权限等级 2。旧的设计/施工命令见 [使用指南](USAGE.md)；与程序相关的命令：

| 命令 | 作用 |
| --- | --- |
| `/aidstudio program <json>` | 用整段 JSON 原文定义/重定义程序（greedy string；长文本建议走控制台/RCON/命令方块或 `programfile`） |
| `/aidstudio programfile <name>` | 从服务端存档目录 `<world>/aidstudio/programs/<name>.json` 读取（name 规则同 definefile：字母数字下划线连字符开头、可含点、不含 `..`、≤64；自动补 `.json`；文件≤128 KiB）；解析仍受 16384 字符与全部白名单约束 |
| `/aidstudio programs` | 列出程序 id、revision、指令数、变量名、事件 handler 摘要、屏幕 id 与 `why` |
| `/aidstudio delprogram <id>` | 删除程序定义（关闭该程序 UI 会话、广播移除；已绑定实例变惰性） |
| `/aidstudio bind <programId> <x> <y> <z>` | 把程序绑定到坐标所属施工实例（标准方块格或 OBJECT 任意占用格→锚点 BE）；需有效程序与已加载区块；绑定会重置该实例状态并关闭原 UI 会话 |
| `/aidstudio unbind <x> <y> <z>` | 解绑实例并清除程序状态/待发定时器 |
| `/aidstudio state <x> <y> <z>` | 打印实例程序 id、revision、vars、待发定时器与剩余 tick（无程序/惰性/定义缺失也会说明） |
| `/aidstudio shape <x> <y> <z>` | 只读几何调试：打印带 `CollisionContext` 三参的 collision 与 outline AABB（用于核对每格形状；不要用两参 `getCollisionShape` 原版缓存判断动态形状） |

## 5. UI 协议与声明式 GUI 运行时（t6 已实现；纯 JVM 293 项 + v0.2 真实客户端打开/PING/输入/ESC 已验收；输入字符/IME 有限制）

### 5.1 会话与数据包

- 打开只有一条服务端权威路径：程序 `open_ui(uiId)`（需要触发玩家，且 `uiId` 在程序 `screens` 中）→ 服务端记录该玩家的会话并发 `OpenUiS2C(pos, programId, programRevision, uiId, designId, state)`；`state` 是当前变量名→字符串值（≤16 项、值≤160），不含 timers。
- `RefreshUiS2C` 仅发给匹配（维度、pos、programId）且仍在线/在线的查看者；`CloseUiS2C(pos, uiId)` 在 `close_ui`、实例被移除/unbind/重绑/程序重定义或删除、会话失效时发送。玩家按 ESC 只需本地关屏，无关闭 C2S。
- 客户端→服务端：`UiEventC2S(pos, uiId, control, action, value)`。服务端检查：玩家存在、uiId 语法与长度（≤32 字符、`[a-z0-9_.-]{1,32}`）、control≤48、action≤24、value≤160；存在由 `open_ui` 登记的会话且维度/pos/uiId/programId 全部匹配；玩家到方块中心距离≤8；方块仍绑定同一程序且屏幕仍存在。不通过则忽略/关闭会话，不会执行程序。通过后派发 `ui` 事件（参数 `ui,control,action,value,player,block`），无论 handler 是否定义/是否回滚，只要会话仍有效就回推最新 `RefreshUi`。
- 公共客户端桥（无客户端类依赖，供 t6 消费）：

| API | 作用 |
| --- | --- |
| `ProgramUiBus.Open(pos, programId, programRevision, uiId, designId, Map<String,String> state)` | 打开事件记录（state 不可变拷贝） |
| `ProgramUiBus.Refresh(pos, programId, programRevision, uiId, Map<String,String> state)` | 同 uiId 刷新状态（不重开屏幕） |
| `ProgramUiBus.Close(pos, uiId)` | 关闭屏幕 |
| `ProgramUiBus.Hooks { open(Open); refresh(Refresh); close(Close); }` / `ProgramUiBus.setHooks(Hooks)` / `hooks()` | 客户端在主线程注册回调；hooks 为 null 时静默丢弃；Net 已通过 `ctx.enqueueWork` 切到客户端主线程 |
| `ProgramUiBus.findScreen(programId, uiId)` / `program(programId)` / `programs()` / `epoch()` | 读取已同步程序屏幕表（uiId→Raw JSON string；含 revision；epoch 随变更递增） |
| `Net.sendUiEvent(BlockPos pos, String uiId, String control, String action, String value)` | 客户端提交 UI 事件（void；PLAY_TO_SERVER） |

- 屏幕表同步：`Net.syncProgramsTo(player)` 在登录 OnDatapackSync 时发 `ClearProgramsS2C` + 每条 `ProgramS2C(programId, revision, screens)`；define/delete 时广播 `ProgramS2C`/`RemoveProgramS2C`。`OpenUi` 本身不携带屏幕 JSON。

### 5.2 `screens` 结构（服务端校验并保存 Raw JSON，解释归 t6）

- `screens` 可选，若出现须为对象 `{uiId: screenObject}`；uiId 匹配 `[a-z0-9_.-]{1,32}`；最多 8 屏；每个屏幕对象压缩序列化 ≤4096 字符；嵌套深度≤8；总节点数≤512；对象键≤32；数组≤32 项。
- 键须匹配 `[A-Za-z][A-Za-z0-9_-]{0,23}`，并拒绝：`eval, script, javascript, js, command, cmd, exec, run, import, require, class, function, url, href, src, html, __proto__, prototype, constructor`（大小写不敏感拒绝）。
- 值只能是字符串（≤160 字符）、有限数值、布尔、上述范围内的数组/对象；不允许 `null`。服务器不解释这些键的业务含义，仅做结构白名单校验、保存并以 Raw JSON 字符串同步。
- **[tools/presets/computer_terminal.json](../tools/presets/computer_terminal.json)** 的 `screens.main` 使用基础命名约定作为样例（`title/width/height/controls/animations`，控件 `id/type/text/bind/action/x/y/w/h/animation`，动画 `id/type/target/duration`；`bind` 引用已声明程序变量，如 `power/powered/status/ticks/ping/last_ui_action/boots`）。t6 `UiParser` 已兼容 `width/height` 长名别名与 `w/h`（两者都有时 `w/h` 优先），并已通过 `ProgramCodec`+`UiParser`/`UiController` 校验该预设（10 控件、`scanline`/`pulse` 动画、PING 与状态输入事件，见 [UI_RUNTIME.md](UI_RUNTIME.md) §10.16）。**控件类型、action 语义、布局单位与动画的最终规格以 [UI_RUNTIME.md](UI_RUNTIME.md)（`aidstudio.screen/1` 说明）与 t6 源码为准**；服务端只做结构白名单与转发。

### 5.3 已实现范围与真实客户端验收边界（v0.2 更新）

- **已实现（t6 报告）**：`StudioUiRuntime` 在 `FMLClientSetupEvent` 中安装 `ProgramUiBus.Hooks`；客户端消费 `Open/Refresh/Close`，用 `UiParser` 解析 `screens`、`StudioProgramScreen` 绘制 Screen，`UiController` 处理输入/本地动作/翻页/列表滚动/图表/动画与事件发包 `Net.sendUiEvent`；`docs/UI_RUNTIME.md` 记录 293 项纯 JVM 断言通过，以及 t9 终端预设兼容性测试通过（`UiParser` 支持 `width/height` 与 `w/h`）。t6 逻辑、数据绑定、解析/控制器与安全降级实现已完成；原“规划中”状态已结束。
- **真实 GPU 探针已验收（v0.2，小场景）**：探针真实右键对象锚点后 `status.screen=StudioProgramScreen`；真实鼠标点 PING 后界面显示 `ping`/`1`、RCON `aidstudio state` 显示 `ping=1`；真实键盘 ENTER 提交初始文本后界面/服务端显示 `status=状态输入`、`last_ui_action=set_status`；ESC 关闭回世界；`hd:material_0` 等高清图在界面中显示。证据：[ui-probe-open3.png](../verify/out/fullchain/manual/ui-probe-open3.png)、[ui-after-ping.png](../verify/out/fullchain/manual/ui-after-ping.png)、[ui-after-input.png](../verify/out/fullchain/manual/ui-after-input.png)、[real-client-state.txt](../verify/out/fullchain/manual/real-client-state.txt)、完整记录 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。v0.1 t7 独立审阅已通过（[final-review-report.md](final-review-report.md)），v0.2 复核 [v0.2-review.md](v0.2-review.md) 通过（Pass）。
- **仍需如实声明的限制**：输入为单行 `maxlen` 1–160 码点（默认 32；发送前 value 截 160、action ≤24；服务端去 ASCII 控制字符再校验），**无 IME、剪贴板粘贴、鼠标选区**；探针只验证了初始文本+ENTER 与部分键名，全部字符/IME/长文本/所有控件动画边界在真实客户端尚未完成验收。画面仅 854×480 隐藏窗口小场景，不是全屏/压力基准；`HdTexturePainter` 为简化公式（非世界 shader）。`computer_terminal` 样例仍以纯 JVM 与 `hd_showcase` 实机 UI 探针为证据，终端样例本身未被实机逐项点按。

## 6. 审阅修复状态与仍未覆盖的边界

### 6.1 t4 审阅条目处理（以当前源码为准）

| 条目 | 当前状态 |
| --- | --- |
| M1 多格 OBJECT 碰撞/轮廓只在锚点格 | **已在 t5 修复**：形状改为每格局部体素形状。`StudioBlockEntity.getObjectCellShape()` 用格偏移 `cellDx/Y/Z` 从设计体素裁剪本格并缓存；锚点与每个 `studio_void` 的 `getShape/getCollisionShape/getInteractionShape` 都返回本格形状，放置时写入偏移并随 BE NBT/update tag 保存/同步。2×1×1 薄墙样例两格的三参 collision 与 outline 实测均为 `[0,0,0 → 1,1,0.0625]`，重启后一致。注意 `BlockState.getCollisionShape(BlockGetter,BlockPos)` 两参会命中用空世界预计算的原版缓存，不能用来判断动态形状。占位格现在可被选中/破坏，破坏钩子会清理整件。 |
| L1 清理只看方块类型未核对 BE designId | **已修复**：`removeInternal` 对 MATERIAL/OBJECT 每格都核对 BE 存在且 `designId == placement.designId`；`ServerProgramHost.setOwnBlock` 还核对 programId。外部替换为其它设计同类型方块时保留并计入“保留”数。 |
| L2 `interaction.volume` NaN 绕过 | **已修复**（主代理）：`DesignDef.Interaction` 与相关校验拒绝非有限 volume/pitch；工具亦拒绝。 |
| L3 OBJECT 占用 `material_` 保留前缀 | **已修复**（主代理）：`DesignDef` 对 `kind=object` 且 id 以 `material_` 开头直接拒绝。 |
| L4 服务端读交互定义优先 CLIENT_CACHE | **已修复**：`DesignRuntime.find` 先读服务端权威 `serverSnapshot`，为空才回退客户端缓存；`clientDesign/clientDesigns` 只读客户端镜像。 |
| L5 顶层未知字段等 | 旧 [review-report.md](review-report.md) 为 t4 当时快照，未改写；若需要请对照当前 `DesignCodec`/工具校验源码，本文不声称超出已验证范围的修复。 |

### 6.2 仍然存在或未验证的边界

- **只支持主世界施工/绑定实例**：施工索引不分维度；非主世界 `place/remove` 被拒绝，绑定/程序实例实际只存在于主世界。`place_own` 同样受主世界守卫限制。
- **不是批量布局器/不是存档回滚**：`place` 一次一处、只写空气、不回滚到历史建筑；`remove`/破坏仅清理属于本实例的格并保留外部替换内容。
- **真实客户端已覆盖/未覆盖（v0.2）**：已真实验证 854×480 探针小场景的高清源→`aidstudio:texture` →客户端上传（90 条 `upload-ok`）→默认三形态/OBJECT 统一 shader 上屏与真实截图；真实右键打开程序界面、点 PING、初始文本+ENTER 提交、ESC、VM 状态与心跳定时器（见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)）。仍未在真实客户端逐项验证：`attack/step/leave` 等其余事件、所有程序动作的标题/音效/粒子呈现、所有 GUI 控件/动画/主题边界、所有键盘字符/IME/长文本、其它 GPU/驱动/外置渲染模组与大场景性能。
- **PBR 不是完整 PBR 着色**：v0.2 HD 世界 shader 真实采样 albedo/normal/PBR 但为固定方向光/AO/roughness/metalness/emissive 近似（无阴影/反射/真实 BRDF/lightmap/昼夜/色调映射；半透明写深度未排序）；UI `HdTexturePainter` 仍简化公式；`ClientDesignStore` 基础路径尚未接入 t8，默认方块 HD 走独立 `HdBlockRenderer` 并在未就绪时回退 16×16（§3.2）。
- **性能未做大规模压测**：OBJECT 每格都有方块实体；所有标准/锚点 BE 带服务端 ticker（未绑定程序时快速返回）；大量程序实例的每 tick 开销与网络负载未压测。
- **程序动作的玩家依赖**：`message` 在无玩家触发的事件（timer/redstone/neighbor）静默跳过；`title/open_ui` 需要玩家触发否则抛 `ProgramException` 中止该 handler；audio/particle 是方块位置世界效果，不依赖玩家。
- **扩展动作注册时机**：其他模组若注册自定义动作，须在服务端加载程序存档/解析程序前完成注册；否则载入该程序时会被跳过并记 WARN。

## 7. 样例与生成器（tools/presets）

| 文件 | 说明 |
| --- | --- |
| [`tools/presets/computer_terminal.json`](../tools/presets/computer_terminal.json) | `aidstudio.program/1` 电脑终端程序样例：`use` 启动心跳并 `open_ui main`；`redstone` 读取信号 0–15 更新 `power/powered/status` 并 10t 后刷新；`timer` 每 20t 心跳累加 `ticks` 并重排心跳；`ui` 处理 `ping`（递增）与 `set_status`（把事件 `value` 存入 `status`）；带 `screens.main` 声明式面板（状态/红石/心跳/PING 绑定与按钮/输入/动画）。`screens.main` 已通过真实 `ProgramCodec`+`UiParser`/`UiController` 纯 JVM 兼容校验；**v0.2 真实 GPU 探针已验证同机制的 `hd_showcase` 界面打开、PING、初始文本提交与 ESC（输入字符/IME 限制见 REAL）；该终端预设本身未实机逐项点按**。 |
| [`tools/presets/standard_block_quick_interaction.json`](../tools/presets/standard_block_quick_interaction.json) | 标准方块简单交互样例：`kind=material`、`material_5`、强制 albedo/normal/pbr 三图（由 smoked-clay 预设 seed 31 生成），整砖/半砖/楼梯共用；带顶层 `interaction`（message + 已注册音效 `minecraft:block.bell.use`、volume 0.8、pitch 1.2）。不含程序/屏幕，可作为“先新材质三形态、不造 OBJECT”的最小示例。 |
| [`tools/presets/build-presets.mjs`](../tools/presets/build-presets.mjs) | 零依赖生成器：`node presets/build-presets.mjs` 重建上述两文件；`--check` 只比对不写盘。导出 `buildTerminalProgram()`、`buildStandardBlockSample()`、`validateTerminalProgram()`、`buildPresetArtifacts()`；内置离线镜像校验 opcode/事件/动作元数/跳转/变量/screens 结构（最终以服务端 `ProgramCodec` 为准）。 |

**试用命令（离线工具目录参数）**：

```powershell
cd aidstudio-forge\tools
node presets\build-presets.mjs --check
node --test test\programs.test.mjs
npm test                    # 原 35 项 + programs.test.mjs 新增项
npm run check-examples      # 既有示例不变
```

**在服务端试用样例**（需管理员权限 2；施工只在主世界空气格）：

1. 将 `tools/presets/standard_block_quick_interaction.json` 放到服务端存档 `<world>/aidstudio/designs/`（可命名为 `standard_block_quick_interaction.json`），执行 `/aidstudio definefile standard_block_quick_interaction`，随后 `/aidstudio place material_5 <x> <y> <z> [full|slab|stairs]`。右键可收到简单 interaction 的消息/音效（需已安装本模组的 Forge 客户端）。
2. 将 `tools/presets/computer_terminal.json` 放到 `<world>/aidstudio/programs/computer_terminal.json`，执行 `/aidstudio programfile computer_terminal`；先 `/aidstudio place material_5 <x> <y> <z> full`，再 `/aidstudio bind computer_terminal <x> <y> <z>`。用 `/aidstudio state <x> <y> <z>` 看变量/定时器；在相邻格放/拆红石块可触发 `redstone` 分支与 10t `ui_refresh` 定时器；`use` 会启动 20t 心跳、记录 UI 会话并发送 `OpenUi`。t6 已实现客户端 Screen 消费 `ProgramUiBus`（纯 JVM 293 项通过、t9 预设兼容 `UiParser`/`UiController`）；v0.2 真实 GPU 探针已在隔离实例验证同类 `hd_showcase` 屏幕打开、点 PING（`ping=1`）、初始文本+ENTER（`status=状态输入`）与 ESC，见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)；终端预设本身未逐项实机点按。样例 `screens.main` 控件/动画语义见 [UI_RUNTIME.md](UI_RUNTIME.md)。

## 8. 验证与证据范围

- **离线工具**：原有 5 个测试文件（png-textures/design/examples/preview/cli）**35 项保持通过**；新增 `test/programs.test.mjs`（生成器同步/只读 `--check`、终端程序协议结构/红线、screens 白名单拒绝、标准方块三图与简单 interaction 边界、确定性、文档边界措辞）全部通过；`npm run check-examples` 仍一致。具体输出见本次交付记录，复跑命令见 §7。
- **程序引擎实现期留档**（不是本次文档测试重新实机跑出的结果；文件位于本地 `aidstudio-forge/build/`，构建产物可能不入发布包）：纯 Java `ProgramEngineTest` 112/112；专用服务器 RCON `build/t5-smoke/smoke1-result.json` 80/80、重启 `smoke2-result.json` 39/39；t1 基础阶段 92 项。它们证明服务端程序协议/事件/定时/持久化与 M1/L1，但不覆盖真实客户端 GUI/按键/视觉。
- **文档与样例边界**：`tools/presets/*.json` 由 `build-presets.mjs` 生成并只做离线/协议镜像校验；`validateTerminalProgram()` 不替代服务端 `ProgramCodec.parse`，凡两者不一致时以服务端源码与实际命令结果为准。屏幕 `screens` 的业务语义按已实现的 t6 文档 [UI_RUNTIME.md](UI_RUNTIME.md) 与源码；t9 终端预设已通过其纯 JVM 兼容校验。
- **样例实际验证范围（t9 交付时）**：`computer_terminal.json` 经真实 Java `ProgramCodec.parse` + `ProgramVm` 运行 18 项检查通过，并在真实 Forge 1.20.1 专用服务器经 `programfile` 导入为 r1（61 指令、screens[main]）；`material_5` 经 `definefile` 导入，终端绑定方块后红石通断实测 `power 15 → online/relay online`、`power 0 → offline/relay offline`，10t `ui_refresh` 定时器到点清空。该专用服务器验收只证明服务端预设/状态/定时逻辑，不包含真实客户端 GUI。
- **t6/t8 v0.2 后续证据**：t6 的 293 项纯 JVM UI 断言（`UiRuntimeTest`，见 [UI_RUNTIME.md](UI_RUNTIME.md) §10）与编译属于逻辑/编译验证；v0.2 已补真实 GPU 探针：屏幕打开、PING、初始文本+ENTER、ESC 与真实截图/VM 状态，详见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。高清链路：服务端 `HdStreamTest` 75/75 + 专用服务器 RCON 38/38（17–1024 规则，32/100/384 成功、16/0/1025/2048 拒绝）；客户端 t21 后 `TextureChannelCheck` 899、`TextureArbitrarySizeCheck` 1468、`TextureNetworkBridgeCheck` 439、`GlConstantsCheck` 57（共 2863 断言 PASS）；真实 GPU 日志 90 条 `upload-ok`、`unified shader ready program=15`、三条 `HD active` 与截图。**实机仅覆盖旧四档小场景；PBR 仍为近似；规模未压测；任意非 2 次幂尺寸/子行上传仅纯 Java/编译验证，真实 GPU 尚未完成验收**。v0.1 t7 报告与 v0.2 [v0.2-review.md](v0.2-review.md) 均已通过（历史/当前快照分别保留）。
- 另请阅读：[独立高清贴图通道（v0.2 端到端已接入：服务端/队列/桥/默认方块 shader）](texture-channel.md)、[真实客户端验收记录](REAL_CLIENT_VALIDATION.md)、[最终状态汇总](FINAL_STATUS.md)、[原使用指南（基础命令，交互条目以本文为准）](USAGE.md)、[原协议约定（以本增补为准）](PROTOCOL.md)、[原性能与边界（以本增补为准）](PERFORMANCE_AND_LIMITS.md)。
