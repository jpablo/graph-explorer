# Type hierarchy diagrams: conventions, notations, and tools

Scope: class diagrams, inheritance graphs, and trait / interface / ADT diagrams. The research date is 2026-11-29. "Repo status" lines come from the GitHub API on that date. A statement under "Inferences" is an analysis, not a cited fact.

## Q1. UML class diagram notation in detail, and which parts practitioners use

### Takeaway
UML gives a small, exact vocabulary for type hierarchies: a solid line with a hollow triangle (generalization), a dashed line with a hollow triangle (realization), and labels on generalization sets such as `{complete, disjoint}`. Practitioners use UML selectively and informally, so a tool must support a small subset well and make the rest optional.

### Cited Findings

Generalization and generalization sets (UML spec text)
- "A generalization is shown as a line with a hollow triangle as an arrowhead". The arrowhead points to the general classifier. — [UML 2.x superstructure, 7.3.20 Generalization (mirror; the page does not state the version)](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)
- "Multiple Generalization relationships that reference the same general classifier can be connected together in the shared target style" (one shared arrowhead, a tree of lines). — [same, 7.3.20](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)
- `isSubstitutable` "Indicates whether the specific classifier can be used wherever the general classifier can be used." — [same, 7.3.20](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)
- Generalization set constraints, put next to the shared arrowhead or next to a dashed line across the generalizations: `{complete, disjoint}` "covering and its specific Classifiers have no common instances"; `{incomplete, disjoint}`; `{complete, overlapping}`; `{incomplete, overlapping}`. That spec copy gives the default as `{incomplete, disjoint}`. A power type shows as `:PowerType` next to the set. — [UML 2.x superstructure, 7.3.21 GeneralizationSet (mirror)](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.21.html)
- UML 2.5 changed the default generalization set to `{incomplete, overlapping}` (UML 2.0 to 2.4.1 used `{incomplete, disjoint}`). I saw this only in a search snippet. A direct fetch of the page failed with a TLS certificate error. — [uml-diagrams.org, Generalization](https://www.uml-diagrams.org/generalization.html)
- A modeler forum answer gives the usual pattern: an abstract `PaymentMethod` with `CreditCard`, `Paypal`, `Cash` subclasses is "disjoint" and "complete" because the abstract class has no direct instances (seen through a search snippet). — [Eclipse Papyrus forum thread 1091752](https://www.eclipse.org/forums/index.php/t/1091752/)

Other relationships, compartments, members (secondary source that cites UML 2.5.1, formal/2017-12-05)
- Compartments: the top compartment has the class name (bold, centered). The middle compartment has attributes. The bottom compartment has operations. — [Wikipedia, Class diagram](https://en.wikipedia.org/wiki/Class_diagram)
- Visibility markers before the member name: `+` public, `-` private, `#` protected, `~` package. A derived property has a `/` before its name. A static (classifier scope) member is underlined. — [Wikipedia, Class diagram](https://en.wikipedia.org/wiki/Class_diagram)
- Realization: a dashed line with a hollow triangle at the interface end. Dependency: a dashed line with an open arrow from the client to the supplier. Association: a solid line; an open arrowhead marks a navigable end. Aggregation: a hollow diamond at the whole. Composition: a filled diamond at the whole; the whole controls the life of the parts. — [Wikipedia, Class diagram](https://en.wikipedia.org/wiki/Class_diagram)
- Multiplicity values: `0`, `0..1`, `1` (or `1..1`), `0..*` (or `*`), `1..*`. — [Wikipedia, Class diagram](https://en.wikipedia.org/wiki/Class_diagram)

Templates (generics)
- A templateable element shows "a small dashed rectangle superimposed on the symbol ... typically on the upper right-hand corner", with the formal parameters inside. A template binding is "a dashed arrow with the tail on the bound element and the arrowhead on the template and the keyword «bind»", with substitutions such as `T -> Integer`. Seen through search snippets. — [UML 2.x superstructure, 17.5.2 (mirror)](https://site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/17.5.2.html); [uml-diagrams.org, Template](https://uml-diagrams.org/template.html); [Sparx Enterprise Architect, parameterized classes](https://sparxsystems.com/enterprise_architect_user_guide/16.0/parameterisedclassestemplate.htm)

Text-based tool vocabularies (these are the de facto "UML subset" in use)
- Mermaid `classDiagram` relations: `<|--` inheritance, `*--` composition, `o--` aggregation, `-->` association, `--` solid link, `..>` dependency, `..|>` realization, `..` dashed link. Two-way relations use `[Relation Type][Link][Relation Type]`, for example `Animal <|--|> Zebra`. Lollipop interfaces: `bar ()-- foo`. — [Mermaid, Class diagrams](https://mermaid.js.org/syntax/classDiagram.html)
- Mermaid annotations: `<<Interface>>`, `<<Abstract>>`, `<<Service>>`, `<<Enumeration>>`, written inline (`class Shape <<interface>>`), on a separate line, or inside the class block. Generics use tildes: `class Square~Shape~`, `List~List~int~~`. "Generics with commas are not supported." Visibility: `+ - # ~`. Classifiers: `someAbstractMethod()*`, `someStaticMethod()$`. Cardinality: `Customer "1" --> "*" Ticket`. Groups: `namespace BaseShapes { ... }`, with nesting and dot names. Option `hideEmptyMembersBox` (default `false`). — [Mermaid, Class diagrams](https://mermaid.js.org/syntax/classDiagram.html)
- PlantUML element keywords: `abstract`, `abstract class`, `annotation`, `circle`, `class`, `entity`, `enum`, `exception`, `interface`, `metaclass`, `protocol`, `record`, `stereotype`, `struct`, `dataclass`. Relations: `<|--` extension, `<|..` implementation, `*--` composition, `o--` aggregation, `-->` dependency, `..>` weaker dependency. Default "spot" letters: C (class), I (interface), E (enum), A (abstract). A custom spot: `class System << (S,#FF7700) Singleton >>`. Generics: `class Foo<? extends Element>`. Since 1.2023.2, `namespace` and `package` are synonyms. — [PlantUML, Class diagram](https://plantuml.com/class-diagram)
- nomnoml relations: `-:>` / `<:-` generalization, `--:>` / `<:--` implementation, `+-` composition, `o-` aggregation, `-->` dependency, `->` association, `-o)` ball and socket, `-/-` hidden. Classifier types include `[<abstract>]`, `[<instance>]`, `[<package>]`, `[<frame>]`, `[<note>]`, `[<table>]`, `[<lollipop>]`. Compartments use `|`, for example `[Decorator|- next: Component]`. — [nomnoml README](https://github.com/skanaar/nomnoml)

What practitioners use
- Petre (ICSE 2013) interviewed 50 professional engineers in 50 companies. 35 of 50 did not use UML. Others used it selectively, as a "thought tool" or to talk with stakeholders, and rarely in both early design and implementation. — [Petre, UML in Practice (ICSE 2013)](https://2013.icse-conferences.org/content/uml-practice.html); [accepted manuscript PDF](https://www.ics.uci.edu/~andre/informatics223s2017/petre.pdf); [review at Never Work in Theory](https://neverworkintheory.org/2013/06/13/uml-in-practice-2.html)
- Fowler: "The essence of sketching is selectivity." Reverse-engineered sketches show only the classes that are worth an explanation. — [Fowler, UmlAsSketch](https://martinfowler.com/bliki/UmlAsSketch.html)

### Inferences
- The core of a type hierarchy diagram is two arrow kinds: generalization (solid line, hollow triangle) and realization (dashed line, hollow triangle). Mermaid, PlantUML, and nomnoml all have a direct syntax for both. Composition, aggregation, and association belong to a "structure" or "domain model" diagram, not to a type hierarchy. Make them optional.
- The generalization set label `{complete, disjoint}` is the only standard UML way to say "closed sum type". No text tool in this research has a syntax for it. A label on a shared arrowhead or a note can carry it.
- Member compartments are often noise in a hierarchy view. Mermaid (`hideEmptyMembersBox`), PlantUML (`hide empty members`), pyreverse (`--only-classnames`), and Doxygen (`UML_LOOK=NO` by default) all let the user remove them. A good default for a hierarchy kind: name compartment only, members on demand.

### Gaps
- I could not read the official UML 2.5.1 PDF (formal/17-12-05) directly. The spec quotes above come from a UML 2.x superstructure mirror. uml-diagrams.org pages failed with a TLS certificate error, so those facts come from search snippets.
- I found no survey that counts which class diagram elements (stereotypes, visibility, multiplicity) practitioners use most. The Petre excerpts that I saw do not break down class diagram elements.

## Q2. Arrow direction conventions: subtype to supertype, supertypes on top. Do tools follow this?

### Takeaway
UML puts the arrowhead on the supertype. Tools that draw from code put supertypes on top, either with `rankdir=BT` and edges from subtype to supertype (Scala 3 Scaladoc), or with `rankdir=TB` and reversed edges with `dir=back` (Scala 2 Scaladoc, Doxygen). The functional programming community often draws the opposite direction (general to specific).

### Cited Findings
- UML: the hollow triangle of a generalization points to the general classifier. — [UML 2.x superstructure, 7.3.20](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)
- Graphviz `rankdir` sets the "direction of graph layout"; the default is `TB`; values in examples are `TB`, `BT`, `LR`, `RL`; "dot only". With `rankdir=LR`, an edge `T -> H` runs left to right, "barring cycles". — [Graphviz, rankdir](https://graphviz.org/docs/attrs/rankdir/)
- Scala 3 Scaladoc emits DOT edges `node<sub> -> node<super>` and sets `g.graph().rankDir = "BT"` before it renders with dagre-d3. So subtypes are at the bottom, supertypes at the top, and edges get a custom `arrowhead: "hollowPoint"`. — [scaladoc ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js); [InheritanceInformationTransformer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/transformers/InheritanceInformationTransformer.scala); [DotDiagramBuilder.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/DotDiagramBuilder.scala)
- Scala 2 Scaladoc uses the "reverse and `dir=back`" idiom. The source comment: "the X -> Y edge is inverted twice to keep the diagram flowing the right way / that is, an edge from node X to Y will result in a dot instruction nodeY -> nodeX [dir="back"]". The edge also has `arrowtail -> "empty"` and the tooltip "X is a subtype of Y". A commented-out attribute block shows `rankdir -> TB`. — [Scala 2.13 DotDiagramGenerator.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/html/page/diagram/DotDiagramGenerator.scala)
- Doxygen writes inheritance graphs with `backArrows` on, which emits `dir="back"` on edges (except the UML "use" diamond). It writes `rankdir="LR"` only when its node selection decides that the graph is too wide (`m_lrRank`); otherwise it uses the default top-to-bottom direction. — [doxygen dotgraph.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotgraph.cpp); [doxygen dotclassgraph.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotclassgraph.cpp); [doxygen dotnode.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotnode.cpp)
- Mermaid: `classA <|-- classB` puts the triangle at `classA` (the parent). A `direction` statement sets the flow (the page shows `direction RL`). — [Mermaid, Class diagrams](https://mermaid.js.org/syntax/classDiagram.html)
- PlantUML: `<|--` with the parent on the side of `<|`. Direction hints inside the arrow: `-up->`, `-down->`, `-left->`, `-right->` (short forms `-d-`, `-do-`). `left to right direction` turns the full diagram. — [PlantUML, Class diagram](https://plantuml.com/class-diagram)
- nomnoml: `#direction: down | right`. TsUML2 output writes the supertype on the left: `[Weapon]<:--[Katana]`, `[Magic]<:--[BlackMagic]`. — [nomnoml README](https://github.com/skanaar/nomnoml); [TsUML2 README](https://github.com/demike/TsUML2)
- Typeclassopedia: solid arrows point "from the general to the specific". An arrow from `Foo` to `Bar` means every `Bar` is (or can be made into) a `Foo`. Dotted lines show "some other sort of relationship". This is the opposite of the UML direction. — [Typeclassopedia, Haskell Wiki](https://wiki.haskell.org/Typeclassopedia)
- Sphinx `inheritance-diagram`: the config default for `inheritance_graph_attrs` is `{}` (so Graphviz `TB`); the doc example sets `rankdir="LR"`. — [Sphinx, sphinx.ext.inheritance_diagram](https://www.sphinx-doc.org/en/master/usage/extensions/inheritance.html)

### Inferences
- For a DOT output, two encodings give "supertypes on top, arrowhead at supertype": (a) `rankdir=BT` with edges `Sub -> Super`; (b) default `rankdir=TB` with `Super -> Sub [dir=back, arrowtail=empty]`. Encoding (a) keeps the edge semantics equal to the UML direction in the file. That is easier for a tool that reads and edits the DOT file (Graph Explorer reads the file as data). Encoding (b) keeps `rankdir` free for other uses.
- A Mermaid file has the same semantics in the text (`Super <|-- Sub`) for all layout directions, so the edge direction in the model and the visual direction are independent there.
- Graph Explorer must state the edge meaning in the notation: "an arrow goes from the subtype to the supertype". Then a type class chart in the Typeclassopedia style (general to specific) needs a conversion, or a different arrow kind such as "is required by".

### Gaps
- The Doxygen manual does not state the inheritance arrow direction in words. The direction above comes from the source code.

## Q3. How existing tools render type hierarchies (legend and style rules)

### Takeaway
Doc generators either draw a small local graph around one type (Scaladoc, Doxygen, Sphinx) or give text lists of supertypes and subtypes (Javadoc, rustdoc, TypeDoc, Dokka). Doxygen has the most complete documented legend. Scala 3 Scaladoc is the only tool found that marks `sealed`, `enum`, and enum cases in the graph.

### Cited Findings

Maintenance status (GitHub API, 2026-11-29)
- Doxygen: latest `Release_1_18_0` (2026-08-13), active. — [doxygen/doxygen](https://github.com/doxygen/doxygen)
- PlantUML: latest `v1.2026.10` (2026-11-11), active. — [plantuml/plantuml](https://github.com/plantuml/plantuml)
- Mermaid: latest tag `@mermaid-js/tiny@12.4.0` (2026-11-27), active. — [mermaid-js/mermaid](https://github.com/mermaid-js/mermaid)
- Scala 3: latest `3.10.1` (2026-11-11). — [scala/scala3](https://github.com/scala/scala3)
- TypeDoc: latest `v0.28.20` (2026-07-05). — [TypeStrong/typedoc](https://github.com/TypeStrong/typedoc)
- Dokka: latest `v2.3.0` (2026-11-05). — [Kotlin/dokka](https://github.com/Kotlin/dokka)
- pylint (contains pyreverse): latest `v4.1.4` (2026-11-14). — [pylint-dev/pylint](https://github.com/pylint-dev/pylint)
- nomnoml: latest release `v1.7.0` (2024-12-14), last push 2026-08-19. Its layout library graphre had its last push on 2020-11-11. — [skanaar/nomnoml](https://github.com/skanaar/nomnoml); [skanaar/graphre](https://github.com/skanaar/graphre)
- dagre: latest `v2.0.0` (2025-11-23), last push 2026-11-24 (active again). dagre-d3: latest release `v0.5.0` (2017-12-27), last push 2024-03-13. graphlib-dot: `v1.0.2` (2023-11-17). — [dagrejs/dagre](https://github.com/dagrejs/dagre); [dagrejs/dagre-d3](https://github.com/dagrejs/dagre-d3); [dagrejs/graphlib-dot](https://github.com/dagrejs/graphlib-dot)
- elkjs: latest `0.12.2` (2026-11-25). — [kieler/elkjs](https://github.com/kieler/elkjs)
- UMLDoclet (PlantUML diagrams inside Javadoc): latest `2.3.4` (2026-11-27). — [talsma-ict/umldoclet](https://github.com/talsma-ict/umldoclet)
- TsUML2: latest release `v0.17.1` (2024-12-17), last push 2026-11-28. — [demike/TsUML2](https://github.com/demike/TsUML2)
- dokka-mermaid plugin: latest `0.6.0` (2024-02-13), last push 2024-10-21. — [glureau/dokka-mermaid](https://github.com/glureau/dokka-mermaid)
- ObjectAid UML Explorer (Eclipse): marked discontinued. The website stopped around March 2022. A user reported that it does not work after Eclipse 4.19. — [AlternativeTo, ObjectAid](https://alternativeto.net/software/objectaid/about); [Stack Overflow mirror, "how to install objectaid in 2022"](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/71696763/how-to-install-objectaid-in-2022)
- Typelevel cats-infographic: last push 2021-04-09. The README says "version 1.2 for cats 1.3.0, cats-effect 1.0.0, and cats-mtl 0.2.3". It is an OmniGraffle 7 file under CC-BY-SA 4.0. The Cats docs still embed `cats.svg` from it. — [tpolecat/cats-infographic](https://github.com/tpolecat/cats-infographic); [Cats, Type classes](https://typelevel.org/cats/typeclasses.html)

Scala 3 Scaladoc (current)
- A class-like page has rows "Graph", "Supertypes", "Known subtypes", "Self type". The "Graph" row appears only when the graph has edges. It has the buttons "Reset zoom", "Hide graph", "Show graph". The page embeds the graph as DOT text in `<script type="text/dot">`. — [MemberRenderer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/MemberRenderer.scala)
- The browser parses the DOT with graphlib-dot and renders it with dagre-d3 (`new dagreD3.render()`, `graphlibDot.read(...)`). Nodes are HTML labels with `rx/ry: 4px`. The current type (`node0`) sits in a cluster with a gradient fill. A source comment calls this cluster code a "nasty hack to prevent DagreD3 from stretching cluster", with a link to dagre-d3 issue 377. — [scaladoc ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js)
- The model is `case class HierarchyGraph(edges: Seq[(LinkToType, LinkToType)], sealedNodes: Set[LinkToType])`. The graph has the supertypes from the parents and all transitive known subtypes (a recursive walk of the subtypes). — [api.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/api.scala); [ClassLikeSupport.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/tasty/ClassLikeSupport.scala); [InheritanceInformationTransformer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/transformers/InheritanceInformationTransformer.scala)
- Node CSS class by kind: `class`, `object`, `trait`, `enum`, `enumcase`. A sealed node gets the label prefix "sealed ". The label is "kind name signature". — [DotDiagramBuilder.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/DotDiagramBuilder.scala); [SealedMarksGraphTransformer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/transformers/SealedMarksGraphTransformer.scala)
- Fill colors: `.class` mint11, `.trait` sky11, `.object` indigo11, `.enum` and `.enumcase` orange11. Edges use grey12. Label text uses grey1. — [scaladoc diagram.css](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/styles/theme/components/diagram.css)
- The "Supertypes" row is a linearized list (for example `class Object`, `trait Matchable`, `class Any`). — [Scala 3 API, package scala](https://scala-lang.org/api/scala.html)

Scala 2 Scaladoc (for comparison)
- Flags: `-diagrams` ("Create inheritance diagrams for classes, traits and packages."), `-diagrams-dot-path` (default `dot`), `-diagrams-max-classes` (default 15, "The maximum number of superclasses or subclasses to show in a diagram"), `-diagrams-max-implicits` (default 10), `-diagrams-dot-timeout` (default 10 s), `-diagrams-dot-restart` (default 5). — [Scala 2.13 scaladoc Settings.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/Settings.scala)
- Over the limit, the supertypes (or subtypes, or implicit conversions) collapse into one node with a count and a tooltip with the names. Implicit conversions sit in invisible clusters with edges labeled "implicitly". — [DotDiagramGenerator.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/html/page/diagram/DotDiagramGenerator.scala)
- Class-level diagrams are "a close-up view of a small part of the complete type hierarchy"; package-level diagrams also exist. Diagrams are hidden by default behind a "Type Hierarchy" link. — [EPFL semester report on Scaladoc diagrams](https://www.epfl.ch/labs/lamp/wp-content/uploads/2019/01/DamienObrist-SemesterProjectReport.pdf)

Doxygen
- Dot-graph legend: a white box is a class, struct, or file. "A box with a red border indicates a node that has more arrows than are shown!" A black box is the class of the current page. Dark blue arrow: public inheritance. Dark green: protected inheritance. Dark red: private inheritance. Purple dashed arrow: a "usage" relation, labeled with the variable names. The usage arrow goes from `A` to `B` when `A` has a member of type `B`. — [Doxygen manual, Graphs and diagrams](https://www.doxygen.nl/manual/diagrams.html)
- Built-in (non-dot) HTML diagrams: a yellow box is a class; a marker in the lower right corner means hidden base classes; a dashed fill means virtual inheritance; a gray box is an undocumented class; solid dark blue arrow public, dashed dark green protected, dotted dark green private. The maximum tree width is 8 elements. — [Doxygen manual, Graphs and diagrams](https://www.doxygen.nl/manual/diagrams.html)
- Source tables (current master): edge colors `steelblue1` public, `darkgreen` protected, `firebrick4` private, `darkorchid3` use, `grey75` undocumented, `orange` template relation and type constraint. Arrow styles: `empty` for inheritance, `open` for use. Line styles: `solid` inheritance, `dashed` usage. With `UML_LOOK`, inheritance arrows are `onormal`, the use relation is `odiamond`, and usage lines are solid. — [doxygen dotnode.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotnode.cpp)
- Conflict: the manual says "dark blue" for public inheritance, but the current source uses `steelblue1`. — [manual](https://www.doxygen.nl/manual/diagrams.html) vs [dotnode.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotnode.cpp)
- Config: `CLASS_GRAPH` values `NO`, `YES`, `TEXT`, `GRAPH`, `BUILTIN` (default `YES`); `COLLABORATION_GRAPH` (default `YES`); `GROUP_GRAPHS` (default `YES`); `UML_LOOK` (default `NO`); `UML_LIMIT_NUM_FIELDS` (default 10); `DOT_UML_DETAILS` `NO`/`YES`/`NONE` (default `NO`); `DOT_WRAP_THRESHOLD` (default 17); `TEMPLATE_RELATIONS` (default `NO`); `HIDE_UNDOC_RELATIONS` (default `YES`); `DOT_GRAPH_MAX_NODES` (default 50); `MAX_DOT_GRAPH_DEPTH` (default 0, "no depth restriction"); `GRAPHICAL_HIERARCHY` (default `YES`); `INTERACTIVE_SVG` (default `NO`); `DOT_IMAGE_FORMAT` (default `png`); `DOT_NODE_ATTR` default `shape=box,height=0.2,width=0.4`; `DOT_EDGE_ATTR` suggests "'arrowhead=open, arrowtail=open, arrowsize=0.5'" for an "elegant style". — [Doxygen manual, Configuration](https://www.doxygen.nl/manual/config.html)

IntelliJ IDEA
- UML class diagrams come from the Diagrams plugin, "bundled and enabled in IntelliJ IDEA by default". Context actions "Show Implementations" (Ctrl+Alt+B) and "Show Parents" (Ctrl+Alt+P) add nodes. "Change Visibility Level" sets the minimum member visibility. Export: "Export Diagram | Export to File". Kotlin is supported "the same way" as Java; the page does not mention Scala. — [IntelliJ IDEA, UML class diagrams](https://www.jetbrains.com/help/idea/class-diagram.html)
- A 2017 page listed Java, ActionScript/Flex, PHP, and Maven for UML class diagrams; Scala was not on the list. — [IntelliJ IDEA 2017.1, Working with diagrams](https://www.jetbrains.com/help/idea/2017.1/working-with-diagrams.html)
- Type Hierarchy: Navigate | Type Hierarchy (Ctrl+H). The tool window has a view with parents and children ("Class Hierarchy", disabled for interfaces), a supertypes view, and a subtypes view. Scopes: "Project", "Test", "All", "This class". Other buttons: "Sort Alphabetically", "Expand All", "Pin", "Export to Text File". — [IntelliJ IDEA, Source code hierarchy](https://www.jetbrains.com/help/idea/viewing-structure-and-hierarchy-of-the-source-code.html)

Javadoc
- A class page shows a text inheritance chain (`java.lang.Object` > `java.util.AbstractCollection<E>` > `java.util.AbstractList<E>`), "Type Parameters:", "All Implemented Interfaces:", and "Direct Known Subclasses:" (one level only). — [JDK 21 API, AbstractList](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/AbstractList.html)
- UMLDoclet adds PlantUML package dependency, package, and class diagrams to Javadoc as clickable SVG, and warns about cyclic package dependencies. — [UMLDoclet README](https://github.com/talsma-ict/umldoclet)

rustdoc
- A type page lists associated functions and trait implementations, "including automatic and blanket implementations". rustdoc draws no graphs. — [rustdoc book, How to read rustdoc output](https://doc.rust-lang.org/rustdoc/how-to-read-rustdoc.html)
- Section titles in the rustdoc source: on type pages "Trait Implementations", "Auto Trait Implementations", "Blanket Implementations"; on trait pages "Required Methods", "Provided Methods", "Dyn Compatibility", "Implementations on Foreign Types", "Implementors". — [librustdoc render/mod.rs](https://github.com/rust-lang/rust/blob/master/src/librustdoc/html/render/mod.rs); [librustdoc render/print_item.rs](https://github.com/rust-lang/rust/blob/master/src/librustdoc/html/render/print_item.rs)
- cargo-modules (third party) draws a crate's items as a Graphviz graph (`cargo modules dependencies ... | dot -Tsvg`). A node shows `<visibility> <keyword>` over `<path>`. Node colors: blue crate, green `pub`, yellow `pub(crate)`, orange `pub(in path)`, red private. Filters: `--no-externs`, `--no-fns`, `--no-modules`, `--no-sysroot`, `--no-traits`, `--no-types`, `--no-uses`, `--focus-on`, `--max-depth`, `--acyclic`. `--layout` default is `neato`. — [cargo-modules README](https://github.com/regexident/cargo-modules)

TypeDoc
- Class and interface pages have a "Hierarchy" section; TypeDoc does not show it when there is no hierarchy. A `hierarchy.html` page "displays the full inheritance hierarchy for classes included in the documentation" (#182). The option `includeHierarchySummary` (default `true`) controls that page. I found no graphical diagram in TypeDoc. — [TypeDoc CHANGELOG](https://github.com/TypeStrong/typedoc/blob/master/CHANGELOG.md); [TypeDoc output options](https://typedoc.org/documents/Options.Output.html)
- TsUML2 (third party) generates UML from TypeScript with nomnoml layout, and can write nomnoml or Mermaid DSL. Its default styles: `#.interface: fill=lightblue`, `#.enumeration: fill=lightgreen`. It writes enums as `[<enumeration>Gender|Male;Female;Else]` and generic interfaces as `[<interface>MagicWeapon<MT>|+magic: MT|...]`. `--memberAssociations` (default `false`) adds associations from member types. — [TsUML2 README](https://github.com/demike/TsUML2)

Kotlin Dokka
- I found no built-in hierarchy diagram in Dokka. Dokka has an internal `ClassGraphBuilder` that walks supertypes, and pages have an "Inheritors" block. Third-party options: the dokka-mermaid plugin (Mermaid in KDoc comments) and K2D (Mermaid from code). — [Dokka commit on ClassGraphBuilder](https://github-redirect.dependabot.com/Kotlin/dokka/commit/e68eea63f2affbacf69af041252bad4444fc812f); [Dokka releases](https://github.com/Kotlin/dokka/releases); [K2D on klibs.io](https://klibs.io/project/glureau/K2D); [Kotlin Slack thread](https://slack-chats.kotlinlang.org/t/10238442/i-am-using-intelij-idea-show-diagram-action-on-the-base-clas)

pyreverse (pylint) and Sphinx (Python)
- pyreverse output formats: `.dot`, `.puml`, `.plantuml`, `.mmd`, `.html` built in; other formats need Graphviz. Default `--output dot`. `--colorized` gives classes of the same package the same color; `--max-color-depth` default 2; `--color-palette` sets the colors. — [pyreverse configuration](https://pylint.readthedocs.io/en/latest/additional_tools/pyreverse/configuration.html)
- Sphinx `inheritance-diagram` renders "via the graphviz extension to a directed graph". Example node attributes: `shape='ellipse', fontsize=14, height=0.75, color='dodgerblue1', style='filled'`. — [Sphinx inheritance_diagram](https://www.sphinx-doc.org/en/master/usage/extensions/inheritance.html)

Mermaid, PlantUML, nomnoml (text-to-diagram)
- Mermaid styles: `style Animal fill:#f9f,...`, `classDef someclass fill:#f96`, `class Animal:::someclass`, `classDef default ...`. Notes and namespaces cannot have individual styles. — [Mermaid, Class diagrams](https://mermaid.js.org/syntax/classDiagram.html)
- PlantUML: `hide empty members`, `hide <<foo1>>`, `show Dummy1 methods`, `hide @unlinked`, `remove @unlinked`, `remove $tag13`, `restore $tag1`. — [PlantUML, Class diagram](https://plantuml.com/class-diagram)
- nomnoml directives: `#direction`, `#ranker: network-simplex | tight-tree | longest-path`, `#acyclicer: greedy`, `#edges: hard | rounded`, `#spacing`. — [nomnoml README](https://github.com/skanaar/nomnoml)

### Inferences
- Two tool families exist. (1) Local graph per type in API docs: Scaladoc 2 and 3, Doxygen, Sphinx. (2) Text lists: Javadoc, rustdoc, TypeDoc, Dokka, Scala 3 "Supertypes"/"Known subtypes". The lists separate "direct" from "all" (Javadoc "Direct Known Subclasses" vs the full chain). A notation can keep this split: the direct edges always, and the transitive edges on request.
- Common legend axes in these tools: node kind (fill color in Scaladoc 3, spot letter in PlantUML, stereotype text in Mermaid), visibility (edge color in Doxygen, node color in cargo-modules), "current type" (black box in Doxygen, gradient cluster in Scaladoc 3), "truncated" (red border in Doxygen, count node in Scaladoc 2), "undocumented/external" (grey in Doxygen).
- Doxygen is the only tool with a published legend page. Graph Explorer can copy that idea: one legend per notation, which the app makes from the definition of the notation.
- Scala 3 Scaladoc depends on dagre-d3, whose last release is from 2017. Its colors and kinds (`class`, `trait`, `object`, `enum`, `enumcase`, `sealed`) are a good base vocabulary for Scala, and a DOT encoding of it is direct.

### Gaps
- yUML: I found no current primary source on its status or syntax. I did not verify it.
- Eclipse tools other than ObjectAid (for example Papyrus class diagram reverse engineering): not researched.
- pyreverse: the fetched pages do not document its arrow styles or node shapes.
- IntelliJ: the JetBrains pages do not name the arrow styles or the layout algorithms of UML diagrams, and do not confirm Scala support. The label names of the type hierarchy views in the fetched page were not clear; the IDE UI usually says "Supertypes Hierarchy" and "Subtypes Hierarchy", but I did not verify this against a primary source.
- Haddock (Haskell): not researched. I expect text "Instances" lists, with no graphs.
- TypeDoc: I did not find which version added `hierarchy.html`.
- cargo-modules: I did not verify the edge styles of "owns" and "uses" edges.

## Q4. How to draw ADTs, sealed hierarchies, enums, Rust traits, Haskell type classes, TypeScript unions, and other modern type features

### Takeaway
No standard notation exists for sum types, type classes, or union/intersection types. Tools reuse UML generalization for sealed cases (Scaladoc 3 adds a "sealed" label and enum colors), stereotypes for kinds (`<<enumeration>>`, `<<interface>>`), and text lists for trait implementations (rustdoc). The FP community uses informal charts (Typeclassopedia, Cats infographic) and AND/OR vocabulary (Wlaschin), not diagram standards.

### Cited Findings
- UML closed hierarchy: label the generalization set `{complete, disjoint}` (covering, no common instances). — [UML 2.x superstructure, 7.3.21](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.21.html)
- Scala 3 Scaladoc draws sealed traits, enums, and enum cases in the same inheritance graph: edges from each case to its parent, label prefix "sealed " for sealed nodes, and kind classes `enum` / `enumcase` (both orange). — [DotDiagramBuilder.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/DotDiagramBuilder.scala); [diagram.css](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/styles/theme/components/diagram.css); [InheritanceInformationTransformer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/transformers/InheritanceInformationTransformer.scala)
- Scala 3 Scaladoc also shows a "Self type" row (text). — [MemberRenderer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/renderers/MemberRenderer.scala)
- Wlaschin: "New types are built from smaller types by: Composing with 'AND' / Composing with 'OR'". AND is a record (`type FruitSalad = { Apple: AppleVariety ... }`). OR is a choice type (`type Snack = | Apple of AppleVariety | Banana of BananaVariety | Cherry of CherryVariety`). A payment example: `type PaymentMethod = | Cash | PayPal of EmailAddress | Card of CreditCardInfo`. — [Wlaschin, Domain Modeling Made Functional (DevTernity 2022 slides)](https://www.slideshare.net/ScottWlaschin/domain-modeling-made-functional-devternity-2022)
- Wlaschin's talks give the principle "use sum-types instead of inheritance" for domain models. Record types are AND types; choice types (discriminated unions) are OR types. — [Wlaschin, Domain Modeling with FP (DDD Europe 2020 slides)](https://www.slideshare.net/slideshow/domain-modeling-with-fp-ddd-europe-2020/227048710); [O'Reilly, Domain Modeling Made Functional](https://www.oreilly.com/library/view/domain-modeling-made/9781680505481/f_0042.xhtml)
- Typeclassopedia figure: solid arrows from the general class to the specific class (for example `Functor` to `Applicative` to `Monad`); dotted lines for "some other sort of relationship"; grey classes (`Apply`, `Comonad`) are not in the standard libraries; `Monad` and `ArrowApply` are equivalent. — [Typeclassopedia](https://wiki.haskell.org/Typeclassopedia)
- Cats type class hierarchy: a hand-drawn OmniGraffle chart ("typeclass diagram for cats"), version 1.2 for cats 1.3.0. — [tpolecat/cats-infographic](https://github.com/tpolecat/cats-infographic)
- Rust: rustdoc shows trait relations as text sections ("Trait Implementations", "Blanket Implementations", "Implementors", "Implementations on Foreign Types"), not as a graph. cargo-modules shows `trait`, `struct`, `enum`, `union` as node keywords and can filter traits and types out. — [librustdoc render/mod.rs](https://github.com/rust-lang/rust/blob/master/src/librustdoc/html/render/mod.rs); [librustdoc print_item.rs](https://github.com/rust-lang/rust/blob/master/src/librustdoc/html/render/print_item.rs); [cargo-modules README](https://github.com/regexident/cargo-modules)
- Enumerations in text tools: Mermaid `<<Enumeration>>` annotation; PlantUML `enum` keyword with spot "E"; nomnoml (as TsUML2 writes it) `[<enumeration>Gender|Male;Female;Else]`. — [Mermaid](https://mermaid.js.org/syntax/classDiagram.html); [PlantUML](https://plantuml.com/class-diagram); [TsUML2 README](https://github.com/demike/TsUML2)
- Generics in text tools: Mermaid `~T~` (no commas); PlantUML `<? extends Element>`; nomnoml (TsUML2) `MagicWeapon<MT>`. UML: a dashed rectangle at the upper right with the parameters, and a «bind» dashed arrow for a bound type. — [Mermaid](https://mermaid.js.org/syntax/classDiagram.html); [PlantUML](https://plantuml.com/class-diagram); [TsUML2](https://github.com/demike/TsUML2); [UML 2.x 17.5.2 (mirror)](https://site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/17.5.2.html)
- Doxygen draws template instance relations and type constraints as orange edges (edge classes `template-instance` and `type-constraint`), and `TEMPLATE_RELATIONS` turns template relations on. — [doxygen dotnode.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotnode.cpp); [Doxygen configuration](https://www.doxygen.nl/manual/config.html)
- Scala 2 Scaladoc drew implicit conversions (a type class-like relation) as separate clusters with edges labeled "implicitly". — [DotDiagramGenerator.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/html/page/diagram/DotDiagramGenerator.scala)

### Inferences
These are proposals for a Graph Explorer "type hierarchy" kind. They are not cited practice.

Node kinds (one DOT `class` attribute or one Mermaid annotation per kind)
- `class`, `abstract class`, `case class` / record / struct (product type), `trait` / `interface` / `protocol`, `object` / singleton, `enum`, `enum case`, `type class`, `type alias`, `opaque type`, `external` (library type, grey, as in Doxygen).
- A modifier set on the node: `sealed`, `abstract`, `final`, `open`. Show it as a prefix in the label, as Scaladoc 3 does ("sealed trait Shape").

Edge kinds
- `extends` (subtype to supertype, solid line, hollow triangle). Use it for class inheritance, trait mixins, sealed cases, and enum cases.
- `implements` (dashed line, hollow triangle). Use it for Java/Kotlin/TypeScript interfaces. In Scala a trait is both; pick `extends` for traits so that one word has one meaning.
- `instance` (dashed line, hollow triangle, label «instance» or the given name). Use it for a type class instance (Scala 3 `given`, Haskell `instance`, Rust `impl Trait for Type`). The direction goes from the data type to the type class, as a realization does.
- `superclass constraint` between type classes (for example `Monad` requires `Applicative`): draw it as `extends`, subtype to supertype. This is the reverse of the Typeclassopedia arrow.
- `alias of` / `represents` (dashed line, open arrow) from a type alias or an opaque type to its underlying type. Mark opaque edges as visible only in the defining scope.
- `self type` (dashed line, label «self»), from a trait to its required self type.
- `extension` (dashed line, label «extension»), from an extension method group to the type it extends. Keep it off by default; it is not a subtype relation.

Sum types and closed hierarchies
- Draw a sum type (sealed trait, Scala 3 `enum`, Rust `enum`, TypeScript discriminated union, F# union) as a parent node with its cases as child nodes, with `extends` edges. Put the cases in one group (DOT cluster / Mermaid namespace) or join them in one shared arrowhead (UML shared target style). Add the label `{complete, disjoint}` or a `sealed` mark to say "closed".
- A compact form for small enums: one node with a case compartment, as `[<enumeration>Gender|Male;Female;Else]`. Use it when the cases have no fields and no own subtypes.
- Product types (case classes, records): a field compartment with `name: Type`. Edges from fields to their types are associations, and belong to a "structure" view, not to the hierarchy view.

Union, intersection, structural types
- No standard notation exists. One option: a small junction node with the label `|` (union) or `&` (intersection), with dashed edges to the member types. The alias or the parameter that uses it points to the junction node.
- A structural type (Scala refinement, TypeScript object type, Go interface) is an anonymous node with a member compartment and the stereotype «structural». Conformance to it is not declared in code, so an extractor must compute it, or leave it out.

Variance and bounds
- Put variance in the template parameter list: `F[+A]`, `Function1[-T, +R]` (Scala syntax), and bounds as `A <: Animal`. UML has no variance symbol, so the source language syntax is the clearest choice.

### Gaps
- I found no published "ADT diagram" standard. I found no source for a box-and-arrow notation in Wlaschin's work; his slides use F# type syntax and AND/OR words.
- I did not find a ZIO or ZIO Prelude hierarchy chart in a primary source. I did not research the Scalaz hierarchy image.
- I did not find how IntelliJ, PlantUML, or Mermaid users draw Scala 3 `enum`, opaque types, or union types in practice.
- TypeScript: I found no tool that draws discriminated unions as a hierarchy. TsUML2 handles classes, interfaces, enums, and member types.

## Q5. Scale and filters: how tools handle large hierarchies

### Takeaway
All tools limit the graph around one focus type: by node count (Doxygen 50), by count per side (Scala 2 Scaladoc 15), by ancestor and association depth (pyreverse), by stop classes (Sphinx), or by incremental expansion (IntelliJ). They mark truncation (red border, count node) and hide external or undocumented types by default.

### Cited Findings
- Doxygen: `DOT_GRAPH_MAX_NODES` default 50; `MAX_DOT_GRAPH_DEPTH` default 0 (no limit); a red border marks a node with more arrows than shown; `HIDE_UNDOC_RELATIONS` default `YES` hides relations to undocumented types; the built-in diagram has a maximum width of 8 elements. — [Doxygen configuration](https://www.doxygen.nl/manual/config.html); [Doxygen diagrams](https://www.doxygen.nl/manual/diagrams.html)
- Doxygen `GRAPHICAL_HIERARCHY` (default `YES`) makes a graphical hierarchy of all classes, in addition to the per-class graphs. — [Doxygen configuration](https://www.doxygen.nl/manual/config.html)
- Scala 2 Scaladoc: more than `-diagrams-max-classes` (15) supertypes or subtypes collapse into one node with a count and a tooltip. — [Settings.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/Settings.scala); [DotDiagramGenerator.scala](https://github.com/scala/scala/blob/2.13.x/src/scaladoc/scala/tools/nsc/doc/html/page/diagram/DotDiagramGenerator.scala)
- Scala 3 Scaladoc: no node limit in the code that I read. It shows the full supertypes graph and all transitive subtypes, fits the graph to the box, and supports zoom. Buttons hide and show the graph; the CSS shows the graph only when the container has the class `shown`. — [InheritanceInformationTransformer.scala](https://github.com/scala/scala3/blob/main/scaladoc/src/dotty/tools/scaladoc/transformers/InheritanceInformationTransformer.scala); [ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js); [diagram.css](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/styles/theme/components/diagram.css)
- pyreverse: `--show-ancestors` N generations of ancestors outside the project; `--all-ancestors`; `--show-associated` N levels; `--all-associated`; `--class` "Create a class diagram with all classes related to <class>" (uses `-ASmy` by default); `--only-classnames`; `--show-builtin` and `--show-stdlib` (default `False`); `--no-standalone` (only connected nodes); `--max-depth` for package depth; `--filter-mode` `PUB_ONLY` (default), `ALL`, `SPECIAL`, `OTHER`. — [pyreverse configuration](https://pylint.readthedocs.io/en/latest/additional_tools/pyreverse/configuration.html)
- Sphinx: `:top-classes:` stops the traversal at the named classes; `:parts:` shortens names; `:private-bases:` adds `_`-prefixed bases; `:include-subclasses:` (since 8.2) adds subclasses. — [Sphinx inheritance_diagram](https://www.sphinx-doc.org/en/master/usage/extensions/inheritance.html)
- IntelliJ UML: start from one class and add nodes with "Show Parents" / "Show Implementations"; filter members with "Change Visibility Level". IntelliJ Type Hierarchy: separate supertypes and subtypes views, and scopes "Project", "Test", "All", "This class". — [IntelliJ class diagram](https://www.jetbrains.com/help/idea/class-diagram.html); [IntelliJ hierarchies](https://www.jetbrains.com/help/idea/viewing-structure-and-hierarchy-of-the-source-code.html)
- A user reported that IntelliJ "Show Diagram" on a base class shows only the single class and asked how to see the child classes. — [Kotlin Slack thread](https://slack-chats.kotlinlang.org/t/10238442/i-am-using-intelij-idea-show-diagram-action-on-the-base-clas)
- cargo-modules: `--focus-on <path>`, `--max-depth` relative to the root or the focus, `--no-externs`, `--no-sysroot`. — [cargo-modules README](https://github.com/regexident/cargo-modules)
- PlantUML: `hide @unlinked`, `remove @unlinked`, `hide <<stereotype>>`, `remove $tag` / `restore $tag`. — [PlantUML, Class diagram](https://plantuml.com/class-diagram)
- Javadoc lists only direct subclasses ("Direct Known Subclasses"). TypeDoc has a per-type "Hierarchy" section plus one full `hierarchy.html` page (`includeHierarchySummary`). — [JDK 21 AbstractList](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/AbstractList.html); [TypeDoc CHANGELOG](https://github.com/TypeStrong/typedoc/blob/master/CHANGELOG.md)
- Scala 2 class-level diagrams are a "close-up view of a small part of the complete type hierarchy"; package-level diagrams give the wider view. — [EPFL report](https://www.epfl.ch/labs/lamp/wp-content/uploads/2019/01/DamienObrist-SemesterProjectReport.pdf)

### Inferences
- A type hierarchy kind needs these view parameters: focus type(s); supertypes depth (0 to all); subtypes depth (0 to all); include external types (no / as grey stubs / yes); visibility filter; member compartments (none / public / all); maximum nodes per side, with a collapsed "+N more" node.
- Graph Explorer already has hide, tag, and group features (see the `gx` skill). A generator can tag nodes as `external`, `library`, `test`, or by package, and the user can hide them, instead of a new filter mechanism.
- The two IDE views (supertypes of X; subtypes of X) are both trees when you look in one direction from one type, except for multiple inheritance on the supertype side. A "subtypes of X" view is usually the more useful view for a sealed hierarchy; a "supertypes of X" view shows the trait linearization.

### Gaps
- I found no study that measures which node limit keeps an inheritance graph readable.

## Q6. Layout: engines and settings for hierarchies, and multiple inheritance (DAG, not tree)

### Takeaway
Layered (Sugiyama-style) layout is the standard for type hierarchies: Graphviz `dot`, ELK Layered, and dagre. Mermaid 12 moved class diagrams to ELK by default. Multiple inheritance and mixins make the graph a DAG; layered engines handle DAGs, and edge merges (UML shared target style, ELK `mergeEdges`) reduce clutter.

### Cited Findings
- Graphviz `rankdir` works only in `dot`; default `TB`. — [Graphviz rankdir](https://graphviz.org/docs/attrs/rankdir/)
- ELK Layered is a layer-based algorithm in the Sugiyama approach. It puts nodes in layers so that most edges point in one direction, and it fits "directed graphs with an inherent flow". Options: `org.eclipse.elk.direction` (default `UNDEFINED`), `org.eclipse.elk.layered.layering.strategy` (default `NETWORK_SIMPLEX`), `org.eclipse.elk.layered.crossingMinimization.strategy` (default `LAYER_SWEEP`), `org.eclipse.elk.layered.nodePlacement.strategy` (default `BRANDES_KOEPF`), `org.eclipse.elk.layered.considerModelOrder.strategy` (default `NONE`), `org.eclipse.elk.edgeRouting` (default `ORTHOGONAL`), `org.eclipse.elk.layered.mergeEdges` (default `false`), `org.eclipse.elk.hierarchyHandling` (default `INHERIT`; set on the top level for compound graphs with cross-hierarchy edges), `org.eclipse.elk.layered.mergeHierarchyEdges` (default `true`). — [ELK Layered reference](https://eclipse.dev/elk/reference/algorithms/org-eclipse-elk-layered.html)
- Mermaid 12.0.0: class diagrams use the ELK layout and the `neo` look by default (also the `redux-color` theme). To get the old output: front matter `theme: default`, `look: classic`, `layout: dagre`. `layout: dagre` alone does not restore the old look. — [Mermaid, Class diagrams](https://mermaid.js.org/syntax/classDiagram.html); [Mermaid 12.0.0 release notes (newreleases.io)](https://newreleases.io/project/github/mermaid-js/mermaid/release/mermaid@12.0.0)
- Conflict: the generated Mermaid config schema pages still list `dagre` and `classic` as defaults; they may be out of date. — [Mermaid config schema](https://mermaid.js.org/config/schema-docs/config.html); [Class diagram config schema](https://mermaid.js.org/config/schema-docs/config-defs-class-diagram-config.html)
- PlantUML uses Graphviz `dot` by default; `!pragma layout smetana` selects the built-in Java port. — [PlantUML, Class diagram](https://plantuml.com/class-diagram)
- nomnoml uses graphre with `#ranker: network-simplex | tight-tree | longest-path`. — [nomnoml README](https://github.com/skanaar/nomnoml)
- Scala 3 Scaladoc uses dagre-d3 with `rankDir = "BT"`; Doxygen uses `dot` and switches to `rankdir="LR"` when its node selection finds a wide graph. — [ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js); [doxygen dotclassgraph.cpp](https://github.com/doxygen/doxygen/blob/master/src/dotclassgraph.cpp)
- cargo-modules defaults to `neato` (a force-directed engine), with `dot` as an option. — [cargo-modules README](https://github.com/regexident/cargo-modules)
- UML shared target style joins many generalizations to one general classifier in one arrowhead. — [UML 2.x 7.3.20 (mirror)](https://www.site.uottawa.ca/~tcl/gradtheses/mnojoumian/ThesisFiles/FinalSpec/UML/7.3.20.html)
- Scala 3 Scaladoc notes a dagre-d3 problem: dagre-d3 stretches clusters (issue 377, open since October 2019 per the source comment). — [ux.js](https://github.com/scala/scala3/blob/main/scaladoc/resources/dotty_res/scripts/ux.js)

### Inferences
- Default layout for the type hierarchy kind: layered, supertypes on top (`rankdir=BT` with `Sub -> Super` edges in DOT; `direction BT` in Mermaid, or the Mermaid default with `Super <|-- Sub`). For wide, shallow sealed hierarchies (an enum with 20 cases), `LR` is better, as Doxygen does automatically.
- ELK `considerModelOrder` keeps the source order of the cases, which matters for enums and sealed cases (the declaration order has meaning). ELK `mergeEdges` approximates the UML shared target style.
- Multiple inheritance and mixins give a DAG with many long edges (for example a Scala 3 case class has `Any`, `AnyRef`, `Matchable`, `Product`, and `Serializable` among its supertypes). Hide these root types by default, or tag them as `external`, so the layered layout keeps a small number of layers.
- Use transitive reduction for the extracted graph: draw only direct parents (as in Scaladoc 3, which uses the declared parents), not the full linearization. Show the linearization as text on the node, as Scala 3 Scaladoc "Supertypes" does.
- Groups (DOT clusters / Mermaid namespaces) by package fit `dot` and ELK (`hierarchyHandling=INCLUDE_CHILDREN`); dagre has known cluster problems (see the Scaladoc comment).

### Gaps
- I did not verify the Graphviz `concentrate` attribute (edge merge) or PlantUML ELK support in a primary source for this topic.
- I found no benchmark that compares `dot`, ELK Layered, and dagre on inheritance DAGs.
