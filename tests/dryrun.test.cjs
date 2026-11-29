const test=require('node:test');const assert=require('node:assert');const fs=require('node:fs'),os=require('node:os'),path=require('node:path');
const {Store}=require('../server/store.cjs');const {Engine}=require('../server/engine.cjs');const {WhatsApp}=require('../server/whatsapp.cjs');
const {randomUUID}=require('node:crypto');
function setup(extra={}){const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ffdry-'));const store=new Store(path.join(dir,'t.sqlite'));
 store.saveSettings({dryRun:true,autoReply:true,fallback:false,startHour:0,endHour:24,intervalSeconds:5,messageLang:'fr',sender:'+212600000099',...extra});
 const w=new WhatsApp(store,dir,null);w.ready=true;const real=[];
 w.client={sendMessage:async(...a)=>{real.push(a);throw Error('REAL SEND ATTEMPTED');},getNumberId:async()=>({})};
 const engine=new Engine(store,w);w.on('ack',(id,a)=>engine.ack(id,a));
 const add=(name,phones)=>{const id=randomUUID();store.run('INSERT INTO customers VALUES(?,?,?,?,?,?)',id,name,JSON.stringify(phones),JSON.stringify(phones),'[]',new Date().toISOString());return id;};
 return {store,w,engine,real,add,dir};}
test('dry-run: personalised send, simulated delivery, reply, status and auto-reply never transmit',async()=>{
 const {store,w,engine,real,add}=setup();const cid=add('Zakaria',['+212600000042',null,null]);
 store.createCampaign([cid]);await engine.tick(new Date());
 const job=store.get('SELECT * FROM jobs');assert.equal(job.state,'SENT');assert.match(job.messageId,/^dryrun_/);
 assert.match(w.dryRunOutbox[0].text,/^Bonjour Zakaria,/);assert.ok(!w.dryRunOutbox[0].text.includes('{customer_name}'));
 await new Promise(r=>setTimeout(r,3300));
 assert.equal(store.get('SELECT state FROM attempts').state,'READ');
 await engine.inbound({id:'in1',phone:'+212600000042',body:'2',timestamp:new Date().toISOString()});
 const after=store.get('SELECT * FROM jobs');assert.equal(after.state,'ANSWERED');assert.equal(after.result,'WORKING_WITH_PROBLEMS');assert.equal(after.autoReply,'SENT');
 assert.equal(w.dryRunOutbox.length,2,'auto-reply simulated');
 await engine.inbound({id:'in1',phone:'+212600000042',body:'2',timestamp:new Date().toISOString()});
 await engine.inbound({id:'in2',phone:'+212600000042',body:'1',timestamp:new Date().toISOString()});
 assert.equal(w.dryRunOutbox.length,2,'no duplicate auto-reply');
 assert.equal(real.length,0,'nothing transmitted');
});
test('dry-run: duplicate campaign for an un-answered customer is refused; scheduler sends once',async()=>{
 const {store,engine,real,add,w}=setup({autoReply:false});const cid=add('Zakaria',['+212600000042',null,null]);
 store.createCampaign([cid]);assert.throws(()=>store.createCampaign([cid]),/ACTIVE_CUSTOMER/);
 for(let i=0;i<5;i++){engine.nextSend=0;await engine.tick(new Date());}
 assert.equal(w.dryRunOutbox.length,1);assert.equal(real.length,0);
});
test('dry-run: alternative number after timeout and stop after reply',async()=>{
 const {store,engine,add,w,real}=setup({fallback:true,waitMinutes:1,autoReply:false});const cid=add('Client',['+212600000042','+212600000001','+212600000002']);
 store.createCampaign([cid]);const t0=new Date();await engine.tick(t0);
 engine.nextSend=0;await engine.tick(new Date(t0.getTime()+61000));
 assert.deepEqual(w.dryRunOutbox.map(m=>m.phone),['+212600000042','+212600000001']);
 await engine.inbound({id:'r',phone:'+212600000001',body:'1',timestamp:new Date(t0.getTime()+62000).toISOString()});
 engine.nextSend=0;await engine.tick(new Date(t0.getTime()+200000));
 assert.equal(w.dryRunOutbox.length,2);assert.equal(store.get('SELECT result FROM jobs').result,'WORKING_CORRECTLY');assert.equal(real.length,0);
});
test('dry-run off: real path is used (guard that the switch is honoured)',async()=>{
 const {store,engine,add,real}=setup({dryRun:false,autoReply:false});const cid=add('X',['+212600000003',null,null]);
 store.createCampaign([cid]);await engine.tick(new Date());assert.equal(real.length,1);assert.equal(store.get('SELECT state FROM jobs').state,'UNCERTAIN');
});
