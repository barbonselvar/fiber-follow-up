const {contextBridge,ipcRenderer}=require('electron');
contextBridge.exposeInMainWorld('fiber',{
 request:(method,path,body)=>ipcRenderer.invoke('api',{method,path,body}),
 save:(name,base64)=>ipcRenderer.invoke('save',{name,base64}),
 version:()=>ipcRenderer.invoke('version'),
 openFolder:()=>ipcRenderer.invoke('folder')
});
