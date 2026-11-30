'use strict';
const $=id=>document.getElementById(id);
let state;
try{state=JSON.parse(localStorage.getItem('library.v1'));}catch{}
if(!Array.isArray(state?.lists)||!state.lists.length)state=newLibrary();
if(!state.lists.some(l=>l.id===state.list))state.list=state.lists[0].id;
const list=()=>state.lists.find(l=>l.id===state.list);
const track=()=>list().tracks.find(t=>t.id===state.current);
const visited=new Set(),audio=$('audio');
let player,playerReady,resolvePlayer,rejectPlayer,ytTimer,ytReady=false,mediaId=null,audioUrl=null;
let generation=0,lyricGeneration=0,lines=[],activeLine=-1,menuId=null,searching=false;
let currentSheet=null,translationJob=null;
let restoringLyrics=false;
const autoSearched=new Set();
function chatStatus(message){$('chatStatus').textContent=message;}
function notify(message){$('status').textContent=message;}
function save(){try{localStorage.setItem('library.v1',JSON.stringify(state));}catch{notify('재생목록을 저장할 수 없습니다. 기기 저장 공간을 확인하세요.');}}
function click(id,fn){$(id).onclick=()=>Promise.resolve().then(fn).catch(e=>notify(e.message));}
function textNode(tag,text){const node=document.createElement(tag);node.textContent=text;return node;}
function controls(){
 $('shuffle').setAttribute('aria-pressed',String(state.shuffle));
 $('repeat').textContent={off:'반복 끔',one:'한 곡 반복',list:'목록 반복'}[state.repeat];
 $('repeat').setAttribute('aria-pressed',String(state.repeat!=='off'));
 for(const key of ['prev','play','next'])$(key).disabled=!list().tracks.length;
 $('search').disabled=!track()||searching||restoringLyrics;$('file').disabled=!track();
}
function render(){
 $('lists').replaceChildren(...state.lists.map(l=>{const o=textNode('option',l.name);o.value=l.id;return o;}));$('lists').value=state.list;
 const t=track();$('title').textContent=t?.title||'재생 대기';$('artist').textContent=t?.artist||'';
 const rows=list().tracks.map(item=>{
  const li=document.createElement('li');li.className='entry'+(item.id===state.current?' current':'');
  const button=document.createElement('button');button.className='song';button.append(textNode('b',item.title));
  if(item.artist)button.append(textNode('small',item.artist));
  button.onclick=()=>start(item).catch(e=>notify(e.message));
  const more=textNode('button','⋯');more.className='more';more.setAttribute('aria-label',item.title+' 편집');more.onclick=()=>openMenu(item);
  li.append(button,more);return li;
 });
 $('queue').replaceChildren(...rows);$('noTracks').hidden=rows.length>0;controls();
}
async function api(name,params){
 const response=await fetch('/api/'+name+'?'+new URLSearchParams(params));
 if(!response.ok)throw Error('네트워크 연결을 확인하세요.');
 const data=await response.json();if(data.error)throw Error(data.error);return data;
}
async function addLink(raw){
 const target=list(),clean=raw.trim();if(!clean)return;
 const {id,list:playlist}=parseLink(clean);
 if(playlist && !id){
  notify('공개 재생목록을 가져오는 중…');
  const items=await api('playlist',{id:playlist});
  const count=addTracks(target,items);notify(target.name+'에 '+count+'곡 추가');
 }else{
  if(!id)throw Error('유튜브 영상 또는 공개 재생목록 링크를 확인하세요.');
  if(target.tracks.some(t=>t.id===id)){notify('이미 이 목록에 있는 곡입니다.');return;}
  let info;try{info=await api('title',{id});}catch{}
  const count=addTracks(target,[{id,title:info?.title||id,artist:info?.artist||''}]);
  notify(count?target.name+'에 추가했습니다.':'이미 이 목록에 있는 곡입니다.');
 }
 save();render();if($('link').value===raw){$('link').value='';offerPlaylist();}
}
function receiveLink(text){
 const match=String(text).match(/https?:\/\/[^\s<>]+/i);
 if(!match){notify('공유된 내용에서 유튜브 링크를 찾을 수 없습니다.');return;}
 $('link').value=match[0];offerPlaylist();addLink(match[0]).catch(e=>notify(e.message));
}
function offerPlaylist(){
 let linked;try{linked=parseLink($('link').value);}catch{}
 $('importList').hidden=!(linked?.id && linked.list && !linked.list.startsWith('RD'));
}
$('link').oninput=offerPlaylist;
click('importList',async()=>{
 const raw=$('link').value,{list:id}=parseLink(raw);if(!id)return;
 await addLink('https://www.youtube.com/playlist?list='+encodeURIComponent(id));
 if($('link').value===raw){$('link').value='';offerPlaylist();}
});
$('addForm').onsubmit=e=>{e.preventDefault();const value=$('link').value.trim();addLink(value).catch(err=>notify(err.message));};
function nameEntry(label,initial,callback){
 const dialog=$('edit');$('editTitle').textContent=label;$('name').value=initial;dialog.returnValue='';
 dialog.onclose=()=>{const name=$('name').value.trim();if(dialog.returnValue==='ok'&&name)callback(name);};dialog.showModal();
}
click('newList',()=>nameEntry('새 재생목록','',name=>{
 clearPlayback();const created={id:newId(),name,tracks:[]};state.lists.push(created);state.list=created.id;save();render();
}));
$('lists').onchange=()=>{clearPlayback();state.list=$('lists').value;save();render();};
function openMenu(item){
 menuId=item.id;$('trackTitle').textContent=item.title;const i=list().tracks.indexOf(item);
 $('up').disabled=i===0;$('down').disabled=i===list().tracks.length-1;$('options').showModal();
}
function menuItem(){return list().tracks.find(t=>t.id===menuId);}
click('closeMenu',()=>$('options').close());
click('rename',()=>{const item=menuItem();$('options').close();if(item)nameEntry('곡 이름 변경',item.title,name=>{item.sourceTitle??=item.title;item.title=name;save();render();});});
for(const [id,step] of [['up',-1],['down',1]])click(id,()=>{
 const q=list().tracks,i=q.indexOf(menuItem());$('options').close();
 if(i<0||i+step<0||i+step>=q.length)return;[q[i],q[i+step]]=[q[i+step],q[i]];save();render();
});
click('remove',async()=>{
 const item=menuItem();$('options').close();if(!item)return;
 if(state.current===item.id)clearPlayback();
 list().tracks=list().tracks.filter(t=>t.id!==item.id);save();render();
 if(item.local && !state.lists.some(l=>l.tracks.some(t=>t.id===item.id))){
  await mediaStore('delete','audio:'+item.id);await mediaStore('delete','lyrics:'+item.id);
 }
});
click('local',()=>$('audioFile').click());
$('audioFile').onchange=async e=>{
 const file=e.target.files[0],target=list();e.target.value='';if(!file)return;
 try{
  const item={id:'local-'+newId(),title:file.name.replace(/\.[^.]+$/,''),artist:'기기 음원',local:true};
  await mediaStore('put','audio:'+item.id,file);addTracks(target,[item]);save();render();notify('기기 음원을 저장했습니다.');
 }catch{notify('음원을 저장할 수 없습니다. 저장 공간과 파일을 확인하세요.');}
};
function initPlayer(){
 if(player)return;
 player=new YT.Player('player',{width:'100%',height:'100%',host:'https://www.youtube.com',
  playerVars:{playsinline:1,controls:1,origin:location.origin==='null'?document.baseURI.replace(/\/$/,''):location.origin},
  events:{
   onReady:()=>{ytReady=true;clearTimeout(ytTimer);resolvePlayer?.(player);},
   onStateChange:e=>{
    const item=track();if(!item||item.local||mediaId!==item.id||e.target.getVideoData()?.video_id!==item.id)return;
    if(e.data===1){
     const meta=e.target.getVideoData();if(item.title===item.id && meta.title)item.title=meta.title;
     if(!item.artist && meta.author)item.artist=meta.author;
     const seconds=e.target.getDuration();if(seconds>0)item.duration=seconds;
     save();render();$('play').textContent='일시정지';$('pip').hidden=false;notify('');
    }else if(e.data===0){$('play').textContent='재생';advance(1,true).catch(err=>notify(err.message));}
    else if(e.data===2)$('play').textContent='재생';
   },
   onAutoplayBlocked:()=>notify('영상 안의 재생 버튼을 눌러 주세요.'),
   onError:e=>{const item=track();if(!item||item.local||mediaId!==item.id)return;
    $('play').textContent='재생';$('pip').hidden=true;notify('이 영상을 앱 안에서 재생할 수 없습니다. YouTube 오류 '+e.data);}
  }});
}
window.onYouTubeIframeAPIReady=()=>{if(playerReady)initPlayer();};
function youtube(){
 if(ytReady)return Promise.resolve(player);
 if(!playerReady){
  playerReady=new Promise((yes,no)=>{resolvePlayer=yes;rejectPlayer=no;});
  const fail=()=>{if(ytReady)return;clearTimeout(ytTimer);rejectPlayer(Error('유튜브에 연결할 수 없습니다. 인터넷 연결 후 재생을 다시 누르세요.'));
   playerReady=null;if(player){player.destroy();player=null;$('video').replaceChildren(Object.assign(document.createElement('div'),{id:'player'}));}
   $('ytApi')?.remove();
  };
  ytTimer=setTimeout(fail,18000);
  if(window.YT?.Player)initPlayer();else{const script=document.createElement('script');script.id='ytApi';script.src='https://www.youtube.com/iframe_api';script.onerror=fail;document.head.append(script);}
 }
 return playerReady;
}
function stopMedia(){
 mediaId=null;if(ytReady)player.stopVideo();
 audio.pause();audio.removeAttribute('src');audio.load();if(audioUrl){URL.revokeObjectURL(audioUrl);audioUrl=null;}
 $('empty').hidden=false;$('pip').hidden=true;$('play').textContent='재생';audio.hidden=true;document.body.classList.remove('audio-mode');
}
function clearPlayback(){
 generation++;lyricGeneration++;stopMedia();state.current=null;visited.clear();searching=false;restoringLyrics=false;resetSearchDisplay();showLines(null);notify('');
}
async function start(item){
 const g=++generation;stopMedia();state.current=item.id;visited.add(item.id);save();render();loadLyrics(item);
 notify('재생 준비 중…');
 try{
  if(item.local){
   const blob=await mediaStore('get','audio:'+item.id);if(g!==generation)return;
   if(!blob)throw Error('저장된 음원을 찾을 수 없습니다.');
   document.body.classList.add('audio-mode');audio.hidden=false;audioUrl=URL.createObjectURL(blob);audio.src=audioUrl;mediaId=item.id;
   await audio.play();if(g===generation)notify('');
  }else{
   const p=await youtube();if(g!==generation)return;
   mediaId=item.id;$('empty').hidden=true;p.loadVideoById(item.id);
  }
 }catch(e){if(g===generation){mediaId=null;notify(e.message);}}
}
function pausePlayback(){if(ytReady && player.getPlayerState()===1)player.pauseVideo();if(!audio.paused)audio.pause();}
async function advance(step,ended=false){
 const target=following(list().tracks,state.current,state,visited,ended,step);
 if(target)await start(target);else if(ended)notify('목록 재생이 끝났습니다.');
}
click('prev',()=>advance(-1));click('next',()=>advance(1));
click('play',async()=>{
 const item=track()||list().tracks[0];if(!item)return;
 if(mediaId!==item.id)return start(item);
 if(item.local){if(audio.paused)await audio.play();else audio.pause();}
 else if(ytReady){if(player.getPlayerState()===1)player.pauseVideo();else player.playVideo();}
});
click('shuffle',()=>{state.shuffle=!state.shuffle;visited.clear();if(track())visited.add(track().id);save();controls();});
click('repeat',()=>{state.repeat={off:'one',one:'list',list:'off'}[state.repeat];save();controls();});
audio.onplay=()=>{$('play').textContent='일시정지';};
audio.onpause=()=>{if(track()?.local)$('play').textContent='재생';};
audio.onloadedmetadata=()=>{const t=track();if(t?.local && Number.isFinite(audio.duration)){t.duration=audio.duration;save();}};
audio.onended=()=>{if(track()?.local)advance(1,true).catch(e=>notify(e.message));};
function showLines(sheet){
 currentSheet=sheet;activeLine=-1;lines=sheetLines(sheet);
 $('source').textContent=[sheet?.source,sheet?.format==='plain'&&'시간 정보 없는 가사',sheet?.chat && '한국어 번역 · '+sheet.chat.model].filter(Boolean).join(' · ');
 $('search').textContent=sheet?'가사 재검색':'가사 검색';
 $('translate').hidden=!translatableRows(lines).length;
 $('translate').textContent=sheet?.chat?'다시 번역하기':'한국어로 번역';
 $('lyrics').replaceChildren(...lines.map((c,index)=>{
  const timed=Number.isFinite(c.start);
  const b=textNode(timed?'button':'p',[c.originalText,c.text,sheet.chat?.korean?.[index]].filter(Boolean).join('\n'));b.className=timed?'line':'line plain';
  if(!timed)return b;
  b.onclick=()=>{if(!mediaId){notify('먼저 이 곡을 재생하세요.');return;}if(track()?.local)audio.currentTime=c.start;else if(ytReady)player.seekTo(c.start,true);};return b;
 }));
}
function translationPayload(){
 const item=track(),rows=translatableRows(lines);
 if(!item||!currentSheet||!rows.length||searching){chatStatus('번역할 가사를 먼저 선택하세요.');return null;}
 translationJob={ticket:newId(),generation:lyricGeneration,item:item.id,sheet:currentSheet,rows};
 return {ticket:translationJob.ticket,title:item.title,rows};
}
function translationIsCurrent(ticket){
 return translationJob?.ticket===ticket && translationJob.generation===lyricGeneration && currentSheet===translationJob.sheet && track()?.id===translationJob.item;
}
async function applyChatTranslation(ticket,returned,model){
 const job=translationJob;if(!job||job.ticket!==ticket)return;
 try{
  const next=translatedSheet(job.sheet,job.rows,returned,model);
  if(!next)throw Error('번역 줄이 일치하지 않아 기존 가사를 유지했습니다.');
  if(!await saveTranslation('lyrics:'+job.item,job.sheet,next))throw Error('선택한 자막이 변경되어 번역을 적용하지 않았습니다.');
  if(track()?.id===job.item && currentSheet?.text===job.sheet.text && currentSheet?.source===job.sheet.source)showLines(next);
  chatStatus(job.rows.length+'줄의 한국어 번역을 저장했습니다.');
 }catch(e){chatStatus(e.message);}
}
async function loadLyrics(item){
 const l=++lyricGeneration;searching=false;restoringLyrics=true;controls();showLines(null);resetSearchDisplay();
 const identity=searchIdentity(item);
 $('searchTitle').value=item.lookup?.title||identity.title;$('searchArtist').value=item.lookup?.artist??(item.local?'':identity.artist);
 try{const sheet=await mediaStore('get','lyrics:'+item.id);if(l===lyricGeneration)showLines(sheet);}
 catch{if(l===lyricGeneration)notify('저장한 가사를 읽을 수 없습니다.');}
 finally{if(l===lyricGeneration){restoringLyrics=false;controls();maybeSearchLyrics();}}
}
async function storeSheet(item,sheet,ticket){
 if(ticket!==lyricGeneration)return;
 if(!sheetLines(sheet).length)throw Error('표시할 가사가 없습니다.');
 if(currentSheet?.chat&&currentSheet.text===sheet.text&&currentSheet.format===sheet.format)sheet={...sheet,chat:currentSheet.chat};
 await mediaStore('put','lyrics:'+item.id,sheet);
 if(ticket===lyricGeneration){showLines(sheet);notify('가사를 이 곡에 저장했습니다.');}
}
function resetSearchDisplay(){
 $('lyricStatus').textContent='';$('choiceList').replaceChildren();$('lyricChoices').hidden=true;$('lyricChoices').open=false;
}
function maybeSearchLyrics(){
 const item=track();
 if(item&&!$('lyricPanel').hidden&&!currentSheet&&!restoringLyrics&&!searching&&!autoSearched.has(item.id))void searchLyrics(false);
}
function showChoices(item,choices,ticket){
 if(ticket!==lyricGeneration)return;
 const box=$('lyricChoices');box.hidden=!choices.length;
 $('choiceList').replaceChildren(...choices.map(c=>{
  const b=textNode('button',c.label+' · '+(c.sheet.format==='plain'?'일반 가사':'시간 가사'));
  b.onclick=async()=>{
   if(ticket!==lyricGeneration)return;
   try{await storeSheet(item,c.sheet,ticket);if(ticket===lyricGeneration){box.open=false;$('lyricStatus').textContent='선택한 가사를 저장했습니다.';}}
   catch(e){if(ticket===lyricGeneration)$('lyricStatus').textContent=e.message;}
  };return b;
 }));
}
async function searchLyrics(manual){
 const item=track();if(!item||searching)return;
 const ticket=++lyricGeneration,current=()=>ticket===lyricGeneration&&track()?.id===item.id;
 const progress=message=>{if(current())$('lyricStatus').textContent=message;};
 autoSearched.add(item.id);restoringLyrics=false;searching=true;controls();resetSearchDisplay();
 try{
  const title=$('searchTitle').value.trim(),artist=$('searchArtist').value.trim();
  if(!title)throw Error('검색할 곡명을 입력하세요.');
  if(manual){item.lookup={title,artist};save();}
  const choices=[];
  if(!item.local&&/^[\w-]{11}$/.test(item.id)){
   const bundled=await fetch('/captions/'+item.id+'.srt');
   if(!current())return;
   if(bundled.ok){
    const sheet={source:'영상 대조 자막',text:await bundled.text()};
    if(!current())return;
    if(!manual||!currentSheet){await storeSheet(item,sheet,ticket);progress('기기에 포함된 시간 가사를 적용했습니다.');return;}
    choices.push({label:sheet.source,sheet});
   }
  }
  const result=await findSongLyrics(item,{title,artist},api,progress,current);
  if(!current())return;
  choices.push(...result.choices);
  if(result.sheet&&!choices.some(c=>c.sheet===result.sheet))choices.push({label:result.sheet.source,sheet:result.sheet});
  showChoices(item,choices,ticket);
  if(result.sheet){
   if(!currentSheet || (result.sheet.text===currentSheet.text&&result.sheet.format===currentSheet.format)){
    await storeSheet(item,result.sheet,ticket);progress('가사를 저장했습니다.');return;
   }
  }
  if(!$('lyricChoices').hidden){$('lyricChoices').open=true;progress('이 곡에 사용할 가사를 선택하세요.');}
  else{ $('searchFields').open=true;progress((result.failures.length?result.failures.join(' · ')+' 조회 실패. 다시 시도하거나 ':'검색 결과가 없습니다. ')+'곡명·가수를 수정하거나 자막 파일을 열어 주세요.');}
 }catch(e){progress(e.message);}
 finally{if(ticket===lyricGeneration){searching=false;controls();}}
}
click('search',()=>searchLyrics(true));
click('file',()=>$('captionFile').click());
$('captionFile').onchange=async e=>{
 const file=e.target.files[0],item=track();e.target.value='';if(!file||!item)return;
 const ticket=++lyricGeneration;searching=false;restoringLyrics=false;resetSearchDisplay();controls();
 try{if(file.size>2e6)throw Error('2MB 이하의 자막 파일을 선택하세요.');await storeSheet(item,{source:file.name,text:await file.text()},ticket);}
 catch(err){if(ticket===lyricGeneration)notify(err.message);}
};
function tab(lyrics){
 $('queuePanel').hidden=lyrics;$('lyricPanel').hidden=!lyrics;$('queueTab').setAttribute('aria-pressed',String(!lyrics));$('lyricTab').setAttribute('aria-pressed',String(lyrics));activeLine=-1;
 if(lyrics)maybeSearchLyrics();
}
click('queueTab',()=>tab(false));click('lyricTab',()=>tab(true));
setInterval(()=>{
 if($('lyricPanel').hidden||!mediaId||!lines.length)return;
 const time=track()?.local?audio.currentTime:ytReady?player.getCurrentTime():0;
 let i=-1;for(let n=0;n<lines.length&&lines[n].start<=time;n++)if(time<lines[n].end)i=n;
 if(activeLine===i)return;
 const box=$('lyrics');box.querySelector('.active')?.classList.remove('active');activeLine=i;
 if(i>=0){const row=box.children[i];row.classList.add('active');box.scrollTop+=row.getBoundingClientRect().top-box.getBoundingClientRect().top-box.clientHeight/2+row.offsetHeight/2;}
},220);
render();if(track())loadLyrics(track());
