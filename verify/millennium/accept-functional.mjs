// t23 阶段④ 功能验收：简单交互（门禁面板）、行走/碰撞/台阶、以及记录坐标证据。
import fs from 'node:fs';
import path from 'node:path';
import { RconClient, sleep } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';
const dir = path.resolve(process.argv[2] || DEFAULT_DIR);
const cfg = instanceConfig(dir);
const probe = JSON.parse(fs.readFileSync(path.join(dir, 'client-run', 'mcdev-probe.json'), 'utf8'));
const manual = path.join(dir, 'manual');
const rcon = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 40 });
await rcon.connect();
const base = `http://127.0.0.1:${probe.port}`;
const headers = { 'X-Mcdev-Token': 'mcdev', 'Content-Type': 'application/json' };
async function status() { return (await (await fetch(`${base}/status`, { headers })).json()).data; }
async function post(pathname, obj) { return await (await fetch(`${base}${pathname}`, { method: 'POST', headers, body: JSON.stringify(obj) })).json(); }
async function shot(name) { const r = await fetch(`${base}/screenshot`, { headers }); const b = Buffer.from(await r.arrayBuffer()); fs.writeFileSync(path.join(manual, name), b); return b.length; }
async function pos() { const s = String(await rcon.send('data get entity Dev Pos')); const m = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(s); return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null; }
async function tp(x, y, z, yaw, pitch) { await rcon.send(`tp Dev ${x} ${y} ${z} ${yaw} ${pitch}`); await sleep(1400); }
const results = [];

// ---- 1) 简单交互：单元门禁面板（壁挂 OBJECT，右键消息 + 音效；无 UI） ----
await tp(-159.5, 101, 127.3, 180, 3);
await post('/input/mouse', { button: 1, action: 1 });
await sleep(120);
await post('/input/mouse', { button: 1, action: 0 });
await sleep(350);
const st1 = await status();
const shot1 = await shot('ui-06-access-panel-chat.png');
results.push({ id: 'access_panel_right_click', screen: st1.screen || '(in world)', inWorld: st1.inWorld, screenshot: 'ui-06-access-panel-chat.png', bytes: shot1, note: '简单 interaction（message + minecraft:block.bell.use）；音效为服务端 playSound，探针无法记录听感' });

// ---- 2) 可步行动线：从场外穿过大门走到广场（W 键真实行走） ----
await tp(-137.5, 101, 164.0, 180, 0);
const walk = [];
const p0 = await pos(); walk.push(p0);
await post('/input/tap', { key: 'W', ms: 1200 });
await sleep(450);
const p1 = await pos(); walk.push(p1);
await post('/input/tap', { key: 'W', ms: 1400 });
await sleep(450);
const p2 = await pos(); walk.push(p2);
const walkShot = await shot('walk-01-after-gate-entry.png');
results.push({ id: 'walk_gate_to_plaza', positions: walk, note: '起点在场外 z=164，沿 x=-137.5 直行穿过大门进入广场；y 保持 101（站在铺装上表面）；z 递减证明实际向前位移', passed: p0 !== null && p1 !== null && p2 !== null && p1[2] < p0[2] - 3 && p2[2] < p1[2] - 3 && Math.abs(p2[1] - 101) < 0.01, screenshot: 'walk-01-after-gate-entry.png', bytes: walkShot });

// ---- 3) 碰撞：正对 5 号楼南墙直走，应被墙体挡在 z≈143.3 ----
await tp(-137.5, 101, 144.2, 180, 0);
const c0 = await pos();
await post('/input/tap', { key: 'W', ms: 1500 });
await sleep(450);
const c1 = await pos();
const collShot = await shot('walk-02-collision-wall.png');
results.push({ id: 'collision_building_wall', from: c0, to: c1, note: '5 号楼南墙在 z=142..143；玩家半宽 0.3 → 理论被挡停在 z≈143.3；未穿墙（z 未 <143.25）', passed: c1 !== null && c1[2] >= 143.2 && c1[2] <= 143.6 && Math.abs(c1[1] - 101) < 0.01, screenshot: 'walk-02-collision-wall.png', bytes: collShot });

// ---- 4) 台阶/门槛：入户水磨石半砖（y=100..100.5，比铺装低 0.5）自动下行/上行不卡住 ----
await tp(-160.5, 101, 131.2, 180, 0);
const s0 = await pos();
await post('/input/tap', { key: 'W', ms: 1500 });
await sleep(450);
const s1 = await pos();
const slabShot = await shot('walk-03-door-threshold.png');
results.push({ id: 'door_threshold_slab', from: s0, to: s1, note: '1 号楼 1 单元门前水磨石半砖（顶 y=100.5）与铺装（顶 y=101）相邻：预期自动走上/走入门槛并最终被关闭的单元门挡住（z≈125.3、y≈100.5）', passed: s1 !== null && s1[2] < s0[2] - 1.0 && s1[2] <= 126.1 && s1[1] <= 100.6 && s1[1] >= 100.45, screenshot: 'walk-03-door-threshold.png', bytes: slabShot });

// ---- 5) 回到广场观景位 ----
await rcon.send('tp Dev -138 101 162 180 4');
await sleep(1600);
rcon.close();
fs.writeFileSync(path.join(dir, 'logs', 'functional-tests.json'), JSON.stringify({ generatedAt: new Date().toISOString(), results }, null, 2));
for (const r of results) console.log((r.passed === undefined ? 'INFO' : (r.passed ? 'PASS ' : 'FAIL ')) + r.id + ' ' + JSON.stringify(r.positions || [r.from, r.to] || { screen: r.screen }));
console.log('FUNCTIONAL_DONE');
