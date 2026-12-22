# 使用指南：从选址、选型到生成与施工

> **历史基线提示**：本文记录 t1–t3 阶段使用方式。程序定义/绑定/状态命令、电脑终端样例与当前能力边界见 [增补：当前实现分层、交互程序 v1 与未接入边界](INTERACTION_AND_BOUNDARIES_ADDENDUM.md)（§4.8/§7）及 [最终状态汇总](FINAL_STATUS.md)。**状态更新**：声明式 GUI 运行时 t6 已实现（纯 JVM 293 项断言通过，真实 GPU 客户端画面/输入未验收）；t8 库及 t6 的客户端 UI 图片绑定已接入，但无服务端高清流发送、`ClientDesignStore` 默认方块渲染未接入、真实 GPU 客户端未验收。

本指南面向使用 AI 设计助手（或手工）制作方块设计的读者。字段级细节见 [协议约定](PROTOCOL.md)，性能取舍与能力边界见 [性能与边界](PERFORMANCE_AND_LIMITS.md)。

## 1. 安装与运行前提

1. 使用 **Minecraft 1.20.1 + Forge 47.x（开发基线 47.4.15）**。构建需要 JDK 17；`gradle.properties` 当前把 toolchain 指向 `C:/mcdev/jdk-17.0.2`。在 `aidstudio-forge` 目录执行 `.\gradlew.bat build --console=plain`，产物位于 `build/libs/`（以实际构建输出为准）。
2. 把同一个构建出的 `aidstudio` jar 安装到**服务端与所有需要查看/交互设计的客户端**的 `mods/`。删除旧版同 `modId` jar，重启游戏/服务端加载。网络协议版本为 `"1"`，两端必须匹配。
3. 进入世界后需要权限等级 2 才能使用 `/aidstudio`。普通玩家聊天栏发送长命令受 256 字符限制；生成的材质 JSON 含三张 PNG 的 base64，通常 2–7 KB，不能用玩家聊天栏直接粘。使用服务端控制台/RCON/命令方块/桥接的**控制台命令**通道，或走 `definefile`。
4. 未安装本模组的原版客户端不在支持范围内：动态贴图、自定义几何、交互都依赖本模组客户端/服务端逻辑，不存在“原版客户端无需重启即可显示”的承诺。装好模组后新增/更新定义才无需逐条重启客户端。

## 2. 服务端命令

均以 `/aidstudio` 开头，权限等级 2：

| 命令 | 说明 |
| --- | --- |
| `/aidstudio define <json>` | 用整段 JSON 原文定义/覆盖。greedy string，不额外加引号。JSON 原文 ≤28000 字符。 |
| `/aidstudio definefile <name>` | 读取服务端存档目录 `<world>/aidstudio/designs/<name>.json`（无 `.json` 自动补；名称首字符字母/数字/下划线/连字符，其余可含点，≤64 字符，不能有 `..`；文件 ≤256 KiB）。 |
| `/aidstudio list` | 列出定义 id、名称、`revision`、已放置数、`why`；无定义时给出提示。 |
| `/aidstudio placements` | 列出施工记录：设计 id、最小角坐标、标准变体或对象占地格数。 |
| `/aidstudio place <id> <x> <y> <z> [variant]` | 放置。材质默认 `full`，可选 `slab`/`stairs`；也可写 `material_0:slab`。OBJECT 不接受 variant。 |
| `/aidstudio remove <x> <y> <z>` 或 `/aidstudio remove <x,y,z>` | 移除施工记录对应的方块。OBJECT 任意占用格都会移除整件；标准只移除该格。 |
| `/aidstudio delete <id>` | 没有放置引用时删除定义。 |

### 2.1 典型施工顺序

```text
/aidstudio definefile material_0
/aidstudio list
/aidstudio place material_0 100 64 -20
/aidstudio place material_0:slab 100 64 -19
/aidstudio place material_0:stairs 101 64 -19
/aidstudio placements
/aidstudio remove 100 64 -20
/aidstudio delete material_0
```

上述坐标是示例占位，实际应先勘察并在空位放置。`remove` 之后才可删除仍被引用的定义；删除定义不会移除任何方块（必须先移除施工记录）。

### 2.2 用 `definefile` 避开超长聊天命令

1. 工具生成紧凑、无 BOM 的 `my-material.json`。
2. 由有文件权限的管理员把它放到**服务端**对应世界的：

   ```
   <world>/aidstudio/designs/my-material.json
   ```

   单人可以放在本地存档对应世界目录；专用服务器默认通常是服务端根目录下的 `world/aidstudio/designs/`。这是服务端路径，不是客户端机器的当前位置。
3. 在服务端控制台/命令方块/桥接执行 `/aidstudio definefile my-material`（名称里可带 `.json`，不带时自动补）。文件仍须满足 `DesignCodec` 的 28000 字符、PNG、PBR、runs 等规则。

工具只打印这条命令，**不会写入任何服务端目录**。

## 3. 先标准、后自由：选型路线

每一件设计都应依次回答：

1. **已有标准方块能复用吗？** 原版/整合包已有整砖、半砖、楼梯或其它合适外观就直接用，不注册、不定义。示例 [01_reuse_vanilla.plan.json](../tools/examples/01_reuse_vanilla.plan.json) 是决策记录，**不是** `define` 输入。
2. **需要新材质吗？** 需要就先新增 `material_0`…`material_15` 之一的标准材质套系：每个材质必须同时有 albedo、normal、pbr 三张 16×16 RGBA PNG；整砖、半砖、楼梯共享这一套。新纹理先按这里登记，不要直接跳到对象。
3. **三态仍然表达不了形状吗？** 例如单格内连续内凹的托臂曲面，或两格宽带连续半圆拱洞的独立墙片，才使用 `OBJECT` 的体素兜底。对象自带每套材质三图，不自动引用材质槽；若该新纹理也要用于标准三态，仍应先按上一步登记。

### 3.1 教学样例一览

![四套低饱和砖纹](assets/brick-presets.png)

*预设：`smoked-clay`（烟熏陶土）、`lake-slate`（湖灰青石）、`sand-lime`（砂灰）、`ash-moss`（苔灰）；albedo 的 HSL 饱和度上限 0.30。*

| 文件 | 路线 | 要点 |
| --- | --- | --- |
| [01_reuse_vanilla.plan.json](../tools/examples/01_reuse_vanilla.plan.json) | 0 复用 | `minecraft:deepslate_tiles` + `_slab` + `_stairs`，无需任何 define。 |
| [02_material_smoked_clay.json](../tools/examples/02_material_smoked_clay.json) | 1 新材质 | `material_0`，三图；整砖/半砖/楼梯共用，JSON 2174 字符。 |
| [03_material_lake_slate.json](../tools/examples/03_material_lake_slate.json) | 1 新材质 | `material_1`，三图；提供冷色第二套。 |
| [04_object_clay_corbel.json](../tools/examples/04_object_clay_corbel.json) | 2 对象 | `clay_corbel`，单格 16³ 托臂，三图与 `material_0` 相同；带简单 `interaction`。 |
| [05_object_lake_arch_screen.json](../tools/examples/05_object_lake_arch_screen.json) | 2 对象 | `lake_arch_screen`，2×2×1、`grid=8`，两套材质三图（青石砖+陶砖），JSON 6765 字符。 |

![烟熏陶土三图](assets/albedo-normal-smoked-clay.png)

*左：albedo；右：切线空间 normal。工具按砖缝高度场生成法线，`relief=0` 时输出平坦中性法线 (128,128,255)。*

![烟熏陶土 PBR 通道](assets/pbr-channels-smoked-clay.png)

*PBR 打包图按通道拆开的灰度示意，依次是 R=AO、G=粗糙度、B=金属度、A=自发光；`smoked-clay` 默认非金属、不自发光。PBR 是必选数据和贴图，但当前客户端只有 albedo 真正参与原版光照着色，详见协议第 4.3 节。*

![托臂预览](assets/clay-corbel-preview.png)

![拱窗预览](assets/lake-arch-preview.png)

*离线等轴近似预览（由工具根据 albedo 和体素绘制）：左侧 `clay_corbel` 为单格内凹托臂；右侧 `lake_arch_screen` 为 2×2×1 拱窗墙片，拱洞与拱边/压顶为两种材质。它们不是游戏实机截图，也不展示 PBR 着色效果。*

### 3.2 可选 `interaction`

顶层 `interaction` 是给整件定义的声明式元数据，目前只支持：

```json
{
  "message": "轻触烟熏陶土托臂",
  "sound": "minecraft:block.bell.use",
  "volume": 0.8,
  "pitch": 1.0
}
```

- `message`（≤160 字符）与 `sound`（`命名空间:路径` 小写资源标识）至少一个；`volume` 默认 1、范围 0.05–4；`pitch` 默认 1、范围 0.5–2。
- 服务端定义时检查 `sound` 是否已注册；工具只查语法，不能代替服务端注册表检查。`minecraft:block.bell.use` 等原版已注册 ID 可直接用。
- 玩家右键使用方块时服务端发消息/播放音效，不执行任何 JSON 代码；多格对象的占位格右键也会触发同一交互。
- **高级程序/声明式界面不在简单 `interaction` 里扩展字段**：请使用独立程序定义 `aidstudio.program/1`（命令见增补 §4.8），其 `screens` 由 t6 声明式 GUI 运行时消费；不要往顶层 `interaction` 里加额外字段（工具会拒绝）。t6 已实现 `client/ui`（纯 JVM 293 项断言通过；真实 GPU 客户端未验收），详见 [UI_RUNTIME.md](UI_RUNTIME.md) 与 [增补](INTERACTION_AND_BOUNDARIES_ADDENDUM.md) §5。

## 4. 离线工具命令

入口：`node aidstudio-design.mjs`（位于 `aidstudio-forge/tools/`）。所有命令离线运行、零第三方依赖；`--help` 查看完整帮助。

### 4.1 `guide` / `presets`

```sh
node tools/aidstudio-design.mjs guide
node tools/aidstudio-design.mjs presets
```

`guide` 打印三步路线与协议提示；`presets` 输出四个砖纹预设及允许的参数值。

### 4.2 `brick`：生成三图

```sh
# 默认 --map all：stdout 打印 albedo/normal/pbr 三张 PNG 的 base64 与参数
node tools/aidstudio-design.mjs brick --preset smoked-clay

# 写目录：albedo.png、normal.png、pbr.png
node tools/aidstudio-design.mjs brick --preset smoked-clay --out-dir out/smoked-clay

# 单张写文件：--map 只能是 albedo、normal 或 pbr
node tools/aidstudio-design.mjs brick --preset lake-slate --map normal --out out/normal.png

# 单独查看/输出某张的 base64
node tools/aidstudio-design.mjs brick --preset lake-slate --map pbr
```

参数（默认预设 `smoked-clay`，显式参数覆盖预设同名值）：

| 参数 | 含义与范围 |
| --- | --- |
| `--preset smoked-clay\|lake-slate\|sand-lime\|ash-moss` | 低饱和砖纹预设。 |
| `--seed 整数` | 0–2147483647，控制逐砖/逐像素细微变化，确定性输出。 |
| `--hue 0..360`、`--saturation 0.04..0.30`、`--lightness 0.28..0.68` | albedo 砖面 HSL；饱和度超过 0.30 被拒绝，保证低饱和。 |
| `--mortar-saturation 0.02..0.30`、`--mortar-lightness 0.18..0.65` | 灰缝颜色。 |
| `--roughness 0..1` | PBR 的 G 通道基线；灰缝会略高。 |
| `--metallic 0..1` | PBR 的 B 通道常量。 |
| `--emissive 0..255` | PBR 的 A 通道常量（0 不自发光，>0 在客户端只触发整材质全亮近似）。 |
| `--relief 0..4` | 法线强度；0 = 平坦中性法线。 |
| `--aoDepth 0..0.9` | 灰缝相对砖面的 AO 压暗深度。 |

输出摘要：默认打印 `{width:16,height:16,maps:{albedo:{pngBytes,pngBase64},normal:{...},pbr:{...}},options}`；`--out-dir` 打印 `{ok,directory,maps:{...}}`；单图 `--out` 打印文件摘要。`--map all` 配 `--out FILE` 是用法错误（退出码 2），请用 `--out-dir` 或指定单图。

### 4.3 `material`：标准材质套系

```sh
node tools/aidstudio-design.mjs material \
  --slot 2 --label "烟熏陶土砖" \
  --why "已核对原版砖类三态缺少目标低饱和色，先新增一套三图材质套系。" \
  --preset smoked-clay --out my-material.json

# 可选交互（至少 message 或 sound）
node tools/aidstudio-design.mjs material --slot 5 --label "有声灰砖" \
  --why "已核对原版砖类三态缺少目标色，新增三图并在右击时提示。" \
  --preset smoked-clay --message "轻触砖面" --sound "minecraft:block.bell.use" --volume 0.8 --pitch 1.0 \
  --out my-talking-brick.json
```

`--slot` 必填 0–15；`--label` 原始长度 ≤48（生成器存 trim 后值）；`--why` trim 后 ≥8。生成器自动为同一套砖纹参数生成 albedo、normal、pbr 三图，分别写入 `textures[0]`、`normals[0]`、`pbrs[0]`。不给 `--out` 时 stdout 直接输出紧凑设计 JSON（可重定向保存），给 `--out` 写无 BOM UTF-8 文件并打印校验摘要。

### 4.4 `object`：蓝图编译体素

```sh
# stdout 紧凑 JSON
node tools/aidstudio-design.mjs object --blueprint tools/blueprints/clay_corbel.bp.json

# 写文件并打印摘要
node tools/aidstudio-design.mjs object --blueprint tools/blueprints/lake_arch_screen.bp.json --out my-arch.json
```

蓝图 schema 见下一节。编译时 `blueprints[].textures` 每项是砖纹参数对象，自动生成三图；要自定义非砖纹外观，可直接在 Node 脚本中用 `objectDesign` 传入自己的三张 RGBA/PNG。

### 4.5 `validate` / `inspect` / `preview`

```sh
node tools/aidstudio-design.mjs validate tools/examples/04_object_clay_corbel.json
node tools/aidstudio-design.mjs inspect tools/examples/05_object_lake_arch_screen.json
node tools/aidstudio-design.mjs preview tools/examples/02_material_smoked_clay.json --out swatch.png
node tools/aidstudio-design.mjs preview tools/examples/04_object_clay_corbel.json --scale 16 --out corbel.png
```

- `validate`/`inspect` 输出：`ok,kind,id,label,why,jsonChars,materialCount,textures,normals,pbrs,interaction,grid,width,height,depth,volume,occupiedVoxels,runs("runs"数值为 run 条数),path`；材质另有 `slot,variants`，对象有 `voxels{x,y,z}`。校验失败 stderr 输出原因，退出码 1。
- `preview` 对材质放大的只是 **albedo**；对对象是基于 albedo 与体素的正交等轴近似（观察方向 +x/+y/+z），不表达 in-game 光照、透明/自发光、PBR 着色或碰撞体。`--scale`：材质是放大倍数（默认 12），对象是每体素像素数（默认 14）。不给 `--out` 输出 `pngBase64`。
- 预览只是辅助检查轮廓/配色，不能替代实机验收。

### 4.6 `command`：打印或经包装程序发送

```sh
# 只打印一行 /aidstudio define <紧凑JSON>
node tools/aidstudio-design.mjs command my-material.json

# 只打印 definefile 引用（文件需管理员自行放到服务端目录）
node tools/aidstudio-design.mjs command my-material.json --form definefile --name my-material

# 可选：启动本地包装程序，把一行命令写进其 stdin（不拼接 shell，不保存/读取 token）
node tools/aidstudio-design.mjs command my-material.json --bridge node --bridge-arg path/to/bridge-wrapper.mjs
```

- 打印前重新解析文件并按契约校验，然后重新序列化为**紧凑 JSON**，去掉文件里的美化空白和 BOM。命令长度=18 字符前缀 + 紧凑 JSON 长度；超过 256 字符是常态，需要控制台通道。
- `--bridge EXE` 以 `shell:false` 启动，剩余 `--bridge-arg` 原样作为参数；工具把 `命令+"\n"` 写到子进程 stdin，继承其 stdout/stderr，等待退出码并原样作为本工具退出码。子进程返回 7 工具也退 7；启动失败退 1。
- 工具自身不联网、不落盘服务器路径；包装程序是否连接本地/远程由使用者负责。没有配置 `--bridge` 时只打印，不启动任何进程。

## 5. 蓝图格式

蓝图是给 `object` 子命令的方便输入，不是服务端协议：

```json
{
  "format": "aidstudio.blueprint/1",
  "note": "自由说明，可省略",
  "id": "my_shape",
  "label": "我的异形件",
  "why": "已先登记三图材质套系；整砖/半砖/楼梯无法形成该曲线，改用体素。",
  "grid": 8,
  "width": 1, "height": 1, "depth": 1,
  "textures": [ { "preset": "smoked-clay", "seed": 11 } ],
  "interaction": { "message": "轻触", "sound": "minecraft:block.bell.use", "volume": 0.8, "pitch": 1.0 },
  "layers": [
    ["........", "........", "..1111..", "........", "........", "........", "........", "........"],
    "... 共 height*grid 层，每层 depth*grid 行，每行 width*grid 个字符 ..."
  ]
}
```

规则：

- `layers[y][z]` 是自下而上第 y 层的第 z 行字符串；字符位置 x（0 起）向右。`'.'` 或 `'0'` 为空，`'1'…'8'` 是 `textures` 中第几套材质（1 起始）；不能引用不存在的材质。
- `layers` 长度必须等于 `height*grid`，每层行数等于 `depth*grid`，每行长度等于 `width*grid`。示例的省略号不是合法内容，仅示意。
- `textures` 每项传给砖纹生成器（可带任意 `preset`、`seed`、`hue`、`saturation`、`roughness`、`metallic`、`emissive` 等参数），每项生成 albedo+normal+pbr 三图。想用非程序生成的贴图，请改用 Node API。
- 顶层 `interaction` 可选，原样进入对象定义；当前只支持四个字段。
- 示例蓝图：[clay_corbel.bp.json](../tools/blueprints/clay_corbel.bp.json)（16×16×16 层数组，读起来较长）；[lake_arch_screen.bp.json](../tools/blueprints/lake_arch_screen.bp.json)（8 格分辨率，每层 8 行）。

## 6. 函数 API 示例

```js
import { brickMaps } from './tools/lib/textures.mjs';
import { materialDesign, objectDesign, VoxelGrid, validateDesign, formatDefineCommand } from './tools/lib/design.mjs';

const maps = brickMaps({ preset: 'smoked-clay', seed: 11 });
const maps2 = brickMaps({ preset: 'lake-slate', seed: 23 });
const material = materialDesign({
  slot: 0, label: '烟熏陶土砖', why: '已核对原版砖类三态缺少目标色，先新增一套三图材质套系。',
  albedo: maps.albedo, normal: maps.normal, pbr: maps.pbr,
  interaction: { message: '轻触砖面', sound: 'minecraft:block.bell.use', volume: 0.8, pitch: 1.0 },
});

const grid = new VoxelGrid({ grid: 4, width: 1, height: 1, depth: 1 }); // 4³=64 体素
grid.fill(0, 0, 0, 4, 1, 4, 1);       // 底板
grid.fill(1, 1, 1, 3, 3, 3, 2);       // 第二套材质的小方块
const object = objectDesign({
  id: 'test_pedestal', label: '测试台', why: '整砖、半砖、楼梯无法形成单格内双材质嵌入式台座，先用体素验证。',
  grid: 4, width: 1, height: 1, depth: 1, maps: [maps, maps2], cells: grid.cells,
});
console.log(validateDesign(material).jsonChars, validateDesign(object).occupiedVoxels);
console.log(formatDefineCommand(object).slice(0, 18)); // "/aidstudio define "
```

构造器接受 1024 字节 RGBA、PNG Buffer/Uint8Array 或 PNG base64 字符串；`materialDesign` 的 `albedo/normal/pbr` 与 `objectDesign` 的 `maps[i].albedo/normal/pbr` 都不可省略。上面双材质小台座若真要提交，记得先把 `maps`、`maps2` 对应的材质套系按路线 1 登记，或者改用已登记槽位的纹理；完整可用产物请直接看 `tools/examples` 或 `blueprints`。

## 7. 常见错误与排查

| 现象/报错 | 原因与处理 |
| --- | --- |
| `必须提供必选字段 normals/pbrs`、`缺少必填的 pbrs 贴图数组` | 使用了旧版无 PBR JSON。每套材质必须生成三图，重新用当前工具生成并替换旧文件。 |
| `normals 有 X 张，必须与 textures 的 Y 张等长` | 对象多套材质时三个数组索引必须一一对应；检查是否漏了某套的法线或 PBR。 |
| `PNG 为 N 字节，超过单张 4096 字节上限` | 单张 PNG 编码后文件大小超限；不要塞高熵噪声/大量独特色，降低细节或换更紧凑的图。 |
| `textures[0] 必须是 16×16` | 图尺寸不对；工具只生成 16×16，外部 PNG 也必须是 16×16。 |
| `JSON 超过 28000 字符` | 减小材质数/贴图体积或简化体素；保持紧凑 JSON，不用 pretty 发送。 |
| `交互音效未注册：...` | `sound` 不是已注册 SoundEvent 或拼错；工具无法查服务端注册表，请使用已知注册 ID。 |
| `interaction 不支持字段 ...` / `至少需要 message 或 sound` | 简单 `interaction` 仍只支持 `message/sound/volume/pitch`；高级逻辑与 `screens` 属于独立 `aidstudio.program/1` 程序定义（t6 GUI 运行时已实现但真实客户端未实机验收），不要写入 `interaction`。 |
| `why 至少 8 个字符` / `label ... 48` | 补全选型理由/缩短名称；理由要写清已检查哪些标准方块及为何不足。 |
| `runs 总长度 X，应为 Y` 或 `超出体素范围` | RLE 没铺满或超出体积；用 `VoxelGrid`/蓝图编译，不要手改 runs。 |
| `位置已有方块，不自动替换` / `区块尚未加载` / `已被 aidstudio 施工记录占用` | 施工预检失败且世界未被修改。换空位、靠近加载区块、先移除冲突的旧施工记录。 |
| `OBJECT 定义 X 不接受 variant` | 对象只能 `/aidstudio place clay_corbel x y z`，不要传 `:full` 或第四参数。 |
| `原型暂只支持主世界施工/移除` | 当前放置记录索引不含维度；只在主世界施工。 |
| `设计 X 仍有 N 处施工...`（delete）或 `仍有放置，不能修改 kind/grid/占地` | 先 `/aidstudio remove` 全部对应放置，再删除或改尺寸。 |
| 客户端看到紫黑棋盘格 | 客户端未收到定义、id 未定义或贴图创建失败；先 `/aidstudio list` 确认，重新进服同步或查客户端日志。标准物品直接放置也要求该槽位已定义材质。 |
| `define` 命令发不出去/被截断 | 使用了玩家聊天栏。改用服务端控制台/RCON/桥接控制台或 `definefile`。 |

## 8. 本地验证与证据范围

离线工具回归（无网络、无真实服务器写入）：

```powershell
cd aidstudio-forge\tools
npm test
npm run check-examples
```

测试覆盖：PNG 编解码/CRC 与像素往返、四套低饱和三图尺寸/字节/法线单位长度/PBR 通道、旧无 PBR JSON 拒绝、`interaction` 边界、RLE 跨行跨层、体素蓝图层级校验、样例与蓝图逐字节可重建、CLI 参数与退出码、`--bridge` 仅经 stdin 的假程序测试、离线预览。

这些测试**不执行 Forge 游戏**，不证明实机 TPS/FPS、客户端着色效果或服务端命令在特定整合包内无冲突；模组编译与隔离实机验证由主线/独立复核执行并另见其验收记录。工具文档只对“工具行为与当前源码约定的一致性”作证据说明。
