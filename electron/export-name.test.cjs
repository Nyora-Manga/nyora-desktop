'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { exportFileName, withExtension } = require('./export-name.cjs');

// What Windows accepts as one path component (CreateFileW / the common dialog).
function legalOnWindows(name) {
  const stem = name.replace(/\.[^.]*$/, '');
  return !/[<>:"/\\|?*\u0000-\u001f]/.test(name) && !/[. ]$/.test(name) && !/^ /.test(name)
    && !/^(con|prn|aux|nul|conin\$|conout\$|com[0-9¹²³]|lpt[0-9¹²³])$/i.test(stem.split('.')[0])
    && path.win32.basename(path.win32.join('C:\\Users\\reader\\Documents', name)) === name;
}
const hostile = [
  'CON', 'nul', 'Aux.Vol 1', 'com1', 'LPT¹', 'Re:Zero / Season 2 <Arc 3> "Truth" | Why? *', 'Trailing dots...', 'Trailing spaces   ',
  '  . . ', '\u0000\u0001\t\n', '', null, 'Kimetsu no Yaiba\tVol.1\r\nChapter 1', 'a'.repeat(400), `${'あ'.repeat(149)}😀😀`,
  'Chapter 10.5 - The End.', '..\\..\\Windows\\System32\\evil', '/etc/passwd',
];

test('suggested export names are legal Windows file names for hostile titles', () => {
  for (const title of hostile) {
    const name = exportFileName(title, 'cbz');
    assert.ok(name.endsWith('.cbz'), name);
    assert.ok(legalOnWindows(name), `${JSON.stringify(title)} -> ${JSON.stringify(name)}`);
    assert.equal(path.posix.basename(name), name, 'never a path on POSIX either');
    assert.ok(Array.from(name).length <= 154);
    assert.doesNotMatch(name, /[\ud800-\udbff](?![\udc00-\udfff])/, 'no split surrogate pair');
  }
  assert.equal(exportFileName('CON', 'cbz'), '_CON.cbz');
  assert.equal(exportFileName('Trailing dots...', 'zip'), 'Trailing dots.zip');
  assert.equal(exportFileName('', 'cbz'), 'Nyora chapter.cbz');
  assert.equal(exportFileName('One Piece - Chapter 1', 'cbz'), 'One Piece - Chapter 1.cbz', 'ordinary titles are unchanged');
  assert.throws(() => exportFileName('x', '../cbz'));
});

test('a typed name without the archive extension gets one (GTK dialogs never append it)', () => {
  assert.equal(withExtension('/home/r/Chapter 1', 'cbz', ['cbz', 'zip']), '/home/r/Chapter 1.cbz');
  assert.equal(withExtension('/home/r/Vol. 1', 'cbz', ['cbz', 'zip']), '/home/r/Vol. 1.cbz');
  assert.equal(withExtension('/home/r/Chapter 1.CBZ', 'cbz', ['cbz', 'zip']), '/home/r/Chapter 1.CBZ');
  assert.equal(withExtension('C:\\Users\\r\\Chapter 1.zip', 'cbz', ['cbz', 'zip']), 'C:\\Users\\r\\Chapter 1.zip');
});

test('chapter export suggests a safe name and writes the archive the dialog chose, with its extension', async t => {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'nyora-export-name-'));
  t.after(() => fs.rm(root, { recursive: true, force: true, maxRetries: 5 }));
  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGP4z8DwHwAFAAH/iZk9HQAAAABJRU5ErkJggg==', 'base64');
  const { DesktopFeatures } = require('./features.cjs');
  let suggested;
  const features = new DesktopFeatures({ profile: path.join(root, 'profile'), helper: {}, encryption: {}, window: () => undefined,
    localServer: { localMediaUrl: (id, index) => `http://127.0.0.1:1/local-media/${id}/${index}` },
    // A Linux dialog returns the name exactly as typed, without ".cbz".
    dialogs: { showSaveDialog: async (_window, options) => { suggested = options.defaultPath; return { canceled: false, filePath: path.join(root, path.basename(options.defaultPath, '.cbz')) }; } },
    fetchPages: async () => ({ pages: [{ url: 'one' }, { url: 'two' }] }), fetchImage: async () => ({ bytes: png, contentType: 'image/png' }) });
  await features.init();
  t.after(() => features.close());
  assert.equal(features.offlineFailure, undefined);
  await features.request('downloads.enqueue', { descriptors: [{ sourceId: 'data:fixture', mangaUrl: '/m', chapterUrl: '/c', mangaTitle: 'NUL', chapterTitle: 'Vol.2: "Ch*?" ...' }] });
  let job;
  for (let i = 0; i < 200 && job?.status !== 'COMPLETED'; i++) { job = (await features.request('downloads.snapshot')).entries[0]; await new Promise(r => setTimeout(r, 10)); }
  assert.equal(job.status, 'COMPLETED');
  assert.deepEqual(await features.request('downloads.export', { id: job.id }), { exported: true });
  assert.equal(suggested, 'NUL - Vol.2_ _Ch___.cbz');
  assert.ok(legalOnWindows(suggested), suggested);
  const written = await fs.readdir(root);
  assert.ok(written.includes(suggested), `export must land at ${suggested}; found ${written}`);
  const { openArchive } = require('./offline-archive.cjs');
  const archive = await openArchive(path.join(root, suggested));
  try { assert.deepEqual(archive.entries.map(entry => entry.name), ['0001.png', '0002.png']); } finally { await archive.close(); }
});
