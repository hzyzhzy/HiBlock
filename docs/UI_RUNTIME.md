# 声明式界面运行时（`com.hzy.aidstudio.client.ui`，t6）

客户端把服务端程序定义里的 `screens`（按 `uiId` 存放的声明式 JSON）渲染成 Minecraft Screen：
数据绑定、状态展示、输入控件、页签、列表/图表、时间函数动画与主题样式。**界面不执行任何脚本/命令/Java 代码**；
一切输入只会产生固定的界面本地动作或 `Net.sendUiEvent` 约定的字符串事件，由服务端程序沙盒决定后果。

> **v0.2 状态更新（2026-12-22，先读；取代本页实机前“未验证”结论）**：t6 已在真实 Forge 1.20.1 GPU 探针客户端小场景验收：右键对象锚点打开 `StudioProgramScreen`、点 PING（RCON `ping=1`）、初始文本+ENTER 提交（`status=状态输入`、`last_ui_action=set_status`）、ESC 关闭；`hd:material_0` 等高清图在界面中显示真实砖纹。真实截图/日志/VM 状态与两次实机崩溃修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)，最终口径见 [FINAL_STATUS.md](FINAL_STATUS.md)，v0.2 独立复核 [v0.2-review.md](v0.2-review.md) 通过（Pass）。`GlStateGuardTest` 在 v0.2 为 **49 断言**（含世界绘制状态 8 条；旧文“41 项”已过时）；`HdTexturePainter` 的 GLSL 编译/GL 状态恢复与真实 t8 上传已在 v0.2 实机运行（日志 90 条 `upload-ok`、截图 `ui-probe-open3.png` 等）。**仍有限**：854×480 隐藏窗口小场景、不完整 PBR/未压测；输入单行 `maxlen` 1–160 码点（默认 32）、无 IME/粘贴/选区，探针只验初始文本+ENTER 与部分键名；本页 UI `HdTexturePainter` 仍是简化 albedo/AO/emissive 公式，默认方块世界渲染由独立 `HdBlockRenderer` 统一 shader（近似 PBR，未就绪回退 16×16）。

- 示例程序：[`docs/examples/program_desk_ui.json`](examples/program_desk_ui.json)（真实 `ProgramCodec.parse` 校验通过：`desk_ui` r1、2 个 handler、`screens=[main]` 2936 字符、`vars=[count]`）。
- 测试入口：[`src/test/java/com/hzy/aidstudio/client/ui/UiRuntimeTest.java`](../src/test/java/com/hzy/aidstudio/client/ui/UiRuntimeTest.java)（纯 JVM，293 项断言全过，见 §10）。
- t9 预设 `tools/presets/computer_terminal.json` 的 `screens.main` 已兼容并通过真实 `ProgramCodec` + `UiParser`/`UiController` 校验（见 §10 第 16 条）。

## 1. 文件清单与职责

| 文件 | 职责 | 是否依赖 Minecraft |
| --- | --- | --- |
| `client/ui/UiJson.java` | 只读严格 JSON 解析（Map/List/String/Double/Boolean），限长 8192、深度 16、节点 2048 | 否 |
| `client/ui/UiModel.java` | 屏幕/页面/控件/主题/动画数据模型 | 否 |
| `client/ui/UiParser.java` | `screens[uiId]` JSON → `ScreenDef`；未知控件降级为占位，未知字段取默认；防超大/超多 | 否 |
| `client/ui/UiBindings.java` | `bind` 路径解析、`{path}` 模板、只读白名单 `DATA_PATHS` | 否 |
| `client/ui/UiAnimation.java` | 时间函数动画纯函数（输入 tick，输出 alpha/dx/dy/bright/reveal/textDx） | 否 |
| `client/ui/UiLayout.java` | 九宫格切片几何（目标矩形 + UV 子矩形） | 否 |
| `client/ui/UiController.java` | 界面状态机：状态快照、局部变量、切页、焦点/输入缓冲、滚动、事件与本地动作 | 否 |
| `client/ui/StudioProgramScreen.java` | `Screen` 外壳：GuiGraphics 绘制、鼠标/键盘转发、错误面板 | 是 |
| `client/ui/HdTexturePainter.java` | 通过 t8 `TextureChannelRuntime`/`IndieTextureShaders` 直绘独立 GL 纹理数组层 | 是（LWJGL） |
| `client/ui/ClientUiData.java` | 只读客户端数据源实现（玩家/世界/背包统计） | 是 |
| `client/ui/StudioUiRuntime.java` | 实现 `ProgramUiBus.Hooks`：Open/Refresh/Close → Screen 生命周期 | 是 |
| `client/ClientSetupEvents.java` | 新增 `FMLClientSetupEvent` → `StudioUiRuntime.install()`（挂 hooks） | 是 |
| `client/ClientGameEvents.java` | `TextureChannelRuntime.tick()`、`onLogout()` 与 `StudioUiRuntime.onLogout()` | 是 |

## 2. 接入链路

1. 服务端程序 `ProgramS2C` 在登录/定义时把 `screens`（`uiId → 原始 JSON`）同步到 `ProgramUiBus`（t5）。
2. 程序 `open_ui` 动作在玩家触发后，`Net` 在 `ctx.enqueueWork` 的客户端主线程回调
   `ProgramUiBus.hooks().open(Open(pos, programId, programRevision, uiId, designId, state))`。
3. `StudioUiRuntime.open` 用 `ProgramUiBus.findScreen(programId, uiId)` 取原始屏幕 JSON，创建 `StudioProgramScreen` 并 `Minecraft.setScreen(...)`。
   同一会话重复 Open 只刷新状态；不同会话直接替换当前界面。
4. `Refresh` 只更新同一 `pos + programId + uiId` 界面的状态；若 `programRevision` 带来新的屏幕 JSON 会重新解析（尽量保留当前页、局部变量与输入缓冲）。
5. `Close`（方块移除/解绑/程序重定义或删除/玩家距离>8 格）或界面里的 `ui:close` / ESC 关闭界面。
6. 登出：`ClientGameEvents.onLoggingOut` 调 `StudioUiRuntime.onLogout()`、`TextureChannelRuntime.onLogout()`，并释放 t2 动态贴图。
7. 客户端 tick：`TextureChannelRuntime.tick()` 推进 t8 上传队列（通道未创建时为空操作）；界面 `tick()` 推进动画时钟。

**Open 不带屏幕定义**：屏幕 JSON 永远从 `ProgramUiBus.findScreen(programId, uiId)` 取；若 Open 到达时程序表还没同步到该屏，界面显示「界面定义不可用」错误面板，随后 Refresh/重发屏幕表时可以恢复。

## 3. 屏幕 JSON（`aidstudio.screen/1`）

整个对象受 t5 服务端结构校验约束（见 §8）：单屏压缩后 ≤ 4096 字符、节点 ≤ 512、嵌套 ≤ 8 层、对象 ≤ 32 键、数组 ≤ 32 项、字符串 ≤ 160 字符、只允许字符串/有限数值/布尔/对象/数组、不允许 null；键名 `[A-Za-z][A-Za-z0-9_-]{0,23}` 且禁用 `eval/script/js/command/cmd/exec/run/import/require/class/function/url/href/src/html/__proto__/prototype/constructor`。
客户端解析器另有上限：原文 ≤ 8192 字符、深度 16、节点 2048、控件 ≤ 48、动画 ≤ 16。

### 3.1 顶层字段

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `title` | string | 标题（≤160；空则「程序界面」）。页签只有一个页面时也用它 |
| `w`, `h` | number | 逻辑画布尺寸，默认 320×200；clamp：w 120–480、h 72–420。窗口更小时整体按比例缩小定位（字体不缩放）。同时兼容长名别名 `width`、`height`（t9 的 `computer_terminal` 预设用长名；两者都存在时 `w/h` 优先） |
| `theme` | object | 见 §3.2 |
| `vars` | object | 界面局部变量初值（≤16 个，名 `[a-z][a-z0-9_]{0,15}`，值为字符串/有限数/布尔，转字符串 ≤160）。可用 `local.<name>` 绑定 |
| `pages` | array | `[{ "id": "main", "title": "状态" }, ...]`（≤8；id `[A-Za-z0-9_.-]{1,24}`，title ≤24）。缺省时自动从控件 `page` 收集（默认 `main`） |
| `controls` | array | 控件列表（≤48），同一页按数组顺序叠放（后者在上） |
| `animations` | array | 动画列表（≤16），见 §5 |

### 3.2 主题 `theme`

颜色字符串为 `#RRGGBB`（补不透明）或 `#AARRGGBB`。缺省/非法颜色回退默认暗色主题。

| 键 | 默认 | 用途 |
| --- | --- | --- |
| `bg` | `#F2101420` | 画布背景 |
| `panel` | `#FF1B2233` | 面板/按钮/输入框/列表/图表底 |
| `text` | `#FFE6EDF3` | 正文 |
| `muted` | `#FF8B98A9` | 次要文字/占位文字 |
| `accent` | `#FF4DA3FF` | 强调色（悬停按钮、进度填充、图表、页签、选中行） |
| `border` | `#FF33415C` | 边框 |
| `danger` | `#FFFF6B6B` | 错误标题 |
| `ok` | `#FF3DDC97` | 预留（当前未用于绘制） |

### 3.3 控件通用字段

| 字段 | 类型/默认 | 说明 |
| --- | --- | --- |
| `id` | string | 交互必需；合法 `[A-Za-z0-9_.-]{1,24}`，非法/缺省自动 `c<索引>`，重复自动加 `_2`。`control` 事件字段和本地动画目标 `target` 都用它 |
| `type` | string=`label` | `label`（别名 `text`）/`button`/`input`/`progress`/`list`/`chart`/`image`/`panel`；未知类型画占位框 `?type` |
| `x`,`y`,`w`,`h` | number | 画布局部坐标/尺寸（默认 8,8；w 80；h 按类型：label 10、button/input 18、progress 14、list/chart 64、image 32、panel 40）。x/y clamp [-200,600]/[-200,500]，w [1,480]，h [1,420] |
| `page` | string | 所属页；缺省/未知分配到第一页（不丢弃控件） |
| `text` | string | 文本/标题/初始值；支持 `{path}` 模板（见 §4）。输入框的初始文字用 `text`/`value`/`bind`；占位提示用 `placeholder` |
| `bind` | path | 绑定路径（`[a-z][a-z0-9_]*(\.[a-z0-9_]+){0,2}`，≤64）；非法路径忽略（控件仍显示 `text`） |
| `action` | string | 交互动作（≤40 存储；见 §6）。空 = 非交互控件（`button` 无动作不发送；`input` 默认动作 `submit`；`list` 默认动作 `select`） |
| `value` | string | 按钮/其他交互控件的静态事件值（≤160；模板 `{path}` 不展开，按原字符串发送） |
| `visible` | path | 可选；绑定值为真（非空且不是 `0`/`false`）才显示并可点击/参与渲染与命中 |
| `color`,`bg`,`border` | color | 可选；覆盖主题的正文色/背景/边框（例如进度条填充色用 `color`） |
| `align` | `left`/`center`/`right` | 文本对齐（label） |
| `placeholder` | string | `input` 占位提示（≤48） |
| `maxlen` | int 1–160，默认 32 | `input` 最大字符数（按码点计） |
| `pad` | int 0–16，默认 4 | 内边距（panel/label 文本起点、input/list 内边距） |
| `uv` | [u0,v0,u1,v1]（0–1） | `image` 源 UV 子矩形（默认 `[0,0,1,1]`；v=0 为图像顶部） |
| `nine` | [l,t,r,b]（0–0.45） | `image` 九宫格边距比例（四个角固定、边/中心拉伸） |
| `tw`,`th` | int 1–1024，默认 16 | 普通资源图的像素尺寸（源 UV 换算成像素）；HD 图不需要 |
| `image` | string | `image` 的图源：`hd:<materialKey>` 或原版资源 `namespace:path`（例如 `minecraft:textures/block/diamond_block.png`）。`http://`/`https://`、`file:` 等一律拒绝为空 |

控件专用字段：

- **`panel`**：背景矩形 + 边框；有 `text` 时左上角用模板文字显示（`muted` 或 `color`）。
- **`label`**：`bind` 非空显示绑定值（解析失败显示 `?`）；否则显示 `text` 模板。超出控件矩形的部分被 scissor 裁剪。
- **`button`**：悬停高亮（强调色底 + 深色文字）；显示 `bind` 值或 `text` 模板（空则显示 id）。点击发送事件或执行本地动作。
- **`input`**：单行文本输入；点击聚焦（强调色边框 + 闪烁光标），`charTyped` 追加可打印字符，`Backspace` 删一个码点，`Enter`/小键盘 Enter 提交，`Tab` 切到下一个输入框。初始文字来自 `bind` 的当前解析值，否则 `value`，否则 `text`（都会截到 `maxlen`）。提交时发送 `control=input.id`、`action=input.action`（空则 `"submit"`）、`value=输入内容`。点击空白处不提交（仅取消焦点）。
- **`progress`**：`bind` 数值映射到 `[min,max]`（默认 0–100；无 `bind` 视为 0）得到比例并 clamp 0–1；填充色 `color` 或 `accent`；文字显示：`text` 模板（无 bind）或绑定值，后面附 `NN%`（两者都空只显示百分比）。
- **`list`**：数据来自 `items`（字符串数组 ≤24 项或逗号/换行分隔的字符串），`bind` 优先于无 `items` 时：把绑定值按 `,` 或换行拆成 ≤24 项（每项 ≤48 字符）。`rowh`（8–24，默认 11）行高；可见行数 `floor((h-2*pad)/rowh)`；鼠标滚轮滚动；点击行发送 `control=list.id`、`action=list.action`（空则 `"select"`）、`value=该项文本`。`ui:set:<var>` 动作可把所选项写入局部变量。
- **`chart`**：`series` 数值数组 ≤24 或逗号/空白分隔字符串；否则 `bind` 的当前值按同样规则解析（跳过非法项）。`chart:"bar"`（默认）柱状图 / `"line"` 折线图；值域 `min`/`max`（未给时 min=min(0,数据最小)、max=数据最大；只给一侧时另一侧仍自动）。`color` 指定图形色。
- **`image`**：见 §5.4（普通资源图 / 九宫格 / HD 通道）。

### 3.4 数组/数值上限速查（客户端）

控件 ≤48；列表/图表项 ≤24；动画 ≤16；局部变量 ≤16 初值（运行时最多 32）；状态快照运行时最多接受 32 个变量、每值 ≤160 字符；输入 `maxlen` ≤160；事件 `action` 发往服务端前检查 ≤24；发送前 `value` 截到 160。

## 4. 数据绑定

`bind` 只允许路径语法 `[a-z][a-z0-9_]*(\.[a-z0-9_]+){0,2}`，没有算术、函数、括号、字符串拼接或求值。

解析顺序（`UiBindings.resolve`）：

1. `local.<name>` → 界面局部变量（`vars` 初值；`ui:set`/`ui:toggle` 及输入/列表本地写入；只在本次 Screen 会话内存在，关闭/重开重置；与程序状态隔离）。
2. `ui.program` / `ui.id` / `ui.revision` → 当前程序 id / uiId / 程序修订号。
3. 不含 `player.`/`world.`/`inv.` 前缀的普通名（如 `count` 或显式 `state.count`）→ 先查服务端同步的程序状态快照（`Open.state` / `Refresh.state`，变量名→字符串），再查同名局部变量；都没有返回 null。
4. `player.*` / `world.*` / `inv.*` 只接受下表白名单路径；其它一律 null。数据每次渲染时由 `ClientUiData` 现读玩家/世界，不缓存对象。

模板：`text` 中的 `{path}` 被替换为绑定值，无法解析的路径显示 `?`；结果截到 240 字符（最多处理到 512 字符长度）。`display(c)` 对 `bind` 非空时直接显示绑定值（null 显示 `?`），不再套 `text`。

### 4.1 只读白名单

| 路径 | 含义 |
| --- | --- |
| `player.name` | 本地玩家名 |
| `player.hp` / `player.max_hp` / `player.absorption` | 当前生命 / 最大生命 / 吸收值 |
| `player.hunger` / `player.saturation` | 饥饿值 0–20 / 饱和度 |
| `player.armor` / `player.air` / `player.max_air` | 护甲值 / 当前氧气 / 最大氧气 |
| `player.x` / `player.y` / `player.z` | 坐标（数字保留最多 2 位小数） |
| `player.yaw` / `player.pitch` | 朝向角度 |
| `player.xp_level` / `player.xp_progress` | 经验等级 / 经验条进度 0–1 |
| `player.gamemode` | `creative`/`spectator`/`survival`（adventure 归入 survival，未区分） |
| `player.dimension` | 维度资源位置字符串 |
| `player.facing` | 水平朝向 `north`/`south`/`east`/`west` |
| `player.sprinting` / `player.sneaking` / `player.swimming` / `player.flying` / `player.on_ground` | 布尔值 `true`/`false` |
| `world.time` | 当日时间 0–23999（`dayTime mod 24000`） |
| `world.day` | 游戏内天数（`dayTime div 24000`） |
| `world.rain` / `world.thunder` | 当前雨/雷强度取整百分比 0–100 |
| `world.dimension` | 维度资源位置字符串 |
| `world.light` | 脚下方块光照 0–15 |
| `inv.items` / `inv.empty` | 背包容器总物品数 / 空槽位数（`Inventory.getContainerSize()` 全部槽） |
| `inv.slot` / `inv.held` / `inv.held_count` | 选中快捷栏索引 / 主手物品显示名 / 主手数量 |

没有文件、网络、剪贴板、任意实体/NBT、世界方块扫描等数据源；玩家离线（`mc.player == null`）时全部返回 null。

## 5. 动画与图片

### 5.1 动画字段（`animations[]`）

| 字段 | 说明 |
| --- | --- |
| `type` | `pulse`、`breathe`、`blink`、`fade`、`slide`、`typewriter`、`marquee`、`scanline`；未知类型忽略 |
| `target` | 控件 id，或 `*`（所有控件）；`scanline` 用 `screen`（或 `*`）表示整屏叠加；目标不存在则忽略该动画 |
| `duration` | 一个周期的 tick 数（20 tick = 1 秒），1–400，默认 20 |
| `delay` | 开始前等待的 tick 数 0–400，默认 0（等待期间无效果、保持原样） |
| `repeat` | 播放次数 0–1000；**0 = 无限循环**。缺省：`pulse/breathe/blink/marquee` 为 0（无限），其余为 1 |
| `easing` | `linear`、`in`、`out`、`inout`、`sine`；缺省循环类为 `sine`，`slide` 为 `out`，其余 `linear` |
| `from`,`to` | 数值（可选）。`fade`：透明度起止，缺省 0→1；`slide`：像素位移起止（给任意一个时按 from→to 缺省 0/0） |
| `dir`,`dist` | `slide` 无 `from/to` 时的入场方向 `left/right/up/down`（默认 right）与距离像素（0–200，默认 12），从 `dir*dist` 缓动回 0 |
| `speed`,`phase` | `marquee` 的滚动速度 px/tick（0.1–8，默认 1，`dist` 默认 12、最小 8 为总行程）；`phase` 0–1 加到周期相位 |
| `when` | 可选绑定路径；解析值为假时不播放该动画（配合 `action:"ui:toggle:<var>"` 实现动画开关） |

时间由 `UiController.tick()`（Screen.tick，20 Hz）驱动，是纯函数；同目标多个动画叠加：alpha 相乘、位移相加、bright 相乘、reveal 取最小。

- `pulse`：alpha = `0.55 + 0.45 * (0.5 - 0.5*cos(2π(progress+phase)))`，周期开始 0.55、半周期 1.0。
- `breathe`：alpha = `0.70 + 0.30 * (0.5 - 0.5*cos(...))`。
- `blink`：前半周期 alpha 1，后半周期 0.35。
- `fade`：alpha 乘 `lerp(from,to,ease(progress))`（clamp 0–1）。
- `slide`：控件渲染与命中区域一起平移 `dx/dy`。
- `typewriter`：按进度截断 label/button/progress 的可见文字（`ceil(len*progress)` 个字符）。
- `marquee`：仅文本在控件框内水平滚动（`textDx`，scissor 裁剪；不移动边框与命中），适合公告/长文本。
- `scanline`：屏幕级叠加动画（`target:"screen"` 或 `"*"`）：按 `duration` tick 周期在画布内自上而下移动一条半透明强调色扫描亮线（由 `StudioProgramScreen.drawScanline` 绘制，不修饰控件、不影响命中）；`repeat` 缺省无限（0）。

`bright` 乘到填充/文本/图形颜色上（变暗），HD 图以顶点色亮度应用；对普通资源图 `blit` 不应用 bright/alpha（原版 `blit` 无颜色参数；该类控件需要淡入时可拆成两段状态或只在 `visible/panel/label` 上叠加效果）。

### 5.2 透明度与颜色

控件所有 GUI 颜色（bg/文本/边框/进度/图表）都乘控件动画 alpha；窗口全屏遮罩 `0x99000000` 在进入时画一次。

### 5.3 结束行为

一次性动画结束后保持终值（`fade` 保持 to、`slide` 保持 0 位移、`typewriter` 保持全部可见）。界面关闭再打开会重建 `UiController`，动画时钟与局部变量重置。

### 5.4 图片：普通资源与九宫格

- 普通资源：`image:"namespace:path"`（会检查 `ResourceManager` 中是否存在；不存在显示占位框「缺图 …」）。`tw/th` 给出原图像素尺寸以便按像素取 `uv`/九宫格切片。路径不得包含 `://`；`http:`/`https:` 直接拒绝。
- 九宫格：`nine:[l,t,r,b]` 为源图边长比例（0–0.45）；`UiLayout.nineSlice` 将目标矩形切成最多 9 块，角保持比例、边/中心拉伸；目标尺寸小于边距和时压缩边距避免重叠。普通资源按 `tw/th` 转成像素源矩形后逐块 `blit`。
- 资源缺失/非法：画带边框的占位框（「无图」「缺图…」「图源非法」「HD图不可用」），不抛异常。

### 5.5 高清独立纹理通道（t8 集成）

`image:"hd:<materialKey>"`（`materialKey` 允许 `[A-Za-z0-9_./:#-]{1,64}`，如 `material_0` 或 `designId#slot`）走 t8 `com.hzy.aidstudio.client.texture`：

1. 每帧（**不跨帧缓存 binding**）调用 `TextureChannelRuntime.bindingFor(materialKey)` 取得 `TextureBinding`（显存不足/加载中/失败时为共享占位绑定）。
2. 取三个通道 `binding.slot(ALBEDO/NORMAL/PBR)` 的 `GpuSlot(texture, layer, width, height)`；不把任何像素写入 `TextureManager` 或默认方块/物品图集。
3. `HdTexturePainter` 懒编译一次 t8 的 `IndieTextureShaders.VERTEX_SOURCE`/`FRAGMENT_SOURCE`，按 t8 约定的 uniform（`uModelViewMat/uProjMat` 置单位阵、`uAlbedoArray/uNormalArray/uPbrArray` 绑到纹理单元 0/1/2、`uLayer`、`uUvRect`、`uAlphaMode=2`）与顶点属性（`Position/Color/UV0/UV2`）用独立 GL program + VAO/VBO 画屏幕空间三角形对；绘制前后的 GL 状态由 `GlStateGuard`（纯 Java，真实 GL 经 `HdTexturePainter.LIVE_OPS` 适配）捕获并在 finally 恢复：program、VAO、数组缓冲、活动纹理单元、三个纹理数组绑定、深度/混合/剔除开关，以及混合函数四因子（`glBlendFunc`/`GL14.glBlendFuncSeparate` 的 srcRgb/dstRgb/srcAlpha/dstAlpha 原样还原，成功与异常路径均生效）；`enterDrawState` 或绘制抛异常也恢复，单步恢复失败仍继续其余项（见 §10 `GlStateGuardTest`）；`ensureProgram` 首次建 VAO/VBO 同样保存并还原旧绑定。调用前 `GuiGraphics.flush()` 保证先前文本/矩形先绘制。
4. 输出公式就是 t8 参考片元着色器：albedo 乘顶点亮度与 AO 近似，emissive 混合 albedo，输出 albedo alpha；**不计算完整 PBR 光照**（normal 仅采样未参与方程，roughness/metalness 未使用）。UI 动画的 `bright` 通过顶点色应用；UI 动画 alpha 不能传给该着色器（albedo 自身 alpha 决定输出 alpha）。
5. `nine`/`uv` 对 HD 同样生效：按九宫格/UV 子矩形多次调用 `drawRect`。
6. 降级：`HdTexturePainter` 构造通道/编译 GLSL/绑定纹理抛出任何异常都记录一次 WARN 并返回 `false`，界面画「HD图不可用」占位框；着色器编译失败后本进程不再重试（`broken`）。t8 通道未收到高清流时显示 t8 自带占位层。
7. 客户端 tick 已接 `TextureChannelRuntime.tick()`（`ClientGameEvents`），登出调用 `TextureChannelRuntime.onLogout()`。**服务端高清流发送/接线不在 t6 范围**（t8 文档 §5.3 说明需要服务端高清源存储与发送调度）；本运行时只按 t8 binding 接口渲染已有/占位内容。

## 6. 交互动作与事件协议

点击/提交后 `UiController.sendAction` 先看 `action` 前缀：

| `action` | 结果（纯客户端本地，不发包） |
| --- | --- |
| `ui:close` | 关闭当前程序界面（等价 ESC；不向服务端发包） |
| `ui:page:<pageId>` | 切到已声明的页面（不存在则无动作）；清焦点与列表滚动 |
| `ui:toggle:<localVar>` | 局部变量取反（当前值为非空且非 `0`/`false` → `0`，否则 `1`）。配合 `visible`/`when` 做开合与动画开关 |
| `ui:set:<localVar>=<value>` | 设置局部变量（变量名须匹配 `[a-z][a-z0-9_]{0,15}`，值截到 160） |
| `ui:set:<localVar>` | 把本次输入值/所选项/按钮静态 `value` 写入局部变量 |
| 其他 `ui:` 前缀 | 记录 `lastActionError` 并忽略（不发送） |

其余非空 `action`：检查长度 ≤24 后调用 `Net.sendUiEvent(open.pos(), open.uiId(), controlId, action, value)`（`PLAY_TO_SERVER`，void）；`control` 截到 48、`value` 截到 160。服务端只接受已由 `open_ui` 建立会话的玩家、同维度/同 pos/uiId/programId、距离 ≤8；把 `ui/control/action/value/player/block` 放进程序的 `on:"ui"` 事件，处理完后自动给该玩家回 `Refresh(state)`。界面**不做本地乐观状态更新**，绑定值等服务端状态回推；客户端本地动作仅限上表，不会改变程序状态。

程序里如何用 `inc`/`reset` 与 `Refresh` 自动更新：见示例程序 `handlers`：`on:"ui"` 读 `event control` 等于 `inc` 时 `count+1`，`reset` 时清零；服务端 `ProgramRuntime.handleUiEvent` 派发后自动 `Net.sendRefreshUi(...)`。

键盘：ESC 总是关闭界面（即使输入框聚焦）；输入框聚焦时 Backspace/Enter/Tab 由输入框消费；其余按键交还原版 Screen。`mouseScrolled` 滚轮只滚指针下的 `list`。无键盘焦点陷阱或 Tab 在控件间导航（仅输入框之间）。

## 7. 客户端与 t5 的接口（已消费）

- `ProgramUiBus.Hooks`：`open(Open)`、`refresh(Refresh)`、`close(Close)`；回调都在 `ctx.enqueueWork` 后的主线程；`hooks == null` 时 `ProgramUiBus.openLocal/...` 静默忽略。
- `ProgramUiBus.findScreen(programId, uiId)` / `program(programId)` / `programs()` / `epoch()`：屏幕定义只读读取。
- `Net.sendUiEvent(BlockPos pos, String uiId, String control, String action, String value)`：void。
- 记录字段：`Open(pos, programId, programRevision, uiId, designId, state)`、`Refresh(pos, programId, programRevision, uiId, state)`、`Close(pos, uiId)`；`state` 为不可变 `Map<String,String>`（程序变量名→显示字符串，不含 timers）。
- `StudioClientUi`（t2 预留的 `Opener` 接口）保持原样；程序界面主入口是 `ProgramUiBus` 的 `uiId`。

## 8. 安全模型与限制

**客户端**

- 不编译/解释任何脚本、表达式、Java、命令：`bind`/`template`/`visible`/`when` 仅做路径查表；`action` 只有固定前缀的本地动作或字符串发包；`image` 只接受 `hd:<键>` 或 `namespace:path` 资源标识，不发网络请求、不读文件路径。
- JSON 解析有固定上限、拒绝尾随内容/未闭合/控制字符；未知字段忽略、未知控件类型/未知动画类型安全降级；解析异常显示错误面板而不是崩溃。
- 事件值发送前截断到 t5 规定长度；超长 action 直接不发送并记录错误；服务端仍会独立校验会话/距离/长度。
- 输入框只做单行字符追加/退格/提交；`Character.isISOControl` 的字符被忽略；不支持粘贴/输入法组合（见 §9）。
- 所有数据源只读且按白名单路径返回字符串；UI 无法写玩家数据或背包。

**服务端（t5 既有，不是本任务新增）**

- `ProgramCodec` 对 `screens` 的结构白名单/禁用键/大小/节点数检查（§3 开头）；程序本身是沙盒 VM，动作白名单不含任意命令。
- `ProgramRuntime.handleUiEvent` 只认打开会话的玩家、同维度/同方块/同 uiId/programId、距离 ≤8、事件长度限制；超限/无会话静默丢弃。

## 9. 能力边界与未验证项（如实）

- **真实客户端验收范围（v0.2）**：已完成登录隔离实例、真实右键打开界面、点 PING、输入框初始文本+ENTER 提交、ESC 关闭，真实截图/服务端 VM 状态/日志一致（见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)）；纯 JVM `UiRuntimeTest` 293/293、`GlStateGuardTest` **49/49**。但仅 854×480 隐藏窗口小场景与 `hd_showcase` 界面；**没有**逐项实机验证所有控件/动画/主题、所有键盘字符/IME/长文本或大场景性能，t9 终端预设仅纯 JVM 兼容。
- **高清 GL 着色器**：`HdTexturePainter` 使用 t8 参考 GLSL 源码自建 program/VAO/VBO，v0.2 实机日志/截图已确认编译成功（`unified shader ready` 为世界方块程序；UI 两枚 HD 图实际显示）与画面方向/混合正常；GL 状态恢复由 `GlStateGuard` + 纯 JVM `GlStateGuardTest`（**49 断言**，含混合四因子、异常 finally、单步失败继续等）覆盖，真实驱动回读仍不等同于自动化断言。失败仍回退占位框；t8 的任意非 2 次幂尺寸/子行上传仅纯 Java/编译验证，真实 GPU 尚未完成验收（详见 [texture-channel.md](texture-channel.md) §7）。
- **PBR**：本页 UI 的 `HdTexturePainter` 仅按简化片元着色器输出 albedo/AO/emissive 混合（法线/roughness/metalness 不作为完整 PBR 光照使用）；普通方块默认路径在 HD 就绪时改由 `HdBlockRenderer` 统一 shader 真实采样三通道数组（固定方向光/半角、AO/roughness/metalness/emissive 近似，无阴影/反射/真实 BRDF/lightmap/昼夜/色调映射，**不是完整 PBR**）；未就绪/失败/淘汰回退 t2 16×16 albedo 路径。
- **文字**：`GuiGraphics.drawString` 原版字体；中文等取决于游戏语言/字体回退；没有自动换行（仅错误面板按宽度换行）、没有富文本/颜色标记/图标字体。窗口很小时只缩小控件坐标/尺寸，文字保持原像素大小，可能溢出（有 scissor 裁剪）。
- **输入**：单行；`maxlen` 1–160 码点（默认 32，按码点计，初始绑定/值/文本按 maxlen 截断）；客户端发送前 action ≤24、value 截到 160；服务端去除 ASCII 控制字符（`<0x20`/`0x7F`）后再校验 control≤48/action≤24/value≤160；无选区/鼠标拖选、无复制粘贴、无输入法组合（IME）；`charTyped` 直接字符可追加。真实探针只验证初始文本+ENTER 与部分键名，不代表所有 Unicode 字符/输入法/长度边界已实测。
- **色彩**：普通资源 `blit` 不应用动画 alpha/bright（见 §5.1）；HD 图的 UI alpha 动画不生效（由 albedo alpha 决定）。进度/图表没有 tooltip/渐变/平滑曲线。
- **图表**：仅柱状图/折线图，值域线性；≤24 点；折线用 1px 像素步进。
- **列表**：仅文本行、单列、滚轮滚动；没有虚拟列表/排序/过滤；≤24 项、每项 ≤48 字符。
- **数据**：`player.gamemode` 未区分 adventure/spectator 外模式细节；`world.rain/thunder` 是整百分比近似；`inv.items` 计入全部容器槽（含装备栏/副手，取决于 `Inventory.getContainerSize()`）；`world.light` 只取方块光照不含天空光；不含实体/方块扫描/计分板数据源。
- **动作**：没有本地表达式/计算/条件跳转；客户端动作固定 5 类；`ui:set` 值不含模板替换（除无 `=` 的输入值路径）。`ui:toggle` 等本地变量不会持久化到其他玩家或下次打开。
- **界面切换**：程序界面打开时没有额外容器/物品栏共存；没有多窗口/嵌套 Screen；同一玩家同时最多一个 `ProgramUiBus` 会话（服务端契约），其他玩家的 Open/Refresh/Close 不会广播给非查看者。
- **协议限制导致示例尺寸**：单屏 4096 字符很紧凑；控件/动画数组受 t5 的 32 项/对象键上限约束（`controls` 实际 ≤48 但整个结构节点 ≤512，复杂界面需拆分多个 `uiId` 屏）。

## 10. 测试与复跑

纯 Java 自测（无需 Minecraft/GPU）：

```powershell
# 在 aidstudio-forge 工作目录（JDK 17）
$out = "$env:TEMP\aidstudio-ui-pure"; New-Item -ItemType Directory -Force $out | Out-Null
$files = @('UiJson','UiModel','UiParser','UiBindings','UiDataSnapshot','UiAnimation','UiLayout','UiController' |
  ForEach-Object { "src/main/java/com/hzy/aidstudio/client/ui/$_.java" }) + 'src/test/java/com/hzy/aidstudio/client/ui/UiRuntimeTest.java'
& javac -encoding UTF-8 -Xlint:all -d $out @files
& java -cp $out com.hzy.aidstudio.client.ui.UiRuntimeTest
# SUMMARY pass=293 fail=0
# 仅 GlStateGuard（纯 Java，不依赖 Minecraft）
$g = Join-Path $env:TEMP 'aidstudio-glguard-test'; New-Item -ItemType Directory -Force $g | Out-Null
& javac -encoding UTF-8 -Xlint:all -d $g src/main/java/com/hzy/aidstudio/client/ui/GlStateGuard.java src/test/java/com/hzy/aidstudio/client/ui/GlStateGuardTest.java
& java -cp $g com.hzy.aidstudio.client.ui.GlStateGuardTest   # SUMMARY pass=41 fail=0
```

Gradle 路径：`compileJava`、`compileTestJava` 通过后可用
`java -cp "build/classes/java/main;build/classes/java/test" com.hzy.aidstudio.client.ui.UiRuntimeTest`（293/293）；`java -cp "build/classes/java/main;build/classes/java/test" com.hzy.aidstudio.client.ui.GlStateGuardTest`（41/41，GL 状态恢复封装：`glBlendFunc` 四因子、异常 finally 恢复、恢复失败继续其余步骤与 suppressed 语义）。

覆盖点（293 断言）：

1. JSON 解析：嵌套/转义/负数/布尔、尾随垃圾拒绝、截断拒绝、节点洪泛拒绝（`UiRuntimeTest.testJson`）。
2. t5 `ProgramEngineTest` 计数面板样例：字段解析、`bind:"count"` 显示、按钮点击发 `inc|inc|`、`Refresh` 更新显示（`testCountSample`）。
3. 绑定：状态优先于局部、`local.*`、白名单 `player.hp/world.time`、未知路径 null、`eval(1)` 拒绝、`ui.program/revision`、模板替换与未知占位 `?`、数字解析拒绝 NaN/∞（`testBindings`）。
4. 导航与本地动作：页签切换、`ui:set:who=alice`、`ui:toggle:on` 两次、`ui:close`、静态 `value` 发送、未知页拒绝（`testNavigationAndLocalActions`）。
5. 输入：聚焦、`maxlen` 截断、控制字符忽略、Backspace 删除、Enter 提交事件、Tab 切换输入框、多字段缓冲保留、点击空白取消焦点、默认 `submit`、`ui:set:var` 取输入值（`testInput`）。
6. 列表：状态 CSV 拆分、可见行数、行点击、滚轮偏移后行索引、最大滚动 clamp、静态 `items`（`testListScroll`）。
7. 图表/进度：静态 `series`、绑定 CSV 跳过坏项、min/max 与 clamp 0–1（`testChartProgress`）。
8. 动画：pulse 周期采样、fade/slide/typewriter 中段与终值、一次性保持、blink、breathe、delay、wildcard、marquee 回绕与推进（`testAnimations`）。
9. 解析健壮性：非法 JSON、主题色 #RRGGBB/#AARRGGBB/非法回退、重复/非法 id 修正、未知类型保留占位、超长按钮 action 不发送并记录错误、字符串 items 拆分（`testParserRobustness`）。
10. 九宫格：9 块、面积覆盖、角尺寸/UV、小目标压缩不越界、零宽为空（`testNineSlice`）。
11. 缺资源/恢复：无屏幕 JSON/坏 JSON → 不可用且忽略输入、Refresh 携带有效 JSON 恢复、坏定义再次降级、有效定义再次恢复、重解析保留局部变量（`testFallbackAndRecovery`）。
12. 图片解析：`hd:material_0#0` 标记与键、非法/外链拒绝、普通资源路径保留（`testHdImageParsing`）。
13. 可见性与动画门控：`visible:"local.open"` 隐藏不可点/不渲染清单、`ui:toggle:open` 展开再折叠、`when:"local.play"` 开关 pulse（`testVisibilityAndAnimationGate`）。
14. 示例程序：读取 `docs/examples/program_desk_ui.json`、校验 schema/id/跳转目标/屏幕 ≤4096、加载屏幕、绑定、按钮、折叠、动画开关、切页、输入本地变量、列表选中、typewriter 中段、关闭（`testExampleProgram`）。
15. 示例程序另经真实 t5 `ProgramCodec.parse`（注册 `BuiltinActions`）校验：`CODEC_OK id=desk_ui revision=1 handlers=2 screens=[main] mainChars=2936 vars=[count]`。
16. t9 终端预设兼容（`testTerminalPreset`）：读取 `tools/presets/computer_terminal.json`（先经真实 `ProgramCodec.parse` 校验），其 `screens.main` 使用 `width:320,height:180` 与 `controls/animations`：UiParser 接受长名别名并加载 10 个控件、`scanline`（target `screen`）与 `led_pulse`（target `led`）两个动画；绑定 status/powered/ticks/ping/boots 显示初值；点击 PING 发 `ping_btn|ping|`；输入框提交发 `status_input|set_status|状态输入!`；Refresh 新状态后标签更新；LED pulse 在 tick 0/10/20 采样 0.55/1.0/0.55；`w/h` 优先于 `width/height` 且两者单独可用。
16. t9 终端预设兼容（	estTerminalPreset）：读取 `tools/presets/computer_terminal.json`（先经真实 `ProgramCodec.parse` 校验），其 `screens.main` 使用 `width:320,height:180` 与 `controls/animations`：UiParser 接受长名别名并加载 10 个控件、`scanline`（target `screen`）与 `led_pulse`（target `led`）两个动画；绑定 status/powered/ticks/ping/boots 显示初值；点击 PING 发 `ping_btn|ping|`；输入框提交发 `status_input|set_status|状态输入!`；Refresh 新状态后标签更新；LED pulse 在 tick 0/10/20 采样 0.55/1.0/0.55；`w/h` 优先于 `width/height` 且两者单独可用。

## 11. 示例与手动验证步骤

示例文件：[`docs/examples/program_desk_ui.json`](examples/program_desk_ui.json)（单屏 `main`，两页）。

服务端使用（管理员，OP 2）：

1. 把示例复制到服务端存档目录 `world/aidstudio/programs/program_desk_ui.json`（`programfile <name>` 会自动补 `.json`，只接受字母/数字/下划线/点/连字符，≤64 字符）。
2. 执行 `/aidstudio programfile program_desk_ui` 定义程序 `desk_ui`（r1）。
3. 按现有流程放置一个可交互的 aidstudio 方块（例如先 `/aidstudio define` 一个材质/对象并 `/aidstudio place <id> x y z`），然后
   `/aidstudio bind desk_ui <x> <y> <z>` 绑定程序到该施工方块。
4. 玩家右键该方块（`use` 事件）→ 程序执行 `open_ui("main")` → 客户端收到 `Open` → 弹出「AI 控制台」。

界面应显示：

- 第 1 页「状态」：`程序 desk_ui · r1`、生命/饥饿进度条（绑定 `player.hp`/`player.hunger`）、坐标与维度模板、世界时间/雨/雷、计数 `count`（绑定状态）、`+1` / `清零`（发 `inc`/`reset` 给 VM，服务端自动 `Refresh` 刷新计数）、`开合详情`（`ui:toggle:fold` 控制详情面板 `visible:"local.fold"`）、`动效`（`ui:toggle:play` 开关计数标签的 pulse）、`关闭`（`ui:close`）。
- 第 2 页「控件」：输入框（Enter 提交 `ui:set:note`，上方/右侧标签 `输入：{local.note}` 更新；不触发服务端）、列表（静态 5 项，点选 `ui:set:picked` 让 `已选：…` 更新）、柱状图（静态 series [4,9,6,12,8,14,5]）、原版资源图（钻石块 24×24）、HD 九宫格图 `hd:material_0`（未收到高清流时显示 t8 占位层；通道不可用时显示「HD图不可用」占位框）、typewriter 提示文本、`关闭`。
- 按 ESC 在任何页面关闭。

手动可测点：

1. 服务端对 `inc` 的 `Refresh` 是否把标签改成新 `count`（若服务端未接好，可先用 `/aidstudio state x y z` 看变量）。
2. 飞行/受伤/吃食物时生命/饥饿条与数值是否实时变化（客户端只读数据，无需发包）。
3. 滚轮在列表上滚动、列表项点击事件是否只在有 `action` 时发包；隐藏的 `detail` 在折叠后不再消耗点击。
4. 断线重连后再次右键能否重新打开同一界面；程序重定义/方块移除后旧界面是否被 `Close` 关闭。
5. v0.2 真实 GPU 探针已确认 `hd:` 图片区域显示真实高清纹理（[ui-probe-open3.png](../verify/out/fullchain/manual/ui-probe-open3.png)）；若复跑时仍显示占位框，先确认 t8 通道初始化/GLSL 编译 WARN、服务端流是否到达（本次仅旧四档实机，任意新尺寸尚未 GPU 验收）。
