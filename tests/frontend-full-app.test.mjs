import './frontend-shared-modules.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {parse} from 'acorn';
import {createNativeDownloads} from '../frontend/native-downloads.js';
import {createLocalReader,getLocalReader} from '../frontend/native-local-reader.js';
import * as localReader from '../frontend/native-local-reader.js';
import {webRoot} from '../scripts/build-frontend.mjs';
const source=path=>readFile(`${webRoot}/web/${path}`,'utf8');
// The desktop's device storage module, bound to a stand-in for the frozen native services.
async function nativeDeviceStorage(nativeServices){
  const text=(await readFile(new URL('../frontend/native-device-storage.js',import.meta.url),'utf8')).replace(/^import .*\n/m,'').replace(/^export /gm,'');
  return Function('nativeServices',`${text}\nreturn {readLocal,writeLocal,removeLocal};`)(nativeServices);
}
test('offline reader uses durable book identity and rehydrates fresh media and saved page after renderer restart',async()=>{
  globalThis.location={origin:'http://127.0.0.1:31337'};
  const id='00000000-0000-4000-8000-000000000001',book={id,title:'Offline',state:{page:1},pages:[{url:`${location.origin}/local-media/${id}/0?cap=current`},{url:`${location.origin}/local-media/${id}/1?cap=current`}]};
  const route=createLocalReader({...book,state:book.state});assert.equal(route.local,id);getLocalReader(id).dispose();assert.equal(getLocalReader(id),null);
  await localReader.restoreLocalReader(id,'local',async requested=>{assert.equal(requested,id);return book;});assert.equal(getLocalReader(id).state.page,1);assert.match(getLocalReader(id).pages[0].url,/cap=current/);
  assert.throws(()=>createLocalReader({...book,pages:[{url:'http://127.0.0.1:8788/local/image?file=x'}]}),/issued by this app/);
});
test('incognito and oversized queries do not persist recent searches or interrupt the actual search',async()=>{
  const result=await source('screens/search.js');
  const a=result.indexOf('function getRecent('),b=result.indexOf('// ---- relevance',a);assert(a>0&&b>a);
  let incognito=true,writes=[];const prefs={searchRecent:['old query'],searchLanguage:'en'};
  const services={uiPreferences:()=>structuredClone(prefs),saveUiPreferences:async patch=>{writes.push(patch);Object.assign(prefs,patch);return structuredClone(prefs);}};
  const device=await nativeDeviceStorage(services);
  const {pushRecent:push,clearRecent,getRecent}=Function('readLocal','writeLocal','removeLocal','store','RECENT_KEY','RECENT_MAX',`${result.slice(a,b)} return {pushRecent,clearRecent,getRecent};`)(device.readLocal,device.writeLocal,device.removeLocal,{get:()=>({incognito})},'nyora.search.recent',10);
  await push('private query');assert.deepEqual(writes,[]);incognito=false;await push('x'.repeat(201));assert.deepEqual(writes,[]);
  await push(' normal query ');assert.deepEqual(writes,[{searchRecent:['normal query','old query']}]);assert.deepEqual(getRecent(),['normal query','old query']);
  await clearRecent();assert.deepEqual(writes.at(-1),{searchRecent:[]});
  assert.equal(device.readLocal('nyora.search.lang'),'en');await device.writeLocal('nyora.search.lang','ja');assert.deepEqual(writes.at(-1),{searchLanguage:'ja'});
  assert.equal(device.writeLocal('nyora.explore.last','data:X'),undefined);assert.equal(device.readLocal('nyora.explore.last'),'data:X');assert.equal(writes.length,3,'other keys stay in the session');
});
test('reader preference rejection propagates to Done action rather than claiming the uncommitted colour save finished',async()=>{
  const result=await source('screens/reader.js');
  const a=result.indexOf('  async function savePrefs()'),b=result.indexOf('  // Page lists this visit',a);assert(a>0&&b>a);
  const save=Function('library','platform',`const st={manga:{id:'exact-native-id'},grade:{brightness:0,contrast:1,saturation:1,invert:0.5,palette:''}},local=null; const mode='PAGED',fit='WIDTH',preloadChapters=1,webtoonWidth=70,autoLevel=2,translateTo='en',translateFrom='auto'; ${result.slice(a,b)} return savePrefs;`)({saveMangaPrefs:async()=>{throw new Error('Device write failed');}},{mutate:fn=>fn()});
  await assert.rejects(save(),/Device write failed/);
});
test('local reader preferences are acknowledged durably before changing confirmed state, and failure retains prior adjustments',async()=>{
  const result=await source('screens/reader.js');
  const a=result.indexOf('  async function savePrefs()'),b=result.indexOf('  // Page lists this visit',a);assert(a>0&&b>a);
  const previous={invert:0.25},local={state:{prefs:previous},savePreferences:async()=>{throw new Error('Offline preferences could not be saved');}};
  const save=Function('local','platform',`const st={manga:{id:'local:00000000-0000-4000-8000-000000000001'},grade:{brightness:0,contrast:1,saturation:1,invert:0.5,palette:''}}; const mode='PAGED',fit='WIDTH',preloadChapters=1,webtoonWidth=70,autoLevel=2,translateTo='en',translateFrom='auto'; ${result.slice(a,b)} return savePrefs;`)(local,{mutate:fn=>fn()});
  await assert.rejects(save(),/Offline preferences could not be saved/);assert.equal(local.state.prefs,previous);
  let release;local.savePreferences=prefs=>new Promise(resolve=>{assert.equal(prefs.invert,0.5);release=resolve;});
  const pending=save();assert.equal(local.state.prefs,previous);release();await pending;assert.equal(local.state.prefs.invert,0.5);
});
test('download cache exposes only confirmed durable jobs, survives failed mutation and hydrates after restart',async()=>{
  let saved={entries:[],settings:{format:'CBZ'}},reject=false;const calls=[];
  const request=async(operation,params)=>{calls.push([operation,params]);if(operation==='downloads.snapshot')return structuredClone(saved);if(reject)throw new Error('Disk full');saved.entries.push({id:'committed',sourceId:'data:ATSUMOE',chapterUrl:'opaque',status:'QUEUED'});return {added:1,requeued:0,skipped:0};};
  const downloads=createNativeDownloads(request);await downloads.hydrate();reject=true;
  await assert.rejects(downloads.enqueue([{sourceId:'data:ATSUMOE',chapterUrl:'opaque'}]),/Disk full/);assert.deepEqual(downloads.list(),[]);
  reject=false;await downloads.enqueue([{sourceId:'data:ATSUMOE',chapterUrl:'opaque'}]);assert.equal(downloads.statusOf('data:ATSUMOE','opaque').id,'committed');
  const restart=createNativeDownloads(request);await restart.hydrate();assert.deepEqual(restart.list(),downloads.list());assert(calls.some(([op,p])=>op==='downloads.enqueue'&&Array.isArray(p.descriptors)));
});
test('full desktop overlays restore downloads, durable read marks/search and safe offline reader without browser storage',async()=>{
  for(const file of ['screens/details.js','screens/downloads.js','screens/search.js']){
    const result=await source(file);parse(result,{ecmaVersion:'latest',sourceType:'module'});
    assert(!/unavailable in this desktop preview|Downloads unavailable|localStorage/.test(result),file);
    if(file==='screens/details.js'){assert.match(result,/library\.readMarks\(mangaId\)/);assert.match(result,/await .*saveReadMarks/);}
    if(file==='screens/downloads.js')assert.match(result,/await downloads\.open\(job.id\)/);
    if(file==='screens/search.js')assert.match(result,/from '\.\.\/core\/device-storage\.js'/);
  }
});
test('consumer settings offer native download controls, cloud account and website sessions without prototype dead ends',async()=>{
  // nyora-web's Settings sections, which take the desktop's runtime, backups and limits from its platform.
  const result=await source('screens/settings-sections.js');
  parse(result,{ecmaVersion:'latest',sourceType:'module'});assert(!/desktop prototype|Prototype data|Downloads unavailable|Tracking unavailable/.test(result));
  assert.match(result,/Merge and sync/);assert.match(result,/if \(platform\.runtime\) appendRuntime\(section, platform\.runtime\);/);assert.match(result,/mountRuntimePanel\(runtime, section\)/);assert.match(result,/downloads\.saveSettings/);
  assert.match(result,/if \(t\.auth === 'access-token'\) return trackerTokenRow\(t, refresh\);/);
  assert(!/NYORA WEB 2\.0|reader for the browser/.test(result));
  const {platform:host}=await import('../frontend/platform.js');
  for(const name of ['status','openVerification','resetSourceSession','openBackupFolder','sources'])assert.equal(typeof host.runtime[name],'function',name);
  assert.equal(host.capabilities.browserStorage,false,'browser storage rows stay out of desktop Settings');
  assert.deepEqual(host.downloadLimits,{maxConcurrent:4,imageConcurrency:4,retries:3});
  assert.equal(host.backup,(await import('../frontend/native-backup.js')).nativeBackup);
  const details=await source('screens/details.js');
  assert.match(details,/platform\.copy\.noTrackersHint \|\|/);
  const {platform}=await import('../frontend/platform.js');
  assert.match(platform.copy.noTrackersHint,/Connect an available account in Settings/);
});
