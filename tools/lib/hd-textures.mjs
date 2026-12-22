import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { encodePng, decodePngRgba } from './png.mjs';
import { BRICK_PRESETS, LOW_SATURATION_CEILING, hslToRgb, resolveBrickOptions } from './textures.mjs';

export const DEFAULT_MATERIAL_SIZE = 16;
export const HD_MIN_SIZE = 17;
export const HD_MAX_SIZE = 1024;
/** 历史样例尺寸，继续保留用于旧 powers 样例与夹具回归；不是允许尺寸的白名单。 */
export const HD_LEGACY_SIZES = Object.freeze([64, 256, 512, 1024]);
/** @deprecated 请用 HD_LEGACY_SIZES 表示旧样例；允许范围是 17..1024 的任意整数。 */
export const HD_SIZES = HD_LEGACY_SIZES;
export const HD_MAX_PNG_BYTES = 8 * 1024 * 1024;
export const HD_MAPS = Object.freeze(['albedo', 'normal', 'pbr']);
export const HD_MANIFEST_SCHEMA = 'aidstudio.hd-source-manifest/1';

export function isAllowedHdSize(size) {
  return Number.isInteger(size) && size >= HD_MIN_SIZE && size <= HD_MAX_SIZE;
}

export function validateHdSize(size, name = 'size') {
  if (!isAllowedHdSize(size)) {
    throw new RangeError(`${name} 须为 ${HD_MIN_SIZE}–${HD_MAX_SIZE} 的整数（方形暂限，实际 ${String(size)}）`);
  }
  return size;
}

function clamp(value, min, max) {
  return Math.min(max, Math.max(min, value));
}

function hash(seed, a, b, c = 0) {
  let h = (seed ^ Math.imul(a + 1, 0x9e3779b1) ^ Math.imul(b + 1, 0x85ebca6b) ^ Math.imul(c + 1, 0xc2b2ae35)) >>> 0;
  h ^= h >>> 16;
  h = Math.imul(h, 0x7feb352d) >>> 0;
  h ^= h >>> 15;
  h = Math.imul(h, 0x846ca68b) >>> 0;
  return (h ^ (h >>> 16)) >>> 0;
}

function direct(seed, a, b, c = 0) {
  return (hash(seed, a, b, c) / 4294967296) * 2 - 1;
}

function unit(seed, a, b, c = 0) {
  return hash(seed, a, b, c) / 4294967296;
}

function geometryOf(size) {
  const joint = Math.max(1, Math.round(size / 128));
  const avgCourse = size / 4;
  const period = size / 2;
  const offsetStep = Math.max(1, Math.round(size / 4));
  return { size, joint, avgCourse, period, offsetStep };
}

function patternAt(g, x, y) {
  const { size, joint, period, offsetStep } = g;
  const course = Math.min(3, Math.floor((y * 4) / size));
  const y0 = Math.ceil((course * size) / 4);
  const y1 = Math.ceil(((course + 1) * size) / 4);
  const row = y - y0;
  const courseHeight = y1 - y0;
  const offset = (course & 1) * offsetStep;
  const shifted = (x + offset) % size;
  const lane = Math.min(1, Math.floor(shifted / period));
  const lanePos = shifted - lane * period;
  const mortar = row >= courseHeight - joint || lanePos < joint;
  return { course, row, courseHeight, lanePos, mortar, brickId: course * 2 + lane };
}

function seededField(seed, n) {
  const field = new Float32Array(n * n);
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) field[y * n + x] = direct(seed, x, y, n);
  return field;
}

function sampleField(field, n, x, y, size) {
  const fx = ((x + 0.5) / size) * n;
  const fy = ((y + 0.5) / size) * n;
  const x0 = Math.floor(fx);
  const y0 = Math.floor(fy);
  const tx = fx - x0;
  const ty = fy - y0;
  const xa = ((x0 % n) + n) % n;
  const xb = (xa + 1) % n;
  const ya = ((y0 % n) + n) % n;
  const yb = (ya + 1) % n;
  const a = field[ya * n + xa];
  const b = field[ya * n + xb];
  const c = field[yb * n + xa];
  const d = field[yb * n + xb];
  return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty;
}

/** 可选 seeded weathering：w=0 不生成场也不改变任何像素，默认行为保持原样。 */
function makeWeatherContext(o) {
  if (!(o.weathering > 0)) return null;
  return {
    w: o.weathering,
    coarse: seededField(o.seed ^ 0x41c6, 16),
    fine: seededField(o.seed ^ 0x7b1d, 64),
  };
}

function weatherAt(o, wc, size, x, y, p) {
  const w = wc.w;
  const patch = 0.65 * sampleField(wc.coarse, 16, x, y, size) + 0.35 * sampleField(wc.fine, 64, x, y, size);
  if (p.mortar) {
    const limit = 0.18 * w;
    const rand = unit(o.seed ^ 0x2d9e, x * 13 + p.row, y + p.course * 5);
    const wear = rand < limit ? w * (0.05 + 0.04 * w) * (1 - rand / limit) : 0;
    return {
      hueShift: 1.5 * w * patch,
      satShift: -0.008 * w * Math.max(0, patch),
      lightShift: 0.03 * w * patch + wear,
      heightShift: -0.02 * w * Math.max(0, patch) - wear * 0.05,
      roughShift: 0.05 * w * Math.max(0, patch) + wear * 0.08,
      aoShift: -0.04 * w * Math.max(0, patch) - wear * 0.06,
    };
  }
  const brickHue = direct(o.seed ^ 0x5a0a, p.brickId, 11 + p.course, 1);
  const brickSat = direct(o.seed ^ 0x6b0b, p.brickId, 13 + p.course, 2);
  const brickLight = direct(o.seed ^ 0x7c0c, p.brickId, 17 + p.course, 3);
  const limit = 0.045 * w;
  const rand = unit(o.seed ^ 0x3e11, x * 17 + p.row, y, p.brickId);
  const pit = rand < limit ? w * (0.05 + 0.06 * w) * (1 - rand / limit) : 0;
  return {
    hueShift: w * (2.8 * brickHue + 1.8 * patch),
    satShift: w * (0.018 * brickSat + 0.012 * patch),
    lightShift: w * (0.035 * patch + 0.018 * brickLight) - pit,
    heightShift: 0.028 * w * patch - pit * 0.8,
    roughShift: w * (0.07 * Math.max(0, -patch) + 0.03 * Math.max(0, patch)) + pit * 0.9,
    aoShift: -0.05 * w * Math.abs(patch) - pit * 0.9,
  };
}

/**
 * 高分辨率程序砖纹：任意整数边长 17..1024 的正方形 RGBA8（方形暂限）。
 * 默认材质仍是 16×16；本函数只服务于 AI 明确选择 opt-in 高清源的场景。
 * 只生成供 hdput 使用的 PNG 源与 manifest；不在这里做网络分块/zlib 流封装。
 */
export function generateHdMaps(options = {}) {
  const size = validateHdSize(options.size, 'size');
  const { size: ignored, ...brickOptions } = options;
  void ignored;
  const o = resolveBrickOptions(brickOptions);
  const wc = makeWeatherContext(o);
  const g = geometryOf(size);
  const { avgCourse, period, joint } = g;
  const pixels = size * size;
  const albedo = Buffer.alloc(pixels * 4);
  const pbr = Buffer.alloc(pixels * 4);
  const height = new Float32Array(pixels);
  const metallicByte = clamp(Math.round(o.metallic * 255), 0, 255);
  const emissiveByte = clamp(Math.round(o.emissive), 0, 255);
  const bevelHeight = Math.max(1, Math.round(avgCourse * 0.04));
  const bevelAlbedo = Math.max(1, Math.round(avgCourse * 0.03));

  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const p = patternAt(g, x, y);
      const idx = y * size + x;
      const at = idx * 4;
      if (p.mortar) {
        const fine = direct(o.seed ^ 0x51a7, x * 9 + p.row, y + p.course * 3) * 0.012;
        const wx = wc ? weatherAt(o, wc, size, x, y, p) : null;
        const hue = o.hue + (wx ? wx.hueShift : 0);
        const saturation = wx ? clamp(o.mortarSaturation + wx.satShift, 0.02, LOW_SATURATION_CEILING) : o.mortarSaturation;
        const lightness = clamp(o.mortarLightness + fine + (wx ? wx.lightShift : 0), 0.12, 0.82);
        const rgb = hslToRgb(hue, saturation, lightness);
        albedo[at] = rgb[0];
        albedo[at + 1] = rgb[1];
        albedo[at + 2] = rgb[2];
        albedo[at + 3] = 255;
        height[idx] = 0.08 + (wx ? wx.heightShift : 0);
        let ao = clamp(1 - o.aoDepth + direct(o.seed ^ 0x3c91, x * 7 + p.row, y) * 0.05, 0, 1);
        let rough = clamp(o.roughness + 0.10 + direct(o.seed ^ 0x3c91, x * 11 + p.row, y) * 0.02, 0, 1);
        if (wx) { ao = clamp(ao + wx.aoShift, 0, 1); rough = clamp(rough + wx.roughShift, 0, 1); }
        pbr[at] = Math.round(ao * 255);
        pbr[at + 1] = Math.round(rough * 255);
        pbr[at + 2] = metallicByte;
        pbr[at + 3] = emissiveByte;
        continue;
      }
      const tone = direct(o.seed ^ 0x2f17, p.brickId, 7 + p.course, 3) * 0.04;
      const top = p.row;
      const bottom = p.courseHeight - joint - 1 - p.row;
      const left = Math.max(0, p.lanePos - joint);
      const right = Math.max(0, period - p.lanePos - joint);
      const edgeDistance = Math.min(top, bottom, left, right);
      let relief = 0;
      if (top < bevelAlbedo) relief += 0.032 * (1 - top / bevelAlbedo);
      if (bottom < bevelAlbedo) relief -= 0.026 * (1 - bottom / bevelAlbedo);
      if (left < bevelAlbedo) relief += 0.014 * (1 - left / bevelAlbedo);
      if (right < bevelAlbedo) relief -= 0.014 * (1 - right / bevelAlbedo);
      const fine = direct(o.seed ^ 0x77a1, x * 31 + p.row, y, p.brickId) * 0.014;
      const grain = direct(o.seed ^ 0x1b3d, x, y * 17 + p.course) * 0.008;
      const wx = wc ? weatherAt(o, wc, size, x, y, p) : null;
      const hue = o.hue + (wx ? wx.hueShift : 0);
      const saturation = wx ? clamp(o.saturation + wx.satShift, 0.04, LOW_SATURATION_CEILING) : o.saturation;
      const lightness = clamp(o.lightness * (1 + tone) + relief + fine + grain + (wx ? wx.lightShift : 0), 0.15, 0.86);
      const rgb = hslToRgb(hue, saturation, lightness);
      albedo[at] = rgb[0];
      albedo[at + 1] = rgb[1];
      albedo[at + 2] = rgb[2];
      albedo[at + 3] = 255;
      height[idx] = (edgeDistance < bevelHeight ? 0.46 : 0.62) + tone * 0.25 + (wx ? wx.heightShift : 0);
      let ao = clamp(1 - Math.abs(tone) * 0.9 + direct(o.seed ^ 0x6d2b, x * 13 + p.row, y) * 0.025, 0, 1);
      let rough = clamp(o.roughness + tone * 1.4 + direct(o.seed ^ 0x6d2b, x * 17 + p.row, y + p.brickId) * 0.02, 0, 1);
      if (wx) { ao = clamp(ao + wx.aoShift, 0, 1); rough = clamp(rough + wx.roughShift, 0, 1); }
      pbr[at] = Math.round(ao * 255);
      pbr[at + 1] = Math.round(rough * 255);
      pbr[at + 2] = metallicByte;
      pbr[at + 3] = emissiveByte;
    }
  }

  const normal = Buffer.alloc(pixels * 4);
  if (o.relief === 0) {
    for (let i = 0; i < pixels; i++) {
      normal[i * 4] = 128;
      normal[i * 4 + 1] = 128;
      normal[i * 4 + 2] = 255;
      normal[i * 4 + 3] = 255;
    }
  } else {
    for (let y = 0; y < size; y++) {
      const yu = y === 0 ? size - 1 : y - 1;
      const yd = y === size - 1 ? 0 : y + 1;
      for (let x = 0; x < size; x++) {
        const xl = x === 0 ? size - 1 : x - 1;
        const xr = x === size - 1 ? 0 : x + 1;
        const dx = height[y * size + xr] - height[y * size + xl];
        const dy = height[yd * size + x] - height[yu * size + x];
        const nx = -dx * o.relief * 1.4;
        const ny = dy * o.relief * 1.4;
        const inv = 1 / Math.sqrt(nx * nx + ny * ny + 1);
        const at = (y * size + x) * 4;
        normal[at] = clamp(Math.round((nx * inv * 0.5 + 0.5) * 255), 0, 255);
        normal[at + 1] = clamp(Math.round((ny * inv * 0.5 + 0.5) * 255), 0, 255);
        normal[at + 2] = clamp(Math.round((inv * 0.5 + 0.5) * 255), 0, 255);
        normal[at + 3] = 255;
      }
    }
  }
  return { size, albedo, normal, pbr, options: o };
}

export function encodeHdPng(rgba, size, level = 6) {
  validateHdSize(size, 'size');
  if (!(rgba instanceof Uint8Array) || rgba.length !== size * size * 4) throw new RangeError(`RGBA 长度应为 ${size * size * 4}`);
  const png = encodePng(rgba, size, size, level);
  if (png.length > HD_MAX_PNG_BYTES) throw new RangeError(`HD PNG ${png.length} 字节超过 ${HD_MAX_PNG_BYTES} 字节上限`);
  return png;
}

export function hdFileName(name, preset, map, size) {
  const file = `${name}_${preset}_${map}_${size}.png`;
  if (!/^[A-Za-z0-9_.-]{1,64}$/.test(file) || !file.endsWith('.png') || file.includes('..')) {
    throw new RangeError(`HD 文件名不合法（需 ≤64 的字母数字 _-. 且以 .png 结尾）：${file}`);
  }
  return file;
}

function channelEntry(file, png, size) {
  return {
    file,
    width: size,
    height: size,
    bytes: png.length,
    sha256: crypto.createHash('sha256').update(png).digest('hex'),
  };
}

const LEGACY_MIXED = Object.freeze([
  ['a1024_n512_p256', Object.freeze({ albedo: 1024, normal: 512, pbr: 256 })],
  ['a512_n256_p64', Object.freeze({ albedo: 512, normal: 256, pbr: 64 })],
]);

/**
 * 生成若干预设的 PNG 源与 manifest.json。
 * - sizes：每个 N 生成 albedo/normal/pbr 同尺寸一组（任意整数 17..1024）；默认仅保留旧 powers 样例 64/256/512/1024。
 * - variants：可选 [{label, albedo, normal, pbr}]，各通道可独立选 17..1024，生成混合变体。
 *   旧 powers 四尺寸齐全时仍自动附带 a1024_n512_p256、a512_n256_p64 两个兼容样例。
 */
export function generateHdSet({ outDir, presets = ['smoked-clay'], sizes = HD_LEGACY_SIZES, variants = [], name = 'hd', seed, weathering } = {}) {
  if (!outDir) throw new Error('generateHdSet 需要 outDir');
  if (!Array.isArray(presets) || presets.length === 0) throw new RangeError('presets 不能为空');
  if (new Set(presets).size !== presets.length) throw new RangeError('presets 不能重复');
  for (const preset of presets) {
    if (typeof preset !== 'string' || !(preset in BRICK_PRESETS)) throw new RangeError(`未知预设 ${String(preset)}`);
  }
  if (!Array.isArray(sizes)) throw new RangeError('sizes 必须是数组');
  if (new Set(sizes).size !== sizes.length) throw new RangeError('sizes 不能重复');
  for (const size of sizes) validateHdSize(size, 'size');
  if (!Array.isArray(variants)) throw new RangeError('variants 必须是数组');
  const normalizedVariants = variants.map((variant, index) => {
    if (variant === null || typeof variant !== 'object' || Array.isArray(variant)) throw new RangeError(`variants[${index}] 必须是对象`);
    const channelSizes = {
      albedo: validateHdSize(variant.albedo, `variants[${index}].albedo`),
      normal: validateHdSize(variant.normal, `variants[${index}].normal`),
      pbr: validateHdSize(variant.pbr, `variants[${index}].pbr`),
    };
    const label = variant.label ?? `a${channelSizes.albedo}_n${channelSizes.normal}_p${channelSizes.pbr}`;
    if (typeof label !== 'string' || !/^[A-Za-z0-9_-]{1,48}$/.test(label)) throw new RangeError('variant label 须为 1–48 位字母数字下划线连字符');
    return { label, sizes: channelSizes };
  });
  if (sizes.length === 0 && normalizedVariants.length === 0) throw new RangeError('sizes 与 variants 不能同时为空（HD 为 opt-in，请显式选择尺寸）');
  if (new Set(normalizedVariants.map((v) => v.label)).size !== normalizedVariants.length) throw new RangeError('variants label 不能重复');
  if (typeof name !== 'string' || !/^[A-Za-z0-9_-]{1,24}$/.test(name)) throw new RangeError('name 须为 1–24 位字母数字下划线连字符');
  if (seed !== undefined && (!Number.isInteger(seed) || seed < 0 || seed > 0x7fffffff)) throw new RangeError('seed 须为 0–2147483647 的整数');
  const normalizedWeathering = resolveBrickOptions({ preset: presets[0], ...(seed === undefined ? {} : { seed }), ...(weathering === undefined ? {} : { weathering }) }).weathering;
  fs.mkdirSync(outDir, { recursive: true });
  const orderedSizes = [...sizes].sort((a, b) => a - b);
  const uniformSetSizes = new Set(orderedSizes);

  const needed = new Map();
  for (const preset of presets) {
    const perMap = new Map(HD_MAPS.map((map) => [map, new Set()]));
    for (const size of orderedSizes) for (const map of HD_MAPS) perMap.get(map).add(size);
    for (const variant of normalizedVariants) for (const map of HD_MAPS) perMap.get(map).add(variant.sizes[map]);
    needed.set(preset, perMap);
  }

  const generated = new Map();
  const writtenFiles = [];
  const keyOf = (preset, map, size) => `${preset}\u0000${map}\u0000${size}`;
  for (const preset of presets) {
    const allSizes = new Set();
    for (const size of orderedSizes) allSizes.add(size);
    for (const variant of normalizedVariants) for (const map of HD_MAPS) allSizes.add(variant.sizes[map]);
    for (const size of [...allSizes].sort((a, b) => a - b)) {
      const maps = generateHdMaps({ preset, size, ...(seed === undefined ? {} : { seed }), ...(weathering === undefined ? {} : { weathering }) });
      for (const map of HD_MAPS) {
        if (!needed.get(preset).get(map).has(size)) continue;
        const file = hdFileName(name, preset, map, size);
        const png = encodeHdPng(maps[map], size);
        fs.writeFileSync(path.join(outDir, file), png);
        const entry = channelEntry(file, png, size);
        generated.set(keyOf(preset, map, size), entry);
        writtenFiles.push({ file, preset, map, size, bytes: png.length, sha256: entry.sha256 });
      }
    }
  }

  const sets = [];
  for (const preset of presets) {
    for (const size of orderedSizes) {
      const channels = Object.fromEntries(HD_MAPS.map((map) => [map, generated.get(keyOf(preset, map, size))]));
      sets.push({
        preset,
        seed: resolveBrickOptions({ preset, ...(seed === undefined ? {} : { seed }) }).seed,
        weathering: normalizedWeathering,
        size,
        channels,
        estimatedVramBytes: size * size * 4 * 3,
        files: Object.fromEntries(HD_MAPS.map((map) => [map, channels[map].file])),
      });
    }
  }

  const mixedVariants = [];
  const mixedByName = new Map();
  const addMixed = (preset, label, sizesByChannel) => {
    const variantName = `${preset}_${label}`;
    if (mixedByName.has(variantName)) {
      const previous = mixedByName.get(variantName);
      if (HD_MAPS.every((map) => previous.sizes[map] === sizesByChannel[map])) return;
      throw new RangeError(`混合变体名称重复：${variantName}`);
    }
    const channels = {};
    for (const map of HD_MAPS) {
      const entry = generated.get(keyOf(preset, map, sizesByChannel[map]));
      if (!entry) return;
      channels[map] = entry;
    }
    mixedVariants.push({
      name: variantName,
      preset,
      files: Object.fromEntries(HD_MAPS.map((map) => [map, channels[map].file])),
      channels,
      estimatedVramBytes: HD_MAPS.reduce((sum, map) => sum + sizesByChannel[map] * sizesByChannel[map] * 4, 0),
    });
    mixedByName.set(variantName, { sizes: { ...sizesByChannel }, entry: mixedVariants[mixedVariants.length - 1] });
  };
  for (const preset of presets) {
    for (const [label, sizesByChannel] of LEGACY_MIXED) {
      if (HD_MAPS.every((map) => uniformSetSizes.has(sizesByChannel[map]))) addMixed(preset, label, sizesByChannel);
    }
  }
  for (const preset of presets) {
    for (const variant of normalizedVariants) addMixed(preset, variant.label, variant.sizes);
  }

  const manifest = {
    schema: HD_MANIFEST_SCHEMA,
    generator: 'tools/aidstudio-hd.mjs',
    encoding: 'PNG RGBA8; channels: textures=albedo, normals=tangent, pbrs=R:AO G:roughness B:metalness A:emissive',
    maxPngBytes: HD_MAX_PNG_BYTES,
    defaultMaterialSize: DEFAULT_MATERIAL_SIZE,
    allowedSizeMin: HD_MIN_SIZE,
    allowedSizeMax: HD_MAX_SIZE,
    squareOnly: true,
    weathering: normalizedWeathering,
    sizes: orderedSizes,
    presets,
    name,
    sets,
    mixedVariants,
    files: writtenFiles,
  };
  fs.writeFileSync(path.join(outDir, 'manifest.json'), `${JSON.stringify(manifest, null, 2)}\n`, 'utf8');
  return manifest;
}

export function verifyHdManifest(manifestPath, { decode = false } = {}) {
  const problems = [];
  let manifest;
  try {
    manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  } catch (error) {
    return { ok: false, checked: 0, problems: [`manifest 读取失败：${error.message}`] };
  }
  if (manifest.schema !== HD_MANIFEST_SCHEMA) problems.push(`schema 应为 ${HD_MANIFEST_SCHEMA}`);
  if (manifest.allowedSizeMin !== undefined && manifest.allowedSizeMin !== HD_MIN_SIZE) problems.push(`allowedSizeMin 应为 ${HD_MIN_SIZE}`);
  if (manifest.allowedSizeMax !== undefined && manifest.allowedSizeMax !== HD_MAX_SIZE) problems.push(`allowedSizeMax 应为 ${HD_MAX_SIZE}`);
  const dir = path.dirname(path.resolve(manifestPath));
  let checked = 0;
  if (!Array.isArray(manifest.sets)) problems.push('manifest.sets 必须是数组');
  if ((manifest.sets?.length ?? 0) === 0 && (manifest.mixedVariants?.length ?? 0) === 0) problems.push('manifest 既没有 sets 也没有 mixedVariants');

  const checkChannel = (entry, file, expectedSize, label) => {
    checked++;
    if (!file || path.resolve(dir, file) !== path.join(dir, file) || file.includes('/') || file.includes('\\') || file.includes('..')) {
      problems.push(`${label} 文件名不合法：${String(file)}`);
      return;
    }
    const absolute = path.join(dir, file);
    if (!fs.existsSync(absolute)) {
      problems.push(`缺少文件 ${file}`);
      return;
    }
    const bytes = fs.readFileSync(absolute);
    if (bytes.length !== entry.bytes) problems.push(`${file} 字节数 ${bytes.length} 与 manifest ${entry.bytes} 不符`);
    if (bytes.length > HD_MAX_PNG_BYTES) problems.push(`${file} 超过 8 MiB: ${bytes.length}`);
    const digest = crypto.createHash('sha256').update(bytes).digest('hex');
    if (digest !== entry.sha256) problems.push(`${file} sha256 不符`);
    if (!isAllowedHdSize(expectedSize)) problems.push(`${label} 尺寸 ${String(expectedSize)} 不在 ${HD_MIN_SIZE}–${HD_MAX_SIZE} 整数范围`);
    if (entry.width !== expectedSize || entry.height !== expectedSize) problems.push(`${file} manifest 尺寸不符（应为 ${expectedSize}×${expectedSize}）`);
    if (decode) {
      try {
        const decoded = decodePngRgba(bytes);
        if (decoded.width !== expectedSize || decoded.height !== expectedSize) problems.push(`${file} 解码尺寸 ${decoded.width}×${decoded.height} 应为 ${expectedSize}×${expectedSize}`);
      } catch (error) {
        problems.push(`${file} 解码失败：${error.message}`);
      }
    }
  };

  for (const set of manifest.sets ?? []) {
    if (!isAllowedHdSize(set.size)) problems.push(`sets 尺寸 ${String(set.size)} 不在 ${HD_MIN_SIZE}–${HD_MAX_SIZE} 整数范围`);
    for (const map of HD_MAPS) {
      const entry = set.channels?.[map];
      if (!entry) {
        problems.push(`${set.preset}@${set.size} 缺少 ${map}`);
        continue;
      }
      checkChannel(entry, entry.file, set.size, `${set.preset}@${set.size}/${map}`);
    }
  }
  for (const mixed of manifest.mixedVariants ?? []) {
    for (const map of HD_MAPS) {
      const file = mixed.files?.[map];
      const entry = mixed.channels?.[map];
      if (!file || !entry) {
        problems.push(`混合变体 ${mixed.name} 缺少 ${map}`);
        continue;
      }
      if (entry.file !== file) problems.push(`混合变体 ${mixed.name} ${map} 文件名不一致`);
      const expectedSize = entry.width;
      if (entry.height !== entry.width) problems.push(`混合变体 ${mixed.name} ${map} 非正方形 ${entry.width}×${entry.height}（方形暂限）`);
      checkChannel(entry, file, expectedSize, `混合变体 ${mixed.name}/${map}`);
    }
  }
  return {
    ok: problems.length === 0, checked,
    sets: manifest.sets?.length ?? 0, mixedVariants: manifest.mixedVariants?.length ?? 0,
    allowedSizeRange: [HD_MIN_SIZE, HD_MAX_SIZE], problems,
  };
}
