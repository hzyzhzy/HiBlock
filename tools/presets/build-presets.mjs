#!/usr/bin/env node
// Generates the aidstudio.preset sample files under tools/presets/.
// Only offline JSON generation/validation; no server or network access.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { brickMaps } from '../lib/textures.mjs';
import { materialDesign } from '../lib/design.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));

export const PROGRAM_SCHEMA = 'aidstudio.program/1';
export const TERMINAL_FILE = 'computer_terminal.json';
export const STANDARD_BLOCK_FILE = 'standard_block_quick_interaction.json';

const LIMITS = Object.freeze({
  MAX_JSON_CHARS: 16384,
  MAX_VARS: 16,
  MAX_HANDLERS: 12,
  MAX_CODE_PER_HANDLER: 256,
  MAX_TOTAL_CODE: 1024,
  MAX_STACK: 32,
  MAX_STEPS: 512,
  MAX_TIMERS: 8,
  MAX_DELAY_TICKS: 72000,
  MAX_STRING: 160,
  MAX_ACTION_ARITY: 8,
  MAX_SCREENS: 8,
  MAX_SCREEN_JSON_CHARS: 4096,
  MAX_UI_DEPTH: 8,
  MAX_UI_NODES: 512,
  MAX_UI_ARRAY: 32,
  MAX_UI_OBJECT_KEYS: 32,
});

const EVENTS = new Set(['use', 'attack', 'step', 'leave', 'neighbor', 'redstone', 'timer', 'ui']);
const EVENT_PARAMS = new Set(['player', 'entity', 'entity_id', 'block', 'value', 'control', 'action', 'tag', 'token', 'hand', 'sneaking', 'side', 'power', 'ui', 'neighbor']);
// Mirrors BuiltinActions.install() in the Forge server (name -> arity).
const ACTIONS = new Map([
  ['message', 1], ['title', 2], ['sound', 3], ['particle', 5],
  ['open_ui', 1], ['refresh_ui', 0], ['close_ui', 0],
  ['place_own', 4], ['set_own_block', 4], ['launch_projectile', 4],
]);
const NULLARY = new Set(['to_int', 'drop', 'dup', 'add', 'sub', 'mul', 'div', 'mod', 'neg', 'cat', 'eq', 'ne', 'lt', 'le', 'gt', 'ge', 'not', 'and', 'or', 'halt', 'cancel', 'cancel_all']);
const JUMPS = new Set(['jmp', 'jz', 'jnz']);
const UI_KEY_PATTERN = /^[A-Za-z][A-Za-z0-9_-]{0,23}$/;
const UI_DENY_KEYS = new Set(['eval', 'script', 'javascript', 'js', 'command', 'cmd', 'exec', 'run', 'import', 'require', 'class', 'function', 'url', 'href', 'src', 'html', '__proto__', 'prototype', 'constructor']);
const VAR_PATTERN = /^[a-z][a-z0-9_]{0,15}$/;

function fail(message) {
  throw new Error(`preset 校验失败：${message}`);
}

function validateUiNode(node, depth, counter, uiId) {
  counter.nodes += 1;
  if (counter.nodes > LIMITS.MAX_UI_NODES) fail(`screens[${uiId}] 节点数超过 ${LIMITS.MAX_UI_NODES}`);
  if (depth > LIMITS.MAX_UI_DEPTH) fail(`screens[${uiId}] 嵌套超过 ${LIMITS.MAX_UI_DEPTH}`);
  if (Array.isArray(node)) {
    if (node.length > LIMITS.MAX_UI_ARRAY) fail(`screens[${uiId}] 数组超过 ${LIMITS.MAX_UI_ARRAY} 项`);
    for (const child of node) validateUiNode(child, depth + 1, counter, uiId);
    return;
  }
  if (node !== null && typeof node === 'object') {
    const keys = Object.keys(node);
    if (keys.length > LIMITS.MAX_UI_OBJECT_KEYS) fail(`screens[${uiId}] 对象键超过 ${LIMITS.MAX_UI_OBJECT_KEYS}`);
    for (const key of keys) {
      if (!UI_KEY_PATTERN.test(key)) fail(`screens[${uiId}] 非法 UI 键 ${key}`);
      if (UI_DENY_KEYS.has(key.toLowerCase())) fail(`screens[${uiId}] 被禁止的 UI 键 ${key}`);
      validateUiNode(node[key], depth + 1, counter, uiId);
    }
    return;
  }
  if (typeof node === 'string') {
    if (node.length > LIMITS.MAX_STRING) fail(`screens[${uiId}] 字符串超过 ${LIMITS.MAX_STRING}`);
  } else if (typeof node === 'number') {
    if (!Number.isFinite(node)) fail(`screens[${uiId}] 数值必须有限`);
  } else if (typeof node !== 'boolean') {
    fail(`screens[${uiId}] 只允许对象/数组/字符串/有限数/布尔，found ${node === null ? 'null' : typeof node}`);
  }
}

/** Offline mirror of the structural part of ProgramCodec.parse for this sample; not a replacement for server validation. */
export function validateTerminalProgram(doc) {
  if (doc === null || typeof doc !== 'object' || Array.isArray(doc)) fail('程序顶层必须是对象');
  const allowedRoot = new Set(['schema', 'id', 'why', 'vars', 'handlers', 'screens']);
  for (const key of Object.keys(doc)) if (!allowedRoot.has(key)) fail(`未知顶层字段 ${key}`);
  if (doc.schema !== PROGRAM_SCHEMA) fail(`schema 必须是 ${PROGRAM_SCHEMA}`);
  if (!/^[a-z][a-z0-9_]{1,31}$/.test(doc.id ?? '')) fail('非法程序 id');
  if (typeof doc.why !== 'string' || doc.why.trim().length < 8 || doc.why.length > 256) fail('why 长度须 8..256');
  const compact = JSON.stringify(doc);
  if (compact.length > LIMITS.MAX_JSON_CHARS) fail(`程序 JSON ${compact.length} 字符超过 ${LIMITS.MAX_JSON_CHARS}`);
  const vars = doc.vars ?? {};
  const varNames = new Set(Object.keys(vars));
  if (varNames.size > LIMITS.MAX_VARS) fail('变量超过 16 个');
  for (const [name, value] of Object.entries(vars)) {
    if (!VAR_PATTERN.test(name)) fail(`非法变量名 ${name}`);
    if (typeof value === 'string') {
      if (value.length > LIMITS.MAX_STRING) fail(`变量 ${name} 字符串超过 ${LIMITS.MAX_STRING}`);
    } else if (typeof value !== 'number' || !Number.isInteger(value) || Math.abs(value) > 1_000_000_000) {
      fail(`变量 ${name} 初始值须为整数(±1e9)或字符串(≤160)`);
    }
  }
  if (!Array.isArray(doc.handlers) || doc.handlers.length < 1 || doc.handlers.length > LIMITS.MAX_HANDLERS) fail('handlers 数量须 1..12');
  let totalInstructions = 0;
  for (const [h, handler] of doc.handlers.entries()) {
    const where = `handlers[${h}]`;
    if (!handler || typeof handler !== 'object' || Array.isArray(handler)) fail(`${where} 须为对象`);
    for (const key of Object.keys(handler)) if (key !== 'on' && key !== 'do') fail(`${where} 未知字段 ${key}`);
    if (!EVENTS.has(handler.on)) fail(`${where}.on 非法事件 ${handler.on}`);
    if (!Array.isArray(handler.do) || handler.do.length < 1 || handler.do.length > LIMITS.MAX_CODE_PER_HANDLER) fail(`${where}.do 指令数越界`);
    totalInstructions += handler.do.length;
    for (const [i, ins] of handler.do.entries()) {
      const at = `${where}.do[${i}]`;
      if (!Array.isArray(ins) || ins.length < 1 || typeof ins[0] !== 'string') fail(`${at} 必须是 [操作码,...]`);
      const [op, ...args] = ins;
      if (op === 'const') {
        if (args.length !== 1) fail(`${at} const 参数个数错误`);
        if (typeof args[0] === 'string') {
          if (args[0].length > LIMITS.MAX_STRING) fail(`${at} 常量字符串过长`);
        } else if (typeof args[0] !== 'number' || !Number.isInteger(args[0]) || Math.abs(args[0]) > 1_000_000_000) {
          fail(`${at} const 须为整数或字符串`);
        }
      } else if (op === 'load' || op === 'store') {
        if (args.length !== 1 || typeof args[0] !== 'string' || !varNames.has(args[0])) fail(`${at} 变量未声明`);
      } else if (op === 'event') {
        if (args.length !== 1 || !EVENT_PARAMS.has(args[0])) fail(`${at} 事件参数不允许`);
      } else if (op === 'act') {
        if (args.length !== 2) fail(`${at} act 需要 [动作名,参数个数]`);
        const [actionId, arity] = args;
        if (!ACTIONS.has(actionId)) fail(`${at} 未注册内建动作 ${actionId}`);
        if (!Number.isInteger(arity) || arity !== ACTIONS.get(actionId)) fail(`${at} 动作 ${actionId} 元数不匹配`);
      } else if (op === 'schedule') {
        if (args.length < 1 || args.length > 2) fail(`${at} schedule 参数个数错误`);
        if (!Number.isInteger(args[0]) || args[0] < 1 || args[0] > LIMITS.MAX_DELAY_TICKS) fail(`${at} schedule 延迟越界`);
        if (args.length === 2 && (typeof args[1] !== 'string' || !/^[a-z0-9_.-]{0,32}$/.test(args[1]))) fail(`${at} schedule 标签非法`);
      } else if (NULLARY.has(op)) {
        if (args.length !== 0) fail(`${at} ${op} 无参数`);
      } else if (JUMPS.has(op)) {
        if (args.length !== 1 || !Number.isInteger(args[0]) || args[0] < 0 || args[0] > handler.do.length) fail(`${at} 跳转目标越界`);
      } else {
        fail(`${at} 未知操作码 ${op}`);
      }
    }
  }
  if (totalInstructions > LIMITS.MAX_TOTAL_CODE) fail(`总指令数超过 ${LIMITS.MAX_TOTAL_CODE}`);
  const screens = doc.screens ?? {};
  const screenIds = Object.keys(screens);
  if (screenIds.length > LIMITS.MAX_SCREENS) fail('screens 超过 8 个');
  const counter = { nodes: 0 };
  for (const uiId of screenIds) {
    if (!/^[a-z0-9_.-]{1,32}$/.test(uiId)) fail(`非法 uiId ${uiId}`);
    const screen = screens[uiId];
    if (screen === null || typeof screen !== 'object' || Array.isArray(screen)) fail(`screens[${uiId}] 必须是对象`);
    const serialized = JSON.stringify(screen);
    if (serialized.length > LIMITS.MAX_SCREEN_JSON_CHARS) fail(`screens[${uiId}] ${serialized.length} 字符超过 ${LIMITS.MAX_SCREEN_JSON_CHARS}`);
    validateUiNode(screen, 0, counter, uiId);
  }
  return { id: doc.id, compactChars: compact.length, instructions: totalInstructions, vars: varNames.size, screens: screenIds };
}

/** A server-valid v1 terminal program: redstone state, timer heartbeat + refresh, right-click open_ui, and UI actions. */
export function buildTerminalProgram() {
  const doc = {
    schema: PROGRAM_SCHEMA,
    id: 'computer_terminal',
    why: '已检查原版按钮、拉杆等标准方块：它们只能提供固定的开关交互，不能在同一方块上保存红石状态、定时刷新并驱动终端面板，因此采用声明式交互程序；当前客户端 GUI 运行时仍在规划。',
    vars: {
      power: 0,
      powered: 'offline',
      ticks: 0,
      ping: 0,
      status: 'booting',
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
          ['const', 'terminal online'], ['store', 'status'],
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
        title: '街角终端 TERM-01',
        width: 320,
        height: 180,
        controls: [
          { id: 'status', type: 'label', text: '状态', bind: 'status', x: 8, y: 8, w: 150, h: 16 },
          { id: 'power_label', type: 'label', text: '红石', bind: 'power', x: 8, y: 28, w: 80, h: 16 },
          { id: 'powered_label', type: 'label', text: '联机', bind: 'powered', x: 96, y: 28, w: 100, h: 16 },
          { id: 'ticks_label', type: 'label', text: '心跳 tick', bind: 'ticks', x: 8, y: 48, w: 100, h: 16 },
          { id: 'ping_label', type: 'label', text: 'PING', bind: 'ping', x: 8, y: 68, w: 100, h: 16 },
          { id: 'ping_btn', type: 'button', text: 'PING', action: 'ping', x: 8, y: 96, w: 60, h: 20 },
          { id: 'status_input', type: 'input', text: '状态输入', action: 'set_status', x: 76, y: 96, w: 150, h: 20 },
          { id: 'last_action', type: 'label', text: '最近操作', bind: 'last_ui_action', x: 8, y: 124, w: 160, h: 16 },
          { id: 'boots_label', type: 'label', text: '启动次数', bind: 'boots', x: 176, y: 124, w: 100, h: 16 },
          { id: 'led', type: 'panel', bind: 'powered', x: 296, y: 8, w: 16, h: 16, animation: 'pulse' },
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

/** Standard material sample (must remain a standard 3-variant material, not an OBJECT). */
export function buildStandardBlockSample() {
  const maps = brickMaps({ preset: 'smoked-clay', seed: 31 });
  const doc = materialDesign({
    slot: 5,
    label: '烟熏陶土门牌',
    why: '已检查现有砖类与烟熏陶土快捷样例，本场景想要独立槽位的烟熏陶土门牌并带统一的右键提示；先新增 material_5 一套三图材质，整砖、半砖、楼梯三态共用，不使用自由体素。',
    albedo: maps.albedo,
    normal: maps.normal,
    pbr: maps.pbr,
    interaction: {
      message: '叮——烟熏陶土门牌已触发',
      sound: 'minecraft:block.bell.use',
      volume: 0.8,
      pitch: 1.2,
    },
  });
  return doc;
}

/** Returns a Map of relative file name -> UTF-8 content written under tools/presets/. */
export function buildPresetArtifacts() {
  const artifacts = new Map();
  artifacts.set(TERMINAL_FILE, `${JSON.stringify(buildTerminalProgram(), null, 2)}\n`);
  artifacts.set(STANDARD_BLOCK_FILE, `${JSON.stringify(buildStandardBlockSample())}\n`);
  return artifacts;
}

function runCli() {
  const check = process.argv.includes('--check');
  const artifacts = buildPresetArtifacts();
  const problems = [];
  for (const [file, content] of artifacts) {
    const target = path.join(HERE, file);
    if (check) {
      if (!fs.existsSync(target)) problems.push(`缺少 ${file}`);
      else if (fs.readFileSync(target, 'utf8') !== content) problems.push(`与生成结果不一致 ${file}`);
    } else {
      fs.writeFileSync(target, content, 'utf8');
    }
  }
  if (problems.length) {
    process.stderr.write(`${problems.join('\n')}\n`);
    process.exitCode = 1;
    return;
  }
  process.stdout.write(`${check ? '一致' : '已写入'}：${artifacts.size} 个程序/预设样例文件\n`);
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) runCli();
