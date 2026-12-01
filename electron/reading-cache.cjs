'use strict';
// The reading cache on disk: page images, chapter page lists and covers the reader fetched, kept
// under userData/reading-cache by the stable keys nyora-web builds (core/reading-cache.js:
// source + manga + chapter + page index, never a URL). The renderer's reading pipeline reaches
// it through the readingCache.* native operations and reads images back through the local
// server's capability-signed /reading-cache/ route.
//
// It looks after itself with the same policy as the browser's cache: a size that follows the
// free disk space, least recently read first, 30-day expiry, sooner for preloads nobody opened,
// and pages of titles no longer in the library or history dropped. Offline downloads live in
// their own store (offline-store.cjs) and are never touched here.
const fs = require('node:fs/promises');
const path = require('node:path');
const { createHash, randomUUID } = require('node:crypto');

const MB = 1024 * 1024, DAY = 24 * 60 * 60 * 1000;
const POLICY = Object.freeze({
  maxBytes: 2048 * MB, minBytes: 128 * MB, quotaShare: 0.2, fallbackBytes: 512 * MB,
  expireAfter: 30 * DAY, preloadExpireAfter: 3 * DAY, orphanGrace: DAY,
});
const KEY = /^(page|list|cover)\|[^|\s]{1,4096}\|[^|\s]{1,4096}(\|[^|\s]{1,4096}(\|\d{1,6})?)?$/;
const IMAGE_TYPE = /^image\/(png|jpeg|gif|webp|avif|bmp)$/;

function autoLimitBytes({ quota, usage = 0, ours = 0 } = {}, policy = POLICY) {
  const offered = Number(quota);
  if (!Number.isFinite(offered) || offered <= 0) return policy.fallbackBytes;
  const free = Math.max(0, offered - Math.max(0, Number(usage) || 0)) + Math.max(0, Number(ours) || 0);
  const share = Math.floor(Math.min(offered * policy.quotaShare, free * 0.5));
  return Math.max(Math.min(policy.minBytes, Math.floor(free * 0.5)), Math.min(policy.maxBytes, share));
}

function validKey(key) {
  if (typeof key !== 'string' || key.length > 12288 || !KEY.test(key)) throw new Error('Invalid reading cache key');
  return key;
}
// The title a key belongs to: its manga part, as nyora-web's cacheKeys.mangaOf.
const mangaOf = (key) => String(key).split('|')[2] || '';
// A short digest of a manga part, so the renderer can name every kept title in one request.
const titleDigest = (manga) => createHash('sha256').update(String(manga)).digest('hex').slice(0, 16);
const isQuotaError = (error) => ['ENOSPC', 'EDQUOT'].includes(error?.code);

class ReadingCache {
  #dir; #data; #indexFile; #index = null; #total = 0; #limit; #now; #clock = 0; #saving = null; #dirty = false; #timer;
  #freeSpace;
  constructor(directory, { now = () => Date.now(), freeSpace, limitBytes = POLICY.fallbackBytes } = {}) {
    if (!path.isAbsolute(directory)) throw new Error('Reading cache directory must be absolute');
    this.#dir = directory;
    this.#data = path.join(directory, 'data');
    this.#indexFile = path.join(directory, 'index.json');
    this.#now = now;
    this.#limit = limitBytes;
    this.#freeSpace = freeSpace || (async () => {
      const stats = await fs.statfs(this.#dir);
      return Number(stats.bavail) * Number(stats.bsize);
    });
  }

  async #ready() {
    if (this.#index) return;
    await fs.mkdir(this.#data, { recursive: true, mode: 0o700 });
    const index = new Map();
    let total = 0;
    try {
      const rows = JSON.parse(await fs.readFile(this.#indexFile, 'utf8'));
      for (const row of Array.isArray(rows?.entries) ? rows.entries : []) {
        try { validKey(row.key); } catch { continue; }
        if (typeof row.file !== 'string' || !/^[a-f0-9]{64}$/.test(row.file)) continue;
        const size = Math.max(0, Number(row.size) || 0);
        index.set(row.key, { file: row.file, size, usedAt: Number(row.usedAt) || 0, preloaded: row.preloaded === true, type: typeof row.type === 'string' ? row.type : '' });
        total += size;
      }
    } catch { /* first run or an unreadable index: start empty, files are swept below */ }
    if (!this.#index) {
      this.#index = index; this.#total = total;
      // Files no index row points at (a crash between write and index save) are reclaimed.
      const known = new Set([...index.values()].map(meta => meta.file));
      for (const name of await fs.readdir(this.#data).catch(() => [])) {
        if (!known.has(name.replace(/\.tmp-.*$/, '')) || name.includes('.tmp-')) await fs.rm(path.join(this.#data, name), { force: true }).catch(() => {});
      }
    }
  }
  #stamp() { this.#clock = Math.max(this.#now(), this.#clock + 1); return this.#clock; }
  #file(key) { return createHash('sha256').update(key).digest('hex'); }
  #save() {
    this.#dirty = true;
    if (this.#timer) return;
    this.#timer = setTimeout(() => { this.#timer = undefined; void this.flush(); }, 1000);
    this.#timer.unref?.();
  }
  async flush() {
    if (!this.#index || !this.#dirty) return this.#saving;
    if (this.#saving) { await this.#saving; return this.flush(); }
    this.#dirty = false;
    const entries = [...this.#index].map(([key, meta]) => ({ key, ...meta }));
    const temporary = `${this.#indexFile}.tmp-${randomUUID()}`;
    this.#saving = fs.writeFile(temporary, JSON.stringify({ version: 1, entries }), { mode: 0o600 })
      .then(() => fs.rename(temporary, this.#indexFile))
      .catch(() => { this.#dirty = true; return fs.rm(temporary, { force: true }).catch(() => {}); })
      .finally(() => { this.#saving = null; });
    return this.#saving;
  }

  async #drop(keys) {
    const gone = [];
    for (const key of keys) {
      const meta = this.#index.get(key);
      if (!meta) continue;
      this.#index.delete(key); this.#total -= meta.size; gone.push(key);
      await fs.rm(path.join(this.#data, meta.file), { force: true }).catch(() => {});
    }
    if (gone.length) this.#save();
    return gone;
  }
  #oldestUntil(target, keep) {
    const order = [...this.#index].filter(([key]) => key !== keep).sort((a, b) => a[1].usedAt - b[1].usedAt);
    const out = []; let left = this.#total;
    for (const [key, meta] of order) { if (left <= target) break; out.push(key); left -= meta.size; }
    return out;
  }
  async #evict(keep) {
    if (this.#total <= this.#limit) return [];
    return this.#drop(this.#oldestUntil(Math.floor(this.#limit * 0.9), keep));
  }
  async #write(file, bytes) {
    const target = path.join(this.#data, file), temporary = `${target}.tmp-${randomUUID()}`;
    try {
      await fs.writeFile(temporary, bytes, { mode: 0o600 });
      await fs.rename(temporary, target);
    } catch (error) { await fs.rm(temporary, { force: true }).catch(() => {}); throw error; }
  }
  async #put(key, bytes, type, preload) {
    await this.#ready();
    if (bytes.length > this.#limit) return false;
    const file = this.#file(key);
    try { await this.#write(file, bytes); }
    catch (error) {
      if (!isQuotaError(error)) throw error;
      // The disk is full: give back a quarter of the cache and try once more.
      await this.#drop(this.#oldestUntil(Math.floor(this.#total * 0.75), key));
      try { await this.#write(file, bytes); } catch (again) { if (isQuotaError(again)) return false; throw again; }
    }
    const prior = this.#index.get(key);
    if (prior) this.#total -= prior.size;
    this.#index.set(key, { file, size: bytes.length, usedAt: this.#stamp(), preloaded: !!preload && (!prior || prior.preloaded), type });
    this.#total += bytes.length;
    this.#save();
    await this.#evict(key);
    return true;
  }
  async #read(key, { touch = true } = {}) {
    await this.#ready();
    const meta = this.#index.get(validKey(key));
    if (!meta) return null;
    let bytes;
    try { bytes = await fs.readFile(path.join(this.#data, meta.file)); }
    catch { await this.#drop([key]); return null; }
    if (touch) { meta.usedAt = this.#stamp(); meta.preloaded = false; this.#save(); }
    return { bytes, type: meta.type };
  }

  // ---- what the native operations call ------------------------------------------------
  async has(keys) {
    await this.#ready();
    if (!Array.isArray(keys) || keys.length > 4096) throw new Error('Invalid reading cache keys');
    return keys.filter(key => this.#index.has(validKey(key)));
  }
  // The file id of a cached image, marking it read; null when it isn't cached.
  async open(key) {
    await this.#ready();
    const meta = this.#index.get(validKey(key));
    if (!meta || key.startsWith('list|')) return null;
    meta.usedAt = this.#stamp(); meta.preloaded = false; this.#save();
    return meta.file;
  }
  // The local server's read of an opened file id.
  async image(file) {
    await this.#ready();
    if (typeof file !== 'string' || !/^[a-f0-9]{64}$/.test(file)) throw new Error('Invalid reading cache file');
    const entry = [...this.#index.values()].find(meta => meta.file === file);
    if (!entry) throw new Error('This page is no longer cached');
    return { bytes: await fs.readFile(path.join(this.#data, file)), contentType: entry.type || 'application/octet-stream' };
  }
  async storeImage(key, bytes, contentType, { preload = false } = {}) {
    if (!validKey(key).startsWith('page|') && !key.startsWith('cover|')) throw new Error('Only images are stored under this key');
    const type = String(contentType || '').split(';')[0].trim().toLowerCase();
    if (!Buffer.isBuffer(bytes) || !bytes.length || bytes.length > 32 * MB || !IMAGE_TYPE.test(type)) throw new Error('Invalid reading cache image');
    return this.#put(key, bytes, type, preload);
  }
  async getList(key, { preload = false } = {}) {
    if (!validKey(key).startsWith('list|')) throw new Error('Invalid page list key');
    const value = await this.#read(key, { touch: !preload });
    if (!value) return null;
    try { const pages = JSON.parse(value.bytes.toString('utf8')).pages; return Array.isArray(pages) ? pages : null; } catch { return null; }
  }
  async putList(key, pages, { preload = false } = {}) {
    if (!validKey(key).startsWith('list|') || !Array.isArray(pages) || pages.length > 5000) throw new Error('Invalid page list');
    const bytes = Buffer.from(JSON.stringify({ pages }));
    if (bytes.length > 2 * MB) throw new Error('Page list is too large');
    return this.#put(key, bytes, 'application/json', preload);
  }
  // Expire and resize. `keep` lists titleDigest()s of every manga in the library or history.
  async maintain({ keep } = {}) {
    await this.#ready();
    try { this.#limit = autoLimitBytes({ quota: await this.#freeSpace(), usage: 0, ours: this.#total }); }
    catch { /* keep the current size */ }
    const kept = Array.isArray(keep) ? new Set(keep.filter(value => typeof value === 'string')) : null;
    const at = this.#now(), stale = [];
    for (const [key, meta] of this.#index) {
      const age = at - meta.usedAt;
      if (age > POLICY.expireAfter) stale.push(key);
      else if (meta.preloaded && age > POLICY.preloadExpireAfter) stale.push(key);
      else if (kept && age > POLICY.orphanGrace && !kept.has(titleDigest(mangaOf(key)))) stale.push(key);
    }
    const gone = await this.#drop(stale);
    gone.push(...await this.#evict(null));
    await this.flush();
    return { removed: gone.length };
  }
  async usage() { await this.#ready(); return { bytes: this.#total, entries: this.#index.size, limitBytes: this.#limit }; }
  async clear() {
    await this.#ready();
    await fs.rm(this.#data, { recursive: true, force: true });
    await fs.mkdir(this.#data, { recursive: true, mode: 0o700 });
    this.#index = new Map(); this.#total = 0; this.#dirty = true;
    await this.flush();
    return { cleared: true };
  }
  async close() { clearTimeout(this.#timer); this.#timer = undefined; await this.flush(); }
}

module.exports = { ReadingCache, autoLimitBytes, titleDigest, POLICY };
