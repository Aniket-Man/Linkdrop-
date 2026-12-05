'use strict';
let statusMode='',statusList=[],statusFilter='all',statusBusy=false,statusSaving=false,statusReplay=false;
function statusShow(mode){
  statusMode=mode;$('statusTool').hidden=false;$('capture').hidden=true;$('library').hidden=true;$('updates').hidden=true;
  for(const [key,id] of [['guide','statusGuide'],['permission','statusPermission'],['gallery','statusGallery']])$(id).hidden=key!==mode;
  $('statusGuideReplay').hidden=mode==='guide';$('statusMessage').textContent='';window.scrollTo(0,0);
}
function closeStatusTool(){statusMode='';$('statusTool').hidden=true;}
function statusBackHandler(){if(!statusMode)return false;if(statusMode==='guide'&&statusReplay){statusReplay=false;statusEnterGallery();}else{closeStatusTool();page('capture');}return true;}
function statusEnterGallery(){if(!Mobile.statusHasAccess()){statusShow('permission');return;}statusShow('gallery');statusRefresh();}
function statusPermission(){statusBusy=false;if(statusMode)statusShow('permission');}
function statusRefresh(){if(statusBusy||statusSaving)return;statusBusy=true;$('statusMessage').textContent='Finding available statuses…';Mobile.statusScan();}
function statusOnResume(){if(statusMode==='gallery')statusRefresh();}
function statusError(message){statusBusy=false;statusSaving=false;if(!statusMode)return;$('statusMessage').textContent=message;$('statusSaveAll').disabled=false;}
function statusResults(list){statusBusy=false;statusSaving=false;if(!statusMode||statusMode==='guide')return;if(statusMode!=='gallery')statusShow('gallery');statusList=Array.isArray(list)?list:[];$('statusMessage').textContent='';renderStatuses();}
function statusSaved(ok,bad){statusSaving=false;if(!statusMode)return;notice(ok+' saved'+(bad?' · '+bad+' unavailable':''));}
function statusSave(ids){if(statusSaving||!ids.length)return;statusSaving=true;$('statusMessage').textContent='Saving selected media…';$('statusSaveAll').disabled=true;Mobile.statusSave(JSON.stringify(ids));}
function renderStatuses(){
  const visible=statusList.filter(m=>statusFilter==='all'||m.type===statusFilter);$('statusCount').textContent=visible.length+' available statuses';$('statusGrid').textContent='';$('statusEmpty').hidden=visible.length!==0;
  const unsaved=visible.filter(m=>!m.saved);$('statusSaveAll').hidden=!unsaved.length;$('statusSaveAll').disabled=statusSaving;$('statusSaveAll').firstChild.textContent='Save all '+unsaved.length+' items';
  for(const b of $('statusFilters').querySelectorAll('button'))b.setAttribute('aria-pressed',String(b.dataset.statusFilter===statusFilter));
  for(const m of visible){
    const card=el('article','status-card'),preview=el('button','status-preview'),img=el('img');img.alt=m.type==='photo'?'Photo status':'Video status';img.loading='lazy';img.onerror=()=>{img.hidden=true;preview.classList.add('missing-thumb');const hint=el('span','status-thumb-hint','Preview unavailable · tap to open');preview.append(hint);};if(m.thumbnail)img.src=m.thumbnail;else img.hidden=true;preview.append(img);if(m.type==='video')preview.append(el('span','status-play','▶'));preview.onclick=()=>Mobile.statusPreview(m.id);
    const details=el('div','status-card-details'),label=el('span');label.append(el('strong','',m.type==='photo'?'Photo':'Video'),el('small','',size(m.bytes)||'Original quality'));const save=el('button','smallbtn',m.saved?'Saved':'Save');save.disabled=!!m.saved;save.onclick=()=>statusSave([m.id]);details.append(label,save);card.append(preview,details);$('statusGrid').append(card);
  }
}
$('openStatus').onclick=()=>{statusReplay=false;if(!Mobile.statusGuideSeen())statusShow('guide');else statusEnterGallery();};
$('statusBack').onclick=statusBackHandler;
$('statusGuideReplay').onclick=()=>{statusReplay=true;statusShow('guide');};
$('statusGetStarted').onclick=()=>{Mobile.statusFinishGuide();statusReplay=false;statusEnterGallery();};
$('statusPick').onclick=$('statusChange').onclick=()=>Mobile.statusPick();
$('statusOpenWhatsApp').onclick=$('statusEmptyWhatsApp').onclick=()=>Mobile.statusOpenWhatsApp();
$('statusRefresh').onclick=statusRefresh;
$('statusSaveAll').onclick=()=>statusSave(statusList.filter(m=>!m.saved&&(statusFilter==='all'||m.type===statusFilter)).map(m=>m.id));
$('statusFilters').onclick=e=>{const b=e.target.closest('[data-status-filter]');if(b){statusFilter=b.dataset.statusFilter;renderStatuses();}};

if('IntersectionObserver' in window){const observer=new IntersectionObserver(entries=>entries.forEach(e=>e.target.classList.toggle('in-view',e.isIntersecting)));document.querySelectorAll('.status-connector').forEach(n=>observer.observe(n));}else document.querySelectorAll('.status-connector').forEach(n=>n.classList.add('in-view'));
