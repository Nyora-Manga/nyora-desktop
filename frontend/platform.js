// The desktop's implementation of nyora-web's web/core/platform.js extension points. The frontend
// build resolves every shared import of core/platform.js to this file; it must export the same names.
import { desktopMutation } from './native-services.js';
import { applyNativeImage } from './native-images.js';
import { sourceVerificationButton } from './source-verification.js';

export const platform = {
  id: 'desktop',
  // A failed write also raises the desktop's service-error banner, then rethrows.
  mutate: desktopMutation,
  // The service-error banner reports a failed write, so screens do not toast it again.
  mutateReportsErrors: true,
  // Settings keeps its wide layout at every window width.
  readingRoom: true,
  appTitle: 'Nyora',
  startRoute: 'library',
  // The website's /manga/ catalogue is not part of the app.
  mangaCatalogue: false,
  // The topbar carries the community links, with a control to hide them.
  discordNav: false,
  copy: {
    preferencesSyncTip: 'Reading data stays on this device until you sign in and sync',
    aiRefineInfo: 'Refine translated pages with OpenAI or Anthropic using the provider’s default endpoint. Custom endpoints are not supported in this desktop app. Leave the API key empty to disable refinement. The key is encrypted on this device and excluded from backups and Cloud Sync.',
    aiEndpointInfo: 'Leave empty for the provider default, or enter any OpenAI-compatible/Anthropic API base (https://, or http://localhost for a local server).',
    noTrackersHint: 'No tracking accounts connected. Connect an available account in Settings → Tracking to sync your progress.',
  },
  // frontend/translation/overlay.js letters translations inside the detected bubble interiors.
  translationBubbleLayout: true,
  // Images load from main-issued media URLs that carry their own capability.
  applyImage: applyNativeImage,
  sourceVerification: sourceVerificationButton,
  // The renderer is cross-origin isolated.
  publicImageCors: true,
  // Native bookmarks carry exact navigation metadata; nothing falls back to a title search.
  exactBookmarks: true,
  // Native favourites keep their own covers.
  favouriteCoverBackfill: false,
  // The native relay admits eight requests. Chromium can concurrently load six same-origin covers,
  // so source discovery leaves those slots free.
  searchConcurrency: 2,
};

export default platform;
