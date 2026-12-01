# Syntactic code-structure extraction with tree-sitter (for architecture, type-hierarchy, and call-graph diagrams)

Scope: syntax-only extraction. Semantic and compiler-based approaches (LSP, SCIP, SemanticDB, Glean, CodeQL, Kythe) are out of scope. Another researcher covers them.
Research date: 2026-11-29. The repository status data (archived flag, last push, license, stars, latest release) comes from the GitHub REST API on that date, unless a note says otherwise.

## 1. tree-sitter basics: query language, tags.scm, locals.scm, grammar coverage, tree-sitter-scala and Scala 3

### Takeaway
A tree-sitter query is an S-expression pattern over the concrete syntax tree, with `@captures`, fields, quantifiers, alternations, anchors, and predicates. The `tags.scm` convention (`@definition.*`, `@reference.*`, `@name`) gives definitions and call references for all seven target languages. But the shipped tags queries seldom capture imports or inheritance in a consistent way, so an extractor needs its own query files. tree-sitter-scala is actively maintained and parses 100% of the Scala 3 compiler sources without error nodes.

### Cited Findings

**Query language (core syntax)**
- A pattern is an S-expression of node types. Example: `(binary_expression (number_literal) (number_literal))`. — [tree-sitter docs, Query Syntax](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/1-syntax.html)
- A field prefix constrains a child: `(assignment_expression left: (member_expression object: (call_expression)))`. A negated field `!type_parameters` matches nodes that do not have that field: `(class_declaration name: (identifier) @class_name !type_parameters)`. — [Query Syntax](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/1-syntax.html)
- Quoted strings match anonymous tokens (`operator: "!="`). `(_)` matches any named node. A bare `_` matches any named or anonymous node. — [Query Syntax](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/1-syntax.html)
- `(ERROR)` captures text that the parser did not recognize. `(MISSING)` and `(MISSING ";")` match zero-width tokens that the parser inserted for error recovery. — [Query Syntax](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/1-syntax.html)
- Supertypes: `(expression) @any-expression` matches all subtypes. `(expression/binary_expression)` restricts the match to one subtype. — [Query Syntax](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/1-syntax.html)
- Operators: captures (`left: (identifier) @the-function-name`), quantifiers `*`, `+`, `?` (`(comment)+`), sibling groups (`((number) ("," (number))*)`), alternations (`[(preproc_include) (comment)] @capture`), and the anchor `.` (`(array . (identifier) @the-element)`, `(block (_) @last-expression .)`). — [tree-sitter docs, Operators](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/2-operators.html)
- Predicates: `#eq?`, `#not-eq?`, `#any-eq?`, `#any-not-eq?`, `#match?`, `#not-match?`, `#any-of?`, `#is?`, `#is-not?`. Directives: `#set!`, `#select-adjacent!`, `#strip!`. — [tree-sitter docs, Predicates and Directives](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/3-predicates-and-directives.html)
- "Predicates and directives are not handled directly by the Tree-sitter C library." The Rust crate and the WebAssembly binding "do implement a few common predicates". Other bindings must apply the filters themselves. — [Predicates and Directives](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/3-predicates-and-directives.html)

**tags.scm convention (code navigation)**
- Tag queries live in `queries/tags.scm` of each grammar repository. The capture name format is `@role.kind`. The role is `definition` or `reference`. An inner `@name` capture holds the entity name. `@doc` is an optional docstring capture. — [tree-sitter docs, Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)
- The standard vocabulary: `@definition.class`, `@definition.function`, `@definition.interface`, `@definition.method`, `@definition.module`, `@reference.call`, `@reference.class`, `@reference.implementation`. Applications can extend or subset these names. — [Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)
- The `tree-sitter tags` CLI command prints, for each tag, the name, kind, position range, first line, and docstring. Tag tests go in `test/tags/` and use caret comments such as `^ definition.method`, and `tree-sitter test` runs them. — [Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)
- The docs name "GitHub's support for search-based code navigation" as a notable user of this system. — [Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)

**locals.scm convention**
- `@local.scope` marks a node that starts a new local scope. `@local.definition` marks the name of a definition in the current scope. `@local.reference` marks a name that can refer to an earlier definition. — [tree-sitter docs, Syntax Highlighting (Local Variables)](https://tree-sitter.github.io/tree-sitter/3-syntax-highlighting.html)
- The tree-sitter-scala `locals.scm` marks `(template_body)`, `(lambda_expression)`, and `function_declaration` as scopes. It marks parameters, bindings, and val/var/def names as definitions, and every `(identifier)` as a reference. — [tree-sitter-scala queries/locals.scm](https://github.com/tree-sitter/tree-sitter-scala/blob/master/queries/locals.scm)

**Which grammars ship which query files (contents of `queries/` on 2026-11-29)**

| Grammar | queries/ | Latest release |
|---|---|---|
| [tree-sitter-scala](https://github.com/tree-sitter/tree-sitter-scala) | highlights, indents, locals, **tags** | v0.26.14, 2026-11-26 |
| [tree-sitter-java](https://github.com/tree-sitter/tree-sitter-java) | highlights, **tags** | v0.23.5, 2024-12-21 |
| [tree-sitter-typescript](https://github.com/tree-sitter/tree-sitter-typescript) | highlights, locals, **tags** | v0.23.2, 2024-11-11 |
| [tree-sitter-javascript](https://github.com/tree-sitter/tree-sitter-javascript) | highlights (+jsx, params), injections, locals, **tags** | v0.25.0, 2025-09-01 |
| [tree-sitter-python](https://github.com/tree-sitter/tree-sitter-python) | highlights, **tags** | v0.25.0, 2025-09-11 |
| [tree-sitter-rust](https://github.com/tree-sitter/tree-sitter-rust) | highlights, injections, **tags** | v0.24.2, 2026-03-27 |
| [tree-sitter-go](https://github.com/tree-sitter/tree-sitter-go) | highlights, **tags** | v0.25.0, 2025-08-29 |
| [fwcd/tree-sitter-kotlin](https://github.com/fwcd/tree-sitter-kotlin) | highlights, **tags** | 0.3.8, 2024-08-03 (last push 2026-10-31) |
| [tree-sitter-grammars/tree-sitter-kotlin](https://github.com/tree-sitter-grammars/tree-sitter-kotlin) | no `queries/` directory | v1.1.0, 2025-01-09 |

Source: GitHub contents and releases API for each repository linked above.

**What the shipped tags.scm files capture (read 2026-11-29)**
- Scala `tags.scm` (66 lines): `package_clause` as `@definition.module`; trait as `@definition.interface`; `enum_definition` as `@definition.enum`; `simple_enum_case` / `full_enum_case` / `class_definition` as `@definition.class`; `object_definition` as `@definition.object`; `function_definition` as `@definition.function`; `given_definition` and val/var as `@definition.variable`; `type_definition` as `@definition.type`; `class_parameter` as `@definition.property`. References: `(call_expression (identifier) @name) @reference.call`, `instance_expression` (`new T`) as `@reference.interface`, and `(extends_clause (type_identifier) @name) @reference.class` (also with `generic_type`). — [tree-sitter-scala queries/tags.scm](https://github.com/tree-sitter/tree-sitter-scala/blob/master/queries/tags.scm)
- Java `tags.scm` (20 lines): class, method, interface definitions; `method_invocation` as `@reference.call`; `(type_list (type_identifier) @name) @reference.implementation`; `(superclass (type_identifier) @name) @reference.class`; `object_creation_expression` as `@reference.class`. No package or import capture. — [tree-sitter-java queries/tags.scm](https://github.com/tree-sitter/tree-sitter-java/blob/master/queries/tags.scm)
- Python `tags.scm` (14 lines): module-level assignments as `@definition.constant`, `class_definition`, `function_definition`, and `call` (identifier or `attribute`) as `@reference.call`. No import or superclass capture. — [tree-sitter-python queries/tags.scm](https://github.com/tree-sitter/tree-sitter-python/blob/master/queries/tags.scm)
- TypeScript `tags.scm` (23 lines) covers only TypeScript-specific nodes: `function_signature`, `method_signature`, `abstract_method_signature`, `abstract_class_declaration`, `module`, `interface_declaration`, `type_annotation` (`@reference.type`), `new_expression`. — [tree-sitter-typescript queries/tags.scm](https://github.com/tree-sitter/tree-sitter-typescript/blob/master/queries/tags.scm)
- Go `tags.scm` (42 lines): functions and methods with adjacent `@doc` comments (uses `#strip!` and `#set-adjacent!`), calls (identifier and `selector_expression`), `type_spec` as `@definition.type`, every `type_identifier` as `@reference.type`. It also has captures without a role name, for example `(import_declaration (import_spec) @name)`. — [tree-sitter-go queries/tags.scm](https://github.com/tree-sitter/tree-sitter-go/blob/master/queries/tags.scm)
- Rust `tags.scm` (60 lines): struct/enum/union/type items as `@definition.class`, `function_item` inside `declaration_list` as `@definition.method`, `trait_item` as `@definition.interface`, `mod_item` as `@definition.module`, macros, calls, and `impl_item` as `@reference.implementation` (both `trait:` and `type: ... !trait`). — [tree-sitter-rust queries/tags.scm](https://github.com/tree-sitter/tree-sitter-rust/blob/master/queries/tags.scm)
- Kotlin (fwcd) `tags.scm` (43 lines): class, object, companion object, function, property, enum entry, type alias definitions; `call_expression` and `navigation_expression` calls; `constructor_invocation` as `@reference.class`. — [fwcd/tree-sitter-kotlin queries/tags.scm](https://github.com/fwcd/tree-sitter-kotlin/blob/main/queries/tags.scm)

Example from the shipped files (verbatim, Java):
```scheme
(class_declaration
  name: (identifier) @name) @definition.class

(method_invocation
  name: (identifier) @name
  arguments: (argument_list) @reference.call)

(superclass (type_identifier) @name) @reference.class
```
— [tree-sitter-java queries/tags.scm](https://github.com/tree-sitter/tree-sitter-java/blob/master/queries/tags.scm)

Example (verbatim, Rust implementation edges):
```scheme
(impl_item
    trait: (type_identifier) @name) @reference.implementation

(impl_item
    type: (type_identifier) @name
    !trait) @reference.implementation
```
— [tree-sitter-rust queries/tags.scm](https://github.com/tree-sitter/tree-sitter-rust/blob/master/queries/tags.scm)

**tree-sitter-scala and Scala 3**
- The README says the grammar covers "both Scala 2 and 3". — [tree-sitter-scala README](https://github.com/tree-sitter/tree-sitter-scala)
- The CI smoke test sets these minimum "success percentage" values (files that parse without errors): scala/scala library 100, scala/scala compiler 100, Scala 3 (dotty) compiler 100, dotty tests 99.82, lila modules 100. It also caps `src/parser.c` at 33 MB. — [tree-sitter-scala script/smoke_test.sh](https://github.com/tree-sitter/tree-sitter-scala/blob/master/script/smoke_test.sh)
- The grammar has Scala 3 node types `given_definition`, `enum_definition`, `extension_definition`, `export_declaration`. `class_definition` has fields `body`, `class_parameters`, `derive`, `extend`, `name`, `type_parameters`. `extension_definition` has fields `body`, `parameters`, `type_parameters` (no `name`). — [tree-sitter-scala src/node-types.json](https://github.com/tree-sitter/tree-sitter-scala/blob/master/src/node-types.json)
- Activity: last push 2026-11-27, latest release v0.26.14 on 2026-11-26, MIT, 200 stars. — [GitHub API, tree-sitter-scala](https://github.com/tree-sitter/tree-sitter-scala)
- Open issues on 2026-11-29 include #713 "Infix expression who LHS is a match expression" (2026-11-06), #653 "Deployments to NPM are failing since 2025-06-08" (2026-08-08), and #173 "Unable to use parser for indentation with significant whitespace syntax" (2023-01-20). — [tree-sitter-scala issues](https://github.com/tree-sitter/tree-sitter-scala/issues)

### Inferences
- The shipped tags queries are good for "definitions + call names" (the Aider and GitHub use case). They are not enough for architecture diagrams. Java and Python capture no imports. Python captures no superclasses. TypeScript tags do not include classes, functions, or `extends`. The kind names also differ between languages for the same relation: `@reference.class` for Scala `extends` and Java `superclass`, but `@reference.implementation` for Java `implements` and Rust `impl`. An extractor must therefore ship its own per-language query files, and use the shipped tags as a starting point.
- The Scala tags file does not capture `extension_definition` methods as a separate kind, and it does not capture `derives` clauses. An extractor for Scala 3 must add patterns for these.
- The smoke-test metric counts files without ERROR nodes. It does not prove that each tree has the correct shape. Issue #713 shows that some infix/match cases still parse into a wrong shape. For structure extraction (definitions, extends, imports), such expression-level defects have small effect.
- Issue #653 suggests that the npm package of tree-sitter-scala can lag. A build that compiles the grammar from the Git tag avoids this problem.

### Gaps
- I did not find a published list of Scala 3 constructs that tree-sitter-scala still parses incorrectly (beyond the open issues).
- I did not confirm whether the TypeScript grammar's `tree-sitter.json` combines the JavaScript `tags.scm` with the TypeScript one. If it does not, a TypeScript extractor must combine them itself.

## 2. Bindings (JVM/Scala, Node/WASM, Rust, Python), grammar packaging, and the simplest option for a Scala CLI

### Takeaway
Four JVM options exist: the official `jtreesitter` (Java FFM API, JDK 23+, no bundled grammars), `bonede/tree-sitter-ng` (JNI, JDK 8+, Maven jars with prebuilt natives for 6 platforms, grammar versions lag), `kotlin-tree-sitter`/`seart-group` (older JDKs), and the multi-language `tree-sitter-language-pack` Java binding (371 grammars, downloads parsers on first use). Grammar packaging, not the API, is the main cost. Each grammar is a native library per OS/CPU, or a `.wasm` file for web-tree-sitter.

### Cited Findings

**Core and official JVM binding**
- tree-sitter core: latest release v0.27.2 on 2026-11-07, MIT, 27.6k stars, active. — [tree-sitter/tree-sitter](https://github.com/tree-sitter/tree-sitter)
- `jtreesitter` (Maven `io.github.tree-sitter:jtreesitter`): "Java bindings to the tree-sitter parsing library", built on the Java Foreign Function & Memory (FFM) API. The build needs JDK 23+, `jextract`, and installed `tree-sitter` and `tree-sitter-java` libraries. — [java-tree-sitter README](https://github.com/tree-sitter/java-tree-sitter)
- The `pom.xml` sets version `0.27.0` and `maven.compiler.release` 23. Latest release v0.27.0 on 2026-11-10. — [java-tree-sitter pom.xml](https://github.com/tree-sitter/java-tree-sitter/blob/master/pom.xml)
- A grammar loads from a native library through a `SymbolLookup`:
  ```java
  String library = System.mapLibraryName("tree-sitter-java");
  SymbolLookup symbols = SymbolLookup.libraryLookup(library, Arena.global());
  Language language = Language.load(symbols, "tree_sitter_java");
  ```
  "The Arena used to load the language must not be closed while the language is being used." The source has a comment "TODO: deprecate when the bindings are generated by the CLI". The package also has `NativeLibraryLookup` and `ChainedLibraryLookup` classes. — [jtreesitter Language.java](https://github.com/tree-sitter/java-tree-sitter/blob/master/src/main/java/io/github/treesitter/jtreesitter/Language.java)
- The README lists alternatives for older JDKs: `tree-sitter/kotlin-tree-sitter` (JDK 17+, Android SDK 23+, Kotlin 1.9), `bonede/tree-sitter-ng` (JDK 8+), `seart-group/java-tree-sitter` (JDK 11+). — [java-tree-sitter README](https://github.com/tree-sitter/java-tree-sitter)
- Status: kotlin-tree-sitter last push 2026-11-28 (MIT); seart-group/java-tree-sitter last push 2026-02-19 (MIT, 65 stars). — [kotlin-tree-sitter](https://github.com/tree-sitter/kotlin-tree-sitter); [seart-group/java-tree-sitter](https://github.com/seart-group/java-tree-sitter)

**bonede/tree-sitter-ng**
- Maven `io.github.bonede:tree-sitter` plus one artifact per grammar (for example `io.github.bonede:tree-sitter-json`). It claims "100% Tree Sitter API coverage", builds natives with Zig cross-compilation, and ships "Built-in official parsers". It can also load a grammar from a shared object with `TSLanguage.load(path, "tree_sitter_x")`. Platforms: x86_64-windows, x86_64-macos, aarch64-macos, x86_64-linux, aarch64-linux, aarch64-linux-android. A `gen` Gradle task adds a community grammar (the README example adds fwcd Kotlin 0.3.8). — [tree-sitter-ng README](https://github.com/bonede/tree-sitter-ng)
- Built-in grammar modules include scala, java, javascript, typescript, tsx, python, rust, go (no Kotlin module). Bundled versions on 2026-11-29: core 0.26.6, scala 0.24.0, java 0.23.5, typescript 0.23.2, python 0.25.0, rust 0.24.0, go 0.25.0. Latest release v0.26.6 (2026-03-01), last push 2026-05-01, MIT, 155 stars. — [tree-sitter-ng repository tree and gradle.properties](https://github.com/bonede/tree-sitter-ng)

**tree-sitter-language-pack (multi-language bundle)**
- The repository now lives at `xberg-io/tree-sitter-language-pack` (the old `Goldziher/...` path redirects). MIT. It claims 371 languages and bindings for Rust, Python, Node.js, WASM, Java (Maven `io.xberg.treesitterlanguagepack:tree-sitter-language-pack`), Kotlin/Android, Go, C#, Ruby, PHP, Elixir, and others. — [tree-sitter-language-pack README](https://github.com/xberg-io/tree-sitter-language-pack)
- "Parsers are fetched on first use and cached locally". `prefetch()` and `ts-pack download` fetch them in advance. It bundles `highlights`, `injections`, `locals`, `tags`, `indents`, `folds` queries where available, and a "Code intelligence" feature extracts "functions, classes, imports, docstrings, and symbols". Copyleft grammars are not accepted. — [tree-sitter-language-pack README](https://github.com/xberg-io/tree-sitter-language-pack)
- Its grammar table shows tags queries for Go, Java, JavaScript, Kotlin (fwcd), Python, Rust, Scala, TypeScript. It uses `grammar-orchard/*-orchard` repositories for Java, JavaScript, Python, and Rust, and the upstream tree-sitter repositories for Scala, TypeScript, and Go. — [tree-sitter-language-pack README, grammar table](https://github.com/xberg-io/tree-sitter-language-pack)

**Node / WASM**
- In web-tree-sitter, "Tree-sitter languages are packaged as individual `.wasm` files": `const JavaScript = await Language.load('/path/to/tree-sitter-javascript.wasm')`. The `tree-sitter.wasm` runtime file must also be served (the README shows a Vite `postinstall` copy step). — [web-tree-sitter README](https://github.com/tree-sitter/tree-sitter/blob/master/lib/binding_web/README.md)
- node-tree-sitter (native Node binding): MIT, last push 2026-07-29. — [node-tree-sitter](https://github.com/tree-sitter/node-tree-sitter)

**Python**
- py-tree-sitter: MIT, 1.5k stars, last push 2026-11-28. — [py-tree-sitter](https://github.com/tree-sitter/py-tree-sitter)
- py-tree-sitter-languages ("Binary Python wheels for all tree sitter languages"): last push 2025-02-17. — [py-tree-sitter-languages](https://github.com/grantjenks/py-tree-sitter-languages)
- Aider keeps two query sets, `aider/queries/tree-sitter-languages` and `aider/queries/tree-sitter-language-pack`, and imports the parsers through `grep_ast.tsl`. — [aider repository, aider/queries](https://github.com/Aider-AI/aider/tree/main/aider/queries); [aider repomap.py](https://github.com/Aider-AI/aider/blob/main/aider/repomap.py)

**Grammar build**
- `tree-sitter build --output mojo.so` compiles a grammar to a shared library. ast-grep loads such a library through `customLanguages` in `sgconfig.yml` (`libraryPath`, `extensions`, `expandoChar`). Since ast-grep 0.50.0 the CLI does not load custom parsers unless the user selects `--custom-languages allow` or `trust`, because custom parsers are native code that "run with your permissions". — [ast-grep, Custom Language Support](https://ast-grep.github.io/advanced/custom-language.html)

### Inferences
- jtreesitter needs JDK 23+ at run time, because its bytecode targets release 23. The gx CLI must run on JDK 23+ to use it.
- For a Scala CLI, the simplest robust path is: jtreesitter (official, follows core releases) plus grammar native libraries that the gx build compiles from pinned grammar Git tags (`tree-sitter build`) for each target platform, puts in the jar as resources, and extracts to a cache directory at start. The cost is a CI matrix (macOS arm64/x86_64, Linux x86_64/arm64, Windows) and one native library per grammar per platform. The tree-sitter-scala `parser.c` limit of 33 MB shows that grammar libraries can be large.
- tree-sitter-ng gives the fastest start (Maven dependencies only, natives included). But its grammars lag upstream (Scala 0.24.0 against upstream 0.26.14), it has one maintainer, and it has no built-in Kotlin. It is a good prototype option.
- tree-sitter-language-pack gives the most languages with one dependency. Its on-demand native downloads conflict with offline use and with a review of native code before it runs. If the team uses it, they must prefetch at build time and pin versions.
- A no-FFI option is a subprocess call to `ast-grep` (Rust binary, built-in Scala, Kotlin, Java, TS, Python, Rust, Go; JSON output). This moves native packaging to one binary per platform.
- The desktop app runs on Tauri (Rust), so it can use the Rust `tree-sitter` crate and grammar crates directly. The Scala.js viewer can use web-tree-sitter with `.wasm` grammars. One set of `.scm` query files can serve the JVM CLI, the Rust desktop side, and the browser, because the query language is the same in all bindings (except the predicate support, which differs per binding).

### Gaps
- I did not verify whether jtreesitter publishes grammar artifacts or a standard library-lookup service on Maven Central. The README only says to install the libraries.
- I did not verify the exact JDK and native mechanism (FFM or JNI) of the tree-sitter-language-pack Java binding.
- I did not verify a Scala-specific wrapper library for tree-sitter on the JVM. I found none in this pass.

## 3. Performance: parse speed, incremental parse, memory, and the time for a 1M-line repository

### Takeaway
Measured single-thread parse throughput is about 5–12 MB/s per core for typical grammars (C, C#) on x86-64 in 2026. Incremental re-parse of a small edit is below 0.1 ms. A full-repository scan of 1M lines (about 30–40 MB) is therefore a few seconds on one core and about one second when files parse in parallel. Query execution, file I/O, and name resolution add to this. Published whole-repository numbers are few.

### Cited Findings
- tree-sitter issue #6044 (opened 2026-10-15), GCC 16.2.1, x86-64, best of five: tree-sitter-c 0.24.2 on sqlite3.c + lib/src/*.c: 10.65 MB/s (lexer at -O0) and 11.97 MB/s (-O2). tree-sitter-c-sharp 0.23.5: jellyfin 6.29 → 7.99 MB/s, Polly 5.88 → 6.48 MB/s, LiteDB 5.54 → 6.16 MB/s. A later comment says parsing is "up to ~15 % faster" without the -O0 pragma on the nvim-treesitter corpus. The maintainers closed the issue (labelled "wontfix") because of compile-time cost. — [tree-sitter issue #6044](https://github.com/tree-sitter/tree-sitter/issues/6044)
- ast-grep rewrote the tree-sitter C runtime in Rust (with AI-written code): raw parse throughput +29.74%, tree traversal +10.16%, and a complete `ast-grep outline` of the opencode TypeScript repository went from 1.233 s to 0.960 s user CPU. Peak RSS: raw parse 8.48–21.41 MiB (C), full outline 26.52 MiB (C) vs 34.43 MiB (Rust). A TypeScript-compiler test-baseline stress corpus ended at 91.2 MiB after an earlier version went "above 1 GiB". The rewrite removes "Native loading of WebAssembly-compiled languages and incremental old-tree reuse" and is "not a 1:1 replacement for upstream Tree-sitter". — [ast-grep blog, tree-sitter Rust rewrite](https://ast-grep.github.io/blog/tree-sitter-rust-rewrite)
- A 2023 benchmark (Apple M1, Benny; 24-line, 400-line, and 2.79 MB `checker.ts` inputs) found tree-sitter performance "aligns closely" with Babel. Tree-sitter returns a tree object instead of a serialized AST, so its FFI cost is fixed, but each node access is a call into native code. The author also says that tree-sitter was the one native TypeScript parser in the test without parallel parse support in its Node binding. — [Herrington Darkholme, Benchmark TypeScript Parsers (2023-11-23)](https://dev.to/herrington_darkholme/benchmark-typescript-parsers-demystify-rust-tooling-performance-2go8)
- Emacs developer notes: "Incremental parsing of a few characters worth of edit usually takes less than 0.1ms." One outlier took ~30 ms with an old tree-sitter-c. — [Emacs admin/notes/tree-sitter/performance](https://sources.debian.org/src/emacs/1%3A30.1%2B1-6~bpo12%2B1/admin/notes/tree-sitter/performance)
- The tree-sitter CLI benchmark reports speed in bytes per millisecond, separately for normal input and input with errors. — [tree-sitter-cli benches/benchmark.rs](https://docs.rs/crate/tree-sitter-cli/latest/source/benches/benchmark.rs)
- End-to-end tool number (parse + resolve + store): CodeGraph says the Swift compiler repository (27k files of Swift and C++) "fresh-indexes in about 100 seconds", and one file save re-syncs in ~0.3 s (4,400-file project) to ~0.4 s (27,000-file repository). — [colbymchenry/codegraph README](https://github.com/colbymchenry/codegraph)
- Aider caches tags per file in a `diskcache` store, keyed by file name and checked against the file mtime. — [aider repomap.py](https://github.com/Aider-AI/aider/blob/main/aider/repomap.py)
- A search-result summary (I did not open the page) reports a Go comparison with tree-sitter at 3.9–7.1 MB/s against 6.9–8.9 MB/s for Go's `go/ast` on real repositories. Treat as unverified. — [0xmhha/diagrammer PR #12](https://github.com/0xmhha/diagrammer/pull/12)

### Inferences
- Estimate for 1M lines: with an assumed 30–40 bytes per line (my assumption, not measured), 1M lines is 30–40 MB. At 5–12 MB/s per core, the parse takes about 3–8 s on one core. With 8 parallel workers (one parser per thread, since a parser is not shared), it takes about 0.5–1 s. Query execution and the walk over captures add a similar or smaller amount, by the ast-grep outline numbers (parse plus walk of a full repository in about 1 s of CPU).
- Per-file extraction is independent, so it parallelizes well and caches well (key = content hash or mtime, value = extracted facts). After the first scan, only changed files need a re-parse. Incremental tree re-use (old-tree edits) is useful for an editor, but a batch CLI does not need it: a full re-parse of one changed file takes milliseconds.
- Memory: a batch extractor can drop each tree after it runs the queries. Peak memory then depends on the largest file and the number of parallel workers, not on the repository size. The ast-grep figures (tens of MiB peak RSS for a full repository outline) agree with this.
- The JVM adds start-up time and FFM call overhead per node access. Query captures (one native call returns many nodes) are cheaper than a manual tree walk from the JVM.

### Gaps
- I found no primary benchmark for the seven target grammars (Scala, Java, Kotlin, TS, Python, Rust, Go) on one machine, and no lines-per-second figure for a 1M-line repository.
- I found no measurement of jtreesitter (FFM) overhead compared with the Rust or C API.
- I found no per-node memory figure for tree-sitter trees.

## 4. Precision from syntax only, heuristic name resolution, GitHub search-based vs precise navigation, and stack graphs

### Takeaway
Syntax gives exact definitions, nesting, and the text of imports, parent types, and call sites. It does not give the target of a name. Tools resolve names with heuristics: same scope or file, explicit imports, same package, and unique global name. GitHub's search-based navigation matches by name across the repository. GitHub's precise navigation used stack graphs, a declarative name-binding layer on tree-sitter. GitHub archived stack-graphs on 2025-09-09, and tree-sitter-graph has had no commit since 2024-12-11.

### Cited Findings

**What tree-sitter gives and does not give**
- The docs define tagging as "the act of identifying the entities that can be named in a program". A tag has a role (definition or reference), a kind, a name, and a position. The docs describe no link from a reference tag to a definition tag. — [tree-sitter docs, Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)
- `locals.scm` gives scope-local resolution (a reference can refer to an earlier definition in an enclosing `@local.scope`). It does not cover cross-file names. — [tree-sitter docs, Syntax Highlighting (Local Variables)](https://tree-sitter.github.io/tree-sitter/3-syntax-highlighting.html)

**GitHub search-based navigation**
- GitHub code navigation uses tree-sitter and "searches all definitions and references across a repository to find entities with a given name". It supports 21 languages, including Go, Java, JavaScript, Python, Rust, Scala, and TypeScript (Kotlin is not in the list). "Code navigation only works for repositories with fewer than 100,000 files" and only for active branches. No repository configuration is necessary. — [GitHub Docs, Navigating code on GitHub](https://docs.github.com/en/repositories/working-with-files/using-files/navigating-code-on-github)

**GitHub precise navigation and stack graphs**
- Stack graphs (blog post of 2021-12-09) define a language's name-binding rules in a declarative DSL. GitHub parses each file with tree-sitter and uses the tree-sitter-graph language to make graph nodes and edges for each query match. Each file is indexed "completely in isolation"; cross-file resolution happens at query time through a path search. No build and no repository configuration are necessary. Precise navigation was announced for "all public and private Python repositories on GitHub.com". — [GitHub Blog, Introducing stack graphs](https://github.blog/open-source/introducing-stack-graphs/)
- The stack-graphs README now says "This repository is no longer supported or updated by GitHub". The commit "This repository is no longer being maintained" is dated 2025-09-09, and the repository is archived (Apache-2.0, 876 stars). Stack graphs are "heavily based on the scope graphs framework" of the TU Delft group of Eelco Visser. — [github/stack-graphs](https://github.com/github/stack-graphs)
- tree-sitter-graph ("Construct graphs from parsed source code", Apache-2.0, 350 stars) is not archived, but its last commit is 2024-12-11 (version bump and tree-sitter upgrade). — [tree-sitter/tree-sitter-graph](https://github.com/tree-sitter/tree-sitter-graph)
- github/semantic (Haskell, "Parsing, analyzing, and comparing source code across many languages") is archived; last push 2025-04-01. — [github/semantic](https://github.com/github/semantic)

**Sourcegraph tiers**
- Sourcegraph orders code-navigation data as precise first, then syntactic, then search-based. Syntactic navigation is "more robust than search-based" but "less powerful than precise". It is Beta, it uses tree-sitter output from the syntax highlighter, and it indexes only the tip of the default branch (HEAD policy). — [Sourcegraph docs, Syntactic Code Navigation](https://sourcegraph.com/docs/code-navigation/syntactic-code-navigation) (read through a search summary)
- The public snapshot of the Sourcegraph monorepo (`sourcegraph/sourcegraph-public-snapshot`) is archived; last push 2024-09-02. — [sourcegraph-public-snapshot](https://github.com/sourcegraph/sourcegraph-public-snapshot)

**Heuristics in real tools**
- code2flow algorithm: (4) "identify in-scope variables" and connect them to nodes and groups with heuristics; (5) match each call to an in-scope variable; (6) "If a definitive match from in-scope variables cannot be found, attempt to find a single match from all other groups and nodes." Known limits: functions with the same name in different namespaces are "(loudly) skipped"; imported external functions with a local name collision can link to the wrong local function; lambdas, factories, and renamed functions are skipped. — [code2flow README](https://github.com/scottrogowski/code2flow)
- Aider does no resolution. For each identifier, it adds an edge from each file that references the name to each file that defines it, in a `networkx.MultiDiGraph`. Weights: ×10 if the user mentioned the identifier; ×10 for snake/kebab/camel names of 8+ characters; ×0.1 for names that start with `_`; ×0.1 if more than 5 files define the name; ×50 if the referencing file is in the chat; the reference count goes through `sqrt`. Then it runs `nx.pagerank` with a personalization vector. When a tags file gives only definitions, it uses Pygments tokens as references. — [aider repomap.py](https://github.com/Aider-AI/aider/blob/main/aider/repomap.py)
- CodeGraph: "After extraction, references are resolved: function calls → definitions, imports → source files, class inheritance, and framework-specific patterns." Bridge edges carry `metadata.resolvedBy` and heuristic edges carry `provenance:'heuristic'`. A computed destination "is left unresolved rather than guessed". — [colbymchenry/codegraph README](https://github.com/colbymchenry/codegraph)
- codebase-memory-mcp describes its call graph as "import-aware, type-inferred" and adds "Hybrid LSP type resolution for supported languages". — [DeusData/codebase-memory-mcp README](https://github.com/DeusData/codebase-memory-mcp)
- CodeGraphContext uses "Tree-sitter and SCIP indexers"; code-graph-rag uses tree-sitter "sharpened by compiler-grade frontends and runtime traces where available". — [CodeGraphContext README](https://github.com/CodeGraphContext/CodeGraphContext); [code-graph-rag README](https://github.com/vitali87/code-graph-rag)

### Inferences
- Expected precision by diagram type, from syntax only:
  - Definitions and nesting (package → type → member): exact, if the file parses.
  - Module/package dependency graph from imports: high. Imports are explicit text, and a package-to-package or file-to-file edge needs only a match of the import path to a known package or file. Wildcard imports, re-exports (TS barrels, Scala `export`), and relative imports need extra rules. Languages with implicit same-package visibility (Java, Scala, Kotlin, Go) also have dependencies with no import, which only a name match finds.
  - Type hierarchy: parent names are exact text, but the target is unresolved. Import-plus-package resolution finds most targets in a project, because type names are usually unique and capitalized.
  - Call graph: low to medium. Only the callee name and the receiver text are known. Overloads, dynamic dispatch, implicit/given calls in Scala, extension methods, operators, and method calls on inferred types cannot be resolved. Tools either drop ambiguous calls (code2flow), weight them down (Aider), or mark them as heuristic (CodeGraph).
- The 2024–2026 tools with the most users mix tree-sitter with a semantic source (SCIP, LSP, compiler front ends, or runtime traces) to fix call resolution. This shows that syntax-only call graphs are a known weak point.
- With stack-graphs archived and tree-sitter-graph inactive, a new project should not depend on them. A small resolver in the project code (import table plus symbol table) is cheaper to maintain.

### Gaps
- I did not find what GitHub uses for precise Python navigation after the stack-graphs archive, or whether precise navigation still runs.
- I did not find a published precision/recall number for name-based call graphs compared with compiler call graphs.

## 5. Existing tools that produce graphs or code maps: status and output format

### Takeaway
No reusable tool produces architecture-ready DOT graphs for all seven languages from syntax. The reusable assets are the per-language query files (grammar `tags.scm`, Aider's modified tags, tree-sitter-language-pack bundles), ast-grep (YAML rules and a new `outline --json` command), and Universal Ctags JSON. The large 2025–2026 LLM tools (CodeGraph, GitNexus, codebase-memory-mcp, CodeGraphContext, code-graph-rag) parse with tree-sitter into graph stores, but they target AI agents, and some have noncommercial licenses.

### Cited Findings

**Status table (GitHub API, 2026-11-29)**

| Tool | Status | License | Parser | Output |
|---|---|---|---|---|
| [tree-sitter `tags` CLI](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html) | active (core v0.27.2) | MIT | tree-sitter | text dump of tags (name, kind, range, first line, doc) |
| [GitHub code navigation](https://docs.github.com/en/repositories/working-with-files/using-files/navigating-code-on-github) | service | n/a | tree-sitter tags | web UI only |
| [github/stack-graphs](https://github.com/github/stack-graphs) | **archived**, unmaintained since 2025-09-09 | Apache-2.0 | tree-sitter + tree-sitter-graph | Rust library, name-resolution paths |
| [tree-sitter/tree-sitter-graph](https://github.com/tree-sitter/tree-sitter-graph) | inactive, last commit 2024-12-11 | Apache-2.0 | tree-sitter | graph from DSL rules (library/CLI) |
| [github/semantic](https://github.com/github/semantic) | **archived**, last push 2025-04-01 | none listed | tree-sitter (Haskell) | n/a |
| [Aider repo map](https://github.com/Aider-AI/aider) | active, slower (last push 2026-05-22) | Apache-2.0 | tree-sitter tags | text map for LLM prompt |
| [ast-grep](https://github.com/ast-grep/ast-grep) | active (last push 2026-11-29), 16.8k stars | MIT | tree-sitter | matches, JSON; `outline` with `--json` |
| [Semgrep CE](https://github.com/semgrep/semgrep) | active | LGPL-2.1 (engine); rules under Semgrep Rules License v1.0 since 2024-12-13 | own engine | findings (text/JSON/SARIF) |
| [Opengrep](https://github.com/opengrep/opengrep) | active, fork from Semgrep CE v1.100.0 (2025-01) | LGPL-2.1 | as Semgrep | as Semgrep |
| [Universal Ctags](https://github.com/universal-ctags/ctags) | active, v6.2.1 (2025-10-25) | GPL-2.0 | hand-written C, PEG, regex optlib | tags file, JSON lines |
| [difftastic](https://github.com/Wilfred/difftastic) | active (last push 2026-11-19) | MIT | tree-sitter | structural diffs (usage example only) |
| [code2flow](https://github.com/scottrogowski/code2flow) | low activity, last push 2025-07-27 | MIT (since April 2021 rewrite) | Python `ast`, Acorn (JS), whitequark parser (Ruby), PHP parser | DOT (Graphviz for images); other formats not verified |
| [CodeGraph (colbymchenry)](https://github.com/colbymchenry/codegraph) | very active, 79k stars | MIT | tree-sitter in a Rust kernel | SQLite + FTS5, MCP tools |
| [GitNexus](https://github.com/abhigyanpatwari/GitNexus) | very active, 49k stars | **PolyForm Noncommercial 1.0.0** | tree-sitter | LadybugDB (formerly KuzuDB) graph |
| [codebase-memory-mcp](https://github.com/DeusData/codebase-memory-mcp) | very active, 49k stars | MIT | vendored grammars (C backend) + Hybrid LSP | SQLite, Cypher-like queries, MCP |
| [CodeGraphContext](https://github.com/CodeGraphContext/CodeGraphContext) | active, 4.5k stars | MIT | tree-sitter + optional SCIP | FalkorDB Lite, KuzuDB, LadybugDB, Neo4j |
| [code-graph-rag](https://github.com/vitali87/code-graph-rag) | active, 5.5k stars | MIT | tree-sitter + compiler front ends + traces | embedded SQLite (Memgraph/Neo4j opt-in), Cypher |
| [sourcegraph-public-snapshot](https://github.com/sourcegraph/sourcegraph-public-snapshot) (scip-syntax lived in this monorepo) | **archived**, last push 2024-09-02 | not listed | tree-sitter | SCIP |
| [scip-code/scip](https://github.com/scip-code/scip) | active | Apache-2.0 | n/a (format) | SCIP protobuf |

**Details per tool**
- Aider repo map (post of 2023-10-22): uses "modified versions of the tags.scm files"; it replaced an earlier ctags-based map. The map lists file paths with the key definition lines and `⋮...` for elided parts, within a `--map-tokens` budget (default 1k tokens). — [aider blog, Building a better repository map with tree sitter](https://aider.chat/2023/10/22/repomap.html)
- Aider's modified tags queries use per-capture name roles, for example `name: (identifier) @name.definition.class) @definition.class` and `(superclass (type_identifier) @name.reference.class) @reference.class`. The `tree-sitter-language-pack` query directory has about 30 `*-tags.scm` files (Java, Python, Rust, Go, JavaScript, C#, Swift, and others; no Scala, Kotlin, or TypeScript file in that directory). — [aider queries/tree-sitter-language-pack](https://github.com/Aider-AI/aider/tree/main/aider/queries/tree-sitter-language-pack)
- ast-grep rules are YAML with `id`, `language`, `rule`. Rule objects are atomic (`pattern`, `kind`, `regex`), relational (`inside`, `has`, `follows`, `precedes`, with `stopBy` and `field`), or composite (`all`, `any`, `not`, `matches`). Example:
  ```yaml
  id: no-await-in-promise-all
  language: TypeScript
  rule:
    pattern: Promise.all($A)
    has:
      pattern: await $_
      stopBy: end
  ```
  — [ast-grep, Rule Config](https://ast-grep.github.io/guide/rule-config.html)
- ast-grep has built-in language modules for Bash, C/C++, C#, CSS, Dart, Elixir, Go, Haskell, HCL, HTML, JSON, Kotlin, Lua, Markdown, Nix, PHP, Python, Ruby, Rust, Scala, Solidity, Swift, YAML, Zig, plus Java, JavaScript, TypeScript, TSX. — [ast-grep crates/language/src](https://github.com/ast-grep/ast-grep/tree/main/crates/language/src)
- `ast-grep outline` prints top-level items (imports, functions, classes, structs, interfaces, modules, enums) and direct members, with filters `--items`, `--type`, `--match`, `--pub-members`, `--view`. `--json`, `--json=compact`, and `--json=stream` emit `OutlineFile` objects with `language` and `items` (each with `symbolType`). — [ast-grep CLI reference, outline](https://ast-grep.github.io/reference/cli/outline.html)
- A search summary says `ast-grep outline` came in 0.44.0 as an alpha and "does not resolve references, infer types, follow re-export chains, or build a call graph". — [ast-grep outline skill page](https://skills.sh/ast-grep/agent-skill/ast-grep-outline) (secondary; not opened)
- Universal Ctags JSON output uses one JSON object per line, for example `{"_type": "tag", "name": "method", "path": "/tmp/input.py", "pattern": "/^    def method(self):$/", "language": "Python", "kind": "member", "scope": "Klass", "scopeKind": "class"}`. — [ctags-json-output(5)](https://docs.ctags.io/en/latest/man/ctags-json-output.5.html)
- Universal Ctags parser sources include `go.c`, `python.c`, `rust.c`, `typescript.c`, and a PEG Kotlin parser (`peg/kotlin.peg`). No Scala parser is present in `parsers/`, `optlib/`, or `peg/`. — [universal-ctags/ctags repository](https://github.com/universal-ctags/ctags)
- Semgrep changed the license of Semgrep-maintained rules on 2024-12-13 to the Semgrep Rules License v1.0; the CE engine stays LGPL 2.1. Opengrep forked Semgrep CE at v1.100.0 under LGPL 2.1. — [Semgrep FAQ, Compare Semgrep to Opengrep](https://semgrep.dev/docs/faq/comparisons/opengrep); [InfoQ, 2025-02](https://www.infoq.com/news/2025/02/semgrep-forked-opengrep)
- code2flow supports Python, JavaScript, Ruby, and PHP, makes DOT files, and needs Graphviz. Each language implementation is "between 250-400 lines of code". — [code2flow README](https://github.com/scottrogowski/code2flow)
- CodeGraph extracts "nodes (functions, classes, methods) and edges (calls, imports, extends, implements) for 20 languages" (including Scala and Kotlin) with tree-sitter grammars compiled into a Rust kernel, and stores them in `.codegraph/codegraph.db` (SQLite with FTS5). — [colbymchenry/codegraph README](https://github.com/colbymchenry/codegraph)
- GitNexus "indexes a codebase into a knowledge graph of symbols, calls, dependencies", with per-language inventories (for example R: imports, calls, heritage). License: PolyForm Noncommercial 1.0.0; commercial licenses are available. — [GitNexus README](https://github.com/abhigyanpatwari/GitNexus)
- code-graph-rag: full support for Python, TypeScript, TSX, JavaScript, Rust, Go, Java, C, C++, C#, PHP, Lua, Dart, Julia; "Scala is in development"; Kotlin has "structural support (modules, functions, classes ... and imports)". — [code-graph-rag README](https://github.com/vitali87/code-graph-rag)

### Inferences
- For Graph Explorer, the most reusable assets are the query files, not the tools. The upstream `tags.scm` files and the Aider files are MIT/Apache-licensed and small (14–66 lines each). They are a starting point for definition and call patterns.
- `ast-grep outline --json` is the closest off-the-shelf "code map" output. It gives definitions and members per file in JSON for all seven languages. A gx extractor can call it as a subprocess and add imports and extends with ast-grep YAML rules. This avoids JVM native code, but it adds a binary dependency and its outline is new (alpha in 0.44.0).
- GitNexus is not reusable in a commercial or redistributed product because of its noncommercial license. The MIT tools (CodeGraph, codebase-memory-mcp, CodeGraphContext, code-graph-rag) are large systems with databases and MCP servers. Their value for gx is as a reference for schemas (node kinds: function, class, method, module; edges: calls, imports, extends, implements) and resolution rules.
- Universal Ctags has no Scala parser, and it gives definitions but no inheritance or call edges for most languages. It is a weak base for this project. Its GPL-2.0 license also matters if gx bundles it.

### Gaps
- I could not confirm the current location or status of Sourcegraph's `scip-syntax` crate after the monorepo became private.
- I did not verify "codemaps" as a named tool. I found no primary source in this pass.
- I did not verify the output formats of code2flow beyond DOT (the JSON and image formats come from my memory of its CLI and need a check).
- I did not verify Semgrep's parser architecture (tree-sitter plus other parsers into a generic AST) from a primary source in this pass.

## 6. Alternatives to tree-sitter: Universal Ctags, language-native parsers, srcML

### Takeaway
A native parser is simpler than tree-sitter when the extractor targets one language and runs in that language's runtime. For the team's own Scala 3 code, scalameta is pure JVM, needs no native libraries, and gives a typed AST. For many languages from one JVM CLI, tree-sitter is simpler, because native parsers need one runtime per language (Python, Node, Go, Rust) or a subprocess per language.

### Cited Findings
- scalameta: "Library to read, analyze, transform and generate Scala programs", BSD-3-Clause, last push 2026-11-29. It "supports Scala 2.12, Scala 2.13, Scala 3, Scala.js and Scala Native". Its syntax trees are lossless. Parse example: `program.parse[Source].get`; `Input.VirtualFile(path.toString, text).parse[Source].get`. Parents appear as `Init(Type.Name("App"), Name.Anonymous(), Nil)` in a `Template`; calls appear as `Term.Apply(Term.Name("println"), Term.ArgClause(List(Lit.Int(42))))`. — [scalameta Trees guide](https://scalameta.org/docs/trees/guide.html); [scalameta/scalameta](https://github.com/scalameta/scalameta)
- JavaParser: "Java 1-25 Parser and Abstract Syntax Tree for Java with advanced analysis functionalities", last push 2026-11-27, 6.2k stars. GitHub reports the license as NOASSERTION. — [javaparser/javaparser](https://github.com/javaparser/javaparser)
- Python `ast` (standard library), Go `go/parser` (standard library), and Rust `syn` are the native parsers for those languages. — [Python ast docs](https://docs.python.org/3/library/ast.html); [go/parser](https://pkg.go.dev/go/parser); [syn docs](https://docs.rs/syn/latest/syn/)
- srcML Toolkit: GPL-3.0, last push 2026-11-28, 163 stars. — [srcML/srcML](https://github.com/srcML/srcML); [srcml.org](https://www.srcml.org/)
- Universal Ctags: see section 5 (v6.2.1, GPL-2.0, JSON output, no Scala parser). — [universal-ctags/ctags](https://github.com/universal-ctags/ctags)
- code2flow uses language-native ASTs (Python `ast`, Acorn for JS, whitequark parser for Ruby) and needs those runtimes installed. — [code2flow README](https://github.com/scottrogowski/code2flow)
- Aider replaced its ctags-based map with tree-sitter. — [aider blog, 2023-10-22](https://aider.chat/2023/10/22/repomap.html)

### Inferences
- When a native parser is simpler:
  - Scala in gx: scalameta is a normal JVM dependency (no FFM, no native packaging, no JDK 23 requirement). It gives typed nodes (`Defn.Class`, `Defn.Trait`, `Defn.Object`, `Init` parents, `Import`), which are easier to traverse in Scala than untyped tree-sitter nodes. It is also the parser that the Scala tooling (scalafmt, scalafix) uses, so its Scala 3 coverage is high. The cost is a second code path next to tree-sitter.
  - Java in gx: JavaParser is pure JVM too.
  - Python, TypeScript, Go, Rust: the native parsers need their own runtime (CPython, Node, Go toolchain, Rust build). From a JVM CLI, each one is a subprocess and a separate install, so tree-sitter is simpler for these.
- When tree-sitter is simpler: one API, one query language, and one schema for all languages; error tolerance (a partial tree for broken or new syntax); and the same query files in the JVM, Rust, and browser.
- Maintenance cost order (low to high), as an estimate: (1) tree-sitter with query files (grammar upgrades can rename nodes, so query tests are necessary); (2) ast-grep subprocess (one binary to ship and pin); (3) one native parser per language (N runtimes, N code paths); (4) a custom name-binding layer such as stack graphs (large rule sets per language; upstream is archived).
- srcML targets a small set of languages and is GPL-3.0, so it does not fit a seven-language, permissive-license goal.

### Gaps
- I did not fetch a primary source for the TypeScript compiler API in syntax-only mode (`ts.createSourceFile`).
- I did not verify the srcML language list or the JavaParser dual license from primary pages.
- I did not verify scalameta's coverage of Scala 3 syntax (givens, extensions, enums, indentation syntax) from its docs; the trees guide does not show `dialects.Scala3`.

## 7. Recommended design for a minimal, fast, multi-language extractor

### Takeaway
Use one small schema (file, module, type, function, and the edges contains, extends, imports, calls), one `.scm` query file per language with a shared capture-name vocabulary, a parallel per-file pass that caches facts by content hash, and a global resolution pass with ordered heuristics (scope, import, package, unique name). Mark each resolved edge with its confidence, so that the diagram can hide or style weak call edges.

### Cited Findings
- The tags convention gives a shared vocabulary that applications "may extend or subset": `@definition.<kind>`, `@reference.<kind>`, `@name`, `@doc`. — [tree-sitter docs, Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)
- Tag queries can have unit tests in `test/tags/` with caret assertions, run by `tree-sitter test`. — [Code Navigation Systems](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)
- Aider-style capture names put the role in the name capture (`@name.definition.class`, `@name.reference.class`), so one query can have several name captures with different roles. — [aider java-tags.scm](https://github.com/Aider-AI/aider/blob/main/aider/queries/tree-sitter-language-pack/java-tags.scm)
- The schema of the tree-sitter LLM tools: nodes functions, classes, methods, modules; edges calls, imports, extends, implements. — [colbymchenry/codegraph README](https://github.com/colbymchenry/codegraph)
- Node and field names used in the sketches below (from `node-types.json`, 2026-11-29):
  - Scala: `class_definition` fields `name`, `extend`, `derive`, `body`; `extends_clause` fields `type`, `arguments`; `import_declaration` field `path`; `call_expression` fields `function`, `arguments`. — [tree-sitter-scala node-types.json](https://github.com/tree-sitter/tree-sitter-scala/blob/master/src/node-types.json)
  - Java: `class_declaration` fields `name`, `superclass`, `interfaces`, `permits`, `body`, `type_parameters`; `method_invocation` fields `object`, `name`, `arguments`, `type_arguments`; node types `super_interfaces`, `import_declaration`, `scoped_identifier`. — [tree-sitter-java node-types.json](https://github.com/tree-sitter/tree-sitter-java/blob/master/src/node-types.json)
  - Kotlin (fwcd): no fields; `class_declaration` children include `type_identifier`, `delegation_specifier`; `delegation_specifier` children `user_type`, `constructor_invocation`, `explicit_delegation`; `import_header` children `identifier`, `import_alias`, `wildcard_import`. — [fwcd/tree-sitter-kotlin node-types.json](https://github.com/fwcd/tree-sitter-kotlin/blob/main/src/node-types.json)
  - TypeScript: `class_declaration` child `class_heritage`; `class_heritage` children `extends_clause` (field `value`) and `implements_clause`; `interface_declaration` child `extends_type_clause` (field `type`); `import_statement` field `source`; `call_expression` field `function`; `member_expression` fields `object`, `property`. — [tree-sitter-typescript node-types.json](https://github.com/tree-sitter/tree-sitter-typescript/blob/master/typescript/src/node-types.json)
  - Python: `class_definition` fields `name`, `superclasses`, `body`, `type_parameters`; `import_from_statement` fields `module_name`, `name`. — [tree-sitter-python node-types.json](https://github.com/tree-sitter/tree-sitter-python/blob/master/src/node-types.json)
  - Rust: `use_declaration`, `impl_item` (fields `trait`, `type` per the tags file), `scoped_identifier`. Go: `import_spec`, `interpreted_string_literal`, `selector_expression`. — [tree-sitter-rust node-types.json](https://github.com/tree-sitter/tree-sitter-rust/blob/master/src/node-types.json); [tree-sitter-go node-types.json](https://github.com/tree-sitter/tree-sitter-go/blob/master/src/node-types.json); [tree-sitter-rust tags.scm](https://github.com/tree-sitter/tree-sitter-rust/blob/master/queries/tags.scm)

### Inferences

**Schema (small, language-neutral)**
- Nodes: `File(path, lang)`, `Module(qname)` (package, namespace, Python module, Go package, Rust mod), `Type(qname, kind = class|trait|interface|object|enum|struct|type)`, `Function(qname, kind = function|method|given|extension)`.
- Edges: `contains` (module → type → function; from the nesting of captures), `extends(type → name)`, `implements(type → name)` (or one `inherits` edge with a `via` attribute), `imports(file → path text, alias, wildcard)`, `calls(function → callee name, receiver text)`.
- Each edge has `target_text` (raw text), `target` (resolved id or none), and `confidence` (`exact`, `import`, `package`, `unique`, `ambiguous`, `unresolved`).
- Map to Graph Explorer: modules as groups (clusters), types or files as nodes, edges as arrows. Use arrow style for confidence (for example, dashed for `unique`, hidden for `ambiguous`).

**Per-language query files (capture vocabulary)**
- Use one file per language, for example `queries/<lang>/structure.scm`, with these captures: `@def.module`, `@def.type`, `@def.function` (outer node, for nesting by byte range), `@name`, `@inherit.parent`, `@import.path`, `@call.name`, `@call.receiver`. Start from the upstream `tags.scm` and add the inheritance and import patterns. Keep one `test/` fixture per language and run `tree-sitter test` (or an equal JVM test) in CI on each grammar upgrade.
- Sketches (not run; node and field names checked against `node-types.json` on 2026-11-29):

```scheme
;; Scala
(class_definition name: (identifier) @name
  extend: (extends_clause type: (_) @inherit.parent)) @def.type
(trait_definition name: (identifier) @name) @def.type
(object_definition name: (identifier) @name) @def.type
(enum_definition name: (identifier) @name) @def.type
(function_definition name: (identifier) @name) @def.function
(import_declaration) @import.path            ; take node text, split selectors in code
(call_expression function: (identifier) @call.name)
(call_expression function: (field_expression) @call.receiver)  ; split "a.b" in code

;; Java
(class_declaration name: (identifier) @name
  superclass: (superclass (type_identifier) @inherit.parent)) @def.type
(class_declaration name: (identifier) @name
  interfaces: (super_interfaces (type_list (type_identifier) @inherit.parent))) @def.type
(import_declaration (scoped_identifier) @import.path)
(method_invocation object: (_)? @call.receiver name: (identifier) @call.name)

;; Kotlin (fwcd grammar has no fields)
(class_declaration (type_identifier) @name
  (delegation_specifier [(user_type (type_identifier) @inherit.parent)
                         (constructor_invocation (user_type (type_identifier) @inherit.parent))])) @def.type
(import_header (identifier) @import.path)
(call_expression (simple_identifier) @call.name)

;; TypeScript
(class_declaration name: (type_identifier) @name
  (class_heritage (extends_clause value: (_) @inherit.parent))) @def.type
(class_declaration name: (type_identifier) @name
  (class_heritage (implements_clause (_) @inherit.parent))) @def.type
(interface_declaration name: (type_identifier) @name
  (extends_type_clause type: (_) @inherit.parent)) @def.type
(import_statement source: (string) @import.path)
(call_expression function: [(identifier) @call.name
                            (member_expression property: (property_identifier) @call.name)])

;; Python
(class_definition name: (identifier) @name
  superclasses: (argument_list (_) @inherit.parent)) @def.type
(import_from_statement module_name: (_) @import.path)
(import_statement (dotted_name) @import.path)

;; Rust ("impl Trait for Type" gives an implements edge)
(impl_item trait: (_) @inherit.parent type: (_) @name)
(use_declaration) @import.path

;; Go
(import_spec path: (interpreted_string_literal) @import.path)
(call_expression function: (selector_expression field: (field_identifier) @call.name))
```
- In the Scala sketch, `extends_clause` can hold several `type` children (`extends A with B`), so the capture can repeat. The Kotlin `delegation_specifier` pattern needs a check, because a quantifier may be necessary for more than one parent. The Go `import_spec` `path` field name and the Python `import_statement` structure need a check against the grammar before use.

**Pipeline**
1. Walk the repository with ignore rules (`.gitignore`, build output). Map the file extension to a language.
2. For each file in parallel (one parser per thread): parse, run the structure query, and turn captures into facts. Compute the qualified name of each definition from the package/module capture and the byte-range nesting of `@def.*` nodes. Drop the tree after this step.
3. Cache facts by content hash (or mtime, as Aider does). A second run re-parses only changed files.
4. Global pass: build a symbol table `simple name → [qualified names]` and an import table per file.
5. Resolve each `inherit.parent`, `call.name`, and import with ordered rules: (a) local scope or same file (locals.scm where present, else enclosing definitions); (b) explicit import (exact name, alias, then wildcard import of a package); (c) same package or module; (d) unique name in the repository; (e) else `ambiguous` (several candidates) or `unresolved` (external library). Stop at the first rule that gives exactly one candidate.
6. Aggregate for each diagram: module graph = import edges lifted to module→module, with counts as weights; type hierarchy = `extends`/`implements` edges among `Type` nodes, external parents as leaf nodes in a separate group; call graph = `calls` edges with `confidence >= unique`, limited to a selected root and depth (as code2flow does with `--target-function` and `--downstream-depth`).
7. Write DOT with clusters for modules, or the Graph Explorer graph model directly.

**Effort and maintenance estimate**
- Per language: one query file of about 20–60 lines (the size of the upstream tags files), plus about 50–150 lines of language-specific code for the qualified name and import-path rules (for example Python relative imports, TS path resolution, Go module path from `go.mod`, Java/Kotlin/Scala package to directory). code2flow's 250–400 lines per language for a call-graph-only tool is a comparable upper bound.
- Main recurring cost: grammar upgrades that rename nodes or fields. Pin grammar versions and keep query fixtures in CI.
- Known limits to state in the UI: no overload or dispatch resolution; Scala implicits/givens and extension methods are not visible as calls; macros and code generation are not seen; wildcard imports and same-name types in different packages give ambiguous edges.

### Gaps
- I did not run the sketch queries. They need a test on real code (for example the Graph Explorer Scala sources and one repository per language) before use.
- I found no published comparison of the heuristic order (import first versus unique name first) on real repositories.
