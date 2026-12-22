// t23 阶段③ 施工执行器：把 build-commands.json 按序经本地 RCON 发送给隔离服务端，写逐条回执。
// 用法：node build-runner.mjs [--dir D] [--from N] [--limit N]
import fs from 'node:fs';
import path from 'node:path';
import { RconClient, sleep } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';

const args = process.argv.slice(2);
const val = (n, d) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : d; };
const dir = path.resolve(val('--dir', DEFAULT_DIR));
const from = Number(val('--from', '0'));
const limit = Number(val('--limit', '1000000'));
const cfg = instanceConfig(dir);
const commands = JSON.parse(fs.readFileSync(path.join(dir, 'plan', 'build-commands.json'), 'utf8'));
const receiptDir = path.join(dir, 'logs');
fs.mkdirSync(receiptDir, { recursive: true });
const receiptPath = path.join(receiptDir, 'build-receipt.jsonl');
const summaryPath = path.join(receiptDir, 'build-receipt-summary.json');

let rcon = await connect();
async function connect() {
  const c = new RconClient({ host: cfg.host, port: cfg.rconPort, password: cfg.password, idleMs: 2, requestTimeoutMs: 10000, connectTimeoutMs: 5000 });
  await c.connect();
  return c;
}
function classify(cmd, response) {
  const r = String(response ?? '');
  if (cmd.startsWith('aidstudio place ')) return r.includes('已放置');
  if (cmd.startsWith('setblock ') || cmd.startsWith('setblock\u0020')) return r.includes('Changed the block') || r.includes('Successfully');
  if (cmd.startsWith('fill ')) return r.includes('Successfully filled') || r.includes('No blocks were filled');
  return true;
}
const startAll = Date.now();
let sent = 0, bad = 0;
const end = Math.min(commands.length, from + limit);
const out = fs.openSync(receiptPath, from === 0 ? 'w' : 'a');
for (let i = from; i < end; i++) {
  const item = commands[i];
  let response = '', error = null, ok = false;
  for (let attempt = 0; attempt < 2 && !ok; attempt++) {
    const t0 = performance.now();
    try {
      response = String(await rcon.send(item.cmd));
      error = null;
    } catch (e) {
      error = String(e.message || e);
      try { rcon.close(); } catch { /* ignore */ }
      await sleep(300);
      try { rcon = await connect(); } catch (e2) { error += ' | reconnect: ' + String(e2.message || e2); }
    }
    const ms = Math.round((performance.now() - t0) * 10) / 10;
    ok = error === null && classify(item.cmd, response);
    if (ok) {
      fs.writeSync(out, JSON.stringify({ i, group: item.group, cmd: item.cmd, ok: true, ms, response: response.slice(0, 220) }) + '\n');
      sent++;
      if (ms > 1000) console.log(`[slow] #${i} ${ms}ms ${item.cmd.slice(0, 80)}`);
      break;
    }
    fs.writeSync(out, JSON.stringify({ i, group: item.group, cmd: item.cmd, ok: false, attempt, ms, error, response: String(response).slice(0, 400) }) + '\n');
  }
  if (!ok) { bad++; if (bad <= 25) console.log(`FAIL #${i} [${item.group}] ${item.cmd.slice(0, 110)} -> ${error || response}`); }
  if ((i - from + 1) % 500 === 0 || i === end - 1) {
    console.log(`progress ${i + 1}/${end} elapsed=${((Date.now() - startAll) / 1000).toFixed(1)}s okSent=${sent} bad=${bad}`);
  }
}
fs.closeSync(out);
rcon.close();
const summary = { totalCommands: commands.length, from, to: end - 1, sent, bad, elapsedMs: Date.now() - startAll, receipt: receiptPath };
fs.writeFileSync(summaryPath, JSON.stringify(summary, null, 2));
console.log('BUILD_DONE ' + JSON.stringify(summary));
process.exitCode = bad ? 1 : 0;
