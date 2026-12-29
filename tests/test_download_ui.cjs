// Exercise the actual app DOM in a mobile-width Chromium browser, with a fake Android bridge.
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const http=require('node:http'),fs=require('node:fs'),path=require('node:path');
const root=path.resolve(__dirname,'../app/src/main/assets');
const server=http.createServer((req,res)=>{
  const name=req.url==='/'?'index.html':req.url.slice(1);
  if(!/^(?:[a-zA-Z0-9_.-]+|brands\/[a-zA-Z0-9_-]+\.png|status-guide\/step-0[1-4]\.png)$/.test(name)||name.includes("..")){res.writeHead(404);res.end();return;}
  const mime={html:'text/html',js:'application/javascript',css:'text/css',ttf:'font/ttf',png:'image/png'}[name.split('.').pop()]||'application/octet-stream';
  try{res.writeHead(200,{'Content-Type':mime});res.end(fs.readFileSync(path.join(root,name)));}catch{res.end();}
});
const jobs=[
 {id:'a',state:'active',title:'A very long song title with several words and an extended album name',thumbnail:'https://i.scdn.co/image/test-cover',option:{mode:'music',label:'FLAC (conversion)',quality:'flac',track:{artist:'Test Artist'}},progress:{phase:'Downloading audio',percent:62,speed:'3.8 MB/s',downloaded:'7.6 MB',eta:'00:02'}},
 {id:'b',state:'queued',title:'A very long YouTube movie title with cast names and additional information which would otherwise occupy the entire header on a narrow mobile screen',channel:'Test Video Channel',thumbnail:'https://i.ytimg.com/vi/abcdefghijk/mqdefault.jpg',option:{mode:'video',label:'1080p MP4',selector:'137+140'}},
 {id:'c',state:'done',title:'Completed song',option:{mode:'music',label:'M4A · 128 kbps'}},
 {id:'d',state:'done',title:'YouTube audio-only test',option:{mode:'audio',label:'Original audio'}},
 {id:'e',state:'done',title:'Combined video test',option:{mode:'video',label:'360p',selector:'18'}}
];
(async()=>{
 await new Promise(r=>server.listen(0,'127.0.0.1',r));
 const browser=await chromium.launch({executablePath:process.env.CHROME_PATH,headless:true,args:['--no-sandbox']});
 try{
  for(const width of [320,360,390,480]){
   const page=await browser.newPage({viewport:{width,height:844},isMobile:true,hasTouch:true,deviceScaleFactor:1});
   const errors=[];page.on('pageerror',e=>errors.push(e.message));
   await page.addInitScript(initial=>{
    window.testJobs=initial;window.Mobile=new Proxy({jobs:()=>JSON.stringify({jobs:window.testJobs}),getParallel:()=>2,getVideoTransport:()=> 'gateway',supportsTlsAria:()=>true,supportsCronet:()=>true,setVideoTransport:v=>{window.chosenTransport=v;},updateSettings:()=>JSON.stringify({version:'1.3.3',channel:'stable'})},{get:(o,k)=>o[k]||(()=>{})});
   },jobs);
   // Deterministic landscape and square image fixtures; never fetch external artwork during tests.
   await page.route('https://i.ytimg.com/**',route=>route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="320" height="180"><rect width="320" height="180" fill="#416747"/><rect x="4" y="4" width="312" height="172" fill="none" stroke="#d8f78a" stroke-width="5"/><path d="M135 55L195 90L135 125Z" fill="#d8f78a"/></svg>'}));
   await page.route('https://i.scdn.co/**',route=>route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="180" height="180"><rect width="180" height="180" fill="#a3b885"/><circle cx="90" cy="90" r="60" fill="#183e32"/><circle cx="90" cy="90" r="16" fill="#d8f78a"/></svg>'}));
   await page.goto('http://127.0.0.1:'+server.address().port);
   const assertRatio=async(locator,ratio)=>{const r=await locator.boundingBox();assert(r&&Math.abs(r.width/r.height-ratio)<.04,JSON.stringify(r));};
   await page.evaluate(()=>{document.getElementById('overlay').hidden=false;});
   await page.locator('#videoTransport').selectOption('cronet');assert.equal(await page.evaluate(()=>window.chosenTransport),'cronet');
   await page.locator('#videoTransport').selectOption('tls');assert.equal(await page.evaluate(()=>window.chosenTransport),'tls');
   await page.evaluate(()=>{document.getElementById('overlay').hidden=true;});
   await page.locator('#navLib').click();
   const row=page.locator('#allList [data-job="a"]');
   const dimensions=await row.evaluate(r=>({height:r.offsetHeight,title:r.querySelector('.info').offsetWidth,button:r.querySelector('.job-info-button').offsetWidth,bar:r.querySelector('.track').offsetWidth,overflow:document.documentElement.scrollWidth>innerWidth}));
   assert(dimensions.height<170,JSON.stringify(dimensions));assert(dimensions.title>=100,JSON.stringify(dimensions));assert(dimensions.button>80);assert(!dimensions.overflow);
   assert.equal(await row.locator('.job-percent').textContent(),'62%');
   await assertRatio(row.locator('.spotify-art'),1);
   await assertRatio(page.locator('#allList [data-job="b"] .youtube-art'),16/9);
   await assertRatio(page.locator('#allList [data-job="d"] .youtube-art'),16/9);
   assert.equal(await row.locator('.job-source').textContent(),'Spotify · Test Artist');
   // A newly discovered cover must update an existing row without replacing the progress bar.
   await page.evaluate(()=>{window.testJobs[0].thumbnail='';refreshJobs();});
   assert.equal(await row.locator('.job-cover').count(),0);
   await row.locator('.track').evaluate(n=>n.dataset.identity='preserved');
   await row.locator('.track').click();
   await page.locator('#jobOverlay').waitFor({state:'visible'});
   assert(await page.locator('#jobOverlay .job-sheet').evaluate(n=>n.getBoundingClientRect().height>=innerHeight-2));
   assert.equal(await page.locator('.detail-step.current strong').textContent(),'Downloading audio');
   await assertRatio(page.locator('.detail-media .spotify-art'),1);
   await page.evaluate(()=>{window.testJobs[0].thumbnail='https://i.scdn.co/image/test-cover';refreshJobs();});
   assert.equal(await page.locator('.detail-media .job-cover').getAttribute('src'),'https://i.scdn.co/image/test-cover');
   assert.equal(await row.locator('.job-cover').getAttribute('src'),'https://i.scdn.co/image/test-cover');
   assert.equal(await row.locator('.track').getAttribute('data-identity'),'preserved');
   assert.equal(await page.locator('.detail-creator').textContent(),'Test Artist');
   assert.equal(await page.locator('.detail-source').textContent(),'Spotify · FLAC (conversion)');
   await page.evaluate(()=>{window.testJobs[0].progress.percent=75;refreshJobs();});
   assert.equal(await page.locator('.detail-percent').textContent(),'75%');
   if(width===390){fs.mkdirSync('build/ui-preview',{recursive:true});await page.screenshot({path:'build/ui-preview/download-details.png'});}
   await page.evaluate(()=>{window.testJobs[0].progress={phase:'Embedding lyrics',percent:-1,speed:'3.8 MB/s',downloaded:'12 MB',eta:'Processing'};refreshJobs();});
   assert.equal(await page.locator('.detail-step.current strong').textContent(),'Embedding lyrics');
   assert.deepEqual(await page.locator('.detail-metrics strong').allTextContents(),['3.8 MB/s','12 MB','Processing']);
   await page.evaluate(()=>{window.testJobs[0].progress={phase:'Downloading audio',percent:75,speed:'3.8 MB/s'};refreshJobs();});
   await page.locator('#closeJob').click();
   assert(await page.locator('#jobOverlay').isHidden());
   assert.equal(await row.locator('.job-percent').textContent(),'75%');
   if(width===390)await page.screenshot({path:'build/ui-preview/download-list.png'});
   await page.evaluate(()=>{window.testJobs[1].state='active';window.testJobs[1].progress={phase:'Downloading audio',percent:24};refreshJobs();openJob('b');});
   assert.equal(await page.locator('.detail-step.current strong').textContent(),'Downloading audio');
   assert(await page.locator('.detail-step').filter({hasText:'Merging video and audio'}).count());
   await assertRatio(page.locator('.detail-media .youtube-art'),16/9);
   assert.equal(await page.locator('.detail-source').textContent(),'YouTube · Test Video Channel · 1080p MP4');
   const title=page.locator('.detail-title'),toggle=page.locator('.detail-title-toggle');
   const collapsed=await title.evaluate(n=>n.clientHeight);
   assert(await toggle.isVisible());assert(await title.evaluate(n=>n.scrollHeight>n.clientHeight));
   await toggle.click();assert(await title.evaluate(n=>n.clientHeight)>collapsed);
   await page.evaluate(()=>{window.testJobs[1].progress.phase='Merging video and audio';window.testJobs[1].progress.percent=-1;refreshJobs();});
   assert.equal(await page.locator('.detail-title-toggle').getAttribute('aria-expanded'),'true');
   await page.locator('.detail-title-toggle').click();assert.equal(await title.evaluate(n=>n.clientHeight),collapsed);
   if(width===390)await page.screenshot({path:'build/ui-preview/youtube-download-details.png'});
   await page.locator('#closeJob').click();
   await page.evaluate(()=>openJob('d'));await assertRatio(page.locator('.detail-media .youtube-art'),16/9);
   assert.equal(await page.locator('.detail-source').textContent(),'YouTube · Original audio');
   await page.locator('#closeJob').click();
   await page.evaluate(()=>openJob('e'));
   assert.equal(await page.locator('.detail-step').filter({hasText:'Merging video and audio'}).count(),0);
   await page.locator('#closeJob').click();
   await page.locator('#navLink').click();
   await page.evaluate(()=>showMedia({title:'Synthetic track',channel:'Artist',thumbnail:'',duration:200,video:[],audio:[{label:'Synthetic track',detail:'Artist',mode:'music'}],musicQualities:['original','mp3-128','mp3-192','mp3-256','mp3-320','m4a-original','m4a-128','m4a-192','m4a-256','opus-original','opus-64','opus-96','opus-128','opus-160','flac']}));
   await page.locator('#qualityTrigger').click();
   assert(await page.locator('#qualityOptions').getByText('Lossless audio',{exact:true}).count());
   if(width===390)await page.screenshot({path:'build/ui-preview/quality-selection.png'});
   await page.locator('.quality-advanced summary').click();
   await page.locator('.quality-chip').filter({hasText:'256 kbps'}).first().click();
   assert((await page.locator('#applyQuality').textContent()).includes('256 kbps'));
   await page.locator('#applyQuality').click();
   assert(await page.locator('#qualityOverlay').isHidden());
   await page.evaluate(()=>{window.calls=[];Mobile.download=(...args)=>window.calls.push(args);showMedia({url:'https://open.spotify.com/playlist/1234567890123456789012',title:'Example Spotify playlist',channel:'2 tracks listed (may be partial)',thumbnail:'',video:[],audio:[{mode:'music',label:'First song',detail:'First artist',track:{trackUrl:'https://open.spotify.com/track/1234567890123456789012'}},{mode:'music',label:'Second song',detail:'Second artist',track:{trackUrl:'https://open.spotify.com/track/2234567890123456789012'}},{mode:'batch',label:'Download all 2 listed tracks'}],musicQualities:['original','flac']});});
   assert.equal(await page.locator('#playlistDownloadAll').textContent(),'Download all 2 tracks');
   assert(await page.locator('#playlistDownloadAll').evaluate(n=>n.getBoundingClientRect().bottom<document.querySelector('.playlist-tracks').getBoundingClientRect().top));
   assert.equal(await page.locator('.playlist-track').count(),2);assert.equal(await page.locator('.playlist-track .job-cover').count(),0);
   await page.evaluate(()=>{
     playlistArtworkReady('https://open.spotify.com/playlist/9999999999999999999999',0,'https://open.spotify.com/track/1234567890123456789012','https://i.scdn.co/image/test-cover');
     playlistArtworkReady(data.url,0,'https://open.spotify.com/track/2234567890123456789012','https://i.scdn.co/image/test-cover');
   });
   assert.equal(await page.locator('.playlist-track .job-cover').count(),0);
   await page.evaluate(()=>playlistArtworkReady(data.url,0,data.audio[0].track.trackUrl,'https://i.scdn.co/image/test-cover'));
   assert.equal(await page.locator('.playlist-track .job-cover').count(),1);
   await page.evaluate(()=>playlistArtworkReady(data.url,1,data.audio[1].track.trackUrl,'https://i.scdn.co/image/test-cover2'));
   assert.equal(await page.locator('.playlist-track .job-cover').count(),2);
   assert.equal(await page.evaluate(()=>data.audio[1].track.artwork),'https://i.scdn.co/image/test-cover2');
   await page.evaluate(()=>renderFormats());
   assert.equal(await page.locator('.playlist-track .job-cover').count(),2);
   assert(await page.locator('#download').isHidden());
   if(width===390)await page.screenshot({path:'build/ui-preview/spotify-playlist.png',fullPage:true});
   await page.locator('.playlist-single').first().click();
   assert.equal(await page.evaluate(()=>window.calls[0][1]),0);
   await page.evaluate(()=>enqueued());assert(await page.locator('#playlistDownloadAll').isVisible());
   await page.locator('#playlistDownloadAll').click();assert.equal(await page.evaluate(()=>window.calls[1][1]),2);
   await page.evaluate(()=>enqueued());
   // Confirm/cancel must not depend on a browser-native confirm dialog.
   await page.locator('#navLib').click();
   await page.evaluate(()=>{window.cancelCalls=[];Mobile.cancel=id=>{window.cancelCalls.push(id);};openJob('a');});
   await page.locator('#jobAction').click();
   assert(await page.locator('#cancelDialog').isVisible());
   await page.locator('#keepDownload').click();assert.equal(await page.evaluate(()=>window.cancelCalls.length),0);
   await page.locator('#jobAction').click();await page.locator('#confirmCancel').click();
   assert.deepEqual(await page.evaluate(()=>window.cancelCalls),['a']);
   await page.evaluate(()=>{window.testJobs[0].state='canceling';refreshJobs();});
   assert.equal(await page.locator('#jobAction').textContent(),'Canceling…');assert(await page.locator('#jobAction').isDisabled());
   await page.evaluate(()=>{window.testJobs[0].state='canceled';refreshJobs();});
   assert.equal(await page.locator('#jobAction').textContent(),'Retry download');
   await page.locator('#closeJob').click();
   await page.locator('#allList [data-job="b"] .job-menu').click();
   await page.locator('#allList [data-job="b"] .job-actions button').click();
   await page.locator('#confirmCancel').click();
   assert.deepEqual(await page.evaluate(()=>window.cancelCalls),['a','b']);
   await page.evaluate(()=>{window.testJobs[0].state='active';refreshJobs();});
   await page.locator('#navUpdates').click();
   assert(await page.locator('#updates').isVisible());assert.equal(await page.locator('#installedVersion').textContent(),'v1.3.3');
   assert(await page.locator('#channelStable').getAttribute('aria-checked')==='true');
   await page.locator('#channelBeta').click();assert(await page.locator('#channelBeta').getAttribute('aria-checked')==='true');
   await page.evaluate(()=>noUpdate());await page.locator('#channelStable').click();await page.evaluate(()=>noUpdate());
   if(width===390)await page.screenshot({path:'build/ui-preview/updates-page.png',fullPage:true});
   await page.locator('#navLink').click();
   await page.evaluate(()=>{showUpdate({versionCode:19,versionName:'1.3.4',size:51000000,notes:'New dedicated updates section\nImproved reliability'},true,false);});
   assert(await page.locator('#updatePrompt').isHidden()); // existing active jobs
   await page.evaluate(()=>{window.testJobs.forEach(j=>j.state='done');refreshJobs();reset();maybeUpdatePopup();});
   await page.locator('#updatePrompt').waitFor({state:'visible'});
   if(width===390)await page.screenshot({path:'build/ui-preview/automatic-update.png'});
   await page.locator('#promptLater').click();assert(await page.locator('#navUpdateDot').isVisible());
   await page.evaluate(()=>{showUpdate({versionCode:19,versionName:'1.3.4',size:51000000,notes:'Test'},true,false);});
   assert(await page.locator('#updatePrompt').isHidden());
   await page.locator('#quickUpdates').click();await page.locator('#getUpdate').click();
   await page.evaluate(()=>{updateProgress(1000000,51000000);updateProgress(15000000,51000000);});
   assert.equal(await page.locator('#updatePercent').textContent(),'29%');
   await page.locator('#cancelUpdate').click();await page.evaluate(()=>updateDownloadFailed('Paused',true));
   assert.equal(await page.locator('#updateDownloadLabel').textContent(),'Resume download');
   await page.locator('#getUpdate').click();await page.evaluate(()=>updateVerifying());assert(await page.locator('#cancelUpdate').isHidden());
   await page.evaluate(()=>updateReady());assert(await page.locator('#installUpdate').isVisible());
   assert(await page.locator('#navUpdateDot').isVisible());
   // Exercise the actual new Explore and saved-playlist UI with deterministic Android bridge fixtures.
   await page.evaluate(()=>{window.musicCalls=[];Mobile.searchMusic=(q,k,r)=>window.musicCalls.push([q,k,r]);Mobile.savedPlaylists=()=>JSON.stringify([{url:'https://open.spotify.com/playlist/1234567890123456789012',title:'Test playlist',quality:'original'}]);Mobile.syncPlaylist=u=>window.syncedPlaylist=u;Mobile.repairMusicBatch=ids=>window.repairBatch=JSON.parse(ids);});
   await page.locator('#navExplore').click();
   await page.locator('#musicSearch').fill('Test artist');
   await page.locator('#musicSearchKinds [data-kind="artists"]').click();
   await page.evaluate(()=>musicSearchResults(window.musicCalls.at(-1)[2],[{id:'UCtest',kind:'artist',title:'Test artist',artist:'',album:'',duration:0}]));
   await page.locator('#musicSearchResults .explore-collection').click();
   assert.deepEqual((await page.evaluate(()=>window.musicCalls.at(-1))).slice(0,2),['UCtest','artist']);
   await page.evaluate(()=>musicSearchResults(window.musicCalls.at(-1)[2],[{id:'MPREtest',kind:'album',title:'Test album',artist:'Test artist'}]));
   await page.locator('#musicSearchResults .explore-collection').click();
   assert.deepEqual((await page.evaluate(()=>window.musicCalls.at(-1))).slice(0,2),['MPREtest','album']);
   await page.evaluate(()=>musicSearchResults(window.musicCalls.at(-1)[2],[{id:'abcdefghijk',kind:'song',title:'Test track',artist:'Test artist',duration:180}]));
   assert.equal(await page.locator('#musicSearchResults strong').textContent(),'Test track');
   await page.evaluate(()=>{Mobile.downloadCatalogue=(...args)=>{window.catalogueBatch=args;catalogueQueued(1,0)};});
   await page.locator('#musicSelectAll').check();await page.locator('#musicDownloadSelected').click();
   await page.locator('#exploreQuality').selectOption('mp3-320');await page.locator('#exploreQueue').click();
   assert.equal(await page.evaluate(()=>JSON.parse(window.catalogueBatch[1])[0]),'abcdefghijk');
   assert.equal(await page.evaluate(()=>window.catalogueBatch[2]),'mp3-320');
   await page.locator('#musicBrowseBack').click();
   assert.equal(await page.locator('#musicResultsHeading').textContent(),'Test artist');
   await page.locator('#navLib').click();
   await page.locator('#savedPlaylists button').click();
   assert.equal(await page.evaluate(()=>window.syncedPlaylist),'https://open.spotify.com/playlist/1234567890123456789012');
   await page.evaluate(()=>playlistSyncFinished());
   await page.locator('#repairMusicBatch').click();
   assert(await page.locator('#musicConfirmDialog').isVisible());
   await page.locator('#musicConfirmNo').click();
   assert.equal(await page.evaluate(()=>typeof window.repairBatch),'undefined');
   await page.locator('#repairMusicBatch').click();await page.locator('#musicConfirmYes').click();
   assert((await page.evaluate(()=>window.repairBatch)).length>0);
   await page.evaluate(()=>batchRepairFinished());
   if(width===390){
    await page.locator('#navExplore').click();
    await page.evaluate(()=>{
      openMusicCollection({id:'PLbatch',kind:'playlist',title:'Large playlist'});
      const tracks=Array.from({length:150},(_,i)=>({id:'song'+String(i).padStart(7,'0'),kind:'song',title:'Track '+i}));
      musicSearchPart(musicRequest,tracks.slice(0,75),false);
      musicSearchPart(musicRequest,tracks.slice(75),true);
    });
    await page.getByRole('button',{name:'Download all 150 listed tracks'}).click();
    assert.equal(await page.locator('#exploreQualityInfo').textContent(),'150 selected tracks');
    await page.locator('#exploreQueue').click();
    assert.equal(await page.evaluate(()=>JSON.parse(window.catalogueBatch[1]).length),150);
    await page.locator('#navLink').click();
    await page.evaluate(()=>{
      Mobile.inspect=()=>showDirectFile('download.zip','test.example.org',true);
      Mobile.downloadDirect=(hash,limit)=>{window.fileChecksum=hash;window.fileLimit=limit;window.testJobs.push({id:'file',title:'download.zip',state:'active',channel:'test.example.org',option:{mode:'direct',label:'Original file'},progress:{percent:35,phase:'Downloading file'}});directQueued('file');};
      Mobile.pauseDirect=id=>{window.testJobs.find(j=>j.id===id).state='paused';refreshJobs();};
      Mobile.resumeDirect=id=>{window.testJobs.find(j=>j.id===id).state='queued';refreshJobs();};
      Mobile.prioritizeDirect=(id,priority)=>{window.testJobs.find(j=>j.id===id).priority=priority;refreshJobs();};
    });
    await page.locator('#link').fill('http://test.example.org/download.zip');
    await page.locator('#analyze').click();
    assert(await page.locator('#directCleartext').isVisible());
    await page.locator('#directChecksum').fill('bad hash');
    await page.locator('#directDownload').click();
    assert(await page.locator('#directError').isVisible());
    await page.locator('#directChecksum').fill('a'.repeat(64));
    await page.locator('#directSpeed').selectOption('1024');
    await page.locator('#directDownload').click();
    assert.equal(await page.evaluate(()=>window.fileChecksum),'a'.repeat(64));
    assert.equal(await page.evaluate(()=>window.fileLimit),1024);
    assert.equal(await page.locator('.detail-step.current strong').textContent(),'Downloading file');
    await page.locator('#jobDetails').getByRole('button',{name:'Pause download'}).click();
    assert.equal(await page.locator('#jobAction').textContent(),'Resume download');
    await page.locator('#jobAction').click();
    assert.equal(await page.locator('.detail-status').textContent(),'Waiting in queue');
    await page.locator('#closeJob').click();
    const fileRow=page.locator('#allList [data-job="file"]');
    await fileRow.locator('.job-menu').click();
    await fileRow.getByText('Prioritize download').click();
    assert((await fileRow.locator('.status').textContent()).includes('Priority'));
    await page.locator('#navLink').click();
    await page.locator('#openBulkDirect').click();
    const urls=Array.from({length:160},(_,i)=>'https://test.example.org/file-'+i).join('\n');
    await page.locator('#bulkDirectLinks').fill(urls);
    await page.evaluate(()=>{Mobile.bulkDirect=links=>{window.bulkQueue=links;bulkDirectQueued(2,0);};});
    await page.locator('#queueBulkDirect').click();
    assert.equal(await page.evaluate(()=>window.bulkQueue),urls);
    assert(await page.locator('#library').isVisible());
   }
   assert.equal(errors.length,0,errors.join('\n'));await page.close();
   console.log('Mobile UI passed at '+width+'px');
  }
 }finally{await browser.close();server.close();}
})().catch(e=>{console.error(e);server.close();process.exit(1);});
