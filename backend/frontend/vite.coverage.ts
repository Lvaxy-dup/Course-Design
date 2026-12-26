import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { relative, resolve } from "node:path";
import { programVisitor } from "istanbul-lib-instrument";

// Only the opt-in test bundle is instrumented. Capture TS/TSX positions before Vite transpiles.
function instrument(babel) {
  return {
    visitor: {
      Program: {
        enter(path, state) {
          const name = relative(resolve("src"), state.filename).replaceAll("\\", "/");
          if (name.startsWith("..") || !/\.tsx?$/.test(name)) return;
          state.cover = programVisitor(babel.types, "src/" + name, {
            coverageGlobalScope: "globalThis", coverageGlobalScopeFunc: false
          });
          state.cover.enter(path);
        },
        exit(path, state) { state.cover?.exit(path); }
      }
    }
  };
}

export default defineConfig({
  plugins: [react({ babel: { plugins: [instrument] } })],
  build: { outDir: "../artifacts/coverage-web", emptyOutDir: true }
});
