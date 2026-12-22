import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { decodePngRgba } from '../lib/png.mjs';
import { parseDesign, validateDesign, formatDefineCommand } from '../lib/design.mjs';

const TOOLS = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CLI = path.join(TOOLS, 'aidstudio-design.mjs');
const EXAMPLE_MATERIAL = path.join(TOOLS, 'examples/02_material_smoked_clay.json');
const EXAMPLE_OBJECT = path.join(TOOLS, 'examples/04_object_clay_corbel.json');
const WHY = '已核对原版砖类三态缺少目标低饱和色，先新增单一材质套系。';

function run(args, options = {}) {
  return spawnSync(process.execPath, [CLI, ...args], { encoding: 'utf8', ...options });
}

function tempDir(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'aidstudio-tools-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

test('help / guide / presets 可离线使用', () => {
  const help = run(['help']);
  assert.equal(help.status, 0);
  for (const word of ['material', 'object', 'command', 'definefile', '--bridge', '不联网', 'albedo', 'normal', 'pbr']) assert.ok(help.stdout.includes(word), word);
  const guide = run(['guide']);
  assert.equal(guide.status, 0);
  assert.match(guide.stdout, /复用已有标准方块/);
  assert.match(guide.stdout, /整砖\/半砖\/楼梯/);
  assert.match(guide.stdout, /256 字符/);
  assert.match(guide.stdout, /三张 16×16 PNG 必选/);
  assert.match(guide.stdout, /R=AO、G=粗糙度、B=金属度、A=自发光/);
  const presets = JSON.parse(run(['presets']).stdout);
  assert.equal(presets.lowSaturationCeiling, 0.30);
  assert.equal(Object.keys(presets.presets).length, 4);
  const noArgs = run([]);
  assert.equal(noArgs.status, 0);
  assert.ok(noArgs.stdout.startsWith('AidStudio 设计助手'));
});

test('brick 默认打印 albedo/normal/pbr 三图；--out-dir 与单图 --out 写真实 PNG', (t) => {
  const dir = tempDir(t);
  const printed = run(['brick', '--preset', 'lake-slate', '--seed', '23']);
  assert.equal(printed.status, 0, printed.stderr);
  const data = JSON.parse(printed.stdout);
  assert.equal(data.width, 16);
  assert.equal(data.height, 16);
  assert.equal(data.pngBase64, undefined);
  assert.deepEqual(Object.keys(data.maps), ['albedo', 'normal', 'pbr']);
  for (const map of ['albedo', 'normal', 'pbr']) {
    const entry = data.maps[map];
    assert.equal(entry.width, 16);
    assert.equal(entry.height, 16);
    assert.equal(entry.pngBytes, Buffer.from(entry.pngBase64, 'base64').length);
    assert.ok(entry.pngBytes <= 4096);
    assert.equal(decodePngRgba(Buffer.from(entry.pngBase64, 'base64')).width, 16);
  }
  const singlePrinted = JSON.parse(run(['brick', '--preset', 'lake-slate', '--seed', '23', '--map', 'normal']).stdout);
  assert.equal(singlePrinted.map, 'normal');
  assert.equal(singlePrinted.pngBase64, data.maps.normal.pngBase64);
  const outDir = path.join(dir, 'maps');
  const dirWritten = run(['brick', '--preset', 'lake-slate', '--seed', '23', '--out-dir', outDir]);
  assert.equal(dirWritten.status, 0, dirWritten.stderr);
  const dirSummary = JSON.parse(dirWritten.stdout);
  assert.equal(dirSummary.ok, true);
  for (const map of ['albedo', 'normal', 'pbr']) {
    assert.deepEqual(fs.readFileSync(path.join(outDir, `${map}.png`)), Buffer.from(data.maps[map].pngBase64, 'base64'));
  }
  const out = path.join(dir, 'nested', 'swatch.png');
  const written = run(['brick', '--preset', 'lake-slate', '--seed', '23', '--map', 'albedo', '--out', out]);
  assert.equal(written.status, 0, written.stderr);
  const summary = JSON.parse(written.stdout);
  assert.equal(summary.ok, true);
  assert.equal(summary.map, 'albedo');
  assert.equal(summary.pngBase64, undefined);
  assert.deepEqual(fs.readFileSync(out), Buffer.from(data.maps.albedo.pngBase64, 'base64'));
  assert.equal(run(['brick', '--out', path.join(dir, 'ambiguous.png')]).status, 2);
  assert.equal(run(['brick', '--map', 'height']).status, 2);
});

test('material 生成含三图与可选 interaction 的无 BOM JSON；stdout 即紧凑设计', (t) => {
  const dir = tempDir(t);
  const out = path.join(dir, 'material.json');
  const made = run(['material', '--slot', '3', '--label', '测试灰砖', '--why', WHY, '--preset', 'ash-moss', '--out', out]);
  assert.equal(made.status, 0, made.stderr);
  const summary = JSON.parse(made.stdout);
  assert.equal(summary.ok, true);
  assert.equal(summary.id, 'material_3');
  assert.equal(summary.kind, 'material');
  assert.equal(summary.materialCount, 1);
  for (const layer of ['textures', 'normals', 'pbrs']) {
    assert.equal(summary[layer].length, 1);
    assert.ok(summary[layer][0].pngBytes > 0 && summary[layer][0].pngBytes <= 4096);
    assert.equal(summary[layer][0].width, 16);
  }
  assert.equal(summary.interaction, null);
  const raw = fs.readFileSync(out);
  assert.notEqual(raw[0], 0xef);
  assert.ok(raw.toString('utf8').endsWith('\n'));
  const doc = parseDesign(raw.toString('utf8'));
  assert.equal(validateDesign(doc).slot, 3);
  assert.equal(doc.why, WHY);
  assert.equal(doc.interaction, undefined);

  const piped = run([
    'material', '--slot', '4', '--label', '通道烟熏陶土', '--why', WHY, '--saturation', '0.18',
    '--message', '轻触灰砖', '--sound', 'minecraft:block.bell.use', '--volume', '0.8', '--pitch', '1.1',
  ]);
  assert.equal(piped.status, 0, piped.stderr);
  const pipedDoc = JSON.parse(piped.stdout);
  assert.equal(pipedDoc.id, 'material_4');
  assert.deepEqual(pipedDoc.interaction, { message: '轻触灰砖', sound: 'minecraft:block.bell.use', volume: 0.8, pitch: 1.1 });
  assert.equal(piped.stdout.trim().includes('\n'), false);

  const withInteraction = path.join(dir, 'interaction.json');
  const interacted = run([
    'material', '--slot', '5', '--label', '有声灰砖', '--why', WHY,
    '--message', '轻触灰砖', '--sound', 'minecraft:block.note_block.bell', '--out', withInteraction,
  ]);
  assert.equal(interacted.status, 0, interacted.stderr);
  assert.deepEqual(JSON.parse(interacted.stdout).interaction, { message: '轻触灰砖', sound: 'minecraft:block.note_block.bell', volume: 1, pitch: 1 });
});

test('参数、范围与理由长度错误返回非零退出码', () => {
  const tooShort = run(['material', '--slot', '0', '--label', 'a', '--why', '太短']);
  assert.equal(tooShort.status, 1);
  assert.match(tooShort.stderr, /why 至少 8/);
  const bright = run(['brick', '--preset', 'smoked-clay', '--saturation', '0.8']);
  assert.equal(bright.status, 1);
  assert.match(bright.stderr, /低饱和|之间|0\.30/);
  const unknownFlag = run(['brick', '--nope']);
  assert.equal(unknownFlag.status, 2);
  const unknownCommand = run(['frobnicate']);
  assert.equal(unknownCommand.status, 2);
  assert.match(unknownCommand.stderr, /未知子命令/);
  const badSlot = run(['material', '--slot', '64', '--label', 'a', '--why', WHY]);
  assert.equal(badSlot.status, 1);
  assert.equal(run(['brick', '--roughness', '2']).status, 1);
  const badVolume = run(['material', '--slot', '0', '--label', 'a', '--why', WHY, '--message', 'hi', '--volume', '0.01']);
  assert.equal(badVolume.status, 1);
  assert.match(badVolume.stderr, /volume/);
  const badSound = run(['material', '--slot', '0', '--label', 'a', '--why', WHY, '--sound', 'Not A Sound']);
  assert.equal(badSound.status, 1);
  assert.match(badSound.stderr, /资源标识/);
});

test('object 编译蓝图，validate/inspect 对样例返回一致摘要', () => {
  const compiled = run(['object', '--blueprint', path.join(TOOLS, 'blueprints/clay_corbel.bp.json')]);
  assert.equal(compiled.status, 0, compiled.stderr);
  assert.equal(compiled.stdout, fs.readFileSync(EXAMPLE_OBJECT, 'utf8'));
  const validated = run(['validate', EXAMPLE_OBJECT]);
  assert.equal(validated.status, 0, validated.stderr);
  const inspected = run(['inspect', EXAMPLE_OBJECT]);
  assert.equal(inspected.status, 0, inspected.stderr);
  const a = JSON.parse(validated.stdout);
  const b = JSON.parse(inspected.stdout);
  assert.deepEqual(a, b);
  assert.equal(a.ok, true);
  assert.equal(a.kind, 'object');
  assert.equal(a.runs, 29);
  assert.equal(a.materialCount, 1);
  assert.equal(a.normals.length, 1);
  assert.equal(a.pbrs.length, 1);
  assert.equal(a.interaction.message, '轻触烟熏陶土托臂');
  assert.equal(a.jsonChars, fs.readFileSync(EXAMPLE_OBJECT, 'utf8').trim().length);
  const broken = run(['validate', path.join(TOOLS, 'examples/01_reuse_vanilla.plan.json')]);
  assert.equal(broken.status, 1);
  assert.match(broken.stderr, /无效设计/);
});

test('validate 捕获被篡改的 runs', (t) => {
  const dir = tempDir(t);
  const doc = parseDesign(fs.readFileSync(EXAMPLE_OBJECT, 'utf8'));
  doc.runs[0][1] += 1;
  const bad = path.join(dir, 'bad.json');
  fs.writeFileSync(bad, JSON.stringify(doc), 'utf8');
  const result = run(['validate', bad]);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /无效设计.*4096/);
  assert.equal(run(['validate', path.join(dir, 'missing.json')]).status, 1);
  const legacy = parseDesign(fs.readFileSync(EXAMPLE_MATERIAL, 'utf8'));
  delete legacy.pbrs;
  const legacyFile = path.join(dir, 'legacy.json');
  fs.writeFileSync(legacyFile, JSON.stringify(legacy), 'utf8');
  const legacyResult = run(['validate', legacyFile]);
  assert.equal(legacyResult.status, 1);
  assert.match(legacyResult.stderr, /pbrs/);
});

test('command 只打印完整 define 命令；definefile 只打印引用命令', () => {
  const doc = parseDesign(fs.readFileSync(EXAMPLE_MATERIAL, 'utf8'));
  const result = run(['command', EXAMPLE_MATERIAL]);
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout, `${formatDefineCommand(doc)}\n`);
  assert.equal(result.stdout.endsWith('\n'), true);
  assert.equal(result.stdout.trim().split('\n').length, 1);
  assert.ok(result.stdout.length > 256, '贴图后的 define 命令超过玩家聊天栏上限，需要控制台通道');
  const fileCmd = run(['command', EXAMPLE_MATERIAL, '--form', 'definefile']);
  assert.equal(fileCmd.status, 0, fileCmd.stderr);
  assert.equal(fileCmd.stdout, '/aidstudio definefile material_0\n');
  const custom = run(['command', EXAMPLE_OBJECT, '--form', 'definefile', '--name', 'corbel.v2']);
  assert.equal(custom.stdout, '/aidstudio definefile corbel.v2\n');
  assert.equal(run(['command', EXAMPLE_OBJECT, '--form', 'definefile', '--name', 'bad name']).status, 1);
  assert.equal(run(['command', EXAMPLE_OBJECT, '--bridge-arg', 'x']).status, 2);
});

test('command --bridge 仅把命令经 stdin 交给本地包装程序', () => {
  const fixture = path.join(TOOLS, 'test/fixtures/echo-bridge.mjs');
  const doc = parseDesign(fs.readFileSync(EXAMPLE_OBJECT, 'utf8'));
  const expected = formatDefineCommand(doc);
  const result = run(['command', EXAMPLE_OBJECT, '--bridge', process.execPath, '--bridge-arg', fixture]);
  assert.equal(result.status, 0, result.stderr);
  const echo = JSON.parse(result.stdout.trim());
  assert.equal(echo.prefixOk, true);
  assert.equal(echo.newlineTerminated, true);
  assert.equal(echo.characters, expected.length);
  assert.equal(echo.jsonId, 'clay_corbel');
  assert.equal(echo.jsonChars, JSON.stringify(doc).length);
  assert.equal(echo.argCount, 0);

  const reject = path.join(TOOLS, 'test/fixtures/reject-bridge.mjs');
  const failed = run(['command', EXAMPLE_OBJECT, '--bridge', process.execPath, '--bridge-arg', reject]);
  assert.equal(failed.status, 7);
  assert.match(failed.stderr, /fixture-bridge-rejected/);
  const missing = run(['command', EXAMPLE_OBJECT, '--bridge', path.join(TOOLS, 'no-such-bridge.exe')]);
  assert.equal(missing.status, 1);
  assert.match(missing.stderr, /无法启动桥接程序/);
});
