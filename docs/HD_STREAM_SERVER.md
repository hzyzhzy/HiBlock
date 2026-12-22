# 服务端高清源存储与分块发送（v0.2，t14）

> **v0.2 最新状态（2026-12-22，先读；取代下文“未实机”旧结论）**：服务端存储/命令、独立 `aidstudio:texture` v1 通道（`HdNet` Reset/Header/Chunk）、`TextureStreamEncoder` 编码与每玩家 `HdSendQueue` 队列均已完成，并经纯 Java、真实 Forge 1.20.1 专用服务器 RCON 与**真实 GPU 探针客户端小场景**验证：客户端 `TextureNetworkBridge.header/chunk/reset` → 异步解码/上传 → 默认方块统一 shader/UI HD 图显示，真实日志 90 条 `upload-ok`、`unified shader ready program=15`、三条 `HD active` 与截图/VM 状态见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)；两次实机崩溃修复见该记录。最终口径 [FINAL_STATUS.md](FINAL_STATUS.md)，v0.2 独立复核 [v0.2-review.md](v0.2-review.md) 通过（Pass）。**实际 GPU 实机仅旧四档 64/256/512/1024 小场景；t21 新规则（默认16×16、HD opt-in 允许 17–1024 任意整数方形含非2次幂，三通道独立）已由服务端 `HdSourceStore` 复用 `TextureProtocol.isAllowedSize` 自动接受，t20 已把其错误文案/注释改为 17..1024；新任意尺寸仅纯 Java/工具/专用服务器 RCON 验证，未实机 GPU**（建议重打后用 48/100/384/777 做 hdput→显示冒烟）。`aidstudio:texture` protocol 仍 `"1"`（0.2 未发布，wire 字段不变、size 仍 i32；语义扩展、chunk 线性切块不再要求行对齐）；两端须同新版本。
>
> 相关：[texture-channel.md](texture-channel.md)（t8 协议/客户端通道/桥契约 §5.4）、[FINAL_STATUS.md](FINAL_STATUS.md)。

## 1. 功能范围

- 每个高清 key 强制三张 PNG：albedo/normal/pbr；放到**服务端世界目录 `<world>/aidstudio/hd/`**（例如测试世界 `run/world/aidstudio/hd/`）。
- 三通道尺寸各自独立；**当前规则（t21）：默认材质 16×16，HD 仅按需 opt-in，边长允许 17–1024 任意整数正方形（含非 2 次幂/奇数 48/100/384/777 等），16 及以下不进入 HD、仍走默认 16×16**；v0.2 实机验证的 F977 成品只接受旧 64/256/512/1024 四档（例如 albedo 256 + normal 512 + pbr 1024）。不支持非正方形；HD 上限 1024。
- 通过命令校验 PNG、文件名/路径、显存估算并持久化；**不读取任何客户端路径**，不把高清数据塞进 `DesignS2C` 或 `aidstudio:main`。
- 用 `TextureSource.builder(...).png(...)` + `TextureStreamEncoder.encode(...)` 生成完整协议的 header/分块；按玩家队列限速发送。
- 新 revision 替换：`hdput` 对同 key revision 自增，向在线玩家发送完整新流并替换尚未完成的旧流；玩家重登重发当前全部源；断线清理该玩家队列。
- `hdremove` 删除源、清掉队列中该 key 并广播 Reset 后重发剩余源（使用新的 transferId）。

## 2. 命令（权限等级 2，服务端执行）

| 命令 | 说明 |
| --- | --- |
| `/aidstudio hdput <key> <albedoFile> <normalFile> <pbrFile>` | 校验并把三张 PNG 保存为新 revision；三张全过才写入，任何失败不改变 manifest/不增 revision |
| `/aidstudio hdlist` | 列出每个 key 的 revision、三通道尺寸、PNG 字节数、估算显存与总估算/64.00 MiB 上限 |
| `/aidstudio hdremove <key>` | 删除该 key 的清单条目与托管文件，并通知在线客户端重置+重发剩余源 |

### 2.1 key 规则与约定

- 协议/存储接受 `[A-Za-z0-9_.:/#-]{1,96}`，且**不能以 `.` 或 `/` 开头、不能包含 `..`**（即使托管路径用 SHA-256 映射，也先拒绝这类 key）。
- 推荐命名（与 t16 约定）：
  - 标准材质槽：`material_0` … `material_15`；
  - OBJECT 多材质：`designId#i`，`i` 为 0-based 材质索引（`cells` 中 `i+1` / `textures[i]`）；
  - 其他例如 UI HD key `blocks/clay`。
- key 参数用自定义 `HdKeyArgument` 读取到空白为止，因此 `#`、`:`、`/` 无需引号（`/aidstudio hdput desk_3#0 ...` 可直接输入）。

### 2.2 输入文件名与路径规则

- `<albedoFile>`/`<normalFile>`/`<pbrFile>` 必须是**纯文件名**，位于服务端 `<world>/aidstudio/hd/` 下：
  - 正则 `[A-Za-z0-9_-][A-Za-z0-9_.-]{0,59}\.png`（首字符非点，总长 ≤64，大小写敏感、必须以小写 `.png` 结尾）；
  - 不接受 `/`、`\`、`..`、绝对路径、子目录或符号链接；文件必须是该目录下普通文件（`NOFOLLOW_LINKS`）。
  - Brigadier 的文件参数是 `word`，命令行带 `/` 的路径会在解析阶段被拒；即使绕过解析，`HdSourceStore` 仍做上述校验。
- 原始输入文件保留不动；成功后复制到服务端内部托管目录（见 §3）。

### 2.3 PNG 与显存校验

对三张文件分别检查（全部通过才继续写盘）：

1. 文件存在、非符号链接、字节数 `1..8,388,608`（8 MiB，协议 `MAX_PNG_PAYLOAD_BYTES`）。
2. PNG 严格结构：8 字节签名；逐块长度边界、**CRC32 校验**；第一块必须是 13 字节 IHDR；IEND 必须为空块且就是文件末尾（禁止尾随字节、截断或坏 CRC）。
3. IHDR 宽度=高度且 `TextureProtocol.isAllowedSize(width)`（当前源码：**17..1024 任意整数**；旧 F977 jar：仅 64/256/512/1024）；再用 `ImageIO.read` 完整解码并核对解码尺寸与 IHDR 一致。推荐 8-bit RGBA/RGB 非隔行 PNG（工具生成即如此；ImageIO 可能接受其它变体，客户端解码子集未逐一声明）。16×16 及以下不走 HD 通道（默认材质路径）。
4. 估算显存（RGBA8 解码后）：每通道 `size² × 4` 字节（通用公式，不假设 2 次幂）；单 key 为三通道之和（三张 1024 → 12 MiB；旧示例 256/512/1024 → 5.25 MiB；100×3 → 120,000 B；384×3 → 1,769,472 B）。
5. **全局估算上限 `64 MiB`**（`HdSourceStore.MAX_TOTAL_VRAM_BYTES`）；重放同 key 时先扣除该 key 的旧估算再加新值；超限拒绝并提示先 `hdremove`。

### 2.4 成功/失败输出（RCON 同样生效）

- 成功：`已保存高清源 <key> r<rev>：albedo=<n>px normal=<n>px pbr=<n>px，估算显存 <x> MiB，全局 <used>/64.00 MiB；在线客户端将收到完整新 revision 流`
- 失败：`高清源保存失败：<原因>`（例如 `找不到服务端高清源文件：…`、`… PNG 块 CRC 校验失败（IDAT）`、当前源码尺寸越界：`… PNG 尺寸须为 17..1024 的整数正方形（默认 16×16 走默认材质路径，不进入 HD 通道），实际 16x16`（t20 已更新 `HdSourceStore` 文案；旧 F977 成品文字仍为旧四档）、`高清源总显存估算超限：已有其他 60.00 MiB + 本次 12.00 MiB > 上限 64.00 MiB；请先 /aidstudio hdremove 不用的 key`）
- `hdlist` 空表：以 `尚无高清源。` 开头并提示把 albedo/normal/pbr 三张正方形 PNG 放到服务端 `<world>/aidstudio/hd/` 后执行 `/aidstudio hdput <key> <albedoFile> <normalFile> <pbrFile>`（当前源码/旧成品的该提示句仍印旧四档尺寸；功能校验以 `HdSourceStore`/`TextureProtocol.isAllowedSize` 为准，属后续小文案修正）
- `hdlist` 每条：`<key> r<rev> · albedo <n>px · normal <n>px · pbr <n>px · PNG <a>/<n>/<p> B · 估算 <x> MiB`，首行含数量与 `估算显存 used/64.00 MiB`
- `hdremove` 成功：`已删除高清源 <key>；已通知在线客户端重置并重发剩余高清源`（不存在：`未找到高清源：<key>`）。

## 3. 持久化布局（`<world>/aidstudio/hd/`）

```text
<world>/aidstudio/hd/
  albedo64.png …                  # 管理员放入的输入 PNG（保持不动）
  manifest.json                   # 版本/条目元数据
  sources/
    <sha256(key)>/r<revision>/
      albedo.png
      normal.png
      pbr.png
```

- `manifest.json`：`{"version":1,"sources":[{"key","revision","albedoSize","normalSize","pbrSize","albedoBytes","normalBytes","pbrBytes","vramBytes"}]}`；写入用临时文件 + 原子替换（不支持原子移动则回退普通替换）。
- `key` 只用于清单与协议；目录名取 `sha256(UTF-8 key)` 十六进制，避免 `#`、`/`、`:` 等文件系统语义。
- 写入顺序：校验全部输入 → 写新 `r<rev>` 三个文件（临时文件原子替换）→ 更新内存条目并保存 manifest；manifest 失败则回滚内存并清理新目录。成功后删除旧 revision 目录。manifest 读取时检查 key/尺寸/字节数/文件存在与大小；损坏则记 WARN 并以空清单启动（不静默删除未知文件）。
- `HdSourceStore.loadSource(entry)` 重新读取托管 PNG（校验字节数），用 `TextureSource.builder(key, revision).chunkRawBytes(65536).png(ALBEDO,...).png(NORMAL,...).png(PBR,...).build()` 构建发送源。

## 4. 网络协议与客户端桥

- **独立 S2C channel**：`aidstudio:texture`，协议版本 `"1"`（`HdNet`，在 `AIStudio` 构造器与 `Net.register()` 一起注册）。不修改 `aidstudio:main` 的 `PROTOCOL="1"`，`DesignS2C` 不包含高清。
- 三条 S2C 消息：
  - `ResetS2C`：空载荷；
  - `HeaderS2C(byte[] body)`：`TextureStreamCodec.encodeHeader(header)` 的**原始包体**（无 `frame()` 前缀）；
  - `ChunkS2C(byte[] body)`：`TextureStreamCodec.encodeChunk(packet)` 的原始包体（无 `frame()` 前缀）。
- 长度校验：发送前校验 header `1..512` 字节（`TextureProtocol.MAX_HEADER_BYTES`）、chunk `1..263200` 字节（`MAX_CHUNK_FRAME_BYTES`）；`FriendlyByteBuf.writeByteArray` 前再次检查；接收端 `readByteArray(max)` 后再次检查非空/不超限。编码由 `TextureStreamEncoder.encode(source, transferId)` 默认 zlib level 6、默认 `chunkRawBytes=65536` 完成。
- 客户端 handler 在 `ctx.get().enqueueWork(...)` 里通过 `DistExecutor.unsafeRunWhenOn(Dist.CLIENT, ...)` 调用 `com.hzy.aidstudio.client.texture.TextureNetworkBridge`（t15 已落盘）：
  - `boolean header(byte[] body)`（忽略返回值；不抛，失败返回 false）
  - `boolean chunk(byte[] body)`
  - `void reset()`
- `reset()` 语义（t15 确认）：取消当前全部未完成传输、释放全部驻留层、清空状态表/淘汰记录/transfer 终态历史，保留通道实例、占位层与累计计数；通道未创建时为 no-op。之后可接收新的 header（会懒创建/使用通道并上传占位）。
- 服务端发送流程：玩家登录/`/reload` 的 `OnDatapackSyncEvent` 里，先 `Net.syncTo` + `Net.syncProgramsTo`（16×16 与程序界面），再 `HdStreamService.onPlayerSync` 排队 **Reset → 每个源完整 header+chunks**；登录队列延迟 **20 ticks**（1s）才开始发，避免与登录同步/其他包抢 tick。

## 5. 每玩家队列与发送时机（`HdSendQueue` / `HdStreamService`）

- 每个玩家独立队列/游标，但同一次广播共享不可变 `EncodedStream`（同一份字节数组，按玩家独立进度）；`transferId` 全局单调递增且每次编码新生成（重登、重发、`hdput` 新 revision 都使用新 id）。
- **每 tick 每玩家预算**：最多 **2 个 chunk** 且最多 **384 KiB 包体字节**（`MAX_CHUNKS_PER_TICK=2`、`MAX_BYTES_PER_TICK=384*1024`；header 也计入字节预算，header 总在对应 chunks 之前发；单个 chunk 最大 263200 字节 + header ≤512，因此不会卡死）。每 tick 从队首流继续发送，流完成后才进入下一条；同一 tick 内可跨到下一个流，但总 chunk/字节预算不超。
- **登录/重同步**：`startSession(playerId, nowTick, 20, streams)`：新队列 `resetPending=true`、`readyAtTick=nowTick+20`、各源按 `store.entries()` 顺序；期间任何 `hdput` 会替换同名 key 的待发流并保留 reset/延迟；到点先发 Reset，再按预算发各流。
- **新 revision 替换**：`hdput` 后对每个在线玩家 `queueStream`：移除该玩家队列中**同 key** 的未完成游标（含已发 header/部分 chunks 的当前流，剩余旧块不再发送），加入新完整流；其他 key 不动；新 header 带新 revision/transferId，客户端 t8 收到同 key 新头会取消旧未完成传输并接收完整新版。在线玩家不在任何队列时创建即时队列（`resetPending=false`）直接发送。
- **玩家重登**：`OnDatapackSyncEvent` 再次触发 `onPlayerSync`，重建 Reset+全部当前源并给 20 ticks 错峰；即使上一次会话状态残留也会先清客户端会话。
- **断线/异常**：`PlayerLoggedOutEvent` 调 `HdStreamService.onPlayerLogout` 立即从队列移除该玩家；tick 时若 online 列表找不到玩家或发送抛异常（`Sink` 出错）则移除该玩家队列；不影响其他玩家。停服清理队列、缓存、transferId 计数与 store 缓存。
- **`hdremove`**：删除后对在线玩家重建会话（Reset，`readyAtTick=now`）并把删除后剩余所有源用新 transferId 重新发送（无需单 key forget 消息；t15 的 `forget` 为可选优化）。
- **队列上限**：每玩家待发流上限 32（`MAX_PENDING_STREAMS`）；超限时 `replaceKey` 丢最旧一条并继续；登录构建列表超过 32 时截断尾部（目前原型限制，正常源数量远小于 32）。编码失败/源文件损坏只记 WARN 并跳过该源，不中断其他源。
- **编码线程**：目前 `TextureSource` 读取与 zlib 分块编码在**服务端线程**的入队时同步执行（登录/重载/`hdput` 广播）；每 tick 只做队列发送。大源很多时可能造成一次性编码卡顿，原型未做异步编码线程池/背压队列，见 §7。

## 6. 验证证据（2026-12-22 t14 基线 + t20 新规则更新）

- 主工程编译：`gradle compileJava compileTestJava --offline` → `BUILD SUCCESSFUL`（t20 更新后 30s；含 t15 `TextureNetworkBridge`、t21 新尺寸协议）。
- 纯 Java `HdStreamTest`（独立 javac/java，日志 `aidstudio-forge/build/t20-test/hd-stream-test.out`，t14 旧四档基线 `build/t14-test/hd-stream-test.out`）：**75/75 PASS（t20 更新后）** / 原 65/65。覆盖：
  - PNG 严格校验（坏 CRC/尾随字节/非 PNG/8MiB 上限/非正方形；**t20 边界：16×16、0×0、1025×1025、2048×2048 拒绝**）、文件名与 key 拒绝（遍历/绝对/非法字符）、三通道独立、**t21 新规则 32×32、100×100、384×384 与混合 100/32/384 接受及通用显存公式/持久化/TextureSource 构建**、旧 64/256/512/1024 与全局 64 MiB 估算（5×12 MiB 可存、第 6 个拒绝）、同 key 替换不双计、manifest 重载、旧 revision 清理、remove 持久化；
  - `TextureStreamEncoder` 编码→`TextureStreamCodec.decodeHeader/decodeChunk`→`TextureDecoder.inflateInto` 还原的 PNG 字节与原文件逐字节相等（ALBEDO→NORMAL→PBR 顺序）；
  - `HdSendQueue` 登录 20 tick 延迟、Reset 先发、每 tick 最多 2 chunks、384 KiB 字节预算（两个最大 chunk 分两 tick）、同 key 替换保留其他 key、断线 null sink/异常清理、待发上限 32、手动 `startSession` 替换。
- 真实 Forge 1.20.1 专用服务器 RCON（**t20 更新后 `aidstudio-forge/build/t20-test/hd-rcon-new-range.out`：38/38 PASS**；t14 旧四档基线 `build/t14-test/hd-rcon.out` 29/29）：覆盖空 `hdlist`、`hdput` 64/256/512/1024 与独立尺寸、带 `#`/`/` key、同 key r1→r2、缺文件/非法key/路径遍历文件名/非PNG/坏CRC/尾随字节/超8MiB拒绝、**16×16/0×0/1025×1025/2048×2048 拒绝、32×32/100×100/384×384/混合 100/32/384 成功（hdlist 尺寸/显存与清理）**、失败不增 revision、`hdremove` 不存在/成功、5×1024源=60 MiB与第6个超限、替换已存在 key 仍 60 MiB、清理后空表。
- RCON 文件系统核对：manifest 记录 `albedoSize 256 / normalSize 512 / pbrSize 1024`、`vramBytes 5505024`；`sources/<sha256(key)>/r2/{albedo,normal,pbr}.png` 字节数与输入一致；r1 目录删除；`hdremove` 后 manifest `sources: []` 且托管目录无文件。
- 回归：现有 `build/t5-smoke/smoke1.mjs` 在含 HdNet 注册的服务器上 **80/80 PASS**（`build/t14-test/smoke1-regression.out`）；登录/同步没有真实玩家，未实测登录计时与网络发包含客户端。

## 7. 原型边界与未验收项（v0.2 更新）

- **真实 GPU 已验证旧四档/小场景**：`HdNet` 收包→`TextureNetworkBridge.header/chunk/reset`→t8 `TextureChannel` 解码/上传→t6 HdTexturePainter/t16 默认方块 HD 渲染上屏已在 v0.2 真实 Forge 1.20.1 + NVIDIA GPU 探针（854×480 隐藏窗口）验证：90 条 `upload-ok`（含 1024×1024 页）、统一 shader `program=15`、三条 `HD active`、真实截图/VM 状态/两次崩溃修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)。**未实机验证**：t21 任意非 2 次幂/奇数尺寸与 `uploadSpan` 子行上传（仅纯 Java+编译；服务端 hdput 新尺寸已 RCON 实测 32/100/384 成功与 16/0/1025/2048 拒绝）、多玩家/重连风暴/网络丢包/长时间、其它 GPU/驱动、Oculus/Embeddium 等模组；v0.2 实机日志对应 07:30 含临时诊断日志构建，08:04 F977 成品仅移除诊断日志重打包未被再次加载实机（v0.2-review L-V2.1），最终重打后应再短冒烟。
- 客户端必须安装同版本模组：`aidstudio:texture` protocol `"1"` 是普通 SimpleChannel（未注册/版本不符的旧端会握手失败）；不兼容旧版 v0.1 客户端。
- 服务端编码/PNG 校验/磁盘写入在服务端线程同步执行；没有异步编码 worker、跨玩家共享编码进度、断点续传或压缩缓存；超大 PNG 或大量源登录时会增加一次编码耗时（每 tick 发送预算只限网络，不限编码）。后续可把 `HdStreamService.encode` 移线程池并在结果就绪后入队。
- 全局 64 MiB 是**解码后 RGBA8 逻辑字节估算**的存储配额，不是磁盘占用（PNG 压缩后磁盘更小），也不等于物理显存（GL 数组页按 8 层整页分配，客户端 96 MiB 逻辑预算下单个 1024² 三通道 key 逻辑 12 MiB、物理可达约 96 MiB；见 [v0.2-review.md](v0.2-review.md) §6）；输入文件目录不被配额管理（管理员自行清理）；manifest 损坏时按空清单并 WARN，不自动修复旧文件。
- 队列上限 32 条/玩家（**>32 个源登录只排前 32，后续不会自动发送；队列满替换可能丢当前发送游标，建议单会话 ≤32 key**）、每 tick 2 chunks/384 KiB 是固定值，未做自适应带宽；`hdremove` 采用 Reset+全量重发（短暂重置其他已驻留纹理，t8 会重新加载），不是单 key forget。服务端编码/PNG 校验/写盘同步在服务端线程，无异步编码池/压缩缓存/断点续传；每源推给所有在线玩家（与是否查看无关），带宽随玩家数线性；未做多玩家/大数量压测。
- `hdput` 只接受服务端 `<world>/aidstudio/hd/` 下纯文件名 PNG；没有客户端上传入口、没有网络上传协议、不会读取任意服务器路径。
- 默认方块仍可走旧 16×16 路径；t16 的 HD key 约定为 `material_N`/`designId#i`，服务端不强制限制 key 只能这些形式（任何合法协议 key 可存/发）。
