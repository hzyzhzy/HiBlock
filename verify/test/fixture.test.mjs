import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  VERIFY_ROOT, PROJECT_ROOT, prepareFixture, readFixture, validateFixtureOffline, evaluateFixture,
  evaluateTranscript, buildAssertions, summarizeReport, assertSafeInstanceDir, FIXTURE_SCHEMA, TRANSCRIPT_SCHEMA,
} from '../lib/fixture.mjs';
import {
  encodeRconPacket, decodeRconPacket, assertLoopback, RCON_PACKET_TYPE, RconClient,
} from '../lib/rcon.mjs';

function tempInstance(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'aidstudio-fullchain-test-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  return path.join(root, 'instance');
}

function satisfy(step) {
  const expect = step.expect ?? {};
  let reply = (expect.includes ?? []).join('\n');
  for (const pattern of expect.regex ?? []) {
    if (pattern.includes('Changed the block')) reply += '\nChanged the block at 63 10 64';
    else if (pattern.includes('Saved the game')) reply += '\nSaved the game';
    else reply += `\n${pattern}`;
  }
  return reply.trim();
}

test('RCON 线格式：UTF-8 包往返、长度/尾随 NUL 与安全回环限制', () => {
  const packet = encodeRconPacket(7, RCON_PACKET_TYPE.COMMAND, 'aidstudio state 64 10 64');
  assert.equal(packet.readInt32LE(0), packet.length - 4);
  assert.equal(packet.readInt32LE(4), 7);
  assert.equal(packet.readInt32LE(8), RCON_PACKET_TYPE.COMMAND);
  const decoded = decodeRconPacket(packet);
  assert.equal(decoded.id, 7);
  assert.equal(decoded.type, 2);
  assert.equal(decoded.body, 'aidstudio state 64 10 64');
  assert.equal(decoded.consumed, packet.length);
  const chinese = decodeRconPacket(encodeRconPacket(2, RCON_PACKET_TYPE.RESPONSE, '已保存高清源 material_0 r1\n多行'));
  assert.equal(chinese.body, '已保存高清源 material_0 r1\n多行');
  assert.throws(() => decodeRconPacket(Buffer.alloc(10)), /过短/);
  const bad = Buffer.alloc(16);
  bad.writeInt32LE(1000, 0);
  assert.throws(() => decodeRconPacket(bad), /长度非法/);
  for (const host of ['127.0.0.1', 'localhost', '::1', 'LOCALHOST']) assert.doesNotThrow(() => assertLoopback(host));
  for (const host of ['example.com', '203.0.113.10', '10.0.0.5', 'frp-fit.com', '0.0.0.0', '']) assert.throws(() => assertLoopback(host), /安全限制/);
  assert.throws(() => new RconClient({ host: '203.0.113.10', port: 25565, password: 'x' }), /安全限制/);
  assert.throws(() => new RconClient({ host: '127.0.0.1', port: 0, password: 'x' }), /端口/);
});

test('隔离实例目录安全护栏：拒绝源码根、原 run/、根目录与真实 .minecraft', () => {
  for (const bad of ['/', path.join(PROJECT_ROOT, 'run'), PROJECT_ROOT, VERIFY_ROOT, path.join(os.homedir(), '.minecraft', 'saves', 'x')]) {
    assert.throws(() => assertSafeInstanceDir(bad), /拒绝/);
  }
  const okDir = path.join(os.tmpdir(), 'aidstudio-isolated-ok');
  assert.equal(assertSafeInstanceDir(okDir), path.resolve(okDir));
});

test('prepare 生成可校验隔离夹具：三图 HD 变体、程序屏幕、命令阶段与回环 server.properties', (t) => {
  const instanceDir = tempInstance(t);
  const fixture = prepareFixture({ instanceDir, serverPort: 26617, rconPort: 26616, rconPassword: 'local_test_only_pw' });
  assert.equal(fixture.schema, FIXTURE_SCHEMA);
  assert.equal(fixture.host, '127.0.0.1');
  assert.equal(fixture.isolated, true);
  assert.equal(fixture.serverPort, 26617);
  assert.equal(fixture.rconPort, 26616);
  assert.equal(fixture.safety.loopbackOnly, true);
  assert.equal(fixture.hd.totalFiles, 24);
  assert.equal(fixture.hd.sets.length, 8);
  assert.equal(fixture.hd.totalEstimatedVramBytes, 22069248);
  assert.ok(fixture.hd.totalBytes < 8 * 1024 * 1024);
  assert.deepEqual(fixture.commandCounts, { cleanup: 17, main: 27, total: 44 });

  const { dir, fixture: again } = readFixture(instanceDir);
  assert.equal(dir, path.resolve(instanceDir));
  assert.equal(again.rconPassword, 'local_test_only_pw');
  assert.equal(again.host, '127.0.0.1');

  const checked = validateFixtureOffline(instanceDir);
  assert.equal(checked.ok, true, JSON.stringify(checked.problems));
  assert.equal(checked.hdChecked, 36);
  assert.equal(checked.programChars, 2932);
  assert.equal(checked.screenChars, 1454);
  assert.ok(checked.programChars < 16384);
  assert.ok(checked.screenChars < 4096);

  const program = JSON.parse(fs.readFileSync(path.join(instanceDir, 'artifacts', 'programs', 'hd_showcase.json'), 'utf8'));
  assert.equal(program.schema, 'aidstudio.program/1');
  assert.equal(program.id, 'hd_showcase');
  assert.equal(program.handlers.length, 4);
  assert.deepEqual(program.handlers.map((h) => h.on), ['use', 'redstone', 'timer', 'ui']);
  const images = program.screens.main.controls.filter((c) => c.type === 'image').map((c) => c.image);
  assert.deepEqual(images, ['hd:material_0', 'hd:hd_showcase#ui']);
  assert.ok(program.screens.main.controls.some((c) => c.type === 'button' && c.action === 'ping'));
  assert.ok(program.screens.main.controls.some((c) => c.type === 'input' && c.action === 'set_status'));

  const commands = JSON.parse(fs.readFileSync(path.join(instanceDir, 'artifacts', 'rcon-commands.json'), 'utf8'));
  const main = commands.commands.main;
  const hdputs = main.filter((c) => c.command.startsWith('aidstudio hdput '));
  assert.equal(hdputs.length, 5);
  assert.ok(hdputs.some((c) => c.command.includes('hd_lake-slate_albedo_1024.png hd_lake-slate_normal_512.png hd_lake-slate_pbr_256.png')));
  for (const key of ['material_0', 'lake_arch_screen#0', 'lake_arch_screen#1', 'hd_showcase#ui', 'hd_64_probe']) {
    assert.ok(hdputs.some((c) => c.command.startsWith(`aidstudio hdput ${key} `)), key);
  }
  for (const prefix of ['aidstudio define ', 'aidstudio place ', 'aidstudio bind ', 'aidstudio program ']) {
    assert.ok(main.some((c) => c.command.startsWith(prefix)), prefix);
  }
  assert.ok(main.some((c) => c.command === 'aidstudio definefile material_0'));
  assert.ok(main.some((c) => c.command === 'aidstudio definefile lake_arch_screen'));
  assert.ok(main.some((c) => c.command === 'aidstudio programfile hd_showcase'));
  for (const step of commands.commands.all) assert.ok(Buffer.byteLength(step.command, 'utf8') <= 1400, `${step.id} RCON command too long`);
  const inlineDefine = main.find((c) => c.id === 'define_inline_probe');
  assert.equal(inlineDefine.command.startsWith('aidstudio define {'), true);
  assert.ok(fs.existsSync(path.join(instanceDir, 'artifacts', 'designs', 'inline_probe_material_15.json')));
  assert.ok(fs.existsSync(path.join(instanceDir, 'artifacts', 'programs', 'inline_probe.json')));
  assert.ok(main.some((c) => c.id === 'state_full_redstone_settled' && c.type === 'poll'));
  for (const step of commands.commands.cleanup) {
    assert.equal(step.allowFailure, true);
    assert.equal(step.expect, undefined);
  }
  for (const step of main) assert.ok(step.expect && (step.expect.includes || step.expect.regex), step.id);
  // 所有 hdput 文件必须是 hd/ 根下已存在的纯文件名。
  const hdDir = path.join(instanceDir, 'server-run', 'world', 'aidstudio', 'hd');
  for (const step of hdputs) {
    const files = step.command.split(/\s+/).slice(3);
    assert.equal(files.length, 3);
    for (const file of files) {
      assert.match(file, /^[A-Za-z0-9_.-]{1,64}\.png$/);
      assert.ok(fs.existsSync(path.join(hdDir, file)), file);
    }
  }
  const props = fs.readFileSync(path.join(instanceDir, 'server-run', 'server.properties'), 'utf8');
  assert.match(props, /^server-ip=127\.0\.0\.1$/m);
  assert.match(props, /^online-mode=false$/m);
  assert.match(props, /^enable-rcon=true$/m);
  assert.match(props, /^rcon\.port=26616$/m);
  assert.match(props, /^server-port=26617$/m);
  assert.doesNotMatch(props, /^server-ip=0\.0\.0\.0$/m);
  assert.ok(fs.existsSync(path.join(instanceDir, 'server-run', 'eula.txt')));
  assert.ok(fs.existsSync(path.join(instanceDir, 'client-run', 'options.txt')));
  assert.ok(fs.existsSync(path.join(instanceDir, 'server-run', 'world', 'aidstudio', 'programs', 'hd_showcase.json')));
  assert.ok(fs.existsSync(path.join(instanceDir, 'server-run', 'world', 'aidstudio', 'designs', 'material_0.json')));
  assert.ok(fs.existsSync(path.join(instanceDir, 'server-run', 'world', 'aidstudio', 'designs', 'lake_arch_screen.json')));
  // 再次 prepare 不要求旧世界为空（幂等覆盖生成物）。
  const againPrepared = prepareFixture({ instanceDir, serverPort: 26617, rconPort: 26616, rconPassword: 'local_test_only_pw' });
  assert.equal(againPrepared.hd.totalFiles, 24);
});

test('离线 transcript/log 断言：通过、缺少步骤、期望不符、禁止错误词与日志规则', (t) => {
  const instanceDir = tempInstance(t);
  prepareFixture({ instanceDir, serverPort: 26617, rconPort: 26616, rconPassword: 'local_test_only_pw' });
  const commands = JSON.parse(fs.readFileSync(path.join(instanceDir, 'artifacts', 'rcon-commands.json'), 'utf8')).commands;
  const transcript = {
    schema: TRANSCRIPT_SCHEMA, host: '127.0.0.1', port: 26616, startedAt: new Date().toISOString(), finishedAt: new Date().toISOString(),
    results: commands.all.map((step) => ({
      id: step.id, phase: step.phase, type: step.type ?? 'exec', command: step.command,
      allowFailure: Boolean(step.allowFailure), status: 'ok', attempts: 1, response: step.allowFailure ? '' : satisfy(step), durationMs: 1,
    })),
  };
  const transcriptPath = path.join(instanceDir, 'logs', 'rcon-transcript.json');
  fs.mkdirSync(path.dirname(transcriptPath), { recursive: true });
  fs.writeFileSync(transcriptPath, JSON.stringify(transcript));
  const latest = path.join(instanceDir, 'server-run', 'logs', 'latest.log');
  fs.mkdirSync(path.dirname(latest), { recursive: true });
  fs.writeFileSync(latest, '[Server thread/INFO]: Done (1.234s)! For help, type "help"\n', 'utf8');
  const report = evaluateFixture({ instanceDir });
  assert.equal(report.ok, true, JSON.stringify(report.rcon.failures));
  assert.equal(report.rcon.total, 27);
  assert.equal(report.rcon.passed, 27);
  assert.equal(report.logs.find((l) => l.id === 'server-log').ok, true);
  assert.equal(report.logs.find((l) => l.id === 'client-log').skipped, true);
  assert.deepEqual(summarizeReport(report), { ok: true, rconPassed: 27, rconTotal: 27, rconFailed: 0, logFailures: [], skippedLogs: ['client-log'] });

  const broken = structuredClone(transcript);
  broken.results.find((r) => r.id === 'hdlist_after_upload').response = '尚无高清源';
  assert.equal(evaluateTranscript(commands, broken, buildAssertions()).ok, false);
  const missing = structuredClone(transcript);
  missing.results = missing.results.filter((r) => r.id !== 'bind_full');
  const missingEval = evaluateTranscript(commands, missing, buildAssertions());
  assert.equal(missingEval.failures[0].reason, 'missing-result');
  const forbidden = structuredClone(transcript);
  forbidden.results.find((r) => r.id === 'define_material_0').response += ' 定义失败：x';
  assert.ok(evaluateTranscript(commands, forbidden, buildAssertions()).failures.some((f) => f.reason.startsWith('forbidden:')));

  fs.writeFileSync(transcriptPath, JSON.stringify(broken));
  assert.equal(evaluateFixture({ instanceDir }).ok, false);
  fs.writeFileSync(transcriptPath, JSON.stringify(transcript));
  fs.writeFileSync(latest, '[Server thread/WARN]: aidstudio 程序 hd_showcase 事件 redstone 已中止：boom\n', 'utf8');
  const logFailed = evaluateFixture({ instanceDir });
  assert.equal(logFailed.ok, false);
  assert.equal(logFailed.logs.find((l) => l.id === 'server-log').failures.some((f) => f.kind === 'matched-negative'), true);
  fs.writeFileSync(latest, '[Server thread/INFO]: Done (1.234s)! For help, type "help"\n', 'utf8');
  const clientLog = path.join(instanceDir, 'logs', 'manual-client.log');
  fs.writeFileSync(clientLog, '[WARN] aidstudio 高清图片着色器不可用\n', 'utf8');
  const clientChecked = evaluateFixture({ instanceDir, clientLog });
  assert.equal(clientChecked.ok, false);
  assert.ok(clientChecked.logs.find((l) => l.id === 'client-log').failures.some((f) => f.name === 'no-hd-shader-unavailable'));
  const clientOk = [
    '[main/INFO] [aidstudio/]: [aidstudio][hd-block] unified shader ready program=7',
    '[main/INFO] [aidstudio/]: [aidstudio][hd-block] HD active key=material_0 rev=1 gen=2',
    '[main/INFO] [aidstudio/]: [aidstudio][hd-block] HD active key=lake_arch_screen#0 rev=1 gen=3',
    '[main/INFO] [aidstudio/]: [aidstudio][hd-block] HD active key=lake_arch_screen#1 rev=1 gen=4',
    '',
  ].join('\n');
  fs.writeFileSync(clientLog, clientOk, 'utf8');
  assert.equal(evaluateFixture({ instanceDir, clientLog }).ok, true);
  fs.writeFileSync(clientLog, '[WARN] aidstudio 高清图片着色器不可用\n', 'utf8');
  assert.equal(evaluateFixture({ instanceDir, clientLog }).ok, false);
  fs.writeFileSync(clientLog, clientOk, 'utf8');
  const evil = structuredClone(transcript);
  evil.host = '203.0.113.10';
  fs.writeFileSync(transcriptPath, JSON.stringify(evil));
  assert.throws(() => evaluateFixture({ instanceDir }), /不是回环测试实例/);
});
