// nyora-web's desktop-mode UI on the native bridge: native image authority and catalogue identity.
import test from 'node:test';
import assert from 'node:assert/strict';
import './frontend-shared-modules.mjs';
const { libraryResumeModel } = await import('../vendor/web/web/desktop/library-presentation.js');
const commands = await import('../vendor/web/web/desktop/desktop-commands.js');

const history = { mangaId: 'saved', sourceId: 'data:ALPHA', mangaUrl: '/title', mangaTitle: 'Blue Garden', chapterUrl: '/chapter/24?lang=ja', chapterTitle: 'Chapter 24', page: 7, percent: .25 };
const services = row => ({ snapshot: () => ({ history: row ? [row] : [], favourites: [] }) });

test('invalid cover authority leaves a usable text resume card and does not trigger a source request', () => {
  const model = libraryResumeModel(services({ ...history, mangaCoverUrl: 'https://source.example/unissued-cover.jpg' }));
  assert.equal(model.cover, '');
  assert(model.target);
});
test('library search opens native case-sensitive catalogue identities exactly', async () => {
  const calls = [];
  const services = { snapshot: () => ({ favourites: [
    { id: 'one', title: 'Blue Garden', url: 'https://example.org/title', source: { name: 'data:ATSUMOE' } },
    { id: 'two', title: 'Blue Garden', url: 'https://example.org/title', source: { name: 'data:Other_Source' } },
  ] }) };
  const rows = commands.librarySearchCommands(services, { navigate: (...args) => calls.push(args) }, 'blue');
  assert.equal(rows.length, 2);
  await rows[1].run();
  assert.deepEqual(calls, [['details', { sid: 'data:Other_Source', url: 'https://example.org/title' }]]);
});
