// t23 阶段① 勘探：用 RCON 条件探测（execute if block → Test passed/failed）读取全新世界地形。
// 用法：node survey.mjs --region x1 z1 x2 z2 --step N --out file.json [--quiet]
import fs from 'node:fs';
import path from 'node:path';
import { RconClient } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';

const args = process.argv.slice(2);
const val = (n, d) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : d; };
const dir = val('--dir', DEFAULT_DIR);
const [x1, z1, x2, z2] = (val('--region', '-160 116 -96 176')).split(/\s+/).map(Number);
const step = Number(val('--step', '8'));
const out = val('--out', null);
const quiet = args.includes('--quiet');
const cfg = instanceConfig(dir);
const rcon = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 2, requestTimeoutMs: 5000 });
await rcon.connect();
let probes = 0;
async function cmd(c) { probes++; return String(await rcon.send(c)).trim(); }
async function test(c) { return (await cmd(c)).includes('Test passed'); }
async function isAir(x, y, z) { return test(`execute if block ${x} ${y} ${z} minecraft:air`); }

const SURFACES = ['minecraft:grass_block', 'minecraft:short_grass', 'minecraft:tall_grass', 'minecraft:dirt', 'minecraft:water', 'minecraft:sand', 'minecraft:stone', 'minecraft:oak_leaves', 'minecraft:gravel', 'minecraft:coarse_dirt', 'minecraft:podzol', 'minecraft:clay', 'minecraft:moss_block', 'minecraft:fern', 'minecraft:oak_log'];

async function topAt(x, z) {
  // 从 y=140 向下：先找到空气的上界与实体的下界
  let hi = 140;
  while (!(await isAir(x, hi, z)) && hi < 240) hi += 8;
  let lo = hi - 8;
  while (lo > 1 && (await isAir(x, lo, z))) lo -= 8;
  // 不变式：lo 非空气（或 lo<=1），hi 是空气；二分第一个空气层
  let L = lo, H = hi;
  while (H - L > 1) { const m = Math.floor((L + H) / 2); if (await isAir(x, m, z)) H = m; else L = m; }
  return { solidTop: L, firstAir: H };
}
async function classify(x, y, z) {
  for (const b of SURFACES) if (await test(`execute if block ${x} ${y} ${z} ${b}`)) return b.replace('minecraft:', '');
  return 'other';
}

const columns = [];
const xs = [], zs = [];
for (let x = x1; x <= x2; x += step) xs.push(x);
for (let z = z1; z <= z2; z += step) zs.push(z);
for (const z of zs) {
  for (const x of xs) {
    const { solidTop, firstAir } = await topAt(x, z);
    const surface = await classify(x, solidTop, z);
    columns.push({ x, z, solidTop, firstAir, surface });
  }
}
const heightHist = {}, surfaceHist = {};
for (const c of columns) { heightHist[c.solidTop] = (heightHist[c.solidTop] || 0) + 1; surfaceHist[c.surface] = (surfaceHist[c.surface] || 0) + 1; }
const summary = { region: { x1, z1, x2, z2 }, step, columns: columns.length, probes, heightHist, surfaceHist, generatedAt: new Date().toISOString() };
rcon.close();
if (out) { fs.mkdirSync(path.dirname(path.resolve(out)), { recursive: true }); fs.writeFileSync(out, JSON.stringify({ summary, columns }, null, 2)); }
if (!quiet) {
  console.log('SURVEY region=' + JSON.stringify(summary.region) + ' step=' + step + ' columns=' + columns.length + ' rconProbes=' + probes);
  console.log('heightHist', JSON.stringify(heightHist));
  console.log('surfaceHist', JSON.stringify(surfaceHist));
  // 打印高度概览（行=z，列=x）：两位数字高度或 '.'（非地表）
  for (const z of zs) {
    const row = columns.filter((c) => c.z === z).map((c) => String(c.solidTop).padStart(3, ' ') + c.surface.slice(0, 2));
    console.log(String(z).padStart(4) + ' | ' + row.join(' '));
  }
}
