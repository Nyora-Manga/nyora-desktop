// nyora-web's platform.sourceAccess for the desktop: verification status and windows come from
// main, and a resumed source retries its failed native requests and main-issued images. The notice
// and Verify source controls are nyora-web's (web/desktop/source-status.js).
import { nativeImageRetries } from './native-images.js';

// Native request and image failures, which make the notice check access again.
const failures = ['nyora:native-request-failed', 'nyora:native-image-failed'];

export function createVerificationActions(adapter, services, images, reload) {
  async function assertClosed(sourceId) {
    const entries = await adapter.verificationStatus();
    if (entries.some((entry) => entry.sourceId === sourceId && entry.phase === 'verification-opened')) throw new Error('Close the verification window, then retry.');
  }
  async function retryContent(sourceId) {
    try {
      const result = await services.retryContent(sourceId);
      await reload(sourceId, result?.retriedRequests);
      return result;
    } catch (error) {
      if (error.retriedRequests?.length) await reload(sourceId, error.retriedRequests);
      throw error;
    }
  }
  const retryImages = sourceId => images.retrySourceAndWait ? images.retrySourceAndWait(sourceId) : images.retrySource(sourceId);
  return Object.freeze({
    open: (sourceId) => adapter.openVerification(sourceId),
    async retryImages(sourceId) { await assertClosed(sourceId); return retryImages(sourceId); },
    async retryContent(sourceId) {
      await assertClosed(sourceId);
      if (!services.canRetryContent(sourceId)) throw new Error('No failed source request to retry.');
      return retryContent(sourceId);
    },
    async resume(sourceId, manual) {
      await assertClosed(sourceId);
      // Each failed media request remains independent of content recovery. One
      // continued challenge cannot prevent another page/cover from resuming.
      const results = await Promise.allSettled([
        (async () => {
          if (services.canRetryContent(sourceId)) return retryContent(sourceId);
          if (manual) return services.checkSourceAccess(sourceId);
        })(),
        (async () => retryImages(sourceId))(),
      ]);
      const failures = results.filter(result => result.status === 'rejected');
      if (failures.length) throw new Error(failures.map(result => result.reason?.message || result.reason).join('; '));
    },
  });
}

export function createSourceAccess(adapter, services, images = nativeImageRetries) {
  return Object.freeze({
    status: () => adapter.verificationStatus(),
    open: (sourceId) => adapter.openVerification(sourceId),
    resume: (sourceId, manual, reload) => createVerificationActions(adapter, services, images, reload).resume(sourceId, manual),
    subscribe(listener) {
      for (const name of failures) window.addEventListener(name, listener);
      return () => { for (const name of failures) window.removeEventListener(name, listener); };
    },
    sourceName: (sourceId) => services.snapshot().catalog?.find((source) => source.id === sourceId)?.name,
  });
}
