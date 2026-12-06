'use strict';
const $=id=>document.getElementById(id);
const paths={
  search:'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14m5 12 5 5',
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
  more:'M12 5h.01M12 12h.01M12 19h.01',sparkles:'M12 2l2.5 7.5L22 12l-7.5 2.5L12 22l-2.5-7.5L2 12l7.5-2.5z',headphones:'M3 14v-3a9 9 0 0 1 18 0v3M3 13h4v7H4a1 1 0 0 1-1-1zm18 0h-4v7h3a1 1 0 0 0 1-1z',layers:'m12 3 9 5-9 5-9-5 9-5zm-9 9 9 5 9-5m-18 5 9 5 9-5',leaf:'M20 4C9 4 4 9 4 15a5 5 0 0 0 5 5c6 0 11-5 11-16zM4 20 15 9',clock:'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18m0 4v5l3 2',
  refresh:'M20 7v5h-5M4 17v-5h5M5.5 9a7 7 0 0 1 12-4L20 8M4 16l2.5 3a7 7 0 0 0 12-4',shield:'M12 3l8 3v6c0 5-4 8-8 10-4-2-8-5-8-10V6zM8 12l3 3 5-6',package:'M4 7l8-4 8 4v10l-8 4-8-4zM4 7l8 4 8-4M12 11v10M9 6l8 4',flask:'M9 3h6M10 3v7l-6 9a1 1 0 0 0 1 2h14a1 1 0 0 0 1-2l-6-9V3M8 15h8',github:'M9 19c-4 1-4-2-6-2m12 5v-4a3 3 0 0 0-1-2c4-.5 7-2 7-6a5 5 0 0 0-1.5-3.5A5 5 0 0 0 19 3s-1.5-.5-4 1.5a14 14 0 0 0-6 0C6.5 2.5 5 3 5 3a5 5 0 0 0-.5 3.5A5 5 0 0 0 3 10c0 4 3 5.5 7 6a3 3 0 0 0-1 2v4',external:'M13 5h6v6M19 5l-9 9M19 13v6H5V5h6',
  info:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M12 11v6m0-10h.01'
};
function icon(name){const ns='http://www.w3.org/2000/svg',s=document.createElementNS(ns,'svg'),p=document.createElementNS(ns,'path');s.setAttribute('viewBox','0 0 24 24');s.setAttribute('aria-hidden','true');p.setAttribute('d',paths[name]);s.append(p);return s;}
document.querySelectorAll('[data-icon]').forEach(n=>n.append(icon(n.dataset.icon)));
const el=(tag,cls,txt)=>{const n=document.createElement(tag);if(cls)n.className=cls;if(txt!==undefined)n.textContent=txt;return n;};
let socialCaption=false;let musicQuality='original',musicExtras={cover:true,lyrics:true,lrc:true,txt:false,jpg:false},pasteTimer;
const simpleQuality={'original':'Original source','mp3-320':'High bitrate','m4a-128':'Recommended','opus-96':'Storage saver','flac':'Lossless conversion'};
const qualityGroups=[
 {id:'m4a-128',title:'Recommended',desc:'Good sound and smaller file size',symbol:'sparkles'},
 {id:'mp3-320',title:'High bitrate',desc:'Wide compatibility, larger file',symbol:'headphones'},
 {id:'original',title:'Original source',desc:'Preserve available source quality',symbol:'layers'},
 {id:'opus-96',title:'Storage saver',desc:'Use less space on your phone',symbol:'leaf'}
];
let draftQuality='original',currentJobId=null,latestJobs=[],advancedOpen=false;
function qualityTechnical(id){if(id==='original')return 'Source format · source bitrate';if(id==='flac')return 'FLAC · variable bitrate';const [f,b]=id.split('-');return f.toUpperCase()+' · '+(b==='original'?'Source bitrate':b+' kbps');}
function estimateQuality(id){if(!data||!data.duration||!/-\d+$/.test(id))return '';const rate=Number(id.split('-')[1]);return size(data.duration*rate*1000/8);}
function closeQuality(){ $('qualityOverlay').hidden=true;const b=$('qualityTrigger');if(b)b.focus(); }
function openQuality(){draftQuality=musicQuality;advancedOpen=!qualityGroups.some(q=>q.id===musicQuality)&&musicQuality!=='flac';$('qualityOverlay').hidden=false;drawQuality();}
function drawQuality(){
 const root=$('qualityOptions');root.replaceChildren();
 const make=(id,title,desc,symbol)=>{const b=el('button','quality-option');b.type='button';b.setAttribute('role','radio');b.setAttribute('aria-checked',String(draftQuality===id));const tile=el('span','quality-symbol');tile.append(icon(symbol));const text=el('span','quality-text');text.append(el('strong','',title),el('small','',desc),el('small','quality-tech',qualityTechnical(id)));b.append(tile,text,el('span','radio'));b.onclick=()=>{draftQuality=id;drawQuality();};return b;};
 const presets=el('div','quality-presets');presets.setAttribute('role','radiogroup');presets.setAttribute('aria-label','Quick choices');
 qualityGroups.filter(q=>data.musicQualities.includes(q.id)).forEach(q=>presets.append(make(q.id,q.title,q.desc,q.symbol)));root.append(presets);
 if(data.musicQualities.includes('flac')){root.append(el('h3','quality-heading','Lossless audio'));root.append(make('flac','Lossless conversion','Preserve decoded audio without further lossy compression','audio'));}
 const details=el('details','quality-advanced');details.open=advancedOpen;details.ontoggle=()=>advancedOpen=details.open;const summary=el('summary');const summaryText=el('span');summaryText.append(el('strong','','Advanced options'),el('small','','Choose format and bitrate'));summary.append(summaryText,icon('right'));details.append(summary);
 for(const [format,desc] of [['mp3','Works with most players'],['m4a','Efficient, widely supported'],['opus','Smaller files, newer players']]){
   const ids=data.musicQualities.filter(id=>id.startsWith(format+'-'));if(!ids.length)continue;
   details.append(el('h3','quality-heading',format.toUpperCase()),el('p','quality-note',desc));
   const chips=el('div','quality-chips');chips.setAttribute('role','radiogroup');chips.setAttribute('aria-label',format.toUpperCase()+' bitrate');
   ids.forEach(id=>{const b=el('button','quality-chip',id.endsWith('original')?'Original':id.split('-')[1]+' kbps');b.type='button';b.setAttribute('role','radio');b.setAttribute('aria-checked',String(id===draftQuality));b.onclick=()=>{draftQuality=id;advancedOpen=true;drawQuality();};chips.append(b);});details.append(chips);
 }
 root.append(details);root.append(el('p','quality-note','Higher bitrates and FLAC cannot restore quality lost in the source.'));$('applyQuality').textContent='Continue · '+(simpleQuality[draftQuality]||qualityTechnical(draftQuality));
}
$('closeQuality').onclick=$('cancelQuality').onclick=closeQuality;
$('qualityOverlay').onclick=e=>{if(e.target===$('qualityOverlay'))closeQuality();};
$('applyQuality').onclick=()=>{if(!data||!data.musicQualities.includes(draftQuality))return;musicQuality=draftQuality;closeQuality();renderFormats();};

let data=null,mode='video',selection={video:0,audio:0},view='home',tab='capture',jobsKey='',toastTimer;
function duration(n){if(!n)return '';const h=Math.floor(n/3600),m=Math.floor(n%3600/60),s=String(n%60).padStart(2,'0');return h?h+':'+String(m).padStart(2,'0')+':'+s:m+':'+s;}
function size(n){if(!n)return '';return n>=1e9?'≈ '+(n/1e9).toFixed(1)+' GB':n>=1e6?'≈ '+(n/1e6).toFixed(n>=1e8?0:1)+' MB':'≈ '+Math.max(1,Math.round(n/1e3))+' KB';}
function notice(msg){clearTimeout(toastTimer);$('toast').textContent=msg;$('toast').hidden=false;toastTimer=setTimeout(()=>{$('toast').hidden=true;},3400);}
function page(name){if(name!=='explore'&&tab==='explore'){clearTimeout(musicTimer);musicRequest++;Mobile.cancelMusicSearch();closeExploreQuality();musicLoaded=false;}if(window.closeStatusTool)closeStatusTool();tab=name;$('capture').hidden=name!=='capture';$('explore').hidden=name!=='explore';$('library').hidden=name!=='library';$('updates').hidden=name!=='updates';for(const [id,t] of [['navLink','capture'],['navExplore','explore'],['navLib','library'],['navUpdates','updates']]){const active=name===t;$(id).classList.toggle('active',active);if(active)$(id).setAttribute('aria-current','page');else $(id).removeAttribute('aria-current');}Mobile.tab(name);window.scrollTo(0,0);refreshJobs();if(name==='library')renderSavedPlaylists();if(name==='explore'&&!musicLoaded)showExploreHome();}
function stage(which){view=which;const home=which==='home';for(const id of ['intro','recents','platformTools'])$(id).hidden=!home;$('lookup').hidden=home;for(const id of ['result','error','loading','socialResult','directResult','bulkDirectResult'])$(id).hidden=id!==which;window.scrollTo(0,0);}
function incoming(value){page('capture');$('link').value=value;if(value)analyze();else {reset();notice('Share a supported media link or a direct file link.');}}
function clearPreview(){const img=$('lookupThumb');if(img)img.remove();}
function previewThumbnail(url){
  if(view!=='loading')return;
  clearPreview();const img=el('img');img.id='lookupThumb';img.alt='Video thumbnail';img.hidden=true;
  img.style.cssText='width:160px;max-width:100%;border-radius:9px;margin:0 auto 16px;';
  img.onload=()=>{if(img.isConnected&&view==='loading'){img.hidden=false;img.style.display='block';}};
  img.onerror=()=>img.remove();$('loading').prepend(img);img.src=url;
}
function analyze(){if(view==='loading')return;if(!$('qualityOverlay').hidden)closeQuality();const value=$('link').value.trim();if(!value){$('link').focus();notice('Paste a media or direct file link first.');return;}clearTimeout(pasteTimer);document.activeElement.blur();data=null;clearPreview();stage('loading');Mobile.inspect(value);}
function reset(){if(!$('qualityOverlay').hidden)closeQuality();clearTimeout(pasteTimer);clearPreview();Mobile.clear();data=null;stage('home');refreshJobs();}
function lookupError(msg){clearPreview();stage('error');$('errText').textContent=msg;}
function scheduledFileTime(id){const time=Date.parse($(id).value);return Number.isFinite(time)?time:0;}
$('openBulkDirect').onclick=()=>{
  reset();$('bulkDirectError').hidden=true;stage('bulkDirectResult');$('bulkDirectLinks').focus();
};
$('queueBulkDirect').onclick=()=>{
  $('queueBulkDirect').disabled=true;$('bulkDirectError').hidden=true;Mobile.bulkDirect($('bulkDirectLinks').value,$('bulkWifi').checked,scheduledFileTime('bulkWhen'));
};
function bulkDirectError(message){
  $('queueBulkDirect').disabled=false;$('bulkDirectError').textContent=message;$('bulkDirectError').hidden=false;
}
function bulkDirectQueued(added,skipped){
  $('queueBulkDirect').disabled=false;$('bulkDirectLinks').value='';$('bulkWifi').checked=false;$('bulkWhen').value='';reset();page('library');
  notice(added+' queued'+(skipped?' · '+skipped+' already saved or queued':''));
}
function showDirectFile(name,host,cleartext){
  clearPreview();data=null;$('directName').textContent=name;$('directHost').textContent=host;
  $('directCleartext').hidden=!cleartext;$('directChecksum').value='';$('directSpeed').value='0';$('directWifi').checked=false;$('directWhen').value='';$('directError').hidden=true;
  $('directDownload').disabled=false;stage('directResult');
}
function directQueueError(message){
  $('directDownload').disabled=false;
  if(view!=='directResult')return;
  $('directError').textContent=message;$('directError').hidden=false;
}
function directQueued(id){reset();page('library');openJob(id);}
$('directDownload').onclick=()=>{
  const hash=$('directChecksum').value.trim();
  if(hash&&!/^[0-9a-f]{64}$/i.test(hash)){directQueueError('Enter a 64-character SHA-256 or leave it blank.');return;}
  $('directDownload').disabled=true;$('directError').hidden=true;Mobile.downloadDirect(hash,Number($('directSpeed').value),$('directWifi').checked,scheduledFileTime('directWhen'));
};
function showMedia(media){clearPreview();data=media;socialCaption=false;$('sourceBrand').hidden=!media.platform;if(media.platform)$('sourceBrand').src='brands/'+media.platform+'.png';if(Array.isArray(media.socialItems)){stage('socialResult');renderSocial(media);return;}$('thumb').parentNode.classList.toggle('music-thumb',Array.isArray(media.musicQualities));musicQuality='original';selection={video:0,audio:0};mode=media.video.length?'video':'audio';$('videoTitle').textContent=media.title;$('metadata').textContent=[media.channel,media.album,duration(media.duration)].filter(Boolean).join(' · ');const img=$('thumb');img.hidden=true;img.onload=()=>{img.hidden=false;};img.onerror=()=>{img.hidden=true;};img.src=media.thumbnail;stage('result');renderFormats();}
function qualityLabel(id){if(id==='original')return 'Original quality';if(id==='flac')return 'Lossless conversion · FLAC';const [f,b]=id.split('-');return (simpleQuality[id]?simpleQuality[id]+' · ':'')+f.toUpperCase()+' '+(b==='original'?'Original':b+' kbps');}
let playlistEnqueue=false,enqueueLocked=false,enqueueTimeout;
function queueChoice(index,keepPlaylist){
  if(!data||enqueueLocked)return;
  enqueueLocked=true;playlistEnqueue=keepPlaylist;
  document.querySelectorAll('.playlist-download,#download').forEach(b=>b.disabled=true);
  Mobile.download(mode,index,musicQuality,JSON.stringify({...musicExtras,socialCaption}));
  clearTimeout(enqueueTimeout);enqueueTimeout=setTimeout(()=>{enqueueLocked=false;playlistEnqueue=false;document.querySelectorAll('.playlist-download,#download').forEach(b=>b.disabled=false);},3000);
}
function renderFormats(){
  const opts=data[mode];const list=$('choices');list.textContent='';if(data.platform){const label=el('label','extra-option social-extras'),cb=el('input');cb.type='checkbox';cb.checked=socialCaption;cb.onchange=()=>socialCaption=cb.checked;label.append(cb,el('span','','Save post text (.txt)'));list.append(label);}
  for(const key of ['video','audio']){$(key+'Mode').disabled=!data[key].length;$(key+'Mode').setAttribute('aria-pressed',String(key===mode));}
  const music=Array.isArray(data.musicQualities),batchIndex=music?opts.findIndex(o=>o.mode==='batch'):-1;
  const playlist=batchIndex>=0;
  $('result').classList.toggle('playlist-result',playlist);
  $('download').closest('.downloadbar').hidden=playlist;
  $('choices').classList.toggle('playlist-choices',playlist);
  if(music){
    const trigger=el('button','option quality-trigger');trigger.id='qualityTrigger';trigger.type='button';trigger.setAttribute('aria-haspopup','dialog');const label=el('span','quality-text');label.append(el('small','','Audio quality'),el('strong','',simpleQuality[musicQuality]||qualityTechnical(musicQuality)),el('small','',qualityTechnical(musicQuality)));trigger.append(label,icon('right'));trigger.onclick=openQuality;list.append(trigger);
    const extras=el('details','music-extras');extras.append(el('summary','','Lyrics and cover options'));
    for(const [key,label] of [['cover','Embed cover artwork'],['lyrics','Embed lyrics'],['lrc','Save synced lyrics (.lrc)'],['txt','Save plain lyrics (.txt)'],['jpg','Save cover image (.jpg)']]){
      const r=el('label','extra-option'),c=el('input');c.type='checkbox';c.checked=musicExtras[key];c.onchange=()=>musicExtras[key]=c.checked;r.append(c,el('span','',label));extras.append(r);
    }
    list.append(extras);
  }
  if(playlist){
    const songs=opts.map((o,i)=>({o,i})).filter(v=>v.o.mode==='music');
    const all=el('button','primary playlist-download playlist-all');all.type='button';all.id='playlistDownloadAll';all.disabled=enqueueLocked;
    all.append(icon('down'),el('span','','Download all '+songs.length+' tracks'),icon('arrow'));all.onclick=()=>queueChoice(batchIndex,false);list.append(all);
    const head=el('div','playlist-heading');head.append(el('h3','','Playlist tracks'),el('small','',songs.length+' listed tracks'));list.append(head);
    const tracks=el('div','playlist-tracks');
    for(const {o,i} of songs){
      const row=el('div','playlist-track'),tile=jobThumbnail({option:o,thumbnail:o.track&&o.track.artwork}),text=el('div','playlist-track-text');row.dataset.trackIndex=i;
      text.append(el('strong','',o.label),el('small','',o.detail||''));const button=el('button','playlist-download playlist-single');button.type='button';button.disabled=enqueueLocked;button.setAttribute('aria-label','Download '+o.label);button.append(icon('down'));button.onclick=()=>queueChoice(i,true);row.append(tile,text,button);tracks.append(row);
    }
    list.append(tracks);$('count').textContent=songs.length+' tracks';return;
  }
  const updateChosen=()=>{$('chosen').textContent=music?qualityLabel(musicQuality)+' · '+opts[selection[mode]].label:opts[selection[mode]].label;};
  $('count').textContent=opts.length+(opts.length===1?' option':' options');
  opts.forEach((o,i)=>{const row=el('button','option');row.type='button';row.setAttribute('role','radio');row.setAttribute('aria-checked',String(i===selection[mode]));
    const description=el('span');description.append(el('strong','',o.label),el('small','',o.detail));row.append(el('span','radio'),description,el('small','size',size(o.bytes)));
    row.onclick=()=>{selection[mode]=i;const previous=list.querySelector('[aria-checked=true]');if(previous)previous.setAttribute('aria-checked','false');row.setAttribute('aria-checked','true');updateChosen();};list.append(row);});
  updateChosen();$('download').disabled=false;
}
function playlistArtworkReady(url,index,trackUrl,art){
  // Ignore stale responses after a user changes links. Update the model as well as the DOM.
  if(!data||data.url!==url||!Number.isInteger(index)||index<0)return;
  const o=data.audio[index];
  if(!o||o.mode!=='music'||!o.track||o.track.trackUrl!==trackUrl||!art)return;
  o.track.artwork=art;
  const row=$('choices').querySelector('.playlist-track[data-track-index="'+index+'"]');
  if(row){const tile=row.querySelector('.media-art');if(tile)tile.replaceWith(jobThumbnail({option:o,thumbnail:art}));}
}
function empty(full){const row=el('div','empty');const tile=el('span','tile');tile.append(icon('tray'));const box=el('div');box.append(el('strong','','No downloads yet'),el('p','',full?'Paste or share a YouTube or Spotify link to get started.':'Your saved videos and audio will appear here.'));row.append(tile,box);return row;}
// A YouTube audio-only download still uses its original video thumbnail.
function jobMedia(j){
  if(j.option.mode==='direct')return {kind:'file',source:j.channel||'Direct file',creator:''};
  const music=j.option.mode==='music',track=j.option.track||{},platform=j.option.platform;
  const kind=music?(j.option.catalogueSource?'youtube':'spotify'):['instagram','x','whatsapp'].includes(platform)?platform:'youtube';
  const source={spotify:'Spotify',youtube:'YouTube',instagram:'Instagram',x:'X',whatsapp:'WhatsApp'}[kind];
  return {kind,source,creator:String(music?(track.artist||j.option.detail||''):(j.channel||'')).trim()};
}
function jobThumbnail(j){
  const m=jobMedia(j),tile=el('span','tile media-art '+m.kind+'-art');
  if(['instagram','x','whatsapp'].includes(m.kind)){const brand=el('img','job-brand');brand.src='brands/'+m.kind+'.png';brand.alt='';tile.append(brand);}else tile.append(icon(m.kind==='file'?'folder':m.kind==='youtube'?'video':'audio'));
  if(j.thumbnail){const img=el('img','job-cover');img.alt='';img.onerror=()=>img.remove();img.src=j.thumbnail;tile.append(img);}
  return tile;
}
let cancelTarget=null;
function askCancel(j){
  if(!j||!['active','queued','paused'].includes(j.state))return;
  cancelTarget=j.id;$('cancelName').textContent=j.title;$('cancelDialog').hidden=false;$('keepDownload').focus();
}
let musicConfirmAction=null,musicConfirmFocus=null;
function confirmMusic(title,message,action){
 musicConfirmAction=action;musicConfirmFocus=document.activeElement;
 $('musicConfirmTitle').textContent=title;$('musicConfirmMessage').textContent=message;$('musicConfirmDialog').hidden=false;$('musicConfirmNo').focus();
}
function dismissMusicConfirm(){
 musicConfirmAction=null;$('musicConfirmDialog').hidden=true;
 if(musicConfirmFocus&&musicConfirmFocus.isConnected)musicConfirmFocus.focus();musicConfirmFocus=null;
}
$('musicConfirmNo').onclick=dismissMusicConfirm;
$('musicConfirmYes').onclick=()=>{const run=musicConfirmAction;dismissMusicConfirm();if(run)run();};
$('musicConfirmDialog').onclick=e=>{if(e.target===$('musicConfirmDialog'))dismissMusicConfirm();};
function dismissCancel(){cancelTarget=null;$('cancelDialog').hidden=true;}
$('keepDownload').onclick=dismissCancel;
$('cancelDialog').onclick=e=>{if(e.target===$('cancelDialog'))dismissCancel();};
$('confirmCancel').onclick=()=>{
  const id=cancelTarget;dismissCancel();if(!id)return;
  try{Mobile.cancel(id);notice('Cancellation requested…');}catch{notice('Could not request cancellation. Try again.');}
  setTimeout(refreshJobs,150);
};
function jobRow(j,snap){
  const m=jobMedia(j),row=el('article','job '+m.kind+'-job'),line=el('div','jobrow'),tile=jobThumbnail(j);row.dataset.job=j.id;row.dataset.state=j.state;
  const live=j.progress||{},info=el('div','info'),status={done:'Saved to Downloads/Linkdrop',failed:'Failed',canceled:'Canceled',canceling:'Canceling…',paused:'Paused',pausing:'Pausing…',queued:'Waiting in queue',active:live.phase||'Starting'};
  const name=el('strong','job-title',j.title);name.title=j.title;info.append(name);
  info.append(el('p','job-source',[m.source,m.creator].filter(Boolean).join(' · ')),el('p','status',[j.option.label,status[j.state],j.state==='queued'&&j.priority?'Priority':''].filter(Boolean).join(' · ')));
  const openDetails=el('button','job-info-button');openDetails.type='button';openDetails.setAttribute('aria-label','View download details for '+j.title);openDetails.append(tile,info);openDetails.onclick=()=>openJob(j.id);line.append(openDetails);
  const more=el('button','job-menu');more.type='button';more.setAttribute('aria-label','Download actions for '+j.title);more.setAttribute('aria-expanded','false');more.append(icon('more'));line.append(more);row.append(line);
  const menu=el('div','job-actions');menu.hidden=true;
  if(m.kind==='file'&&['active','queued','paused'].includes(j.state)){
    const paused=j.state==='paused',control=el('button','smallbtn',paused?'Resume download':'Pause download');
    control.type='button';control.onclick=()=>{menu.hidden=true;more.setAttribute('aria-expanded','false');directPause(j);};menu.append(control);
  }
  if(m.kind==='file'&&j.state==='queued'){
    const priority=el('button','smallbtn',j.priority?'Remove priority':'Prioritize download');
    priority.type='button';priority.onclick=()=>{Mobile.prioritizeDirect(j.id,!j.priority);setTimeout(refreshJobs,150);};menu.append(priority);
  }
  const action=j.state==='done' ?'Open file':['failed','canceled'].includes(j.state)?'Retry download':j.state==='canceling'?'Canceling…':j.state==='pausing'?'Pausing…':'Cancel download';
  const actionButton=el('button','smallbtn',action);actionButton.type='button';actionButton.disabled=['canceling','pausing'].includes(j.state);actionButton.onclick=()=>{menu.hidden=true;more.setAttribute('aria-expanded','false');if(j.state==='done')Mobile.open(j.id);else if(['failed','canceled'].includes(j.state)){if(j.option.platform==='whatsapp'){notice('Open Status Saver to save this file again.');}else Mobile.retry(j.id);}else askCancel(j);setTimeout(refreshJobs,150);};menu.append(actionButton);
  more.onclick=()=>{menu.hidden=!menu.hidden;more.setAttribute('aria-expanded',String(!menu.hidden));};
  if(j.state==='active'){const track=el('div','track'),bar=el('span');track.setAttribute('role','progressbar');track.setAttribute('aria-label','Download progress');track.append(bar);const meta=el('div','job-metrics');meta.append(el('span','job-percent'),el('span','job-speed'));row.append(track,meta);patchProgress(row,j);}
  if(['queued','paused'].includes(j.state)&&j.message)row.append(el('p','status queue-note',j.message));
  if(['failed','done'].includes(j.state)&&j.message)row.append(el('p','err',j.message));row.append(menu);
  row.onclick=e=>{if(!e.target.closest('button')&&!e.target.closest('.job-actions'))openJob(j.id);};return row;
}
function patchProgress(row,j){const p=j.progress||{},status=row.querySelector('.status'),track=row.querySelector('.track');if(!track)return;const known=Number.isFinite(p.percent)&&p.percent>=0;status.textContent=[j.option.label,p.phase||'Preparing'].filter(Boolean).join(' · ');track.classList.toggle('indeterminate',!known);track.firstChild.style.width=known?Math.max(0,Math.min(100,p.percent))+'%':'';if(known)track.setAttribute('aria-valuenow',p.percent);else track.removeAttribute('aria-valuenow');row.querySelector('.job-percent').textContent=known?p.percent+'%':'Working…';row.querySelector('.job-speed').textContent=p.speed||'';}
function refreshJobs(){let str;try{str=Mobile.jobs();}catch{return;}if(str===jobsKey)return;jobsKey=str;let snap;try{snap=JSON.parse(str);}catch{return;}const jobs=(snap.jobs||[]).slice().reverse();latestJobs=jobs;if(currentJobId)drawJob();
  const busy=jobs.filter(j=>['active','queued','canceling','pausing'].includes(j.state));$('busyCount').hidden=!busy.length;$('busyCount').textContent=busy.length;
  for(const [id,all] of [['recentList',false],['allList',true]]){
    const list=$(id);if(!jobs.length){list.replaceChildren(empty(all));continue;}
    const old=new Map([...list.children].map(row=>[row.dataset.job||row.dataset.group,row])),keep=new Set();let pos=0;
    function insert(row){keep.add(row);if(list.children[pos]!==row)list.insertBefore(row,list.children[pos]||null);pos++;}
    function group(label,items){if(!items.length)return;if(all){const key='group-'+label;let heading=old.get(key);if(!heading){heading=el('h3','job-group');heading.dataset.group=key;}heading.textContent=label+' ('+items.length+')';insert(heading);}
      items.forEach(j=>{let row=old.get(j.id);if(!row||row.dataset.state!==j.state||row.dataset.priority!==String(!!j.priority)||row.dataset.message!==(j.message||'')){const next=jobRow(j,snap);next.dataset.priority=String(!!j.priority);next.dataset.message=j.message||'';next.dataset.thumbnail=j.thumbnail||'';if(row)row.replaceWith(next);row=next;}else{
        if(row.dataset.thumbnail!==(j.thumbnail||'')){row.querySelector('.media-art').replaceWith(jobThumbnail(j));row.dataset.thumbnail=j.thumbnail||'';}
        patchProgress(row,j);
      }insert(row);});}
    if(all){group('In progress',busy);group('Paused',jobs.filter(j=>j.state==='paused'));group('Completed',jobs.filter(j=>j.state==='done'));group('Needs attention',jobs.filter(j=>['failed','canceled'].includes(j.state)));}else group('',jobs.slice(0,2));
    [...list.children].forEach(row=>{if(!keep.has(row))row.remove();});
  }
}
let expandedJobTitle=false;
function closeJob(){currentJobId=null;expandedJobTitle=false;$('jobOverlay').hidden=true;document.body.classList.remove('detail-open');$('jobDetails').dataset.key='';}
function openJob(id){if(currentJobId!==id)expandedJobTitle=false;currentJobId=id;$('jobOverlay').hidden=false;document.body.classList.add('detail-open');try{latestJobs=(JSON.parse(Mobile.jobs()).jobs||[]);}catch{}$('jobDetails').dataset.key='';drawJob();}
function directPause(job){
  if(job.state==='paused')Mobile.resumeDirect(job.id);else Mobile.pauseDirect(job.id);
  setTimeout(refreshJobs,150);
}
function drawJob(){
 const j=latestJobs.find(v=>v.id===currentJobId),root=$('jobDetails');if(!j){root.replaceChildren(el('p','','Download not found'));return;}
 const p=j.state==='done'?(j.summary||{}):(j.progress||{}),assets=j.assets||{},music=j.option.mode==='music',audio=['audio','extract','music','socialAudio'].includes(j.option.mode),phase=p.phase||'',done=j.state==='done',active=j.state==='active',direct=j.option.mode==='direct';
 // Use real worker milestones. Unknown durations never receive artificial percentages.
 const split=!audio&&String(j.option.selector||'').includes('+');
 const matchFailed=music&&j.state==='failed'&&String(j.message||'').includes('(LD-MATCH)'),fallback=music&&phase.includes('Advanced song matching');
 const steps=direct?['Link verified','Downloading file','Saving to device']:j.option.platform&&j.option.mode!=='music'?['Link or local media verified','Downloading media','Saving to device']:music?['Link verified',fallback?'Advanced song matching':'Matching song found','Downloading audio','Converting audio format','Finding lyrics','Embedding album artwork','Embedding lyrics','Verifying saved metadata','Saving to device']:split?['Link verified','Downloading video','Downloading audio','Merging video and audio','Saving to device']:['Link verified',audio?'Downloading audio':'Downloading video','Finishing media','Saving to device'];
 let index=0;
 if(active){index=music?((phase.includes('Finding matching')||fallback)?1:phase.includes('Downloading')||phase.includes('download slot')||phase.includes('retrying')?2:phase.includes('final processing')||phase.includes('Finishing')||phase.includes('Preparing audio')||phase.includes('Adding song')?3:phase.includes('Finding lyrics')?4:phase.includes('Embedding album')||phase.includes('Adding cover')?5:phase.includes('Embedding lyrics')?6:phase.includes('Verifying saved')?7:phase.includes('Saving')?8:1):(split?(phase.includes('Saving')?4:phase.includes('Merging')||phase.includes('Finishing')||phase.includes('final processing')?3:phase.includes('Downloading audio')?2:1):(phase.includes('Saving')?3:phase.includes('Finishing')||phase.includes('final processing')?2:1));}
 if(active&&direct)index=/sav/i.test(phase)?2:1;
 if(active&&j.option.platform&&j.option.mode!=='music')index=phase.includes('Saving')?2:1;
 if(done)index=steps.length;
 const key=JSON.stringify([j.id,j.state,phase,j.message,assets,done?j.summary:null]);
 if(root.dataset.key===key){if(root.dataset.thumbnail!==(j.thumbnail||'')){const tile=root.querySelector('.detail-media .media-art');if(tile)tile.replaceWith(jobThumbnail(j));root.dataset.thumbnail=j.thumbnail||'';}patchDetail(root,p);return;}root.dataset.key=key;root.dataset.thumbnail=j.thumbnail||'';
 const oldScroll=root.scrollTop;root.replaceChildren();
 const m=jobMedia(j),head=el('div','detail-media '+m.kind+'-detail'),tile=jobThumbnail(j),title=el('div','detail-media-text'),name=el('h3','detail-title',j.title);
 name.id='detailMediaTitle';name.title=j.title;name.classList.toggle('expanded',expandedJobTitle);title.append(name);
 const expand=el('button','detail-title-toggle',expandedJobTitle?'Show less':'Show full title');expand.type='button';expand.setAttribute('aria-controls',name.id);expand.setAttribute('aria-expanded',String(expandedJobTitle));expand.hidden=true;
 expand.onclick=()=>{expandedJobTitle=!expandedJobTitle;name.classList.toggle('expanded',expandedJobTitle);expand.textContent=expandedJobTitle?'Show less':'Show full title';expand.setAttribute('aria-expanded',String(expandedJobTitle));};
 title.append(expand);
 if(m.kind==='spotify'&&m.creator)title.append(el('p','detail-creator',m.creator));
 title.append(el('p','detail-source',[m.source,m.kind==='youtube'?m.creator:'',j.option.label].filter(Boolean).join(' · ')),
   el('p','detail-status',done?'Download complete':j.state==='queued'?'Waiting in queue':active?phase:j.state==='canceling'?'Canceling…':j.state==='pausing'?'Pausing…':j.state==='paused'?'Paused':j.state==='failed'?'Download failed':'Canceled'));
 head.append(tile,title);root.append(head);
 // Measure the clamped title itself, rather than guessing from character count.
 expand.hidden=!expandedJobTitle&&name.scrollHeight<=name.clientHeight+1;

 const timeline=el('div','detail-timeline');
 steps.forEach((label,i)=>{
   let state=i<index?'complete':i===index&&active?'current':'waiting';
   if(['queued','failed','canceled','canceling','paused','pausing'].includes(j.state))state=i===0?'complete':'waiting';
   if(matchFailed&&i===1)state='warning';
   if(music&&i===4&&j.option.extras&&j.option.extras.lyrics===false&&j.option.extras.lrc===false&&j.option.extras.txt===false)state='skipped';
   if(done&&music&&i===4&&assets.lyrics==='unavailable')state='warning';
   if(music&&i===5&&assets.cover==='skipped')state='skipped';
   if(done&&music&&i===5&&assets.cover==='unavailable')state='warning';
   if(music&&i===6&&assets.embeddedLyrics==='skipped')state='skipped';
   if(music&&i===6&&['failed','unverified','unavailable'].includes(assets.embeddedLyrics))state='warning';
   if(done&&music&&i===7&&['failed','unverified'].includes(assets.embeddedLyrics))state='warning';
   const row=el('div','detail-step '+state),dot=el('span','step-dot');if(state==='complete')dot.append(icon('check'));else if(state==='warning')dot.textContent='!';else if(state==='skipped')dot.textContent='–';
   const body=el('div','step-body');body.append(el('strong','',label),el('small','',state==='complete'?'Complete':state==='current'?(phase||'Processing'):state==='warning'?(matchFailed&&i===1?'No confident match after advanced search':'Optional item unavailable'):state==='skipped'?'Not requested':'Waiting'));
   if(state==='current'&&phase.includes('Downloading')){const bar=el('div','track'),fill=el('span');bar.append(fill);if(p.percent>=0)fill.style.width=p.percent+'%';else bar.classList.add('indeterminate');body.append(bar);body.append(el('small','detail-percent',p.percent>=0?p.percent+'%':''));}
   row.append(dot,body);timeline.append(row);
 });root.append(timeline);
 if(done&&p.engine)root.append(el('p','detail-source',p.engine));
 if(done&&Number(p.transferSeconds)>=0&&p.transferBytes>0)root.append(el('p','detail-source','Network transfer: '+p.transferSeconds+' sec · '+(p.transferBytes/1000000).toFixed(2)+' MB'));
 if(active||done&&j.summary){const metrics=el('div','detail-metrics');for(const [label,value] of [[done?'Avg. speed':phase.startsWith('Downloading')?'Speed':'Last speed',p.speed],[done?'Final size':'Downloaded',p.downloaded],[done?'Total time':'Time left',p.eta]]){const col=el('div');col.append(el('strong','',value||'—'),el('small','',label));metrics.append(col);}root.append(metrics);}
 if(done&&music){const report=el('div','detail-report');report.append(el('h3','','Saved music extras'));const names={embeddedLyrics:'Embedded lyrics',lrc:'Synced lyrics (.lrc)',txt:'Plain lyrics (.txt)',cover:'Album artwork',jpg:'Separate cover (.jpg)'};Object.entries(names).forEach(([k,label])=>{const v=assets[k];if(v){const r=el('div','report-row');r.append(el('span','',label),el('strong','',v));report.append(r);}});if(assets.lyricsSource)report.append(el('small','','Lyrics source: '+assets.lyricsSource));if(assets.lyricsError)report.append(el('small','',assets.lyricsError));if(assets.embedError)report.append(el('p','detail-warning',assets.embedError));if(assets.repair)report.append(el('p','',assets.repair));
 if(['failed','unverified','unavailable'].includes(assets.embeddedLyrics)&&(assets.lrc==='saved'||assets.txt==='saved')){const repair=el('button','primary repair-lyrics','Repair lyrics');repair.type='button';repair.onclick=()=>{confirmMusic('Repair lyrics?','A repaired copy will be created. Your original audio will be kept.',()=>{repair.disabled=true;repair.textContent='Repairing lyrics…';Mobile.repairLyrics(j.id);});};report.append(repair);}if(!Object.keys(assets).length)report.append(el('p','','No verification report for this older download.'));root.append(report);}
 if(direct&&['active','queued'].includes(j.state)){
   const pause=el('button','smallbtn','Pause download');pause.type='button';pause.onclick=()=>directPause(j);root.append(pause);
 }
 if(j.message)root.append(el('p','detail-warning',j.message));
 if(matchFailed&&Array.isArray(j.matchSuggestions)&&j.matchSuggestions.length){
    const suggestions=el('div','detail-report');suggestions.append(el('h3','','Suggested recordings'),el('p','','Automatic matching was uncertain. Review the title, artist and duration before choosing.'));
    for(const c of j.matchSuggestions){if(!/^[A-Za-z0-9_-]{11}$/.test(c.id))continue;
      const choice=el('button','music-search-result');const copy=el('span','music-search-copy');
      copy.append(el('strong','',c.title),el('small','',[c.artist,c.duration?duration(c.duration):''].filter(Boolean).join(' · ')));
      choice.append(copy,icon('right'));choice.onclick=()=>{confirmMusic('Use this recording?',c.title+' · '+(c.artist||'Unknown artist'),()=>{Mobile.chooseMusicSource(j.id,'https://www.youtube.com/watch?v='+c.id);setTimeout(refreshJobs,150);});};suggestions.append(choice);
    }root.append(suggestions);
  }
  if(matchFailed&&String(j.message||'').includes('Choose a permitted direct YouTube link')){
   const manual=el('button','smallbtn','Choose matching audio');manual.type='button';
   const form=el('div','detail-report');form.hidden=true;
   const field=el('input','');field.type='url';field.placeholder='https://www.youtube.com/watch?v=…';field.setAttribute('aria-label','Matching YouTube video link');field.autocomplete='off';
   const hint=el('p','','Paste a direct YouTube link for the same recording that you have permission to download.');
   const submit=el('button','primary','Use this source');submit.type='button';
   submit.onclick=()=>{if(!field.value.trim()){notice('Enter a direct YouTube video link.');return;}Mobile.chooseMusicSource(j.id,field.value.trim());setTimeout(refreshJobs,150);};
   manual.onclick=()=>{form.hidden=!form.hidden;if(!form.hidden)field.focus();};
   form.append(hint,field,submit);root.append(manual,form);
 }
 $('jobAction').disabled=['canceling','pausing'].includes(j.state);
 $('jobAction').textContent=done?'Open file':j.state==='canceling'?'Canceling…':j.state==='pausing'?'Pausing…':j.state==='paused'?'Resume download':active||j.state==='queued'?'Cancel download':'Retry download';
 $('jobAction').onclick=()=>{if(done)Mobile.open(j.id);else if(j.state==='paused')directPause(j);else if(active||j.state==='queued')askCancel(j);else if(!['canceling','pausing'].includes(j.state))Mobile.retry(j.id);};
 root.scrollTop=oldScroll;
}
$('closeJob').onclick=closeJob;$('jobOverlay').onclick=e=>{if(e.target===$('jobOverlay'))closeJob();};
let playlistSyncBusy=false;
function renderSavedPlaylists(){
 const root=$('savedPlaylists');root.replaceChildren();let items=[];
 try{items=JSON.parse(Mobile.savedPlaylists()||'[]');}catch{}
 if(!items.length){root.append(el('p','music-search-status','Download a public Spotify playlist to save it for future sync.'));return;}
 for(const p of items){
   const row=el('div','trackrow music-search-result');const text=el('span','music-search-copy');text.append(el('strong','',p.title),el('small','','Refresh available tracks · '+p.quality));
   const b=el('button','smallbtn','Sync');b.disabled=playlistSyncBusy;b.onclick=()=>{if(playlistSyncBusy)return;playlistSyncBusy=true;renderSavedPlaylists();Mobile.syncPlaylist(p.url);};row.append(text,b);root.append(row);
 }
}
function playlistSyncFinished(){playlistSyncBusy=false;renderSavedPlaylists();}
$('repairMusicBatch').onclick=()=>{
 const ids=latestJobs.filter(j=>j.state==='done'&&j.option&&j.option.mode==='music').slice(0,50).map(j=>j.id);
 if(!ids.length){notice('No completed music downloads.');return;}
 confirmMusic('Repair downloaded music?','Repair metadata for '+ids.length+' tracks. Original files remain unchanged.',()=>{$('repairMusicBatch').disabled=true;Mobile.repairMusicBatch(JSON.stringify(ids));});
};
function batchRepairFinished(){$('repairMusicBatch').disabled=false;}
function repairFinished(){const b=document.querySelector('.repair-lyrics');if(b){b.disabled=false;b.textContent='Repair lyrics';}}
function patchDetail(root,p){const track=root.querySelector('.current .track');if(track){const known=Number.isFinite(p.percent)&&p.percent>=0;track.classList.toggle('indeterminate',!known);track.firstChild.style.width=known?p.percent+'%':'';const label=root.querySelector('.detail-percent');if(label)label.textContent=known?p.percent+'%':'';}const values=root.querySelectorAll('.detail-metrics strong');[p.speed,p.downloaded,p.eta].forEach((v,i)=>{if(values[i])values[i].textContent=v||'—';});}
function enqueued(added=1,skipped=0){const keep=playlistEnqueue;clearTimeout(enqueueTimeout);enqueueLocked=false;playlistEnqueue=false;
 const result=skipped?added+' added · '+skipped+' already saved or queued':added+' added to downloads';
 if(keep&&data){renderFormats();refreshJobs();notice(result);return;}
 $('link').value='';reset();page('capture');notice(result);$('download').disabled=false;}
function help(open){$('overlay').hidden=!open;if(open){$('close').focus();}else{$('help').focus();}}
function goBack(){if(!$('exploreQualityOverlay').hidden){closeExploreQuality();return true;}if(tab==='explore'&&musicBrowseCurrent){$('musicBrowseBack').click();return true;}if(!$('musicConfirmDialog').hidden){dismissMusicConfirm();return true;}if(window.statusBackHandler&&statusBackHandler())return true;if(!$('cancelDialog').hidden){dismissCancel();return true;}if(!$('jobOverlay').hidden){closeJob();return true;}if(!$('qualityOverlay').hidden){closeQuality();return true;}if(!$('updatePrompt').hidden){dismissUpdatePrompt();return true;}if(!$('overlay').hidden){help(false);return true;}if(tab==='library'||tab==='updates'||tab==='explore'){page('capture');return true;}if(view!=='home'){reset();return true;}return false;}
$('navExplore').onclick=()=>page('explore');$('navLink').onclick=()=>page('capture');$('navLib').onclick=$('all').onclick=()=>page('library');
$('help').onclick=()=>help(true);$('close').onclick=$('gotit').onclick=()=>help(false);$('overlay').onclick=e=>{if(e.target===$('overlay'))help(false);};
document.addEventListener('keydown',e=>{if($('overlay').hidden)return;if(e.key==='Escape')help(false);if(e.key==='Tab'){if(e.shiftKey&&document.activeElement===$('close')){e.preventDefault();$('gotit').focus();}else if(!e.shiftKey&&document.activeElement===$('gotit')){e.preventDefault();$('close').focus();}}});
$('linkform').onsubmit=e=>{e.preventDefault();analyze();};$('change').onclick=reset;$('paste').onclick=()=>Mobile.paste();$('tryLookup').onclick=analyze;
for(const m of ['video','audio'])$(m+'Mode').onclick=()=>{mode=m;renderFormats();};
$('download').onclick=()=>{if(!data||$('download').disabled)return;queueChoice(selection[mode],false);};
$('parallel').value=String(Mobile.getParallel());$('parallel').onchange=()=>Mobile.setParallel(Number($('parallel').value));
const transport=$('videoTransport');if(typeof Mobile.getVideoTransport==='function'){transport.value=Mobile.getVideoTransport();transport.querySelector('[value=tls]').disabled=!Mobile.supportsTlsAria();transport.querySelector('[value=cronet]').disabled=!Mobile.supportsCronet();transport.onchange=()=>Mobile.setVideoTransport(transport.value);}else transport.disabled=true;
$('fastMetered').checked=Mobile.getFastMetered()===true;$('fastMetered').onchange=()=>Mobile.setFastMetered($('fastMetered').checked);
$('link').addEventListener('paste',()=>{clearTimeout(pasteTimer);pasteTimer=setTimeout(()=>{if(/(?:youtu\.be|youtube\.com|open\.spotify\.com|instagram\.com|x\.com|twitter\.com)/i.test($('link').value))analyze();},100);});
let availableUpdate=null,updateChannel='stable',updateState='idle',pendingPopup=false,popupSeen=0,lastBytes=0,lastStamp=0,updateRate=0;
function updateSettings(){try{return JSON.parse(Mobile.updateSettings())||{};}catch{return {};}}
function syncUpdateSettings(){const s=updateSettings();$('installedVersion').textContent=s.version?'v'+s.version:'—';$('autoUpdates').checked=s.auto!==false;$('updateNotify').checked=s.notify!==false;$('updateWifi').checked=!!s.wifi;updateChannel=s.channel==='beta'?'beta':'stable';popupSeen=Math.max(popupSeen,Number(s.popupSeen)||0);paintChannel();}
function paintChannel(){$('installedChannel').textContent=updateChannel==='beta'?'Beta release':'Stable release';$('channelStable').setAttribute('aria-checked',String(updateChannel==='stable'));$('channelBeta').setAttribute('aria-checked',String(updateChannel==='beta'));}
function openUpdates(){if(!$('overlay').hidden)help(false);dismissUpdatePrompt();page('updates');syncUpdateSettings();}
function updateLocked(){return ['checking','downloading','verifying','canceling'].includes(updateState);}
function saveUpdateSettings(){Mobile.setUpdateSettings(JSON.stringify({auto:$('autoUpdates').checked,notify:$('updateNotify').checked,wifi:$('updateWifi').checked,channel:updateChannel}));}
for(const id of ['autoUpdates','updateNotify','updateWifi'])$(id).onchange=saveUpdateSettings;
function changeChannel(c){if(updateLocked()||c===updateChannel)return;updateChannel=c;paintChannel();saveUpdateSettings();clearUpdate();updateStatus('Settings saved.');Mobile.checkUpdate();}
$('channelStable').onclick=()=>changeChannel('stable');$('channelBeta').onclick=()=>changeChannel('beta');
function updateStatus(msg){$('updateMessage').hidden=!msg;$('updateMessage').textContent=msg;}
function updateIndicators(){$('quickUpdateDot').hidden=$('navUpdateDot').hidden=!availableUpdate;}
function setUpdateState(s){updateState=s;const locked=updateLocked(),trans=['downloading','verifying','canceling'].includes(s);$('checkUpdate').disabled=locked;$('channelStable').disabled=$('channelBeta').disabled=locked;$('getUpdate').hidden=trans||s==='ready';$('getUpdate').disabled=locked;$('installUpdate').hidden=s!=='ready';$('updateVerified').hidden=s!=='ready';$('updateTransfer').hidden=!trans;$('cancelUpdate').hidden=s!=='downloading'&&s!=='canceling';$('cancelUpdate').disabled=s==='canceling';$('laterUpdate').hidden=trans;$('updateDownloadLabel').textContent=s==='paused'?'Resume download':'Download update';$('updateHeroStatus').textContent=s==='current'?"You're up to date":s==='ready'?'Update verified':availableUpdate?'Update available':'Official LinkDrop release';}
function clearUpdate(){availableUpdate=null;pendingPopup=false;$('updateOffer').hidden=true;dismissUpdatePrompt();updateIndicators();setUpdateState('idle');}
function updateChecking(){if(updateLocked())return;setUpdateState('checking');updateStatus('Checking for updates…');}
function updateFailed(msg){if(!availableUpdate)setUpdateState('idle');else setUpdateState('available');updateStatus(msg);}
function noUpdate(){clearUpdate();setUpdateState('current');updateStatus('You have the latest compatible version.');}
function formatUpdateSize(n){return Number.isFinite(n)&&n>=0?(n>=1e6?(n/1e6).toFixed(1)+' MB':(n/1000).toFixed(1)+' KB'):'—';}
function notesInto(node,notes){node.replaceChildren();const lines=String(notes||'See release details on GitHub.').split(/\r?\n/).map(s=>s.trim()).filter(Boolean).slice(0,20);for(const line of lines){const r=el('div','update-note');r.append(icon('check'),el('span','',line.replace(/^[-*]\s+/,'')));node.append(r);}}
function showUpdate(info,automatic=false,verified=false){if(!info||!info.versionCode)return;const same=availableUpdate&&availableUpdate.versionCode===info.versionCode;if(same&&['downloading','verifying','canceling','ready'].includes(updateState))return;availableUpdate=info;$('updateOffer').hidden=false;$('newVersion').textContent='LinkDrop v'+info.versionName;$('updateMeta').textContent=(info.beta?'Beta':'Stable')+' release · '+formatUpdateSize(Number(info.size));notesInto($('releaseNotes'),info.notes);$('promptVersion').textContent='v'+info.versionName;$('promptMeta').textContent=$('updateMeta').textContent;notesInto($('promptNotes'),info.notes);updateIndicators();setUpdateState(verified?'ready':'available');updateStatus(verified?'Verified update ready.':'A new update is available.');if(automatic&&!verified&&Number(info.versionCode)>popupSeen)pendingPopup=true;maybeUpdatePopup();}
function dismissUpdatePrompt(){$('updatePrompt').hidden=true;}
function maybeUpdatePopup(){if(!pendingPopup||!availableUpdate||document.hidden||tab!=='capture'||view!=='home'||document.activeElement===$('link')||latestJobs.some(j=>['queued','active','canceling'].includes(j.state))||!$('overlay').hidden||!$('qualityOverlay').hidden||!$('jobOverlay').hidden)return;if(Number(availableUpdate.versionCode)<=popupSeen){pendingPopup=false;return;}pendingPopup=false;popupSeen=Number(availableUpdate.versionCode);Mobile.markUpdatePopup(popupSeen);$('updatePrompt').hidden=false;$('promptNow').focus();}
function beginUpdate(){if(!availableUpdate||updateLocked())return;lastBytes=lastStamp=updateRate=0;$('updateTrack').classList.add('indeterminate');$('updateTrack').firstChild.style.width='';$('updateTrack').removeAttribute('aria-valuenow');$('updatePhase').textContent='Downloading update';$('updatePercent').textContent='0%';for(const id of ['updateSpeed','updateBytes','updateEta'])$(id).textContent='—';setUpdateState('downloading');updateStatus('Downloading update…');Mobile.downloadUpdate();}
function updateProgress(bytes,total){if(updateState==='canceling')return;setUpdateState('downloading');const now=performance.now();if(lastStamp&&bytes>lastBytes){const rate=(bytes-lastBytes)*1000/Math.max(1,now-lastStamp);updateRate=updateRate?updateRate*.65+rate*.35:rate;}lastStamp=now;lastBytes=bytes;const pct=total>0?Math.min(100,Math.floor(100*bytes/total)):0;$('updateTrack').classList.toggle('indeterminate',total<=0);$('updateTrack').firstChild.style.width=pct+'%';$('updateTrack').setAttribute('aria-valuenow',pct);$('updatePercent').textContent=pct+'%';$('updateBytes').textContent=formatUpdateSize(bytes)+(total>0?' / '+formatUpdateSize(total):'');$('updateSpeed').textContent=updateRate>0?formatUpdateSize(updateRate)+'/s':'—';$('updateEta').textContent=updateRate>0&&total>0?Math.ceil(Math.max(0,total-bytes)/updateRate)+' sec':'—';}
function updateVerifying(){setUpdateState('verifying');$('updatePhase').textContent='Verifying update';$('updatePercent').textContent='';$('updateTrack').classList.add('indeterminate');$('updateTrack').firstChild.style.width='';$('updateTrack').removeAttribute('aria-valuenow');$('updateEta').textContent='Verifying';updateStatus('Checking APK integrity and signing certificate…');}
function updateReady(){setUpdateState('ready');updateStatus('Verified update ready.');}
function updateDownloadFailed(msg,paused=false){setUpdateState(paused?'paused':'available');updateStatus(msg);}
$('navUpdates').onclick=$('quickUpdates').onclick=openUpdates;
$('checkUpdate').onclick=()=>{updateChecking();Mobile.checkUpdate();};$('getUpdate').onclick=beginUpdate;$('installUpdate').onclick=()=>Mobile.installUpdate();$('cancelUpdate').onclick=()=>{setUpdateState('canceling');updateStatus('Canceling update download…');Mobile.cancelUpdate();};$('laterUpdate').onclick=()=>page('capture');
$('promptNow').onclick=()=>{dismissUpdatePrompt();openUpdates();beginUpdate();};$('promptLater').onclick=()=>{dismissUpdatePrompt();};$('updatePrompt').onclick=e=>{if(e.target===$('updatePrompt'))dismissUpdatePrompt();};$('viewReleases').onclick=()=>Mobile.openReleases();
let musicParts=[],musicRequest=0,musicKind='all',musicBrowseStack=[],musicBrowseCurrent=null,musicTimer,musicLoaded=false,musicItems=[],musicSelected=new Set(),explorePending=[],exploreQueueBusy=false,exploreFocus=null,musicHome=true;
const exploreQualities=['original','mp3-128','mp3-192','mp3-256','mp3-320','m4a-original','m4a-128','m4a-192','m4a-256','opus-original','opus-64','opus-96','opus-128','opus-160','flac'];
function setMusicKind(kind){musicKind=kind;for(const b of $('musicSearchKinds').querySelectorAll('button'))b.setAttribute('aria-pressed',String(b.dataset.kind===kind));}
function exploreCollection(item){return ['album','artist','playlist'].includes(item.kind);}
function exploreValid(item){return item&&typeof item.title==='string'&&typeof item.id==='string'&&(exploreCollection(item)?/^[A-Za-z0-9_-]{2,180}$/:/^[A-Za-z0-9_-]{11}$/).test(item.id);}
function resetMusicResults(){musicParts=[];musicItems=[];musicSelected.clear();$('musicSearchResults').replaceChildren();$('musicBatchBar').hidden=true;$('musicCollectionHead').replaceChildren();$('musicCollectionHead').hidden=true;}
function requestMusic(query,kind,heading){clearTimeout(musicTimer);resetMusicResults();musicLoaded=true;$('musicResultsHeading').textContent=heading;$('musicSearchStatus').textContent='Searching music catalogue…';Mobile.searchMusic(query,kind,++musicRequest);}
function showExploreHome(){musicBrowseStack=[];musicBrowseCurrent=null;musicHome=true;$('musicSearch').value='';$('musicSearchClear').hidden=true;$('musicBrowseBack').hidden=true;$('musicDiscover').hidden=false;setMusicKind('all');requestMusic('home','home','Discover music');}
function doMusicSearch(){musicBrowseStack=[];musicBrowseCurrent=null;musicHome=false;$('musicBrowseBack').hidden=true;const q=$('musicSearch').value.trim();if(!q){showExploreHome();return;}$('musicDiscover').hidden=true;requestMusic(q,musicKind,'Search results');}
$('musicSearchForm').onsubmit=e=>{e.preventDefault();doMusicSearch();$('musicSearch').blur();};
$('musicSearch').oninput=()=>{clearTimeout(musicTimer);$('musicSearchClear').hidden=!$('musicSearch').value;musicRequest++;Mobile.cancelMusicSearch();resetMusicResults();$('musicSearchStatus').textContent='';musicTimer=setTimeout(doMusicSearch,450);};
$('musicSearchClear').onclick=()=>{showExploreHome();$('musicSearch').focus();};
$('musicSearchKinds').onclick=e=>{const b=e.target.closest('[data-kind]');if(!b)return;setMusicKind(b.dataset.kind);if($('musicSearch').value.trim())doMusicSearch();else if(b.dataset.kind==='all')showExploreHome();else{musicHome=true;musicBrowseCurrent=null;musicBrowseStack=[];$('musicBrowseBack').hidden=true;$('musicDiscover').hidden=false;requestMusic('home','home',b.textContent);}};
$('musicDiscover').onclick=e=>{const b=e.target.closest('[data-discover]');if(!b)return;if(b.dataset.discover==='home'){$('musicResultsHeading').scrollIntoView({block:'start',behavior:'smooth'});return;}$('musicSearch').value=b.dataset.discover;$('musicSearchClear').hidden=false;setMusicKind(b.dataset.filter||'all');doMusicSearch();};
function collectionArt(item){const art=el('span','explore-art');art.append(icon(item.kind==='artist'?'headphones':item.kind==='playlist'?'layers':'audio'));return art;}
function openMusicCollection(item,restore=false){
 if(!restore)musicBrowseStack.push(musicBrowseCurrent);
 musicBrowseCurrent=item;musicHome=false;$('musicBrowseBack').hidden=false;$('musicDiscover').hidden=true;
 requestMusic(item.id,item.kind,item.title);
 const head=$('musicCollectionHead'),copy=el('div');copy.append(el('h2','',item.title),el('p','',[item.kind,item.artist].filter(Boolean).join(' · ')));const row=el('div','explore-collection-head');row.append(collectionArt(item),copy);head.append(row);head.hidden=false;
}
$('musicBrowseBack').onclick=()=>{const prev=musicBrowseStack.pop();if(prev)openMusicCollection(prev,true);else if($('musicSearch').value.trim())doMusicSearch();else showExploreHome();};
function updateMusicSelection(){const ids=musicItems.filter(i=>!exploreCollection(i)).map(i=>i.id);$('musicSelectAll').checked=!!ids.length&&ids.every(id=>musicSelected.has(id));$('musicSelectAll').indeterminate=musicSelected.size>0&&!$('musicSelectAll').checked;$('musicDownloadSelected').disabled=!musicSelected.size;$('musicDownloadSelected').textContent='Download selected ('+musicSelected.size+')';}
$('musicSelectAll').onchange=e=>{musicSelected=new Set(e.target.checked?musicItems.filter(i=>!exploreCollection(i)).map(i=>i.id):[]);renderMusicResults();};
$('musicDownloadSelected').onclick=()=>openExploreQuality([...musicSelected]);
function renderMusicResults(){
 const root=$('musicSearchResults');root.replaceChildren();
 const filter={songs:'song',videos:'video',albums:'album',artists:'artist',playlists:'playlist'}[musicKind];
 const visible=musicItems.filter(i=>!musicHome||!filter||i.kind===filter);
 const tracks=visible.filter(i=>!exploreCollection(i)),groups=visible.filter(exploreCollection);
 if(groups.length){const title=el('div','sectionhead');title.append(el('h2','','Collections & artists'));root.append(title);const grid=el('div','explore-collections');for(const item of groups){const b=el('button','explore-collection');b.type='button';b.append(collectionArt(item),el('strong','',item.title),el('small','',[item.kind,item.artist,item.album].filter(Boolean).join(' · ')));b.onclick=()=>openMusicCollection(item);grid.append(b);}root.append(grid);}
 if(tracks.length){const title=el('div','sectionhead');title.append(el('h2','',musicBrowseCurrent?'Tracks':'Songs & videos'));root.append(title);const list=el('div','explore-song-list');
 for(const item of tracks){const row=el('div','music-search-result');if(musicBrowseCurrent){const check=el('input');check.type='checkbox';check.checked=musicSelected.has(item.id);check.setAttribute('aria-label','Select '+item.title);check.onchange=()=>{check.checked?musicSelected.add(item.id):musicSelected.delete(item.id);updateMusicSelection();};row.append(check);}
 const tile=el('span','tile');tile.append(icon('audio'));const img=el('img','job-cover');img.alt='';img.loading='lazy';img.onerror=()=>img.remove();img.src='https://i.ytimg.com/vi/'+item.id+'/mqdefault.jpg';tile.append(img);
 const copy=el('button','explore-song-copy');copy.type='button';copy.append(el('strong','',item.title),el('small','',[item.artist,item.album,item.duration?duration(item.duration):''].filter(Boolean).join(' · ')));copy.onclick=()=>{if(item.kind==='video'){if(view!=='home')reset();incoming('https://www.youtube.com/watch?v='+item.id);}else openExploreQuality([item.id]);};
 const down=el('button','explore-download');down.type='button';down.setAttribute('aria-label','Download '+item.title);down.append(icon('down'));down.onclick=()=>openExploreQuality([item.id]);row.append(tile,copy,down);list.append(row);}
 root.append(list);}
 $('musicBatchBar').hidden=!musicBrowseCurrent||!tracks.length;updateMusicSelection();
 if(musicBrowseCurrent&&tracks.length){const b=el('button','primary','Download all '+tracks.length+' listed tracks');b.append(icon('down'));b.onclick=()=>openExploreQuality(tracks.map(i=>i.id));$('musicCollectionHead').querySelector('.explore-collection-head')?.parentNode.querySelector('.primary')?.remove();$('musicCollectionHead').append(b);}
}
function musicSearchResults(request,items){if(request!==musicRequest||tab!=='explore')return;musicItems=Array.isArray(items)?items.filter(exploreValid):[];$('musicSearchStatus').textContent=musicItems.length?musicItems.length+' listed results · YouTube Music':'No available results. Try another search.';renderMusicResults();}
function musicSearchPart(request,items,last){
 if(request!==musicRequest||tab!=='explore')return;
 for(const item of items)musicParts.push(item);
 if(last){musicSearchResults(request,musicParts);musicParts=[];}
}
function musicSearchError(request,message){if(request!==musicRequest||tab!=='explore')return;$('musicSearchStatus').textContent=message;}
function openExploreQuality(ids){if(exploreQueueBusy)return;const tracks=new Set(musicItems.filter(i=>!exploreCollection(i)).map(i=>i.id));explorePending=[...new Set(ids)].filter(id=>tracks.has(id));if(!explorePending.length)return;exploreFocus=document.activeElement;const first=musicItems.find(i=>i.id===explorePending[0]);$('exploreQualityInfo').textContent=explorePending.length===1?first.title+' · '+(first.artist||''):explorePending.length+' selected tracks';const select=$('exploreQuality');select.replaceChildren();for(const q of exploreQualities){const o=el('option','',qualityTechnical(q));o.value=q;select.append(o);}select.value=musicQuality;const extras=$('exploreExtras');extras.replaceChildren();for(const [k,n] of [['cover','Album artwork, when available'],['lyrics','Embedded lyrics'],['lrc','Synced lyrics (.lrc)'],['txt','Plain lyrics (.txt)'],['jpg','Separate artwork (.jpg)']]){const l=el('label'),c=el('input');c.type='checkbox';c.checked=musicExtras[k];c.dataset.extra=k;l.append(c,el('span','',n));extras.append(l);}$('exploreQualityOverlay').hidden=false;select.focus();}
function closeExploreQuality(){$('exploreQualityOverlay').hidden=true;explorePending=[];if(exploreFocus&&exploreFocus.isConnected)exploreFocus.focus();exploreFocus=null;}
$('exploreQualityClose').onclick=closeExploreQuality;$('exploreQualityOverlay').onclick=e=>{if(e.target===$('exploreQualityOverlay'))closeExploreQuality();};
$('exploreQueue').onclick=()=>{if(exploreQueueBusy||!explorePending.length)return;const extras={};for(const c of $('exploreExtras').querySelectorAll('input'))extras[c.dataset.extra]=c.checked;musicQuality=$('exploreQuality').value;musicExtras={...musicExtras,...extras};exploreQueueBusy=true;$('exploreQueue').disabled=true;try{Mobile.downloadCatalogue(musicRequest,JSON.stringify(explorePending),musicQuality,JSON.stringify(extras));}catch{catalogueQueueError('Could not queue tracks.');}};
function catalogueQueued(added,skipped){exploreQueueBusy=false;$('exploreQueue').disabled=false;closeExploreQuality();refreshJobs();notice(added+' added'+(skipped?' · '+skipped+' already saved or queued':''));}
function catalogueQueueError(message){exploreQueueBusy=false;$('exploreQueue').disabled=false;notice(message);}
syncUpdateSettings();refreshJobs();Mobile.ready();setInterval(()=>{if(!document.hidden){refreshJobs();maybeUpdatePopup();}},350);
