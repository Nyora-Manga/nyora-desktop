// Resolve vendored nyora-web modules the way scripts/build-frontend.mjs does for the desktop bundle,
// so tests can import them under plain node: platform.js and the storage and service modules the
// native bridge supplies resolve to frontend/.
import { registerHooks } from 'node:module';
import { nativeBridge as bridge } from '../scripts/native-bridge.mjs';

const web = new URL('../vendor/web/web/', import.meta.url);
const frontend = new URL('../frontend/', import.meta.url);

registerHooks({
  resolve(specifier, context, next) {
    const result = next(specifier, context);
    if (context.parentURL?.startsWith(frontend.href)) return result;
    for (const [shared, native] of Object.entries(bridge)) {
      if (result.url === new URL(shared, web).href) return { ...result, url: new URL(native, frontend).href };
    }
    return result;
  },
});
