import { BRICK_PRESETS, brickMaps } from './textures.mjs';
import { LIMITS, DesignError, objectDesign } from './design.mjs';

function fail(message) {
  throw new DesignError(message);
}

function brickMapsFromSpec(spec, index) {
  if (spec === null || typeof spec !== 'object' || Array.isArray(spec)) {
    fail(`textures[${index}] 需为砖纹参数对象，如 {"preset":"smoked-clay","seed":11}`);
  }
  try {
    return brickMaps(spec);
  } catch (error) {
    fail(`textures[${index}] 生成失败：${error.message}`);
  }
}

/**
 * 蓝图格式：layers 自下而上按 y 分层，每层有 depth*grid 行，每行 width*grid 个字符。
 * 字符 '.' 或 '0' 是空，'1'…'8' 是 textures 的 1 起始索引。x 向右、z 向行内下方递增。
 */
export function compileBlueprint(blueprint) {
  if (blueprint === null || typeof blueprint !== 'object' || Array.isArray(blueprint)) fail('蓝图必须是 JSON 对象');
  const grid = blueprint.grid ?? 16;
  const width = blueprint.width ?? 1;
  const height = blueprint.height ?? 1;
  const depth = blueprint.depth ?? 1;
  if (!Number.isInteger(grid) || grid < LIMITS.GRID_MIN || grid > LIMITS.GRID_MAX) fail('grid 须为 2–16 的整数');
  for (const [name, value] of [['width', width], ['height', height], ['depth', depth]]) {
    if (!Number.isInteger(value) || value < 1 || value > LIMITS.BLOCK_SIDE_MAX) fail(`${name} 须为 1–8 的整数`);
  }
  const volume = width * grid * height * grid * depth * grid;
  if (volume > LIMITS.MAX_SAMPLES) fail(`蓝图体积 ${volume} 超过上限 ${LIMITS.MAX_SAMPLES}`);
  if (!Array.isArray(blueprint.textures) || blueprint.textures.length < 1 || blueprint.textures.length > LIMITS.MAX_MATERIALS) {
    fail('蓝图 textures 须为 1–8 个砖纹参数对象');
  }
  const maps = blueprint.textures.map(brickMapsFromSpec);
  const nx = width * grid;
  const ny = height * grid;
  const nz = depth * grid;
  if (!Array.isArray(blueprint.layers) || blueprint.layers.length !== ny) {
    fail(`layers 应有 ${ny} 层（height×grid），实际 ${Array.isArray(blueprint.layers) ? blueprint.layers.length : '非数组'}`);
  }
  const cells = new Uint8Array(volume);
  for (let y = 0; y < ny; y++) {
    const layer = blueprint.layers[y];
    if (!Array.isArray(layer) || layer.length !== nz) fail(`layers[${y}] 应有 ${nz} 行（depth×grid）`);
    for (let z = 0; z < nz; z++) {
      const row = layer[z];
      if (typeof row !== 'string' || row.length !== nx) fail(`layers[${y}][${z}] 长度应为 ${nx}（width×grid）`);
      for (let x = 0; x < nx; x++) {
        const ch = row[x];
        let material;
        if (ch === '.' || ch === '0') material = 0;
        else if (ch >= '1' && ch <= '8') material = ch.charCodeAt(0) - 48;
        else fail(`layers[${y}][${z}][${x}] 字符 '${ch}' 无效，只能用 . 0 1…8`);
        if (material > maps.length) fail(`layers[${y}][${z}][${x}] 引用了第 ${material} 套材质，但只提供 ${maps.length} 套材质`);
        cells[(y * nz + z) * nx + x] = material;
      }
    }
  }
  return objectDesign({
    id: blueprint.id,
    label: blueprint.label,
    why: blueprint.why,
    grid,
    width,
    height,
    depth,
    maps,
    cells,
    interaction: blueprint.interaction,
  });
}

export const BLUEPRINT_TEXTURE_PRESETS = Object.freeze(Object.keys(BRICK_PRESETS));
