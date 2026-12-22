import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildArtifacts, buildCorbelBlueprint, buildArchBlueprint, buildReusePlan } from '../build-examples.mjs';
import { compileBlueprint } from '../lib/blueprint.mjs';
import { validateDesign, parseDesign, LIMITS } from '../lib/design.mjs';

const TOOLS = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const artifacts = buildArtifacts();

test('提交的蓝图和示例与确定性生成结果逐字节一致，且无 BOM', () => {
  for (const [relative, expected] of artifacts) {
    const file = path.join(TOOLS, relative);
    assert.ok(fs.existsSync(file), `缺少 ${relative}`);
    const bytes = fs.readFileSync(file);
    assert.notEqual(bytes[0], 0xef, `${relative} 不应带 BOM`);
    assert.equal(bytes.toString('utf8'), expected, `${relative} 内容应与生成结果一致`);
  }
  assert.equal(artifacts.size, 7);
});

test('路线 0：复用现有原版三态，不产生 define 输入', () => {
  const plan = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/01_reuse_vanilla.plan.json'), 'utf8'));
  assert.deepEqual(plan, buildReusePlan());
  assert.equal(plan.schema, 'aidstudio.plan/1');
  assert.equal(plan.route, 'reuse_vanilla');
  assert.equal(plan.note.includes('不是 /aidstudio define'), true);
  assert.deepEqual(plan.vanilla.map((item) => item.block), [
    'minecraft:deepslate_tiles', 'minecraft:deepslate_tile_slab', 'minecraft:deepslate_tile_stairs',
  ]);
  assert.throws(() => validateDesign(plan), /id/);
});

test('路线 1：先登记两套新材质，每套三图供整砖/半砖/楼梯共用', () => {
  const smoked = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/02_material_smoked_clay.json'), 'utf8'));
  const slate = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/03_material_lake_slate.json'), 'utf8'));
  const a = validateDesign(smoked);
  const b = validateDesign(slate);
  assert.equal(a.kind, 'material');
  assert.equal(b.kind, 'material');
  assert.equal(a.id, 'material_0');
  assert.equal(b.id, 'material_1');
  assert.equal(a.textures.length, 1);
  assert.equal(b.textures.length, 1);
  assert.notEqual(smoked.textures[0], slate.textures[0]);
  assert.equal(smoked.normals.length, 1);
  assert.equal(smoked.pbrs.length, 1);
  assert.notEqual(smoked.normals[0], slate.normals[0]);
  assert.notEqual(smoked.pbrs[0], slate.pbrs[0]);
  assert.equal(a.interaction, null);
  assert.equal(b.interaction, null);
  for (const summary of [a, b]) {
    assert.deepEqual(summary.variants, ['full', 'slab', 'stairs']);
    assert.ok(summary.jsonChars < LIMITS.MAX_JSON_CHARS);
    assert.equal(summary.materialCount, 1);
    for (const layer of [summary.textures, summary.normals, summary.pbrs]) {
      assert.equal(layer.length, 1);
      assert.ok(layer[0].pngBytes <= LIMITS.MAX_PNG_BYTES);
      assert.equal(layer[0].width, 16);
      assert.equal(layer[0].height, 16);
    }
    assert.ok(summary.jsonChars < 3500);
  }
  const oldCopy = structuredClone(smoked);
  delete oldCopy.pbrs;
  assert.throws(() => validateDesign(oldCopy), /pbrs/);
});

test('路线 2：单格托臂三图与 material_0 一致，并带可选声明式 interaction', () => {
  const smoked = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/02_material_smoked_clay.json'), 'utf8'));
  const blueprint = parseDesign(fs.readFileSync(path.join(TOOLS, 'blueprints/clay_corbel.bp.json'), 'utf8'));
  assert.deepEqual(blueprint, buildCorbelBlueprint());
  const doc = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/04_object_clay_corbel.json'), 'utf8'));
  assert.deepEqual(doc, compileBlueprint(blueprint));
  assert.equal(doc.textures[0], smoked.textures[0]);
  assert.equal(doc.normals[0], smoked.normals[0]);
  assert.equal(doc.pbrs[0], smoked.pbrs[0]);
  assert.deepEqual(doc.interaction, {
    message: '轻触烟熏陶土托臂', sound: 'minecraft:block.bell.use', volume: 0.8, pitch: 1.0,
  });
  const s = validateDesign(doc);
  assert.equal(s.kind, 'object');
  assert.equal(s.materialCount, 1);
  assert.deepEqual(s.interaction, { message: '轻触烟熏陶土托臂', sound: 'minecraft:block.bell.use', volume: 0.8, pitch: 1 });
  assert.ok(s.jsonChars < 4000);
  assert.deepEqual(s.voxels, { x: 16, y: 16, z: 16 });
  assert.equal(s.volume, 4096);
  assert.equal(s.occupiedVoxels, 3024);
  assert.equal(s.runs, 29);
  assert.match(doc.why, /material_0/);
  assert.match(doc.why, /整砖、半砖、楼梯/);
  const cells = new Uint8Array(s.volume);
  let cursor = 0;
  for (const [material, count] of doc.runs) {
    cells.fill(material, cursor, cursor + count);
    cursor += count;
  }
  // 每个 y 截面中，贴墙的 z=0 必有方块，而最上层是满截面；最底层只伸出 4 格。
  assert.equal(cells[(0 * 16 + 0) * 16 + 0], 1);
  assert.equal(cells[(15 * 16 + 15) * 16 + 15], 1);
  assert.equal(cells[(0 * 16 + 4) * 16 + 0], 0);
  assert.equal(cells[(15 * 16 + 0) * 16 + 0], 1);
});

test('路线 2：两格宽多格拱窗墙片使用两套已登记材质的三图，信息远低于上限', () => {
  const slate = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/03_material_lake_slate.json'), 'utf8'));
  const smoked = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/02_material_smoked_clay.json'), 'utf8'));
  const blueprint = parseDesign(fs.readFileSync(path.join(TOOLS, 'blueprints/lake_arch_screen.bp.json'), 'utf8'));
  assert.deepEqual(blueprint, buildArchBlueprint());
  const doc = parseDesign(fs.readFileSync(path.join(TOOLS, 'examples/05_object_lake_arch_screen.json'), 'utf8'));
  assert.deepEqual(doc, compileBlueprint(blueprint));
  assert.deepEqual(doc.textures, [slate.textures[0], smoked.textures[0]]);
  assert.deepEqual(doc.normals, [slate.normals[0], smoked.normals[0]]);
  assert.deepEqual(doc.pbrs, [slate.pbrs[0], smoked.pbrs[0]]);
  assert.equal(doc.interaction, undefined);
  const s = validateDesign(doc);
  assert.equal(s.kind, 'object');
  assert.equal(s.materialCount, 2);
  assert.equal(s.interaction, null);
  assert.deepEqual([s.grid, s.width, s.height, s.depth], [8, 2, 2, 1]);
  assert.deepEqual(s.voxels, { x: 16, y: 16, z: 8 });
  assert.equal(s.volume, 2048);
  assert.equal(s.occupiedVoxels, 1168);
  assert.equal(s.runs, 402);
  assert.ok(s.jsonChars < 9000);
  assert.ok(s.jsonChars < LIMITS.MAX_JSON_CHARS);
  assert.match(doc.why, /material_1/);
  const cells = new Uint8Array(s.volume);
  let cursor = 0;
  for (const [material, count] of doc.runs) {
    cells.fill(material, cursor, cursor + count);
    cursor += count;
  }
  const at = (x, y, z = 0) => cells[(y * 8 + z) * 16 + x];
  assert.equal(at(0, 0), 1, '最外侧墙脚应是主体青石砖');
  assert.equal(at(2, 0), 2, '紧贴门洞的左侧拱边应为烟熏陶土点缀');
  assert.equal(at(8, 0), 0, '门洞正下方地面应留空，通道贯通到地面');
  assert.equal(at(8, 11), 0, '拱洞顶部仍在 y=11 保持开口');
  assert.equal(at(8, 12), 2, '拱顶上一格应为烟熏陶土压边');
  assert.equal(at(8, 15), 2, '顶部压顶应为点缀材质');
  assert.equal(at(0, 15), 2);
  for (let z = 0; z < 8; z++) assert.equal(at(8, 0, z), 0);
});

test('蓝图维度和字符错误被明确拒绝', () => {
  const good = buildCorbelBlueprint();
  assert.throws(() => compileBlueprint({ ...good, layers: good.layers.slice(1) }), /应有 16 层/);
  const badRow = structuredClone(good);
  badRow.layers[0][0] = badRow.layers[0][0].slice(1);
  assert.throws(() => compileBlueprint(badRow), /长度应为 16/);
  const badChar = structuredClone(good);
  badChar.layers[0][0] = `x${badChar.layers[0][0].slice(1)}`;
  assert.throws(() => compileBlueprint(badChar), /字符 'x' 无效/);
  const badRef = structuredClone(good);
  badRef.layers[0][0] = `2${badRef.layers[0][0].slice(1)}`;
  assert.throws(() => compileBlueprint(badRef), /只提供 1 套材质/);
  assert.throws(() => compileBlueprint({ ...good, textures: [] }), /1–8/);
  assert.throws(() => compileBlueprint(null), /蓝图必须是/);
  const badInteraction = structuredClone(good);
  badInteraction.interaction = { message: '无效音效', sound: 'not a resource' };
  assert.throws(() => compileBlueprint(badInteraction), /资源标识/);
});
