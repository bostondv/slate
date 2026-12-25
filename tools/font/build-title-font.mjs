// Builds app/src/main/res/font/archivo_condensed.ttf: Archivo at the width and weight the website uses for
// titles (wdth 66, wght 800), as a small static font. Archivo is under the SIL Open Font License 1.1.
//
//   node tools/font/build-title-font.mjs <path to slate-website>
import { createRequire } from 'node:module';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const site = resolve(process.argv[2]);
const require = createRequire(join(site, 'package.json'));
const { create } = await import(pathToFileURL(require.resolve('fontkitten')).href);
const files = join(site, 'node_modules/@fontsource-variable/archivo/files');
const at66 = { wdth: 66, wght: 800 };
// The reader's own getVariation can't take a compressed web font, so give its constructor the axes directly
const fonts = ['latin', 'latin-ext'].map((set) => {
  const file = readFileSync(join(files, `archivo-${set}-wdth-normal.woff2`));
  const axes = create(file).fvar.axis.map((axis) => at66[axis.axisTag.trim()]);
  const base = create(file);
  base.stream.pos = 0;
  const font = new base.constructor(base.stream, axes);
  // It also leaves the outlines of web fonts as they are, so read them that way and move their points here
  Object.defineProperty(font, '_variationProcessor', { value: null, configurable: true });
  font._transformGlyfTable();
  delete font._variationProcessor;
  const Point = font._transformedGlyphs.find((g) => g.points?.length).points[0].constructor;
  const phantoms = () => [0, 1, 2, 3].map(() => new Point(false, true, 0, 0));
  font._transformedGlyphs.forEach((glyph, id) => {
    const points = [...(glyph.points ?? glyph.components?.map((c) => new Point(true, true, c.dx, c.dy)) ?? []), ...phantoms()];
    if (points.length === 4) return;
    font._variationProcessor.transformPoints(id, points);
    if (glyph.points) glyph.points = points.slice(0, -4);
    else glyph.components.forEach((c, i) => { c.dx = points[i].x; c.dy = points[i].y; });
  });
  return font;
});
const { unitsPerEm: upm, ascent, descent } = fonts[0];

// Glyph 0 is .notdef, then one glyph per character
const glyphs = [{ contours: [], advance: Math.round(upm / 2) }];
const cmap = new Map();
for (const font of fonts) for (const cp of font.characterSet) {
  if (cp < 0x20 || cp > 0xfffd || cmap.has(cp)) continue;
  const glyph = font.glyphForCodePoint(cp);
  const contours = [];
  let points = null;
  const close = () => {
    if (!points) return;
    const [a, z] = [points[0], points.at(-1)];
    if (points.length > 1 && z.on && a.x === z.x && a.y === z.y) points.pop();
    if (points.length > 2) contours.push(points);
    points = null;
  };
  for (const { command, args } of glyph.path.commands) {
    const n = args.map(Math.round);
    if (command === 'moveTo') { close(); points = [{ x: n[0], y: n[1], on: 1 }]; }
    else if (command === 'lineTo') points.push({ x: n[0], y: n[1], on: 1 });
    else if (command === 'quadraticCurveTo') points.push({ x: n[0], y: n[1], on: 0 }, { x: n[2], y: n[3], on: 1 });
    else if (command === 'closePath') close();
    else throw new Error(`Unexpected ${command}`);
  }
  close();
  cmap.set(cp, glyphs.length);
  glyphs.push({ contours, advance: Math.round(glyph.advanceWidth) });
}

const bytes = (size, fill) => { const b = Buffer.alloc(size); let o = 0; fill({
  u8: (v) => { o = b.writeUInt8(v, o); }, u16: (v) => { o = b.writeUInt16BE(v & 0xffff, o); },
  i16: (v) => { o = b.writeInt16BE(v, o); }, u32: (v) => { o = b.writeUInt32BE(v >>> 0, o); },
}); return b; };
const bounds = (contours) => { const p = contours.flat(); return p.length
  ? [Math.min(...p.map((q) => q.x)), Math.min(...p.map((q) => q.y)), Math.max(...p.map((q) => q.x)), Math.max(...p.map((q) => q.y))]
  : [0, 0, 0, 0]; };

const glyf = glyphs.map(({ contours }) => {
  if (!contours.length) return Buffer.alloc(0);
  const points = contours.flat();
  const size = 12 + contours.length * 2 + points.length * 5;
  return bytes(size + (-size & 3), (w) => {
    w.i16(contours.length); bounds(contours).forEach(w.i16);
    let end = -1; for (const c of contours) w.u16(end += c.length);
    w.u16(0);
    points.forEach((p, i) => w.u8(p.on | (i === 0 ? 0x40 : 0))); // 0x40: contours may overlap
    let last = 0; for (const p of points) { w.i16(p.x - last); last = p.x; }
    last = 0; for (const p of points) { w.i16(p.y - last); last = p.y; }
  });
});
const all = glyphs.map((g) => bounds(g.contours));
const box = [0, 1, 2, 3].map((i) => Math[i < 2 ? 'min' : 'max'](...all.map((b) => b[i])));

const segments = [];
for (const [cp, id] of [...cmap].sort((a, b) => a[0] - b[0])) {
  const s = segments.at(-1);
  if (s && s.end === cp - 1 && id - cp === s.delta) s.end = cp; else segments.push({ start: cp, end: cp, delta: id - cp });
}
segments.push({ start: 0xffff, end: 0xffff, delta: 1 });
const n = segments.length, sel = Math.floor(Math.log2(n));

// The pairs that gape most in titles, in thousandths of an em. The reader can't give Archivo's own kerning.
const KERN = { 26: 'AT TA AV VA AY YA LT LY LV', 20: 'AW WA PA FA To Ta Te Tr Ty Yo Ya Ye Va Ve Vo L’', 12: 'Wa We Wo RT RY RV KO Ky r. y. v. w. f. P. F. T. V. Y.' };
const pairs = Object.entries(KERN).flatMap(([k, list]) => list.split(' ').map(([l, r]) =>
  [cmap.get(l.codePointAt(0)), cmap.get(r.codePointAt(0)), -Math.round(k * upm / 1000)]));
pairs.sort((a, b) => a[0] - b[0] || a[1] - b[1]);
const pSel = Math.floor(Math.log2(pairs.length || 1));

const names = [[0, 'Copyright 2020 The Archivo Project Authors (https://github.com/Omnibus-Type/Archivo)'], [1, 'Archivo Slate Condensed'],
  [2, 'Regular'], [3, 'Archivo Slate Condensed ExtraBold'], [4, 'Archivo Slate Condensed ExtraBold'], [5, 'Version 1.0'],
  [6, 'ArchivoSlateCondensed-ExtraBold'], [13, 'This Font Software is licensed under the SIL Open Font License, Version 1.1.'], [14, 'https://openfontlicense.org']]
  .map(([id, t]) => [id, Buffer.from(t, 'utf16le').swap16()]);
const long = 'u32';
const advances = glyphs.map((g) => g.advance);
const tables = {
  'OS/2': bytes(96, (w) => { w.u16(4); w.i16(Math.round(advances.reduce((a, b) => a + b) / advances.length)); w.u16(800); w.u16(3); w.u16(0);
    [650, 600, 0, 75, 650, 600, 0, 350, 50, 300].forEach((v) => w.i16(Math.round(v * upm / 1000))); w.i16(0);
    for (let i = 0; i < 10; i++) w.u8(0); w[long](7); w[long](0); w[long](0); w[long](0); w[long](0x4e4f4e45);
    w.u16(0x40); w.u16(Math.min(...cmap.keys())); w.u16(Math.max(...cmap.keys())); w.i16(ascent); w.i16(descent); w.i16(0);
    w.u16(Math.max(ascent, box[3])); w.u16(Math.max(-descent, -box[1])); w[long](1); w[long](0);
    w.i16(Math.round(fonts[0].xHeight)); w.i16(Math.round(fonts[0].capHeight)); w.u16(0); w.u16(32); w.u16(2); }),
  cmap: bytes(28 + n * 8, (w) => { w.u16(0); w.u16(1); w.u16(3); w.u16(1); w.u32(12); w.u16(4); w.u16(16 + n * 8); w.u16(0); w.u16(n * 2);
    w.u16(2 ** (sel + 1)); w.u16(sel); w.u16(n * 2 - 2 ** (sel + 1)); segments.forEach((s) => w.u16(s.end)); w.u16(0);
    segments.forEach((s) => w.u16(s.start)); segments.forEach((s) => w.u16(s.delta)); segments.forEach(() => w.u16(0)); }),
  glyf: Buffer.concat(glyf),
  head: bytes(54, (w) => { w.u32(0x10000); w.u32(0x10000); w.u32(0); w.u32(0x5f0f3cf5); w.u16(3); w.u16(upm);
    for (let i = 0; i < 4; i++) w.u32(0); box.forEach(w.i16); w.u16(0); w.u16(8); w.i16(2); w.i16(1); w.i16(0); }),
  hhea: bytes(36, (w) => { w.u32(0x10000); w.i16(ascent); w.i16(descent); w.i16(0); w.u16(Math.max(...advances)); w.i16(box[0]); w.i16(0); w.i16(box[2]);
    w.i16(1); for (let i = 0; i < 7; i++) w.i16(0); w.u16(glyphs.length); }),
  hmtx: bytes(glyphs.length * 4, (w) => glyphs.forEach((g, i) => { w.u16(g.advance); w.i16(all[i][0]); })),
  kern: bytes(18 + pairs.length * 6, (w) => { w.u16(0); w.u16(1); w.u16(0); w.u16(14 + pairs.length * 6); w.u16(1); w.u16(pairs.length);
    w.u16(6 * 2 ** pSel); w.u16(pSel); w.u16(6 * (pairs.length - 2 ** pSel)); pairs.forEach(([l, r, k]) => { w.u16(l); w.u16(r); w.i16(k); }); }),
  loca: bytes((glyphs.length + 1) * 4, (w) => { let o = 0; w.u32(0); glyf.forEach((g) => w.u32(o += g.length)); }),
  maxp: bytes(32, (w) => { w.u32(0x10000); w.u16(glyphs.length); w.u16(Math.max(...glyphs.map((g) => g.contours.flat().length)));
    w.u16(Math.max(...glyphs.map((g) => g.contours.length))); w.u16(0); w.u16(0); w.u16(2); for (let i = 0; i < 8; i++) w.u16(0); }),
  name: (() => { const text = Buffer.concat(names.map((x) => x[1])); let o = 0; return Buffer.concat([bytes(6 + names.length * 12, (w) => {
    w.u16(0); w.u16(names.length); w.u16(6 + names.length * 12);
    names.forEach(([id, t]) => { w.u16(3); w.u16(1); w.u16(0x409); w.u16(id); w.u16(t.length); w.u16(o); o += t.length; }); }), text]); })(),
  post: bytes(32, (w) => { w.u32(0x30000); for (let i = 0; i < 7; i++) w.u32(0); }),
};

const sum = (b) => { let s = 0; for (let i = 0; i < b.length; i += 4) s = (s + b.readUInt32BE(i)) >>> 0; return s; };
const entries = Object.entries(tables).map(([tag, b]) => [tag, b.length, Buffer.concat([b, Buffer.alloc(-b.length & 3)])]);
const tSel = Math.floor(Math.log2(entries.length));
let at = 12 + entries.length * 16;
const header = bytes(at, (w) => { w.u32(0x10000); w.u16(entries.length); w.u16(16 * 2 ** tSel); w.u16(tSel); w.u16(16 * (entries.length - 2 ** tSel));
  for (const [tag, length, b] of entries) { w.u32(Buffer.from(tag).readUInt32BE(0)); w.u32(sum(b)); w.u32(at); w.u32(length); at += b.length; } });
const font = Buffer.concat([header, ...entries.map((e) => e[2])]);
const head = header.indexOf('head'); font.writeUInt32BE((0xb1b0afba - sum(font)) >>> 0, header.readUInt32BE(head + 8) + 8);

const out = join(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/res/font/archivo_condensed.ttf');
mkdirSync(dirname(out), { recursive: true });
writeFileSync(out, font);
console.log(`${glyphs.length} glyphs, ${pairs.length} kerning pairs, ${(font.length / 1024).toFixed(0)} KB`);
