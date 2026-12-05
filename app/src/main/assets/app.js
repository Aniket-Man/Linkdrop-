'use strict';
const $=id=>document.getElementById(id);
const paths={
  drop:'M8 3h8M10 3v10l-4-4m8-6v10l4-4m-12 0 6 6 6-6M5 19h14',
  down:'M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4',
  link:'M10 13a4 4 0 0 0 6 0l3-3a4 4 0 0 0-6-6l-2 2m3 5a4 4 0 0 0-6 0l-3 3a4 4 0 0 0 6 6l2-2',
  tray:'M3 13 6 5h12l3 8v6H3zM3 13h5l2 3h4l2-3h5',
  folder:'M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v10H3z',
  video:'M3 5h18v14H3zM10 9l5 3-5 3z',
  audio:'M9 17V6l11-2v11M9 9l11-2M9 17a3 2.5 0 1 1-3-2.5c1.7 0 3 1 3 2.5m11-2a3 2.5 0 1 1-3-2.5c1.7 0 3 1 3 2.5',
  arrow:'M4 12h15m-6-6 6 6-6 6',right:'m9 5 7 7-7 7',left:'m14 5-7 7 7 7',
  close:'m6 6 12 12M18 6 6 18',check:'m4 12 5 5L20 6',
  help:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M9 9a3 3 0 0 1 6 .2c0 2-3 2.3-3 4.5m0 3.3h.01',
  info:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M12 11v6m0-10h.01'
};
function icon(name){const ns='http://www.w3.org/2000/svg',s=document.createElementNS(ns,'svg'),p=document.createElementNS(ns,'path');s.setAttribute('viewBox','0 0 24 24');s.setAttribute('aria-hidden','true');p.setAttribute('d',paths[name]);s.append(p);return s;}
document.querySelectorAll('[data-icon]').forEach(n=>n.append(icon(n.dataset.icon)));
const el=(tag,cls,txt)=>{const n=document.createElement(tag);if(cls)n.className=cls;if(txt!==undefined)n.textContent=txt;return n;};
let musicQuality='original',musicExtras={cover:true,lyrics:true,lrc:true,txt:false,jpg:false},pasteTimer;
const simpleQuality={'original':'Original quality','mp3-128':'Standard quality','mp3-192':'Good quality','mp3-256':'High quality','mp3-320':'Very high quality','m4a-128':'Balanced quality','opus-96':'Storage saver','flac':'Lossless conversion'};
let data=null,mode='video',selection={video:0,audio:0},view='home',tab='capture',jobsKey='',toastTimer;
function duration(n){if(!n)return '';const h=Math.floor(n/3600),m=Math.floor(n%3600/60),s=String(n%60).padStart(2,'0');return h?h+':'+String(m).padStart(2,'0')+':'+s:m+':'+s;}
function size(n){if(!n)return '';return n>=1e9?'≈ '+(n/1e9).toFixed(1)+' GB':n>=1e6?'≈ '+(n/1e6).toFixed(n>=1e8?0:1)+' MB':'≈ '+Math.max(1,Math.round(n/1e3))+' KB';}
function notice(msg){clearTimeout(toastTimer);$('toast').textContent=msg;$('toast').hidden=false;toastTimer=setTimeout(()=>{$('toast').hidden=true;},3400);}
function page(name){tab=name;$('capture').hidden=name!=='capture';$('library').hidden=name!=='library';for(const [id,t] of [['navLink','capture'],['navLib','library']]){const active=name===t;$(id).classList.toggle('active',active);if(active)$(id).setAttribute('aria-current','page');else $(id).removeAttribute('aria-current');}Mobile.tab(name);window.scrollTo(0,0);refreshJobs();}
function stage(which){view=which;const home=which==='home';for(const id of ['intro','recents'])$(id).hidden=!home;$('lookup').hidden=home;for(const id of ['result','error','loading'])$(id).hidden=id!==which;window.scrollTo(0,0);}
function incoming(value){page('capture');$('link').value=value;if(value)analyze();else {reset();notice('Share a YouTube or Spotify link.');}}
function clearPreview(){const img=$('lookupThumb');if(img)img.remove();}
function previewThumbnail(url){
  if(view!=='loading')return;
  clearPreview();const img=el('img');img.id='lookupThumb';img.alt='Video thumbnail';img.hidden=true;
  img.style.cssText='width:160px;max-width:100%;border-radius:9px;margin:0 auto 16px;';
  img.onload=()=>{if(img.isConnected&&view==='loading'){img.hidden=false;img.style.display='block';}};
  img.onerror=()=>img.remove();$('loading').prepend(img);img.src=url;
}
function analyze(){const value=$('link').value.trim();if(!value){$('link').focus();notice('Paste a YouTube or Spotify link first.');return;}clearTimeout(pasteTimer);document.activeElement.blur();data=null;clearPreview();stage('loading');Mobile.inspect(value);}
function reset(){clearTimeout(pasteTimer);clearPreview();Mobile.clear();data=null;stage('home');refreshJobs();}
function lookupError(msg){clearPreview();stage('error');$('errText').textContent=msg;}
function showMedia(media){clearPreview();data=media;$('thumb').parentNode.classList.toggle('music-thumb',Array.isArray(media.musicQualities));musicQuality='original';selection={video:0,audio:0};mode=media.video.length?'video':'audio';$('videoTitle').textContent=media.title;$('metadata').textContent=[media.channel,media.album,duration(media.duration)].filter(Boolean).join(' · ');const img=$('thumb');img.hidden=true;img.onload=()=>{img.hidden=false;};img.onerror=()=>{img.hidden=true;};img.src=media.thumbnail;stage('result');renderFormats();}
function qualityLabel(id){if(id==='original')return 'Original quality';if(id==='flac')return 'Lossless conversion · FLAC';const [f,b]=id.split('-');return (simpleQuality[id]?simpleQuality[id]+' · ':'')+f.toUpperCase()+' '+(b==='original'?'Original':b+' kbps');}
function renderFormats(){
  const opts=data[mode];const list=$('choices');list.textContent='';
  for(const key of ['video','audio']){$(key+'Mode').disabled=!data[key].length;$(key+'Mode').setAttribute('aria-pressed',String(key===mode));}
  const music=Array.isArray(data.musicQualities);
  if(music){
    const label=el('label','option quality-picker');label.append(el('strong','','Audio quality'));
    const select=el('select');select.setAttribute('aria-label','Audio quality');
    for(const [title,ids] of [['Simple quality',Object.keys(simpleQuality)],['Advanced quality',data.musicQualities.filter(id=>!simpleQuality[id])]]){
      const group=el('optgroup');group.label=title;ids.forEach(id=>{if(!data.musicQualities.includes(id))return;const o=el('option','',qualityLabel(id));o.value=id;group.append(o);});select.append(group);
    }
    select.value=musicQuality;select.onchange=()=>{musicQuality=select.value;updateChosen();};label.append(select);list.append(label);
    const extras=el('details','music-extras');extras.append(el('summary','','Lyrics and cover options'));
    for(const [key,label] of [['cover','Embed cover artwork'],['lyrics','Embed lyrics'],['lrc','Save synced lyrics (.lrc)'],['txt','Save plain lyrics (.txt)'],['jpg','Save cover image (.jpg)']]){
      const r=el('label','extra-option'),c=el('input');c.type='checkbox';c.checked=musicExtras[key];c.onchange=()=>musicExtras[key]=c.checked;r.append(c,el('span','',label));extras.append(r);
    }
    list.append(extras);
  }
  const updateChosen=()=>{$('chosen').textContent=music?qualityLabel(musicQuality)+' · '+opts[selection[mode]].label:opts[selection[mode]].label;};
  $('count').textContent=opts.length+(opts.length===1?' option':' options');
  opts.forEach((o,i)=>{const row=el('button','option');row.type='button';row.setAttribute('role','radio');row.setAttribute('aria-checked',String(i===selection[mode]));
    const description=el('span');description.append(el('strong','',o.label),el('small','',o.detail));row.append(el('span','radio'),description,el('small','size',size(o.bytes)));
    row.onclick=()=>{selection[mode]=i;const previous=list.querySelector('[aria-checked=true]');if(previous)previous.setAttribute('aria-checked','false');row.setAttribute('aria-checked','true');updateChosen();};list.append(row);});
  updateChosen();$('download').disabled=false;
}
function empty(full){const row=el('div','empty');const tile=el('span','tile');tile.append(icon('tray'));const box=el('div');box.append(el('strong','','No downloads yet'),el('p','',full?'Paste or share a YouTube or Spotify link to get started.':'Your saved videos and audio will appear here.'));row.append(tile,box);return row;}
function jobRow(j,snap){
  const row=el('article','job'),line=el('div','jobrow'),tile=el('span','tile');row.dataset.job=j.id;row.dataset.state=j.state;tile.append(icon(j.option.mode==='video'?'video':'audio'));if(j.thumbnail){const img=el('img','job-cover');img.alt='';img.onerror=()=>img.remove();img.src=j.thumbnail;tile.append(img);}
  const live=j.progress||{},info=el('div','info'),status={done:'Saved',failed:'Failed',canceled:'Canceled',queued:'Queued',active:live.phase||'Starting'};
  info.append(el('strong','',j.title),el('p','status',[j.option.label,status[j.state],j.state==='active'&&live.percent>=0?live.percent+'%':''].filter(Boolean).join(' · ')));
  line.append(tile,info);
  const action=j.state==='done'?'Open':['failed','canceled'].includes(j.state)?'Retry':'Cancel';
  const b=el('button','smallbtn',action);b.setAttribute('aria-label',action+' '+j.title);b.onclick=()=>{if(action==='Open')Mobile.open(j.id);else if(action==='Retry')Mobile.retry(j.id);else Mobile.cancel(j.id);setTimeout(refreshJobs,150);};line.append(b);row.append(line);
  if(j.state==='active'){const track=el('div','track'),bar=el('span');track.setAttribute('role','progressbar');track.setAttribute('aria-label','Download progress');track.append(bar);row.append(track,el('p','metrics'));patchProgress(row,j);}
  if(['failed','done'].includes(j.state)&&j.message)row.append(el('p','err',j.message));return row;
}
function patchProgress(row,j){const p=j.progress||{},status=row.querySelector('.status'),track=row.querySelector('.track'),metrics=row.querySelector('.metrics');if(!track)return;const known=Number.isFinite(p.percent)&&p.percent>=0;status.textContent=[j.option.label,p.phase||'Preparing',known?p.percent+'%':''].filter(Boolean).join(' · ');track.classList.toggle('indeterminate',!known);track.firstChild.style.width=known?p.percent+'%':'';if(known)track.setAttribute('aria-valuenow',p.percent);else track.removeAttribute('aria-valuenow');metrics.textContent=[p.speed,p.downloaded,p.eta?'ETA '+p.eta:''].filter(Boolean).join(' · ');}
function refreshJobs(){let str;try{str=Mobile.jobs();}catch{return;}if(str===jobsKey)return;jobsKey=str;let snap;try{snap=JSON.parse(str);}catch{return;}const jobs=(snap.jobs||[]).slice().reverse();
  const busy=jobs.filter(j=>['active','queued'].includes(j.state)).length;$('busyCount').hidden=!busy;$('busyCount').textContent=busy;
  for(const [id,all] of [['recentList',false],['allList',true]]){const list=$(id);if(!jobs.length){list.replaceChildren(empty(all));continue;}const old=new Map([...list.children].map(row=>[row.dataset.job,row]));const visible=all?jobs:jobs.slice(0,2);const keep=new Set();visible.forEach((j,i)=>{let row=old.get(j.id);if(!row||row.dataset.state!==j.state||row.dataset.message!==(j.message||'')){const next=jobRow(j,snap);next.dataset.message=j.message||'';if(row)row.replaceWith(next);row=next;}else patchProgress(row,j);keep.add(row);if(list.children[i]!==row)list.insertBefore(row,list.children[i]||null);});[...list.children].forEach(row=>{if(!keep.has(row))row.remove();});}
}
function enqueued(){ $('link').value='';reset();page('capture');notice('Download added. Paste another link anytime.');$('download').disabled=false;}
function help(open){$('overlay').hidden=!open;if(open){$('close').focus();}else{$('help').focus();}}
function goBack(){if(!$('updateOverlay').hidden){$('updateOverlay').hidden=true;return true;}if(!$('overlay').hidden){help(false);return true;}if(tab==='library'){page('capture');return true;}if(view!=='home'){reset();return true;}return false;}
$('navLink').onclick=()=>page('capture');$('navLib').onclick=$('all').onclick=()=>page('library');
$('help').onclick=()=>help(true);$('close').onclick=$('gotit').onclick=()=>help(false);$('overlay').onclick=e=>{if(e.target===$('overlay'))help(false);};
document.addEventListener('keydown',e=>{if($('overlay').hidden)return;if(e.key==='Escape')help(false);if(e.key==='Tab'){if(e.shiftKey&&document.activeElement===$('close')){e.preventDefault();$('gotit').focus();}else if(!e.shiftKey&&document.activeElement===$('gotit')){e.preventDefault();$('close').focus();}}});
$('linkform').onsubmit=e=>{e.preventDefault();analyze();};$('change').onclick=reset;$('paste').onclick=()=>Mobile.paste();$('tryLookup').onclick=analyze;
for(const m of ['video','audio'])$(m+'Mode').onclick=()=>{mode=m;renderFormats();};
$('download').onclick=()=>{if(!data)return;$('download').disabled=true;Mobile.download(mode,selection[mode],musicQuality,JSON.stringify(musicExtras));setTimeout(()=>{$('download').disabled=false;},1500);};
$('parallel').value=String(Mobile.getParallel());$('parallel').onchange=()=>Mobile.setParallel(Number($('parallel').value));
$('link').addEventListener('paste',()=>{clearTimeout(pasteTimer);pasteTimer=setTimeout(()=>{if(/(?:youtu\.be|youtube\.com|open\.spotify\.com)/i.test($('link').value))analyze();},100);});
let availableUpdate=null;
function openUpdates(){help(false);$('updateOverlay').hidden=false;const s=JSON.parse(Mobile.updateSettings());$('installedVersion').textContent=s.version||'';$('autoUpdates').checked=!!s.auto;$('updateNotify').checked=!!s.notify;$('updateWifi').checked=!!s.wifi;$('updateChannel').value=s.channel||'stable';}
function saveUpdateSettings(){Mobile.setUpdateSettings(JSON.stringify({auto:$('autoUpdates').checked,notify:$('updateNotify').checked,wifi:$('updateWifi').checked,channel:$('updateChannel').value}));availableUpdate=null;$('updateOffer').hidden=true;updateStatus('Settings saved.');}
for(const id of ['autoUpdates','updateNotify','updateWifi','updateChannel'])$(id).onchange=saveUpdateSettings;
function updateStatus(msg){$('updateMessage').textContent=msg;$('getUpdate').disabled=false;}
function noUpdate(){availableUpdate=null;$('updateOffer').hidden=true;updateStatus('You have the latest compatible version.');}
function showUpdate(info){availableUpdate=info;$('updateOffer').hidden=false;$('newVersion').textContent='Version '+info.versionName+(info.beta?' · Beta':'');$('releaseNotes').textContent=info.notes||'';$('getUpdate').hidden=false;$('installUpdate').hidden=true;$('updateTrack').hidden=true;updateStatus('A new update is available.');if($('updateOverlay').hidden)notice('Linkdrop update available. Open Help → App updates.');}
function updateProgress(bytes,total){$('updateTrack').hidden=false;$('updateTrack').firstChild.style.width=(100*bytes/total)+'%';$('updateMessage').textContent='Downloading update · '+Math.floor(100*bytes/total)+'%';$('getUpdate').disabled=true;}
function updateReady(){updateStatus('Verified update ready.');$('getUpdate').hidden=true;$('installUpdate').hidden=false;}
$('openUpdateSettings').onclick=openUpdates;$('closeUpdate').onclick=()=>$('updateOverlay').hidden=true;
$('checkUpdate').onclick=()=>Mobile.checkUpdate();$('getUpdate').onclick=()=>{$('getUpdate').disabled=true;Mobile.downloadUpdate();};$('installUpdate').onclick=()=>Mobile.installUpdate();
refreshJobs();Mobile.ready();setInterval(()=>{if(!document.hidden)refreshJobs();},350);
