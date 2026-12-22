import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { decodePngRgba } from '../lib/png.mjs';
import {
  DEFAULT_MATERIAL_SIZE, HD_MIN_SIZE, HD_MAX_SIZE, HD_LEGACY_SIZES, HD_SIZES, HD_MAPS, HD_MAX_PNG_BYTES,
  HD_MANIFEST_SCHEMA, isAllowedHdSize, validateHdSize, generateHdMaps, encodeHdPng,
  hdFileName, generateHdSet, verifyHdManifest,
} from '../lib/hd-textures.mjs';

const TOOLS = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CLI = path.join(TOOLS, 'aidstudio-hd.mjs');

function tempDir(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'aidstudio-hd-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function hslSaturation(r, g, b) {
  const max = Math.max(r, g, b) / 255;
  const min = Math.min(r, g, b) / 255;
  if (max === min) return 0;
  const l = (max + min) / 2;
  const d = max - min;
  return l > 0.5 ? d / (2 - max - min) : d / (max + min);
}

test('尺度规则：默认材质16，HD 可选任意整数17..1024方形，旧powers样例继续兼容', () => {
  assert.equal(DEFAULT_MATERIAL_SIZE, 16);
  assert.equal(HD_MIN_SIZE, 17);
  assert.equal(HD_MAX_SIZE, 1024);
  assert.deepEqual([...HD_LEGACY_SIZES], [64, 256, 512, 1024]);
  assert.deepEqual([...HD_SIZES], [64, 256, 512, 1024], '旧 HD_SIZES 别名仅表示历史样例');
  for (const size of [17, 18, 100, 127, 128, 255, 384, 1000, 1024]) {
    assert.equal(isAllowedHdSize(size), true, `${size} 应允许`);
    assert.equal(validateHdSize(size), size);
  }
  for (const size of [16, 0, -1, 1025, 100.5, NaN, Infinity, '100', null]) {
    assert.equal(isAllowedHdSize(size), false, `${String(size)} 应拒绝`);
    assert.throws(() => validateHdSize(size, 'size'), /size 须为 17–1024 的整数（方形暂限/);
  }
  assert.deepEqual([...HD_MAPS], ['albedo', 'normal', 'pbr']);
  assert.equal(HD_MAX_PNG_BYTES, 8 * 1024 * 1024);
  const name = hdFileName('hd', 'smoked-clay', 'albedo', 1024);
  assert.equal(name, 'hd_smoked-clay_albedo_1024.png');
  assert.equal(hdFileName('hd', 'smoked-clay', 'normal', 384), 'hd_smoked-clay_normal_384.png');
  assert.match(name, /^[A-Za-z0-9_.-]{1,64}$/);
  assert.ok(name.length <= 64);
  assert.throws(() => hdFileName('bad/name', 'smoked-clay', 'albedo', 64), /文件名不合法/);
  assert.throws(() => hdFileName('a'.repeat(60), 'smoked-clay', 'albedo', 1024), /文件名不合法|不合法/);
});

test('64 尺寸三图：确定性、RGBA 长度、低饱和 albedo、法线单位长度与默认 PBR 通道', () => {
  for (const preset of ['smoked-clay', 'lake-slate']) {
    const maps = generateHdMaps({ preset, size: 64 });
    const again = generateHdMaps({ preset, size: 64 });
    assert.equal(maps.size, 64);
    for (const map of HD_MAPS) {
      assert.equal(maps[map].length, 64 * 64 * 4);
      assert.ok(maps[map].equals(again[map]), `${preset}/${map} 须确定性生成`);
    }
    let maxSat = 0;
    let nonFlat = 0;
    for (let i = 0; i < 64 * 64; i++) {
      const [r, g, b, a] = maps.albedo.subarray(i * 4, i * 4 + 4);
      assert.equal(a, 255);
      maxSat = Math.max(maxSat, hslSaturation(r, g, b));
      const [nr, ng, nb, na] = maps.normal.subarray(i * 4, i * 4 + 4);
      assert.equal(na, 255);
      const nx = (nr / 255) * 2 - 1;
      const ny = (ng / 255) * 2 - 1;
      const nz = (nb / 255) * 2 - 1;
      assert.ok(nz > 0);
      assert.ok(Math.abs(Math.sqrt(nx * nx + ny * ny + nz * nz) - 1) < 0.05);
      if (!(nr === 128 && ng === 128 && nb === 255)) nonFlat++;
      const pbr = maps.pbr.subarray(i * 4, i * 4 + 4);
      assert.equal(pbr[2], 0, '默认金属度 0');
      assert.equal(pbr[3], 0, '默认自发光 0');
      assert.ok(pbr[0] >= 1 && pbr[1] >= 1);
    }
    assert.ok(maxSat <= 0.31, `${preset} HD albedo 饱和度 ${maxSat}`);
    assert.ok(nonFlat > 100);
  }
  const custom = generateHdMaps({ preset: 'smoked-clay', size: 64, relief: 0, roughness: 0.5, metallic: 0.5, emissive: 200 });
  for (let i = 0; i < 64 * 64; i++) assert.deepEqual([...custom.normal.subarray(i * 4, i * 4 + 4)], [128, 128, 255, 255]);
  assert.equal(custom.pbr[2], 128);
  assert.equal(custom.pbr[3], 200);
});

test('四个尺寸均能编码为正方形 RGBA8 PNG 且单张 ≤8 MiB', () => {
  for (const size of HD_SIZES) {
    const maps = generateHdMaps({ preset: 'smoked-clay', size });
    for (const map of HD_MAPS) {
      const png = encodeHdPng(maps[map], size);
      assert.ok(png.length <= HD_MAX_PNG_BYTES, `${size}/${map} PNG ${png.length} 字节超限`);
      const decoded = decodePngRgba(png);
      assert.equal(decoded.width, size);
      assert.equal(decoded.height, size);
      assert.ok(decoded.rgba.equals(maps[map]));
    }
  }
});

test('任意非 2 的幂尺寸 17/100/384 与边界 1024 均可生成合法三图', () => {
  for (const size of [17, 100, 384, 1024]) {
    const maps = generateHdMaps({ preset: 'smoked-clay', size });
    assert.equal(maps.size, size);
    for (const map of HD_MAPS) {
      assert.equal(maps[map].length, size * size * 4);
      const png = encodeHdPng(maps[map], size);
      assert.ok(png.length <= HD_MAX_PNG_BYTES, `${size}/${map}`);
      const decoded = decodePngRgba(png);
      assert.equal(decoded.width, size);
      assert.equal(decoded.height, size);
      assert.ok(decoded.rgba.equals(maps[map]));
    }
    // 法线/颜色/通道数据有限且合法：抽查非中性法线及 PBR 通道。
    let nonFlat = 0;
    for (let i = 0; i < size * size; i++) {
      const [r, g, b, a] = maps.normal.subarray(i * 4, i * 4 + 4);
      assert.equal(a, 255);
      for (const value of maps.albedo.subarray(i * 4, i * 4 + 4)) assert.ok(Number.isInteger(value) && value >= 0 && value <= 255);
      for (const value of maps.pbr.subarray(i * 4, i * 4 + 4)) assert.ok(Number.isInteger(value) && value >= 0 && value <= 255);
      if (!(r === 128 && g === 128 && b === 255)) nonFlat++;
    }
    assert.ok(nonFlat > size, `${size} 法线应有砖缝起伏`);
  }
});

test('非法尺寸/预设/名称/seed 被拒绝', () => {
  assert.throws(() => generateHdMaps({ preset: 'smoked-clay', size: 16 }), /size 须为/);
  assert.throws(() => generateHdMaps({ preset: 'smoked-clay', size: 1025 }), /size 须为/);
  assert.throws(() => generateHdMaps({ preset: 'smoked-clay', size: 100.5 }), /size 须为/);
  assert.throws(() => generateHdMaps({ preset: 'nope', size: 64 }), /未知.*预设/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', presets: ['smoked-clay', 'smoked-clay'] }), /不能重复/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', presets: [] }), /不能为空/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', sizes: [16] }), /size 须为/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', sizes: [1025] }), /size 须为/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', sizes: [], variants: [] }), /不能同时为空/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', variants: [{ albedo: 17, normal: 16, pbr: 17 }] }), /normal 须为 17–1024/);
  assert.throws(() => generateHdSet({
    outDir: '/tmp/x', sizes: [],
    variants: [{ albedo: 100, normal: 100, pbr: 100 }, { albedo: 100, normal: 100, pbr: 100 }],
  }), /label 不能重复/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', name: 'bad name' }), /name 须为/);
  assert.throws(() => generateHdSet({ outDir: '/tmp/x', seed: 1.5 }), /seed/);
  assert.throws(() => encodeHdPng(new Uint8Array(10), 64), /RGBA 长度/);
  assert.throws(() => encodeHdPng(new Uint8Array(64 * 64 * 4), 128), /RGBA 长度/);
  assert.throws(() => encodeHdPng(new Uint8Array(16 * 16 * 4), 16), /size 须为/);
});

test('CLI generate 生成两预设×四尺寸 24 张图与 manifest，verify 可校验哈希并在篡改后失败', (t) => {
  const dir = tempDir(t);
  const generated = spawnSync(process.execPath, [CLI, 'generate', '--out', dir, '--presets', 'smoked-clay,lake-slate', '--sizes', '64,256,512,1024'], { encoding: 'utf8' });
  assert.equal(generated.status, 0, generated.stderr);
  const summary = JSON.parse(generated.stdout);
  assert.equal(summary.ok, true);
  assert.equal(summary.defaultMaterialSize, 16);
  assert.deepEqual(summary.allowedSizeRange, [17, 1024]);
  assert.equal(summary.sets, 8);
  assert.equal(summary.files, 24);
  assert.ok(summary.totalBytes > 1024 * 1024 && summary.totalBytes < 8 * 1024 * 1024);
  assert.deepEqual(summary.mixedVariants, [
    'smoked-clay_a1024_n512_p256', 'smoked-clay_a512_n256_p64',
    'lake-slate_a1024_n512_p256', 'lake-slate_a512_n256_p64',
  ]);
  const manifestPath = path.join(dir, 'manifest.json');
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  assert.equal(manifest.schema, HD_MANIFEST_SCHEMA);
  assert.equal(manifest.sets.length, 8);
  for (const set of manifest.sets) {
    assert.deepEqual([set.preset, set.size], [set.preset, set.size]);
    assert.equal(set.estimatedVramBytes, set.size * set.size * 4 * 3);
    for (const map of HD_MAPS) {
      const entry = set.channels[map];
      assert.equal(entry.file, `hd_${set.preset}_${map}_${set.size}.png`);
      assert.ok(fs.existsSync(path.join(dir, entry.file)));
      assert.ok(fs.statSync(path.join(dir, entry.file)).size <= HD_MAX_PNG_BYTES);
      assert.equal(crypto.createHash('sha256').update(fs.readFileSync(path.join(dir, entry.file))).digest('hex'), entry.sha256);
    }
  }
  const mixed = manifest.mixedVariants.find((m) => m.name === 'lake-slate_a1024_n512_p256');
  assert.equal(mixed.channels.albedo.width, 1024);
  assert.equal(mixed.channels.normal.width, 512);
  assert.equal(mixed.channels.pbr.width, 256);
  assert.equal(mixed.estimatedVramBytes, 1024 * 1024 * 4 + 512 * 512 * 4 + 256 * 256 * 4);

  const verified = spawnSync(process.execPath, [CLI, 'verify', manifestPath, '--decode'], { encoding: 'utf8' });
  assert.equal(verified.status, 0, verified.stderr || verified.stdout);
  const result = JSON.parse(verified.stdout);
  assert.equal(result.ok, true);
  assert.deepEqual(result.allowedSizeRange, [17, 1024]);
  assert.equal(result.sets, 8);
  assert.equal(result.checked, 36);
  assert.deepEqual(result.problems, []);
  assert.equal(spawnSync(process.execPath, [CLI, 'sizes'], { encoding: 'utf8' }).status, 0);
  assert.equal(spawnSync(process.execPath, [CLI, 'generate'], { encoding: 'utf8' }).status, 1);
  assert.equal(spawnSync(process.execPath, [CLI, 'bogus'], { encoding: 'utf8' }).status, 1);

  // 篡改一个文件后必须报告 sha/字节错误。
  const target = path.join(dir, 'hd_smoked-clay_albedo_64.png');
  const bytes = fs.readFileSync(target);
  bytes[bytes.length - 1] ^= 0xff;
  fs.writeFileSync(target, bytes);
  const tampered = verifyHdManifest(manifestPath, { decode: true });
  assert.equal(tampered.ok, false);
  assert.ok(tampered.problems.some((p) => p.includes('sha256') || p.includes('校验') || p.includes('解码')));
  assert.equal(spawnSync(process.execPath, [CLI, 'verify', manifestPath], { encoding: 'utf8' }).status, 1);
});

test('CLI --size 可重复生成任意尺寸100/384；逐通道 --albedo-size/--normal-size/--pbr-size 独立选择', (t) => {
  const dir = tempDir(t);
  const uniform = path.join(dir, 'uniform');
  const gen = spawnSync(process.execPath, [CLI, 'generate', '--out', uniform, '--presets', 'smoked-clay', '--size', '100', '--size', '384'], { encoding: 'utf8' });
  assert.equal(gen.status, 0, gen.stderr);
  const summary = JSON.parse(gen.stdout);
  assert.equal(summary.defaultMaterialSize, 16);
  assert.deepEqual(summary.allowedSizeRange, [17, 1024]);
  assert.deepEqual(summary.sizes, [100, 384]);
  assert.equal(summary.sets, 2);
  assert.equal(summary.files, 6);
  assert.deepEqual(summary.mixedVariants, []);
  const manifest = JSON.parse(fs.readFileSync(path.join(uniform, 'manifest.json'), 'utf8'));
  assert.equal(manifest.defaultMaterialSize, 16);
  assert.equal(manifest.allowedSizeMin, 17);
  assert.equal(manifest.allowedSizeMax, 1024);
  assert.equal(manifest.squareOnly, true);
  assert.equal(manifest.files.length, 6);
  for (const set of manifest.sets) {
    assert.ok([100, 384].includes(set.size));
    for (const map of HD_MAPS) {
      const entry = set.channels[map];
      assert.equal(entry.file, `hd_smoked-clay_${map}_${set.size}.png`);
      assert.equal(entry.width, set.size);
      assert.equal(entry.height, set.size);
      const decoded = decodePngRgba(fs.readFileSync(path.join(uniform, entry.file)));
      assert.equal(decoded.width, set.size);
      assert.equal(decoded.height, set.size);
    }
  }
  const verified = spawnSync(process.execPath, [CLI, 'verify', path.join(uniform, 'manifest.json'), '--decode'], { encoding: 'utf8' });
  assert.equal(verified.status, 0, verified.stderr || verified.stdout);
  assert.equal(JSON.parse(verified.stdout).checked, 6);

  const mixedDir = path.join(dir, 'mixed');
  const mixedGen = spawnSync(process.execPath, [CLI, 'generate', '--out', mixedDir, '--presets', 'smoked-clay', '--size', '100', '--albedo-size', '100', '--normal-size', '384', '--pbr-size', '100'], { encoding: 'utf8' });
  assert.equal(mixedGen.status, 0, mixedGen.stderr);
  const mixedSummary = JSON.parse(mixedGen.stdout);
  assert.equal(mixedSummary.sets, 0);
  assert.equal(mixedSummary.files, 3);
  assert.deepEqual(mixedSummary.mixedVariants, ['smoked-clay_a100_n384_p100']);
  const mixedManifest = JSON.parse(fs.readFileSync(path.join(mixedDir, 'manifest.json'), 'utf8'));
  assert.equal(mixedManifest.sets.length, 0);
  const mixed = mixedManifest.mixedVariants[0];
  assert.equal(mixed.channels.albedo.width, 100);
  assert.equal(mixed.channels.normal.width, 384);
  assert.equal(mixed.channels.pbr.width, 100);
  assert.equal(mixed.estimatedVramBytes, 100 * 100 * 4 + 384 * 384 * 4 + 100 * 100 * 4);
  const mixedVerified = spawnSync(process.execPath, [CLI, 'verify', path.join(mixedDir, 'manifest.json'), '--decode'], { encoding: 'utf8' });
  assert.equal(mixedVerified.status, 0, mixedVerified.stderr || mixedVerified.stdout);
  assert.equal(JSON.parse(mixedVerified.stdout).checked, 3);

  const overrideOnly = path.join(dir, 'override');
  const overrideGen = spawnSync(process.execPath, [CLI, 'generate', '--out', overrideOnly, '--size', '100', '--normal-size', '384'], { encoding: 'utf8' });
  assert.equal(overrideGen.status, 0, overrideGen.stderr);
  const overrideManifest = JSON.parse(fs.readFileSync(path.join(overrideOnly, 'manifest.json'), 'utf8'));
  assert.equal(overrideManifest.mixedVariants[0].name, 'smoked-clay_a100_n384_p100');
  assert.equal(overrideManifest.mixedVariants[0].channels.albedo.width, 100);
  assert.equal(overrideManifest.mixedVariants[0].channels.pbr.width, 100);
});

test('非法 CLI 尺寸参数被拒绝；sizes 子命令与 help 说明默认16/opt-in/17..1024；旧 powers 默认仍兼容', (t) => {
  const dir = tempDir(t);
  for (const args of [['--size', '16'], ['--size', '1025'], ['--size', '100.5'], ['--size', '100', '--albedo-size', '16']]) {
    const bad = spawnSync(process.execPath, [CLI, 'generate', '--out', path.join(dir, 'bad'), ...args], { encoding: 'utf8' });
    assert.equal(bad.status, 1, args.join(' '));
  }
  const sizes = spawnSync(process.execPath, [CLI, 'sizes'], { encoding: 'utf8' });
  const info = JSON.parse(sizes.stdout);
  assert.equal(info.defaultMaterialSize, 16);
  assert.deepEqual(info.allowedSizeRange, [17, 1024]);
  assert.deepEqual(info.legacySampleSizes, [64, 256, 512, 1024]);
  const help = spawnSync(process.execPath, [CLI, 'help'], { encoding: 'utf8' });
  assert.match(help.stdout, /默认材质仍是 16×16/);
  assert.match(help.stdout, /opt-in/);
  assert.match(help.stdout, /17..1024|17–1024/);
  assert.match(help.stdout, /--weathering 0\.\.1/);
  assert.match(help.stdout, /做旧/);

  // 完全省略尺寸参数时仍保持旧 powers 样例兼容。
  const legacyDefault = path.join(dir, 'legacy-default');
  const generated = spawnSync(process.execPath, [CLI, 'generate', '--out', legacyDefault, '--presets', 'smoked-clay'], { encoding: 'utf8' });
  assert.equal(generated.status, 0, generated.stderr);
  const summary = JSON.parse(generated.stdout);
  assert.deepEqual(summary.sizes, [64, 256, 512, 1024]);
  assert.equal(summary.files, 12);
  assert.deepEqual(summary.mixedVariants, ['smoked-clay_a1024_n512_p256', 'smoked-clay_a512_n256_p64']);
});

test('AI 尺度决策同步到 guide、tools README、presets README 与全链路文档，旧 powers 仅作兼容样例', () => {
  const docs = [
    ['tools/README.md', fs.readFileSync(path.join(TOOLS, 'README.md'), 'utf8')],
    ['tools/presets/README.md', fs.readFileSync(path.join(TOOLS, 'presets', 'README.md'), 'utf8')],
    ['docs/FULLCHAIN_TESTING.md', fs.readFileSync(path.resolve(TOOLS, '..', 'docs', 'FULLCHAIN_TESTING.md'), 'utf8')],
  ];
  for (const [name, text] of docs) {
    assert.match(text, /默认[^\n]{0,30}16/, `${name} 应说明默认 16`);
    assert.match(text, /opt-in/i, `${name} 应说明 HD 为 opt-in`);
    assert.match(text, /17\s*[–-]\s*1024/, `${name} 应说明允许任意整数 17–1024`);
    assert.match(text, /64\/256\/512\/1024/, `${name} 应保留旧 powers 样例兼容说明`);
    assert.match(text, /weathering/i, `${name} 应说明可选 seeded weathering`);
    assert.match(text, /做旧/, `${name} 应说明做旧是可选风格`);
    assert.doesNotMatch(text, /只允许\s*`?64,256,512,1024|尺寸固定为\s*64|只能(?:是|选)\s*64\/256\/512\/1024/, `${name} 不应再声称只能旧四档`);
  }
  const guide = spawnSync(process.execPath, [path.join(TOOLS, 'aidstudio-design.mjs'), 'guide'], { encoding: 'utf8' });
  assert.equal(guide.status, 0, guide.stderr);
  assert.match(guide.stdout, /默认材质与对象使用 16×16/);
  assert.match(guide.stdout, /opt-in/);
  assert.match(guide.stdout, /17–1024/);
  assert.match(guide.stdout, /64\/256\/512\/1024/);
  assert.match(guide.stdout, /按实际需要/);
  assert.match(guide.stdout, /不要惯性选 1024/);
  assert.match(guide.stdout, /weathering/i);
  assert.match(guide.stdout, /做旧/);
});

test('HD 可选 seeded weathering：默认/0 完全不变、同种子可复现、不同种子与强度分布不同、三图链路联动', (t) => {
  const base = generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42 });
  const off = generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42, weathering: 0 });
  for (const map of HD_MAPS) assert.ok(base[map].equals(off[map]), `${map} 默认应与 weathering=0 完全一致`);
  const a = generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42, weathering: 0.7 });
  const a2 = generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42, weathering: 0.7 });
  for (const map of HD_MAPS) {
    assert.ok(a[map].equals(a2[map]), `${map} 同种子须确定性复现`);
    assert.ok(!a[map].equals(base[map]), `${map} 做旧后应有变化`);
    const png = encodeHdPng(a[map], 100);
    assert.ok(png.length <= HD_MAX_PNG_BYTES);
    assert.equal(decodePngRgba(png).width, 100);
  }
  const otherSeed = generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 43, weathering: 0.7 });
  for (const map of HD_MAPS) assert.ok(!otherSeed[map].equals(a[map]), `${map} 不同种子应不同`);
  const weaker = generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42, weathering: 0.25 });
  assert.ok(!weaker.albedo.equals(a.albedo) && !weaker.normal.equals(a.normal) && !weaker.pbr.equals(a.pbr));
  let maxSat = 0;
  for (let i = 0; i < 100 * 100; i++) {
    const [r, g, b, alpha] = a.albedo.subarray(i * 4, i * 4 + 4);
    assert.equal(alpha, 255);
    maxSat = Math.max(maxSat, hslSaturation(r, g, b));
    const pbr = a.pbr.subarray(i * 4, i * 4 + 4);
    assert.equal(pbr[2], 0, '默认金属度保持 0');
    assert.equal(pbr[3], 0, '默认自发光保持 0');
  }
  assert.ok(maxSat <= 0.31, `做旧 HD albedo 饱和度 ${maxSat}`);
  assert.ok(generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42, weathering: true }).albedo.equals(generateHdMaps({ preset: 'smoked-clay', size: 100, seed: 42, weathering: 0.6 }).albedo));

  const dir = tempDir(t);
  const first = path.join(dir, 'weather-a');
  const second = path.join(dir, 'weather-b');
  const other = path.join(dir, 'weather-other');
  for (const [out, seed] of [[first, '42'], [second, '42'], [other, '43']]) {
    const generated = spawnSync(process.execPath, [CLI, 'generate', '--out', out, '--presets', 'smoked-clay', '--size', '100', '--seed', seed, '--weathering', '0.6'], { encoding: 'utf8' });
    assert.equal(generated.status, 0, generated.stderr);
    const summary = JSON.parse(generated.stdout);
    assert.equal(summary.weathering, 0.6);
    const manifest = JSON.parse(fs.readFileSync(path.join(out, 'manifest.json'), 'utf8'));
    assert.equal(manifest.weathering, 0.6);
    assert.equal(manifest.sets[0].weathering, 0.6);
    assert.ok(manifest.sets[0].seed === Number(seed));
    const verified = spawnSync(process.execPath, [CLI, 'verify', path.join(out, 'manifest.json'), '--decode'], { encoding: 'utf8' });
    assert.equal(verified.status, 0, verified.stderr || verified.stdout);
  }
  const sha = (dirName, map) => crypto.createHash('sha256').update(fs.readFileSync(path.join(dirName, `hd_smoked-clay_${map}_100.png`))).digest('hex');
  for (const map of HD_MAPS) {
    assert.equal(sha(first, map), sha(second, map), `${map} CLI 同 seed 应复现一致`);
    assert.notEqual(sha(first, map), sha(other, map), `${map} CLI 不同 seed 应不同`);
  }
  const bad = spawnSync(process.execPath, [CLI, 'generate', '--out', path.join(dir, 'bad'), '--size', '100', '--weathering', '1.2'], { encoding: 'utf8' });
  assert.equal(bad.status, 1);
  assert.match(bad.stderr, /--weathering 需要 0–1/);
});
