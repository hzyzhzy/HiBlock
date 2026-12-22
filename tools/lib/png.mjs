import zlib from 'node:zlib';

const SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = (c & 1) ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[n] = c >>> 0;
  }
  return table;
})();

export function crc32(buffer) {
  let c = 0xffffffff;
  for (const byte of buffer) c = CRC_TABLE[(c ^ byte) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function makeChunk(type, data) {
  const name = Buffer.from(type, 'ascii');
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const checksum = Buffer.alloc(4);
  checksum.writeUInt32BE(crc32(Buffer.concat([name, data])));
  return Buffer.concat([length, name, data, checksum]);
}

export function encodePng(rgba, width = 16, height = 16, level = 9) {
  if (!(rgba instanceof Uint8Array)) throw new TypeError('rgba 必须是 Uint8Array/Buffer');
  if (!Number.isInteger(width) || !Number.isInteger(height) || width < 1 || height < 1) {
    throw new RangeError('PNG 宽高必须是正整数');
  }
  if (rgba.length !== width * height * 4) throw new RangeError(`RGBA 长度应为 ${width * height * 4}，实际 ${rgba.length}`);
  if (!Number.isInteger(level) || level < 0 || level > 9) throw new RangeError('PNG zlib level 须为 0–9 的整数');

  const stride = width * 4;
  const raw = Buffer.alloc((stride + 1) * height);
  for (let y = 0; y < height; y++) {
    raw[y * (stride + 1)] = 0;
    Buffer.from(rgba.buffer, rgba.byteOffset + y * stride, stride).copy(raw, y * (stride + 1) + 1);
  }

  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;  // 位深
  ihdr[9] = 6;  // RGBA，不做调色板量化，保证 ImageIO 读到的颜色与输入一致
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const idat = zlib.deflateSync(raw, { level });
  return Buffer.concat([SIGNATURE, makeChunk('IHDR', ihdr), makeChunk('IDAT', idat), makeChunk('IEND', Buffer.alloc(0))]);
}

function paeth(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  return pb <= pc ? b : c;
}

/**
 * 解码器只覆盖本工具会生成的 8-bit 非隔行灰度/RGB/RGBA PNG。
 * 服务端用 ImageIO，可接受的范围比这里宽；校验器对不支持的 PNG 明确报错而不是误判。
 */
export function decodePngRgba(buffer) {
  if (!(buffer instanceof Uint8Array)) throw new TypeError('PNG 必须是字节数组');
  const png = Buffer.from(buffer);
  if (png.length < 8 || !png.subarray(0, 8).equals(SIGNATURE)) throw new Error('PNG 签名不正确');

  let offset = 8;
  let header = null;
  const idatParts = [];
  let ended = false;
  while (offset + 12 <= png.length) {
    const length = png.readUInt32BE(offset);
    const type = png.toString('ascii', offset + 4, offset + 8);
    const start = offset + 8;
    const end = start + length;
    if (end + 4 > png.length) throw new Error('PNG chunk 被截断');
    const data = png.subarray(start, end);
    const expected = png.readUInt32BE(end);
    if (crc32(png.subarray(offset + 4, end)) !== expected) throw new Error(`PNG ${type} 校验和错误`);
    offset = end + 4;

    if (type === 'IHDR') {
      if (length !== 13) throw new Error('PNG IHDR 长度错误');
      header = {
        width: data.readUInt32BE(0),
        height: data.readUInt32BE(4),
        bitDepth: data[8],
        colorType: data[9],
        compression: data[10],
        filter: data[11],
        interlace: data[12],
      };
    } else if (type === 'IDAT') {
      idatParts.push(data);
    } else if (type === 'IEND') {
      ended = true;
      break;
    }
  }
  if (!header) throw new Error('PNG 缺少 IHDR');
  if (!ended || idatParts.length === 0) throw new Error('PNG 缺少 IDAT 或 IEND');
  if (header.compression !== 0 || header.filter !== 0) throw new Error('PNG 使用了不支持的压缩/滤波方法');
  if (header.bitDepth !== 8 || header.interlace !== 0) throw new Error('仅支持校验 8-bit 非隔行 PNG');
  const channels = new Map([[0, 1], [2, 3], [4, 2], [6, 4]]).get(header.colorType);
  if (!channels) throw new Error('仅支持校验灰度、RGB、灰度+Alpha、RGBA PNG（不支持调色板/16-bit）');
  if (header.width < 1 || header.height < 1) throw new Error('PNG 宽高无效');

  const inflated = zlib.inflateSync(Buffer.concat(idatParts));
  const stride = header.width * channels;
  if (inflated.length !== (stride + 1) * header.height) throw new Error('PNG 像素数据长度与尺寸不符');

  const pixels = Buffer.alloc(stride * header.height);
  for (let y = 0; y < header.height; y++) {
    const filter = inflated[y * (stride + 1)];
    const src = y * (stride + 1) + 1;
    const dst = y * stride;
    for (let i = 0; i < stride; i++) {
      const rawValue = inflated[src + i];
      const left = i >= channels ? pixels[dst + i - channels] : 0;
      const up = y > 0 ? pixels[dst - stride + i] : 0;
      const upLeft = y > 0 && i >= channels ? pixels[dst - stride + i - channels] : 0;
      let value;
      if (filter === 0) value = rawValue;
      else if (filter === 1) value = rawValue + left;
      else if (filter === 2) value = rawValue + up;
      else if (filter === 3) value = rawValue + Math.floor((left + up) / 2);
      else if (filter === 4) value = rawValue + paeth(left, up, upLeft);
      else throw new Error(`PNG 第 ${y} 行滤波类型 ${filter} 不受支持`);
      pixels[dst + i] = value & 0xff;
    }
  }

  const rgba = Buffer.alloc(header.width * header.height * 4);
  for (let p = 0; p < header.width * header.height; p++) {
    const src = p * channels;
    const dst = p * 4;
    if (header.colorType === 0) {
      rgba[dst] = rgba[dst + 1] = rgba[dst + 2] = pixels[src];
      rgba[dst + 3] = 255;
    } else if (header.colorType === 2) {
      rgba[dst] = pixels[src];
      rgba[dst + 1] = pixels[src + 1];
      rgba[dst + 2] = pixels[src + 2];
      rgba[dst + 3] = 255;
    } else if (header.colorType === 4) {
      rgba[dst] = rgba[dst + 1] = rgba[dst + 2] = pixels[src];
      rgba[dst + 3] = pixels[src + 1];
    } else {
      pixels.copy(rgba, dst, src, src + 4);
    }
  }
  return { width: header.width, height: header.height, rgba };
}
