import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import {
  PROGRAM_SCHEMA, TERMINAL_FILE, STANDARD_BLOCK_FILE,
  buildPresetArtifacts, buildTerminalProgram, validateTerminalProgram, buildStandardBlockSample,
} from '../presets/build-presets.mjs';
import { validateDesign } from '../lib/design.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const TOOLS = path.resolve(HERE, '..');
const PRESETS = path.join(TOOLS, 'presets');
const DOCS = path.resolve(TOOLS, '..', 'docs');
const readJson = (name) => JSON.parse(fs.readFileSync(path.join(PRESETS, name), 'utf8'));
const clone = (value) => JSON.parse(JSON.stringify(value));

test('preset generator emits exactly the terminal program and standard-block sample and files are in sync', () => {
  const artifacts = buildPresetArtifacts();
  assert.deepEqual([...artifacts.keys()].sort(), [STANDARD_BLOCK_FILE, TERMINAL_FILE].sort());
  for (const [file, content] of artifacts) {
    const onDisk = fs.readFileSync(path.join(PRESETS, file), 'utf8');
    assert.equal(onDisk, content, `${file} 与生成器不一致；运行 node presets/build-presets.mjs`);
    assert.ok(!onDisk.startsWith('\ufeff'), `${file} 不应带 BOM`);
    assert.ok(onDisk.endsWith('\n'), `${file} 应以换行结尾`);
    assert.doesNotThrow(() => JSON.parse(onDisk));
  }
});

test('preset generator --check succeeds without rewriting files', () => {
  const run = spawnSync(process.execPath, [path.join(PRESETS, 'build-presets.mjs'), '--check'], { encoding: 'utf8' });
  assert.equal(run.status, 0, run.stderr);
  assert.match(run.stdout, /一致：2 个程序\/预设样例文件/);
});

test('computer_terminal.json is a server-shaped aidstudio.program/1 with redstone, timer, open_ui and screens', () => {
  const doc = readJson(TERMINAL_FILE);
  const summary = validateTerminalProgram(doc);
  assert.equal(doc.schema, PROGRAM_SCHEMA);
  assert.equal(doc.id, 'computer_terminal');
  assert.equal(summary.id, 'computer_terminal');
  assert.deepEqual(summary.screens, ['main']);
  assert.equal(summary.vars, 9);
  assert.equal(summary.instructions, 61);
  assert.ok(fs.statSync(path.join(PRESETS, TERMINAL_FILE)).size < 16384, '程序 JSON 字符数须在 16384 上限内');
  const events = doc.handlers.map((handler) => handler.on);
  assert.deepEqual(events, ['use', 'redstone', 'timer', 'ui']);
  const flattened = doc.handlers.flatMap((handler) => handler.do);
  const openUi = flattened.find((ins) => ins[0] === 'act' && ins[1] === 'open_ui');
  assert.deepEqual(openUi, ['act', 'open_ui', 1], 'open_ui 声明元数必须为 1');
  assert.deepEqual(flattened.find((ins) => ins[0] === 'act' && ins[1] === 'refresh_ui'), ['act', 'refresh_ui', 0]);
  assert.ok(flattened.some((ins) => ins[0] === 'schedule' && ins[1] === 20 && ins[2] === 'heartbeat'), '应包含 20 tick 心跳定时器');
  assert.ok(flattened.some((ins) => ins[0] === 'event' && ins[1] === 'value'), 'redstone/ui 应读取事件参数 value');
  assert.ok(Object.keys(doc.screens).includes('main'));
  assert.ok(JSON.stringify(doc.screens.main).length <= 4096, '单屏序列化不得超过 4096 字符');
  const binds = doc.screens.main.controls.map((control) => control.bind).filter(Boolean);
  assert.ok(binds.length >= 4, '屏幕应有数据绑定标签');
  for (const bind of binds) assert.ok(Object.hasOwn(doc.vars, bind), `屏幕 bind=${bind} 必须引用已声明变量`);
  assert.ok(doc.screens.main.controls.some((control) => control.type === 'button' && control.action === 'ping'));
  assert.ok(doc.screens.main.controls.some((control) => control.type === 'input' && control.action === 'set_status'));
  assert.ok(Array.isArray(doc.screens.main.animations) && doc.screens.main.animations.length >= 1);
});

test('terminal program offline validator rejects unknown opcodes and undeclared variables', () => {
  const withEval = clone(buildTerminalProgram());
  withEval.handlers[0].do.push(['eval', '1']);
  assert.throws(() => validateTerminalProgram(withEval), /未知操作码/);
  const withBadAction = clone(buildTerminalProgram());
  withBadAction.handlers[0].do.push(['act', 'run_command', 0]);
  assert.throws(() => validateTerminalProgram(withBadAction), /未注册内建动作/);
  const withBadVar = clone(buildTerminalProgram());
  withBadVar.handlers[0].do.push(['load', 'missing_var']);
  assert.throws(() => validateTerminalProgram(withBadVar), /变量未声明/);
  const withBadArity = clone(buildTerminalProgram());
  withBadArity.handlers[0].do.push(['act', 'refresh_ui', 1]);
  assert.throws(() => validateTerminalProgram(withBadArity), /元数不匹配/);
});

test('terminal program offline validator rejects out-of-range jumps, delays and overlong instructions', () => {
  const badJump = clone(buildTerminalProgram());
  badJump.handlers[2].do[3] = ['jz', 999];
  assert.throws(() => validateTerminalProgram(badJump), /跳转目标越界/);
  const badDelay = clone(buildTerminalProgram());
  badDelay.handlers[0].do[7] = ['schedule', 0, 'heartbeat'];
  assert.throws(() => validateTerminalProgram(badDelay), /延迟越界/);
  const tooLong = clone(buildTerminalProgram());
  for (let i = 0; i < 260; i++) tooLong.handlers[0].do.push(['halt']);
  assert.throws(() => validateTerminalProgram(tooLong), /指令数越界/);
});

test('terminal screen validator rejects script keys, null values and over-deep nesting', () => {
  const withScript = clone(buildTerminalProgram());
  withScript.screens.main.script = 'alert(1)';
  assert.throws(() => validateTerminalProgram(withScript), /被禁止的 UI 键/);
  const withCommand = clone(buildTerminalProgram());
  withCommand.screens.main.controls[0].command = '/op @a';
  assert.throws(() => validateTerminalProgram(withCommand), /被禁止的 UI 键/);
  const withNull = clone(buildTerminalProgram());
  withNull.screens.main.controls[0].text = null;
  assert.throws(() => validateTerminalProgram(withNull), /只允许对象\/数组\/字符串/);
  let deep = { value: 'leaf' };
  for (let i = 0; i < 10; i++) deep = { nest: deep };
  const tooDeep = clone(buildTerminalProgram());
  tooDeep.screens.main.controls[0].deep = deep;
  assert.throws(() => validateTerminalProgram(tooDeep), /嵌套超过 8/);
});

test('standard-block sample is a valid standard material_5 with mandatory albedo/normal/pbr maps', () => {
  const sample = readJson(STANDARD_BLOCK_FILE);
  const summary = validateDesign(sample);
  assert.equal(summary.ok, true);
  assert.equal(summary.kind, 'material');
  assert.equal(summary.id, 'material_5');
  assert.equal(summary.slot, 5);
  assert.equal(sample.textures.length, 1);
  assert.equal(sample.normals.length, 1);
  assert.equal(sample.pbrs.length, 1);
  assert.equal(summary.variants.join(','), 'full,slab,stairs');
  assert.equal(summary.runs, 0);
  assert.match(sample.textures[0], /^[A-Za-z0-9+/]+=*$/);
  assert.ok(sample.why.length >= 8);
  assert.ok(sample.why.includes('整砖') && sample.why.includes('半砖') && sample.why.includes('楼梯'));
});

test('standard-block sample carries a finite, registered-sound simple interaction only (no program embedded)', () => {
  const sample = readJson(STANDARD_BLOCK_FILE);
  const interaction = sample.interaction;
  assert.deepEqual(Object.keys(interaction).sort(), ['message', 'pitch', 'sound', 'volume']);
  assert.equal(interaction.sound, 'minecraft:block.bell.use');
  assert.ok(interaction.message.length > 0 && interaction.message.length <= 160);
  assert.equal(interaction.volume, 0.8);
  assert.equal(interaction.pitch, 1.2);
  assert.equal(sample.program, undefined);
  assert.equal(sample.screens, undefined);
  assert.throws(() => validateDesign({ ...sample, normals: undefined }), /normals/);
  assert.throws(() => validateDesign({ ...sample, pbrs: [] }), /pbrs|等长|1–8/);
  assert.throws(() => validateDesign({ ...sample, interaction: { ...interaction, volume: Number.NaN } }), /volume/);
});

test('sample builders are deterministic and independent copies', () => {
  assert.equal(JSON.stringify(buildTerminalProgram()), JSON.stringify(buildTerminalProgram()));
  assert.equal(JSON.stringify(buildStandardBlockSample()), JSON.stringify(buildStandardBlockSample()));
  const a = buildTerminalProgram();
  const b = buildTerminalProgram();
  a.vars.power = 99;
  assert.equal(b.vars.power, 0);
});

test('documentation links the addendum and states t8/t6 integration boundaries honestly', () => {
  const readme = fs.readFileSync(path.resolve(TOOLS, '..', 'README.md'), 'utf8');
  const toolsReadme = fs.readFileSync(path.join(TOOLS, 'README.md'), 'utf8');
  const addendumPath = path.join(DOCS, 'INTERACTION_AND_BOUNDARIES_ADDENDUM.md');
  assert.ok(fs.existsSync(addendumPath), '缺少 docs/INTERACTION_AND_BOUNDARIES_ADDENDUM.md');
  const addendum = fs.readFileSync(addendumPath, 'utf8');
  for (const text of [readme, toolsReadme]) {
    assert.match(text, /INTERACTION_AND_BOUNDARIES_ADDENDUM\.md/);
    assert.match(text, /presets\//);
  }
  for (const needle of ['aidstudio.program/1', 'open_ui', 'ClientDesignStore', 't8', 't6', '尚未接入', '规划', '未完成验收']) {
    assert.ok(addendum.includes(needle), `addendum 应说明 ${needle}`);
  }
  assert.doesNotMatch(readme, /交互目前只有简单声明式消息与音效/, 'README 不应再声称交互只有简单消息/音效');
});
