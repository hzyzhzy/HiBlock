#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { BRICK_PRESETS } from './lib/textures.mjs';
import {
  DEFAULT_MATERIAL_SIZE, HD_MIN_SIZE, HD_MAX_SIZE, HD_LEGACY_SIZES, HD_MAPS, HD_MAX_PNG_BYTES,
  validateHdSize, generateHdSet, verifyHdManifest,
} from './lib/hd-textures.mjs';

const HELP = `AidStudio 高清源生成器（opt-in；离线，只写本地 PNG，不连接服务器）

AI 尺度决策：
  默认材质仍是 16×16（常规方块/普通表面通常已经够用）。
  只有确实需要更细的纹理/法线细节、近看大面或高清屏幕图片时，才为那套材质 opt-in HD 源；
  按实际需要选边长，不要惯性选 1024 或整套旧档位——显存约 Σ(size²×4)、带宽与解码成本随边长平方增长。
  尺寸可选任意整数 ${HD_MIN_SIZE}..${HD_MAX_SIZE}（方形暂限，三通道可各自独立选择）。

用法：
  node aidstudio-hd.mjs sizes
  node aidstudio-hd.mjs generate --out DIR [--presets ${Object.keys(BRICK_PRESETS).join(',')}]
        (1) 任意同尺寸一组或多组：--size N [--size M ...]
            例：--size 100 --size 384 生成 100 和 384 两套（每套 albedo/normal/pbr 同尺寸）。
        (2) 各通道独立尺寸（单组）：--size N [--albedo-size A] [--normal-size B] [--pbr-size P]
            未指定的通道用基准 --size 值；例：--size 100 --normal-size 384。
        (3) 兼容旧 powers 样例：--sizes 64,256,512,1024（或完全省略尺寸参数时仍默认这四套）。
            四套齐全时自动附带 a1024_n512_p256 与 a512_n256_p64 两个混合样例。
        [--name hd] [--seed N] [--weathering 0..1]
      可选 seeded weathering（默认 0 完全不变）：用 --seed 复现轻微砖面明度/色相变化、斑驳、
      灰缝磨耗，并让 normal 微扰与 PBR 粗糙度/AO 分布对应；只在确实需要做旧纹理时开启。
      输出 <DIR>/<name>_<preset>_<map>_<size>.png 与 <DIR>/manifest.json（字节、sha256、
      显存估算、sets/mixedVariants/files）。单张 PNG 编码后不得超过 ${HD_MAX_PNG_BYTES} 字节。
  node aidstudio-hd.mjs verify <manifest.json> [--decode]
      校验文件存在、字节数、sha256、正方形尺寸、允许范围 ${HD_MIN_SIZE}..${HD_MAX_SIZE}；
      --decode 额外用内置 PNG 解码器完整解码。
  node aidstudio-hd.mjs help

生成的 PNG 是 hdput 的输入源，不是已经封装好的 aidstudio:texture 网络流。
PBR 通道 R=AO、G=roughness、B=metalness、A=emissive。
`;

function fail(message) {
  throw new Error(message);
}

function parse(commandArgs, options) {
  try {
    return parseArgs({ args: commandArgs, options, allowPositionals: true, strict: true });
  } catch (error) {
    throw new Error(error.message);
  }
}

function parseSizeToken(raw, label) {
  const text = String(raw).trim();
  if (!/^[0-9]+$/.test(text)) fail(`${label} 须为 ${HD_MIN_SIZE}–${HD_MAX_SIZE} 的整数（方形暂限，实际 ${String(raw)}）`);
  return validateHdSize(Number(text), label);
}

function generate(args) {
  const { values } = parse(args, {
    out: { type: 'string' },
    presets: { type: 'string' },
    sizes: { type: 'string' },
    size: { type: 'string', multiple: true },
    'albedo-size': { type: 'string' },
    'normal-size': { type: 'string' },
    'pbr-size': { type: 'string' },
    name: { type: 'string' },
    seed: { type: 'string' },
    weathering: { type: 'string' },
    help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (!values.out) fail('generate 需要 --out DIR');
  const presets = (values.presets ?? 'smoked-clay').split(',').map((s) => s.trim()).filter(Boolean);
  const sizeFlags = values.size ?? [];
  const hasChannelOverride = ['albedo-size', 'normal-size', 'pbr-size'].some((key) => values[key] !== undefined);
  let sizes;
  let variants = [];
  if (hasChannelOverride) {
    if (values.sizes !== undefined) fail('--sizes 不能与 --albedo-size/--normal-size/--pbr-size 同时使用；逐通道选尺寸请用 --size 基准');
    if (sizeFlags.length !== 1) fail('使用 --albedo-size/--normal-size/--pbr-size 时需给且只给一个基准 --size N；多组同尺寸请用多个 --size');
    const base = parseSizeToken(sizeFlags[0], 'size');
    variants = [{
      albedo: values['albedo-size'] === undefined ? base : parseSizeToken(values['albedo-size'], 'albedo-size'),
      normal: values['normal-size'] === undefined ? base : parseSizeToken(values['normal-size'], 'normal-size'),
      pbr: values['pbr-size'] === undefined ? base : parseSizeToken(values['pbr-size'], 'pbr-size'),
    }];
    sizes = [];
  } else if (values.sizes !== undefined || sizeFlags.length > 0) {
    sizes = [];
    if (values.sizes !== undefined) {
      const tokens = values.sizes.split(',').map((s) => s.trim());
      if (tokens.length === 0 || tokens.some((t) => t === '')) fail('--sizes 需要逗号分隔的非空整数列表');
      for (const token of tokens) sizes.push(parseSizeToken(token, 'sizes'));
    }
    for (const raw of sizeFlags) sizes.push(parseSizeToken(raw, 'size'));
    if (sizes.length === 0) fail('至少需要一个尺寸');
    if (new Set(sizes).size !== sizes.length) fail('尺寸列表不能重复');
  } else {
    // 兼容旧 powers 样例；这只是默认样例，不是允许尺寸白名单。AI 应显式按需要传 --size N。
    sizes = [...HD_LEGACY_SIZES];
  }
  let seed;
  if (values.seed !== undefined) {
    seed = Number(values.seed);
    if (!Number.isInteger(seed)) fail('--seed 需要整数');
  }
  let weathering;
  if (values.weathering !== undefined) {
    weathering = Number(values.weathering);
    if (values.weathering.trim() === '' || !Number.isFinite(weathering) || weathering < 0 || weathering > 1) fail('--weathering 需要 0–1 的数字（0 关闭，默认 0）');
  }
  const outDir = path.resolve(values.out);
  const started = Date.now();
  const manifest = generateHdSet({ outDir, presets, sizes, variants, name: values.name ?? 'hd', seed, weathering });
  const totalBytes = manifest.files.reduce((sum, file) => sum + file.bytes, 0);
  process.stdout.write(`${JSON.stringify({
    ok: true,
    outDir,
    manifestPath: path.join(outDir, 'manifest.json'),
    presets: manifest.presets,
    defaultMaterialSize: DEFAULT_MATERIAL_SIZE,
    allowedSizeRange: [HD_MIN_SIZE, HD_MAX_SIZE],
    sizes: manifest.sizes,
    weathering: manifest.weathering,
    sets: manifest.sets.length,
    files: manifest.files.length,
    totalBytes,
    mixedVariants: manifest.mixedVariants.map((item) => item.name),
    elapsedMs: Date.now() - started,
  }, null, 2)}\n`);
  return 0;
}

function verify(args) {
  const { values, positionals } = parse(args, { decode: { type: 'boolean' }, help: { type: 'boolean' } });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  if (positionals.length !== 1) fail('verify 需要 manifest.json 路径');
  const manifestPath = path.resolve(positionals[0]);
  if (!fs.existsSync(manifestPath)) fail(`manifest 不存在：${manifestPath}`);
  const result = verifyHdManifest(manifestPath, { decode: Boolean(values.decode) });
  process.stdout.write(`${JSON.stringify({ manifestPath, decode: Boolean(values.decode), ...result })}\n`);
  return result.ok ? 0 : 1;
}

function main(argv) {
  const [command, ...rest] = argv;
  if (!command || command === 'help' || command === '--help' || command === '-h') {
    process.stdout.write(HELP);
    return 0;
  }
  if (command === 'sizes') {
    process.stdout.write(`${JSON.stringify({
      defaultMaterialSize: DEFAULT_MATERIAL_SIZE,
      allowedSizeRange: [HD_MIN_SIZE, HD_MAX_SIZE],
      squareOnly: true,
      legacySampleSizes: HD_LEGACY_SIZES,
      maps: HD_MAPS,
      maxPngBytes: HD_MAX_PNG_BYTES,
      presets: Object.keys(BRICK_PRESETS),
    })}\n`);
    return 0;
  }
  if (command === 'generate') return generate(rest);
  if (command === 'verify') return verify(rest);
  fail(`未知子命令 ${command}；运行 node aidstudio-hd.mjs help`);
}

try {
  process.exitCode = main(process.argv.slice(2));
} catch (error) {
  process.stderr.write(`错误：${error.message}\n`);
  process.exitCode = 1;
}
