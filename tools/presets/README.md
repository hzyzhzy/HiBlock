# `tools/presets/` — 交互程序与标准块简单交互样例

零依赖 Node 18+ 生成器与两份教学样例。仅生成/校验离线 JSON，不连接服务端或网络。

> **边界先读**：服务端 `aidstudio.program/1` 引擎已实现并可保存/执行；**声明式 GUI 运行时 t6 已实现**（`StudioProgramScreen`/`UiParser`/`UiController`/绑定/动画，纯 JVM 293 项断言通过，见 [UI_RUNTIME.md](../../docs/UI_RUNTIME.md)），本样例的 `screens.main` 已通过真实 `ProgramCodec` + `UiParser`/`UiController` 兼容校验。v0.2 服务端高清源/流与客户端 HD 通道已实现并在隔离真实 GPU 小场景验收（见 [REAL_CLIENT_VALIDATION.md](../../docs/REAL_CLIENT_VALIDATION.md) 与 [HD_STREAM_SERVER.md](../../docs/HD_STREAM_SERVER.md)）；但本 presets 样例自身不包含高清源文件/发送脚本，样例里的 `hd:` 图片仍需另行 `hdput` 对应 key，否则客户端只会显示占位框；界面交互的真实客户端范围以 [REAL_CLIENT_VALIDATION.md](../../docs/REAL_CLIENT_VALIDATION.md) 为准。

## 文件

| 文件 | 用途 |
| --- | --- |
| `build-presets.mjs` | 生成器 + 离线结构镜像校验：`node presets/build-presets.mjs` 重写下列两文件；`--check` 只比对不写盘；导出 `buildTerminalProgram()`、`buildStandardBlockSample()`、`validateTerminalProgram()`、`buildPresetArtifacts()` |
| `computer_terminal.json` | `aidstudio.program/1` 电脑终端程序：`redstone` 状态（power 0–15，≥8 置 online/relay online，否则 offline）+ 10t 延迟 `refresh_ui`；`timer` 心跳每 20t 递增 `ticks` 并续排；`use` 启动心跳、`open_ui main`、`refresh_ui`；`ui` 处理 `ping`（递增）与 `set_status`（把控件 `value` 存入 `status`）；9 个变量、4 个 handler、61 条指令；`screens.main` 含标题、10 个控件（label/button/input/panel + bind）与 2 个动画（`scanline`、`pulse`）。已通过真实 `ProgramCodec` 与 t6 `UiParser`/`UiController` 纯 JVM 兼容测试；真实 GPU 客户端未验收 |
| `standard_block_quick_interaction.json` | 标准方块简单交互样例：`kind:"material"`、`id:"material_5"`、强制 albedo/normal/pbr 三张 16×16 PNG（由 `smoked-clay` 预设 seed 31 生成）、顶层简单 `interaction`（`message` + `sound:"minecraft:block.bell.use"` + `volume:0.8` + `pitch:1.2`）。整砖/半砖/楼梯共用这一套材质，不创建 OBJECT |

## 生成与测试

在 `aidstudio-forge/tools` 目录：

```powershell
node presets\build-presets.mjs           # 重建两个 JSON（无 BOM、UTF-8、尾换行）
node presets\build-presets.mjs --check   # 只读检查；期望：一致：2 个程序/预设样例文件
node --test test\programs.test.mjs       # presets 专项测试（10 项）
npm test                                 # 原 5 个测试文件 35 项 + presets 新增项
npm run check-examples                   # 原有示例不受影响
```

`test/programs.test.mjs` 校验：两个文件与生成器输出一致、`--check` 退出码；终端程序 schema/变量/事件/handler/指令数/跳转/动作元数与 screens 绑定；未知操作码/未注册动作/未声明变量/元数不符/跳界/非法延迟/超长指令被镜像拒绝；screens 中 `script`/`command`/`null`/嵌套过深被拒绝；标准块 `material_5` 通过 `lib/design.mjs` 的三图校验并保持简单 `interaction` 四字段、拒绝缺 `normals`/`pbrs`/NaN；生成确定性；README/addendum 链接与边界措辞存在。

## AI 高清尺度决策（默认 16，HD 只是 opt-in）

1. **默认保持 16×16**：`standard_block_quick_interaction.json` 的 `material_5` 以及所有 `tools/examples/*.json` 仍是 16×16 albedo/normal/pbr 三图。普通整砖/半砖/楼梯、常见装饰与教学样例通常用 16 就够；默认设计不生成高清源，不要为了“看起来更高级”批量上高清。
2. **只在确有收益时启用 HD**：当该材质确实需要更细的砖纹/法线细节（近距离大面积特写、重点近景），或声明式屏幕 `image:"hd:<key>"` 需要清晰图片时才 opt-in。若 16×16 或较小 HD 尺寸已经满足，就停在最小够用值。
3. **尺寸由 AI 按实际需要选任意整数 17–1024（方形暂限）**：不再只能选 `64/256/512/1024`。albedo/normal/pbr 三个通道可各自独立选择，例如 `--size 100 --normal-size 384`。旧 powers `64/256/512/1024` 作为兼容样例仍可用，但不是白名单，也不必每次整套生成或默认拉满 1024。
4. **成本随边长平方增长**：单通道原始 RGBA 约 `size²×4` 字节（100²≈0.038 MiB、384²≈0.56 MiB、1024²≈4 MiB），三通道合计约 3 倍；分块传输、GPU 上传、解码和生成时间也随之增加。只用实际需要的尺寸可避免无谓的显存/带宽与上传预算占用。
5. **与设计 JSON 分开**：16×16 三图是设计定义的必选基础；高清源是服务端 `hdput` + `aidstudio:texture` 的独立 opt-in 资源，不会把默认材质自动变成高清，也不要求为了屏幕/细节把所有材质一起升级。工具用法见 [tools/README.md](../README.md) 与 [HD_STREAM_SERVER.md](../../docs/HD_STREAM_SERVER.md)。
6. **可选 seeded weathering（做旧，默认关闭）**：需要随机纹理/做旧时可在 16×16 低分辨率工具或 opt-in HD 工具上加 `--weathering 0..1 --seed N`（例如 `--weathering 0.6 --seed 42`）。它只轻微增加 albedo 的砖面明度/色相变化、斑驳与灰缝磨耗，并联动 normal 微扰、PBR 粗糙度/AO 分布；同种子可复现。默认 0 不改变默认/low-res输出，也不要求先开 HD——普通 16×16 材质同样可选用。

示例（按需生成，不是默认步骤）：

```sh
# 仅某套材质需要精确尺寸：100×100
node aidstudio-hd.mjs generate --out out/hd-100 --presets smoked-clay --size 100

# 同材质两套尺寸，或各通道独立（albedo/pbr 100、normal 384）
node aidstudio-hd.mjs generate --out out/hd-100-384 --presets smoked-clay --size 100 --size 384
node aidstudio-hd.mjs generate --out out/hd-normal-hi --presets smoked-clay --size 100 --normal-size 384

# 可选做旧（默认关闭；16×16 低分辨率工具也支持 --weathering/--seed）
node aidstudio-design.mjs material --slot 0 --label "做旧烟熏陶土砖" --why "已核对原版砖类三态缺少做旧目标色，先新增三图材质套系。" --preset smoked-clay --weathering 0.6 --seed 42 --out out/weathered.json
node aidstudio-hd.mjs generate --out out/hd-weathered --presets smoked-clay --size 100 --seed 42 --weathering 0.6
```

## 服务端试用

需要权限等级 2，且施工只在主世界空气格（详细命令见 [增补 §4.8 / §7](../../docs/INTERACTION_AND_BOUNDARIES_ADDENDUM.md)）。

**标准块简单交互**

1. 把 `standard_block_quick_interaction.json` 放进服务端 `<world>/aidstudio/designs/`（文件名可保持 `standard_block_quick_interaction.json`）。
2. `/aidstudio definefile standard_block_quick_interaction`
3. `/aidstudio place material_5 <x> <y> <z> [full|slab|stairs]`
4. 装有本模组的客户端右键该方块：服务端发送 `interaction.message` 并播放已注册的 `minecraft:block.bell.use`（实际客户端呈现未由工具测试覆盖）。

**电脑终端程序（当前仅服务端逻辑可验证）**

1. 把 `computer_terminal.json` 放进 `<world>/aidstudio/programs/`（文件名保持 `computer_terminal.json`）。
2. `/aidstudio programfile computer_terminal`
3. 先 `/aidstudio place material_5 <x> <y> <z> full`，再 `/aidstudio bind computer_terminal <x> <y> <z>`。
4. `/aidstudio state <x> <y> <z>` 查看 `power/powered/status/ticks/ping/last_ui_action/boots` 与待发定时器；在相邻格放置/移除红石块触发 `redstone`（`power` 更新、10t 后 `ui_refresh` 定时器到点）；`/aidstudio unbind` 清除绑定与定时器。
5. 右键（`use`）需要真实玩家客户端触发：服务端会累加 `boots`、设 `status="terminal online"`、启动 20t 心跳并记录 UI 会话/发送 `OpenUi`。t6 的 `StudioUiRuntime` 已注册 `ProgramUiBus.Hooks` 并在客户端打开 `StudioProgramScreen`；纯 JVM 校验覆盖 `screens.main` 解析、绑定、`PING` 发 `ping_btn|ping|`、`set_status` 输入提交（`docs/UI_RUNTIME.md` §10.16）。**但真实 Forge/GPU 客户端上的屏幕显示、鼠标/键盘输入以及 UI→服务端→Refresh 的实际往返尚未实机验收**，不能据此宣称已目测通过。

## 注意

- 屏幕约定（`title/width/height/controls/animations` 及 `w/h` 别名、控件字段 `id/type/text/bind/action/x/y/w/h/animation`、action 值 `ping`/`set_status`）已对齐 t6 `UiParser`/`UiController` 的兼容校验（`UiParser` 同时支持长名 `width/height`）；完整字段/控件/绑定/动画语义与限制以 [UI_RUNTIME.md](../../docs/UI_RUNTIME.md) 为准，服务端只校验结构与大小白名单并原样保存/同步。真实 GPU 客户端行为仍待实机验收。
- `validateTerminalProgram()` 是生成器里的离线镜像，不能替代服务端 `ProgramCodec.parse`；若服务端规则变化，以服务端源码与真实命令结果为准并同步更新生成器/测试/文档。
- 程序动作与限制总表（31 操作码、8 事件、10 内建动作、每事件 512 步、栈 32、定时器 8/实例、层级 4 等）见 [增补 §4](../../docs/INTERACTION_AND_BOUNDARIES_ADDENDUM.md)。
