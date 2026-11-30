// The desktop's nyora-web core/prefs-storage.js. Preferences live in the native UI preferences and
// each patch is committed there before the app applies it; the cover cache stays in memory.
import { nativeServices } from './native-services.js';

// The desktop uses the web defaults unchanged.
export const prefDefaults = {};

export function readPrefs() {
  return nativeServices.uiPreferences();
}

export function writePrefs() {}

// Settings shows Reset all settings only for browser storage.
export function resetPrefs() {
  throw new Error('Preferences live in the native store.');
}

export function commitPrefs(patch) {
  return nativeServices.saveUiPreferences(patch);
}

// Display metadata remains memory-only.
export function readMangaCache() {
  return [];
}

export const writeMangaCache = null;
