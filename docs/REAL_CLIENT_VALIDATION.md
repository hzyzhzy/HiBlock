# 真实 Forge 客户端全链路验收记录（v0.2.0）

> 汇总口径见 [FINAL_STATUS.md](FINAL_STATUS.md)；独立复核 [v0.2-review.md](v0.2-review.md)（通过 Pass，无 Blocker/High；对象为 08:04 F977… jar 快照）；渲染实现/近似公式见 [HD_BLOCK_RENDERING.md](HD_BLOCK_RENDERING.md)；服务端 HD 存储/队列/协议见 [HD_STREAM_SERVER.md](HD_STREAM_SERVER.md)；隔离夹具/人工清单见 [FULLCHAIN_TESTING.md](FULLCHAIN_TESTING.md)；客户端通道/桥契约见 [texture-channel.md](texture-channel.md)。
>
> **范围**：本记录是**隔离开发实例上的真实 GPU 探针小场景验收**，不是大规模性能基准或完整 PBR 认证。截图、日志、VM 状态与崩溃现场均为工作区 `verify/out/fullchain/` 下的验证产物（重跑夹具/客户端可能覆盖；不属于源码必需内容）。

环境：Windows 11、NVIDIA GeForce 独立显卡、Forge 1.20.1-47.4.15、JDK 17。只用隔离本地开发实例，客户端回环连接 `127.0.0.1:25565`，未连接联机生产服、未改用户实际 `.minecraft`。DSH MC 测试探针提供 `/connect`、真实鼠标/键盘输入、状态查询和截图；探针客户端窗口 854×480（隐藏窗口）。

> **构建/实机时间线（独立复核 L-V2.1，如实保留）**：本记录中的实机运行日志（07:34–08:07）来自 07:30 的含临时阶段诊断日志构建；08:04:14 的当前 F977 成品是在同一上传逻辑上**仅移除诊断日志后重打包**（v0.2 复核已在 jar 字节码确认 direct buffer / pixel-store 修复与诊断字符串移除），但**该 08:04 jar 本体没有被再次加载进客户端实机运行**。因此发布/重打最终 jar 后仍需做一次短实机冒烟并归档新日志；本文不把 08:04 打包后的再次实机验证列为已完成。

## 实机发现并修复的问题

两次实机崩溃现场：[hs_err_pid40664.log](../verify/out/fullchain/client-run/hs_err_pid40664.log)（06:32）与 [hs_err_pid49060.log](../verify/out/fullchain/client-run/hs_err_pid49060.log)（06:34），均为 `nvoglv64.dll` 访问冲突，栈在 `GlTextureArrayBackend.upload → GL12.glTexSubImage3D`。通过 direct buffer/阶段日志定位到两个独立根因并依次修复：

1. **堆视图直接交给 LWJGL 原生上传**：首次进世界 JVM 原生崩溃（`nvoglv64.dll` 访问冲突，栈 `GlTextureArrayBackend.upload → GL12.glTexSubImage3D`）。根因是把 `ByteBuffer.wrap(byte[])` 的堆缓冲视图传给 LWJGL。修复：`MemoryUtil.memAlloc(length)` 显式 direct buffer，填入切片后上传，`finally` 中 `memFree`。
2. **Minecraft 遗留的像素存储状态**：修复 direct buffer 后仍在首次 1024×1024 上传时崩溃。加入临时阶段日志后确认 16×16 占位各层已成功、1024×1024 页分配成功，崩溃只发生在第一片 1024×64 上传；日志读出 Minecraft 遗留的像素存储状态 `GL_UNPACK_SKIP_ROWS=21`，导致驱动按错误步长读取源内存。修复：上传前显式设置 `UNPACK_ALIGNMENT=4, ROW_LENGTH=0, SKIP_PIXELS=0, SKIP_ROWS=0, IMAGE_HEIGHT=0, SKIP_IMAGES=0`，上传后恢复原值，同时保持纹理绑定恢复与 direct buffer 释放。诊断逐层日志已从最终生产代码移除；带阶段日志的副本见 [real-client-aidstudio.log](../verify/out/fullchain/manual/real-client-aidstudio.log)。
3. 修复后同一实机路径不再崩溃。世界加载初期出现短暂约 10 FPS，随后稳定 **58–60 FPS（854×480 探针客户端）**；这不是大数据量性能基准，不能外推到高分辨率/大规模场景。

## 已真实验证的链路

- **服务端高清源**：v0.2 实机使用 **64/256/512/1024** 四档（三图 albedo/normal/pbr 必选，支持不同通道混合尺寸）；隔离临时服 RCON 应用并加载（[FULLCHAIN_TESTING.md](FULLCHAIN_TESTING.md) 27/27，持久化 5 个 HD 源）。**后续源码 t21 新规则**：默认材质仍 16×16；HD 仅按需 opt-in，允许 **17–1024 任意整数方形边长**（含非 2 次幂/奇数，各通道独立），协议仍 `"1"`（0.2 未发布，wire 字段不变、chunk 不再要求行对齐）；服务端 `HdSourceStore` 复用 `TextureProtocol.isAllowedSize` 自动接受新范围，t20 已更新其错误文案/注释与 `HdStreamTest` 75/75 / RCON 38/38（32/100/384/混合成功，16/0/1025/2048 拒绝）。**新任意尺寸与子行上传目前只有纯 Java/工具/服务端 RCON 验证，没有真实 GPU 实机证据**；设备/驱动/NPOT 子行上传需在最终重打后用 48/100/384/777 各做一次 hdput→显示冒烟。
- **`aidstudio:texture` v1 通道**：发送、协议版本握手、客户端主线程入队、后台解码、按片上传。最终日志 [real-client-latest.log](../verify/out/fullchain/manual/real-client-latest.log) 与诊断日志 [real-client-aidstudio.log](../verify/out/fullchain/manual/real-client-aidstudio.log) 均含 **90 条 `upload-ok`**（16×16 占位各层、1024×1024 页的 64 行切片、后续 256/512 源等）；日志未出现 `HD draw failed`、`shader compile failed` 或持续 `fallback to 16x16`。
- **默认方块统一 shader 实际编译并激活**：日志出现 `[aidstudio][hd-block] unified shader ready program=15`；`HD active key=material_0 rev=1 gen=1`、`HD active key=lake_arch_screen#0 rev=1 gen=2`、`HD active key=lake_arch_screen#1 rev=1 gen=3`。albedo/normal/PBR 独立 `GL_TEXTURE_2D_ARRAY` 页（每通道可不同分辨率），不经过默认方块图集；标准整砖/半砖/楼梯与 OBJECT 均在统一 shader 下实际绘制。
- **真实截图（854×480）**：
  - [hd-forms-south.png](../verify/out/fullchain/manual/hd-forms-south.png)：白天同屏看到烟熏陶土高清整砖、底半砖、直楼梯、多格拱窗（`lake_arch_screen` 两套材质）与红石块；景深、透视和轮廓来自真实 Forge 客户端帧缓冲。另见 [hd-showcase-angle.png](../verify/out/fullchain/manual/hd-showcase-angle.png)、[hd-standard-front.png](../verify/out/fullchain/manual/hd-standard-front.png)、[hd-three-forms.png](../verify/out/fullchain/manual/hd-three-forms.png)、[hd-forms-day.png](../verify/out/fullchain/manual/hd-forms-day.png)。
  - 界面：[ui-probe-open3.png](../verify/out/fullchain/manual/ui-probe-open3.png) 显示独立高清材质图（`hd:material_0` 等）、状态文字、PING 按钮、输入框与主题面板；[ui-after-ping.png](../verify/out/fullchain/manual/ui-after-ping.png)、[ui-after-input.png](../verify/out/fullchain/manual/ui-after-input.png) 为点击与输入后截图。截图是近似 PBR 光照结果，不冒称完整物理渲染。
- **程序界面/VM 真实往返**：真实右键对象锚点后探针 `status.screen=StudioProgramScreen`；探针真实 `/ui/click` 点 PING 后界面出现 `ping`/`1`，隔离服 RCON `aidstudio state 4 -60 6` 显示 `ping=1`；真实点输入框并发送键盘 ENTER 后界面显示 `set_status`/`1`，服务端进入 `last_ui_action=set_status`；ESC 经探针成功关闭界面并回到世界。
- **最新 VM 状态留档**（[real-client-state.txt](../verify/out/fullchain/manual/real-client-state.txt)）：`实例 4 -60 6（lake_arch_screen）程序 hd_showcase r1`，`vars: power = 0, powered = offline, ticks = 803, ping = 1, status = 状态输入, heartbeat_token = 804, refresh_token = 0, last_ui_action = set_status, boots = 1`，`timers (1/8): #804 in 13t tag=heartbeat`。这证明真实输入事件更新程序状态的同时 20t 定时心跳仍由 VM 调度（早先记录的 `ticks=176, heartbeat_token=177` 是同一实机过程的较早快照）。

## 输入字符与界面限制

- `input` 为**单行**文本：`maxlen` 为 **1–160 个码点**（默认 32）；初始绑定/值/文本均截到 `maxlen`。客户端发送前 `action` 检查 ≤24 字符、`value` 截到 **160 字符**；服务端随后去除 ASCII 控制字符（`<0x20`、`0x7F`）并再次检查 `control≤48/action≤24/value≤160`。界面状态快照每值 ≤160、变量 ≤32；代码点/控制字符限制见 [UI_RUNTIME.md](UI_RUNTIME.md) 与 [INTERACTION_AND_BOUNDARIES_ADDENDUM.md](INTERACTION_AND_BOUNDARIES_ADDENDUM.md)。
- **不支持 IME、系统剪贴板粘贴与鼠标选区**；真实键盘字母注入探针只接受部分键名，本次输入提交验证到了初始文本（如 `状态输入`）加 ENTER；没有宣称所有 Unicode 字符/IME/长文本边界都已实测。ESC 关闭界面已验证。
- `hd:` 图片/HD 源 key 另有格式限制：协议/`hdput` 接受 `[A-Za-z0-9_.:/#-]{1,96}`，拒绝以 `.` 或 `/` 开头、包含 `..`；`hdput` 的文件参数为服务端 `<world>/aidstudio/hd/` 下纯文件名、≤64 字符小写 `.png`（详见 [HD_STREAM_SERVER.md](HD_STREAM_SERVER.md)）。普通方块默认材质键为 `material_N`，OBJECT 为 `designId#i`（0-based）。

## 仍有限制

- **PBR 是近似**：世界 shader 真实采样 albedo/normal/PBR 三通道，normal 经固定切线基进入 N·L 与高光，AO/roughness/metalness/emissive 近似参与；但固定世界光方向 `normalize(0.35,0.85,0.45)` 与固定半角向量、无阴影/环境反射/能量守恒 BRDF/真实 lightmap/昼夜/色调映射，半透明仍写深度且未排序，切线基 +G 约定需按素材核对；**不是完整 PBR**。UI `hd:` 图片仍用独立 `HdTexturePainter`（albedo/AO/emissive 简化混合），不是世界 shader 的完整公式。未验证 Oculus/Embeddium 等外置光影/渲染模组兼容。
- **规模/性能未压测**：当前只有 854×480 探针窗口小场景 58–60 FPS 的观察；未做大规模方块数量、全屏高分辨率、多玩家、长时间运行、普通显示模式下默认 BER 或逐帧顶点重建/上传成本基准。t19 的性能优化与重打后的最终数字以主代理/后续报告为准，本文不外推。
- **显存口径与逻辑/物理差异**：64 MiB 服务端估算与 96 MiB 客户端预算都是**逻辑 RGBA8 层字节**；GL 数组页按 8 层整页分配，单个 1024² 三通道 key 逻辑约 12 MiB、物理可达约 96 MiB（`physicalBytes()` 才反映真实分配），大尺寸时实际可驻留材质数少于逻辑预算直觉；无 mipmap（远处/小面可能闪烁/摩尔纹），半透明 HD 表面写深度且未按面排序。
- **队列/传入限制**：每玩家待发流上限 32，登录/重同步只排前 32 个源，>32 的后续 key 不会自动发送（建议单会话 ≤32 key）；服务端编码/PNG 校验/写盘同步在服务端线程，`hdremove`/Reload 会 Reset 并重发全部剩余源；多玩家/长时间/高并发未压测。PNG 推荐 8-bit RGBA/RGB 非隔行（工具生成即如此），ImageIO 可能接受更广变体但客户端解码子集未逐一声明。
- 画面验收使用探针分辨率 854×480、隐藏窗口，不等同于全屏高分辨率或压力测试。
- `hd:` UI 图已经显示；输入字符/IME 限制见上，未宣称全部输入法均已测。
- **独立复核已通过**：[v0.2-review.md](v0.2-review.md) 结论通过（Pass，无 Blocker/High），核对 08:04 F977 jar、两次崩溃修复字节码及本记录截图/日志/VM 状态真实一致；其列出的 Low/Info 边界（08:04 重打包未再加载实机、FPS 观察无采样、>32 源截断、逻辑/物理显存差异、PNG 推荐格式、旧专题文档横幅）已同步到 FINAL_STATUS/相关文档；t19/t21 后续改动与最终重打不在该报告快照内。v0.1 的 t7 报告保留为历史，不改写。

## 最终成品 0.2.0 短实机复验

- 最终产品命名为 **HiBlock** 后的成品 `aidstudio-forge/build/libs/HiBlock-0.2.0.jar`：452,057 字节、305 条目、CRC 全通过，SHA-256 `3B0745D1B51640A6E4796F52968011F954C60401AF79381E7FAF98357FEEB0AE`。与实机短冒烟所用 BC296D… 代码一致，仅显示名/归档名后重打；技术 modId 保留 `aidstudio`。含 `HdGeometryCache`、任意17–1024整数尺寸、修正后的标准字符串命令参数。默认仍是16×16，只有 AI 判断确需更大时才升分辨率；实机实测选非二次幂 **100×100**。
- 新发现并修复的登录问题：此前把 `HdKeyArgument` 作为未注册的自定义 Brigadier 参数序列化到客户端指令树，服务端在玩家进世界时抛 `Unrecognized argument type … HdKeyArgument` / `Invalid player data`。最终改为标准 `StringArgumentType`＋原有 key 校验；修复后在全新干净隔离世界真实登录成功。旧世界因先前为抓原生崩溃而强制终止不再用于验收，保留为 `world-*-backup` 取证。
- 新世界通过真实 RCON `definefile material_0` 定义默认16×16三图烟熏陶土，再 `hdput material_0` 上传 **100×100 albedo/normal/pbr**。三图由最终工具 `--size 100 --weathering 0.6 --seed 42` 生成，解码校验通过（42,075 B）；服务端回执估算显存0.11 MiB/64 MiB。随后放置整砖、底半砖、楼梯。
- 最终真实客户端进入世界，日志 `unified shader ready program=15`、`HD active key=material_0 rev=1 gen=1`，无 aidstudio WARN/ERROR；探针状态约 **59–60 FPS、inWorld=true**（854×480隐藏窗口，非压力基准）。截图 `verify/out/fullchain/manual/final-smoke-npot100.png` 显示同一高清做旧纹理的整砖/底半砖/楼梯，可见砖面磨损色差，证明任意尺寸主通道、上传成功与三形态真实映射。对应 `final-smoke-client-aidstudio.txt`、`final-smoke-status.txt`。
- 该短复验验证最终包载入、非二次幂分辨率、随机做旧三图、标准三形态与缓存路径可运行；未宣称大数量满载压测。t19 纯 CPU 对照中1500标准方块稳态顶点构建/上传从约1.05 ms/帧、3.9 MB/帧降为0.017 ms/帧、0上传，不能当作真实 FPS 增益。之前 08:04 F977… 的审阅是历史快照，不替代对最终包的当前验证；本记录为最终包的实测补充。
