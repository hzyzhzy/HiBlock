import { encodePng, decodePngRgba } from './png.mjs';
import { validateDesign, decodeRuns } from './design.mjs';

function checkRgba(rgba) {
  if (!(rgba instanceof Uint8Array) || rgba.length !== 1024) throw new RangeError('预览贴图需为 16×16 RGBA（1024 字节）');
  return rgba;
}

export function textureRgba(base64OrRgba) {
  if (typeof base64OrRgba === 'string') {
    const decoded = decodePngRgba(Buffer.from(base64OrRgba, 'base64'));
    if (decoded.width !== 16 || decoded.height !== 16) throw new RangeError('预览贴图必须是 16×16');
    return decoded.rgba;
  }
  return checkRgba(base64OrRgba);
}

function blitScaled(target, targetWidth, targetHeight, rgba, x0, y0, scale) {
  for (let y = 0; y < 16 * scale; y++) {
    for (let x = 0; x < 16 * scale; x++) {
      const dx = x0 + x;
      const dy = y0 + y;
      if (dx < 0 || dy < 0 || dx >= targetWidth || dy >= targetHeight) continue;
      const src = (Math.floor(y / scale) * 16 + Math.floor(x / scale)) * 4;
      const dst = (dy * targetWidth + dx) * 4;
      target[dst] = rgba[src];
      target[dst + 1] = rgba[src + 1];
      target[dst + 2] = rgba[src + 2];
      target[dst + 3] = rgba[src + 3];
    }
  }
}

/** 把若干 16×16 贴图像素放大后横向排开，仅用于离线查看配色与砖缝。 */
export function renderTextureSheet(textures, { scale = 8, gap = 12, background = [238, 234, 224, 255] } = {}) {
  if (!Array.isArray(textures) || textures.length === 0) throw new RangeError('textures 不能为空');
  if (!Number.isInteger(scale) || scale < 1 || scale > 32) throw new RangeError('scale 须为 1–32 的整数');
  if (!Number.isInteger(gap) || gap < 0 || gap > 64) throw new RangeError('gap 须为 0–64 的整数');
  const side = 16 * scale;
  const width = textures.length * side + (textures.length + 1) * gap;
  const height = side + gap * 2;
  const rgba = Buffer.alloc(width * height * 4);
  for (let i = 0; i < width * height; i++) rgba.set(background, i * 4);
  textures.forEach((texture, index) => {
    blitScaled(rgba, width, height, textureRgba(texture), gap + index * (side + gap), gap, scale);
  });
  return { width, height, rgba, png: encodePng(rgba, width, height) };
}

export function renderMaterialPreview(doc, { scale = 12 } = {}) {
  validateDesign(doc);
  if (doc.kind !== 'material' && doc.kind !== 'standard') throw new RangeError('材质预览需要 kind=material');
  if (!Number.isInteger(scale) || scale < 1 || scale > 40) throw new RangeError('scale 须为 1–40 的整数');
  const side = 16 * scale;
  const rgba = Buffer.alloc(side * side * 4);
  blitScaled(rgba, side, side, textureRgba(doc.textures[0]), 0, 0, scale);
  return { width: side, height: side, rgba, png: encodePng(rgba, side, side) };
}

/** 把 PBR 贴图的 R/G/B/A 四个通道分别作为灰度图横向展开，便于人工检查通道数据。 */
export function renderPbrChannels(pbrRgba, { scale = 10, gap = 12, background = [238, 234, 224, 255] } = {}) {
  checkRgba(pbrRgba);
  if (!Number.isInteger(scale) || scale < 1 || scale > 32) throw new RangeError('scale 须为 1–32 的整数');
  if (!Number.isInteger(gap) || gap < 0 || gap > 64) throw new RangeError('gap 须为 0–64 的整数');
  const side = 16 * scale;
  const width = 4 * side + 5 * gap;
  const height = side + gap * 2;
  const rgba = Buffer.alloc(width * height * 4);
  for (let i = 0; i < width * height; i++) rgba.set(background, i * 4);
  for (let channel = 0; channel < 4; channel++) {
    const gray = Buffer.alloc(16 * 16 * 4);
    for (let p = 0; p < 256; p++) {
      const value = pbrRgba[p * 4 + channel];
      gray[p * 4] = gray[p * 4 + 1] = gray[p * 4 + 2] = value;
      gray[p * 4 + 3] = 255;
    }
    blitScaled(rgba, width, height, gray, gap + channel * (side + gap), gap, scale);
  }
  return { width, height, rgba, png: encodePng(rgba, width, height) };
}

function edge(ax, ay, bx, by, px, py) {
  return (px - ax) * (by - ay) - (py - ay) * (bx - ax);
}

function fillTriangle(surface, width, height, a, b, c, tex, shade) {
  const area = edge(a.x, a.y, b.x, b.y, c.x, c.y);
  if (Math.abs(area) < 1e-9) return;
  const minX = Math.max(0, Math.floor(Math.min(a.x, b.x, c.x)));
  const maxX = Math.min(width - 1, Math.ceil(Math.max(a.x, b.x, c.x)));
  const minY = Math.max(0, Math.floor(Math.min(a.y, b.y, c.y)));
  const maxY = Math.min(height - 1, Math.ceil(Math.max(a.y, b.y, c.y)));
  // 对角线共用边时让顺时针三角形也走同一套权重，避免接缝漏像素。
  const sign = area > 0 ? 1 : -1;
  for (let y = minY; y <= maxY; y++) {
    const py = y + 0.5;
    for (let x = minX; x <= maxX; x++) {
      const px = x + 0.5;
      const w0 = edge(b.x, b.y, c.x, c.y, px, py) * sign;
      const w1 = edge(c.x, c.y, a.x, a.y, px, py) * sign;
      const w2 = edge(a.x, a.y, b.x, b.y, px, py) * sign;
      if (w0 < -1e-7 || w1 < -1e-7 || w2 < -1e-7) continue;
      const sum = w0 + w1 + w2;
      if (sum === 0) continue;
      const u = (w0 * a.u + w1 * b.u + w2 * c.u) / sum;
      const v = (w0 * a.v + w1 * b.v + w2 * c.v) / sum;
      const tx = Math.max(0, Math.min(15, Math.floor(u * 16)));
      const ty = Math.max(0, Math.min(15, Math.floor(v * 16)));
      const src = (ty * 16 + tx) * 4;
      const dst = (y * width + x) * 4;
      surface[dst] = Math.min(255, Math.round(tex[src] * shade));
      surface[dst + 1] = Math.min(255, Math.round(tex[src + 1] * shade));
      surface[dst + 2] = Math.min(255, Math.round(tex[src + 2] * shade));
      surface[dst + 3] = 255;
    }
  }
}

function fillQuad(surface, width, height, corners, tex, shade) {
  fillTriangle(surface, width, height, corners[0], corners[1], corners[2], tex, shade);
  fillTriangle(surface, width, height, corners[0], corners[2], corners[3], tex, shade);
}

/**
 * 正交等轴预览：观察方向 (+x,+y,+z)，只画朝向观察者的顶面、+x 面和 +z 面。
 * 结果用于离线检查轮廓与材质分区，不等同于游戏内渲染、光照或最终外观。
 */
export function renderObjectPreview(doc, { unit = 14, background = [244, 241, 234, 255] } = {}) {
  const summary = validateDesign(doc);
  if (summary.kind !== 'object') throw new RangeError('对象预览需要 kind=object');
  if (!Number.isInteger(unit) || unit < 4 || unit > 48) throw new RangeError('unit 须为 4–48 的整数');
  const textures = doc.textures.map(textureRgba);
  const { grid, width: bw, height: bh, depth: bd } = summary;
  const nx = bw * grid;
  const ny = bh * grid;
  const nz = bd * grid;
  const cells = decodeRuns(doc.runs, summary.volume);
  const sx = unit;
  const sy = unit / 2;
  const syH = unit;
  const project = (x, y, z) => ({ x: (x - z) * sx, y: (x + z) * sy - y * syH });

  let minX = Infinity;
  let maxX = -Infinity;
  let minY = Infinity;
  let maxY = -Infinity;
  for (const [x, y, z] of [[0, 0, 0], [nx, 0, 0], [0, ny, 0], [0, 0, nz], [nx, ny, 0], [nx, 0, nz], [0, ny, nz], [nx, ny, nz]]) {
    const p = project(x, y, z);
    minX = Math.min(minX, p.x);
    maxX = Math.max(maxX, p.x);
    minY = Math.min(minY, p.y);
    maxY = Math.max(maxY, p.y);
  }
  const pad = Math.max(8, Math.round(unit * 0.75));
  const width = Math.ceil(maxX - minX) + pad * 2;
  const height = Math.ceil(maxY - minY) + pad * 2;
  const rgba = Buffer.alloc(width * height * 4);
  for (let i = 0; i < width * height; i++) rgba.set(background, i * 4);
  const move = (p) => ({ ...p, x: p.x - minX + pad, y: p.y - minY + pad });
  const at = (x, y, z) => cells[(y * nz + z) * nx + x];
  const faces = [];
  for (let y = 0; y < ny; y++) {
    for (let z = 0; z < nz; z++) {
      for (let x = 0; x < nx; x++) {
        const material = at(x, y, z);
        if (!material) continue;
        const tex = textures[material - 1];
        if (y + 1 >= ny || at(x, y + 1, z) === 0) faces.push({ depth: x + y + z, x, y, z, kind: 'top', tex });
        if (x + 1 >= nx || at(x + 1, y, z) === 0) faces.push({ depth: x + y + z, x, y, z, kind: 'x', tex });
        if (z + 1 >= nz || at(x, y, z + 1) === 0) faces.push({ depth: x + y + z, x, y, z, kind: 'z', tex });
      }
    }
  }
  faces.sort((a, b) => a.depth - b.depth || a.kind.localeCompare(b.kind) || a.y - b.y || a.x - b.x || a.z - b.z);
  for (const face of faces) {
    const { x, y, z, tex } = face;
    if (face.kind === 'top') {
      const corners = [
        { ...move(project(x, y + 1, z)), u: 0, v: 0 },
        { ...move(project(x + 1, y + 1, z)), u: 1, v: 0 },
        { ...move(project(x + 1, y + 1, z + 1)), u: 1, v: 1 },
        { ...move(project(x, y + 1, z + 1)), u: 0, v: 1 },
      ];
      fillQuad(rgba, width, height, corners, tex, 1.0);
    } else if (face.kind === 'x') {
      const corners = [
        { ...move(project(x + 1, y, z)), u: 0, v: 1 },
        { ...move(project(x + 1, y, z + 1)), u: 1, v: 1 },
        { ...move(project(x + 1, y + 1, z + 1)), u: 1, v: 0 },
        { ...move(project(x + 1, y + 1, z)), u: 0, v: 0 },
      ];
      fillQuad(rgba, width, height, corners, tex, 0.80);
    } else {
      const corners = [
        { ...move(project(x, y, z + 1)), u: 0, v: 1 },
        { ...move(project(x + 1, y, z + 1)), u: 1, v: 1 },
        { ...move(project(x + 1, y + 1, z + 1)), u: 1, v: 0 },
        { ...move(project(x, y + 1, z + 1)), u: 0, v: 0 },
      ];
      fillQuad(rgba, width, height, corners, tex, 0.64);
    }
  }
  return { width, height, rgba, png: encodePng(rgba, width, height), faces: faces.length };
}
