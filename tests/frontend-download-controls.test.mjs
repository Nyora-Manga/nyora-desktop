import test from 'node:test';
import assert from 'node:assert/strict';
import {createNativeDownloads} from '../frontend/native-downloads.js';

test('download controls keep last confirmed pause state on rejection and refresh successful mutations',async()=>{
  let saved={entries:[],settings:{format:'CBZ'},queuePaused:false},reject=false;
  const request=async(operation)=>{
    if(operation==='downloads.snapshot')return structuredClone(saved);
    if(reject)throw new Error('Disk full');
    if(operation==='downloads.pause')saved.queuePaused=true;
    else if(operation==='downloads.resume')saved.queuePaused=false;
    else throw new Error('Unexpected operation');
    return {queuePaused:saved.queuePaused};
  };
  const downloads=createNativeDownloads(request);await downloads.hydrate();assert.equal(downloads.queuePaused(),false);
  reject=true;await assert.rejects(downloads.pause(),/Disk full/);assert.equal(downloads.queuePaused(),false);
  reject=false;await downloads.pause();assert.equal(downloads.queuePaused(),true);await downloads.resume();assert.equal(downloads.queuePaused(),false);
});
test('batch retry reports verification wait separately and publishes only refreshed queued jobs',async()=>{
  let saved={entries:[{id:'ordinary',status:'FAILED',errorCode:'DOWNLOAD_FAILED'},{id:'cf',status:'FAILED',errorCode:'SOURCE_VERIFICATION_REQUIRED'},{id:'cancelled',status:'CANCELLED'}],settings:{format:'CBZ'},queuePaused:true};
  const downloads=createNativeDownloads(async(operation)=>{
    if(operation==='downloads.snapshot')return structuredClone(saved);
    assert.equal(operation,'downloads.retryFailed');saved.entries[0].status='QUEUED';return {requeued:1,verificationRequired:1};
  });await downloads.hydrate();assert.deepEqual(await downloads.retryFailed(),{requeued:1,verificationRequired:1});
  assert.equal(downloads.queuePaused(),true);assert.deepEqual(downloads.list().map(job=>job.status),['QUEUED','FAILED','CANCELLED']);
});

test('native export receipts report saved or cancelled without inventing success',async()=>{
  let receipt={exported:true};
  const downloads=createNativeDownloads(async(operation)=>{assert(['downloads.export','downloads.exportBundle'].includes(operation));return receipt;});
  assert.deepEqual(await downloads.saveToDevice('exact-id'),{ok:true,status:'saved',count:1});
  assert.deepEqual(await downloads.saveBundle(['one','two']),{ok:true,status:'saved',count:2});
  receipt={cancelled:true};assert.deepEqual(await downloads.saveToDevice('exact-id'),{ok:false,status:'cancelled',count:0});
  receipt={};await assert.rejects(downloads.saveToDevice('exact-id'),/Export result could not be confirmed/);
});

test('shared queue controls reach the native engine through the desktop platform mutation hook',async()=>{
  // frontend/platform.js imports bundle-only aliases, so check its binding and run the bound function.
  const {readFile}=await import('node:fs/promises');
  const platformSource=await readFile(new URL('../frontend/platform.js',import.meta.url),'utf8');
  assert.match(platformSource,/^import \{ desktopMutation \} from '\.\/native-services\.js';$/m);
  assert.match(platformSource,/^ {2}mutate: desktopMutation,$/m);
  const {desktopMutation}=await import('../frontend/native-services.js');
  const events=[],previous=globalThis.dispatchEvent;
  globalThis.dispatchEvent=event=>events.push(event.detail);
  try {
    assert.equal(await desktopMutation(async()=>'ok'),'ok');
    await assert.rejects(desktopMutation(async()=>{throw new Error('Disk full');}),/Disk full/);
  } finally { globalThis.dispatchEvent=previous; }
  assert.deepEqual(events,['Disk full']);
});

test('the shipped downloads screen keeps queue controls, held rows and focus identity after the native transforms',async()=>{
  const {readFile}=await import('node:fs/promises');
  const {webRoot}=await import('../scripts/build-frontend.mjs');
  const {overlayNativeMisc}=await import('../scripts/native-service-overlay.mjs');
  const {awaitNativeMutations}=await import('../scripts/native-mutation-overlay.mjs');
  const {overlayReadingRoom}=await import('../scripts/reading-room-overlay.mjs');
  const key='screens/downloads.js';
  const shared=await readFile(`${webRoot}/web/${key}`,'utf8');
  const source=overlayReadingRoom(awaitNativeMutations(overlayNativeMisc(key,shared),key).source,key);
  assert.match(source,/import \{ platform \} from '\.\.\/core\/platform\.js';/);
  assert.match(source,/if \(typeof downloads\.queuePaused === 'function'\) \{ paintControlledQueue\(view, host\); return; \}/);
  const start=source.indexOf('function paintControlledQueue(view, host) {'),end=source.indexOf('\nfunction downloadRow(view, job) {',start);
  assert(start>0&&end>start);
  const controlled=source.slice(start,end);
  // platform.mutate (desktopMutation) is the only wrapper: the build must not wrap queue operations again.
  assert.doesNotMatch(controlled,/desktopMutation/);
  assert.match(controlled,/await platform\.mutate\(operation\)/);
  assert.match(controlled,/async \(\) => await downloads\.cancelAll\(\)/);
  for(const label of ["'Resume queue' : 'Pause queue'","'Retry loading downloads'","'Queued · paused' : 'Queued'","job.errorCode !== 'SOURCE_VERIFICATION_REQUIRED'"])assert(controlled.includes(label),label);
  assert.match(source,/const held = status === 'QUEUED' && downloads\.queuePaused\?\.\(\);/);
  assert.match(source,/class: held \? 'progress queue-held' : determinate \? 'progress' : 'progress indeterminate'/);
  assert.match(source,/downloads\.queuePaused\?\.\(\) \? 'Queued · paused' : 'Queued'/);
  assert.match(source,/\{ class: 'row-item', 'data-download-id': job\.id \}/);
});
