import test from 'node:test';
import assert from 'node:assert/strict';
import { encodePng, decodePngRgba, crc32 } from '../lib/png.mjs';
import {
  BRICK_PRESETS, LOW_SATURATION_CEILING, brickTexture, brickAlbedo, brickNormal, brickPbr, brickMaps,
  flatNormalTexture, resolveBrickOptions, hslToRgb,
} from '../lib/textures.mjs';

function hslSaturation(r, g, b) {
  const max = Math.max(r, g, b) / 255;
  const min = Math.min(r, g, b) / 255;
  if (max === min) return 0;
  const l = (max + min) / 2;
  const d = max - min;
  return l > 0.5 ? d / (2 - max - min) : d / (max + min);
}

test('CRC32 与标准向量一致', () => {
  assert.equal(crc32(Buffer.from('123456789', 'ascii')), 0xcbf43926);
});

test('所有预设生成 16×16 低饱和 RGBA 砖纹，PNG 往返像素一致', () => {
  for (const preset of Object.keys(BRICK_PRESETS)) {
    const rgba = brickTexture({ preset });
    assert.equal(rgba.length, 1024, preset);
    let maxSaturation = 0;
    let hasMortarTone = false;
    const brickProminent = hslToRgb(BRICK_PRESETS[preset].hue, BRICK_PRESETS[preset].saturation, BRICK_PRESETS[preset].lightness);
    for (let p = 0; p < 256; p++) {
      const [r, g, b, a] = rgba.subarray(p * 4, p * 4 + 4);
      assert.equal(a, 255);
      maxSaturation = Math.max(maxSaturation, hslSaturation(r, g, b));
      if (Math.abs(r - brickProminent[0]) > 25 || Math.abs(g - brickProminent[1]) > 25) hasMortarTone = true;
    }
    assert.ok(maxSaturation <= LOW_SATURATION_CEILING + 0.006, `${preset} 饱和度 ${maxSaturation} 越过上限`);
    assert.ok(hasMortarTone, `${preset} 应有与砖面色不同的灰缝色`);

    const png = encodePng(rgba);
    assert.ok(png.length <= 4096, `${preset} PNG ${png.length} 字节超过上限`);
    assert.deepEqual([...png.subarray(0, 8)], [137, 80, 78, 71, 13, 10, 26, 10]);
    assert.equal(png.toString('ascii', 12, 16), 'IHDR');
    assert.equal(png.readUInt32BE(16), 16);
    assert.equal(png.readUInt32BE(20), 16);
    assert.equal(png[24], 8);
    assert.equal(png[25], 6);
    const decoded = decodePngRgba(png);
    assert.equal(decoded.width, 16);
    assert.equal(decoded.height, 16);
    assert.ok(decoded.rgba.equals(rgba));
    assert.equal(Buffer.from(png.toString('base64'), 'base64').toString('hex'), png.toString('hex'));
    assert.equal(brickTexture({ preset }).toString('hex'), rgba.toString('hex'), `${preset} 必须确定性复现`);
  }
});

test('种子和覆写参数改变砖纹，但仍在低饱和范围', () => {
  const a = brickTexture({ preset: 'smoked-clay', seed: 11 });
  const b = brickTexture({ preset: 'smoked-clay', seed: 12 });
  assert.notDeepEqual(a, b);
  assert.equal(a.length, b.length);
  const custom = resolveBrickOptions({ preset: 'smoked-clay', saturation: 0.12, lightness: 0.52 });
  assert.equal(custom.saturation, 0.12);
  assert.equal(custom.lightness, 0.52);
  assert.equal(custom.seed, 11);
  const customRgba = brickTexture({ preset: 'smoked-clay', saturation: 0.12, lightness: 0.52 });
  assert.notDeepEqual(customRgba, a);
});

test('高饱和、越界和未知预设被拒绝', () => {
  assert.throws(() => brickTexture({ preset: 'smoked-clay', saturation: 0.31 }), /0\.04–0\.3 之间/);
  assert.throws(() => brickTexture({ preset: 'smoked-clay', saturation: 0.9 }), RangeError);
  assert.throws(() => brickTexture({ preset: 'smoked-clay', mortarSaturation: 0.4 }), RangeError);
  assert.throws(() => brickTexture({ preset: 'nope' }), /未知砖纹预设/);
  assert.throws(() => brickTexture({ preset: 'smoked-clay', hue: 360 }), RangeError);
  assert.throws(() => brickTexture({ preset: 'smoked-clay', seed: 1.5 }), RangeError);
  assert.throws(() => resolveBrickOptions(null), TypeError);
  assert.throws(() => brickPbr({ preset: 'smoked-clay', roughness: 1.01 }), RangeError);
  assert.throws(() => brickPbr({ preset: 'smoked-clay', metallic: -0.01 }), RangeError);
  assert.throws(() => brickPbr({ preset: 'smoked-clay', emissive: 256 }), RangeError);
  assert.throws(() => brickNormal({ preset: 'smoked-clay', relief: 4.01 }), RangeError);
  assert.throws(() => brickPbr({ preset: 'smoked-clay', aoDepth: 0.91 }), RangeError);
});

test('每套预设同时生成合规 albedo / normal / pbr 三图且各 ≤4096 字节', () => {
  assert.equal(brickAlbedo, brickTexture);
  for (const preset of Object.keys(BRICK_PRESETS)) {
    const maps = brickMaps({ preset });
    assert.deepEqual(Object.keys(maps), ['albedo', 'normal', 'pbr']);
    for (const map of ['albedo', 'normal', 'pbr']) {
      assert.equal(maps[map].length, 1024, `${preset}/${map}`);
      const png = encodePng(maps[map]);
      assert.ok(png.length <= 4096, `${preset}/${map} PNG ${png.length} 字节`);
      assert.ok(decodePngRgba(png).rgba.equals(maps[map]));
    }
    let nonFlat = 0;
    for (let i = 0; i < 256; i++) {
      const [r, g, b, a] = maps.normal.subarray(i * 4, i * 4 + 4);
      assert.equal(a, 255);
      const nx = (r / 255) * 2 - 1;
      const ny = (g / 255) * 2 - 1;
      const nz = (b / 255) * 2 - 1;
      assert.ok(nz > 0, '法线 Z 应朝外');
      assert.ok(Math.abs(Math.sqrt(nx * nx + ny * ny + nz * nz) - 1) < 0.035, '法线应近似单位长度');
      if (!(r === 128 && g === 128 && b === 255)) nonFlat++;
      const pbr = maps.pbr.subarray(i * 4, i * 4 + 4);
      for (const channel of pbr) assert.ok(Number.isInteger(channel) && channel >= 0 && channel <= 255);
      assert.equal(pbr[2], 0, '默认砖纹金属度为 0');
      assert.equal(pbr[3], 0, '默认砖纹自发光为 0');
      assert.ok(pbr[0] >= 1 && pbr[0] <= 255);
    }
    assert.ok(nonFlat > 20, `${preset} 法线应按砖缝起伏`);
    const png = encodePng(maps.pbr);
    assert.ok(png.toString('base64').length < 1366);
  }
});

test('平坦法线为 (128,128,255)，PBR 通道按 AO/粗糙度/金属度/自发光编码', () => {
  const flat = flatNormalTexture();
  for (let i = 0; i < 256; i++) assert.deepEqual([...flat.subarray(i * 4, i * 4 + 4)], [128, 128, 255, 255]);
  assert.ok(brickNormal({ preset: 'smoked-clay', relief: 0 }).equals(flat));
  const custom = brickPbr({ preset: 'smoked-clay', roughness: 0.5, metallic: 0.5, emissive: 200, aoDepth: 0.5 });
  assert.equal(custom[4 * 0 + 2], 128, '金属度 0.5 → 128');
  assert.equal(custom[3], 200, '自发光 → A 通道 200');
  // 灰缝 (x=0,y=0) 的 AO 约为 0.5，粗糙度至少比砖面基线高 0.10。
  assert.ok(Math.abs(custom[0] - 128) <= 16, `灰缝 AO ${custom[0]}`);
  assert.ok(Math.abs(custom[1] - (0.60 * 255)) <= 12, `灰缝粗糙度 ${custom[1]}`);
  // 砖面 (x=1,y=1) 的 AO 接近满值。
  const brickPixel = (1 * 16 + 1) * 4;
  assert.ok(custom[brickPixel] >= 230);
});

test('解码器拒绝截断、坏校验和与非 8-bit RGBA 输入', () => {
  const png = encodePng(brickTexture({ preset: 'lake-slate' }));
  assert.throws(() => decodePngRgba(png.subarray(0, png.length - 6)), /截断|缺少/);
  const corrupted = Buffer.from(png);
  corrupted[30] ^= 0xff;
  assert.throws(() => decodePngRgba(corrupted), /校验和/);
  assert.throws(() => decodePngRgba(Buffer.from('not a png')), /签名/);
  const tiny = encodePng(Buffer.alloc(4 * 4 * 4, 255), 4, 4);
  assert.equal(decodePngRgba(tiny).width, 4);
});

test('低分辨率可选 seeded weathering：默认关闭字节不变，同种子可复现，albedo/normal/pbr 联动变化', () => {
  const base = brickMaps({ preset: 'smoked-clay', seed: 42 });
  const off = brickMaps({ preset: 'smoked-clay', seed: 42, weathering: 0 });
  for (const map of ['albedo', 'normal', 'pbr']) assert.ok(base[map].equals(off[map]), `${map} 默认应与 weathering=0 完全一致`);
  assert.ok(brickMaps({ preset: 'smoked-clay', seed: 42, weathering: false }).albedo.equals(base.albedo));
  const a = brickMaps({ preset: 'smoked-clay', seed: 42, weathering: 0.65 });
  const a2 = brickMaps({ preset: 'smoked-clay', seed: 42, weathering: 0.65 });
  assert.ok(brickMaps({ preset: 'smoked-clay', seed: 42, weathering: true }).albedo.equals(brickMaps({ preset: 'smoked-clay', seed: 42, weathering: 0.6 }).albedo));
  for (const map of ['albedo', 'normal', 'pbr']) {
    assert.ok(a[map].equals(a2[map]), `${map} 同种子/强度须确定性复现`);
    assert.ok(!a[map].equals(base[map]), `${map} 做旧后应有变化`);
  }
  const otherSeed = brickMaps({ preset: 'smoked-clay', seed: 43, weathering: 0.65 });
  for (const map of ['albedo', 'normal', 'pbr']) assert.ok(!otherSeed[map].equals(a[map]), `${map} 不同种子应有不同分布`);
  const weaker = brickMaps({ preset: 'smoked-clay', seed: 42, weathering: 0.2 });
  assert.ok(!weaker.albedo.equals(a.albedo));
  assert.ok(!weaker.pbr.equals(a.pbr));
  for (let p = 0; p < 256; p++) {
    const [r, g, b, alpha] = a.albedo.subarray(p * 4, p * 4 + 4);
    assert.equal(alpha, 255);
    assert.ok(hslSaturation(r, g, b) <= LOW_SATURATION_CEILING + 0.01);
    const [nr, ng, nb, na] = a.normal.subarray(p * 4, p * 4 + 4);
    assert.equal(na, 255);
    const nx = (nr / 255) * 2 - 1;
    const ny = (ng / 255) * 2 - 1;
    const nz = (nb / 255) * 2 - 1;
    assert.ok(nz > 0);
    assert.ok(Math.abs(Math.sqrt(nx * nx + ny * ny + nz * nz) - 1) < 0.05);
    for (const value of a.pbr.subarray(p * 4, p * 4 + 4)) assert.ok(Number.isInteger(value) && value >= 0 && value <= 255);
  }
  assert.ok(encodePng(a.albedo).length <= 4096 && encodePng(a.normal).length <= 4096 && encodePng(a.pbr).length <= 4096);
  assert.throws(() => resolveBrickOptions({ preset: 'smoked-clay', weathering: 1.01 }), /weathering/);
  assert.throws(() => resolveBrickOptions({ preset: 'smoked-clay', weathering: -0.1 }), /weathering/);
  assert.throws(() => resolveBrickOptions({ preset: 'smoked-clay', weathering: '0.5' }), /weathering/);
});
