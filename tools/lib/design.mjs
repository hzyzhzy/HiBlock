import { encodePng, decodePngRgba } from './png.mjs';

export const LIMITS = Object.freeze({
  TEXTURE_SIZE: 16,
  TEXTURE_RGBA_BYTES: 16 * 16 * 4,
  MAX_PNG_BYTES: 4096,
  MAX_MATERIALS: 8,
  MATERIAL_SLOTS: 64,
  DEFAULT_ACTIVE_MATERIAL_SLOTS: 16,
  MATERIAL_EXPANSION_BATCH: 16,
  MATERIAL_EXPANSION_THRESHOLD_UNUSED: 10,
  GRID_MIN: 2,
  GRID_MAX: 16,
  BLOCK_SIDE_MIN: 1,
  BLOCK_SIDE_MAX: 8,
  MAX_SAMPLES: 65536,
  MAX_JSON_CHARS: 28000,
});

export const ID_PATTERN = /^[a-z][a-z0-9_]{1,31}$/;
const MATERIAL_ID_PATTERN = /^material_(?:[0-9]|[1-5][0-9]|6[0-3])$/;
const BASE64_PATTERN = /^[A-Za-z0-9+/]*={0,2}$/;
const SOUND_PATTERN = /^[a-z0-9_.-]+:[a-z0-9_./-]+$/;
const INTERACTION_KEYS = new Set(['message', 'sound', 'volume', 'pitch']);

export class DesignError extends Error {
  constructor(message) {
    super(message);
    this.name = 'DesignError';
  }
}

function fail(message) {
  throw new DesignError(message);
}

function isPlainObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

function decodeBase64Strict(encoded) {
  let payload = encoded;
  if (encoded.startsWith('data:')) {
    const comma = encoded.indexOf(',');
    if (comma < 0) fail('data URI 缺少逗号分隔的 base64 部分');
    payload = encoded.slice(comma + 1);
  }
  if (payload.length % 4 === 1 || !BASE64_PATTERN.test(payload)) fail('贴图不是合法的 base64 PNG');
  const bytes = Buffer.from(payload, 'base64');
  // Buffer.from 会静默丢弃非法尾部，重新编码比对可以拦住这类输入。
  const canonical = bytes.toString('base64').replace(/=+$/, '');
  if (canonical !== payload.replace(/=+$/, '')) fail('贴图 base64 含有无法解码的字符或错误填充');
  return bytes;
}

function validateTexture(encoded, index, field = 'textures') {
  if (typeof encoded !== 'string' || encoded.length === 0) fail(`${field}[${index}] 必须是 PNG base64 字符串`);
  let png;
  try {
    png = decodeBase64Strict(encoded);
  } catch (error) {
    fail(`${field}[${index}] ${error.message}`);
  }
  if (png.length > LIMITS.MAX_PNG_BYTES) {
    fail(`${field}[${index}] PNG 为 ${png.length} 字节，超过单张 ${LIMITS.MAX_PNG_BYTES} 字节上限`);
  }
  let decoded;
  try {
    decoded = decodePngRgba(png);
  } catch (error) {
    fail(`${field}[${index}] 无法解码：${error.message}`);
  }
  if (decoded.width !== LIMITS.TEXTURE_SIZE || decoded.height !== LIMITS.TEXTURE_SIZE) {
    fail(`${field}[${index}] 必须是 16×16，实际 ${decoded.width}×${decoded.height}`);
  }
  return { pngBytes: png.length, width: decoded.width, height: decoded.height };
}

function normalizeTextureInput(input) {
  let png;
  if (Buffer.isBuffer(input) || input instanceof Uint8Array) {
    const bytes = Buffer.from(input);
    const looksLikePng = bytes.length >= 8 && bytes[0] === 137 && bytes[1] === 80 && bytes[2] === 78 && bytes[3] === 71;
    if (bytes.length === LIMITS.TEXTURE_RGBA_BYTES && !looksLikePng) {
      png = encodePng(Buffer.from(input), LIMITS.TEXTURE_SIZE, LIMITS.TEXTURE_SIZE);
    } else {
      png = bytes;
    }
  } else if (isPlainObject(input) && input.rgba instanceof Uint8Array) {
    png = encodePng(input.rgba, LIMITS.TEXTURE_SIZE, LIMITS.TEXTURE_SIZE);
  } else if (typeof input === 'string') {
    const bytes = decodeBase64Strict(input);
    if (bytes.length === LIMITS.TEXTURE_RGBA_BYTES && bytes[0] !== 137) {
      png = encodePng(bytes, LIMITS.TEXTURE_SIZE, LIMITS.TEXTURE_SIZE);
    } else {
      png = bytes;
    }
  } else {
    throw new TypeError('texture 需要是 1024 字节 RGBA、PNG Buffer 或 PNG base64 字符串');
  }
  if (png.length > LIMITS.MAX_PNG_BYTES) {
    throw new DesignError(`编码后的 PNG 为 ${png.length} 字节，超过单张 ${LIMITS.MAX_PNG_BYTES} 字节上限`);
  }
  return png.toString('base64');
}

function checkInteger(value, name, min, max) {
  if (!Number.isInteger(value) || value < min || value > max) fail(`${name} 须为 ${min}–${max} 的整数，实际为 ${String(value)}`);
  return value;
}

/** 返回 standard slot 的默认激活/服务端扩容提示；物理预注册 0..63，默认仅 0..15 激活。 */
export function materialSlotActivation(slot) {
  checkInteger(slot, 'slot', 0, LIMITS.MATERIAL_SLOTS - 1);
  const defaultActive = slot < LIMITS.DEFAULT_ACTIVE_MATERIAL_SLOTS;
  const warnings = [];
  if (!defaultActive) {
    warnings.push(
      `材质槽 ${slot} 已物理预注册，但不在默认 activeCapacity=${LIMITS.DEFAULT_ACTIVE_MATERIAL_SLOTS} 内：` +
      `服务端必须已自动扩容（剩余未设计槽 <${LIMITS.MATERIAL_EXPANSION_THRESHOLD_UNUSED} 时持久排队，下次世界/游戏重启只加一批 +${LIMITS.MATERIAL_EXPANSION_BATCH}，最高 ${LIMITS.MATERIAL_SLOTS}）并已激活该槽后才能 define/place；` +
      '隐藏槽位会被服务器拒绝，可用 /aidstudio capacity 查看 active/已定义/未设计/pending。',
    );
  }
  return {
    slot,
    defaultActive,
    requiresServerActivation: !defaultActive,
    physicalMax: LIMITS.MATERIAL_SLOTS,
    defaultActiveCapacity: LIMITS.DEFAULT_ACTIVE_MATERIAL_SLOTS,
    warnings,
  };
}

function validateInteraction(raw) {
  if (!isPlainObject(raw)) fail('interaction 必须是 JSON 对象');
  for (const key of Object.keys(raw)) {
    if (!INTERACTION_KEYS.has(key)) fail(`interaction 不支持字段 ${key}；只接受 message、sound、volume、pitch`);
  }
  let message = null;
  let sound = null;
  if (raw.message !== undefined && raw.message !== null) {
    if (typeof raw.message !== 'string') fail('interaction.message 必须是字符串');
    if (raw.message.length > 160) fail('interaction.message 不超过 160 字符');
    message = raw.message;
  }
  if (raw.sound !== undefined && raw.sound !== null) {
    if (typeof raw.sound !== 'string' || !SOUND_PATTERN.test(raw.sound)) {
      fail('interaction.sound 须为资源标识，例如 minecraft:block.bell.use');
    }
    sound = raw.sound;
  }
  if ((message === null || message.trim() === '') && (sound === null || sound === '')) {
    fail('interaction 至少需要 message 或 sound');
  }
  const volume = raw.volume ?? 1.0;
  const pitch = raw.pitch ?? 1.0;
  if (typeof volume !== 'number' || !Number.isFinite(volume) || volume < 0.05 || volume > 4.0) {
    fail('interaction.volume 须在 0.05–4.0 之间');
  }
  if (typeof pitch !== 'number' || !Number.isFinite(pitch) || pitch < 0.5 || pitch > 2.0) {
    fail('interaction.pitch 须在 0.5–2.0 之间');
  }
  return { message, sound, volume, pitch };
}

/** 返回校验摘要；任何不符合服务端 DesignCodec/DesignDef 的字段都会抛出 DesignError。 */
export function validateDesign(doc) {
  if (!isPlainObject(doc)) fail('设计文档必须是 JSON 对象');
  let compact;
  try {
    compact = JSON.stringify(doc);
  } catch (error) {
    fail(`设计文档无法序列化：${error.message}`);
  }
  if (compact.length > LIMITS.MAX_JSON_CHARS) {
    fail(`紧凑 JSON 为 ${compact.length} 字符，超过 ${LIMITS.MAX_JSON_CHARS} 字符上限（贴图或 runs 过长）`);
  }

  const { id, label: rawLabel, why: rawWhy, kind: rawKind, textures, normals, pbrs } = doc;
  if (typeof id !== 'string' || id.trim() === '') fail('缺少字符串字段 id');
  if (!ID_PATTERN.test(id)) fail('id 须为 2–32 位小写字母、数字、下划线，且以字母开头');
  if (typeof rawLabel !== 'string' || rawLabel.trim() === '') fail('缺少字符串字段 label');
  const label = rawLabel.trim();
  if (rawLabel.length > 48) fail(`label 为 ${rawLabel.length} 字符，超过 48 字符上限`);
  if (typeof rawWhy !== 'string' || rawWhy.trim() === '') fail('缺少字符串字段 why');
  const why = rawWhy.trim();
  if (why.length < 8) fail('why 至少 8 个字符，需说明已检查哪些标准方块及其不足');
  if (typeof rawKind !== 'string') fail('缺少字符串字段 kind');
  const kindName = rawKind.toLowerCase();
  const kind = kindName === 'material' || kindName === 'standard' ? 'material'
    : kindName === 'object' || kindName === 'voxel' ? 'object' : null;
  if (!kind) fail('kind 只能是 material 或 object');
  if (!Array.isArray(textures) || textures.length < 1 || textures.length > LIMITS.MAX_MATERIALS) {
    fail(`textures 须为 1–${LIMITS.MAX_MATERIALS} 张`);
  }
  const textureInfo = textures.map((encoded, index) => validateTexture(encoded, index, 'textures'));
  if (!Array.isArray(normals) || normals.length < 1 || normals.length > LIMITS.MAX_MATERIALS) {
    fail(`必须提供必选字段 normals：与 textures 平行的 1–${LIMITS.MAX_MATERIALS} 张法线图`);
  }
  if (!Array.isArray(pbrs) || pbrs.length < 1 || pbrs.length > LIMITS.MAX_MATERIALS) {
    fail(`必须提供必选字段 pbrs：与 textures 平行的 1–${LIMITS.MAX_MATERIALS} 张 PBR 图`);
  }
  if (normals.length !== textures.length) fail(`normals 有 ${normals.length} 张，必须与 textures 的 ${textures.length} 张等长`);
  if (pbrs.length !== textures.length) fail(`pbrs 有 ${pbrs.length} 张，必须与 textures 的 ${textures.length} 张等长`);
  const normalInfo = normals.map((encoded, index) => validateTexture(encoded, index, 'normals'));
  const pbrInfo = pbrs.map((encoded, index) => validateTexture(encoded, index, 'pbrs'));
  const interactionInfo = doc.interaction === undefined || doc.interaction === null ? null : validateInteraction(doc.interaction);

  if (kind === 'material') {
    if (textures.length !== 1) fail('标准材质只能有一套 16×16 材质（albedo/normal/pbr 各一张）；整砖、半砖、楼梯共用它');
    if (!MATERIAL_ID_PATTERN.test(id)) fail('标准材质 id 须为 material_0 … material_63（物理预留64槽；默认仅material_0…15激活）');
    const slot = Number(id.slice('material_'.length));
    const activation = materialSlotActivation(slot);
    return {
      ok: true, kind, id, label, why, jsonChars: compact.length,
      materialCount: 1, textures: textureInfo, normals: normalInfo, pbrs: pbrInfo, interaction: interactionInfo,
      slot, defaultActive: activation.defaultActive, requiresServerActivation: activation.requiresServerActivation,
      warnings: activation.warnings,
      grid: 16, width: 1, height: 1, depth: 1, volume: 1, occupiedVoxels: 1,
      runs: 0, variants: ['full', 'slab', 'stairs'],
    };
  }

  checkInteger(doc.width ?? 1, 'width', LIMITS.BLOCK_SIDE_MIN, LIMITS.BLOCK_SIDE_MAX);
  checkInteger(doc.height ?? 1, 'height', LIMITS.BLOCK_SIDE_MIN, LIMITS.BLOCK_SIDE_MAX);
  checkInteger(doc.depth ?? 1, 'depth', LIMITS.BLOCK_SIDE_MIN, LIMITS.BLOCK_SIDE_MAX);
  checkInteger(doc.grid ?? 16, 'grid', LIMITS.GRID_MIN, LIMITS.GRID_MAX);
  const grid = doc.grid ?? 16;
  const width = doc.width ?? 1;
  const height = doc.height ?? 1;
  const depth = doc.depth ?? 1;
  const volume = width * grid * height * grid * depth * grid;
  if (volume > LIMITS.MAX_SAMPLES) fail(`体素总数 ${volume} 超过上限 ${LIMITS.MAX_SAMPLES}`);

  if (!Array.isArray(doc.runs)) fail('object 需要 runs: [[材质索引,连续格数],…]，索引 0 表示空');
  let cursor = 0;
  let runCount = 0;
  let occupiedVoxels = 0;
  for (const [index, pair] of doc.runs.entries()) {
    if (!Array.isArray(pair) || pair.length !== 2) fail(`runs[${index}] 必须为 [材质索引,格数]`);
    const [material, count] = pair;
    if (!Number.isInteger(material) || material < 0 || material > textures.length) {
      fail(`runs[${index}] 材质索引 ${String(material)} 越界，应为 0–${textures.length}`);
    }
    if (!Number.isInteger(count) || count < 0) fail(`runs[${index}] 格数须为非负整数`);
    cursor += count;
    if (cursor > volume) fail(`runs[${index}] 超出体素范围：累计 ${cursor}，上限 ${volume}`);
    runCount++;
    if (material !== 0) occupiedVoxels += count;
  }
  if (cursor !== volume) fail(`runs 总长度 ${cursor}，应为 ${volume}`);
  if (occupiedVoxels === 0) fail('对象没有任何占用体素，至少需要一个非零 run');

  return {
    ok: true, kind, id, label, why, jsonChars: compact.length,
    materialCount: textures.length, textures: textureInfo, normals: normalInfo, pbrs: pbrInfo, interaction: interactionInfo,
    grid, width, height, depth,
    voxels: { x: width * grid, y: height * grid, z: depth * grid },
    volume, occupiedVoxels, runs: runCount,
  };
}

export function parseDesign(text) {
  if (typeof text !== 'string') fail('设计输入必须是 JSON 文本');
  const source = text.charCodeAt(0) === 0xfeff ? text.slice(1) : text;
  let doc;
  try {
    doc = JSON.parse(source);
  } catch (error) {
    fail(`JSON 解析失败：${error.message}`);
  }
  return doc;
}

function requireTriple(albedo, normal, pbr, context) {
  if (albedo === undefined || normal === undefined || pbr === undefined) {
    fail(`${context} 缺图：每个材质必须同时提供 albedo、normal、pbr 三张 16×16 RGBA 贴图`);
  }
  return {
    albedo: normalizeTextureInput(albedo),
    normal: normalizeTextureInput(normal),
    pbr: normalizeTextureInput(pbr),
  };
}

export function materialDesign({ slot, label, why, albedo, normal, pbr, interaction }) {
  checkInteger(slot, 'slot', 0, LIMITS.MATERIAL_SLOTS - 1);
  const maps = requireTriple(albedo, normal, pbr, 'materialDesign');
  const doc = {
    id: `material_${slot}`,
    label: typeof label === 'string' ? label.trim() : label,
    kind: 'material',
    why: typeof why === 'string' ? why.trim() : why,
    textures: [maps.albedo],
    normals: [maps.normal],
    pbrs: [maps.pbr],
  };
  if (interaction !== undefined && interaction !== null) doc.interaction = interaction;
  validateDesign(doc);
  return doc;
}

/** 把占用数组压成服务端要的 runs；线性顺序是 x 最快、其次 z、最慢 y。 */
export function encodeRuns(cells) {
  if (!(cells instanceof Uint8Array) && !Array.isArray(cells)) throw new TypeError('cells 需要 Uint8Array 或数组');
  if (cells.length === 0) fail('cells 不能为空');
  const runs = [];
  let previous = null;
  let count = 0;
  for (let i = 0; i < cells.length; i++) {
    const value = cells[i];
    if (!Number.isInteger(value) || value < 0 || value > LIMITS.MAX_MATERIALS) {
      fail(`cells[${i}] 材质索引 ${String(value)} 越界，应为 0–${LIMITS.MAX_MATERIALS}`);
    }
    if (count > 0 && value === previous) count++;
    else {
      if (count > 0) runs.push([previous, count]);
      previous = value;
      count = 1;
    }
  }
  if (count > 0) runs.push([previous, count]);
  return runs;
}

export function decodeRuns(runs, volume) {
  if (!Array.isArray(runs)) throw new TypeError('runs 必须是数组');
  if (!Number.isInteger(volume) || volume < 1) throw new RangeError('volume 必须是正整数');
  const cells = new Uint8Array(volume);
  let cursor = 0;
  for (const pair of runs) {
    if (!Array.isArray(pair) || pair.length !== 2) throw new DesignError('run 必须为 [材质索引,格数]');
    const [material, count] = pair;
    if (!Number.isInteger(material) || material < 0 || material > LIMITS.MAX_MATERIALS) throw new DesignError('run 材质索引越界');
    if (!Number.isInteger(count) || count < 0 || cursor + count > volume) throw new DesignError('run 格数越界');
    cells.fill(material, cursor, cursor + count);
    cursor += count;
  }
  if (cursor !== volume) throw new DesignError(`runs 总长度 ${cursor}，应为 ${volume}`);
  return cells;
}

export function objectDesign({ id, label, why, grid = 16, width = 1, height = 1, depth = 1, maps, cells, interaction }) {
  if (!Array.isArray(maps) || maps.length < 1 || maps.length > LIMITS.MAX_MATERIALS) {
    fail(`maps 须为 1–${LIMITS.MAX_MATERIALS} 个材质，每项含 albedo、normal、pbr 三张图`);
  }
  if (!(cells instanceof Uint8Array) && !Array.isArray(cells)) throw new TypeError('cells 需要 Uint8Array 或数组');
  const encoded = maps.map((entry, index) => {
    if (!isPlainObject(entry)) fail(`maps[${index}] 必须是 {albedo,normal,pbr} 对象`);
    return requireTriple(entry.albedo, entry.normal, entry.pbr, `maps[${index}]`);
  });
  const doc = {
    id,
    label: typeof label === 'string' ? label.trim() : label,
    kind: 'object',
    why: typeof why === 'string' ? why.trim() : why,
    grid, width, height, depth,
    textures: encoded.map((entry) => entry.albedo),
    normals: encoded.map((entry) => entry.normal),
    pbrs: encoded.map((entry) => entry.pbr),
  };
  if (interaction !== undefined && interaction !== null) doc.interaction = interaction;
  doc.runs = encodeRuns(cells);
  validateDesign(doc);
  return doc;
}

export function stringifyDesign(doc, { pretty = false } = {}) {
  validateDesign(doc);
  const text = pretty ? JSON.stringify(doc, null, 2) : JSON.stringify(doc);
  if (text.length > LIMITS.MAX_JSON_CHARS) {
    fail(`格式化后的 JSON 为 ${text.length} 字符，超过 ${LIMITS.MAX_JSON_CHARS} 字符上限；请去掉 pretty 使用紧凑输出`);
  }
  return text;
}

export function canonicalDesignJson(input) {
  let doc;
  if (typeof input === 'string') {
    doc = parseDesign(input);
  } else {
    doc = input;
  }
  validateDesign(doc);
  return JSON.stringify(doc);
}

export function formatDefineCommand(input) {
  return `/aidstudio define ${canonicalDesignJson(input)}`;
}

export function formatDefineFileCommand(name) {
  if (typeof name !== 'string' || !/^[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}$/.test(name) || name.includes('..')) {
    fail('definefile 的 name 须为 1–64 字符：首字符是字母、数字、下划线或连字符，其余还可含点，且不能包含连续两个点');
  }
  return `/aidstudio definefile ${name}`;
}

export function textureBase64(rgba) {
  return normalizeTextureInput(rgba);
}

/** 可寻址的体素工作区；坐标系与服务端碰撞形状一致，y 向上，局部原点是最小角。 */
export class VoxelGrid {
  constructor({ grid = 16, width = 1, height = 1, depth = 1 } = {}) {
    checkInteger(grid, 'grid', LIMITS.GRID_MIN, LIMITS.GRID_MAX);
    checkInteger(width, 'width', LIMITS.BLOCK_SIDE_MIN, LIMITS.BLOCK_SIDE_MAX);
    checkInteger(height, 'height', LIMITS.BLOCK_SIDE_MIN, LIMITS.BLOCK_SIDE_MAX);
    checkInteger(depth, 'depth', LIMITS.BLOCK_SIDE_MIN, LIMITS.BLOCK_SIDE_MAX);
    const volume = width * grid * height * grid * depth * grid;
    if (volume > LIMITS.MAX_SAMPLES) fail(`体素总数 ${volume} 超过上限 ${LIMITS.MAX_SAMPLES}`);
    this.grid = grid;
    this.width = width;
    this.height = height;
    this.depth = depth;
    this.nx = width * grid;
    this.ny = height * grid;
    this.nz = depth * grid;
    this.volume = volume;
    this.cells = new Uint8Array(volume);
  }

  index(x, y, z) {
    if (![x, y, z].every(Number.isInteger)) throw new RangeError('体素坐标必须是整数');
    if (x < 0 || y < 0 || z < 0 || x >= this.nx || y >= this.ny || z >= this.nz) {
      throw new RangeError(`体素坐标 (${x},${y},${z}) 超出范围 x<${this.nx}, y<${this.ny}, z<${this.nz}`);
    }
    return (y * this.nz + z) * this.nx + x;
  }

  get(x, y, z) {
    return this.cells[this.index(x, y, z)];
  }

  set(x, y, z, material) {
    if (!Number.isInteger(material) || material < 0 || material > LIMITS.MAX_MATERIALS) {
      throw new RangeError(`材质索引须为 0–${LIMITS.MAX_MATERIALS} 的整数`);
    }
    this.cells[this.index(x, y, z)] = material;
    return this;
  }

  /** 半开区间 [x0,x1) × [y0,y1) × [z0,z1)，体素单位。 */
  fill(x0, y0, z0, x1, y1, z1, material) {
    if (![x0, y0, z0, x1, y1, z1].every(Number.isInteger)) throw new RangeError('fill 边界必须是整数');
    if (x0 < 0 || y0 < 0 || z0 < 0 || x1 > this.nx || y1 > this.ny || z1 > this.nz || x0 > x1 || y0 > y1 || z0 > z1) {
      throw new RangeError('fill 区间越界或起止颠倒');
    }
    for (let y = y0; y < y1; y++) {
      for (let z = z0; z < z1; z++) {
        for (let x = x0; x < x1; x++) this.cells[this.index(x, y, z)] = material;
      }
    }
    return this;
  }
}
