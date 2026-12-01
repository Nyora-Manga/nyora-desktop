// nyora-web's core/reading-backend.js for the desktop: the reading-cache backend
// (core/reading-pipeline.js) over the main process's disk cache (electron/reading-cache.cjs),
// so the bundle carries none of the browser's IndexedDB code. Images are fetched by main from
// the main-issued /helper-image URL a page list carries and read back through the local
// server's signed /reading-cache/ route, so a display URL needs no revoking and nothing
// image-sized crosses IPC.
import { nativeServices } from './native-services.js';

// Main names kept titles by a digest of their key part, so thousands fit in one request.
async function titleDigest(part) {
  const bytes = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(part)));
  return [...bytes.slice(0, 8)].map((byte) => byte.toString(16).padStart(2, '0')).join('');
}

export function createNativeReadingCache(request = (operation, params) => nativeServices.request(operation, params)) {
  return Object.freeze({
    async open(key) { return (await request('readingCache.open', { key }))?.url || null; },
    close() {},
    async store(key, url, _headers, { signal, preload = false } = {}) {
      signal?.throwIfAborted?.();
      const result = await request('readingCache.store', { key, url: String(url), preload: preload === true });
      signal?.throwIfAborted?.();
      return result;
    },
    async has(keys) { return new Set((await request('readingCache.has', { keys }))?.keys || []); },
    async getList(key, { preload = false } = {}) { return (await request('readingCache.getList', { key, preload: preload === true }))?.pages || null; },
    putList: (key, pages, { preload = false } = {}) => request('readingCache.putList', { key, pages, preload: preload === true }),
    async maintain({ keep } = {}) {
      const digests = keep ? await Promise.all([...keep].map(titleDigest)) : undefined;
      return request('readingCache.maintain', digests ? { keep: digests } : {});
    },
    usage: () => request('readingCache.usage'),
    clear: () => request('readingCache.clear'),
  });
}

export const nativeReadingCache = createNativeReadingCache();
// The name core/reading.js imports from the module this one replaces.
export function readingBackend() { return nativeReadingCache; }
