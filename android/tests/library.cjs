const test=require('node:test'),assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs'),path=require('node:path');
const lib=vm.createContext({URL});
for(const f of ['../../Player/ui/core.js','../assets/library.js'])vm.runInContext(fs.readFileSync(path.join(__dirname,f),'utf8'),lib);
const q=[{id:'a'},{id:'b'},{id:'c'}];
test('translation keeps the original cues, timing and existing bilingual lyrics',()=>{
 const sheet={source:'test.lrc',text:'[00:01]青い空\n[00:01]파란 하늘\n[00:03]Another day\n[00:05]기다려\n[00:07]また明日\n[00:09]♪'};
 const cues=lib.parseCues(sheet.text),rows=lib.translatableRows(cues);
 assert.deepEqual(Array.from(rows,r=>r.index),[1,3]);
 const output=[{index:1,text:'또 하루'},{index:3,text:'내일 또 만나'}];
 const next=lib.translatedSheet(sheet,rows,output,'test-model');
 assert.equal(next.text,sheet.text);assert.equal(next.chat.korean[3],'내일 또 만나');assert.equal(next.chat.korean[0],undefined);
 assert.equal(lib.translatedSheet(sheet,rows,output.slice(1),'model'),null);
 assert.equal(lib.translatedSheet(sheet,rows,output.reverse(),'model'),null);
 const srt='1\n00:00:01,000 --> 00:00:03,000\nGood morning\n좋은 아침';
 assert.equal(lib.translatableRows(lib.parseCues(srt)).length,0);
});
test('share links, duplicate imports and bilingual timed files',()=>{
 assert.equal(lib.parseLink('https://youtu.be/WLio2du0oWo').id,'WLio2du0oWo');
 assert.equal(lib.parseLink('https://music.youtube.com/playlist?list=PL123').list,'PL123');
 assert.throws(()=>lib.parseLink('https://elsewhere.example/watch?v=WLio2du0oWo'));
 const list={tracks:[q[0]]};assert.equal(lib.addTracks(list,[q[0],q[1],q[1]]),1);
 const cues=lib.parseCues('[00:01.00]Blue skies\n[00:01.00]푸른 하늘\n[00:02.00]안녕');
 assert.equal(cues[0].originalText,'Blue skies');assert.equal(cues[0].end,2);
});
test('shuffle and repeat each retain their own behavior',()=>{
 const end=new Set(['a','b','c']);
 assert.equal(lib.following(q,'b',{repeat:'one',shuffle:true},end,true).id,'b');
 assert.equal(lib.following(q,'b',{repeat:'one',shuffle:true},end,false,1,()=>0).id,'a');
 assert.equal(lib.following(q,'c',{repeat:'off',shuffle:false},end,true),null);
 assert.equal(lib.following(q,'c',{repeat:'list',shuffle:false},end,true).id,'a');
 assert.equal(lib.following(q,'a',{repeat:'off',shuffle:true},new Set(['a','c']),true).id,'b');
 assert.equal(lib.following(q,'c',{repeat:'off',shuffle:true},new Set(['a','b','c']),true),null);
});
test('time lyrics use the recording title, artist, duration and vocal version',()=>{
 const r={trackName:'Song',artistName:'Singer',duration:120,syncedLyrics:'[00:01]hello'};
 assert.equal(lib.chooseLyrics([r],'Song','Singer',120),r);
 for(const bad of [{artistName:'Other'},{trackName:'Song (Live)'},{duration:150},{instrumental:true}])
  assert.equal(lib.chooseLyrics([{...r,...bad}],'Song','Singer',120),null);
 assert.equal(lib.chooseLyrics([r,{...r,artistName:'Other'}],'Song','',120),null);
 assert.equal(lib.searchIdentity({title:'My label',sourceTitle:'Singer - Song (Official Video)'}).title,'Song');
 assert.equal(lib.searchIdentity({title:'A Bouquet for Tomorrow - Official English Lyrics [wuwa song full Lily]',artist:'Uploader'}).title,'A Bouquet for Tomorrow');
});
