import './frontend-shared-modules.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { createImageRetries } from '../frontend/native-images.js';
import { createVerificationActions, createSourceAccess } from '../frontend/native-source-access.js';

const origin = 'http://127.0.0.1:31420';
function media(sourceId, name) {
  const query = new URLSearchParams({ u: `https://cdn.example.org/${name}.png?a=one&b=two`, sourceId, cap: 'signed-media-capability', h: 'Referer:https://source.example.org/chapter', _r: '123' });
  return `${origin}/helper-image?${query}`;
}

test('explicit image retry only replays failed issued media for the exact selected source', () => {
  const registry = createImageRetries({ origin: () => origin, now: () => 1000 });
  const requests = [];
  const firstUrl = media('data:ATSUMOE', 'failed-page');
  const token = registry.failed(firstUrl, (url) => requests.push(url));
  const success = registry.failed(media('data:ATSUMOE', 'loaded-cover'), () => assert.fail('successful image replayed'));
  registry.loaded(success);
  registry.failed(media('data:OTHER', 'failed-other'), () => assert.fail('another source replayed'));
  assert.equal(registry.failed('https://cdn.example.org/public.png', () => assert.fail()), null);
  assert.equal(registry.failed(`${origin}/helper-image?u=x&sourceId=data:ATSUMOE`, () => assert.fail()), null);
  assert.equal(requests.length, 0, 'registering/polling never fetches');
  assert.equal(registry.retrySource('data:atsumoe'), 0, 'source case is significant');
  assert.equal(registry.retrySource('data:ATSUMOE'), 1);
  assert.equal(registry.retrySource('data:ATSUMOE'), 1);
  const before = new URL(firstUrl);
  for (const request of requests) {
    const after = new URL(request);
    assert.equal(after.origin, origin);
    assert.equal(after.pathname, '/helper-image');
    assert.equal(after.searchParams.getAll('_r').length, 1);
    for (const key of ['u', 'sourceId', 'cap', 'h']) assert.deepEqual(after.searchParams.getAll(key), before.searchParams.getAll(key));
  }
  assert.notEqual(new URL(requests[0]).searchParams.get('_r'), new URL(requests[1]).searchParams.get('_r'));
  registry.loaded(token);
  assert.equal(registry.retrySource('data:ATSUMOE'), 0);
  assert(registry.has('data:OTHER'));
});

test('verification actions do not retry while open, never infer solved from close, and image retry cannot reload or mutate', async () => {
  let phase = 'verification-opened';
  const calls = [];
  const adapter = { verificationStatus: async () => [{ sourceId: 'data:ATSUMOE', phase }], openVerification: async (...args) => calls.push(['open', ...args]) };
  const services = { canRetryContent: (id) => id === 'data:ATSUMOE', retryContent: async (id) => calls.push(['read', id]) };
  const images = { retrySource: (id) => { calls.push(['images', id]); return 2; } };
  const actions = createVerificationActions(adapter, services, images, () => calls.push(['reload']));
  await assert.rejects(actions.retryImages('data:ATSUMOE'), /Close the verification window/);
  await assert.rejects(actions.retryContent('data:ATSUMOE'), /Close the verification window/);
  assert.deepEqual(calls, []);
  await actions.open('data:ATSUMOE');
  assert.deepEqual(calls, [['open', 'data:ATSUMOE']], 'main chooses URL');
  phase = 'retry-required';
  assert.equal(await actions.retryImages('data:ATSUMOE'), 2);
  assert.equal(phase, 'retry-required', 'closed/retried is not solved');
  assert.deepEqual(calls.slice(1), [['images', 'data:ATSUMOE']]);
  await assert.rejects(actions.retryContent('data:OTHER'), /No failed source request/);
  await actions.retryContent('data:ATSUMOE');
  assert.deepEqual(calls.slice(2), [['read', 'data:ATSUMOE'], ['reload']]);
});

test('resume independently awaits failed media despite partial read failure and reloads only successful exact operations', async () => {
  const calls = [];
  const retriedRequests = [{ operation: 'content.details', params: { id: 'data:ATSUMOE', url: 'opaque-title' } }];
  const services = { canRetryContent: () => true, retryContent: async () => { throw Object.assign(new Error('Still blocked'), { retriedRequests }); } };
  const actions = createVerificationActions({ verificationStatus: async () => [] }, services, { retrySourceAndWait: async (id) => { calls.push(['media', id]); } }, async (id, operations) => calls.push(['reload', id, operations]));
  assert.equal(typeof actions.resume, 'function');
  await assert.rejects(actions.resume('data:ATSUMOE', false), /Still blocked/);
  assert(calls.some(([name]) => name === 'media'));
  assert.deepEqual(calls.find(([name]) => name === 'reload'), ['reload', 'data:ATSUMOE', retriedRequests]);
});

test('proactive closed website checks access once without a failed request and without blindly reloading a reader', async () => {
  const calls = [];
  const actions = createVerificationActions({ verificationStatus: async () => [] }, { canRetryContent: () => false, checkSourceAccess: async id => calls.push(['check', id]) }, { retrySource: id => calls.push(['media', id]) }, () => assert.fail('blind route reload'));
  assert.equal(typeof actions.resume, 'function');
  await actions.resume('data:ATSUMOE', true);
  assert.deepEqual(calls, [['check', 'data:ATSUMOE'], ['media', 'data:ATSUMOE']]);
});

test('the desktop platform hands nyora-web its native source access', async () => {
  const { platform } = await import('../frontend/platform.js');
  for (const name of ['status', 'open', 'resume', 'subscribe', 'sourceName']) assert.equal(typeof platform.sourceAccess[name], 'function', name);
  const opened = [];
  const access = createSourceAccess({ verificationStatus: async () => [{ sourceId: 'data:A', phase: 'retry-required' }], openVerification: async (id) => opened.push(id) },
    { snapshot: () => ({ catalog: [{ id: 'data:A', name: 'Alpha' }] }), canRetryContent: () => false, checkSourceAccess: async () => {} }, { retrySource: () => 0 });
  assert.deepEqual(await access.status(), [{ sourceId: 'data:A', phase: 'retry-required' }]);
  await access.open('data:A'); assert.deepEqual(opened, ['data:A']);
  assert.equal(access.sourceName('data:A'), 'Alpha');
  const reloads = [];
  await access.resume('data:A', true, (...args) => reloads.push(args));
  assert.deepEqual(reloads, [], 'a proactive check reloads nothing');
});
