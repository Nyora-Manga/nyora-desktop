'use strict';
const fs = require('node:fs/promises');

// Windows refuses to rename or replace a file, or a directory holding one, while
// another process has it open without FILE_SHARE_DELETE. Defender, the Search
// indexer, backup and sync clients open freshly written files to scan them, so
// publishing a just-written page, archive or queue file fails with EPERM, EACCES
// or EBUSY for a moment. The lock clears by itself; retry it (as graceful-fs does
// for npm) instead of failing the download. Other platforms only see EBUSY.
const TRANSIENT = { win32: new Set(['EPERM', 'EACCES', 'EBUSY']), other: new Set(['EBUSY']) };
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

function transient(error, platform = process.platform) {
  return (TRANSIENT[platform] || TRANSIENT.other).has(error?.code);
}

async function retryTransient(operation, { platform = process.platform, timeoutMs = 10000, wait = sleep } = {}) {
  const deadline = Date.now() + timeoutMs;
  for (let attempt = 0; ; attempt++) {
    try { return await operation(); }
    catch (error) {
      if (!transient(error, platform) || Date.now() >= deadline) throw error;
      await wait(Math.min(1000, 25 * 2 ** attempt));
    }
  }
}

function publish(from, to, { rename = fs.rename, ...options } = {}) {
  return retryTransient(() => rename(from, to), options);
}

// fs.rm already retries EBUSY/EPERM/ENOTEMPTY on Windows when given maxRetries.
function removeTree(target) {
  return fs.rm(target, { recursive: true, force: true, maxRetries: 10, retryDelay: 100 });
}

module.exports = { publish, retryTransient, removeTree, transient };
