// Browser-only data layer used when the app runs on GitHub Pages (no Windows engine).
// It answers the same API routes as server/api.cjs and stores data in the browser.
// WhatsApp messages are opened pre-filled in WhatsApp (wa.me); the user taps Send.
import * as XLSX from 'xlsx';
// Reused unchanged from the desktop server
// @ts-ignore
import importer from '../server/importer.cjs';
// @ts-ignore
import phone from '../server/phone.cjs';
// @ts-ignore
import defaultsModule from '../server/defaults.cjs';

const {normalizePhone,parseChoice}=phone as any;const {defaults}=defaultsModule as any;
const RESULTS=['WORKING_CORRECTLY','WORKING_WITH_PROBLEMS','NOT_WORKING'];
const KEY='fiberWebDB';const uid=()=>crypto.randomUUID();const now=()=>new Date().toISOString();
type DB={settings:any;customers:any[];campaigns:any[];jobs:any[];inbound:any[];logs:any[]};
function load():DB{try{const d=JSON.parse(localStorage.getItem(KEY)||'');if(d&&d.customers)return d;}catch{}return {settings:{},customers:[],campaigns:[],jobs:[],inbound:[],logs:[]};}
let db=load();
function save(){localStorage.setItem(KEY,JSON.stringify(db));}
function settings(){return {...structuredClone(defaults),onboarded:true,...db.settings};}
function log(level:string,event:string){db.logs.unshift({id:Date.now()+Math.random(),level,event,createdAt:now()});db.logs=db.logs.slice(0,1000);}
function latestJob(cid:string){return db.jobs.filter(j=>j.customerId===cid).sort((a,b)=>b.createdAt.localeCompare(a.createdAt))[0];}
function customers(){return db.customers.map(c=>{const j=latestJob(c.id)||{};return {...c,jobId:j.id||null,campaignId:j.campaignId||null,state:j.state||null,contactedPhone:j.contactedPhone||null,sentAt:j.sentAt||null,reply:j.reply??null,repliedAt:j.repliedAt||null,result:j.result||null,autoReply:j.autoReply||null,error:j.error||null};}).sort((a,b)=>b.createdAt.localeCompare(a.createdAt));}
function finishCampaigns(){for(const p of db.campaigns)if(p.state==='RUNNING'&&!db.jobs.some(j=>j.campaignId===p.id&&['QUEUED','SENDING','WAITING'].includes(j.state)))p.state='COMPLETE';}
function b64(bytes:ArrayBuffer|Uint8Array){const u=bytes instanceof Uint8Array?bytes:new Uint8Array(bytes);let s='';for(let i=0;i<u.length;i+=0x8000)s+=String.fromCharCode(...u.subarray(i,i+0x8000));return btoa(s);}
function unb64(s:string){const bin=atob(s);const u=new Uint8Array(bin.length);for(let i=0;i<bin.length;i++)u[i]=bin.charCodeAt(i);return u;}
function readFile(bytes:Uint8Array){const binary=bytes[0]===0x50&&bytes[1]===0x4b||bytes[0]===0xd0&&bytes[1]===0xcf;const book=binary?XLSX.read(bytes,{type:'array',cellText:true}):XLSX.read(new TextDecoder().decode(bytes).replace(/^﻿/,''),{type:'string',cellText:true});if(!book.SheetNames.length)throw Error('EMPTY_FILE');const rows:any[][]=XLSX.utils.sheet_to_json(book.Sheets[book.SheetNames[0]],{header:1,raw:false,defval:''});if(rows.length>50001)throw Error('MAX_50000_ROWS');return {headers:(rows[0]||[]).map(String),rows:rows.slice(1).filter(r=>r.some(x=>String(x).trim()))};}
async function sheet(headers:string[],rows:any[][],name:string){const ExcelJS=(await import('exceljs')).default;const b=new ExcelJS.Workbook();const s=b.addWorksheet(name);s.addRow(headers);rows.forEach(r=>s.addRow(r));s.columns.forEach((col:any,i:number)=>{col.width=i===0?28:24;col.numFmt=i>=1&&i<=4?'@':undefined;});s.views=[{state:'frozen',ySplit:1}];s.getRow(1).eachCell((c:any)=>{c.font={bold:true,color:{argb:'FFFFFFFF'}};c.fill={type:'pattern',pattern:'solid',fgColor:{argb:'FF143C40'}};});return b64(await b.xlsx.writeBuffer() as ArrayBuffer);}
async function aesKey(password:string,salt:Uint8Array<ArrayBuffer>|Uint8Array){const base=await crypto.subtle.importKey('raw',new TextEncoder().encode(password),'PBKDF2',false,['deriveKey']);return crypto.subtle.deriveKey({name:'PBKDF2',salt:salt as BufferSource,iterations:250000,hash:'SHA-256'},base,{name:'AES-GCM',length:256},false,['encrypt','decrypt']);}
const previews=new Map<string,any>();

export async function webApi(method:string,path:string,body:any={}):Promise<any>{
 const [route,query]=path.split('?');const q=new URLSearchParams(query||'');const s=settings();
 const r=await (async()=>{
 if(method==='GET'&&route==='/state'){const cs=customers();const jobs=db.jobs;return {settings:s,customers:cs,campaigns:[...db.campaigns].sort((a,b)=>b.createdAt.localeCompare(a.createdAt)),whatsapp:{state:'WEB',ready:true,qr:null,number:s.sender||null,error:null},web:true,stats:{total:cs.length,sent:jobs.filter(j=>j.sentAt).length,received:db.inbound.length,working:jobs.filter(j=>j.result==='WORKING_CORRECTLY').length,problems:jobs.filter(j=>j.result==='WORKING_WITH_PROBLEMS').length,notWorking:jobs.filter(j=>j.result==='NOT_WORKING').length,noReply:jobs.filter(j=>j.sentAt&&!j.repliedAt).length,invalid:cs.filter(c=>c.issues.some((i:string)=>i.includes('INVALID')||i==='NO_VALID_PHONE')).length,failed:jobs.filter(j=>['FAILED','UNCERTAIN'].includes(j.state)).length,done:jobs.filter(j=>!['QUEUED','SENDING','WAITING'].includes(j.state)).length,jobs:jobs.length},logs:db.logs.slice(0,80)};}
 if(method==='PUT'&&route==='/settings'){const out:any={};for(const k of ['autoReply','fallback','notifications','onboarded','dryRun'])if(typeof body[k]==='boolean')out[k]=body[k];
  for(const [k,allowed] of Object.entries({uiLang:['ar','fr'],messageLang:['ar','fr'],theme:['light','dark'],country:['MA','FR','DZ','TN','BE','ES','CA','US','GB','DE']}))if(body[k]!==undefined){if(!(allowed as string[]).includes(body[k]))throw Error('INVALID_'+k);out[k]=body[k];}
  for(const [k,min,max] of [['waitMinutes',1,43200],['intervalSeconds',5,3600],['startHour',0,23],['endHour',1,24],['retentionDays',0,3650]] as [string,number,number][])if(body[k]!==undefined){if(!Number.isInteger(body[k])||body[k]<min||body[k]>max)throw Error('INVALID_'+k);out[k]=body[k];}
  if(body.sender!==undefined&&body.sender!==''){const p=normalizePhone(body.sender,body.country||s.country);if(!p)throw Error('INVALID_SENDER');out.sender=p;}
  if(body.messages){if(!['ar','fr'].every(l=>typeof body.messages[l]==='string'&&body.messages[l].length>0))throw Error('INVALID_MESSAGES');out.messages=body.messages;}
  if(body.replies){if(!['ar','fr'].every(l=>Array.isArray(body.replies[l])&&body.replies[l].length===3))throw Error('INVALID_REPLIES');out.replies=body.replies;}
  db.settings={...db.settings,...out};return {ok:true};}
 if(method==='POST'&&route.startsWith('/whatsapp/'))return {ok:true};
 if(method==='POST'&&route==='/import/preview'){if(typeof body.base64!=='string'||body.base64.length>30e6)throw Error('MAX_FILE_20MB');const result=importer.preview(readFile(unb64(body.base64)),body.mapping,s.country,customers());const id=uid();previews.set(id,result);return {id,...result};}
 if(method==='POST'&&route==='/import/commit'){const p=previews.get(body.id);if(!p)throw Error('PREVIEW_EXPIRED');let imported=0,skipped=0;const phones=new Set(db.customers.flatMap(c=>c.phones.filter(Boolean)));const keys=new Set(db.customers.map(c=>c.name.toLowerCase()+'|'+JSON.stringify(c.phones)));
  for(const c of p.customers){const key=c.name.toLowerCase()+'|'+JSON.stringify(c.phones);if(c.issues.some((x:string)=>['MISSING_NAME','DUPLICATE_CUSTOMER','SHARED_PHONE'].includes(x))||keys.has(key)||c.phones.some((x:string)=>x&&phones.has(x))){skipped++;continue;}db.customers.push({id:uid(),name:c.name,phones:c.phones,rawPhones:c.rawPhones,issues:c.issues,createdAt:now()});keys.add(key);c.phones.filter(Boolean).forEach((x:string)=>phones.add(x));imported++;}
  previews.delete(body.id);log('info','Import: '+imported);return {imported,skipped};}
 if(method==='POST'&&route==='/customers'){const name=String(body.name||'').trim().slice(0,200);if(!name)throw Error('MISSING_NAME');const raw=[body.phone1,body.phone2,body.phone3].map(x=>String(x??'').trim().slice(0,40));const phones=raw.map(x=>x?normalizePhone(x,s.country):null);if(raw.some((x,i)=>x&&!phones[i]))throw Error('INVALID_PHONE');if(!phones.some(Boolean))throw Error('MISSING_PHONE');if(new Set(phones.filter(Boolean)).size!==phones.filter(Boolean).length)throw Error('DUPLICATE_PHONE');const owned=new Set(db.customers.flatMap(c=>c.phones.filter(Boolean)));if(phones.some(x=>x&&owned.has(x)))throw Error('PHONE_EXISTS');const id=uid();db.customers.push({id,name,phones,rawPhones:raw,issues:[],createdAt:now()});log('info','Customer added manually');return {id};}
 const del=route.match(/^\/customers\/([^/]+)$/);if(method==='DELETE'&&del){const id=del[1];if(!db.customers.some(c=>c.id===id))throw Error('UNKNOWN_CUSTOMER');const jobIds=new Set(db.jobs.filter(j=>j.customerId===id).map(j=>j.id));db.inbound=db.inbound.filter(i=>!jobIds.has(i.jobId));db.jobs=db.jobs.filter(j=>j.customerId!==id);db.customers=db.customers.filter(c=>c.id!==id);db.campaigns=db.campaigns.filter(p=>db.jobs.some(j=>j.campaignId===p.id));log('info','Customer removed');return {ok:true};}
 if(method==='POST'&&route==='/campaigns'){const ids=[...new Set(body.customerIds||[])] as string[];if(!ids.length)throw Error('SELECT_CUSTOMERS');const id=uid();const tpl=s.messages[s.messageLang];
  for(const cid of ids){if(!db.customers.some(c=>c.id===cid))throw Error('UNKNOWN_CUSTOMER');if(db.jobs.some(j=>j.customerId===cid&&(['QUEUED','SENDING','WAITING','UNCERTAIN'].includes(j.state)||(j.state==='SENT'&&!j.repliedAt))))throw Error('ACTIVE_CUSTOMER');}
  db.campaigns.push({id,createdAt:now(),state:'RUNNING',language:s.messageLang,template:tpl});
  for(const cid of ids){const c=db.customers.find(x=>x.id===cid);const idx=c.phones.findIndex(Boolean);db.jobs.push({id:uid(),customerId:cid,campaignId:id,phoneIndex:Math.max(0,idx),contactedPhone:idx>=0?c.phones[idx]:null,state:idx>=0?'QUEUED':'FAILED',error:idx>=0?null:'NO_WHATSAPP_NUMBER',result:'NO_REPLY',createdAt:now()});}
  finishCampaigns();log('info','Campaign created');return {id};}
 const camp=route.match(/^\/campaigns\/([^/]+)\/(pause|resume|cancel)$/);if(method==='POST'&&camp){const p=db.campaigns.find(x=>x.id===camp[1]);if(!p||['CANCELLED','COMPLETE'].includes(p.state))throw Error('CAMPAIGN_CLOSED');p.state={pause:'PAUSED',resume:'RUNNING',cancel:'CANCELLED'}[camp[2]];if(p.state==='CANCELLED')db.jobs.filter(j=>j.campaignId===p.id&&['QUEUED','WAITING'].includes(j.state)).forEach(j=>j.state='CANCELLED');return {ok:true};}
 // Web: the user opened WhatsApp with the pre-filled message and sent it.
 const sent=route.match(/^\/web\/sent\/([^/]+)$/);if(method==='POST'&&sent){const j=db.jobs.find(x=>x.id===sent[1]&&x.state==='QUEUED');if(!j)throw Error('NOT_QUEUED');j.state='SENT';j.sentAt=now();log('info','Message sent');finishCampaigns();return {ok:true};}
 // Record the customer's WhatsApp reply (1/2/3) entered by the user.
 if(method==='POST'&&(route==='/dryrun/reply'||route==='/web/reply')){const j=db.jobs.filter(x=>x.customerId===body.customerId&&x.sentAt).sort((a,b)=>b.createdAt.localeCompare(a.createdAt))[0];if(!j)throw Error('NOT_SENT');const text=String(body.body||'').slice(0,1000);const choice=parseChoice(text);const stamp=now();db.inbound.push({id:uid(),jobId:j.id,phone:j.contactedPhone,body:text,hasMedia:0,createdAt:stamp});j.state='ANSWERED';j.reply=text;j.repliedAt=stamp;j.nextAt=null;if(choice)j.result=RESULTS[choice-1];if(choice&&s.autoReply&&!j.autoReply)j.autoReply='SENT';log('info','Reply recorded');return {ok:true,recorded:true};}
 const conv=route.match(/^\/conversation\/([^/]+)$/);if(method==='GET'&&conv){const ids=new Set(db.jobs.filter(j=>j.customerId===conv[1]).map(j=>j.id));return db.inbound.filter(i=>ids.has(i.jobId)).sort((a,b)=>a.createdAt.localeCompare(b.createdAt));}
 if(method==='GET'&&route==='/template')return {filename:'Customers-Template.xlsx',base64:await sheet(['Nom du client','Téléphone 1','Téléphone 2','Téléphone 3'],[['Exemple uniquement - à remplacer','0600000000','','']],'Clients')};
 if(method==='GET'&&route==='/report'){let rows=customers();const filter=q.get('filter');const period=q.get('period')||'all';if(period!=='all'){const days=({day:1,week:7,month:30} as any)[period];rows=rows.filter(c=>c.sentAt&&Date.parse(c.sentAt)>=Date.now()-days*86400000);}
  if(filter&&filter!=='all')rows=rows.filter(c=>filter==='invalid'?c.issues.some((i:string)=>i.includes('INVALID')||i==='NO_VALID_PHONE'):filter==='failed'?['FAILED','UNCERTAIN'].includes(c.state):filter==='NO_REPLY'?c.sentAt&&!c.repliedAt:c.result===filter);
  const data=rows.map(c=>[c.name,...c.phones.map((p:string)=>p||''),c.contactedPhone||'',c.state||'',c.reply||'',c.result||'NO_REPLY',c.sentAt?new Date(c.sentAt).toLocaleString('fr-FR'):'',c.repliedAt?new Date(c.repliedAt).toLocaleString('fr-FR'):'',c.autoReply||'',c.error||'']);
  return {filename:'Fiber-Report-'+now().slice(0,10)+'.xlsx',base64:await sheet(['Client','Téléphone 1','Téléphone 2','Téléphone 3','Contacté','Envoi','Réponse','Résultat','Envoyé le','Répondu le','Réponse auto','Erreur'],data,'Suivi')};}
 if(method==='POST'&&route==='/backup'){const pw=String(body.password||'');if(pw.length<12)throw Error('PASSWORD_MIN_12');const salt=crypto.getRandomValues(new Uint8Array(16)),iv=crypto.getRandomValues(new Uint8Array(12));const enc=new Uint8Array(await crypto.subtle.encrypt({name:'AES-GCM',iv},await aesKey(pw,salt),new TextEncoder().encode(JSON.stringify(db))));const out=new Uint8Array(4+16+12+enc.length);out.set(new TextEncoder().encode('FFW1'));out.set(salt,4);out.set(iv,20);out.set(enc,32);return {filename:'Fiber-Backup-'+now().slice(0,10)+'.ffbackup',base64:b64(out)};}
 if(method==='POST'&&route==='/restore'){const buf=unb64(String(body.base64||''));if(new TextDecoder().decode(buf.subarray(0,4))!=='FFW1')throw Error('INVALID_BACKUP');let plain;try{plain=await crypto.subtle.decrypt({name:'AES-GCM',iv:buf.subarray(20,32) as BufferSource},await aesKey(String(body.password||''),buf.subarray(4,20)),buf.subarray(32) as BufferSource);}catch{throw Error('INVALID_BACKUP');}const d=JSON.parse(new TextDecoder().decode(plain));if(!d.customers)throw Error('INVALID_BACKUP');db=d;return {ok:true};}
 if(method==='DELETE'&&route==='/data'){db={settings:db.settings,customers:[],campaigns:[],jobs:[],inbound:[],logs:[]};return {ok:true};}
 throw Error('NOT_AVAILABLE_ONLINE');
 })();
 if(method!=='GET')save();return r;
}
// WhatsApp click-to-chat links corrupt keycap emoji (1️⃣ → �): write them as bold digits (*1*) instead.
export function waLink(phoneNumber:string,text:string){const safe=String(text).replace(/([0-9#*])️?⃣/g,'*$1*');return 'https://wa.me/'+String(phoneNumber).replace(/\D/g,'')+'?text='+encodeURIComponent(safe);}
