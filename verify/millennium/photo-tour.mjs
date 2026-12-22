// t23 阶段④ 探针截图巡礼：RCON 传送玩家 → 探针 HTTP /screenshot 保存 PNG → 记录状态。
import fs from 'node:fs';
import path from 'node:path';
import { RconClient, sleep } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';

const dir = path.resolve(process.argv[2] || DEFAULT_DIR);
const cfg = instanceConfig(dir);
const probe = JSON.parse(fs.readFileSync(path.join(dir, 'client-run', 'mcdev-probe.json'), 'utf8'));
const manual = path.join(dir, 'manual');
fs.mkdirSync(manual, { recursive: true });
const rcon = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 35 });
await rcon.connect();
async function status() { const r = await fetch(`http://127.0.0.1:${probe.port}/status`, { headers: { 'X-Mcdev-Token': 'mcdev' } }); return (await r.json()).data; }
async function shot(name) { const r = await fetch(`http://127.0.0.1:${probe.port}/screenshot`, { headers: { 'X-Mcdev-Token': 'mcdev' } }); if (!r.ok) throw new Error('screenshot HTTP ' + r.status); const buf = Buffer.from(await r.arrayBuffer()); fs.writeFileSync(path.join(manual, name), buf); return buf.length; }
const points = [
  { name: 'shot-01-gate-approach.png', x: -138, y: 101, z: 163, yaw: 180, pitch: -4, mode: 'survival', wait: 1800 },
  { name: 'shot-01b-forecourt-walk.png', x: -138, y: 101, z: 157, yaw: 180, pitch: -2, mode: 'survival', wait: 1500 },
  { name: 'shot-02-plaza-north.png', x: -138, y: 101, z: 153, yaw: 180, pitch: -2, mode: 'survival', wait: 1500 },
  { name: 'shot-03-rowS-facades.png', x: -136, y: 101, z: 146, yaw: 180, pitch: -16, mode: 'survival', wait: 1500 },
  { name: 'shot-04-yard-walkway.png', x: -159, y: 101, z: 131, yaw: -90, pitch: -2, mode: 'survival', wait: 1500 },
  { name: 'shot-05-rowN-brick.png', x: -137, y: 101, z: 130, yaw: 180, pitch: -15, mode: 'survival', wait: 1500 },
  { name: 'shot-06-noticeboard.png', x: -138, y: 101, z: 150, yaw: 180, pitch: 4, mode: 'survival', wait: 1300 },
  { name: 'shot-07-activity-room.png', x: -125, y: 101, z: 160, yaw: 180, pitch: -3, mode: 'survival', wait: 1500 },
  { name: 'shot-08-fitness.png', x: -141, y: 101, z: 149, yaw: -90, pitch: -5, mode: 'survival', wait: 1300 },
  { name: 'shot-09-guard-gate.png', x: -131, y: 101, z: 162, yaw: 125, pitch: -4, mode: 'survival', wait: 1300 },
  { name: 'shot-10-garbage.png', x: -147, y: 101, z: 160, yaw: 90, pitch: -3, mode: 'survival', wait: 1300 },
  { name: 'shot-13-rowN-west-brick.png', x: -156, y: 101, z: 130, yaw: 180, pitch: -14, mode: 'survival', wait: 1500 },
  { name: 'shot-14-rowS-west-cream.png', x: -156, y: 101, z: 146, yaw: 180, pitch: -15, mode: 'survival', wait: 1300 },
  { name: 'shot-15-rowS-east-tile.png', x: -122, y: 101, z: 146, yaw: 180, pitch: -15, mode: 'survival', wait: 1300 },
  { name: 'shot-16-tables.png', x: -146, y: 101, z: 155, yaw: -72, pitch: 10, mode: 'survival', wait: 1300 },
  { name: 'shot-17-bike-shed.png', x: -153, y: 101, z: 133, yaw: 90, pitch: -6, mode: 'survival', wait: 1300 },
  { name: 'shot-18-plaza-south-gate.png', x: -138, y: 101, z: 148, yaw: 0, pitch: -2, mode: 'survival', wait: 1300 },
  { name: 'shot-11-overview-south.png', x: -138, y: 126, z: 180, yaw: 180, pitch: 24, mode: 'spectator', wait: 2000 },
  { name: 'shot-12-overview-east.png', x: -104, y: 124, z: 170, yaw: 135, pitch: 22, mode: 'spectator', wait: 1500 },
  { name: 'shot-19-overview-north.png', x: -136, y: 128, z: 104, yaw: 0, pitch: 26, mode: 'spectator', wait: 1500 },
];
const log = [];
for (const p of points) {
  await rcon.send(`gamemode ${p.mode} Dev`);
  await rcon.send(`tp Dev ${p.x} ${p.y} ${p.z} ${p.yaw} ${p.pitch}`);
  await sleep(p.wait);
  const bytes = await shot(p.name);
  const st = await status();
  log.push({ name: p.name, bytes, fps: st.fps, screen: st.screen, inWorld: st.inWorld, point: { x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch, mode: p.mode } });
  console.log(`${p.name} bytes=${bytes} fps=${st.fps} screen=${st.screen || '-'}`);
}
// 回到生存模式，站在广场北侧（公告栏南面）
await rcon.send('gamemode survival Dev');
await rcon.send('tp Dev -138 101 150 180 4');
rcon.close();
fs.writeFileSync(path.join(manual, 'tour-log.json'), JSON.stringify({ generatedAt: new Date().toISOString(), points: log }, null, 2));
console.log('TOUR_DONE ' + log.length);
