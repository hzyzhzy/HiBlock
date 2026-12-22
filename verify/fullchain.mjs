#!/usr/bin/env node
import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawn, spawnSync } from 'node:child_process';
import { parseArgs } from 'node:util';
import {
  VERIFY_ROOT, PROJECT_ROOT, DEFAULT_INSTANCE_DIR, DEFAULT_SERVER_PORT, DEFAULT_RCON_PORT, DEFAULT_RCON_PASSWORD,
  REPORT_SCHEMA, prepareFixture, readFixture, validateFixtureOffline, evaluateFixture, summarizeReport,
  restoreWorldAssets,
} from './lib/fixture.mjs';
import { waitForRcon, sleep } from './lib/rcon.mjs';

const HELP = `AidStudio 隔离 Forge/高清/界面全链路验证夹具（默认只写 verify/out 或显式 --instance，不连接公网）

用法：
  node verify/fullchain.mjs prepare [--instance DIR] [--server-port ${DEFAULT_SERVER_PORT}] [--rcon-port ${DEFAULT_RCON_PORT}]
                                    [--rcon-password LOCAL_TEST_PASSWORD]
      生成隔离测试实例目录：server-run/、client-run/、artifacts/、HD 源 PNG（两预设×64/256/512/1024
      共24张+manifest）、designs、hd_showcase 程序/屏幕、RCON 命令序列与断言。
      全部绑定 127.0.0.1，绝不修改真实 .minecraft、项目原 run/ 或联机服。
  node verify/fullchain.mjs check [--instance DIR]
      离线校验夹具：manifest/PNG 解码、设计与程序结构、命令序列阶段、回环配置、显存估算。
  node verify/fullchain.mjs commands [--instance DIR] [--json]
      查看生成的命令序列（清理步骤 + 已断言主步骤）。
  node verify/fullchain.mjs serve [--instance DIR] [--timeout-ms 240000] [--probe-only]
                                 [--keep-world] [--hold] [--verbose]
      将本项目只读复制到 ASCII 临时目录（复用全局 Gradle 缓存）并把临时项目的 run/ 链接到隔离 server-run，
      启动本地 Forge dev 服务端（不改写项目原 run/、不读真实 .minecraft），
      等本地 RCON 就绪后顺序执行 hdput/define/place/program/bind 等断言步骤，保存 rcon 记录与报告，
      最后 rcon stop 优雅退出。只连接 127.0.0.1；不启动客户端、不接触真实 .minecraft/联机服。
      --probe-only 只验证隔离服务端能否启动并退出；--keep-world 保留已有隔离世界（默认删掉重建）。
      --hold 在执行完 RCON 断言后保持服务端运行供真实客户端人工连接，Ctrl+C 或创建
      <instance>/logs/STOP_SERVER 优雅停止（日志/报告仍写到隔离实例）。
  node verify/fullchain.mjs client [--instance DIR] [--launch] [--verbose]
      为真实 GPU 客户端验收准备临时项目副本，把 run/ 链接到隔离 client-run，并打印启动命令；
      --launch 才会真正启动 runClient（需要本机桌面/GPU，人工完成 docs 中验收清单）。
  node verify/fullchain.mjs assert [--instance DIR] [--transcript FILE] [--client-log FILE]
      离线复核既有 RCON 记录与服务端日志；若提供真实 GPU 客户端日志则附带检查客户端错误模式。

真实客户端需人工按 docs/FULLCHAIN_TESTING.md 启动 runClient 于隔离 client-run 并连接 127.0.0.1；
本脚本不会自动打开 GPU 客户端，也不会产出“人工已验收”的结论。
`;

function fail(message) {
  throw new Error(message);
}

function parseFlags(args, options) {
  try {
    return parseArgs({ args, options, allowPositionals: true, strict: true });
  } catch (error) {
    throw new Error(error.message);
  }
}

function writeJson(file, value) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, `${JSON.stringify(value, null, 2)}\n`, 'utf8');
}

function tail(text, maxChars = 4000) {
  return text.length > maxChars ? text.slice(text.length - maxChars) : text;
}

function portIsFree(port) {
  return new Promise((resolve) => {
    const probe = net.createServer();
    probe.once('error', () => resolve(false));
    probe.listen({ port, host: '127.0.0.1', exclusive: true }, () => probe.close(() => resolve(true)));
  });
}

function locateJava() {
  const candidates = [
    process.env.AIDSTUDIO_JAVA_EXE,
    process.platform === 'win32' ? 'C:/mcdev/jdk-17.0.2/bin/java.exe' : null,
    process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : null,
    process.platform === 'win32' ? 'C:/Program Files/Java/jdk-17/bin/java.exe' : null,
  ].filter(Boolean);
  for (const candidate of candidates) if (fs.existsSync(candidate)) return candidate;
  fail(`找不到 JDK 17 的 java（尝试过 ${candidates.join('、') || '无'}）；请设置 AIDSTUDIO_JAVA_EXE 或 JAVA_HOME`);
}

function locateGradleEnv() {
  const sourceJar = path.join(PROJECT_ROOT, 'gradle', 'wrapper', 'gradle-wrapper.jar');
  const sourceProps = path.join(PROJECT_ROOT, 'gradle', 'wrapper', 'gradle-wrapper.properties');
  if (!fs.existsSync(sourceJar) || !fs.existsSync(sourceProps)) fail(`缺少 Gradle wrapper 文件：${sourceJar}`);
  // Windows 上 JDK 的 -classpath 对含中文/空格的工程路径可能找不到主类；将 wrapper 两文件复制到 ASCII 临时目录。
  const wrapperDir = path.join(os.tmpdir(), 'aidstudio-verify-gradle-wrapper');
  fs.mkdirSync(wrapperDir, { recursive: true });
  const wrapperJar = path.join(wrapperDir, 'gradle-wrapper.jar');
  const wrapperProps = path.join(wrapperDir, 'gradle-wrapper.properties');
  fs.copyFileSync(sourceJar, wrapperJar);
  fs.copyFileSync(sourceProps, wrapperProps);
  const javaExe = locateJava();
  const gradleUserHome = process.env.AIDSTUDIO_GRADLE_USER_HOME || process.env.GRADLE_USER_HOME || path.join(os.homedir(), '.gradle');
  if (!fs.existsSync(gradleUserHome)) fail(`Gradle 缓存目录不存在：${gradleUserHome}`);
  return { javaExe, gradleUserHome, wrapperJar, wrapperDir, javaHome: path.dirname(path.dirname(javaExe)) };
}

function prepareIsolatedProject(instanceDir, runTarget, role) {
  const digest = crypto.createHash('sha1').update(`${path.resolve(instanceDir)}|${role}`).digest('hex').slice(0, 10);
  const dest = path.join(os.tmpdir(), `aidstudio-verify-project-${digest}`);
  const expectedPrefix = path.join(os.tmpdir(), 'aidstudio-verify-project-');
  if (!dest.startsWith(expectedPrefix)) fail('临时隔离项目路径异常，拒绝清理');
  if (fs.existsSync(dest)) fs.rmSync(dest, { recursive: true, force: true });
  fs.mkdirSync(path.join(dest, 'gradle', 'wrapper'), { recursive: true });
  fs.mkdirSync(path.join(dest, 'src'), { recursive: true });
  for (const file of ['build.gradle', 'settings.gradle', 'gradle.properties']) {
    fs.copyFileSync(path.join(PROJECT_ROOT, file), path.join(dest, file));
  }
  for (const file of ['gradle-wrapper.jar', 'gradle-wrapper.properties']) {
    fs.copyFileSync(path.join(PROJECT_ROOT, 'gradle', 'wrapper', file), path.join(dest, 'gradle', 'wrapper', file));
  }
  fs.cpSync(path.join(PROJECT_ROOT, 'src', 'main'), path.join(dest, 'src', 'main'), { recursive: true });
  if (fs.existsSync(path.join(PROJECT_ROOT, 'src', 'generated'))) {
    fs.cpSync(path.join(PROJECT_ROOT, 'src', 'generated'), path.join(dest, 'src', 'generated'), { recursive: true });
  }
  // build.gradle references src/verify/java for compileTestJava; runServer/runClient do not compile tests, but keep the dir present.
  fs.mkdirSync(path.join(dest, 'src', 'verify', 'java'), { recursive: true });
  fs.symlinkSync(path.resolve(runTarget), path.join(dest, 'run'), process.platform === 'win32' ? 'junction' : 'dir');
  return dest;
}

function matchesExpect(expect, response) {
  if (!expect) return true;
  const out = String(response ?? '').replace(/\r\n/g, '\n');
  for (const needle of expect.includes ?? []) if (!out.includes(needle)) return false;
  for (const pattern of expect.regex ?? []) if (!new RegExp(pattern).test(out)) return false;
  for (const needle of expect.notIncludes ?? []) if (out.includes(needle)) return false;
  return true;
}

async function executeStep(rcon, step) {
  const started = Date.now();
  if (step.type === 'poll') {
    const attempts = step.pollAttempts ?? 30;
    let response = '';
    for (let attempt = 1; attempt <= attempts; attempt++) {
      try {
        response = await rcon.send(step.command);
      } catch (error) {
        return { id: step.id, phase: step.phase, type: step.type, command: step.command, allowFailure: Boolean(step.allowFailure), status: 'error', attempts: attempt, response: `RCON_ERROR: ${error.message}`, durationMs: Date.now() - started };
      }
      if (matchesExpect(step.expect, response)) {
        return { id: step.id, phase: step.phase, type: step.type, command: step.command, allowFailure: Boolean(step.allowFailure), status: 'ok', attempts: attempt, response, durationMs: Date.now() - started };
      }
      if (attempt < attempts) await sleep(step.intervalMs ?? 200);
    }
    return { id: step.id, phase: step.phase, type: step.type, command: step.command, allowFailure: Boolean(step.allowFailure), status: 'timeout', attempts, response, durationMs: Date.now() - started };
  }
  try {
    const response = await rcon.send(step.command);
    return { id: step.id, phase: step.phase, type: step.type ?? 'exec', command: step.command, allowFailure: Boolean(step.allowFailure), status: 'ok', attempts: 1, response, durationMs: Date.now() - started };
  } catch (error) {
    return { id: step.id, phase: step.phase, type: step.type ?? 'exec', command: step.command, allowFailure: Boolean(step.allowFailure), status: 'error', attempts: 1, response: `RCON_ERROR: ${error.message}`, durationMs: Date.now() - started };
  }
}

async function waitForExit(child, timeoutMs) {
  if (child.exitCode !== null || child.signalCode !== null) return true;
  return new Promise((resolve) => {
    let done = false;
    const timer = setTimeout(() => {
      if (done) return;
      done = true;
      resolve(false);
    }, timeoutMs);
    child.once('exit', () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      resolve(true);
    });
  });
}

function killSpawnedTree(child) {
  if (!child || child.exitCode !== null || child.signalCode !== null) return;
  if (process.platform === 'win32') {
    spawnSync('taskkill', ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore', windowsHide: true });
  } else {
    try { child.kill('SIGTERM'); } catch { /* ignore */ }
  }
}

async function serve(args) {
  const { values } = parseFlags(args, {
    instance: { type: 'string' }, 'timeout-ms': { type: 'string' }, 'probe-only': { type: 'boolean' },
    'keep-world': { type: 'boolean' }, hold: { type: 'boolean' }, verbose: { type: 'boolean' }, help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  const instanceDir = path.resolve(values.instance ?? DEFAULT_INSTANCE_DIR);
  const { dir, fixture } = readFixture(instanceDir);
  if ([25565, 25575].includes(fixture.serverPort) || [25565, 25575].includes(fixture.rconPort)) {
    fail('安全限制：拒绝使用生产默认端口 25565/25575，请用 prepare --server-port/--rcon-port 指定隔离高位端口');
  }
  const timeoutMs = values['timeout-ms'] ? Number(values['timeout-ms']) : 240000;
  if (!Number.isFinite(timeoutMs) || timeoutMs < 15000) fail('--timeout-ms 须为 ≥15000 的毫秒数');
  const serverRun = path.join(dir, 'server-run');
  const logsDir = path.join(dir, 'logs');
  fs.mkdirSync(logsDir, { recursive: true });
  if (!fs.existsSync(serverRun)) fail(`缺少隔离 server-run：${serverRun}；先运行 prepare`);
  if (!values['keep-world']) {
    restoreWorldAssets(dir);
    const oldLogs = path.join(serverRun, 'logs');
    if (fs.existsSync(oldLogs)) fs.rmSync(oldLogs, { recursive: true, force: true });
  }
  const toolchain = locateGradleEnv();
  const portsFree = await Promise.all([portIsFree(fixture.serverPort), portIsFree(fixture.rconPort)]);
  if (!portsFree[0]) fail(`隔离服务端 TCP 端口 ${fixture.serverPort} 已被占用；换 prepare --server-port 或用 --probe-only 另一实例`);
  if (!portsFree[1]) fail(`隔离 RCON 端口 ${fixture.rconPort} 已被占用；换 prepare --rcon-port`);
  const isolatedProject = prepareIsolatedProject(dir, serverRun, 'server');
  const gradleLog = path.join(logsDir, 'server-gradle.log');
  const gradleOut = fs.openSync(gradleLog, 'w');
  const env = {
    ...process.env,
    JAVA_HOME: toolchain.javaHome,
    GRADLE_USER_HOME: toolchain.gradleUserHome,
  };
  const gradleArgs = [
    `-Dorg.gradle.appname=aidstudio-isolated-run`,
    '-classpath', toolchain.wrapperJar, 'org.gradle.wrapper.GradleWrapperMain',
    '--offline', '--console=plain',
    'runServer',
  ];
  const launch = {
    startedAt: new Date().toISOString(),
    instanceDir: dir,
    serverRun,
    host: fixture.host,
    serverPort: fixture.serverPort,
    rconPort: fixture.rconPort,
    javaExe: toolchain.javaExe,
    gradleUserHome: toolchain.gradleUserHome,
    gradleLog,
    isolatedProject,
  };
  let child;
  let rcon = null;
  let exitInfo = null;
  try {
    child = spawn(toolchain.javaExe, gradleArgs, {
      cwd: isolatedProject, env, stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true,
    });
    child.stdout.on('data', (chunk) => {
      fs.writeSync(gradleOut, chunk);
      if (values.verbose) process.stderr.write(chunk);
    });
    child.stderr.on('data', (chunk) => {
      fs.writeSync(gradleOut, chunk);
      if (values.verbose) process.stderr.write(chunk);
    });
    child.once('exit', (code, signal) => { exitInfo = { code, signal, at: new Date().toISOString() }; });
    const spawnError = new Promise((_, reject) => child.once('error', reject));
    await Promise.race([
      (async () => {
        rcon = await waitForRcon({ host: fixture.host, port: fixture.rconPort, password: fixture.rconPassword, timeoutMs, isAlive: () => child.exitCode === null && child.signalCode === null && exitInfo === null });
      })(),
      spawnError,
    ]);
    if (values['probe-only']) {
      const list = await rcon.send('aidstudio list');
      const hdlist = await rcon.send('aidstudio hdlist');
      const state = await rcon.send(`aidstudio state ${fixture.coords.full.x} ${fixture.coords.full.y} ${fixture.coords.full.z}`);
      try { await rcon.send('stop'); } catch { /* server may close RCON immediately while stopping */ }
      rcon.close();
      const exited = await waitForExit(child, 45000);
      if (!exited) killSpawnedTree(child);
      const report = {
        schema: REPORT_SCHEMA, generatedAt: new Date().toISOString(), instanceDir: dir, source: 'probe-only',
        ok: true, probe: { rconReady: true, aidstudioListResponse: list, aidstudioHdlistResponse: hdlist, aidstudioStateResponse: state, serverStoppedGracefully: exited, exitInfo },
        server: { ...launch, finishedAt: new Date().toISOString(), exitInfo },
        rcon: { passed: 0, total: 0, failed: 0, failures: [] }, logs: [],
      };
      writeJson(path.join(logsDir, 'report.json'), report);
      process.stdout.write(`${JSON.stringify({ ok: true, mode: 'probe-only', report: path.join(logsDir, 'report.json'), serverStoppedGracefully: exited, gradleLog })}\n`);
      return 0;
    }
    const commandSet = JSON.parse(fs.readFileSync(path.join(dir, fixture.paths.rconCommands), 'utf8'));
    const startedAt = new Date().toISOString();
    const results = [];
    for (const step of commandSet.commands.all) {
      const result = await executeStep(rcon, step);
      results.push(result);
      if (values.verbose) {
        process.stderr.write(`[verify] ${step.id}: ${result.status} (${result.durationMs} ms)\n`);
      }
    }
    const transcript = {
      schema: 'aidstudio.rcon-transcript/1',
      host: fixture.host,
      port: fixture.rconPort,
      startedAt,
      finishedAt: new Date().toISOString(),
      serverRun,
      results,
    };
    const transcriptPath = path.join(dir, fixture.paths.transcript);
    writeJson(transcriptPath, transcript);
    if (values.hold) {
      const stopFile = path.join(logsDir, 'STOP_SERVER');
      if (fs.existsSync(stopFile)) fs.rmSync(stopFile);
      const preReport = evaluateFixture({ instanceDir: dir });
      preReport.source = 'live-isolated-server-hold';
      preReport.server = { ...launch, holding: true };
      preReport.transcript = transcriptPath;
      const reportPath = path.join(logsDir, 'report.json');
      writeJson(reportPath, preReport);
      process.stdout.write(`${JSON.stringify({ ...summarizeReport(preReport), hold: true, report: reportPath, connectTo: `${fixture.host}:${fixture.serverPort}`, stopBy: 'Ctrl+C 或创建 logs/STOP_SERVER 文件' }, null, 2)}\n`);
      process.stderr.write(`[verify] 隔离服务端保持运行，等待人工客户端连接 ${fixture.host}:${fixture.serverPort}；按 Ctrl+C 或创建 ${stopFile} 结束。\n`);
      let interrupted = false;
      const stopSignal = () => { interrupted = true; };
      process.once('SIGINT', stopSignal);
      process.once('SIGTERM', stopSignal);
      while (!interrupted && !fs.existsSync(stopFile) && child.exitCode === null && child.signalCode === null) await sleep(500);
      process.removeListener('SIGINT', stopSignal);
      process.removeListener('SIGTERM', stopSignal);
      if (fs.existsSync(stopFile)) fs.rmSync(stopFile);
      try { await rcon.send('stop'); } catch { /* server may close RCON immediately */ }
      rcon.close();
      const heldExit = await waitForExit(child, 45000);
      if (!heldExit) killSpawnedTree(child);
      await sleep(400);
      const finalReport = evaluateFixture({ instanceDir: dir });
      finalReport.source = 'live-isolated-server-hold';
      finalReport.server = { ...launch, hold: true, finishedAt: new Date().toISOString(), exitInfo, stoppedGracefully: heldExit };
      finalReport.transcript = transcriptPath;
      writeJson(reportPath, finalReport);
      return finalReport.ok ? 0 : 1;
    }
    try { await rcon.send('stop'); } catch { /* server closes connection while stopping */ }
    rcon.close();
    const exited = await waitForExit(child, 45000);
    if (!exited) killSpawnedTree(child);
    await sleep(400);
    const report = evaluateFixture({ instanceDir: dir });
    report.source = 'live-isolated-server';
    report.server = { ...launch, finishedAt: new Date().toISOString(), exitInfo, stoppedGracefully: exited };
    report.transcript = transcriptPath;
    const reportPath = path.join(logsDir, 'report.json');
    writeJson(reportPath, report);
    const summary = summarizeReport(report);
    process.stdout.write(`${JSON.stringify({ ...summary, report: reportPath, transcript: transcriptPath, gradleLog, serverStoppedGracefully: exited, exitInfo }, null, 2)}\n`);
    return report.ok ? 0 : 1;
  } catch (error) {
    try { rcon?.close(); } catch { /* ignore */ }
    const gradleText = fs.existsSync(gradleLog) ? fs.readFileSync(gradleLog, 'utf8') : '';
    let extraLog = '';
    const latest = path.join(serverRun, 'logs', 'latest.log');
    if (fs.existsSync(latest)) extraLog = fs.readFileSync(latest, 'utf8');
    const diagnostic = {
      schema: 'aidstudio.fullchain-failure/1', generatedAt: new Date().toISOString(), instanceDir: dir,
      message: error.message,
      launch,
      gradleLogTail: tail(gradleText),
      serverLogTail: tail(extraLog),
      diagnostics: [
        '检查 JAVA_HOME/AIDSTUDIO_JAVA_EXE 是否 JDK17，GRADLE_USER_HOME 是否有 ForgeGradle 缓存。',
        '检查隔离端口是否被占用；不要改用联机服或真实 .minecraft。',
        `日志：${gradleLog} 与 ${latest}`,
      ],
    };
    writeJson(path.join(logsDir, 'serve-failure.json'), diagnostic);
    if (child) {
      const exited = await waitForExit(child, 5000).catch(() => false);
      if (!exited) killSpawnedTree(child);
    }
    process.stderr.write(`隔离服务端验证失败：${error.message}\n诊断：${path.join(logsDir, 'serve-failure.json')}\n`);
    return 1;
  } finally {
    try { fs.closeSync(gradleOut); } catch { /* ignore */ }
  }
}

async function launchClient(args) {
  const { values } = parseFlags(args, {
    instance: { type: 'string' }, launch: { type: 'boolean' }, verbose: { type: 'boolean' }, help: { type: 'boolean' },
  });
  if (values.help) {
    process.stdout.write(HELP);
    return 0;
  }
  const instanceDir = path.resolve(values.instance ?? DEFAULT_INSTANCE_DIR);
  const { dir, fixture } = readFixture(instanceDir);
  const clientRun = path.join(dir, 'client-run');
  if (!fs.existsSync(path.join(clientRun, 'options.txt'))) fail(`缺少隔离 client-run/options.txt；先运行 prepare`);
  const toolchain = locateGradleEnv();
  const isolatedProject = prepareIsolatedProject(dir, clientRun, 'client');
  const gradleArgs = [
    '-Dorg.gradle.appname=aidstudio-isolated-client',
    '-classpath', toolchain.wrapperJar, 'org.gradle.wrapper.GradleWrapperMain',
    '--offline', '--console=plain', 'runClient',
  ];
  const info = {
    ok: true,
    launched: Boolean(values.launch),
    isolatedProject,
    clientRun,
    connectTo: { host: fixture.host, port: fixture.serverPort, address: `${fixture.host}:${fixture.serverPort}` },
    note: '真实客户端需要桌面/OpenGL；只允许连接上面的回环地址。未给 --launch 时仅准备并打印命令。',
    command: `cd "${isolatedProject}" && "${toolchain.javaExe}" -classpath "${toolchain.wrapperJar}" org.gradle.wrapper.GradleWrapperMain --offline --console=plain runClient`,
  };
  if (!values.launch) {
    process.stdout.write(`${JSON.stringify(info, null, 2)}\n`);
    return 0;
  }
  process.stderr.write(`[verify] 启动隔离 Forge dev 客户端（cwd=${isolatedProject}，run/ 链接到 ${clientRun}）；仅连接 ${fixture.host}:${fixture.serverPort}。\n`);
  const env = { ...process.env, JAVA_HOME: toolchain.javaHome, GRADLE_USER_HOME: toolchain.gradleUserHome };
  const code = await new Promise((resolve, reject) => {
    const child = spawn(toolchain.javaExe, gradleArgs, { cwd: isolatedProject, env, stdio: values.verbose ? 'inherit' : ['ignore', 'inherit', 'inherit'], windowsHide: false });
    child.once('error', reject);
    child.once('exit', (exitCode) => resolve(exitCode ?? 1));
  });
  return code;
}

async function main(argv) {
  const [command, ...rest] = argv;
  if (!command || command === 'help' || command === '--help' || command === '-h') {
    process.stdout.write(HELP);
    return 0;
  }
  if (command === 'prepare') {
    const { values } = parseFlags(rest, {
      instance: { type: 'string' }, 'server-port': { type: 'string' }, 'rcon-port': { type: 'string' },
      'rcon-password': { type: 'string' }, help: { type: 'boolean' },
    });
    if (values.help) { process.stdout.write(HELP); return 0; }
    const fixture = prepareFixture({
      instanceDir: values.instance ?? DEFAULT_INSTANCE_DIR,
      serverPort: values['server-port'] ? Number(values['server-port']) : DEFAULT_SERVER_PORT,
      rconPort: values['rcon-port'] ? Number(values['rcon-port']) : DEFAULT_RCON_PORT,
      rconPassword: values['rcon-password'] ?? DEFAULT_RCON_PASSWORD,
    });
    const checked = validateFixtureOffline(fixture.paths.instanceDir);
    if (!checked.ok) {
      process.stderr.write(`${JSON.stringify(checked, null, 2)}\n`);
      return 1;
    }
    process.stdout.write(`${JSON.stringify({
      ok: true,
      instanceDir: fixture.paths.instanceDir,
      commands: fixture.commandCounts,
      hdFiles: fixture.hd.totalFiles,
      hdBytes: fixture.hd.totalBytes,
      estimatedVramBytes: fixture.hd.totalEstimatedVramBytes,
      rcon: { host: fixture.host, port: fixture.rconPort },
      artifacts: {
        fixture: path.join(fixture.paths.instanceDir, 'fixture.json'),
        commands: path.join(fixture.paths.instanceDir, fixture.paths.rconCommands),
        assertions: path.join(fixture.paths.instanceDir, fixture.paths.assertions),
        program: path.join(fixture.paths.instanceDir, 'artifacts', 'programs', `${fixture.programId}.json`),
        hdDir: path.join(fixture.paths.instanceDir, fixture.paths.hdDir),
        serverRun: path.join(fixture.paths.instanceDir, 'server-run'),
        clientRun: path.join(fixture.paths.instanceDir, 'client-run'),
      },
    }, null, 2)}\n`);
    return 0;
  }
  if (command === 'check') {
    const { values } = parseFlags(rest, { instance: { type: 'string' }, help: { type: 'boolean' } });
    if (values.help) { process.stdout.write(HELP); return 0; }
    const result = validateFixtureOffline(path.resolve(values.instance ?? DEFAULT_INSTANCE_DIR));
    process.stdout.write(`${JSON.stringify(result, null, 2)}\n`);
    return result.ok ? 0 : 1;
  }
  if (command === 'commands') {
    const { values } = parseFlags(rest, { instance: { type: 'string' }, json: { type: 'boolean' }, help: { type: 'boolean' } });
    if (values.help) { process.stdout.write(HELP); return 0; }
    const { dir, fixture } = readFixture(path.resolve(values.instance ?? DEFAULT_INSTANCE_DIR));
    const payload = JSON.parse(fs.readFileSync(path.join(dir, fixture.paths.rconCommands), 'utf8'));
    if (values.json) process.stdout.write(`${JSON.stringify(payload, null, 2)}\n`);
    else {
      for (const step of payload.commands.all) {
        const shown = step.command.length > 180 ? `${step.command.slice(0, 177)}...` : step.command;
        process.stdout.write(`${step.phase === 'cleanup' ? '[cleanup] ' : '[assert]  '}${step.id}: /${shown}\n`);
      }
    }
    return 0;
  }
  if (command === 'serve') return serve(rest);
  if (command === 'client') return launchClient(rest);
  if (command === 'assert') {
    const { values } = parseFlags(rest, { instance: { type: 'string' }, transcript: { type: 'string' }, 'client-log': { type: 'string' }, out: { type: 'string' }, help: { type: 'boolean' } });
    if (values.help) { process.stdout.write(HELP); return 0; }
    const report = evaluateFixture({
      instanceDir: path.resolve(values.instance ?? DEFAULT_INSTANCE_DIR),
      transcript: values.transcript,
      clientLog: values['client-log'],
    });
    if (values.out) writeJson(path.resolve(values.out), report);
    process.stdout.write(`${JSON.stringify({ ...summarizeReport(report), report: values.out ? path.resolve(values.out) : undefined }, null, 2)}\n`);
    return report.ok ? 0 : 1;
  }
  fail(`未知子命令 ${command}；运行 node verify/fullchain.mjs help`);
}

try {
  process.exitCode = await main(process.argv.slice(2));
} catch (error) {
  process.stderr.write(`错误：${error.message}\n`);
  process.exitCode = 1;
}
