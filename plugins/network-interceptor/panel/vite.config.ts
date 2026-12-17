import { copyFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { defineConfig, type Plugin } from "vite";

const manifestSource = fileURLToPath(new URL("./manifest.json", import.meta.url));
const manifestTarget = fileURLToPath(new URL("./dist/manifest.json", import.meta.url));

/**
 * The packaged manifest must be byte-for-byte the generated `manifest.json`: KMP `packageNectoPanel` fails the
 * build otherwise. Copy it instead of keeping a second copy under `public/`.
 */
function copyManifest(): Plugin {
  return {
    name: "network-interceptor-copy-manifest",
    apply: "build",
    closeBundle() {
      copyFileSync(manifestSource, manifestTarget);
    },
  };
}

export default defineConfig({
  base: "./",
  plugins: [copyManifest()],
  esbuild: { jsx: "automatic", jsxImportSource: "preact" },
  server: {
    // The dev mock host reads the contract schema checker from the repository's `tools/` folder.
    fs: { allow: ["../../.."] },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
    rollupOptions: {
      output: {
        // Stable names: the manifest's `assets` lists the folder, and hashes would add a new file on every build.
        entryFileNames: "assets/[name].js",
        chunkFileNames: "assets/[name].js",
        assetFileNames: "assets/[name].[ext]",
      },
    },
  },
});
