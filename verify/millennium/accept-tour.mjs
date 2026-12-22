// t23 阶段④ 验收截图巡礼（最终机位）。输出 manual/accept-*.png 与 manual/accept-tour.json。
import fs from 'node:fs';
import path from 'node:path';
import { RconClient, sleep } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';
const dir = path.resolve(process.argv[2] || DEFAULT_DIR);
const cfg = instanceConfig(dir);
const probe = JSON.parse(fs.readFileSync(path.join(dir, 'client-run', 'mcdev-probe.json'), 'utf8'));
const manual = path.join(dir, 'manual');
const rcon = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 35 });
await rcon.connect();
async function status() { const r = await fetch(`http://127.0.0.1:${probe.port}/status`, { headers: { 'X-Mcdev-Token': 'mcdev' } }); return (await r.json()).data; }
async function shot(name) { const r = await fetch(`http://127.0.0.1:${probe.port}/screenshot`, { headers: { 'X-Mcdev-Token': 'mcdev' } }); const buf = Buffer.from(await r.arrayBuffer()); fs.writeFileSync(path.join(manual, name), buf); return buf.length; }
const points = [
  { name: 'accept-01-gate-approach.png', x: -138, y: 101, z: 163, yaw: 180, pitch: -3, mode: 'survival', wait: 2400 },
  { name: 'accept-02-plaza-from-forecourt.png', x: -138, y: 101, z: 162, yaw: 180, pitch: 4, mode: 'survival', wait: 2400 },
  { name: 'accept-03-gate-from-plaza.png', x: -138, y: 101, z: 153, yaw: 0, pitch: -2, mode: 'survival', wait: 2400 },
  { name: 'accept-04-rowS-b5-facade.png', x: -136, y: 101, z: 151, yaw: 180, pitch: -4, mode: 'survival', wait: 2200 },
  { name: 'accept-05-rowS-west-b4.png', x: -154, y: 101, z: 147, yaw: 180, pitch: -14, mode: 'survival', wait: 2400 },
  { name: 'accept-06-rowS-east-b6.png', x: -121, y: 101, z: 147, yaw: 180, pitch: -14, mode: 'survival', wait: 2400 },
  { name: 'accept-07-rowN-redbrick-b2.png', x: -144, y: 101, z: 131, yaw: 180, pitch: -16, mode: 'survival', wait: 2400 },
  { name: 'accept-08-yard-walkway.png', x: -159, y: 101, z: 131, yaw: -90, pitch: -2, mode: 'survival', wait: 2400 },
  { name: 'accept-09-noticeboard-closeup.png', x: -138, y: 101, z: 157, yaw: 180, pitch: 3, mode: 'survival', wait: 2200 },
  { name: 'accept-10-activity-room.png', x: -127, y: 101, z: 162, yaw: 180, pitch: -6, mode: 'survival', wait: 2400 },
  { name: 'accept-11-fitness-corner.png', x: -140, y: 101, z: 153, yaw: -75, pitch: -5, mode: 'survival', wait: 2200 },
  { name: 'accept-12-tables-stools.png', x: -146, y: 101, z: 154, yaw: -70, pitch: 8, mode: 'survival', wait: 2200 },
  { name: 'accept-13-guard-gate.png', x: -131, y: 101, z: 162, yaw: 125, pitch: -4, mode: 'survival', wait: 2400 },
  { name: 'accept-14-garbage-station.png', x: -145, y: 101, z: 159, yaw: 90, pitch: -2, mode: 'survival', wait: 2200 },
  { name: 'accept-15-bike-shed.png', x: -153, y: 101, z: 133, yaw: 90, pitch: -6, mode: 'survival', wait: 2200 },
  { name: 'accept-16-overview-south.png', x: -138, y: 126, z: 180, yaw: 180, pitch: 24, mode: 'spectator', wait: 2600 },
  { name: 'accept-17-overview-southeast.png', x: -104, y: 124, z: 170, yaw: 135, pitch: 22, mode: 'spectator', wait: 2400 },
  { name: 'accept-18-overview-north.png', x: -136, y: 128, z: 104, yaw: 0, pitch: 26, mode: 'spectator', wait: 2400 },
];
const log = [];
for (const p of points) {
  await rcon.send(`gamemode ${p.mode} Dev`);
  await rcon.send(`tp Dev ${p.x} ${p.y} ${p.z} ${p.yaw} ${p.pitch}`);
  await sleep(p.wait);
  const bytes = await shot(p.name);
  const st = await status();
  log.push({ name: p.name, bytes, fps: st.fps, screen: st.screen || null, point: p });
  console.log(`${p.name} bytes=${bytes} fps=${st.fps}`);
}
await rcon.send('gamemode survival Dev');
await rcon.send('tp Dev -138 101 150 180 4');
rcon.close();
fs.writeFileSync(path.join(manual, 'accept-tour.json'), JSON.stringify({ generatedAt: new Date().toISOString(), points: log }, null, 2));
console.log('ACCEPT_TOUR_DONE ' + log.length);
