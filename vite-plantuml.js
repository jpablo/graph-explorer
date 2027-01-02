// The files of @plantuml/core (M.17), copied into the build as they are.
//
// The engine (`plantuml.js`, 3 MB) and its data scripts (`themes.js`,
// `emoji.js`, `openiconic.js`) are compiled and minified upstream (TeaVM).
// When Rollup bundles them in a build with source maps, the minifier makes a
// map of 9.7 MB for the engine, and the build needs much more heap. This
// plugin copies each file into `assets/` with a hash in its name, and the page
// imports the copy. Thus Rollup does not parse, minify or map the files. The
// files stay in the build: the app loads them from its own origin, never from
// a CDN.
//
// Only for a build. The dev server bundles the package with its dependency
// optimizer, and the tests bundle it with esbuild.
import {createHash} from "node:crypto";
import {readFileSync} from "node:fs";
import {createRequire} from "node:module";
import {basename} from "node:path";

const require = createRequire(import.meta.url);

// A specifier of the package. `@plantuml/core` is the file `plantuml.js`.
const specifier = /^@plantuml\/core(?:\/(plantuml|themes|emoji|openiconic)\.js)?$/;

export default function plantUmlAsIs() {
    let emitted = new Map();
    return {
        name: "plantuml-as-is",
        apply: "build",
        enforce: "pre",
        buildStart() {
            emitted = new Map();
        },
        resolveId(source) {
            const match = specifier.exec(source);
            if (!match) return null;
            const file = `${match[1] ?? "plantuml"}.js`;
            let fileName = emitted.get(file);
            if (!fileName) {
                const code = readFileSync(require.resolve(`@plantuml/core/${file}`));
                const hash = createHash("sha256").update(code).digest("hex").slice(0, 8);
                fileName = `assets/${file.replace(/\.js$/, "")}-${hash}.js`;
                this.emitFile({type: "asset", fileName, source: code});
                emitted.set(file, fileName);
            }
            // The chunks of the app are in `assets/` too, so the import is
            // relative to the chunk. Rollup keeps a relative external id as it is.
            return {id: `./${basename(fileName)}`, external: true};
        },
    };
}
