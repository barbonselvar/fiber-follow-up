const {randomUUID}=require('node:crypto');
const {parseChoice}=require('./phone.cjs');
const RESULTS=['WORKING_CORRECTLY','WORKING_WITH_PROBLEMS','NOT_WORKING'];
class Engine {
 constructor(store,adapter,notify=()=>{}){this.store=store;this.adapter=adapter;this.notify=notify;this.busy=false;this.stopping=false;this.nextSend=0;}
 async tick(now=new Date()){
  if(this.busy||this.stopping||!this.adapter.ready)return;this.busy=true;
  try {const s=this.store.settings();const hour=now.getHours();if(hour<s.startHour||hour>=s.endHour||now.getTime()<this.nextSend)return;
   const j=this.store.get(`SELECT j.*,c.name,c.phones,p.language,p.template FROM jobs j JOIN customers c ON c.id=j.customerId JOIN campaigns p ON p.id=j.campaignId WHERE p.state='RUNNING' AND j.repliedAt IS NULL AND (j.state='QUEUED' OR (j.state='WAITING' AND j.nextAt<=?)) ORDER BY j.createdAt,j.id LIMIT 1`,now.toISOString());
   if(!j)return;
   const phones=JSON.parse(j.phones);let index=j.phoneIndex;
   if(j.state==='WAITING'){if(!s.fallback){this.store.run("UPDATE jobs SET state='SENT',nextAt=NULL WHERE id=?",j.id);return;}index++;}
   while(index<phones.length){const phone=phones[index];if(!phone){index++;continue;}
    let registered;try{registered=await this.adapter.isRegistered(phone);}catch(e){this.store.log('error','WhatsApp lookup: '+e.message);return;}
    if(!registered){this.store.run('INSERT INTO attempts VALUES(?,?,?,?,?,?,?)',randomUUID(),j.id,phone,null,null,'UNREGISTERED',null);index++;continue;}
    // Recheck after asynchronous lookup: an inbound reply or cancellation may have arrived.
    const fresh=this.store.get('SELECT j.repliedAt,p.state FROM jobs j JOIN campaigns p ON p.id=j.campaignId WHERE j.id=?',j.id);
    if(fresh.repliedAt||fresh.state!=='RUNNING'||!this.adapter.ready)return;
    const attempt=randomUUID();this.store.transaction(()=>{this.store.run("UPDATE jobs SET state='SENDING',phoneIndex=?,contactedPhone=?,error=NULL WHERE id=?",index,phone,j.id);this.store.run('INSERT INTO attempts VALUES(?,?,?,?,?,?,?)',attempt,j.id,phone,null,null,'SENDING',null);});
    try {const msg=await this.adapter.send(phone,j.template.replaceAll('{customer_name}',j.name));const stamp=now.toISOString();this.store.transaction(()=>{this.store.run("UPDATE attempts SET state='SENT',messageId=?,sentAt=? WHERE id=?",msg.id,stamp,attempt);this.store.run("UPDATE jobs SET state=CASE WHEN repliedAt IS NULL THEN ? ELSE 'ANSWERED' END,messageId=?,sentAt=?,nextAt=? WHERE id=?",s.fallback?'WAITING':'SENT',msg.id,stamp,new Date(now.getTime()+s.waitMinutes*60000).toISOString(),j.id);});this.store.log('info','Message sent');}
    catch(e){this.store.run("UPDATE jobs SET state='UNCERTAIN',error=? WHERE id=?",String(e.message),j.id);this.store.run("UPDATE attempts SET state='UNCERTAIN',error=? WHERE id=?",String(e.message),attempt);this.store.log('error','Send uncertain: '+e.message);}
    this.nextSend=Date.now()+s.intervalSeconds*1000;return;
   }
   this.store.run("UPDATE jobs SET state=?,error=?,nextAt=NULL WHERE id=?",j.sentAt?'SENT':'FAILED',j.sentAt?null:'NO_WHATSAPP_NUMBER',j.id);
  }finally{this.busy=false;this.finishCampaigns();}
 }
 finishCampaigns(){this.store.run("UPDATE campaigns SET state='COMPLETE' WHERE state='RUNNING' AND NOT EXISTS (SELECT 1 FROM jobs WHERE campaignId=campaigns.id AND state IN ('QUEUED','SENDING','WAITING'))");}
 async inbound(m){
  if(m.fromMe||m.isGroup||!m.id||!m.phone)return;
  const j=this.store.get(`SELECT j.*,p.language FROM jobs j JOIN campaigns p ON p.id=j.campaignId JOIN attempts a ON a.jobId=j.id WHERE a.phone=? AND j.createdAt<=? AND a.state IN ('SENT','SENDING','DELIVERED','READ') AND (a.sentAt IS NULL OR a.sentAt<=?) ORDER BY j.createdAt DESC LIMIT 1`,m.phone,m.timestamp||new Date().toISOString(),m.timestamp||new Date().toISOString());
  if(!j||this.store.get('SELECT id FROM inbound WHERE id=?',m.id))return;
  const choice=parseChoice(m.body);const stamp=m.timestamp||new Date().toISOString();
  this.store.transaction(()=>{this.store.run('INSERT INTO inbound VALUES(?,?,?,?,?,?)',m.id,j.id,m.phone,(m.body||'').slice(0,16000),m.hasMedia?1:0,stamp);this.store.run("UPDATE jobs SET state='ANSWERED',reply=?,repliedAt=?,nextAt=NULL,result=CASE WHEN ? IS NOT NULL THEN ? ELSE result END WHERE id=?",m.hasMedia&&!m.body?'[Audio / média]':m.body||'',stamp,choice,choice?RESULTS[choice-1]:null,j.id);});
  this.notify('reply');const s=this.store.settings();
  if(choice&&s.autoReply&&!j.autoReply){this.store.run("UPDATE jobs SET autoReply='SENDING' WHERE id=? AND autoReply IS NULL",j.id);try{await this.adapter.send(m.phone,s.replies[j.language][choice-1]);this.store.run("UPDATE jobs SET autoReply='SENT' WHERE id=?",j.id);}catch(e){this.store.run("UPDATE jobs SET autoReply='UNCERTAIN',error=? WHERE id=?",e.message,j.id);}}
 }
 ack(messageId,ack,key){if(ack<1)return;const state=ack>=3?'READ':ack>=2?'DELIVERED':'SENT';const rank={SENT:1,DELIVERED:2,READ:3};key=key||String(messageId).split('_').pop();for(const a of this.store.all("SELECT id,state,messageId FROM attempts WHERE messageId=? OR (length(?)>0 AND substr(messageId,-length(?)-1)='_'||?)",messageId,key,key,key))if((rank[a.state]||0)<rank[state])this.store.run('UPDATE attempts SET state=? WHERE id=?',state,a.id);}
 start(){this.timer=setInterval(()=>this.tick().catch(e=>this.store.log('error',e.message)),1000);this.retentionTimer=setInterval(()=>this.retention(),3600000);}
 retention(){const days=this.store.settings().retentionDays;if(!days)return;const cutoff=new Date(Date.now()-days*86400000).toISOString();this.store.transaction(()=>{this.store.run('DELETE FROM inbound WHERE createdAt<?',cutoff);this.store.run("DELETE FROM attempts WHERE jobId IN (SELECT id FROM jobs WHERE createdAt<? AND state NOT IN ('QUEUED','SENDING','WAITING'))",cutoff);this.store.run("DELETE FROM jobs WHERE createdAt<? AND state NOT IN ('QUEUED','SENDING','WAITING')",cutoff);this.store.run('DELETE FROM customers WHERE createdAt<? AND NOT EXISTS(SELECT 1 FROM jobs WHERE customerId=customers.id)',cutoff);this.store.run('DELETE FROM campaigns WHERE NOT EXISTS(SELECT 1 FROM jobs WHERE campaignId=campaigns.id)');});}
 stop(){this.stopping=true;clearInterval(this.timer);clearInterval(this.retentionTimer);}
}
module.exports={Engine,RESULTS};

