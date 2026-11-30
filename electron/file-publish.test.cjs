'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { publish, removeTree } = require('./file-publish.cjs');

const fail = code => Object.assign(new Error(code), { code });
const flaky = (codes) => {
  const calls = [];
  return { calls, rename: async (from, to) => { calls.push([from, to]); const code = codes.shift(); if (code) throw fail(code); } };
};

test('Windows sharing violations from scanners are retried until the file can be published', async () => {
  for (const code of ['EPERM', 'EACCES', 'EBUSY']) {
    const { calls, rename } = flaky([code, code]);
    await publish('a.tmp', 'a', { platform: 'win32', rename, wait: async () => {} });
    assert.equal(calls.length, 3, `${code} must be retried on Windows`);
  }
});

test('other platforms retry only EBUSY; real errors and an expired deadline still fail', async () => {
  for (const platform of ['darwin', 'linux']) {
    const denied = flaky(['EACCES']);
    await assert.rejects(publish('a.tmp', 'a', { platform, rename: denied.rename, wait: async () => {} }), { code: 'EACCES' });
    assert.equal(denied.calls.length, 1, 'a POSIX permission error is not transient');
    const busy = flaky(['EBUSY']);
    await publish('a.tmp', 'a', { platform, rename: busy.rename, wait: async () => {} });
    assert.equal(busy.calls.length, 2);
  }
  const missing = flaky(['ENOENT']);
  await assert.rejects(publish('a.tmp', 'a', { platform: 'win32', rename: missing.rename, wait: async () => {} }), { code: 'ENOENT' });
  assert.equal(missing.calls.length, 1);
  const forever = { rename: async () => { throw fail('EPERM'); } };
  await assert.rejects(publish('a.tmp', 'a', { platform: 'win32', rename: forever.rename, timeoutMs: 30, wait: ms => new Promise(r => setTimeout(r, ms)) }), { code: 'EPERM' });
});

// Real NTFS semantics, run on the Windows release runners. A handle opened with
// no sharing (libuv's UV_FS_O_EXLOCK) is what an antivirus scan or the indexer
// holds on a freshly written file.
const UV_FS_O_EXLOCK = 0x10000000;
test('on Windows, a file held open by another reader blocks a plain rename but not publish', { skip: process.platform !== 'win32' && 'Windows file locking only' }, async t => {
  const root = await fsp.mkdtemp(path.join(os.tmpdir(), 'nyora-publish-'));
  t.after(() => removeTree(root));
  const target = path.join(root, 'downloads.json'), pending = path.join(root, 'downloads.json.pending');
  await fsp.writeFile(target, 'old'); await fsp.writeFile(pending, 'new');
  const held = fs.openSync(target, fs.constants.O_RDONLY | UV_FS_O_EXLOCK);
  let released = false;
  try {
    const plain = await fsp.rename(pending, target).then(() => 'renamed', error => error.code);
    t.diagnostic(`plain rename over a locked file: ${plain}`);
    assert.ok(['EBUSY', 'EPERM', 'EACCES'].includes(plain), `plain rename must be refused while the file is held (got ${plain})`);
    setTimeout(() => { fs.closeSync(held); released = true; }, 400);
    await publish(pending, target);
    assert.equal(released, true);
    assert.equal(await fsp.readFile(target, 'utf8'), 'new');
  } finally { if (!released) fs.closeSync(held); }

  // A staged book directory is published while a scanner still has one page open.
  const stage = path.join(root, 'staging-book'), book = path.join(root, 'book');
  await fsp.mkdir(path.join(stage, 'pages'), { recursive: true });
  await fsp.writeFile(path.join(stage, 'pages', '0001.jpg'), 'page');
  const page = fs.openSync(path.join(stage, 'pages', '0001.jpg'), fs.constants.O_RDONLY | UV_FS_O_EXLOCK);
  let pageReleased = false;
  try {
    const plain = await fsp.rename(stage, book).then(async () => { await fsp.rename(book, stage); return 'renamed'; }, error => error.code);
    t.diagnostic(`plain rename of a directory with a locked page: ${plain}`);
    setTimeout(() => { fs.closeSync(page); pageReleased = true; }, 400);
    await publish(stage, book);
    assert.equal(await fsp.readFile(path.join(book, 'pages', '0001.jpg'), 'utf8'), 'page');
  } finally { if (!pageReleased) fs.closeSync(page); }
});
