# Semantic (compiler-based and index-based) code-structure extraction

Scope: approaches that resolve names and types precisely, to make three graph kinds for Graph Explorer extractors: (1) module/package dependency graphs, (2) type hierarchies (extends / implements / mixins), (3) call graphs. Syntax-only approaches (tree-sitter, ctags, ast-grep) are out of scope. They are covered by a separate researcher. State as of 2026-11-29.

## LSP: which servers implement call and type hierarchy, and is a headless LSP client practical for a whole repo?

### Takeaway
LSP 3.16 added call hierarchy and LSP 3.17 added type hierarchy. Coverage across servers is now wide but not complete: Metals, jdtls and gopls have both; rust-analyzer, tsserver, pyright and kotlin-lsp have call hierarchy only (as far as the sources show). LSP is a per-position, per-symbol query protocol. A whole-repo graph needs one request per symbol (and one more per hop), so it works for a focused diagram (one class, one function, depth N) better than for a full-repo dump.

### Cited Findings
**Protocol (LSP 3.17 spec)**
- `textDocument/prepareCallHierarchy`, `callHierarchy/incomingCalls`, `callHierarchy/outgoingCalls` are "since 3.16.0". `CallHierarchyItem` has `name`, `kind`, `tags?`, `detail?`, `uri`, `range`, `selectionRange`, `data?`. `CallHierarchyIncomingCall` = `from: CallHierarchyItem` + `fromRanges: Range[]` ("relative to the caller denoted by `this.from`"). `CallHierarchyOutgoingCall` = `to` + `fromRanges`. Incoming/outgoing requests are only sent if the server registers `prepareCallHierarchy`. — [LSP 3.17 spec](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)
- `textDocument/prepareTypeHierarchy`, `typeHierarchy/supertypes`, `typeHierarchy/subtypes` are "since 3.17.0". `TypeHierarchyItem` has the same fields as `CallHierarchyItem`. Prepare returns `null` if no valid type is inferred from the position. — [LSP 3.17 spec](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)
- `textDocument/documentSymbol` returns `DocumentSymbol[]` ("a hierarchy of symbols found in a given text document", with `children`, `range`, `selectionRange`) or flat `SymbolInformation[]`; "Servers should whenever possible return `DocumentSymbol`". — [LSP 3.17 spec](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)

**Server support**
- **Metals (Scala)**: call hierarchy since v0.11.9 (2022-10-06). — [Metals v0.11.9 release](https://scalameta.org/metals/blog/2022/10/06/aluminium). Type hierarchy since v1.6.5 "Osmium" (2026-01-21). It "works across your entire project, including dependencies stored in JAR files" and "The type hierarchy information is indexed and stored in a database for fast lookups." — [Metals v1.6.5 release](https://scalameta.org/metals/blog/2026/01/21/osmium)
- **Metals headless**: Metals ships a standalone MCP server that runs without an editor (`cs install metals-mcp`, `metals-mcp --workspace /path/to/project`, stdio transport available). — [Metals MCP docs](https://scalameta.org/metals/docs/features/mcp). v1.6.5 moved the MCP server to the streamable HTTP transport (`/sse` became `/mcp`). — [Metals v1.6.5 release](https://scalameta.org/metals/blog/2026/01/21/osmium)
- **gopls (Go)**: v0.19.0 "implements the three LSP methods related to the Type Hierarchy viewer: textDocument/prepareTypeHierarchy, typeHierarchy/supertypes, typeHierarchy/subtypes". Tracked in golang/go issue #72142 (March 2025). — [gopls v0.19.0 release notes](https://tip.golang.org/gopls/release/v0.19.0). gopls call hierarchy support is listed in the gopls navigation features page — [gopls navigation features](https://go.dev/gopls/features/navigation) (page not fetched in this session; see Gaps).
- **Eclipse jdtls (Java)**: the README lists Call Hierarchy and Type Hierarchy. Type hierarchy was a 1.0 plan item; 1.21.0 added method hierarchy on top of the type hierarchy code. — [jdtls GitHub](https://github.com/eclipse-jdtls/eclipse.jdt.ls); [jdtls 1.0 plan](https://projects.eclipse.org/projects/eclipse.jdt.ls/releases/1.0/plan); [jdtls 1.21.0](https://projects.eclipse.org/projects/eclipse.jdt.ls/releases/1.21.0)
- **rust-analyzer (Rust)**: the `ide` crate has `call_hierarchy.rs` with `incoming_calls` and `outgoing_calls`. — [rust-analyzer call_hierarchy.rs source](https://rust-lang.github.io/rust-analyzer/src/ide/call_hierarchy.rs.html). The features page of the rust-analyzer book lists no "Type Hierarchy" entry. — [rust-analyzer features](https://rust-analyzer.github.io/book/features.html)
- **clangd (C/C++)**: outgoing calls were added by PR #77556 (Jan 2024) and re-landed as PR #117673 (Dec 2024 to Jan 2025); a list thread estimates LLVM 20 (about March 2025) as the first release. — [cfe-commits PR #117673](https://lists.llvm.org/pipermail/cfe-commits/Week-of-Mon-20250120/664964.html); [cfe-commits PR #77556](https://lists.llvm.org/pipermail/cfe-commits/Week-of-Mon-20240108/533747.html)
- **TypeScript (tsserver / typescript-language-server)**: typescript-language-server wraps tsserver, so features follow tsserver. — [typescript-language-server](https://github.com/typescript-language-server/typescript-language-server). The TypeScript issue "type hierarchy API" (#45877, opened 2021-09-14) is still open in the Backlog milestone. — [TypeScript #45877](https://github.com/microsoft/TypeScript/issues/45877). A draft PR in typescript-go (#2602) adds type hierarchy prepare/supertypes/subtypes. — [typescript-go PR #2602](https://gh.r-mj.com/microsoft/typescript-go/pull/2602) (mirror)
- **pyright / basedpyright (Python)**: docs list "View call hierarchy information — calls made within a function and places where a function is called". No type hierarchy found. — [pyright docs (mirror)](https://github.com/rdvs/pyright); [basedpyright docs](https://docsearch.algolia.com/mcp/docs/repo/detachhead/basedpyright)
- **kotlin-lsp (JetBrains)**: official, "Alpha"; based on IntelliJ IDEA and the Kotlin plugin; "partially closed-source" (proprietary parts of JetBrains Air and Fleet); read-only mirror. Lists Call Hierarchy; does not list type hierarchy. Supports Gradle (incl. KMP), Maven, Android Gradle Plugin (experimental). — [kotlin-lsp README](https://cdn.jsdelivr.net/gh/kotlin/kotlin-lsp@main/README.md); [Kotlin docs: kotlin-lsp](https://kotlinlang.org/docs/kotlin-lsp.html)

**Headless LSP clients and tools**
- **multilspy** (Microsoft, MIT): Python LSP client library "intended to be used to build applications around language servers". Servers: jdtls, jedi-language-server, rust-analyzer, OmniSharp, typescript-language-server, gopls, Dart, Solargraph, KotlinLanguageServer, Intelephense, clangd. Exposed requests: definition, references, completions, hover, document symbols. No call or type hierarchy. — [multilspy](https://github.com/microsoft/multilspy)
- **Serena** (oraios): MCP server with symbol tools (`find_symbol`, `find_referencing_symbols`, ...) on top of "solidlsp", a fork of multilspy for synchronous LSP calls; supports 40+ languages via LSP, or a premium JetBrains plugin. A symbol lookup goes to `textDocument/documentSymbol` over stdio and the result is cached. — [Serena analysis (pantheon-org)](https://pantheon-org.github.io/agentic-context/analysis/oraios-serena/); [Serena on mcpservers.org](https://mcpservers.org/en/servers/oraios/serena) (secondary sources)
- **lsproxy** (agentic-labs): dev container that runs language servers and ast-grep and exposes a code-navigation API (definition, references) for agents and for "code graphs for RAG". — [HN launch](https://hn.nuxt.dev/item/42064879); [lobehub listing](https://lobehub.com/mcp/bumpyclock-lsp-mcp)
- A third-party Claude skill drives rust-analyzer via `prepareCallHierarchy`, then `incomingCalls`/`outgoingCalls`, and recurses to a set depth. — [actionbook rust-call-graph SKILL.md](https://raw.githubusercontent.com/actionbook/rust-skills/HEAD/skills/rust-call-graph/SKILL.md)
- The `gid-core` Rust crate uses tsserver, rust-analyzer and pyright over stdio to confirm or remove call edges that a syntax pass found. — [gid-core lsp_client.rs](https://docs.rs/gid-core/0.3.2/src/gid_core/lsp_client.rs.html)

### Inferences
- A whole-repo call graph via LSP costs: 1 `documentSymbol` per file, then 1 `prepareCallHierarchy` + 1 `outgoingCalls` per function. For 10k functions that is about 20k JSON-RPC round trips after the server finished its own index. This is acceptable for a background job, but slow for an interactive "extract now" action. A depth-limited query from one root (incoming or outgoing, depth 2 to 3) is the efficient use.
- The `fromRanges` field gives call sites, so arrows can carry a count or a source link.
- A type hierarchy via LSP is cheap per type, but the full-repo hierarchy needs one `prepareTypeHierarchy` per class (positions from `documentSymbol`).
- For a JVM CLI, Eclipse LSP4J is the usual Java LSP client/server library (not verified in this session). The main setup cost is not the client. It is the server: each server needs its own install, the project build import (sbt/Mill/Gradle/Maven via BSP for Metals, Gradle/Maven for jdtls and kotlin-lsp, `go.mod` for gopls, Cargo for rust-analyzer), and a warm-up index.
- LSP gives a uniform API over many languages, so one extractor can serve many languages. Precision equals the server precision (compiler-grade for Metals, jdtls, gopls, rust-analyzer, tsserver).
- Dynamic dispatch: LSP outgoing calls normally show the static target (the declared method), not all overrides. A diagram needs a separate type hierarchy pass to expand virtual calls (this is the CHA step; see the call graph algorithms section).

### Gaps
- No published benchmark found for whole-repo extraction time via LSP (any server).
- Not confirmed: clangd standard 3.17 type hierarchy support; rust-analyzer type hierarchy (no feature entry found, no issue found); pyright/basedpyright type hierarchy; kotlin-lsp type hierarchy, workspace/symbol and references.
- The gopls call hierarchy claim rests on a page that was not fetched in this session.
- No source found for whether tsserver in TypeScript 7 (native, Go) keeps call hierarchy.

## Index formats: SCIP and LSIF. What does a SCIP index contain, can it give a type hierarchy and a call graph, and what is the status of the indexers in 2026?

### Takeaway
SCIP is a protobuf index of symbols, occurrences and relationships. It gives a type hierarchy almost directly (`Relationship.is_implementation`), and package dependencies via symbol strings. A call graph needs a computation: map each reference occurrence to the definition whose `enclosing_range` contains it. SCIP governance left Sourcegraph in March 2026 (new org `scip-code`, Apache-2.0). Important for this project: scip-java v0.13.0 dropped Scala indexing.

### Cited Findings
**Schema (`scip.proto`)**
- `Index` = `metadata` + `documents` + `external_symbols`. `Document` = `relative_path`, `language`, `occurrences`, `symbols`, optional `text`, `position_encoding`. — [scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)
- `Occurrence` = range (`single_line_range` / `multi_line_range`), `symbol`, `symbol_roles` bitset, `syntax_kind`, `typed_enclosing_range` (old `enclosing_range`), `override_documentation`, `diagnostics`. — [scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)
- `enclosing_range`: "Half-open source range of the nearest non-trivial enclosing AST node. This range must enclose the occurrence range." Listed use: "Call hierarchies: to determine what symbols are referenced from the body". — [scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)
- `SymbolRole` bits: Definition 0x1, Import 0x2, WriteAccess 0x4, ReadAccess 0x8, Generated 0x10, Test 0x20, ForwardDefinition 0x40. — [scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)
- `SymbolInformation` = `documentation`, `display_name`, `relationships` ("Relationships to other symbols (e.g., implements, type definition)"), `kind`, `signature_documentation`, `enclosing_symbol`. `Relationship` = `is_reference`, `is_implementation`, `is_type_definition`, `is_definition`; it is common for both `is_implementation` and `is_reference` to be true. — [scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)
- Rust bindings exist as the `scip` crate on crates.io. — [scip crate 0.6.1](https://docs.rs/crate/scip/0.6.1/source/README.md)
- Sourcegraph presented SCIP as "a better code indexing format than LSIF". — [Announcing SCIP](https://sourcegraph.com/blog/announcing-scip). scip-java v0.12.0 removed LSIF output ("Remove LSIF format support"). — [scip-java releases](https://github.com/scip-code/scip-java/releases)

**Governance and licensing**
- Sourcegraph made its main code-search repository private in August 2024 (DevClass 2024-08-21; Wikipedia says 2024-08-22). The public snapshot repo was archived 2024-09-30. — [DevClass](https://devclass.com/2024/08/21/sourcegraph-makes-core-repository-private-co-founder-complains-open-source-means-extra-work-and-risk/); [Wikipedia: Sourcegraph](https://en.wikipedia.org/wiki/Sourcegraph); [sourcegraph-public-snapshot](https://github.com/sourcegraph/sourcegraph-public-snapshot)
- 2026-03-25: "The future of SCIP" moves SCIP "from a Sourcegraph-owned project to an independent one with an open governance structure", with SCIP Enhancement Proposals and a Core Steering Committee: Catherine Gasnier (Meta), Jamy Timmermans (Uber), Michal Kielbowicz (Sourcegraph). "Sourcegraph remains a deeply committed and active member of the community." — [The future of SCIP](https://sourcegraph.com/blog/the-future-of-scip)
- `github.com/scip-code/scip` is Apache-2.0 and lists indexers: scip-java (Java, Scala, Kotlin), scip-typescript, rust-analyzer, scip-clang, scip-ruby, scip-python, scip-dotnet, scip-dart (Workiva), scip-php (davidrjenni), debian-lsp. — [scip-code/scip](https://github.com/scip-code/scip)

**Indexer status (late 2026)**
- **scip-java**: v0.13.0 (02 Jul; year not shown on the page) moved to the scip-code org (Maven group `org.scip-code`, Docker `ghcr.io/scip-code/scip-java`), "drops support for indexing Scala code", drops Java 8/11 (Java 17+ needed), drops Gradle < 8 and Zinc, and emits SCIP shards directly from plugins (no SemanticDB step). v0.12.0 (24 Mar) dropped Scala 2.11/2.12, sbt 0.x, and LSIF. v0.14.0 (04 Nov) added a new Kotlin indexer on the Kotlin Analysis API; v0.14.2 is 12 Nov. — [scip-java releases](https://github.com/scip-code/scip-java/releases). Current README: "Java and Kotlin indexer for SCIP"; getting-started tables list Java (Gradle, Maven) and Kotlin (Gradle), build tools Maven, Gradle, Bazel. — [scip-java getting-started.md](https://raw.githubusercontent.com/sourcegraph/scip-java/main/docs/getting-started.md); [scip-code/scip-java](https://github.com/scip-code/scip-java)
  - Conflict: the scip-code/scip README still lists scip-java as "Java, Scala, Kotlin" — [scip-code/scip](https://github.com/scip-code/scip); older scip-java docs and sbt-sourcegraph list Scala 2/3 via sbt — [sbt-sourcegraph](https://github.com/sourcegraph/sbt-sourcegraph). The release notes are the most recent source.
- **scip-typescript**: Apache-2.0, not archived, Node v22 and v24, Svelte indexing, npm/pnpm workspace flags. — [scip-typescript](https://github.com/sourcegraph/scip-typescript)
- **scip-python**: "Sourcegraph fork of pyright focused on generating SCIP for python projects", not archived, tracks upstream pyright (`pyright-last-sync` file), `npm install -g @sourcegraph/scip-python`, needs Node 16+ and Python 3.10+. — [scip-python](https://github.com/sourcegraph/scip-python)
- Package registries list Apache-2.0 for scip-typescript and scip-go and MIT for scip-python (secondary). — [ecosyste.ms scip-typescript](https://awesome.ecosyste.ms/projects/github.com%2Fsourcegraph%2Fscip-typescript); [scip-python npm codemeta](https://packages.ecosyste.ms/api/v1/registries/npmjs.org/packages/@sourcegraph%2Fscip-python/codemeta)
- Glean imports SCIP or LSIF for Rust (rust-analyzer), Go, TypeScript, Java, Python and .NET. — [Glean GitHub](https://github.com/facebookincubator/Glean)

### Inferences
- **Type hierarchy from SCIP**: for each class symbol, `SymbolInformation.relationships` with `is_implementation = true` names a supertype. This works for Java/Kotlin/TS/Python/Go/Rust indexers if they fill relationships (method overrides use the same flag, so filter by `kind` or symbol descriptor suffix: `#` = type, `().` = method).
- **Package/module graph from SCIP**: a SCIP symbol string contains scheme, package manager, package name and version, then descriptors. Group the reference occurrences by the package (and namespace descriptors) of the referenced symbol, against the package of the file. This gives a precise package dependency graph with no extra analysis.
- **Call graph from SCIP**: for each occurrence without the Definition role whose symbol is a method, find the innermost Definition occurrence whose `enclosing_range` contains it. That definition is the caller. If an indexer does not fill `enclosing_range`, the definition occurrence covers only the name, so a syntax pass (tree-sitter) must supply body ranges. Virtual calls point to the declared method; expand with the hierarchy (CHA).
- **JVM integration**: SCIP is one protobuf file. A Scala CLI can generate classes from `scip.proto` (ScalaPB or protoc-java) and stream it. This is the simplest multi-language precise input, but each language needs its own indexer binary (Node for TS/Python, JVM for Java/Kotlin, Go binary, rust-analyzer).
- For Scala projects, SCIP via scip-java is now a dead end. Use SemanticDB directly (next section).

### Gaps
- Not found: which indexers fill `enclosing_range` today. This decides whether SCIP alone gives a call graph.
- Not found: scip-go, scip-clang, scip-ruby, scip-dotnet activity in 2026, and whether any moved to the scip-code org besides scip-java.
- The year of the scip-java v0.12/v0.13/v0.14 releases is not on the page (the org move follows the 2026-03-25 post, so 2026 is likely).

## Scala-specific: SemanticDB, TASTy / tasty-query, compiler plugins, scalameta. What is the simplest and most precise way to get the type hierarchy and calls for a Scala 3 project (sbt or Mill)? How does Metals use SemanticDB?

### Takeaway
SemanticDB is the simplest precise source for Scala 3. One build setting writes `.semanticdb` files with symbols, `ClassSignature.parents` (type hierarchy), `overridden_symbols`, and every resolved reference. It has no enclosing range per occurrence, so calls need a small extra step (a parse for definition body ranges). tasty-query reads the typed trees in `.tasty` files with no build integration beyond the compiled classpath, and gives exact calls from method bodies, but it is a larger API to learn.

### Cited Findings
**SemanticDB**
- `TextDocument` has `schema`, `uri`, `text`, `md5`, `language`, `symbols`, `occurrences`, `diagnostics`, `synthetics`, and optional `build_target`. — [SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)
- `SymbolInformation` has `symbol`, `language`, `kind`, `properties`, `display_name`, `signature`, `annotations`, `access`, `overridden_symbols` ("list of symbols that this symbol overrides"), `documentation`. `ClassSignature` has `type_parameters`, `parents`, `self`, `declarations`. — [SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)
- `SymbolOccurrence` has only `range`, `symbol`, `role` (`DEFINITION` or `REFERENCE`). No enclosing range. A global symbol's owner (innermost enclosing definition) is in the symbol string. — [SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)
- For classfiles, "metacp leaves it empty: a classfile does not record what a member overrides" (about `overridden_symbols`). — [SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)
- Scala 3 additions: `ExtendedMethodSignature` for methods with more than one clause group (for example extension methods); `MatchType`, `LambdaType`; properties `GIVEN`, `ENUM`, `EXTENSION`, `INLINE`, `OPAQUE`, `TRANSPARENT`. — [SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)
- Files go to `META-INF/semanticdb/**/*.semanticdb` (default: the compiler output directory). Read them with `metap` (`-compact`, `-detailed`, `-proto`) or the `semanticdb-shared` ScalaPB bindings (`scala.meta.internal.semanticdb`); "There are no compatibility guarantees for Scala bindings to the SemanticDB schema." — [SemanticDB guide](https://scalameta.org/docs/semanticdb/guide.html)
- sbt: `semanticdbEnabled := true` (Scalafix docs). `semanticdbVersion` is needed only for Scala 2. — [Scalafix installation](https://scalacenter.github.io/scalafix/docs/users/installation). A Scala 3.8 build log shows sbt passing `-Xsemanticdb` and `-semanticdb-target` to the compiler. — [Scala 3 community build log](https://scala3.westeurope.cloudapp.azure.com/dashboard/projects/hamnis/dataclass-scalafix/builds/3.8.0%3A2026-01-13/logs)

**Metals and SemanticDB**
- Metals uses SemanticDB for references and rename (providers get a `Semanticdbs` instance). It reads files that the build server writes, or makes them on demand (`InteractiveSemanticdbs`). Dependencies and non-compiling code use Mtags-made SemanticDB. — [Metals architecture.md (contributor fork)](https://github.com/kasiaMarek/metals/blob/main/architecture.md)
- Metals indexes during batch compilation in the build tool, like Index-While-Building in Xcode / sourcekit-lsp. — [Metals project goals](https://scalameta.org/metals/docs/contributors/project-goals)

**TASTy and tasty-query**
- tasty-query is a "compiler-independent library to semantically analyze TASTy". It scans a classpath and maps definitions from Java, Scala 2 and Scala 3. API: find classes/methods/fields/type definitions, resolve references, type equivalence and subtyping, follow overriding, list direct children of sealed classes, and (for Scala 3) full Trees. Runs on JVM and Scala.js. Apache-2.0. Used by TASTy-MiMa. — [tasty-query](https://github.com/scalacenter/tasty-query)

**scip-java and Scala**
- scip-java v0.13.0 "drops support for indexing Scala code". — [scip-java releases](https://github.com/scip-code/scip-java/releases)

### Inferences
- **Type hierarchy (Scala 3, simplest)**: enable `semanticdbEnabled := true` (sbt) or the equivalent `-Xsemanticdb` option in Mill `scalacOptions`, compile, then read all `.semanticdb` files. For each `SymbolInformation` with `ClassSignature`, emit an arrow to each `parents` type symbol. Traits, mixins and self-types are all in the data (`self`). Cost: one compile; no server. Graph Explorer already builds with sbt, so this is near zero setup for the team's own code.
- **Call graph from SemanticDB**: each occurrence of a method symbol with role REFERENCE is a call or a method reference. The caller is not recorded. Find it by one of: (a) parse the file with scalameta (the `text` field or the source) and map each occurrence range to the innermost `Defn` range; (b) use the symbol owner chain of local definitions near the occurrence. Option (a) is simple and exact for source positions. `synthetics` add implicit/given calls and inferred `apply` calls that are not in source.
- **Call graph from tasty-query**: walk `DefDef` bodies and collect `Apply`/`Select`/`Ident` trees that refer to method symbols. This gives exact static targets (including inline methods before inlining, since TASTy stores pre-inline trees — not verified in this session). It needs only the compiled classpath (`target/.../classes` + dependency JARs), so it does not couple to sbt or Mill. Follow-overriding support allows a CHA expansion.
- **A Scala 3 compiler plugin** gives the most control (run after `typer` or `pickler`) but couples the extractor to the compiler version and to the build. It is not simpler than SemanticDB or tasty-query.
- **Metals via LSP/MCP** is the zero-code option for focused queries (call hierarchy, type hierarchy with JAR dependencies), but it needs a running Metals with BSP import.
- Ranking for Scala 3: type hierarchy = SemanticDB (simplest) ≈ tasty-query (equal precision); calls = tasty-query (most precise, no parse step) > SemanticDB + scalameta parse (simple, precise) > Metals call hierarchy (precise, slow for whole repo) > JVM bytecode (loses inline calls and lambdas structure).

### Gaps
- No official Scala 3 compiler page fetched for `-Xsemanticdb` and `-semanticdb-target` (only a build log and the Scalafix docs).
- No tasty-query version number or release date found.
- Not verified: whether the Scala 3 SemanticDB producer fills `overridden_symbols` and `synthetics` fully.
- Not found: how Metals implements call hierarchy internally (SemanticDB versus presentation compiler).
- Mill-specific SemanticDB setup was not checked.

## Large-scale code knowledge systems: Glean, Kythe, CodeQL, Joern, Sourcetrail, SciTools Understand. Which expose call graphs and type hierarchies, and at what setup cost?

### Takeaway
These systems give call graphs and type hierarchies, but they have high setup costs (Glean, Kythe), restrictive licenses (CodeQL), or are archived (Sourcetrail) or commercial (Understand). Joern is the most practical of them for a JVM CLI: it is written in Scala, has a CPG with CALL and INHERITS_FROM edges for about 12 languages, and exports DOT/GraphML. Its precision varies by language frontend.

### Cited Findings
- **Glean (Meta)**: stores and queries "facts" about code; RocksDB backend; Angle query language, "similarities to Datalog", supports only non-recursive queries; `codemarkup.angle` derives language-neutral abstractions; example query "Who inherits from this class?". — [Glean introduction](https://glean.software/docs/introduction/). BSD license. Full indexers: C/C++, Hack, Haskell, JavaScript/Flow, Python; via SCIP/LSIF: Rust, Go, TypeScript, Java, Python, .NET. Demo: `docker run -ti -p8888:8888 ghcr.io/facebookincubator/glean/demo`. — [Glean GitHub](https://github.com/facebookincubator/Glean)
- **Kythe (Google)**: Apache-2.0; indexers for C++, Go, Java; extractors for javac, Maven, cmake, Go, Bazel; Bazel-built. — [kythe/kythe](https://github.com/kythe/kythe). "The entirety of the Google team working on Kythe was laid off in April 2024." — [Wikipedia: Google Kythe](https://www.wikipedia.org/wiki/Google_Kythe). Commits continued in 2025 (for example a merge on 2025-05-27). — [Chromium mirror of Kythe](https://chromium.googlesource.com/external/github.com/kythe/kythe/+/refs/heads/upstream/aysinha-kcd)
- **CodeQL (GitHub)**: CLI license allows academic research, demos, and analysis of code under an OSI-approved license. It prohibits use on non-open-source code (for example private repos) and CI/CD database generation outside GitHub.com-hosted open source, unless under a paid GitHub Advanced Security license. No redistribution, no hosted service. — [CodeQL CLI license](https://github.com/github/codeql-cli-binaries/blob/main/LICENSE.md)
- **Joern**: code property graphs for source, bytecode and binaries; Scala-based query DSL; frontends for C/C++, Java, JavaScript, Python, x86/x64, JVM bytecode, Kotlin, PHP, Go, Ruby, Swift, C# (C/C++ and Java "Very High" maturity; Ruby and C# "Medium-Low"). — [Joern docs](https://docs.joern.io/)
- Joern CPG schema: `CALL` edge links a call site to the method it invokes, created on load from `METHOD_FULL_NAME`; `INHERITS_FROM` edge from a `TYPE_DECL` to a `TYPE`, made from `INHERITS_FROM_TYPE_FULL_NAME`; also `NAMESPACE_BLOCK`, `BINDING`/`BINDS`/`REF` for dispatch. — [CPG specification](https://cpg.joern.io/)
- `joern-parse /src` then `joern-export --repr {ast,cfg,cdg,ddg,pdg,cpg14,all} --format {dot,neo4jcsv,graphml,graphson}`. The export page lists no call-graph or type-hierarchy representation. — [Joern export docs](https://docs.joern.io/export/)
- **Sourcetrail**: discontinued September 2021; GitHub repo archived 2021-12-14. Forks: petermost/Sourcetrail ("kept at least buildable") and Quarkslab NumbatUI ("in active development and unstable"). — [CoatiSoftware/Sourcetrail](https://github.com/coatisoftware/sourcetrail); [petermost/Sourcetrail](https://github.com/petermost/Sourcetrail); [NumbatUI](https://quarkslab.github.io/NumbatUI/)
- **SciTools Understand** (commercial): Calls / Called By graphs for Ada, Assembly, Basic, C#, C++, Fortran, Java, Jovial, Pascal, Python, Rust, VHDL, Web; export PNG/SVG/DOT; Python API for entities, references and dependencies; `und` CLI. In C-family code, Call excludes calls through pointers. — [Understand Calls and Called By](https://docs.scitools.com/graphs/Calls_and_Called_By.html); [SciTools features](https://scitools.com/features); [Understand Python API graphs](https://docs.scitools.com/python/graph.html); [Understand dependencies](https://docs.scitools.com/help/dependencies/what-are-dependencies.html)

### Inferences
- Joern can run inside a Scala 3 JVM process in principle (it is a Scala project), which avoids a subprocess. The call graph is `cpg.method` to `callee` via CALL edges; the type hierarchy is `TYPE_DECL` to `INHERITS_FROM`. A custom export to Graph Explorer's model is a short traversal. Cost: heavy dependency tree and memory; frontend precision differs by language (dynamic languages resolve fewer calls).
- Glean and Kythe need a server, a schema, and a build integration (Kythe needs build extractors; Glean needs indexers or SCIP import). They fit an organization-scale index, not a "simple and efficient extractor" for a CLI.
- CodeQL is not usable on a user's private code without a paid license, so it is not a fit for a general tool.
- Sourcetrail's indexers (C/C++, Java, Python) are archived; forks are not a stable base.

### Gaps
- Joern license not confirmed in the fetched pages.
- Joern performance on a large repo (time and memory) not found.
- Kythe official status in 2026 (release cadence, archive plans) not found.
- Glean build-from-source requirements not found (only the Docker demo).

## Language-native compiler APIs for precise call graphs, and call graph algorithms (CHA, RTA, VTA, points-to)

### Takeaway
Each language has a native API that gives a better call graph than LSP for whole-program use: Go has the most complete ready-made set (`x/tools/go/callgraph` with static, CHA, RTA, VTA, plus the `callgraph` command). Java has WALA, Soot/SootUp, OPAL and Doop, which disagree on edges. TypeScript 7 (Go native) shipped without a programmatic API, so TS tools stay on the 6.0 API for now. Python is the weakest (PyCG was archived in 2023 and restarted in 2026). JVM bytecode is language-neutral for Java/Scala/Kotlin but loses source structure.

### Cited Findings
**Algorithm definitions**
- "A SOUND call graph is one that overapproximates the dynamic calling behaviors of the program in all possible executions. One call graph is more PRECISE than another if it is a smaller overapproximation of the dynamic behavior." All Go call graphs have a synthetic root that calls `main()` and `init()`. — [go/callgraph](https://pkg.go.dev/golang.org/x/tools/go/callgraph)
- `static`: "only static call edges". `cha`: Class Hierarchy Analysis. `rta`: Rapid Type Analysis, "a fast algorithm for call graph construction and discovery of reachable code". `vta`: Variable Type Analysis, after "Practical Virtual Method Call Resolution for Java". — [go/callgraph](https://pkg.go.dev/golang.org/x/tools/go/callgraph)
- RTA "uses dynamic programming to tabulate the cross-product of the set of known 'address-taken' functions with the set of known dynamic calls", iterates to a fixed point, treats reflection conservatively (all exported methods of runtime types), and "does not include edges for calls made via reflection". It cites "Fast static analysis of C++ virtual function calls". — [go/callgraph/rta](https://pkg.go.dev/golang.org/x/tools/go/callgraph/rta)
- VTA "overapproximates the set of types (and function literals) a variable can take during runtime" with a type propagation graph; it refines an initial call graph (CHA if none is given); the result "is then sound, modulo use of reflection and unsafe, if the initial call graph is sound"; "experimental phase". — [go/callgraph/vta](https://pkg.go.dev/golang.org/x/tools/go/callgraph/vta)
- Go pointer analysis (`go/pointer`, Andersen-style) was moved to its own module, tagged, and deleted from x/tools; "no more fixes". cmd/callgraph lost `-algo=pta` (commit "cmd/{guru,callgraph}: stop using go/pointer", x/tools v0.9.2, 2023). — [golang/go #59676](https://golang.org/issue/59676); [x/tools v0.9.2](https://go.googlesource.com/tools/+/refs/tags/v0.9.2)
- `golang.org/x/tools/cmd/callgraph`: "a tool for reporting the call graph of a Go program", BSD-3-Clause. — [cmd/callgraph](https://pkg.go.dev/golang.org/x/tools/cmd/callgraph)

**Java / JVM**
- Judge (ISSTA 2019) profiled unsoundness sources in Soot, WALA, Doop and OPAL call graphs. — [Judge, ISSTA 2019](https://conf.researchr.org/details/issta-2019/issta-2019-Technical-Papers/24/Judge-Identifying-Understanding-and-Evaluating-Sources-of-Unsoundness-in-Call-Grap)
- A six-tool comparison found "significantly varying call graphs"; Soot found 404 invocations where WALA found 249 in one run. — [Systematic Comparison of Six Java Call Graph Tools](https://www.academia.edu/95227613/Systematic_Comparison_of_Six_Open_source_Java_Call_Graph_Construction_Tools)
- Reif et al. (2018): WALA had better Java 8 and reflection support than Soot. — [Systematic evaluation of the unsoundness of call graph algorithms for Java](https://www.slideshare.net/slideshow/systematic-evaluation-of-the-unsoundness-of-call-graph-algorithms-for-java/106742797)
- 2026 preprint on Soot, SootUp, WALA, Doop: the frameworks use "incompatible notions of call-graph ground truth"; Soot's CHA did not resolve a lambda target, WALA's RTA did. — [arXiv 2604.00885](https://arxiv.org/abs/2604.00885)
- `jdeps` (JDK) analyses `.class` files, directories and JARs at package level (`-verbose:package`) or class level (`-verbose:class`); module deps via `--list-deps` / `--print-module-deps`; `--dot-output <dir>` writes one `.dot` per archive and a `summary.dot`. — [jdeps (JDK 21)](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jdeps.html)

**TypeScript**
- TypeScript 7.0 (native Go port) GA on 2026-07-08, 8x to 12x faster full builds. "TypeScript 7.0 does not ship with an API"; a new, different API is expected in 7.1. `@typescript/typescript6` re-exports the 6.0 API for tools. — [Announcing TypeScript 7.0](https://devblogs.microsoft.com/typescript/announcing-typescript-7-0/); [Visual Studio Magazine](https://visualstudiomagazine.com/articles/2026/07/08/typescript-7-arrives-to-rock-vs-code-with-go-powered-speed.aspx)

**Python**
- PyCG: "The repository was archived in November 2023; development restarted in 2026 with a redesigned analysis for Python 3.12 and later." Fully static ("never imports or runs the code"); JSON output (modules, exports, outside names, call sites); not sound (merged attributes/parameters add edges; `eval`/`exec` drop edges); micro-benchmark precision 0.953, recall 0.951; PyPI `pycg` is still the 2021 version. — [PyCG](https://github.com/vitsalis/PyCG)

**Rust**
- MIR-based call graph tools: RAPx (`cargo rapx -callgraph`), MIRAI (`--call_graph_config`), Charon (stable MIR-derived representation, a base for other tools). — [RAPx book](https://artisan-lab.github.io/RAPx-Book/5.3-control.html); [MIRAI](https://github.com/endorlabs/MIRAI); [mirage-analyzer](https://docs.rs/crate/mirage-analyzer/latest/source/MANUAL.md)
- A Rust forum note: full static resolution of calls, "especially through virtual dispatch", is hard. — [Rust users forum](https://users.rust-lang.org/t/resolving-function-calls-from-mir-terminators/72645)

### Inferences
- **Algorithm trade-off** (from the definitions above): static (direct calls only; fast; misses every virtual call) < CHA (every override of the declared method in the whole hierarchy; fast; many false edges) < RTA (only overrides of classes that are instantiated somewhere reachable; fast; fewer false edges) < VTA (types that flow to the receiver variable; slower; fewer false edges) < points-to / Andersen (heap-object flow; slowest; most precise). For a diagram, CHA or RTA is enough. Too many false edges hurt a diagram more than a few missed edges.
- **Go**: the best ready-made option. `callgraph -algo=vta` (or rta/cha/static) prints edges; the output template is configurable (check `callgraph -help`). It needs a Go toolchain and a building module.
- **Java**: for module/package architecture, `jdeps` is the simplest (bundled in the JDK, works on any JVM bytecode, DOT output). For call graphs, a direct ASM/classfile scan of `invoke*` instructions plus CHA over the class hierarchy is a few hundred lines in Scala and has no framework dependency. WALA/SootUp/OPAL add RTA/points-to but are large.
- **JVM bytecode as a neutral source for Scala/Kotlin/Java** (general knowledge, not verified in this session): pros are one parser for three languages, exact resolved targets, and no build coupling (only `classes/` + JARs). Cons are lambdas via `invokedynamic` (the edge goes to a synthetic `lambda$` method, not to the caller's code), Scala 3 and Kotlin `inline` calls disappear (the body is copied), synthetic bridge methods, Scala trait forwarders and `$init$`, default-argument getters (`foo$default$1`), companion `MODULE$` access, and name mangling (`$u002E`). The result needs heavy filtering to look like source. For Scala, TASTy (tasty-query) avoids these problems.
- **TypeScript**: until TS 7.1 ships its API, a TS call graph extractor uses the 6.0 compiler API (Node) or scip-typescript. Both need Node in the toolchain.
- **Python**: no sound and precise tool. pyright call hierarchy (via LSP) or scip-python are the precise options for name resolution; PyCG 2026 is promising but has no new PyPI release.

### Gaps
- No source found on status of Jarvis and Scalpel (Python call graph tools).
- No current release or maintenance data fetched for WALA, SootUp, OPAL.
- No primary source fetched for JVM `invokedynamic` / Scala `inline` effects on bytecode call graphs.
- No benchmark comparing CHA/RTA/VTA run times on a real Go repo.

## Module / package dependency extraction from build tools

### Takeaway
Build tools give module and library dependency graphs with no source analysis, often in DOT or JSON already. This is the simplest source for architecture diagrams: sbt `dependencyTree graph`, Mill `visualize`, Maven `dependency:tree -DoutputType=dot|json`, `cargo metadata`, `go list -deps -json`, `jdeps --dot-output`, dependency-cruiser (JS/TS), import-linter / grimp (Python).

### Cited Findings
- **sbt 2**: `dependencyTree` "displays the dependency graph of your project in various formats"; subcommands `list`, `graph`, `html`, `html-graph`, `json`, `xml`, `stats`; example `Compile/dependencyTree graph --out dependencies.dot`; setting `dependencyDotNodeColors`. Vendored from sbt-dependency-graph in sbt 1.4.0 (`DependencyTreePlugin`). — [sbt 2 dependencyTree](https://www.scala-sbt.org/2.x/docs/en/reference/sbt-dependency-tree.html); [zh-cn page](https://www.scala-sbt.org/2.x/docs/zh-cn/reference/sbt-dependency-tree.html). In sbt 1.4+, `dependencyDot` is built in. — [GitLab issue 390287](https://gitlab.com/gitlab-org/gitlab/-/issues/390287)
- **Mill**: `mill visualize` renders a subset of the build graph as `.svg`/`.png` and writes `.txt`, `.dot`, `.json`; `visualizePlan` covers the whole plan; `moduleDeps` is a build setting, not a command; `show` gives JSON. — [Mill built-in commands](https://mill-build.org/mill/cli/builtin-commands.html)
- **Maven**: `dependency:tree` `outputType` = `text` (default), `dot`, `graphml`, `tgf`, `json` (since 3.7.0); for example `mvn dependency:tree -DoutputType=json -DoutputFile=target/tree.json`. — [maven-dependency-plugin tree](https://maven.apache.org/plugins/maven-dependency-plugin/tree-mojo.html)
- **Cargo**: `cargo metadata --format-version=1` gives `packages`, `workspace_members`, and `resolve.nodes[]` with `id`, `dependencies`, `deps[]` (`name`, `pkg`, `dep_kinds` with `kind` dev/build/normal and `target`), `features`; `--no-deps` gives only workspace members; `--filter-platform`. — [cargo metadata](https://doc.rust-lang.org/cargo/commands/cargo-metadata.html)
- **Go**: `go list -json -deps` prints `ImportPath`, `Imports` ("import paths used by this package"), `Deps` ("all (recursively) imported dependencies"), `Module`, and marks non-named deps with `DepOnly`. — [go list](https://pkg.go.dev/cmd/go#hdr-List_packages_or_modules)
- **JVM bytecode**: `jdeps --dot-output` (see previous section). — [jdeps](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jdeps.html)
- **JS/TS**: dependency-cruiser validates and visualizes module dependencies for JavaScript, TypeScript, LiveScript, CoffeeScript (ES6, CommonJS, AMD; .jsx/.tsx/.vue/.svelte); output dot, mermaid, json, csv, html, text; MIT. — [dependency-cruiser](https://github.com/sverweij/dependency-cruiser)
- **Python**: `import-linter drawgraph mypackage | dot -Tpng` writes DOT; `import-linter explore` opens a browser UI. It builds on grimp: `grimp.build_graph('mypackage')` gives an `ImportGraph` (options `include_external_packages`, `exclude_type_checking_imports`). — [import-linter UI docs](https://import-linter.readthedocs.io/en/latest/ui/); [grimp usage](https://github.com/seddonym/grimp/blob/master/docs/usage.rst)

### Inferences
- These are the cheapest extractors for "architecture" diagrams. Most already emit DOT, which Graph Explorer reads, so the extractor can be "run tool, import DOT" or "run tool, map JSON". JSON is better for groups (for example cargo workspace members as a group, Maven groupId as a group).
- Two different graphs exist: library dependencies (sbt `dependencyTree`, Maven tree, `cargo metadata` resolve) and in-repo module/package dependencies (Mill `visualize`, `go list` `Imports`, `jdeps -verbose:package`, dependency-cruiser, import-linter). For a codebase architecture diagram, the second kind matters more.
- For sbt inter-project deps, reading `dependsOn` via `projectDependencies` or `inspect` is an option (not verified in this session). Package-level deps inside one sbt project come better from SemanticDB or `jdeps` on `target/classes`.
- These sources are as precise as the build or import resolution: exact for declared deps, but blind to calls and types.

### Gaps
- Gradle (`gradle dependencies`, project-report plugin, JSON options) not researched.
- pydeps not covered by the found sources.
- npm/pnpm workspace graph commands (`pnpm list --json`, `npm query`) not researched.
- Not verified: whether sbt `dependencyTree` shows inter-project (`dependsOn`) edges, and whether Maven `dependency:tree` shows reactor inter-module edges.

## Ranking by simplicity and precision for each output (module/package graph, type hierarchy, call graph)

### Takeaway
Use the build tool for module graphs, compiler semantic data (SemanticDB for Scala, SCIP for other languages) for type hierarchies, and a per-language analysis for call graphs. Use LSP for focused queries from a root. For the team's own Scala 3 code, SemanticDB + tasty-query covers all three outputs with no server and with only one build setting.

### Cited Findings
- SCIP has `is_implementation` relationships and `enclosing_range` for call hierarchies. — [scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)
- SemanticDB has `ClassSignature.parents` and occurrences without enclosing ranges. — [SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)
- tasty-query exposes full Scala 3 trees and overriding relationships. — [tasty-query](https://github.com/scalacenter/tasty-query)
- LSP call hierarchy since 3.16, type hierarchy since 3.17. — [LSP 3.17 spec](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)
- Go `callgraph` offers static/CHA/RTA/VTA. — [go/callgraph](https://pkg.go.dev/golang.org/x/tools/go/callgraph)
- scip-java no longer indexes Scala (v0.13.0). — [scip-java releases](https://github.com/scip-code/scip-java/releases)

### Inferences
**1. Module / package dependency graph** (simplicity first, then precision)
1. Build-tool output: sbt `dependencyTree graph`/`json`, Mill `visualize` (`.dot`/`.json`), Maven `dependency:tree -DoutputType=json`, `cargo metadata`, `go list -deps -json`. Simplest; exact for declared deps; no code analysis.
2. Import-level tools: `jdeps --dot-output` (any JVM language, bytecode), dependency-cruiser (JS/TS), import-linter/grimp (Python). Simple; exact for actual imports/references at package level.
3. SemanticDB (Scala) or SCIP (other languages): group reference occurrences by the package of the source file and the package of the target symbol. More work; exact for actual use (not only imports), and can weight arrows by reference count.
4. LSP: not a good fit (no package-level request).

**2. Type hierarchy (extends / implements / mixins)**
1. Scala 3: SemanticDB `ClassSignature.parents` (one build flag, one file read). Precise, includes mixins and self-types.
2. Java/Kotlin/TS/Python/Go/Rust: SCIP `relationships.is_implementation` (one indexer run per language). Precise if the indexer fills relationships.
3. tasty-query (Scala) / bytecode superclass + interfaces (JVM, via ASM or `javap`): no build coupling; bytecode loses Scala-specific structure (traits as interfaces, no self-types).
4. LSP `typeHierarchy/supertypes`/`subtypes` (Metals, jdtls, gopls): precise, includes library types, but one request per type and needs a running server. Best for "hierarchy of this one class".
5. Joern `INHERITS_FROM`: multi-language in one tool; precision depends on the frontend.

**3. Call graph**
1. Go: `x/tools/go/callgraph` (`callgraph -algo=rta|vta`). Ready-made, sound modulo reflection/unsafe.
2. Scala 3: tasty-query over `.tasty` trees (exact static targets; add CHA via overriding). Second choice: SemanticDB REFERENCE occurrences + scalameta parse for caller ranges.
3. JVM (Java/Kotlin): bytecode scan (ASM) + CHA, or WALA/SootUp/OPAL for RTA/points-to. Needs filtering of synthetic methods and lambdas.
4. Multi-language, precise, focused: LSP `prepareCallHierarchy` + `outgoingCalls`/`incomingCalls` with a depth limit (Metals, rust-analyzer, gopls, jdtls, tsserver, pyright, clangd 20+, kotlin-lsp). Static targets only; slow for a whole repo.
5. Multi-language, whole repo: SCIP occurrences + `enclosing_range` (if filled) or + tree-sitter body ranges; or Joern CALL edges.
6. Python: pyright call hierarchy via LSP, or PyCG (2026 restart). Lowest precision of the group.

**Integration notes for a JVM CLI (`gx`)**
- In-process on the JVM with no external toolchain: SemanticDB reader (ScalaPB bindings), tasty-query, ASM bytecode scan, `jdeps` (in the JDK), SCIP protobuf reader, Joern (heavy).
- Needs an external toolchain per language: SCIP indexers (Node, Go, Rust binaries), Go `callgraph`, LSP servers, dependency-cruiser (Node), import-linter (Python).
- Lowest setup for the team's own repo: add `semanticdbEnabled := true`, compile, read `.semanticdb` + `.tasty` from `target/`.

### Gaps
- No measured run times were found for any of these options on the same repo, so the speed ranking is qualitative.
