# AidStudio 设计工具（离线）

面向 AI 设计助手与人工调试的零依赖 Node.js 工具集。只生成、校验、预览设计与高清源 PNG，以及把服务端命令交给显式指定的本地包装程序；**不联网、不读服务器存档、不写远端服**。需要 Node.js 18+（本仓库在 Node 24.12 上实测）。

使用说明、JSON 协议和历史边界见 [使用指南](../docs/USAGE.md)、[协议约定](../docs/PROTOCOL.md)、[性能与边界](../docs/PERFORMANCE_AND_LIMITS.md)。

> **v0.2 最新状态（先读）**：[最终状态汇总](../docs/FINAL_STATUS.md) · [真实 Forge 客户端验收记录](../docs/REAL_CLIENT_VALIDATION.md) · [v0.2 独立复核（Pass）](../docs/v0.2-review.md) · [高清源服务端/命令](../docs/HD_STREAM_SERVER.md) · [隔离全链路夹具](../docs/FULLCHAIN_TESTING.md) · [交互程序与边界增补](../docs/INTERACTION_AND_BOUNDARIES_ADDENDUM.md) · [声明式界面运行时](../docs/UI_RUNTIME.md)。旧三篇是 t1–t3 基线记录。
>
> v0.2 已实现端到端高清：**默认材质仍是 16×16；HD 是按需 opt-in，尺寸由 AI 选任意整数 17–1024 的方形边长（三通道可独立），旧 64/256/512/1024 powers 样例继续兼容**。服务端 `hdput/hdlist/hdremove` 存储与分块队列、独立 `aidstudio:texture` v1、客户端异步解码/上传、默认标准三形态+OBJECT 统一 shader，并在隔离真实 GPU 探针客户端小场景验收（见 [REAL_CLIENT_VALIDATION.md](../docs/REAL_CLIENT_VALIDATION.md)）；t6 GUI 也已在真实客户端验证打开/PING/输入/ESC，但输入仅单行 `maxlen` 1–160 码点（默认 32）、无 IME/粘贴/选区，探针只测了初始文本+ENTER。**PBR 仍是近似光照，不是完整 PBR；规模未压测。**

## 目录

| 路径 | 作用 |
| --- | --- |
| `aidstudio-design.mjs` | 设计命令行入口：`guide` / `presets` / `brick` / `material` / `object` / `validate` / `inspect` / `preview` / `command` |
| `aidstudio-hd.mjs` | **v0.2 高清源生成/校验 CLI（opt-in）**：`sizes` / `generate` / `verify`；任意整数边长 17–1024（方形暂限，`--size N` 可重复，`--albedo-size/--normal-size/--pbr-size` 各通道独立），旧 `--sizes 64,256,512,1024` 样例兼容；输出 PNG 与 `manifest.json`，不是流分块，也不连接服务器 |
| `lib/png.mjs` | 零依赖 PNG 编码（RGBA8、滤波 0、zlib 9 级）与受控解码（8-bit 非隔行灰度/RGB/灰度+Alpha/RGBA） |
| `lib/textures.mjs` | 同一套参数的 16×16 砖纹三图生成：低饱和 albedo、切线空间 normal、打包 PBR（R=AO/G=粗糙度/B=金属度/A=自发光）；四个预设 |
| `lib/hd-textures.mjs` | 高清程序化砖纹生成与校验：任意整数 17–1024 方形 × albedo/normal/pbr（三通道可独立，默认材质仍 16）；旧 powers 样例兼容；schema `aidstudio.hd-source-manifest/1`，`--decode` 用内置解码器完整校验 |
| `lib/design.mjs` | 材质/对象 JSON 构造器（强制三图等长）、`VoxelGrid`、RLE 编解码、校验、`interaction` 与命令格式化 |
| `lib/blueprint.mjs` | 分层字符蓝图 → 体素对象 JSON；每个蓝图贴图配方自动生成三图 |
| `lib/preview.mjs` | 离线贴图拼版、材质放大图、PBR 通道灰度展开、对象正交等轴近似预览 |
| `blueprints/` | 两个教学蓝图（单格托臂带简单 interaction、2×2×1 拱窗墙片） |
| `examples/` | 五份教学样例（一份复用计划 + 两份三图材质套系 + 两份三图对象设计） |
| [`presets/`](presets/README.md) | 高级交互程序与标准块简单交互样例：`computer_terminal.json`（`aidstudio.program/1`，红石/定时/open_ui/screens）、`standard_block_quick_interaction.json`（`material_5` 三图 + 简单 `interaction`）；`build-presets.mjs` 为零依赖生成器/离线校验 |
| `build-examples.mjs` | 确定性重建蓝图与示例；`--check` 只比对不写盘 |
| `build-doc-media.mjs` | 重建 `docs/assets/` 下的文档预览图 |
| `test/` | `node:test` 测试与两个本地假桥接程序；7 个测试文件共 **56 项**（原 45 + `hd-source.test.mjs` 10 项 + 低分辨率 weathering 1 项），含任意尺寸/旧 powers 兼容、seeded weathering、presets 协议红线/文档边界措辞 |

隔离 Forge 全链路夹具不在 `tools/` 内，而在上级 [`verify/`](../verify/fullchain.mjs)（独立 `node --test verify/test/fixture.test.mjs` 4 项；`verify/out/` 是运行产物）。

## 快速命令

在本目录执行：

```sh
node aidstudio-design.mjs guide
npm test
npm run check-examples
npm run check-presets --silent

# 同一套参数生成 albedo / normal / pbr 三张 16×16 PNG base64
node aidstudio-design.mjs brick --preset smoked-clay

# 三张 PNG 写入目录：albedo.png、normal.png、pbr.png
node aidstudio-design.mjs brick --preset smoked-clay --out-dir out/maps

# 标准材质套系（三图必选；可选 --message / --sound / --volume / --pitch）
node aidstudio-design.mjs material --slot 0 --label "烟熏陶土砖" --why "已核对原版砖类三态缺少目标低饱和色，先新增一套三图材质套系。" --preset smoked-clay --out my-material.json
node aidstudio-design.mjs object --blueprint blueprints/clay_corbel.bp.json --out my-corbel.json
node aidstudio-design.mjs inspect examples/04_object_clay_corbel.json
node aidstudio-design.mjs command my-material.json
node aidstudio-design.mjs preview examples/05_object_lake_arch_screen.json --out my-preview.png

# 程序/标准块样例：重建、只读校验与单独测试
node presets/build-presets.mjs
node presets/build-presets.mjs --check
node --test test/programs.test.mjs
```

### AI 高清尺度决策（默认 16，HD 为 opt-in）

- **默认材质仍是 16×16**：`aidstudio-design.mjs material/object`、`tools/examples/`、`presets/standard_block_quick_interaction.json` 都继续生成/使用 16×16 的 albedo/normal/pbr。普通方块表面、常规建筑细节一般已够用；不要默认给全部材质开高清。
- **HD 只在确实需要时 opt-in**：需要更细的砖纹/法线细节（近看大面积、特写）或高清屏幕图片（`image:"hd:<key>"`）时才用 `aidstudio-hd.mjs` 生成对应的那套高清源；能用 16 或较小尺寸解决就不要升档。
- **尺寸由 AI 按实际需要选**：任意整数边长 **17–1024**（方形暂限；三通道可独立选，如 albedo 100 / normal 384 / pbr 100）。不再只有 64/256/512/1024；旧 powers 仍可作为兼容样例，但不是唯一选择，也不要惯性选 1024。
- **成本随边长平方增长**：单通道解码/显存约 `size²×4` 字节，三通道合计约 `3×size²×4`（例：100²≈0.038 MiB/通道，384²≈0.56 MiB/通道，1024²≈4 MiB/通道）；网络分块、GPU 上传、生成时间也随面积增长。先选最小够用尺寸，避免无谓显存/带宽。
- HD 源是独立于设计 JSON 的附加资源（`hdput` → `aidstudio:texture`）；不改变 16×16 基础贴图协议，也不要求服务端/客户端把默认材质升级为高清。
- **可选 seeded weathering（做旧，默认关闭）**：想要随机纹理/做旧时再加 `--weathering 0..1` 并配合 `--seed N`（例如 `--weathering 0.6 --seed 42`）。它只轻微增加 albedo 的砖面明度/色相变化、低频斑驳与灰缝磨耗，同时联动 normal 微扰和 PBR 粗糙度/AO 分布；同种子可复现、不同种子分布不同。默认 `0` 不改变默认/低分辨率输出；做旧是可选风格，默认 16 不必强制开 HD——低分辨率 `aidstudio-design.mjs brick/material --weathering 0.6 --seed 42` 也可用，HD 生成器同样支持。

### 高清源生成（v0.2）

```sh
# 查看默认材质尺寸、允许范围（17..1024）与旧 powers 样例
node aidstudio-hd.mjs sizes

# AI 按需：任意同尺寸，可重复 --size 生成多套（100×100 与 384×384）
node aidstudio-hd.mjs generate --out out/hd-100-384 --presets smoked-clay --size 100 --size 384

# 各通道独立尺寸（未写出的通道用基准 --size；这里 albedo/pbr=100、normal=384）
node aidstudio-hd.mjs generate --out out/hd-mixed --presets smoked-clay --size 100 --normal-size 384

# 可选 seeded weathering 做旧（默认关闭；同 --seed 可复现；不需要做旧不要加）
node aidstudio-hd.mjs generate --out out/hd-weather --presets smoked-clay --size 100 --size 384 --seed 42 --weathering 0.6

# 兼容旧 powers 样例：两预设 × 64/256/512/1024 × 三图 = 24 张 PNG + 自动混合样例
node aidstudio-hd.mjs generate --out ../verify/out/hd-sources --presets smoked-clay,lake-slate --sizes 64,256,512,1024 --name hd

# 校验文件存在、字节数、sha256、尺寸；--decode 完整解码
node aidstudio-hd.mjs verify ../verify/out/hd-sources/manifest.json --decode
```

- CLI 尺寸语义：`--size N` 可重复，每个 N 生成一套 albedo/normal/pbr 同尺寸；与 `--albedo-size/--normal-size/--pbr-size` 合用时表示一组三通道独立尺寸（未写通道用基准 `--size`，此时仅输出该混合组，不再额外生成同尺寸套）；`--sizes a,b,c` 是旧的逗号批量同尺寸写法。省略所有尺寸参数时仍默认旧 powers 四套样例以保兼容。所有口径均只接受 17–1024 的整数，16/1025/小数直接报错；非正方形暂不支持。`--weathering 0..1`（默认 0）与 `--seed` 控制可复现做旧强度/分布，manifest 记录 `weathering` 值；只轻微改变三图对应分布，不改变 17–1024/默认 16 规则。
- 生成文件名 `hd_<preset>_<albedo|normal|pbr>_<size>.png`；`--presets` 支持 `smoked-clay`、`lake-slate`、`sand-lime`、`ash-moss`；`--name` 1–24 位字母数字下划线连字符；`--seed` 可覆盖预设种子。任意尺寸 100/384 与逐通道 100/384/100 的生成+`verify --decode` 已由 `hd-source.test.mjs` 覆盖。
- 生成的是 **`hdput` 的输入 PNG 文件**，不是已封装好的 `aidstudio:texture` 分块流。使用时把三张服务端 PNG 放到世界目录 `<world>/aidstudio/hd/`，在服务端执行 `/aidstudio hdput <key> <albedoFile> <normalFile> <pbrFile>`（权限 2）。key 须符合 `[A-Za-z0-9_.:/#-]{1,96}` 且不以 `.` 或 `/` 开头、不含 `..`；常用 key 为标准 `material_N`、OBJECT `designId#i`（0-based）。服务端按新规则校验三张 PNG（任意整数 17–1024 的方形边长、各通道可独立尺寸、单张 ≤8 MiB、CRC/IEND/解码；旧 `64/256/512/1024` 自然包含在内），托管到 `aidstudio/hd/sources/<sha256(key)>/r<rev>/`，全局估算显存上限 64 MiB；详见 [HD_STREAM_SERVER.md](../docs/HD_STREAM_SERVER.md)。`/aidstudio hdlist` 查看，`/aidstudio hdremove <key>` 删除。

## 隔离全链路与真实客户端证据

在 `aidstudio-forge` 目录（不是 `tools/`）：

```powershell
node verify/fullchain.mjs prepare
node verify/fullchain.mjs check
node verify/fullchain.mjs serve --timeout-ms 240000
node verify/fullchain.mjs assert --instance verify/out/fullchain
```

- 夹具离线测试：`node --test verify/test/fixture.test.mjs` → **4/4**；工具测试 `cd tools; npm test` → **56/56**（含 HD 10 项）。
- t17 隔离服务端实跑：RCON **27/27**、服务端日志 **5/5**、持久化探针/保持模式通过；步骤与限制见 [FULLCHAIN_TESTING.md](../docs/FULLCHAIN_TESTING.md)。
- 真实 GPU 探针小场景验收（t20 汇总，非夹具自动驱动）：`docs/REAL_CLIENT_VALIDATION.md` 记录真实截图/日志/VM 状态、两次实机崩溃根因与修复；证据在 `verify/out/fullchain/manual/`（`hd-forms-south.png`、`ui-probe-open3.png`、`ui-after-ping.png`、`ui-after-input.png`、`real-client-latest.log`、`real-client-state.txt` 等）。
- 当前成品 jar 与最终重打说明以 [FINAL_STATUS.md](../docs/FINAL_STATUS.md) 为准；工具不负责构建/打包模组 jar。

`command --bridge EXE --bridge-arg ARG` 会把一行命令写到该程序的 stdin 后等待退出码。它不解析或保存任何 token；假桥接测试只验证 stdin 传递与退出码，不连接任何游戏进程。

## 蓝图输入与协议输出不同

- **蓝图**（`blueprints/*.bp.json`）里的 `textures` 是**砖纹配方**数组，每项生成 albedo/normal/pbr 三张图；`layers[y][z][x]` 使用 `1…8` 指向第几套材质。
- **协议输出**（`examples/0[2-5]*.json`）的 `textures`、`normals`、`pbrs` 是三个必填且等长的 PNG base64 平行数组；缺任何一组都会被服务和工具拒绝。这是客户端 16×16/基础路径的设计数据，不是服务端高清源；高清源通过独立 `hdput` 管理，不塞进 `DesignS2C`。
- 蓝图可带顶层 `interaction`，会原样进入对象设计 JSON；简单协议只支持 `message`、`sound`、`volume`、`pitch`。高级逻辑用独立 `aidstudio.program/1`（见 [增补](../docs/INTERACTION_AND_BOUNDARIES_ADDENDUM.md) 与 [`presets/`](presets/README.md)）。

## 两层接口

- **函数 API**：`lib/design.mjs` 导出 `materialDesign({slot,label,why,albedo,normal,pbr,interaction?})`、`objectDesign({...,maps:[{albedo,normal,pbr}],...})`、`VoxelGrid`、`encodeRuns`、`decodeRuns`、`validateDesign`、`formatDefineCommand` 等，适合脚本批量生成与校验。
- **命令行**：适合单个设计、AI 代理调用和人工复核。`material`/`object` 不给 `--out` 时 stdout 直接是紧凑设计 JSON；`--out` 时写无 BOM、UTF-8、带尾换行的文件，stdout 为摘要。

## 维护约定

- 改了示例生成逻辑后运行 `npm run build-examples`；只改格式或注释时也要保持 `npm run check-examples` 通过。改了程序/标准块样例后运行 `npm run build-presets` 并保持 `npm run check-presets`、`npm test` 通过。`presets/computer_terminal.json` 的 `screens.main` 已兼容 t6 `UiParser`/`UiController`（`width/height` 与 `w/h`，见 `docs/UI_RUNTIME.md` §10.16）；真实 GPU 客户端已打开屏幕、点 PING、提交文本与 ESC，但输入字符/IME 限制见 [REAL_CLIENT_VALIDATION.md](../docs/REAL_CLIENT_VALIDATION.md)。生成器里的 `validateTerminalProgram` 只是离线结构镜像，最终以服务端 `ProgramCodec` 为准。
- 高清源生成/ weathering 改动后运行 `npm test`（含 `hd-source.test.mjs` 10 项、低分辨率 weathering 1 项）并用 `aidstudio-hd.mjs verify --decode` 复核生成物；隔离夹具在 `verify/` 另行测试。
- 预览图由 `node build-doc-media.mjs` 重建，属于离线示意，不能当作实机截图或游戏内视觉验收证据；真实 GPU 截图在 `verify/out/fullchain/manual/`。
- 工具里的校验镜像服务端 `DesignCodec`/`DesignDef` 的约束；若服务端契约变化，先更新工具与测试，再更新文档。`lib/design.mjs` 只校验设计文档里的简单 `interaction` 四字段；高级 `aidstudio.program/1` 是独立程序定义，见增补与 `presets/`。
