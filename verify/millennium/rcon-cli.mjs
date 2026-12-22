// t23 RCON 小工具：单条/批量发送命令并记录回执（仅 127.0.0.1 隔离实例）。
// 用法：
//   node rcon-cli.mjs --cmd "aidstudio list" [--cmd ...]
//   node rcon-cli.mjs --file cmds.json  (JSON: [{cmd, expect?}] 或字符串数组) [--out results.jsonl] [--quiet]
import fs from 'node:fs';
import path from 'node:path';
import { RconClient } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';

const args = process.argv.slice(2);
let dir = DEFAULT_DIR, out = null, quiet = false, file = null;
const cmds = [];
for (let i = 0; i < args.length; i++) {
  const a = args[i];
  if (a === '--dir') dir = args[++i];
  else if (a === '--out') out = args[++i];
  else if (a === '--file') file = args[++i];
  else if (a === '--cmd') cmds.push({ cmd: args[++i] });
  else if (a === '--quiet') quiet = true;
}
if (file) {
  const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
  for (const item of raw) cmds.push(typeof item === 'string' ? { cmd: item } : item);
}
const cfg = instanceConfig(dir);
const client = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password });
await client.connect();
const results = [];
let failed = 0;
for (const item of cmds) {
  const t0 = performance.now();
  let response = '', error = null;
  try { response = await client.send(item.cmd); } catch (e) { error = String(e.message || e); }
  const ms = Math.round((performance.now() - t0) * 10) / 10;
  const ok = error === null && (!item.expect || String(response).includes(item.expect));
  if (!ok) failed++;
  const rec = { cmd: item.cmd, ok, expect: item.expect, ms, response: error ?? String(response) };
  results.push(rec);
  if (!quiet) console.log(`${ok ? 'OK ' : 'FAIL'} [${ms} ms] ${item.cmd.length > 120 ? item.cmd.slice(0, 120) + '…' : item.cmd}\n    -> ${String(rec.response).replace(/\n/g, '\\n').slice(0, 500)}`);
}
client.close();
if (out) { fs.mkdirSync(path.dirname(path.resolve(out)), { recursive: true }); fs.writeFileSync(out, results.map(r => JSON.stringify(r)).join('\n') + '\n'); }
console.log(`RCON_DONE total=${cmds.length} failed=${failed}${out ? ' out=' + out : ''}`);
process.exitCode = failed ? 1 : 0;
