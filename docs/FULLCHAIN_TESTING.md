# 隔离 Forge 实例、高清源与界面全链路验证

本文档记录 `t17` 交付的验证夹具：**只读复制项目、隔离本地 Forge dev 实例、生成高清三图源、预置声明式程序/屏幕、RCON 命令序列与断言、真实客户端人工/截图验收清单**。夹具不会修改真实用户 `.minecraft`，不会连接任何联机/公网生产服；默认只使用本机回环地址 `127.0.0.1`。

> **v0.2 后续实机更新（先读）**：本页主体是 `t17` 夹具与**交付时点**的服务端/离线验证记录；其中“真实 GPU 客户端尚未执行”的描述属于 t17 时点。之后已在隔离开发客户端完成真实 GPU 探针验收（端到端 HD 上传/默认三形态与 OBJECT 统一 shader/UI 打开-PING-输入-ESC/VM 状态/两次实机崩溃根因修复），结果与截图/日志链接见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)，最终状态以 [FINAL_STATUS.md](FINAL_STATUS.md) 为准。本页第 6 节保留为人工复跑步骤/清单，不再代表当前未完成状态；夹具本身仍不自动驱动客户端。
>
> **t21 新分辨率规则（后续）**：默认材质仍 16×16；HD 按需 opt-in，允许 17–1024 任意整数方形（含非 2 次幂，三通道独立；16 及以下走默认路径），协议仍 `"1"`（0.2 未发布、wire 字段不变；chunk 线性切块不再要求行对齐）。本页 t17 夹具使用的 64/256/512/1024 四档保留为兼容样例；真实 GPU 实机证据仅覆盖这四档，非旧档任意尺寸/子行上传只经纯 Java+编译验证。最终重打后建议用 48/100/384/777 做 hdput→显示冒烟（见 [texture-channel.md](texture-channel.md) §7 与 [FINAL_STATUS.md](FINAL_STATUS.md)）。
>
> 口径（t17 交付时）：纯 CPU 测试、隔离专用服务端 RCON 与真实 GPU 客户端人工验收是三层证据。夹具离线测试与隔离服务端实跑已完成；真实客户端的画面、鼠标键盘与截图验收由后续探针实机完成（见上方链接）。

## 1. 本次实际完成与未完成

### 1.1 已实际执行并留档

| 项目 | 结果 | 证据位置 |
| --- | --- | --- |
| 高清源 CLI 生成两预设 × 四尺寸 × 三图 = 24 张 PNG + manifest（t17 旧 powers 样例；该夹具仍沿用） | 通过；t17 产物 6,345,365 字节，单张远低于协议 8 MiB 上限；`verify --decode` 36 项校验通过。**t22 新规则**：任意整数 17–1024 方形可选、默认材质仍 16，可选 seeded weathering；当前 HD 测试 10 项覆盖任意 100/384、逐通道独立、做旧与文档决策同步 | `tools/aidstudio-hd.mjs`；`tools/test/hd-source.test.mjs`；夹具暂存清单 `verify/out/fullchain/assets/world-aidstudio/hd/manifest.json` |
| 离线工具全套回归 | `npm test` **56/56** 通过（原 45 + HD 10 项 + 低分辨率 weathering 1 项，t22 更新） | `aidstudio-forge/tools` |
| 夹具离线测试 | 4/4 通过（RCON 线格式与回环护栏、安全目录、prepare/check、transcript/log 断言） | `verify/test/fixture.test.mjs` |
| 夹具生成 | 两预设 24 张 HD 源、`hd_showcase` 程序/屏幕、44 条 RCON 命令（17 清理 + 27 断言主步骤）、回环 `server.properties`；`validateFixtureOffline` 无问题 | `verify/out/fullchain/`（生成物） |
| 隔离 Forge dev 服务端启动探针 | 成功：使用 `C:/mcdev/jdk-17.0.2`、全局 Gradle 缓存 `--offline`，隔离工作目录 `verify/out/fullchain/server-run/`，监听 `127.0.0.1:25617` / RCON `127.0.0.1:25616`，`aidstudio list` 返回空表，`stop` 后优雅退出（exit 0） | `verify/out/fullchain/logs/server-gradle.log`、`server-run/logs/latest.log` |
| 隔离服务端全链路 RCON | **27/27 主步骤通过，0 失败**：内联 `define`/`program` 探针、`definefile` 两份设计、5 次 `hdput`（1024/1024/1024、1024/512/256 混合、512/512/512、256、64）、`place` 三标准变体+2×2×1 对象、`programfile hd_showcase`、`programs`、`bind`（标准实例+对象锚点）、`placements`、`hdlist` 逐行尺寸/总显存 21.05/64.00 MiB、`state` 初始值、对象占位格映射、`setblock redstone_block` 后轮询 `power=15 / powered=online / status=relay online / timers (0/8)`、`save-all flush` | `verify/out/fullchain/logs/rcon-transcript.json`、`logs/report.json` |
| 隔离服务端日志断言 | 5/5 通过：`Done (...s)! For help` 存在；未命中程序中止/分发失败、高清源保存失败、损坏定义跳过等错误模式 | `logs/report.json` 的 `logs[server-log]` |
| 保留世界重启持久化探针 | 通过：再次启动隔离服务端后 `aidstudio list` 仍有 2 个定义（material_0 已放置 3 处、lake_arch_screen 已放置 1 处），`hdlist` 仍为 5 个高清源、21.05/64.00 MiB，`aidstudio state` 仍为 `hd_showcase r1` 且 `power=15 / powered=online / status=relay online / timers (0/8)` | `verify/out/fullchain/logs/persistence-probe-report.json` |
| `serve --hold` 人工服务端模式 | 通过：干净世界执行 RCON 后保持运行并输出 `hold:true/connectTo:127.0.0.1:25617/27/27`，通过创建 `logs/STOP_SERVER` 触发优雅退出 exit 0 | `verify/out/fullchain/logs/hold-mode-stdout.txt`、`hold-mode-report.json` |
| 真实 GPU 客户端（t17 时点） | t17 夹具自动化**未启动客户端/未截图/未做键鼠往返**（`client-log` 因未提供日志为 `skipped`）。**后续更新**：2026-12-22 已在隔离开发客户端完成真实 GPU 探针验收：高清源端到端上传、标准三形态+OBJECT 统一 shader、UI 打开/PING/输入/ESC、VM 状态与两次崩溃修复；见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md) 与 `verify/out/fullchain/manual/` 截图/日志/状态 | 见第 6 节人工清单（可复跑）；实机结果仅覆盖 854×480 探针小场景，不是大规模性能或完整 PBR 验收 |

> 生成物路径（本机实际）：`aidstudio-forge/verify/out/fullchain/`。这些是验证运行产物，不是必须提交的源码；文档中的结果为 2026-12-22 本机一次实跑留档。重跑会覆盖其中日志/报告/隔离世界。

### 1.2 环境与边界

- 本机默认 `java` 是 JDK 25，`JAVA_HOME` 可能指向旧 JDK；夹具**优先使用 `C:/mcdev/jdk-17.0.2/bin/java.exe`**，也可用 `AIDSTUDIO_JAVA_EXE` 显式指定 JDK17。
- Gradle 缓存使用 `AIDSTUDIO_GRADLE_USER_HOME` > 当前 `GRADLE_USER_HOME` > `~/.gradle`；`gradlew --offline` 依赖该缓存中已有 ForgeGradle/Minecraft 依赖。本机使用 `C:\Users\hzy\.gradle` 成功。
- Windows 上含中文/空格的工程路径会让 JDK 的 `-classpath` 找不到 wrapper 主类，且 Gradle 对 `-I` 中文路径也有兼容问题。夹具因此把 wrapper 两文件复制到 ASCII 临时目录，并把项目所需源码/构建文件复制到 `%TEMP%/aidstudio-verify-project-<hash>/`，在那里运行 Gradle；`run/` 通过 NTFS junction 指向隔离的 `server-run/` 或 `client-run/`。**不会使用或改写项目原来的 `aidstudio-forge/run/`**。
- 服务端只绑定 `server-ip=127.0.0.1`，固定回环高位端口（默认服务端 25617、RCON 25616）；RCON 客户端 `assertLoopback` 拒绝任何非回环主机；夹具拒绝使用生产默认端口 25565/25575；不会自动连接公网生产服。
- 该验证不是压测：不测大规模帧率/TPS/显存驱动耗时；真实显卡上的 GL 行为以人工客户端结果为准。

## 2. 高清源生成 CLI（`tools/aidstudio-hd.mjs`）

高清源是 **`hdput` 的输入 PNG 文件**（不是已经封装好的 `aidstudio:texture` 分块流）。库实现在 `tools/lib/hd-textures.mjs`，零第三方依赖。

> **t22 尺度决策（先读）**：默认材质仍是 **16×16**（`material/object` 构造器、教学样例与 `standard_block_quick_interaction` 都保持 16），常规表面通常够用。高清源是 AI 按需 **opt-in**：只有确实需要更细的纹理/法线细节或高清屏幕图片时才生成，边长由 AI 按实际需要选 **任意整数 17–1024**（方形暂限；albedo/normal/pbr 可独立选），不要默认选 1024 或整套旧档位——显存约 `Σ(size²×4)`、带宽/解码/上传随边长平方增长。旧 `64/256/512/1024` powers 仍兼容，但不再唯一；以下 t17 夹具继续使用旧 powers 样例作回归，不代表新限制。

```powershell
cd aidstudio-forge

# 查看默认材质尺寸（16）、允许范围（17..1024）与旧 powers 样例
node tools/aidstudio-hd.mjs sizes

# AI 按需选任意同尺寸（可重复 --size）：100×100 与 384×384 两套
node tools/aidstudio-hd.mjs generate --out out/hd-100-384 --presets smoked-clay --size 100 --size 384

# 各通道独立尺寸：albedo/pbr 用基准 100，normal 用 384
node tools/aidstudio-hd.mjs generate --out out/hd-mixed --presets smoked-clay --size 100 --normal-size 384

# 旧 powers 样例兼容（本页 t17 夹具仍用这套做回归）
node tools/aidstudio-hd.mjs generate --out verify/out/hd-sources --presets smoked-clay,lake-slate --sizes 64,256,512,1024 --name hd

# 校验文件存在、字节数、sha256、尺寸；--decode 用内置 PNG 解码器完整解码
node tools/aidstudio-hd.mjs verify verify/out/hd-sources/manifest.json --decode
```

选项与语义：`--presets` 逗号分隔预设（`smoked-clay`、`lake-slate`、`sand-lime`、`ash-moss`）；`--name` 1–24 位字母数字下划线连字符；`--seed` 可覆盖预设种子。尺寸参数：

- `--size N`：任意整数 `17..1024`（方形暂限），可重复；每个 N 生成一套 albedo/normal/pbr 同尺寸源。
- `--albedo-size A --normal-size B --pbr-size P`：与单个基准 `--size N` 合用时只生成一组各通道独立尺寸（未写出的通道用 N），混合变体名为 `<preset>_a<A>_n<B>_p<P>`；不支持非正方形。
- `--sizes 64,256,512,1024`：旧的逗号批量同尺寸写法，继续兼容；四套齐全时自动附带旧的 `a1024_n512_p256` 与 `a512_n256_p64` 样例。完全省略尺寸参数时默认仍为这四套旧 powers，以兼容旧脚本。
- `--weathering 0..1`（默认 `0` 关闭）+ `--seed N`：可选 seeded weathering。albedo 增加轻微砖面明度/色相变化、低频斑驳与灰缝磨耗；normal 用同一分布做高度微扰；PBR 对应调整粗糙度/AO（金属度/自发光默认不变）。同 seed/强度可复现，不同 seed 分布不同，默认 0 与未加选项输出逐字节一致。低分辨率 `aidstudio-design.mjs brick/material --weathering` 也支持；做旧是可选风格，不要求开 HD，默认 16 仍可用。
- `16`、`1025`、小数、负数等非法尺寸直接报错。文件名仍为 `hd_<preset>_<albedo|normal|pbr>_<size>.png`。

生成的 `manifest.json`（schema `aidstudio.hd-source-manifest/1`）记录：

- `defaultMaterialSize=16`、`allowedSizeMin=17`、`allowedSizeMax=1024`、`squareOnly=true`、`weathering`（0 关闭）：明确默认基础材质不是 HD，HD 允许任意整数边长 17–1024，并记录本次可选做旧强度；
- `sets[preset,size]`：各通道文件名、宽高、PNG 字节数、sha256、`estimatedVramBytes = 3 × size² × 4`（任意 size）；
- `mixedVariants`：自定义逐通道组合（`<preset>_a<A>_n<B>_p<P>`）；当 `sets` 同时含旧四档 powers 时仍自动附带 `a1024_n512_p256` / `a512_n256_p64` 兼容样例；
- `files`：本次实际写出的唯一 PNG 列表（每项含 preset/map/size/bytes/sha256），自定义混合组可能 sets=0 但 files>0；
- `maxPngBytes=8388608`（与协议 `MAX_PNG_PAYLOAD_BYTES` 一致）。

图像内容：按预设 HSL/低饱和砖纹与 PBR 参数生成程序化砖纹，支持任意整数边长（4 层砖行/双砖错缝在非 2 的幂尺寸上也用整数边界计算）；albedo 含砖缝/砖面轻微色差，normal 由砖缝高度场求中心差分（切线空间、中性 128,128,255），pbr 的 R=AO、G=roughness、B=metalness、A=emissive。单张 PNG 均 ≤8 MiB；PNG 是 RGBA8 源，服务端 `HdSourceStore` 会用严格 PNG 校验（签名/IHDR/CRC/IEND/解码/方形且边长 17–1024）并托管到世界 `aidstudio/hd/sources/<sha256(key)>/r<rev>/`。t17 夹具旧 powers 产物仍留档于 `verify/out/fullchain/`；新生成器对旧 powers 也合法，但任意尺寸几何调整可能使 PNG 字节数略有变化，历史验证记录不追改。

## 3. 全链路夹具

### 3.1 文件

| 路径 | 作用 |
| --- | --- |
| `verify/fullchain.mjs` | CLI：`prepare` / `check` / `commands` / `serve` / `client` / `assert` / `help` |
| `verify/lib/fixture.mjs` | 生成 `hd_showcase` 程序/屏幕、内联探针、命令序列、断言；校验/重置隔离世界资材 |
| `verify/lib/rcon.mjs` | Source RCON 编解码与客户端；仅允许回环主机；UTF-8 多包响应收集 |
| `verify/test/fixture.test.mjs` | 4 项 node:test 离线测试 |
| `verify/out/fullchain/` | `prepare`/`serve` 生成的实例、命令、日志、报告（实际交付产物路径） |

### 3.2 生成实例布局

```text
verify/out/fullchain/
  fixture.json                         # 回环地址/端口/坐标/哈希/清单
  artifacts/
    designs/material_0.json            # 16×16 PBR 三图标准材质
    designs/lake_arch_screen.json      # 2×2×1、grid=8、两材质对象
    designs/inline_probe_material_15.json
    programs/hd_showcase.json          # 2932 字符程序，screens.main 1454 字符
    programs/inline_probe.json
    hd/manifest.json                   # HD 源清单（PNG 本体在 server-run/world/aidstudio/hd）
    rcon-commands.json / .txt          # 17 cleanup + 27 main 步骤及预期
    assertions.json                    # RCON 禁止错误词 + 服务端/客户端日志规则
  assets/world-aidstudio/              # 隔离世界的纯净资材暂存（serve 重建新世界时恢复）
  server-run/                          # 隔离 Forge dev 服务端工作目录（runServer 的 run/ 链接到这里）
    eula.txt / server.properties       # 127.0.0.1、online-mode=false、enable-rcon=true、自定义高位端口
    world/aidstudio/hd/*.png           # hdput 只读这些纯文件名的服务端输入文件
    world/aidstudio/designs/*.json     # definefile 输入
    world/aidstudio/programs/*.json    # programfile 输入
    logs/latest.log                    # 服务端日志断言对象
  client-run/                          # 隔离 dev 客户端工作目录（runClient 的 run/ 链接到这里）
    options.txt / README.txt
    logs/latest.log                    # 人工客户端结束后产生；离线 assert 会检查
  logs/
    server-gradle.log                  # Gradle + 服务端控制台原始输出
    rcon-transcript.json               # 每一步 RCON 原始响应/尝试次数/耗时
    report.json                        # 断言汇总（通过/失败原因）
    persistence-probe-report.json      # 重启后 list/hdlist/state 探针
    serve-failure.json                 # 仅启动/运行异常时生成，含 Gradle/服务端日志尾部
```

### 3.3 测试场景

默认超平坦世界草方块顶面在 `y=-61`，所以测试块放在出生点附近 `y=-60` 空气中：

| 对象 | 坐标/变体 | 用途 |
| --- | --- | --- |
| `material_0` 整砖 `full` | `4 -60 4` | 标准渲染/HD 方块键 `material_0`/交互/UI 打开入口 |
| `material_0` 半砖 `slab` | `5 -60 4` | 标准半砖形状 |
| `material_0` 楼梯 `stairs` | `6 -60 4` | 标准楼梯形状 |
| `lake_arch_screen` 对象 | `4 -60 6`（2×2×1） | 多格对象/两材质 HD 键 `lake_arch_screen#0`、`#1`，占位格映射 |
| 红石块触发格 | `3 -60 4` | 邻接 `(4,-60,4)`，触发配置中的 `redstone` 事件 |

`hdput` 上传的 5 个源（总计 21.05 / 64.00 MiB 估算显存）：

| key | albedo / normal / pbr | 估算显存 | 对应用途 |
| --- | --- | ---: | --- |
| `material_0` | 1024 / 1024 / 1024 | 12.00 MiB | 标准材质 `material_N` HD 渲染与界面 `hd:material_0` |
| `lake_arch_screen#0` | 1024 / 512 / 256 | 5.25 MiB | 对象第 0 套材质，跨通道独立分辨率 |
| `lake_arch_screen#1` | 512 / 512 / 512 | 3.00 MiB | 对象第 1 套材质 |
| `hd_showcase#ui` | 256 / 256 / 256 | 0.75 MiB | 界面第二张 HD 图 `hd:hd_showcase#ui` |
| `hd_64_probe` | 64 / 64 / 64 | 0.05 MiB（49,152 B） | 上传最小合法尺寸探针 |

`hd_showcase` 程序（`aidstudio.program/1`）：`vars` 9 个（`power/powered/ticks/ping/status/heartbeat_token/refresh_token/last_ui_action/boots`）；handlers `use`（启动心跳 20t、置 `status=hd online`、`open_ui main`、刷新）、`redstone`（按 power≥8 切 online/offline，排 10t 刷新并刷新）、`timer`（心跳递增/续排/刷新）、`ui`（`ping` 递增、`set_status` 写入输入值、刷新）；`screens.main`（368×240）含两个 HD 图片控件 `image:"hd:material_0"` 与 `image:"hd:hd_showcase#ui"`、状态/心跳/PING 标签、PING 按钮、状态输入框、启动次数标签、脉冲 LED 面板、scanline/pulse 动画。程序与屏幕只通过现有白名单校验，不执行任何代码。

绑定：`bind hd_showcase 4 -60 4` 绑标准整砖实例；`bind hd_showcase 4 -60 6` 绑对象锚点实例。`state 5 -59 6` 验证对象占位格解析到锚点实例。

### 3.4 命令序列与 RCON 单包上限

Minecraft 专用服务器的 RCON 单包读取上限约 **1460 字节**（命令正文约 1450）：**完整 PBR 材质 JSON（约 2.3 KB）和带屏幕的完整程序 JSON（约 2.9 KB）无法塞进一条 RCON `define`/`program` 命令**。夹具因此：

- 完整 `material_0`、`lake_arch_screen` 使用 `/aidstudio definefile <name>`（文件放在服务端世界 `aidstudio/designs/`，由夹具准备）；
- 完整 `hd_showcase` 使用 `/aidstudio programfile hd_showcase`（服务端 `aidstudio/programs/hd_showcase.json`）；
- 另生成两份极小的**内联探针**：`inline_probe_material_15`（612 字节命令）与 `inline_probe` 程序（292 字节命令），实际通过 RCON 发送字面 `aidstudio define <json>` 与 `aidstudio program <json>`，定义后立即 `delete`/`delprogram`，验证 greedy JSON 命令路径且不留给场景；
- `validateFixtureOffline` 对全部 44 条步骤强制 `Buffer.byteLength(command,'utf8') <= 1400`，防止再次踩 RCON 静默断连。

主步骤 27 条（全部有 expect 断言）：内联探针两步 + 两 `definefile` + 5 次 `hdput` + 4 次 `place`（full/slab/stairs/对象）+ 内联 `program` 定义/删除 + `programfile hd_showcase` + `programs` + 2 次 `bind` + `placements` + 首次 `hdlist`（校验 5 个 key 的风险尺寸与 21.05/64.00 MiB）+ 标准/对象占位 `state` 初始 + `setblock redstone_block` + 轮询 `state`（最多 40 次×200ms，直到 `power = 15`、`powered = online`、`status = relay online`、`timers (0/8)`）+ `hdlist` 最终 + `save-all flush`。另有 17 条 `cleanup`（解绑、移除施工、清红石、移除 5 个 HD key、删除程序和 3 个定义），全部 `allowFailure:true`、不做成功断言，便于同一实例重跑。

## 4. 运行与诊断

在 `aidstudio-forge` 目录：

```powershell
# 生成/重建隔离实例和资材（写 verify/out/fullchain）
node verify/fullchain.mjs prepare
node verify/fullchain.mjs check
node verify/fullchain.mjs commands

# 仅探测隔离服务端能否启动+RCON 就绪+优雅停止
node verify/fullchain.mjs serve --probe-only --timeout-ms 240000

# 全新隔离世界：启动 runServer → 执行 44 步 RCON → 断言 → RCON stop
node verify/fullchain.mjs serve --timeout-ms 240000

# 保留现有隔离世界探测持久化（probe-only 读取上次定义/高清源/程序状态）
node verify/fullchain.mjs serve --keep-world --probe-only --timeout-ms 180000

# 保留现有隔离世界再次执行完整 RCON 序列（先跑清理步骤；若旧世界有残留冲突，请用默认干净世界）
node verify/fullchain.mjs serve --keep-world --timeout-ms 240000

# 已有 transcript/服务端日志离线复核；可加 --client-log FILE
node verify/fullchain.mjs assert --instance verify/out/fullchain

# 真实客户端人工验收时：干净世界 + 保持服务端运行（见第 6 节）
node verify/fullchain.mjs serve --hold --timeout-ms 240000
```

实现细节：

- `prepare` 生成 HD 源到隔离世界；同时把 `world/aidstudio` 复制到 `assets/world-aidstudio` 作为纯净暂存。`serve` 默认删除并重建隔离世界后从暂存恢复输入文件，**不会在全新世界启动时误删 HD/设计/程序输入**；`--keep-world` 保留上次世界。注意：`hdput` 成功后服务端会把 `server-run/world/aidstudio/hd/manifest.json` 写成运行时托管清单（`version/sources`），因此再次校验生成器清单请用暂存/独立输出目录的 `assets/world-aidstudio/hd/manifest.json` 或 `verify/out/hd-sources/manifest.json`；`verify/fullchain.mjs check` 已固定读取暂存清单。PNG 输入文件本身会保留。
- 每次启动把项目构建所需文件复制到 `%TEMP%/aidstudio-verify-project-<hash>/`（只读复制，不改原工程），`run/` 链接到隔离 `server-run` 或 `client-run`。首次运行需 Gradle 编译约 1 分钟；再次运行复用临时项目 build 目录明显更快。
- `prepare` 默认端口 25617/25616、本地测试口令；如被占用可 `prepare --server-port <高位端口> --rcon-port <高位端口>` 后重跑。夹具拒绝 25565/25575。
- 成功报告 `verify/out/fullchain/logs/report.json` 包含：`source: live-isolated-server`、`ok:true`、`rcon.passed/total/failed/failures`、`logs` 每项 `ok/skipped/checked/failures`、服务器启动参数/退出码、`transcript` 路径。退出码 0 表示断言通过。
- 启动/超时异常写 `logs/serve-failure.json`：包含 `message`、实际 `javaExe/gradleUserHome/isolatedProject`、`gradleLogTail`、`serverLogTail` 与检查建议；退出码 1。常见原因：
  - `找不到 JDK 17`：设置 `AIDSTUDIO_JAVA_EXE` 或 `JAVA_HOME`；
  - Gradle 离线缺依赖/缓存路径错：检查 `AIDSTUDIO_GRADLE_USER_HOME` 与 `server-gradle.log`；
  - 端口被占用：换高位端口重新 `prepare`；
  - RCON 就绪超时/认证失败：检查 `run` 工作目录确为隔离目录（`server-run/logs/latest.log` 应显示对应隔离端口），不要改连原 `run/` 或联机服；
  - RCON 命令后出现 `RCON 连接已关闭`：通常是命令超过 RCON 约 1450 字节单包上限，改用内联探针+`definefile`/`programfile`（夹具 `check` 会提前拦截）；
  - 断言失败：看 `report.json` 的 `failures[].reason`（`expectation-mismatch`、`status=timeout`、`missing-result`、`forbidden:*`、`matched-negative`）。`expectation-mismatch` 需以真实服务端输出为准更新夹具断言，不要改实现来迎合测试；
  - 重新运行前旧世界状态残留：省略 `--keep-world` 会重建隔离世界并从暂存恢复；旧 `logs/` 在重建时清理但 `persistence-probe-report.json` 可保留手动副本。
- 夹具不会启动客户端、不会读取或修改真实 `.minecraft`，也不会写入原项目 `run/`（临时项目的 `run` 是指向隔离目录的链接）。

## 5. 本机验证记录（2026-12-22）

- 高清 CLI（t17 留档）：`node tools/aidstudio-hd.mjs generate ... --presets smoked-clay,lake-slate --sizes 64,256,512,1024` 当时约 1.8 s 完成，8 sets/24 图/6,345,365 B；`verify --decode` 返回 `ok:true, sets:8, checked:36, problems:[]`。
- **t22 新规则实测**：默认材质 16×16 不变；`aidstudio-hd.mjs generate --presets smoked-clay --size 100 --size 384` 生成 2 sets/6 图，`verify --decode` 通过；`--size 100 --albedo-size 100 --normal-size 384 --pbr-size 100` 生成混合组 `smoked-clay_a100_n384_p100`（3 图），`verify --decode` 通过；旧 `--sizes 64,256,512,1024` 仍产出 24 图与两个 legacy 混合样例；`--weathering 0.6 --seed 42` 三图联动、同 seed 复现、默认 0 输出不变，低分辨率 16×16 工具同样支持可选 weathering。`cd tools && npm test` → **56/56 pass**（含 HD 10 项、低分辨率 weathering 1 项）；`npm run check-presets`、`npm run check-examples` 通过；`node --test verify/test/fixture.test.mjs` → **4/4 pass**。
- 隔离服务端：`serve --probe-only` 使用隔离目录启动成功（日志显示 `Starting Minecraft server on 127.0.0.1:25617`、`RCON running on 127.0.0.1:25616`、`Done (2.2s)! For help`），列出空定义后优雅退出 exit 0。
- `serve` 实跑隔离服务端：**rcon 27/27，服务日志 5/5，0 失败，优雅退出 exit 0**；`hdlist` 输出与预期逐行一致；`setblock redstone_block` 后第 3 次轮询 `state` 达到 `power=15/powered=online/status=relay online/timers (0/8)`；最终 `save-all flush` 成功。`client-log` 因没有真实客户端日志而 `skipped`。
- 保留世界重启探针：`serve --keep-world --probe-only` 后 `aidstudio list`、`hdlist`、`state 4 -60 4` 均保留；见 `persistence-probe-report.json`。
- `serve --hold` 保持模式：干净世界下 `rconPassed:27/27`，stdout 输出 `hold:true/connectTo:127.0.0.1:25617`，创建 `logs/STOP_SERVER` 后服务端优雅停止、脚本退出码 0；见 `hold-mode-report.json`。真实客户端仍未连接此保持实例。
- **t17 自动化为未执行**：真实 `runClient`、进入世界、目测/截图、点击 PING/提交输入/对象占位交互、客户端日志断言；`report.json` 中 `client-log` 未出现或 `skipped` 不表示客户端通过。**后续实机补充**：上述真实客户端链路已在隔离探针实例完成（`unified shader ready program=15`、`HD active key=material_0/lake_arch_screen#0/#1`、90 条 `upload-ok`、PING/输入/ESC 与 VM 状态；截图 `manual/hd-forms-south.png`、`ui-probe-open3.png`、`ui-after-ping.png`、`ui-after-input.png`），完整记录及限制见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。

## 6. 真实客户端人工/截图验收清单

> 这一节最初是人工复跑/截图验收清单（t17 自动化没有代做）。**后续已在隔离真实 GPU 探针客户端实际执行并留档**：实际截图/日志/VM 状态与两次崩溃修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)；以下步骤仍可用于复跑（截图的最终文件名为实际留档名，见该记录）。探针窗口 854×480、隐藏窗口，不替代全屏/压力测试。

### 6.1 启动隔离服务端并保持运行

终端 A（在 `aidstudio-forge` 目录）：

```powershell
node verify/fullchain.mjs prepare
node verify/fullchain.mjs serve --keep-world --hold --timeout-ms 240000
```

等待 stdout 出现 `hold:true`、`connectTo:"127.0.0.1:25617"` 与 `rconPassed:27`。服务端将保持运行；它只监听回环地址。这里默认重建干净世界并恢复 HD/设计/程序资材，确保手动验收从确定状态开始。

### 6.2 启动隔离 dev 客户端

终端 B：

```powershell
# 只准备临时项目副本并打印启动命令；不自动打开窗口
node verify/fullchain.mjs client

# 准备并真正启动 runClient（需要本机桌面/OpenGL；窗口出现后人工操作）
node verify/fullchain.mjs client --launch --verbose
```

`client` 会把项目复制到 ASCII 临时目录并将 `run/` 链接到隔离 `client-run/`，因此客户端日志/选项不会污染真实 `.minecraft` 或项目原 `run/`。首次启动同样可能编译约 1 分钟。

进入客户端后：

1. 选择单人/多人界面中的 **多人游戏 → 直接连接**，地址输入 `127.0.0.1:25617`（仅本机回环，禁止改成任何公网/联机地址）。
2. 出生点附近向南/东南看，应看到坐标 `(4,-60,4)` 的整砖、`(5,-60,4)` 半砖、`(6,-60,4)` 楼梯，以及 `(4,-60,6)` 的 2×2×1 拱窗墙片；旁边有红石块在 `(3,-60,4)`。若出生点偏移，按 F3 坐标步行到附近（或使用有权限的账号执行 `/tp @s 4 -59 2 0 15`；是否可传送取决于你的 dev 玩家权限，不是夹具前提）。
3. 若第一个客户端窗口提示资源包/编码，按 Forge dev 默认流程确认；不要在客户端 `options.txt` 或 `servers.dat` 写入任何生产地址。

### 6.3 截图与观察项

将截图保存到 `verify/out/fullchain/manual/screenshots/`（目录可自行创建），建议文件名与必须确认的观察项：

| 编号 / 文件 | 操作 | 必须看到 | 失败迹象（截图/日志） |
| --- | --- | --- | --- |
| `01-world-overview.png` | 白天、无遮挡地看四件物品全景；可开 F3 截图坐标一次 | 烟熏陶土砖整砖/半砖/楼梯形状正确（半砖为底半砖、楼梯直楼梯）、拱窗墙片形状/两材质分区正确、无紫黑棋盘格/空模型 | 紫黑棋盘格、缺模型、只显示普通 16×16 方块、位置错误 |
| `02-hd-block-1024.png` | 靠近 `(4,-60,4)` 的整砖看砖纹与光照；可切到夜晚或背光处对比 | 1024 HD 砖纹已替代 16×16 模糊纹理；砖缝法线/粗糙度/自发光近似在统一着色下可见变化或至少有稳定光照，无闪烁/错位/整块变黑 | `[aidstudio][hd-block] fallback to 16x16` 持续出现、`HD draw failed`、`shader compile failed`、材质仍模糊或花屏 |
| `03-hd-object-mixed.png` | 绕到 `(4,-60,6)` 拱窗正前方近看两套材质 | 主体（lake-slate `#0` 混合 1024/512/256）与拱边/压顶（smoked-clay `#1` 512）都清晰；对象无缺面/错位/占位格露出 | 只有一个材质、颜色错位、全紫黑/空白、`HD active key=lake_arch_screen#0/#1` 未出现 |
| `04-ui-open-ping.png` | 右键 `(4,-60,4)` 整砖；等界面出现后点击 **PING** 按钮 | 屏幕标题「AidStudio 高清全链路面板 HD-1024」；两张 HD 图（`hd:material_0` 的 128×128 区域与 `hd:hd_showcase#ui` 的 96×96 区域）显示真实砖纹，不是“HD图不可用”/空白框；`状态` 变为 `hd online`，`启动次数 = 1`；点 PING 后 `PING = 1`，`最近操作=ping`（或对应 action），红石 `红石=15 联机=online` | 界面不打开、控件缺失/重叠、`hd:` 图占位、点击无反应、客户端异常日志 |
| `05-ui-input-refresh.png` | 在状态输入框输入自定义文本（如 `hd ok`）并提交 | 提交后 `状态` 显示输入文本；`最近操作=set_status`；界面不崩溃；再点 PING 仍正常 | 文本无法输入、变量不刷新、程序中止日志 |
| `06-heartbeat-redstone.png` | 观察界面数值/终端 LED 数秒；用有权限方式（或服务端 RCON/临时把红石位置改为空气再放回）断开/恢复 `(3,-60,4)` 红石块 | `心跳` 持续递增（20t 定时器）；红石恢复 online 时 `红石=15/联机=online/状态=relay online`（若手动改状态后触发被覆盖属程序逻辑）；界面 LED 脉冲/扫描线动画可见 | 心跳不走、红石切换不刷新、服务器日志出现 `aidstudio 程序 hd_showcase 事件 ... 已中止` |
| `07-object-placeholder-use.png` | 右键拱窗墙片本体的可交互格（锚点或占位格，例如 `(4,-60,6)`/其占用范围） | 对象实例也打开同一程序屏幕（独立 `启动次数` 从 0→1 或对应实例状态），证明占位/锚点事件映射到程序实例 | 右键对象无界面或映射到错误实例/坐标 |
| `08-optional-hd-fallback.png` | 可选：重启客户端/清空 `hd:material_0` 后重进（或仅断开重连）观察占位到 HD 自动替换 | 未加载完成先显示占位/旧路径，不冻结主线程；加载完成自动切 HD 无需资源重载；重新连接后恢复 | 一直占位、卡死/崩溃、切换后仍旧图 |

截图之外，在游戏内按 F3 或截图/录屏记录一次帧率/MS 与分辨率；本次不把未测的 FPS 数值写成承诺。关闭客户端/断开连接后，确认 `client-run/logs/latest.log` 已生成/保存。

### 6.4 结束与离线复核客户端日志

停止终端 A 服务端：在终端 A 按 `Ctrl+C`，或新建文件 `verify/out/fullchain/logs/STOP_SERVER`（脚本检测后发送 RCON `stop` 并优雅退出；会删除该信号文件）。确认 `serviceStoppedGracefully` 等价日志/退出码 0。

在 `aidstudio-forge` 目录运行：

```powershell
# 使用隔离 client-run/logs/latest.log 自动检查客户端日志模式
node verify/fullchain.mjs assert --instance verify/out/fullchain

# 若把日志另存到其他路径：
node verify/fullchain.mjs assert --instance verify/out/fullchain --client-log path/to/latest.log
```

客户端日志（真实跑过后 `client-log` 不应再是 `skipped`）通过条件：

- 必须出现：`[aidstudio][hd-block] unified shader ready program=`、`HD active key=material_0 rev=1`、`HD active key=lake_arch_screen#0 rev=1`、`HD active key=lake_arch_screen#1 rev=1`；
- 禁止出现：`aidstudio 高清图片绘制失败`、`aidstudio 高清图片着色器不可用`、`[aidstudio][hd-block] HD draw failed`、`[aidstudio][hd-block] shader compile failed`、`aidstudio 程序 hd_showcase 分发事件 ... 失败`。

若日志只出现 `fallback to 16x16`/占位但没有致命错误，先确认服务端当时是否仍在运行且客户端是否收到 HD 流、等待加载/上传 tick；不能直接把占位当通过。若有失败，保存 `manual/screenshots/` 与 `client-run/logs/latest.log`，用 `serve-failure.json`/`report.json` 的失败项定位。

### 6.5 环境无法进行真实 GPU 客户端时

- 明确报告“真实 GPU 客户端未验收”，保留离线测试 + 隔离服务端 27/27 + 日志断言作为已完成层级，不把 `client-log skipped` 写成通过。
- 可先只执行第 4 节 `serve --probe-only`/`serve` 与 `assert`，确认服务端侧；待有可用桌面/OpenGL 环境后按第 6 节补人工截图/日志与 `assert --client-log`。
- 不要把夹具改成连接联机服或真实用户 `.minecraft` 来绕过客户端环境问题。
- 当前 v0.2 已补充实机结果（见页首更新与 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)）；若重跑环境不可用，仍应区分“本夹具自动化未跑客户端”与“既有实机记录”两种口径，不混用。

## 7. 复跑命令速查

```powershell
cd aidstudio-forge

# 工具/夹具离线测试
cd tools; npm test; cd ..
node --test verify/test/fixture.test.mjs

# 高清源 CLI（独立输出目录）
node tools/aidstudio-hd.mjs generate --out verify/out/hd-sources --presets smoked-clay,lake-slate --sizes 64,256,512,1024
node tools/aidstudio-hd.mjs verify verify/out/hd-sources/manifest.json --decode

# 任意尺寸按需（100/384；各通道独立）
node tools/aidstudio-hd.mjs generate --out out/hd-100-384 --presets smoked-clay --size 100 --size 384
node tools/aidstudio-hd.mjs generate --out out/hd-mixed --presets smoked-clay --size 100 --normal-size 384
node tools/aidstudio-hd.mjs verify out/hd-100-384/manifest.json --decode

# 生成/检查/服务端全链路
node verify/fullchain.mjs prepare
node verify/fullchain.mjs check
node verify/fullchain.mjs serve --timeout-ms 240000
node verify/fullchain.mjs assert --instance verify/out/fullchain

# 人工客户端（第 6 节）：
node verify/fullchain.mjs serve --hold
node verify/fullchain.mjs client --launch --verbose
# 人工截图/操作后 Ctrl+C 或创建 logs/STOP_SERVER；再 assert --client-log ...
```
