const {app,BrowserWindow,ipcMain,dialog,Tray,Menu,nativeImage,Notification,shell}=require('electron');
const path=require('node:path'),fs=require('node:fs');const {randomBytes}=require('node:crypto');
const {execFileSync}=require('node:child_process');
const {Store}=require('../server/store.cjs');const {WhatsApp}=require('../server/whatsapp.cjs');const {Engine}=require('../server/engine.cjs');const {createApi}=require('../server/api.cjs');
if(!app.requestSingleInstanceLock()){app.quit();}else{
 let window,tray,store,adapter,engine,api,quitting=false;const token=randomBytes(32).toString('hex');
 app.on('second-instance',()=>{window?.show();window?.focus();});
 function notify(body){if(store.settings().notifications&&Notification.isSupported())new Notification({title:'Fiber Follow-up',body}).show();}
 async function boot(){
  const dataPath=process.env.FIBER_DATA_DIR||app.getPath('userData');fs.mkdirSync(dataPath,{recursive:true});
  if(process.platform==='win32'){try{const who=execFileSync('whoami.exe',['/user','/fo','csv','/nh'],{encoding:'utf8',windowsHide:true});const sid=who.match(/S-1-5-[\d-]+/)?.[0];if(sid)execFileSync('icacls.exe',[dataPath,'/inheritance:r','/grant:r',`*${sid}:(OI)(CI)F`,'*S-1-5-18:(OI)(CI)F'],{windowsHide:true});}catch(e){console.error('Data ACL:',e.message);}}
  store=new Store(path.join(dataPath,'fiber.sqlite'));
  const chromeRoot=app.isPackaged?path.join(process.resourcesPath,'chrome'):path.join(__dirname,'../tools/chrome');
  function findChrome(dir){if(!fs.existsSync(dir))return null;for(const entry of fs.readdirSync(dir,{withFileTypes:true})){const p=path.join(dir,entry.name);if(entry.name==='chrome.exe')return p;if(entry.isDirectory()){const found=findChrome(p);if(found)return found;}}return null;}
  adapter=new WhatsApp(store,path.join(dataPath,'whatsapp-session'),findChrome(chromeRoot));
  engine=new Engine(store,adapter,()=>notify(store.settings().uiLang==='ar'?'وصل رد جديد من زبون':'Nouvelle réponse client'));
  adapter.on('inbound',m=>engine.inbound(m).catch(e=>store.log('error',e.message)));
  adapter.on('ack',(id,ack,key)=>engine.ack(id,ack,key));
  adapter.on('status',()=>{if(!adapter.ready&&adapter.state==='DISCONNECTED')notify('WhatsApp déconnecté / انقطع اتصال واتساب');});
  api=await createApi({store,adapter,engine,dataPath,desktopToken:token,onSettings:async s=>{await api?.setLan(s.lan);app.setLoginItemSettings({openAtLogin:s.startup});}});
  engine.start();
  ipcMain.handle('api',async(event,{method,path:route,body})=>{if(event.sender!==window.webContents||!['GET','POST','PUT','DELETE'].includes(method)||!/^\/[a-z][a-z0-9/?=&_-]*$/i.test(route))throw Error('INVALID_REQUEST');const r=await fetch(`http://127.0.0.1:${api.port}${route}`,{method,headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:method==='GET'||body===undefined?undefined:JSON.stringify(body)});const json=await r.json();if(!r.ok)throw Error(json.error||'REQUEST_FAILED');return json;});
  ipcMain.handle('save',async(event,{name,base64})=>{if(event.sender!==window.webContents)throw Error('INVALID_CALLER');const {canceled,filePath}=await dialog.showSaveDialog(window,{defaultPath:path.basename(name)});if(!canceled&&filePath)fs.writeFileSync(filePath,Buffer.from(base64,'base64'));return !canceled;});
  ipcMain.handle('folder',()=>shell.openPath(dataPath));ipcMain.handle('version',()=>({version:app.getVersion(),platform:'windows',dataPath}));
  window=new BrowserWindow({width:1440,height:940,minWidth:880,minHeight:650,title:'Fiber Follow-up',backgroundColor:'#f4f6f5',icon:path.join(__dirname,'../assets/icon.ico'),webPreferences:{preload:path.join(__dirname,'preload.cjs'),contextIsolation:true,nodeIntegration:false,sandbox:true}});
  window.removeMenu();window.webContents.setWindowOpenHandler(()=>({action:'deny'}));window.webContents.on('will-navigate',(event,url)=>{if(url!==window.webContents.getURL())event.preventDefault();});window.webContents.session.setPermissionRequestHandler((_web,_permission,cb)=>cb(false));
  await window.loadFile(path.join(__dirname,'../dist/index.html'));
  window.on('close',e=>{if(!quitting&&store.settings().background){e.preventDefault();window.hide();}});
  const icon=nativeImage.createFromPath(path.join(__dirname,'../assets/icon.png'));tray=new Tray(icon.resize({width:24,height:24}));tray.setToolTip('Fiber Follow-up');tray.setContextMenu(Menu.buildFromTemplate([{label:'Ouvrir / فتح',click:()=>window.show()},{label:'Quitter / خروج',click:()=>{quitting=true;app.quit();}}]));tray.on('double-click',()=>window.show());
  if(store.settings().sender)adapter.connect().catch(e=>store.log('error',e.message));
 }
 app.whenReady().then(boot).catch(e=>{dialog.showErrorBox('Fiber Follow-up',e.stack||e.message);app.quit();});
 app.on('before-quit',e=>{if(!quitting&&engine?.busy){e.preventDefault();quitting=true;engine.stop();const t=setInterval(()=>{if(!engine.busy){clearInterval(t);app.quit();}},300);return;}quitting=true;engine?.stop();api?.close();adapter?.client?.destroy().catch(()=>{});});
 app.on('window-all-closed',()=>{if(quitting||!store?.settings().background)app.quit();});
}


