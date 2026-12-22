// t23 千禧年老旧居民小区：生成 16×16 基础设计（aidstudio definefile 输入）、
// 选定的任意尺寸 HD 源（hdput 输入）、OBJECT 设计、社区公告屏程序与清单。
// 只用离线工具库（png.mjs / design.mjs）；不连接服务器、不写世界。
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { encodePng } from '../../tools/lib/png.mjs';
import { materialDesign, objectDesign, validateDesign, VoxelGrid } from '../../tools/lib/design.mjs';
import {
  brickMaps, washedStoneMaps, tileMaps, paintMaps, patchPlasterMaps, concretePavingMaps,
  sidewalkMaps, greenMetalMaps, asphaltMaps, roofTileMaps, terrazzoMaps, darkPanelMaps, ledScreenMaps,
} from './texgen.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const OUT = path.resolve(HERE, '..', 'out', 'millennium-estate', 'assets');
fs.mkdirSync(path.join(OUT, 'designs'), { recursive: true });
fs.mkdirSync(path.join(OUT, 'programs'), { recursive: true });
fs.mkdirSync(path.join(OUT, 'hd'), { recursive: true });
fs.mkdirSync(path.join(OUT, 'base16'), { recursive: true });

// 0. 先登记的材料集（先检索的标准方块见 docs/millennium-estate/E2E_DESIGN.md §3）。
// 说明：默认 16×16；只有大面积近看表面（红砖墙、水刷石墙裙、白瓷砖、水泥地砖）才 opt-in HD，
// 尺寸由本轮设计决定为任意整数（96 / 160 / 96 / 80），不是旧固定档位。
const MATERIALS = [
  {
    slot: 0, label: '世纪红砖·褪色', hd: 96,
    gen: (n) => brickMaps(n, { courses: n === 16 ? 4 : undefined, seed: 11, hue: 9, sat: 0.36, light: 0.42, mortarLight: 0.60 }),
    why: '原版砖块偏鲜红、深板岩瓦偏冷灰现代，缺少千禧年外墙日晒褪色、灰缝发白的旧红砖；先登记一套三图供整砖/半砖/楼梯共用，不再自制异形。',
    hdWhy: '大面积近看的承重砖墙：默认 16 砖缝在 1–2 格内可接受，但 1998 年红砖楼立面与入口墙需要更清楚的风化砖面/灰缝细节；AI 选定 96×96（任意非档位整数），不是惯性上 1024。',
  },
  {
    slot: 1, label: '水刷石墙裙', hd: 160,
    gen: (n) => washedStoneMaps(n, { seed: 41, light: 0.63 }),
    why: '原版安山岩/石头/凝灰岩是整块石纹，做不出水刷石露石子的浅灰颗粒墙裙；先登记标准材质一套三图，整砖/半砖/楼梯均可裁作墙裙与压顶。',
    hdWhy: '水刷石是千禧年小区最典型的近看材质（楼栋入口/单元门套/花坛压顶），石子颗粒需要更小像素才不糊；AI 选定 160×160 任意整数尺寸，近看辨识度优先。',
  },
  {
    slot: 2, label: '旧白瓷小方砖', hd: 96,
    gen: (n) => tileMaps(n, { seed: 23, hue: 45, sat: 0.06, light: 0.86 }),
    why: '原版石英/方解石/白色混凝土没有小方砖分缝与微黄釉面，做不出 2000 年代初贴白瓷砖的楼道与外墙；先登记一套三图，三态共用。',
    hdWhy: '白瓷砖多用于楼栋主立面与楼梯间窗下墙，勾缝在近看需要分辨；AI 选定 96×96，非 2 的幂但能整除成 8×8 砖格。',
  },
  {
    slot: 3, label: '米黄外墙涂料', hd: null,
    gen: (n) => paintMaps(n, { seed: 57, hue: 42, sat: 0.20, light: 0.74 }),
    why: '原版黄色陶瓦/桦木木板没有旧外墙涂料的水渍与细裂质感；登记低饱和米黄涂料贴图，用于中后期加建楼栋。默认 16 已足够，不需 HD。',
  },
  {
    slot: 4, label: '补丁抹灰', hd: null,
    gen: (n) => patchPlasterMaps(n, { seed: 71, light: 0.62 }),
    why: '老小区山墙/管线后常常有修补过的灰色抹灰块，原版没有对应灰泥色；登记一套 16×16 用于局部补丁，不追求高分辨率。',
  },
  {
    slot: 5, label: '小区水泥地砖', hd: 80,
    gen: (n) => concretePavingMaps(n, { seed: 91, light: 0.58 }),
    why: '原版石头/安山岩不是方砖分缝；旧小区主路和广场普遍铺 300–400mm 水泥方砖，先用标准材质整砖/半砖/楼梯登记地面与台阶，避免用 OBJECT 铺地。',
    hdWhy: '主路、广场是玩家和镜头占比最大的地面，分缝与污渍在近景下需要比 16 更清晰；AI 选定 80×80（任意整数），不是默认 1024。',
  },
  {
    slot: 6, label: '旧红灰小方砖', hd: null,
    gen: (n) => sidewalkMaps(n, { courses: n === 16 ? 4 : undefined, seed: 105, hue: 12, sat: 0.20, light: 0.50 }),
    why: '人行道与楼前散水常见褪色红灰小砖交错铺，原版红砖偏艳且尺寸单调；登记一套 16×16（整砖/半砖/楼梯用于人行道与缘石），默认精度足够。',
  },
  {
    slot: 7, label: '墨绿旧漆铁艺', hd: null,
    gen: (n) => greenMetalMaps(n, { seed: 131 }),
    why: '单元门、自行车棚柱、信报箱和栏杆多是暗墨绿旧漆铁件，原版没有对应掉漆绿金属；登记一套 16×16 供整砖/半砖/楼梯裁作门板、柱头与棚檐。',
  },
  {
    slot: 8, label: '沥青屋面', hd: null,
    gen: (n) => asphaltMaps(n, { seed: 151, light: 0.235 }),
    why: '平屋面卷材与道路沥青在 1.20.1 只有黑色混凝土/深灰混凝土可近似但缺少细骨料颗粒；登记 16×16 低饱和沥青材质供屋面防水层与车行道。',
  },
  {
    slot: 9, label: '陶土屋面瓦', hd: null,
    gen: (n) => roofTileMaps(n, { seed: 173, hue: 15, sat: 0.42, light: 0.42 }),
    why: '原版陶瓦色偏橙且无旧小区坡檐条，深色陶瓦/泥砖缺少波形肋；把波形瓦做进标准材质，用半砖/楼梯做檐口与车棚顶，不必自制瓦件 OBJECT。',
  },
  {
    slot: 10, label: '磨白水磨石', hd: null,
    gen: (n) => terrazzoMaps(n, { seed: 197, light: 0.80 }),
    why: '旧楼梯踏步、路缘石与石桌面常用水磨石，原版花岗岩/磨制安山岩颗粒太粗；登记 16×16 三图供整砖/半砖/楼梯做踏步、长椅与压顶。',
  },
];

function png(rgba, w, h, level = 9) {
  return encodePng(Buffer.from(rgba), w, h, level);
}

const materialManifest = [];
const maps16 = new Map();
for (const m of MATERIALS) {
  const id = `material_${m.slot}`;
  const b = m.gen(16);
  maps16.set(id, b);
  const albedoPng = png(b.albedo, 16, 16, 9);
  const normalPng = png(b.normal, 16, 16, 9);
  const pbrPng = png(b.pbr, 16, 16, 9);
  for (const [name, buf] of [['albedo', albedoPng], ['normal', normalPng], ['pbr', pbrPng]]) {
    if (buf.length > 4096) throw new Error(`${id} ${name} 基础 PNG ${buf.length} B 超过 4096 B`);
    fs.writeFileSync(path.join(OUT, 'base16', `${id}_${name}.png`), buf);
  }
  const doc = materialDesign({ slot: m.slot, label: m.label, why: m.why, albedo: albedoPng, normal: normalPng, pbr: pbrPng });
  const summary = validateDesign(doc);
  const designFile = path.join(OUT, 'designs', `${id}.json`);
  fs.writeFileSync(designFile, JSON.stringify(doc));
  let hdInfo = null;
  if (m.hd) {
    const h = m.gen(m.hd);
    const files = {};
    for (const [name, rgba] of [['albedo', h.albedo], ['normal', h.normal], ['pbr', h.pbr]]) {
      const p = png(rgba, m.hd, m.hd, 6);
      if (p.length > 8 * 1024 * 1024) throw new Error(`${id} HD ${name} PNG 过大`);
      const file = path.join(OUT, 'hd', `${id}__${name}.png`);
      fs.writeFileSync(file, p);
      files[name] = { file: path.basename(file), bytes: p.length };
    }
    hdInfo = { size: m.hd, files, vramBytes: m.hd * m.hd * 4 * 3, why: m.hdWhy };
  }
  materialManifest.push({
    id, slot: m.slot, label: m.label, why: m.why, kind: 'material',
    base: { size: 16, pngBytes: [albedoPng.length, normalPng.length, pbrPng.length], jsonChars: JSON.stringify(doc).length, runs: summary.runs, variants: summary.variants },
    hd: hdInfo,
  });
}

// ---------- OBJECT 设计（确需才做） ----------
const cellIndex = (grid, width, depth, x, y, z) => (y * depth * grid + z) * width * grid + x;

// 1) 单格圆弧石桌 xmj_round_table（16³ 体素，2 套材质：1=磨白水磨石，2=水刷石）
{
  const g = 16;
  const cells = new Uint8Array(g * g * g);
  for (let y = 0; y < g; y++) for (let z = 0; z < g; z++) for (let x = 0; x < g; x++) {
    const dx = x + 0.5 - g / 2, dz = z + 0.5 - g / 2;
    const r = Math.hypot(dx, dz);
    let m = 0;
    if (y >= 11 && y <= 13 && r <= 7.25) m = 1;                    // 圆形磨石桌面（连续弧线）
    else if (y >= 2 && y <= 10 && Math.max(Math.abs(dx), Math.abs(dz)) <= 2.0) m = 2; // 方柱
    else if (y >= 0 && y <= 1 && r <= 3.7) m = 2;                   // 圆形底座
    cells[cellIndex(g, 1, 1, x, y, z)] = m;
  }
  const maps = [
    { albedo: maps16.get('material_10').albedo, normal: maps16.get('material_10').normal, pbr: maps16.get('material_10').pbr },
    { albedo: maps16.get('material_1').albedo, normal: maps16.get('material_1').normal, pbr: maps16.get('material_1').pbr },
  ];
  const doc = objectDesign({
    id: 'xmj_round_table', label: '磨石圆桌', grid: g, width: 1, height: 1, depth: 1, maps, cells,
    why: '老小区老年活动角的磨石圆桌需要连续圆弧桌面与圆底座，整砖/半砖/楼梯只能拼直角阶梯做不出圆桌；确需才用单格 16³ 体素，仅此一件小家具，不作为常规建筑件。',
  });
  validateDesign(doc);
  fs.writeFileSync(path.join(OUT, 'designs', 'xmj_round_table.json'), JSON.stringify(doc));
}

// 2) 多格公告栏 xmj_notice_board（3×2×1，grid 8 → 24×16×8 体素，3 套材质：1=红砖、2=旧白瓷/白底板、3=水刷石）
{
  const g = 8, W = 3, H = 2, D = 1, nx = W * g, ny = H * g, nz = D * g;
  const cells = new Uint8Array(nx * ny * nz);
  const put = (x, y, z, m) => { cells[(y * nz + z) * nx + x] = m; };
  for (let y = 0; y < ny; y++) for (let z = 0; z < nz; z++) for (let x = 0; x < nx; x++) {
    let m = 0;
    if (y === ny - 1) m = 3;                                         // 水刷石压顶
    else if (y === 0) m = 3;                                         // 水刷石踢脚
    else if (z <= 4) m = 1;                                          // 砖砌体（背面 5 体素厚）
    else if (x < 3 || x >= nx - 3 || y <= 1 || y >= ny - 2) m = 1;   // 砖框
    else if (y >= 12) m = 3;                                         // 水刷石眉带
    else m = z === nz - 1 ? 2 : 1;                                   // 内凹白底展示面（z=7），其后砖芯
    put(x, y, z, m);
  }
  // 展示面：z=7 留空（真正内凹 1 体素），z=6 铺白底，z=5 砖芯；z=7 的正上方眉带/两侧砖框保持凸出。
  for (let y = 2; y <= 11; y++) for (let x = 3; x <= nx - 4; x++) { put(x, y, 6, 2); put(x, y, 7, 0); }
  const maps = [1, 2, 3].map((mi) => {
    const mm = maps16.get(`material_${mi === 1 ? 0 : mi === 2 ? 2 : 1}`);
    return { albedo: mm.albedo, normal: mm.normal, pbr: mm.pbr };
  });
  const doc = objectDesign({
    id: 'xmj_notice_board', label: '幸福里公告栏', grid: g, width: W, height: H, depth: D, maps, cells,
    why: '社区公告栏需要 3 格宽 2 格高的砖框 + 内凹白色展示面 + 水刷石压顶/眉带，标准整砖/半砖/楼梯只能拼出直角平面且无内凹展示橱窗；用 3×2×1 多格 OBJECT 作为一个逻辑实例，锚点一次放置、整件清理，并带社区公告右键提示。',
    interaction: { message: '幸福里社区公告栏：本周六上午9点社区义诊；周三 8:00-11:00 清洗水池；垃圾分类 7:00-9:00 / 18:00-20:00。', sound: 'minecraft:block.bell.use', volume: 0.7, pitch: 1.15 },
  });
  validateDesign(doc);
  fs.writeFileSync(path.join(OUT, 'designs', 'xmj_notice_board.json'), JSON.stringify(doc));
}

// 3) 单格壁挂门禁对讲面板 xmj_access_panel（16³，3 套材质：1=深色塑料，2=磨白水磨石窄边，3=绿色 LED 发光）
{
  const g = 16;
  const cells = new Uint8Array(g * g * g);
  const put = (x, y, z, m) => { cells[cellIndex(g, 1, 1, x, y, z)] = m; };
  for (let y = 4; y <= 12; y++) for (let x = 3; x <= 12; x++) for (let z = 12; z <= 14; z++) put(x, y, z, 1); // 壳体
  for (let y = 4; y <= 12; y++) for (let x = 3; x <= 12; x++) {
    const border = x === 3 || x === 12 || y === 4 || y === 12;
    if (border) put(x, y, 15, 2); // 浅色窄边框
  }
  for (let y = 9; y <= 11; y++) for (let x = 5; x <= 10; x++) put(x, y, 15, 3); // 绿色小屏
  for (const [x, y] of [[5, 7], [7, 7], [9, 7], [5, 6], [7, 6], [9, 6], [7, 5]]) put(x, y, 15, 3); // 按键/指示点
  const dm = darkPanelMaps(16, { seed: 41 }), lm = ledScreenMaps(16, { seed: 67 });
  const maps = [
    { albedo: dm.albedo, normal: dm.normal, pbr: dm.pbr },
    { albedo: maps16.get('material_10').albedo, normal: maps16.get('material_10').normal, pbr: maps16.get('material_10').pbr },
    { albedo: lm.albedo, normal: lm.normal, pbr: lm.pbr },
  ];
  const doc = objectDesign({
    id: 'xmj_access_panel', label: '单元门禁面板', grid: g, width: 1, height: 1, depth: 1, maps, cells,
    why: '单元门旁的门禁对讲机是壁挂薄壳（3/16 格厚）+ 点状绿色发光小屏与按键，标准整砖/半砖/楼梯无法表达这种薄壳与发光点；确需才用单格 16³ 体素，带门禁提示交互，方便住户/访客识别入口。',
    interaction: { message: '幸福里 3 单元门禁：滴——请刷卡或按铃（演示）。访客请呼叫门卫室 101。', sound: 'minecraft:block.bell.use', volume: 0.5, pitch: 1.4 },
  });
  validateDesign(doc);
  fs.writeFileSync(path.join(OUT, 'designs', 'xmj_access_panel.json'), JSON.stringify(doc));
}

// ---------- 社区公告屏程序（可选的社区功能交互） ----------
const noticeProgram = {
  schema: 'aidstudio.program/1',
  id: 'xmj_notice',
  why: '把纸面公告升级为单元门/广场可查的声明式公告屏：右击公告栏打开大字通知、便民电话与垃圾分类时间，帮助老人与访客获取信息，不执行任何代码。',
  vars: {
    board_title: '幸福里小区 · 社区公告栏（1998）',
    notice_a: '1. 本周六 9:00 社区卫生服务站义诊，地点：门卫室旁。',
    notice_b: '2. 周三 8:00–11:00 清洗生活水池，请提前储水。',
    notice_c: '3. 3 号楼加装电梯意见征询，周五 18:30 老年活动室。',
    service_a: '物业值班室（门卫室）：内线 101，24 小时报修。',
    service_b: '社区老年活动室：周一至周六 14:00–17:00（象棋、读报）。',
    service_c: '便民维修：水电急修 内线 102；垃圾分类督导员 内线 103。',
    green_a: '厨余（绿桶）：每日 7:00–9:00、18:00–20:00 投放。',
    green_b: '可回收物（蓝桶）：每周二、五 上午 8:00–10:00。',
    green_c: '有害垃圾（红桶）：每月第一个周六 9:00–11:00 集中收集。',
  },
  handlers: [
    { on: 'use', do: [['const', 'notice'], ['act', 'open_ui', 1], ['halt']] },
  ],
  screens: {
    notice: {
      title: '幸福里社区公告栏',
      w: 320, h: 200,
      theme: { bg: '#F3ECDC', panel: '#E9E0CC', text: '#2B2622', muted: '#6F6558', accent: '#A04A2A', border: '#8A7A64', ok: '#3F6B45', danger: '#A13A2E' },
      pages: [
        { id: 'notice', title: '社区公告' },
        { id: 'service', title: '便民服务' },
        { id: 'green', title: '垃圾分类' },
      ],
      controls: [
        { type: 'label', id: 'title_n', page: 'notice', x: 10, y: 8, w: 300, h: 14, text: '幸福里小区 · 社区公告栏', color: '#A04A2A' },
        { type: 'label', id: 'nl1', page: 'notice', x: 10, y: 28, w: 300, h: 12, text: '本周提醒（2026年12月）', color: '#3F6B45' },
        { type: 'label', id: 'na', page: 'notice', x: 10, y: 44, w: 300, h: 22, text: '1. 本周六 9:00 社区卫生服务站义诊，', bind: 'notice_a' },
        { type: 'label', id: 'nb', page: 'notice', x: 10, y: 64, w: 300, h: 22, text: '2. 周三 8:00–11:00 清洗水池，请储水。', bind: 'notice_b' },
        { type: 'label', id: 'nc', page: 'notice', x: 10, y: 84, w: 300, h: 22, text: '3. 3 号楼加装电梯征询：周五 18:30。', bind: 'notice_c' },
        { type: 'button', id: 'n_to_s', page: 'notice', x: 10, y: 162, w: 90, h: 20, text: '便民服务 →', action: 'ui:page:service' },
        { type: 'button', id: 'n_to_g', page: 'notice', x: 110, y: 162, w: 96, h: 20, text: '垃圾分类 →', action: 'ui:page:green' },
        { type: 'label', id: 'foot_n', page: 'notice', x: 216, y: 168, w: 96, h: 10, text: '右击公告栏可再打开', color: '#6F6558' },

        { type: 'label', id: 'title_s', page: 'service', x: 10, y: 8, w: 300, h: 14, text: '便民服务 · 有事请联系我们', color: '#A04A2A' },
        { type: 'label', id: 'sa', page: 'service', x: 10, y: 32, w: 300, h: 22, text: '物业值班室（门卫室）：内线 101，24 小时报修。', bind: 'service_a' },
        { type: 'label', id: 'sb', page: 'service', x: 10, y: 56, w: 300, h: 22, text: '老年活动室：周一至周六 14:00–17:00。', bind: 'service_b' },
        { type: 'label', id: 'sc', page: 'service', x: 10, y: 80, w: 300, h: 22, text: '便民维修：水电急修 102；垃圾分类督导 103。', bind: 'service_c' },
        { type: 'button', id: 's_to_n', page: 'service', x: 10, y: 162, w: 90, h: 20, text: '← 社区公告', action: 'ui:page:notice' },
        { type: 'button', id: 's_to_g', page: 'service', x: 110, y: 162, w: 90, h: 20, text: '垃圾分类 →', action: 'ui:page:green' },

        { type: 'label', id: 'title_g', page: 'green', x: 10, y: 8, w: 300, h: 14, text: '垃圾分类 · 定时定点投放', color: '#A04A2A' },
        { type: 'label', id: 'ga', page: 'green', x: 10, y: 32, w: 300, h: 22, text: '厨余（绿桶）：每日 7:00–9:00、18:00–20:00。', bind: 'green_a' },
        { type: 'label', id: 'gb', page: 'green', x: 10, y: 56, w: 300, h: 22, text: '可回收物（蓝桶）：每周二、五 8:00–10:00。', bind: 'green_b' },
        { type: 'label', id: 'gc', page: 'green', x: 10, y: 80, w: 300, h: 22, text: '有害垃圾（红桶）：每月第一个周六 9:00–11:00。', bind: 'green_c' },
        { type: 'button', id: 'g_to_n', page: 'green', x: 10, y: 162, w: 90, h: 20, text: '← 社区公告', action: 'ui:page:notice' },
        { type: 'button', id: 'g_to_s', page: 'green', x: 110, y: 162, w: 90, h: 20, text: '← 便民服务', action: 'ui:page:service' },
      ],
    },
  },
};
fs.writeFileSync(path.join(OUT, 'programs', 'xmj_notice.json'), JSON.stringify(noticeProgram));

// ---------- manifest ----------
const hdTotalVram = materialManifest.reduce((s, m) => s + (m.hd ? m.hd.vramBytes : 0), 0);
const manifest = {
  schema: 'aidstudio.millennium-assets/1',
  note: 't23 千禧年老旧居民小区：基础设计默认 16×16；仅 material_0/1/2/5 opt-in 任意整数尺寸 HD 源（96/160/96/80）。',
  materials: materialManifest,
  objects: [
    { id: 'xmj_round_table', label: '磨石圆桌', grid: 16, width: 1, height: 1, depth: 1, materialCount: 2, occupiedVoxels: 0, kind: 'object' },
    { id: 'xmj_notice_board', label: '幸福里公告栏', grid: 8, width: 3, height: 2, depth: 1, materialCount: 3, kind: 'object', interaction: 'message+sound' },
    { id: 'xmj_access_panel', label: '单元门禁面板', grid: 16, width: 1, height: 1, depth: 1, materialCount: 3, kind: 'object', interaction: 'message+sound (LED emissive)' },
  ],
  program: { id: 'xmj_notice', file: 'programs/xmj_notice.json', screens: ['notice'], helper: '公告屏：三页（社区公告/便民服务/垃圾分类），全部本地翻页，不执行代码。' },
  hdTotalVramBytes: hdTotalVram,
};
// 补全 occupiedVoxels（由 designs 读回）
for (const o of manifest.objects) {
  const doc = JSON.parse(fs.readFileSync(path.join(OUT, 'designs', `${o.id}.json`), 'utf8'));
  const cells = new Uint8Array(doc.runs.reduce((a, r) => a + r[1], 0));
  let cur = 0, occ = 0;
  for (const [m, c] of doc.runs) { if (m !== 0) occ += c; cur += c; }
  o.occupiedVoxels = occ; o.totalVoxels = cur;
}
fs.writeFileSync(path.join(OUT, 'assets-manifest.json'), JSON.stringify(manifest, null, 2));

console.log('ASSETS_OK out=' + OUT);
for (const m of materialManifest) {
  console.log(`  ${m.id} ${m.label}  16×16 pngBytes=${m.base.pngBytes.join('/')} json=${m.base.jsonChars}ch  HD=${m.hd ? m.hd.size + '×' + m.hd.size + ' [' + Object.values(m.hd.files).map(f => f.bytes).join('/') + ' B]' : '—'}`);
}
for (const o of manifest.objects) console.log(`  OBJECT ${o.id} ${o.width}×${o.height}×${o.depth} grid=${o.grid} mats=${o.materialCount} occupied=${o.occupiedVoxels}/${o.totalVoxels}`);
console.log(`  program xmj_notice screens=${noticeProgram.screens.notice ? 'notice' : '?'} controls=${noticeProgram.screens.notice.controls.length} vars=${Object.keys(noticeProgram.vars).length}`);
console.log(`  HD total logical vram = ${(hdTotalVram / 1048576).toFixed(2)} MiB`);
