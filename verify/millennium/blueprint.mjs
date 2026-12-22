// t23 千禧年老旧居民小区「幸福里小区」总体施工生成器。
// 输入：勘测得到的场地原点 (ox, oz) 与统一地坪顶 Y0（实体方块最高层；其上 gy=Y0+1 为第一层空气）。
// 输出：build-commands.json（分组有序的 RCON 命令）与 build-blueprint.json（蓝图/统计）。
// 全部为 AI 生成的命令：aidstudio place（标准材料/OBJECT） + vanilla setblock/fill（地形整平、玻璃、铁栏、植物、告示牌）。
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
export const ESTATE_W = 60, ESTATE_D = 48;

const IDS = {
  brick: 'material_0', washed: 'material_1', tile: 'material_2', paint: 'material_3', patch: 'material_4',
  paving: 'material_5', sidewalk: 'material_6', greenMetal: 'material_7', asphalt: 'material_8', roofTile: 'material_9', terrazzo: 'material_10',
};

// Minecraft 1.20.1 告示牌 BlockEntity NBT 是 front_text/back_text.{messages,color}（旧 Text1..4 已被忽略）。
function signText(lines) {
  const msgs = [0, 1, 2, 3].map((i) => `'${JSON.stringify({ text: lines[i] || '' })}'`).join(',');
  const blank = `['{"text":""}','{"text":""}','{"text":""}','{"text":""}']`;
  return `front_text:{messages:[${msgs}],color:"black"},back_text:{messages:${blank},color:"black"}`;
}

export function makePlan({ ox, oz, Y0 }) {
  const gy = Y0 + 1;
  const cells = new Map();
  const key = (x, y, z) => `${x},${y},${z}`;
  const S = (lx, y, lz, id, variant, group) => {
    if (lx < 0 || lx >= ESTATE_W || lz < 0 || lz >= ESTATE_D) return;
    const x = ox + lx, z = oz + lz;
    cells.set(key(x, y, z), { kind: 'studio', id, variant, group, x, y, z, lx, ly: y - Y0, lz });
  };
  const V = (lx, y, lz, block, group) => {
    if (lx < 0 || lx >= ESTATE_W || lz < 0 || lz >= ESTATE_D) return;
    const x = ox + lx, z = oz + lz;
    cells.set(key(x, y, z), { kind: 'vanilla', block, group, x, y, z, lx, ly: y - Y0, lz });
  };
  const paveRect = (x1, z1, x2, z2, id, group = 'paving') => {
    for (let lx = x1; lx <= x2; lx++) for (let lz = z1; lz <= z2; lz++) S(lx, Y0, lz, id, 'full', group);
  };
  const flowerBed = (x1, z1, x2, z2, kinds = ['poppy', 'dandelion', 'cornflower', 'oxeye_daisy']) => {
    let k = 0;
    for (let lx = x1; lx <= x2; lx++) for (let lz = z1; lz <= z2; lz++) {
      const border = lx === x1 || lx === x2 || lz === z1 || lz === z2;
      if (border) S(lx, gy, lz, IDS.washed, 'slab', 'green');
      else { V(lx, Y0, lz, 'minecraft:dirt', 'green'); V(lx, gy, lz, 'minecraft:' + kinds[k++ % kinds.length], 'green'); }
    }
  };
  const tree = (lx, lz, variant = 0) => {
    const trunkH = 4 + (variant % 2);
    for (let i = 1; i <= trunkH; i++) V(lx, Y0 + i, lz, 'minecraft:oak_log[axis=y]', 'green');
    const top = Y0 + trunkH;
    for (let dx = -2; dx <= 2; dx++) for (let dz = -2; dz <= 2; dz++) {
      if (Math.abs(dx) === 2 && Math.abs(dz) === 2) continue;
      if (Math.abs(dx) === 2 && variant % 2 === 1 && (dz === 2 || dz === -2)) continue;
      V(lx + dx, top, lz + dz, 'minecraft:oak_leaves[persistent=true]', 'green');
    }
    for (let dx = -1; dx <= 1; dx++) for (let dz = -1; dz <= 1; dz++) V(lx + dx, top + 1, lz + dz, 'minecraft:oak_leaves[persistent=true]', 'green');
    V(lx, top + 1, lz, 'minecraft:oak_leaves[persistent=true]', 'green');
    V(lx, top + 2, lz, 'minecraft:oak_leaves[persistent=true]', 'green');
  };

  // ============ 1. 地面铺装（y = Y0，替换整平后的土面） ============
  paveRect(28, 40, 30, 47, IDS.paving);            // 南门 → 广场 主轴
  paveRect(21, 30, 35, 39, IDS.paving);            // 中心广场
  for (let lx = 21; lx <= 35; lx++) { S(lx, Y0, 30, IDS.sidewalk, 'full', 'paving'); S(lx, Y0, 39, IDS.sidewalk, 'full', 'paving'); }
  for (let lz = 30; lz <= 39; lz++) { S(21, Y0, lz, IDS.sidewalk, 'full', 'paving'); S(35, Y0, lz, IDS.sidewalk, 'full', 'paving'); }
  paveRect(2, 28, 57, 29, IDS.paving);             // 楼前主路（水泥地砖）
  paveRect(5, 41, 26, 42, IDS.asphalt);            // 环形车行道（西段）
  paveRect(32, 41, 55, 42, IDS.asphalt);           // 环形车行道（东段）
  paveRect(2, 14, 57, 15, IDS.sidewalk);           // 楼间人行步道
  paveRect(18, 10, 20, 27, IDS.sidewalk);          // 南北连接步道 西
  paveRect(37, 10, 39, 27, IDS.sidewalk);          // 南北连接步道 东
  paveRect(23, 43, 35, 45, IDS.paving);            // 大门内前庭（与主轴相接）
  // 楼栋前散水/入户步道
  for (const b of [3, 20]) {
    for (const bx of [2, 21, 40]) {
      paveRect(bx + 2, b + 7, bx + 13, b + 7, IDS.sidewalk);
      if (b === 3) { paveRect(bx + 3, 10, bx + 3, 14, IDS.sidewalk); paveRect(bx + 12, 10, bx + 12, 14, IDS.sidewalk); }
    }
  }
  // 附属场地
  paveRect(4, 16, 9, 18, IDS.sidewalk);   // 西车棚
  paveRect(46, 16, 51, 18, IDS.sidewalk); // 东车棚
  paveRect(36, 31, 39, 35, IDS.sidewalk); // 健身角
  paveRect(9, 42, 15, 44, IDS.sidewalk);  // 垃圾分类点

  // ============ 2. 小区围墙（砖墙 + 水刷石压顶；南侧留大门与前庭开口） ============
  for (let lx = 0; lx < ESTATE_W; lx++) { S(lx, gy, 0, IDS.brick, 'full', 'boundary'); S(lx, gy + 1, 0, IDS.washed, 'slab', 'boundary'); }
  for (let lz = 1; lz < ESTATE_D; lz++) {
    S(0, gy, lz, IDS.brick, 'full', 'boundary'); S(0, gy + 1, lz, IDS.washed, 'slab', 'boundary');
    S(ESTATE_W - 1, gy, lz, IDS.brick, 'full', 'boundary'); S(ESTATE_W - 1, gy + 1, lz, IDS.washed, 'slab', 'boundary');
  }
  for (const [a, b] of [[0, 18], [35, ESTATE_W - 1]]) {
    for (let lx = a; lx <= b; lx++) { S(lx, gy, 46, IDS.brick, 'full', 'boundary'); S(lx, gy + 1, 46, IDS.washed, 'slab', 'boundary'); }
  }

  // ============ 3. 六栋住宅楼 ============
  const buildings = [
    { n: 1, bx: 2, bz: 3, kind: 'brick', balcony: 'glass', year: '1998', solar: false,
      note: '1号楼（1998，最早一批）：褪色红砖 + 水刷石墙裙；南向封闭阳台（蓝玻璃），西/东山墙修补抹灰。' },
    { n: 2, bx: 21, bz: 3, kind: 'brick', balcony: 'bars', year: '1998', solar: true,
      note: '2号楼（1998）：褪色红砖 + 开敞阳台铁栏杆；屋顶太阳能热水器。' },
    { n: 3, bx: 40, bz: 3, kind: 'brickBands', balcony: 'bars', year: '1999', solar: false,
      note: '3号楼（1999）：红砖主体 + 两个单元楼梯间竖向旧白瓷砖带；加装电梯意见征询点。' },
    { n: 4, bx: 2, bz: 20, kind: 'creamBrickTop', balcony: 'glass', year: '2000', solar: true,
      note: '4号楼（2000）：米黄外墙涂料 + 顶层红砖腰檐 + 水刷石墙裙；封闭阳台。' },
    { n: 5, bx: 21, bz: 20, kind: 'creamBands', balcony: 'bars', year: '2001', solar: false,
      note: '5号楼（2001）：米黄涂料 + 白瓷砖单元带；开敞阳台铁栏杆。' },
    { n: 6, bx: 40, bz: 20, kind: 'tile', balcony: 'glass', year: '2003', solar: true,
      note: '6号楼（2003，最新一批）：旧白瓷砖外墙 + 水刷石墙裙 + 顶层米黄线脚；封闭阳台。' },
  ];
  const southSlots = [[1, 2], [6, 7], [8, 9], [13, 14]];
  const northSlots = [[1, 2], [6, 7], [8, 9], [13, 14]];
  const patchesByBuilding = {
    1: [[0, 1, 2, 1], [15, 5, 3, 0]], 2: [[15, 2, 1, 1], [0, 4, 4, 2]], 3: [[0, 1, 3, 1], [15, 4, 2, 1], [0, 5, 1, 1]],
    4: [[15, 1, 2, 1], [0, 4, 3, 2]], 5: [[0, 2, 1, 1], [15, 4, 4, 1]], 6: [[0, 5, 1, 1], [15, 1, 3, 2]],
  };
  const builtBlocks = new Map();
  for (const b of buildings) {
    const { n, bx, bz } = b;
    const group = `building_${n}`;
    const wallId = (wx, wz, f, row) => {
      if (f === 0 && row === 0) return IDS.washed; // 水刷石墙裙（首层下碱）
      switch (b.kind) {
        case 'brick': return IDS.brick;
        case 'brickBands': return ((wx >= 1 && wx <= 4) || (wx >= 11 && wx <= 14)) ? IDS.tile : IDS.brick;
        case 'creamBrickTop': return f === 4 ? IDS.brick : IDS.paint;
        case 'creamBands': return ((wx >= 1 && wx <= 4) || (wx >= 11 && wx <= 14)) ? IDS.tile : IDS.paint;
        case 'tile': return IDS.tile;
        default: return IDS.brick;
      }
    };
    for (let f = 0; f < 5; f++) {
      const base = gy + f * 3;
      // 四面墙
      for (let wx = 0; wx < 16; wx++) for (let wz = 0; wz < 7; wz++) {
        const perimeter = wx === 0 || wx === 15 || wz === 0 || wz === 6;
        if (!perimeter) continue;
        S(bx + wx, base, bz + wz, wallId(wx, wz, f, 0), 'full', group);
        S(bx + wx, base + 1, bz + wz, wallId(wx, wz, f, 1), 'full', group);
        S(bx + wx, base + 2, bz + wz, wallId(wx, wz, f, 2), 'full', group);
      }
      // 北立面窗（4 樘 2×2）
      for (const [a, c] of northSlots) for (const wx of [a, c]) for (const row of [1, 2]) V(bx + wx, base + row, bz, 'minecraft:light_blue_stained_glass', group);
      // 南立面窗（2×2）
      for (const [a, c] of southSlots) for (const wx of [a, c]) for (const row of [1, 2]) V(bx + wx, base + row, bz + 6, 'minecraft:light_blue_stained_glass', group);
      // 山墙楼梯间小窗（1×2，位于 z=3）
      for (const wx of [0, 15]) for (const row of [1, 2]) V(bx + wx, base + row, bz + 3, 'minecraft:light_blue_stained_glass', group);
      // 首层单元门 + 门禁面板
      if (f === 0) {
        for (const [u, panelX] of [[3, 4], [12, 11]]) {
          S(bx + u, base, bz + 6, IDS.greenMetal, 'full', group);
          S(bx + u, base + 1, bz + 6, IDS.greenMetal, 'full', group);
          S(bx + panelX, base + 1, bz + 6, 'xmj_access_panel', '', group);
          S(bx + u, Y0, bz + 7, IDS.terrazzo, 'slab', group); // 门口水磨石台阶（嵌在铺装层）
        }
      }
      // 阳台：南向 [1,2] 与 [13,14]，2–5 层
      if (f >= 1) {
        for (const [a, c] of [[1, 2], [13, 14]]) {
          for (const wx of [a, c]) {
            S(bx + wx, base, bz + 7, IDS.washed, 'slab', group); // 阳台底板（水刷石半砖）
            for (const row of [1, 2]) {
              if (b.balcony === 'glass') V(bx + wx, base + row, bz + 7, 'minecraft:light_blue_stained_glass', group);
              else V(bx + wx, base + row, bz + 7, 'minecraft:iron_bars', group);
            }
          }
        }
      }
    }
    // 山墙修补抹灰补丁
    for (const [wx, wz, f, row] of patchesByBuilding[n] || []) S(bx + wx, gy + f * 3 + row, bz + wz, IDS.patch, 'full', group);
    // 屋面：沥青整砖面层 + 陶瓦瓦压顶女儿墙（半砖）
    const roofY = gy + 15;
    for (let wx = 0; wx < 16; wx++) for (let wz = 0; wz < 7; wz++) S(bx + wx, roofY, bz + wz, IDS.asphalt, 'full', group);
    for (let wx = 0; wx < 16; wx++) for (const wz of [0, 6]) S(bx + wx, roofY + 1, bz + wz, IDS.roofTile, 'slab', group);
    for (let wz = 1; wz < 6; wz++) for (const wx of [0, 15]) S(bx + wx, roofY + 1, bz + wz, IDS.roofTile, 'slab', group);
    // 屋顶太阳能热水器（部分楼）
    if (b.solar) {
      V(bx + 7, roofY + 1, bz + 1, 'minecraft:white_concrete', group); V(bx + 8, roofY + 1, bz + 1, 'minecraft:white_concrete', group);
      for (const wx of [6, 7, 8]) V(bx + wx, roofY + 1, bz + 2, 'minecraft:light_blue_stained_glass', group);
    }
    // 楼栋/单元牌（南墙，门禁面板正上方外挂木牌）
    for (const [u, panelX, unit] of [[3, 4, '1单元'], [12, 11, '2单元']]) {
      V(bx + panelX, gy + 2, bz + 7, `minecraft:oak_wall_sign[facing=south]{${signText([`${n}号楼`, unit, '幸福里', b.year])}}`, 'signs');
    }
    builtBlocks.set(n, b);
  }

  // ============ 4. 南大门、门卫室、社区老年活动室 ============
  // 大门门柱（水刷石 2×2，高 4 + 陶瓦压顶）
  for (const px of [24, 33]) {
    for (let lx = px; lx <= px + 1; lx++) for (let lz = 44; lz <= 45; lz++) for (let i = 0; i < 4; i++) S(lx, gy + i, lz, IDS.washed, i === 0 ? 'full' : 'full', 'gate');
    for (let lx = px; lx <= px + 1; lx++) for (let lz = 44; lz <= 45; lz++) S(lx, gy + 4, lz, IDS.roofTile, 'slab', 'gate');
  }
  V(24, gy + 2, 46, `minecraft:oak_wall_sign[facing=south]{${signText(['幸福里小区', 'HAPPY GARDEN', '1998 · 文明社区', ''])}}`, 'signs');
  V(33, gy + 2, 46, `minecraft:oak_wall_sign[facing=south]{${signText(['欢迎回家', '邻里守望 · 互助友爱', '', ''])}}`, 'signs');
  // 铁艺大门：开启状态两扇（靠门柱放置在 z=45，铁栏）
  for (let lx = 26; lx <= 26; lx++) for (let i = 0; i < 2; i++) V(lx, gy + i, 45, 'minecraft:iron_bars', 'gate');
  for (let lx = 32; lx <= 32; lx++) for (let i = 0; i < 2; i++) V(lx, gy + i, 45, 'minecraft:iron_bars', 'gate');

  // 门卫室（x 19..22, z 43..46；4×4，高 3 + 平屋面）
  {
    const x1 = 19, x2 = 22, z1 = 43, z2 = 46;
    for (let lx = x1; lx <= x2; lx++) for (let lz = z1; lz <= z2; lz++) {
      const perimeter = lx === x1 || lx === x2 || lz === z1 || lz === z2;
      if (perimeter) for (let i = 0; i < 3; i++) S(lx, gy + i, lz, i === 0 ? IDS.washed : IDS.tile, 'full', 'guard_house');
      S(lx, gy + 3, lz, IDS.washed, 'slab', 'guard_house'); // 平屋面（水刷石半砖）
    }
    // 东窗（朝前庭）2×2 玻璃，南侧窗 1×2
    for (const lx of [21, 22]) for (const i of [1, 2]) V(lx, gy + i, z2, 'minecraft:light_blue_stained_glass', 'guard_house');
    for (const lz of [44, 45]) for (const i of [1, 2]) V(x2, gy + i, lz, 'minecraft:light_blue_stained_glass', 'guard_house');
    // 北侧窗 1 扇
    for (const lx of [20, 21]) for (const i of [1, 2]) V(lx, gy + i, z1, 'minecraft:light_blue_stained_glass', 'guard_house');
    // 门（西侧或南侧）：南墙 z2 处 lx=20，两格高
    S(20, gy, z2, IDS.greenMetal, 'full', 'guard_house'); S(20, gy + 1, z2, IDS.greenMetal, 'full', 'guard_house');
    V(20, gy + 2, z2 + 1, `minecraft:oak_wall_sign[facing=south]{${signText(['门卫室 · 物业值班', '内线 101', '24 小时报修', ''])}}`, 'signs');
  }

  // 社区老年活动室 / 便民服务站（x 38..45, z 36..40；8×5，高 3 + 平屋面 + 半砖檐口）
  {
    const x1 = 38, x2 = 45, z1 = 36, z2 = 40;
    for (let lx = x1; lx <= x2; lx++) for (let lz = z1; lz <= z2; lz++) {
      const perimeter = lx === x1 || lx === x2 || lz === z1 || lz === z2;
      if (perimeter) for (let i = 0; i < 3; i++) S(lx, gy + i, lz, i === 0 ? IDS.washed : IDS.paint, 'full', 'activity_room');
      S(lx, gy + 3, lz, IDS.washed, 'slab', 'activity_room');
    }
    // 南立面：两组 2×2 玻璃窗 + 中门
    for (const [a, c] of [[39, 40], [43, 44]]) for (const wx of [a, c]) for (const i of [1, 2]) V(wx, gy + i, z2, 'minecraft:light_blue_stained_glass', 'activity_room');
    S(41, gy, z2, IDS.greenMetal, 'full', 'activity_room'); S(41, gy + 1, z2, IDS.greenMetal, 'full', 'activity_room');
    S(42, gy, z2, IDS.greenMetal, 'full', 'activity_room'); S(42, gy + 1, z2, IDS.greenMetal, 'full', 'activity_room');
    // 北立面两扇窗
    for (const [a, c] of [[39, 40], [43, 44]]) for (const wx of [a, c]) for (const i of [1, 2]) V(wx, gy + i, z1, 'minecraft:light_blue_stained_glass', 'activity_room');
    // 西山墙 1 扇窗
    for (const lz of [37, 38]) for (const i of [1, 2]) V(x1, gy + i, lz, 'minecraft:light_blue_stained_glass', 'activity_room');
    // 入口地垫 + 无障碍扶手（两侧铁栏顺门廊）
    S(41, Y0, 41, IDS.terrazzo, 'full', 'activity_room'); S(42, Y0, 41, IDS.terrazzo, 'full', 'activity_room');
    for (const lx of [40, 43]) for (const i of [0, 1]) V(lx, gy + i, 41, 'minecraft:iron_bars', 'activity_room');
  // 活动室南门上方悬挂的壁挂告示牌：必须避开 lz41..43 的花坛边石（布置在 y=gy+3 的墙面高度）。
  V(41, gy + 3, 41, `minecraft:oak_wall_sign[facing=south]{${signText(['社区老年活动室', '便民服务站 · 无障碍通道', '', ''])}}`, 'signs');
  }

  // ============ 5. 中心广场小品：公告栏 ×2、圆桌石凳、长椅、花坛、健身角、路灯、垃圾亭 ============
  // 宣传栏（多格 OBJECT，面向南 +z）
  S(27, gy, 31, 'xmj_notice_board', '', 'public');       // 主公告栏（绑定 xmj_notice 程序 UI）
  S(31, gy, 43, 'xmj_notice_board', '', 'public');       // 大门前庭副公告栏（仅简单 interaction）
  // 磨石圆桌 + 水磨石方凳（半砖）
  const tables = [[25, 35], [32, 36]];
  for (const [tx, tz] of tables) {
    S(tx, gy, tz, 'xmj_round_table', '', 'furniture');
    for (const [dx, dz] of [[-1, 0], [1, 0], [0, -1], [0, 1]]) S(tx + dx, gy, tz + dz, IDS.terrazzo, 'slab', 'furniture');
  }
  // 长椅（水磨石楼梯：默认朝北，靠背在背侧）
  for (const [bx1, bz1] of [[22, 32], [34, 33], [28, 38]]) {
    S(bx1, gy, bz1, IDS.terrazzo, 'stairs', 'furniture');
    S(bx1 + 1, gy, bz1, IDS.terrazzo, 'stairs', 'furniture');
  }
  // 广场花坛（水刷石半砖围边 + 中心绿地花卉；内部替换铺装为泥土）
  flowerBed(21, 37, 25, 39);
  // 健身角（铁艺立柱 + 铁栏扶手 + 标识）
  for (const lz of [32, 34]) {
    S(36, gy, lz, IDS.greenMetal, 'full', 'fitness'); S(36, gy + 1, lz, IDS.greenMetal, 'full', 'fitness');
    S(39, gy, lz, IDS.greenMetal, 'full', 'fitness'); S(39, gy + 1, lz, IDS.greenMetal, 'full', 'fitness');
    for (const lx of [37, 38]) for (const i of [0, 1]) V(lx, gy + i, lz, 'minecraft:iron_bars', 'fitness');
  }
  V(37, gy, 31, `minecraft:oak_sign{${signText(['健身角', '文明锻炼 · 量力而行', '', ''])}}`, 'signs');
  // 路灯（墨绿铁柱 2 高 + 灯笼）
  const lamps = [[20, 30], [36, 30], [20, 40], [36, 40], [17, 15], [40, 15], [3, 30], [56, 30], [23, 44], [35, 44]];
  for (const [lx, lz] of lamps) { S(lx, gy, lz, IDS.greenMetal, 'full', 'furniture'); S(lx, gy + 1, lz, IDS.greenMetal, 'full', 'furniture'); V(lx, gy + 2, lz, 'minecraft:lantern[hanging=false]', 'furniture'); }
  // 垃圾分类亭（两柱 + 半砖棚顶 + 4 个分类桶：白瓷桶身 + 铁艺盖）
  {
    for (const lx of [9, 15]) for (const lz of [42, 44]) { S(lx, gy, lz, IDS.greenMetal, 'full', 'garbage'); S(lx, gy + 1, lz, IDS.greenMetal, 'full', 'garbage'); }
    for (let lx = 9; lx <= 15; lx++) for (let lz = 42; lz <= 44; lz++) S(lx, gy + 2, lz, IDS.roofTile, 'slab', 'garbage');
    for (let i = 0; i < 4; i++) { const lx = 11 + i; S(lx, gy, 43, IDS.tile, 'full', 'garbage'); S(lx, gy + 1, 43, IDS.greenMetal, 'slab', 'garbage'); }
    V(10, gy, 44, `minecraft:oak_sign{${signText(['垃圾分类投放点', '厨余·可回收·有害·其他', '', ''])}}`, 'signs');
  }
  // 自行车棚 ×2（墨绿立柱 + 陶瓦半砖棚顶）
  for (const sx of [4, 46]) {
    for (const lx of [sx, sx + 5]) for (const lz of [16, 18]) { S(lx, gy, lz, IDS.greenMetal, 'full', 'bike_shed'); S(lx, gy + 1, lz, IDS.greenMetal, 'full', 'bike_shed'); }
    for (let lx = sx; lx <= sx + 5; lx++) for (let lz = 16; lz <= 18; lz++) S(lx, gy + 2, lz, IDS.roofTile, 'slab', 'bike_shed');
  }
  // 晾衣架 ×2（铁艺立柱 + 铁栏横杆）
  for (const dx of [22, 44]) {
    S(dx, gy, 17, IDS.greenMetal, 'full', 'drying'); S(dx, gy + 1, 17, IDS.greenMetal, 'full', 'drying');
    S(dx + 5, gy, 17, IDS.greenMetal, 'full', 'drying'); S(dx + 5, gy + 1, 17, IDS.greenMetal, 'full', 'drying');
    for (const lx of [dx + 1, dx + 2, dx + 3, dx + 4]) for (const dy of [0, 1]) V(lx, gy + dy, 17, 'minecraft:iron_bars', 'drying');
  }

  // ============ 6. 绿化：绿篱、乔木、花卉、花坛 ============
  for (let lx = 2; lx <= 57; lx++) if (!(lx >= 26 && lx <= 33)) { V(lx, gy, 1, 'minecraft:oak_leaves[persistent=true]', 'green'); }
  for (const [lx, lz, v] of [[13, 12, 0], [29, 12, 1], [46, 12, 0], [13, 16, 1], [35, 17, 0], [52, 16, 1], [17, 44, 0], [52, 40, 1], [5, 34, 0], [55, 35, 1]]) tree(lx, lz, v);
  // 花坛（楼间、活动室前小园艺带）
  flowerBed(46, 43, 52, 45);
  flowerBed(39, 41, 43, 43);
  flowerBed(2, 11, 4, 13);
  // 绿篱沿广场北缘（公告栏后，公告栏占 x27..29,z31，前方避开）
  for (let lx = 30; lx <= 34; lx++) V(lx, gy, 30, 'minecraft:oak_leaves[persistent=true]', 'green');
  for (let lx = 21; lx <= 25; lx++) V(lx, gy, 30, 'minecraft:oak_leaves[persistent=true]', 'green');

  // ============ 7. 组装命令 ============
  const groupOrder = ['paving', 'boundary', 'public', 'gate', 'guard_house', 'activity_room', 'bike_shed', 'garbage', 'furniture', 'fitness', 'drying', 'green', 'signs'];
  const bldOrder = [1, 2, 3, 4, 5, 6].map((n) => `building_${n}`);
  const gIndex = (g) => {
    const i = groupOrder.indexOf(g);
    if (i >= 0 && i < 2) return i;              // paving=0, boundary=1
    const j = bldOrder.indexOf(g);
    if (j >= 0) return 2 + j;                   // 2..7: building_1..6
    return i >= 2 ? 8 + (i - 2) : 99;
  };
  // 让 building_1 在 boundary 后；统一顺序：paving, boundary, building_*, public..., ...
  const orderedGroups = [...groupOrder.slice(0, 2), ...bldOrder, ...groupOrder.slice(2)];
  const commands = [];
  const add = (cmd, group, meta) => commands.push({ cmd, group, ...(meta || {}) });

  // 7.1 场地整平：清空场地范围内 Y0-8..Y0+28 为空气，再回填 Y0-8..Y0 为泥土（分为 ≤30000 体积的 /fill）
  const padX1 = ox - 1, padX2 = ox + ESTATE_W, padZ1 = oz - 1, padZ2 = oz + ESTATE_D;
  function fillParts(x1, y1, z1, x2, y2, z2, block, group) {
    const ySpan = y2 - y1 + 1, zSpan = z2 - z1 + 1;
    const maxX = Math.max(1, Math.floor(30000 / (ySpan * zSpan)));
    for (let xs = x1; xs <= x2; xs += maxX) {
      const xe = Math.min(x2, xs + maxX - 1);
      add(`fill ${xs} ${y1} ${z1} ${xe} ${y2} ${z2} ${block}`, group);
    }
  }
  // 场地是草甸缓坡（实测 91..105）：清空 Y0-16..Y0+28 后回填 Y0-16..Y0 的实心泥土基座（含外围 1 格余量），
  // 既削平高出 Y0 的坡顶，也避免低侧出现悬空。
  fillParts(padX1, Y0 - 16, padZ1, padX2, Y0 + 28, padZ2, 'minecraft:air', 'pad');
  fillParts(padX1, Y0 - 16, padZ1, padX2, Y0, padZ2, 'minecraft:dirt', 'pad');

  // 7.2 单元方块（地面层先清空再 place；其余直接 place；原版直接 setblock）
  const list = [...cells.values()].sort((a, b) => gIndex(a.group) - gIndex(b.group) || a.y - b.y || a.z - b.z || a.x - b.x);
  for (const c of list) {
    if (c.kind === 'studio') {
      if (c.y === Y0) add(`setblock ${c.x} ${c.y} ${c.z} minecraft:air`, c.group);
      const v = c.variant ? ` ${c.variant}` : '';
      add(`aidstudio place ${c.id} ${c.x} ${c.y} ${c.z}${v}`, c.group, { design: c.id, variant: c.variant || null });
    } else {
      add(`setblock ${c.x} ${c.y} ${c.z} ${c.block}`, c.group);
    }
  }

  // 统计
  const byGroup = {}, byDesign = {};
  let studioCount = 0, vanillaCount = 0;
  for (const c of list) {
    byGroup[c.group] = (byGroup[c.group] || 0) + 1;
    if (c.kind === 'studio') { studioCount++; byDesign[c.id] = (byDesign[c.id] || 0) + 1; } else vanillaCount++;
  }
  const summary = {
    schema: 'aidstudio.millennium-blueprint/1',
    estate: '幸福里小区（千禧年老旧居民小区）', origin: { ox, oz }, Y0, gy, footprint: { width: ESTATE_W, depth: ESTATE_D },
    buildings: buildings.map((b) => ({ n: b.n, bx: ox + b.bx, bz: oz + b.bz, width: 16, depth: 7, floors: 5, year: b.year, kind: b.kind, balcony: b.balcony, solar: b.solar, note: b.note })),
    counts: { totalCommands: commands.length, studioPlacements: studioCount, vanillaBlocks: vanillaCount, byGroup, byDesign },
    phases: orderedGroups,
  };
  return { commands, summary };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const a = process.argv.slice(2);
  const get = (name) => { const i = a.indexOf(name); return i >= 0 ? Number(a[i + 1]) : null; };
  const ox = get('--ox'), oz = get('--oz'), Y0 = get('--y0');
  if (!Number.isFinite(ox) || !Number.isFinite(oz) || !Number.isFinite(Y0)) {
    console.error('usage: blueprint.mjs --ox X --oz Z --y0 Y [--out DIR]'); process.exit(2);
  }
  const outIdx = a.indexOf('--out');
  const outDir = outIdx >= 0 ? path.resolve(a[outIdx + 1]) : path.resolve(HERE, '..', 'out', 'millennium-estate', 'plan');
  fs.mkdirSync(outDir, { recursive: true });
  const { commands, summary } = makePlan({ ox, oz, Y0 });
  fs.writeFileSync(path.join(outDir, 'build-commands.json'), JSON.stringify(commands));
  fs.writeFileSync(path.join(outDir, 'build-blueprint.json'), JSON.stringify(summary, null, 2));
  console.log(JSON.stringify(summary.counts, null, 2));
  console.log('BLUEPRINT_OK out=' + outDir);
}
