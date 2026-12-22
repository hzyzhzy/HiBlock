# 最终状态汇总（AI Block Studio 原型）— v0.2.0

> **v0.2 最新状态（2026-12-22，先读；取代下方 v0.1 历史记录）**：`aidstudio` 已从 v0.1 的“服务端/逻辑/编译已验证、真实客户端未验收”推进到 **v0.2.0 真实 Forge 1.20.1 GPU 探针小场景端到端可用**——独立数组通道（**实机验收用旧 64/256/512/1024 四档**；当前源码随后按 t21 新规则放宽为默认 16×16、HD opt-in 任意 **17–1024** 整数方形边长含非 2 次幂、各通道独立，需 final 重打，新尺寸尚未实机 GPU 复测）、服务端高清源存储与分块队列、客户端异步解码/按片上传、默认标准三形态与 OBJECT 统一 shader 均已实际运行；同时 t6 声明式界面也在真实客户端完成打开、PING、初始文本提交与 ESC 关闭验证。**PBR 仍为近似光照（不是完整 PBR）；规模未压测；UI 输入有字符/IME 限制**。证明与限制见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。**v0.2 独立复核（t18）已完成：[v0.2-review.md](v0.2-review.md) 结论通过（Pass，无 Blocker/High）**，对象是 08:04 的 F977 成品 jar（t19/t21 后续改动、重打与源码包不在该报告快照内）。下方 `## 1.` 起是 **v0.1 历史记录（原样保留）**，其中“无服务端高清流/未真实客户端验收/t7 待审”等陈述已过时；t4/t7 审阅报告原文保留不改写。
>
> 当前文档口径：本文 v0.2 段 + [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md) + [HD_STREAM_SERVER.md](HD_STREAM_SERVER.md) + [HD_BLOCK_RENDERING.md](HD_BLOCK_RENDERING.md) + [FULLCHAIN_TESTING.md](FULLCHAIN_TESTING.md) + [texture-channel.md](texture-channel.md) + [增补](INTERACTION_AND_BOUNDARIES_ADDENDUM.md) + [UI_RUNTIME.md](UI_RUNTIME.md)。其中 HD 渲染/客户端通道文档的“未实机”表述属于交付设计时点，实机结果以本段与 REAL 记录为准。

## v0.2 成品与源码包

| 制品 | 路径 | 实测大小/标识 | 说明 |
| --- | --- | --- | --- |
| **HiBlock 最终成品 jar（v0.2.0）** | `aidstudio-forge/build/libs/HiBlock-0.2.0.jar` | **452,057 字节 / 305 条目 / SHA-256 `3B0745D1B51640A6E4796F52968011F954C60401AF79381E7FAF98357FEEB0AE`**；构建时间 2026-12-22 09:50:45 | 对外产品名 **HiBlock**，技术 modId 仍为 `aidstudio` 以兼容命令/存档；`version="0.2.0"`。与前一实机包 BC296D… 代码一致，只改显示名/归档名后重打。完整 `build`（含 reobf）成功。实机短冒烟已验证非二次幂 100×100 做旧三图、默认形态、59–60 FPS；源码包为 `dist/aidstudio-forge-0.2.0-source.zip`。 |
| **v0.2 源码包** | **待主代理最终重打**（预计放 `aidstudio-forge/dist/`，最终文件名/大小/hash 以主代理通知为准） | 当前 `dist/` 仅有历史 `aidstudio-forge-0.1.0-source.zip`（541,833 B / 253 条目，v0.1 源码快照） | v0.2 源码包尚未生成。按历史包结构，应包含 `src/`（含 tests/verify sources）、`tools/`、`docs/`（含 assets）、`verify/` 可复用脚本/测试（不含 `verify/out`）、Gradle wrapper/`build.gradle`/`gradle.properties`/`settings.gradle`/README；**不含** `build/`、`run/`、`.gradle/`、`verify/out/` 运行截图/世界/日志、临时脚本、密钥/凭证。源码包不是成品 jar；解包按 README 构建并用新产物重新测 hash。 |
| 历史 v0.1 成品（保留记录） | `aidstudio-forge/build/libs/aidstudio-0.1.0.jar` | 修复后 372,173 B / 273 条目 / SHA-256 `2F92784A42C6286B9E5B1BECEDAAE030C17C15C8288356452E22F5F82949FFF8`；更早审阅快照 359,751 B / 265 条目 / `EBE105…82B12` | v0.1 历史产物保留，不应与 v0.2.0 同服/同客户端混装；旧 hash 详见下方 v0.1 §6 与 t7 报告。 |

## v0.2 新增并已闭环的端到端高清

| 环节 | 已实现内容 | 证据（含本轮复跑/实机） | 边界 |
| --- | --- | --- | --- |
| 服务端高清源存储（t14 + t21 尺寸规则） | `HdSourceStore`：世界 `<world>/aidstudio/hd/` 原始输入（纯文件名、≤64 字符小写 `.png`、NOFOLLOW）；三张 albedo/normal/pbr 必填，严格 PNG（签名/逐块 CRC/IHDR/IEND 无尾随、正方形、每张 ≤8 MiB、ImageIO 解码），三通道可独立尺寸；**当前源码按 t21 接受 17–1024 任意整数边长（含非 2 次幂；复用 `TextureProtocol.isAllowedSize`），16 及以下走默认 16×16；v0.2 F977 实机 jar 仅接受 64/256/512/1024**；VRAM=Σsize²×4，全局 **64 MiB**（同 key 先扣旧）；`manifest.json` + `sources/<sha256(key)>/r<rev>/{albedo,normal,pbr}.png` 原子写，revision 自增、成功后删旧 rev，失败不改写/不增 revision；`/aidstudio hdput|hdlist|hdremove`（权限 2），key `[A-Za-z0-9_.:/#-]{1,96}` 且不以 `.`/`/` 开头、不含 `..` | **t20 更新后**：`HdStreamTest` **75/75**（`build/t20-test/hd-stream-test.out`：新增 32 接受、100/384 非 2 次幂与混合 100/32/384 接受、16/0/1025/2048 拒绝）；真实 Forge 1.20.1 RCON `hd-rcon.mjs` **38/38**（`build/t20-test/hd-rcon-new-range.out`：32/100/384/混合成功、16/0/1025/2048 拒绝、四档/显存上限回归；原四档基线为 65/65、29/29）；`compileJava compileTestJava --offline` BUILD SUCCESSFUL（30s）；t5 smoke1 80/80 回归 | 输入/托管在服务端磁盘；`hdput` 校验/写盘在服务端线程同步；不读客户端路径、无网络上传协议；`hdremove` 为 Reset+重发剩余源；t21 新尺寸仅纯 Java/工具/专用服务器 RCON 验证，未实机 GPU；PNG 推荐 8-bit RGBA/RGB 非隔行（工具生成即如此；ImageIO 亦可能接受其它 PNG 变体但客户端解码子集未逐一声明） |
| 服务端队列与网络（t14） | `HdSendQueue`（每玩家独立游标、每 tick ≤2 chunks 且 ≤384 KiB、header 先于 chunks、待发 ≤32、登录延迟 20t、同 key 新 revision 替换旧未完成流、断线/异常清理）；`HdStreamService` 在登录/Reload 同步后排队、logout/停服清理；`HdNet` 独立 S2C channel **`aidstudio:texture` v1**：Reset/Header/Chunk，body 为 `TextureStreamCodec` 原始包体且收发校验 1..512 / 1..263200 字节；不进 `DesignS2C`/主通道 | HdStreamTest 队列部分；编译 `BUILD SUCCESSFUL`；专用服务器启动/停止正常；真实客户端日志 90 条 `upload-ok`、无失败标记；[HD_STREAM_SERVER.md](HD_STREAM_SERVER.md) | 真实多玩家广播/重登压力未测；编码在服务端入队时同步执行（未做异步编码池） |
| 客户端通道与桥（t8/t15 + t21 尺寸规则） | `client/texture`：albedo/normal/pbr 各自独立纹理数组页、RAW/PNG zlib 分块、乱序/重复容忍、worker 解码、主线程按预算切片上传、LRU 显存预算、占位/自动替换；当前源码 t21 支持 **17–1024 任意整数方形**（16 及以下默认 16×16），`aidstudio:texture` **protocol 仍 "1"**（0.2 未发布，wire 字段不变、size 仍 i32；语义扩展：任意尺寸、chunk 线性字节切块不再要求行对齐）；`TextureNetworkBridge.header/chunk/reset` 在主线程接线；`GlTextureArrayBackend` 使用 direct buffer 并显式保存/恢复像素存储状态（实机修复，见下） | **t21 当前源码测试**：`TextureChannelCheck` **899/899**、新增 `TextureArbitrarySizeCheck` **1468/1468**（纯 CPU：17/48/100/257/777 三图、混合、PNG、子行 uploadSpan）、`TextureNetworkBridgeCheck` 439/439、`GlConstantsCheck` 57/57，**合计 2863 断言 PASS**；`compileJava compileTestJava --offline` BUILD SUCCESSFUL（26s）。v0.2 成品（08:04 F977，旧四档）对应旧测试 836/439/57；真实客户端（F977 jar）16×16 占位各层与 1024×1024 页全部 `upload-ok`（90 条，含 64 行切片） | 默认显存预算 96 MiB/LRU 只在库/CPU 基准验证；真实驱动只在旧四档小场景实机；**任意非 2 次幂尺寸（如 48/100/384/777）及子行 uploadSpan 仅纯 Java 测试 + `GlTextureArrayBackend` 编译验证，未实机 GPU（建议最终重打后做 48/100/384/777 的 hdput→显示冒烟）**；GL 上下文丢失恢复未验证 |
| 默认方块高清渲染（t16） | `client/hd/HdBlockRenderer` + `HdBlockShading` + `HdBlockShaders` + `HdBlockKeys`：当通道存在且某 mesh 全部材质 binding 非占位、albedo native、三槽 texture>0 时，用**一个统一 shader**直接采样三个 `GL_TEXTURE_2D_ARRAY`（`fract(UV)` 平铺、TBN normal、AO/roughness/metalness/emissive 近似、面亮度/世界光照）；**标准整砖/半砖/楼梯与 OBJECT** 同一路径；按键 `material_N` / `designId#i`（0-based）；未就绪/失败/淘汰/登出每帧自动回退旧 16×16 | 纯 Java `HdBlockShadingTest` **255**、`GlStateGuardTest` **49**、`UiRuntimeTest` 293 回归；真实客户端 `unified shader ready program=15`、`HD active key=material_0 rev=1 gen=1`、`HD active key=lake_arch_screen#0 rev=1 gen=2`、`HD active key=lake_arch_screen#1 rev=1 gen=3`；真实截图 [hd-forms-south.png](../verify/out/fullchain/manual/hd-forms-south.png)、[hd-showcase-angle.png](../verify/out/fullchain/manual/hd-showcase-angle.png)、[hd-standard-front.png](../verify/out/fullchain/manual/hd-standard-front.png) 等显示三形态+拱窗已切 HD | **PBR 近似而非完整 PBR**（固定方向光/半角、无阴影/反射/真实 BRDF/lightmap/昼夜/色调映射）；只验证默认方块表面，物品图标/粒子/破坏裂纹/选择框仍原版；半透明写深度未排序；+G 切线约定需按素材核对；规模未压测 |
| 真实界面/VM 往返 | t6 GUI 消费 `ProgramUiBus`；服务端 VM `use/ui/timer/...`、状态与定时器持久化；v0.2 实机通过探针真实右键、鼠标点击、键盘输入、ESC 操作 | 真实探针：`status.screen=StudioProgramScreen`；点 PING 后截图 [ui-after-ping.png](../verify/out/fullchain/manual/ui-after-ping.png) 与 RCON `ping=1`；输入后 [ui-after-input.png](../verify/out/fullchain/manual/ui-after-input.png) 与 `last_ui_action=set_status`；[ui-probe-open3.png](../verify/out/fullchain/manual/ui-probe-open3.png) 中两张 HD 图（`hd:material_0`/`hd:...`）显示真实砖纹；ESC 关闭回世界。最新 [real-client-state.txt](../verify/out/fullchain/manual/real-client-state.txt)：`power=0, powered=offline, ticks=803, ping=1, status=状态输入, heartbeat_token=804, refresh_token=0, last_ui_action=set_status, boots=1`，`timers (1/8): #804 in 13t tag=heartbeat`（较早快照 ticks=176 同过程） | **输入字符限制**：input 单行 `maxlen` 1–160 码点（默认 32）；客户端 `value` 截到 160、`action`≤24；服务端去除 ASCII 控制字符并复查 `control≤48/action≤24/value≤160`；无 IME/粘贴/选区；探针仅测初始文本+ENTER/部分键名，不代表全部字符/输入法。UI 图片 `HdTexturePainter` 为独立简化公式（albedo/AO/emissive），非世界完整 shader |
| 离线工具与隔离夹具 | `tools/aidstudio-hd.mjs` + `lib/hd-textures.mjs`：默认 16、HD opt-in 任意 17–1024 整数方形（每通道独立；`--size N` 可重复/`--albedo-size/--normal-size/--pbr-size`，保留旧 `--sizes 64,256,512,1024` 样例兼容）；`verify/fullchain.mjs` 隔离副本/回环端口/RCON/断言/人工清单 | **t22 完成后的当前工作树**：tools `npm test` **56/56**（7 文件；含 HD 10 项 + weathering 1 项；v0.2 时点/旧四档基线为 50/50），`verify/test/fixture.test.mjs` **4/4**；t17 隔离服务端 **27/27 RCON + 5/5 日志规则**、重启持久化 5 HD 源；高清 CLI 旧 24 图 6,345,365 B、`verify --decode` 36 项通过；任意尺寸 100/384 生成校验见 tools/README/测试 | 夹具自动流程不自动驱动客户端；真实客户端由独立探针实机完成（见下）；`verify/out` 是运行产物非源码必需；新任意尺寸样本未实机 |

## v0.2 真实 GPU 探针证据与两次实机崩溃修复

**环境/范围**：Windows 11、NVIDIA GeForce 独立显卡、Forge 1.20.1-47.4.15、JDK 17；隔离本地开发客户端回环 `127.0.0.1:25565`，未连接生产服/未改用户 `.minecraft`；DSH MC 探针提供 `/connect`、真实键鼠输入、状态查询和截图；客户端窗口 854×480（隐藏窗口）。完整记录、全部截图/日志链接与边界见 **[REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)**。

- **端到端实机结果**：最终日志 [real-client-latest.log](../verify/out/fullchain/manual/real-client-latest.log)（及带上传阶段日志副本 [real-client-aidstudio.log](../verify/out/fullchain/manual/real-client-aidstudio.log)）各有 90 条 `upload-ok`；`unified shader ready program=15`、三条 `HD active`（`material_0`、`lake_arch_screen#0`、`#1`）；没有 `HD draw failed`/`shader compile failed`/持续 `fallback to 16x16`。真实截图 [hd-forms-south.png](../verify/out/fullchain/manual/hd-forms-south.png) 白天同屏显示烟熏陶土高清整砖、底半砖、直楼梯、多格拱窗（两材质）与红石块；界面截图 [ui-probe-open3.png](../verify/out/fullchain/manual/ui-probe-open3.png)、[ui-after-ping.png](../verify/out/fullchain/manual/ui-after-ping.png)、[ui-after-input.png](../verify/out/fullchain/manual/ui-after-input.png) 显示 HD 材质图、状态/按钮/输入与提交结果。加载初期短暂约 10 FPS，随后稳定 **58–60 FPS（854×480 探针窗口小场景）**，不是压力基准。
- **两次实机崩溃根因与修复（均已修复并在同一实机路径复测不再崩溃）**：
  1. **堆视图交给 LWJGL 原生上传**：首次进世界 JVM 原生报告 `nvoglv64.dll` 访问冲突，栈 `GlTextureArrayBackend.upload → GL12.glTexSubImage3D`；根因是 `ByteBuffer.wrap(byte[])` 的堆缓冲视图传给原生。修复：`MemoryUtil.memAlloc(length)` 显式 direct buffer，填入切片后上传，`finally` 中 `memFree`。
  2. **Minecraft 遗留像素存储状态**：修复 direct buffer 后仍在首次 1024×1024 上传时退出；临时阶段日志确认 16×16 占位各层成功、1024×1024 页分配成功，仅第一片 1024×64 上传崩溃；日志读出遗留 `GL_UNPACK_SKIP_ROWS=21` 使驱动按错误步长读取源内存。修复：上传前显式设置 `UNPACK_ALIGNMENT=4, ROW_LENGTH=0, SKIP_PIXELS=0, SKIP_ROWS=0, IMAGE_HEIGHT=0, SKIP_IMAGES=0`，上传后恢复原值，同时保持纹理绑定恢复与 direct buffer 释放；诊断逐层日志已从最终生产代码移除。
  - **崩溃现场证据**：[hs_err_pid40664.log](../verify/out/fullchain/client-run/hs_err_pid40664.log)（06:32）与 [hs_err_pid49060.log](../verify/out/fullchain/client-run/hs_err_pid49060.log)（06:34），均为 `EXCEPTION_ACCESS_VIOLATION` @ `nvoglv64.dll`，Java 栈 `GlTextureArrayBackend.upload → GL12.glTexSubImage3D`。

## v0.2 限制与不可夸大的边界

1. **PBR 是近似，不是完整 PBR**：世界 shader 真实采样 albedo/normal/PBR，normal 经固定切线基进入 N·L/高光，AO/roughness/metalness/emissive 近似参与；但固定世界光方向 `normalize(0.35,0.85,0.45)` 与固定半角向量，**无阴影、环境反射、能量守恒 BRDF、真实 lightmap/昼夜/色调映射**；半透明像素写深度且未排序；切线 +G 约定需按素材确认；无 mipmap（GL_LINEAR，远处小面可能闪烁/摩尔纹）。UI `hd:` 图仍是独立 `HdTexturePainter`（albedo/AO/emissive 简化混合），不是世界 shader 全公式。未验证 Oculus/Embeddium 等外置渲染/光影模组兼容。旧 16×16 基础路径原版 RenderType 只有 albedo 实际着色、emissive 整材质近似。
2. **规模/性能未压测与逻辑/物理显存口径**：FPS 58–60/加载初期约 10 是 854×480 探针窗口的观察值（`maxFps=60`、**无留档采样文件**，不是基准）；没有大数量 HD 方块/全屏高分辨率/多玩家/长时间/普通显示模式默认 BER 的基准，不把逐帧顶点重建/上传开销外推为“高性能”。v0.2 每帧重建顶点/每材质 glBufferData（无缓存/合批；t19 在制优化不属于 v0.2 成绩）。**64 MiB 服务端与 96 MiB 客户端预算都是逻辑 RGBA8 层字节**；GL 数组页按 8 层整页分配，单个 1024² 三通道 key 逻辑 12 MiB、物理可达约 96 MiB（`physicalBytes()` 才是真实分配）；大尺寸时实际可驻留材质数远少于逻辑预算直觉。t19 性能优化与 t21 重打后的数字/最终 hash 以主代理最终通知和后续报告为准。
3. **输入字符/界面限制**：`input` 单行、`maxlen` 1–160 码点（默认 32）；客户端 `value` 截到 160、`action`≤24；服务端去除 ASCII 控制字符（`<0x20`/`0x7F`）后检查 `control≤48/action≤24/value≤160`。**无 IME、剪贴板粘贴、鼠标选区**；真实探针只实测初始文本 + ENTER 与部分键名，未声称所有 Unicode 字符/IME/长文本边界通过。UI 其他固定上限见 [UI_RUNTIME.md](UI_RUNTIME.md)（单屏 JSON ≤4096 字符/客户端原文 ≤8192、控件 ≤48、动画 ≤16、变量 ≤32、每值 ≤160 等）。
4. **高清源/协议边界**：key `[A-Za-z0-9_.:/#-]{1,96}` 且不以 `.`/`/` 开头、不含 `..`；输入为服务端 `<world>/aidstudio/hd/` 下纯文件名 PNG（≤64 字符、小写 `.png`、≤8 MiB/张；推荐 8-bit RGBA/RGB 非隔行）；**默认材质 16×16；当前源码 HD 边长 17–1024 任意整数方形（各通道可独立；16 及以下走默认路径），v0.2 实机验收的 F977 jar 仍只接受 64/256/512/1024，故非旧档尺寸尚无真实 GPU 证据**；全局估算显存 64 MiB（逻辑层字节，物理页放大见上）；`aidstudio:texture` protocol 仍 `"1"`（0.2 未发布，wire 字段不变：size i32、chunkRawBytes 仍 1024..262144 且 256 倍数，但不再要求按行对齐；旧四档/行对齐校验构建会拒非档位/非对齐块，两端须同新版本；最终以重打版本为准）；编码/校验/写盘在服务端线程同步执行（无异步编码池/压缩缓存）；`hdremove`/Reload 为 Reset+重发全部剩余；**每玩家待发流上限 32：登录/重同步只排前 32 个源，>32 的后续 key 不会自动发送，队列满替换可能丢当前游标（建议单会话 ≤32 key）**；未就绪自动回退 16×16（UI 占位）。
5. **固定注册/施工/程序/旧路径边界**：仅 48 预注册标准方块 + anchor/void，不是任意注册工厂；只主世界施工、只写空气、不覆盖、无批处理/存档回滚；OBJECT 按格局部碰撞/选取、旧占位偏移自动/命令迁移；程序沙盒不执行任意代码，白名单动作/每事件共享 512 步/令牌桶限速；简单 `interaction` 仍只有四字段。旧文档逐条详见 v0.1 历史附录与增补。
6. **验证层级/审阅状态**：真实 GPU 探针验证的是 854×480 小场景，不等于全量压力/完整 PBR/所有输入法或其它驱动。**v0.2 独立复核（t18）已通过（Pass，无 Blocker/High）**，完整报告 [v0.2-review.md](v0.2-review.md)：核对 08:04 F977 jar、两次崩溃修复字节码、真实截图/日志/VM 状态一致，复跑旧测试。审阅指出（Low/Info）：实机日志来自 07:30 含临时诊断日志构建，08:04 成品仅为移除日志重打包、未再次加载实机（修复逻辑仍在字节码中）；重打后应再短实机冒烟并记录新 hash；报告列为对象的源码/测试为 08:04 快照，t19/t21 后续改动与最终重打不在该报告内。v0.1 的 t4/t7 报告保留历史原貌不改写。t18 M-V2.1 指出 5 份旧专题文档（增补/UI_RUNTIME/texture-channel/HD_BLOCK_RENDERING/HD_STREAM_SERVER）仍带实机前/接入前旧句，已在 README/FINAL_STATUS 标为历史口径；是否加文档横幅待主代理统一安排（不改审阅报告）。
7. **t20/t21/t22 已修正项**：t20 已更新 `HdSourceStore` 错误文案/注释为 17..1024（16 及以下走默认 16×16），并把 `HdStreamTest` 更新为 **75/75**、`build/t14-test/hd-rcon.mjs` 在真实专用服务器 **38/38**（32/100/384/混合成功；16/0/1025/2048 拒绝）；t21 协议/通道新尺寸纯 Java 统计 **2863 断言通过**；t22 工具当前 `npm test` **56/56**、夹具 **4/4**。新尺寸仍只有纯 Java/工具/服务端 RCON 验证，**没有实机 GPU 证据**；最终重打后建议用 48/100/384/777 各做一次 hdput→客户端显示冒烟。`hdlist` 空表提示句仍印旧四档尺寸（功能已接受 17–1024；属后续小文案修正）。

## v0.2 文档索引与证据速查

- **首选**：[v0.2-review.md](v0.2-review.md)（独立复核通过 Pass，无 Blocker/High；08:04 F977 jar 快照，原报告不改写）、[REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)（真实 GPU 探针/两次崩溃修复/VM 状态/限制）、[HD_STREAM_SERVER.md](HD_STREAM_SERVER.md)（服务端存储队列/命令/协议）、[HD_BLOCK_RENDERING.md](HD_BLOCK_RENDERING.md)（统一 shader/键/回退/近似公式；其 §9 已按实机更新）、[FULLCHAIN_TESTING.md](FULLCHAIN_TESTING.md)（隔离夹具/RCON/人工清单，含 v0.2 实机更新链接）、[texture-channel.md](texture-channel.md)（通道/桥/GL 修复与测试）、[UI_RUNTIME.md](UI_RUNTIME.md)、[INTERACTION_AND_BOUNDARIES_ADDENDUM.md](INTERACTION_AND_BOUNDARIES_ADDENDUM.md)、[tools/README.md](../tools/README.md) / [presets/README.md](../tools/presets/README.md)。
- **历史记录**：下方 v0.1 附录、[USAGE.md](USAGE.md)、[PROTOCOL.md](PROTOCOL.md)、[PERFORMANCE_AND_LIMITS.md](PERFORMANCE_AND_LIMITS.md)、[review-report.md](review-report.md)（t4）、[final-review-report.md](final-review-report.md)（t7）；保留历史，不覆盖原文。
- **证据文件**：真实截图/日志/VM 状态/崩溃现场在 `aidstudio-forge/verify/out/fullchain/{manual,client-run}/`；服务端/工具/纯 Java 测试与日志在 `aidstudio-forge/build/`（本地留档，可能被重跑覆盖）；隔离服务端复跑 `node verify/fullchain.mjs serve`（27/27）与人工清单见 FULLCHAIN；工具测试 `cd tools; npm test` → **56/56**，夹具离线 `node --test verify/test/fixture.test.mjs` → **4/4**；HD 源 CLI `node tools/aidstudio-hd.mjs generate ...` / `verify --decode`。

---

# 附录：v0.1 历史状态汇总（原样保留，已被上方 v0.2 取代）

> 以下为 2026-12-22 v0.1 阶段的记录（原件保留，仅标题加注）。其中“无真实 GPU 客户端验收 / 无服务端高清流 / 默认方块 16×16 / t7 待审”等均为当时状态，现以本文顶部 v0.2 段及 REAL_CLIENT_VALIDATION 为准；t4/t7 审阅报告仍保留历史原文。

## 1. 定位（一句话）

Minecraft **1.20.1 / Forge 47.4.15 / Java 17** 的原型模组：用**运行期世界存档里的设计定义**驱动预注册方块的外观与几何——**标准整砖/半砖/楼梯优先，自由体素/多格独立对象兜底**；在此之上提供服务端权威的声明式交互程序 v1（事件/状态/定时/白名单动作）与客户端声明式界面运行时（t6，纯 JVM 已验证、真实 GPU 客户端未验收）。它**不是任意方块注册工厂，不是完整 PBR 渲染器，也没有做大规模性能优化**。

## 2. 已完成模块与实测证据

| 模块 | 已完成内容 | 实测/留档证据 | 证据边界 |
| --- | --- | --- | --- |
| 服务端运行时与施工（t1 + t5 修复） | 48 个预注册标准方块（16 槽 × 整砖/半砖/楼梯）+ `studio_anchor` + `studio_void`；`DesignDef`/`DesignCodec`/`DesignSavedData`；命令 `define/definefile/list/place/placements/delete/place/remove`；设计 JSON 强制 `why` 与 PBR 三图；`place` 只写空气、全有或全无、不覆盖；每格 OBJECT 碰撞/选取形状（M1 修复）、清理核对 BE `designId`（L1）、服务端权威优先（L4） | 主工程 `compileJava` `BUILD SUCCESSFUL`；t1 真实专用服务器 RCON 冒烟 57/57 + 重启 35/35（`build/t1-smoke/smoke1-result.json`、`smoke2-result.json`）；t5 RCON 冒烟 80/80（含 M1 两格局部形状与 L1 外部 designId 保留）+ 重启 39/39（`build/t5-smoke/`） | 专用服务器 RCON 只验证服务端命令/方块/持久化，不含真实客户端画面或玩家输入链 |
| 高级交互程序 v1（t5） | `com.hzy.aidstudio.program` 纯 Java 沙盒 VM：31 操作码、8 事件（use/attack/step/leave/neighbor/redstone/timer/ui）、10 个内建动作、`ActionRegistry` 扩展点、严格 JSON 白名单解析；每实例变量/待发定时器/事务回滚；`ProgramSavedData`；`ProgramRuntime`/`ServerProgramHost`；命令 `program/programfile/programs/delprogram/bind/unbind/state/shape`（OP 2）；无任意 Java/JS/命令执行 | 纯 Java `ProgramEngineTest` **112/112**（`build/t5-core-selftest.out`）；真实 Forge RCON `smoke1` 80/80、重启 `smoke2` 39/39；t9 终端预设经真实 Java VM 校验 18/18（`build/t9-check/sample-check.out`）与真实服务器导入/红石通断实测 | 真实玩家 `use/attack/step/leave` 输入、Live 标题/音效/粒子呈现与 UI→服务端完整往返未在真实客户端验收；仅服务端/VM/协议路径 |
| 离线工具与文档样例（t3 + t9） | 零依赖 Node 18+ 工具：PNG/三图砖纹、材质/对象构造器、蓝图、预览、命令打印/显式桥接 stdin；五份教学样例 + 两份 `tools/presets/`（电脑终端程序、标准块简单交互）与生成器；增补/协议/使用文档 | 原 5 个测试文件 **35/35**；新增 `programs.test.mjs` **10/10**；合并 `npm test` **45/45**；`check-presets` 一致 2、`check-examples` 一致 7；文档本地链接检查覆盖 9 篇（t10 另含本文件与 UI_RUNTIME，见 §4） | 离线工具不连接服务器/不读存档；样例离线校验不等于服务端/实机验收；简单 `interaction` 校验仅在 `lib/design.mjs`，程序协议由 presets 生成器镜像校验并以服务端 `ProgramCodec` 为准 |
| 默认 16×16 客户端渲染（t2） | `ClientDesignStore`/`StudioRenderer`/`StudioGeometry`/`StandardShapes`：每套登记 albedo/normal/pbr 三张 16×16 动态贴图；标准三态按真实 BlockState 画、OBJECT 暴露面合并、缺定义紫黑棋盘格兜底；emissive 整材质全亮近似 | t2/审阅留档：主工程编译通过；几何独立校验记录（`docs/review-report.md` 引用 t4 独立几何 179,441 checks / 0 fails；t2 报告 245,261 checks / 0 fails） | 默认方块仍是原版 `RenderType`，**只有 albedo 实际影响着色**；normal/PBR 的粗糙度/金属度/AO/逐像素法线未参与；真实客户端视觉未实机验收 |
| 声明式界面运行时（t6） | `client/ui`：`StudioProgramScreen`、`UiParser`、`UiController`、`UiBindings`、`UiAnimation`、`UiLayout`、`HdTexturePainter`、`StudioUiRuntime`、`ClientUiData` 等；消费 `ProgramUiBus.Hooks`，渲染 `screens` 控件（label/button/input/progress/list/chart/image/panel）、主题、页签、只读数据绑定白名单、时间函数动画、本地固定动作 `ui:close/ui:page/ui:toggle/ui:set` 与 `Net.sendUiEvent`；`StudioUiRuntime.install()` 已挂在客户端 Setup | `UiRuntimeTest` 纯 JVM：**`SUMMARY pass=293 fail=0`**（t10 独立复跑，日志 `build/t10-check/ui-test.out`；说明见 [UI_RUNTIME.md](UI_RUNTIME.md) §10）；`compileJava`/`compileTestJava` 通过（t6 报告）；**t9 `computer_terminal.json` 的 `screens.main` 通过真实 `ProgramCodec` + `UiParser`/`UiController` 兼容测试**（10 控件、`scanline`/`pulse`、PING 与输入事件、`width/height` 长名别名）；成品 jar 含 `StudioProgramScreen.class`/`UiParser.class` | **未在真实 Forge 客户端带 GPU 启动目测**：Screen 绘制、鼠标/键盘实机输入、`HdTexturePainter` GLSL/GL 状态恢复与真实 t8 上传未验收；只有编译 + 纯 JVM 逻辑测试，不等于客户端截图/实机通过；t7 独立审阅待完成 |
| 独立高清纹理通道库（t8）及 UI 绑定 | `client/texture` 纹理数组协议（ALBEDO/NORMAL/PBR 独立 64/256/512/1024）、RAW/PNG zlib 分块、乱序/重复块、worker 解码、主线预算上传、LRU 显存预算、占位/自动替换、`MemoryTextureBackend`、`GlTextureArrayBackend`、`IndieTextureShaders`；t6 已接 `TextureChannelRuntime.tick()/onLogout()` 与 `HdTexturePainter`（`screens` 的 `image:"hd:<key>"` 直绘） | [texture-channel.md](texture-channel.md) 记录：主代码 27 个类、纯 CPU `TextureChannelCheck` **836 项断言通过**、`compileJava` 编译通过、基准数据；t6 在 `client/ui` 消费绑定；成品 jar 含相关类与 `UiParser.class` | **无真实 GPU 客户端验收**（GL 上传/着色器编译/绘制未在带 GPU 的 Forge 客户端实跑）；**无服务端高清流发送**（没有高清源存储/发送调度，`Net` 不发高清流）；**尚未接入 `ClientDesignStore` 默认方块渲染路径**（默认方块仍 16×16）；UI `hd:` 图片在无数据流时只能显示 t8 占位层或「HD图不可用」；HD painter 仅 albedo/AO/emissive 简化混合，**PBR 仍非完整着色** |
| 可分发构建产物 | 主代理用 ASCII buildDir init 脚本执行 `gradle build` 与 `reobfJar` 成功，并复制成品到 `aidstudio-forge/build/libs/aidstudio-0.1.0.jar` | **359,751 字节；265 条目；SHA-256 `EBE105FFDFEDECFA4984B223F8CDB87822AD8319EFE4C1FCF99B426F07482B12`**；t10 只读复核哈希/条目一致，包含 `META-INF/mods.toml`、`com/hzy/aidstudio/AIStudio.class`、`program/ProgramVm.class`、`client/ui/StudioProgramScreen.class`、`client/ui/UiParser.class`。生成方式：`GRADLE_USER_HOME=C:\Users\hzy\.gradle` + `aidstudio-ascii.init.gradle` 将 `buildDir` 指向 ASCII 临时目录后构建并复制 | 构建成功≠实机通过：**无真实 GPU 客户端游戏内验收，HD 通道未全接**；重新构建会改变哈希，以产物 sha256sum 为准 |
| 独立审阅 | t4 历史审阅报告保留不改写；M1/L1/L2/L3/L4 当前修复状态记录于增补 §6 | 增补 §6.1 表格；t5 RCON 实测 M1/L1 | **t7（高级交互/界面安全/PBR 必选约束）仍待独立复核**；本文件不代替 t7 结论 |

## 3. 原型限制（不可夸大的边界）

1. **固定注册，不是任意方块工厂**：只有 `aidstudio:m0…m15_{full,slab,stairs}`、`aidstudio:studio_anchor`、`aidstudio:studio_void` 这些预注册方块；`material_N` 仅 16 槽；`OBJECT` 的 id 只是世界存档定义名，不能新增任意 `mymod:xxx` 注册名；未安装本模组的原版客户端不保证可见动态贴图/几何。
2. **PBR 三图强制 ≠ 全量 PBR 着色**：`textures/normals/pbrs` 三张 16×16 RGBA 必填且等长（缺一即拒绝）；但默认方块渲染仍只有 albedo 参与原版 `RenderType` 着色；normal 不参与光照方程，roughness/metalness/AO 不改变原版着色，emissive 只整材质全亮近似；t8 UI painter 也只是 albedo/AO/emissive 简化混合。不要宣称“支持完整 PBR/光影”。
3. **t8 高清通道未全接**：库与客户端 UI 图片绑定存在，但**无服务端高清流发送、无 `ClientDesignStore`/默认方块渲染接入、无真实 GPU 客户端验收**；没有高清源数据时 `hd:` 图片只显示占位。默认方块表面仍是 16×16 动态贴图。
4. **t6 GUI 已实现逻辑，但未真实客户端验收**：293 项纯 JVM 断言与编译通过、t9 终端预设兼容；但未在真实 Forge 带 GPU 客户端起屏目测/截图/键鼠输入。已声明的实现限制（详见 [UI_RUNTIME.md](UI_RUNTIME.md) §9）：输入框仅单行、无 IME/粘贴/选区；数据源固定只读白名单（无实体/计分板扫描）；控件/动画数量与单屏 4096 字符上限；本地动作仅 `ui:close/ui:page/ui:toggle/ui:set` 固定前缀、无本地表达式；HD 图片 UI alpha 动画不生效、普通资源不应用动画 alpha/bright；窗口缩小字体不缩放、文字可能溢出；图表/列表功能有固定上限。
5. **施工只在主世界**：放置记录索引不分维度；非主世界 `place/remove` 被拒绝；无批量布局编辑器、无存档历史回滚；`place` 不覆盖任何已有方块/流体；`remove`/破坏保留外部替换格。
6. **性能未做大规模优化/压测**：每个 OBJECT 占用格（含占位）都有方块实体；标准/锚点 BE 带服务端 ticker（未绑定程序时快速返回）；程序实例/定时器/UI 高频刷新与 t8 显存 LRU 都只做了功能/局部测试，**没有大规模建造/多玩家/长时间压测或性能调优结论**；不要宣称“高性能/大规模可用”。
7. **程序动作与安全边界**：程序不执行任意 Java/JS/命令；动作仅白名单注册表（message/title/sound/particle/open_ui/refresh_ui/close_ui/place_own/set_own_block/launch_projectile）；place/set 仅限半径 2 内 MATERIAL 标准格；发射物仅 5 种白名单；粒子仅无附加参数类型；音效/粒子须已注册；无玩家的定时/红石/邻接事件下 `title/open_ui` 抛错回滚该 handler、`message` 静默跳过；每事件 512 步、栈 32、定时器 8/实例、嵌套 4 层；handler 事务仅回滚变量/定时器，已发出的外部副作用不撤销。
8. **验证层级**：专用服务器 RCON + 纯 Java VM/UI 断言 + 编译验证 ≠ 真实客户端实机验收。未实机验证项：真实客户端方块动态贴图/几何视觉、右键/左键/踩上/离开真实输入、音效/粒子/标题的客户端呈现、Screen 绘制/键鼠/`HdTexturePainter` GL 直绘、真实 t8 上传显示。
9. **独立复核状态**：t4 为历史审阅；t7 尚待完成，任何最终“通过/不通过”以 t7 结论为准。`review-report.md` 原文未改写，仅加历史提示。

## 4. 证据与复跑速查

**已留档/本次复核结果**

- 可分发 jar（主代理构建、t10 复核）：`aidstudio-forge/build/libs/aidstudio-0.1.0.jar` — 359,751 B / 265 条目 / SHA-256 `EBE105FFDFEDECFA4984B223F8CDB87822AD8319EFE4C1FCF99B426F07482B12`。
- 服务端基础 RCON：`build/t1-smoke/smoke1-result.json` 57/57、`smoke2-result.json` 35/35。
- 程序引擎/审阅修复：`build/t5-core-selftest.out` **112/112**；`build/t5-smoke/smoke1-result.json` **80/80**、`smoke2-result.json` **39/39**；`build/t9-check/sample-check.out` 18/18（终端样例）；t9 真实专用服务器导入/红石通断实测记录见任务回执。
- t6 纯 JVM UI：`build/t10-check/ui-test.out` **`SUMMARY pass=293 fail=0`**（t10 独立复跑；与 [UI_RUNTIME.md](UI_RUNTIME.md) §10 一致）。
- t8 库：`docs/texture-channel.md` §6 记录 836 项 CPU 断言与基准/编译结果（库级证据，不是 GPU 实机）。
- 离线工具（在 `aidstudio-forge/tools`）：原测试 35/35、presets 专项 10/10、合并 `npm test` 45/45；`check-presets` 一致 2、`check-examples` 一致 7。
- 文档链接（t10 复核）：`README.md`、`docs/*.md`（含本文件、`UI_RUNTIME.md`、增补、历史基线/审阅报告）、`tools/README.md`、`tools/presets/README.md` 共 **11 篇 132 条本地 Markdown 链接，0 缺失**。

> 注：`build/` 下结果与临时校验脚本为本地验证留档，可能随重构/重建被覆盖或不出现在发布包；`review-report.md` 为 t4 历史快照。

**最小复跑命令**

```powershell
# 离线工具（aidstudio-forge\tools）
npm test                        # 期望 tests 45 / pass 45 / fail 0
npm run check-presets --silent  # 一致：2 个程序/预设样例文件
npm run check-examples --silent # 一致：7 个蓝图/示例文件

# t6 纯 JVM UI 断言（aidstudio-forge 工作目录，JDK17；命令摘自 docs/UI_RUNTIME.md §10）
$out = "$env:TEMP\aidstudio-ui-pure"; New-Item -ItemType Directory -Force $out | Out-Null
$files = @('UiJson','UiModel','UiParser','UiBindings','UiDataSnapshot','UiAnimation','UiLayout','UiController' |
  ForEach-Object { "src/main/java/com/hzy/aidstudio/client/ui/$_.java" }) + 'src/test/java/com/hzy/aidstudio/client/ui/UiRuntimeTest.java'
& 'C:\mcdev\jdk-17.0.2\bin\javac.exe' -encoding UTF-8 -d $out @files
& 'C:\mcdev\jdk-17.0.2\bin\java.exe' -cp $out com.hzy.aidstudio.client.ui.UiRuntimeTest   # SUMMARY pass=293 fail=0
```

真实客户端（Forge 1.20.1 + 已安装成品 jar + 实际 GPU）的启动、进入世界、右键绑定方块打开界面、点击按钮/输入文本、HD 图片显示与截图验收**仍待进行**；在此之前请把 GUI/GL/高清视觉与真实玩家事件链视为“已实现但未实机验收”，并等待 t7 独立审阅结论。

## 5. 文档索引（当前口径）

| 文档 | 定位 |
| --- | --- |
| [FINAL_STATUS.md](FINAL_STATUS.md)（本文） | 最新汇总：已实现模块、证据、原型限制、构建产物、t7 待审阅状态 |
| [INTERACTION_AND_BOUNDARIES_ADDENDUM.md](INTERACTION_AND_BOUNDARIES_ADDENDUM.md) | 交互程序 v1 完整协议/操作码/动作/限制/命令/UI 协议、当前分层、PBR/HD/GUI 实现与未验收边界、t4 修复状态 |
| [UI_RUNTIME.md](UI_RUNTIME.md) | t6 声明式界面运行时（`client/ui`）实现、`screens` JSON/绑定/控件/动画、t8 客户端 UI 绑定、限制、293 项测试与手动验收步骤 |
| [texture-channel.md](texture-channel.md) | t8 高清通道库协议/API/CPU 测试/基准；其 §0 的整体集成提示以本文与增补的最新状态为准（客户端 UI 绑定已接、服务端流未接、无 GPU 验收） |
| [README.md](../README.md) / [tools/README.md](../tools/README.md) / [presets/README.md](../tools/presets/README.md) | 入口、最新增补/最终状态链接、工具与样例用法/边界 |
| [USAGE.md](USAGE.md) / [PROTOCOL.md](PROTOCOL.md) / [PERFORMANCE_AND_LIMITS.md](PERFORMANCE_AND_LIMITS.md) | t1–t3 历史基线（顶部有提示；交互/碰撞/界面状态以本文与增补为准） |
| [review-report.md](review-report.md) | t4 独立审阅历史快照（原文保留；M1/L1/L2/L3/L4 修复状态见增补 §6；t7 待完成） |

## 6. 最终复核与修复后重打包（主代理记录）

- t7 独立复核结论为通过（无 Blocker/High），原报告见 [final-review-report.md](final-review-report.md)。其中引用的 359,751 字节 jar 是修复前构建；其后修复了报告列出的低风险项。
- 交互步数预算改为每事件所有 handler 共用 512 步；UI 事件每玩家令牌桶限速、清理 ASCII 控制字符、日志转义；占位格右键映射至锚点程序；旧 OBJECT 的占位格偏移自动或命令迁移。对应 `ProgramHardeningTest` 28/28，旧 `ProgramEngineTest` 112/112，真实临时服务器两阶段回归 80/80、39/39。
- UI 绘制保存并恢复 program/VAO/array buffer/活动纹理/数组绑定/深度、混合、剔除及四因子 blendFunc，`GlStateGuardTest` 41/41。高清通道的 GL 常量改为直接引用 LWJGL 符号；`GL_TEXTURE_BINDING_2D_ARRAY` 修为 `GL30` 的 `0x8C1D`，`GlConstantsCheck` 57/57，纹理通道 `TextureChannelCheck` 836/836 重跑通过。
- **修复后最终 jar**：`build/libs/aidstudio-0.1.0.jar`，372,173 字节，273 条目，CRC 全通过，SHA-256 `2F92784A42C6286B9E5B1BECEDAAE030C17C15C8288356452E22F5F82949FFF8`。Gradle 8.14 + JDK17 的完整 `build`（含 `reobfJar`）成功；2 条既有弃用警告不阻断。
- 仍未改变的关键边界：没有真实 GPU 客户端截图/键鼠/动态贴图视觉验收；高清通道库有客户端 UI 绑定与占位降级，但服务端高清流发送、默认方块渲染接入未完成；默认方块只实际采样 albedo，完整 PBR 光照未完成；大规模性能和真实网络压测未做。因此交付定位是**已验证源码、服务端与构建的 0.1 原型**，不是完整体积 PBR 或全自动城市施工成品。
