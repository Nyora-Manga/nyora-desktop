// Resolve shared modules the way scripts/build-frontend.mjs does for the desktop bundle, so tests
// can import frontend/platform.js and vendored nyora-web modules under plain node: the bundle-only
// aliases the desktop files use, and nyora-web core modules the desktop replaces with its own.
import { registerHooks } from 'node:module';

const web = new URL('../vendor/web/web/', import.meta.url);
const frontend = new URL('../frontend/', import.meta.url);
const aliases = { 'nyora-shared-source-filter-state': new URL('desktop/source-filter-state.js', web).href };
const replacements = { 'platform.js': 'platform.js', 'library.js': 'native-library.js', 'api.js': 'native-api.js', 'source-preferences.js': 'native-source-preferences.js',
  'source-identity.js': 'native-source-identity.js', 'downloads.js': 'native-downloads.js', 'tracking.js': 'native-tracking.js', 'local-reader.js': 'native-local-reader.js',
  'device-storage.js': 'native-device-storage.js', 'prefs-storage.js': 'native-prefs-storage.js' };
const moduleReplacements = { 'desktop/browser-services.js': 'native-browser-services.js', 'desktop/source-filters.js': 'source-filters.js', 'desktop/library-presentation.js': 'library-presentation.js' };

registerHooks({
  resolve(specifier, context, next) {
    if (aliases[specifier]) return { url: aliases[specifier], format: 'module', shortCircuit: true };
    const result = next(specifier, context);
    for (const [shared, native] of Object.entries(replacements)) {
      if (result.url === new URL(`core/${shared}`, web).href) return { ...result, url: new URL(native, frontend).href };
    }
    for (const [shared, native] of Object.entries(moduleReplacements)) {
      if (result.url === new URL(shared, web).href) return { ...result, url: new URL(native, frontend).href };
    }
    return result;
  },
});
