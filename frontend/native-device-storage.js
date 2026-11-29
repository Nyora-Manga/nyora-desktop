// The desktop's nyora-web core/device-storage.js. Search history and language live in the native
// UI preferences, so they survive restarts and stay out of browser storage; every other value
// (the last Explore source, the Discover feed) lasts for the session only.
import { nativeServices } from './native-services.js';

const session = new Map();
const SEARCH_LANGUAGE = 'nyora.search.lang';
const SEARCH_RECENT = 'nyora.search.recent';

export function readLocal(key) {
  if (key === SEARCH_LANGUAGE) return nativeServices.uiPreferences().searchLanguage || null;
  if (key === SEARCH_RECENT) return JSON.stringify(nativeServices.uiPreferences().searchRecent || []);
  return session.has(key) ? session.get(key) : null;
}

export function writeLocal(key, value) {
  if (key === SEARCH_LANGUAGE) return nativeServices.saveUiPreferences({ searchLanguage: value });
  if (key === SEARCH_RECENT) return nativeServices.saveUiPreferences({ searchRecent: JSON.parse(value) });
  session.set(key, String(value));
}

export function removeLocal(key) {
  if (key === SEARCH_LANGUAGE) return nativeServices.saveUiPreferences({ searchLanguage: 'all' });
  if (key === SEARCH_RECENT) return nativeServices.saveUiPreferences({ searchRecent: [] });
  session.delete(key);
}
