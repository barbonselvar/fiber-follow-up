const {DatabaseSync}=require('node:sqlite');
const {randomUUID}=require('node:crypto');
const {defaults}=require('./defaults.cjs');
class Store {
 constructor(path){this.db=new DatabaseSync(path);this.db.exec(`PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;
 CREATE TABLE IF NOT EXISTS settings(key TEXT PRIMARY KEY,value TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS customers(id TEXT PRIMARY KEY,name TEXT NOT NULL,phones TEXT NOT NULL,rawPhones TEXT NOT NULL,issues TEXT NOT NULL,createdAt TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS campaigns(id TEXT PRIMARY KEY,createdAt TEXT NOT NULL,state TEXT NOT NULL,language TEXT NOT NULL,template TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS jobs(id TEXT PRIMARY KEY,customerId TEXT NOT NULL REFERENCES customers(id),campaignId TEXT NOT NULL REFERENCES campaigns(id),phoneIndex INTEGER NOT NULL DEFAULT 0,contactedPhone TEXT,state TEXT NOT NULL DEFAULT 'QUEUED',messageId TEXT,sentAt TEXT,reply TEXT,repliedAt TEXT,result TEXT NOT NULL DEFAULT 'NO_REPLY',autoReply TEXT,error TEXT,nextAt TEXT,createdAt TEXT NOT NULL,UNIQUE(customerId,campaignId));
 CREATE TABLE IF NOT EXISTS attempts(id TEXT PRIMARY KEY,jobId TEXT NOT NULL REFERENCES jobs(id),phone TEXT NOT NULL,messageId TEXT,sentAt TEXT,state TEXT NOT NULL,error TEXT);
 CREATE TABLE IF NOT EXISTS inbound(id TEXT PRIMARY KEY,jobId TEXT REFERENCES jobs(id),phone TEXT NOT NULL,body TEXT,hasMedia INTEGER DEFAULT 0,createdAt TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS logs(id INTEGER PRIMARY KEY AUTOINCREMENT,level TEXT,event TEXT,createdAt TEXT);
 CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY,tokenHash TEXT NOT NULL,name TEXT,createdAt TEXT NOT NULL);
 `);this.db.prepare("UPDATE jobs SET state='UNCERTAIN',error='Interrupted during send; review before retry' WHERE state='SENDING'").run();this.db.prepare("UPDATE jobs SET autoReply='UNCERTAIN' WHERE autoReply='SENDING'").run();}
 all(sql,...args){return this.db.prepare(sql).all(...args);}
 get(sql,...args){return this.db.prepare(sql).get(...args);}
 run(sql,...args){return this.db.prepare(sql).run(...args);}
 transaction(fn){this.db.exec('BEGIN IMMEDIATE');try{const r=fn();this.db.exec('COMMIT');return r;}catch(e){this.db.exec('ROLLBACK');throw e;}}
 settings(){const r=structuredClone(defaults);for(const row of this.all('SELECT * FROM settings'))r[row.key]=JSON.parse(row.value);return r;}
 saveSettings(data){this.transaction(()=>{for(const [key,value] of Object.entries(data))this.run('INSERT OR REPLACE INTO settings VALUES(?,?)',key,JSON.stringify(value));});return this.settings();}
 log(level,event){this.run('INSERT INTO logs(level,event,createdAt) VALUES(?,?,?)',level,String(event).slice(0,1000),new Date().toISOString());this.run('DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY id DESC LIMIT 1000)');}
 customers(){return this.all(`SELECT c.*,j.id jobId,j.campaignId,j.state,j.contactedPhone,j.sentAt,j.reply,j.repliedAt,j.result,j.autoReply,j.error FROM customers c LEFT JOIN jobs j ON j.id=(SELECT id FROM jobs WHERE customerId=c.id ORDER BY createdAt DESC,rowid DESC LIMIT 1) ORDER BY c.createdAt DESC,c.rowid DESC`).map(c=>({...c,phones:JSON.parse(c.phones),rawPhones:JSON.parse(c.rawPhones),issues:JSON.parse(c.issues)}));}
 createCampaign(ids){const s=this.settings();const id=randomUUID();this.transaction(()=>{if(!ids.length)throw Error('NO_CUSTOMERS');this.run('INSERT INTO campaigns VALUES(?,?,?,?,?)',id,new Date().toISOString(),'RUNNING',s.messageLang,s.messages[s.messageLang]);for(const cid of ids){if(!this.get('SELECT id FROM customers WHERE id=?',cid))throw Error('UNKNOWN_CUSTOMER');if(this.get("SELECT id FROM jobs WHERE customerId=? AND (state IN ('QUEUED','SENDING','WAITING','UNCERTAIN') OR (state='SENT' AND repliedAt IS NULL))",cid))throw Error('ACTIVE_CUSTOMER');this.run('INSERT INTO jobs(id,customerId,campaignId,createdAt,nextAt) VALUES(?,?,?,?,?)',randomUUID(),cid,id,new Date().toISOString(),new Date().toISOString());}});return id;}
 close(){this.db.close();}
}
module.exports={Store};
