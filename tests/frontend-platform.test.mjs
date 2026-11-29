import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

// nyora-web's core/platform.js declares the extension points; frontend/platform.js is what the
// desktop bundle resolves it to. A hook the web adds but the desktop lacks (or the reverse) would
// silently fall back or never be called, so the two must declare exactly the same names.
const keysOf = async (url) => {
  const source = await readFile(url, 'utf8');
  const body = source.slice(source.indexOf('export const platform = {'));
  return [...body.slice(0, body.indexOf('\n};')).matchAll(/^ {2}(?:async )?([A-Za-z_$][\w$]*)\s*[:(]/gm)].map((match) => match[1]).sort();
};

test('the desktop platform implements exactly the hooks nyora-web declares', async () => {
  const web = await keysOf(new URL('../vendor/web/web/core/platform.js', import.meta.url));
  const desktop = await keysOf(new URL('../frontend/platform.js', import.meta.url));
  assert.ok(web.includes('id'));
  assert.deepEqual(desktop, web);
});

test('the frontend build resolves shared core/platform.js imports to the desktop implementation', async () => {
  const build = await readFile(new URL('../scripts/build-frontend.mjs', import.meta.url), 'utf8');
  assert.match(build, /'platform\.js': 'platform\.js'/);
  assert.match(build, /filter: \/\(platform\|/);
});
