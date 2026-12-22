# 独立高清贴图通道（`com.hzy.aidstudio.client.texture`）

> **v0.2 状态更新（2026-12-22，先读；取代下文实机前“未运行/未接入”结论）**：本库已端到端接入并在真实 Forge 1.20.1 GPU 探针小场景验收（v0.2 F977 成品）：服务端 `HdSourceStore/HdSendQueue/HdNet`（独立 `aidstudio:texture` v1）→ 客户端 `TextureNetworkBridge` → worker 解码/主线程按片上传 → 默认整砖/半砖/楼梯与 OBJECT 的 `HdBlockRenderer` 统一 shader。真实日志含 **90 条 `upload-ok`**、`unified shader ready program=15`、三条 `HD active key=`，真实截图/VM 状态/两次实机崩溃根因（堆视图直传原生、遗留 `GL_UNPACK_SKIP_ROWS=21`）与修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)，最终口径 [FINAL_STATUS.md](FINAL_STATUS.md)，v0.2 独立复核 [v0.2-review.md](v0.2-review.md) 通过（Pass）。**真实 GPU 证据仅覆盖旧 64/256/512/1024 四档小场景（854×480 探针）；t21 新规则（默认 16×16、HD opt-in 17–1024 任意整数方形含非 2 次幂）的任意尺寸/子行 `uploadSpan` 仅纯 Java 测试+编译验证，未实机 GPU**，建议重打后用 48/100/384/777 做一次 hdput→显示冒烟。协议仍 `"1"`（0.2 未发布、wire 字段不变；t21 语义扩展见 §2.1/§7）。

## 0. 结论摘要

- 新增包 `aidstudio-forge/src/main/java/com/hzy/aidstudio/client/texture/`（30 个类），不改现有 `ClientDesignStore`/`DesignDef`/`DesignCodec`/`Net`/`DesignRuntime`，现有 16×16 默认路径与协议 `"1"` 原样保留。
- 贴图**不经过默认方块图集**：全部使用自建 GL 纹理对象（`GL_TEXTURE_2D_ARRAY` 页），代码中没有任何 `TextureManager`/`ResourceLocation`/`RenderType`/`blocks.atlas` 引用（仅注释提到这些词）。
- 协议自描述：每材质一条流，`channelMask` 组合 `ALBEDO|NORMAL|PBR`。**默认 16×16；只有确实需要更大贴图时才用 HD，分辨率由 AI 决定：每个通道可独立为 17..1024 内任意整数方形边长（含非 2 次幂/奇数 48/100/384/777 等，不是固定档位）；16 及以下不进入 HD 通道，仍走默认 16×16 路径**。载荷支持 `RAW_RGBA8_DEFLATE` 与 `PNG_RGBA8_DEFLATE`（逐块 zlib 压缩、可乱序到达，线性字节切块不要求按行对齐）。
- 线程分层：网络线程只做 O(1) 校验入队（`beginTransfer`/`acceptChunk`）；解压/解码在 worker 线程；显存分配、分片上传、LRU 淘汰只在客户端主线程 `tickUploads()` 里按预算推进；渲染每帧 `bindingFor(key)` 无锁读，未就绪/失败/淘汰/未知材质立即拿共享 16×16 占位层（紫黑棋盘 albedo、中性 normal、默认 PBR）。
- 完成自动替换：提交后 `bindingFor(key)` 直接返回新绑定（generation 递增），不触发资源重载。同材质新 revision 到达时旧版继续显示，直到新版完整上传；新版失败则保留旧版。
- 显存按 RGBA8 逻辑字节计费（`Σ size²×4`），默认 96 MiB，按最近使用序（`bindingFor` 命中刷新）淘汰并逐槽 `backend.release`，空页整页删除；登出 `onLogout()` 取消失败/进行中传输、释放全部驻留层、清空状态表，占位层保留。
- 实测（2026-12-22，本机 Windows 11 / JDK 17.0.2 / 16 CPU）：`TextureChannelCheck` 最近一次全量通过为 **899 断言**（t21 更新协议节后，独立产物约 1.56 s / Gradle 产物约 1.65 s；t15 时为 836 断言）；基准 `TextureChannelBenchmark` 见 §6。**GL 后端（`GlTextureArrayBackend`）已随 v0.2 真实 GPU 探针实机运行（旧四档 64/256/512/1024）**：日志 90 条 `upload-ok`（含 16×16 占位层与 1024×1024 页 64 行切片），direct buffer 与 pixel-store 保存/恢复修复见 §4.4 与 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)；t21 新任意尺寸/非 2 次幂与子行 `uploadSpan` 仍仅纯 Java+编译验证。**2026-12-22 04:16–04:24 复核（t13）**：修复 GL 枚举常量（`GL_TEXTURE_BINDING_2D_ARRAY` 改回 `GL30` 符号 `0x8C1D`，不再手写魔数），新增 `GlConstantsCheck` 反射核对 **57 断言通过**，复核绑定恢复逻辑见 §4.5。**2026-12-22 v0.2（t15）**：新增纯 Java 网络入口桥 `TextureNetworkBridge.header/chunk/reset/onLogout`（非法/异常只计数不抛）、`forget/retainOnly` 清除旧 key、`memoryStats/channelStats/stats` 观测；协议 `materialId` 字符集放宽加入 `/` 以对齐 t6 UI `hd:` key；`onLogout()` 行为不变，新增 `resetSession()` 彻底重置；`TextureNetworkBridgeCheck` **439 断言通过**。**2026-12-22 08:13–08:35（t21）**：HD 分辨率规则改为 **17..1024 任意整数方形边长**（移除固定档位与行对齐假设）；新增子行像素段 `uploadSpan`（预算/片小于一行时仍可推进，保证任意奇数边长）；新增 `TextureArbitrarySizeCheck` **1468 断言通过**；`TextureChannelCheck` 更新为 **899 断言通过**、`TextureNetworkBridgeCheck` **439 断言通过**、`GlConstantsCheck` **57 断言通过**；协议版本保持 `"1"`（0.2 未发布、wire 字段不变），真实 GPU 实机证据仍只覆盖旧 64/256/512/1024（非 2 次幂仅纯 CPU 测试）。

## 1. 文件清单

主代码 `aidstudio-forge/src/main/java/com/hzy/aidstudio/client/texture/`：

| 分组 | 类 |
| --- | --- |
| 协议 | `TextureChannelType`、`TextureEncoding`、`TextureProtocol`、`TextureError`、`TextureProtocolException`、`ChannelSpec`、`TextureTransferHeader`、`TextureChunkPacket`、`TextureStreamCodec` |
| 服务端编码 | `TextureSource`、`TextureStreamEncoder` |
| 解码 | `TextureDecoder`、`DecodedTexture`、`TextureTransferStaging`（包内） |
| 通道门面 | `TextureChannel`、`TextureChannelConfig`、`TextureChannelStats`、`TextureLoadStatus`、`TextureProgress`、`TextureBinding`、`UploadTickResult`、`TextureChannelRuntime` |
| v0.2 网络桥与观测 | `TextureNetworkBridge`（纯 Java 网络入口桥）、`TextureBridgeStats`、`TextureMemoryStats` |
| GPU 后端 | `GpuSlot`、`TextureGpuBackend`、`MemoryTextureBackend`（纯 Java 模拟显存）、`GlTextureArrayBackend`（真实 LWJGL GL 调用；v0.2 实机旧四档上传已验证，t21 任意尺寸仅编译+CPU） |
| 统一 shader 参考 | `IndieTextureShaders`（GLSL 文本 + uniform 约定；供 UI `HdTexturePainter`/参考，默认方块世界渲染用 t16 `HdBlockRenderer` 的独立统一 shader） |

测试 `aidstudio-forge/src/verify/java/com/hzy/aidstudio/client/texture/`（已由 `build.gradle` 的 `sourceSets.test.java.srcDir 'src/verify/java'` 纳入 `compileTestJava`）：

- `TextureChannelCheck`（main，899 断言，含协议节 254 断言）
- `TextureProtocolChecks`（协议/线格式/编码分块纯函数）
- `TextureArbitrarySizeCheck`（main，1468 断言：17/48/100/257/777 任意尺寸范围边界、非行对齐线性分块乱序重组、默认配置端到端、极小预算/片下的子行像素段上传；纯 CPU 注入内存后端）
- `TextureChannelBenchmark`（main，可复跑基准）
- `GlConstantsCheck`（main，57 断言：反射核对 LWJGL 3.3.1 的 GL11/GL12/GL30 常量与后端使用的每个 `GL_*` 常量字段；需要 lwjgl-opengl/core 与 natives jar 在 classpath，无需 GL 上下文）
- `TextureNetworkBridgeCheck`（main，439 断言：桥的正常流/重复头块/非法长度与垃圾输入/访问器异常与关闭通道容忍/reset 与 onLogout/forget 与 retainOnly/内存统计/HdTexturePainter 绑定契约；纯 CPU，注入内存后端通道）
- `TextureTestSupport`、`ManualExecutor`（测试辅助）

## 2. 协议 v1

### 2.1 三通道与分辨率

| 通道 | protocolIndex | mask 位 | 语义（统一 RGBA8，行从顶到底，每像素 R,G,B,A） |
| --- | --- | --- | --- |
| `ALBEDO` | 0 | `1` | 反照率，A 为透明度 |
| `NORMAL` | 1 | `2` | 切线空间法线，中性 `(128,128,255,255)` |
| `PBR` | 2 | `4` | R=AO、G=roughness、B=metalness、A=emissive（0–255 线性编码） |

- **分辨率规则（t21，v0.2 用户新规则）**：默认 16×16；AI 只有确实需要更大贴图时才使用 HD，分辨率数值完全由 AI 决定，**不是固定档位**。每个已声明通道的 `size` 是 **17..1024 内任意整数**（正方形边长；同一材质可以 albedo 777 / normal 100 / pbr 48，也可 48/100/384/777/1023 等非 2 次幂与奇数）。**16 及以下不进入 HD 通道，仍走默认 16×16 路径**（`TextureProtocol.isAllowedSize(size) == (size >= MIN_SIZE=17 && size <= MAX_SIZE=1024)`；`ChannelSpec`/`DecodedTexture.Channel`/`TextureDecoder.decodePng` 对 HD 载荷执行同一校验）。通道内部的 16×16 占位层是内部资源、不经此校验，不是 HD 载荷。
- `channelMask ∈ [1,7]`，且必须与头里出现的通道规格严格一致（未声明通道的 spec 必须缺省）。
- 通道组合可以是仅 albedo（mask=1，例如灰度/纯色）、albedo+normal（mask=3）或三图齐全（mask=7）。
- 非占位绑定中，未声明通道的槽位指向对应的 16×16 占位层，`TextureBinding.isNative(type)==false`；渲染端可据此决定是否启用 normal/PBR。**只有头里声明的通道全部到齐才提交 READY**。

### 2.2 `TextureTransferHeader`（头包）

| 字段 | 线类型 | 约束 |
| --- | --- | --- |
| `protocolVersion` | u8 | 必须 `1`（`TextureProtocol.PROTOCOL_VERSION`） |
| `transferId` | i64 | `> 0`，发送端单调生成；客户端以它匹配分块 |
| `materialId` | u16 字节长 + UTF-8 | 1–96 字符，仅 `[A-Za-z0-9_.:/#-]`（v0.2/t15 加入 `/`，与 t6 UI `hd:` key `[A-Za-z0-9_./:#-]{1,64}` 对齐）；如 `material_N`、`designId#slot`、`blocks/clay`。key 只作通道标识，**不可直接当文件路径用**（服务端 `hdput` 另做路径校验） |
| `revision` | i64 | `>= 0`，设计修订号，随 READY 绑定暴露 |
| `channelMask` | u8 | `1..7` |
| `chunkRawBytes` | i32 | 每个分块解压后的最大字节数，`1024..262144` 且为 256 的倍数；缺省/推荐 `65536`。**t21 起不再要求是 `size*4` 的整数倍**：分块是对通道载荷的线性字节切块，块可以跨行或起止于行中间（任意边长/任意合法块大小均可） |
| 每声明通道 | `encoding(u8) size(i32) payloadBytes(i32)`，按 ALBEDO→NORMAL→PBR 顺序 | `encoding`: 0=RAW_RGBA8_DEFLATE，1=PNG_RGBA8_DEFLATE；RAW 时 `payloadBytes == size²×4`；PNG 时 `payloadBytes` 为 PNG 文件字节数（8 B 签名长度起，上限 8 MiB）；`size` 为 **17..1024 内任意整数**（方形；含非 2 次幂，0/16/1025 等被拒） |

源码：`TextureTransferHeader`（紧凑构造即完整校验，`Builder` 可用 `.raw(type,size)` / `.png(type,size,bytes)` / `.chunkRawBytes(n)`）。派生方法：

- `chunksFor(type) = ceil(payloadBytes / chunkRawBytes)`；`totalChunks()` 为各声明通道之和。
- `rawChunkLength(type, index) = min(chunkRawBytes, payloadBytes - index*chunkRawBytes)`（越界抛 `CHUNK_BOUNDS`）。
- `totalPayloadBytes()`：分块前载荷之和（RAW 为像素字节，PNG 为文件字节）。
- `totalRgbaBytes() = Σ size²×4`：解码后字节数，也是上传总量与显存计费字节（不含 mipmap）。

### 2.3 分块与压缩

- 每个声明通道的载荷按 `chunkRawBytes` **线性字节切块**（RAW：`size*size*4` 字节的 RGBA8 连续数组按 offset=chunkIndex×chunkRawBytes 切；PNG：文件字节切）；**不要求块边界与行边界对齐**（t21 前曾要求 RAW 块按 `size*4` 整行对齐，现移除；任意整数边长 + 任意合法 `chunkRawBytes` 都合法）。每块单独用 zlib 封装的 Deflate 压缩（`Deflater(level=6, nowrap=false)`，默认 level 6，可传 0–9）。块编号 `chunkIndex` 从 0 起。解码时按同一线性 offset 写回暂存缓冲；解码后的整图上传由调度器按行带/子行段另行切片，与分块边界无关。
- 一个分块包：`TextureChunkPacket(transferId, channel, chunkIndex, payload)`；载荷长度 `>0` 且 `<= chunkRawBytes + 1024`（接收端按本次传输的 `chunkRawBytes+1024` 校验，超过即 `CHUNK_BOUNDS`）。
- 客户端**允许乱序、允许重复**：暂存按块号直接解压进各通道的载荷缓冲；重复块幂等忽略；解压结果必须恰好等于该块应有原始长度、zlib 流完整结束且无尾随字节（zlib 自带 adler-32 校验，不另加 CRC 字段）。违反即整次传输 `FAILED(DECOMPRESS)`。
- 收齐所有块后：RAW 通道零拷贝移交暂存数组；PNG 通道在 worker 里用 `ImageIO` 解成 RGBA8（解码前先校验 PNG 签名/IHDR 尺寸必须等于声明尺寸，防尺寸炸弹；通过 `PNG_RGBA8_DEFLATE` 声明的 `payloadBytes` 有 8 MiB 上限）。
- `TextureStreamEncoder.stream(source, transferId, deflateLevel, ChunkSink)` 按 `(通道顺序, chunkIndex 升序)` 逐块回调，不在内存中攒全部块；`encode(...)` 返回 `EncodedStream(header, List<TextureChunkPacket>)` 供测试/小批发送。

### 2.4 线格式（`TextureStreamCodec`，大端）

头包体：`u8 version, i64 transferId, u16 keyLen + UTF8 key, i64 revision, u8 mask, i32 chunkRawBytes,` 然后对每个已声明通道按枚举顺序写 `u8 encoding, i32 size, i32 payloadBytes`。

分块包体：`i64 transferId, u8 channelOrdinal, i32 chunkIndex, i32 compressedLen, bytes[compressedLen]`。

帧 = `i32 大端长度 + 包体`。`encodeHeader/decodeHeader`、`encodeChunk/decodeChunk`、`frame/unframe`。解码严格校验长度（头包体 ≤ `MAX_HEADER_BYTES`=512；分块 ≤ `MAX_CHUNK_FRAME_BYTES`），拒绝截断、尾随字节、未知编码/通道、非法 mask、非法材质键字符。`decodeHeader` 的 key 解码为 UTF-8 后由 `checkMaterialKey` 限定为 ASCII 子集。

### 2.5 错误码（`TextureError`）

`PROTOCOL`（头/帧字段非法）、`CHUNK_BOUNDS`（通道未声明、块号越界、载荷长度超限）、`DECOMPRESS`（zlib 损坏/截断/长度不符/尾随）、`PNG_DECODE`、`PNG_SIZE_MISMATCH`、`PAYLOAD_SIZE`、`GPU_ERROR`、`BUDGET_EXCEEDED`、`TIMEOUT`、`OVERPRESSURE`（接收队列满）、`UNKNOWN_TRANSFER`、`CANCELLED`、`INTERNAL`。`TextureProtocolException#error()` 携带错误码；`TextureProgress.error()` 进入状态查询。

### 2.6 与现有协议的关系与建议消息

本次**没有修改** `Net.java`、`PROTOCOL` 版本或 `PROTOCOL.md`。主代理集成建议（二选一）：

1. 新开独立 `SimpleChannel`（例如 `aidstudio:texture`，版本 `"1"`），只注册 S2C 类型：`TextureHeaderS2C(byte[] body)`、`TextureChunkS2C(byte[] body)`；
2. 或在现有 `aidstudio:main` 追加消息类型（若保持 `PROTOCOL="1"`，旧客户端会因不认识新 ID 断开，是否 bump 由主代理定）。

消息体直接复用本包字节格式：

```java
// encode（服务端）
buf.writeByteArray(TextureStreamCodec.encodeHeader(header));   // 或 encodeChunk(packet)
// decode（客户端；maxLength 为 FriendlyByteBuf.readByteArray 的长度上限）
TextureTransferHeader h = TextureStreamCodec.decodeHeader(buf.readByteArray(TextureProtocol.MAX_HEADER_BYTES));
TextureChunkPacket p = TextureStreamCodec.decodeChunk(buf.readByteArray(TextureProtocol.MAX_CHUNK_FRAME_BYTES));
```

客户端 handler 里调 `TextureChannelRuntime.channel().beginTransfer(h)` / `.acceptChunk(p)`。两方法可在线程安全地快速返回；**推荐经 `ctx.get().enqueueWork(...)` 投到客户端主线程**，使首次懒创建的 GL 占位层一定在渲染线程执行（队列入队仍是 O(1)，不做解压/上传）。

## 3. 客户端异步管线

### 3.1 线程模型

```
网络线程（或 enqueueWork 主线程）        worker 线程池（自建时 2 个守护线程，名 aidstudio-texture-N）        客户端主线程（tick + 渲染，同一线程）
beginTransfer(header)  ── O(1) 状态登记
acceptChunk(packet)    ── 边界校验 + tryAcquire 队列信号量 + worker.execute
                                          processChunk: 解压/校验写入 staging → 收齐 → PNG/RAW 解码
                                          完成 → 加 lock：WAITING_FOR_GPU + uploadQueue.addLast
                                                                                                  tickUploads(): 超时检查 → 预算内 reserveGpu/allocate + backend.upload 分片 → commit / LRU / fail
渲染每帧 bindingFor(key) ── 读 ConcurrentHashMap 与 volatile：占位或 READY 绑定（不阻塞、不触发加载）
```

- `acceptChunk` 不在调用线程解压/解码/上传；工作量与块载荷长度无关（只做拷贝/引用入队）。唯一可能失败的是队列满：用 `Semaphore(maxQueuedChunks=384)` `tryAcquire` 立即返回 `false` 并把该传输标 `FAILED(OVERPRESSURE)`（不阻塞 Netty 线程，上层可重传）。
- worker 内同一传输的 `applyChunk` 在 staging 的 monitor 上串行解压；只有收到“最后一块”的那个任务负责 `finishDecode()`；之后其它块任务的晚到进度只更新 max（不误报 late）。取消/失败/登出后晚到的任务只计入 `staleLateChunkTasks` 并释放信号量，不回写任何状态。
- `tickUploads()` 整个在通道 lock 内执行（只在客户端主线程调用）；worker 每块只短暂拿 lock 更新进度。`bindingFor`/`residentRevision` 不加锁（ConcurrentHashMap + volatile `lastAccess`/字段）。`statusOf` 等查询加同一 lock 并返回不可变快照。

### 3.2 状态机（`TextureLoadStatus`）

| 状态 | 含义 / 进入条件 | 进行中 |
| --- | --- | --- |
| `RECEIVING` | `beginTransfer` 成功；网络/worker 正在收块与解压暂存 | 是 |
| `DECODING` | 最后一块暂存完成，正在生成 `DecodedTexture`（PNG 通道含 ImageIO 解码） | 是 |
| `WAITING_FOR_GPU` | 工作线程解码完成，已入上传队列；等待主线程 tick 的预算/显存分配 | 是 |
| `UPLOADING` | tick 内已分配槽位并至少推进了该队列项；按行分片上传中（仍显示占位或上一修订） | 是 |
| `READY` | 所有声明通道传完，绑定已原子提交，`bindingFor` 返回新绑定 | 否 |
| `FAILED` | 任意环节失败，`error`/`message` 给出原因；绑定为占位或保留的旧修订 | 否 |
| `EVICTED` | 曾 READY，被预算 LRU 或 `releaseMaterial` 淘汰；绑定回占位，可按需重新请求 | 否 |
| `CANCELLED` | 被同材质新请求取代、登出或主动释放取消 | 否 |

- 正常路径：`RECEIVING → DECODING → WAITING_FOR_GPU → UPLOADING → READY`。仅 `RECEIVING` 参与传输超时（`now - lastActivity > transferTimeoutNanos`，默认 30 s；`acceptChunk` 入队与 worker 处理都会刷新活跃时间）；`DECODING/WAITING_FOR_GPU` 不因主线程晚 tick 被超时。
- `beginTransfer` 对同 `materialId` 的旧进行中传输调用取消：释放它已分配的 GPU 槽（若在 `UPLOADING`）、丢弃其解码结果，状态置 `CANCELLED`。已 READY 的旧修订（resident）**不被取消**，继续显示。
- 同一 `transferId` 重复头直接忽略（返回 `false`）；已失败/取消/提交后的 transferId 不再接收分块（`acceptChunk` 返回 `false`）。
- 重试：重新发新 `transferId`（同 `materialId`、同或新 `revision`）即可；会覆盖失败状态。

### 3.3 占位与自动替换

- `TextureChannel` 构造时通过 `backend.allocate(16,16)` 分配并上传三张占位层（同一 16×16 页）：albedo 紫黑棋盘 `(156,39,176)`/`(24,24,24)` 交替；normal 中性 `(128,128,255,255)`；pbr `(255,204,0,0)`。占位层不注册进默认图集，不参与显存预算/淘汰。
- 未知材质、`null`、接收中、解码中、等待 GPU、上传中未提交、失败、被淘汰、已登出/关闭：`bindingFor(key)` 立即返回共享不可变占位绑定（`placeholder=true`、`channelMask=0`、`revision=-1`、`generation=0`）。不触发任何加载或等待。
- 就绪提交后同一 key 下一次 `bindingFor` 立即得到 `placeholder=false` 的新 `TextureBinding`（`revision` 为头里的修订号，`generation` 递增，`channelMask` 为真实通道组合，三槽各为 `GpuSlot(handle,texture,layer,width,height,bytes)`）。**无需资源重载**，不调用 `TextureManager`。
- 新 revision 到达：旧 resident 继续被 `bindingFor` 返回（`statusOf` 显示新传输的进行中状态，`progress.placeholder=false`）；新版本提交时原子替换并释放旧槽；若新版本失败，旧版继续显示，`statusOf` 为 `FAILED` 且 `placeholder=false`（已有旧版可显示）。
- **使用约束**：`TextureBinding`/`GpuSlot` 只应在当前渲染帧内使用，不可跨帧缓存——淘汰、revision 替换或登出后旧槽会被 `release`/复用。渲染端每帧重新 `bindingFor(materialKey)`。

### 3.4 进度与状态查询

`TextureProgress`（不可变 record）：`materialId, revision, transferId, status, bytesReceived(已暂存原始载荷字节), bytesTotal(头声明载荷字节), chunksReceived, chunksTotal, bytesUploaded(RGBA 字节), bytesToUpload(=totalRgbaBytes), error, message, placeholder(当前 binding 是否占位)`，附带 `receiveFraction()`、`uploadFraction()`、`failed()`、`ready()`。

查询 API（`TextureChannel`）：

- `statusOf(String materialId)`：该材质最新状态；进行中传输优先于历史；从未请求返回 `null`。
- `statusOfTransfer(long transferId)`：进行中或最近终态快照（最近 256 条按访问序保留）；登出后也可查到被取消的 id。
- `allStatuses()`：每个材质最新快照列表。
- `statistics()`：`TextureChannelStats`（transfersStarted、chunksAccepted/Rejected、duplicateChunks、chunksStaged、bytesStaged、uploadSlices、uploadBytes、uploadCalls、materialsCommitted、staleLateChunkTasks、evictions、failures、timeouts、logouts、usedGpuBytes、peakUsedGpuBytes、residentMaterials、inFlightTransfers、physicalBytes）。
- `residentRevision(key)`、`evictionHistory()`（最近 256 条淘汰记录）。

`placeholder` 语义：`true` 表示该材质此刻 `bindingFor` 会拿到占位；存在旧 resident 时为 `false`。`READY` 快照的 `placeholder=false`。

### 3.5 上传预算与显存预算参数

`TextureChannelConfig`（record，不可变，wither 修改）：`gpuBudgetBytes`、`sliceBytes`、`uploadBytesPerTick`、`maxSlicesPerTick`、`transferTimeoutNanos`、`maxQueuedChunks`。

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `gpuBudgetBytes` | 96 MiB | 逻辑显存预算（`Σ 已驻留 + 上传中材质的 size²×4`）；≥ 1 MiB |
| `sliceBytes` | 256 KiB | 单次后端上传调用的目标最大字节：整行带按行取整（每片 `rows*rowBytes ≤ sliceBytes`）；行字节大于该值时用子行像素段 `uploadSpan` 按 ≤ `sliceBytes`（取整到 4 字节像素）切分（最小值 256 B） |
| `uploadBytesPerTick` | 1 MiB | 每 tick 上传字节**硬上限**（每 tick 累计 `sum(整行带 rows*rowBytes + 子行段 cols*4) <= 该值`；t21 起对任何 ≥256 B 的预算都能推进，不要求预算 ≥ 一行） |
| `maxSlicesPerTick` | 8 | 每 tick `backend.upload`/`backend.uploadSpan` 调用次数上限（含跨通道/跨材质/子行段的切片） |
| `transferTimeoutNanos` | 30 s | `RECEIVING` 状态无新分块的超时 |
| `maxQueuedChunks` | 384 | 全通道共享 worker 待处理块信号量上限（默认约可容纳一个 1024 三图最高 192 块再加一个材质的突发） |

`tickUploads()` 算法（主线程、lock 内）：

1. 先把超时的 `RECEIVING` 传输 `failLocked(TIMEOUT)`（释放已占槽/解码数据）。
2. 设 `remaining = uploadBytesPerTick`、`slices = 0`。循环从 `uploadQueue` 队首取出一个 `WAITING_FOR_GPU`/`UPLOADING` 传输（FIFO；同一时刻至多一个传输处于 `UPLOADING`，占用连续预算直到提交/失败或让出）：
   - 若尚未分配 GPU 槽：`reserveGpuLocked`：先算 `need = totalRgbaBytes`。`need > gpuBudgetBytes` → 直接 `FAILED(BUDGET_EXCEEDED)`（不淘汰别人）。否则 `while usedGpuBytes + need > budget` 按 `lastAccess` 最小淘汰 resident（释放槽并计入 evictions），直到放得下；随后按声明通道逐个 `backend.allocate(size,size)`，任一抛错回滚已分配槽并 `FAILED(GPU_ERROR)`。成功后 `usedGpuBytes += need`，状态进入 `UPLOADING`。
   - 当前通道每个切片二选一（`rowBytes = size*4`；`rowCursor` 为行、`colCursor` 为当前行内列偏移，初始 0）：
     - **整行带**（当 `colCursor==0 && remaining >= rowBytes && rowBytes <= sliceBytes`）：`rows = min(剩余行, floor(remaining / rowBytes), max(1, floor(sliceBytes / rowBytes)))`，调用 `backend.upload(slot, rowCursor, rows, rgba)`（rows 行在源数组连续），`rowCursor += rows`，字节 `rows*rowBytes`。
     - **子行像素段**（剩余预算不足一整行、`sliceBytes` 小于一行、或 `colCursor>0` 已在行中段时）：若 `remaining < 4` 或 `slices >= maxSlicesPerTick` 把传输放回队首并结束本 tick；否则 `cols = min(floor(min(remaining, max(sliceBytes, 4)) / 4), size - colCursor)`，调用 `backend.uploadSpan(slot, colCursor, rowCursor, cols, rgba)`（单行 `(x=colCursor, y=rowCursor)` 起 `cols×1` 像素，源数组偏移 `(rowCursor*size + colCursor)*4` 连续 `cols*4` 字节），`colCursor += cols`（到行尾则 `colCursor=0; rowCursor++`），字节 `cols*4`。
   - 若 `slices >= maxSlicesPerTick`：把该传输放回队首并结束本 tick。上传调用抛错 → 释放该传输全部已分配槽、`FAILED(GPU_ERROR)`，本 tick 继续处理后续队列（若仍有预算）。
   - 成功则扣减 `remaining -= bytes`、`slices++`，累加 `bytesUploaded`、统计；当前通道 `rowCursor >= size` 时切到下一个声明通道（重置 row/col 游标）；全部通道传完 → `commitLocked`：构造 `TextureBinding`，`residents.put(key, …)` 并替换/释放旧 resident 的槽（`usedGpuBytes -= old.bytes`），移出进行中表、状态 `READY`、`completedMaterials++`。
3. 返回 `UploadTickResult(bytesUploaded, slices, completedMaterials, evictedMaterials, queuedTransfers)`。

要点（t21 更新）：预算按“剩余字节 + 片大小 + 片数”截断。默认配置（1 MiB/tick、256 KiB/片）对 17..1024 任意边长都满足 `rowBytes ≤ 4096 ≤ sliceBytes`，常规走整行带；当预算余数不足以整行（例如 777 图行字节 3108）或 `sliceBytes`/`uploadBytesPerTick` 小于一行时，自动改用 `uploadSpan` 子行像素段继续推进（256B/tick、100×100 单通道会按 64 像素/子行段用 157 ticks 完成；`slice=256B` 配 100 图三图为每片 ≤256B 的子行段），因此任意整数尺寸与任意合法配置都不会卡在“预算小于一行”的旧假设上。`maxSlicesPerTick` 限制调用次数；每 tick 只花预算内的上传字节，**不会为了整张图阻塞等待**。注意预算限制的是字节与调用次数，**不限制 GL 驱动单次调用的真实耗时**（需要实机测后调小 `sliceBytes`）。

### 3.6 显存预算与 LRU

- 逻辑计费：每个通道层 `width*height*4` 字节（不含 mipmap），材质 `need = totalRgbaBytes()`；`usedGpuBytes` 含已驻留 + 正在 `UPLOADING` 已分配的字节；`peakUsedGpuBytes` 记录历史峰值。
- 访问序：`commitLocked` 时 `lastAccess = ++accessSeq`；每次 `bindingFor(key)` 命中 resident 刷新 `lastAccess = ++accessSeq`。淘汰时选 `lastAccess` 最小的 resident（不淘汰占位、不淘汰正在上传的）。
- 淘汰（`evictResidentLocked`）：从 `residents` 移除 → 对绑定的每个**原生**通道槽调 `backend.release(slot)` → `usedGpuBytes -= bytes` → `evictions++` → `evictionHistory` 记录 → 该材质进度快照变 `EVICTED`（`placeholder=true`，`message` 写明淘汰诱因，如 “LRU 淘汰以容纳材质 …”）。之后 `bindingFor` 立即返回占位；同一材质重新 `beginTransfer` 可重新加载为 READY（可带新 revision）。
- `releaseMaterial(key)`：取消该 key 进行中传输；若 resident 存在则按淘汰路径释放，状态 `EVICTED`（message “released by client”）。用于设计删除/材质不再使用。
- 后端物理页模型（`MemoryTextureBackend` 与 `GlTextureArrayBackend` 同构）：按 `(width,height)` 分桶；每页固定 `layersPerPage` 层（默认 GL 运行时 8 层）；`allocate` 找同桶有空层的页，否则新开一页（物理分配 `width*height*4*layersPerPage`）；`release` 空出层，页内 0 层占用时整页删除释放。逻辑 `usedGpuBytes <= gpuBudgetBytes` 恒成立，但物理占用 `physicalBytes()` 可以更大（页内未用层 + 最多 `页大小-逻辑` 的碎片）。基准里 10 个 256×256×3 材质 = 7.5 MiB 逻辑占用 → 30 层 → 4 页 × 2 MiB = 8 MiB 物理（`8396800` 字节含 8 KiB 占位页）。
- 已知边界：分配槽时若先淘汰了 LRU 材质、随后 `backend.allocate` 抛错，被淘汰的材质不会自动恢复（该新材质 `FAILED(GPU_ERROR)`）；`failNextAllocate` 测试覆盖了无 resident 时的回滚（部分通道已分配后失败的回滚循环逻辑存在，但测试只注入了首次分配失败）。

### 3.7 失败处理、背压与取消摘要

| 场景 | 结果 |
| --- | --- |
| 损坏 zlib / 截断 / 长度与声明不符 | worker 捕获 `TextureProtocolException` → 整次传输 `FAILED(DECOMPRESS)`；无 GPU 槽分配 |
| PNG 截断/非法/尺寸与 IHDR 不符 | `FAILED(PNG_DECODE)` / `FAILED(PNG_SIZE_MISMATCH)`；占位 |
| 未声明通道、块号越界、载荷超过 `chunkRawBytes+1024` | `acceptChunk` 返回 `false`，整次传输 `FAILED(CHUNK_BOUNDS)`，块不入队 |
| worker 队列满（信号量） | `FAILED(OVERPRESSURE)`，已入队旧任务晚到被忽略；上层重新用新 transferId 发送 |
| `RECEIVING` 超时 | `FAILED(TIMEOUT)`；`timeouts` 计数 |
| `backend.allocate`/`upload` 抛错 | 释放该传输全部已分配槽（`usedGpuBytes` 回退），`FAILED(GPU_ERROR)`，占位；新 transferId 重试可成功 |
| 单材质 `totalRgbaBytes > gpuBudgetBytes` | `FAILED(BUDGET_EXCEEDED)`（不驱逐已有 resident） |
| 同材质新头 / `releaseMaterial` / 登出 | 旧进行中传输 `CANCELLED`；释放已分配槽并丢弃暂存/解码结果；late 任务不回写 |
| 登出 `onLogout()` | 取消全部进行中；清空 uploadQueue、transfers、activeByMaterial、residents、progressByMaterial、evictionLog；释放所有 resident 槽；`usedGpuBytes=0`；占位 3 层保留；`logouts++` |
| `close()` | 先按登出清理，再释放占位层，关闭自建 worker 线程池；之后 `beginTransfer`/`acceptChunk` 被拒、`tickUploads` 空转返回 0、`bindingFor` 永远占位若被调用（占位句柄已释放，调用方不应再渲染） |
| 资源重载 | 独立通道不使用 `TextureManager`/默认图集注册，**无需**随资源重载重建；未在实机验证资源重载后的 GL context 状态 |

## 4. 自定义 GPU 通道与统一 shader

### 4.1 不经过默认图集的具体做法

- `GlTextureArrayBackend` 直接用 LWJGL 创建自有纹理：`GL11.glGenTextures`、`GL11.glBindTexture(GL_TEXTURE_2D_ARRAY, tex)`，`GL12.glTexImage3D(target=GL_TEXTURE_2D_ARRAY, level=0, internalFormat=GL_RGBA8, w, h, layersPerPage, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer)null)` 分配 8 层；`GL11.glTexParameteri` 设 MIN/MAG=`GL_LINEAR`、WRAP=`GL_CLAMP_TO_EDGE`。**t21 起 `w = h = size` 可以是 17..1024 的任意整数（含非 2 次幂/奇数）：OpenGL 3.0+ 核心支持 NPOT 纹理与数组目标，页按 `(width,height)` 分桶（`(width<<32)|height` 为 key），不再有 64/256/512/1024 档位假设；GL 3.2 core 是 Minecraft 1.20.1 的最低要求**（实机 NPOT 行为未验证，见 §7）。
- 上传统一走私有 `uploadRegion`：**整行带** `backend.upload(slot, rowCursor, rows, rgba)` → `glTexSubImage3D(target, 0, x=0, y=rowCursor, z=layer, width=size, height=rows, depth=1, GL_RGBA, GL_UNSIGNED_BYTE, buffer)`（源数组从 `rowCursor*size*4` 起连续 `rows*size*4` 字节）；**子行像素段**（t21）`backend.uploadSpan(slot, x=colCursor, y=rowCursor, width=cols, rgba)` → `glTexSubImage3D(target, 0, x=colCursor, y=rowCursor, z=layer, width=cols, height=1, depth=1, GL_RGBA, GL_UNSIGNED_BYTE, buffer)`（源数组从 `(rowCursor*size+colCursor)*4` 起连续 `cols*4` 字节）。两者都把源数据拷入 **off-heap `MemoryUtil.memAlloc` buffer**（沿用 t17 实机修复：heap-backed ByteBuffer 曾导致 NVIDIA 驱动崩溃）并在 finally `memFree`。
- 上传前用 `GL11.glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY)` 保存当前数组绑定，并保存 `GL_UNPACK_ALIGNMENT / GL_UNPACK_ROW_LENGTH / GL_UNPACK_SKIP_PIXELS / GL_UNPACK_SKIP_ROWS` 与 GL12 的 `GL_UNPACK_IMAGE_HEIGHT / GL_UNPACK_SKIP_IMAGES`；设置紧凑上传状态（ALIGNMENT=4、其余 0）执行 `glTexSubImage3D`，finally 恢复全部 pixel store 与数组绑定。与 `GlStateManager` 管理的 `GL_TEXTURE_2D` 绑定缓存相互独立（不同 target）。不创建/修改 `DynamicTexture`、不注册 `ResourceLocation`、不查询默认方块 atlas。行字节 `width*4` 对任意整数 width 都是 4 的倍数，`GL_UNPACK_ALIGNMENT=4` 对整行带和子行段（`cols*4` 字节）都成立。
- 页创建后检查 GL 错误（`drainGlErrors` + `checkGlError`），失败则 `glDeleteTextures` 并抛错（由 `TextureChannel.reserveGpuLocked` 转成 `FAILED(GPU_ERROR)`）。空页立即删除；若删的是当前绑定页则先解除绑定。
- **GL 枚举常量（t13 复核修复）**：`GlTextureArrayBackend` 的常量全部直接引用 LWJGL 3.3.1 符号，不再手写魔数（package-private 供 `GlConstantsCheck` 核对）：`GL_TEXTURE_2D_ARRAY = GL30.GL_TEXTURE_2D_ARRAY`（35866 / 0x8C1A）、`GL_TEXTURE_BINDING_2D_ARRAY = GL30.GL_TEXTURE_BINDING_2D_ARRAY`（35869 / 0x8C1D）、`GL_RGBA8`（32856 / 0x8058）、`GL_RGBA`（6408）、`GL_UNSIGNED_BYTE`（5121）、`GL_TEXTURE_MIN_FILTER/MAG_FILTER`、`GL_TEXTURE_WRAP_S/T`、`GL_NEAREST`、`GL_LINEAR` 均取 `GL11.*`，`GL_CLAMP_TO_EDGE = GL12.GL_CLAMP_TO_EDGE`（33071 / 0x812F；GL11 类没有该常量），成功码用 `GL11.GL_NO_ERROR`（0）。t8 初版曾把 `GL_TEXTURE_BINDING_2D_ARRAY` 误写为 `0x89F4`（35316，不在 GL11/GL12/GL13/GL14/GL15/GL20/GL30 的任何 public static int 枚举常量中）：这会让 `glGetInteger` 产生 `GL_INVALID_ENUM`、读回的绑定值不可信并把错误标志留在队列里使后面的 `glGetError` 把上传误判失败。现已修正，证据见 §6.1/§6.3。
- 页图层可混放不同通道、不同材质，只要求同尺寸同格式（都是 RGBA8）；一个材质的三图可能落在不同边长的桶页中（例如 albedo 777 / normal 100 / pbr 48 各自一页），因此 `TextureBinding` 的三个槽各自携带 `(texture, layer, width, height)`，渲染端按槽的 `texture()`/`layer()` 绑定即可。
- 未生成 mipmap（采样器不使用 mip 过滤），未使用压缩纹理格式；RGBA8 每像素 4 字节，任意边长单层 `size×size×4` 字节（1024×1024×4=4 MiB；777×777×4≈2.30 MiB），逻辑显存按 `Σ size²×4` 计。

### 4.2 纹理数组 vs 分页图集（atlas page）评估

| 维度 | 分尺寸 `GL_TEXTURE_2D_ARRAY` 页（本实现采用） | 2D 分页图集（atlas pages，仅评估未实现） |
| --- | --- | --- |
| 统一 shader | `sampler2DArray` 直接按层采样；每材质三个 `(texture, layer)` 绑定 + `uLayer` 归一化层号 | 同样一个 shader，但需 `uUvRect` 做子矩形 UV 映射（已预留该 uniform） |
| 可变分辨率 | 按实际边长分桶（t21：任意整数 17..1024，含非 2 次幂/奇数如 48/100/384/777），各自数组页；天然支持每通道独立尺寸 | 任意尺寸可装箱混放，小图更省空间，但需矩形/网格装箱分配器与对齐 |
| mipmap | 便利：数组层原生支持逐层 mip；本原型未做 | 子块 mip 会跨子块渗漏，需要 gutter/padding、限制 mip 或钳制 UV |
| 过滤渗漏 | 无（层与层隔离） | 需要 2–4 像素边缘扩展或 Clamp UV 修正，否则采样渗到邻居 |
| 显存粒度/碎片 | 每尺寸桶 8 层一页，页字节=`width×height×4×8`（例：1024 页 32 MiB、512 页 8 MiB、256 页 2 MiB、777 页≈18.4 MiB、48 页≈72 KiB）；非 2 次幂/任意尺寸各占自己的桶，尺寸种类越多桶碎片越多，逻辑预算与物理占用可差数倍 | 页固定大小（如 2048² RGBA8=16 MiB）可用满率高，但大图占整页、碎片管理复杂 |
| 采样器/纹理切换 | 每材质三张数组页可能是不同 GL texture → 每次材质变化改绑定三个 sampler（texture unit 切换）；同桶材质可共享页 | 所有材质在同一/少量页 → 批量绘制时绑定切换更少，更适合大批量合批 |
| 层数上限 | 受 `GL_MAX_ARRAY_TEXTURE_LAYERS`（通常 ≥256）限制；本实现不预分配上限，按页增长 | 受单页尺寸限制，大材质需要跨页/专用页 |
| 实现复杂度 | 页/层分配简单（`BitSet.nextClearBit`）；槽句柄直接给 `textureId, layer` | 需要装箱器、UV 重写（顶点或 uniform）、边缘填充、重排/迁移 |
| 适用结论 | 当前原型选它：可变分辨率、隔离干净、绑定接口直接，适合每材质独立绘制（BER 提交）的模组原型 | 若未来需要把大量同屏材质合批进少数 draw call，或大量 64×64 小图导致页粒度浪费严重，可换成图集页——本原型未实现，`TextureBinding` 已预留 `uUvRect`/`channelMask` 扩展位 |

### 4.3 统一 shader，而不是每材质一个 shader

- `IndieTextureShaders.shaderProgramCount(materialCount)` 恒返回 1：所有材质共享**一个**着色程序；材质差异只由每材质 uniforms 表达：`uLayer`（三个数组层号）、`uUvRect`（数组层直接 `(0,0,1,1)`；图集页时子矩形）、`uAlphaMode`（0 不透明 / 1 cutout discard / 2 半透明输出 alpha），以及三个采样器 `uAlbedoArray`/`uNormalArray`/`uPbrArray` 所绑定的纹理对象（每材质三张页可能不同）。这避免每新增一个材质就编译/链接 GLSL 程序和切换 program 的扩展性瓶颈。
- `IndieTextureShaders` 给出顶点/片元 GLSL 参考文本（`#version 150 core`，片元用 `texture(sampler2DArray, vec3(uv, layer))` 采三图；albedo 参与输出与 alpha 模式，normal/pbr 已采样为 `normalTS`/`pbr` 变量供扩展）。
- **当前边界（v0.2 更新）**：`IndieTextureShaders` 仍是参考/UI 用模板（UI `HdTexturePainter` 只用 albedo/AO/emissive 简化混合）；默认方块世界表面已由 t16 `HdBlockRenderer` 用独立统一 shader 真实采样 albedo/normal/PBR 三通道数组（固定方向光/AO/roughness/metalness/emissive 近似，无阴影/反射/真实 BRDF/lightmap/昼夜/色调映射，**不是完整 PBR**；v0.2 真实 GPU 小场景已验证，见 [HD_BLOCK_RENDERING.md](HD_BLOCK_RENDERING.md) 与 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)）；现有 `ClientDesignStore` 的 16×16 原版 RenderType 路径仍作为回退且未改。
- 渲染接入方需要做的（后续工作）：为独立通道建立自己的顶点/缓冲提交（可用 `RenderType.create` + 自定义 `StateShard`s，或独立 GL program）；每个材质从 `TextureChannelRuntime.bindingFor(materialKey)` 取 `TextureBinding`，对原生通道用 `slot(type).texture()`/`slot(type).layer()` 绑到对应采样器并设置 `uLayer`；`placeholder()` 为 true 时用占位层（三槽仍是有效槽句柄）或回退到原路径；`isNative(NORMAL/PBR)==false` 时不要启用对应效果。

### 4.4 真实实现边界（GL 侧）

- `GlTextureArrayBackend`、`TextureChannelRuntime`、`IndieTextureShaders` 与主代码一起经 Gradle `compileJava`（Forge 1.20.1 映射 + LWJGL 3.3.1）和独立 `javac -Xlint:all` 编译通过；**v0.2 真实 GPU 探针已实际执行旧四档（64/256/512/1024）的 `allocate/upload/release` 与绘制**（90 条 `upload-ok`；两次崩溃修复见下与 REAL）。**t21 任意整数/非 2 次幂尺寸与子行 `uploadSpan` 仅编译+CPU，未实机**。
- **已实机修复的两次崩溃**：① `ByteBuffer.wrap(byte[])` 堆视图直传 LWJGL 原生导致 `nvoglv64.dll` 访问冲突（栈 `GlTextureArrayBackend.upload → GL12.glTexSubImage3D`）→ 改 `MemoryUtil.memAlloc(length)` direct buffer、填入后上传、`finally memFree`；② 修复后首次 1024×1024 上传仍崩溃，诊断日志确认 Minecraft 遗留 `GL_UNPACK_SKIP_ROWS=21` → 上传前显式设置 `UNPACK_ALIGNMENT=4, ROW_LENGTH=0, SKIP_PIXELS=0, SKIP_ROWS=0, IMAGE_HEIGHT=0, SKIP_IMAGES=0`，上传后恢复原值，同时保持绑定恢复与缓冲区释放；临时阶段日志已从生产代码移除。生产残留风险/未验证项：不同显卡驱动（尤其 Intel/macOS/OpenGL 兼容层）、NPOT 任意尺寸、子行偏移、GL 上下文丢失/资源重载恢复、显存驱动开销未验证。
- 未做 GL 上下文丢失/重启恢复、资源重载钩子、显存查询（`NVX_gpu_memory_info` 等）；预算是对逻辑字节的软管理而非驱动级配额；8 层整页物理显存可能显著高于逻辑预算（见 §7）。
- 未做 mipmap、各向异性、sRGB/线性 internal format 选择（固定 `GL_RGBA8`）、压缩纹理、PBO/DMA 异步上传、bindless/sparse 纹理。v0.2 实机已在渲染线程挂 `ClientTickEvent` + `Logout` 做旧四档冒烟；t21 任意尺寸/子行上传与其它驱动仍需按实测驱动耗时验证并调小 `sliceBytes`/`uploadBytesPerTick`。

### 4.5 绑定恢复逻辑复核（t13）

- `createPage`：先 `previousBinding = GL11.glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY)` → `drainGlErrors()` 丢弃进入本方法前挂起的旧错误 → `glGenTextures` → `glBindTexture(GL_TEXTURE_2D_ARRAY, newTex)` 并置 `bound=true`。成功路径设参数、`glTexImage3D`、`checkGlError("glTexImage3D(GL_TEXTURE_2D_ARRAY)")` 后返回，由 `finally` 恢复 `glBindTexture(GL_TEXTURE_2D_ARRAY, previousBinding)`；异常路径先 `glDeleteTextures(newTex)`（若新纹理仍是当前绑定，删除按 GL 语义使该 target 绑定回 0——未在实机上下文验证），再由 `finally` 绑回 `previousBinding`。`glGenTextures` 返回 0 的早退发生在绑定前（`bound=false`），不改动调用方绑定。
- `upload`/`uploadSpan`（t21 起共用私有 `uploadRegion`）：保存 `previousBinding` 与 6 项 pixel store → `drainGlErrors()` → 绑定 `record.page.texture` → 设紧凑上传状态 → `glTexSubImage3D`（整行带或 `x/y/width×1` 子行段）→ `checkGlError("glTexSubImage3D(GL_TEXTURE_2D_ARRAY)")` → 成功计数 → `finally` 恢复 `previousBinding` 与全部 pixel store，最后 `MemoryUtil.memFree(buffer)`。`checkGlError` 抛错路径同样经过 `finally` 恢复，随后上层 `TextureChannel` 释放该传输全部已分配槽并标 `FAILED(GPU_ERROR)`；此时 `uploadCalls`/`uploadBytes` 不增加。子行段与整行带共用同一恢复路径，但非 2 次幂/子行偏移的真实 GL 调用未实机验证。
- `release`：仅当页的最后一个层被释放且 `glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY) == page.texture` 时，先 `glBindTexture(GL_TEXTURE_2D_ARRAY, 0)` 再 `glDeleteTextures(page.texture)`；当前绑定是其它页或 0 时保持不变。逐层 `release`（页未空）不触碰 GL 绑定。
- 错误清理的副作用：`drainGlErrors()` 会消费同一线程上先前挂起的 GL 错误标志（GL 错误标志不排队、`glGetError` 读一次即清），以避免把其它绘制代码的旧错误误归因到本后端的分配/上传；代价是那些错误不再在本后端可见（其它模块可能少一条错误诊断），且每个上传片多一次 `glGetError` 可能影响驱动流水线（真实耗时未测）。
- 以上恢复路径是**代码审查结论 + 常量核验**；没有真实 GL 上下文，未做运行时绑定往返测试（allocate/upload/release 后回读 `GL_TEXTURE_BINDING_2D_ARRAY` 确认等于进入前的值）。

## 5. 公开接口与集成清单

### 5.1 服务端（把已有/新增的高清源编码成流）

```java
TextureSource src = TextureSource.builder("material_0#0", revision)
        .raw(TextureChannelType.ALBEDO, 1024, rgbaBytes)     // size²×4 字节 RGBA8（行从顶到底）
        .raw(TextureChannelType.NORMAL, 1024, normalBytes)
        .png(TextureChannelType.PBR, 512, pbrPngBytes)       // 每通道可独立尺寸/编码
        .build();
// 在工作线程逐块编码并通过 sink 交给发送层（可限速）
TextureTransferHeader header = TextureStreamEncoder.stream(src, nextTransferId.getAndIncrement(), 6,
        new TextureStreamEncoder.ChunkSink() {
            public void onHeader(TextureTransferHeader h) { sendHeader(h); }
            public void onChunk(TextureChunkPacket p) { sendChunk(p); }
        });
// 或一次性：EncodedStream enc = TextureStreamEncoder.encode(src, transferId);
```

`TextureSource.Builder`: `.chunkRawBytes(int)`（默认 64 KiB）、`.raw(type,size,byte[])`、`.png(type,size,byte[])`、`.channel(type,size,encoding,payload)`、`.build()`（构造期校验尺寸、载荷长度、PNG 签名/IHDR 尺寸与一致性）。`TextureTransferHeader.Builder` 也可直接构造头（`.builder(transferId,materialId,revision).raw(...).png(...).build()`）。

### 5.2 客户端接线（建议由主代理写入现有客户端事件/Net 代码）

1. **消息**：v0.2 起推荐按 §5.4 走 `TextureNetworkBridge.header(byte[])/chunk(byte[])/reset()`：handler 在 `ctx.get().enqueueWork(...)` 主线程调用桥（桥内解析并按需经 `TextureChannelRuntime.channel()` 入队，异常只计数不抛）。底层等价于 `TextureChannel.beginTransfer(TextureTransferHeader)` / `acceptChunk(TextureChunkPacket)`。
2. **tick**：`ClientTickEvent`（END 阶段）调用 `TextureChannelRuntime.tick()`（未创建过通道时是空操作，不触发 GL）。置于 `ClientSetupEvents`/`ClientGameEvents` 里现有 tick 入口旁。
3. **登出/关闭**：登出事件调 `TextureChannelRuntime.onLogout()`；客户端停止调 `TextureChannelRuntime.shutdown()`（释放占位与 GL 纹理、关闭 worker 线程池）。
4. **渲染**：每个材质绘制时 `TextureBinding b = TextureChannelRuntime.bindingFor(materialKey)`；`b.placeholder()` 时采样占位槽（或走原 16×16 路径）；`b.isNative(type)` 决定哪些通道是真实数据；槽位物理位置 `b.slot(type).texture()` 与 `b.slot(type).layer()`。**不要跨帧缓存 binding**。
5. **状态 UI（可选）**：`TextureChannelRuntime.channel().statusOf(materialKey)` 或 `allStatuses()` 显示进度 `receiveFraction()/uploadFraction()`、`status()`、`error()/message()`。
6. **删除设计/释放**：`TextureChannelRuntime.channel().releaseMaterial(materialKey)`。
7. **服务端发送时机（v0.2 已实现）**：服务端 `HdSourceStore` 管 `<world>/aidstudio/hd/` 三图源、`HdSendQueue`/`HdStreamService` 每玩家每 tick ≤2 chunks 且 ≤384 KiB、登录延迟 20t 先 Reset，`HdNet` 通过独立 `aidstudio:texture` v1 发 Reset/Header/Chunk；`hdput` 新 revision 发完整新流、`hdremove` Reset+重发剩余、断线清理队列（详见 [HD_STREAM_SERVER.md](HD_STREAM_SERVER.md)）。同 `materialId` 新头到达自动取消旧未完成流；服务端编码/校验目前仍在服务端线程同步执行（无异步编码池/压缩缓存/断点续传），每 tick 限速只限网络发送。真实客户端 854×480 小场景已验证收包/上传/绘制；大规模/多玩家/长时间未压测。

### 5.3 与现有 16×16 管线并存的注意点

- **分辨率规则（t21）**：HD 通道合法载荷为 **17..1024 任意整数方形边长；16 及以下不进入 HD 通道，仍走默认 16×16 路径**。默认 16×16；只有当 AI 判断确实需要更大贴图时才使用 HD，分辨率由 AI 决定，不再是固定档位。现有 `DesignDef` 的 `rgba/normals/pbrs` 是 16×16×4=1024 字节 RGBA8，不是 HD 通道合法载荷（16 及以下被 `ChannelSpec`/`DecodedTexture.Channel`/`TextureDecoder.decodePng` 拒绝）；本包不提供放大/重采样/生成工具，也未改 `DesignDef/DesignCodec/DesignSavedData` 或服务端/raster 工具。服务端 `HdSourceStore` 复用 `TextureProtocol.isAllowedSize` 已自动接受 17..1024 任意边长，t20 已同步其错误文案/注释（17..1024，默认16走默认路径）并更新 `HdStreamTest` 75/75 / RCON 38/38；高清源存储/流发送见 [HD_STREAM_SERVER.md](HD_STREAM_SERVER.md)。
- 旧 `ClientDesignStore`/`DesignS2C` 的 16×16 三图同步保持原样；渲染器是否/何时切到独立通道由主代理/渲染成员决定。本通道不依赖、也不修改旧路径。
- 材质键要与旧 `material_0…15` 和对象多材质区分开：建议 `designId + "#" + slot`（允许 `#`），或若沿用 `material_N` 则同一键在旧/新管线保持一致；替换 revision 时新流带新 `revision` 即可。
- `COUPLING`：本包不引用任何 Minecraft/Forge 类（`GlTextureArrayBackend` 只引用 LWJGL 的 `org.lwjgl.opengl.GL11/GL12/GL30`），因此专用服务器不会加载 GL 类；`TextureChannelRuntime` 也只在客户端代码路径引用。

### 5.4 v0.2 网络入口桥 `TextureNetworkBridge` 与绑定契约复核（t15）

纯 Java 门面 `com.hzy.aidstudio.client.texture.TextureNetworkBridge`（不引用 Minecraft/Forge/LWJGL 类）。它把 S2C 的 `byte[]` 包体解码后交给通道入队，并容忍所有非法输入/异常。

**公共静态 API（精确签名）**

| 方法 | 语义 / 返回值 |
| --- | --- |
| `public static boolean header(byte[] body)` | 接受 `TextureStreamCodec.encodeHeader(header)` 的原始包体（无 `frame()` 4 字节前缀；长度 1..`MAX_HEADER_BYTES`=512）。true=通道已接受（开始新传输或取代同 key 旧进行中传输）；false=长度/解析错误、进行中重复 `transferId`、通道已关闭或内部异常。调用语句可忽略返回值（等同 void）；永不抛。 |
| `public static boolean chunk(byte[] body)` | 接受 `TextureStreamCodec.encodeChunk(packet)` 原始包体（无 frame 前缀；长度 1..`MAX_CHUNK_FRAME_BYTES`=263200）。true=已入 worker 队列；false=长度/解析错误、未知/已取消 transfer、越界/队列满由通道标记失败或异常。永不抛。 |
| `public static void reset()` | 清空当前 HD 会话：取消全部进行中传输（释放已分配槽）、释放全部驻留层、清空状态表、淘汰记录与 transfer 终态历史（`TextureChannel.resetSession()`）；保留通道实例、占位层与累计统计；通道未创建时 no-op（不触发 GL）。供登录全量同步开始 / reload / hdremove 后重发剩余源前调用。不重置桥累计计数。 |
| `public static void onLogout()` | 调 `TextureChannel.onLogout()`（同会话清理但**保留** transfer 终态历史以便 `statusOfTransfer` 诊断；与既有 `TextureChannelRuntime.onLogout()` 语义一致）；通道未创建时 no-op。 |
| `public static boolean forget(String materialKey)` | 彻底清除单个旧 key：取消进行中、释放驻留槽、删除进度/transfer 历史/淘汰记录；之后 `bindingFor(key)` 占位、`statusOf(key)==null`、`trackedKeys()` 不含它。返回是否清除过任何东西；null/空/未创建/不存在返回 false。 |
| `public static int retainOnly(java.util.Collection<String> keepKeys)` | 仅保留集合内 key，对其余 trackedKeys 做 forget 语义；null 视为空集。返回清除的 key 数。用于 HD 全量对账（替代整会话 Reset）。 |
| `public static TextureMemoryStats memoryStats()` | 显存/队列紧凑快照；通道未创建返回 `notCreated()`。不创建通道。 |
| `public static TextureChannelStats channelStats()` | 通道累计统计；未创建返回 `TextureChannelStats.empty()`。 |
| `public static TextureBridgeStats stats()` | 桥自身累计计数（见下）。 |
| `public static String lastError()` | 最近一次被拒/异常原因短描述，可为 null。 |

`TextureBridgeStats`：`headerCalls, headerAccepted, headerRejected(=calls-accepted), chunkCalls, chunkAccepted, chunkRejected, protocolErrors`（长度/解码层拒绝）、`channelExceptions`（通道访问/调用抛 Throwable 的次数）、`resets, logouts, forgottenKeys`（生效的 forget 次数）、`retainedClearedKeys`。累计计数无重置 API，观测时用差值。

`TextureMemoryStats`（`TextureChannel.memoryStats()` 同款）：`channelCreated, usedGpuBytes, gpuBudgetBytes, peakUsedGpuBytes, physicalBytes, residentMaterials, inFlightTransfers, queuedUploads, queuedWorkerChunks, maxQueuedWorkerChunks`；`budgetUsage()` 返回 `used/budget` 0..1（未创建=0），`hasResident()`。`queuedWorkerChunks = maxQueuedChunks - 信号量剩余许可`（已入队 worker 尚未释放的块数），`queuedUploads` = 等待/进行上传队列项数。

**线程契约与职责划分**

- **`header`/`chunk`/`reset` 必须在客户端主渲染线程调用**（Forge Net handler 用 `ctx.get().enqueueWork(...)`）。首次 `header/chunk` 会经 `TextureChannelRuntime.channel()` 懒创建 GL 后端并上传 3 张 16×16 占位层，需要当前 GL 上下文；此后通道的 `beginTransfer/acceptChunk` 本身线程安全，只做 O(1) 校验与入队。`reset/onLogout/forget/retainOnly/memoryStats/channelStats` 只用 `TextureChannelRuntime.existingChannel()`，**不创建通道、不触碰 GL**。
- 桥不创建线程、不解压、不解码 PNG、不分配显存、不上传、不注册任何网络消息；解压在 worker、GPU 分配/上传/LRU 在 `tickUploads()`（`ClientTickEvent`）、`bindingFor` 在渲染。它只做：长度上限 → `TextureStreamCodec.decodeHeader/decodeChunk` → `beginTransfer/acceptChunk` → 原子计数与 lastError。
- 异常容忍：`body==null`/空/超长/截断/尾随/坏版本/坏 mask/非法 key 字符/未知通道序号/载荷长度不符/随机垃圾都被解析层拒绝并计入 `protocolErrors`+rejected，不产生材质状态、不影响已就绪材质。合法格式但被通道拒绝（进行中重复头、未知/已取消/已结束 `transferId` 的分块、已关闭通道、越界/队列满）返回 false 并计入 rejected；通道访问器或调用抛任何 `Throwable`（含 `Error`）被捕获计入 `channelExceptions`，客户端不崩。
- **重复语义**：进行中重复头 → `beginTransfer` 返回 false，不取消/不重启当前传输、进度不变；重复分块 → `acceptChunk` 入队（返回 true），worker 幂等忽略（`duplicateChunks++`，不重复计进度）；已完成（READY/FAILED/CANCELLED/已淘汰）的 `transferId` 再发头会被通道当作同 key 的新请求（同 revision 也会重新上传并在提交后 generation 递增，旧 resident 在提交前继续显示）——发送端应使用单调递增 `transferId`；已结束 `transferId` 的分块被拒。
- **与 t14 `HdNet` 接线（runtime-engineer 在 `aidstudio:texture` 独立通道做服务端部分）**：S2C `HdResetS2C(空)`/`HdHeaderS2C(byte[] body)`/`HdChunkS2C(byte[] body)`；客户端 handler：

  ```java
  ctx.get().enqueueWork(() -> TextureNetworkBridge.header(body));   // HdHeaderS2C
  ctx.get().enqueueWork(() -> TextureNetworkBridge.chunk(body));    // HdChunkS2C
  ctx.get().enqueueWork(TextureNetworkBridge::reset);               // HdResetS2C（全量同步开始 / hdremove 后）
  ctx.get().setPacketHandled(true);
  ```

  `body` 直接取 `TextureStreamCodec.encodeHeader(header)` / `encodeChunk(packet)` 的返回（**不加** `frame()` 前缀）。`hdremove` 若只想清单个 key 可在主线程调 `TextureNetworkBridge.forget(key)`（或全量对账 `retainOnly(keys)`），无需整会话 Reset。首次 header 经桥进入的同一个主线程任务里懒创建 GL 通道，符合 §5.2 的 tick/登出既有接线（`ClientGameEvents` 已调用 `TextureChannelRuntime.tick()/onLogout()`）。
- **包内测试注入**：`installAccessForTesting(ChannelAccess)`（package-private）可替换通道访问器（返回内存后端通道或抛异常访问器），`TextureNetworkBridgeCheck` 用它做纯 CPU 验证；不属于运行时公共 API，测试结束必须传 null 恢复生产访问器。

**按 t6 `HdTexturePainter` 真实绑定需求复核 `bindingFor`（未改 UI/渲染文件）**

| t6/t16 用法 | 通道实际契约（`TextureNetworkBridgeCheck` 断言） |
| --- | --- |
| 无高清流时 `TextureChannelRuntime.existingChannel()==null` 就跳过 HD、不调用 `channel()` | 成立：`existingChannel()` 只读不创建。注意首次经桥 `header/chunk` 后通道被懒创建即非 null；`reset()/onLogout()` 保留实例（仍非 null，仅无驻留）；只有 `shutdown()` 才释放占位并把实例置空。之后应看 binding 而不是 existingChannel。 |
| 每帧 `TextureChannelRuntime.bindingFor(materialKey)`（来自 UI `image:"hd:<key>"` 去 `hd:` 后的 `hdMaterial`） | 返回非 null `TextureBinding`；命中 resident 时刷新 LRU 访问序并返回同一不可变对象。**不可跨帧缓存**（淘汰/替换/登出后旧槽会释放复用）。 |
| 未就绪/未知/null/失败/淘汰时 HdTexturePainter 仍能用三槽（检查 `texture()<=0` 会 return false） | 占位/未声明通道槽指向通道的 16×16 占位层：`texture>0`、`layer` 0..2、width=height=16，三槽非 null；`placeholder=true`、`materialId=null`、`revision=-1`、`generation=0`、`channelMask=0`、`isNative(type)=false`。 |
| 切 HD 条件 `!placeholder && isNative(ALBEDO) && 三槽 texture>0` | READY binding：`placeholder=false`、`materialId=key`、`revision=头里的 revision`、`generation` 每次提交递增、`channelMask=头 mask`；已声明通道 `isNative=true` 且槽为该通道真实尺寸；未声明通道 `isNative=false` 且槽为 16×16 占位层（normal/pbr 在 shader 中可采样占位槽，但不应视作真实 PBR 数据）。 |
| revision 更新 / key 字符集 / 清除旧 key | 同 key 新 revision 提交前仍返回旧 binding，提交后 `bindingFor` 自动返回新 revision + 新 generation（无需重载）；协议 key 允许 `[A-Za-z0-9_.:/#-]{1,96}`（`material_N`、`designId#0`、`blocks/clay` 均合法，UI `HD_KEY` 是其子集）；`forget(key)`/`retainOnly(keepKeys)` 后 `bindingFor(key)` 立即回到占位，状态与历史清空，显存/槽/物理页按现有 release 逻辑回收。 |
| 状态/显存 | `TextureChannelRuntime.channel().statusOf(key)` 仍可查进度/失败；`TextureNetworkBridge.memoryStats()`/`channelStats()` 或 `channel.statistics()` 查占用。 |

**通道新增方法（`TextureChannel`，均为线程安全的公开方法）**：`forgetKey(String): boolean`、`retainOnly(Collection<String>): int`、`trackedKeys(): Set<String>`、`memoryStats(): TextureMemoryStats`、`resetSession(): void`；`onLogout()` 原有行为不变（保留最近 transfer 终态历史，t21 后 `TextureChannelCheck` 的 899 断言依赖它）。`TextureProtocol.checkMaterialKey` 字符集加入 `/`（长度仍 1..96）。

## 6. 实测

### 6.1 测试（`TextureChannelCheck` / `TextureNetworkBridgeCheck` 等，纯 CPU）

环境：Windows 11 10.0 amd64，16 个逻辑 CPU，JDK 17.0.2（Oracle），2026-12-22 02:57–08:25 本地时间（t21 更新协议节断言并新增 `TextureArbitrarySizeCheck` 后重跑）；用 Gradle 编译产物（`aidstudio-forge/build/classes/java/{main,test}`）与独立 javac 产物运行。命令与日志复跑见 §6.3。

| 小节 | 断言数 | 耗时（一次实测） |
| --- | ---: | ---: |
| 协议/线格式/编码分块（含 shader 计数、`sampler2DArray`、t21 任意尺寸/非法边界/线性分块） | 254 | 396 ms |
| 异步状态机/占位/自动替换（256 三图） | 88 | 29 ms |
| 每 tick 上传预算与削片（256 两场景 + 1024 三图） | 172 | 195 ms |
| PNG 通道解码/损坏降级/可变尺寸 | 25 | 65 ms |
| 字节预算 LRU 淘汰/显存释放/超预算降级 | 54 | 226 ms |
| revision 自动替换/失败保留旧版 | 36 | 42 ms |
| 失败降级/损坏分块/背压/超时/GPU 失败重试 | 82 | 90 ms |
| 取代/取消/登出清理/重登 | 63 | 86 ms |
| 真实线程池并发乱序加载（4 材质，2 worker 线程 + 4 发送线程） | 40 | 53 ms |
| 64/256/512/1024 全尺寸与混合分辨率端到端 | 85 | 364 ms |
| **合计** | **899** | **约 1557 ms（独立产物；Gradle 产物约 1646 ms）** |

覆盖的关键行为（均有断言）：占位绑定在提交前/失败/淘汰/登出后立即可见且三张占位像素正确；`acceptChunk` 调用后未执行 worker 时 `bytesReceived` 仍为 0、不上传（证明网络线程不解码）；1024 三图 12 MiB 在默认 1 MiB/tick、256 KiB/片下正好 12 ticks、每 tick 4 片 1 MiB，`MemoryTextureBackend` 本 tick 实际上传字节等于返回值且不超预算；预算 64 KiB/tick 时自动削成每片 64 KiB×1 片；64 KiB 片/192 KiB 预算/3 片上限时严格 192 KiB/tick；LRU 按 `bindingFor` 访问序淘汰最久未用、释放槽并清零像素、空页整页删除（物理字节从 2105344 回到 8192）；单材质超预算 `FAILED(BUDGET_EXCEEDED)` 且不驱逐别人；revision 2 自动替换释放 rev1 槽、显存保持单份、rev3 失败保留 rev2、rev4 重试成功；zlib 损坏/PNG 截断/未声明通道/块越界/超限载荷/背压/超时/GPU 分配与上传异常均进入 FAILED 并有正确错误码，随后重试成功；同材质新头取代旧传输（接收阶段与 UPLOADING 阶段取消均释放槽、late 任务不回写）、登出释放 6 槽并把物理显存降回 8 KiB 占位页、late 任务执行后仍无泄漏；真实线程池下 4 个 256 三图材质乱序并发全部 READY、像素与源逐字节一致、`usedGpuBytes` 3 MiB、无重复释放；64/256/512/1024 三图与 1024/512/64 混合材质端到端像素一致。

**GL 常量反射核对（`GlConstantsCheck`，独立 main，2026-12-22 04:16–04:24 复核实测）**：反射读取 LWJGL 3.3.1 的 GL11/GL12/GL30 public static int 常量与 `GlTextureArrayBackend` 声明的 12 个 `GL_*` 静态字段，三方（期望 GL 枚举值、LWJGL 符号、后端字段）逐项比对；**57 断言 PASS，约 109 ms**。关键断言：`GL_TEXTURE_BINDING_2D_ARRAY = GL30.GL_TEXTURE_BINDING_2D_ARRAY = 35869 = 0x8C1D`；旧错值 `0x89F4`（35316）不等于该值且不在 GL11/GL12/GL13/GL14/GL15/GL20/GL30 的 public static int 枚举常量集合里；`GL_CLAMP_TO_EDGE = GL12.GL_CLAMP_TO_EDGE = 33071 = 0x812F`；核对表与后端 GL 字段一一覆盖（无遗漏/无多余）。运行需要 lwjgl-opengl/lwjgl core 与 `lwjgl-3.3.1-natives-windows.jar` 在 classpath（LWJGL 的 `GL11` 类静态初始化会加载 `lwjgl.dll`），无需创建 GL 上下文。

**t21 任意尺寸测试（`TextureArbitrarySizeCheck`，独立 main，纯 CPU 注入 MemoryTextureBackend，2026-12-22 08:13–08:25 本地时间实测）**：共 **1468 断言 PASS，总耗时 641 ms**（独立产物；Gradle 产物 668 ms；日志 `build/texture-check/arbitrary-size-check.log`、`arbitrary-size-check-gradle.log`）。分节：协议范围边界 17..1024 / 0·16·1025 拒绝 / Channel 与 PNG 任意尺寸（85 断言，192 ms）；17/48/100/257/777 非行对齐线性分块（4096B 与 PNG 1024B）乱序重组（701 断言，121 ms）；默认配置端到端 17/48/100/257/777 三图 + 混合 777/100/48 + PNG 100/33/384（205 断言，314 ms）；子行像素段与极小预算/片：256B per tick（100 单通道 157 ticks）、slice=256B（100 三图每 tick ≤8 片×256B）、混合 1000B/tick（100 三图 120 ticks，整行带与子行段混合）、48 三图 slice=256B（18 ticks，纯整行带）（477 断言，8 ms）。

**v0.2 网络桥测试（`TextureNetworkBridgeCheck`，独立 main，纯 CPU 注入 MemoryTextureBackend，2026-12-22 04:46–04:57 本地时间实测；t21 复跑仍全过）**：共 **439 断言 PASS，总耗时 134 ms**（独立产物；Gradle 产物 128 ms；t21 复跑独立产物 125 ms / Gradle 产物 131 ms；日志 `build/texture-check/bridge-check.log`、`bridge-check-gradle.log`）。各节断言数：未创建通道安全空操作 16；正常流经桥端到端 + HdTexturePainter 占位/READY/revision 契约 100；重复头/重复块/已完成 transferId 重用/迟到分块容忍 27；协议长度/截断/尾随/坏字段/随机垃圾/未知 transfer 容忍 125；通道访问器抛异常/Error 与已关闭通道 27；reset 与 onLogout 32；forget 与 retainOnly（驻留/WAITING/RECEIVING/FAILED/历史/重载）62；memoryStats 各阶段与桥计数 46；恢复生产访问器 4。

### 6.2 基准（`TextureChannelBenchmark`，本机 t21 实测；含任意/非 2 次幂代表尺寸）

环境：Windows 11 10.0 amd64，16 CPU，JDK 17.0.2，`maxHeapMB=8128`，2026-12-22 08:21–08:22 本地时间，日志 `build/texture-check/benchmark-t21.log`；每项 5 轮中位数（解码/上传/LRU 含预热）；数据为 `TextureTestSupport.pattern*` 生成的规律渐变/结构噪声 RGBA8（`patternAlbedo` 带 alpha 变化），**压缩率只代表这类数据**。t21 起尺寸采样为 `{17, 48, 100, 256, 512, 777, 1024}`（边界 + 非 2 次幂/奇数代表），PNG 采样 `{100, 256, 512, 777}`；上传/LRU 仍以 1024 三图与 40×256 三图为代表。命令与原始日志见 §6.3。

**服务端编码 + zlib 分块（三图 RAW，deflateLevel=6）**

| 尺寸 | 原始字节 | 压缩后字节 | 压缩比 | 分块数 | 中位数耗时 | 吞吐（原始数据） |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 17 | 3,468 | 1,114 | 0.321 | 3 | 0.057 ms | 58.0 MiB/s |
| 48 | 27,648 | 7,919 | 0.286 | 3 | 0.272 ms | 97.0 MiB/s |
| 100 | 120,000 | 29,298 | 0.244 | 3 | 1.287 ms | 88.9 MiB/s |
| 256 | 786,432 | 202,541 | 0.258 | 12 | 8.443 ms | 88.8 MiB/s |
| 512 | 3,145,728 | 651,691 | 0.207 | 48 | 33.752 ms | 88.9 MiB/s |
| 777 | 7,244,748 | 1,388,750 | 0.192 | 111 | 80.138 ms | 86.2 MiB/s |
| 1024 | 12,582,912 | 2,360,777 | 0.188 | 192 | 131.872 ms | 91.0 MiB/s |

**客户端接收入队 + worker 解压/解码（手动单线程执行，不含 GPU 上传）**

| 尺寸 | 解压/解码 RGBA 字节 | 分块数 | 中位数耗时 | 吞吐（RGBA） |
| ---: | ---: | ---: | ---: | ---: |
| 17 | 3,468 | 3 | 0.060 ms | 54.8 MiB/s |
| 48 | 27,648 | 3 | 0.092 ms | 287.9 MiB/s |
| 100 | 120,000 | 3 | 0.277 ms | 412.7 MiB/s |
| 256 | 786,432 | 12 | 1.478 ms | 507.4 MiB/s |
| 512 | 3,145,728 | 48 | 5.751 ms | 521.6 MiB/s |
| 777 | 7,244,748 | 111 | 14.462 ms | 477.7 MiB/s |
| 1024 | 12,582,912 | 192 | 22.746 ms | 527.6 MiB/s |

**PNG 解码（ImageIO → RGBA8，工作线程内 CPU 部分）**

| 尺寸 | PNG 文件字节 | 解码后字节 | 中位数耗时 | 吞吐（RGBA） |
| ---: | ---: | ---: | ---: | ---: |
| 100 | 28,471 | 40,000 | 3.307 ms | 11.5 MiB/s |
| 256 | 197,256 | 262,144 | 7.455 ms | 33.5 MiB/s |
| 512 | 634,220 | 1,048,576 | 38.819 ms | 25.8 MiB/s |
| 777 | 1,329,212 | 2,414,916 | 73.631 ms | 31.3 MiB/s |

**每 tick 上传调度（1024 三图 12 MiB，`MemoryTextureBackend` 堆内 arraycopy 模拟，不是真实 GL）**

| 配置 | 上传字节 | ticks | 5 轮中位总耗时 | 单 tick 最大耗时的中位数 | 说明 |
| --- | ---: | ---: | ---: | ---: | --- |
| 默认：1 MiB/tick，256 KiB/片，≤8 片 | 12,582,912 | 12 | 3.18 ms | 1470.8 µs | 模拟调度+堆数组分配/拷贝；平均约 0.26 ms/tick |
| 受控：64 KiB/tick，64 KiB/片，≤1 片 | 12,582,912 | 192 | 2.56 ms | 1051.4 µs | 每 tick 仅 1 次 upload 调用 |

说明：模拟后端第一 tick 会为 3 个 1024 层分配 12 MiB 像素数组，故单 tick 最大值主要来自首次分配/缺页，而非稳态上传；**真实 `glTexSubImage3D` 驱动耗时未测**，不能用此表推断游戏帧率。

**字节预算 LRU 压力（40 个 256 三图材质各 768 KiB，预算 8 MiB，可驻留 10 个，每加载一个后访问上一个）**

| 指标 | 实测值 |
| --- | ---: |
| 淘汰次数 | 30 |
| 最终驻留材质 / 已淘汰 | 10 / 30 |
| 最终 `usedGpuBytes` | 7,864,320（7.5 MiB ≤ 8 MiB） |
| `MemoryBackend.slotsReleased()` | 90（30 材质×3 槽） |
| 最终 `physicalBytes` | 8,396,800（8 MiB：4 页×2 MiB + 8 KiB 占位页） |
| 40 材质总耗时（含每材质接收/解码/上传一 tick） | 101.33 ms |
| 平均每材质 | 2,533 µs |
| 断言校验 | 淘汰数=30、驻留=10、无重复释放、末材质像素与源一致 |

### 6.3 复跑命令

**Gradle 编译（工程内）**：本机 `gradle` 不在 PATH；使用缓存中的 Gradle 8.14。注意 `GRADLE_USER_HOME` 用默认 `C:\Users\hzy\.gradle`（voxy 目录下的 `.gradle-home` 缺 foojay/gson 离线缓存，会报 `No cached version available for offline mode`），`JAVA_HOME=C:\mcdev\jdk-17.0.2`：

```powershell
$g = 'C:\Users\hzy\.gradle\wrapper\dists\gradle-8.14-bin\38aieal9i53h9rfe7vjup95b9\gradle-8.14\bin\gradle.bat'
$env:JAVA_HOME = 'C:\mcdev\jdk-17.0.2'
$env:GRADLE_USER_HOME = 'C:\Users\hzy\.gradle'
& $g -p aidstudio-forge compileJava compileTestJava --offline --console=plain
```

**运行测试 / 基准（用 Gradle 编译产物）**：

```powershell
$cp = 'aidstudio-forge\build\classes\java\test;aidstudio-forge\build\classes\java\main'
$j = 'C:\mcdev\jdk-17.0.2\bin\java.exe'
& $j '-Dfile.encoding=UTF-8' '-Dsun.stdout.encoding=UTF-8' -cp $cp com.hzy.aidstudio.client.texture.TextureChannelCheck
# 期望末行：ALL PASS  断言=899  总耗时=约 1.6s
& $j '-Dfile.encoding=UTF-8' '-Dsun.stdout.encoding=UTF-8' -cp $cp com.hzy.aidstudio.client.texture.TextureArbitrarySizeCheck
# 期望末行：ALL PASS  断言=1468  总耗时=约 0.6s（17..1024 任意尺寸/非 2 次幂/子行上传，纯 CPU）
& $j '-Dfile.encoding=UTF-8' '-Dsun.stdout.encoding=UTF-8' -cp $cp com.hzy.aidstudio.client.texture.TextureNetworkBridgeCheck
# 期望末行：ALL PASS  断言=439  总耗时=约 0.1s（纯 CPU，注入内存后端通道，无需 LWJGL/GL）
& $j '-Dfile.encoding=UTF-8' '-Dsun.stdout.encoding=UTF-8' -cp $cp com.hzy.aidstudio.client.texture.TextureChannelBenchmark
# 输出 ENC/DECODE/PNG/UPLOAD/LRU 行与 BENCH_METRIC key=value 行
```

**GL 常量反射核对（需要 LWJGL 3.3.1 opengl/core jar 与 Windows natives jar；无需 GL 上下文）**：

```powershell
$lw = 'C:\path\to\lwjgl-opengl-3.3.1.jar;C:\path\to\lwjgl-3.3.1.jar;C:\path\to\lwjgl-3.3.1-natives-windows.jar;C:\path\to\lwjgl-opengl-3.3.1-natives-windows.jar'
& $j '-Dfile.encoding=UTF-8' '-Dsun.stdout.encoding=UTF-8' -cp "$cp;$lw" com.hzy.aidstudio.client.texture.GlConstantsCheck
# 期望：[PASS] GL 常量符号来源与取值核对  断言=57  耗时=约 100 ms
```

**独立 JDK 编译核心（不经 Gradle；`GlTextureArrayBackend` 需 LWJGL 3.3.1 的 `lwjgl-opengl` 与 `lwjgl` core jar）**：

```powershell
javac -encoding UTF-8 --release 17 -Xlint:all -cp "lwjgl-opengl-3.3.1.jar;lwjgl-3.3.1.jar" -d OUT aidstudio-forge/src/main/java/com/hzy/aidstudio/client/texture/*.java
```

本次验证记录：独立 `javac -Xlint:all` 编译核心 30 个源文件 exit 0（无警告）；Gradle `compileJava compileTestJava` BUILD SUCCESSFUL（compileTestJava 执行，含 `src/verify/java` 下本包 8 个测试/基准源文件）；`TextureChannelCheck` 在 Gradle 产物上 `ALL PASS 断言=899`（t21 更新后；t15 时为 836）；基准 t21 重跑 exit 0（日志 `benchmark-t21.log`，见 §6.2）；`Select-String` 扫描 `client/texture/*.java` 中的 `TextureManager|blocks.atlas|ResourceLocation|DynamicTexture|net.minecraft|com.mojang` 仅命中注释 1 行（`GlTextureArrayBackend` 的类注释），无代码引用（默认图集无关）。基准原始日志与检查日志在构建产物目录 `aidstudio-forge/build/texture-check/`（`benchmark-t21.log`、`check-t21*.log`、`arbitrary-size-check*.log`、`bridge-check-t21*.log`、`gl-constants-check-t21.log` 等，非源码交付）。

t15 复核（v0.2 网络桥，2026-12-22 04:46–04:57 本地时间）：独立 `javac -Xlint:all` 核心 30 源文件 exit 0（无警告）、测试 7 源文件 exit 0；`TextureChannelCheck` 重跑 `ALL PASS 断言=836`（独立产物 1544 ms → `check-t15.log`；Gradle 产物 1544 ms → `check-t15-gradle.log`）；新增 `TextureNetworkBridgeCheck` `ALL PASS 断言=439`（独立产物 134 ms → `bridge-check.log`；Gradle 产物 128 ms → `bridge-check-gradle.log`）；`GlConstantsCheck` 在 Gradle 产物重跑 `ALL PASS 断言=57`（105 ms → `gl-constants-check-t15.log`，需 LWJGL+natives jar）。

Gradle 复核（2026-12-22 04:56）：`gradle -p aidstudio-forge compileJava compileTestJava --offline` **BUILD SUCCESSFUL in 21s**（1 条既有 deprecation 提示来自 `AIStudio.java:108` 的 `FMLJavaModLoadingContext.get()`，非本包）；编译产物含 `TextureNetworkBridge`/`TextureMemoryStats`/`TextureBridgeStats`/`TextureChannel` 新方法。首次尝试时遇到 runtime-engineer 并行编辑中的 `AiStudioCommand.java` 语法错误，待其保存后复跑成功（非本包问题，未改其文件）。只读核对 t14 的 `HdNet.java`：已导入并调用 `TextureNetworkBridge.reset()/header(payload)/chunk(payload)`，三个 S2C handler 均在 `ctx.get().enqueueWork(...)`（客户端 `DistExecutor.unsafeRunWhenOn`）主线程调用，符合 §5.4 线程契约；全工程编译通过（含 `HdNet.java`）。

t13 复核（2026-12-22 04:16–04:24）：`javap -constants` 对 LWJGL 3.3.1（工程 `runtimeClasspath` 实测版本，3.3.3 常量一致）核对 `GL30.GL_TEXTURE_BINDING_2D_ARRAY = 35869`、`GL30.GL_TEXTURE_2D_ARRAY = 35866`、`GL11.GL_RGBA8 = 32856`、`GL11.GL_RGBA = 6408`、`GL11.GL_UNSIGNED_BYTE = 5121`、`GL11.GL_TEXTURE_MAG_FILTER = 10240`、`GL11.GL_TEXTURE_MIN_FILTER = 10241`、`GL11.GL_TEXTURE_WRAP_S = 10242`、`GL11.GL_TEXTURE_WRAP_T = 10243`、`GL11.GL_NEAREST = 9728`、`GL11.GL_LINEAR = 9729`、`GL12.GL_CLAMP_TO_EDGE = 33071`（GL11 无此常量）、`GL11.GL_NO_ERROR = 0`；0x89F4(35316) 在 GL11/12/13/14/15/20/30 中无匹配常量。`GlConstantsCheck` 反射核对 `ALL PASS 断言=57`（日志 `gl-constants-check.log`）；`TextureChannelCheck` 重跑 `ALL PASS 断言=836`（日志 `check-t13.log` / `check-gradle-t13.log`）；修复后 `GlTextureArrayBackend.java` 不含任何 GL 十六进制字面量（仅剩 key 打包用的 `0xffffffffL` 无符号扩展掩码与 PNG 签名/位运算属于非 GL 代码）；Gradle `compileJava compileTestJava --offline` BUILD SUCCESSFUL；独立 javac 核心与测试 exit 0。

t21 复核（任意整数边长 17..1024，2026-12-22 08:13–08:25 本地时间）：`TextureProtocol` 从固定档位 `{64,256,512,1024}` 改为 `MIN_SIZE=17` / `MAX_SIZE=1024` 的连续范围（`isAllowedSize` 范围判断；移除 `ALLOWED_SIZES` 固定档位数组与 `TextureTransferHeader` 的 RAW 整行对齐限制）；`TextureChannel` 上传调度新增子行像素段 `uploadSpan`（`TextureGpuBackend` 默认方法，Memory/GL 后端实现；GL 端沿用 off-heap `MemoryUtil` buffer 与 pixel-store/数组绑定保存恢复；原整行带 `upload` 与 `uploadSpan` 共用 `uploadRegion`），预算/片小于一行时仍可推进；`GlTextureArrayBackend`/`MemoryTextureBackend` 按 `(w,h)` 分桶对任意整数尺寸通用（无 2 次幂假设）。独立 `javac -Xlint:all` 核心 30 源文件 exit 0（无警告）、测试 8 源文件 exit 0；独立产物：`TextureChannelCheck` ALL PASS **899**（1557 ms）、`TextureArbitrarySizeCheck` ALL PASS **1468**（641 ms）、`TextureNetworkBridgeCheck` ALL PASS **439**（125 ms）、`GlConstantsCheck` 57（独立产物未重跑，代码未触碰 GL 常量）；基准 `TextureChannelBenchmark` exit 0（日志 `benchmark-t21.log`，7 个尺寸 ENC/DECODE、4 个 PNG 尺寸，见 §6.2）。Gradle `compileJava compileTestJava --offline`：**BUILD SUCCESSFUL in 26s**（既有 deprecation 提示 AIStudio.java:108/HdNet.java:26/Net.java:25，非本包）；在 Gradle 产物上重跑四个测试：`TextureChannelCheck` **899 PASS**（1646 ms → `check-t21-gradle.log`）、`TextureArbitrarySizeCheck` **1468 PASS**（668 ms → `arbitrary-size-check-gradle.log`）、`TextureNetworkBridgeCheck` **439 PASS**（131 ms → `bridge-check-t21-gradle.log`）、`GlConstantsCheck` **57 PASS**（117 ms → `gl-constants-check-t21.log`）；合计 **2863 断言 PASS**。未改服务端 `HdSourceStore.java`（其 `TextureProtocol.isAllowedSize` 调用现在自动接受 17..1024，错误文案仍写旧档位，属 runtime 文件）、未改 design-toolsmith JS 工具/文档与 UI/渲染文件。

## 7. 未测与能力边界清单

- **真实 GL 后端已验证范围**：v0.2 真实 Forge 1.20.1 + NVIDIA GPU 探针已在**旧四档 64/256/512/1024** 上实际运行 `GlTextureArrayBackend` 分配/上传/绘制（90 条 `upload-ok`、`unified shader ready program=15`、三条 `HD active` 与截图；两次崩溃修复见 §4.4/REAL_CLIENT_VALIDATION.md）。**t21 新增的任意整数/非 2 次幂尺寸（48/100/384/777 等）与 `uploadSpan` 子行偏移上传仍只有纯 Java 测试（MemoryTextureBackend 模拟）+编译验证，没有真实 GPU 实机证据**——OpenGL 3.0+ 核心理论上支持 NPOT 纹理数组与任意 `glTexSubImage3D`，建议最终重打后用 48/100/384/777 做 hdput→客户端显示冒烟。不同 GPU/驱动（Intel/macOS/OpenGL 兼容层）、真实驱动调用耗时、GL 上下文丢失恢复、资源重载与 Oculus/Embeddium 等外置模组兼容仍未验证。
- **GL 常量/错误清理的实机边界**：`drainGlErrors()` 每次分配/上传前会消费同线程先前挂起的 GL 错误（其它模块的诊断输出可能因此少一条），每片上传多一次 `glGetError` 可能影响驱动流水线（v0.2 小场景日志 aidstudio WARN/ERROR 为 0，但未做大场景耗时测量）；若测得上传统开销，可改为仅在分配/调试时检查或去掉每片同步查错。绑定恢复/像素存储恢复逻辑在 v0.2 旧四档实机上传/绘制中未见异常，但不同驱动与任意 NPOT/子行路径未实机逐一回读验证。
- **统一 shader 已接入默认方块世界渲染（t16/v0.2）**：`IndieTextureShaders` 仍是 GLSL 参考/UI `HdTexturePainter` 用模板；默认标准整砖/半砖/楼梯与 OBJECT 表面由 `HdBlockRenderer` 的独立统一 shader 实际游戏内编译/激活（日志 `unified shader ready program=15`、三条 `HD active`、截图），真实采样 albedo/normal/PBR 三通道数组；固定方向光/半角、AO/roughness/metalness/emissive 近似，**无阴影/反射/真实 BRDF/lightmap/昼夜/色调映射，不是完整 PBR**（半透明写深度未排序、无 mipmap）。未就绪/失败/淘汰回退 `ClientDesignStore` 的 16×16 原版管线。
- **v0.2 服务端/网络已接入并实机验收（旧四档）**：t14 的 `HdSourceStore/HdSendQueue/HdStreamService/HdNet` 在独立 `aidstudio:texture` v1 做存储、每玩家限速分块（每 tick ≤2 chunks/≤384 KiB）、登录延迟 20t 先 Reset、hdput 新 revision 全流替换、hdremove Reset+重发剩余、断线清理；真实客户端日志 90 条 `upload-ok` 与 `unified shader ready`/`HD active` 证明收包→桥→解码→上传→绘制闭环。传输仍无重传/断点续传/磁盘缓存；`OVERPRESSURE`/`TIMEOUT`/GPU 失败需上层用新 transferId 重发整条流；服务端编码/PNG 校验/写盘同步在服务端线程、未做异步编码池；每玩家待发流上限 32（>32 登录截断）；多玩家/网络丢包/长期运行未压测。
- **v0.2 桥/清理语义边界**：桥的线程契约是“Net handler 必须 `enqueueWork` 到客户端主渲染线程后再调 `header/chunk/reset`”；若违反并在非渲染线程首次调用 `header/chunk`，`TextureChannelRuntime.channel()` 的 GL 占位层懒创建可能失败（异常会被桥捕获计入 `channelExceptions`，但 GL 状态是否被破坏不由桥保证）。`TextureBridgeStats` 为进程级累计值，无清零 API（看差值）。`reset()`（`resetSession`）清空 transfer 终态历史并保留累计统计与桥计数；`onLogout()`（以及 `ClientGameEvents` 直接调用的 `TextureChannelRuntime.onLogout()`）保留最近 transfer 终态历史，`trackedKeys()` 可能仍含历史 key，需要彻底清空时再用 `forget()`/`retainOnly()` 或让 runtime 改调 `resetSession()`。已完成的同 `transferId` 再发头会被当作同 key 新请求（非拒绝）；发送端应确保 `transferId` 进程内单调不复用。v0.2 真实客户端（单玩家、旧四档、小场景）已验证正常主线程路径，并发/重连异常/其它驱动仍未逐一实机验证。
- **显存预算的边界**：预算按逻辑 RGBA8 字节（不含 mipmap），t21 任意尺寸按 `Σ size²×4` 计（例如 777 三图 7,244,748 字节；混合 777/100/48 为 2,464,132 字节）；后端页是 8 层粒度，物理占用可能高于逻辑预算（例如 1024 页 32 MiB，放 3 层逻辑 12 MiB 时物理 32 MiB；777 页≈18.4 MiB 放 3 层逻辑≈6.9 MiB）；每种不同边长各占一个页桶，尺寸种类多时桶碎片更大；`MemoryTextureBackend.physicalBytes()` 反映了这种差异，但 GL 实际驱动分配可能还有对齐/驱动开销（未测）。没有压缩纹理（ASTC/ETC/BC）、没有 mipmap/各向异性、没有 sRGB 区分、没有按通道格式压缩（normal 两通道等）。
- **每 tick 预算限制不了驱动耗时**：调度器保证每 tick 的 `uploadBytesPerTick` 字节与 `maxSlicesPerTick` 次 `backend.upload`/`uploadSpan` 调用上限，但一次 `glTexSubImage3D` 的真实耗时取决于显卡/驱动/传输路径，未测；如果单次调用超过帧预算，需要把 `sliceBytes`（从而每片字节）调小或改 PBO 异步上传。首次为一帧之外分配页也可能有临时驱动开销（`reserveGpuLocked` 的 `allocate` 一并计入该 tick）。子行段在行尾/预算/片上限处可能小于 `sliceBytes`；预算小于一行时仍可推进但 ticks 显著增多（如 100×100 单通道 256B/tick 需 157 ticks，纯 CPU 测试实测）。`uploadSpan` 的 GL 子行偏移未实机验证。
- **未测的运行时场景**：真实 Netty 网络下的吞吐/延迟/丢包、多玩家同时入服、长时间运行 GC/碎片、上百材质/大尺寸压力、断线重连风暴、资源重载竞态、GL 上下文重建、其它 GPU/驱动/模组组合。v0.2 真实 GPU 实机只覆盖 854×480 探针、单玩家、旧四档 64/256/512/1024 小场景；t21 任意非 2 次幂尺寸/子行上传与 `uploadSpan` 仅纯 CPU 测试+编译。纯 CPU 测试只证明调度/解码/预算/LRU/状态机逻辑与模拟后端行为，不能外推为大场景性能。
- **协议与现有数据关系（t21）**：HD 协议合法载荷为 **17..1024 任意整数方形边长**（`TextureProtocol.MIN_SIZE=17`、`MAX_SIZE=1024`、`isAllowedSize(int)`）；16 及以下不进入 HD 通道，仍走默认 16×16 路径。现有定义只有 16×16 RGBA（每张 1024 字节），不能直接作为 HD 载荷（`ChannelSpec` 会拒绝）；高清源由 AI 按需给出（任意尺寸），服务端 `HdSourceStore` 通过 `isAllowedSize` 自动接受 17..1024，但它的错误文案/注释、`docs/HD_STREAM_SERVER.md`、design-toolsmith 的 JS raster/生成工具若仍写固定档位需另行同步（不属 t21 修改范围）。`materialId` 约定/设计修订与材质键的映射也需主代理统一。
- **v1 协议语义扩展与版本（t21）**：`protocolVersion` 仍为 `"1"`（0.2 未发布；wire 字段与布局不变：每通道 `size` 仍是 i32）。语义变化：`size` 校验从固定档位 `{64,256,512,1024}` 放宽为 17..1024 任意整数；`chunkRawBytes` 仍须 1024..262144 且 256 的倍数，但**移除了 RAW 分块必须按 `size*4` 整行对齐的校验**。不兼容性：旧版按固定档位/行对齐校验的构建会拒绝非档位（48/100/384/777）或非行对齐块大小；v0.2 两端统一使用新构建。`TextureProtocol.ALLOWED_SIZES` 固定档位数组已移除（改为 `MIN_SIZE/MAX_SIZE/isAllowedSize`）。`chunkRawBytes` 仍非任意值；PNG 通道仍受 8 MiB 文件字节上限与 IHDR 尺寸必须等于声明 `size` 约束；HD 上限 1024（`size²×4=4 MiB`/层）；占位层固定内部 16×16 不经 HD 尺寸校验。
- **t21 子行上传边界**：`uploadSpan` 为 `TextureGpuBackend` 新增默认方法；Memory 与 GL 后端已实现，其它自定义后端默认只支持整行段（否则抛 `UnsupportedOperationException`，由调度器标 `FAILED(GPU_ERROR)`）。`uploadBytesPerTick` 不是 4 的倍数时，末尾不足 4 字节的余数留到下一 tick（不会超预算）；子行段受行尾限制可能小于 `sliceBytes`，会使切片/tick 数增加；默认配置下 17..1024 任意尺寸通常走整行带、偶发预算余数用子行段填满（777 三图默认约 8 ticks；100 三图 1000B/tick 恰 120 ticks；具体见 §6）。纯 CPU 测试已覆盖，但真实 GL 子行偏移/非 2 次幂纹理未实机验证。
- **LRU/绑定的使用约束**：`bindingFor` 命中刷新访问序；渲染端若跨帧缓存 `TextureBinding` 而不每帧重新查询，淘汰/替换后旧 `GpuSlot` 已被释放或复用（可能画错/采到新材质）——必须每帧查询。淘汰只看 resident，不淘汰 `UPLOADING`；同一时刻只推进一个上传流（FIFO），没有优先级/取消正在进行的 inflate。
- **后端异常注入的覆盖**：`MemoryTextureBackend.failUploadAfter` 只注入一次上传失败；`failNextAllocate` 只覆盖首次 `allocate` 失败（多个通道中后续通道失败的回滚分支已实现但未单独注入测试）。
- **性能数据代表性**：基准数据是测试用规律 pattern（低熵渐变）的 RGBA8 RAW；任意真实贴图（尤其高熵照片/噪声）压缩率与耗时不同，PNG 编码/解码耗时随内容变化；基准只测单线程 worker 路径（并发由功能测试覆盖，没有多线程吞吐基准）。

## 8. 主要 API 速查

| 用途 | 调用 |
| --- | --- |
| 构造源并校验 | `TextureSource.builder(materialKey, revision).chunkRawBytes(?)? .raw(type,size,bytes)/.png(type,size,pngBytes) … .build()` |
| 编码/流式发送 | `TextureStreamEncoder.encode(source, transferId[, level])` → `EncodedStream(header, chunks)`；`stream(source, transferId, level, ChunkSink)` |
| 头/块线格式 | `TextureStreamCodec.encodeHeader/decodeHeader/encodeChunk/decodeChunk/frame/unframe` |
| 尺寸校验（t21） | `TextureProtocol.MIN_SIZE=17`、`MAX_SIZE=1024`、`isAllowedSize(int)`（17..1024 任意整数为 true；0/16/1025 等 false）；`ChannelSpec.raw(int)` / `ChannelSpec.png(int,int)`；16 及以下走默认 16×16 路径 |
| v0.2 网络入口桥（t15） | `TextureNetworkBridge.header(byte[])`、`chunk(byte[])`、`reset()`、`onLogout()`（主线程调用；返回 boolean 可忽略、永不抛）；`forget(key)`、`retainOnly(Collection<String>)`、`memoryStats()`、`channelStats()`、`stats()`、`lastError()` |
| 客户端网络入口 | `TextureChannel.beginTransfer(TextureTransferHeader)`、`acceptChunk(TextureChunkPacket)`（`TextureChannelRuntime.channel()` 取运行时实例） |
| 主线程 tick / 登出 | `TextureChannelRuntime.tick()` / `onLogout()` / `shutdown()`；底层 `channel.tickUploads([nowNanos])` |
| 渲染取绑定 | `TextureBinding b = channel.bindingFor(materialId)`；`b.placeholder()`、`b.revision()`、`b.generation()`、`b.channelMask()`、`b.isNative(type)`、`b.slot(type)` → `GpuSlot(handle, texture, layer, width, height, bytes)` |
| 状态/进度 | `statusOf(materialId)`、`statusOfTransfer(transferId)`、`allStatuses()`、`statistics()`、`residentRevision(id)`、`evictionHistory()` |
| 释放/清理 | `releaseMaterial(materialId)`（删除设计时，保留 EVICTED 状态）、`forgetKey(materialId)`（彻底删 key 状态/历史）、`retainOnly(keepKeys)`、`resetSession()`、`onLogout()`、`close()` |
| 配置 | `TextureChannelConfig.defaults()` + `.withGpuBudgetBytes(...)`、`.withSliceBytes(...)`、`.withUploadBytesPerTick(...)`、`.withMaxSlicesPerTick(...)`、`.withTransferTimeoutNanos(...)`、`.withMaxQueuedChunks(...)` |
| 后端 | `TextureGpuBackend` 接口；`MemoryTextureBackend(8)`（测试/基准）；`GlTextureArrayBackend(8)`（真实 GL，仅编译验证）；`TextureChannelRuntime.GL_LAYERS_PER_PAGE=8` |
| 统一 shader 参考 | `IndieTextureShaders.VERTEX_SOURCE/FRAGMENT_SOURCE`、uniform 名常量、`shaderProgramCount(n)==1` |

默认运行时：`TextureChannelRuntime.channel()` = `TextureChannelConfig.defaults()` + `GlTextureArrayBackend(8)` + 内置 2 守护线程池（`aidstudio-texture-1/2`）；首次调用需在 GL 上下文可用的客户端渲染线程。
