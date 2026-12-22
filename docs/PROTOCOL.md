# 协议约定：设计 JSON、贴图、施工记录与同步

> **历史基线提示**：本文记录 t1–t3 阶段协议。高级交互程序 `aidstudio.program/1`、UI 协议、每格 OBJECT 碰撞修复、PBR/高清通道/界面实现与未验收边界以 [增补：当前实现分层、交互程序 v1 与未接入边界](INTERACTION_AND_BOUNDARIES_ADDENDUM.md)、[UI_RUNTIME.md](UI_RUNTIME.md) 与 [FINAL_STATUS.md](FINAL_STATUS.md) 为准；旧文中“交互只有简单字段 / 碰撞仅锚点格 / 界面未实现”等描述已过时。

本文按当前源码 `DesignCodec`、`DesignDef`、`DesignRuntime`、`DesignSavedData`、`Net` 的实际行为整理。工具 [design.mjs](../tools/lib/design.mjs) 的校验尽量镜像这些约束；工具为了报错清晰，对整数、未知字段等可能比服务端更严格。

## 1. 定义不是方块注册

- 运行期“定义”存于世界存档（`SavedData`）并按 `id` 覆盖/删除；`material_N` 和 `OBJECT` 的 `id` 都不是新的 Forge 注册名。
- 实际注册的方块只有 48 个标准方块 `aidstudio:m{0..15}_{full,slab,stairs}`、锚点 `aidstudio:studio_anchor`、占位 `aidstudio:studio_void`，以及一种方块实体类型 `aidstudio:studio_block`。
- 设计 JSON 只是数据，不含代码。`interaction` 目前只声明消息/音效，不执行脚本或表达式。

## 2. 顶层字段

| 字段 | 适用 | 约定 |
| --- | --- | --- |
| `id` | 必填 | 2–32 位 `[a-z][a-z0-9_]*`，以字母开头。`kind=material` 时必须是 `material_0`…`material_15`；`kind=object` 时是世界内唯一 id（例如 `clay_corbel`）。 |
| `label` | 必填 | 原始字符串非空白且长度 ≤48 字符；服务端存储 `trim()` 后的值。 |
| `why` | 必填 | 字符串；`trim()` 后长度 ≥8，记录已检查哪些标准方块及其不足。 |
| `kind` | 必填 | 规范值 `material` 或 `object`；服务端兼容别名 `standard`（=material）与 `voxel`（=object，不区分大小写）。工具输出规范名。 |
| `textures` | 必填 | albedo 反照率图数组，1–8 项，每项 PNG base64 字符串。 |
| `normals` | 必填 | 切线空间法线图数组，项数必须与 `textures` 相同；**旧的无此字段 JSON 不兼容并被拒绝**。 |
| `pbrs` | 必填 | 打包 PBR 图数组，项数必须与 `textures` 相同；字段名是 `pbrs`，不是 `pbr`。 |
| `interaction` | 可选 | 顶层声明式交互对象（见第 6 节），作用于整件定义；省略或 `null` 表示无交互。 |
| `grid` | object 可选 | 每方块体素数，2–16 整数，默认 16。 |
| `width` / `height` / `depth` | object 可选 | 占地格数（x/y/z），各 1–8 整数，默认 1。 |
| `runs` | object 必填 | RLE 数组 `[[材质索引,连续格数],…]`；索引 0 为空，1…材质数为对应材质；总格数必须等于体素总体积。 |

material 不使用 `grid/width/height/depth/runs`（固定为 16、1×1×1、无体素占用）；服务端忽略这些多余字段。工具输出的 material 不含它们。`revision` 是服务端状态，不由客户端 JSON 提供（即使带了也会被忽略并重新从 1/旧值+1 计算）。

### 体素数上限

```
volume = width * grid * height * grid * depth * grid <= 65536
```

`grid=16` 时 1×1×1 为 4096 体素；2×2×1 已是 16384；5×2×2 的 81920 超限。`grid=8` 时 2×2×1 只有 2048 体素。

## 3. 两类定义的最小形态

以下用 `"<png-base64>"` 代表真实 base64，仅为结构示意，不能直接提交。

### 3.1 标准材质 `kind=material`

```json
{
  "id": "material_0",
  "label": "烟熏陶土砖",
  "kind": "material",
  "why": "原版砖类缺少低饱和烟熏陶土色；先新增一套三图材质供整砖、半砖、楼梯共用。",
  "textures": ["<albedo-png-base64>"],
  "normals": ["<normal-png-base64>"],
  "pbrs": ["<pbr-png-base64>"]
}
```

可选追加：

```json
"interaction": { "message": "轻触砖面", "sound": "minecraft:block.bell.use", "volume": 0.8, "pitch": 1.0 }
```

约束：

- 只能有 **1 套材质**，即三个数组长度都为 1；这一套贴图同时用于 `full`、`slab`、`stairs`。
- 定义后放置时默认 `full`，可指定 `slab` 或 `stairs`；可分别放多次、不同变体。
- 完整示例见 [02_material_smoked_clay.json](../tools/examples/02_material_smoked_clay.json) 与 [03_material_lake_slate.json](../tools/examples/03_material_lake_slate.json)。

### 3.2 自由体素 / 多格对象 `kind=object`

```json
{
  "id": "clay_corbel",
  "label": "烟熏陶土托臂",
  "kind": "object",
  "why": "标准三态在单格内只能直边叠级，无法还原连续内凹托臂曲线；改用单格自由体素。",
  "grid": 16, "width": 1, "height": 1, "depth": 1,
  "textures": ["<albedo-1>"],
  "normals": ["<normal-1>"],
  "pbrs": ["<pbr-1>"],
  "interaction": { "message": "轻触托臂", "sound": "minecraft:block.bell.use", "volume": 0.8, "pitch": 1.0 },
  "runs": [[0, 64], [1, 48], [0, 192], [1, 16]]
}
```

上例 `runs` 只是示意，不是可直接提交的完整样例；完整有效示例见 [04_object_clay_corbel.json](../tools/examples/04_object_clay_corbel.json)（单格托臂）与 [05_object_lake_arch_screen.json](../tools/examples/05_object_lake_arch_screen.json)（2×2×1 拱窗墙片，两套材质）。

- `textures`、`normals`、`pbrs` 必须等长，1–8；每张图属于一套材质，三数组同一索引才是一套。
- `runs` 中非零材质索引为 1..材质数，0 为空；至少有一个非零体素，否则工具拒绝（服务端构造器本身未单独报空对象，工具更严格）。
- `runs` 的计数可为 0（服务端允许）；工具输出会规范合并相邻同值，不产生 0 长度 run。

## 4. 贴图编码

### 4.1 三种贴图与数组

每个材质恰好三张 16×16 PNG：

| 字段 | 语义 | 内容约定 |
| --- | --- | --- |
| `textures` | albedo 反照率 | 颜色 RGBA；部分透明时客户端使用 `entityTranslucent`，完全不透明用 `entityCutout`。 |
| `normals` | 切线空间法线图 | 中性默认 `(128,128,255,255)`；本工具砖纹会按砖缝高度场生成轻微起伏（`relief=0` 即平坦）。服务端不额外拒绝非中性像素，只当作 RGBA 数据存。 |
| `pbrs` | 打包 PBR 通道数据 | **R=AO，G=roughness 粗糙度，B=metalness 金属度，A=emissive**；各通道 0–255 线性编码。这里的 A 是自发光数据，不是渲染透明度；G=204 约等于 0.8，B=0 非金属，A=0 不自发光。 |

**必选性与兼容性**：三组数组全部必填且等长；缺 `normals`/`pbrs`、用 `pbr` 代替 `pbrs`、数量不匹配都会被服务端拒绝，旧的无 PBR JSON 不兼容。工具构造器也必须同时给出三张图，不提供静默补默认图的捷径。

### 4.2 PNG 编码约束

- 每项是字符串：JSON 中直接是 base64，或以 `data:` 开头且带逗号的 data URI（服务端取逗号后部分）；工具输出裸 base64 以节省字符。
- base64 解码后的 **PNG 文件字节数 ≤4096**（每张分别计算，不是像素数）。像素固定 16×16；`ImageIO` 解码后转成每张 `16×16×4=1024` 字节的 RGBA。
- 工具生成的 PNG 是 8-bit RGBA、无隔行、滤波 0、zlib 压缩级别 9。工具的校验解码器支持 8-bit 非隔行灰度/RGB/灰度+Alpha/RGBA；不支持的 PNG 类型会直接报错，而服务端 ImageIO 可接受范围更宽。
- 工具的 `validate` 检查 PNG 头、尺寸、校验和与 base64 合法性；服务端以 ImageIO 实际解码为准。
- 每套材质服务端存 3×1024 字节。`DesignS2C` 传输的 `rgba`、`normals`、`pbrs` 长度均为 `materialCount×1024` 字节，数组顺序与材质索引一致，行主序从 y=0 到 15、每行 x=0 到 15。

### 4.3 PBR 必选不等于完整 PBR 着色

PBR 与法线图是**必选的贴图与元数据**。当前客户端实现（`ClientDesignStore` / `StudioRenderer`）会为每套材质注册 albedo、normal、pbr 三张动态贴图，并暴露位置/纹理句柄；但现用的原版 `RenderType` 只有 albedo 真正参与表面着色。法线、AO、粗糙度、金属度不会改变原版光照结果，预留给外部着色器读取；PBR 的 A 通道非零只会触发“该材质整体使用全亮光照”的近似，不是逐像素自发光。不要把它当作自带完整 PBR 光照的渲染器，实际着色以客户端实现为准。

## 5. 体素索引与 RLE

坐标原点为设计局部最小角：x 向东（+x，width 方向）、y 向上（+y，height 方向）、z 向南（+z，depth 方向）。每个格 `grid` 个体素，单个体素边长 `1/grid` 方块单位。体素数：

```
nx = width*grid, ny = height*grid, nz = depth*grid
index(x,y,z) = (y*nz + z)*nx + x
```

即 **x 最快，其次 z，最慢 y**。`runs` 按 `index=0…volume-1` 线性铺开，相邻同值合并；可以跨行、跨层合并，也必须铺满整个体积（包括末尾的 0）。例：`grid=2, width=1, height=1, depth=1` 的 8 个体素按 x→z→y 为 `[0,1,1,0,0,2,2,0]`，写成 `runs` 是 `[[0,1],[1,2],[0,2],[2,2],[0,1]]`。

材料索引 0 为空；1 指向 `textures[0]/normals[0]/pbrs[0]`，2 指向索引 1，依此类推。蓝图工具里字符 `'.'`/`'0'` 为空，`'1'…'8'` 为对应材质。

## 6. `interaction`（当前简单声明式交互）

顶层可选对象，整件定义共享一份；当前只接受四个字段：

| 字段 | 类型与范围 | 默认/说明 |
| --- | --- | --- |
| `message` | 字符串，长度 ≤160；可为 `null`/省略 | 玩家使用方块时显示的行动栏消息；纯空白在触发时不发送。 |
| `sound` | 字符串，小写资源标识匹配 `[a-z0-9_.-]+:[a-z0-9_./-]+`；可为 `null`/省略 | 例如 `minecraft:block.bell.use`。**`define` 时服务端还要求它已在 `BuiltInRegistries`/Forge `SOUND_EVENTS` 注册，否则拒绝定义**；工具只校验字符串语法，不能检查注册表。 |
| `volume` | 数，0.05–4.0，默认 1.0 | 播放音量。 |
| `pitch` | 数，0.5–2.0，默认 1.0 | 播放音高。 |

约束与执行：

- `message` 与 `sound` 至少提供一个非空项；`sound=""` 会因不符合资源标识被拒绝；`message=""` 仅在同时提供有效 `sound` 时服务端构造器允许，但不会显示空消息。工具对未知字段直接拒绝（当前契约外的字段一律提示不支持）。
- 服务端 `DesignRuntime.tryInteract` 在方块被 `use`（右键）时执行：有非空白 `message` 就给玩家发客户端消息；有已注册 `sound` 就以 `SoundSource.BLOCKS` 在该坐标播放指定 volume/pitch；返回 `CONSUME`。无 `interaction` 返回 `PASS`，走原版行为。
- 标准三态方块、OBJECT 锚点以及 OBJECT 占位格（`studio_void`）的 `use` 都委托给同一逻辑；只要所在格方块实体能查到定义与 `interaction` 即可触发，所以多格对象右键其他占位格也会触发整件的交互。
- 客户端定义带 `interaction` 时只做挥手预测；不会执行 JSON 中任何代码，也不存在命令/脚本/表达式求值。
- 高级声明式程序不在 `interaction` 字段内扩展：使用独立 `aidstudio.program/1` 定义及其 `screens` 表（协议见增补 §4/§5）；简单 `interaction` 仍只有 `message/sound/volume/pitch`。声明式 GUI 运行时 t6 已实现（`docs/UI_RUNTIME.md`，纯 JVM 293 项断言通过，t9 终端预设已通过 `Codec`+`UiParser`/`UiController` 校验），但真实 GPU 客户端画面/输入尚未实机验收；服务端高清流发送仍尚未接入，默认方块仍走 16×16 动态贴图。

## 7. 定义生命周期与施工语义

### 7.1 状态与 `revision`

- `define` 成功：首次该 `id` 的 `revision=1`；同 `id` 再次成功定义则 `old.revision+1`，整条定义替换（包括贴图、`why`、`interaction`）。
- 若该 `id` 仍有施工记录，且新定义的 `kind/grid/width/height/depth` 任一变化，则拒绝，要求先移除该 `id` 的全部放置；仅贴图、`label`、`why`、交互、同尺寸体素内容等变化允许原地覆盖，已安装客户端收到新 revision 后重建贴图/网格。材质槽只要有放置，`kind/grid/尺寸` 不变即可反复改贴图。
- `delete <id>`：仅当没有任何放置引用该定义时允许；删除后广播 `RemoveDesignS2C`，客户端丢弃定义。此后该 id 可重新从 revision 1 开始定义。
- 工具不管理 revision，也不直接改存档；通过打印/转发 `define`/`definefile` 命令由服务端处理。

### 7.2 `define` 与 `definefile`

- `/aidstudio define <json>`：`json` 是 greedy string，传整段 JSON 原文；不加引号、不 base64 包装。JSON 原文长度 >28000 字符拒绝。服务端/RCON/命令方块/桥接控制台命令没有客户端聊天栏的 256 字符输入限制；普通玩家聊天栏通常无法输入数千字符的贴图 JSON，应改用 `definefile` 或控制台通道。
- `/aidstudio definefile <name>`：从 `server.getWorldPath(ROOT)/aidstudio/designs/` 读取。`name` 必须匹配 `[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}` 且不含 `..`；若不以 `.json` 结尾则自动追加。目标必须是常规文件，文件大小上限 256 KiB（262144 字节），UTF-8 读取后仍按 `DesignCodec`（≤28000 字符）校验。这是**服务端存档目录**，不是客户端本地路径；客户端聊天栏不能读取自己的本地文件。
- 所有 `/aidstudio` 命令 `requires(source -> source.hasPermission(2))`。

### 7.3 `place`

- 语法 `/aidstudio place <id> <x> <y> <z> [variant]`；`id` 可写成 `material_0:slab` 后缀形式，与显式 `variant` 等价；二者都给且不一致则拒绝。
- 坐标是**最小角锚点**：几何向 `+x/+y/+z` 延展。
- `material_N`：`variant` 为空→`full`，合法值 `full/slab/stairs`；占 1 格，写入对应的 `aidstudio:m{N}_{variant}` 标准方块（默认方块状态：整砖、底半砖、朝北直楼梯），并挂 `studio_block` 方块实体记录 `designId`。
- `object`：**不接受**任何 variant（`id:xxx` 或显式 variant 都会被拒绝）。占 `width×height×depth` 格：锚点格写 `studio_anchor`，其余全部格（包括体素为空的格）写 `studio_void`，每格都有方块实体并记录 `designId`。体素网格只决定渲染/锚点碰撞形状，不减少占位格数。
- 预检（任一失败不改世界）：只允许**主世界**；目标所有格必须在世界高度 `[minBuildHeight,maxBuildHeight)` 内、世界边界内、区块已加载、当前方块 `isAir()` 为真（草、水、雪等均不算空气）、没有方块实体、且不被已有施工记录占用。已有方块永不自动替换。
- 写入：标准方块一次 `setBlock` + 方块实体 + 施工记录；若方块实体未建或记录占用冲突，回滚为空气。对象逐格写入并记录已写位置；任一步失败或记录冲突，则把本次已写的格全部设回空气，施工记录不入账。成功则施工记录入账并标脏保存，返回变更格数。
- OBJECT 的渲染覆盖整件，但从锚点出发的几何超出锚点格；方块实体 `getRenderBoundingBox` 扩到 `width,height,depth+0.25`，用于裁剪。

### 7.4 `remove` 与玩家破坏

- `/aidstudio remove <x> <y> <z>` 或 `/aidstudio remove <x,y,z>`（支持逗号/空格混用）。必须在主世界。
- 按施工记录索引从坐标找到所属放置：标准方块只移除该锚点这一格；OBJECT 任意占用格（锚点或任一占位格）都会触发整件清理。
- 移除前要求整件范围区块已加载，否则失败不改记录/方块。
- 清理只删除仍是“本件自己的方块”的格：标准要求仍是该槽该变体方块；OBJECT 要求锚点格是 `studio_anchor`、其余格是 `studio_void`。外部替换或已变更的格保留并计入 `kept`；随后施工记录解除并标脏。
- 玩家直接挖掘/替换本模组方块（`playerWillDestroy` / `onRemove`）在主世界也会调用同一清理逻辑；`CLEANING` 重入保护避免递归。非主世界直接忽略/拒绝。
- 只清理本模组方块；不恢复施工前的世界状态（因为施工前提就是空气），不负责掉落物/液体/外部模组持久数据。

## 8. 持久化与同步

### 8.1 存档

- `DesignSavedData` 以名字 `aidstudio_designs` 挂在主世界 DataStorage，逻辑上每服务器存档一份：`designs` 列表与 `placements` 列表。
- 定义 NBT：`id,label,kind,grid,width,height,depth,materials,rgba,normals,pbrs,cells,why,revision`，有交互时还有 `interaction{message?,sound?,volume,pitch}`。`rgba/normals/pbrs` 为 `int[]` 无符号字节（0–255），每项长度 `materials×1024`；`cells` 长度=体积。旧存档若缺 `normals`/`pbrs`，`DesignDef.fromTag` 抛错，`DesignSavedData.load` 记日志并跳过该损坏/不兼容定义，不自动迁移。
- 施工记录 NBT：每项 `design,kind,variant,x,y,z,width,height,depth`。**不保存维度**，因此原型只支持主世界；加载时校验尺寸范围、引用定义存在、kind/尺寸/variant 匹配及记录不重叠，不合法项跳过并记日志。
- 每个本模组方块实体保存自己的 `designId`；标准方块实体初次创建时由自身槽位初始化 `material_0…15`，对象/占位格由放置逻辑写入。方块实体更新包带 `designId`。

### 8.2 网络通道 `aidstudio:main`

- Forge `SimpleChannel`，`PROTOCOL="1"`，服务端/客户端只接受完全等于 `"1"` 的版本；仅注册 S2C 三类消息，ID 0/1/2：

1. `ClearDesignsS2C`：空包。登录/数据包同步全量开始时先发，客户端清空设计缓存并递增 epoch。
2. `RemoveDesignS2C`：`id` UTF(≤64)。`delete` 成功时广播，客户端移除缓存并递增 epoch。
3. `DesignS2C`：完整定义。字段顺序：`id` UTF(64)、`label` UTF(256)、`isObject` bool、`grid,width,height,depth,materialCount` 为 VarInt、`rgba` byteArray(≤8192)、`normals` byteArray(≤8192)、`pbrs` byteArray(≤8192)、`cells` byteArray(≤65536)、`reason` UTF(≤131072 字节)、`hasInteraction` bool；若有则 `hasMessage` bool（真则 UTF）、`hasSound` bool（真则 UTF）、`volume` float、`pitch` float；最后 `revision` long。定义成功广播给所有玩家，同步全量时逐个发送。

- `OnDatapackSyncEvent`：单玩家时向其发送清空+全量；玩家列表时对每名玩家同样处理。新客户端先收到清空再收到所有当前定义；迟到/重连同样拿到完整快照。
- 仅服务端到客户端单向；设计修改只能通过服务端命令/存档路径。客户端 `DesignRuntime` 收包后放入 `CLIENT_CACHE` 并递增 `client_epoch`；渲染线程在 tick/渲染时按 epoch 对账创建/替换/释放动态贴图与网格。
- 客户端安装/更换模组 jar 仍需重启以加载；定义了新设计/更新 revision/删除定义时，已安装客户端不需要为每条设计重启游戏。未安装模组的原版客户端不在动态贴图/几何/交互支持范围内。

## 9. 协议边界速查

- 无任意方块注册名、无任意方块模型/方块状态注册；OBJECT 没有朝向/旋转/镜像字段，始终向 `+x/+y/+z` 延展。
- 没有运行时下载客户端代码、没有 JSON 脚本、没有 PNG 以外资源格式；PNG 只作为 RGBA 数据经 `ImageIO` 解码。
- 不保证与旧无 PBR 存档/JSON 兼容；不支持跨维度施工记录；多格 OBJECT 的碰撞只在锚点格；这两个限制属于当前原型实现而非工具配置。
