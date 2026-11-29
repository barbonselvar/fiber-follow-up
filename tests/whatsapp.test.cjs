const test=require('node:test');const assert=require('node:assert');
const {WhatsApp}=require('../server/whatsapp.cjs');
const store={logs:[],log(l,e){this.logs.push(e);},settings:()=>({sender:'+212600000099'})};
test('resolvePhone handles @c.us, @lid and contact fallback',async()=>{
 const w=new WhatsApp(store,'x',null);
 assert.equal(await w.resolvePhone({},{from:'212600000042@c.us'}),'+212600000042');
 const client={getContactLidAndPhone:async ids=>[{lid:ids[0],pn:'212600000042@c.us'}]};
 assert.equal(await w.resolvePhone(client,{from:'98765432101234@lid'}),'+212600000042');
 const bad={getContactLidAndPhone:async()=>{throw Error('x');}};
 assert.equal(await w.resolvePhone(bad,{from:'1@lid',getContact:async()=>({number:'212600000042'})}),'+212600000042');
 assert.equal(await w.resolvePhone(bad,{from:'1@lid',getContact:async()=>({})}),null);
});
test('reconnect is scheduled with backoff and cancelled by manual disconnect',async()=>{
 const w=new WhatsApp(store,'x',null);let calls=0;w.connect=async()=>{calls++;};
 w.scheduleReconnect();assert.equal(w.retries,1);assert.ok(w.reconnectTimer);
 w.scheduleReconnect();assert.equal(w.retries,2);
 await w.disconnect(false);assert.equal(w.manual,true);
 w.scheduleReconnect();assert.equal(w.retries,2,'no reconnect after manual disconnect');
 clearTimeout(w.reconnectTimer);assert.equal(calls,0);
});
test('system/protocol events are not treated as customer replies',()=>{
 const ok=m=>WhatsApp.isCustomerMessage(m);
 assert.equal(ok({type:'e2e_notification',body:''}),false);
 assert.equal(ok({type:'notification_template',body:''}),false);
 assert.equal(ok({type:'protocol',body:''}),false);
 assert.equal(ok({type:'ciphertext',body:''}),false);
 assert.equal(ok({type:'chat',body:'  '}),false);
 assert.equal(ok({type:'chat',body:'1'}),true);
 assert.equal(ok({type:'ptt',body:'',hasMedia:true}),true);
});
test('delivery ack matches by message key even when serialized address differs (@lid vs @c.us)',()=>{
 const fs=require('node:fs'),os=require('node:os'),path=require('node:path');const {Store}=require('../server/store.cjs');const {Engine}=require('../server/engine.cjs');
 const s=new Store(path.join(fs.mkdtempSync(path.join(os.tmpdir(),'ack-')),'a.sqlite'));const e=new Engine(s,{});
 s.run("INSERT INTO customers VALUES('c','Z','[]','[]','[]','x')");s.run("INSERT INTO campaigns VALUES('p','x','COMPLETE','fr','t')");s.run("INSERT INTO jobs(id,customerId,campaignId,createdAt) VALUES('j','c','p','x')");
 s.run("INSERT INTO attempts VALUES('a','j','+212600000042','true_111111111111111@lid_3EB0ABC',NULL,'SENT',NULL)");
 e.ack('true_212600000042@c.us_3EB0ABC',2,'3EB0ABC');assert.equal(s.get('SELECT state FROM attempts').state,'DELIVERED');
 e.ack('x',1,'3EB0ABC');assert.equal(s.get('SELECT state FROM attempts').state,'DELIVERED','never downgrades');
 e.ack('true_x@lid_3EB0ABC',3);assert.equal(s.get('SELECT state FROM attempts').state,'READ');
 e.ack('y',3,'OTHER');assert.equal(s.get('SELECT state FROM attempts').state,'READ');
});
