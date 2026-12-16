import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

// In development the dashboard talks to the API on :8080 through this proxy,
// so no CORS setup is needed. In production set VITE_API_URL instead.
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    proxy: {
      '^/(companies|cards|authorizations|network|simulator|events|ledger)': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
