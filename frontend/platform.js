// The desktop's implementation of nyora-web's web/core/platform.js extension points. The frontend
// build resolves every shared import of core/platform.js to this file; it must export the same names.
import { desktopMutation } from './native-services.js';

export const platform = {
  id: 'desktop',
  // A failed write also raises the desktop's service-error banner, then rethrows.
  mutate: desktopMutation,
};

export default platform;
