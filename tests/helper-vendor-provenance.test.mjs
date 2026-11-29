// vendor/web, vendor/helper/src and vendor/helper/data are exact `git archive` copies of the
// commits recorded in vendor/provenance.json (written by `nyora-engine vendor-desktop`). This
// recomputes each copy's git tree hash, so a hand edit to a vendored file fails here instead of
// drifting away from its source repository. Change the source repository, push it, re-vendor.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const provenance = JSON.parse(readFileSync(join(root, 'vendor', 'provenance.json'), 'utf8'));
const COPIES = { web: 'vendor/web', helper: 'vendor/helper/src', data: 'vendor/helper/data' };

function inGitCheckout() {
  try { return execFileSync('git', ['rev-parse', '--is-inside-work-tree'], { cwd: root, encoding: 'utf8' }).trim() === 'true'; }
  catch { return false; }
}

// The tree hash git would record for `path` if the working tree were committed now, computed in a
// throwaway index so the real index and working tree are never touched.
function treeHash(path) {
  const scratch = mkdtempSync(join(tmpdir(), 'nyora-provenance-'));
  const env = { ...process.env, GIT_INDEX_FILE: join(scratch, 'index') };
  try {
    execFileSync('git', ['add', '-A', '--', path], { cwd: root, env, stdio: 'ignore' });
    return execFileSync('git', ['write-tree', `--prefix=${path}/`], { cwd: root, env, encoding: 'utf8' }).trim();
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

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
    assert.equal(treeHash(path), tree,
      `${path} no longer matches ${repository}@${commit.slice(0, 7)}. Make the change in ${repository}, push it, `
      + `then run \`nyora-engine vendor-desktop --${key} <ref>\` and commit vendor/ with vendor/provenance.json.`);
  });
}
