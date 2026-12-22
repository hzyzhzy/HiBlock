// t23 阶段③ readback：按施工蓝图抽样核对实际方块，汇总 aidstudio list 的放置数。
import fs from 'node:fs';
import path from 'node:path';
import { RconClient } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';
const dir = path.resolve(process.argv[2] || DEFAULT_DIR);
const cfg = instanceConfig(dir);
const rcon = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 2, requestTimeoutMs: 10000 });
await rcon.connect();
const cmds = JSON.parse(fs.readFileSync(path.join(dir, 'plan', 'build-commands.json'), 'utf8'));
const places = [];
for (const c of cmds) {
  const m = /^aidstudio place (\S+) (-?\d+) (-?\d+) (-?\d+)(?: (\S+))?$/.exec(c.cmd);
  if (m) places.push({ id: m[1], x: Number(m[2]), y: Number(m[3]), z: Number(m[4]), variant: m[5] || null, group: c.group });
}
function blockFor(p) {
  if (/^material_(\d+)$/.test(p.id)) return `aidstudio:m${p.id.split('_')[1]}_${p.variant || 'full'}`;
  return 'aidstudio:studio_anchor';
}
const sample = [];
const stride = Math.max(1, Math.floor(places.length / 40));
for (let i = 0; i < places.length; i += stride) sample.push({ ...places[i], expected: blockFor(places[i]) });
const results = [];
let failed = 0;
for (const s of sample) {
  const resp = String(await rcon.send(`execute if block ${s.x} ${s.y} ${s.z} ${s.expected}`)).trim();
  const ok = resp.includes('Test passed');
  if (!ok) failed++;
  results.push({ ...s, ok, resp });
}
// 长响应（aidstudio list 约 2 KB，会分多个 TCP 段）用默认 35 ms idle 等待，避免截尾。
rcon.close();
const rconLong = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 40, requestTimeoutMs: 10000 });
await rconLong.connect();
const listResp = String(await rconLong.send('aidstudio list'));
const placed = {};
// RCON 长响应跨 TCP 段时，RconClient 逐段 toString 可能把个别汉字切坏成 U+FFFD；解析前只修复该占位符。
const normList = listResp.replace(/\uFFFD+/g, '放');
for (const m of normList.matchAll(/(material_\d+|xmj_[a-z_]+)「[^」]+」[^\n]*?已放置 (\d+) 处/g)) placed[m[1]] = Number(m[2]);
const totalPlaced = Object.values(placed).reduce((a, b) => a + b, 0);
const hd = String(await rconLong.send('aidstudio hdlist'));
const state = String(await rconLong.send('aidstudio state -139 101 147'));
rconLong.close();
const report = { schema: 'aidstudio.millennium-readback/1', generatedAt: new Date().toISOString(), plannedStudioPlacements: places.length, sampleStride: stride, sampleChecked: results.length, sampleFailed: failed, placedByDesign: placed, totalPlacedFromList: totalPlaced, hdlist: hd.trim(), programStateAtNoticeBoard: state.trim(), samples: results };
fs.writeFileSync(path.join(dir, 'logs', 'readback-sample.json'), JSON.stringify(report, null, 2));
console.log('READBACK plannedPlacements=' + places.length + ' sampled=' + results.length + ' failed=' + failed + ' totalPlacedFromList=' + totalPlaced);
console.log('placedByDesign ' + JSON.stringify(placed));
for (const r of results.filter((x) => !x.ok)) console.log('MISMATCH', JSON.stringify(r));
console.log('HD ' + hd.trim().split('\n')[0]);
console.log('STATE ' + state.trim().split('\n')[0]);
