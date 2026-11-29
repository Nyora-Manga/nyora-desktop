// The desktop's Settings sections, in place of nyora-web's screens/settings-sections.js: native
// download controls, tracking tokens, background tasks and runtime status, the Cloud Sync account,
// portable .nyorabk backups and the desktop About page. nyora-web names and orders the sections.
import { el, btn, toast, menuSelect, stepper, m3Switch } from 'nyora-shared-ui';
import { store, router } from 'nyora-shared-store';
import { field, settingRow } from 'nyora-shared-settings-ui';
import { downloads } from './native-downloads.js';
import tracking from './native-tracking.js';
import sync from './native-sync.js';
import { buildNativeAbout } from './native-about.js';
import { mountRuntimePanel } from './runtime-panel.js';
import { nativeBackup } from './native-backup.js';

export const sections = {
  downloads: { sub: 'Format, concurrency and offline storage', build: buildDownloads },
  sync: { sub: 'Account and library sync', build: buildSync },
  tracking: { sub: 'AniList, MyAnimeList and MangaBaka', build: buildTracking },
  backup: { sub: 'Portable backup and local data', build: buildBackupData },
  advanced: { sub: 'Storage, caches and servers', build: buildAdvanced },
  about: { sub: 'Version, links and credits', build: buildAbout },
};

function buildDownloads() {
    const section=el('section',{class:'settings-section'},el('h2',null,'Downloads'),el('p',{class:'hint'},'Chapters are saved offline on this device. Export a finished chapter from Downloads to choose where to save its CBZ or ZIP file.'));
    const settings=downloads.getSettings();
    section.append(settingRow('Export format',null,menuSelect([{label:'CBZ',value:'CBZ'},{label:'ZIP',value:'ZIP'}],settings.format,async format=>{await downloads.saveSettings({format});toast('Export format saved');})));
    for(const [key,name,min,max] of [['maxConcurrent','Concurrent chapters',1,4],['imageConcurrency','Concurrent page images',1,4],['retries','Image retry attempts',0,3]])section.append(settingRow(name,null,stepper({value:settings[key],min,max,onChange:async value=>{await downloads.saveSettings({[key]:value});}})));
    if(downloads.error()) section.append(el('p',{role:'status'},downloads.error()));
    section.append(btn('Open downloads',{onClick:()=>router.navigate('downloads')}));return section;
  }

function buildBackupData() {
    const status = el('p', { role: 'status' }, nativeBackup.available ? 'Portable native backup uses .nyorabk files. Import previews the contents and merges after confirmation in the native dialog.' : 'Native portable backup is unavailable in this runtime.');
    const exportButton = btn('Create backup', { onClick: () => run(() => nativeBackup.export()) });
    const importButton = btn('Restore backup', { onClick: () => run(() => nativeBackup.import()) });
    const replaceButton = btn('Replace library from backup', { variant:'ghost', onClick: () => run(() => nativeBackup.import('replace')) });
    const reloadButton = btn('Reload native data', { onClick: () => run(async () => { await nativeBackup.reload(); return { status: 'reloaded' }; }) });
    function update() { exportButton.disabled = importButton.disabled = replaceButton.disabled = !nativeBackup.available || !nativeBackup.cacheStatus().writeAvailable; }
    async function run(action) {
      exportButton.disabled = importButton.disabled = replaceButton.disabled = reloadButton.disabled = true;
      status.textContent = 'Waiting for the native backup dialog…';
      try { const result = await action(); status.textContent = result.status === 'cancelled' ? 'Backup cancelled.' : result.status === 'saved' ? 'Native backup saved.' : result.status === 'completed' ? 'Native backup restored and data reloaded.' : 'Native data reloaded.'; }
      catch (error) { status.textContent = String(error.message || error); }
      finally { reloadButton.disabled = false; update(); }
    }
    update();
    return el('section', { class: 'settings-section' }, el('h2', null, 'Portable backup'), status, el('p', { class: 'hint' }, 'Export a portable .nyorabk backup of your library. Choose Merge to combine data, or Replace to restore the portable library after reviewing the deletion counts. Website sessions, account credentials and offline files are kept separately.'), exportButton, importButton, replaceButton, reloadButton);
  }

function buildSync() {
    const section=el('section',{class:'settings-section desktop-sync'}),status=el('p',{class:'desktop-sync-status',role:'status'});
    async function run(action){for(const button of section.querySelectorAll('button'))button.disabled=true;status.textContent='Working…';try{await action();await draw();}catch(error){status.textContent=error.message;for(const button of section.querySelectorAll('button'))button.disabled=false;}}
    async function draw(){const account=await sync.refreshStatus();section.replaceChildren(el('p',{class:'desktop-sync-intro'},account.isAuthenticated?'Merge your library with your account whenever you choose.':'Sign in to sync your library across devices.'),status);status.textContent='';
      const note=el('p',{class:'desktop-sync-note'},'Sync runs manually unless its background schedule is enabled in Advanced. Offline files and website sessions stay on this device.');
      if(account.isAuthenticated){section.append(el('p',{class:'desktop-sync-account'},'Signed in as '+account.email),el('div',{class:'desktop-sync-actions'},btn('Merge and sync',{variant:'accent',onClick:()=>run(async()=>{await sync.syncNow();toast('Library synced');})}),btn('Sign out',{variant:'ghost',onClick:()=>run(()=>sync.signOut())})),note);return;}
      const email=el('input',{class:'input',type:'email',autocomplete:'email',placeholder:'Email','aria-label':'Email',required:true}),password=el('input',{class:'input',type:'password',autocomplete:'current-password',placeholder:'Password','aria-label':'Password',required:true});
      const form=el('form',{class:'desktop-sync-form'},field('Email',email),field('Password',password),el('div',{class:'desktop-sync-actions'},btn('Sign in',{type:'submit',variant:'accent'}),btn('Create account',{variant:'ghost',onClick:()=>{if(form.reportValidity())run(async()=>{try{await sync.register(email.value.trim(),password.value);}finally{password.value='';}});}})));
      form.addEventListener('submit',event=>{event.preventDefault();run(async()=>{try{await sync.signIn(email.value.trim(),password.value);}finally{password.value='';}});});section.append(form,note);
    }
    draw().catch(error=>{status.textContent=error.message;section.append(status);});return section;
  }

function buildAdvanced() {
    const section=el('section',{class:'settings-section'},el('h2',null,'Desktop'),el('p',{class:'hint'},'Your library, offline books and website sessions stay on this device. Cloud Sync runs manually unless you enable its background schedule below.'));
    section.append(el('h3',null,'Background tasks'),el('p',{class:'hint'},'Runs while Nyora is open. All tasks are off by default. Automatic backups keep the latest 7 copies on this device.'));
    const config=store.get().automation||{};
    for(const [key,label,options] of [
      ['updates','Check for new chapters',[[0,'Off'],[60,'Every hour'],[360,'Every 6 hours'],[720,'Every 12 hours'],[1440,'Daily']]],
      ['sync','Cloud sync',[[0,'Off'],[15,'Every 15 minutes'],[30,'Every 30 minutes'],[60,'Every hour']]],
      ['backup','Local backup',[[0,'Off'],[1440,'Daily'],[10080,'Weekly']]],
    ]) {
      const select=el('select',{class:'input','aria-label':label,onChange:async event=>{
        await store.set({automation:{...(store.get().automation||{}),[key]:Number(event.target.value)}});
      }},...options.map(([value,text])=>el('option',{value:String(value)},text)));
      select.value=String(config[key]||0);section.append(field(label,select));
    }
    section.append(btn('Open automatic backups',{variant:'ghost',onClick:async()=>{try{await globalThis.nyoraDesktop.openBackupFolder();}catch(error){toast(error.message);}}}));
    const status=el('p',{class:'hint',role:'status'},'Checking background tasks…');section.append(status);
    globalThis.nyoraDesktop.runtimeStatus().then(runtime=>{status.textContent=Object.entries(runtime.automation||{}).map(([name,value])=>name+': '+value.result+' · '+new Date(value.at).toLocaleString()).join(' · ')||'No background tasks have run yet.';}).catch(()=>{status.textContent='Background status unavailable.';});
    mountRuntimePanel(NYORA_DESKTOP,section);return section;
  }

function buildAbout() { return buildNativeAbout(); }

function buildTracking() {
    const section=el('section',{class:'settings-section'},el('h2',null,'Tracking'));
    function refresh(){section.replaceChildren(el('h2',null,'Tracking'));for(const tracker of tracking.TRACKERS){
      const capability=tracking.capability(tracker.slug);
      if(!capability.available){section.append(settingRow(tracker.name,capability.reason || 'Sign-in is not configured for this service.',null));continue;}
      section.append(trackerRow(tracker,refresh));
    }}
    tracking.refresh().then(refresh).catch(error=>section.append(el('p',{role:'status'},error.message)));return section;
  }
  function trackerRow(t,refresh) {
    if(tracking.isConnected(t.slug))return settingRow(t.name,'Connected',el('div',{class:'desktop-runtime-actions'},m3Switch(tracking.isEnabled(t.slug),async on=>{await tracking.setEnabled(t.slug,on);}),btn('Disconnect',{variant:'ghost',onClick:async()=>{await tracking.disconnect(t.slug);refresh();}})));
    const token=el('input',{class:'input',type:'password',autocomplete:'off',placeholder:'AniList access token'});const connect=btn('Connect',{onClick:async()=>{connect.disabled=true;try{await tracking.connect(t.slug,{token:token.value.trim()});refresh();}catch(error){toast(error.message);connect.disabled=false;}finally{token.value='';}}});return el('div',{class:'settings-section'},el('h3',null,t.name),el('p',{class:'hint'},'Paste your personal access token. Nyora encrypts it on this device; it is never included in backups or sent to Cloud Sync.'),field('Access token',token),connect);
  }
