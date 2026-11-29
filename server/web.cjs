// Fiber Follow-up — cloud entry point (Hugging Face Spaces, Docker).
// Runs the same engine, WhatsApp adapter and API as the Windows app, behind a
// password login, for the website hosted on GitHub Pages.
const express=require('express');
const fs=require('node:fs'),path=require('node:path');
const {randomBytes,createHash,scryptSync,timingSafeEqual}=require('node:crypto');
const {Store}=require('./store.cjs');const {WhatsApp}=require('./whatsapp.cjs');const {Engine}=require('./engine.cjs');const {createApi}=require('./api.cjs');
const backup=require('./cloud-backup.cjs');

const PORT=Number(process.env.PORT||7860);
const DATA=process.env.FIBER_DATA_DIR||path.join(process.cwd(),'data');
const PASSWORD=process.env.APP_PASSWORD||'';
const ORIGINS=(process.env.ALLOWED_ORIGINS||'https://barbonselvar.github.io').split(',').map(s=>s.trim()).filter(Boolean);
if(PASSWORD.length<12){console.error('APP_PASSWORD secret missing or shorter than 12 characters');process.exit(1);}
const sha=s=>createHash('sha256').update(s).digest('hex');
const salt=randomBytes(16);const pwHash=scryptSync(PASSWORD,salt,32);
const checkPassword=p=>timingSafeEqual(scryptSync(String(p||''),salt,32),pwHash);

(async()=>{
 fs.mkdirSync(DATA,{recursive:true});
 await backup.restore(DATA).catch(e=>console.error('Restore failed:',e.message));
 const store=new Store(path.join(DATA,'fiber.sqlite'));
 const sessionsFile=path.join(DATA,'web-sessions.json');
 let sessions={};try{sessions=JSON.parse(fs.readFileSync(sessionsFile,'utf8'));}catch{}
 const saveSessions=()=>{for(const [k,v] of Object.entries(sessions))if(v.expires<Date.now())delete sessions[k];fs.writeFileSync(sessionsFile,JSON.stringify(sessions));backup.markDirty();};
 const adapter=new WhatsApp(store,path.join(DATA,'whatsapp-session'),process.env.CHROME_PATH||'/usr/bin/chromium');
 const engine=new Engine(store,adapter);
 adapter.on('inbound',m=>engine.inbound(m).catch(e=>store.log('error',e.message)));
 adapter.on('ack',(id,ack,key)=>engine.ack(id,ack,key));
 adapter.on('status',()=>{if(adapter.ready)backup.markDirty();});
 if(store.settings().lan)store.saveSettings({lan:false});
 const internal=randomBytes(32).toString('hex');
 const api=await createApi({store,adapter,engine,dataPath:DATA,desktopToken:internal,port:0});
 engine.start();
 if(store.settings().sender&&fs.existsSync(path.join(DATA,'whatsapp-session')))adapter.connect().catch(e=>store.log('error',e.message));
 backup.schedule(DATA,store);

 const app=express();app.disable('x-powered-by');app.set('trust proxy',true);
 app.use((req,res,next)=>{const o=req.headers.origin;const ok=o&&ORIGINS.includes(o);if(ok){res.set('Access-Control-Allow-Origin',o);res.set('Vary','Origin');res.set('Access-Control-Allow-Headers','Authorization, Content-Type');res.set('Access-Control-Allow-Methods','GET, POST, PUT, DELETE, OPTIONS');}
  res.set('Cache-Control','no-store');res.set('X-Content-Type-Options','nosniff');res.set('Referrer-Policy','no-referrer');if(req.method==='OPTIONS')return res.sendStatus(ok?204:403);next();});
 app.use(express.json({limit:'40mb'}));
 app.get('/',(_q,r)=>r.json({app:'Fiber Follow-up engine',ok:true,whatsapp:adapter.state}));
 const tries=new Map();
 app.post('/auth/login',(req,res)=>{const ip=req.ip||'?';const a=tries.get(ip)||{n:0,until:0};if(a.until>Date.now())return res.status(429).json({error:'TOO_MANY_ATTEMPTS'});
  if(!checkPassword(req.body?.password)){if(++a.n>=8){a.until=Date.now()+15*60000;a.n=0;}tries.set(ip,a);return res.status(401).json({error:'BAD_PASSWORD'});}
  tries.delete(ip);const token=randomBytes(32).toString('hex');sessions[sha(token)]={expires:Date.now()+30*86400000};saveSessions();res.json({token});});
 const auth=(req,res,next)=>{const t=(req.headers.authorization||'').replace(/^Bearer /,'');const s=t&&sessions[sha(t)];if(!s||s.expires<Date.now())return res.status(401).json({error:'UNAUTHORIZED'});req.key=sha(t);next();};
 app.post('/auth/logout',auth,(req,res)=>{delete sessions[req.key];saveSessions();res.json({ok:true});});
 app.use('/api',auth,async(req,res)=>{if(/^\/lan\//.test(req.path))return res.status(403).json({error:'NOT_AVAILABLE_ONLINE'});
  try{const r=await fetch(`http://127.0.0.1:${api.port}${req.url}`,{method:req.method,headers:{Authorization:'Bearer '+internal,'Content-Type':'application/json'},body:['GET','HEAD'].includes(req.method)?undefined:JSON.stringify(req.body??{})});
   res.status(r.status).type('application/json').send(await r.text());if(req.method!=='GET')backup.markDirty();}catch{res.status(502).json({error:'ENGINE_UNAVAILABLE'});}});
 const server=app.listen(PORT,'0.0.0.0',()=>console.log('Fiber Follow-up engine on port',PORT));
 let stopping=false;const stop=async()=>{if(stopping)return;stopping=true;engine.stop();await backup.now(DATA,store).catch(e=>console.error('Final backup:',e.message));try{await adapter.client?.destroy();}catch{}server.close();api.close();process.exit(0);};
 process.on('SIGTERM',stop);process.on('SIGINT',stop);
})().catch(e=>{console.error(e);process.exit(1);});
