# Define four notations, then build their extractors

> Decisions (2026-11-29): `docs/adr/0006-a-notation-gives-each-element-a-kind.md` and `docs/plan-notations.md` record the answers to D1–D12 of the last section.

Only the type hierarchy (UML) and the string diagram (monoidal category theory) have a standard meaning for their arrows. Architecture diagrams and call graphs have only tool conventions, and these conventions conflict, so the team must write one symbol table for each notation. DOT can carry all four notations with typed ports, but Mermaid has no ports and cannot carry string diagrams. Build tools and `jdeps` give architecture arrows at low cost; compiler data gives precise hierarchies and calls; tree-sitter is a weaker fallback for all languages. For Scala 3, the TASTy files of each compile can feed three notations, but string diagrams need new code with no Scala precedent. Tests in this repository show that `gx` keeps custom attributes such as `kind`, so each notation can live in the source, as ADR 0001 requires.

## How to read this report

This report uses the terms of `CONTEXT.md`: node, arrow, group, element, extractor, renderer, and layout. It writes "cluster" and "subgraph" only for the DOT and Mermaid syntax. It calls each of the four predefined diagram types a **notation**, because the code already uses "diagram kind" for the Mermaid header badge (`MermaidSourceScan.diagramKind`). A **kind** is the role of one element in a notation, for example the `trait` node kind. A **wire** is an arrow of the string diagram notation. The **engine** is the program that places nodes automatically (`dot`, ELK), and "layout" keeps its `CONTEXT.md` meaning of hand positions.

A **view** is a selection of the elements of one notation for one question, for example the callers of one function. It is not the live view of `CONTEXT.md`. In Graph Explorer, a tag belongs to a diagram, so this report writes **style tag** for the Structurizr and LikeC4 label on one element. The word "library" keeps its `CONTEXT.md` meaning; this report calls a code library a **dependency**.

The report marks each statement as one of these:

- A sentence with a citation is a **cited fact** from the research notes.
- A paragraph that starts with **Checked** gives the result of a command that this report ran in this repository on 2026-11-29.
- A paragraph that starts with **Inference** is the analysis of this report. It is not a cited fact.
- The last main section is a **proposal**, except text with a citation or a **Checked** label.

## One symbol for one meaning: rules that all four notations share

Moody's "Physics of Notations" (2009) gives nine principles for a notation that people read quickly and correctly. A 2023 review calls it the most complete guide of its type ([Guerreiro et al.](https://arxiv.org/pdf/2304.08654)). The first principle, semiotic clarity, asks for exactly one symbol for each concept ([Guerreiro et al.](https://arxiv.org/pdf/2304.08654)). A course summary of the paper, not the paper itself, says that **shape is the primary visual variable** ([Waterloo CS846 slides](https://cs.uwaterloo.ca/~jmatlee/Teaching/CS846/Schedule/Jan30/Kevin.pdf)). The same summary says that a difference in text alone gives zero visual distance. It puts the limit at **about 6 categories for one visual variable** ([Waterloo CS846 slides](https://cs.uwaterloo.ca/~jmatlee/Teaching/CS846/Schedule/Jan30/Kevin.pdf)).

A review of 70 applications found that most designers used Moody with little critical thought ([van der Linden and Hadar](https://researchportal.northumbria.ac.uk/en/publications/a-systematic-literature-review-of-applications-of-the-physics-of-/)). Bertin's table shows that hue has no order, but size and lightness have an order ([Wikipedia: Visual variable](https://en.wikipedia.org/wiki/Visual_variable)). The Okabe-Ito palette has eight colors that people with color blindness can tell apart: `#E69F00`, `#56B4E9`, `#009E73`, `#F0E442`, `#0072B2`, `#D55E00`, `#CC79A7`, and `#000000` ([conceptviz](https://conceptviz.app/blog/okabe-ito-palette-hex-codes-complete-reference)). Paul Tol's Bright scheme is an alternative set of seven safe colors ([Paul Tol](https://sronpersonalpages.nl/~pault/)). The C4 model asks for the same color code in all diagrams ([C4 notation](https://c4model.com/diagrams/notation)).

Structurizr gives each element a style tag for its type, such as `Person` or `Container` ([Structurizr DSL](https://docs.structurizr.com/dsl/language)). Each style attaches to one style tag, and the styles cascade in their order, as in CSS ([Structurizr notation](https://docs.structurizr.com/server/diagrams/notation)). In a LikeC4 `specification` block, the user defines element kinds, relationship kinds, style tags, and a `notation` text for the legend ([LikeC4 specification](https://likec4.dev/dsl/specification/)). A LikeC4 style on one element overrides the style of its kind, and a view rule applies on top ([LikeC4 styling](https://likec4.dev/dsl/styling/)). Structurizr makes a key automatically from the styles that a view uses ([Structurizr notation](https://docs.structurizr.com/server/diagrams/notation)). C4 asks each diagram for a title with its type and scope, and for a key that explains each visual variable ([C4 notation](https://c4model.com/diagrams/notation)).

**Inference.** A notation is a symbol table plus a style sheet, as in LikeC4. It sits between the extractor and the renderer of ADR 0002, so one notation can target Graphviz and Mermaid. A hue can show a category, but only size or lightness can show a quantity, because hue has no order. A validator can check Moody's four anomalies ([Waterloo CS846 slides](https://cs.uwaterloo.ca/~jmatlee/Teaching/CS846/Schedule/Jan30/Kevin.pdf)). They are one symbol for two kinds, two symbols for one kind, a symbol with no kind, and a kind with no symbol. The legend comes from the (kind, style) pairs that a view shows, with the `notation` text of each kind, as in Structurizr and LikeC4.

**Checked.** A test file had `kind`, `class`, and `certainty` attributes on nodes and arrows, and `kind` and `algorithm` attributes on the graph. After `gx set` (gx 0.9.5+30) wrote the file again, all of these attributes were still in it. A Mermaid flowchart kept its `classDef` lines and its `:::kind_function` classes after the same command, in a new order. Graphviz also copies the DOT `class` attribute into the `class` of the SVG element ([Graphviz class](https://graphviz.org/docs/attrs/class/)). Thus a diagram can keep its notation in its source, and the source stays the only copy (ADR 0001).

## DOT can carry all four notations, but Mermaid has no ports

The DOT arrow grammar has the UML arrowheads: `onormal` is a hollow triangle, `odiamond` is a hollow diamond, and `vee` is an open arrow ([Graphviz arrow shapes](https://graphviz.org/doc/info/arrows.html)). An HTML-like label with `PORT` on a table cell gives a node named ports ([Graphviz shapes](https://graphviz.org/doc/info/shapes.html)). An arrow can then end at `node:port:compass`, for example `parse:in0:w` ([Graphviz portPos](https://graphviz.org/docs/attr-types/portPos/)). The docs prefer HTML-like labels to `shape=record`, because records have problems with ports between nodes on one rank ([Graphviz shapes](https://graphviz.org/doc/info/shapes.html)). The attributes `compound`, `lhead`, and `rank` work only in the `dot` engine ([Graphviz compound](https://graphviz.org/docs/attrs/compound/); [Graphviz rank](https://graphviz.org/docs/attrs/rank/)). With `splines=ortho`, Graphviz ignores ports, and in `dot` it also ignores arrow labels ([Graphviz splines](https://graphviz.org/docs/attrs/splines/)).

Mermaid `classDiagram` has the UML relations: `<|--` inheritance, `..|>` realization, `..>` dependency, `*--` composition, and `o--` aggregation ([Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)). A Mermaid `flowchart` has only arrow, circle, and cross heads, plus dotted and thick lines ([Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)). Mermaid has no general ports; only the beta `architecture-beta` type joins arrows to the sides `L`, `R`, `T`, and `B` ([Mermaid architecture](https://mermaid.js.org/syntax/architecture.html)). Mermaid C4 places shapes in statement order and has no legend and no style tags ([Mermaid C4](https://mermaid.js.org/syntax/c4.html)). Mermaid 12.0.0 made ELK the default engine for flowcharts and class diagrams ([Mermaid layouts](https://mermaid.js.org/config/layouts.html)). A flowchart subgraph loses its own direction when one of its nodes has an arrow to the outside ([Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)).

ELK Layered supports ports and orthogonal routes ([ELK Layered](https://eclipse.dev/elk/reference/algorithms/org-eclipse-elk-layered.html)). It also places arrows that cross group borders, when the hierarchy option is on at the top level ([ELK hierarchyHandling](https://eclipse.dev/elk/reference/options/org-eclipse-elk-hierarchyHandling.html)). Its port constraint `FIXED_ORDER` keeps the side of each port and the order of the ports on each side ([ELK PortConstraints.java](https://github.com/eclipse-elk/elk/blob/master/plugins/org.eclipse.elk.core/src/org/eclipse/elk/core/options/PortConstraints.java)). The Stately docs say that ELK treats hierarchy and ports as core features, while dagre suits a fast placement of a directed acyclic graph ([Stately graph layout](https://prod.stately.ai/docs/packages/graph/layout)). elkjs 0.12.2 came out on 2026-11-25 ([elkjs](https://github.com/kieler/elkjs)).

**Checked.** `package.json` pins `mermaid` 11.12.0 and `@viz-js/viz` 3.14.0, and that `@viz-js/viz` build reports Graphviz 13.0.1. Thus the Mermaid 12 defaults (the ELK engine and the `neo` look) do not apply in Graph Explorer now. `node_modules` contains neither `elkjs` nor `@mermaid-js/layout-elk`. Graphviz 13.0.1 gave the warning "Orthogonal edges do not currently handle edge labels" for a test file with `splines=ortho` and a port.

| Capability | DOT with the `dot` engine | Mermaid (11.12.0 in the app) | ELK Layered (not in the app) |
|---|---|---|---|
| UML hollow triangle and diamond | yes: `onormal`, `odiamond` | in `classDiagram` only | not applicable (engine only) |
| Typed ports in a fixed order | yes: HTML-like cells with `PORT` | no (`architecture-beta` has sides only) | yes: `FIXED_ORDER` |
| An arrow that ends at a group | yes: `compound=true` and `lhead` | not confirmed in the notes | yes, with `hierarchyHandling` |
| Orthogonal routes with ports | no: `ortho` ignores ports | not applicable | yes, the default route |
| One style class for each kind | `class`, copied to the SVG | `classDef` and `:::` | not applicable |

**Inference.** Use the `dot` engine for all four notations now, because the app already ships it and it handles groups well. Add ELK only when string diagrams with many ports need a better port order. Map the type hierarchy notation to Mermaid `classDiagram`, and map the architecture and call graph notations to Mermaid `flowchart` with one `classDef` for each kind. Keep the string diagram notation for DOT only.

## Architecture: C4 names the elements, but code gives only the module level

C4 defines five abstractions in a strict containment order: a person, a software system, a container, a component, and code ([C4 abstractions](https://c4model.com/abstractions)). A container is an application or a data store that must run for the system to work, not a Docker container ([C4 container](https://c4model.com/abstractions/container)). C4 does not draw a message bus as one container, because that hides which producer talks to which consumer ([C4 queues and topics](https://c4model.com/abstractions/queues-and-topics)). Instead, each queue is a container, because a queue is a data store, or the queue name goes on the arrow as "via" text ([C4 queues and topics](https://c4model.com/abstractions/queues-and-topics)). The C4 FAQ gets component diagrams from static analysis of code, container diagrams from logs or OpenTelemetry data, and deployment diagrams from infrastructure code ([C4 FAQ](https://c4model.com/diagrams/faq)).

C4 asks each element to state what it is, for example a person or a container ([C4 notation](https://c4model.com/diagrams/notation)). It also asks each container and component for a technology ([C4 notation](https://c4model.com/diagrams/notation)). Each line is one-way and has a label, and the checklist warns against vague labels such as "Uses" ([C4 checklist](https://c4model.com/diagrams/checklist)). C4 calls its blue and grey boxes a convention only ([C4 notation](https://c4model.com/diagrams/notation)). C4-PlantUML uses person `#08427B`, system `#1168BD`, container `#438DD5`, component `#85BBF0`, and grey for external elements ([C4-PlantUML](https://github.com/plantuml-stdlib/C4-PlantUML)). Simon Brown writes that a diagram with 20 or more elements quickly becomes hard to read ([Brown](https://dev.to/simonbrown/diagramming-distributed-architectures-with-the-c4-model-51cm)).

C4, Azure, and code tools do not agree on the direction of an architecture arrow. C4 leaves the choice to the author, if the label matches the direction ([C4 FAQ](https://c4model.com/diagrams/faq)). Azure tells authors to draw one-way arrows from the client that starts the interaction to the server that it depends on ([Azure Well-Architected](https://learn.microsoft.com/azure/well-architected/architect-role/design-diagrams)). Code tools draw an arrow from the importer to the imported module ([dependency-cruiser theme](https://github.com/sverweij/dependency-cruiser/blob/main/src/report/dot/default-theme.mjs)), and ArchUnit reads an arrow as permission to depend ([ArchUnit](https://www.archunit.org/userguide/html/000_Index.html)). C4 turns arrows around for publish and subscribe, to show publishers and subscribers ([C4 queues and topics](https://c4model.com/abstractions/queues-and-topics)). Azure's example of a line style that needs a legend is solid for synchronous calls and dashed for asynchronous calls ([Azure Well-Architected](https://learn.microsoft.com/azure/well-architected/architect-role/design-diagrams)).

Structurizr set 30 September 2026 as the shutdown date of its cloud service, per a secondary article ([Archyl](https://www.archyl.com/blog/structurizr-cloud-shutdown-what-to-do)). Its tools now live in one Apache-2.0 repository, `structurizr/structurizr`, with release v2026.10.26 ([structurizr/structurizr](https://github.com/structurizr/structurizr)). Its named export formats include PlantUML, Mermaid, and JSON, but not DOT ([Structurizr export](https://docs.structurizr.com/export)). The Structurizr code still has a `DOTExporter` that writes each boundary as `subgraph cluster_<id>` with `style="dashed"` and `labelloc=b` ([DOTExporter.java](https://github.com/structurizr/structurizr/blob/HEAD/structurizr-export/src/main/java/com/structurizr/export/dot/DOTExporter.java)). LikeC4 1.61.1 writes DOT and Mermaid directly with `likec4 gen dot` and `likec4 gen mermaid` ([LikeC4](https://github.com/likec4/likec4); [LikeC4 CLI](https://likec4-docs-astro.pages.dev/tooling/cli)).

Diagrams from code share clear conventions. dependency-cruiser puts modules in one group for each folder, uses `rankdir: "LR"`, colors rule errors red and warnings orange, and draws dynamic imports dashed ([dependency-cruiser theme](https://github.com/sverweij/dependency-cruiser/blob/main/src/report/dot/default-theme.mjs)). It also draws type-only imports with `onormal`, and collapsed modules as `box3d` ([dependency-cruiser theme](https://github.com/sverweij/dependency-cruiser/blob/main/src/report/dot/default-theme.mjs)). madge colors modules with circular dependencies red ([madge](https://github.com/pahen/madge)). `jdeps` writes one DOT file for each archive and a `summary.dot`, at package level or class level ([jdeps](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jdeps.html)). ArchUnit checks layer rules such as `mayOnlyBeAccessedByLayers("Controller")`, but draws nothing ([ArchUnit](https://www.archunit.org/userguide/html/000_Index.html)).

Build tools give module graphs with no code analysis. sbt 2 writes DOT with `Compile/dependencyTree graph --out dependencies.dot` ([sbt 2 dependencyTree](https://www.scala-sbt.org/2.x/docs/en/reference/sbt-dependency-tree.html)). Mill `visualize` writes `.dot` and `.json` files, and Maven `dependency:tree` writes `dot` or `json` ([Mill](https://mill-build.org/mill/cli/builtin-commands.html); [Maven](https://maven.apache.org/plugins/maven-dependency-plugin/tree-mojo.html)). `cargo metadata` and `go list -json -deps` give the same data as JSON ([cargo metadata](https://doc.rust-lang.org/cargo/commands/cargo-metadata.html); [go list](https://pkg.go.dev/cmd/go#hdr-List_packages_or_modules)). For JavaScript and Python, dependency-cruiser and import-linter write DOT for the imports between modules ([dependency-cruiser](https://github.com/sverweij/dependency-cruiser); [import-linter](https://import-linter.readthedocs.io/en/latest/ui/)).

**Inference.** The architecture notation has two levels. A person writes the system and container level, or imports it from a Structurizr JSON workspace or a LikeC4 `gen dot` file. An extractor makes the module level. Build tools show declared dependencies, but arrows between packages inside one module need `jdeps` on the compiled classes, or compiler data. The notes do not confirm whether sbt `dependencyTree` shows arrows between the projects of one build. The dependency-cruiser `onormal` arrow means "type-only import", which conflicts with the UML triangle, so do not copy that symbol.

## Type hierarchies: UML defines the arrowheads, but not the direction or sum types

UML draws a generalization as a solid line with a hollow triangle at the general type ([UML 2.x, 7.3.20](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)). A realization is a dashed line with a hollow triangle at the interface ([Wikipedia: Class diagram](https://en.wikipedia.org/wiki/Class_diagram)). A generalization set label such as `{complete, disjoint}` says that the subtypes cover the parent and share no instances ([UML 2.x, 7.3.21](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.21.html)). UML can also join many generalizations into one shared arrowhead ([UML 2.x, 7.3.20](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)). In Petre's study, 35 of 50 engineers did not use UML, and the others used it selectively ([Petre](https://2013.icse-conferences.org/content/uml-practice.html)). Fowler says that a useful sketch shows only the classes that need an explanation ([Fowler](https://martinfowler.com/bliki/UmlAsSketch.html)).

Tools put supertypes on top in two DOT forms. Scala 3 Scaladoc writes arrows from the subtype to the supertype and sets `rankDir = "BT"` ([Scaladoc ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js)). Scala 2 Scaladoc and Doxygen write the arrow from the supertype to the subtype and add `dir=back` ([DotDiagramGenerator.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/html/page/diagram/DotDiagramGenerator.scala); [Doxygen dotgraph.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotgraph.cpp)). The Typeclassopedia draws the opposite direction, from the general class to the specific class ([Typeclassopedia](https://wiki.haskell.org/Typeclassopedia)). In Mermaid, `classA <|-- classB` puts the triangle at the parent, `classA` ([Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)).

Scala 3 Scaladoc gives each node a CSS class for its kind: `class`, `object`, `trait`, `enum`, or `enumcase`. It adds the prefix "sealed" to sealed types ([DotDiagramBuilder.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/DotDiagramBuilder.scala)). Its CSS fills classes mint, traits sky blue, objects indigo, and enums and enum cases orange ([Scaladoc diagram.css](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/styles/theme/components/diagram.css)). Doxygen has a full legend page: a red border marks a node with more arrows than the graph shows, and grey marks undocumented types ([Doxygen diagrams](https://www.doxygen.nl/manual/diagrams.html)). PlantUML marks kinds with the spot letters C, I, E, and A ([PlantUML class diagram](https://plantuml.com/class-diagram)). The research found no standard for sum types; Wlaschin describes types as AND (records) and OR (choices) in F# syntax, not with boxes ([Wlaschin](https://www.slideshare.net/ScottWlaschin/domain-modeling-made-functional-devternity-2022)).

All tools limit the graph around one focus type. Doxygen stops at 50 nodes by default (`DOT_GRAPH_MAX_NODES`) ([Doxygen config](https://www.doxygen.nl/manual/config.html)). Scala 2 Scaladoc folds more than 15 supertypes or subtypes into one node with a count ([Scala 2 Settings.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/Settings.scala); [DotDiagramGenerator.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/html/page/diagram/DotDiagramGenerator.scala)). pyreverse limits the depth of ancestors and associations, and hides built-in types by default ([pyreverse](https://pylint.readthedocs.io/en/latest/additional_tools/pyreverse/configuration.html)). ELK can keep the declaration order of nodes with `considerModelOrder`, and the order of enum cases has a meaning ([ELK Layered](https://eclipse.dev/elk/reference/algorithms/org-eclipse-elk-layered.html)).

SemanticDB records the `parents` and the `self` type of each class in a `ClassSignature` ([SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)). tasty-query reads `.tasty` files, follows overrides, and lists the direct children of sealed classes ([tasty-query](https://github.com/scalacenter/tasty-query)). Metals 1.6.5 added the LSP type hierarchy, and it covers the whole project and the dependencies in JAR files ([Metals 1.6.5](https://scalameta.org/metals/blog/2026/01/21/osmium)). For other languages, a SCIP relationship with `is_implementation` names a supertype ([scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)). scip-java 0.13.0 dropped Scala, so SCIP is no longer a path for Scala ([scip-java releases](https://github.com/scip-code/scip-java/releases)). The tree-sitter `tags.scm` files capture parent names for Scala, Java, and Rust, but the Python file captures no superclass ([tree-sitter-scala tags](https://github.com/tree-sitter/tree-sitter-scala/blob/master/queries/tags.scm); [tree-sitter-python tags](https://github.com/tree-sitter/tree-sitter-python/blob/master/queries/tags.scm)).

**Checked.** This repository holds 14,261 `.tasty` files and no `.semanticdb` file. `build.sbt` sets `semanticdbVersion`, but it does not set `semanticdbEnabled`. Thus TASTy data exists after each Scala 3 compile, but SemanticDB data needs `semanticdbEnabled := true`.

**Inference.** For Scala 3, TASTy and SemanticDB give the same parent data. tasty-query probably needs the full classpath to resolve the parents that come from dependencies. Only the build tool can report that classpath, and the notes do not confirm this need. Draw only the direct parents, and show the full linearization as text, as the "Supertypes" row of Scaladoc 3 does ([MemberRenderer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/MemberRenderer.scala)). Sum types can reuse the generalization arrow, and a double border can mark a sealed parent.

## Call graphs: each arrow must state how certain its target is

The research found no standard legend for call graphs. go-callvis publishes the most complete tool legend ([go-callvis](https://github.com/ondrajz/go-callvis)). It draws static calls solid and dynamic calls dashed, and it draws internal calls black and external calls brown. It marks a goroutine call with a circle on the arrow and a deferred call with a diamond ([go-callvis](https://github.com/ondrajz/go-callvis)). Doxygen fills the root grey, marks truncated nodes with a red border, and places callees `LR` and callers `RL` ([Doxygen dotnode.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotnode.cpp); [Doxygen dotcallgraph.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotcallgraph.cpp)). pyan3 draws recursion as an arrow from a node to itself ([pyan](https://github.com/Technologicat/pyan)).

One line style has three meanings in these tools. go-callvis uses a dashed line for a dynamic call ([go-callvis](https://github.com/ondrajz/go-callvis)). pprof uses a dashed line when it removed some frames between the two ends ([pprof](https://github.com/google/pprof/blob/main/doc/README.md)). egypt uses a dotted line when a function takes the address of another function, and the real call can come later, elsewhere, or never ([egypt](https://www.gson.org/egypt/egypt.html)). Other tools mark doubt by category only: cargo-call-stack adds a pseudo-node for an unknown target, and java-callgraph adds a JVM invoke code to each arrow ([cargo-call-stack](https://github.com/japaric/cargo-call-stack); [java-callgraph](https://github.com/gousiosg/java-callgraph)).

The Go `callgraph` command offers four algorithms in order of precision: static, CHA, RTA, and VTA ([cmd/callgraph](https://github.com/golang/tools/blob/master/cmd/callgraph/main.go)). CHA uses the class hierarchy, and RTA also finds which code the program can reach ([go/callgraph](https://pkg.go.dev/golang.org/x/tools/go/callgraph); [go/callgraph/rta](https://pkg.go.dev/golang.org/x/tools/go/callgraph/rta)). For Scala, an analysis of the bytecode is very imprecise, because the compiler drops type data ([Ali et al., ECOOP 2014](https://plg.uwaterloo.ca/~olhotak/pubs/ecoop14.pdf)). Their analysis of the Scala code gave 1.5 to 18.7 times fewer call arrows than a bytecode RTA analysis ([Ali et al., ECOOP 2014](https://plg.uwaterloo.ca/~olhotak/pubs/ecoop14.pdf)). Judge found that Soot, WALA, Doop, and OPAL support very different sets of soundness features ([Judge](https://conf.researchr.org/details/issta-2019/issta-2019-Technical-Papers/24/Judge-Identifying-Understanding-and-Evaluating-Sources-of-Unsoundness-in-Call-Grap)). Sui et al. found that more precision had little effect on recall in 31 Java programs ([Sui et al.](https://2020.icse-conferences.org/details/icse-2020-papers/47/On-the-Recall-of-Static-Call-Graph-Construction-in-Practice)).

Profilers put cost on nodes and on arrows. In pprof, a thicker arrow means more cost along that path, and a red node has a large cumulative cost ([pprof](https://github.com/google/pprof/blob/main/doc/README.md)). gprof2dot hides functions below 0.5% of the total time by default ([gprof2dot](https://github.com/jrfonseca/gprof2dot)). A static graph has a weight too: the LSP `fromRanges` field lists each call site of one caller and callee pair ([LSP 3.17](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)). Flame graphs show merged call stacks, not a graph, so they are a different diagram ([Brendan Gregg](https://www.brendangregg.com/flamegraphs.html)).

Tools control the size with a focus function and a depth. code2flow has `--upstream-depth` and `--downstream-depth`, and KCachegrind shows callers to depth 2 by default ([code2flow engine.py](https://github.com/scottrogowski/code2flow/blob/master/code2flow/engine.py); [KCachegrind](https://kcachegrind.sourceforge.net/html/CallGraph.html)). In the REACHER study, 12 participants with a call graph tool were over five times more successful than with an IDE ([REACHER](https://people.cs.gmu.edu/~tlatoza/papers/vlhcc2011.pdf)). For graphs above about 20 nodes, an adjacency matrix is better than a node-and-arrow view on most tasks ([Ghoniem et al.](https://dblp.org/rec/conf/infovis/GhoniemFC04)). The node-and-arrow view stays better when the task is to find a path ([Ghoniem et al.](https://dblp.org/rec/conf/infovis/GhoniemFC04)). Sangal et al. use a dependency structure matrix with design rules for whole systems ([Sangal et al.](https://groups.csail.mit.edu/sdg/pubs/2005/oopsla05-dsm.pdf)).

Many call graph tools write DOT: Doxygen, pyan3 2.9.0, go-callvis, gprof2dot, pprof, GNU cflow, and the Go `callgraph` command ([Doxygen config](https://www.doxygen.nl/manual/config.html); [pyan](https://github.com/Technologicat/pyan); [cflow](https://www.gnu.org/software/cflow/manual/cflow.html); [cmd/callgraph](https://github.com/golang/tools/blob/master/cmd/callgraph/main.go)). On the JVM, Soot, SootUp, WALA, and OPAL are active analysis frameworks ([SootUp](https://github.com/soot-oss/SootUp); [WALA](https://github.com/wala/WALA); [OPAL](https://github.com/opalj/opal)). scg-cli from VirtusLab builds a call graph for Java and Scala, with a compiler plugin for Scala ([scg-cli](https://github.com/VirtusLab/scg-cli)). Crabviz draws call graphs from the LSP call hierarchy of any language server ([Crabviz](https://github.com/chanhx/crabviz)). The authors archived the original Sourcetrail, and its active fork aims only to keep it buildable ([petermost/Sourcetrail](https://github.com/petermost/Sourcetrail)).

LSP 3.16 added the call hierarchy: `prepareCallHierarchy`, then `incomingCalls` or `outgoingCalls` for each result ([LSP 3.17](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)). Metals added it in 0.11.9 ([Metals 0.11.9](https://scalameta.org/metals/blog/2022/10/06/aluminium)). A SemanticDB occurrence records only its own range, so a reference does not name its caller ([SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)). SCIP has an `enclosing_range` field for call hierarchies, but the research did not find which indexers fill it ([scip.proto](https://github.com/sourcegraph/scip/blob/main/scip.proto)). Syntax-only tools guess: code2flow skips lambdas, and it skips names that exist in several namespaces ([code2flow](https://github.com/scottrogowski/code2flow)). CodeGraph marks guessed arrows as heuristic and leaves computed targets unresolved ([CodeGraph](https://github.com/colbymchenry/codegraph)).

**Inference.** A call graph notation needs two attributes on each arrow: one for what the program does, and one for how sure the extractor is. The graph also needs a label that names the algorithm and the scope, because the precision depends on both (Judge; Sui et al.). For one focus function, LSP is the cheapest precise input. For a full repository, LSP needs about two requests for each function, so 10,000 functions need about 20,000 requests after the server builds its index. For a dense overview above about 20 nodes, offer a matrix view later, not a larger node-and-arrow view. SemanticDB documents also have a `synthetics` field, which can show calls to givens that have no call syntax in the code.

## String diagrams: theory defines the meaning, and DOT ports carry the types

In Selinger's survey, a morphism from n objects to m objects is a box with n input wires and m output wires ([Selinger](https://arxiv.org/pdf/0908.3347)). Parallel wires show a tensor product, and the unit object has no wire at all. In a symmetric monoidal category, two diagrams are equal when their boxes and wires correspond one to one. Their positions in the plane do not count. A cartesian category adds copy and erase maps, and Selinger draws both as a small dot, with two outputs or with no output. A trace is a loop from an output back to an input of the same type ([Selinger](https://arxiv.org/pdf/0908.3347)).

Piedeleu and Zanasi read the flow from left to right, and they treat wires as variables ([Piedeleu and Zanasi](https://arxiv.org/pdf/2305.08768)). A copy dot duplicates a variable, and a discard dot drops it ([Piedeleu and Zanasi](https://arxiv.org/pdf/2305.08768)). Catlab also flows from left to right in its own placement code ([Catlab WiringDiagramLayouts](https://github.com/AlgebraicJulia/Catlab.jl/blob/main/src/graphics/WiringDiagramLayouts.jl)). DisCoPy flows from top to bottom, and Catlab `to_graphviz` uses `rankdir="TB"` by default ([DisCoPy drawing.py](https://github.com/discopy/discopy/blob/main/discopy/drawing/drawing.py); [Catlab Graphviz docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)). Selinger notes a duality: dataflow diagrams copy data, and control flow diagrams merge paths ([Selinger](https://arxiv.org/pdf/0908.3347)).

For effects, Román adds one runtime wire that goes through each effectful box and so sets their order ([Román](https://export.arxiv.org/abs/2205.07664)). Melliès draws a functor that applies to a part of a diagram as a box around that part ([Melliès](https://Ncatlab.org/nlab/files/MelliesFunctorialBoxesInStringDiagrams.pdf)). Ghica and Zanasi give a hierarchical hypergraph syntax for λ-calculi that covers closures and higher-order functions ([Ghica and Zanasi](https://arxiv.org/abs/2305.18945)). The research found no paper or tool that draws type parameters in a practical string diagram.

Node editors use the same left-to-right form. Unreal Blueprints puts input pins on the left and output pins on the right, and it colors each data wire by its type ([Unreal nodes](https://dev.epicgames.com/documentation/en-us/unreal-engine/nodes-in-unreal-engine)). Unreal draws separate white execution wires for control flow ([Unreal nodes](https://dev.epicgames.com/documentation/en-us/unreal-engine/nodes-in-unreal-engine)). ComfyUI colors each socket by type and connects only sockets of one color ([ComfyUI links](https://docs.comfy.org/essentials/core-concepts/links)). Forum answers say that LabVIEW draws arrays as thicker wires ([NI forum](https://forums.ni.com/t5/LabVIEW/I-need-some-documentation-of-wire-data-types/m-p/138217)). Blender 5.0 changed the meanings of its socket shapes, and its 5.1 manual still gives the old meanings ([Blender blog](https://code.blender.org/2025/08/new-socket-shapes/); [Blender 5.1 manual](https://docs.blender.org/manual/en/5.1/modeling/geometry_nodes/fields.html)).

Catlab is the maintained tool that writes string diagrams as DOT ([Catlab Graphviz docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)). Each box is a node with `shape="none"` and an HTML table label, and each port is a cell with `PORT="in1"` or `PORT="out1"`. Arrows join ports directly, and the outer inputs and outputs are invisible nodes in `rank="source"` and `rank="sink"` subgraphs ([Catlab Graphviz docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)). DisCoPy 1.2.2 and Catlab v0.17.7 are active ([DisCoPy](https://github.com/discopy/discopy); [Catlab.jl](https://github.com/AlgebraicJulia/Catlab.jl)). Conal Elliott's concat draws Haskell programs as Graphviz circuits but is stale, and sd-visualiser draws programs from LLVM MLIR ([concat](https://github.com/compiling-to-categories/concat); [sd-visualiser](https://github.com/sd-visualiser/sd-visualiser)). The research found no Scala or Scala.js package for string diagrams.

**Checked.** A test DOT file in the Catlab form had two typed boxes, a copy dot, and `rank=source` and `rank=sink` subgraphs. Graphviz 13.0.1 (the app) and 14.1.5 (Homebrew) drew it with no warning. The input ports kept their parameter order on the left side of each box.

**Inference.** In the symmetric case only the connections count, so `dot` draws a correct string diagram if each port keeps its side and order. An HTML table keeps the port order inside a box, but `dot` can still put the boxes in an order that makes wires cross. ELK with `FIXED_ORDER` uses the port order when it reduces crossed wires ([ELK PortConstraints.java](https://github.com/eclipse-elk/elk/blob/master/plugins/org.eclipse.elk.core/src/org/eclipse/elk/core/options/PortConstraints.java)). No extractor exists, so the team must build one. tasty-query gives full typed trees for Scala 3, and these trees hold the types of the values between boxes ([tasty-query](https://github.com/scalacenter/tasty-query)).

## Compiler data is more precise than syntax, but costs more to set up

A tree-sitter query finds S-expression patterns in the syntax tree ([tree-sitter queries](https://tree-sitter.github.io/tree-sitter/using-parsers/queries/1-syntax.html)). A `tags.scm` file marks definitions and references, for example `@definition.class` and `@reference.call`, but does not join them ([tree-sitter code navigation](https://tree-sitter.github.io/tree-sitter/4-code-navigation.html)). tree-sitter-scala parses all files of the Scala 3 compiler with no error node in its CI test ([tree-sitter-scala smoke_test.sh](https://github.com/tree-sitter/tree-sitter-scala/blob/master/script/smoke_test.sh)). A parse runs at about 5 to 12 MB/s on one core for C and C# grammars ([tree-sitter #6044](https://github.com/tree-sitter/tree-sitter/issues/6044)). An incremental parse of a small edit usually takes less than 0.1 ms ([Emacs notes](https://sources.debian.org/src/emacs/1%3A30.1%2B1-6~bpo12%2B1/admin/notes/tree-sitter/performance)). GitHub archived stack-graphs, its precise layer for name resolution on top of tree-sitter, on 2025-09-09 ([stack-graphs](https://github.com/github/stack-graphs)).

On the JVM, the official `jtreesitter` uses the Foreign Function and Memory API and needs JDK 23 or later ([java-tree-sitter](https://github.com/tree-sitter/java-tree-sitter)). `tree-sitter-ng` ships prebuilt native files for six platforms, but its Scala grammar is 0.24.0, against 0.26.14 upstream ([tree-sitter-ng](https://github.com/bonede/tree-sitter-ng)). `tree-sitter-language-pack` downloads each parser when a program first uses it ([tree-sitter-language-pack](https://github.com/xberg-io/tree-sitter-language-pack)). `ast-grep outline --json` gives the definitions of each file as JSON from one Rust binary ([ast-grep outline](https://ast-grep.github.io/reference/cli/outline.html)). For Scala only, scalameta is a pure JVM parser with typed trees ([scalameta](https://scalameta.org/docs/trees/guide.html)).

**Checked.** The installed `gx` is a native arm64 executable, and `target/gx-native-build.log` records a native-image build. The notes do not say whether `jtreesitter` (FFM) or a JNI binding works inside a native image. Test this before you choose a tree-sitter binding inside `gx`.

LSP answers one query for one position at a time, so a full graph needs one request for each symbol ([LSP 3.17](https://microsoft.github.io/language-server-protocol/specifications/lsp/3.17/specification/)). Metals and jdtls have both the call hierarchy and the type hierarchy, and gopls added the type hierarchy in 0.19.0 ([Metals 1.6.5](https://scalameta.org/metals/blog/2026/01/21/osmium); [jdtls](https://github.com/eclipse-jdtls/eclipse.jdt.ls); [gopls v0.19.0](https://tip.golang.org/gopls/release/v0.19.0)). The TypeScript issue for a type hierarchy API is still open ([TypeScript #45877](https://github.com/microsoft/TypeScript/issues/45877)). TypeScript 7.0 shipped with no programmatic API, so TypeScript tools stay on the 6.0 API for now ([TypeScript 7.0](https://devblogs.microsoft.com/typescript/announcing-typescript-7-0/)). Metals ships an MCP server that runs without an editor ([Metals MCP](https://scalameta.org/metals/docs/features/mcp)).

SCIP moved to open governance in March 2026, under the `scip-code` organization ([The future of SCIP](https://sourcegraph.com/blog/the-future-of-scip); [scip-code/scip](https://github.com/scip-code/scip)). Joern has `CALL` and `INHERITS_FROM` relations in its code property graph, but its export lists no call graph form ([Joern CPG](https://cpg.joern.io/); [Joern export](https://docs.joern.io/export/)). The CodeQL license forbids use on code without an OSI-approved license, unless the user pays for a license ([CodeQL license](https://github.com/github/codeql-cli-binaries/blob/main/LICENSE.md)). GitNexus uses the PolyForm Noncommercial license, so a commercial product needs a separate license for it ([GitNexus](https://github.com/abhigyanpatwari/GitNexus)).

**Inference.** The table combines the cited facts of this report into one comparison of extractor inputs.

| Input | Architecture (module level) | Type hierarchy | Call graph | String diagram | Setup | Fit for `gx` |
|---|---|---|---|---|---|---|
| Build tool (sbt, Mill, Maven, cargo, `go list`) | module arrows, exact for declared dependencies | no | no | no | none | subprocess |
| `jdeps` (JVM bytecode) | package arrows | no | no | no | none (in the JDK) | subprocess |
| TASTy through tasty-query (Scala 3) | package arrows with counts | parents and sealed children | static targets, plus overrides for CHA | signatures and typed bodies | a classpath | JVM dependency |
| SemanticDB (Scala 2 and 3) | package arrows with counts | `parents` and `self` | references; the caller needs a parse | signatures only | `semanticdbEnabled := true` | JVM dependency |
| SCIP indexers (Java, Kotlin, TypeScript, Python) | package arrows | `is_implementation` | only if `enclosing_range` is filled | no | one indexer for each language | protobuf reader |
| LSP server (Metals, jdtls, gopls, others) | poor fit | one type at a time, with JAR types | one function at a time, to a set depth | no | a server and a build import | LSP client |
| tree-sitter | import arrows, high precision | parent names, guessed targets | low to medium precision | declared types only | native grammars | binding or subprocess |

**Inference.** A code extractor fits ADR 0002 as a new extractor on a data source whose location is a repository. Its parameters, for example the focus symbol, the depth, and the algorithm, become part of the key text, as the ADR already allows. A code extractor has no printer, so the app cannot write a change back to the code. The ADR runs database extractors in `gx` and not in a browser, and the same rule fits code extractors. Decision D10 below covers where hand edits go.

## Twelve decisions for the team, and a first proposal for each notation

This section is a **proposal**, except text with a citation or a **Checked** label. Each proposal follows the rules of the first section. It uses a shape for each element kind and a line style for what the program does. It uses hue only as a second channel, and at most six values for one visual variable.

### Decisions to make next

1. **D1. Terms.** Add "notation" and "kind" to `CONTEXT.md`. The roadmap says "roles/ontology"; select "kind" or "role", not both. Recommendation: "kind", because the DOT attribute is `kind`.
2. **D2. Where the notation lives.** Recommendation: put a graph attribute `notation="call-graph"`, an element attribute `kind="function"`, and `class="kind-function"` in DOT. In Mermaid, use `classDef kind_function` and `:::kind_function`. (Checked: `gx` keeps custom attributes and classes of this form.)
3. **D3. One channel grammar for all notations.** Approve or change the first table below.
4. **D4. The arrow direction of each notation.** Approve or change the second table below.
5. **D5. Engine.** Recommendation: use `dot` for all notations now. Decide later whether to add elkjs for string diagrams with many ports.
6. **D6. Mermaid version.** Stay on 11.12.0, or move to 12. Version 12 changes the default engine and the look of all Mermaid diagrams. No notation may depend on the direction of a Mermaid subgraph.
7. **D7. Legend.** Recommendation: the app draws the legend as an overlay from the (kind, style) pairs in the view. It does not write the legend into the source. Add a row for "this node has more arrows than the view shows".
8. **D8. Scala compiler data.** Select tasty-query or SemanticDB as the base for Scala. Recommendation: extract the type hierarchy of `shared/` both ways. Compare the classpath setup, the time, and the fit in a native image.
9. **D9. Other languages.** Select a tree-sitter route: an `ast-grep` subprocess, `jtreesitter`, or `tree-sitter-ng`. Decide whether to write an LSP client. Recommendation: finish the Scala path first. Then start with `ast-grep outline --json`, because it needs no native code inside `gx`.
10. **D10. The life of an extracted diagram.** Option A: the extractor writes a DOT file, and the library marks it `locked`. A new run writes the file again. Option B: a live data source with extractor parameters and no printer. Recommendation: option A first. Hand positions stay in `<file name>.layout.json`, hidden elements stay in the metadata, and the look comes from the notation, not from edits to the file.
11. **D11. View limits.** Recommendation: warn above 20 elements in an architecture view. Stop at 50 nodes in an extracted view, with `+N` nodes for the rest. Start call graphs at two levels of callers and two levels of callees. Show at most 15 subtypes for one parent.
12. **D12. Scope of the first string diagram extractor.** Recommendation: build the signature view and the pipeline view first. Build the body view only for code with no branches.

The channel grammar for D3:

| Channel | Meaning in every notation | Values |
|---|---|---|
| Node shape | the element kind | at most 6 in one notation |
| Line style | what the program does: solid = direct and known at compile time; dashed = indirect, through dispatch, a queue, or the runtime; dotted = a reference without a use | 3 |
| Arrow lightness | how sure the extractor is: black or dark grey = compiler data; light grey `#999999` = a guess by name, or no target found | 2 |
| Arrow hue | a category, as a second channel: a type family in string diagrams, or `#CC79A7` for an arrow in a cycle | at most 6 |
| Arrowhead | the relation kind | at most 4 in one notation |
| Fill hue (Okabe-Ito) | a category inside one notation, as a second channel; grey `#DDDDDD` = external | at most 6 |
| Border style | a dashed node border = external; a dashed group border = the border of a scope (a C4 boundary or a closure) | 2 |
| Border width | `penwidth=3` = the focus | 1 mark |
| Red `#D55E00` | a warning: on a node border, the view hides some arrows of the node; on an arrow, the arrow breaks a rule | 1 |
| Arrow width | the weight: a count of call sites, of references, or of cost | 3 steps |

A hue means one category inside one notation, and the legend names it. One exception applies: the type hierarchy notation keeps the UML line styles for `implements` and `depends`, because UML is the standard there.

The arrow directions for D4:

| Notation | Tail of the arrow | Head of the arrow | Basis |
|---|---|---|---|
| Architecture, system and container level | the element that starts the interaction | the element that it calls | Azure ([Azure Well-Architected](https://learn.microsoft.com/azure/well-architected/architect-role/design-diagrams)) |
| Architecture, module level | the importer | the imported module | dependency-cruiser ([theme](https://github.com/sverweij/dependency-cruiser/blob/main/src/report/dot/default-theme.mjs)) |
| Type hierarchy | the subtype | the supertype | UML and Scaladoc 3 ([UML 7.3.20](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html); [ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js)) |
| Call graph | the caller | the callee | go-callvis and Doxygen |
| String diagram | the port that makes a value | the port that uses the value | Selinger ([Selinger](https://arxiv.org/pdf/0908.3347)) |

### Architecture notation (`notation="architecture"`)

Node kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `person` | A person or a role that uses a system | `shape=ellipse, style=filled, fillcolor="#0072B2", fontcolor=white` |
| `system` | A software system that one team owns | `shape=box, style=filled, fillcolor="#0072B2", fontcolor=white` |
| `container` | An application or a process that must run for the system to work | `shape=box, style="rounded,filled", fillcolor="#56B4E9"` |
| `datastore` | A database, a file store, or a queue that holds data | `shape=cylinder, style=filled, fillcolor="#56B4E9"` |
| `module` | A unit of code in one container: a build module or a package | `shape=component, style=filled, fillcolor="#F0E442"` |
| any kind with `external="true"` | The element is outside the scope of the view | `fillcolor="#DDDDDD", fontcolor=black`, and add `dashed` to `style` |

Each label has two lines: the name, then `[Kind: technology]`, because C4 asks for a type and a technology on each element.

Group kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `boundary` | The inside of one system or one container | `subgraph cluster_<id>` with `style=dashed, color="#444444", labelloc=b` |
| `package` | A folder or a package that holds modules | `subgraph cluster_<id>` with `style=rounded, color="#999999"` |

Arrow kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `uses` | The tail starts a synchronous request to the head | `arrowhead=normal`, `label="<verb phrase> [<technology>]"` |
| `sends` | The tail sends an asynchronous message, and the head receives it | `style=dashed, arrowhead=normal`, a label with `via <queue>` |
| `imports` | Code in the tail refers to code in the head | `arrowhead=vee, color="#666666"`, `count="<n>"`, and `penwidth=1`, `2`, or `3` for 1–9, 10–99, or 100 and more references |
| any arrow with `violation="true"` | The arrow breaks a layer rule | `color="#D55E00", penwidth=3` |
| any arrow with `cycle="true"` | The arrow is part of a dependency cycle | `color="#CC79A7"`, `xlabel="cycle"` |

Graph attributes and engine: `notation="architecture"`, `level="context"`, `"container"`, or `"module"`, `label="<level> view: <scope>"`, `labelloc=t`, `layout=dot`, `compound=true`, `ranksep=1.0`, and `nodesep=1.0` (the values of the Structurizr `DOTExporter`). Use `rankdir=TB` for the context and container levels, which is the Structurizr default. Use `rankdir=LR` for the module level, which is the dependency-cruiser and madge default. The Mermaid target is `flowchart` with one `classDef` for each kind. Do not use Mermaid C4.

Extractor:

- Recommended for JVM code: run `jdeps -verbose:package --dot-output <dir>` on the compiled classes. Map its DOT to `module` nodes, `imports` arrows, and `package` groups.
- Recommended for arrows between build modules: use Mill `visualize`, Maven `dependency:tree -DoutputType=json`, `cargo metadata`, or `go list -json -deps`.
- Next step: count the references between packages in TASTy or SemanticDB data. Put the count on each arrow.
- Fallback for any language: use tree-sitter import queries, with name resolution by import, by package, and by unique name. For JavaScript and TypeScript, use dependency-cruiser.
- System and container level: a person writes it, or an import reads a Structurizr JSON workspace or a LikeC4 `gen dot` file.

### Type hierarchy notation (`notation="type-hierarchy"`)

The shape shows whether the type can have direct instances. The fill shows the keyword of the declaration.

Node kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `class` | A concrete class, case class, record, or struct | `shape=box, style=filled, fillcolor="#009E73"` |
| `abstract` | An abstract class | `shape=box, style="rounded,filled", fillcolor="#009E73"` |
| `trait` | A trait, an interface, or a protocol | `shape=box, style="rounded,filled", fillcolor="#56B4E9"` |
| `object` | A singleton object or a case object | `shape=ellipse, style=filled, fillcolor="#CC79A7"` |
| `enum` | The parent type of an enum | `shape=box, style="rounded,filled", fillcolor="#E69F00"` |
| `enum-case` | A case of an enum that has fields | `shape=box, style=filled, fillcolor="#E69F00"` |
| `enum-value` | A case of an enum that has no fields | `shape=ellipse, style=filled, fillcolor="#E69F00"` |
| `alias` | A type alias or an opaque type | `shape=note, style=filled, fillcolor="#F0E442"` |

Node modifiers: `sealed="true"` adds `peripheries=2` and the label prefix `sealed`, as Scaladoc 3 does. `external="true"` sets `fillcolor="#DDDDDD"` and adds `dashed` to `style`. `focus="true"` sets `penwidth=3`. A `more` node has `shape=plaintext, label="+N subtypes"`. The one group kind is `package`: `subgraph cluster_<id>` with `style=rounded, color="#999999"`.

Arrow kinds (the tail is the subtype):

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `extends` | The definition of the tail names the head as a parent: class inheritance, a trait mixin, or an enum case | `arrowhead=onormal` |
| `implements` | The definition of the tail says that it implements the head, and the head is an interface (Java, Kotlin, TypeScript) | `style=dashed, arrowhead=onormal` |
| `instance` | Code apart from the tail declares a type class instance for it: a Scala `given`, a Rust `impl Trait for Type`, or a Haskell `instance` | `style=dotted, arrowhead=onormal`, `label="<instance name>"` |
| `depends` | A relation that is not a subtype relation: a self type, the target of an alias, or the representation of an opaque type | `style=dashed, arrowhead=vee`, `label="«self»"`, `"«alias»"`, or `"«opaque»"` |

A Scala class that mixes in a trait uses `extends`, because the Scala code says `extends` or `with`. A guessed arrow from a syntax-only extractor gets `resolved="guess"` and `color="#999999"`.

Graph attributes and engine: `notation="type-hierarchy"`, `layout=dot`, and `rankdir=BT`, so supertypes sit on top and each arrow keeps the UML direction, as in Scaladoc 3. Use `rankdir=RL` when one parent has more than 15 children. Try `concentrate=true` to merge the arrows into one parent, as the UML shared arrowhead does. The research did not test this attribute on hierarchies. The Mermaid target is `classDiagram` with `Super <|-- Sub`, `Iface <|.. Impl`, the annotations `<<trait>>`, `<<object>>`, and `<<enum>>`, and one `namespace` for each package. Mermaid has only two triangle lines, so `instance` uses `<|..` with a label, and type arguments with commas do not work ([Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)).

View defaults: show the focus type and all its supertypes, but only the direct parents of each type. Show subtypes to depth 2. Hide `Any`, `AnyRef`, `Object`, `Matchable`, `Product`, and `Serializable` through the metadata. Show external parents as grey nodes. Show at most 15 subtypes for one parent before a `more` node.

Extractor:

- Recommended for Scala 3: run tasty-query on the `.tasty` files and the classpath. It gives parents, sealed children, and overrides.
- Equal alternative: read SemanticDB `ClassSignature.parents` and `self` when the build writes SemanticDB (Scala 2 and 3).
- Focused query: use the LSP type hierarchy of Metals, which includes the types in JAR files.
- Other languages: read SCIP `is_implementation` from scip-java (Java, Kotlin), scip-typescript, or scip-python. Or use the LSP type hierarchy of jdtls or gopls.
- Fallback: read parent names with tree-sitter. Resolve them by import, by package, and by unique name.

### Call graph notation (`notation="call-graph"`)

Node kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `function` | A function, a method, or a constructor | `shape=box, style=rounded` |
| `lambda` | An anonymous function | `shape=box, style="rounded,dotted"` |
| `unresolved` | A call target that the extractor did not find; the label is the text of the callee | `shape=plaintext, label="?<name>"` |
| `more` | Callers or callees that the view hides | `shape=plaintext, label="+N"` |

Node modifiers: `focus="true"` sets `penwidth=3`. `external="true"` sets `style="rounded,filled,dashed", fillcolor="#DDDDDD"`. `truncated="true"` sets `color="#D55E00"`.

Group kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `type` | The class, trait, or object that owns the methods | `subgraph cluster_<id>` with `style=rounded` |
| `module` | A file or a package | `subgraph cluster_<id>` with `style=rounded, color="#999999"` |
| `external` | Code from dependencies, outside the project | `subgraph cluster_<id>` with `style="rounded,filled", fillcolor="#F2F2F2"` |

Arrow kind `call` (the tail is the caller) and its attributes:

| Attribute | Exact meaning | DOT attributes |
|---|---|---|
| `certainty="static"` | The call has one target, known at compile time | `style=solid, arrowhead=normal` |
| `certainty="dynamic"` | The target is one of several overrides, and the runtime selects it | `style=dashed, arrowhead=normal` |
| `certainty="reference"` | The tail passes or keeps the head as a value, but does not call it there | `style=dotted, arrowhead=vee` |
| `resolved="guess"` | A syntax-only extractor found the head by its name only | `color="#999999"` |
| `resolved="none"` | The extractor found no target, so the head is an `unresolved` node | `color="#999999"` |
| `mode="async"` | The call starts concurrent work, for example a `Future` or a fiber | `arrowhead=normalodot` |
| `synthetic="true"` | The compiler adds the call: a given, an implicit conversion, or an inferred `apply` | `xlabel="given"` or `xlabel="implicit"` |
| `count="<n>"` | The number of call sites, or a profile cost | `penwidth=1`, `2`, or `3` for 1, 2–4, or 5 and more; `label="<n>"` when n is more than 1 |

Graph attributes and engine: `notation="call-graph"`, `algorithm="static"`, `"cha"`, `"rta"`, `"vta"`, or `"lsp"`, `scope="project"` or `"all"`, and `label="Calls of <focus>: callers <n>, callees <m>, <algorithm>, <scope>"` with `labelloc=t`. Use `layout=dot`, `rankdir=LR` (callers on the left and callees on the right, as in go-callvis and Doxygen), and `compound=true`. A recursive call is an arrow from a node to itself. The Mermaid target is `flowchart LR`, with `-->` for static calls and `-.->` for dynamic calls. Mermaid has one dotted form, so `reference` needs a `linkStyle` with its own dash pattern.

View defaults: show the focus function, two levels of callers, and two levels of callees. Above 50 nodes, show `more` nodes and red borders instead of the rest. Hide the `external` group through the metadata. Give a "collapse to modules" action that turns the view into architecture `imports` arrows with counts.

Extractor:

- Recommended for Scala 3 and a full repository: use tasty-query. Walk each method body. Add a `static` arrow for each call of a method. Add `dynamic` arrows to the overrides (CHA). Set `algorithm="cha"`.
- Alternative for Scala 2 and 3: read the SemanticDB references to methods. Parse the file with scalameta to find each caller. Read `synthetics` for given calls.
- Focused query for any language with a server: send `prepareCallHierarchy`, then `outgoingCalls` or `incomingCalls` to depth 2. Take `count` from `fromRanges`. Metals, jdtls, rust-analyzer, pyright, tsserver, clangd, and kotlin-lsp support it; the notes do not confirm gopls.
- Go: run `callgraph -algo=vta -format=graphviz`.
- Import: read the DOT of go-callvis, pyan3, Doxygen, pprof, or gprof2dot. Map each line style to `certainty`.
- Fallback: read call names with tree-sitter. Resolve each name by scope, import, package, or unique name. Mark each result with `resolved="guess"`. Drop a call that has two or more candidates.

### String diagram notation (`notation="string-diagram"`)

Node kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `box` | A function or a process. Input ports sit on the left in parameter order, and output ports sit on the right | `shape=none, margin=0`; an HTML-like table with one cell for each input (`PORT="in<i>"`), one title cell, and one cell for each output (`PORT="out<j>"`); each port cell has the `BGCOLOR` of its type family |
| `input` | An input of the whole diagram: a parameter of the outer function | `shape=plaintext, label="<name>: <Type>"`, in a `{rank=source}` subgraph |
| `output` | An output of the whole diagram | `shape=plaintext, label="<Type>"`, in a `{rank=sink}` subgraph |
| `copy` | One value goes to two or more ports | `shape=point, width=0.08` |
| `discard` | Nothing uses the value | `shape=point, width=0.08`, with no wire out |
| `merge` | Two control paths join, for example after `if` or `match` | `shape=circle, width=0.12, fixedsize=true, style=filled, fillcolor=white, label=""` |

`copy` and `discard` share Selinger's dot, and the number of wires out tells them apart.

Group kinds:

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `closure` | A lambda: captured values go in, and one function-typed wire comes out | `subgraph cluster_<id>` with `style="rounded,dashed"` |
| `effect` | A part of the body that runs in an effect `F` (a functorial box) | `subgraph cluster_<id>` with `style="rounded,filled", fillcolor="#F2F2F2", label="F"` |

Wire kinds (the tail is an output port, and the head is an input port):

| Kind | Exact meaning | DOT attributes |
|---|---|---|
| `value` | A value of one type goes from an output port to an input port | `arrowhead=none`, `color` = the hue of the type family, tail port `:e`, head port `:w` |
| `function` | A value of a function type | `color="black:invis:black", arrowhead=none` (a double line) |
| `effect` | The runtime wire that sets the order of effectful boxes | `style=dashed, penwidth=0.7, arrowhead=none` |
| `feedback` | Recursion or a fold: an output goes back to an earlier input | `arrowhead=normal, constraint=false` |

Type families use at most six hues. Numbers use `#56B4E9`, text uses `#F0E442`, and domain types use `#E69F00`. Collections use `#009E73` with `penwidth=2`. Effect types such as `IO`, `Future`, and `Either` use `#CC79A7`, and other types use `#000000`. On wires, text uses `#B8A800` for contrast.

Graph attributes and engine: `notation="string-diagram"`, `view="signature"`, `"pipeline"`, or `"body"`, `layout=dot`, `rankdir=LR`, `splines=spline` (never `ortho`), `nodesep=0.4`, `ranksep=0.6`, `node [shape=none, margin=0]`, and `edge [arrowhead=none]`. A later ELK engine uses `elk.direction=RIGHT`, `portConstraints=FIXED_ORDER`, ports on the `WEST` and `EAST` sides, and `hierarchyHandling=INCLUDE_CHILDREN`. The research took the side names from general ELK knowledge, not from a page. Mermaid has no target for this notation.

**Checked.** This DOT renders with no warning in Graphviz 13.0.1:

```dot
digraph parse {
  graph [notation="string-diagram" rankdir=LR splines=spline];
  node [shape=none margin=0]; edge [arrowhead=none];
  { rank=source; s [kind="input" shape=plaintext label="s: String"]; }
  { rank=sink;   n [kind="output" shape=plaintext label="Int"]; }
  parse [kind="box" label=<
    <TABLE BORDER="0" CELLBORDER="1" CELLSPACING="0" CELLPADDING="4"><TR>
      <TD PORT="in0" BGCOLOR="#F0E442">s: String</TD>
      <TD BGCOLOR="#DDDDDD"><B>parse</B></TD>
      <TD PORT="out0" BGCOLOR="#56B4E9">Int</TD>
    </TR></TABLE>>];
  s -> parse:in0:w [kind="value" color="#B8A800"];
  parse:out0:e -> n [kind="value" color="#56B4E9"];
}
```

Rules for Scala code in the body view:

- `def f(a: A, b: B): C` gives a box `f` with the inputs `a: A` and `b: B` and the output `C`. A tuple result `(C, D)` gives two output ports.
- `val x = g(a)` gives a box `g`, the wire `a` in, and the wire `x` out.
- A name with two or more uses gives a copy dot. A parameter with no use gives a discard dot.
- `f andThen g` gives box `f`, then box `g`, with one wire between them.
- `x <- fa` in a for-comprehension gives a box on the effect wire.
- In the first version, `if`, `match`, loops, and local `def`s give one opaque box. This box has the inputs that the code reads and the outputs that it makes.
- A lambda gives a `closure` group.

Extractor:

- Recommended for Scala 3: use tasty-query. Parameter lists and result types give the ports, and `ValDef` and `Apply` trees give the boxes and the wires.
- Fallback 1: make the signature view only, from SemanticDB method signatures or from tree-sitter. Scala 3 SemanticDB adds `ExtendedMethodSignature` for methods with more than one parameter clause ([SemanticDB specification](https://scalameta.org/docs/semanticdb/specification.html)). tree-sitter sees only declared types, so an inferred result type is absent.
- Fallback 2: a person writes DOT in this form, and the notation checks the types. A wire between two ports of different types gives a warning.

## Conclusion

The research moves the main question from "which tool draws these diagrams" to "what does each line style mean". Tools use a dashed line for three different things and draw architecture arrows in both directions. Thus a written channel grammar and a legend that the app makes from it give more value than any one engine. The checks in this repository remove the main risk of that plan. `gx` keeps custom attributes, so a notation can live in the DOT or Mermaid source with no new storage.

For extraction, the first step costs little, because the data is already on disk. This repository holds 14,261 TASTy files today, and one dependency, tasty-query, can read them for three notations. Tree-sitter adds breadth across languages, but its call graphs need the `guess` mark and cannot replace compiler data. String diagrams are the one notation where the research found no Scala tool, so they hold the most risk and the most new value. Start them with the signature view and the pipeline view, where the types come straight from the method signatures.
