import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseDesign, validateDesign, stringifyDesign, materialDesign } from '../../tools/lib/design.mjs';
import { generateHdSet, verifyHdManifest, HD_SIZES, HD_MAPS } from '../../tools/lib/hd-textures.mjs';
import { decodePngRgba, encodePng } from '../../tools/lib/png.mjs';
import { validateTerminalProgram } from '../../tools/presets/build-presets.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
export const VERIFY_ROOT = path.resolve(HERE, '..');
export const PROJECT_ROOT = path.resolve(HERE, '..', '..');
export const FIXTURE_SCHEMA = 'aidstudio.fullchain-fixture/1';
export const TRANSCRIPT_SCHEMA = 'aidstudio.rcon-transcript/1';
export const REPORT_SCHEMA = 'aidstudio.fullchain-report/1';
export const ASSERTIONS_SCHEMA = 'aidstudio.fullchain-assertions/1';
export const DEFAULT_INSTANCE_DIR = path.join(VERIFY_ROOT, 'out', 'fullchain');
export const DEFAULT_HOST = '127.0.0.1';
export const DEFAULT_SERVER_PORT = 25617;
export const DEFAULT_RCON_PORT = 25616;
export const DEFAULT_RCON_PASSWORD = 'aidstudio_fullchain_local_only';
export const PROGRAM_ID = 'hd_showcase';
export const DESIGN_IDS = Object.freeze({ material: 'material_0', object: 'lake_arch_screen' });
export const HD_KEYS = Object.freeze({
  material: 'material_0',
  object0: 'lake_arch_screen#0',
  object1: 'lake_arch_screen#1',
  ui: 'hd_showcase#ui',
  probe64: 'hd_64_probe',
});
export const COORDS = Object.freeze({
  // Default superflat: grass top at y=-61, so y=-60 is open air within spawn view distance.
  full: { x: 4, y: -60, z: 4 },
  slab: { x: 5, y: -60, z: 4 },
  stairs: { x: 6, y: -60, z: 4 },
  object: { x: 4, y: -60, z: 6 },
  redstone: { x: 3, y: -60, z: 4 },
});

function pos(coords) {
  return `${coords.x} ${coords.y} ${coords.z}`;
}

export function buildShowcaseProgram() {
  const doc = {
    schema: 'aidstudio.program/1',
    id: PROGRAM_ID,
    why: '已检查原版按钮、拉杆与简单 interaction：它们不能保存状态、定时刷新并驱动带高清材质图片的声明式界面；本程序专用于隔离测试实例的 HD 与界面全链路验收。',
    vars: {
      power: 0,
      powered: 'offline',
      ticks: 0,
      ping: 0,
      status: 'hd standby',
      heartbeat_token: 0,
      refresh_token: 0,
      last_ui_action: '',
      boots: 0,
    },
    handlers: [
      {
        on: 'use',
        do: [
          ['load', 'boots'], ['const', 1], ['add'], ['store', 'boots'],
          ['const', 'hd online'], ['store', 'status'],
          ['cancel_all'],
          ['schedule', 20, 'heartbeat'], ['store', 'heartbeat_token'],
          ['const', 'main'], ['act', 'open_ui', 1],
          ['act', 'refresh_ui', 0],
        ],
      },
      {
        on: 'redstone',
        do: [
          ['event', 'value'], ['to_int'], ['store', 'power'],
          ['load', 'power'], ['const', 8], ['ge'], ['jz', 12],
          ['const', 'online'], ['store', 'powered'],
          ['const', 'relay online'], ['store', 'status'],
          ['jmp', 16],
          ['const', 'offline'], ['store', 'powered'],
          ['const', 'relay offline'], ['store', 'status'],
          ['schedule', 10, 'ui_refresh'], ['store', 'refresh_token'],
          ['act', 'refresh_ui', 0],
        ],
      },
      {
        on: 'timer',
        do: [
          ['event', 'tag'], ['const', 'heartbeat'], ['eq'], ['jz', 12],
          ['load', 'ticks'], ['const', 1], ['add'], ['store', 'ticks'],
          ['schedule', 20, 'heartbeat'], ['store', 'heartbeat_token'],
          ['act', 'refresh_ui', 0],
          ['halt'],
          ['act', 'refresh_ui', 0],
        ],
      },
      {
        on: 'ui',
        do: [
          ['event', 'action'], ['store', 'last_ui_action'],
          ['event', 'action'], ['const', 'ping'], ['eq'], ['jz', 10],
          ['load', 'ping'], ['const', 1], ['add'], ['store', 'ping'],
          ['event', 'action'], ['const', 'set_status'], ['eq'], ['jz', 16],
          ['event', 'value'], ['store', 'status'],
          ['act', 'refresh_ui', 0],
        ],
      },
    ],
    screens: {
      main: {
        title: 'AidStudio 高清全链路面板 HD-1024',
        width: 368,
        height: 240,
        controls: [
          { id: 'hd_brick', type: 'image', image: 'hd:material_0', x: 8, y: 8, w: 128, h: 128 },
          { id: 'hd_card', type: 'image', image: 'hd:hd_showcase#ui', x: 144, y: 8, w: 96, h: 96 },
          { id: 'status', type: 'label', text: '状态', bind: 'status', x: 248, y: 8, w: 112, h: 16 },
          { id: 'power_label', type: 'label', text: '红石', bind: 'power', x: 248, y: 28, w: 112, h: 16 },
          { id: 'powered_label', type: 'label', text: '联机', bind: 'powered', x: 248, y: 48, w: 112, h: 16 },
          { id: 'ticks_label', type: 'label', text: '心跳', bind: 'ticks', x: 248, y: 68, w: 112, h: 16 },
          { id: 'ping_label', type: 'label', text: 'PING', bind: 'ping', x: 248, y: 88, w: 112, h: 16 },
          { id: 'hd_caption', type: 'label', text: 'HD: material_0 1024 · ui 256', x: 144, y: 108, w: 200, h: 16 },
          { id: 'ping_btn', type: 'button', text: 'PING', action: 'ping', x: 144, y: 132, w: 64, h: 20 },
          { id: 'status_input', type: 'input', text: '状态输入', action: 'set_status', x: 216, y: 132, w: 128, h: 20 },
          { id: 'last_action', type: 'label', text: '最近操作', bind: 'last_ui_action', x: 144, y: 160, w: 200, h: 16 },
          { id: 'boots_label', type: 'label', text: '启动次数', bind: 'boots', x: 144, y: 180, w: 120, h: 16 },
          { id: 'led', type: 'panel', bind: 'powered', x: 344, y: 8, w: 16, h: 16, animation: 'pulse' },
        ],
        animations: [
          { id: 'scanline', type: 'scanline', target: 'screen', duration: 40 },
          { id: 'led_pulse', type: 'pulse', target: 'led', duration: 20 },
        ],
      },
    },
  };
  validateTerminalProgram(doc);
  return doc;
}

export function loadFixtureDesigns() {
  const material = parseDesign(fs.readFileSync(path.join(PROJECT_ROOT, 'tools', 'examples', '02_material_smoked_clay.json'), 'utf8'));
  const object = parseDesign(fs.readFileSync(path.join(PROJECT_ROOT, 'tools', 'examples', '05_object_lake_arch_screen.json'), 'utf8'));
  validateDesign(material);
  validateDesign(object);
  if (material.id !== DESIGN_IDS.material || object.id !== DESIGN_IDS.object) throw new Error('样例设计 id 与夹具约定不一致');
  return { material, object };
}

function solidTexture(r, g, b, a) {
  const rgba = Buffer.alloc(16 * 16 * 4);
  for (let i = 0; i < 256; i++) {
    rgba[i * 4] = r;
    rgba[i * 4 + 1] = g;
    rgba[i * 4 + 2] = b;
    rgba[i * 4 + 3] = a;
  }
  return rgba;
}

/**
 * 服务端 RCON 单包命令上限约 1450 字节，完整 PBR 材质 JSON（含三图 base64）放不进 RCON 行；
 * 因此完整设计走 definefile，另用这份极小内联探针覆盖 greedy JSON 的 define/program 命令路径。
 */
export function buildInlineProbeDesign() {
  const albedo = solidTexture(176, 160, 140, 255);
  const normal = solidTexture(128, 128, 255, 255);
  const pbr = solidTexture(220, 210, 0, 0);
  for (let y = 0; y < 16; y++) {
    for (let x = 0; x < 16; x++) {
      if ((x + y) % 2 === 0) continue;
      const at = (y * 16 + x) * 4;
      for (const [buf, rgb] of [[albedo, [150, 134, 112]], [pbr, [190, 190, 0]]]) {
        buf[at] = rgb[0]; buf[at + 1] = rgb[1]; buf[at + 2] = rgb[2];
      }
    }
  }
  const doc = materialDesign({
    slot: 15, label: '内联探针',
    why: '已检查原版砖类三态：本定义仅用于验证 RCON 内联 define 命令路径，不用于实际放置或展示。',
    albedo, normal, pbr,
  });
  if (encodePng(albedo).length > 300) throw new Error('内联探针 albedo 应保持极小');
  return doc;
}

export function buildInlineProbeProgram() {
  const doc = {
    schema: 'aidstudio.program/1',
    id: 'inline_probe',
    why: '已检查原版按钮与拉杆仍不足：本程序仅用于验证 RCON 内联 program 命令路径，定义后立即删除，不绑定方块。',
    handlers: [{ on: 'use', do: [['const', 'probe'], ['drop'], ['halt']] }],
  };
  validateTerminalProgram(doc);
  return doc;
}

function hdPut(stepId, key, albedo, normal, pbr, channelSummary) {
  return {
    id: stepId,
    phase: 'main',
    type: 'exec',
    command: `aidstudio hdput ${key} ${albedo} ${normal} ${pbr}`,
    expect: { includes: [`已保存高清源 ${key} r1`, channelSummary] },
  };
}

export function buildCommands({ program }) {
  const C = COORDS;
  const cleanup = [];
  const addCleanup = (id, command) => cleanup.push({ id, phase: 'cleanup', type: 'exec', allowFailure: true, command });
  addCleanup('cleanup_unbind_full', `aidstudio unbind ${pos(C.full)}`);
  addCleanup('cleanup_unbind_object', `aidstudio unbind ${pos(C.object)}`);
  addCleanup('cleanup_remove_full', `aidstudio remove ${pos(C.full)}`);
  addCleanup('cleanup_remove_slab', `aidstudio remove ${pos(C.slab)}`);
  addCleanup('cleanup_remove_stairs', `aidstudio remove ${pos(C.stairs)}`);
  addCleanup('cleanup_remove_object', `aidstudio remove ${pos(C.object)}`);
  addCleanup('cleanup_redstone', `setblock ${pos(C.redstone)} minecraft:air`);
  for (const key of Object.values(HD_KEYS)) addCleanup(`cleanup_hd_${key.replace(/[^a-z0-9]+/gi, '_')}`, `aidstudio hdremove ${key}`);
  addCleanup('cleanup_delprogram', `aidstudio delprogram ${PROGRAM_ID}`);
  addCleanup('cleanup_delprogram_inline', 'aidstudio delprogram inline_probe');
  addCleanup('cleanup_delete_object_design', `aidstudio delete ${DESIGN_IDS.object}`);
  addCleanup('cleanup_delete_material_design', `aidstudio delete ${DESIGN_IDS.material}`);
  addCleanup('cleanup_delete_inline_design', 'aidstudio delete material_15');

  const inlineDesign = buildInlineProbeDesign();
  const inlineProgram = buildInlineProbeProgram();
  const main = [
    { id: 'define_inline_probe', phase: 'main', type: 'exec', command: `aidstudio define ${JSON.stringify(inlineDesign)}`, expect: { includes: ['已定义 material_15', '内联探针'] } },
    { id: 'delete_inline_probe', phase: 'main', type: 'exec', command: 'aidstudio delete material_15', expect: { includes: ['已删除定义 material_15'] } },
    { id: 'define_material_0', phase: 'main', type: 'exec', command: 'aidstudio definefile material_0', expect: { includes: ['已从 material_0.json', '定义 material_0'] } },
    { id: 'define_lake_arch_screen', phase: 'main', type: 'exec', command: 'aidstudio definefile lake_arch_screen', expect: { includes: ['已从 lake_arch_screen.json', '定义 lake_arch_screen'] } },
    hdPut('hdput_material_0_1024', HD_KEYS.material, 'hd_smoked-clay_albedo_1024.png', 'hd_smoked-clay_normal_1024.png', 'hd_smoked-clay_pbr_1024.png', 'albedo=1024px normal=1024px pbr=1024px'),
    hdPut('hdput_object0_mixed', HD_KEYS.object0, 'hd_lake-slate_albedo_1024.png', 'hd_lake-slate_normal_512.png', 'hd_lake-slate_pbr_256.png', 'albedo=1024px normal=512px pbr=256px'),
    hdPut('hdput_object1_512', HD_KEYS.object1, 'hd_smoked-clay_albedo_512.png', 'hd_smoked-clay_normal_512.png', 'hd_smoked-clay_pbr_512.png', 'albedo=512px normal=512px pbr=512px'),
    hdPut('hdput_ui_256', HD_KEYS.ui, 'hd_lake-slate_albedo_256.png', 'hd_lake-slate_normal_256.png', 'hd_lake-slate_pbr_256.png', 'albedo=256px normal=256px pbr=256px'),
    hdPut('hdput_probe_64', HD_KEYS.probe64, 'hd_smoked-clay_albedo_64.png', 'hd_smoked-clay_normal_64.png', 'hd_smoked-clay_pbr_64.png', 'albedo=64px normal=64px pbr=64px'),
    { id: 'place_full', phase: 'main', type: 'exec', command: `aidstudio place ${DESIGN_IDS.material} ${pos(C.full)}`, expect: { includes: [`已放置 ${DESIGN_IDS.material} 的标准 full @ ${pos(C.full)}`] } },
    { id: 'place_slab', phase: 'main', type: 'exec', command: `aidstudio place ${DESIGN_IDS.material} ${pos(C.slab)} slab`, expect: { includes: [`已放置 ${DESIGN_IDS.material} 的标准 slab @ ${pos(C.slab)}`] } },
    { id: 'place_stairs', phase: 'main', type: 'exec', command: `aidstudio place ${DESIGN_IDS.material} ${pos(C.stairs)} stairs`, expect: { includes: [`已放置 ${DESIGN_IDS.material} 的标准 stairs @ ${pos(C.stairs)}`] } },
    { id: 'place_object', phase: 'main', type: 'exec', command: `aidstudio place ${DESIGN_IDS.object} ${pos(C.object)}`, expect: { includes: [`已放置对象 ${DESIGN_IDS.object} @ ${pos(C.object)}`, '2×2×1'] } },
    { id: 'define_program_inline', phase: 'main', type: 'exec', command: `aidstudio program ${JSON.stringify(inlineProgram)}`, expect: { includes: ['已定义交互程序 inline_probe r1'] } },
    { id: 'delete_program_inline', phase: 'main', type: 'exec', command: 'aidstudio delprogram inline_probe', expect: { includes: ['已删除交互程序 inline_probe'] } },
    { id: 'define_program_hidden_showcase', phase: 'main', type: 'exec', command: `aidstudio programfile ${PROGRAM_ID}`, expect: { includes: [`已从 ${PROGRAM_ID}.json 定义交互程序 ${PROGRAM_ID} r1`, 'screens [main]'] } },
    { id: 'list_programs', phase: 'main', type: 'exec', command: 'aidstudio programs', expect: { includes: [`${PROGRAM_ID} r1`, 'screens [main]'] } },
    { id: 'bind_full', phase: 'main', type: 'exec', command: `aidstudio bind ${PROGRAM_ID} ${pos(C.full)}`, expect: { includes: [`已绑定交互程序 ${PROGRAM_ID} r1 到实例 ${pos(C.full)}`, '状态已重置'] } },
    { id: 'bind_object_anchor', phase: 'main', type: 'exec', command: `aidstudio bind ${PROGRAM_ID} ${pos(C.object)}`, expect: { includes: [`已绑定交互程序 ${PROGRAM_ID} r1 到实例 ${pos(C.object)}`, '状态已重置'] } },
    { id: 'list_placements', phase: 'main', type: 'exec', command: 'aidstudio placements', expect: { includes: [`${DESIGN_IDS.material} @ ${pos(C.full)}`, `${DESIGN_IDS.material} @ ${pos(C.slab)}`, `${DESIGN_IDS.material} @ ${pos(C.stairs)}`, `${DESIGN_IDS.object} @ ${pos(C.object)}`] } },
    {
      id: 'hdlist_after_upload', phase: 'main', type: 'exec', command: 'aidstudio hdlist',
      expect: {
        includes: [
          '高清源（5 个，估算显存 21.05/64.00 MiB）：',
          'material_0 r1 · albedo 1024px · normal 1024px · pbr 1024px',
          'lake_arch_screen#0 r1 · albedo 1024px · normal 512px · pbr 256px',
          'lake_arch_screen#1 r1 · albedo 512px · normal 512px · pbr 512px',
          'hd_showcase#ui r1 · albedo 256px · normal 256px · pbr 256px',
          'hd_64_probe r1 · albedo 64px · normal 64px · pbr 64px',
        ],
      },
    },
    { id: 'state_full_initial', phase: 'main', type: 'exec', command: `aidstudio state ${pos(C.full)}`, expect: { includes: [`程序 ${PROGRAM_ID} r1`, 'power = 0', 'status = hd standby', 'timers (0/8)', '(无)'] } },
    { id: 'state_object_placeholder_initial', phase: 'main', type: 'exec', command: `aidstudio state ${pos({ x: C.object.x + 1, y: C.object.y + 1, z: C.object.z })}`, expect: { includes: [`实例 ${pos(C.object)}（${DESIGN_IDS.object}）程序 ${PROGRAM_ID} r1`, 'status = hd standby'] } },
    { id: 'trigger_redstone_block', phase: 'main', type: 'exec', command: `setblock ${pos(C.redstone)} minecraft:redstone_block`, expect: { regex: ['Changed the block|已将方块|方块已更改'] } },
    {
      id: 'state_full_redstone_settled', phase: 'main', type: 'poll', pollAttempts: 40, intervalMs: 200,
      command: `aidstudio state ${pos(C.full)}`,
      expect: { includes: ['power = 15', 'powered = online', 'status = relay online', 'timers (0/8)'] },
    },
    {
      id: 'hdlist_final', phase: 'main', type: 'exec', command: 'aidstudio hdlist',
      expect: { includes: ['高清源（5 个，估算显存 21.05/64.00 MiB）：', 'material_0 r1', 'lake_arch_screen#0 r1', 'lake_arch_screen#1 r1', 'hd_showcase#ui r1', 'hd_64_probe r1'] },
    },
    { id: 'save_all', phase: 'main', type: 'exec', command: 'save-all flush', expect: { regex: ['Saved the game|已保存|保存'] } },
  ];
  return { cleanup, main, all: [...cleanup, ...main] };
}

export function buildAssertions() {
  return {
    schema: ASSERTIONS_SCHEMA,
    rcon: {
      forbiddenInAssertedResponses: ['定义失败：', '程序定义失败：', '绑定程序失败：', '高清源保存失败：', '未知或不完整的命令', 'Unknown or incomplete command', 'Incorrect argument'],
    },
    logs: [
      {
        id: 'server-log',
        phase: 'server',
        file: 'server-run/logs/latest.log',
        required: true,
        positive: [
          { name: 'server-started', regex: 'Done \\([0-9.]+s\\)! For help' },
        ],
        negative: [
          { name: 'no-program-aborted', regex: `aidstudio 程序 ${PROGRAM_ID} 事件 .* 已中止` },
          { name: 'no-program-dispatch-failure', regex: `aidstudio 程序 ${PROGRAM_ID} 分发事件 .* 失败` },
          { name: 'no-hd-save-failure', regex: '高清源保存失败' },
          { name: 'no-corrupt-design-skip', regex: '跳过损坏的 aidstudio|缺少必需的法线或 PBR 贴图' },
        ],
      },
      {
        id: 'client-log',
        phase: 'client-manual',
        file: 'client-run/logs/latest.log',
        required: false,
        positive: [
          { name: 'hd-shader-ready', regex: '\\[aidstudio\\]\\[hd-block\\] unified shader ready program=' },
          { name: 'hd-active-material_0', regex: '\\[aidstudio\\]\\[hd-block\\] HD active key=material_0 rev=1' },
          { name: 'hd-active-object0', regex: '\\[aidstudio\\]\\[hd-block\\] HD active key=lake_arch_screen#0 rev=1' },
          { name: 'hd-active-object1', regex: '\\[aidstudio\\]\\[hd-block\\] HD active key=lake_arch_screen#1 rev=1' },
        ],
        negative: [
          { name: 'no-hd-paint-failure', regex: 'aidstudio 高清图片绘制失败' },
          { name: 'no-hd-shader-unavailable', regex: 'aidstudio 高清图片着色器不可用' },
          { name: 'no-hd-block-draw-failure', regex: '\\[aidstudio\\]\\[hd-block\\] HD draw failed' },
          { name: 'no-hd-block-shader-failure', regex: '\\[aidstudio\\]\\[hd-block\\] shader compile failed' },
          { name: 'no-program-dispatch-failure', regex: `aidstudio 程序 ${PROGRAM_ID} 分发事件 .* 失败` },
        ],
      },
    ],
  };
}

function sha256(text) {
  return crypto.createHash('sha256').update(text).digest('hex');
}

function inspectHdDirectory(hdDir, manifest) {
  const files = [];
  for (const set of manifest.sets) {
    for (const map of HD_MAPS) {
      const entry = set.channels[map];
      const bytes = fs.readFileSync(path.join(hdDir, entry.file));
      const decoded = decodePngRgba(bytes);
      if (decoded.width !== set.size || decoded.height !== set.size) throw new Error(`HD PNG 尺寸错误 ${entry.file}`);
      files.push({ file: entry.file, map, preset: set.preset, size: set.size, bytes: bytes.length });
    }
  }
  return files;
}

export function assertSafeInstanceDir(instanceDir) {
  const resolved = path.resolve(instanceDir);
  if (resolved === path.parse(resolved).root) throw new Error('拒绝把文件系统根目录作为测试实例目录');
  if (resolved === PROJECT_ROOT || resolved === path.join(PROJECT_ROOT, 'run') || resolved === VERIFY_ROOT) {
    throw new Error(`拒绝把项目源码或原 run/ 目录作为隔离实例：${resolved}`);
  }
  if (resolved.split(path.sep).some((part) => part.toLowerCase() === '.minecraft')) {
    throw new Error('拒绝在真实用户 .minecraft 目录内创建或启动隔离测试实例');
  }
  return resolved;
}

function serverProperties({ serverPort, rconPort, rconPassword }) {
  return [
    '# Generated for isolated local AidStudio full-chain verification. Do not reuse this password outside loopback tests.',
    'allow-flight=false',
    'broadcast-rcon-to-ops=false',
    'difficulty=peaceful',
    'enable-command-block=true',
    'enable-query=false',
    'enable-rcon=true',
    'enforce-secure-profile=false',
    'enforce-whitelist=false',
    'force-gamemode=true',
    'function-permission-level=2',
    'gamemode=creative',
    'generate-structures=false',
    'generator-settings={}',
    'hardcore=false',
    'level-name=world',
    'level-seed=',
    'level-type=minecraft\\:flat',
    'max-players=2',
    'max-tick-time=60000',
    'motd=AidStudio isolated full-chain fixture (loopback only)',
    'network-compression-threshold=256',
    'online-mode=false',
    'op-permission-level=4',
    'pause-when-empty-seconds=0',
    'player-idle-timeout=0',
    'prevent-proxy-connections=false',
    'pvp=false',
    'rate-limit=0',
    `rcon.password=${rconPassword}`,
    `rcon.port=${rconPort}`,
    'require-resource-pack=false',
    'server-ip=127.0.0.1',
    `server-port=${serverPort}`,
    'simulation-distance=4',
    'spawn-animals=false',
    'spawn-monsters=false',
    'spawn-npcs=false',
    'spawn-protection=0',
    'sync-chunk-writes=false',
    'use-native-transport=true',
    'view-distance=4',
    'white-list=false',
    '',
  ].join('\n');
}

const CLIENT_OPTIONS = [
  'onboardAccessibility:false',
  'skipMultiplayerWarning:true',
  'pauseOnLostFocus:false',
  'renderDistance:4',
  'simulationDistance:4',
  'maxFps:60',
  'guiScale:3',
  'lang:zh_cn',
  'fullscreen:false',
  '',
].join('\n');

export function prepareFixture({
  instanceDir = DEFAULT_INSTANCE_DIR,
  serverPort = DEFAULT_SERVER_PORT,
  rconPort = DEFAULT_RCON_PORT,
  rconPassword = DEFAULT_RCON_PASSWORD,
} = {}) {
  const dir = assertSafeInstanceDir(instanceDir);
  for (const [name, value] of [['serverPort', serverPort], ['rconPort', rconPort]]) {
    if (!Number.isInteger(value) || value < 1024 || value > 65535) throw new RangeError(`${name} 须为 1024–65535 的整数`);
  }
  if (serverPort === rconPort) throw new RangeError('serverPort 与 rconPort 不能相同');
  if (typeof rconPassword !== 'string' || !/^[A-Za-z0-9_.-]{8,64}$/.test(rconPassword)) throw new RangeError('rconPassword 须为 8–64 位本地测试口令（字母数字_.-）');

  const serverRun = path.join(dir, 'server-run');
  const clientRun = path.join(dir, 'client-run');
  const stagingAid = path.join(dir, 'assets', 'world-aidstudio');
  const artifacts = path.join(dir, 'artifacts');
  const world = path.join(serverRun, 'world');
  const worldAid = path.join(world, 'aidstudio');
  const hdDir = path.join(worldAid, 'hd');
  const designsDir = path.join(worldAid, 'designs');
  const programsDir = path.join(worldAid, 'programs');
  for (const d of [serverRun, clientRun, artifacts, path.join(artifacts, 'designs'), path.join(artifacts, 'programs'), path.join(artifacts, 'hd'), hdDir, designsDir, programsDir, path.join(dir, 'logs')]) {
    fs.mkdirSync(d, { recursive: true });
  }

  const designs = loadFixtureDesigns();
  const program = buildShowcaseProgram();
  const inlineDesign = buildInlineProbeDesign();
  const inlineProgram = buildInlineProbeProgram();
  const hdManifest = generateHdSet({ outDir: hdDir, presets: ['smoked-clay', 'lake-slate'], sizes: HD_SIZES, name: 'hd' });
  const hdFiles = inspectHdDirectory(hdDir, hdManifest);
  if (hdFiles.length !== 24) throw new Error('HD 生成文件数应为 24');
  for (const hdFile of hdFiles) if (hdFile.bytes > 8 * 1024 * 1024) throw new Error(`${hdFile.file} 超过 8 MiB`);

  const materialText = stringifyDesign(designs.material);
  const objectText = stringifyDesign(designs.object);
  const programText = JSON.stringify(program);
  fs.writeFileSync(path.join(artifacts, 'designs', 'material_0.json'), `${materialText}\n`, 'utf8');
  fs.writeFileSync(path.join(artifacts, 'designs', 'lake_arch_screen.json'), `${objectText}\n`, 'utf8');
  fs.writeFileSync(path.join(designsDir, 'material_0.json'), `${materialText}\n`, 'utf8');
  fs.writeFileSync(path.join(designsDir, 'lake_arch_screen.json'), `${objectText}\n`, 'utf8');
  fs.writeFileSync(path.join(artifacts, 'programs', `${PROGRAM_ID}.json`), `${JSON.stringify(program, null, 2)}\n`, 'utf8');
  fs.writeFileSync(path.join(programsDir, `${PROGRAM_ID}.json`), `${programText}\n`, 'utf8');
  fs.writeFileSync(path.join(artifacts, 'designs', 'inline_probe_material_15.json'), `${stringifyDesign(inlineDesign)}\n`, 'utf8');
  fs.writeFileSync(path.join(artifacts, 'programs', 'inline_probe.json'), `${JSON.stringify(inlineProgram, null, 2)}\n`, 'utf8');
  fs.writeFileSync(path.join(artifacts, 'hd', 'manifest.json'), `${JSON.stringify(hdManifest, null, 2)}\n`, 'utf8');

  fs.writeFileSync(path.join(serverRun, 'eula.txt'), 'eula=true\n', 'utf8');
  fs.writeFileSync(path.join(serverRun, 'server.properties'), serverProperties({ serverPort, rconPort, rconPassword }), 'utf8');
  fs.writeFileSync(path.join(clientRun, 'options.txt'), CLIENT_OPTIONS, 'utf8');
  fs.writeFileSync(path.join(clientRun, 'README.txt'), [
    'AidStudio 隔离 Forge dev 客户端工作目录（由 verify/fullchain.mjs 生成）。',
    `连接方式：仅连本机 127.0.0.1:${serverPort}。不要在这里加入任何公网服务器地址。`,
    '真实 GPU 客户端验收需要人工启动、点击与截图，见 aidstudio-forge/docs/FULLCHAIN_TESTING.md。',
    '',
  ].join('\n'), 'utf8');

  const commands = buildCommands({ program });
  const assertions = buildAssertions();
  fs.writeFileSync(path.join(artifacts, 'rcon-commands.json'), `${JSON.stringify({ schema: 'aidstudio.rcon-commands/1', host: DEFAULT_HOST, port: rconPort, commands }, null, 2)}\n`, 'utf8');
  const text = [];
  for (const step of commands.all) {
    const shown = step.command.length > 180 ? `${step.command.slice(0, 177)}...` : step.command;
    text.push(`# [${step.phase}${step.allowFailure ? '/allow-failure' : ''}] ${step.id}${step.expect ? ` -> ${JSON.stringify(step.expect)}` : ''}`);
    text.push(`/${shown}`);
  }
  fs.writeFileSync(path.join(artifacts, 'rcon-commands.txt'), `${text.join('\n')}\n`, 'utf8');
  fs.writeFileSync(path.join(artifacts, 'assertions.json'), `${JSON.stringify(assertions, null, 2)}\n`, 'utf8');
  // Keep a pristine staged copy outside server-run/world so serve can recreate a fresh world without losing HD/design/program inputs.
  fs.rmSync(stagingAid, { recursive: true, force: true });
  fs.mkdirSync(path.dirname(stagingAid), { recursive: true });
  fs.cpSync(worldAid, stagingAid, { recursive: true });

  const fixture = {
    schema: FIXTURE_SCHEMA,
    generator: 'verify/fullchain.mjs',
    isolated: true,
    createdAt: new Date().toISOString(),
    host: DEFAULT_HOST,
    serverPort,
    rconPort,
    rconPassword,
    paths: {
      instanceDir: dir,
      serverRun: 'server-run',
      clientRun: 'client-run',
      hdDir: 'server-run/world/aidstudio/hd',
      stagedAidstudio: 'assets/world-aidstudio',
      rconCommands: 'artifacts/rcon-commands.json',
      assertions: 'artifacts/assertions.json',
      transcript: 'logs/rcon-transcript.json',
      report: 'logs/report.json',
      clientLog: 'client-run/logs/latest.log',
    },
    coords: COORDS,
    keys: HD_KEYS,
    designIds: DESIGN_IDS,
    programId: PROGRAM_ID,
    hd: {
      schema: hdManifest.schema,
      sets: hdManifest.sets.map((s) => ({ preset: s.preset, size: s.size, estimatedVramBytes: s.estimatedVramBytes, files: s.files })),
      mixedVariants: hdManifest.mixedVariants,
      totalFiles: hdFiles.length,
      totalBytes: hdFiles.reduce((sum, f) => sum + f.bytes, 0),
      totalEstimatedVramBytes: [
        hdManifest.sets.find((s) => s.preset === 'smoked-clay' && s.size === 1024).estimatedVramBytes,
        hdManifest.mixedVariants.find((m) => m.name === 'lake-slate_a1024_n512_p256').estimatedVramBytes,
        hdManifest.sets.find((s) => s.preset === 'smoked-clay' && s.size === 512).estimatedVramBytes,
        hdManifest.sets.find((s) => s.preset === 'lake-slate' && s.size === 256).estimatedVramBytes,
        hdManifest.sets.find((s) => s.preset === 'smoked-clay' && s.size === 64).estimatedVramBytes,
      ].reduce((a, b) => a + b, 0),
    },
    commandCounts: { cleanup: commands.cleanup.length, main: commands.main.length, total: commands.all.length },
    safety: {
      loopbackOnly: true,
      bindsServerIp127001: true,
      neverModifyUserMinecraft: true,
      neverConnectProduction: true,
      productionPorts: [25565, 25575],
    },
  };
  const fixtureText = `${JSON.stringify(fixture, null, 2)}\n`;
  fs.writeFileSync(path.join(dir, 'fixture.json'), fixtureText, 'utf8');
  fixture.sha256 = {
    hdManifest: sha256(JSON.stringify(hdManifest)),
    materialDesign: sha256(materialText),
    objectDesign: sha256(objectText),
    program: sha256(programText),
  };
  fs.writeFileSync(path.join(dir, 'fixture.json'), `${JSON.stringify(fixture, null, 2)}\n`, 'utf8');
  return fixture;
}

export function readFixture(instanceDir) {
  const dir = assertSafeInstanceDir(instanceDir);
  const file = path.join(dir, 'fixture.json');
  if (!fs.existsSync(file)) throw new Error(`找不到夹具元数据：${file}；先运行 node verify/fullchain.mjs prepare --instance <dir>`);
  const fixture = JSON.parse(fs.readFileSync(file, 'utf8'));
  if (fixture.schema !== FIXTURE_SCHEMA) throw new Error(`fixture schema 不匹配：${String(fixture.schema)}`);
  if (fixture.host !== DEFAULT_HOST || fixture.safety?.loopbackOnly !== true) throw new Error('夹具安全标记异常：必须仅指向 127.0.0.1');
  return { dir, fixture };
}

/** Recreates a clean isolated world and restores staged design/program/HD input files into server-run/world/aidstudio. */
export function restoreWorldAssets(instanceDir) {
  const { dir, fixture } = readFixture(instanceDir);
  const serverRun = path.join(dir, 'server-run');
  const world = path.join(serverRun, 'world');
  const stagingAid = path.join(dir, fixture.paths.stagedAidstudio);
  if (!fs.existsSync(stagingAid)) throw new Error(`缺少暂存资材目录：${stagingAid}；请重新 prepare`);
  if (!world.startsWith(serverRun + path.sep)) throw new Error('隔离世界路径异常，拒绝重置');
  if (fs.existsSync(world)) fs.rmSync(world, { recursive: true, force: true });
  fs.mkdirSync(path.join(world, 'aidstudio'), { recursive: true });
  fs.cpSync(stagingAid, path.join(world, 'aidstudio'), { recursive: true });
  return world;
}

function matches(expect, response) {
  if (!expect) return true;
  const out = String(response ?? '').replace(/\r\n/g, '\n');
  for (const needle of expect.includes ?? []) if (!out.includes(needle)) return false;
  for (const pattern of expect.regex ?? []) if (!new RegExp(pattern).test(out)) return false;
  for (const needle of expect.notIncludes ?? []) if (out.includes(needle)) return false;
  return true;
}

export function evaluateTranscript(commands, transcript, assertions = buildAssertions()) {
  const byId = new Map((transcript?.results ?? []).map((r) => [r.id, r]));
  const failures = [];
  let checked = 0;
  const main = commands.main ?? commands.all.filter((c) => c.phase !== 'cleanup');
  for (const step of main) {
    checked++;
    const result = byId.get(step.id);
    if (!result) {
      failures.push({ step: step.id, reason: 'missing-result' });
      continue;
    }
    if (result.status !== 'ok') {
      failures.push({ step: step.id, reason: `status=${result.status}`, attempts: result.attempts, response: result.response });
      continue;
    }
    const response = String(result.response ?? '');
    if (!matches(step.expect, response)) {
      failures.push({ step: step.id, reason: 'expectation-mismatch', expect: step.expect, response });
      continue;
    }
    for (const forbidden of assertions.rcon?.forbiddenInAssertedResponses ?? []) {
      if (response.includes(forbidden)) {
        failures.push({ step: step.id, reason: `forbidden:${forbidden}`, response });
        break;
      }
    }
  }
  return { ok: failures.length === 0, checked, total: main.length, failures };
}

export function evaluateLog(logFile, spec, baseDir) {
  const target = path.resolve(baseDir, spec.file);
  if (!fs.existsSync(target)) {
    return { id: spec.id, phase: spec.phase, path: spec.file, ok: !spec.required, skipped: true, checked: 0, failures: [] };
  }
  const text = fs.readFileSync(target, 'utf8');
  const failures = [];
  let checked = 0;
  for (const rule of spec.positive ?? []) {
    checked++;
    if (!new RegExp(rule.regex, 'm').test(text)) failures.push({ name: rule.name, kind: 'missing-positive', regex: rule.regex });
  }
  for (const rule of spec.negative ?? []) {
    checked++;
    if (new RegExp(rule.regex, 'm').test(text)) failures.push({ name: rule.name, kind: 'matched-negative', regex: rule.regex });
  }
  return { id: spec.id, phase: spec.phase, path: spec.file, ok: failures.length === 0, skipped: false, checked, failures };
}

export function evaluateFixture({ instanceDir, transcript, clientLog } = {}) {
  const { dir, fixture } = readFixture(instanceDir);
  const commands = JSON.parse(fs.readFileSync(path.join(dir, fixture.paths.rconCommands), 'utf8')).commands;
  const assertions = JSON.parse(fs.readFileSync(path.join(dir, fixture.paths.assertions), 'utf8'));
  const transcriptPath = transcript ? path.resolve(transcript) : path.join(dir, fixture.paths.transcript);
  if (!fs.existsSync(transcriptPath)) throw new Error(`找不到 RCON 记录：${transcriptPath}`);
  const record = JSON.parse(fs.readFileSync(transcriptPath, 'utf8'));
  if (record.schema !== TRANSCRIPT_SCHEMA) throw new Error('RCON 记录 schema 不匹配');
  if (record.host !== DEFAULT_HOST) throw new Error('RCON 记录不是回环测试实例');
  const rcon = evaluateTranscript(commands, record, assertions);
  const logs = [];
  for (const spec of assertions.logs ?? []) {
    if (spec.phase === 'server') logs.push(evaluateLog(dir, spec, dir));
    else if (clientLog) {
      const custom = path.resolve(clientLog);
      const text = fs.existsSync(custom) ? fs.readFileSync(custom, 'utf8') : '';
      const failures = [];
      let checked = 0;
      for (const rule of spec.positive ?? []) { checked++; if (!new RegExp(rule.regex, 'm').test(text)) failures.push({ name: rule.name, kind: 'missing-positive', regex: rule.regex }); }
      for (const rule of spec.negative ?? []) { checked++; if (new RegExp(rule.regex, 'm').test(text)) failures.push({ name: rule.name, kind: 'matched-negative', regex: rule.regex }); }
      logs.push({ id: spec.id, phase: spec.phase, path: custom, ok: failures.length === 0, skipped: false, checked, failures });
    } else logs.push(evaluateLog(dir, spec, dir));
  }
  const ok = rcon.ok && logs.every((entry) => entry.ok);
  const report = {
    schema: REPORT_SCHEMA,
    generatedAt: new Date().toISOString(),
    instanceDir: dir,
    source: 'offline-assertion',
    ok,
    rcon: {
      host: record.host, port: record.port, transcript: transcriptPath,
      total: rcon.total, passed: rcon.total - rcon.failures.length, failed: rcon.failures.length,
      failures: rcon.failures,
    },
    logs,
  };
  return report;
}

export function summarizeReport(report) {
  return {
    ok: report.ok,
    rconPassed: report.rcon.passed,
    rconTotal: report.rcon.total,
    rconFailed: report.rcon.failed,
    logFailures: report.logs.filter((l) => !l.ok).map((l) => ({ id: l.id, failures: l.failures })),
    skippedLogs: report.logs.filter((l) => l.skipped).map((l) => l.id),
  };
}

export function validateFixtureOffline(instanceDir) {
  const { dir, fixture } = readFixture(instanceDir);
  const problems = [];
  const hdManifestPath = path.join(dir, fixture.paths.stagedAidstudio, 'hd', 'manifest.json');
  const hdCheck = verifyHdManifest(hdManifestPath, { decode: true });
  if (!hdCheck.ok) problems.push(...hdCheck.problems.map((p) => `HD: ${p}`));
  const designs = loadFixtureDesigns();
  for (const [name, doc] of Object.entries(designs)) {
    try { validateDesign(doc); } catch (error) { problems.push(`design ${name}: ${error.message}`); }
    const stored = fs.readFileSync(path.join(dir, 'artifacts', 'designs', `${doc.id === 'material_0' ? 'material_0' : 'lake_arch_screen'}.json`), 'utf8').trim();
    if (stored !== JSON.stringify(doc)) problems.push(`design ${name} 与样例不一致`);
  }
  const program = JSON.parse(fs.readFileSync(path.join(dir, 'artifacts', 'programs', `${PROGRAM_ID}.json`), 'utf8'));
  try { validateTerminalProgram(program); } catch (error) { problems.push(`program: ${error.message}`); }
  if (JSON.stringify(program) !== JSON.stringify(buildShowcaseProgram())) problems.push('program 与生成器不一致');
  const screen = program.screens.main;
  const serialized = JSON.stringify(screen);
  if (serialized.length > 4096) problems.push(`screens.main ${serialized.length} 字符超过 4096`);
  if (!screen.controls.some((c) => c.type === 'image' && c.image === 'hd:material_0')) problems.push('屏幕缺少 hd:material_0 图片控件');
  if (!screen.controls.some((c) => c.type === 'image' && c.image === 'hd:hd_showcase#ui')) problems.push('屏幕缺少 hd:hd_showcase#ui 图片控件');
  const programText = JSON.stringify(program);
  const commandSet = JSON.parse(fs.readFileSync(path.join(dir, fixture.paths.rconCommands), 'utf8'));
  const mainCommands = commandSet.commands.main;
  for (const required of ['define ', 'hdput ', 'place ', 'bind ', 'program ']) {
    if (!mainCommands.some((c) => c.command.startsWith(`aidstudio ${required}`))) problems.push(`命令序列缺少 ${required.trim()} 阶段`);
  }
  for (const key of Object.values(HD_KEYS)) {
    const put = mainCommands.find((c) => c.command.startsWith(`aidstudio hdput ${key} `));
    if (!put) {
      problems.push(`缺少 hdput 命令：${key}`);
      continue;
    }
    const files = put.command.split(/\s+/).slice(3);
    if (files.length !== 3) problems.push(`hdput ${key} 文件参数数量不是 3`);
    for (const file of files) {
      if (!/^[A-Za-z0-9_.-]{1,64}\.png$/.test(file) || file.includes('..')) problems.push(`hdput ${key} 文件名校验失败 ${file}`);
      if (!fs.existsSync(path.join(dir, fixture.paths.hdDir, file))) problems.push(`hdput ${key} 源文件不存在 ${file}`);
    }
    if (!put.expect?.includes?.some((needle) => needle.includes(`已保存高清源 ${key}`))) problems.push(`hdput ${key} 缺少成功反馈断言`);
  }
  if (!mainCommands.some((c) => c.command === `aidstudio programfile ${PROGRAM_ID}`)) problems.push('命令序列缺少 programfile hd_showcase');
  const storedProgram = fs.readFileSync(path.join(dir, 'server-run', 'world', 'aidstudio', 'programs', `${PROGRAM_ID}.json`), 'utf8').trim();
  if (storedProgram !== programText) problems.push('服务端 programs 文件与程序 JSON 不一致');
  if (!mainCommands.some((c) => c.command.startsWith('aidstudio program '))) problems.push('命令序列缺少内联 program 探针');
  if (!mainCommands.some((c) => c.command.startsWith('aidstudio define '))) problems.push('命令序列缺少内联 define 探针');
  for (const step of [...commandSet.commands.cleanup, ...commandSet.commands.main]) {
    if (Buffer.byteLength(step.command, 'utf8') > 1400) problems.push(`RCON 命令 ${step.id} 超过 1400 字节安全上限（Minecraft RCON 单包上限约 1450）`);
  }
  const props = fs.readFileSync(path.join(dir, 'server-run', 'server.properties'), 'utf8');
  for (const [key, expected] of [
    ['server-ip', '127.0.0.1'], ['online-mode', 'false'], ['enable-rcon', 'true'], ['level-name', 'world'],
    ['server-port', String(fixture.serverPort)], ['rcon.port', String(fixture.rconPort)], ['rcon.password', fixture.rconPassword],
  ]) {
    const line = props.split(/\r?\n/).find((l) => l.startsWith(`${key}=`));
    if (line !== `${key}=${expected}`) problems.push(`server.properties ${key} 期望 ${expected}，实际 ${line ?? '(缺失)'}`);
  }
  if (!props.includes('server-ip=127.0.0.1')) problems.push('server.properties 未绑定回环地址');
  if (fixture.hd.totalEstimatedVramBytes > 64 * 1024 * 1024) problems.push('夹具预估 HD 显存超过 64 MiB 服务端估算上限');
  return {
    ok: problems.length === 0,
    instanceDir: dir,
    hdChecked: hdCheck.checked,
    commandCounts: fixture.commandCounts,
    programChars: programText.length,
    screenChars: serialized.length,
    problems,
  };
}
