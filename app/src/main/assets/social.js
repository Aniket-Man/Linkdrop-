'use strict';
let socialBusy=false,socialTimer;
function socialQueued(){socialBusy=false;clearTimeout(socialTimer);document.querySelectorAll('.social-download').forEach(b=>b.disabled=false);refreshJobs();notice('Media added to Downloads.');}
function socialQueue(index,quality,caption){if(socialBusy)return;socialBusy=true;document.querySelectorAll('.social-download').forEach(b=>b.disabled=true);Mobile.socialDownload(index,quality,caption);clearTimeout(socialTimer);socialTimer=setTimeout(()=>{socialBusy=false;document.querySelectorAll('.social-download').forEach(b=>b.disabled=false);},3000);}
function renderSocial(post){
  const root=$('socialResult');root.textContent='';const items=post.socialItems||[];if(!items.length){lookupError('No available media');return;}
  const platform=post.platform==='instagram'?'Instagram':'X',header=el('div','social-header media-card'),brand=el('img','social-brand');brand.src='brands/'+post.platform+'.png';brand.alt=platform;
  const heading=el('div');heading.append(el('strong','',platform+' · '+(items.length>1?'Media post':items[0].kind==='photo'?'Photo post':items[0].kind==='animated'?'Animated post':'Video post')),el('p','',post.channel||''),el('p','',items.length+' '+(items.length===1?'item':'items')));header.append(brand,heading);root.append(header);
  if(post.description){const details=el('details','social-caption');details.append(el('summary','',post.title||'Post text'),el('p','',post.description));root.append(details);}
  const extras=el('label','extra-option social-extras'),check=el('input');check.type='checkbox';extras.append(check,el('span','','Save '+(post.platform==='instagram'?'caption':'post text')+' (.txt)'));root.append(extras);
  function thumb(item,large){const box=el('div',large?'social-preview':'social-list-thumb');const img=el('img');img.src=item.thumbnail||'brands/'+post.platform+'.png';img.alt=item.kind;img.onerror=()=>{img.onerror=null;img.src='brands/'+post.platform+'.png';};box.append(img);if(item.kind!=='photo')box.append(el('span','social-play','▶'));return box;}
  function button(label,idx,quality){const b=el('button','primary social-download',label);b.type='button';b.append(icon('down'));b.onclick=()=>socialQueue(idx,quality,check.checked);return b;}
  if(items.length===1){const item=items[0];root.append(thumb(item,true),el('h3','social-subhead','Choose format'));
    const info=el('div','social-format');info.append(el('strong','','Original '+String(item.ext).toUpperCase()),el('p','',size(item.bytes)||'Best available source quality'));root.append(info,button(item.kind==='photo'?'Download image':'Download media',0,'original'));
    if(item.kind==='video')root.append(button('Extract MP3 audio',0,'mp3'));
  }else{
    root.append(button('Download all '+items.length+' items',-1,'original'),el('h3','social-subhead','Media items'));
    items.forEach((item,index)=>{const card=el('article','social-row'),meta=el('div');meta.append(el('strong','',item.label),el('p','',String(item.ext).toUpperCase()+' · '+(size(item.bytes)||'Original')));const b=el('button','smallbtn social-download');b.type='button';b.setAttribute('aria-label','Download '+item.label);b.append(icon('down'));b.onclick=()=>socialQueue(index,'original',check.checked);card.append(thumb(item,false),meta,b);root.append(card);});
  }
}
