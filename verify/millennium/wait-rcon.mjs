// 等待隔离服务端 RCON 就绪并打印基础状态。
import { waitForRcon } from '../lib/rcon.mjs';
import { instanceConfig, DEFAULT_DIR } from './setup.mjs';
const cfg = instanceConfig(process.argv[2] || DEFAULT_DIR);
const timeoutMs = Number(process.argv[3] || 300000);
const c = await waitForRcon({ host: cfg.host, port: cfg.rconPort, password: cfg.password, timeoutMs, pollMs: 750 });
console.log('RCON_READY ' + cfg.host + ':' + cfg.rconPort);
for (const cmd of ['list', 'aidstudio list', 'aidstudio hdlist', 'aidstudio programs', 'aidstudio placements']) {
  try { console.log('> ' + cmd + '\n' + (await c.send(cmd))); } catch (e) { console.log('ERR ' + cmd + ': ' + e.message); }
}
c.close();
