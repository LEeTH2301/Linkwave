'use strict';
function newId(){return Array.from(crypto.getRandomValues(new Uint8Array(12)),n=>n.toString(16).padStart(2,'0')).join('');}
function newLibrary(){
 const list={id:newId(),name:'내 재생목록',tracks:[]};
 return {lists:[list],list:list.id,current:null,shuffle:false,repeat:'off'};
}
function addTracks(list,items){
 const existing=new Set(list.tracks.map(t=>t.id));let count=0;
 for(const item of items){
  if(!item?.id || existing.has(item.id))continue;
  existing.add(item.id);list.tracks.push(item);count++;
 }
 return count;
}
function following(tracks,current,{repeat,shuffle},visited,ended,step=1,random=Math.random){
 if(!tracks.length)return null;
 const index=tracks.findIndex(t=>t.id===current);
 if(index<0)return tracks[0];
 if(ended && repeat==='one')return tracks[index];
 if(shuffle && step>0){
  let available=tracks.filter(t=>t.id!==current && !visited.has(t.id));
  if(!available.length){
   if(ended && repeat!=='list')return null;
   visited.clear();visited.add(current);available=tracks.filter(t=>t.id!==current);
  }
  return available[Math.floor(random()*available.length)]||tracks[index];
 }
 if(ended && index+step>=tracks.length && repeat!=='list')return null;
 return tracks[(index+step+tracks.length)%tracks.length];
}
function searchIdentity(track){
 let title=(track.sourceTitle||track.title).replace(/^\s*(?:\[MV\]|【MV】)\s*/i,'')
  .replace(/\s*[(\[](?:official (?:music video|audio|video)|lyrics? video|mv)[)\]]/ig,'').trim();
 let artist=(track.artist||'').replace(/\s+- Topic$/i,'').trim();
 const split=title.match(/^(.+?)\s+[-–—]\s+(.+)$/);
 if(split && /^(?:(?:official|english|korean|japanese|한국어|일본어|영어|공식)\s+)*(?:lyrics?|가사|자막)(?:\b|\s|$)/i.test(split[2])){
  title=split[1].trim();artist='';
 }else if(split){artist=split[1].trim();title=split[2].trim();}
 return {title,artist};
}
function chooseLyrics(records,title,artist,duration){
 const norm=s=>(s||'').normalize('NFKC').toLowerCase().replace(/[\s\p{P}]+/gu,'');
 const credits=s=>s.split(/\s*(?:[,;&、]| feat\.? )\s*/i).map(norm).filter(Boolean);
 const exact=records.filter(r=>norm(r.trackName)===norm(title) && !r.instrumental && r.syncedLyrics?.trim() &&
  Number.isFinite(r.duration) && (!duration || Math.abs(r.duration-duration)<=3));
 const byCredit=artist?exact.filter(r=>credits(r.artistName||'').some(n=>credits(artist).includes(n))):[];
 const pool=byCredit.length?byCredit:exact;
 if(!byCredit.length && (!duration || new Set(pool.map(r=>credits(r.artistName||'')[0])).size!==1 || artist))return null;
 return pool.slice().sort((a,b)=>Math.abs(a.duration-duration)-Math.abs(b.duration-duration))[0]||null;
}
let storagePromise;
function translatableRows(cues){
 return cues.flatMap((cue,index)=>{
  const text=cue.text.trim();
  return !cue.originalText && !/[가-힣ㄱ-ㅎㅏ-ㅣ]/u.test(text) && /\p{L}/u.test(text)?[{index,text}]:[];
 });
}
function translatedSheet(sheet,expected,returned,model){
 if(!Array.isArray(returned)||!expected.length||returned.length!==expected.length)return null;
 const korean={};
 for(let i=0;i<expected.length;i++){
  const row=returned[i];
  if(row?.index!==expected[i].index||typeof row.text!=='string'||!row.text.trim())return null;
  korean[row.index]=row.text.trim();
 }
 return {...sheet,chat:{model,korean}};
}
// Compare inside one write transaction. A late response must never replace new lyrics.
async function saveTranslation(key,previous,next){
 const db=await database();
 return new Promise((resolve,reject)=>{
  const tx=db.transaction('media','readwrite'),store=tx.objectStore('media');
  let applied=false;const read=store.get(key);
  read.onsuccess=()=>{
   const current=read.result;
   if(current && current.text===previous.text && current.source===previous.source && JSON.stringify(current.chat)===JSON.stringify(previous.chat)){
    store.put(next,key);applied=true;
   }
  };
  tx.oncomplete=()=>resolve(applied);tx.onabort=()=>reject(tx.error||Error('번역을 저장할 수 없습니다.'));
 });
}
function database(){
 if(!storagePromise)storagePromise=new Promise((resolve,reject)=>{
  const r=indexedDB.open('linkwave-mobile',1);
  r.onupgradeneeded=()=>r.result.createObjectStore('media');
  r.onsuccess=()=>resolve(r.result);
  r.onerror=()=>{storagePromise=null;reject(r.error);};
 });
 return storagePromise;
}
async function mediaStore(action,key,value){
 const db=await database();
 return new Promise((resolve,reject)=>{
  const tx=db.transaction('media',action==='get'?'readonly':'readwrite'),store=tx.objectStore('media');
  const req=action==='put'?store.put(value,key):action==='delete'?store.delete(key):store.get(key);
  tx.oncomplete=()=>resolve(req.result);tx.onabort=()=>reject(tx.error||Error('기기 저장 공간을 확인하세요.'));
 });
}
