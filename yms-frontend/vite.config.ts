import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

const target = 'http://127.0.0.1:8081'

export default defineConfig({
  plugins: [react()],
  server: {
    host: 'localhost',
    port: 5173,
    strictPort: true,
    proxy: {
      '^/api(?:/|$)': { target, changeOrigin: false },
      '^/ws(?:[?]|$)': { target, changeOrigin: false, ws: true },
    },
  },
})
