import {defineConfig} from 'vite';
import react from '@vitejs/plugin-react';
import {fileURLToPath} from 'node:url';
export default defineConfig({base:'./',plugins:[react()],
 resolve:{alias:{'node:crypto':fileURLToPath(new URL('./src/node-crypto-shim.ts',import.meta.url))}},
 build:{outDir:'dist',emptyOutDir:true,commonjsOptions:{include:[/node_modules/,/server[\/]/]}}});
