# A setting says when it has an effect

Status: accepted (2026-11-29)

## The problem

The app shows many settings that have no effect in the current diagram, on the current element, or with the current engine. The person changes the value, and nothing changes on the canvas. Examples from use:

- In the Manual mode, Direction, Rank gap and Routing have no effect. Background has an effect.
- On some node shapes, Corner and Peripheries have no effect.
- In the Hierarchical engine, Orientation has no effect on the default node.
- With the Mermaid renderer, many shapes of the shape palette draw as a rectangle, and the palette never shows the shapes of Mermaid.

A study of the code and about 2,700 test renders (2026-11-28) found the causes:

1. **The app has no model of the context.** The only rule of this kind is `DotAttribute.validLayouts`, on three attributes (`rankdir`, `ranksep`, `constraint`). It reads the `layout` attribute of the source. In the Manual mode the drawing uses `neato`, and the source still says `dot`. With the Mermaid renderer there is no engine. So the rule is wrong in both cases.
2. **Each panel has its own ad-hoc rules.** Examples: `shapeIsNotPolygon` (Sides), `shapeIsPlainOrPlainText` (Border), and three different `labelRelatedHidden` rules. Some of them are wrong. For example, the Sides row shows for a node with no shape, and `shape=none` still shows the Border rows. A `.copy(hidden = …)` replaces the layout rule of a row; it does not combine with it.
3. **Two renderers already keep their own lists of what they draw, and the UI does not read them.** `FreeLayout` replaces or drops 13 graph attributes in the Manual mode. The Mermaid printer maps 11 shapes and a fixed set of styles.
4. **The `dot` engine of the app is a Scala port of Graphviz (`graphviz/`), not Graphviz.** The port ignores some settings that Graphviz draws (see "Gaps of the dot port" below). The other engines and the Manual mode use viz-js.
5. **The Diagram panel follows the source language, not the renderer that draws.** A DOT source drawn by Mermaid shows Engine and Rank gap. A Mermaid flowchart in the Manual mode shows the Mermaid theme and fonts, and Graphviz ignores them.

## The decision

One shared mechanism decides, for each setting that the UI offers, whether it has an effect in the current context. Every surface reads it: the selection toolbar, the Diagram panel, the shape palette, the engine and renderer menus, the commands, and the `gx` command line.

### Terms

- A **setting** is a thing that the person can change: an attribute row (`orientation`), one option of a row (the shape `star`, the engine `circo`), a renderer choice, or a command (Freeze).
- The **context** is what decides the effect of a setting (see below).
- The **effect** of a setting in a context is one of these:
  - `Applies`.
  - `Inactive(reason, fix)`. The reason is a short sentence for the person, and it is never empty. The fix tells the UI what to offer: `RemoveValue`, `Arrange` (leave the Manual mode), or a change of the engine or the shape.

### The context

```scala
enum Drawer:                                // what draws, after the renderer choice
  case GraphvizPort                         // the dot engine (the Scala port)
  case GraphvizViz(engine: Layout)          // neato, fdp, sfdp, twopi, circo, osage, patchwork (viz-js)
  case Mermaid
  case ThreeD
  case PlantUML                             // draws only a PlantUML source (M.17); not in Drawer.all
enum Mode:        case Auto, Manual
enum Language:    case Dot, MermaidFlowchart, RenderOnly
enum Kind:        case Node, Arrow, Group, Diagram, Cell
enum ShapeFamily: case Box, Polygon, Ellipse, Circle, Point, Plain, Record, Special   // see the node table

final case class Context(
    drawer:   Drawer,
    mode:     Mode,
    language: Language,
    kind:     Kind,
    shape:    Option[ShapeFamily],          // the effective shape of a node, also from `node [...]` and the theme
    value:    AttributeId => Option[String] // the effective values of the same element
)
```

One function gives the drawer from the source language, the selected renderer, the mode and the 3D switch. The renderer choice (`DiagramLanguages.rendererFor`) moves to shared code, so the UI, the renderer and the CLI use the same function. The Manual mode always gives `GraphvizViz(neato)`.

### Rules are data

A rule is a small value, not a function. It is a conjunction of conditions, and each condition is "this dimension of the context is in this set". The reason comes from the first condition that fails, in a fixed order of the dimensions (drawer, language, mode, kind, shape, value). Thus the most general reason wins: "The Manual mode places the nodes" comes before "Only a polygon reads Sides".

```scala
enum Rule:
  case Always
  case In[A](dim: Dim, allowed: Set[A], read: Context => A, why: A => Reason, fix: A => Fix)
  case All(rules: List[Rule])
  case Any(rules: List[Rule])

// combinators
def drawers(ds: Drawer => Boolean, why: String): Rule
def notManual(why: String): Rule                       // fix = Arrange
def shapes(fs: ShapeFamily*): Rule
def whenValue(id: AttributeId, p: String => Boolean, why: String): Rule

// examples
Rankdir.appliesWhen     = drawers(_ == GraphvizPort, "Only the Hierarchical engine reads the direction.")
RankSep.appliesWhen     = drawers({ case GraphvizPort | GraphvizViz(twopi) => true; case _ => false },
                                  "Only the Hierarchical and Radial engines read the rank gap.")
Sides.appliesWhen       = shapes(Polygon)
Orientation.appliesWhen = shapes(Polygon) && portGap(Box)      // see "Gaps of the dot port"
FontName.appliesWhen    = whenValue(Label, _.nonEmpty, "The element has no text.")
```

A rule that is a fact of Graphviz stays on the attribute object (`appliesWhen` replaces `validLayouts`). A rule that comes from a renderer comes from the list that the renderer itself uses:

- The Manual mode rules come from `FreeLayout.graphAttributes` and `FreeLayout.droppedGraphAttributes`.
- The Mermaid rules come from the shape map and the style map of the Mermaid printer (`mermaidMappedShape`, the CSS map in `FromViewerGraph`), moved to one named object.

Thus the list that changes the drawing is the list that drives the UI, and the two cannot drift. One registry lists every setting, for the tests and for the CLI.

Laws (each one is a test):

1. `Inactive` always has a reason that is not empty.
2. `(a && b)` applies if and only if `a` and `b` apply. The reason is the first failure in the order of the dimensions.
3. If a rule does not name a dimension, a change of that dimension alone does not change the effect. The test matrix depends on this law.
4. A setting applies to a multi-selection if it applies to at least one selected element.
5. The UI, the renderer and the CLI get the drawer from one function.

### What the UI does (the choices of 2026-11-28, changed 2026-11-29)

- **A control with no effect hides.** The panel shows only the settings that have an effect in the context of now. A change of the context (the engine, the mode, the shape) brings the row back. The panel offers no way to show the hidden rows. (The first slice disabled the control in its place, with the reason. On 2026-11-29 the person decided to hide it.)
- **A value that is set but has no effect hides too.** The value stays in the source, and the panel does not show it. Example: `rankdir=LR` in the Manual mode. The reason and the fix stay in the rules, for the CLI warnings.
- **A multi-selection.** A row shows if the setting applies to at least one element, with a note such as "No effect on 2 of 5". A change goes to all selected elements.
- **The shape palette offers the shapes that the current renderer draws and that the source language can store.**
  - A DOT source drawn by Graphviz: all Graphviz shapes.
  - A Mermaid flowchart drawn by Mermaid: the Mermaid shapes. This needs the parser and the printer to keep the Mermaid shape names (see "Defects found"). Until then, the palette offers the Graphviz shapes that the printer maps to an exact Mermaid shape.
  - A DOT source drawn by Mermaid, or a Mermaid source drawn by Graphviz: only the shapes that both sides support.
  - The palette does not offer a shape that the renderer does not draw. A shape that is set but not drawn stays in the source.
- **The Diagram panel follows the drawer, not the source language.** A Mermaid flowchart in the Manual mode hides the Mermaid theme rows, because Graphviz draws it. A DOT source drawn by Mermaid hides the Graphviz layout rows.
- **Commands** get an effect next to `isVisible`. `isVisible` keeps the selection rules. A command with no effect hides from the palette and the menus. The menus recompute when the context changes, not only when the selection changes.
- **The CLI.** After `gx set`, the CLI prints one warning for each value that has no effect, and keeps exit code 0. Example: `warning: rankdir has no effect: the Manual mode places the nodes (run gx arrange to use it)`. The `--json` output gets a `warnings` list.

### Gaps of the dot port

The port ignores these settings, but Graphviz draws them (found by test renders, 2026-11-28):

| Area | Ignored or wrong in the port |
|---|---|
| Diagram | `splines=ortho`, `curved`, `none`; `concentrate`; root `labeljust` (the title is always centered); the node attribute `group` |
| Node | `orientation` on the box family, Msquare, underline, the note family, the SBOL family, plaintext; `peripheries` on many shapes; `style=rounded` except on the box family; `diagonals` except on the M shapes; `labelloc` on non-box polygons and cylinder; `striped`, `wedged`; `fillcolor` and `peripheries` on `point`; the fill of `doublecircle`; gradient fills |
| Arrow | `samehead`, `sametail`, `lhead`, `ltail`, `headclip`, `tailclip`, `labelfloat`; `style=tapered`; compass ports on plain nodes |
| Group | `style=dashed`, `dotted`, `striped`; `URL`; `peripheries` |

A gap of the port is a defect of the port, not a fact of Graphviz. But the person must not see a control that does nothing. The study found three ways to treat a gap:

1. **A gap is a rule, marked as a gap.** The reason says "The Hierarchical engine of this app does not draw this yet."
2. **A source that uses a gap draws with viz-js `dot`.** The cost: a second `dot` path, and drawings that can jump between the two engines.
3. **Fix the port first.** Each fix is a byte-exact port of Graphviz code, with corpus cases.

**Decision (2026-11-28): fix the port first.** The rules then hold only facts of Graphviz, and the `dot` column of the tables is the same as the Graphviz column. Each gap has a corpus probe, `graphviz/corpus/313-*.dot` to `338-*.dot`, with goldens from viz-js. A probe fails until the port draws the setting byte-exact. The edge attribute `group` in the table above is a study error: `group` is a node attribute. The probe `332-node-group` tests it. A gap that the port work cannot close stays a rule of type 1 until it is closed.

**Result (2026-11-29): all 26 gaps are closed** on the branch `port-gaps`. Each probe is byte-exact in `dot_json`, `json0` and `svg`. The work also added 27 probes for nearby cases (for example `313b`–`313k` for ortho and `397`–`399c` for concentrate), and these are byte-exact too. The port now has `lib/ortho` and `conc.c`, and an edge spline can hold more than one bezier. So the "port gap" marks in the tables below are history: the `dot` column is now the Graphviz column. The work found three position errors of the port that are not about a setting (compass ports with an x offset, a record with field ports, a 2-cycle across a rank). These are separate work.

### Verification

- **The laws** run as ScalaCheck properties on the JVM.
- **An oracle test keeps the table true.** For each setting and each representative context, the test draws a small diagram two times: with the default value and with a probe value. The two drawings differ if and only if the rule says `Applies`. The dot port runs on the JVM (fast). viz-js, the Manual mode and Mermaid run in the browser test harness. Law 3 keeps the matrix small: one context inside and one outside each set that a rule names, one representative per shape family. That is under 400 browser renders, about 20 seconds.
- **A golden file** holds the whole table (setting × representative contexts → the effect). A change of a rule then shows in the review.
- When viz-js or Mermaid gets a new version, the oracle names the exact cell that changed.

## The rules, by area (summary of the test renders)

Engines: dot = the port; the others = viz-js 3.14 (Graphviz 13.0.1); Manual = neato with pinned nodes. Y = effect, – = no effect, P = partial.

**The Diagram panel**

| Setting | dot | neato | fdp | sfdp | twopi | circo | osage | patchwork | Manual | Mermaid |
|---|---|---|---|---|---|---|---|---|---|---|
| Direction (`rankdir`) | Y | – | – | – | – | – | – | – | – | Y (as `flowchart LR`) |
| Rank gap (`ranksep`) | Y | – | – | – | Y | – | – | – | – | – (could map to `rankSpacing`) |
| Node gap (`nodesep`) | Y | P | P | P | P | P | P | – | P | – (could map to `nodeSpacing`) |
| Margin (`pad`), Background, Title | Y | Y | Y | Y | Y | Y | Y | Y | Y | Title only |
| Routing (`splines`) | Y, except ortho, curved, none (port gaps) | Y | Y | P | Y | Y | Y | – | – | – (could map to `curve`) |
| Merge parallel (`concentrate`) | – (port gap) | P | P | P | P | P | P | – | P | – |
| Fan out (`fan`) | P | – | – | – | – | – | – | – | – | – |
| Crossings (`crossings`) | Y | Y | Y | Y | Y | Y | Y | – | Y | – |
| Gap width, Gap opacity, Gap at groups (`gapwidth`, `gapopacity`, `gapgroups`) | P | P | P | P | P | P | P | – | P | – |
| Align (`labeljust`) | – (port gap) | Y | Y | Y | Y | Y | Y | Y | Y | – |

Crossings, its three options, and Fan out are settings of the app. Graphviz ignores the values, and a finish step of the viewer changes the finished drawing (`CrossingStep`, `FanStep`). The Crossings row has no effect with `splines=none`, because no arrow is drawn. Its options (P) apply only with `crossings=gap`. Fan out (P) needs a spline routing, and two arrows that share an end. The probe of such a setting has `byApp = true`: the oracle of the engines skips it, and `CrossingStepSpec` compares its rule with the drawings of the app.

P for Node gap: the nodes keep their places; only parallel arrows and loops change. `splines=ortho` crashes twopi and circo on some graphs (viz-js throws, and the app keeps the old drawing).

**Nodes.** Fill, border color, border width, line style, font, External label, Invisible, URL, Width, Height and Fixed size apply to every shape. These rules depend on the shape family (Graphviz, all engines):

| Setting | Box family | Polygon family (triangle … octagon, egg, star) | Ellipse, circle | Point | Plain (plaintext, plain, none) | Record, Mrecord |
|---|---|---|---|---|---|---|
| Orientation | Y (port gap in dot) | Y (not star) | – | – | – | – |
| Sides, Skew, Distortion | – | Y only for `polygon` | – | – | – | – |
| Regular | Y | Y | Y | – | Y | – |
| Peripheries | Y | Y (port is wrong on some) | Y | – | – | – |
| Corner rounded | Y | Y (port gap in dot) | – | – | – | – (Mrecord is rounded) |
| Corner diagonals | Y (port gap) | Y (port gap) | – | – | – | Y (port gap) |
| Border color, width, style | Y | Y | Y | Y | – | Y |
| Vertical alignment (`labelloc`) | Y | Y (port gap on non-box) | Y | – | Y (not `plain`) | – |

Patchwork ignores shape, width, height and fixed size. With Mermaid, a node keeps only its shape (11 mapped shapes), fill, border color, border width, line style, font and URL.

**Arrows.** Label, External label, arrowheads, direction, arrow size, color, width, style, Invisible and URL apply in every engine except patchwork (no arrows). Constraint and min length apply only in dot. Weight applies in dot and fdp. Tail Port and Head Port apply in every engine except patchwork. `samehead` and `sametail` apply only in viz-js dot (a port gap). With Mermaid, an arrow keeps its label, color, width, dashed or thick style, and only "an arrowhead or none".

**Groups.** sfdp, twopi and circo draw no group box, so every group setting is inactive there. Rank applies only in dot. With the port, the dashed and dotted styles, `URL` and `peripheries` are gaps.

### Corrections from the first slice (2026-11-29)

The oracle test of the first slice rendered each rule with the real engines. It corrected these parts of the design and of the tables above. The golden file `shared/.jvm/src/test/resources/settings/effects.golden.txt` holds the full table.

- **The order of the reasons is kind, language, mode, drawer, shape, value.** The Manual mode always draws with `neato`, so a setting that `neato` does not read fails on the mode and on the drawer. The Manual reason (fix `Arrange`) is the useful one. A structural reason (kind, language) comes first, so that the row hides.
- **`a || b` fails with the reason of `a`.** The main condition comes first, and the others are exceptions.
- **The context holds the exact shape, not only its family.** Some rules name one shape.
- **There is no "change the shape" fix.** A shape that does not read a value gives `RemoveValue`. An engine that does not read it gives `ChangeEngine`, with no button. A 3D view gives `Leave3D`.
- **"From the defaults" was not possible here.** The DOT reader copied the `node [...]` values to each node, so the app could not tell where a value comes from. [ADR 0007](0007-the-model-knows-the-default-statements.md) gives the source of each value.
- **Node table:**
  - Orientation: Y also on the plain family. – on ellipse, circle, cylinder, Mcircle, point and records.
  - Regular: – on circle, doublecircle, square, Msquare and Mcircle (they are always regular), on point and on records.
  - Peripheries: Y also on point and on the plain family. – only on records.
  - Corner rounded: Y also on `record`.
  - Corner diagonals: Y also on ellipse and circle. – on underline and the M shapes (they already have diagonals).
  - Border style: – on point. Border color and width stay Y on point.
  - Point draws no label, no font, no fixed size and no line style. `plain` ignores width and height.
  - Patchwork draws every node as a box, so the box rules apply there. It also ignores Regular.
- **The node gap reads the structure of the graph.** Only the Hierarchical engine places the nodes with the node gap. The other engines use it only for a loop (with each routing except `ortho`), and for parallel arrows that they draw apart (no `splines` value, `line`, `false` or `curved`; osage also with `spline` and `polyline`; sfdp with each routing while it keeps the overlaps of the nodes; never with `concentrate`). Two arrows are parallel when they have the same two ends (a node and its port), in either direction. The context has a new dimension, `Structure` (the graph has a loop, the graph has parallel arrows), from the drawn graph. Thus the order of the reasons is kind, language, mode, drawer, structure, shape, value. In the Manual mode, the values of the Diagram are the values that the free layout draws (`splines=true`), so the node gap applies there only for a loop.
- **Merge parallel reads the structure of the graph too.** The engines other than the Hierarchical one merge only the arrows that join the same two nodes (any ports, either direction; two loops on one node count), and only with a routing that draws arrows. The Hierarchical engine also merges the arrows that share an end (two out, or two in), and two opposite arrows. A flat arrow with a port between adjacent nodes changes too (`make_flat_adj_edges`), and the merge also moves the nodes, so the routing does not count there. `Structure` gets three facts: `nodePairs` (thus `sameNodes`), `sharedEnds` and `ports`. The rule can show the row with no effect (two arrows that share an end on adjacent ranks), but it never hides the row when the merge has an effect. A study of generated graphs found these facts (30,000 graphs with the dot port, and about 1,500 for each engine and the Manual mode with viz-js, `dot` included). The oracle tests check 2,000 generated graphs with the dot port, and 80 for each viz-js engine, viz-js `dot` and the Manual mode.
- **Arrows (the batch of arrows and groups, 2026-11-29).** The oracle drew each row of the arrow toolbar with the dot port, with each viz-js engine (viz-js `dot` too), in the Manual mode and with real Mermaid.
  - Weight: twopi also reads it, but only `weight=0` (the arrow then does not count for the radial tree). neato, sfdp, circo and osage do not read it.
  - The ends read the direction. The tail needs `dir=back` or `both`, and the head needs `forward` or `both`. The arrow size needs an end that draws an arrowhead, and the direction needs an end that is not `none`. The app draws a directed arrow with `dir=both` and an undirected arrow with `dir=none` (the theme of the app), so the context of an arrow gets the theme, then the `edge [...]` values, then its own values.
  - The font needs text: a label, an external label or an end label. Decorate needs a label or an external label.
  - The Manual mode pins the nodes, so the constraint and the weight have no effect there (fix `Arrange`). The ports apply.
  - Mermaid draws more than the table said: the font of the label, the direction, and the ends `none`, `dot`/`odot` (a circle) and `tee` (a cross). Mermaid draws each other arrow type as the default point, and `style=tapered` as the normal stroke. The rule of an end or a stroke reads `MermaidLinks`. Mermaid draws no external label, so an external label alone gives no text to the font.
  - `samehead`, `sametail`, `lhead` and `ltail` have no row. Only `dot` reads `samehead`, and only `dot` with `compound=true` reads `lhead` (viz-js 3.14).
- **Groups (the same batch).**
  - Only a cluster has a box. A group that is not a cluster hides the box rows and the title rows. The rank applies only to a group that is not a cluster, because the Hierarchical engine ignores the rank of a cluster.
  - Patchwork draws the box of a cluster, but not its title: the title rows and the Label row have no effect there.
  - The title rows (the alignment and the font) need a title.
  - neato and the Manual mode draw the box of a cluster.
  - Mermaid draws each group as a box, also a group that is not a cluster, and shows the id of a group with no title. It draws the title, the fill, the border color and width, and the font. It does not draw the corner, the border style, the alignment of the title, Invisible, Cluster, Rank and URL.
  - The port draws the dashed and dotted styles, `URL` and `peripheries` of a group as Graphviz does. The oracle found no port defect for the arrows and the groups.
- **Overlap (`overlap`, a new row of the Diagram panel).** neato, fdp, sfdp, twopi and circo read it. The Hierarchical engine, osage and patchwork do not. The Manual mode sets `overlap=true` itself, so the fix there is Arrange. In viz-js 3.14 no value makes a render fail, but `prism` and `prism0` write "unsupported - ignored" and draw as `false` (no triangulation library), `voronoi` draws as `false`, and `ipsep` and `compress` draw as `true`. The row offers the other 11 values, and `true` is the default. With no value, fdp removes the overlaps with a step of its own. A value changes the drawing only when nodes overlap, and the rule does not model this: the row also shows for a graph with no overlaps. The probe adds `sep=+40`, so that the small graph of the probe has overlaps.
- **Port defects found by the oracle:** a `point` with `style=dashed` gets a dash in the port, and Graphviz ignores it; the port fails ("Infinite or NaN") on a `cylinder` with `style=diagonals`; the port places some graphs with a `constraint=false` arrow differently from Graphviz, and `concentrate=true` then changes the drawing of the port only; the port does not merge a flat arrow with a port between adjacent nodes, and Graphviz does.

## Defects found by the study (separate work)

These are bugs, not rules. Each one gets a test and a fix of its own.

1. **Mermaid edits lose data with no warning.** After a canvas edit, the app prints the whole flowchart again, and these are lost: the shapes `[/ /]`, `[\ \]`, `[\ /]` and `> ]` (they come back as boxes); every v11 `@{ shape: … }` shape; the invisible link `~~~`; the arrow ends `--o` and `--x`; the link length `--->`. `RoundTripLoss` does not detect these losses.
   **Fixed (2026-11-29).** One table in `MermaidVocabulary.scala` holds every shape name of Mermaid 11.12 with its closest DOT form (`MermaidShapes`), and the link tokens with their DOT form (`MermaidLinks`: `arrowhead`/`arrowtail` `dot` and `tee`, `style=invis`, `minlen`). The reader, the printer and the JVM parser read it. The graph keeps a Mermaid shape name (`mermaid_shape`) only when the DOT form cannot give it back, and the printer writes it only while the DOT form of the node still matches it. A write of the shape removes the name. `RoundTripLoss` now flags what is still lost: the icons of the nodes and the ids of the links. Real Mermaid is the oracle (`MermaidRoundTripLossSpec`).
2. **Mermaid styles do not draw with Graphviz.** A Mermaid flowchart drawn by Graphviz (also in the Manual mode) loses its `style` and `classDef` CSS, but the panel shows those values.
3. **The JVM Mermaid parser (used by `gx`) is behind the browser parser.** It rejects `--o`, `--x`, `~~~`, `-- text -->`, chains and `&`. **Partly fixed (2026-11-29):** it reads each link token of Mermaid (`--o`, `x--x`, `~~~`, `--->`) and each bracket shape. `-- text -->`, chains and `&` are still open. **Corrected (2026-12-31):** the parser did not always reject these forms: it read `A[x] --> B[y] --> C[z]` as one node, and a change then removed the arrows. Now it reads a node and a link with the lexer rules of Mermaid (`MermaidFlowStatement`), with or without spaces, and it refuses each of the open forms.
4. **sfdp gives a new drawing for the same text** in one viz-js instance, so a diagram under sfdp jumps on each render.
   **Fixed (2027-01-01).** The layout worker makes each viz-js layout in a new instance (`LayoutWorkerMain.serve`), so the same text always gives the same drawing. fdp had the same defect.
5. **Menus are stale.** The command menus recompute only when the selection changes. Example: Arrange after Freeze.
   **Fixed (2026-11-30).** The menus and the palette recompute when the selection or the context of the commands changes (`Commands.offerInputs`). After Freeze, the menus offer Arrange and not Freeze, with no new selection.

## The first slice

After this ADR is accepted, one slice proves the mechanism from end to end:

1. The context, the rules, the effect and the registry, in shared code. The renderer choice moves to shared code.
2. `RowBuilder` gets the context as a signal. Each row gets an effect. The row shows the disabled state with its reason, and the inactive mark with its fix. The old `validLayouts` rule and the ad-hoc rules of the node toolbar go away.
3. The rules for the Diagram panel against every engine and the Manual mode, and the rules for nodes by shape family.
4. The oracle test for these rules, and the golden file.

Then, in later batches: arrows and groups; the shape palette by renderer; Mermaid (after defect 1); commands; and the CLI. The port gaps are fixed before the first slice (see "Gaps of the dot port").

**Done (2026-11-29): arrows and groups.** Each row of the arrow toolbar and of the group toolbar is in the registry, with its probe and its rule. The options of the Style, Head and Tail rows are in the registry too, because Mermaid draws only some of them. The two toolbars read the effects, and a card hides with its rows. The old rules that hid the font and title rows of an arrow or a group with no label are gone. The golden file and both oracles cover the arrows and the groups.

**Done (2026-11-29): the shape palette by renderer.** The options of the Shape row are in the registry, one setting for each shape, and the view shows only the options whose rule applies (law 4 for a selection). The Mermaid part of the rules reads `MermaidShapes`.

| Source | Drawer | The palette offers |
|---|---|---|
| DOT | Graphviz (each engine except patchwork, the Manual mode) | each Graphviz shape of the palette |
| Mermaid flowchart | Mermaid | the Mermaid figures, in a Mermaid Shape row (`mermaid_shape`) that replaces the Shape row |
| DOT | Mermaid | the Graphviz shapes with an exact Mermaid shape |
| Mermaid flowchart | Graphviz (the Manual mode, the Graphviz renderer) | the same exact pairs |
| any | patchwork, the 3D view | no shape: the rows hide (the 3D view draws each node as a card) |

- A pick of a Mermaid figure writes its DOT form and, when the DOT form does not give the name back, its Mermaid name (`MermaidShapes.pick`). Thus the printer writes the figure, for example `a@{ shape: doc, … }`, and a Graphviz engine draws the closest shape. A shape that is set but not offered stays in the source, and the trigger of the row shows it.
- The menu of a new node in the toolbar follows the same rules (`NewNodeShapes`).
- The previews of the Mermaid figures are static data from real Mermaid (`MermaidShapePreviews`). A browser test draws each figure with Mermaid and fails when the data differs, so the previews cannot drift from Mermaid. A render when the palette opens would cost a Mermaid render and a wait each time.
- The exact pairs are box, circle, ellipse, point, hexagon, triangle, diamond, invtriangle, invtrapezium, trapezium, parallelogram, doublecircle, plaintext, cylinder and folder. The palette now offers `hexagon` and `doublecircle`: they were "synonyms", but Graphviz draws them as shapes of their own, and Mermaid has them.
- Corrections of the table of Mermaid shapes, from real Mermaid 11.12:
  - `[ ]` (`square`) and `rect` draw the same figure, and `( )` (`round`) and `rounded` draw the same figure. Each pair is one figure of the table now.
  - The palette does not offer `ellipse` (the form `(- -)`): Mermaid 11.12 fails with "No such shape: ellipse". It does not offer the undocumented shapes `state` (NaN sizes), `icon` (no node), `choice`, `note` and `anchor`.
  - The DOT form keeps the case of the shape: `cross-circ` has the DOT form `Mcircle`. Before, the form was `mcircle`, and Graphviz drew a box for it.
- The oracles: the dot port and viz-js (each engine, the Manual mode) draw each offered Graphviz shape as a figure of its own. Only `polygon` draws as `box`, because it has 4 sides until the Sides row changes it. Real Mermaid draws each offered figure as a figure of its own, and in a DOT source it draws each exact pair as its figure and each other Graphviz shape as the default box.
- **The leftovers (2026-11-30).** The options of the Style, Head, Tail and node Corner rows now hide with their rules. Mermaid offers only the exact ends and strokes, as for the shapes: one option for each mark of `MermaidLinks` (head `vee`, `none`, `dot`, `tee`; tail `none`, `normal`, `dot`, `tee`; stroke `solid`, `dashed`, `bold`, `invis`). Another option has an effect, but Mermaid draws it as one of these (`odot` as `dot`, `dotted` as `dashed`, `box` as the point). Thus the rule says "Mermaid draws this value (odot) as dot", and a Mermaid flowchart cannot keep the option. The browser oracle checks that Mermaid draws each of these options as its exact option. A DOT source drawn by Mermaid shows each offered shape with its Mermaid preview and name. The Overlap row says "Default: …" for no value, because fdp removes the overlaps with its own step (viz-js 3.14), and the other engines draw no value as `true`. No panel offers `dpi`, `landscape` or `rotate`, so the registry does not list them yet.

**Done (2026-11-29): the Diagram panel follows the drawer.** One Diagram panel serves a DOT source and a Mermaid flowchart. It has the Graphviz rows and the Mermaid rows (Theme, Font, Font size and the Mermaid Background), and each row hides when its rule says that it has no effect. Only a render-only diagram hides the rows for a structural reason. A row applies when the drawer draws it and the source language keeps it:

| Source | Drawer | The panel shows |
|---|---|---|
| Mermaid flowchart | Mermaid | Title, Engine (Manual, Automatic), Direction, Theme, Font, Font size, Background (Mermaid) |
| Mermaid flowchart | the Hierarchical engine (the Graphviz renderer) | Title, Engine (Manual, Automatic), Direction |
| Mermaid flowchart | the Manual mode | Title, Engine (Manual, Automatic) |
| DOT | Mermaid | Title, Engine (Manual, Automatic), Direction, Theme, Font, Font size, Background (Mermaid) |
| DOT | Graphviz (each engine, the Manual mode) | the Graphviz rows, as before; no Mermaid row |
| any | the 3D view | Title, Engine (Manual, Automatic) |

- **Mermaid reads the init directive only.** The Mermaid rows are in the registry (`MermaidReads.theme`). Graphviz ignores them, in each engine and in the Manual mode. A DOT source keeps them as graph attributes, and the printer writes them in the directive when Mermaid draws the DOT source. Mermaid draws no Graphviz row of the Diagram panel except the title and the direction (`flowchart LR`). The Arrowheads row (the type of the graph) is in the registry too: Mermaid, the 3D view and patchwork (no arrows) do not read it.
- **A Mermaid flowchart keeps only what its printer writes**: the title, the direction and the init directive (`MermaidReads.diagram`). After an edit, the app writes the text of the flowchart, and the next parse loses each other graph attribute. Thus the rule of each other Diagram row fails on the language of a flowchart ("A Mermaid flowchart does not keep this setting."), also when Graphviz draws it. This corrects the table of the first slice: in the Manual mode of a flowchart, Position, Align, Margin and Background (`bgcolor`) have no effect, because the flowchart loses them.
- **The Engine row** offers the engines of Graphviz when the rule of `layout` applies, or when only the Manual mode suspends it (a pick then leaves the Manual mode). Else it offers Manual and Automatic (`EngineRow`).
- The flowchart has no rows for the other keys of the init directive (for example `flowchart.curve`, `nodeSpacing`, `rankSpacing`). The printer keeps these keys.
- The oracles: the dot port draws each Diagram row of a flowchart with the graph attributes that the flowchart keeps (`Probe.keptByFlowchart`). viz-js draws each row in each engine and in the Manual mode, also for a flowchart. Real Mermaid draws each row for a DOT source and for the text of a flowchart.

**Done (2026-11-30): commands.** Each command has an effect next to `isVisible` (`Command.effect`, a `CommandRule`). `isVisible` keeps the rules of the selection. The rules are in shared code (`CommandEffects`). They read a `CommandContext`: the language, the drawer and the mode (`Drawing.of`), the stored layout, the facts of the graph (`GraphFacts`) and the history. A command with no effect hides from the palette and the menus. Its key does nothing, and the browser gets the key.

| Command | It has an effect when |
|---|---|
| Freeze layout | the diagram has a graph, the 3D view does not show, and the Manual mode does not draw the diagram. With Mermaid as the selected renderer of a manual layout, Freeze removes the selection of the renderer, so it has an effect there. |
| Arrange | the diagram has a graph, the 3D view does not show, and the stored layout is manual (also when Mermaid draws it) |
| Nudge (Shift and an arrow key) | as for Arrange. The selection rule also needs a node. |
| Match width | the source is DOT. A Mermaid flowchart does not keep `width`. |
| Select all; Select all nodes, arrows, groups | the canvas shows an element of that kind |
| Collapse all groups; Expand all groups | a group is expanded; a group is collapsed |
| Show roots only | a shown node is not a root |
| Show all; Delete hidden elements | the view hides an element |
| Hide all | a node is shown |
| Copy as DOT, as JSON | the diagram has a graph |
| Undo; Redo | the history has a step |
| Each other command that reads or changes the graph: New node, the selection commands, the record cells, the navigation | the diagram has a graph |
| Rename, Create, Paste, Copy full diagram as SVG, Share URL, Zoom, Fit, Find elements, Help, About, the Developer commands, Toggle layout animation | always |

- A render-only diagram (a Mermaid sequence diagram) keeps a placeholder graph, and the app refuses each edit of it. Thus it offers no command of the graph, also with a selection that a change of the source left.
- The 3D view places the nodes with its own layout, so Freeze, Arrange and the nudge hide there (fix `Leave3D`).
- A Mermaid flowchart keeps the shape of a record node (the class `gx-shape-record`), so Combine, Split and Transpose stay.
- The menus and the palette recompute when the selection or the context changes (`Commands.offerInputs`). The signal also changes with the selected cell, the graph and the bend points, because some selection rules read them.
- The keys of Undo and Redo keep their own path: the app keeps the key, and an empty history does nothing.
- The New node button of the toolbar is disabled when New node has no effect.
- The tests: `CommandEffectsSpec` (the rules and the laws, on the JVM) and `CommandMenusSpec` (the menus, the palette and the keys, in the browser).

**Done (2026-11-30): the CLI warnings.** The CLI warns for the attributes that `gx set` can write: the attributes of nodes, arrows and groups, and the Diagram attributes. `gx set <file> --diagram <name>=<value>...` writes the Diagram attributes (`rankdir`, `nodesep`, `label`), and `gx attrs <file> --diagram` reads them. A written Diagram value is `Written(None, name, value)`, so its line has no element: `warning: rankdir has no effect: the Manual mode places the nodes (Arrange in Graph Explorer makes it active)`. On a Mermaid flowchart, `rankdir` writes the direction (`flowchart LR`). A flowchart keeps no other Diagram attribute except the title, so gx writes the file without the value and warns "A Mermaid flowchart does not keep this setting." `gx group --label` warns for the label of the new group.

- One shared function gives the effects of the written values (`WrittenEffects`). It reads the registry, the rules and `Contexts.element` of the UI. Its context comes from the file: the graph as the app reads the new text, the language, and the drawer from `Drawing.of` (the `layout` value, the Manual mode from the layout side file, the renderer of the library entry). The CLI reads the side file as the desktop does (`LayoutSideFile`). `gx-cli` already depends on `shared` through `gx-core`, so no module changed.
- A value of an option row (`shape=star`, `arrowhead=box`) gets the rule of the row and of the option. Each part of `style` gets the rule of its row (Corner, Border style, Invisible). A Graphviz shape with an exact Mermaid figure also applies where the Mermaid Shape row applies. A value with no setting in the registry, and an empty value, give no warning.
- The line is `warning: <attribute> has no effect on <element>: <reason> (<hint>)` on stderr, and the exit code stays 0. `gx` has no `arrange` command, so the hint of `Arrange` names the app: "Arrange in Graph Explorer makes it active". The hint of `ChangeEngine` names the engines (`it applies with layout=dot`), or "Graphviz" for all of them. With `--json`, the output has a `warnings` list (`attribute`, `value`, `element`, `ref`, `reason`, `fix`, `hint`), and stderr has no warning.
- `dpi`, `landscape` and `rotate` are not in the registry yet. The canvas replaces the root transform of the Graphviz SVG, so the app draws no change for them. But the oracle tests compare the Graphviz drawings, and these drawings differ. A correct rule needs an oracle at the level of the canvas (the SVG with the root transform and the frame that the canvas replaces), and this batch does not add it.
- The tests: `WrittenEffectsSpec` (the function agrees with the registry in each context) and the warning tests of `CliSpec`.

## Consequences

- Each new attribute row or renderer must declare its rule. The oracle test fails for a rule that does not match the drawing.
- The panels stop to hide rows that a change of the context would make active. The person sees what is possible, and why it is not active now.
- The renderer choice becomes shared code, so the CLI can say what the app would draw.
- The table shows the gaps of the dot port in one place, and the oracle test shows when a gap is fixed.

## Five small items (2026-11-30)

- **The Overlap labels.** The select of the Diagram panel has about 130 px for its text. The first option, "Default: fdp removes the overlaps with its own step", was cut. Each label of the row now has 24 characters or less: "Default (fdp removes)" for fdp, "Default (allow overlaps)" for the other engines, and shorter labels for the order values. `OverlapRuleSpec` checks the length.
- **The ends and the strokes with Mermaid.** When Mermaid draws the diagram, the Head, Tail and Style options of the arrow toolbar show what Mermaid draws: the point, the circle and the cross of Mermaid, and its solid, dotted and thick lines. The tooltip names what Mermaid draws. The value stays the DOT value. The previews are static data from real Mermaid 11.12 (`MermaidArrowPreviews`). `MermaidArrowPreviewSpec` draws each link with Mermaid and compares the markers and the strokes. These are constants of Mermaid, not sizes of a text, so the test compares them on each platform.
- **The nodes with Mermaid.** A browser oracle draws each node row with real Mermaid, for a DOT source and for a Mermaid flowchart, on a box, an ellipse and a diamond. It found one wrong rule: the printer writes only the rounded corners of a box (the round brackets), so Mermaid draws no diagonals, and no corner of another shape. With Mermaid, the diagonals now have no effect, and the Corner row and the rounded corners apply only on a box. Each other node row agreed with the table. The golden table has two new Mermaid contexts (an ellipse and a diamond). The oracle does not check the two Shape rows, because the shape palette has its own oracles.
- **The New node button.** The button and its menu of shapes hide when New node has no effect (the hide rule). Before, the button was disabled. The Undo and Redo buttons stay in their place, disabled, because they show the state of the history. The help dialog keeps its full list of keys.
- **A source that does not parse.** The context of the commands has a new fact, `sourceParses`. After a failed parse, the app keeps a placeholder graph out of sync with the source, and it refuses each edit of the graph. Thus each command that reads or changes the graph hides, with the reason "The source does not parse". A parse that runs keeps the last value, so the menus and the New node button do not change at each key in the editor. The new dimension `Source` comes after `Language`: the reason of a render-only diagram, and of Match width in a flowchart, comes first.
