import './frontend-shared-modules.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { webRoot } from '../scripts/build-frontend.mjs';
import { createDesktopAdapter } from '../frontend/adapter.js';

test('desktop adapter invokes the agreed contract and reports missing native runtime', async () => {
  const calls = [];
  const bridge = Object.fromEntries(['runtimeStatus', 'openVerification', 'resetSourceSession'].map((name) => [name, async (args) => { calls.push([name, args]); return { status: 'opened' }; }]));
  const adapter = createDesktopAdapter(bridge);
  await adapter.runtimeStatus();
  await adapter.openVerification('data:synthetic', 'https://example.org/');
  await adapter.resetSourceSession('data:synthetic');
  assert.deepEqual(calls, [['runtimeStatus', undefined], ['openVerification', { sourceId: 'data:synthetic', url: 'https://example.org/' }], ['resetSourceSession', { sourceId: 'data:synthetic' }]]);
  assert(Object.isFrozen(adapter));
  await assert.rejects(createDesktopAdapter(null).runtimeStatus(), /Native runtime unavailable/);
  assert.equal(createDesktopAdapter({ invoke() {} }).nativeAvailable, false);
});

test('desktop platform keeps its own title, start screen, community links and wording', async () => {
  const { platform } = await import('../frontend/platform.js');
  assert.equal(platform.appTitle, 'Nyora');
  assert.equal(platform.startRoute, 'library');
  assert.equal(platform.discordNav, false);
  assert.equal(platform.translationBubbleLayout, true);
  assert.equal(platform.copy.preferencesSyncTip, 'Reading data stays on this device until you sign in and sync');
  assert.match(platform.copy.aiRefineInfo, /encrypted on this device and excluded from backups and Cloud Sync/);
  assert.match(platform.copy.aiEndpointInfo, /OpenAI-compatible\/Anthropic API base/);
});

test('build substitutes startup sync, install prompt, service worker and browser welcome without changing shared source', async () => {
  const build = await readFile(new URL('../scripts/build-frontend.mjs', import.meta.url), 'utf8');
  assert.match(build, /writeFile\(resolve\(stagedWeb, 'core\/pwa\.js'\), 'export function setupInstallPrompt\(\) \{\}\\nexport function registerServiceWorker\(\) \{\}\\nexport function scheduleStoragePersistence\(\) \{\}\\n'\)/);
  assert.match(build, /writeFile\(resolve\(stagedWeb, 'core\/migrations\.js'\), 'export async function runMigrations\(\) \{\}\\nexport function scheduleMigrations\(\) \{\}\\n'\)/);
  assert.match(build, /writeFile\(resolve\(stagedWeb, 'screens\/welcome\.js'\), 'export function shouldShowWelcome\(\) \{ return false; \}/);
  assert.match(build, /writeFile\(resolve\(stagedWeb, 'core\/auto-sync\.js'\), 'export function initAutoSync\(\) \{\}\\n'\)/);
  assert.match(build, /'screens\/settings-sections\.js': 'native-settings-sections\.js'/);
  assert.match(build, /'core\/translate\/overlay\.js': 'translation\/overlay\.js'/);
  const app = await readFile(resolve(webRoot, 'web/app.js'), 'utf8');
  for (const name of ['setupInstallPrompt', 'registerServiceWorker', 'scheduleStoragePersistence']) assert.match(app, new RegExp(`import \\{[^}]*\\b${name}\\b[^}]*\\} from './core/pwa\\.js'`));
  assert.match(app, /import \{ shouldShowWelcome, showWelcome \} from '\.\/screens\/welcome\.js'/);
});

test('native settings sections route cloud account through native sync and strip browser backup/PWA paths', async () => {
  const sections = await readFile(new URL('../frontend/native-settings-sections.js', import.meta.url), 'utf8');
  for (const forbidden of ['library.exportData()', 'library.importData(', 'sync.signInAndFetch(', 'sync.registerAndMigrate(', 'navigator.serviceWorker', 'localStorage']) assert(!sections.includes(forbidden), forbidden);
  assert.match(sections, /Merge and sync/); assert.match(sections, /sync.signIn\(email/);
  assert.match(sections, /sync: \{ sub: 'Account and library sync', build: buildSync \}/);
  assert.match(sections, /backup: \{ sub: 'Portable backup and local data', build: buildBackupData \}/);
  const shared = await readFile(resolve(webRoot, 'web/screens/settings-sections.js'), 'utf8');
  const names = (source) => [...source.matchAll(/^ {2}(\w+): \{ sub:/gm)].map((match) => match[1]);
  assert.deepEqual(names(sections), names(shared));
});

test('desktop HTML delegates boot to desktop entry, removes migration/PWA claims and keeps the shared shell', async () => {
  const html = await readFile(new URL('../frontend/index.html', import.meta.url), 'utf8');
  assert.match(html, /src="\/desktop.js"/);
  // The web's own stylesheets, in its order: shared design, desktop composition, Glass layout.
  assert.match(html, /<link rel="stylesheet" href="\/styles.css" \/>\s*<link rel="stylesheet" href="\/desktop.css" \/>\s*<link rel="stylesheet" href="\/ios.css" \/>/);
  assert.equal((html.match(/rel="stylesheet"/g) || []).length, 3, 'the desktop adds no stylesheet of its own');
  assert.match(html, /<button id="desktop-dismiss-community" type="button"/);
  for (const forbidden of ['src="/boot/migrate.js"', 'src="/boot/theme.js"', 'rel="manifest"', 'application/ld+json', 'src="/app.js', 'offline-capable PWA', 'fonts.googleapis.com']) assert(!html.includes(forbidden), forbidden);
  // The shared screens find their mount points by id; a new one in nyora-web's shell must reach the desktop page.
  const shared = await readFile(resolve(webRoot, 'web/index.html'), 'utf8');
  const shell = (source) => new Set([...source.slice(source.indexOf('<body')).matchAll(/\bid="([^"]+)"/g)].map((match) => match[1]));
  const desktop = shell(html);
  for (const id of shell(shared)) if (id !== 'seo-intro') assert(desktop.has(id), `desktop index.html lacks #${id}`);
});

test('disabled sync cannot read a browser session or perform an upload', async () => {
  const sync = await import('../frontend/sync-disabled.js');
  assert.equal(sync.status().isAuthenticated, false);
  assert.equal(sync.SYNC_CONFIG.syncUrl, '');
  await assert.rejects(sync.signIn('synthetic@example.org', 'fake'), /disabled/);
  await assert.rejects(sync.syncNow(), /disabled/);
  await assert.rejects(sync.restoreFromCloud(), /disabled/);
});

test('two desktop reader retries replace _r while preserving issued media authority and headers', async () => {
  const path = resolve(webRoot, 'web/screens/reader.js');
  const original = await readFile(path, 'utf8');
  const overlaid = original;
  const start = overlaid.indexOf('  function bustPage(p) {');
  const end = overlaid.indexOf('  function brokenPage(p, i) {', start);
  assert(start >= 0 && end > start);
  let timestamp = 1000;
  const origin = 'http://127.0.0.1:31420';
  const bustPage = Function('URL', 'location', 'Date', `${overlaid.slice(start, end)}\nreturn bustPage;`)(URL, { origin }, { now: () => timestamp++ });
  const query = new URLSearchParams({ u: 'https://cdn.example.org/page.png?value=one two&key=exact', sourceId: 'data:ATSUMOE', cap: 'exact-signed-capability_-', _r: '999' });
  query.append('h', 'Referer:https://source.example.org/chapter?one=two');
  query.append('h', 'Referer:https://source.example.org/alternate');
  for (const originalUrl of [`${origin}/helper-image?${query}`, `/helper-image?${query}`]) {
    const page = { url: originalUrl, index: 2 };
    const first = bustPage(page), second = bustPage(first);
    const retry = new URL(second.url);
    assert.equal(retry.origin, origin); assert.equal(retry.pathname, '/helper-image');
    assert.equal(retry.searchParams.getAll('_r').length, 1);
    assert.notEqual(new URL(first.url).searchParams.get('_r'), retry.searchParams.get('_r'));
    for (const key of ['u', 'cap', 'sourceId', 'h']) assert.deepEqual(retry.searchParams.getAll(key), query.getAll(key), key);
    assert.equal(second.index, 2); assert.equal(page.url, originalUrl);
  }
  assert.equal(bustPage(null), null);
  assert.equal(await readFile(path, 'utf8'), original);
});

test('the build swaps browser storage for native preferences and session memory', async () => {
  const build = await readFile(new URL('../scripts/build-frontend.mjs', import.meta.url), 'utf8');
  assert.match(build, /'device-storage\.js': 'native-device-storage\.js', 'prefs-storage\.js': 'native-prefs-storage\.js'/);
  assert.doesNotMatch(build, /native-service-overlay|overlayNative/);
  const prefs = await import('../frontend/native-prefs-storage.js');
  assert.deepEqual(prefs.prefDefaults, { darkStyle: 'SOFT' });
  assert.equal(prefs.writeMangaCache, null);
  assert.deepEqual(prefs.readMangaCache(), []);
  assert.equal(typeof prefs.commitPrefs, 'function');
  for (const file of ['native-prefs-storage.js', 'native-device-storage.js']) {
    assert.doesNotMatch(await readFile(new URL(`../frontend/${file}`, import.meta.url), 'utf8'), /localStorage|indexedDB/);
  }
});
