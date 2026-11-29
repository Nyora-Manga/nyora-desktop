// The desktop's web/desktop/browser-services.js: the shared Library screen reads the native
// library snapshot and imports comics through the native file picker, never browser storage.
import { nativeServices } from './native-services.js';
import { files } from './native-files.js';

export const browserLibrary = { snapshot: () => nativeServices.snapshot() };
export const browserFiles = files;
export const browserPreferences = nativeServices;
