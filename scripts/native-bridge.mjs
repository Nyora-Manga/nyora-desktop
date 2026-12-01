// The nyora-web modules the desktop supplies itself, by path under web/, and the frontend/ module
// that replaces each: platform.js (the extension points) and the storage and service modules the
// native bridge implements. Everything else in the bundle is nyora-web's own source, unchanged.
// scripts/build-frontend.mjs and tests/frontend-shared-modules.mjs both resolve with this map.
export const nativeBridge = Object.freeze({
  'core/platform.js': 'platform.js',
  'core/library.js': 'native-library.js',
  'core/api.js': 'native-api.js',
  'core/sync.js': 'native-sync.js',
  'core/source-preferences.js': 'native-source-preferences.js',
  'core/source-identity.js': 'native-source-identity.js',
  'core/downloads.js': 'native-downloads.js',
  'core/tracking.js': 'native-tracking.js',
  'core/local-reader.js': 'native-local-reader.js',
  'core/device-storage.js': 'native-device-storage.js',
  'core/prefs-storage.js': 'native-prefs-storage.js',
  'core/reading-backend.js': 'native-reading-cache.js',
  'desktop/browser-services.js': 'native-browser-services.js',
});
