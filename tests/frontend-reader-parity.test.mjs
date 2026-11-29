import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
// Branch navigation, slide location, the vertical pages mode and the branch picker are nyora-web's,
// shipped to every host; the desktop adds only its own reader styles.
const branches = await import('../vendor/web/web/desktop/reader-parity.js').catch(()=>({}));
const slides = await import('../vendor/web/web/desktop/reader-parity.js').catch(()=>({}));
test('chapter navigation stays in the selected translation branch, including unnamed branches',()=>{
  const chapters=[{url:'/a1',branch:'A'},{url:'/b1',branch:'B'},{url:'/a2',branch:'A'},{url:'/none',branch:null}];
  assert.deepEqual(branches.chaptersForBranch(chapters,'/a1'),[chapters[0],chapters[2]]);
  assert.deepEqual(branches.chaptersForBranch(chapters,'/none'),[chapters[3]]);
  assert.deepEqual(branches.chaptersForBranch(chapters,'/missing'),chapters);
});
test('vertical paging locates the visible slide by its vertical centre',()=>{
  const list=[{left:0,top:-800,width:600,height:800},{left:0,top:0,width:600,height:800},{left:0,top:800,width:600,height:800}];
  assert.equal(slides.nearestSlide({left:0,top:0,width:600,height:800},list,true),1);
  assert.equal(slides.nearestSlide({left:0,top:0,width:600,height:800},[{left:-600,top:0,width:600,height:800},list[1]],false),1);
});
test('the shared screens offer vertical pages and the chapter branch picker the desktop styles',async()=>{
  const platform=await readFile(new URL('../frontend/platform.js',import.meta.url),'utf8');
  assert.doesNotMatch(platform,/readerVerticalPages|chapterBranchPicker/);
  const web=new URL('../vendor/web/web/',import.meta.url);
  const reader=await readFile(new URL('screens/reader.js',web),'utf8'),details=await readFile(new URL('screens/details.js',web),'utf8'),settings=await readFile(new URL('screens/settings.js',web),'utf8');
  assert.match(reader,/\['WEBTOON', 'PAGED', 'PAGED_RTL', 'VERTICAL'\]\.includes\(p\.readerMode\)/);
  assert.match(reader,/'reader-paged-track' \+ \(mode === 'VERTICAL' \? ' vertical' : ''\)/);
  assert.match(reader,/'reader-paged' \+ \(mode === 'VERTICAL' \? ' vertical' : ''\)/);
  assert.match(settings,/\{ value: 'VERTICAL', label: 'Vertical pages' \}/);
  assert.match(details,/el\('div', \{ class: 'd2-toolbar-r' \}, branchSelect, markAllBtn, filterBtn, sortBtn\)/);
  const css=await readFile(new URL('../frontend/reader-parity.css',import.meta.url),'utf8');
  for(const selector of ['.reader-paged-track.vertical','.reader-paged.vertical .reader-zone.left','.chapter-branch-select[hidden]'])assert(css.includes(selector),selector);
});
