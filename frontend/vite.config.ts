import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { fileURLToPath } from "node:url";

export default defineConfig({
  plugins: [react()],
  server: { port: 5173, strictPort: true, host: "127.0.0.1", cors: false,
    fs: { strict: true, allow: [fileURLToPath(new URL(".", import.meta.url))], deny: ["**/.env*", "**/*.key", "**/deepseek.txt"] },
    proxy: { "/api": "http://127.0.0.1:8010" } },
  build: { outDir: "dist", sourcemap: false },
});
