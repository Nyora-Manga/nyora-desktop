import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import './frontend-shared-modules.mjs';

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

test('the desktop platform sets every capability nyora-web declares, and every copy key it uses exists', async () => {
  // The query keeps the bridge hook from resolving the web's own module to the desktop's.
  const { platform: web } = await import('../vendor/web/web/core/platform.js?web');
  const { platform: desktop } = await import('../frontend/platform.js');
  assert.deepEqual(Object.keys(desktop.capabilities).sort(), Object.keys(web.capabilities).sort());
  for (const [name, value] of Object.entries(desktop.capabilities)) assert.equal(typeof value, 'boolean', name);
  // Copy the web documents may be overridden; the desktop must not invent keys nothing reads.
  const webPlatform = await readFile(new URL('../vendor/web/web/core/platform.js', import.meta.url), 'utf8');
  for (const key of Object.keys(desktop.copy)) assert.match(webPlatform, new RegExp(`\\b${key}\\b`), `copy.${key} is not a nyora-web copy key`);
  // Hooks the web leaves null are objects of functions on the desktop.
  for (const hook of ['menu', 'sourceAccess', 'runtime', 'backup', 'localFiles']) {
    assert.equal(web[hook], null, hook);
    assert.equal(typeof desktop[hook], 'object', hook);
  }
  assert.equal(typeof desktop.boot, 'function');
  assert.equal(typeof desktop.started, 'function');
});

test('the frontend build resolves shared core/platform.js imports to the desktop implementation', async () => {
  const { nativeBridge } = await import('../scripts/native-bridge.mjs');
  assert.equal(nativeBridge['core/platform.js'], 'platform.js');
  const build = await readFile(new URL('../scripts/build-frontend.mjs', import.meta.url), 'utf8');
  assert.match(build, /import \{ nativeBridge \} from '\.\/native-bridge\.mjs';/);
  assert.match(build, /for \(const \[shared, native\] of Object\.entries\(nativeBridge\)\)/);
});
