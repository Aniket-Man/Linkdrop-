const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const http=require('node:http'),fs=require('node:fs'),path=require('node:path');
const root=path.resolve(__dirname,'../app/src/main/assets');
const server=http.createServer((req,res)=>{
  const name=req.url==='/'?'index.html':req.url.slice(1);
  if(!/^(?:[a-zA-Z0-9_.-]+|brands\/[a-zA-Z0-9_-]+\.png|status-guide\/step-0[1-4]\.png)$/.test(name)||name.includes('..')){res.writeHead(404);res.end();return;}
  try{const body=fs.readFileSync(path.join(root,name));res.writeHead(200,{'Content-Type':{html:'text/html',css:'text/css',js:'application/javascript',ttf:'font/ttf',png:'image/png'}[name.split('.').pop()]||'application/octet-stream'});res.end(body);}catch{res.writeHead(404);res.end();}
});
(async()=>{
  await new Promise(r=>server.listen(0,'127.0.0.1',r));
  const browser=await chromium.launch({headless:true,executablePath:process.env.CHROME_PATH||undefined,args:['--no-sandbox']});
  try{
    const page=await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
    const errors=[];page.on('pageerror',e=>errors.push(e.message));
    await page.addInitScript(()=>{
      window.guideSeen=false;window.allowed=false;window.saved=[];window.socialCalls=[];
      window.Mobile=new Proxy({jobs:()=>JSON.stringify({jobs:[]}),getParallel:()=>2,updateSettings:()=>JSON.stringify({version:'1.4.1',channel:'stable'}),statusGuideSeen:()=>guideSeen,statusHasAccess:()=>allowed,statusFinishGuide:()=>{guideSeen=true},statusPick:()=>{allowed=true;statusResults([{id:'a',type:'photo',bytes:20000,saved:false},{id:'b',type:'video',bytes:50000,saved:false}])},statusScan:()=>statusResults([{id:'a',type:'photo',bytes:20000,saved:false},{id:'b',type:'video',bytes:50000,saved:false}]),statusSave:raw=>{saved.push(...JSON.parse(raw));statusSaved(saved.length,0)},socialDownload:(...args)=>{socialCalls.push(args);socialQueued()}},{get:(o,k)=>o[k]||(()=>{})});
    });
    await page.goto('http://127.0.0.1:'+server.address().port);
    await page.locator('#openStatus').click();assert(await page.locator('#statusGuide').isVisible());
    assert.equal(await page.locator('#statusGuideArt img').count(),4);assert.equal(await page.locator('.status-connector').count(),3);
    await page.locator('#statusGetStarted').click();assert(await page.locator('#statusPermission').isVisible());
    await page.locator('#statusPick').click();assert(await page.locator('#statusGallery').isVisible());
    await page.evaluate(()=>statusResults([{id:'a',type:'photo',bytes:20000,saved:false,thumbnail:'missing-photo.jpg'},{id:'b',type:'video',bytes:50000,saved:false,thumbnail:'missing-video.jpg'}]));
    await page.locator('.status-thumb-hint').first().waitFor({state:'visible'});
    await page.getByRole('button',{name:'Photos',exact:true}).click();assert.equal(await page.locator('.status-card').count(),1);
    await page.locator('#statusSaveAll').click();assert.deepEqual(await page.evaluate(()=>saved),['a']);
    await page.locator('#statusBack').click();await page.locator('#openStatus').click();assert(await page.locator('#statusGallery').isVisible());
    await page.locator('#statusGuideReplay').click();assert(await page.locator('#statusGuide').isVisible());
    await page.locator('#statusBack').click();await page.locator('#navLink').click();
    await page.evaluate(()=>showMedia({url:'https://x.com/i/web/status/123',title:'Mixed post',channel:'Creator',description:'Test caption',platform:'x',socialItems:[{kind:'photo',label:'Photo 1',ext:'jpg',thumbnail:'',bytes:1000},{kind:'video',label:'Video 2',ext:'mp4',thumbnail:'',bytes:2000}],audio:[],video:[]}));
    assert(await page.locator('#socialResult').isVisible());assert.equal(await page.locator('.social-row').count(),2);
    await page.getByRole('button',{name:'Download all 2 items'}).click();assert.deepEqual(await page.evaluate(()=>socialCalls[0]),[-1,'original',false]);
    await page.locator('.social-row').nth(0).getByRole('button').click();assert.equal(await page.evaluate(()=>socialCalls[1][0]),0);
    await page.evaluate(()=>showMedia({url:'https://www.instagram.com/p/ABCDEF/',title:'Photo',channel:'Creator',platform:'instagram',socialItems:[{kind:'photo',label:'Photo 1',ext:'jpg',bytes:1000,thumbnail:''}],audio:[],video:[]}));
    assert(await page.getByRole('button',{name:'Download image'}).isVisible());
    assert.deepEqual(errors,[]);
    console.log('Status guide, persistence, filters, save and social batch/single UI tests passed');
  }finally{await browser.close();server.close();}
})().catch(e=>{console.error(e);server.close();process.exitCode=1});
