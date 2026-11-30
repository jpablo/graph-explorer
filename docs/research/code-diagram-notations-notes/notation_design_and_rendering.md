# Notation design and rendering: the shared foundations for diagram kinds

Scope: the principles to define a diagram notation (elements, styles, exact meanings), the model/view/style architectures of current tools, and what DOT (Graphviz) and Mermaid can express. Research date: 2026-11-29. Versions seen: Graphviz 16.1.2 (download page, last modified 2026-05-24), Mermaid docs 12.4.0 (a "v13 Alpha" page also exists).

## 1. Notation design theory: which evidence-based rules apply?

### Takeaway
Moody's nine principles, Bertin's visual variables, and the cognitive dimensions give a direct checklist. The main rules: one symbol for one concept, shape as the primary difference between kinds, redundant code (shape plus color plus text), and at most about six values on one visual variable. Use a color-blind safe palette, and use color only as a second channel.

### Cited Findings

**Moody, "The 'Physics' of Notations" (IEEE TSE 35(6), 2009, doi 10.1109/TSE.2009.67)**
- Primary record of the paper. — [IEEE Xplore](https://ieeexplore.ieee.org/document/5353439)
- Moody's definitions of the nine principles, as Table II of Guerreiro, Amaral and Goulão (2023) quotes them: — [arXiv 2304.08654](https://arxiv.org/pdf/2304.08654)
  - Semiotic Clarity: "One-to-one correspondence between symbols and their referent concepts."
  - Perceptual Discriminability: "Different symbols should be clearly distinguishable from one another."
  - Semantic Transparency: "Visual representations whose appearance suggests their meaning."
  - Complexity Management: "Include explicit mechanisms to deal with the complexity of a diagram."
  - Cognitive Integration: "Include explicit mechanisms to support integration of information from different diagrams."
  - Visual Expressiveness: "Use full range and capacities of visual variables such as size, brightness, colour, texture, shape and orientation."
  - Dual Coding: "Use text to complement graphics."
  - Graphic Economy: "Number of different graphical symbols should be cognitively manageable."
  - Cognitive Fit: "Use different visual dialects for different tasks and audiences."
- The same arXiv paper calls the Physics of Notations "the most popular and comprehensive recommendation for assuring cognitively effective notations." — [arXiv 2304.08654](https://arxiv.org/pdf/2304.08654)
- Details of the principles, from a course summary of the paper (a secondary source): — [Shelley, Univ. of Waterloo CS846 slides](https://cs.uwaterloo.ca/~jmatlee/Teaching/CS846/Schedule/Jan30/Kevin.pdf)
  - Moody defines cognitive effectiveness as "the speed, ease and accuracy with which a representation can be processed by the human mind".
  - Semiotic clarity has four anomalies. Symbol redundancy: many symbols for one construct. Symbol overload: many constructs for one symbol. Symbol excess: a graphical construct with no meaning. Symbol deficit: a construct with no symbol.
  - Perceptual discriminability depends mainly on "visual distance": the number of visual variables on which two symbols differ, and the size of the differences. Shape is "the primary visual variable". Redundant coding increases visual distance. Textual differentiation has "Zero Visual Distance" and is "cognitively ineffective".
  - Semantic transparency: symbols are "semantically immediate", "opaque", or "perverse". Icons speed up recognition.
  - Complexity management: modularization and hierarchy. The slides give a "Complexity limit: 7 +/- 2 elements per diagram".
  - Cognitive integration: conceptual integration and perceptual integration (navigation between diagrams), and contextualization (show a part in the context of the whole system). "UML lacks these mechanisms".
  - Visual expressiveness: there are 8 visual variables ("8 Degrees of visual freedom"). Most SE notations are "visually One-dimensional (shape only)". "Colour prohibited in UML". Each variable has a "power" (the highest level of measurement it can encode) and a "capacity" (the number of perceptible steps).
  - Dual coding: text must "supplement rather than substitute graphics".
  - Graphic economy: "If too many symbols exist, a legend must be supplied", and this "Increases effort for processing". The human span of absolute judgment: "We can only discriminate between 6 categories per variable". "DFDs and ER satisfy this principle"; "UML does not". Strategies: reduce semantic complexity, introduce symbol deficit (move some constructs to text), increase visual expressiveness.
  - Cognitive fit: avoid "visual monolinguism". Novices have more difficulty to tell symbols apart. Hand drawing limits visual expressiveness.
- Critique: a systematic review of 70 applications of the Physics of Notations found that most designers of new notations "adopted the PoN with little critical thought", rarely checked its fit for the context, and gave few verifiable data. — [van der Linden and Hadar, IEEE TSE 45(8), 2019](https://researchportal.northumbria.ac.uk/en/publications/a-systematic-literature-review-of-applications-of-the-physics-of-/)
- The applications rarely involve the intended users in the requirements or in the evaluation of a notation. — [van der Linden and Hadar, "User involvement in applications of the PoN"](https://cris.haifa.ac.il/en/publications/user-involvement-in-applications-of-the-pon/)

**Bertin's visual variables**
- Bertin (1967) gives the retinal variables size, shape, value, color hue, orientation, and grain (texture), plus position as an "imposition variable". Later authors added saturation, pattern orientation and arrangement (Morrison 1974), transparency, crispness and resolution (MacEachren 1992). — [Wikipedia: Visual variable](https://en.wikipedia.org/wiki/Visual_variable)
- Levels of organization (from the same table): shape is associative only (not selective, not ordered). Hue is associative and selective, and ordered only in a cycle. Size and value are selective and ordered. Grain (texture) is associative, selective, and ordered. Orientation is associative. Shape and orientation are generally not selective unless the differences are large. — [Wikipedia: Visual variable](https://en.wikipedia.org/wiki/Visual_variable)

**Limits on the number of distinct values**
- For absolute judgment with one graphical attribute, "the best we can do ... is between 4 and 7 values". — [WPI CS543 course notes](https://web.cs.wpi.edu/~matt/courses/cs543/visualize/node20.html)
- Moody puts the limit at 6 categories per variable (see above). — [Waterloo slides](https://cs.uwaterloo.ca/~jmatlee/Teaching/CS846/Schedule/Jan30/Kevin.pdf)
- Paul Tol: "For more than nine distinct colours, a sequential colour scheme can be (mis)used." — [Paul Tol's notes](https://sronpersonalpages.nl/~pault/)

**Color-blind safe palettes**
- Okabe-Ito (Color Universal Design, 2008), 8 colors: orange #E69F00, sky blue #56B4E9, bluish green #009E73, yellow #F0E442, blue #0072B2, vermillion #D55E00, reddish purple #CC79A7, black #000000. Bang Wong made it popular in Nature Methods (2011), so people also call it the "Wong palette". — [conceptviz reference](https://conceptviz.app/blog/okabe-ito-palette-hex-codes-complete-reference); [R package `see`](https://rdrr.io/cran/see/man/palette_okabeito.html). (Primary page: jfly.uni-koeln.de/color, not fetched.)
- Paul Tol qualitative schemes and their status: — [Paul Tol's notes](https://sronpersonalpages.nl/~pault/)
  - Bright, 7 colors, "colour-blind safe": #4477AA #EE6677 #228833 #CCBB44 #66CCEE #AA3377 #BBBBBB.
  - High-contrast, 3 colors, "colour-blind safe and optimized for contrast": #004488 #DDAA33 #BB5566.
  - Vibrant, 7 colors, "equally colour-blind safe": #EE7733 #0077BB #33BBEE #EE3377 #CC3311 #009988 #BBBBBB.
  - Muted, 9 colors, colour-blind safe "but lacking a clear red or medium blue", with pale grey #DDDDDD for bad data: #CC6677 #332288 #DDCC77 #117733 #88CCEE #882255 #44AA99 #999933 #AA4499.
  - Light, 9 colors, "reasonably distinct in both normal and colour-blind vision"; Pale is "not very distinct"; Dark has "only some cost" for color-blind people.
- The C4 model: "make sure that any colour coding is consistent (within and across diagrams)". — [c4model.com notation](https://c4model.com/diagrams/notation)

**Cognitive dimensions of notations (Green 1989; Green and Petre 1996)**
- The 14 original dimensions: abstraction gradient, closeness of mapping, consistency, diffuseness/terseness, error-proneness, hard mental operations, hidden dependencies, juxtaposability, premature commitment, progressive evaluation, role-expressiveness, secondary notation and escape from formalism, viscosity (knock-on, repetition, scope), visibility. — [Wikipedia: Cognitive dimensions of notations](https://en.wikipedia.org/wiki/Cognitive_dimensions_of_notations)
- Green and Petre (1996) is the most detailed published form of the framework, applied to visual programming. Secondary notation includes layout and color. — [Green and Blackwell tutorial](https://www.cl.cam.ac.uk/~afb21/CognitiveDimensions/CDtutorial.pdf); [Wikipedia](https://en.wikipedia.org/wiki/Cognitive_dimensions_of_notations)

### Inferences
Rules that the team can adopt for each diagram kind (each rule comes from the findings above):
1. **Write a symbol table for each kind.** List each element kind and each relationship kind with exactly one visual form (semiotic clarity). Check the table for the four anomalies: two kinds with one form (overload), one kind with two forms (redundancy), a form with no kind (excess), a kind with no form (deficit).
2. **Make shape the first difference between element kinds.** Make line style (solid, dashed, dotted) plus arrowhead the first difference between relationship kinds. Use color hue only as a redundant second channel, because UML-style output and printouts can lose color, and hue is not ordered.
3. **Keep each visual variable to about six values in one kind.** Examples: at most 6 node shapes, 6 hues, 3 line styles, about 6 arrowheads. If a kind needs more element kinds, combine two variables (shape × fill) or move the difference to text (a `«stereotype»` label), as Moody's "symbol deficit" strategy says.
4. **Do not use a label alone to tell two kinds apart.** Text has zero visual distance. Use text for names, multiplicities, and stereotypes (dual coding), not as the only difference.
5. **Use one palette for all kinds.** Use Okabe-Ito (8) or Tol Bright/Vibrant (7) for categorical hue. Use a pale grey for "unknown", "external", or "out of scope". Keep one hue for one meaning in all kinds (C4 rule).
6. **Use value (light/dark) or size for an ordered property**, for example the depth in a hierarchy or the number of calls. Do not use hue for an ordered property.
7. **Give each kind a complexity mechanism**: groups (clusters/subgraphs), collapse to one node, and a limit of about 7±2 top-level elements in a default view. The Graph Explorer groups and the hide feature map to Moody's complexity management.
8. **Give each kind an integration mechanism**: the same element has the same form in all views, and a view can show the context (the external neighbors in pale grey).
9. **Give two dialects when the audience differs** (cognitive fit). Example: an "overview" style with icons and few arrowheads, and a "precise" style with all UML arrowheads and multiplicities.
10. **Use the cognitive dimensions as a review list for the editor**, not only for the picture. Viscosity (cost of a change of kind), hidden dependencies (a style that comes from a kind far away), and premature commitment (the user must pick a kind before the first node) apply to a "diagram kind" layer.

### Gaps
- I did not read the full text of Moody (2009). The "6 categories" and "7 +/- 2 elements" numbers come from a course summary, not from the paper. Verify them in the paper before a quote.
- I did not find a primary empirical study on how many node shapes users can tell apart in software diagrams specifically. The 4–7 figure is the general absolute-judgment result.
- I did not fetch the Okabe-Ito primary page (jfly.uni-koeln.de/color). The hex values agree in all secondary sources that I saw.
- ColorBrewer qualitative schemes were not checked in this pass.

## 2. How do existing tools separate the semantic model, the view, and the style?

### Takeaway
The common pattern: a model with typed elements (a kind or tags), views that select parts of the model, and a style sheet that matches elements by kind, tag, or class, with a cascade and an override order. Structurizr and LikeC4 are the nearest examples of a "diagram kind" layer. Cytoscape.js, Graphviz (SVG `class` plus gvpr), Mermaid `classDef`, D2 classes, and PlantUML `<style>` show the style-sheet part only.

### Cited Findings

**Structurizr**
- The `model` block defines elements and relationships. The `views` block defines diagrams that refer to them, and it also holds the styles, themes, and terminology. A view uses `include` and `exclude`; `autoLayout` sets the rank direction (`tb`, `bt`, `lr`, `rl`). — [Structurizr DSL language reference](https://docs.structurizr.com/dsl/language)
- Each element gets the tag `Element` plus a type tag (`Person`, `Software System`, `Container`, `Component`, `Deployment Node`, `Infrastructure Node`, ...). Each relationship gets `Relationship`. Users add their own tags. — [Structurizr DSL](https://docs.structurizr.com/dsl/language)
- Element style (`element <tag> { ... }`): `shape` (Box, RoundedBox, Circle, Ellipse, Hexagon, Diamond, Cylinder, Bucket, Pipe, Person, Robot, Folder, WebBrowser, Window, Terminal, Shell, MobileDevicePortrait, MobileDeviceLandscape, Component), `icon`, `width`, `height`, `background`, `color`, `stroke`, `strokeWidth` (1–10), `fontSize`, `border` (solid, dashed, dotted), `opacity` (0–100), `metadata`, `description`, `properties`. — [Structurizr DSL](https://docs.structurizr.com/dsl/language)
- Relationship style (`relationship <tag> { ... }`): `thickness`, `color`, `style` (solid, dashed, dotted), `routing` (Direct, Orthogonal, Curved), `jump`, `fontSize`, `width`, `position` (0–100), `opacity`. Styles can sit in `light { }` and `dark { }` blocks. Themes load by name, URL, or file. — [Structurizr DSL](https://docs.structurizr.com/dsl/language)
- Structurizr "purposely uses a very simple and constrained notation consisting of boxes and unidirectional arrows". "Element and relationship styles are associated with a single tag". "As with CSS, styles cascade according to the order in which they are added." — [Structurizr notation](https://docs.structurizr.com/server/diagrams/notation)
- Structurizr says element styles "may not be fully supported" by its PlantUML and Mermaid exports. — [Structurizr DSL](https://docs.structurizr.com/dsl/language)

**LikeC4**
- "In the `specification`, you define your notation": element kinds, relationship kinds, tags, and custom colors. An element kind can set a default `title`, `description`, `technology`, `notation`, and `style { shape ... }`. — [LikeC4 specification](https://likec4.dev/dsl/specification/)
- Relationship kinds set tags, properties, and styles (`line`, `color`). Each relationship of the kind inherits them and can override them; tags merge. The model uses the kind with a dot: `ui .async backend`. — [LikeC4 specification](https://likec4.dev/dsl/specification/)
- Style locations: the element kind in the specification, the single element in the model (it overrides the kind), and the view (on top). — [LikeC4 styling](https://likec4.dev/dsl/styling/)
- Element shapes: `rectangle`, `component`, `storage`, `cylinder`, `browser`, `mobile`, `person`, `queue`, `bucket`, `document`, `agent`. Colors: `primary`, `secondary`, `muted`, `amber`, `blue`, `gray`, `green`, `indigo`, `red`, `sky`, `slate`, or custom colors. Sizes `xsmall`–`xlarge`; `border` dashed/dotted/solid/none; `multiple true`; icons from packs (`aws:`, `azure:`, `gcp:`, `tech:`, ...). — [LikeC4 styling](https://likec4.dev/dsl/styling/)
- Relationship `line`: `dashed` (default), `solid`, `dotted`. `head`/`tail`: `normal`, `onormal`, `diamond`, `odiamond`, `crow`, `vee`, `open`, `none` (head default `normal`, tail default `none`). — [LikeC4 styling](https://likec4.dev/dsl/styling/)
- "A view is a projection of the model: it picks elements and relationships from the model". Views use predicates such as `include *`, `include cloud.backend`, `include * -> some.backend`; style rules such as `style * { color muted }`; "The predicates and style rules of extended views are applied after the ones from ancestors." Views can set `routing ortho`. — [LikeC4 views](https://likec4.dev/dsl/views/)
- LikeC4 derives custom colors into a palette, because nodes and edges need fill, border, and text colors. — [LikeC4 specification](https://likec4.dev/dsl/specification/)

**Cytoscape.js**
- Element JSON: `group`, `data` (with `id`, `source`, `target`, `parent`), and `classes`. The docs say "DO NOT USE THE `style` FIELD UNLESS ABSOLUTELY NECESSARY" and "USE THE STYLESHEET INSTEAD"; stylesheets "separate presentation from data in a rendering agnostic manner". — [Cytoscape.js docs](https://js.cytoscape.org/)
- A stylesheet is a list of `{ selector, style }` rules. Selectors include `node`, `edge`, `#id`, `.class`, and data filters such as `[weight > 50]`. Mappers such as `'label': 'data(id)'` read values from data. Compound nodes come from the `parent` field, and a parent's size comes from its children. — [Cytoscape.js docs](https://js.cytoscape.org/)

**Eclipse GLSP (on Sprotty)**
- The client maps a model type string to a model class and a view: `configureModelElement(context, "label:custom", GLabel, GLabelView);`. Default types such as `DefaultTypes.NODE_RECTANGLE` map to `RectangularNode` and `RectangularNodeView`. — [GLSP rendering docs](https://eclipse.dev/glsp/documentation/rendering/)
- Graphical model elements carry a `cssClasses` list; plain CSS such as `.my-custom-class.sprotty-label` styles them. The client renders "the GModel that has been generated on the server from the source model". — [GLSP rendering docs](https://eclipse.dev/glsp/documentation/rendering/)

**Graphviz**
- `class`: "Classnames to attach to the node, edge, graph, or cluster's SVG element." SVG output only. It works with the `stylesheet` attribute; "Multiple space-separated classes are supported." — [Graphviz `class`](https://graphviz.org/docs/attrs/class/)
- gvpr is "a graph stream editor inspired by awk". It visits each node and edge and applies predicate-action rules in order. Example from the man page: `gvpr -c 'N[color=="blue"]{color = "red"}' file.gv`. A program has `BEGIN`, `BEG_G`, `N`, `E`, `END_G`, `END` clauses. — [gvpr(1) man page](https://graphviz.org/pdf/gvpr.1.pdf)

**D2**
- Classes "aggregate attributes and reuse them". An object's own attribute overrides the class attribute. Several classes apply "left-to-right". Each class goes into the SVG as a `class` attribute, for CSS or JavaScript. — [D2 classes](https://d2lang.com/tour/classes)

**Mermaid**
- `classDef name fill:...,stroke:...` defines a class; `class nodeId name` or `A:::name` applies it; a class named `default` applies to all nodes without a class; `linkStyle n ...` styles edges by their index. The docs warn that external CSS on nodes is not reliable. — [Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)
- In class diagrams, `cssClass "id1,id2" name` and `class X:::name` apply a `classDef`; notes and namespaces cannot have their own style. — [Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)

**PlantUML**
- `<style>` came in version `1.2019.9` and is now the preferred style system; "Skinparam is being phased out". Selectors go by diagram type and element type (for example `sequenceDiagram { actor { FontColor Blue } }`). A stereotype style is `.myStyle { ... }`, applied as `<<myStyle>>`; `hide stereotype` hides the label but keeps the style. Properties include `BackGroundColor`, `LineColor`, `LineThickness`, `LineStyle`, `RoundCorner`, `FontColor`, `FontSize`. — [PlantUML style evolution](https://plantuml.com/style-evolution)

**Kroki**
- Kroki is an HTTP gateway for many renderers: GraphViz, Mermaid, PlantUML, C4 with PlantUML, Structurizr, D2, BPMN, Excalidraw, Nomnoml, Pikchr, Vega, WaveDrom, and more. Requests: `GET /graphviz/svg/<deflate+base64>`, or `POST /` with JSON `diagram_source`, `diagram_type`, `output_format`. It is MIT-licensed and can be self-hosted. — [kroki.io](https://kroki.io/)

### Inferences
- **Comparison of the mechanisms:**

  | Tool | Kind declaration | Style attaches by | Cascade / precedence | Model and view separate? |
  |---|---|---|---|---|
  | Structurizr | fixed C4 types + tags | one tag per style | order of definition (CSS-like) | yes (`model` / `views`) |
  | LikeC4 | `specification { element k; relationship r; tag t }` | kind, element, view predicate | view > element > kind; extended views after ancestors | yes (`model` / `views`) |
  | Cytoscape.js | free `data` fields + `classes` | CSS-like selectors on data and class | stylesheet order | data vs stylesheet |
  | GLSP / Sprotty | `type` string (`node:task`) | type → view class; `cssClasses` | CSS | source model → GModel |
  | Graphviz | none (free attributes) | `class` (SVG) + `stylesheet`; gvpr rules | gvpr rule order | no |
  | D2 | none | `class` / `classes` | object > classes, left to right | no |
  | Mermaid | none (class diagram: `<<annotation>>`) | `classDef` / `:::` | later style wins, `default` class | no |
  | PlantUML | `<<stereotype>>` | `<style>` selectors, `.stereo` | CSS-like | no |

- **A design for Graph Explorer that follows the best of these:** a kind specification (element kinds, relationship kinds, tags, allowed connections, default style, a `notation` text) like LikeC4; a model of typed nodes, arrows, and groups; views as predicates; and a style sheet with selectors on kind, tag, and attributes like Cytoscape.js. Use a fixed precedence: kind default < tag style < view rule < element override. LikeC4 and D2 show that users expect "the element wins over the class".
- **The kind layer fits between the extractor and the renderer** of ADR 0002 (`docs/adr/0002-data-source-extractor-renderer.md`): the extractor gives a graph, the kind layer assigns roles and resolves styles, and the renderer draws. Thus one kind can target Graphviz and Mermaid.
- **For DOT output, put the kind into `class`** (for example `class="kind-component tag-external"`). The SVG then carries the role, and Graph Explorer can style or select by role in the canvas with CSS. gvpr shows that a "style sheet for DOT" is a set of predicate-action rules on attributes; Graph Explorer can implement the same idea in Scala without gvpr.
- **For Mermaid output, map each kind to one `classDef`** and emit `:::kind` on each node. Mermaid has no kind concept, so the kind must also stay in a place that survives a round trip (see section 3).
- Kroki is useful only as a server-side render gateway for formats that Graph Explorer does not render itself (PlantUML, Structurizr, D2). It adds no model or style layer.

### Gaps
- yFiles (its graph model with "styles" per item) and mxGraph/draw.io style strings were not checked; the draw.io style reference URL returned 404.
- D2 themes and the D2 `vars`/globs features were not checked.
- I did not read the Sprotty docs directly; the GLSP page shows the same type-to-view pattern with `sprotty-*` CSS classes.
- The LikeC4 page "Styles in views" (`style element.kind = x { }` and similar predicates) was not fetched; only `style * { }` is confirmed.
- I found no statement on how Structurizr resolves two styles when an element has two tags, other than "cascade according to the order in which they are added".

## 3. Ontology and metamodel ideas: is there a lightweight standard for a typed graph schema?

### Takeaway
No lightweight standard for a typed diagram schema (kinds plus allowed connections) appears to exist that diagram tools share. UML profiles (stereotypes) and ArchiMate are heavy metamodels. GraphML, JSON Graph Format, and Cytoscape.js give untyped attribute containers. LikeC4's `specification` and Structurizr's type tags are the most practical models to copy.

### Cited Findings
- A UML profile "provides a generic extension mechanism for customizing UML models for particular domains and platforms". It consists of "stereotypes, tag definitions, and constraints", and its extensions "refine standard semantics in strictly additive manner". SysML and MARTE are standard profiles. — [Wikipedia: Profile (UML)](https://en.wikipedia.org/wiki/Profile_(UML))
- ArchiMate 3.2 (October 2022) has layers (business, application, technology, physical, strategy, motivation, implementation and migration) and aspects (active structure, behavior, passive structure). Relationships fall into structural, dependency, dynamic, and other categories. "Structural elements are assigned to behavioral elements, to show who or what displays the behavior." — [Wikipedia: ArchiMate](https://en.wikipedia.org/wiki/ArchiMate)
- JSON Graph Format "is focused on capturing basic graph structure in a convenient to use format". It allows "metadata objects in the graph, nodes and edges" for layout, style, or results. It uses JSON Schema (V2 and V1), and "Sub-specifications may be used that validate against the master specification" (for example the BEL JGF child schemas). — [jsongraphformat.info](https://jsongraphformat.info/)
- GraphML covers directed, undirected, mixed graphs and hypergraphs, plus application-specific attributes. yEd uses GraphML but does not support ports or hypergraphs, and has limited nested-graph support. — [Wikipedia: GraphML](https://en.wikipedia.org/wiki/GraphML)
- Cytoscape.js keeps user data in `data` and categories in `classes`; compound nesting is `data.parent`. — [Cytoscape.js docs](https://js.cytoscape.org/)
- Structurizr gives each element an implicit type tag (`Person`, `Container`, ...); LikeC4 declares element and relationship kinds in `specification`; GLSP uses type strings such as `"node:expandable"`. — [Structurizr DSL](https://docs.structurizr.com/dsl/language); [LikeC4 specification](https://likec4.dev/dsl/specification/); [GLSP rendering](https://eclipse.dev/glsp/documentation/rendering/)
- Mermaid class diagrams accept annotations such as `<<interface>>`, `<<Abstract>>`, `<<Service>>`, `<<enumeration>>` (UML stereotype notation). — [Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)

### Inferences
- **A minimal "kind schema" for Graph Explorer** (a synthesis; no standard defines it):
  - `elementKinds`: name, parent kind (optional), allowed as group (yes/no), default style, `notation` text for the legend.
  - `relationshipKinds`: name, allowed (source kind, target kind) pairs, directed or not, default style (line, head, tail), `notation` text.
  - `tags`: name, style delta.
  - `attributes`: per kind, the key, the type, and a default, as GraphML `<key for="node" attr.type=...>` does (GraphML details not verified in this pass; see Gaps).
  - A validation rule: an arrow whose (source kind, target kind) pair is not in its relationship kind gives a warning. This is the "type graph" idea of graph-rewriting theory, and the ArchiMate "allowed relationships" table is a large instance of it.
- **Keep the kind in the source file**, so that the file stays the only copy (ADR 0001). In DOT, a node can carry a free attribute such as `kind="component"` plus `class="kind-component"`. In Mermaid, the only places are the `:::kind` class, a class-diagram `<<annotation>>`, or a comment/front matter. Graphviz keeps unknown attributes in DOT output in my experience, but I did not verify this in the docs in this pass.
- Keep the number of kinds per diagram kind small (section 1, rule 3). ArchiMate spreads its element types over seven layers and three aspects. That size breaks graphic economy for one diagram, so use ArchiMate as a source of names and allowed connections, not as a template.

### Gaps
- The GraphML primer was not reachable (the graphml.graphdrawing.org certificate failed, and graphml.ethz.ch showed a maintenance notice on 2026-11-29). The `<key>`/`<data>` details above come from memory and are not verified.
- The ArchiMate 3.2 specification (relationship notation and the Appendix B table of allowed relationships) needs a login at pubs.opengroup.org; not read.
- I did not retrieve a primary source on typed graphs / type graphs in graph rewriting (for example Ehrig et al.). The link to the "kind schema" is my inference.
- I found no "OpenAPI for diagrams" standard.

## 4. DOT (Graphviz) as a target: which features matter, and what are the limits?

### Takeaway
DOT has the full UML arrowhead vocabulary (by its arrow grammar), many node shapes, HTML-like labels with ports, clusters, and SVG classes. The main limits: `splines=ortho` ignores ports and (in dot) edge labels; `compound`, `lhead`, `rank`, and the path sharing of `concentrate` work only in `dot`. Apart from `dot`, the docs name `osage` and `patchwork` as cluster layouts, and `fdp` can route edges around clusters (`splines=compound`).

### Cited Findings
**Arrowheads**
- Primitive shapes: `box`, `crow`, `curve`, `icurve`, `diamond`, `dot`, `inv`, `none`, `normal`, `tee`, `vee`. Modifiers: `o` (open, not filled), `l`/`r` (keep only the left/right half). `o` applies to box, diamond, inv, normal, dot; `l`/`r` apply to box, diamond, inv, normal, crow, curve, icurve, tee, vee. — [Graphviz arrow shapes](https://graphviz.org/doc/info/arrows.html)
- Grammar: one to four shapes; "The first shape is closest to the node"; the last cannot be `none`. There are 42 single-shape variants and 3,111,696 combinations. — [Graphviz arrow shapes](https://graphviz.org/doc/info/arrows.html)
- `ediamond`, `open`, `halfopen`, `empty`, `invempty` are "shapes supported as special cases for backward-compatibility". — [Graphviz arrowType](https://graphviz.org/docs/attr-types/arrowType/)

**UML drawing conventions (the targets of the mapping)**
- Association: "a solid line"; navigability: an open arrowhead at the reachable end. Aggregation: "hollow diamond shape on the containing class". Composition: "filled diamond shape on the containing class end". Generalization: "hollow triangle shape on the superclass end". Realization: dashed line with a "hollow triangle shape on the interface end". Dependency: "a dashed line with an open arrow that points from the client to the supplier". Multiplicity: `0..1`, `1`, `0..*`/`*`, `1..*`. Visibility: `+ - # ~`. — [Wikipedia: Class diagram](https://en.wikipedia.org/wiki/Class_diagram)

**Node shapes and labels**
- Shapes include box, ellipse, circle, point, diamond, trapezium, parallelogram, house, hexagon, octagon, doublecircle, Mdiamond, Msquare, cylinder, note, tab, folder, box3d, component, underline, plain, plaintext, none, star, and synthetic-biology shapes (promoter, cds, terminator, ...). — [Graphviz node shapes](https://graphviz.org/doc/info/shapes.html)
- Node `style` values: filled, invisible, diagonals, rounded, dashed, dotted, solid, bold. — [Graphviz node shapes](https://graphviz.org/doc/info/shapes.html)
- "The record-based shape has largely been superseded and greatly generalized by HTML-like labels." The docs suggest `shape=none, margin=0` plus an HTML-like label instead of `shape=record`. Records have "problems using non-trivial edges (edges with ports or labels) between adjacent nodes on the same rank". — [Graphviz node shapes](https://graphviz.org/doc/info/shapes.html)
- HTML-like labels: TABLE, TR, TD, HR, VR, FONT, BR, IMG, B, I, U, O, SUB, SUP, S. `PORT` on TABLE or TD "attaches a portname to the object", so an edge end attaches directly to that cell. — [Graphviz node shapes](https://graphviz.org/doc/info/shapes.html)

**Ports**
- `portPos` is `portname(:compass_point)?` or `compass_point`; compass points `n, ne, e, se, s, sw, w, nw, c, _`. Use `headport`/`tailport` or inline `node1:port1 -> node2:port5:nw`. A port named like a compass point hides that compass point. — [Graphviz portPos](https://graphviz.org/docs/attr-types/portPos/)

**Edges, routing, and labels**
- `splines`: `true`/`spline`, `false`/`line`, `none`/`""`, `polyline`, `ortho`, `curved`; `compound` for fdp. For `ortho`: "Currently, the routing does not handle ports or, in dot, edge labels." — [Graphviz splines](https://graphviz.org/docs/attrs/splines/)
- `xlabel` labels "are added after all nodes and edges have been placed"; they do not overlap nodes or labels, so some can be dropped unless `forcelabels=true`. xlabel helps "in dot to avoid the occasional problem when the use of edge labels distorts the layout". — [Graphviz xlabel](https://graphviz.org/docs/attrs/xlabel/)
- `concentrate=true` "merges multiedges into a single edge and causes partially parallel edges to share part of their paths"; the path sharing "is not yet available outside of `dot`"; it "Only works for non-contiguous nodes". — [Graphviz concentrate](https://graphviz.org/docs/attrs/concentrate/)

**Clusters and ranks**
- `compound=true`: "If true, allow edges between clusters." dot only. — [Graphviz compound](https://graphviz.org/docs/attrs/compound/)
- `lhead`: with `compound=true`, "the edge is clipped to the boundary of the cluster" when lhead names a cluster that contains the head. dot only. — [Graphviz lhead](https://graphviz.org/docs/attrs/lhead/)
- `rank` on a subgraph: `same`, `min`, `source`, `max`, `sink`. dot only. — [Graphviz rank](https://graphviz.org/docs/attrs/rank/)

**Layout engines**
- `dot` (layered drawings of directed graphs), `neato` (spring model), `fdp` (force-directed), `sfdp` (scalable force-directed), `circo` (circular), `twopi` (radial), `osage` ("draws clustered graphs"), `patchwork` ("squarified treemap" of a clustered graph), `nop`/`nop2` (pretty-print; nop2 keeps positions). — [Graphviz layouts](https://graphviz.org/docs/layouts/)
- The latest stable version on the download page is 16.1.2. — [Graphviz download](https://graphviz.org/download/)

### Inferences
**UML relationship → DOT edge attributes.** Convention: draw the DOT edge in the UML direction (client → supplier, child → parent, part → whole) unless the row says otherwise. The arrowhead names follow the Graphviz grammar above.

| UML relationship | UML drawing | DOT attributes | Mermaid classDiagram | LikeC4 |
|---|---|---|---|---|
| Generalization (inheritance) | solid line, hollow triangle at superclass | `arrowhead=onormal` (old alias `empty`) | `Super <\|-- Sub` | `line solid; head onormal` |
| Realization (implements) | dashed line, hollow triangle at interface | `style=dashed, arrowhead=onormal` | `Iface <\|.. Impl` | `line dashed; head onormal` |
| Dependency (uses) | dashed line, open arrow client → supplier | `style=dashed, arrowhead=vee` (old alias `open`) | `Client ..> Supplier` | `line dashed; head vee` |
| Association, navigable | solid line, open arrow at reachable end | `arrowhead=vee` | `A --> B` | `line solid; head vee` |
| Association, not navigable | solid line | `dir=none` | `A -- B` | `head none` |
| Aggregation | solid line, hollow diamond at whole | edge part → whole: `arrowhead=odiamond`; or edge whole → part: `dir=back, arrowtail=odiamond` | `Whole o-- Part` | `tail odiamond; head none` (edge whole → part) |
| Composition | solid line, filled diamond at whole | as aggregation with `diamond` | `Whole *-- Part` | `tail diamond; head none` |
| Multiplicity | text at the ends | `taillabel="1", headlabel="0..*"` (attributes not checked in this pass) | `A "1" --> "*" B` | in the label |
| Stereotype | `«name»` above the name | HTML-like label row, or `class="stereo-name"` | `<<name>>` | element kind |

- **Rank direction matters for hierarchies.** `dot` ranks along the edge direction, so child → parent edges put the superclass at the bottom in `rankdir=TB`. To put superclasses on top, write the edge parent → child with `dir=back, arrowtail=onormal`. Graph Explorer can do this in the renderer, so the model keeps the UML direction.
- **ER (crow's foot) from the grammar** ("first shape is closest to the node"): exactly one `teetee`; zero or one `teeodot`; one or many `crowtee`; zero or many `crowodot`. Verify each glyph in a render before adoption.
- **Call graph vocabulary in DOT** (meanings from go-callvis, section 7): static call `style=solid`; dynamic call `style=dashed`; external call a second color; exported function `penwidth=2` (bold border); anonymous function `style=dotted`. By the arrow grammar, "arrow with a circle" can be `normalodot` and "arrow with a diamond" can be `normalodiamond` (the first shape touches the node). I did not check the real attribute values that go-callvis emits.
- **Architecture element kinds → DOT shapes:** service/component `component` or `box, style=rounded`; database `cylinder`; package/module `folder` or `tab`; note `note`; node/device `box3d`; external system `box, style=dashed` with grey fill. DOT has no `person`, `queue`, or `browser` shape; use an HTML-like label with `IMG`, or a Unicode icon in the label.
- **Process kinds → DOT shapes:** process `box`; event/terminal `box, style=rounded`; decision `diamond`; data I/O `parallelogram`; start `circle`; end `doublecircle`; store `cylinder`; fork/join a small filled `box` with an empty label. DOT has no stadium, document-wave, or manual-input shape.
- **Ports:** use HTML-like labels with `PORT` (not records) for class compartments and for typed process ports. Do not combine ports with `splines=ortho`; use `splines=polyline` or the default spline when the diagram has ports or edge labels.
- **Clusters:** keep `layout=dot` for any kind with groups and inter-group arrows (`compound`/`lhead`/`ltail`). Use `osage` or `patchwork` only for a group overview with no meaningful arrows. Use `neato`/`sfdp` for large call graphs without groups.
- **Edge labels:** prefer `xlabel` for long labels in `dot` when the plain `label` distorts the ranks; accept that some xlabels can drop unless `forcelabels=true`.

### Gaps
- I did not check the attribute pages for `headlabel`, `taillabel`, `ltail`, `newrank`, `clusterrank`, `headclip`, `samehead`, `group`, `ordering`.
- I did not find an official statement on the quality of nested-cluster layout in `dot`, or a list of open `ortho` bugs. The only official limit seen is the `splines` note on ports and labels.
- The release date of Graphviz 16.1.2 and the changes since 2025 were not checked.
- The `splines` page does not list which engines support `ortho`.

## 5. Mermaid as a target: which diagram types fit, and what are the limits?

### Takeaway
For the four kinds: `classDiagram` covers type hierarchies (it is the only Mermaid type with UML arrowheads); `flowchart` covers call graphs and typed process diagrams (semantic shapes since v11.3.0, but only arrow/circle/cross heads); architecture diagrams fit `flowchart` with `classDef`, or `architecture-beta` (sides and icons, beta). Mermaid C4 has no automatic layout and no legend. Since v12.0.0, ELK is bundled and is the default layout for flowchart, class, state, ER, requirement, and other diagrams.

### Cited Findings
**Layout (v12)**
- Layouts: `elk` (default), `dagre` (previous default), `grid`, `cose-bilkent`, `layered` (beta, v12.3.0+), `tidy-tree`. Since v12.0.0, ELK "is now part of `mermaid` itself and registered automatically, so `layout: elk` works with no setup". Before v12.0.0 it was the separate `@mermaid-js/layout-elk` package. The tiny build omits ELK and falls back to Dagre. ELK is the default for flowchart, state, class, entity relationship, requirement, use case, and agentflow diagrams. Docs version: 12.4.0. — [Mermaid layouts](https://mermaid.js.org/config/layouts.html)
- Select a layout with front matter: `config: layout: dagre`. — [Mermaid layouts](https://mermaid.js.org/config/layouts.html)

**Flowchart**
- Links: `-->`, `---`, `-.->` (dotted), `==>` (thick), `~~~` (invisible), `--o` (circle), `--x` (cross), `<-->`, `o--o`, `x--x`; extra dashes make a link longer. — [Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)
- Expanded node shapes `A@{ shape: rect }` since v11.3.0, with semantic names: Process `rect`, Event `rounded`, Terminal `stadium`, Subprocess `subproc`, Decision `diam`, Database `cyl`, Document `doc`, Multi-Document `docs`, Start `circle`/`sm-circ`, Stop `dbl-circ`/`fr-circ`, Junction `f-circ`, Data I/O `lean-r`/`lean-l`, Datastore `datastore`, Manual Input `sl-rect`, Card `notch-rect`, Folder `folder`, Cloud `cloud`, Fork/Join `fork`, Collate `hourglass`; plus `icon` and `image` shapes. — [Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)
- Edge IDs `e1@-->`; edge animation `e1@{ animate: true }`; per-edge curve `e1@{ curve: linear }` (v11.10.0+); step animation (v12.3.0+). — [Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)
- Subgraph direction: "If any of a subgraph's nodes are linked to the outside, subgraph direction will be ignored." Collapsible subgraphs `id@{ view: collapsed }` (v11.17.0+) redirect crossing edges to the collapsed node. — [Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)
- v12.0.0+: flowcharts use the `redux-color` theme, the `neo` look, and ELK by default; `defaultRenderer` was removed; `flowchart-elk` still works but is not needed. — [Mermaid flowchart](https://mermaid.js.org/syntax/flowchart.html)

**Class diagram**
- Relations: `<|--` inheritance, `*--` composition, `o--` aggregation, `-->` association, `--` link, `..>` dependency, `..|>` realization, `..` dashed link; two-way forms such as `<|--|>`; lollipop interfaces `bar ()-- foo`; cardinality `Customer "1" --> "*" Ticket`. — [Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)
- Annotations `<<interface>>` etc.; namespaces, nested by dots (`namespace Company.Engineering.Backend`) or by blocks; `hierarchicalNamespaces: false` gives flat boxes. Generics with `~` (`List~int~`); generics with commas are not supported. — [Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)
- Class diagrams default to the `redux-color` theme, the `neo` look, and ELK; `theme: default`, `look: classic`, `layout: dagre` restore the old look. — [Mermaid class diagram](https://mermaid.js.org/syntax/classDiagram.html)

**Architecture (`architecture-beta`)**
- Since v11.1.0, beta: "the syntax may still change in a backwards-incompatible way". Groups (`group api(cloud)[API]`, nested with `in`), services (`service db(database)[DB] in api`), junctions, and edges with sides: `db:R -- L:server`, `subnet:R --> L:gateway`. `{group}` lets an edge leave a group; a group ID cannot be an edge end. `align row|column` (v11.16.0+). Default icons `cloud`, `database`, `disk`, `internet`, `server`; iconify packs such as `logos:aws-lambda`. — [Mermaid architecture](https://mermaid.js.org/syntax/architecture.html)
- Layout: fcose (force-directed, cytoscape.js-fcose) with `seed` for repeatable output; siblings at the same logical position can overlap (issue #6120). — [Mermaid architecture](https://mermaid.js.org/syntax/architecture.html)

**C4**
- C4Context, C4Container, C4Component, C4Dynamic, C4Deployment; syntax "compatible with plantUML". "The layout does not use a fully automated layout algorithm"; position depends on statement order; no plan for `Lay_U/D/L/R`. Legend, sprites, tags, links, `AddElementTag`, and `AddRelTag` are in the "not supported in the short term" list. "C4 diagram is fixed style". — [Mermaid C4](https://mermaid.js.org/syntax/c4.html)

**Block**
- `block` diagrams give "the author full control over where the shapes are positioned": `columns N`, spans `b:2`, nested `block:ID ... end`, `space`, block arrows; edges `A-->B`; `style` and `classDef`. — [Mermaid block](https://mermaid.js.org/syntax/block.html)

### Inferences
- **Kind → Mermaid diagram type:**
  - Type hierarchy → `classDiagram` (full UML heads, `<<stereotype>>`, namespaces as groups).
  - Call graph → `flowchart` (solid `-->` static, dotted `-.->` dynamic, thick `==>` hot path; `--o`/`--x` for two more call kinds; subgraphs for packages).
  - Typed process diagram → `flowchart` with the v11.3.0+ semantic shapes; this vocabulary is the best fit Mermaid has for process kinds.
  - Architecture → `flowchart` + `classDef` per kind (ELK layout, nested subgraphs, auto layout), or `architecture-beta` when icons and side ports matter. Avoid Mermaid C4 for generated diagrams: it has no automatic layout, no tags, and no legend.
- **Arrowhead loss:** flowchart cannot draw a hollow triangle or a diamond. A UML kind that renders to a flowchart must move the meaning to line style plus a label or `linkStyle` color. Prefer the classDiagram target for any UML relationship kind.
- **Ports:** Mermaid has no general ports. Only `architecture-beta` has sides (`L/R/T/B`). A "typed process" kind with ports must target DOT (HTML-like labels) or a Graph Explorer renderer on ELK.
- **Nested groups:** ELK (now the default) handles nested subgraphs better than dagre, but subgraph `direction` still drops when any node links outside. A kind layer must not depend on per-group direction in Mermaid.
- **Style:** Mermaid styles only through `classDef`/`style`/`linkStyle` (CSS-like properties) and themes. `linkStyle` uses edge indices, so a generator must emit it after the edges, in order. Edge IDs (`e1@`) give a stable handle for per-edge settings.
- **Version pins:** expanded shapes need v11.3.0+, per-edge curves v11.10.0+, collapsed subgraphs v11.17.0+, ELK by default v12.0.0+. A Graph Explorer that bundles Mermaid must pin at least v12 to get these defaults.

### Gaps
- I did not fetch the `packet` diagram page or check its version and status.
- The ELK options for Mermaid (`mergeEdges`, `nodePlacementStrategy`, `cycleBreakingStrategy`) are not on the layouts page; not verified.
- I did not check what the "v13 Alpha" changes.
- The version that introduced `block` diagrams was not stated on the page.

## 6. Alternative layout engines: which one handles ports, nested groups, and orthogonal routing best?

### Takeaway
ELK Layered (elkjs) is the strongest open choice for ports, compound graphs with cross-hierarchy edges, and orthogonal routing (its default). Dagre is fast and simple but has no documented ports. D2's TALA adds per-container direction and position locks but is D2-specific. Graphviz `dot` has the most cluster features of the Graphviz engines (`compound`, `lhead`, `rank` are dot only), but its `ortho` mode does not handle ports.

### Cited Findings
- ELK Layered "Arranges as many edges as possible into one direction by placing nodes into subsequent layers"; it suits block diagrams such as "actor-oriented models or circuit schematics". "Edges are connected to nodes over ports"; with orthogonal routing, "arbitrary port constraints are respected". Default routing is `ORTHOGONAL`; it also supports straight and spline routes. Features: self loops, multi-edges, edge labels, ports, compound edges, clusters. "full layout of compound graphs with cross-hierarchy edges is supported" when the hierarchy option is on at the top level. — [ELK Layered reference](https://eclipse.dev/elk/reference/algorithms/org-eclipse-elk-layered.html)
- `hierarchyHandling`: `INCLUDE_CHILDREN` lays out a node with all descendants in one run, which "may allow cross-hierarchical edges to be laid out properly"; `SEPARATE_CHILDREN` starts a new run; `INHERIT` at the root means `SEPARATE_CHILDREN`. — [ELK hierarchyHandling](https://eclipse.dev/elk/reference/options/org-eclipse-elk-hierarchyHandling.html)
- A comparison in the Stately graph package: in ELK "hierarchy and ports are first-class", edges are `'orthogonal'`, and ELK is the only engine there that returns child coordinates relative to the parent. Dagre and Cytoscape support compound graphs but emit absolute coordinates; dagre gives `'polyline'` edges and suits "quick synchronous DAG layout". Its Graphviz adapter throws on compound graphs (a limit of that adapter, not of Graphviz). — [Stately graph layout docs](https://prod.stately.ai/docs/packages/graph/layout)
- A Dart port of ELK says elkjs 0.9.3 ignores nested directions under one hierarchy-handling mode (search snippet; secondary). — [pub.dev elk](https://pub.dev/documentation/elk/latest/)
- D2: dagre is the default; ELK is "More mature than dagre, better maintained"; TALA is "designed specifically for software architecture diagrams". Only TALA supports `near` to another object, locked `top`/`left` positions, and per-container directions. Container-to-descendant connections do not work in dagre. — [D2 layouts](https://d2lang.com/tour/layouts)
- Mermaid v12 bundles ELK and makes it the default for most graph diagrams. — [Mermaid layouts](https://mermaid.js.org/config/layouts.html)
- Graphviz `splines=ortho` "does not handle ports or, in dot, edge labels". — [Graphviz splines](https://graphviz.org/docs/attrs/splines/)

### Inferences
- **Ranking for the four kinds:** ports + nested groups + orthogonal: ELK Layered first; Graphviz `dot` second (good clusters, ports with splines, no ortho with ports); dagre third (no ports, weaker containers). TALA is strong for architecture but is tied to D2 (its license was not checked).
- Graph Explorer can use elkjs as a second layout for DOT and Mermaid graphs. Mermaid already uses it, so the two targets can share one layout engine for a kind with ports. Set `hierarchyHandling=INCLUDE_CHILDREN` at the root for any kind with arrows between groups.
- For typed process diagrams with ports, ELK's port constraints (side and order) are the feature that DOT and Mermaid do not have.

### Gaps
- MSAGL (Microsoft Automatic Graph Layout) and yFiles (commercial: hierarchic layout with port constraints and groups) were not checked in this pass.
- The port-constraint values of ELK (`FREE`, `FIXED_SIDE`, `FIXED_ORDER`, `FIXED_POS`) are not listed on the fetched page; from memory only.
- TALA licensing and price were not checked.
- I found no primary dagre documentation on ports.

## 7. Legends and keys: how do tools generate them, and what should a legend contain?

### Takeaway
Structurizr and LikeC4 make the legend from the styles and notation texts that the view uses. That is the right model: one legend entry for each (kind, style) pair that appears in the view, with the kind's notation text. Doxygen and go-callvis show fixed legends for a fixed vocabulary. Mermaid C4 has no legend.

### Cited Findings
- Structurizr: "Any styles that you use are shown on an automatically generated diagram key", opened with the info button or the `i` key. — [Structurizr notation](https://docs.structurizr.com/server/diagrams/notation)
- Structurizr's PlantUML exporter has a `c4plantuml.legend` option (default true) that adds the legend (search snippet). — [Structurizr PlantUML exporter](https://docs.structurizr.com/exporters/plantuml)
- LikeC4: "View notations (or key/legend) provide information about the meanings of shapes and styles." The feature is experimental. A global notation comes from `notation "Person, Customer"` in an element kind; local notations sit in view style predicates or `with { }` overrides. Precedence: override > style predicate > global notation. "Notations are not merged or grouped, the last one will be applied." "Relationship notations are in progress." — [LikeC4 notations](https://likec4.dev/dsl/views/notations/)
- C4 model: "Every diagram should have a title describing the diagram type and scope"; "Every diagram should have a key/legend explaining the notation being used" (shapes, colours, border styles, line types, arrow heads); "The type of every element should be explicitly specified"; "Every line should represent a unidirectional relationship"; "Every line should be labelled". — [c4model.com notation](https://c4model.com/diagrams/notation)
- Moody: if there are too many symbols, "a legend must be supplied", and this "Increases effort for processing". — [Waterloo slides on Moody](https://cs.uwaterloo.ca/~jmatlee/Teaching/CS846/Schedule/Jan30/Kevin.pdf)
- Mermaid C4: legend is in the "not supported in the short term" list. — [Mermaid C4](https://mermaid.js.org/syntax/c4.html)
- Doxygen graph meanings: white box = a class/struct/file; red border = "a node that has _more_ arrows than are shown!"; black box = the class shown now; dark blue arrow = include relation or public inheritance; dark green = protected inheritance; dark red = private inheritance; purple dashed = "usage" relation, labeled with the variables. — [Doxygen diagrams](https://www.doxygen.nl/manual/diagrams.html)
- go-callvis legend: package/type color blue = focused, green = stdlib, yellow = other; function border bold = exported, normal = unexported, dotted = anonymous; edge black = internal, brown = external; solid = static, dashed = dynamic; simple arrow = regular, arrow with circle = concurrent, arrow with diamond = deferred. — [go-callvis README](https://github.com/ondrajz/go-callvis)

### Inferences
- **Legend algorithm for Graph Explorer:** collect the distinct (element kind, resolved style) and (relationship kind, resolved style) pairs among the visible elements of the view; give one entry per pair, with a sample glyph drawn by the same renderer, and the `notation` text of the kind (fall back to the kind name). Omit kinds that the view does not show (Structurizr behavior). Add a row for "more arrows than shown" when a view hides arrows (Doxygen's red border idea).
- **Legend content rules:** title with the diagram kind and scope (C4); one entry per shape, color, border style, line style, and arrowhead that carries meaning; no entry for a style that carries no meaning (that is symbol excess); the same order and the same words in all views of a kind (cognitive integration).
- **Legend placement:** in DOT, render the legend as a separate cluster (for example `cluster_legend`) with an HTML-like TABLE, or as an overlay in the Graph Explorer canvas; the overlay keeps the source file free of generated content (ADR 0001). In Mermaid, the only option is a separate subgraph or a canvas overlay.
- The Doxygen and go-callvis legends show the vocabulary size of practical code diagrams: about 3 node colors, 3 border styles, 2 edge colors, 2 line styles, 3 arrowheads. That is inside Moody's "6 categories per variable".
- A legend does not fix a bad notation: Moody says it adds processing effort. Keep each kind small enough that a frequent user does not need the legend.

### Gaps
- I did not verify Doxygen's `GENERATE_LEGEND` option or its generated legend page; the fetched manual page does not mention it.
- I did not find how Structurizr orders or labels key entries, or whether the key can be customized.
- I did not check whether go-callvis renders the legend into its output images or only documents it in the README.
