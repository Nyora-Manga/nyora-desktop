// Renders the app icons from the vendored web's brand sources:
//   node scripts/generate-icons.mjs
// macOS takes the Big Sur grid (vendor/web/web/brand/app-icon.svg: a rounded square inset on a
// transparent canvas); Windows and Linux take the full rounded tile (vendor/web/web/favicon.svg).
// Run it again after a re-vendor that changes either file.
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { chromium } from 'playwright';

const root = new URL('../', import.meta.url);
const read = (path) => readFile(new URL(path, root), 'utf8');
const mac = await read('vendor/web/web/brand/app-icon.svg');
const tile = await read('vendor/web/web/favicon.svg');
const out = new URL('icons/', root);
await mkdir(new URL('png/', out), { recursive: true });

const browser = await chromium.launch();
const page = await browser.newPage({ deviceScaleFactor: 1 });
async function png(svg, size) {
  await page.setViewportSize({ width: size, height: size });
  const src = 'data:image/svg+xml;base64,' + Buffer.from(svg).toString('base64');
  await page.setContent(`<style>html,body{margin:0;background:transparent}img{display:block}</style><img src="${src}" width="${size}" height="${size}">`);
  await page.locator('img').evaluate((img) => img.decode());
  return page.screenshot({ omitBackground: true, clip: { x: 0, y: 0, width: size, height: size } });
}

// .icns with PNG entries, keyed by OSType.
const icnsTypes = [['icp4', 16], ['icp5', 32], ['icp6', 64], ['ic07', 128], ['ic08', 256], ['ic09', 512], ['ic10', 1024], ['ic11', 32], ['ic12', 64], ['ic13', 256], ['ic14', 512]];
const macPng = new Map();
for (const [, size] of icnsTypes) if (!macPng.has(size)) macPng.set(size, await png(mac, size));
const entries = icnsTypes.map(([type, size]) => {
  const data = macPng.get(size); const head = Buffer.alloc(8);
  head.write(type, 0, 'ascii'); head.writeUInt32BE(data.length + 8, 4);
  return Buffer.concat([head, data]);
});
const icnsHead = Buffer.alloc(8); icnsHead.write('icns', 0, 'ascii');
icnsHead.writeUInt32BE(8 + entries.reduce((n, e) => n + e.length, 0), 4);
await writeFile(new URL('icon.icns', out), Buffer.concat([icnsHead, ...entries]));
await writeFile(new URL('icon.png', out), macPng.get(1024));

// .ico with PNG entries (Windows Vista and later).
const icoSizes = [16, 24, 32, 48, 64, 128, 256];
const icoPng = [];
for (const size of icoSizes) icoPng.push(await png(tile, size));
const dir = Buffer.alloc(6 + 16 * icoSizes.length);
dir.writeUInt16LE(1, 2); dir.writeUInt16LE(icoSizes.length, 4);
let offset = dir.length;
icoSizes.forEach((size, i) => {
  const at = 6 + 16 * i, data = icoPng[i];
  dir.writeUInt8(size >= 256 ? 0 : size, at); dir.writeUInt8(size >= 256 ? 0 : size, at + 1);
  dir.writeUInt16LE(1, at + 4); dir.writeUInt16LE(32, at + 6);
  dir.writeUInt32LE(data.length, at + 8); dir.writeUInt32LE(offset, at + 12);
  offset += data.length;
});
await writeFile(new URL('icon.ico', out), Buffer.concat([dir, ...icoPng]));

// Linux: one PNG per size, named NxN.png, as electron-builder reads an icon directory.
for (const size of [16, 24, 32, 48, 64, 128, 256, 512, 1024]) await writeFile(new URL(`png/${size}x${size}.png`, out), await png(tile, size));

await browser.close();
console.log('icons written to icons/');
