// t23 阶段④ 性能采样与小规模压力：FPS 采样（多机位）+ 追加 400 个高清材质标准方块临时层后测量再清理恢复。
import fs from 'node:fs';
import path from 'node:path';
import { RconClient, sleep } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';
const dir = path.resolve(process.argv[2] || DEFAULT_DIR);
const cfg = instanceConfig(dir);
const manual = path.join(dir, 'manual');
const logs = path.join(dir, 'logs');
const rcon = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 2, requestTimeoutMs: 10000 });
await rcon.connect();
const send = async (c) => String(await rcon.send(c));
// 若传入 --launch-client，则等待探针文件（由外部先启动 runClient）
const probeFile = path.join(dir, 'client-run', 'mcdev-probe.json');
let probe = null;
if (process.argv.includes('--connect-client')) {
  for (let i = 0; i < 150 && !probe; i++) { await sleep(2000); if (fs.existsSync(probeFile)) { try { probe = JSON.parse(fs.readFileSync(probeFile, 'utf8')); } catch { /* not complete */ } } }
  if (!probe) throw new Error('no probe file');
  const base = `http://127.0.0.1:${probe.port}`;
  const headers = { 'X-Mcdev-Token': 'mcdev', 'Content-Type': 'application/json' };
  for (let i = 0; i < 60; i++) { try { const s = await (await fetch(`${base}/status`, { headers })).json(); if (s.ok) break; } catch { /* wait */ } await sleep(2000); }
  await (await fetch(`${base}/connect`, { method: 'POST', headers, body: JSON.stringify({ host: '127.0.0.1', port: cfg.serverPort }) })).json();
  let inWorld = false;
  for (let i = 0; i < 40; i++) { await sleep(2000); const s = (await (await fetch(`${base}/status`, { headers })).json()).data; if (s.inWorld && s.screen === '') { inWorld = true; break; } }
  if (!inWorld) throw new Error('client did not enter world');
  await sleep(4000);
} else {
  probe = JSON.parse(fs.readFileSync(probeFile, 'utf8'));
}
const base = `http://127.0.0.1:${probe.port}`;
const headers = { 'X-Mcdev-Token': 'mcdev', 'Content-Type': 'application/json' };
async function status() {
  for (let attempt = 0; attempt < 6; attempt++) {
    try { const j = await (await fetch(`${base}/status`, { headers })).json(); if (j && j.ok && j.data) return j.data; } catch { /* retry */ }
    await sleep(200);
  }
  throw new Error('probe status unavailable');
}
async function shot(name) { const r = await fetch(`${base}/screenshot`, { headers }); const b = Buffer.from(await r.arrayBuffer()); fs.writeFileSync(path.join(manual, name), b); return b.length; }
async function sampleFps(n = 14) { const fps = []; for (let i = 0; i < n; i++) { const s = await status(); fps.push(s.fps); await sleep(250); } const sorted = [...fps].sort((a, b) => a - b); const avg = fps.reduce((a, b) => a + b, 0) / fps.length; return { samples: fps, min: sorted[0], median: sorted[Math.floor(n / 2)], max: sorted[sorted.length - 1], avg: Math.round(avg * 10) / 10 }; }
await send('clear Dev');
await send('gamemode survival Dev');
await send('tp Dev -138 101 162 180 4');
await sleep(2500);
const views = [
  { id: 'view_gate_plaza', tp: [-138, 101, 162, 180, 4] },
  { id: 'view_plaza_board', tp: [-138, 101, 158, 180, 4] },
  { id: 'view_plaza_north_rowS', tp: [-138, 101, 146, 180, -8] },
];
const baseline = {};
for (const v of views) {
  await send(`tp Dev ${v.tp.join(' ')}`);
  await sleep(2600);
  baseline[v.id] = await sampleFps();
  console.log('BASE ' + v.id + ' ' + JSON.stringify(baseline[v.id]));
  await shot(`fps-baseline-${v.id}.png`);
}
// 回到大门视角做压力测试
await send('tp Dev -138 101 162 180 4');
await sleep(2000);
const before = await status();
// 在广场与南排屋顶上方 y=119 放 20×20 共 400 个临时标准方块（HD 材质循环 material_0/1/2/5）
const ids = ['material_0', 'material_1', 'material_2', 'material_5'];
const placed = [];
let placeFail = 0;
const t0 = Date.now();
for (let i = 0; i < 20; i++) for (let j = 0; j < 20; j++) {
  const x = -152 + i, z = 136 + j, y = 119, id = ids[(i * 20 + j) % 4];
  const resp = await send(`aidstudio place ${id} ${x} ${y} ${z} full`);
  if (resp.includes('已放置')) placed.push([x, y, z]); else placeFail++;
}
const placeMs = Date.now() - t0;
await sleep(3500);
const stressed = await sampleFps();
const stressShot = await shot('stress-01-plus400-blocks.png');
const stressList = await send('aidstudio list');
// 清理全部临时方块
let removeFail = 0;
const t1 = Date.now();
for (const [x, y, z] of placed) { const resp = await send(`aidstudio remove ${x} ${y} ${z}`); if (!resp.includes('已移除')) removeFail++; }
const removeMs = Date.now() - t1;
await sleep(4500);
const recovery = await sampleFps();
const afterList = await send('aidstudio list');
const totalOf = (text) => { const s = text.replace(/\uFFFD+/g, '放'); let t = 0; for (const m of s.matchAll(/已放置 (\d+) 处/g)) t += Number(m[1]); return t; };
const report = {
  schema: 'aidstudio.millennium-fps-stress/1', generatedAt: new Date().toISOString(), clientProbePort: probe.port,
  environment: { clientResolution: '854x480 hidden probe client', fovOptions: 'options.txt fov:0.0', renderDistanceOptions: '4', guiScaleOption: '3', maxFpsOption: '60', source: 'restored isolated dev client (runClient) with final v0.2 source snapshot (t19/t21); server 127.0.0.1:25731' },
  baseline, beforeStressStatus: before,
  stress: { blocksAdded: placed.length, placeFail, placeMs, fps: stressed, screenshot: 'stress-01-plus400-blocks.png', screenshotBytes: stressShot, placedTotalFromListDuringStress: totalOf(stressList) },
  recovery: { blocksRemoved: placed.length - removeFail, removeFail, removeMs, fps: recovery, placedTotalFromListAfter: totalOf(afterList) },
};
fs.writeFileSync(path.join(logs, 'fps-stress.json'), JSON.stringify(report, null, 2));
console.log('STRESS added=' + placed.length + ' placeFail=' + placeFail + ' placeMs=' + placeMs + ' removeFail=' + removeFail + ' removeMs=' + removeMs);
console.log('STRESS fps ' + JSON.stringify(stressed));
console.log('RECOVERY fps ' + JSON.stringify(recovery));
console.log('LIST totals during=' + totalOf(stressList) + ' after=' + totalOf(afterList));
rcon.close();
