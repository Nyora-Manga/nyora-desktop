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

test('desktop platform keeps its own title, start screen and wording', async () => {
  const { platform } = await import('../frontend/platform.js');
  assert.equal(platform.appTitle, 'Nyora');
  assert.equal(platform.startRoute, 'library');
  assert.equal(platform.discordNav, false);
  assert.equal(platform.translationBubbleLayout, true);
  assert.equal(platform.copy.preferencesSyncTip, 'Reading data stays on this device until you sign in and sync');
  assert.match(platform.copy.aiRefineInfo, /encrypted on this device and excluded from backups and Cloud Sync/);
  assert.match(platform.copy.aiEndpointInfo, /OpenAI-compatible\/Anthropic API base/);
});

test('the build bundles nyora-web unchanged: no shared file is overwritten, stubbed or deleted', async () => {
  const build = await readFile(new URL('../scripts/build-frontend.mjs', import.meta.url), 'utf8');
  // Nothing writes into or removes from the staged web; behaviour differences are platform seams.
  assert.doesNotMatch(build, /writeFile\(resolve\(stagedWeb|copyFile\([^)]*stagedWeb|rm\(resolve\(stagedWeb/);
  assert.doesNotMatch(build, /native-settings-sections|translation\/overlay|desktop\.js|frontend\/index\.html|sync-disabled/);
  // web/host.js is the entry; it boots the platform before the app's modules evaluate.
  assert.match(build, /entryPoints: \[resolve\(stagedWeb, 'host\.js'\)\]/);
  const host = await readFile(resolve(webRoot, 'web/host.js'), 'utf8');
  assert.match(host, /platform\.boot\(\)/);
  assert.match(host, /await import\('\.\/app\.js'\);/);
  // The web's startup work runs only with its capability, which the desktop turns off.
  const app = await readFile(resolve(webRoot, 'web/app.js'), 'utf8');
  for (const [capability, call] of [['pwa', 'setupInstallPrompt()'], ['pwa', 'registerServiceWorker()'], ['pwa', 'scheduleStoragePersistence()'], ['migrations', 'scheduleMigrations()'], ['autoSync', 'initAutoSync()']]) {
    assert(app.includes(`if (capabilities.${capability}) ${call};`), call);
  }
  assert.match(app, /if \(capabilities\.welcome && shouldShowWelcome\(\)\)/);
  assert.match(app, /if \(capabilities\.changelog && shouldShowChangelog\(\)\)/);
  const { platform } = await import('../frontend/platform.js');
  assert.deepEqual(Object.values(platform.capabilities), Object.keys(platform.capabilities).map(() => false));
});

test('the build replaces only platform.js and the native bridge modules', async () => {
  const { nativeBridge } = await import('../scripts/native-bridge.mjs');
  assert.deepEqual(Object.keys(nativeBridge).sort(), ['core/api.js', 'core/device-storage.js', 'core/downloads.js', 'core/library.js', 'core/local-reader.js', 'core/platform.js',
    'core/prefs-storage.js', 'core/reading-backend.js', 'core/source-identity.js', 'core/source-preferences.js', 'core/sync.js', 'core/tracking.js', 'desktop/browser-services.js']);
  for (const [shared, native] of Object.entries(nativeBridge)) {
    await readFile(resolve(webRoot, 'web', shared), 'utf8');
    assert.match(native, /^(platform|native-[a-z-]+)\.js$/, native);
    await readFile(new URL(`../frontend/${native}`, import.meta.url), 'utf8');
  }
});

test('the desktop serves nyora-web index.html, without a manifest, service worker or deployment files', async () => {
  const { readdir } = await import('node:fs/promises');
  const dist = new URL('../dist/', import.meta.url);
  const html = await readFile(new URL('index.html', dist), 'utf8');
  assert.equal(html, await readFile(resolve(webRoot, 'web/index.html'), 'utf8'), 'the page is the web page');
  assert.match(html, /src="\/app\.js\?v=\d+"/);
  assert.match(html, /src="\/boot\/splash\.js"/, 'the Electron CSP allows no inline script');
  const host = await readFile(resolve(webRoot, 'web/host.js'), 'utf8');
  assert.match(host, /if \(!platform\.capabilities\.pwa\) document\.querySelector\('link\[rel="manifest"\]'\)\?\.remove\(\);/);
  const shipped = await readdir(dist);
  for (const file of ['sw.js', '_headers', '_redirects', 'robots.txt', 'sitemap.xml', 'llms.txt']) assert(!shipped.includes(file), file);
});

test('native sync is the cloud account: browser sessions never reach the desktop', async () => {
  const sync = await import('../frontend/native-sync.js');
  for (const name of ['status', 'signIn', 'register', 'signInAndFetch', 'registerAndMigrate', 'syncNow', 'refreshStatus', 'hasLocalData', 'signOut']) assert.equal(typeof sync[name], 'function', name);
  assert.equal(sync.signInAndFetch, sync.signIn);
  assert.equal(sync.registerAndMigrate, sync.register);
  assert.doesNotMatch(await readFile(new URL('../frontend/native-sync.js', import.meta.url), 'utf8'), /localStorage|indexedDB|fetch\(/);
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
  const { nativeBridge } = await import('../scripts/native-bridge.mjs');
  assert.equal(nativeBridge['core/device-storage.js'], 'native-device-storage.js');
  assert.equal(nativeBridge['core/prefs-storage.js'], 'native-prefs-storage.js');
  assert.doesNotMatch(build, /native-service-overlay|overlayNative/);
  const prefs = await import('../frontend/native-prefs-storage.js');
  assert.deepEqual(prefs.prefDefaults, {});
  assert.equal(prefs.writeMangaCache, null);
  assert.deepEqual(prefs.readMangaCache(), []);
  assert.equal(typeof prefs.commitPrefs, 'function');
  for (const file of ['native-prefs-storage.js', 'native-device-storage.js']) {
    assert.doesNotMatch(await readFile(new URL(`../frontend/${file}`, import.meta.url), 'utf8'), /localStorage|indexedDB/);
  }
});

test('the reading cache is the native disk cache: no browser storage, images through main', async () => {
  const { createNativeReadingCache, readingBackend, nativeReadingCache } = await import('../frontend/native-reading-cache.js');
  assert.equal(readingBackend(), nativeReadingCache);
  const calls = [];
  const backend = createNativeReadingCache(async (operation, params) => {
    calls.push([operation, params]);
    if (operation === 'readingCache.open') return { url: 'http://127.0.0.1:1/reading-cache/abc?cap=x' };
    if (operation === 'readingCache.has') return { keys: [params.keys[0]] };
    return { stored: true };
  });
  assert.equal(await backend.open('page|s|m|c|0'), 'http://127.0.0.1:1/reading-cache/abc?cap=x');
  assert.deepEqual([...await backend.has(['page|s|m|c|0', 'page|s|m|c|1'])], ['page|s|m|c|0']);
  await backend.store('page|s|m|c|1', 'http://127.0.0.1:1/helper-image?u=x', { Referer: 'https://site/' }, { preload: true });
  assert.deepEqual(calls.at(-1), ['readingCache.store', { key: 'page|s|m|c|1', url: 'http://127.0.0.1:1/helper-image?u=x', preload: true }], 'headers stay with main');
  await backend.maintain({ keep: new Set(['https%3A%2F%2Fsite%2Fm']) });
  assert.match(calls.at(-1)[1].keep[0], /^[a-f0-9]{16}$/);
  const contract = JSON.parse(await readFile(new URL('../frontend/service-contract.json', import.meta.url), 'utf8'));
  for (const [operation] of calls) assert.equal(contract.operations[operation]?.native, true, operation);
});
