// t23 千禧年老旧居民小区：全新隔离实例准备（不复用展示 fixture 的世界/定义/程序/方块）。
// 只创建/清空 verify/out/millennium-estate 下的新实例；所有连接仅 127.0.0.1 高位端口。
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
export const PROJECT_ROOT = path.resolve(HERE, '..', '..');
export const DEFAULT_DIR = path.resolve(HERE, '..', 'out', 'millennium-estate');
export const SERVER_PORT = 25731;
export const RCON_PORT = 25730;
export const RCON_PASSWORD = 'millennium-local-2026';
export const HOST = '127.0.0.1';

export function instanceConfig(dir = DEFAULT_DIR) {
  return { dir: path.resolve(dir), serverPort: SERVER_PORT, rconPort: RCON_PORT, password: RCON_PASSWORD, host: HOST };
}

export function prepareFresh(dir = DEFAULT_DIR) {
  const root = path.resolve(dir);
  // 安全检查：只允许清空本项目 verify/out 下的本实例目录。
  const allowed = path.resolve(HERE, '..', 'out', 'millennium-estate');
  if (path.relative(path.resolve(HERE, '..', 'out'), root).startsWith('..') || path.resolve(HERE, '..', 'out') === root) {
    throw new Error('拒绝清理 verify/out 之外的路径：' + root);
  }
  if (fs.existsSync(root)) fs.rmSync(root, { recursive: true, force: true });
  fs.mkdirSync(path.join(root, 'server-run'), { recursive: true });
  fs.mkdirSync(path.join(root, 'client-run', 'mods'), { recursive: true });
  fs.mkdirSync(path.join(root, 'logs'), { recursive: true });
  fs.mkdirSync(path.join(root, 'manual'), { recursive: true });

  // 全新世界：仅 eula + server.properties；level-name 指向全新 world（此时不存在）。
  fs.writeFileSync(path.join(root, 'server-run', 'eula.txt'), 'eula=true\n');
  const props = [
    'online-mode=false', `server-port=${SERVER_PORT}`, `server-ip=${HOST}`,
    `rcon.port=${RCON_PORT}`, `rcon.password=${RCON_PASSWORD}`, 'enable-rcon=true', 'broadcast-rcon-to-ops=true',
    'level-name=world', 'level-seed=xmj1998', 'gamemode=survival', 'force-gamemode=true', 'difficulty=peaceful',
    'allow-nether=false', 'spawn-monsters=false', 'spawn-protection=0', 'pvp=false', 'max-players=4',
    'view-distance=8', 'simulation-distance=6', 'enable-status=true', 'motd=Millennium Estate Isolated E2E',
    'enforce-secure-profile=false', 'server-name=MillenniumEstateIsolated', 'white-list=false',
  ];
  fs.writeFileSync(path.join(root, 'server-run', 'server.properties'), props.join('\n') + '\n');

  // 客户端选项：仅沿用同机隔离 dev 客户端的显示/键位基线（不是展示 fixture 的世界/定义/程序/方块）。
  const baselineOptions = path.join(PROJECT_ROOT, 'verify', 'out', 'fullchain', 'client-run', 'options.txt');
  if (fs.existsSync(baselineOptions)) fs.copyFileSync(baselineOptions, path.join(root, 'client-run', 'options.txt'));
  // MC 测试探针 jar（本机验证工具，不是 fixture 内容）。
  const probeJar = path.join(PROJECT_ROOT, 'verify', 'out', 'fullchain', 'client-run', 'mods', 'mcdev_probe-forge-1.20.1-dev.jar');
  if (fs.existsSync(probeJar)) fs.copyFileSync(probeJar, path.join(root, 'client-run', 'mods', 'mcdev_probe-forge-1.20.1-dev.jar'));
  const cfg = instanceConfig(root);
  fs.writeFileSync(path.join(root, 'instance.json'), JSON.stringify({ ...cfg, createdAt: new Date().toISOString(), freshWorld: true, display: '854x480 hidden probe client (baseline options)', seed: 'xmj1998' }, null, 2));
  return cfg;
}

export function prepareIsolatedProject(dir, role) {
  const root = path.resolve(dir);
  const runTarget = path.join(root, role === 'client' ? 'client-run' : 'server-run');
  const digest = crypto.createHash('sha1').update(`${root}|millennium-${role}`).digest('hex').slice(0, 10);
  const dest = path.join(os.tmpdir(), `aidstudio-millennium-${role}-${digest}`);
  if (!dest.startsWith(path.join(os.tmpdir(), 'aidstudio-millennium-'))) throw new Error('临时项目路径异常');
  if (fs.existsSync(dest)) fs.rmSync(dest, { recursive: true, force: true });
  fs.mkdirSync(path.join(dest, 'gradle', 'wrapper'), { recursive: true });
  fs.mkdirSync(path.join(dest, 'src', 'verify', 'java'), { recursive: true });
  for (const file of ['build.gradle', 'settings.gradle', 'gradle.properties']) fs.copyFileSync(path.join(PROJECT_ROOT, file), path.join(dest, file));
  for (const file of ['gradle-wrapper.jar', 'gradle-wrapper.properties']) fs.copyFileSync(path.join(PROJECT_ROOT, 'gradle', 'wrapper', file), path.join(dest, 'gradle', 'wrapper', file));
  fs.cpSync(path.join(PROJECT_ROOT, 'src', 'main'), path.join(dest, 'src', 'main'), { recursive: true });
  fs.symlinkSync(runTarget, path.join(dest, 'run'), process.platform === 'win32' ? 'junction' : 'dir');
  return { dest, runTarget };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const cmd = process.argv[2];
  const dirArg = process.argv[4] || DEFAULT_DIR;
  if (cmd === 'prepare') {
    const cfg = prepareFresh(dirArg);
    console.log(JSON.stringify({ ok: true, ...cfg, freshWorld: true }));
  } else if (cmd === 'isolated') {
    const role = process.argv[3] === 'client' ? 'client' : 'server';
    const p = prepareIsolatedProject(dirArg, role);
    console.log(JSON.stringify({ ok: true, role, ...p }));
  } else {
    console.log('usage: setup.mjs prepare [--dir D] | setup.mjs isolated <client|server> [D]');
  }
}
