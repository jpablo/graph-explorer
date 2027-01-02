// Compiles the styles of the app for the viewer tests (`Test / jsEnvInput` in build.sbt).
//
// Usage: node scripts/test-app-css.mjs <output.js>
//
// The output is a script that sets `globalThis.gxAppStyles`: the compiled CSS, the text of index.html, and the two
// files of the title bar of the macOS desktop app. The object `AppStyles` of the tests reads it. A test page has no
// styles until a test asks for them, because most tests measure a drawing with no styles.
//
// This uses Vite and Tailwind, as the app does, but not vite.config.js: its Scala.js plugin starts an sbt client, and
// that client waits for the sbt task that runs this script.
import {readFileSync, writeFileSync} from "node:fs";
import {dirname, resolve} from "node:path";
import {fileURLToPath} from "node:url";
import tailwindcss from "@tailwindcss/vite";
import {compile} from "sass";
import {build} from "vite";
import daisyUiWithoutSlowRules from "../vite-daisyui.js";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const output = process.argv[2];
if (!output) throw new Error("Usage: node scripts/test-app-css.mjs <output.js>");

const result = await build({
    configFile: false,
    root,
    publicDir: false,
    logLevel: "error",
    // No second pass over the CSS: it changes no rule, and it writes warnings into the log of the tests.
    plugins: [tailwindcss({optimize: false}), daisyUiWithoutSlowRules()],
    build: {
        write: false,
        minify: false,
        cssMinify: false,
        // A font goes into the CSS as data, because the test page reads no files.
        assetsInlineLimit: Number.MAX_SAFE_INTEGER,
        rollupOptions: {input: resolve(root, "styles.js")},
    },
});
const css = [result].flat()
    .flatMap(bundle => bundle.output)
    .filter(file => file.fileName.endsWith(".css"))
    .map(file => file.source)
    .join("\n");
if (!css) throw new Error("The build of styles.js gave no CSS");

const indexHtml = readFileSync(resolve(root, "index.html"), "utf8");
// The rules for the title bar alone, and the script that the shell runs in the page.
const titleBarCss = compile(resolve(root, "title-bar.scss")).css;
const titleBarScript = readFileSync(resolve(root, "desktop/src-tauri/src/title_bar.js"), "utf8");
writeFileSync(
    output,
    `globalThis.gxAppStyles = ${JSON.stringify({css, indexHtml, titleBarCss, titleBarScript})};\n`,
);
