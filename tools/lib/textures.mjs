const MAX_SATURATION = 0.30;

export const BRICK_PRESETS = Object.freeze({
  'smoked-clay': Object.freeze({
    hue: 22, saturation: 0.20, lightness: 0.46,
    mortarSaturation: 0.09, mortarLightness: 0.31, seed: 11,
    roughness: 0.84, metallic: 0.0, emissive: 0, relief: 1.6, aoDepth: 0.35,
  }),
  'lake-slate': Object.freeze({
    hue: 204, saturation: 0.15, lightness: 0.43,
    mortarSaturation: 0.08, mortarLightness: 0.28, seed: 23,
    roughness: 0.66, metallic: 0.0, emissive: 0, relief: 1.6, aoDepth: 0.40,
  }),
  'sand-lime': Object.freeze({
    hue: 42, saturation: 0.19, lightness: 0.58,
    mortarSaturation: 0.10, mortarLightness: 0.43, seed: 5,
    roughness: 0.88, metallic: 0.0, emissive: 0, relief: 1.4, aoDepth: 0.30,
  }),
  'ash-moss': Object.freeze({
    hue: 88, saturation: 0.14, lightness: 0.44,
    mortarSaturation: 0.07, mortarLightness: 0.30, seed: 31,
    roughness: 0.92, metallic: 0.0, emissive: 0, relief: 1.6, aoDepth: 0.38,
  }),
});

const OPTION_KEYS = [
  'hue', 'saturation', 'lightness', 'mortarSaturation', 'mortarLightness', 'seed',
  'roughness', 'metallic', 'emissive', 'relief', 'aoDepth', 'weathering',
];

function overflow(value, message) {
  throw new RangeError(message);
}

function numberIn(value, name, min, max) {
  if (typeof value !== 'number' || !Number.isFinite(value) || value < min || value > max) {
    overflow(value, `${name} 须在 ${min}–${max} 之间，实际为 ${String(value)}`);
  }
  return value;
}

export function resolveBrickOptions(options = {}) {
  if (options === null || typeof options !== 'object' || Array.isArray(options)) throw new TypeError('砖纹参数必须是对象');
  let base = {};
  if (options.preset !== undefined) {
    if (typeof options.preset !== 'string' || !(options.preset in BRICK_PRESETS)) {
      overflow(options.preset, `未知砖纹预设 ${String(options.preset)}；可选：${Object.keys(BRICK_PRESETS).join('、')}`);
    }
    base = BRICK_PRESETS[options.preset];
  }
  const merged = {
    preset: options.preset ?? null, seed: 1,
    roughness: 0.8, metallic: 0, emissive: 0, relief: 1.6, aoDepth: 0.35,
    weathering: 0,
    ...base,
  };
  for (const key of OPTION_KEYS) {
    if (options[key] !== undefined) merged[key] = options[key];
  }
  if (options.weathering === true) merged.weathering = 0.6;
  else if (options.weathering === false) merged.weathering = 0;
  for (const key of OPTION_KEYS) {
    if (typeof merged[key] !== 'number' || !Number.isFinite(merged[key])) throw new TypeError(`${key} 必须是有限数字`);
  }
  numberIn(merged.hue, 'hue', 0, 359.999999);
  numberIn(merged.saturation, 'saturation', 0.04, MAX_SATURATION);
  numberIn(merged.lightness, 'lightness', 0.28, 0.68);
  numberIn(merged.mortarSaturation, 'mortarSaturation', 0.02, MAX_SATURATION);
  numberIn(merged.mortarLightness, 'mortarLightness', 0.18, 0.65);
  if (!Number.isInteger(merged.seed) || merged.seed < 0 || merged.seed > 0x7fffffff) {
    overflow(merged.seed, 'seed 须为 0–2147483647 的整数');
  }
  numberIn(merged.roughness, 'roughness', 0, 1);
  numberIn(merged.metallic, 'metallic', 0, 1);
  numberIn(merged.emissive, 'emissive', 0, 255);
  numberIn(merged.relief, 'relief', 0, 4);
  numberIn(merged.aoDepth, 'aoDepth', 0, 0.9);
  numberIn(merged.weathering, 'weathering', 0, 1);
  return Object.freeze(merged);
}

function hash(seed, a, b, c = 0) {
  let h = (seed ^ Math.imul(a + 1, 0x9e3779b1) ^ Math.imul(b + 1, 0x85ebca6b) ^ Math.imul(c + 1, 0xc2b2ae35)) >>> 0;
  h ^= h >>> 16;
  h = Math.imul(h, 0x7feb352d) >>> 0;
  h ^= h >>> 15;
  h = Math.imul(h, 0x846ca68b) >>> 0;
  return (h ^ (h >>> 16)) >>> 0;
}

function unit(seed, a, b, c = 0) {
  return hash(seed, a, b, c) / 4294967296;
}

function direct(seed, a, b, c = 0) {
  return unit(seed, a, b, c) * 2 - 1;
}

export function hslToRgb(h, s, l) {
  const c = (1 - Math.abs(2 * l - 1)) * s;
  const hp = (((h % 360) + 360) % 360) / 60;
  const x = c * (1 - Math.abs((hp % 2) - 1));
  let rgb;
  if (hp < 1) rgb = [c, x, 0];
  else if (hp < 2) rgb = [x, c, 0];
  else if (hp < 3) rgb = [0, c, x];
  else if (hp < 4) rgb = [0, x, c];
  else if (hp < 5) rgb = [x, 0, c];
  else rgb = [c, 0, x];
  const m = l - c / 2;
  return rgb.map((channel) => Math.round(Math.max(0, Math.min(1, channel + m)) * 255));
}

function clamp(value, min, max) {
  return Math.min(max, Math.max(min, value));
}

const COURSE_HEIGHT = 4;
const BRICK_WIDTH = 8;

function patternAt(x, y) {
  const course = Math.floor(y / COURSE_HEIGHT);
  const rowInCourse = y % COURSE_HEIGHT;
  const offset = (course % 2) * (BRICK_WIDTH / 2);
  const shifted = (x + offset) % BRICK_WIDTH;
  const mortar = rowInCourse === COURSE_HEIGHT - 1 || shifted === 0;
  const brickId = course * 2 + Math.floor((x + offset) / BRICK_WIDTH);
  return { course, rowInCourse, shifted, mortar, brickId };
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

/** 可选 seeded weathering：weathering=0 时完全不走这些分支，默认三图保持原样。 */
function makeWeatherContext(o) {
  if (!(o.weathering > 0)) return null;
  return {
    w: o.weathering,
    coarse: seededField(o.seed ^ 0x41c6, 8),
    fine: seededField(o.seed ^ 0x7b1d, 16),
  };
}

function weatherAt(o, wc, x, y, p) {
  const w = wc.w;
  const patch = 0.65 * sampleField(wc.coarse, 8, x, y, 16) + 0.35 * sampleField(wc.fine, 16, x, y, 16);
  if (p.mortar) {
    const limit = 0.18 * w;
    const rand = unit(o.seed ^ 0x2d9e, x * 13 + p.rowInCourse, y + p.course * 5);
    const wear = rand < limit ? w * (0.05 + 0.04 * w) * (1 - rand / limit) : 0;
    return {
      brick: false,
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
  const rand = unit(o.seed ^ 0x3e11, x * 17 + p.rowInCourse, y, p.brickId);
  const pit = rand < limit ? w * (0.05 + 0.06 * w) * (1 - rand / limit) : 0;
  return {
    brick: true,
    hueShift: w * (2.8 * brickHue + 1.8 * patch),
    satShift: w * (0.018 * brickSat + 0.012 * patch),
    lightShift: w * (0.035 * patch + 0.018 * brickLight) - pit,
    heightShift: 0.028 * w * patch - pit * 0.8,
    roughShift: w * (0.07 * Math.max(0, -patch) + 0.03 * Math.max(0, patch)) + pit * 0.9,
    aoShift: -0.05 * w * Math.abs(patch) - pit * 0.9,
  };
}

/**
 * 16×16 顺砌低饱和砖纹：每 4 像素一层，水平灰缝在每层最后一行，
 * 竖缝每层错开 4 像素。所有颜色都从限制在 S≤0.30 的 HSL 生成。
 */
export function brickTexture(options = {}) {
  const o = resolveBrickOptions(options);
  const wc = makeWeatherContext(o);
  const rgba = Buffer.alloc(16 * 16 * 4);
  for (let y = 0; y < 16; y++) {
    for (let x = 0; x < 16; x++) {
      const p = patternAt(x, y);
      let rgb;
      if (p.mortar) {
        const fine = direct(o.seed ^ 0x51a7, x * 9 + p.rowInCourse, y + p.course * 3) * 0.012;
        if (wc) {
          const wx = weatherAt(o, wc, x, y, p);
          rgb = hslToRgb(o.hue + wx.hueShift, clamp(o.mortarSaturation + wx.satShift, 0.02, MAX_SATURATION), clamp(o.mortarLightness + fine + wx.lightShift, 0.12, 0.82));
        } else {
          rgb = hslToRgb(o.hue, o.mortarSaturation, clamp(o.mortarLightness + fine, 0.12, 0.82));
        }
      } else {
        const tone = direct(o.seed ^ 0x2f17, p.brickId, 7 + p.course, 3) * 0.038;
        const relief = p.rowInCourse === 0 ? 0.026 : p.rowInCourse === 2 ? -0.012 : 0;
        const fine = direct(o.seed, x * 31 + p.rowInCourse, y, p.brickId) * 0.016;
        if (wc) {
          const wx = weatherAt(o, wc, x, y, p);
          rgb = hslToRgb(o.hue + wx.hueShift, clamp(o.saturation + wx.satShift, 0.04, MAX_SATURATION), clamp(o.lightness * (1 + tone) + relief + fine + wx.lightShift, 0.15, 0.86));
        } else {
          rgb = hslToRgb(o.hue, o.saturation, clamp(o.lightness * (1 + tone) + relief + fine, 0.15, 0.86));
        }
      }
      const at = (y * 16 + x) * 4;
      rgba[at] = rgb[0];
      rgba[at + 1] = rgb[1];
      rgba[at + 2] = rgb[2];
      rgba[at + 3] = 255;
    }
  }
  return rgba;
}

export const brickAlbedo = brickTexture;

/** 默认法线：切线空间 +Z 朝外，对应 (128,128,255,255)。 */
export function flatNormalTexture() {
  const rgba = Buffer.alloc(16 * 16 * 4);
  for (let i = 0; i < 256; i++) {
    rgba[i * 4] = 128;
    rgba[i * 4 + 1] = 128;
    rgba[i * 4 + 2] = 255;
    rgba[i * 4 + 3] = 255;
  }
  return rgba;
}

function brickHeightField(o) {
  const wc = makeWeatherContext(o);
  const height = new Float32Array(16 * 16);
  for (let y = 0; y < 16; y++) {
    for (let x = 0; x < 16; x++) {
      const p = patternAt(x, y);
      if (p.mortar) {
        height[y * 16 + x] = 0.08 + (wc ? weatherAt(o, wc, x, y, p).heightShift : 0);
        continue;
      }
      let touchesJoint = false;
      for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) {
        if (patternAt((x + dx + 16) % 16, (y + dy + 16) % 16).mortar) touchesJoint = true;
      }
      const tone = direct(o.seed ^ 0x2f17, p.brickId, 7 + p.course, 3) * 0.04;
      height[y * 16 + x] = (touchesJoint ? 0.46 : 0.62) + tone + (wc ? weatherAt(o, wc, x, y, p).heightShift : 0);
    }
  }
  return height;
}

/** 从砖缝高度场求中心差分，编码为 16×16 切线空间法线图；relief=0 时为平坦法线。 */
export function brickNormal(options = {}) {
  const o = resolveBrickOptions(options);
  const rgba = Buffer.alloc(16 * 16 * 4);
  if (o.relief === 0) return flatNormalTexture();
  const height = brickHeightField(o);
  for (let y = 0; y < 16; y++) {
    for (let x = 0; x < 16; x++) {
      const xl = (x + 15) % 16;
      const xr = (x + 1) % 16;
      const yu = (y + 15) % 16;
      const yd = (y + 1) % 16;
      const dx = height[y * 16 + xr] - height[y * 16 + xl];
      const dy = height[yd * 16 + x] - height[yu * 16 + x];
      // 图像 y 向下；切线空间 G 向上，因此图像纵向坡度取正号。
      const nx = -dx * o.relief;
      const ny = dy * o.relief;
      const nz = 1;
      const inv = 1 / Math.sqrt(nx * nx + ny * ny + nz * nz);
      const at = (y * 16 + x) * 4;
      rgba[at] = clamp(Math.round((nx * inv * 0.5 + 0.5) * 255), 0, 255);
      rgba[at + 1] = clamp(Math.round((ny * inv * 0.5 + 0.5) * 255), 0, 255);
      rgba[at + 2] = clamp(Math.round((nz * inv * 0.5 + 0.5) * 255), 0, 255);
      rgba[at + 3] = 255;
    }
  }
  return rgba;
}

/**
 * PBR 贴图按通道打包数据，不是可直接观感的颜色图：
 * R=AO，G=粗糙度，B=金属度，A=自发光（0–255）。砖面与灰缝的值由砖纹预设/覆写参数决定。
 */
export function brickPbr(options = {}) {
  const o = resolveBrickOptions(options);
  const wc = makeWeatherContext(o);
  const rgba = Buffer.alloc(16 * 16 * 4);
  const metallicByte = clamp(Math.round(o.metallic * 255), 0, 255);
  const emissiveByte = clamp(Math.round(o.emissive), 0, 255);
  for (let y = 0; y < 16; y++) {
    for (let x = 0; x < 16; x++) {
      const p = patternAt(x, y);
      let ao;
      let roughness;
      if (p.mortar) {
        const fine = direct(o.seed ^ 0x3c91, x * 7 + p.rowInCourse, y) * 0.06;
        ao = clamp(1 - o.aoDepth + fine, 0, 1);
        roughness = clamp(o.roughness + 0.10 + fine * 0.18, 0, 1);
      } else {
        const tone = direct(o.seed ^ 0x2f17, p.brickId, 7 + p.course, 3);
        const fine = direct(o.seed ^ 0x6d2b, x * 13 + p.rowInCourse, y, p.brickId) * 0.06;
        ao = clamp(1 - Math.abs(tone) * 0.035 + fine * 0.2, 0, 1);
        roughness = clamp(o.roughness + tone * 0.06 + fine * 0.35, 0, 1);
      }
      if (wc) {
        const wx = weatherAt(o, wc, x, y, p);
        ao = clamp(ao + wx.aoShift, 0, 1);
        roughness = clamp(roughness + wx.roughShift, 0, 1);
      }
      const at = (y * 16 + x) * 4;
      rgba[at] = clamp(Math.round(ao * 255), 0, 255);
      rgba[at + 1] = clamp(Math.round(roughness * 255), 0, 255);
      rgba[at + 2] = metallicByte;
      rgba[at + 3] = emissiveByte;
    }
  }
  return rgba;
}

/** 一次生成同一套参数下的 albedo / normal / pbr 三张 16×16 RGBA 贴图。 */
export function brickMaps(options = {}) {
  return {
    albedo: brickTexture(options),
    normal: brickNormal(options),
    pbr: brickPbr(options),
  };
}

export const LOW_SATURATION_CEILING = MAX_SATURATION;
