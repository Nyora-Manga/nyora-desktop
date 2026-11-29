// The desktop's implementation of nyora-web's web/core/platform.js extension points. The frontend
// build resolves every shared import of core/platform.js to this file; it must export the same names.
import { desktopMutation } from './native-services.js';
import { openSourceFilters as openFilterPanel } from './source-filters.js';
import { createLibraryResume, importLibraryComics } from './library-presentation.js';

export const platform = {
  id: 'desktop',
  // A failed write also raises the desktop's service-error banner, then rethrows.
  mutate: desktopMutation,
  // The filter & sort panel, with presets kept in the desktop's UI preferences.
  openSourceFilters: openFilterPanel,
  readerVerticalPages: true,
  chapterBranchPicker: true,
  readingRoom: true,
  // Library tools read the native library snapshot, download queue and file import.
  libraryTools: {
    snapshot: () => globalThis.NYORA_SERVICES?.library?.snapshot() || {},
    downloads: () => globalThis.NYORA_SERVICES?.downloads?.list() || [],
    subscribeDownloads(listener) {
      const nativeDownloads = globalThis.NYORA_SERVICES?.downloads;
      const off = nativeDownloads?.subscribe(listener);
      nativeDownloads?.hydrate().catch(() => {});
      return off;
    },
    resume: (ui) => createLibraryResume({ services: globalThis.NYORA_SERVICES?.library, ...ui }),
    importComics: (ui) => importLibraryComics({ files: globalThis.NYORA_SERVICES?.files, ...ui }),
  },
};

export default platform;
