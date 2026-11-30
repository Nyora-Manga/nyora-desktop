// The desktop's implementation of nyora-web's web/core/platform.js extension points. The frontend
// build resolves every shared import of core/platform.js to this file; it must export the same names.
// Everything here connects nyora-web's screens to the native bridge; the screens themselves are the
// web's.
import { nativeServices, desktopMutation } from './native-services.js';
import { applyNativeImage } from './native-images.js';
import { createDesktopAdapter } from './adapter.js';
import { createSourceAccess } from './native-source-access.js';
import { nativeBackup } from './native-backup.js';
import { files } from './native-files.js';
import sync from './native-sync.js';
import downloads from './native-downloads.js';
import tracking from './native-tracking.js';

const bridge = globalThis.nyoraDesktop;
const adapter = createDesktopAdapter(bridge);
const version = typeof __NYORA_APP_VERSION__ === 'string' ? __NYORA_APP_VERSION__ : 'unknown';

export const platform = {
  id: 'desktop',
  // The desktop installs, updates and stores itself: no browser welcome, changelog, PWA, storage
  // migrations or background sync, and its window keeps the desktop shell at every width.
  capabilities: {
    welcome: false,
    changelog: false,
    pwa: false,
    migrations: false,
    autoSync: false,
    responsiveShell: false,
    browserStorage: false,
  },
  // The native boundary exists, and the library, downloads and tracking accounts are read, before
  // any shared module evaluates: the store and library read the native snapshot as they load.
  async boot() {
    if (!globalThis.NYORA_DESKTOP) {
      Object.defineProperty(globalThis, 'NYORA_DESKTOP', { value: adapter, writable: false });
      Object.defineProperty(globalThis, 'NYORA_SERVICES', { value: Object.freeze({ library: nativeServices, sources: nativeServices, downloads, tracking, files, backup: nativeBackup, sync }) });
    }
    // Desktop services use only the native preload boundary.
    globalThis.NYORA_SYNC_URL = '';
    document.documentElement.dataset.nyoraPlatform = 'desktop';
    await nativeServices.hydrate();
    await downloads.hydrate().catch(() => {});
    await tracking.refresh().catch(() => {});
  },
  started({ router, toast }) {
    const off = bridge?.onNativeDataChanged?.(() => {
      void nativeServices.hydrate().catch((error) => toast('Background update finished, but the library needs reloading: ' + error.message));
    });
    window.addEventListener('pagehide', () => off?.(), { once: true });
    const reload = () => { const route = router.current(); router.navigate(route.name, route.params); };
    // A failed write raised the service-error banner; the screen re-renders from native state.
    window.addEventListener('nyora:service-error', (event) => { toast(event.detail); reload(); });
    // Errors from shared controls are displayed even if their event plumbing doesn't consume an
    // async callback's rejected Promise.
    window.addEventListener('unhandledrejection', (event) => { toast(String(event.reason?.message || event.reason)); });
    window.addEventListener('error', (event) => { if (event.error) toast(String(event.error.message || event.error)); });
  },
  // The application menu sends routes and palette commands.
  menu: {
    onNavigate: (listener) => bridge?.onNavigate?.(listener),
    onCommand: (listener) => bridge?.onCommand?.(listener),
  },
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
  // Discord is in Settings → About, not the sidebar.
  discordNav: false,
  copy: {
    preferencesSyncTip: 'Reading data stays on this device until you sign in and sync',
    aiRefineInfo: 'Refine translated pages with OpenAI or Anthropic using the provider’s default endpoint. Custom endpoints are not supported in this desktop app. Leave the API key empty to disable refinement. The key is encrypted on this device and excluded from backups and Cloud Sync.',
    aiEndpointInfo: 'Leave empty for the provider default, or enter any OpenAI-compatible/Anthropic API base (https://, or http://localhost for a local server).',
    noTrackersHint: 'No tracking accounts connected. Connect an available account in Settings → Tracking to sync your progress.',
    storagePlace: 'this device',
    syncSub: 'Account and library sync',
    syncNote: 'Sync runs manually unless its background schedule is enabled in Advanced. Offline files and website sessions stay on this device.',
    backupSub: 'Portable backup and local data',
    aboutEdition: `Version ${version}`,
    aboutSummary: 'A desktop manga reader with a personal library and offline reading.',
    linkHint: 'opens in your browser',
    bootFailure: 'Native data unavailable',
    bootRetry: 'Retry native connection',
  },
  // The translation worker also returns bubble interiors, which nyora-web's overlay letters into.
  translationBubbleLayout: true,
  // Images load from main-issued media URLs that carry their own capability.
  applyImage: applyNativeImage,
  // Main opens each source's website in its own window and retries what failed once it is closed.
  sourceAccess: createSourceAccess(adapter, nativeServices),
  // Settings → Advanced: background tasks, website sessions and the runtime identity.
  runtime: {
    status: () => adapter.runtimeStatus(),
    openVerification: (sourceId) => adapter.openVerification(sourceId),
    resetSourceSession: (sourceId) => adapter.resetSourceSession(sourceId),
    openBackupFolder: () => bridge.openBackupFolder(),
    sources: () => nativeServices.snapshot().catalog || [],
  },
  // Portable .nyorabk backups through native dialogs.
  backup: nativeBackup,
  // Offline books main keeps, with their reading position.
  localFiles: files,
  // The native download queue's limits.
  downloadLimits: { maxConcurrent: 4, imageConcurrency: 4, retries: 3 },
  projectUrl: 'https://github.com/Nyora-Manga',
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
