'use strict';
const lyricKey=s=>String(s||'').normalize('NFKC').toLowerCase().replace(/[\s\p{P}]+/gu,'');
const artistNames=s=>String(s||'').split(/\s*(?:[,;&、·]|\bfeat\.?)\s*/i).map(lyricKey).filter(Boolean);
const alternateEdition=/\b(?:instrumental|karaoke|remix|cover|live|acoustic|sped up|slowed|piano)\b|연주곡|반주|커버|리믹스|ライブ|カバー|インスト/i;

function sheetLines(sheet){
 if(!sheet)return [];
 if(sheet.format==='plain'){
  const lines=sheet.text.split(/\r?\n/).map(s=>s.trim());
  const korean=sheet.humanKorean?.split(/\r?\n/).map(s=>s.trim());
  const paired=korean?.length===lines.length && lines.every((line,i)=>!!line===!!korean[i]);
  return lines.flatMap((text,i)=>!text?[]:[paired?{text:korean[i],originalText:text}:{text}]);
 }
 return parseCues(sheet.text).filter(c=>c.text?.trim());
}
function releaseCredits(recording){
 if(!recording||!/\s+- Topic$/i.test(recording.artist)||!recording.duration||alternateEdition.test(recording.title))return null;
 const desc=(recording.description||'').split(/\r?\n/),credit=desc.find(s=>s.includes(' · ') && lyricKey(s.split(' · ')[0])===lyricKey(recording.title));
 const names=credit?.split(' · ').slice(1).map(s=>s.trim()).filter(Boolean)||[];
 if(names.length<2)return null;
 return {names,artist:recording.artist.replace(/\s+- Topic$/i,''),date:desc.join('\n').match(/Released on:\s*(\d{4}-\d{2}-\d{2})/)?.[1]};
}
function releaseAlias(recording,credits,results){
 const names=new Set(credits.names.map(lyricKey));
 const matches=results.filter(r=>{
  if(!r.trackName||!Number.isFinite(r.trackTimeMillis)||alternateEdition.test(r.trackName)||Math.abs(r.trackTimeMillis/1000-recording.duration)>1.5)return false;
  const performers=new Set(artistNames(r.artistName));
  if(!performers.has(lyricKey(credits.artist))||[...performers].filter(n=>names.has(n)).length<2)return false;
  return !credits.date||Math.abs(Date.parse(r.releaseDate)-Date.parse(credits.date))<=86400000;
 });
 const unique=new Map(matches.map(r=>[lyricKey(r.trackName),r.trackName]));
 return unique.size===1?[...unique.values()][0]:null;
}
function lrclibChoices(records,title,artist,duration){
 const expected=artistNames(artist),byId=new Map();
 for(const r of records){
  if(!r.id||byId.has(r.id)||r.instrumental||lyricKey(r.trackName)!==lyricKey(title))continue;
  let sheet;
  if(r.syncedLyrics?.trim()){
   try{if(parseCues(r.syncedLyrics).some(c=>c.text.trim()))sheet={text:r.syncedLyrics};}catch{}
  }
  if(!sheet&&r.plainLyrics?.trim())sheet={format:'plain',text:r.plainLyrics};
  if(!sheet)continue;
  const hasDuration=Number.isFinite(r.duration)&&r.duration>0&&duration>0;
  const delta=hasDuration?Math.abs(duration-r.duration):Infinity;
  const credit=artistNames(r.artistName).some(a=>expected.includes(a));
  const source='LRCLIB · '+r.artistName;
  byId.set(r.id,{id:'lrc'+r.id,artist:r.artistName,label:r.trackName+' · '+r.artistName+(r.duration?' · '+Math.round(r.duration)+'초':''),
   sheet:{...sheet,source},credit,delta,hasDuration});
 }
 const choices=[...byId.values()].sort((a,b)=>Number(b.credit)-Number(a.credit)||Number(!!a.sheet.format)-Number(!!b.sheet.format)||a.delta-b.delta);
 const within=choices.filter(c=>(!c.hasDuration||c.delta<=3)&&c.credit);
 // An uploader may differ from the singer. Keep these matches available for explicit selection.
 const near=choices.filter(c=>c.delta<=2);
 const eligible=within.length?within:!artist&&new Set(near.map(c=>lyricKey(c.artist))).size===1?near:[];
 return {choices,match:eligible[0]?.sheet};
}
async function findSongLyrics(item,query,request,progress,current){
 const failures=new Set(),options=new Map();
 async function lookup(endpoint,params,fallback,label){
  try{return await request(endpoint,params);}catch{failures.add(label);return fallback;}
 }
 // Fetch by title alone so a channel name cannot suppress legitimate recordings.
 const search=title=>lookup('lyrics',{title},[],'LRCLIB');
 const video=!item.local&&/^[\w-]{11}$/.test(item.id);
 progress('곡명과 녹음 정보 확인 중…');
 const [records,meta]=await Promise.all([search(query.title),video?lookup('recording',{id:item.id},null,'YouTube'):null]);
 if(!current())return {};
 const duration=item.duration||meta?.duration||0;
 function candidates(rows,title,artist){
  const result=lrclibChoices(rows,title,artist,duration);
  for(const c of result.choices)options.set(c.id,c);
  return result.match;
 }
 let preferred=candidates(records,query.title,query.artist);
 const result=()=>({sheet:preferred,choices:[...options.values()],failures:[...failures]});
 if(preferred&&!preferred.format)return result();
 if(meta){
  const canonical=searchIdentity(meta),initial=searchIdentity(item);
  if(lyricKey(query.title)===lyricKey(initial.title)||query.title===item.id){
   if(lyricKey(query.title)!==lyricKey(canonical.title)){
    const hit=candidates(await search(canonical.title),canonical.title,query.artist||canonical.artist);
    if(!current())return {};if(hit)preferred=hit;
   }
   const credits=releaseCredits(meta);
   if((!preferred||preferred.format)&&credits&&/[가-힣ぁ-ヿ\u3400-\u9fff]/u.test(meta.title)){
    progress('아티스트와 재생시간으로 해외 발매명 대조 중…');
    const releases=await lookup('releases',{term:credits.artist+' '+credits.names.at(-1)},[],'Apple Music');
    if(!current())return {};
    const alias=releaseAlias(meta,credits,releases);
    if(alias&&lyricKey(alias)!==lyricKey(query.title)){
     const hit=candidates(await search(alias),alias,credits.artist);if(!current())return {};if(hit)preferred=hit;
    }
   }
  }
 }
 if(preferred&&!preferred.format)return result();
 if(video){
  progress('영상 등록 자막과 원어 가사 확인 중…');
  const languages=(meta?.languages||[]).filter((v,i,a)=>a.indexOf(v)===i);
  // Registered Korean or Japanese tracks first. Never substitute a generated track.
  const guess=/[ぁ-ヿ]/u.test(meta?.title||query.title)?'ja':/[가-힣]/u.test(meta?.title||query.title)?'ko':'en';
  const langs=[...new Set([guess,'ko','en',...languages])].filter(l=>languages.includes(l)).slice(0,3);
  const [tracks,originals]=await Promise.all([
   Promise.all(langs.map(async lang=>{
    const data=await lookup('registered',{id:item.id,lang},{},'YouTube 자막');
    if(!data.text)return null;
    try{if(!parseCues(data.text).some(c=>c.text.trim()))return null;}catch{return null;}
    const source='YouTube 등록 자막 · '+lang;
    return {id:'yt-'+lang,label:source,sheet:{source,text:data.text},lang};
   })),lookup('vocalLyrics',{id:item.id},[],'VocaDB')
  ]);
  if(!current())return {};
  for(const c of tracks.filter(Boolean))options.set(c.id,c);
  const human=originals.find(r=>r.korean&&!r.original);
  for(const [i,entry] of originals.entries()){
   const source=entry.original?'VocaDB · 원어 가사':'VocaDB · 한국어 번역';
   const sheet={text:entry.text.trim(),source,format:'plain'};
   if(entry.original&&!entry.korean&&human){
    sheet.humanKorean=human.text.trim();
    if(sheetLines(sheet).some(r=>r.originalText))sheet.source='VocaDB · 원어 + 한국어';
    else delete sheet.humanKorean;
   }
   if(sheetLines(sheet).length){options.set('voca'+i,{label:sheet.source,sheet});if(entry.original)preferred??=sheet;}
  }
  const synced=tracks.find(c=>c?.lang===guess);
  if(synced)preferred=synced.sheet;
 }
 return result();
}
