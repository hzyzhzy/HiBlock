# HD 默认方块逐帧顶点重建/上传优化（t19）

> 范围：仅 `client/hd/*`、`client/ui/GlStateGuard`（内部 run 重构，行为不变）、`client/ClientGameEvents`/`ClientSetupEvents`（登出/资源重载清缓存钩子）、纯 Java 测试与文档；**未改 Net/服务端/t8 内部**。真实 GPU 实机结论见 §6（如实披露：本次实机样本**未加载 HD**，不能作为 HD 负载 FPS 证据）。

## 1. 优化前瓶颈（t16 代码，基线剖析）

`HdBlockRenderer.tryDraw` 每帧、每个 HD BlockEntity、每个材质：
1. `buildVertices(...)`：遍历 `StudioGeometry.Mesh` 的 Part，重新计算面 TBN/tint/光照，**新分配 `float[quadCount * 6 * 16]`**，逐顶点写 16 个 float（Position/Normal/Tangent/Bitangent/UV/Tint/Light）。
2. `BufferUtils.createFloatBuffer` 每帧新建 direct FloatBuffer，复制顶点；`glBufferData(GL_ARRAY_BUFFER, …, GL_DYNAMIC_DRAW)` 全量重传 VBO（即使静态几何和光照都没变）。
3. 每材质逐步 `glBindVertexArray/glUniform/glDrawArrays`；标准整砖/半砖/楼梯每个方块都是同样的小网格（6/6/10 quads），却每个 BE 每帧重做全部步骤。
4. 每 BE 还有 `new MaterialSlots[]`、`new float[16]` MVP、`lightDir()/halfDir()` clone、`BlockPos.containing` 每 quad 新对象、`GlStateGuard.runWorldWithSavedState` 的捕获 lambda 等小分配。

纯 CPU 基准的“旧路径”按上述第 1~2 步等价复现（16-float 顶点构建 + 共享 staging 拷贝模拟上传，不含真实 JNI/driver 成本）。

## 2. 算法与数据结构

### 2.1 静态几何缓存 `HdGeometryCache`（纯 Java）

- **缓存键**：`StudioGeometry.Mesh` 对象身份（`IdentityHashMap`）。标准形态由 `StandardShapes.MESHES` 固定复用（整砖/半砖/楼梯等少量 Mesh 全局共享）；OBJECT 的 Mesh 由 `ClientDesignStore.Entry.objectMesh()` 按设计 revision 缓存，新 revision → 新 Mesh → 新条目；旧条目由 LRU/清理淘汰。**半砖/楼梯朝向等 BlockState 差异已在 Mesh 层区分**。
- **缓存内容**（每 Mesh 每材质一个 `MaterialMesh`）：
  - `staticVertices`：15 floats/顶点（Position3, Normal3, Tangent3, Bitangent3, UV0(2), Tint1），即旧 16-float 布局去掉 Light 后的前 15 个 float，逐值 bit-identical（测试对比 legacy 构建）。每 quad 展开 2 三角形 6 顶点。
  - `quadCenters`：3 floats/quad（局部中心，供 OBJECT 逐 quad 采样光照）。
  - `lightVertices`（1 float/顶点）+ `lightBuckets`（1 byte/quad，初值 -1）：仅 OBJECT 使用；标准方块不写这两者。
  - `bytes`：精确字节估算（见 §3）。
- **构建一次**：`buildMaterial` 只在 `getOrCreate` 未命中时调用；命中只做一次 identity lookup + 递增访问号（不分配）。

### 2.2 GL 缓冲布局：每材质静态 VAO/VBO，光照分离

- 每个缓存材质首次绘制时创建 **静态 VBO**（`GL_STATIC_DRAW`，15-float stride=60B）与 **uniform VAO**（属性 0..5：Position0/ Normal12/ Tangent24/ Bitangent36/ UV48/ Tint56；**属性 6 Light 不启用**）。静态顶点只上传这一次。
- **标准方块（整砖/半砖/楼梯）**：一个 BE 的全部 quad 使用同一个 `packedLight` → 光照值直接换算成 0..15 光照桶，作为 **shader uniform**（`uLightUniform=1`、`uLightLevel=bucket/15`）在每次绘制前设置；顶点着色器 `vLight = uLightUniform > 0.5 ? uLightLevel : Light;`。**零光照 VBO、零光照数组写、零 light 上传**；每 BE 每材质只做一次缓存命中 + 计算一个桶值 + `glBindVertexArray(staticVao)` + `glDrawArrays`。
- **OBJECT**：世界光照按顶点可能不同，仍每帧逐 quad 用局部中心采样世界光照（`WorldLightSampler` 使用可复用 `BlockPos.MutableBlockPos`，无每 quad 新 BlockPos；行为含 `sampled != 0 ? sampled : basePackedLight` 回退）。采样结果先与该 Mesh 缓存的 `lightBuckets` 比较：**只有至少一个 quad 桶变化**才重写 `lightVertices`（每 quad 6 顶点同值），调用 `glBufferSubData` 只上传 1 float/顶点（旧路径 16 floats/顶点全量）。首次以 OBJECT 模式绘制时按需创建 **lit VAO**（共享同一 staticVbo 的属性 0..5 + 属性 6 指向专用 `lightVbo`，`GL_DYNAMIC_DRAW`）并上传初始光照；`uLightUniform=0` 使用逐顶点属性。
- **光照桶无损**：原版 packed light 的 block/sky 字段是光照等级 0..15 ×16，`max(block,sky)/240 == bucket/15`（bucket=max 等级）；`HdBlockShading.lightBucket/packedLightBrightness/bucketBrightness` 对全部 16×16 组合测试误差 <1e-6。非 16 倍数的 packed 值（正常渲染不会出现）最多产生 1/15 的桶化误差。
- **流式回退**：若单个 Mesh 估算字节 > `maxBytes`（或缓存无法容纳）→ `getOrCreate` 返回 null，`HdBlockRenderer` 走与旧版相同的每帧 `buildTransientVertices`（16-float 交错）+ 上传；但复用全局 `uploadScratch` direct buffer（只扩容不重建）与 `streamVao/streamVbo`，`uLightUniform=0` 走属性光照，视觉一致；超大 Mesh 的临时 `float[]` 仍每帧分配（受该 Mesh 实际顶点数限制，见 §3）。
- **零逐帧对象/数组（缓存路径稳态）**：使用静态复用的 `DrawJob`（实现 `GlStateGuard.DrawAction`，避免每次捕获 lambda）、复用 `MaterialSlots` 数组已并入 job 的 int 数组、`MVP_SCRATCH` + `MVP_ARRAY`、`LIGHT_DIR/HALF_DIR` 静态数组、`WorldLightSampler` 复用 MutableBlockPos、`uploadScratch` direct buffer 复用；`GlStateGuard.run` 不再为 enter 状态创建 lambda（内部 if 分支调用 `enterDrawState`/`enterWorldDrawState`）。仍存在的小分配：`GlStateGuard.SavedState` + `int[3]`（每次 draw 的 GL 状态捕获）与偶发日志字符串；未宣称绝对零分配。
- **GL 状态**：不变地沿用 `GlStateGuard.capture/restore`（program、VAO、array buffer、active texture、三单元 2D array 绑定、depth/cull/blend、四因子 blendFunc、finally 异常恢复）。缓存创建 static/lit VAO 时同样保存/还原旧 VAO/array buffer 绑定。shader 仍是唯一世界 program（仅顶点着色器新增两个 float uniform），UI `HdTexturePainter` 程序与逻辑不变。

### 2.3 生命周期与释放

- **LRU 淘汰**：`getOrCreate` 在 `usedBytes + need > maxBytes` 或 `entryCount + 1 > maxEntries` 时反复淘汰访问时钟最老的 Entry，同步回调 `HdBlockRenderer::onEntryEvicted` → 删除该 Entry 所有材质的 VAO（uniform/lit）与 VBO（static/light）并从 `GL_MESHES` 移除，再插入新条目。
- **登出**：`ClientGameEvents.onLoggingOut` → `HdBlockRenderer.onLogout()` → `CACHE.clear()` + 删除全部残留 GL 网格；清空日志去重表；INFO 日志 `[aidstudio][hd-block] geometry cache cleared (logout): <stats>`。
- **资源重载**：`ClientSetupEvents` 的 `SimplePreparableReloadListener` apply → `HdBlockRenderer.onResourceReload()` → 同上（reason `resource-reload`）。下一次 HD 绘制重新建条目（标准 Mesh 身份不变，命中并重建一次；程序不重建）。
- 淘汰/重载/登出后若再次绘制同一 Mesh → 未命中重建，或超大时回退流式路径；不会引用已删除 GL 对象。

## 3. 内存上界

常量（`HdGeometryCache`）：

| 项 | 字节 |
| --- | --- |
| 每 quad 堆缓存 | static 90 floats(360B) + light 6 floats(24B) + center 3 floats(12B) + buckets 1B = **397 B/quad** |
| 每材质固定开销 | 160 B（对象引用/数组头估算） |
| 每条目固定开销 | 64 B |
| 每条目估算 | `64 + Σ_material(160 + 397 × quadCount_material)` |

- **默认上限**：`DEFAULT_MAX_BYTES = 16 MiB (16,777,216 B)`，`DEFAULT_MAX_ENTRIES = 1024`。
- **可调**：`-Daidstudio.hd.geometryCacheBytes=N`（clamp 32 KiB–256 MiB）、`-Daidstudio.hd.geometryCacheEntries=N`（clamp 8–16384）。
- **硬不变量**（测试压力验证）：任意时刻 `usedBytes <= maxBytes` 且 `entryCount <= maxEntries`；单条目 > maxBytes 时拒绝缓存（`oversizedRejectCount++`，走流式回退）。因此缓存堆占用上界 = maxBytes（加 Java 对象/数组对齐与实现开销，约数十字节/条目）+ 暂态流式顶点。
- **示例**：整砖 6 quads = 64+160+2382 = **2606 B**；半砖 6 quads 同；本文楼梯 10 quads = **4194 B**；3 个标准形态共 **9406 B**（基准输出 `cacheUsedBytes=9406`）。
- **GL 侧近似上界**：每缓存材质 static VBO ≈ 360 B/quad（≤ 360/397×maxBytes ≈ 14.5 MiB@16 MiB 上限）+ OBJECT 用 light VBO 24 B/quad（≤ 24/397×maxBytes ≈ 0.97 MiB）+ 每材质 VAO（驱动对象，数量 ≤ 材质条目数 ≤ maxEntries×材质数）+ 全局 1 个 stream VAO/VBO 与 1 个共享 direct scratch（按最大单次上传顶点数，超大回退路径的临时大小）。驱动实际分配开销未测。
- 超大 Mesh 回退的临时 `float[quads*6*16]` = 384 B/quad，仅在绘制该 Mesh 的那一帧存在；不进缓存。

## 4. 纯 CPU 测试与基准结果

### 4.1 测试（全过）

| 测试 | 断言数 | 主要覆盖 |
| --- | --- | --- |
| `HdGeometryCacheTest`（新） | **1452** | 静态布局与旧逐帧 16-float 前缀逐 bit 一致（cube/slab/stairs/2 体素单材质/双材质）；quad 中心与几何一致；uniform 与 per-quad 光照桶更新/跳过语义；桶-原亮度 16×16 组合等价；LRU 字节/条目淘汰与回调；单条目 > maxBytes 拒绝；160 次随机大小插入压力下 `usedBytes<=maxBytes`、`entryCount<=maxEntries`、估算=各材质之和；clear 回调与字节归零。 |
| `HdBlockShadingTest`（更新） | **257** | 原 255 + 新 shader uniform `uLightUniform/uLightLevel` 及顶点选择表达式结构断言；TBN/UV 平铺/packedLight/N·L/PBR 数学不变。 |
| `GlStateGuardTest`（回归） | 49 | UI 与世界绘制状态捕获/恢复/异常 finally/单步失败不阻断（run 重构后仍通过）。 |
| `UiRuntimeTest`（回归） | 293 | UI 运行时不受影响。 |

复跑（aidstudio-forge 目录，JDK 17）：

```powershell
$out = "$env:TEMP\aidstudio-t19-pure"; New-Item -ItemType Directory -Force $out | Out-Null
$files = @('HdBlockShading','HdBlockKeys','HdBlockShaders','HdGeometryCache') | ForEach-Object { "src/main/java/com/hzy/aidstudio/client/hd/$_.java" }
$files += 'src/main/java/com/hzy/aidstudio/client/StudioGeometry.java','src/main/java/com/hzy/aidstudio/client/ui/GlStateGuard.java',
          'src/test/java/com/hzy/aidstudio/client/hd/HdBlockShadingTest.java','src/test/java/com/hzy/aidstudio/client/hd/HdGeometryCacheTest.java',
          'src/test/java/com/hzy/aidstudio/client/hd/HdBlockPerfBenchmark.java','src/test/java/com/hzy/aidstudio/client/ui/GlStateGuardTest.java'
& javac -encoding UTF-8 -Xlint:all -d $out @files
& java -Dfile.encoding=UTF-8 -cp $out com.hzy.aidstudio.client.hd.HdBlockShadingTest   # pass=257
& java -Dfile.encoding=UTF-8 -cp $out com.hzy.aidstudio.client.hd.HdGeometryCacheTest # pass=1452
& java -Dfile.encoding=UTF-8 -cp $out com.hzy.aidstudio.client.ui.GlStateGuardTest    # pass=49
& java -Dfile.encoding=UTF-8 -cp $out com.hzy.aidstudio.client.hd.HdBlockPerfBenchmark # BENCH RESULT ALL_PASS
```

Gradle：`compileJava compileTestJava` **BUILD SUCCESSFUL**；随后用
`java -Dfile.encoding=UTF-8 -cp "build/classes/java/main;build/classes/java/test" <类名>` 在 build 产物上复跑上述三个测试 + `UiRuntimeTest` 均通过，基准 ALL_PASS。

### 4.2 纯 CPU 基准（旧逐帧重建/上传 vs 新缓存）

运行环境：JDK 17.0.2，16 逻辑 CPU（Windows 11）；Gradle build 产物 classpath。配置：标准方块 1500 个（50% 整砖/30% 半砖/20% 楼梯，Mesh 截面 quads=6/6/10，光照等级按方块与帧变化）、100 帧；OBJECT 120 个（32 种小 Mesh）、60 帧；每项 3 次取中位数。输出（两次运行数值有 ~5–20% 机器波动，以下为 build 产物那次）：

```
BENCH standard old_ms_per_frame=1.050 new_ms_per_frame=0.017 cpu_speedup=62.5x
BENCH standard old vertexArrays/frame=1500 vertexBytes/frame=3916800 uploadEvents/frame=1500 uploadBytes/frame=3916800
BENCH standard new vertexArrays/frame=0 vertexBytes/frame=0 uploadEvents/frame=0 uploadBytes/frame=0
       cacheHits=150000 cacheMisses=0 cacheEntries=3 cacheUsedBytes=9406
BENCH object stable-old_ms_per_frame=0.146 new_ms_per_frame=0.008 cpu_speedup=18.0x
BENCH object old vertexArrays/frame=120 vertexBytes/frame=760320 uploadEvents/frame=120 uploadBytes/frame=760320
BENCH object new(stable light) vertexArrays/frame=0 vertexBytes/frame=0 uploadEvents/frame=0 uploadBytes/frame=0
       lightUpdatesApplied=0 lightUpdatesSkipped=7200 cacheEntries=120 cacheUsedBytes=812940
BENCH object changing-light old uploadEvents/frame=120 uploadBytes/frame=760320
BENCH object changing-light new uploadEvents/frame=120 uploadBytes/frame=47520
       lightUpdatesApplied=7200 lightUpdatesSkipped=0 uploadBytesRatio=1/16.0
BENCH RESULT ALL_PASS
```

（独立 javac 运行那次：standard 1.022→0.020 ms/帧 ≈51.8×；object stable 0.142→0.008 ms/帧 ≈18×；字节/事件计数一致。）

解读（**仅 CPU 侧顶点构建/拷贝计数，不是 FPS**）：

- 标准方块稳态：每帧 1500 次顶点 float[] 分配/3.92 MB 顶点构建写入 + 1500 次全量 VBO 上传 → **0 次分配、0 字节顶点构建、0 次上传**；CPU 仅剩缓存 identity 命中、光照桶 uniform 计算与每方块一次 draw 调用模拟，基准中耗时约低一个数量级（~60×，会随机器/JIT 波动）。缓存只保留 3 个共享形态（9406 B）。
- OBJECT 光照稳定：120 个对象每帧 760 KB 顶点重建/上传 → 0；逐 quad 采样/桶比较仍执行（7200 次比较全部跳过上传），CPU 耗时约 18× 降低；120 个不同小 Mesh 缓存共 812,940 B。
- OBJECT 光照每帧变化：仍需每次绘制上传光照（事件次数与旧相同 120 帧/帧），但每顶点只传 1 float（6 floats/quad）而非旧 16 floats/顶点（96 floats/quad），上传字节 **1/16**（760,320→47,520 B/帧）；同时静态顶点不再重建。
- 未在基准里模拟真实 `glBufferData/glUniform/状态捕获` 的 JNI/driver 成本，真实游戏 FPS 收益会比 CPU 构建比的“几个数量级”小得多；实际 FPS 见 §6。

## 5. 诊断计数与日志

- `HdBlockRenderer.stats()`（只读快照，字符串）：`cacheEntries / cacheUsedBytes / cacheMaxBytes / cacheMaxEntries / cacheHits / cacheMisses / cacheEvictions / cacheOversized / glMeshes / glMeshCreates / glMeshDeletes / staticUploads / lightUploads / lightSkips / transientUploads / drawCalls`。
- INFO 日志：
  - 原标记保留：`[aidstudio][hd-block] unified shader ready program=…`、`[aidstudio][hd-block] HD active key=… rev=… gen=…`、`[aidstudio][hd-block] fallback to 16x16 …`；
  - 新增：`[aidstudio][hd-block] geometry cache cleared (logout|resource-reload): <stats>`（登出 / 资源重载清缓存；同时重新开始 key 的 HD active 日志去重）。
- 真实客户端验证：`[aidstudio][hd-block] geometry cache cleared (resource-reload): cacheEntries=0 cacheUsedBytes=0/16777216 cacheMaxEntries=1024 …` 与 `geometry cache cleared (logout): …` 已在实际日志中出现（见 §6），说明缓存上限参数生效与资源重载/登出钩子被调用。

## 6. 真实小场景 FPS 证据与边界（如实）

**本次尝试（2026-12-22 08:47–08:51）**：自建新隔离实例 `verify/out/t19-fps`（回环端口 25717/25716），用 `verify/fullchain.mjs serve --hold`（stdin 由 ping 管道保持）与 `client --launch` 启动真实 Forge dev 客户端（隐藏窗口 854×480，GPU 上下文正常，探针 `mcdev_probe` HTTP 57129）；探针 `/connect` 连接到 `127.0.0.1:25717`，`/status` 确认 `inWorld=true, player=Dev, screen="", width=854, height=480`。在 world 内以 ~0.9s 间隔采样 12 次 `/status.fps`：

`60, 59, 60, 59, 60, 60, 59, 59, 60, 60, 60, 59`（最小 59、最大 60、中位 60）。

**但必须说明**：这个新实例的 t14 服务端 HD 源在本机启动时没有加载成功——server 日志 `无法读取高清资源清单 …\run\world\aidstudio\hd\manifest.json: Cannot invoke "com.google.gson.JsonElement.getAsInt()" because …`，`t19-fps/logs/report.json` `ok=false`，主 RCON 步骤失败（`此处没有 aidstudio 施工记录：4 -60 4` 等）。因此客户端世界里没有 HD 方块/HD 纹理（客户端日志也没有 `HD active`/`unified shader ready`，仅有资源重载与两次 logout 的 `geometry cache cleared`）；**上面 59–60 FPS 只是空/原版小场景在 vsync 上限附近的采样，不代表优化后 HD 负载 FPS，也不代表任何 FPS 提升**。这是 t14 服务端 HD 清单加载/夹具兼容问题（不属于 t19 修改范围，未改服务端/夹具）。
- 与 `docs/REAL_CLIENT_VALIDATION.md` 的既有真实 HD 证据对比：**优化前**（t16/t17 实机）同一 854×480 隐藏探针在 HD 已 active（`HD active key=material_0/lake_arch_screen#0/#1`）时稳定 **58–60 FPS**（该文档明确“非大数据量性能基准”）。
- **优化后 HD 负载的真实 FPS 尚未取得**：待 t14 HD 源清单/夹具兼容修复后，在同一隔离实例重跑 6.2/6.3 并对比 `HD active` + FPS；本次不虚报。
- 本次实机获得的其他有效证据：优化后客户端可正常启动连接世界（59–60 FPS）；`onResourceReload()` 与 `onLogout()` 清理钩子实际执行且日志输出缓存上限（`cacheUsedBytes=0/16777216 cacheMaxEntries=1024`）；无崩溃/异常。

## 7. 进度与上限（未夸大）

- **已完成**：静态几何缓存（设计/形态/朝向/材质分区通过 Mesh 身份区分）、静态 VAO/VBO 一次上传、标准方块光照桶 shader uniform、OBJECT 光照桶按变化上传 1 float/顶点、每帧无顶点 float[]/direct buffer 分配、LRU 字节+条目上限及 GL 清理、登出/资源重载释放、纯 CPU 基准与计数测试、shader uniform 结构测试、glState 守卫回归。
- **未完成/上限**：
  1. **未做完整 section / 跨 BE 合批或 GPU instancing**：每 BE 仍独立 `tryDraw`（绑定查询、GlStateGuard 捕获/恢复、每材质一次 `glDrawArrays`）；标准方块每 BE 仍有一次 draw call 与 uniform 设置。缓存消除了几何重建/上传，但 draw call 数与 GL 状态查询未减少；真正的批渲染需要按 render section 收集所有 BE/材质并合并（超出本次范围，未实现）。
  2. **OBJECT 多实例不同光照**：光照缓存状态挂在共享 Mesh 上；同设计多个实例若光照桶不同会交替更新/上传（仍正确、字节仍 1/16、无静态重建）；同实例/同光照稳定时跳过上传。
  3. **超大 Mesh 回退**：> maxBytes 的单 Mesh 仍走每帧流式顶点构建/上传（复用 scratch buffer/VBO），只比旧版少了逐帧 direct buffer/VAO 创建；不保证超大对象性能。
  4. 真实 GPU HD 负载 FPS 未取得（§6 原因）；CPU 基准不能替代真机 FPS。
  5. `GlStateGuard.SavedState/int[3]` 等每 draw 小分配仍存在；未做 GL 状态缓存的持久化或合批摊薄。
  6. 渲染视觉公式/UV/TBN/法线近似边界沿用 `HD_BLOCK_RENDERING.md` §9（固定光向/半角近似、半透明深度写、无昼夜 lightmap 等），本次优化不改变视觉，也未重做 GPU 像素级对比。
  7. 上限参数为逻辑字节估算，不含驱动为 VAO/VBO 分配的额外元数据；默认 16 MiB 为典型原型规模经验值，未做不同上限下的实机 FPS 扫描。
