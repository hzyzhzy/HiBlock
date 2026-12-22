import test from 'node:test';
import assert from 'node:assert/strict';
import { encodePng } from '../lib/png.mjs';
import { brickMaps, brickTexture } from '../lib/textures.mjs';
import {
  LIMITS, DesignError, VoxelGrid, encodeRuns, decodeRuns, materialDesign, objectDesign,
  validateDesign, stringifyDesign, parseDesign, canonicalDesignJson, formatDefineCommand,
  formatDefineFileCommand, textureBase64,
} from '../lib/design.mjs';

const WHY = '已检查原版砖类三态，缺少目标颜色，故新增材质套系。';
const MAPS = brickMaps({ preset: 'smoked-clay' });
const PNG = encodePng(MAPS.albedo);
const ALBEDO = PNG.toString('base64');
const NORMAL = encodePng(MAPS.normal).toString('base64');
const PBR = encodePng(MAPS.pbr).toString('base64');
const MAP_ARG = () => ({
  albedo: MAPS.albedo,
  normal: MAPS.normal,
  pbr: MAPS.pbr,
});

function sampleObject(overrides = {}) {
  const grid = new VoxelGrid({ grid: 2, width: 1, height: 1, depth: 1 });
  grid.set(0, 0, 0, 1).set(1, 0, 0, 1).fill(0, 1, 0, 2, 2, 2, 2);
  return objectDesign({
    id: 'test_object', label: '测试件', why: WHY, grid: 2, width: 1, height: 1, depth: 1,
    maps: [MAP_ARG(), brickMaps({ preset: 'lake-slate' })], cells: grid.cells, ...overrides,
  });
}

test('标准材质构造器输出 material_0…15 的 albedo/normal/pbr 三图最小 JSON', () => {
  const doc = materialDesign({ slot: 0, label: ' 烟熏陶土砖 ', why: ` ${WHY} `, ...MAP_ARG() });
  assert.deepEqual(Object.keys(doc), ['id', 'label', 'kind', 'why', 'textures', 'normals', 'pbrs']);
  assert.equal(doc.id, 'material_0');
  assert.equal(doc.kind, 'material');
  assert.equal(doc.label, '烟熏陶土砖');
  assert.equal(doc.why, WHY);
  assert.deepEqual(doc.textures, [ALBEDO]);
  assert.deepEqual(doc.normals, [NORMAL]);
  assert.deepEqual(doc.pbrs, [PBR]);
  const summary = validateDesign(doc);
  assert.equal(summary.ok, true);
  assert.equal(summary.materialCount, 1);
  assert.equal(summary.slot, 0);
  assert.deepEqual(summary.variants, ['full', 'slab', 'stairs']);
  assert.equal(summary.textures[0].pngBytes, PNG.length);
  assert.equal(summary.normals[0].width, 16);
  assert.equal(summary.pbrs[0].height, 16);
  assert.equal(summary.interaction, null);
  assert.ok(summary.jsonChars <= LIMITS.MAX_JSON_CHARS);
  assert.equal(materialDesign({ slot: 15, label: 'a', why: WHY, albedo: ALBEDO, normal: NORMAL, pbr: PBR }).id, 'material_15');
  assert.ok(stringifyDesign(doc, { pretty: true }).includes('\n'));
  assert.equal(parseDesign(`\ufeff${JSON.stringify(doc)}`).id, 'material_0');
});

test('旧无 PBR / 单图输入被拒绝，缺任何一张图都不能构造', () => {
  const base = materialDesign({ slot: 0, label: 'a', why: WHY, ...MAP_ARG() });
  const old = { id: 'material_0', label: 'a', kind: 'material', why: WHY, textures: [ALBEDO] };
  assert.throws(() => validateDesign(old), /normals/);
  const onlyNormal = { ...old, normals: [NORMAL] };
  assert.throws(() => validateDesign(onlyNormal), /pbrs/);
  assert.throws(() => validateDesign({ ...old, normals: [NORMAL], pbr: [PBR] }), /pbrs/);
  assert.throws(() => validateDesign({ ...base, normals: undefined }), /normals/);
  assert.throws(() => validateDesign({ ...base, pbrs: undefined }), /pbrs/);
  assert.throws(() => materialDesign({ slot: 0, label: 'a', why: WHY, albedo: MAPS.albedo, normal: MAPS.normal }), /缺图.*albedo、normal、pbr/);
  assert.throws(() => materialDesign({ slot: 0, label: 'a', why: WHY, albedo: MAPS.albedo, pbr: MAPS.pbr }), /缺图/);
  assert.throws(() => materialDesign({ slot: 0, label: 'a', why: WHY, normal: MAPS.normal, pbr: MAPS.pbr }), /缺图/);
  assert.throws(() => validateDesign(sampleObject({ maps: undefined, textures: [ALBEDO] })), /maps 须为/);
});

test('材质槽、id、名称和理由按服务端规则拒绝', () => {
  assert.throws(() => materialDesign({ slot: 64, label: 'a', why: WHY, ...MAP_ARG() }), DesignError);
  assert.throws(() => materialDesign({ slot: -1, label: 'a', why: WHY, ...MAP_ARG() }), DesignError);
  assert.throws(() => materialDesign({ slot: 1.5, label: 'a', why: WHY, ...MAP_ARG() }), DesignError);
  assert.throws(() => materialDesign({ slot: 0, label: 'x'.repeat(49), why: WHY, ...MAP_ARG() }), /48/);
  assert.throws(() => materialDesign({ slot: 0, label: ' ', why: WHY, ...MAP_ARG() }), /label/);
  assert.throws(() => materialDesign({ slot: 0, label: 'a', why: '太短', ...MAP_ARG() }), /8/);
  assert.throws(() => materialDesign({ slot: 0, label: 'a', why: '        ', ...MAP_ARG() }), /why/);
  assert.throws(() => validateDesign({ ...sampleObject(), id: 'A_bad' }), /id/);
  assert.throws(() => validateDesign({ ...sampleObject(), id: 'x' }), /id/);
  assert.throws(() => validateDesign({ ...sampleObject(), id: `a${'b'.repeat(32)}` }), /id/);
  assert.throws(() => validateDesign({ ...sampleObject(), kind: 'thing' }), /kind/);
  const base = materialDesign({ slot: 0, label: 'a', why: WHY, ...MAP_ARG() });
  assert.throws(() => validateDesign({
    ...base, textures: [ALBEDO, ALBEDO], normals: [NORMAL, NORMAL], pbrs: [PBR, PBR],
  }), /只能有一套/);
  assert.throws(() => validateDesign({ ...base, id: 'clay_brick' }), /material_0/);
});

test('三组数组等长、每项都是合法 base64 编码的 16×16 PNG 且 PNG 字节 ≤4096', () => {
  const base = materialDesign({ slot: 0, label: 'a', why: WHY, ...MAP_ARG() });
  assert.throws(() => validateDesign({ ...base, textures: [] }), /1–8/);
  assert.throws(() => validateDesign({ ...base, textures: ['@@@@'] }), /base64/);
  assert.throws(() => validateDesign({ ...base, textures: [Buffer.from('hello').toString('base64')] }), /解码/);
  assert.throws(() => validateDesign({ ...base, textures: [encodePng(Buffer.alloc(8 * 8 * 4, 255), 8, 8).toString('base64')] }), /16×16/);
  const oversized = Buffer.concat([PNG, Buffer.alloc(5000)]).toString('base64');
  assert.throws(() => validateDesign({ ...base, textures: [oversized] }), /4096/);
  assert.throws(() => validateDesign({ ...base, normals: [oversized] }), /normals\[0\].*4096/);
  assert.throws(() => validateDesign({ ...base, pbrs: [oversized] }), /pbrs\[0\].*4096/);
  assert.throws(() => validateDesign({ ...base, normals: ['@@@@'] }), /normals\[0\]/);
  assert.throws(() => validateDesign({ ...base, pbrs: ['@@@@'] }), /pbrs\[0\]/);
  assert.throws(() => validateDesign({ ...base, normals: [encodePng(Buffer.alloc(8 * 8 * 4, 255), 8, 8).toString('base64')] }), /normals\[0\].*16×16/);
  assert.throws(() => validateDesign({ ...base, normals: [] }), /normals/);
  assert.throws(() => validateDesign({ ...base, pbrs: [] }), /pbrs/);
  assert.throws(() => validateDesign({ ...base, normals: [NORMAL, NORMAL] }), /normals 有 2 张.*等长/);
  assert.throws(() => validateDesign({ ...base, pbrs: [PBR, PBR] }), /pbrs 有 2 张.*等长/);
  assert.throws(() => validateDesign({ ...base, textures: ['data:image/png;base64'] }), /data URI|base64/);
  assert.throws(() => validateDesign({ ...base, textures: [PNG] }), /PNG base64 字符串/);
  assert.throws(() => validateDesign({ ...base, normals: [MAPS.normal] }), /normals\[0\] 必须是 PNG base64 字符串/);
  assert.throws(() => validateDesign({ ...base, pbrs: [MAPS.pbr] }), /pbrs\[0\] 必须是 PNG base64 字符串/);
  const dataUri = (value) => `data:image/png;base64,${value}`;
  assert.equal(validateDesign({ ...base, textures: [dataUri(ALBEDO)], normals: [dataUri(NORMAL)], pbrs: [dataUri(PBR)] }).ok, true);

  const fromRaw = materialDesign({ slot: 1, label: '原始 RGBA', why: WHY, ...MAP_ARG() });
  assert.equal(fromRaw.textures[0], ALBEDO);
  const fromPngAndBase64 = materialDesign({ slot: 2, label: 'PNG 字节', why: WHY, albedo: PNG, normal: NORMAL, pbr: PBR });
  assert.deepEqual(fromPngAndBase64.normals, [NORMAL]);
  const rawBase64 = materialDesign({
    slot: 3, label: 'raw RGBA base64', why: WHY,
    albedo: MAPS.albedo.toString('base64'), normal: MAPS.normal.toString('base64'), pbr: MAPS.pbr.toString('base64'),
  });
  assert.deepEqual(rawBase64.pbrs, [PBR]);
  assert.equal(textureBase64(brickTexture({ preset: 'sand-lime' })), encodePng(brickTexture({ preset: 'sand-lime' })).toString('base64'));
});

test('interaction 为顶层可选声明式对象：至少 message/sound，范围与资源标识校验', () => {
  const base = { slot: 0, label: 'a', why: WHY, ...MAP_ARG() };
  const doc = materialDesign(base);
  const withAll = materialDesign({
    ...base, interaction: { message: '轻触砖面', sound: 'minecraft:block.bell.use', volume: 0.8, pitch: 1.2 },
  });
  assert.deepEqual(withAll.interaction, { message: '轻触砖面', sound: 'minecraft:block.bell.use', volume: 0.8, pitch: 1.2 });
  assert.deepEqual(validateDesign(withAll).interaction, withAll.interaction);
  const onlyMessage = materialDesign({ ...base, interaction: { message: '只有文字' } });
  assert.deepEqual(validateDesign(onlyMessage).interaction, { message: '只有文字', sound: null, volume: 1, pitch: 1 });
  const onlySound = materialDesign({ ...base, interaction: { sound: 'minecraft:block.note_block.bell' } });
  assert.deepEqual(validateDesign(onlySound).interaction, { message: null, sound: 'minecraft:block.note_block.bell', volume: 1, pitch: 1 });
  const withNull = { ...onlySound, interaction: { message: null, sound: 'minecraft:block.note_block.bell', volume: 0.05, pitch: 2 } };
  assert.equal(validateDesign(withNull).interaction.volume, 0.05);
  assert.equal(validateDesign({ ...doc, interaction: null }).interaction, null);

  assert.throws(() => validateDesign({ ...doc, interaction: {} }), /至少需要 message 或 sound/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: ' ', sound: '' } }), /sound/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'x'.repeat(161) } }), /160/);
  assert.throws(() => validateDesign({ ...doc, interaction: { sound: 'Minecraft:Block.Bell.Use' } }), /资源标识/);
  assert.throws(() => validateDesign({ ...doc, interaction: { sound: 'bell' } }), /资源标识/);
  assert.throws(() => validateDesign({ ...doc, interaction: { sound: 'minecraft:bell use' } }), /资源标识/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', sound: '' } }), /资源标识/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 42 } }), /message 必须是字符串/);
  assert.throws(() => validateDesign({ ...doc, interaction: { sound: 42 } }), /资源标识/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', volume: 0.04 } }), /volume/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', volume: 4.01 } }), /volume/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', pitch: 0.49 } }), /pitch/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', pitch: 2.01 } }), /pitch/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', volume: '0.8' } }), /volume/);
  assert.throws(() => validateDesign({ ...doc, interaction: { message: 'hi', code: 'run()' } }), /不支持字段 code/);
  assert.throws(() => validateDesign({ ...doc, interaction: 'bell' }), /JSON 对象/);
  assert.throws(() => materialDesign({ ...base, interaction: { message: 'hi', pitch: 0.2 } }), /pitch/);
  const objectWithInteraction = sampleObject({ interaction: { message: '交互对象', sound: 'minecraft:block.bell.use' } });
  assert.equal(validateDesign(objectWithInteraction).interaction.message, '交互对象');
  assert.ok(objectWithInteraction.interaction);
});

test('RLE 在线性顺序 x→z→y 上合并，并跨行、跨层边界', () => {
  const grid = new VoxelGrid({ grid: 2, width: 1, height: 2, depth: 1 });
  assert.equal(grid.volume, 16);
  assert.equal(grid.index(1, 0, 1), 3);
  assert.equal(grid.index(0, 1, 0), 4);
  assert.equal(grid.index(1, 1, 1), 7);
  assert.equal(grid.index(0, 2, 0), 8);
  grid.set(1, 1, 1, 1).set(0, 2, 0, 1);
  assert.deepEqual(encodeRuns(grid.cells), [[0, 7], [1, 2], [0, 7]]);
  assert.deepEqual(decodeRuns([[0, 7], [1, 2], [0, 7]], 16), grid.cells);
  assert.deepEqual(encodeRuns(new Uint8Array([0, 1, 1, 0, 0, 2, 2, 0])), [[0, 1], [1, 2], [0, 2], [2, 2], [0, 1]]);
  assert.deepEqual(encodeRuns(new Uint8Array(16)), [[0, 16]]);
  assert.throws(() => encodeRuns(new Uint8Array([9])), /越界/);
  assert.throws(() => decodeRuns([[0, 3]], 2), /越界/);
  assert.throws(() => decodeRuns([[0, 1]], 2), /应为 2/);
});

test('体素网格填盒、边界与越界检查', () => {
  const grid = new VoxelGrid({ grid: 2, width: 1, height: 1, depth: 1 });
  grid.fill(0, 0, 0, 2, 1, 2, 1).fill(0, 1, 0, 2, 2, 2, 2);
  assert.equal(grid.cells.reduce((n, v) => n + (v === 1 ? 1 : 0), 0), 4);
  assert.equal(grid.cells.reduce((n, v) => n + (v === 2 ? 1 : 0), 0), 4);
  assert.equal(grid.get(1, 1, 1), 2);
  assert.throws(() => grid.index(2, 0, 0), RangeError);
  assert.throws(() => grid.index(0, -1, 0), /超出范围/);
  assert.throws(() => grid.set(0, 0, 0, 9), RangeError);
  assert.throws(() => grid.fill(0, 0, 0, 3, 1, 1, 1), RangeError);
  assert.throws(() => new VoxelGrid({ grid: 16, width: 5, height: 2, depth: 2 }), /超过上限/);
  assert.throws(() => new VoxelGrid({ grid: 1 }), DesignError);
  assert.throws(() => new VoxelGrid({ width: 9 }), DesignError);
});

test('对象 JSON 构造、三图统计与服务端默认值', () => {
  const doc = sampleObject();
  assert.deepEqual(Object.keys(doc), ['id', 'label', 'kind', 'why', 'grid', 'width', 'height', 'depth', 'textures', 'normals', 'pbrs', 'runs']);
  const summary = validateDesign(doc);
  assert.equal(summary.materialCount, 2);
  assert.equal(summary.textures.length, 2);
  assert.equal(summary.normals.length, 2);
  assert.equal(summary.pbrs.length, 2);
  assert.equal(summary.occupiedVoxels, 6);
  assert.equal(summary.volume, 8);
  assert.equal(summary.runs, doc.runs.length);
  assert.deepEqual(summary.voxels, { x: 2, y: 2, z: 2 });
  assert.equal(summary.jsonChars, JSON.stringify(doc).length);
  const aliases = { ...doc, kind: 'voxel' };
  delete aliases.grid; delete aliases.width; delete aliases.height; delete aliases.depth;
  const withDefaults = validateDesign({ ...aliases, runs: [[0, 4091], [1, 5]] });
  assert.equal(withDefaults.grid, 16);
  assert.equal(withDefaults.volume, 4096);
  assert.equal(validateDesign({ ...doc, kind: 'object' }).kind, 'object');
  assert.ok(validateDesign({ ...doc, interaction: null }).interaction === null);
});

test('对象越界、空对象、错误 runs、贴图数组数量与超长 JSON 被拒绝', () => {
  const doc = sampleObject();
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 8]] }), /没有任何占用/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 7]] }), /应为 8/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 9]] }), /超出体素范围/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 7], [3, 1]] }), /越界/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 7], [-1, 1]] }), /越界/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 7], [0.5, 1]] }), /越界|整数/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 7], [1, -1]] }), /非负整数/);
  assert.throws(() => validateDesign({ ...doc, runs: [[0, 7], [1]] }), /\[材质索引,格数\]/);
  assert.throws(() => validateDesign({ ...doc, runs: undefined }), /runs/);
  assert.throws(() => validateDesign({ ...doc, grid: 1 }), /grid/);
  assert.throws(() => validateDesign({ ...doc, width: 9 }), /width/);
  assert.throws(() => validateDesign({ ...doc, grid: 16, width: 5, height: 2, depth: 2 }), /超过上限/);
  assert.throws(() => validateDesign({ ...doc, textures: Array(9).fill(ALBEDO) }), /1–8/);
  assert.throws(() => validateDesign({ ...doc, why: 'x'.repeat(28001) }), /28000/);
  assert.throws(() => validateDesign(null), /JSON 对象/);
  assert.throws(() => parseDesign('{bad'), /解析失败/);
  assert.throws(() => canonicalDesignJson('{"id":"x"}'), /id/);
  // 两套材质但只给一套法线/PBR
  assert.throws(() => validateDesign({ ...doc, normals: [NORMAL], pbrs: [PBR] }), /normals 有 1 张.*等长/);
  // 一个 maps 项缺图
  assert.throws(() => objectDesign({
    id: 'test_object', label: '测试件', why: WHY, grid: 2, maps: [{ albedo: MAPS.albedo, normal: MAPS.normal }],
    cells: new Uint8Array(8).fill(1),
  }), /缺图/);
  assert.throws(() => objectDesign({
    id: 'test_object', label: '测试件', why: WHY, grid: 2, maps: [],
    cells: new Uint8Array(8).fill(1),
  }), /maps 须为/);
});

test('命令格式化：紧凑 JSON、definefile 名称白名单', () => {
  const doc = parseDesign(stringifyDesign(sampleObject(), { pretty: true }));
  const command = formatDefineCommand(doc);
  assert.ok(command.startsWith('/aidstudio define {'));
  assert.equal(command.slice('/aidstudio define '.length), JSON.stringify(doc));
  assert.equal(formatDefineFileCommand('my-design_1.2'), '/aidstudio definefile my-design_1.2');
  for (const bad of ['', 'a b', 'a/b', 'a..\\b', '名字', 'a;b', 'x\n', '.hidden', 'a..b', 'a'.repeat(65)]) {
    assert.throws(() => formatDefineFileCommand(bad), /definefile 的 name/);
  }
  assert.throws(() => canonicalDesignJson({ ...doc, runs: [[0, 1]] }), /应为 8/);
});
