'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { OfflineStore } = require('./offline-store.cjs');
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGP4z8DwHwAFAAH/iZk9HQAAAABJRU5ErkJggg==', 'base64');
async function fixture(t, options = {}) {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'nyora-offline-test-'));
  t.after(() => fs.rm(root, { recursive: true, force: true }));
  const store = new OfflineStore({ root: path.join(root, 'offline'), ...options });
  await store.init();
  return { store, root };
}
test('books retain opaque identities, bytes and reader position after reopening', async t => {
  const { store, root } = await fixture(t);
  const book = await store.createBook({ title: 'Same title', chapterTitle: 'Chapter' }, [{ bytes: png, contentType: 'image/png' }]);
  const another = await store.createBook({ title: 'Same title', chapterTitle: 'Chapter' }, [{ bytes: png }]);
  assert.notEqual(book.id, another.id);
  assert.equal(JSON.stringify(book).includes(root), false);
  await store.updateProgress(book.id, { page: 0 });
  const reopened = new OfflineStore({ root: path.join(root, 'offline') });
  await reopened.init();
  assert.equal(reopened.list().length, 2);
  assert.deepEqual((await reopened.page(book.id, 0)).bytes, png);
  assert.equal(reopened.open(book.id).state.page, 0);
  assert.throws(() => reopened.open('../outside'));
  await assert.rejects(reopened.page(book.id, 1));
});
test('partial, non-image, oversized or cancelled imports never publish a readable book', async t => {
  const { store } = await fixture(t, { maxPageBytes: 100 });
  await assert.rejects(store.createBook({ title: 'HTML' }, [{ bytes: Buffer.from('<html>challenge</html>') }]));
  await assert.rejects(store.createBook({ title: 'Large' }, [{ bytes: Buffer.alloc(101) }]));
  async function* broken() { yield { bytes: png }; throw new Error('Page missing'); }
  await assert.rejects(store.createBook({ title: 'Partial' }, broken()));
  const abort = new AbortController(); abort.abort();
  await assert.rejects(store.createBook({ title: 'Cancelled' }, [{ bytes: png }], { signal: abort.signal }));
  assert.equal(store.list().length, 0);
});
test('symlinks cannot redirect offline reads or deletion outside the owned store', async t => {
  const { store, root } = await fixture(t);
  const book = await store.createBook({ title: 'Bounded' }, [{ bytes: png }]);
  const outside = path.join(root, 'sentinel'); await fs.writeFile(outside, 'keep');
  const file = path.join(root, 'offline', 'books', book.id, 'pages', '0001.png');
  await fs.unlink(file); await fs.symlink(outside, file);
  await assert.rejects(store.page(book.id, 0));
  await store.remove(book.id);
  assert.equal(await fs.readFile(outside, 'utf8'), 'keep');
});
test('one damaged book is retained for recovery without disabling other offline books', async t => {
  const { store, root } = await fixture(t);
  const good = await store.createBook({ title: 'Good' }, [{ bytes: png }]);
  const bad = await store.createBook({ title: 'Bad' }, [{ bytes: png }]);
  const meta = path.join(root, 'offline', 'books', bad.id, 'book.json'); await fs.writeFile(meta, '{broken');
  const reopened = new OfflineStore({ root: store.root }); await reopened.init();
  assert.deepEqual(reopened.list().map(book => book.id), [good.id]);
  assert.equal(reopened.status().issues[0].id, bad.id);
  assert.equal(await fs.readFile(meta, 'utf8'), '{broken', 'Do not destroy recoverable damaged metadata');
});
test('oversized image dimensions are rejected before entering the native decoder', async t => {
  let decoded = 0;
  const { store } = await fixture(t, { validateImage: () => { decoded++; } });
  const gif = Buffer.alloc(16); gif.write('GIF89a'); gif.writeUInt16LE(65535, 6); gif.writeUInt16LE(65535, 8); gif[15] = 59;
  await assert.rejects(store.createBook({ title: 'Huge' }, [{ bytes: gif }]), /dimension/);
  assert.equal(decoded, 0); assert.equal(store.list().length, 0);
});
test('missing, truncated or replaced stored pages are retained as damaged books after restart', async t => {
  const { store, root } = await fixture(t);
  const good = await store.createBook({ title: 'Good' }, [{ bytes: png }]);
  const damaged = [];
  for (const mutation of ['missing', 'truncated', 'directory', 'symlink']) {
    const book = await store.createBook({ title: mutation }, [{ bytes: png }]); damaged.push(book.id);
    const page = path.join(store.root, 'books', book.id, 'pages', '0001.png');
    await fs.unlink(page);
    if (mutation === 'truncated') await fs.writeFile(page, png.subarray(0, 16));
    if (mutation === 'directory') await fs.mkdir(page);
    if (mutation === 'symlink') await fs.symlink(path.join(root, 'sentinel'), page);
  }
  await fs.writeFile(path.join(root, 'sentinel'), png);
  const reopened = new OfflineStore({ root: store.root }); await reopened.init();
  assert.deepEqual(reopened.list().map(book => book.id), [good.id]);
  assert.deepEqual(reopened.status().issues.map(issue => issue.id).sort(), damaged.sort());
  for (const id of damaged) assert.equal((await fs.stat(path.join(store.root, 'books', id, 'book.json'))).isFile(), true);
});
const fixturePage = name => require('node:fs').readFileSync(path.join(__dirname, '..', 'tests', 'fixtures', 'pages', name));
test('pages labelled with the wrong image subtype are stored by their real encoding; non-image labels are still rejected', async t => {
  const { store } = await fixture(t);
  // The helper labels pages by URL extension; source CDNs routinely serve JPEG
  // bytes under a .png name and WebP under .jpg.
  const book = await store.createBook({ title: 'Mislabelled' }, [
    { bytes: fixturePage('page.jpg'), contentType: 'image/png' }, { bytes: fixturePage('page.webp'), contentType: 'image/jpeg' },
    { bytes: fixturePage('page.gif'), contentType: 'image/webp' }, { bytes: fixturePage('page.avif'), contentType: 'application/octet-stream' }]);
  assert.deepEqual(store.open(book.id).pages.map(page => page.contentType), ['image/jpeg', 'image/webp', 'image/gif', 'image/avif']);
  assert.equal((await store.page(book.id, 0)).contentType, 'image/jpeg');
  await fs.access(path.join(store.root, 'books', book.id, 'pages', '0001.jpg'));
  await assert.rejects(store.createBook({ title: 'HTML' }, [{ bytes: fixturePage('page.jpg'), contentType: 'text/html' }]), /does not match/);
  assert.equal(store.list().length, 1);
});

// Windows semantics on any host: while a scanner or the indexer holds a freshly
// written file, rename and rm fail with EPERM/EACCES/EBUSY for a moment.
function windowsLocks(t, { renames = 0, removals = 0 } = {}) {
  const real = { rename: fs.rename, rm: fs.rm, platform: process.platform };
  const seen = { renames: 0, removals: 0 };
  Object.defineProperty(process, 'platform', { value: 'win32', configurable: true });
  fs.rename = async (...args) => { if (seen.renames++ < renames) throw Object.assign(new Error('EPERM: operation not permitted, rename'), { code: 'EPERM' }); return real.rename(...args); };
  fs.rm = async (target, options) => { if (String(target).includes(`${path.sep}staging${path.sep}`) && seen.removals++ < removals) throw Object.assign(new Error('EBUSY: resource busy or locked, rmdir'), { code: 'EBUSY' }); return real.rm(target, options); };
  const restore = () => { fs.rename = real.rename; fs.rm = real.rm; Object.defineProperty(process, 'platform', { value: real.platform, configurable: true }); };
  t.after(restore);
  return { seen, restore };
}
test('a page, book or queue file briefly locked by a Windows scanner still publishes', async t => {
  const { store } = await fixture(t);
  const locks = windowsLocks(t, { renames: 3 });
  const book = await store.createBook({ title: 'Locked' }, [{ bytes: png }, { bytes: fixturePage('page.webp') }]);
  await store.writeState('downloads.json', { schema: 1, jobs: [] });
  locks.restore();
  assert.ok(locks.seen.renames > 3, 'the locked renames were retried');
  assert.equal(store.open(book.id).pageCount, 2);
  assert.deepEqual(await store.readState('downloads.json'), { schema: 1, jobs: [] });
});
test('a leftover staging folder a scanner still holds does not take the offline library down', async t => {
  const { store } = await fixture(t);
  const kept = await store.createBook({ title: 'Kept' }, [{ bytes: png }]);
  const leftover = path.join(store.root, 'staging', '00000000-0000-4000-8000-000000000000');
  await fs.mkdir(path.join(leftover, 'pages'), { recursive: true }); await fs.writeFile(path.join(leftover, 'pages', '0001.png'), png);
  windowsLocks(t, { removals: 1000 });
  const reopened = new OfflineStore({ root: store.root });
  await reopened.init();
  assert.deepEqual(reopened.list().map(book => book.id), [kept.id]);
});
test('a retried download reuses its ID even when the interrupted attempt left staged pages behind', async t => {
  const { store } = await fixture(t);
  const id = '11111111-1111-4111-8111-111111111111';
  const leftover = path.join(store.root, 'staging', id, 'pages');
  await fs.mkdir(leftover, { recursive: true }); await fs.writeFile(path.join(leftover, '0001.jpg'), png);
  const book = await store.createBook({ id, kind: 'download', title: 'Resumed' }, [{ bytes: fixturePage('page.jpg') }, { bytes: png }]);
  assert.deepEqual(store.open(book.id).pages.map(page => page.contentType), ['image/jpeg', 'image/png']);
});
