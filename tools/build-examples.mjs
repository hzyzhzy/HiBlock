#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { brickMaps } from './lib/textures.mjs';
import { materialDesign } from './lib/design.mjs';
import { compileBlueprint } from './lib/blueprint.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));

export const EXAMPLE_META = Object.freeze({
  smokedClay: {
    slot: 0,
    label: '烟熏陶土砖',
    why: '原版砖类与深板岩瓦缺少低饱和烟熏陶土色；先新增一套16×16三图材质，统一供整砖、半砖、楼梯三态，避免为每种造型另造方块。',
    texture: { preset: 'smoked-clay', seed: 11 },
  },
  lakeSlate: {
    slot: 1,
    label: '湖灰青石砖',
    why: '原版深板岩瓦偏冷硬、石砖偏亮，缺少低饱和湖灰青石砖色；先新增一套16×16三图材质，整砖、半砖、楼梯统一共用。',
    texture: { preset: 'lake-slate', seed: 23 },
  },
});

export const CORBEL_WHY = '烟熏陶土整砖、半砖、楼梯已在 material_0 登记，但三态在单格内只能形成直边叠级或直斜面，无法还原连续内凹托臂曲线；改用单格自由体素。';
export const ARCH_WHY = '湖灰青石砖与烟熏陶土砖的整砖、半砖、楼梯已分别在 material_1、material_0 登记；标准三态无法在两格宽的单个独立构件上开出连续半圆拱洞，改用多格体素对象。';

export function buildCorbelBlueprint() {
  const grid = 16;
  const layers = [];
  for (let y = 0; y < grid; y++) {
    const zMax = Math.round(3 + 12 * Math.sqrt(y / (grid - 1)));
    const rows = [];
    for (let z = 0; z < grid; z++) rows.push(z <= zMax ? '1'.repeat(grid) : '.'.repeat(grid));
    layers.push(rows);
  }
  return {
    format: 'aidstudio.blueprint/1',
    note: '单格托臂，y 自下而上；每层 z=0 是贴墙背面，向 z=15 伸出',
    id: 'clay_corbel',
    label: '烟熏陶土托臂',
    why: CORBEL_WHY,
    grid,
    width: 1,
    height: 1,
    depth: 1,
    textures: [{ preset: 'smoked-clay', seed: 11 }],
    interaction: {
      message: '轻触烟熏陶土托臂',
      sound: 'minecraft:block.bell.use',
      volume: 0.8,
      pitch: 1.0,
    },
    layers,
  };
}

export function buildArchBlueprint() {
  const grid = 8;
  const width = 2;
  const height = 2;
  const depth = 1;
  const nx = width * grid;
  const ny = height * grid;
  const nz = depth * grid;
  const isOpening = (x, y) => {
    if (x < 0 || x >= nx || y < 0 || y >= ny) return false;
    const dx = x + 0.5 - 8;
    const py = y + 0.5;
    if (py < 7) return Math.abs(dx) < 5;
    return dx * dx + (py - 7) * (py - 7) < 25;
  };
  const layers = [];
  for (let y = 0; y < ny; y++) {
    let row = '';
    for (let x = 0; x < nx; x++) {
      if (isOpening(x, y)) {
        row += '.';
        continue;
      }
      let touchesOpening = false;
      for (let dz = -1; dz <= 1 && !touchesOpening; dz++) {
        for (let dy = -1; dy <= 1 && !touchesOpening; dy++) {
          for (let dx = -1; dx <= 1; dx++) {
            if ((dx || dy || dz) && isOpening(x + dx, y + dy)) {
              touchesOpening = true;
              break;
            }
          }
        }
      }
      row += touchesOpening || y >= ny - 2 ? '2' : '1';
    }
    layers.push(Array.from({ length: nz }, () => row));
  }
  return {
    format: 'aidstudio.blueprint/1',
    note: '两格宽两格高的独立拱窗墙片；1=湖灰青石砖主体，2=烟熏陶土拱边与压顶，半圆拱洞贯通厚度方向',
    id: 'lake_arch_screen',
    label: '湖灰拱窗墙片',
    why: ARCH_WHY,
    grid,
    width,
    height,
    depth,
    textures: [
      { preset: 'lake-slate', seed: 23 },
      { preset: 'smoked-clay', seed: 11 },
    ],
    layers,
  };
}

export function buildReusePlan() {
  return {
    schema: 'aidstudio.plan/1',
    route: 'reuse_vanilla',
    title: '湖岸仓库墙裙：直接复用现有石砖三态',
    requirement: '低饱和灰蓝墙裙，配整砖墙身、半砖压顶和楼梯收边；三种形态都要能直接放置并保留标准碰撞。',
    vanilla: [
      { block: 'minecraft:deepslate_tiles', role: '整砖墙身与柱脚' },
      { block: 'minecraft:deepslate_tile_slab', role: '半砖压顶与腰线' },
      { block: 'minecraft:deepslate_tile_stairs', role: '楼梯基座收边与转角过渡' },
    ],
    why: '整合包已有深板岩瓦系列的整砖、半砖、楼梯，颜色接近目标低饱和灰蓝，三种形态齐全，可直接放置，不需要新增材质槽或自定义几何。',
    next: '交给现有施工流程并做现场勘察/预览；不要为这套墙裙调用 /aidstudio define。',
    note: '这是教学用的设计决策记录，不是 /aidstudio define 的输入。',
  };
}

export function buildArtifacts() {
  const smoked = EXAMPLE_META.smokedClay;
  const slate = EXAMPLE_META.lakeSlate;
  const corbel = buildCorbelBlueprint();
  const arch = buildArchBlueprint();
  const artifacts = new Map();
  const putJson = (relative, value, pretty = false) => artifacts.set(relative, `${JSON.stringify(value, null, pretty ? 2 : 0)}\n`);

  putJson('examples/01_reuse_vanilla.plan.json', buildReusePlan(), true);
  const smokedMaps = brickMaps(smoked.texture);
  putJson('examples/02_material_smoked_clay.json', materialDesign({
    slot: smoked.slot, label: smoked.label, why: smoked.why,
    albedo: smokedMaps.albedo, normal: smokedMaps.normal, pbr: smokedMaps.pbr,
  }));
  const slateMaps = brickMaps(slate.texture);
  putJson('examples/03_material_lake_slate.json', materialDesign({
    slot: slate.slot, label: slate.label, why: slate.why,
    albedo: slateMaps.albedo, normal: slateMaps.normal, pbr: slateMaps.pbr,
  }));
  putJson('blueprints/clay_corbel.bp.json', corbel, true);
  putJson('blueprints/lake_arch_screen.bp.json', arch, true);
  putJson('examples/04_object_clay_corbel.json', compileBlueprint(corbel));
  putJson('examples/05_object_lake_arch_screen.json', compileBlueprint(arch));
  return artifacts;
}

function runCli() {
  const check = process.argv.includes('--check');
  const artifacts = buildArtifacts();
  const problems = [];
  for (const [relative, content] of artifacts) {
    const target = path.join(HERE, relative);
    if (check) {
      if (!fs.existsSync(target)) problems.push(`缺少 ${relative}`);
      else if (fs.readFileSync(target, 'utf8') !== content) problems.push(`与生成结果不一致 ${relative}`);
    } else {
      fs.mkdirSync(path.dirname(target), { recursive: true });
      fs.writeFileSync(target, content, 'utf8');
    }
  }
  if (problems.length) {
    process.stderr.write(`${problems.join('\n')}\n`);
    process.exitCode = 1;
    return;
  }
  process.stdout.write(`${check ? '一致' : '已写入'}：${artifacts.size} 个蓝图/示例文件\n`);
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) runCli();
