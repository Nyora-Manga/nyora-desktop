'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { ReadingCache, autoLimitBytes, titleDigest, POLICY } = require('./reading-cache.cjs');
const { DesktopFeatures } = require('./features.cjs');
const { validatePatch } = require('./preferences.cjs');

const MB = 1024 * 1024, DAY = 86400000;
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4//8/AAX+Av4N70a4AAAAAElFTkSuQmCC', 'base64');
const part = (value) => encodeURIComponent(value);
const page = (manga, chapter, index) => `page|${part('data:fixture')}|${part(manga)}|${part(chapter)}|${index}`;
const list = (manga, chapter) => `list|${part('data:fixture')}|${part(manga)}|${part(chapter)}`;

async function harness(options = {}) {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'nyora-reading-cache-'));
  let now = 1_800_000_000_000;
  const cache = new ReadingCache(directory, { now: () => now, freeSpace: async () => options.free ?? 100 * 1024 * MB, limitBytes: options.limit ?? 10 * MB });
  return { directory, cache, advance(ms) { now += ms; }, reopen: () => new ReadingCache(directory, { now: () => now, freeSpace: async () => options.free ?? 100 * 1024 * MB, limitBytes: options.limit ?? 10 * MB }) };
}

test('images and page lists survive a restart under their stable keys', async () => {
  const h = await harness();
  const key = page('https://site/m', 'https://site/m/1', 0);
  assert.equal(await h.cache.storeImage(key, png, 'image/png'), true);
  assert.equal(await h.cache.putList(list('https://site/m', 'https://site/m/1'), [{ url: 'http://127.0.0.1/helper-image?u=x&cap=old' }]), true);
  await h.cache.close();
  const again = h.reopen();
  const file = await again.open(key);
  assert.match(file, /^[a-f0-9]{64}$/);
  assert.deepEqual((await again.image(file)).bytes, png);
  assert.equal((await again.image(file)).contentType, 'image/png');
  assert.equal((await again.getList(list('https://site/m', 'https://site/m/1'))).length, 1);
  assert.deepEqual(await again.has([key, page('https://site/m', 'https://site/m/1', 1)]), [key]);
});

test('keys and images are validated', async () => {
  const h = await harness();
  await assert.rejects(h.cache.storeImage('../../etc/passwd', png, 'image/png'), /key/);
  await assert.rejects(h.cache.storeImage(page('m', 'c', 0), png, 'text/html'), /image/);
  await assert.rejects(h.cache.storeImage(list('m', 'c'), png, 'image/png'), /Only images/);
  await assert.rejects(h.cache.image('../index.json'), /file/);
});

test('least recently read go first over the limit', async () => {
  const h = await harness({ limit: png.length * 3 });
  const keys = [0, 1, 2].map((i) => page('m', 'c', i));
  for (const key of keys) await h.cache.storeImage(key, png, 'image/png');
  await h.cache.open(keys[0]);
  await h.cache.storeImage(page('m', 'c', 3), png, 'image/png');
  // Evicted down to 90% of the limit: the two least recently read went, the one just read stayed.
  assert.deepEqual(await h.cache.has([...keys, page('m', 'c', 3)]), [keys[0], page('m', 'c', 3)]);
});

test('maintenance expires old entries, unread preloads and orphaned titles, and sizes from free disk', async () => {
  const h = await harness({ free: 1000 * MB });
  const kept = 'https://site/kept', gone = 'https://site/gone';
  await h.cache.storeImage(page(kept, 'c', 0), png, 'image/png');
  await h.cache.storeImage(page(kept, 'c', 1), png, 'image/png', { preload: true });
  await h.cache.storeImage(page(gone, 'c', 0), png, 'image/png');
  h.advance(4 * DAY);
  await h.cache.open(page(kept, 'c', 0));
  await h.cache.maintain({ keep: [titleDigest(part(kept))] });
  assert.deepEqual(await h.cache.has([page(kept, 'c', 0), page(kept, 'c', 1), page(gone, 'c', 0)]), [page(kept, 'c', 0)]);
  assert.equal((await h.cache.usage()).limitBytes, autoLimitBytes({ quota: 1000 * MB, ours: png.length }));
  h.advance(31 * DAY);
  await h.cache.maintain();
  assert.equal((await h.cache.usage()).entries, 0);
});

test('a full disk gives back the oldest quarter and retries', async () => {
  const h = await harness();
  for (let i = 0; i < 4; i++) await h.cache.storeImage(page('m', 'c', i), png, 'image/png');
  const realWrite = fs.writeFile;
  let fail = true;
  fs.writeFile = async (...args) => { if (fail && String(args[0]).includes('.tmp-')) { fail = false; throw Object.assign(new Error('no space'), { code: 'ENOSPC' }); } return realWrite(...args); };
  try { assert.equal(await h.cache.storeImage(page('m', 'c', 9), png, 'image/png'), true); }
  finally { fs.writeFile = realWrite; }
  assert.deepEqual(await h.cache.has([page('m', 'c', 0), page('m', 'c', 9)]), [page('m', 'c', 9)]);
});

test('clear empties the cache and leaves offline downloads alone', async () => {
  const profile = await fs.mkdtemp(path.join(os.tmpdir(), 'nyora-features-'));
  await fs.mkdir(path.join(profile, 'offline'), { recursive: true });
  await fs.writeFile(path.join(profile, 'offline', 'keep.cbz'), 'download');
  const issued = 'http://127.0.0.1:9/helper-image?u=https%3A%2F%2Fcdn%2F1.png&sourceId=data%3Afixture&cap=x';
  const fetched = [];
  const features = new DesktopFeatures({ profile, encryption: { isEncryptionAvailable: () => false },
    localServer: { readingCacheUrl: (file) => `http://127.0.0.1:9/reading-cache/${file}?cap=y` },
    fetchImage: async (descriptor) => { fetched.push(descriptor); return { bytes: png, contentType: 'application/octet-stream' }; } });
  const key = page('m', 'c', 0);
  assert.equal((await features.request('readingCache.open', { key })).url, null);
  assert.equal((await features.request('readingCache.store', { key, url: issued })).stored, true);
  assert.deepEqual(fetched, [{ sourceId: 'data:fixture', page: issued }]);
  assert.match((await features.request('readingCache.open', { key })).url, /\/reading-cache\/[a-f0-9]{64}\?cap=y$/);
  await features.request('readingCache.clear', {});
  assert.equal((await features.request('readingCache.usage', {})).entries, 0);
  assert.equal(await fs.readFile(path.join(profile, 'offline', 'keep.cbz'), 'utf8'), 'download');
  await features.readingCache.close();
});

test('the preload count is a validated reader preference', () => {
  for (const count of [0, 1, 3, 5, 10]) validatePatch({ reader: { preloadChapters: count } });
  for (const bad of [2, -1, 11, '3', null]) assert.throws(() => validatePatch({ reader: { preloadChapters: bad } }), /preload/);
  assert.equal(POLICY.expireAfter, 30 * DAY);
});
