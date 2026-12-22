import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { decodePngRgba } from '../lib/png.mjs';
import { BRICK_PRESETS, brickMaps, brickTexture } from '../lib/textures.mjs';
import { parseDesign } from '../lib/design.mjs';
import { renderTextureSheet, renderMaterialPreview, renderObjectPreview, renderPbrChannels, textureRgba } from '../lib/preview.mjs';

const TOOLS = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const readExample = (name) => parseDesign(fs.readFileSync(path.join(TOOLS, 'examples', name), 'utf8'));

test('贴图拼版与材质放大预览尺寸正确且像素可回读', () => {
  const textures = Object.keys(BRICK_PRESETS).map((preset) => brickTexture({ preset }));
  const sheet = renderTextureSheet(textures, { scale: 8, gap: 12 });
  assert.equal(sheet.width, 4 * 128 + 5 * 12);
  assert.equal(sheet.height, 128 + 24);
  const decoded = decodePngRgba(sheet.png);
  assert.deepEqual([decoded.width, decoded.height], [sheet.width, sheet.height]);
  assert.ok(decoded.rgba.equals(sheet.rgba));
  const firstTexel = (12 * sheet.width + 12) * 4;
  assert.deepEqual([...decoded.rgba.subarray(firstTexel, firstTexel + 4)], [...textures[0].subarray(0, 4)]);
  assert.throws(() => renderTextureSheet([]), /不能为空/);
  assert.throws(() => renderTextureSheet([textures[0]], { scale: 0 }), RangeError);
  assert.throws(() => textureRgba(new Uint8Array(10)), RangeError);
});

test('材质预览按比例最近邻放大', () => {
  const doc = readExample('02_material_smoked_clay.json');
  const rendered = renderMaterialPreview(doc, { scale: 4 });
  assert.equal(rendered.width, 64);
  assert.equal(rendered.height, 64);
  const decoded = decodePngRgba(rendered.png);
  const texture = textureRgba(doc.textures[0]);
  for (const [x, y] of [[0, 0], [3, 3], [4, 0], [63, 63]]) {
    const source = (Math.floor(y / 4) * 16 + Math.floor(x / 4)) * 4;
    const texel = [...texture.subarray(source, source + 4)];
    const at = (y * 64 + x) * 4;
    assert.deepEqual([...decoded.rgba.subarray(at, at + 4)], texel);
  }
  assert.throws(() => renderMaterialPreview(readExample('04_object_clay_corbel.json')), /kind=material/);
});

test('对象等轴预览确定、非空、支持多材质分区', () => {
  const corbel = readExample('04_object_clay_corbel.json');
  const arch = readExample('05_object_lake_arch_screen.json');
  const a = renderObjectPreview(corbel, { unit: 16 });
  const a2 = renderObjectPreview(corbel, { unit: 16 });
  assert.equal(a.width, 536);
  assert.equal(a.height, 536);
  assert.ok(a.faces > 0);
  assert.ok(a.png.equals(a2.png));
  assert.equal(decodePngRgba(a.png).width, a.width);
  const bg = [244, 241, 234];
  let covered = 0;
  for (let i = 0; i < a.rgba.length; i += 4) {
    if (a.rgba[i] !== bg[0] || a.rgba[i + 1] !== bg[1] || a.rgba[i + 2] !== bg[2]) covered++;
  }
  assert.ok(covered > a.width * a.height * 0.4, '托臂实体应覆盖大半画面');
  const b = renderObjectPreview(arch, { unit: 16 });
  assert.equal(b.width, 408);
  assert.equal(b.height, 472);
  assert.ok(b.faces > 0);
  // 画面中应同时出现冷色青砖、暖色陶砖和米白背景三类像素。
  let cool = 0;
  let warm = 0;
  let bare = 0;
  for (let i = 0; i < b.rgba.length; i += 4) {
    const [r, g, bl] = [b.rgba[i], b.rgba[i + 1], b.rgba[i + 2]];
    if (r === bg[0] && g === bg[1] && bl === bg[2]) bare++;
    else if (bl > r + 8) cool++;
    else if (r > bl + 8) warm++;
  }
  assert.ok(cool > 5000 && warm > 5000 && bare > 5000, `颜色分区异常：冷 ${cool} 暖 ${warm} 背景 ${bare}`);
  assert.throws(() => renderObjectPreview(corbel, { unit: 2 }), RangeError);
  assert.throws(() => renderObjectPreview(readExample('02_material_smoked_clay.json')), /kind=object/);
});

test('PBR 通道灰度展开图把 R/G/B/A 分四格横向显示', () => {
  const pbr = brickMaps({ preset: 'smoked-clay' }).pbr;
  const sheet = renderPbrChannels(pbr, { scale: 4, gap: 8 });
  assert.equal(sheet.width, 4 * 64 + 5 * 8);
  assert.equal(sheet.height, 64 + 16);
  const decoded = decodePngRgba(sheet.png);
  for (const [channel, x0] of [[0, 8], [1, 80], [2, 152], [3, 224]]) {
    for (const [x, y] of [[0, 0], [31, 13], [63, 63]]) {
      const at = ((8 + y) * sheet.width + x0 + x) * 4;
      const expected = pbr[(Math.floor(y / 4) * 16 + Math.floor(x / 4)) * 4 + channel];
      assert.deepEqual([...decoded.rgba.subarray(at, at + 4)], [expected, expected, expected, 255]);
    }
  }
  assert.throws(() => renderPbrChannels(new Uint8Array(10)), RangeError);
});
