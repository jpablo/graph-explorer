import {defineConfig} from "vite";
import {dirname, resolve} from "node:path";
import {fileURLToPath} from "node:url";
// Local resolver, not `@scala-js/vite-plugin-scalajs`: the upstream plugin
// reads the LAST line of sbt's stdout as the linker output directory, which
// sbt 2 broke by moving its logs onto stdout. See vite-scalajs.js.
import scalaJSPlugin from "./vite-scalajs.js";
import plantUmlAsIs from "./vite-plantuml.js";
import daisyUiWithoutSlowRules from "./vite-daisyui.js";
import tailwindcss from "@tailwindcss/vite";
import basicSsl from "@vitejs/plugin-basic-ssl";

// `npm run dev:xr` sets GX_XR=1: HTTPS (WebXR requires a secure context) and
// LAN exposure so a headset can reach this machine. Kept OUT of plain
// `npm run dev` on purpose — https://localhost is a DIFFERENT localStorage
// origin than http://localhost, so switching the daily server would "hide"
// the library.
const xr = !!process.env.GX_XR;

// Not `import.meta.dirname`: CI builds the frontend on Node 18, which lacks it.
const root = dirname(fileURLToPath(import.meta.url));

// The layout worker (sbt project `layoutWorker`): `layout-worker.js` imports `scalajs-layout:main.js`. The dev
// server resolves the worker with the plugins of the page. A build bundles the worker apart, with `worker.plugins`.
const layoutWorkerScalaJS = () =>
    scalaJSPlugin({
        projectID: 'layoutWorker',
        uriPrefix: 'scalajs-layout',
        outputDirFiles: {
            dev: 'layout-worker-scalajs-fast-output-dir.txt',
            prod: 'layout-worker-scalajs-output-dir.txt',
        },
    });

export default defineConfig({
    // base: "/abc",
    server: {
        watch: {
            ignored: ['**/.claude-trace/**', '**/node_modules/**'],
            usePolling: false
        }
    },
    root: '.',
    publicDir: 'viewer/src/main/resources',
    build: {
        // No source maps. They made `npm run build` go over its heap of 4 GB
        // (CI run 53214495090). Measured on commit cbacc0663, with Node 22:
        // with the maps, the build fails with a heap of 4 GB and passes with
        // 5 GB. Without them, it passes with 2 GB. The largest map has 1.8
        // million segments, for the 17 MB of the optimized Scala.js output.
        // The maps did not reach the Scala sources: they stopped at that
        // output. For a build with maps:
        // NODE_OPTIONS=--max-old-space-size=8192 npx vite build --sourcemap
        sourcemap: false,
        // Two pages. `index.html` is the app, for the web and the desktop.
        // `site/index.html` is the product page, which Netlify serves at `/`
        // (see viewer/src/main/resources/_redirects). The desktop never loads
        // it. Keep the product page out of `app.html` and `app/index.html`:
        // Tauri resolves the `/app` route to those files before `index.html`.
        rollupOptions: {
            input: {
                // The key names the chunk: scripts/build-local-capabilities-release.sh
                // looks for dist/assets/index-*.js.
                index: resolve(root, "index.html"),
                site: resolve(root, "site/index.html"),
            },
        },
        // outDir: "backend/src/universal/static"
        // (default == "./dist")
    },
    // A module worker: the Scala.js output is an ES module.
    worker: {
        format: 'es',
        plugins: () => [layoutWorkerScalaJS()],
    },
    plugins: [
        ...(xr ? [basicSsl()] : []),
        tailwindcss(),
        // After Tailwind: it changes the CSS that Tailwind makes.
        daisyUiWithoutSlowRules(),
        scalaJSPlugin({projectID: 'viewer'}),
        // Only for a build: the files of @plantuml/core go into `assets/` as they are (see vite-plantuml.js).
        plantUmlAsIs(),
        // Only for the dev server: a build uses the instance of `worker.plugins`.
        {...layoutWorkerScalaJS(), apply: 'serve'},
    ]
});
