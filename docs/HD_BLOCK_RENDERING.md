# v0.2 默认方块高清数组通道渲染（t16）

> **v0.2 最新状态（2026-12-22，先读；取代页首/§9 实机前“未实测”结论）**：默认方块高清统一 shader 已在真实 Forge 1.20.1 + NVIDIA GPU 探针小场景实机运行：日志 `[aidstudio][hd-block] unified shader ready program=15`，`HD active key=material_0 rev=1 gen=1`、`HD active key=lake_arch_screen#0 rev=1 gen=2`、`HD active key=lake_arch_screen#1 rev=1 gen=3`；真实截图 [hd-forms-south.png](../verify/out/fullchain/manual/hd-forms-south.png)（854×480）同屏显示高清整砖/底半砖/直楼梯/多格拱窗；完整证据/VM 状态/两次实机崩溃根因修复见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)，最终口径 [FINAL_STATUS.md](FINAL_STATUS.md)，v0.2 独立复核 [v0.2-review.md](v0.2-review.md) 通过（Pass）。**仍是近似 PBR（非完整 PBR）**：固定方向光/半角、无阴影/环境反射/真实 BRDF/lightmap/昼夜/色调映射、半透明写深度未排序、无 mipmap；**规模未压测**（仅 854×480 探针小场景加载后稳定 58–60 FPS 的观察值、无采样留档，不是基准）；实机仅覆盖旧 64/256/512/1024 四档，t21 任意 17–1024 整数尺寸/非 2 次幂及子行上传只经纯 Java/编译验证，未实机 GPU；t19 几何缓存/性能优化不在 v0.2 实机快照内，最终重打/后续报告为准。
> **t19 几何缓存/性能优化（源码已包含，不属于上面的 v0.2 实机快照）**：静态几何按 Mesh 身份缓存并只上传一次（标准方块光照走 shader uniform，OBJECT 仅在光照桶变化时上传 1 float/顶点；默认 16 MiB/1024 条 LRU，登出/资源重载清理）；算法、内存上界、纯 CPU 基准/测试与本次实机采样（**HD 未加载的空/原版小场景 59–60 FPS，不当作 HD 负载 FPS**）见 [HD_BLOCK_PERFORMANCE.md](HD_BLOCK_PERFORMANCE.md)。下文 §4/§9 的“每帧重建/上传”描述是 t16 基线；缓存路径静态顶点为 15 floats/顶点 + 光照分离，超大 Mesh 流式回退仍为 16 floats 交错。
>
> 范围：仅客户端 `client/hd/*`（新）+ `StudioRenderer`/`GlStateGuard`/`HdTexturePainter` 接线 + 纯 Java 测试与本文档。
> **未改动 Net/服务端/`client/texture` 内部逻辑**；不依赖 t14/t15 新方法即可运行：渲染端只读现有
> `TextureChannelRuntime.existingChannel()`、`TextureChannel.bindingFor(key)`、`TextureBinding`/`GpuSlot`。
> 交付设计时点快照：真实 GPU 客户端编译/画面当时未实测；**v0.2 已补实机验收，见上方状态与 REAL_CLIENT_VALIDATION.md**。

## 1. 结论摘要

- 当 t8 独立纹理通道已创建，且某方块 mesh 的**全部材质**都满足 `bindingFor(key)` 返回
  “非占位 + albedo 为 native 通道 + 三槽 texture>0” 时，标准整砖/半砖/楼梯与 OBJECT 表面改由
  `HdBlockRenderer` 用**一个统一 GLSL program** 直接采样 `GL_TEXTURE_2D_ARRAY` 的 albedo / normal / PBR 三通道
  （`fract(UV)` 平铺、切线空间 normal → 世界 N·L、AO/roughness/metalness/emissive 近似、面方向亮度、世界光照）；
  **不经过 `TextureManager` / 默认方块图集 / Forge RenderType**。
- 任一条件不满足（通道未创建、流传输/上传中、失败、刚登出、被 LRU 淘汰、通道关闭、任一部分材质未就绪、着色器编译失败）时，
  `tryDraw` 立即返回 `false`，`StudioRenderer` 原样继续走既有 16×16 `DynamicTexture` + Forge `RenderType` 路径：
  不阻塞、不等待、不做部分材质混画。新 revision 提交后下一次 `bindingFor` 直接返回新 generation（旧版一直显示到提交，
  失败保留旧版），每帧现取绑定（不跨帧缓存），LRU 淘汰/登出/`shutdown` 后自动瞬时降级回 16×16。
- 世界投影：`uMvpMat = RenderSystem.getProjectionMatrix() × poseStack.last().pose()`（与 BER 传入的 PoseStack 完全一致：
  含 camera rotation、方块原点 translate(pos − camera)、view bobbing 投影；块内/多格局部坐标 0..w/h/d 直接由顶点送入）。
- GL 状态：沿用 t12 的纯 Java `GlStateGuard`，新增世界模式 `runWorldWithSavedState`（保持**深度测试+背面剔除开启**、
  开混合、SRC_ALPHA/ONE_MINUS_SRC_ALPHA；捕获/恢复 program、VAO、VBO、活动纹理单元、三单元数组纹理绑定、
  深度/剔除/混合开关与混合函数四因子，异常也 finally 恢复）；真实 GL 适配器 `LwjglGlOps` 与 UI `HdTexturePainter` 共用。
- 统一 shader 数量：世界方块 1 个 program（所有材质/方块/面共用）；UI HD 图片仍是 `HdTexturePainter` 自己的 1 个 program
  （屏幕空间 2D 顶点格式与光照不同，**没有强行合并**，但同样不按材质/方块编译）。进程内共 2 个单例 program。
- 纯 Java 验证：`HdBlockShadingTest` **255 断言**、`GlStateGuardTest` **49 断言**（新增世界状态 8 条）、回归 `UiRuntimeTest` 293 断言全过；
  `compileJava`/`compileTestJava` BUILD SUCCESSFUL。

## 2. 文件清单

| 文件 | 职责 | 依赖 |
| --- | --- | --- |
| `client/hd/HdBlockKeys.java` | 材质键约定：标准 `material_N`；OBJECT `designId#index`（0-based） | 纯 Java |
| `client/hd/HdBlockShading.java` | 面 TBN、`worldNormal`、`tileUv`、`packedLightBrightness`、`hdEligible`、`lambert/specularFactor/lightFactor`、`shade(...)`（与 GLSL 同公式） | 纯 Java |
| `client/hd/HdBlockShaders.java` | 世界方块统一 GLSL（`VERTEX_SOURCE`/`FRAGMENT_SOURCE`）、属性/uniform 名与 16 float 顶点布局常量 | 纯 Java 文本 |
| `client/hd/HdBlockRenderer.java` | 每帧选层/选键、整件 HD 判定、PoseStack×Projection、顶点流构建、单 program 编译与 VAO/VBO、日志标记 | MC/LWJGL |
| `client/ui/LwjglGlOps.java` | `GlStateGuard.Ops` 的 LWJGL 适配（GL11/13/14/15/20/30） | LWJGL |
| `client/ui/GlStateGuard.java` | 新增 `enterWorldDrawState`、`runWorldWithSavedState`（纯 Java 状态捕获/恢复） | 纯 Java |
| `client/ui/HdTexturePainter.java` | 改为使用共用 `LwjglGlOps.INSTANCE`（行为不变） | MC/LWJGL |
| `client/StudioRenderer.java` | `renderStandard`/`renderObject` 先尝试 `HdBlockRenderer.tryDraw(...)`，false 则走旧 16×16 `drawMesh` | MC |
| `src/test/java/com/hzy/aidstudio/client/hd/HdBlockShadingTest.java` | 纯 Java：TBN、UV、光照解码、选层、键、着色数学、GLSL 结构 | 纯 Java |
| `src/test/java/com/hzy/aidstudio/client/ui/GlStateGuardTest.java` | 追加世界绘制状态测试（depth/cull 保持、混合、恢复、异常） | 纯 Java |

## 3. 材质键与选层规则

- **标准材质/整砖/半砖/楼梯**：`HdBlockKeys.standard(slot) = "material_" + slot`（`slot` 来自 `StudioBlockEntity.getMaterialSlot()`，0..15），
  与 `DesignDef.id`、服务端 `hdput` 约定一致。
- **OBJECT 多材质**：`HdBlockKeys.object(designId, i) = designId + "#" + i`，`i` 为 0-based 材质索引
  （对应 `DesignDef.textures[i]` 与 `cells` 中的 `i+1`）。`forMesh(true, def.id, -1, mesh.materials)` 生成 `def.id#0..N-1`。
  已与 runtime-engineer（t14）/texture-streamer（t15）确认字符集 `[A-Za-z0-9_.:/#-]{1,96}` 与键格式。
- **选层判定**（`HdBlockRenderer.tryDraw`，每帧每 BE 执行）：
  1. `TextureChannelRuntime.existingChannel()` 为 null 或 `channel.isClosed()` → 返回 false（**不调用 `channel()` 懒创建通道/占位层**；
     没有高清流时不产生任何 t8 GL 初始开销）。
  2. 对 mesh 的每个材质 `m`：`TextureBinding b = channel.bindingFor(key[m])`（每次重新查询，命中刷新 LRU；不缓存）。
     `HdBlockShading.hdEligible(true, b.placeholder(), b.isNative(ALBEDO), albedo.texture(), normal.texture(), pbr.texture())`
     必须为 true：非占位、albedo 为协议声明的 native 通道、三槽 texture id >0。
     - normal/pbr 可以不是 native：`b.slot(NORMAL/PBR)` 指向共享占位层（中性法线/默认 PBR），shader 仍真实采样三通道，
       不会把占位数据冒充真实 PBR。t14 正常流三张图都会声明。
     - 任一部分材质不满足 → 整件返回 false，全部走 16×16（避免同 mesh 内 HD 立即绘制与旧 RenderType 缓冲混排）。
  3. 三通道纹理/层号取自当前 binding 的 `GpuSlot.texture()/layer()`，每材质批量设置 `uLayer = (albedo.layer, normal.layer, pbr.layer)`；
     三个数组纹理可位于不同分辨率页/不同 texture 对象（t8 每通道独立分辨率）。
- **状态切换表**

| t8 通道/key 状态 | `tryDraw` 结果 | 画面 |
| --- | --- | --- |
| 通道未创建（无任何流/桥未接线） | false | 旧 16×16 动态贴图（不初始化 t8 GL） |
| 首次流接收/解码/等待 GPU/上传中（尚无 resident） | false（placeholder） | 旧 16×16，不阻塞不闪烁 |
| READY 首次提交（albedo native） | true | HD 数组层（下一帧生效，无资源重载） |
| 新 revision 上传中 | true（旧 binding 继续返回） | 继续 HD 旧版 |
| 新 revision 提交 | true（generation/revision 变化） | 自动 HD 新版（日志新 generation） |
| 新 revision 失败 | true（旧 resident 保留） | 继续 HD 旧版 |
| LRU 淘汰 / `releaseMaterial` / 登出 `onLogout` / `shutdown` 后 | false（placeholder 或通道 null） | 立即旧 16×16，无残留槽引用 |
| 任一材质 placeholder / albedo 非 native / 槽 texture=0 | false | 整件旧 16×16 |
| 世界方块 HD 着色器编译/link 失败 | false（`broken=true`） | 继续旧 16×16（WARN 一条） |

## 4. 世界投影与顶点流

- **投影**：`new Matrix4f(RenderSystem.getProjectionMatrix()).mul(poseStack.last().pose())` → `uMvpMat`。
  反汇编核对 Forge 47.4.15：`GameRenderer.renderLevel` 把 `投影×bobHurt×bobView×nausea` 设为 `RenderSystem` 投影矩阵，
  `LevelRenderer.renderLevel` 传给 BER 的 `PoseStack` 含 camera rotation/roll，并在调用 BER 前
  `translate(pos.x−camX, pos.y−camY, pos.z−camZ)`；与旧 RenderType 路径在 `consumer.vertex(pose.last().pose(), local...)`
  上用的矩阵完全同一个。顶点 Position 直接用 BER 局部块内坐标（标准方块 0..1，OBJECT 0..width/height/depth）。
- **顶点格式 16 floats**（`HdBlockShaders.FLOATS_PER_VERTEX`）：
  `Position(3) + Normal(3) + Tangent(3) + Bitangent(3) + UV0(2) + Tint(1 面亮度) + Light(1 世界光照)`；
  属性位置 0..6 由 `glBindAttribLocation` 在 link 前固定，VAO 指针偏移 0/12/24/36/48/56/60 字节。
- **几何来源**：直接消费 `StudioGeometry.Mesh` 的 `Part.data`（每 quad 4 顶点+UV+中心，stride 23）；每 quad 展开为三角形
  `(0,1,2),(0,2,3)`（保持原来从外侧看逆时针的绕序，令 `GL_CULL_FACE` 背面剔除生效）。**没有另建几何**，
  所以半砖/楼梯各 BlockState、OBJECT 暴露面与贪心合并、多格尺寸都与旧路径一致。
- **光照采样**：标准方块用 BER 的 `packedLight`；OBJECT 对每个 quad 中心（`pos + center`）用 `LevelRenderer.getLightColor(level, sample)`
  现取世界光照，与旧路径逐 quad 采样一致。`HdBlockShading.packedLightBrightness` 取 block/sky 16 位字段最大值 /240（0..15×16）。
- **多格/面 UV**：`StudioGeometry` 的 UV 是每方块 1 个贴图周期（带 `UV_SHIFT=8` 常量偏移），例如整砖 EAST 面 `u=8−wz ∈[7,8]`。
  t8 纹理数组层为 `CLAMP_TO_EDGE`，因此片元里 `vec2 uv = fract(vUv);` 折回 `[0,1)`（`HdBlockShading.tileUv` 镜像）；
  合并的跨块大 quad 自动平铺多个周期，HD 纹理与 16×16 旧版图案周期一致；法线/PBR 同 uv 采样。
- **切线基**（`HdBlockShading`，面序 DOWN/UP/NORTH/SOUTH/WEST/EAST 与 `StudioGeometry` 同）：
  - N = 面法线（例如 UP=(0,1,0)、EAST=(1,0,0)）；
  - T = dP/du（UP=(1,0,0)、DOWN=(1,0,0)、NORTH=(1,0,0)、SOUTH=(−1,0,0)、WEST=(0,0,1)、EAST=(0,0,−1)）；
  - B 取使 `T×B=N`：UP=(0,0,−1)、DOWN=(0,0,1)、NORTH=(0,−1,0)、SOUTH=(0,−1,0)、WEST=(0,1,0)、EAST=(0,1,0)。
  纯测试逐面验证单位正交与 `T×B=N`（主方向与具体分量）。副切线朝向是固定规则不是从真实 UV 导数自动生成；
  法线贴图 +G 在 NORTH/SOUTH 面朝下、WEST/EAST 面朝上（OpenGL/DirectX 风格之外的第三种固定约定），
  实机需要拿标准法线图目测确认倾斜方向是否合意（见 §9）。

## 5. 统一着色公式（GLSL 与纯 Java 镜像）

`HdBlockShaders.FRAGMENT_SOURCE` 与 `HdBlockShading.shade(...)` 逐项一致：

```glsl
vec2 uv = fract(vUv);
vec4 albedo = texture(uAlbedoArray, vec3(uv, uLayer.x));
if (albedo.a < 0.1) discard;
vec3 nTS = texture(uNormalArray, vec3(uv, uLayer.y)).xyz * 2.0 - 1.0;
vec4 pbr = texture(uPbrArray, vec3(uv, uLayer.z));
vec3 Nw = normalize(T * nTS.x + B * nTS.y + N * nTS.z);
float ao = clamp(pbr.r,0,1), rough = clamp(pbr.g,0.04,1), metal = clamp(pbr.b,0,1), emissiveK = clamp(pbr.a,0,1);
float lambert = max(dot(Nw, uLightDir), 0.0);
float nl = mix(0.55, 1.0, lambert);
float aoMul = mix(0.65, 1.0, ao);
vec3 diffuse = albedo.rgb * (1.0 - metal*0.7) * nl * aoMul;
vec3 F0 = mix(vec3(0.04), albedo.rgb, metal);
float spec = pow(max(dot(Nw, uHalfDir),0), mix(96.0,6.0,rough)) * mix(1.0,0.35,rough);
vec3 specular = F0 * spec * 0.8;
float faceLight = mix(0.55, 1.0, clamp(vLight,0,1));
vec3 lit = (diffuse + specular) * vTint * faceLight;
vec3 col = mix(lit, albedo.rgb, emissiveK * 0.85);
fragColor = vec4(col, albedo.a);
```

- **真实采样三通道**：albedo 决定颜色/alpha；normal 贴图解码后经 TBN 真正参与 N·L 与高光；PBR 四分量分别用于
  AO（`mix(0.65,1,ao)` 衰减漫反射）、roughness（高光指数 96→6、强度 floor 1→0.35）、metalness（漫反射削减 70%、
  F0 从 0.04 dielectric 混到 albedo）、emissive（逐像素 `mix(lit, albedo, emissive*0.85)`，不再整材质全亮近似）。
- **近似**：固定世界光方向 `normalize(0.35,0.85,0.45)` 与固定半角向量 `normalize(L+(0,0.45,0.89))`（不是每像素相机方向/真实光源；
  没有 shadow/环境反射/能量守恒 BRDF）；无原版 lightmap 纹理与昼夜/雷暴/伽马调光，仅 `vLight` 线性 floor 0.55。
  这是 basic N·L + PBR 风格近似，不是完整 PBR。
- 输出颜色为线性混合值；未做 sRGB 线性化/色调映射（原版管线输入纹理也被当作线性值使用）。
- **Alpha**：统一开混合 `SRC_ALPHA/ONE_MINUS_SRC_ALPHA`；`albedo.a<0.1` discard；`alpha=1` 等效不透明；
  `0.1≤alpha<1` 混合但**仍写深度**（半透明表面相互排序未处理，见 §9）。

## 6. GL 状态与恢复（沿用 GlStateGuard）

`HdBlockRenderer.tryDraw` 在取完 binding、编译完程序、构建好 CPU 顶点后调用：

```java
GlStateGuard.runWorldWithSavedState(LwjglGlOps.INSTANCE, program, first.albedo.texture(), first.normal.texture(), first.pbr.texture(), () -> {
    // 逐材质：glActiveTexture/TEXTURE0..2 + glBindTexture(GL_TEXTURE_2D_ARRAY, slot.texture())
    // glUniform*(uMvpMat/uLayer/uLightDir/uHalfDir/采样器 0,1,2)；
    // glBindVertexArray(vao)/glBindBuffer(GL_ARRAY_BUFFER, vbo)/glBufferData/glDrawArrays(TRIANGLES)
});
```

- `enterWorldDrawState`：`GL_DEPTH_TEST`、`GL_CULL_FACE`、`GL_BLEND` 全部 **enable**，`blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, …)`，
  `useProgram`，三单元绑定数组纹理。与 UI 的 `enterDrawState`（关 depth/cull）区分。
- `capture` 保存：program、VAO、`GL_ARRAY_BUFFER_BINDING`、`GL_ACTIVE_TEXTURE`、三个单元 `GL_TEXTURE_BINDING_2D_ARRAY`、
  DEPTH_TEST/BLEND/CULL_FACE 开关、混合四因子；`restore` 每项独立 try/catch、finally 无论 action/enter 是否抛异常都执行，
  单步失败仍继续其余恢复，action+恢复双失败 `addSuppressed`。`uMvpMat`、uniform 设置只改程序状态，无需恢复。
- `ensureProgram` 首次创建 program/VAO/VBO：保存旧 VAO/数组缓冲绑定并在 finally 还原；编译失败 `broken=true` 返回 false（之后直接旧路径）。
- 逐材质循环中的 `glActiveTexture/glBindTexture` 都在 guard 的 action 内，三单元原绑定在 finally 恢复 ✓。
- 混合/深度状态会被恢复，不污染之后 Forge vanilla RenderType 批次或后续 GUI 绘制。

## 7. 诊断日志标记（供全链路测试 t17 断言）

`AIStudio.LOGGER`（SLF4J logger `aidstudio`，普通行 WARN/INFO 进 `latest.log`）：

| 情况下 | 级别 | 日志文本（节流） |
| --- | --- | --- |
| 世界方块统一 shader 首次编译 link 成功 | INFO | `[aidstudio][hd-block] unified shader ready program=<id>`（每进程一次） |
| 某 key 首次或新 generation 真正切到 HD 绘制 | INFO | `[aidstudio][hd-block] HD active key=<key> rev=<revision> gen=<generation>`（同 key 同 generation 只打一次；清缓存后会重新打） |
| 登出 / 资源重载清理几何缓存（t19） | INFO | `[aidstudio][hd-block] geometry cache cleared (logout\|resource-reload): <stats>`（含 `cacheEntries/cacheUsedBytes/cacheMaxBytes/cacheMaxEntries` 等计数） |
| 曾 HD active 的 key 因 placeholder/未就绪回落 16×16 | INFO | `[aidstudio][hd-block] fallback to 16x16 key=<key> placeholder=<true/false>`（每个 active→fallback 转换一次） |
| shader 编译/link 失败（之后该进程一直旧路径） | WARN | `[aidstudio][hd-block] shader compile failed, default blocks continue with 16x16 legacy textures: <原因>` |
| HD 绘制期抛 RuntimeException（GlStateGuard 已恢复后捕获） | WARN | `[aidstudio][hd-block] HD draw failed, fallback to 16x16 legacy path: <原因>` |
| UI HD 图（HdTexturePainter，t6） | WARN | `aidstudio 高清图片绘制失败（<key>），降级为占位框` / `aidstudio 高清图片着色器不可用，HD 图片将显示占位框` |

说明：通道未创建或从未 HD 就绪时不会打 `[hd-block]` 日志（避免刷屏）；判定是否真有 HD 以 `HD active` 行或画面为准。
不需要特殊 JVM/GL 参数（使用 Forge 默认 OpenGL 3.2 core 上下文；`#version 150 core`）。

## 8. 纯 Java 测试与复跑

```powershell
# aidstudio-forge 目录下（JDK 17）；HdBlockShadingTest 只需要纯 Java 类 + StudioGeometry
$out = "$env:TEMP\aidstudio-t16-pure"; New-Item -ItemType Directory -Force $out | Out-Null
$files = @('src/main/java/com/hzy/aidstudio/client/hd/HdBlockShading.java',
  'src/main/java/com/hzy/aidstudio/client/hd/HdBlockKeys.java',
  'src/main/java/com/hzy/aidstudio/client/hd/HdBlockShaders.java',
  'src/main/java/com/hzy/aidstudio/client/StudioGeometry.java',
  'src/test/java/com/hzy/aidstudio/client/hd/HdBlockShadingTest.java',
  'src/main/java/com/hzy/aidstudio/client/ui/GlStateGuard.java',
  'src/test/java/com/hzy/aidstudio/client/ui/GlStateGuardTest.java')
& javac -encoding UTF-8 -Xlint:all -d $out @files
& java -cp $out com.hzy.aidstudio.client.hd.HdBlockShadingTest   # SUMMARY pass=255 fail=0
& java -cp $out com.hzy.aidstudio.client.ui.GlStateGuardTest    # SUMMARY pass=49 fail=0
```

Gradle 编译后也可在 `build/classes/java/main;build/classes/java/test` classpath 上运行 `HdBlockShadingTest`、`GlStateGuardTest`、`UiRuntimeTest`（293/293 回归）。

`HdBlockShadingTest`（255 断言）覆盖：

1. **切线基**：6 个面 N/T/B 单位长、两两正交、`T×B=N`、T 朝向与 `StudioGeometry` UV 的 u 增方向一致；`worldNormal` 对 (0,0,1)/(1,0,0)/(0,1,0) 分别得到 N/T/B。
2. **UV 平铺**：`tileUv` 对 0.25/7.25/8.0/1.0/0.999/−0.25/16.5 与 NaN/Inf 安全；真实 `StudioGeometry.build` 两个相邻体素 6 quads 的每个 UV 经 tileUv 落 `[0,1)`；16³ 满砖每面 U/V 跨度恰为 1 个周期且非负（UV_SHIFT）。
3. **光照解码**：packedLight 0/15、block/sky 独立、max 选取、FULL_BRIGHT、越界 clamp。
4. **选层条件**：`hdEligible` 对通道缺失/placeholder/非 native albedo/三槽 texture=0 全部拒绝；normal/pbr 指向占位层但 albedo native 时允许。
5. **材质键**：标准 material_0..15、OBJECT `designId#i`（0-based）、`forMesh` 数组、t15 字符集校验、非法参数 null。
6. **GLSL 结构**：`#version 150 core`、三 `sampler2DArray` 声明、三次真实 `texture(...)` 采样（albedo/normal/PBR）、`fract(vUv)`、`discard`、N·L/N·H 项、常量与 Java 镜像一致、无按材质分支。
7. **光照数学**：UP 中性法线 lambert=L.y、DOWN 为 0；独立手算参考与 `shade` 三通道 1e-5 内一致；worldLight 0↔1 缩放 1/0.55。
8. **Normal 贴图影响**：UP 面 normal (1,0,0)→Nw=+X、lambert 从 L.y 降为 L.x 且着色变暗；NORTH 面 (0,1,0)→B=(0,−1,0)→lambert 0；未归一化输入被归一化。
9. **PBR 项**：emissive=1 按 0.85 混向 albedo 且暗处明显变亮；metalness 改变 F0/删漫反射；roughness 高光指数 96→6 与 floor 1→0.35 精确对照；AO 0/1 明暗；faceTint 线性缩放。

`GlStateGuardTest` 新增世界状态 3 组（+8 断言，41→49）：`runWorldWithSavedState` 进入时 depth/cull 保持开启并开 blend、三槽数组纹理绑定；绘制后全部状态（含 blend 四因子）恢复；预先 depth/cull=false/blend=true 时仍强制开启后又恢复为原值；action 抛异常仍恢复。

## 9. 能力边界与未实测项（如实）

- **真实 GPU 客户端已验收范围（v0.2 更新）**：真实 Forge 1.20.1 + NVIDIA GPU 探针小场景已验证 GLSL 在驱动/Forge 上下文编译 link、真实数组层画面、标准三形态+OBJECT 渲染与 GL 状态恢复（旧四档 HD 尺寸：64/256/512/1024；90 条 `upload-ok`、`unified shader ready program=15`、三条 `HD active`、截图见 [REAL_CLIENT_VALIDATION.md](REAL_CLIENT_VALIDATION.md)）；两次实机崩溃修复已纳入。**未验证**：其它 GPU/驱动、Oculus/Embeddium 等模组组合、标准法线图 +G 方向目测、半透明排序、昼夜/HDR/多光源、任意非 2 次幂/奇数 HD 尺寸（t21 仅纯 Java+编译；建议重打后用 48/100/384/777 冒烟）。
- **t14/t15/t21 依赖状态（v0.2 已接通）**：服务端 `HdSourceStore/HdSendQueue`、独立 `aidstudio:texture` v1 `HdNet` 与 `TextureNetworkBridge` 已落盘并接入；真实客户端收包→解码→上传→统一 shader 已在上条实机验证（旧四档）。t21 尺寸规则：默认材质 16×16；HD opt-in 任意 17–1024 整数方形（各通道独立，含非 2 次幂），16 及以下走默认路径；协议仍 `"1"`（wire 字段不变、语义扩展），新尺寸/子行上传仅纯 CPU+编译，未实机 GPU。
- **混合材质 OBJECT 的切换粒度**：整件 mesh 的全部材质都 native 才切 HD；部分材质先到时会整件继续 16×16，全部就绪后一次切换。
- **性能未压测（v0.2 快照 t16 基线；t19 源码已加静态几何缓存/光照分离，详见 [HD_BLOCK_PERFORMANCE.md](HD_BLOCK_PERFORMANCE.md)）**：t16 基线每个 BE 每帧重新构建并上传整个 mesh 的顶点（标准方块每帧约几十~数百顶点 × 16 float；OBJECT 大网格更重），每个材质一次 `glDrawArrays`，没有合批/索引；854×480 探针小场景观察到 58–60 FPS（加载初期约 10 FPS，无留档采样、maxFps=60），**不是大场景基准**，密集高清方块/全屏/多玩家/长时间可能掉帧。客户端 96 MiB 与服务端 64 MiB 都是逻辑层字节；GL 数组页按 8 层整页分配，单个 1024² 三通道 key 逻辑 12 MiB、物理可达约 96 MiB。t19 的几何缓存/性能优化不属于 v0.2 成品/本实机记录，最终重打与后续性能报告为准。
- **光照是近似**：固定世界光方向与固定半角向量（不随相机/太阳/维度变化、无每像素视线高光、无 real BRDF/能量守恒/反射探针/阴影）；
  世界光照取 block/sky 最大值的线性 floor 0.55，不使用原版 lightmap 纹理、不乘昼夜/雷暴/夜视亮度；AO 仅线性混漫反射。
  **不是完整 PBR**，只是 basic N·L + 近似 roughness/metalness/emissive，并真实采样了 normal/PBR 通道。
- **法线贴图通道约定**：B 按 `T×B=N` 固定，NORTH/SOUTH 的 +G 指向世界 −Y、WEST/EAST 的 +G 指向 +Y，并非业界完全统一约定；
  +G 是否需要翻转需实机用标准法线图目测后再定（如需改，只改 `HdBlockShading.BITANGENTS` 与测试）。
- **Alpha/半透明**：半透明像素仍写入深度且没有按面/材质排序，多个半透明 HD 表面/HD 与旧版半透明 BE 相互叠加时混合顺序可能不正确；
  不透明与 cutout（<0.1 discard）是目标场景。HD 与旧 16×16 BE 混在一帧时，raw GL 立即绘制 vs BufferSource 延迟批次由深度缓冲保证不透明遮挡，
  半透明先后不保证；若某帧 `MultiBufferSource` 有未刷新批次，恢复 GL 状态后其正常 flush。
- **UI 与世界的 program**：没有共享同一 GLSL program（2D 屏幕空间 vs 3D 世界 TBN/PBR 顶点格式不同）；两个单例 program 分别服务 UI 与全部世界方块材质，
  仍满足不按材质/方块建 shader。UI `HdTexturePainter` 仍是简化 albedo/AO/emissive 公式，未升级为世界 shader 的 N·L/PBR 近似。
- **资源重载**：HD 绑定不依赖 `ClientDesignStore` 16×16 缓存，重载不会主动丢弃 t8 数组；若通道被 `shutdown`/关闭或绑定变占位则回旧路径；
  本任务未修改 t8 的 GL 上下文丢失恢复。
- **仅默认方块**：物品栏图标、粒子、破坏裂纹、选择框仍走原版/占位资源，不在本次范围。
