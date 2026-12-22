#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { BRICK_PRESETS, brickMaps, brickTexture } from './lib/textures.mjs';
import { parseDesign } from './lib/design.mjs';
import { renderTextureSheet, renderMaterialPreview, renderObjectPreview, renderPbrChannels } from './lib/preview.mjs';

const TOOLS = path.dirname(fileURLToPath(import.meta.url));
const DOCS = path.resolve(TOOLS, '..', 'docs');

function readExample(name) {
  return parseDesign(fs.readFileSync(path.join(TOOLS, 'examples', name), 'utf8'));
}

function write(relative, rendered) {
  const file = path.join(DOCS, relative);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, rendered.png);
  process.stdout.write(`${relative}: ${rendered.width}×${rendered.height}，${rendered.png.length} 字节\n`);
}

write('assets/brick-presets.png', renderTextureSheet(
  Object.keys(BRICK_PRESETS).map((preset) => brickTexture({ preset })),
  { scale: 10, gap: 12 },
));
const smokedMaps = brickMaps({ preset: 'smoked-clay' });
write('assets/albedo-normal-smoked-clay.png', renderTextureSheet(
  [smokedMaps.albedo, smokedMaps.normal],
  { scale: 10, gap: 12 },
));
write('assets/pbr-channels-smoked-clay.png', renderPbrChannels(smokedMaps.pbr, { scale: 10, gap: 12 }));
write('assets/smoked-clay-swatch.png', renderMaterialPreview(readExample('02_material_smoked_clay.json'), { scale: 12 }));
write('assets/lake-slate-swatch.png', renderMaterialPreview(readExample('03_material_lake_slate.json'), { scale: 12 }));
write('assets/clay-corbel-preview.png', renderObjectPreview(readExample('04_object_clay_corbel.json'), { unit: 16 }));
write('assets/lake-arch-preview.png', renderObjectPreview(readExample('05_object_lake_arch_screen.json'), { unit: 16 }));
