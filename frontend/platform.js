// The desktop's implementation of nyora-web's web/core/platform.js extension points. The frontend
// build resolves every shared import of core/platform.js to this file; it must export the same names.
import { desktopMutation } from './native-services.js';
import { openSourceFilters as openFilterPanel } from './source-filters.js';

export const platform = {
  id: 'desktop',
  // A failed write also raises the desktop's service-error banner, then rethrows.
  mutate: desktopMutation,
  // The filter & sort panel, with presets kept in the desktop's UI preferences.
  openSourceFilters: openFilterPanel,
  readerVerticalPages: true,
  chapterBranchPicker: true,
  readingRoom: true,
};

export default platform;
