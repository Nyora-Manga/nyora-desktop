// vendor/web, vendor/helper/src and vendor/helper/data are exact `git archive` copies of the
// commits recorded in vendor/provenance.json (written by `nyora-engine vendor-desktop`). This
// checks each copy's committed git tree hash and its working tree, so a hand edit to a vendored file fails here instead of
// drifting away from its source repository. Change the source repository, push it, re-vendor.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const provenance = JSON.parse(readFileSync(join(root, 'vendor', 'provenance.json'), 'utf8'));
const COPIES = { web: 'vendor/web', helper: 'vendor/helper/src', data: 'vendor/helper/data' };

function inGitCheckout() {
  try { return execFileSync('git', ['rev-parse', '--is-inside-work-tree'], { cwd: root, encoding: 'utf8' }).trim() === 'true'; }
  catch { return false; }
}

const git = (...args) => execFileSync('git', args, { cwd: root, encoding: 'utf8' }).trim();

test('provenance pins every vendored copy to a full commit and tree', () => {
  assert.equal(provenance.schema, 2);
  for (const key of Object.keys(COPIES)) {
    assert.match(provenance[key]?.commit || '', /^[0-9a-f]{40}$/, `${key}: missing pinned commit`);
    assert.match(provenance[key]?.tree || '', /^[0-9a-f]{40}$/, `${key}: missing tree hash`);
    assert.match(provenance[key]?.repository || '', /^Nyora-Manga\//, `${key}: missing source repository`);
  }
});

for (const [key, path] of Object.entries(COPIES)) {
  test(`${path} is the exact copy of its pinned commit`, { skip: !inGitCheckout() && 'not a git checkout' }, () => {
    const { repository, commit, tree } = provenance[key];
    const fix = `Make the change in ${repository}, push it, then run \`nyora-engine vendor-desktop --${key} <ref>\` and commit vendor/ with vendor/provenance.json.`;
    // The committed copy is what CI builds and what the recorded tree hash describes.
    assert.equal(git('rev-parse', `HEAD:${path}`), tree, `${path} as committed no longer matches ${repository}@${commit.slice(0, 7)}. ${fix}`);
    // git's own status, not a re-hash: a fresh index would record Windows checkouts (core.filemode=false)
    // with every executable as 100644 and report drift that is not there.
    assert.equal(git('status', '--porcelain', '--untracked-files=all', '--', path), '', `${path} has uncommitted edits. ${fix}`);
  });
}
