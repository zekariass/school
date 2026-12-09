// Small generated files for the demo (no binary assets in the repository): illustrated PNG pictures, simple PDFs and CSV text, and
// the upload to the object store through the API (presigned PUT, then "complete", then wait until the file is READY).
import { crc32, deflateSync } from 'node:zlib';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function chunk(type, data) {
  const t = Buffer.from(type, 'ascii');
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([t, data])) >>> 0);
  return Buffer.concat([len, t, data, crc]);
}

const hex = (h) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16));

/**
 * A flat illustration (sky, sun, hills, a school building) in the given colours: never a photograph and never a person.
 * @param {{ width?: number, height?: number, sky?: string, hill?: string, accent?: string, seed?: number }} o
 */
export function makePng({ width = 800, height = 500, sky = '#bfe3ff', hill = '#4caf50', accent = '#7c3aed', seed = 1 } = {}) {
  const [sr, sg, sb] = hex(sky);
  const [hr, hg, hb] = hex(hill);
  const [ar, ag, ab] = hex(accent);
  const raw = Buffer.alloc((width * 3 + 1) * height);
  const sunX = width * (0.2 + 0.15 * (seed % 4));
  const sunY = height * 0.25;
  for (let y = 0; y < height; y++) {
    const row = y * (width * 3 + 1);
    raw[row] = 0;
    for (let x = 0; x < width; x++) {
      let r = sr - Math.round((y / height) * 40);
      let g = sg - Math.round((y / height) * 30);
      let b = sb;
      const hillY = height * 0.68 + Math.sin((x / width) * Math.PI * 2 + seed) * height * 0.07;
      if (y > hillY) [r, g, b] = [hr - ((y - hillY) % 40 < 3 ? 14 : 0), hg, hb];
      // building: a block with a roof and a door in the accent colour
      const bx0 = width * 0.55;
      const bx1 = width * 0.88;
      const by0 = height * 0.42;
      const by1 = height * 0.72;
      if (x > bx0 && x < bx1 && y > by0 && y < by1) [r, g, b] = [250, 244, 232];
      if (x > bx0 - 12 && x < bx1 + 12 && y > by0 - 34 && y <= by0) [r, g, b] = [ar, ag, ab];
      if (x > (bx0 + bx1) / 2 - 18 && x < (bx0 + bx1) / 2 + 18 && y > by1 - 60 && y < by1) [r, g, b] = [ar, ag, ab];
      for (const wx of [0.2, 0.7]) {
        const cx = bx0 + (bx1 - bx0) * wx;
        if (Math.abs(x - cx) < 14 && y > by0 + 24 && y < by0 + 56) [r, g, b] = [150, 200, 240];
      }
      if ((x - sunX) ** 2 + (y - sunY) ** 2 < 34 ** 2) [r, g, b] = [255, 214, 90];
      const o = row + 1 + x * 3;
      raw[o] = Math.max(0, Math.min(255, r));
      raw[o + 1] = Math.max(0, Math.min(255, g));
      raw[o + 2] = Math.max(0, Math.min(255, b));
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;
  ihdr[9] = 2;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

const pdfText = (s) => s.replace(/[^\x20-\x7e]/g, '?').replace(/([\\()])/g, '\\$1');

/** A one-page PDF with a title and some lines of text (Latin letters only). */
export function makePdf(title, lines = []) {
  const content = [`BT /F1 20 Tf 56 780 Td (${pdfText(title)}) Tj ET`];
  lines.forEach((l, i) => content.push(`BT /F1 12 Tf 56 ${740 - i * 20} Td (${pdfText(l)}) Tj ET`));
  const stream = content.join('\n');
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    `<< /Length ${Buffer.byteLength(stream)} >>\nstream\n${stream}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ];
  let out = '%PDF-1.4\n';
  const offsets = [];
  objects.forEach((o, i) => {
    offsets.push(Buffer.byteLength(out));
    out += `${i + 1} 0 obj\n${o}\nendobj\n`;
  });
  const xref = Buffer.byteLength(out);
  out += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n${offsets.map((o) => `${String(o).padStart(10, '0')} 00000 n \n`).join('')}`;
  out += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(out, 'latin1');
}

/**
 * Uploads a file for `who` and waits until it is READY. Returns the media id.
 * @param {*} c the client of seed-client.mjs
 */
export async function uploadMedia(c, who, { purpose, contextType, contextId, filename, mimeType, bytes }) {
  const started = await c.ok(who, 'POST', '/media/uploads', {
    purpose, context: { type: contextType, id: contextId }, filename, mimeType, sizeBytes: bytes.length,
  });
  const put = await fetch(started.upload.url, { method: started.upload.method ?? 'PUT', headers: started.upload.headers ?? {}, body: bytes });
  if (!put.ok) throw new Error(`upload to the object store -> ${put.status} ${(await put.text()).slice(0, 200)}`);
  await c.ok(who, 'POST', `/media/${started.mediaId}/complete`);
  for (let i = 0; i < 60; i++) {
    const m = await c.ok(who, 'GET', `/media/${started.mediaId}`);
    if (m.status === 'READY') return started.mediaId;
    if (m.status === 'FAILED' || m.status === 'QUARANTINED') throw new Error(`media ${filename} ended ${m.status}`);
    await sleep(500);
  }
  throw new Error(`media ${filename} was not READY in time`);
}
