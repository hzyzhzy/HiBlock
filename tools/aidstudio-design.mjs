#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { parseArgs } from 'node:util';
import { encodePng } from './lib/png.mjs';
import { BRICK_PRESETS, LOW_SATURATION_CEILING, brickMaps, resolveBrickOptions } from './lib/textures.mjs';
import {
  DesignError, materialDesign, parseDesign, stringifyDesign,
  validateDesign, formatDefineCommand, formatDefineFileCommand, canonicalDesignJson, LIMITS,
} from './lib/design.mjs';
import { compileBlueprint } from './lib/blueprint.mjs';
import { renderMaterialPreview, renderObjectPreview } from './lib/preview.mjs';

export const HELP = `AidStudio 设计助手（离线生成，不连接服务器）

用法：
  node aidstudio-design.mjs guide
      打印“复用原版 → 新材质三态套系 → 自由体素/多格对象”的选择步骤。
  node aidstudio-design.mjs presets
      列出低饱和砖纹预设与允许的参数范围。
  node aidstudio-design.mjs brick [砖纹选项] [--map albedo|normal|pbr|all] [--out FILE | --out-dir DIR]
      生成同一套参数的 albedo、法线、PBR 三张 16×16 PNG。默认 --map all：
      无输出参数时打印三张图的 base64；--out-dir 写 albedo.png/normal.png/pbr.png；
      --out FILE 只用于 --map albedo|normal|pbr 的单张输出。
  node aidstudio-design.mjs material --slot 0..63 --label 文本 --why 文本 [砖纹选项]
                                    [--message 文本] [--sound 命名空间:音效] [--volume 0.05..4] [--pitch 0.5..2]
                                    [--out design.json]
      生成 kind=material 标准材质 JSON（一套三图供整砖、半砖、楼梯共用；可选 interaction）。
      物理预留64槽 material_0…63，默认仅 material_0…15 激活；slot 16..63 可离线生成但工具会警告：
      服务端必须已自动扩容并重启激活该槽后才能 define/place（隐藏槽位会被拒绝；/aidstudio capacity 可查）。
  node aidstudio-design.mjs object --blueprint blueprint.json [--out design.json]
      编译分层字符蓝图，生成 kind=object 自由体素/多格对象 JSON（每套材质三图必选）。
  node aidstudio-design.mjs validate <design.json>
  node aidstudio-design.mjs inspect  <design.json>
      按服务端契约校验并输出摘要（三图字节、interaction、体素数、runs 数、紧凑 JSON 长度）。
  node aidstudio-design.mjs preview <design.json> [--out preview.png] [--scale N]
      离线预览：材质输出放大的 16×16 albedo 贴图；对象输出正交等轴近似图（仅看轮廓/材质分区，
      不能替代游戏内实机截图）。--scale 对材质是像素倍数，对对象是每体素像素数。
  node aidstudio-design.mjs command <design.json> [--form define|definefile] [--name NAME]
                                    [--bridge EXE] [--bridge-arg ARG]...
      只打印时输出服务端命令。给 --bridge 时启动本地包装程序，把一行命令写进它的 stdin；
      本工具自身不联网、不读写服务器文件。--form definefile 只生成 /aidstudio definefile 命令，
      对应 JSON 需由管理员另行放到服务端存档目录的 aidstudio/designs/ 下。

砖纹选项（默认预设 smoked-clay）：
  --preset ${Object.keys(BRICK_PRESETS).join('|')}
  --seed 整数   --hue 0..360   --saturation 0.04..${LOW_SATURATION_CEILING}
  --lightness 0.28..0.68   --mortar-saturation 0.02..${LOW_SATURATION_CEILING}
  --mortar-lightness 0.18..0.65   --roughness 0..1   --metallic 0..1
  --emissive 0..255（PBR 的 A 通道）   --relief 0..4（法线强度）   --aoDepth 0..0.9
  --weathering 0..1（可选做旧强度，默认 0 完全不变；配合 --seed 复现；不强制启用 HD）
  命令行参数覆盖预设里的同名字段。

高清尺度：默认材质 16×16 通常够用；HD 源是 AI 按需 opt-in（aidstudio-hd.mjs），
仅需要更细纹理/法线/屏幕图时才选实际所需边长（任意整数 17–1024，方形暂限，三通道可独立），
不要默认选 1024；显存/带宽随边长平方增长。旧 64/256/512/1024 powers 样例仍兼容。

通用：--help 查看本帮助。material / object 不给 --out 时，stdout 直接输出紧凑设计 JSON，
可直接重定向保存；给 --out 时写无 BOM 的 UTF-8 文件并在 stdout 打印摘要。
`;

class UsageError extends Error {}

function failUsage(message) {
  throw new UsageError(message);
}

function parse(commandArgs, options) {
  try {
    return parseArgs({ args: commandArgs, options, allowPositionals: true, strict: true });
  } catch (error) {
    failUsage(error.message);
  }
}

function numberFromFlag(raw, name) {
  if (raw === undefined) return undefined;
  const value = Number(raw);
  if (raw.trim() === '' || !Number.isFinite(value)) failUsage(`--${name} 需要数字，实际为 ${raw}`);
  return value;
}

function brickOptionsFromFlags(values) {
  const options = { preset: values.preset ?? 'smoked-clay' };
  if (values.seed !== undefined) options.seed = numberFromFlag(values.seed, 'seed');
  for (const key of ['hue', 'saturation', 'lightness', 'mortarSaturation', 'mortarLightness', 'roughness', 'metallic', 'emissive', 'relief', 'aoDepth', 'weathering']) {
    const flag = key === 'mortarSaturation' ? 'mortar-saturation' : key === 'mortarLightness' ? 'mortar-lightness' : key;
    if (values[key] !== undefined) options[key] = numberFromFlag(values[key], flag);
  }
  return options;
}

const TEXTURE_FLAGS = {
  preset: { type: 'string' },
  seed: { type: 'string' },
  hue: { type: 'string' },
  saturation: { type: 'string' },
  lightness: { type: 'string' },
  'mortar-saturation': { type: 'string' },
  'mortar-lightness': { type: 'string' },
  roughness: { type: 'string' },
  metallic: { type: 'string' },
  emissive: { type: 'string' },
  relief: { type: 'string' },
  aoDepth: { type: 'string' },
  weathering: { type: 'string' },
};

function ensureParent(file) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
}

function writeUtf8(file, text) {
  ensureParent(file);
  fs.writeFileSync(file, text, 'utf8');
}

function readDesignFile(file) {
  let text;
  try {
    text = fs.readFileSync(file, 'utf8');
  } catch (error) {
    throw new DesignError(`无法读取 ${file}：${error.message}`);
  }
  return parseDesign(text);
}

function summaryFor(doc, extra = {}) {
  const summary = validateDesign(doc);
  return { ...summary, ...extra };
}

function printJson(value) {
  process.stdout.write(`${JSON.stringify(value)}\n`);
}

function emitWarnings(summary) {
  for (const warning of summary.warnings ?? []) process.stderr.write(`提示：${warning}\n`);
}

function runBrick(args) {
  const { values } = parse(args, {
    ...TEXTURE_FLAGS,
    map: { type: 'string' }, out: { type: 'string' }, 'out-dir': { type: 'string' }, help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  const options = brickOptionsFromFlags(values);
  const resolved = resolveBrickOptions(options);
  const mapChoice = values.map ?? 'all';
  if (!['all', 'albedo', 'normal', 'pbr'].includes(mapChoice)) failUsage('--map 只能是 all、albedo、normal 或 pbr');
  if (values.out && values['out-dir']) failUsage('--out 与 --out-dir 不能同时使用');
  const rgbaMaps = brickMaps(options);
  const encode = (map) => encodePng(rgbaMaps[map]);
  const chosen = mapChoice === 'all' ? ['albedo', 'normal', 'pbr'] : [mapChoice];
  if (values['out-dir']) {
    const dir = path.resolve(values['out-dir']);
    fs.mkdirSync(dir, { recursive: true });
    const files = {};
    for (const map of chosen) {
      const png = encode(map);
      const file = path.join(dir, `${map}.png`);
      fs.writeFileSync(file, png);
      files[map] = { path: file, pngBytes: png.length };
    }
    printJson({ ok: true, directory: dir, maps: files, options: resolved });
    return 0;
  }
  if (values.out && mapChoice === 'all') {
    failUsage('--map all 请配 --out-dir DIR；若只写一张 PNG，请指定 --map albedo|normal|pbr');
  }
  if (values.out) {
    const png = encode(mapChoice);
    const file = path.resolve(values.out);
    ensureParent(file);
    fs.writeFileSync(file, png);
    printJson({ ok: true, map: mapChoice, path: file, width: 16, height: 16, pngBytes: png.length, options: resolved });
    return 0;
  }
  if (mapChoice === 'all') {
    const maps = {};
    for (const map of chosen) {
      const png = encode(map);
      maps[map] = { width: 16, height: 16, pngBytes: png.length, pngBase64: png.toString('base64') };
    }
    printJson({ width: 16, height: 16, maps, options: resolved });
    return 0;
  }
  const png = encode(mapChoice);
  printJson({ map: mapChoice, width: 16, height: 16, pngBytes: png.length, pngBase64: png.toString('base64'), options: resolved });
  return 0;
}

function interactionFromFlags(values) {
  if (values.message === undefined && values.sound === undefined && values.volume === undefined && values.pitch === undefined) {
    return undefined;
  }
  const interaction = {};
  if (values.message !== undefined) interaction.message = values.message;
  if (values.sound !== undefined) interaction.sound = values.sound;
  if (values.volume !== undefined) interaction.volume = numberFromFlag(values.volume, 'volume');
  if (values.pitch !== undefined) interaction.pitch = numberFromFlag(values.pitch, 'pitch');
  return interaction;
}

function runMaterial(args) {
  const { values } = parse(args, {
    ...TEXTURE_FLAGS,
    slot: { type: 'string' }, label: { type: 'string' }, why: { type: 'string' },
    message: { type: 'string' }, sound: { type: 'string' }, volume: { type: 'string' }, pitch: { type: 'string' },
    out: { type: 'string' }, help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (values.slot === undefined) failUsage(`material 需要 --slot 0..${LIMITS.MATERIAL_SLOTS - 1}`);
  if (values.label === undefined) failUsage('material 需要 --label');
  if (values.why === undefined) failUsage('material 需要 --why（至少 8 个字符）');
  const slot = numberFromFlag(values.slot, 'slot');
  const maps = brickMaps(brickOptionsFromFlags(values));
  const doc = materialDesign({
    slot, label: values.label, why: values.why,
    albedo: maps.albedo, normal: maps.normal, pbr: maps.pbr,
    interaction: interactionFromFlags(values),
  });
  const summary = validateDesign(doc);
  emitWarnings(summary);
  if (!values.out) {
    process.stdout.write(`${JSON.stringify(doc)}\n`);
    return 0;
  }
  const file = path.resolve(values.out);
  writeUtf8(file, `${stringifyDesign(doc)}\n`);
  printJson({ ...summary, path: file });
  return 0;
}

function runObject(args) {
  const { values, positionals } = parse(args, {
    blueprint: { type: 'string' }, out: { type: 'string' }, help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (positionals.length > 0) failUsage('object 不接受额外位置参数，请用 --blueprint <file>');
  if (!values.blueprint) failUsage('object 需要 --blueprint <blueprint.json>');
  let blueprint;
  try {
    blueprint = parseDesign(fs.readFileSync(values.blueprint, 'utf8'));
  } catch (error) {
    throw new DesignError(`无法读取蓝图 ${values.blueprint}：${error.message}`);
  }
  const doc = compileBlueprint(blueprint);
  if (!values.out) {
    process.stdout.write(`${JSON.stringify(doc)}\n`);
    return 0;
  }
  const file = path.resolve(values.out);
  writeUtf8(file, `${stringifyDesign(doc)}\n`);
  printJson(summaryFor(doc, { path: file }));
  return 0;
}

function runValidateLike(args) {
  const { values, positionals } = parse(args, { help: { type: 'boolean' } });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (positionals.length !== 1) failUsage('需要一个 design.json 路径');
  const file = path.resolve(positionals[0]);
  const doc = readDesignFile(file);
  const summary = validateDesign(doc);
  printJson({ ...summary, path: file });
  emitWarnings(summary);
  return 0;
}

function sendToBridge(executable, bridgeArgs, command) {
  return new Promise((resolve, reject) => {
    let child;
    try {
      child = spawn(executable, bridgeArgs, { stdio: ['pipe', 'inherit', 'inherit'], shell: false, windowsHide: true });
    } catch (error) {
      reject(error);
      return;
    }
    let settled = false;
    const finish = (fn, value) => {
      if (settled) return;
      settled = true;
      fn(value);
    };
    child.once('error', (error) => finish(reject, error));
    child.stdin.on('error', () => {
      // 包装程序提前退出时由 close 的退出码报告失败，避免未处理的 EPIPE。
    });
    child.once('close', (code) => finish(resolve, code ?? 1));
    child.stdin.end(`${command}\n`);
  });
}

async function runCommand(args) {
  const { values, positionals } = parse(args, {
    form: { type: 'string' }, name: { type: 'string' },
    bridge: { type: 'string' }, 'bridge-arg': { type: 'string', multiple: true },
    help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (positionals.length !== 1) failUsage('command 需要一个 design.json 路径');
  const file = path.resolve(positionals[0]);
  const doc = readDesignFile(file);
  canonicalDesignJson(doc);
  const form = values.form ?? 'define';
  if (form !== 'define' && form !== 'definefile') failUsage('--form 只能是 define 或 definefile');
  const command = form === 'definefile'
    ? formatDefineFileCommand(values.name ?? doc.id)
    : formatDefineCommand(doc);
  if (values.bridge === undefined) {
    if (values['bridge-arg']?.length) failUsage('--bridge-arg 需要与 --bridge 一起使用');
    process.stdout.write(`${command}\n`);
    return 0;
  }
  const bridgeArgs = values['bridge-arg'] ?? [];
  try {
    const code = await sendToBridge(values.bridge, bridgeArgs, command);
    return code;
  } catch (error) {
    throw new DesignError(`无法启动桥接程序 ${values.bridge}：${error.message}`);
  }
}

function runPreview(args) {
  const { values, positionals } = parse(args, {
    out: { type: 'string' }, scale: { type: 'string' }, help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (positionals.length !== 1) failUsage('preview 需要一个 design.json 路径');
  const file = path.resolve(positionals[0]);
  const doc = readDesignFile(file);
  const summary = validateDesign(doc);
  const requested = numberFromFlag(values.scale, 'scale');
  let rendered;
  if (summary.kind === 'material') rendered = renderMaterialPreview(doc, { scale: requested ?? 12 });
  else rendered = renderObjectPreview(doc, { unit: requested ?? 14 });
  if (values.out) {
    const outFile = path.resolve(values.out);
    ensureParent(outFile);
    fs.writeFileSync(outFile, rendered.png);
    printJson({ ok: true, path: outFile, width: rendered.width, height: rendered.height, pngBytes: rendered.png.length });
  } else {
    printJson({ width: rendered.width, height: rendered.height, pngBytes: rendered.png.length, pngBase64: rendered.png.toString('base64') });
  }
  return 0;
}

function guideText() {
  return `AidStudio 设计路线（自上而下，够用就停）

0. 先复用已有标准方块：查原版/整合包以及此前通过 aidstudio list、material_<N> 定义和已有 JSON 生成过的 HiBlock 材质/对象。
   已有同色系材质套系能满足整砖/半砖/楼梯，或已有对象能满足形状/功能与尺寸，就直接复用，不新建、不占新槽。
   示例：tools/examples/01_reuse_vanilla.plan.json。why 里写明查过哪些历史设计和现成材质、为何不够。
1. 确实需要新颜色/纹理：用 material --slot N 新增一套材质（albedo、normal、pbr 三张 16×16 PNG 必选）。
   物理预留 material_0 … material_63；世界默认激活前16槽，剩余未设计槽<10时会把扩容持久排队、下次世界重启自动加16（最高64）；
   服务端只接受当前激活范围内的 material_N，一套材质统一供整砖/半砖/楼梯三种状态。/aidstudio capacity 可查看当前容量。
   没有任意命名的方块注册。
2. 标准三态仍表达不了形状（连续曲线、拱洞、单格异形等）：才用 object。
   object 只调用 --blueprint 编译；每套材质三图随对象自带，不会自动引用 material_N；
   若同一新纹理也要做整砖/半砖/楼梯，先按第 1 步登记套系再发对象。
   单格体素 grid 越细越精细但碰撞/形状/runs 也更重；多格对象是一个独立逻辑对象。

贴图约定：textures=albedo，normals=切线空间法线（中性 128,128,255,255），
pbrs 的 R=AO、G=粗糙度、B=金属度、A=自发光（0–255）。三数组必选、等长、每张 PNG ≤4096 字节。
可选 interaction（message / sound / volume / pitch）是顶层声明式元数据，不执行代码；
tool 只检查语法，sound 必须已在服务端注册。客户端实际着色与交互表现以本模组实现为准。

高清尺度（默认够用就好，HD 是 opt-in）：
  默认材质与对象使用 16×16 三图，通常已经够用；不要一上来就为所有材质生成高清源。
  只有确实需要更细的纹理/法线细节或高清屏幕图片时，才用 tools/aidstudio-hd.mjs 生成；
  边长按实际需要选任意整数 17–1024（方形暂限，albedo/normal/pbr 三通道可各自独立选），
  例如 --size 100 或 --size 100 --normal-size 384；不要惯性选 1024。
  显存约 Σ(边长²×4)、带宽/解码随边长平方增长，先用最小够用尺寸。
  旧 64/256/512/1024 powers 样例仍可用，但不是唯一可选值；HD 是独立高清源，不改变设计 JSON 的 16×16 三图协议。
  可选做旧：需要随机纹理/做旧时加 --weathering 0..1 与 --seed N（如 --weathering 0.6 --seed 42）；
  它只轻微改变 albedo 明度/色相/斑驳/灰缝磨耗并对应 normal 微扰与 PBR 粗糙度/AO，默认 0 关闭，不强制开 HD。

生成后：
  node tools/aidstudio-design.mjs validate 文件.json
  node tools/aidstudio-design.mjs command 文件.json
  → 输出 /aidstudio define <紧凑 JSON>。贴图 base64 后通常远超玩家聊天栏 256 字符限制，
    应交给服务端控制台/RCON/桥接的控制台命令；也可把文件放到服务端
    <world>/aidstudio/designs/<name>.json 后执行 /aidstudio definefile <name>。
  --bridge EXE --bridge-arg ARG 只是把命令行写到本地包装程序的 stdin，工具自身不连接服务器。

放置前先选址并确认；详细协议、性能与边界见 docs/USAGE.md。`;
}

async function main(argv) {
  if (argv.length === 0 || argv[0] === 'help' || argv[0] === '--help' || argv[0] === '-h') {
    process.stdout.write(HELP);
    return 0;
  }
  const [command, ...rest] = argv;
  if (command === 'guide') {
    process.stdout.write(`${guideText()}\n`);
    return 0;
  }
  if (command === 'presets') {
    console.log(JSON.stringify({ lowSaturationCeiling: LOW_SATURATION_CEILING, presets: BRICK_PRESETS }, null, 2));
    return 0;
  }
  if (command === 'brick') return runBrick(rest);
  if (command === 'material') return runMaterial(rest);
  if (command === 'object') return runObject(rest);
  if (command === 'validate' || command === 'inspect') return runValidateLike(rest);
  if (command === 'command') return runCommand(rest);
  if (command === 'preview') return runPreview(rest);
  failUsage(`未知子命令 ${command}；运行 node aidstudio-design.mjs help 查看用法`);
}

try {
  process.exitCode = await main(process.argv.slice(2));
} catch (error) {
  if (error instanceof UsageError) {
    process.stderr.write(`用法错误：${error.message}\n运行 node aidstudio-design.mjs help 查看用法。\n`);
    process.exitCode = 2;
  } else if (error instanceof DesignError) {
    process.stderr.write(`无效设计：${error.message}\n`);
    process.exitCode = 1;
  } else {
    process.stderr.write(`错误：${error.stack ?? error}\n`);
    process.exitCode = 1;
  }
}
