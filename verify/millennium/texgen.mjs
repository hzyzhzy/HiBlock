// 千禧年老旧居民小区验收（t23）用的程序化材质生成器：全部确定性、可平铺、纯 Node。
// 每个风格返回 { albedo, normal, pbr } 三张 RGBA 字节（n*n*4）。
// PBR 通道约定与模组一致：R=AO, G=roughness, B=metalness, A=emissive。

export function hash2(x, y, seed = 1) {
  let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263) + Math.imul(seed | 0, 2147483647)) >>> 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177) >>> 0;
  h = (h ^ (h >>> 16)) >>> 0;
  return h / 4294967296;
}

const clamp = (v, a, b) => (v < a ? a : v > b ? b : v);
const mix = (a, b, t) => a + (b - a) * t;
const smooth = (t) => t * t * (3 - 2 * t);

function hsl(hDeg, s, l) {
  const h = ((hDeg % 360) + 360) % 360 / 360;
  const q = l < 0.5 ? l * (1 + s) : l + s - l * s;
  const p = 2 * l - q;
  const f = (t) => {
    let u = t;
    if (u < 0) u += 1; if (u > 1) u -= 1;
    if (u < 1 / 6) return p + (q - p) * 6 * u;
    if (u < 1 / 2) return q;
    if (u < 2 / 3) return p + (q - p) * (2 / 3 - u) * 6;
    return p;
  };
  return [Math.round(f(h + 1 / 3) * 255), Math.round(f(h) * 255), Math.round(f(h - 1 / 3) * 255)];
}

// 可平铺的周期值噪声：格子数 cells 必须整除 size。
function tileNoise(x, y, size, cells, seed) {
  const sx = x / size * cells, sy = y / size * cells;
  const x0 = Math.floor(sx), y0 = Math.floor(sy);
  const fx = smooth(sx - x0), fy = smooth(sy - y0);
  const w = (a) => ((a % cells) + cells) % cells;
  const a = hash2(w(x0), w(y0), seed), b = hash2(w(x0 + 1), w(y0), seed);
  const c = hash2(w(x0), w(y0 + 1), seed), d = hash2(w(x0 + 1), w(y0 + 1), seed);
  return mix(mix(a, b, fx), mix(c, d, fx), fy);
}

function divisorsFor(size, target) {
  for (let d = target; d >= 1; d--) if (size % d === 0) return d;
  return 1;
}

/**
 * 通用材质骨架：fn(x,y,n) 返回 { r,g,b, h, rough, ao, metal?, emissive? }。
 * normalStrength 以“每像素高度差”为量纲。
 */
export function bake(size, fn, normalStrength = 2.2) {
  const n = size;
  const pixels = n * n;
  const albedo = Buffer.alloc(pixels * 4);
  const pbr = Buffer.alloc(pixels * 4);
  const height = new Float32Array(pixels);
  for (let y = 0; y < n; y++) {
    for (let x = 0; x < n; x++) {
      const p = fn(x, y, n);
      const i = y * n + x, at = i * 4;
      albedo[at] = clamp(Math.round(p.r), 0, 255);
      albedo[at + 1] = clamp(Math.round(p.g), 0, 255);
      albedo[at + 2] = clamp(Math.round(p.b), 0, 255);
      albedo[at + 3] = p.a === undefined ? 255 : clamp(Math.round(p.a), 0, 255);
      height[i] = p.h === undefined ? 0.5 : p.h;
      pbr[at] = clamp(Math.round((p.ao === undefined ? 1 : p.ao) * 255), 0, 255);
      pbr[at + 1] = clamp(Math.round((p.rough === undefined ? 0.85 : p.rough) * 255), 0, 255);
      pbr[at + 2] = clamp(Math.round((p.metal === undefined ? 0 : p.metal) * 255), 0, 255);
      pbr[at + 3] = clamp(Math.round((p.emissive === undefined ? 0 : p.emissive) * 255), 0, 255);
    }
  }
  const normal = Buffer.alloc(pixels * 4);
  for (let y = 0; y < n; y++) {
    for (let x = 0; x < n; x++) {
      const xm = (x - 1 + n) % n, xp = (x + 1) % n, ym = (y - 1 + n) % n, yp = (y + 1) % n;
      const dx = (height[y * n + xp] - height[y * n + xm]) * 0.5 * normalStrength;
      const dy = (height[yp * n + x] - height[ym * n + x]) * 0.5 * normalStrength;
      let nx = -dx, ny = dy, nz = 1;
      const len = Math.hypot(nx, ny, nz);
      nx /= len; ny /= len; nz /= len;
      const at = (y * n + x) * 4;
      normal[at] = clamp(Math.round((nx * 0.5 + 0.5) * 255), 0, 255);
      normal[at + 1] = clamp(Math.round((ny * 0.5 + 0.5) * 255), 0, 255);
      normal[at + 2] = clamp(Math.round((nz * 0.5 + 0.5) * 255), 0, 255);
      normal[at + 3] = 255;
    }
  }
  return { albedo, normal, pbr };
}

/** 砌墙砖：褪色红砖（世纪红砖）。courses 取能整除 size 的课程数。 */
export function brickMaps(size, opt = {}) {
  const courses = opt.courses ?? divisorsFor(size, Math.round(size / 12) || 1) ?? 1;
  const courseH = Math.max(2, Math.floor(size / courses));
  const rows = Math.floor(size / courseH);
  const brickW = courseH * 2;
  const perRow = Math.max(1, Math.floor(size / brickW));
  const wActual = Math.floor(size / perRow);
  const hActual = Math.floor(size / rows);
  const mortar = Math.max(1, Math.round(Math.min(hActual, wActual) / 7));
  const seed = opt.seed ?? 11;
  const hue = opt.hue ?? 9, sat = opt.sat ?? 0.36, light = opt.light ?? 0.42;
  const mortarHue = opt.mortarHue ?? 30, mortarSat = opt.mortarSat ?? 0.05, mortarLight = opt.mortarLight ?? 0.60;
  return bake(size, (x, y) => {
    const row = Math.floor(y / hActual) % rows;
    const ly = y % hActual;
    const off = (row % 2) ? Math.floor(wActual / 2) : 0;
    const xs = (x + off) % size;
    const bx = Math.floor(xs / wActual) % perRow;
    const lx = xs % wActual;
    const isMortar = ly >= hActual - mortar || lx >= wActual - mortar;
    const grain = hash2(x, y, seed) - 0.5;
    if (isMortar) {
      const c = hsl(mortarHue, mortarSat, mortarLight + grain * 0.05);
      return { r: c[0], g: c[1], b: c[2], h: 0.18 + grain * 0.03, rough: 0.94, ao: 0.78 };
    }
    const per = hash2(bx, row, seed * 31 + 7) - 0.5;
    const stain = tileNoise(x, y, size, rows, seed + 3);
    const worn = tileNoise(x, y, size, rows * 2, seed + 5);
    const edge = Math.min(lx, wActual - mortar - lx, ly, hActual - mortar - ly);
    const bevel = edge < Math.max(1, mortar) ? 0.45 : 1;
    const h = 0.62 + per * 0.07 + grain * 0.04 + (worn - 0.5) * 0.08;
    const l = clamp(light + per * 0.085 + grain * 0.05 + (stain - 0.5) * 0.09, 0.18, 0.72);
    const s = clamp(sat + per * 0.05 + (worn - 0.5) * 0.05, 0.12, 0.55);
    const c = hsl(hue + per * 8 + (stain - 0.5) * 4, s, l);
    return { r: c[0] * bevel, g: c[1] * bevel, b: c[2] * bevel, h: h * (edge < 1 ? 0.8 : 1), rough: 0.78 + grain * 0.08 + (worn - 0.5) * 0.08, ao: 0.96 };
  }, opt.normalStrength ?? 2.6);
}

/** 小白瓷砖（旧白瓷小方砖）：微黄白釉面 + 灰缝。 */
export function tileMaps(size, opt = {}) {
  const grid = opt.grid ?? divisorsFor(size, size >= 96 ? 8 : 4);
  const tile = Math.max(2, Math.floor(size / grid));
  const grout = Math.max(1, Math.round(tile / 10));
  const seed = opt.seed ?? 23;
  const hue = opt.hue ?? 45, sat = opt.sat ?? 0.06, light = opt.light ?? 0.86;
  return bake(size, (x, y) => {
    const tx = Math.floor(x / tile) % grid, ty = Math.floor(y / tile) % grid;
    const lx = x % tile, ly = y % tile;
    const grain = hash2(x, y, seed) - 0.5;
    const joint = lx >= tile - grout || ly >= tile - grout;
    if (joint) {
      const c = hsl(30, 0.04, 0.58 + grain * 0.05);
      return { r: c[0], g: c[1], b: c[2], h: 0.2, rough: 0.92, ao: 0.8 };
    }
    const per = hash2(tx, ty, seed + 3) - 0.5;
    const smudge = tileNoise(x, y, size, Math.max(2, grid / 2), seed + 9);
    const stain = smudge - 0.5;
    const c = hsl(hue + per * 4, clamp(sat + (smudge - 0.5) * 0.08, 0.02, 0.3), clamp(light + per * 0.05 + grain * 0.025 - Math.max(0, stain) * 0.12, 0.6, 0.95));
    const edge = Math.min(lx, tile - grout - lx, ly, tile - grout - ly);
    const bevel = edge < Math.max(1, grout) ? 0.92 : 1;
    return { r: c[0] * bevel, g: c[1] * bevel, b: c[2] * bevel, h: 0.78 + per * 0.04 + grain * 0.015, rough: 0.34 + grain * 0.08 + per * 0.06, ao: 0.97 };
  }, opt.normalStrength ?? 1.8);
}

/** 水刷石：浅灰水泥底 + 露出的深浅石子斑点。 */
export function washedStoneMaps(size, opt = {}) {
  const seed = opt.seed ?? 41;
  const light = opt.light ?? 0.63, hue = opt.hue ?? 35, sat = opt.sat ?? 0.05;
  return bake(size, (x, y) => {
    const cells = opt.cells ?? Math.max(8, Math.round(size / 2));
    const speck = hash2(x, y, seed);
    const speck2 = hash2(x + 7, y + 3, seed + 5);
    const cloud = tileNoise(x, y, size, Math.min(size, 12), seed + 2);
    const grain = hash2(x, y, seed + 9) - 0.5;
    let l = light + (cloud - 0.5) * 0.07 + grain * 0.035;
    let s = sat, h = 0.55 + grain * 0.05;
    let rough = 0.93, ao = 0.98;
    let hh = hue;
    if (speck > 0.86) { l += 0.14; s = 0.02; h = 0.74; rough = 0.82; }        // 石英白石
    else if (speck < 0.10) { l -= 0.17; s = 0.04; h = 0.42; rough = 0.8; }       // 深色石子
    else if (speck2 > 0.955) { h = 32; s = 0.22; l -= 0.06; rough = 0.86; }     // 少量赭黄石
    const c = hsl(hh, s, clamp(l, 0.2, 0.9));
    return { r: c[0], g: c[1], b: c[2], h, rough, ao };
  }, opt.normalStrength ?? 2.0);
}

/** 外墙涂料/抹灰：米黄褪色 + 水渍 + 细裂；温柔做旧不脏乱。 */
export function paintMaps(size, opt = {}) {
  const seed = opt.seed ?? 57;
  const hue = opt.hue ?? 42, sat = opt.sat ?? 0.20, light = opt.light ?? 0.74;
  const streakScale = Math.max(2, Math.floor(size / 6));
  return bake(size, (x, y) => {
    const seed2 = opt.seed2 ?? 77;
    const big = tileNoise(x, y, size, Math.min(size, 6), seed);
    const med = tileNoise(x, y, size, Math.min(size, 14), seed + 3);
    const grain = hash2(x, y, seed + 5) - 0.5;
    // 竖向雨渍：只在少数列出现，周期可平铺
    const colStreak = tileNoise(x, 0, size, streakScale, seed + 11);
    const streak = colStreak > 0.72 ? (colStreak - 0.72) * 1.4 * (0.5 + 0.5 * tileNoise(x, y, size, 8, seed + 13)) : 0;
    const crack = Math.abs(tileNoise(x + y * 3, y - x, size, 10, seed + 17) - 0.5) < 0.012 && med > 0.45 ? 1 : 0;
    const l = clamp(light + (big - 0.5) * 0.085 + (med - 0.5) * 0.05 + grain * 0.03 - streak * 0.10 - crack * 0.16, 0.35, 0.93);
    const c = hsl(hue + (med - 0.5) * 5, clamp(sat + (big - 0.5) * 0.06, 0.05, 0.4), l);
    const h = 0.5 + (med - 0.5) * 0.08 + grain * 0.03 - crack * 0.22 - streak * 0.03;
    return { r: c[0], g: c[1], b: c[2], h, rough: 0.9 + grain * 0.05, ao: 1 - streak * 0.05 };
  }, opt.normalStrength ?? 1.6);
}

/** 补丁抹灰：比主体略深一档的修补灰泥，镘刀纹。 */
export function patchPlasterMaps(size, opt = {}) {
  const seed = opt.seed ?? 71;
  const light = opt.light ?? 0.62, hue = opt.hue ?? 38, sat = opt.sat ?? 0.07;
  return bake(size, (x, y) => {
    const med = tileNoise(x, y, size, Math.min(size, 10), seed);
    const fine = hash2(x, y, seed + 3) - 0.5;
    const trowel = Math.sin((x + y * 0.6) / size * Math.PI * 2 * Math.max(2, Math.round(size / 6))) * 0.02;
    const l = clamp(light + (med - 0.5) * 0.12 + fine * 0.04 + trowel, 0.3, 0.85);
    const c = hsl(hue, sat, l);
    return { r: c[0], g: c[1], b: c[2], h: 0.45 + (med - 0.5) * 0.1 + trowel, rough: 0.92, ao: 1 };
  }, opt.normalStrength ?? 1.5);
}

/** 小区主路：水泥地砖（大块方砖，略带污渍与缝）。grid 4 或 2。 */
export function concretePavingMaps(size, opt = {}) {
  const seed = opt.seed ?? 91;
  const grid = opt.grid ?? divisorsFor(size, 4);
  const tile = Math.max(3, Math.floor(size / grid));
  const joint = Math.max(1, Math.round(tile / 22));
  const light = opt.light ?? 0.58, hue = opt.hue ?? 30, sat = opt.sat ?? 0.035;
  return bake(size, (x, y) => {
    const tx = Math.floor(x / tile) % grid, ty = Math.floor(y / tile) % grid;
    const lx = x % tile, ly = y % tile;
    const grain = hash2(x, y, seed) - 0.5;
    const isJoint = lx >= tile - joint || ly >= tile - joint;
    if (isJoint) {
      const c = hsl(30, 0.03, 0.4 + grain * 0.04);
      return { r: c[0], g: c[1], b: c[2], h: 0.2, rough: 0.96, ao: 0.78 };
    }
    const per = hash2(tx, ty, seed + 7) - 0.5;
    const stain = tileNoise(x, y, size, Math.min(size, 6), seed + 13);
    const speck = hash2(x * 3, y * 5, seed + 19) > 0.97 ? 0.08 : 0;
    let l = light + per * 0.06 + grain * 0.07 - Math.max(0, stain - 0.5) * 0.14 + speck;
    if (grain > 0.42) l += 0.05;
    const c = hsl(hue + per * 4, sat + (stain - 0.5) * 0.03, clamp(l, 0.22, 0.82));
    const edge = Math.min(lx, tile - joint - lx, ly, tile - joint - ly);
    const bevel = edge < 1 ? 0.88 : 1;
    return { r: c[0] * bevel, g: c[1] * bevel, b: c[2] * bevel, h: 0.62 + per * 0.05 + (stain - 0.5) * 0.08 + grain * 0.02, rough: 0.9 + grain * 0.06, ao: 0.97 };
  }, opt.normalStrength ?? 1.7);
}

/** 小区人行道：旧红灰小方砖（交错铺）。 */
export function sidewalkMaps(size, opt = {}) {
  return brickMaps(size, {
    seed: opt.seed ?? 105, courses: opt.courses ?? divisorsFor(size, Math.round(size / 6) || 1),
    hue: opt.hue ?? 12, sat: opt.sat ?? 0.20, light: opt.light ?? 0.50,
    mortarHue: 30, mortarSat: 0.03, mortarLight: 0.52, normalStrength: 1.8, ...opt,
  });
}

/** 墨绿旧漆铁艺（单元门/车棚柱/信报箱）：轻微掉漆与划痕，保持克制。 */
export function greenMetalMaps(size, opt = {}) {
  const seed = opt.seed ?? 131;
  const hue = opt.hue ?? 152, sat = opt.sat ?? 0.34, light = opt.light ?? 0.25;
  return bake(size, (x, y) => {
    const med = tileNoise(x, y, size, Math.min(size, 8), seed);
    const grain = hash2(x, y, seed + 3) - 0.5;
    const chip = hash2(Math.floor(x / 3), Math.floor(y / 3), seed + 7) > 0.965 ? 1 : 0;
    const scratch = Math.abs(((y + x * 0.15) % Math.max(4, Math.round(size / 4))) - 1) < 0.7 && tileNoise(x, y, size, 4, seed + 11) > 0.82 ? 1 : 0;
    const l = clamp(light + (med - 0.5) * 0.07 + grain * 0.03 + chip * 0.16 + scratch * 0.10, 0.1, 0.6);
    const s = chip ? 0.28 : sat;
    const hh = chip ? 28 : hue;
    const c = hsl(hh, s, l);
    return { r: c[0], g: c[1], b: c[2], h: 0.5 + grain * 0.015 - chip * 0.02, rough: chip ? 0.78 : 0.5 + grain * 0.06, metal: 0, ao: 1 };
  }, opt.normalStrength ?? 1.2);
}

/** 沥青屋面/路面：深灰颗粒 + 细骨料亮点 + 补丁。 */
export function asphaltMaps(size, opt = {}) {
  const seed = opt.seed ?? 151;
  const light = opt.light ?? 0.235;
  return bake(size, (x, y) => {
    const big = tileNoise(x, y, size, Math.min(size, 5), seed);
    const med = tileNoise(x, y, size, Math.min(size, 16), seed + 2);
    const grain = hash2(x, y, seed + 5) - 0.5;
    const agg = hash2(x * 2 + 1, y * 3 + 1, seed + 9) > 0.955 ? 0.10 : 0;
    const l = clamp(light + (big - 0.5) * 0.06 + grain * 0.05 + agg, 0.08, 0.55);
    const c = hsl(220, 0.03, l);
    return { r: c[0], g: c[1], b: c[2], h: 0.45 + (med - 0.5) * 0.1 + grain * 0.04, rough: 0.93 + grain * 0.04, ao: 1 };
  }, opt.normalStrength ?? 1.6);
}

/** 陶土屋面瓦（老式红陶波形瓦）：竖肋 + 横向搭接。 */
export function roofTileMaps(size, opt = {}) {
  const seed = opt.seed ?? 173;
  const ribs = opt.ribs ?? divisorsFor(size, Math.round(size / 8) || 1);
  const ribW = Math.max(2, Math.floor(size / ribs));
  const rows = Math.max(2, Math.floor(size / ribW));
  const rowH = Math.max(2, Math.floor(size / rows));
  const hue = opt.hue ?? 15, sat = opt.sat ?? 0.42, light = opt.light ?? 0.42;
  return bake(size, (x, y) => {
    const rx = x % ribW, ry = y % rowH;
    const rib = Math.floor(x / ribW) % ribs, row = Math.floor(y / rowH) % rows;
    const phase = rx / ribW;
    const curve = Math.sin(Math.PI * phase); // 0..1..0 波形
    const per = hash2(rib, row, seed) - 0.5;
    const grain = hash2(x, y, seed + 5) - 0.5;
    const dirDrip = tileNoise(x, y, size, 6, seed + 9);
    const seam = ry < 1 ? 1 : 0;
    let l = clamp(light + (curve - 0.55) * 0.14 + per * 0.08 + grain * 0.05 - seam * 0.12 - Math.max(0, dirDrip - 0.6) * 0.15, 0.15, 0.72);
    const c = hsl(hue + per * 6 + (dirDrip - 0.5) * 4, clamp(sat + per * 0.06, 0.2, 0.55), l);
    return { r: c[0], g: c[1], b: c[2], h: 0.3 + curve * 0.55 + per * 0.04 - seam * 0.18, rough: 0.82 + grain * 0.08, ao: 0.82 + curve * 0.16 };
  }, opt.normalStrength ?? 3.0);
}

/** 磨白水磨石：浅米白底 + 多色石子屑（旧楼梯踏步/桌面/路缘）。 */
export function terrazzoMaps(size, opt = {}) {
  const seed = opt.seed ?? 197;
  const light = opt.light ?? 0.80;
  return bake(size, (x, y) => {
    const grain = hash2(x, y, seed) - 0.5;
    const big = tileNoise(x, y, size, Math.min(size, 6), seed + 3);
    const cx = Math.floor(x / 2), cy = Math.floor(y / 2);
    const chip1 = hash2(cx, cy, seed + 9), chip2 = hash2(cx + 1, cy + 5, seed + 13);
    let l = light + grain * 0.02 + (big - 0.5) * 0.04, s = 0.03, hh = 45, rough = 0.42 + grain * 0.05;
    if (chip1 > 0.9) { l = 0.32 + grain * 0.03; hh = 210; s = 0.03; rough = 0.36; }
    else if (chip1 < 0.09) { l = 0.90 + grain * 0.02; s = 0.02; }       // 白石粒
    else if (chip2 > 0.94) { l = 0.52 + grain * 0.03; hh = 25; s = 0.15; rough = 0.4; } // 灰褐石粒
    else if (chip2 < 0.035) { l = 0.66; hh = 5; s = 0.22; rough = 0.4; } // 少量砖红石粒
    const c = hsl(hh, s, clamp(l, 0.15, 0.95));
    return { r: c[0], g: c[1], b: c[2], h: 0.5 + (chip1 > 0.9 ? 0.02 : 0) + grain * 0.02, rough, ao: 1 };
  }, opt.normalStrength ?? 1.0);
}

/** 门禁面板用：深色塑料外壳（小尺寸细节）。 */
export function darkPanelMaps(size, opt = {}) {
  const seed = opt.seed ?? 41;
  return bake(size, (x, y) => {
    const g = hash2(x, y, seed) - 0.5;
    const l = clamp(0.13 + g * 0.03, 0.05, 0.3);
    const c = hsl(220, 0.08, l);
    return { r: c[0], g: c[1], b: c[2], h: 0.5 + g * 0.02, rough: 0.48 + g * 0.05, ao: 1 };
  }, 1.2);
}

/** 门禁面板用：绿色 LED / 液晶小屏发光材质（emissive 通道 = A）。 */
export function ledScreenMaps(size, opt = {}) {
  const seed = opt.seed ?? 67;
  return bake(size, (x, y) => {
    const line = (y % Math.max(2, Math.round(size / 4))) === 0 ? 1 : 0;
    const g = hash2(x, y, seed) - 0.5;
    const b = line ? 1 : 0.72 + g * 0.15;
    return { r: 60 * b, g: 205 * b, b: 150 * b, h: 0.5, rough: 0.3, emissive: 1, ao: 1 };
  }, 0.4);
}
