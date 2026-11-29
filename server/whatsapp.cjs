const {EventEmitter}=require('node:events');
const {normalizePhone}=require('./phone.cjs');
const REPLY_TYPES=new Set(['chat','ptt','audio','image','video','document','sticker','location','vcard','buttons_response','list_response','template_button_reply']);
class WhatsApp extends EventEmitter {
 static isCustomerMessage(m){if(!REPLY_TYPES.has(m.type))return false;return Boolean(m.hasMedia||String(m.body||'').trim()||m.type!=='chat');}
 constructor(store,dataPath,chromePath){super();this.store=store;this.dataPath=dataPath;this.chromePath=chromePath;this.state='DISCONNECTED';this.ready=false;this.qr=null;this.number=null;this.error=null;this.generation=0;}
 status(){return {state:this.state,ready:this.ready,qr:this.qr,number:this.number,error:this.error};}
 async connect(){this.manual=false;clearTimeout(this.reconnectTimer);if(this.client||this.state==='CONNECTING')return;const generation=++this.generation;this.state='CONNECTING';this.error=null;
  const {Client,LocalAuth}=require('whatsapp-web.js');const QRCode=require('qrcode');
  const client=new Client({authStrategy:new LocalAuth({dataPath:this.dataPath}),puppeteer:{headless:true,pipe:true,executablePath:this.chromePath,args:['--disable-gpu','--no-first-run',...String(process.env.FIBER_CHROME_ARGS||'').split(' ').filter(Boolean)]},webVersionCache:{type:'local'}});this.client=client;
  client.on('qr',async code=>{if(generation!==this.generation)return;this.qr=await QRCode.toDataURL(code,{width:300,margin:2});this.state='QR';this.emit('status');});
  client.on('ready',async()=>{if(generation!==this.generation)return;this.number='+'+client.info.wid.user;const expected=normalizePhone(this.store.settings().sender);if(this.number!==expected){this.error='SENDER_MISMATCH';this.ready=false;this.state='MISMATCH';this.emit('status');await this.disconnect(false);return;}this.qr=null;this.retries=0;this.state='READY';this.ready=true;this.emit('status');});
  client.on('auth_failure',reason=>{this.ready=false;this.state='AUTH_FAILURE';this.error=String(reason);this.emit('status');});
  client.on('disconnected',reason=>{if(generation!==this.generation)return;this.ready=false;this.state='DISCONNECTED';this.error=String(reason);this.client=null;this.emit('status');client.destroy().catch(()=>{});if(String(reason)!=='LOGOUT')this.scheduleReconnect();});
  client.on('message',async m=>{try{if(m.fromMe||m.from.endsWith('@g.us')||m.from==='status@broadcast')return;if(!WhatsApp.isCustomerMessage(m)){this.store.log('info','Ignored WhatsApp event type '+m.type);return;}const phone=await this.resolvePhone(client,m);if(!phone){this.store.log('error','Inbound: unresolved sender '+m.from);return;}this.emit('inbound',{id:m.id._serialized,phone,body:m.body,fromMe:m.fromMe,isGroup:false,hasMedia:m.hasMedia,timestamp:new Date(m.timestamp*1000).toISOString()});}catch(e){this.store.log('error','Inbound: '+e.message);}});
  client.on('message_ack',(m,a)=>{this.store.log('info','WhatsApp ack '+a+' for '+m.id.id);this.emit('ack',m.id._serialized,a,m.id.id);});
  client.on('change_state',state=>{if(['CONFLICT','UNPAIRED','UNPAIRED_IDLE','TIMEOUT'].includes(state)){this.ready=false;this.state=state;this.emit('status');}});
  client.initialize().catch(e=>{if(generation!==this.generation)return;this.ready=false;this.state='ERROR';this.error=e.message;this.client=null;client.destroy().catch(()=>{});this.emit('status');this.scheduleReconnect();});
 }
 scheduleReconnect(){clearTimeout(this.reconnectTimer);if(this.manual||this.state==='MISMATCH')return;this.retries=(this.retries||0)+1;const delay=Math.min(300000,5000*2**Math.min(this.retries-1,6));this.store.log('info','WhatsApp reconnect in '+delay/1000+'s');this.reconnectTimer=setTimeout(()=>{this.connect().catch(e=>this.store.log('error','Reconnect: '+e.message));},delay);this.reconnectTimer.unref?.();}
 async resolvePhone(client,m){const from=m.author||m.from;if(from.endsWith('@c.us'))return normalizePhone('+'+from.split('@')[0]);if(from.endsWith('@lid')){try{const [r]=await client.getContactLidAndPhone([from]);const pn=r?.pn;if(pn)return normalizePhone('+'+String(pn).split('@')[0]);}catch(e){this.store.log('error','LID lookup: '+e.message);}}try{const c=await m.getContact();if(c?.number)return normalizePhone('+'+c.number);}catch{}return null;}
 async disconnect(erase=false){this.manual=true;clearTimeout(this.reconnectTimer);this.generation++;this.ready=false;const c=this.client;this.client=null;try{if(c){if(erase)await c.logout();await c.destroy();}}finally{this.qr=null;if(this.state!=='MISMATCH')this.state='DISCONNECTED';if(erase){const fs=require('node:fs');fs.rmSync(this.dataPath,{recursive:true,force:true,maxRetries:5,retryDelay:400});}this.emit('status');}}
 async pairingCode(){if(!this.client)throw Error('CONNECT_FIRST');return this.client.requestPairingCode(this.store.settings().sender.replace(/\D/g,''));}
 async isRegistered(phone){if(!this.ready)throw Error('WHATSAPP_OFFLINE');return Boolean(await this.client.getNumberId(phone.slice(1)));}
 async send(phone,text){if(this.store.settings().dryRun){const id='dryrun_'+require('node:crypto').randomUUID();this.store.log('info','[DRY-RUN] simulated send to '+phone+' ('+String(text).length+' chars), nothing transmitted');this.dryRunOutbox=(this.dryRunOutbox||[]).slice(-49).concat({id,phone,text,at:new Date().toISOString()});setTimeout(()=>this.emit('ack',id,2),1500).unref?.();setTimeout(()=>this.emit('ack',id,3),3000).unref?.();return {id,dryRun:true};}
  if(!this.ready)throw Error('WHATSAPP_OFFLINE');const m=await this.client.sendMessage(phone.slice(1)+'@c.us',text);return {id:m.id._serialized};}
}
module.exports={WhatsApp};

