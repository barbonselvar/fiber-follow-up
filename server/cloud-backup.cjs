// Encrypted persistence for the cloud engine. The free host has no permanent
// disk, so the database, login sessions and WhatsApp session are archived,
// encrypted (AES-256-GCM, key = BACKUP_KEY secret) and stored in a PRIVATE
// Hugging Face dataset repository.
const fs=require('node:fs'),path=require('node:path'),os=require('node:os');
const {execFileSync}=require('node:child_process');
const {randomBytes,scryptSync,createCipheriv,createDecipheriv}=require('node:crypto');
const TOKEN=process.env.HF_TOKEN||'',REPO=process.env.BACKUP_REPO||'',KEY=process.env.BACKUP_KEY||'';
const FILE='fiber-backup.bin',MAGIC=Buffer.from('FFC1');
const enabled=()=>Boolean(TOKEN&&REPO&&KEY.length>=16);
const repo=()=>({type:'dataset',name:REPO}),credentials=()=>({accessToken:TOKEN});
function encrypt(buf){const salt=randomBytes(16),iv=randomBytes(12);const c=createCipheriv('aes-256-gcm',scryptSync(KEY,salt,32),iv);const body=Buffer.concat([c.update(buf),c.final()]);return Buffer.concat([MAGIC,salt,iv,c.getAuthTag(),body]);}
function decrypt(buf){if(!buf.subarray(0,4).equals(MAGIC))throw Error('BAD_BACKUP');const d=createDecipheriv('aes-256-gcm',scryptSync(KEY,buf.subarray(4,20),32),buf.subarray(20,32));d.setAuthTag(buf.subarray(32,48));return Buffer.concat([d.update(buf.subarray(48)),d.final()]);}
async function restore(dir){
 if(!enabled()){console.warn('Backup disabled: set HF_TOKEN, BACKUP_REPO and BACKUP_KEY secrets');return false;}
 if(fs.existsSync(path.join(dir,'fiber.sqlite')))return false;
 const hub=require('@huggingface/hub');
 try{await hub.createRepo({repo:repo(),private:true,credentials:credentials()});console.log('Created private backup dataset');return false;}catch(e){if(!/exist|409|conflict/i.test(String(e.message)))console.warn('createRepo:',e.message);}
 const res=await hub.downloadFile({repo:repo(),path:FILE,credentials:credentials()}).catch(()=>null);
 if(!res){console.log('No backup yet');return false;}
 const tmp=path.join(os.tmpdir(),'fiber-restore.tgz');fs.writeFileSync(tmp,decrypt(Buffer.from(await res.arrayBuffer())));
 execFileSync('tar',['-xzf',tmp,'-C',dir]);fs.rmSync(tmp,{force:true});console.log('Data restored from encrypted backup');return true;
}
let busy=false,dirty=false,last=0;
async function now(dir,store){
 if(!enabled()||busy)return;busy=true;const work=fs.mkdtempSync(path.join(os.tmpdir(),'fiber-bk-'));
 try{store.db.exec(`VACUUM INTO '${path.join(work,'fiber.sqlite').replaceAll("'","''")}'`);
  const items=['fiber.sqlite'];if(fs.existsSync(path.join(dir,'web-sessions.json'))){fs.copyFileSync(path.join(dir,'web-sessions.json'),path.join(work,'web-sessions.json'));items.push('web-sessions.json');}
  const tgz=path.join(work,'data.tgz');const args=['-czf',tgz,'-C',work,...items];
  if(fs.existsSync(path.join(dir,'whatsapp-session')))args.push('-C',dir,...['Cache','Code Cache','GPUCache','CacheStorage','DawnCache','DawnGraphiteCache','DawnWebGPUCache','GrShaderCache','ShaderCache','Crashpad','component_crx_cache','optimization_guide_model_store'].map(x=>'--exclude='+x),'--exclude=*.log','whatsapp-session');
  execFileSync('tar',args);const enc=encrypt(fs.readFileSync(tgz));
  await require('@huggingface/hub').uploadFile({repo:repo(),credentials:credentials(),file:{path:FILE,content:new Blob([enc])},commitTitle:'backup'});
  dirty=false;last=Date.now();console.log('Backup saved',Math.round(enc.length/1024),'KB');
 }finally{busy=false;fs.rmSync(work,{recursive:true,force:true});}
}
function schedule(dir,store){if(!enabled())return;const log=store.log.bind(store);store.log=(l,e)=>{log(l,e);dirty=true;};
 setInterval(()=>{if((dirty&&Date.now()-last>120000)||Date.now()-last>30*60000)now(dir,store).catch(e=>console.error('Backup failed:',e.message));},60000).unref();}
module.exports={restore,now,schedule,markDirty:()=>{dirty=true;},encrypt,decrypt};
