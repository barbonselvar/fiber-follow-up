const test=require('node:test');const assert=require('node:assert');const fs=require('node:fs'),os=require('node:os'),path=require('node:path');
const {Store}=require('../server/store.cjs');const {Engine}=require('../server/engine.cjs');const {createApi}=require('../server/api.cjs');
test('manual customer add (validation, normalisation, duplicates) and removal with history',async t=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ffc-'));const store=new Store(':memory:');store.saveSettings({country:'MA'});
 const adapter={ready:false,status:()=>({ready:false,state:'DISCONNECTED'}),send:async()=>{throw Error('NO');}};const engine=new Engine(store,adapter);
 const api=await createApi({store,adapter,engine,dataPath:dir,desktopToken:'tok',port:0});t.after(()=>api.close());
 const call=async(method,route,body)=>{const r=await fetch(`http://127.0.0.1:${api.port}${route}`,{method,headers:{Authorization:'Bearer tok','Content-Type':'application/json'},body:body&&JSON.stringify(body)});return {status:r.status,json:await r.json()};};
 assert.equal((await call('POST','/customers',{name:'',phone1:'0600000042'})).json.error,'MISSING_NAME');
 assert.equal((await call('POST','/customers',{name:'A',phone1:''})).json.error,'MISSING_PHONE');
 assert.equal((await call('POST','/customers',{name:'A',phone1:'12'})).json.error,'INVALID_PHONE');
 const ok=await call('POST','/customers',{name:'Zakaria',phone1:'06 00 00 00 42',phone2:'0700000043'});assert.equal(ok.status,200);
 const c=store.customers()[0];assert.deepEqual(c.phones,['+212600000042','+212700000043',null]);
 assert.equal((await call('POST','/customers',{name:'Other',phone1:'+212600000042'})).json.error,'PHONE_EXISTS');
 assert.equal((await call('POST','/customers',{name:'X',phone1:'0600000050',phone2:'0600000050'})).json.error,'DUPLICATE_PHONE');
 store.createCampaign([c.id]);const job=store.get('SELECT id FROM jobs');store.run("INSERT INTO attempts VALUES('a',?,?,NULL,NULL,'SENT',NULL)",job.id,'+212600000042');store.run("INSERT INTO inbound VALUES('i',?,?,'1',0,'x')",job.id,'+212600000042');
 assert.equal((await call('DELETE','/customers/nope')).json.error,'UNKNOWN_CUSTOMER');
 assert.equal((await call('DELETE','/customers/'+c.id)).status,200);
 for(const tbl of ['customers','jobs','attempts','inbound','campaigns'])assert.equal(store.get('SELECT count(*) n FROM '+tbl).n,0,tbl);
});
