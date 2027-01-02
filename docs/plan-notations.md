# Plan: notations and their extractors

Status: in progress. The type hierarchy (steps 1 to 7 of section 3) merged with PR 82. The call graph (section 4) is on the branch `call-graph-notation` (2026-12-01). The gallery has three type hierarchy examples and one call graph example (`viewer/src/main/resources/examples/notations/`). Decision: `docs/adr/0006-a-notation-gives-each-element-a-kind.md`. Terms: `CONTEXT.md`. Research: `docs/research/code-diagram-notations.md`, with its notes in `docs/research/code-diagram-notations-notes/`.

## 1. Goal

Graph Explorer makes four predefined notations: architecture, type hierarchy, call graph, and string diagram. Each kind of each notation has one exact meaning and one look. Extractors make these diagrams from the code of a project.

## 2. Decisions for the first version

| Item | Decision |
|---|---|
| D1. Terms | "notation" for the four predefined types, and "kind" for the role of one element. |
| D2. Storage | The DOT source holds `notation=` and `kind=`. The app adds the look when it draws (ADR 0006). |
| D3. Channels | One channel grammar for all notations (ADR 0006). |
| D4. Arrow directions | As in ADR 0006. |
| D5. Engine | The `dot` port for all notations. Decide on elkjs later, when string diagrams with many ports show a real problem. |
| D6. Mermaid | Stay on mermaid 11.12.0. The first version targets DOT only. An upgrade to Mermaid 12 is a separate task. |
| D7. Legend | The app draws it as an overlay (ADR 0006). |
| D8. Scala compiler data | Type hierarchy: SemanticDB (selected 2026-11-29, after the spike in `docs/research/d8-tasty-query-vs-semanticdb.md`). It works with each Scala version of a project and needs no classpath. Call graph: TASTy, read by a TASTy inspector that gx runs with scala-cli (selected 2026-12-01). SemanticDB gives no caller of a reference. tasty-query reads only the TASTy of its own Scala version or older. scala-cli gets the `scala3-tasty-inspector` of the version of the TASTy files, so each Scala 3 version works. The cost: scala-cli and the class path of the project at the time of the extract, and some seconds for each run. The inspector comes from `scripts/callgraph/` of dspy4s. |
| D9. Other languages | Finish the Scala path first. Then call `ast-grep outline --json` as a subprocess. |
| D10. Extracted diagrams | A DOT file that the library marks `locked`. Each run writes it again (ADR 0006). |
| D11. View limits | None in the first version. Thus the `more` kind of the research proposal is not in the first version. |
| D12. First string diagrams | The signature view and the pipeline view. A body view only for code with no branches. |

## 3. Order of work

The type hierarchy is the first notation, end to end. UML gives its meaning, compiler data gives it exactly, and it has a small set of kinds.

1. Done: write the type hierarchy notation: its kinds, modifiers, and looks (`shared/.../notation/TypeHierarchy.scala`).
2. Done: make the viewer add the look of each kind when it draws a diagram that has a `notation` attribute (`Notation.drawn`). An attribute in the source wins. A `node [...]` default of the source also wins, because the load gives it to each node.
3. Done: show where each value comes from in the attribute panels (the notation or the source). A row with no source value shows the value of the notation, with a hollow ring and the note "From the <title> notation." A write puts only its own value into the source.
4. Done: draw the legend overlay (`Legend` in `shared/`, `NotationLegend` in the viewer). It has one row for each kind and each modifier that the view shows, with a sample that the dot engine draws with the look of the notation. A hidden element adds no row. The row shows the look of the notation, also when a source attribute changes the look of an element. A button "Legend" on the line of the zoom bar opens and closes the card above it. The card is open at the first visit, and the app keeps the last choice for all diagrams (`ViewerSettings.legendOpen`). Fit and Auto keep the drawing clear of the open card (`CanvasTransform.fitClearOf`).
5. Done: the D8 spike on `shared/` (`docs/research/d8-tasty-query-vs-semanticdb.md`, code in `spike/d8-type-hierarchy/`). Both sources give the same type hierarchy. We selected SemanticDB: tasty-query reads TASTy only up to its own Scala version, and it needs the Scala library jars of the project.
6. Done: `gx extract <file> --notation type-hierarchy --semanticdb <dir> [--package P] [--focus T]` (`gx-core/jvm/.../extract/`). It reads SemanticDB with a small protobuf reader and no new dependency, and it writes a locked DOT file. The ids are the full names of the types. The file keeps the parameters in graph attributes (`gx_extract`, `gx_semanticdb`, `gx_package`, `gx_focus`), so `gx extract <file>` makes it again. gx extract writes only a new file or a file that it made. SemanticDB does not keep the right side of an opaque type, so the extractor writes no `opaque-of` arrow.
7. Done: `gx export <file> [--all]` prints the DOT text with the looks of the notation, so plain Graphviz draws what the app draws. It leaves out the hidden elements and collapses the collapsed groups (`MetadataView`, the rule of the app and its thumbnails too); `--all` keeps each element. It has no legend: a `--legend` option can come later.

After the type hierarchy: the call graph, the architecture notation at the module level, and the string diagram.

## 4. The call graph

1. Done: the call graph notation (`shared/.../notation/CallGraph.scala`), from the proposal of the research with three changes:
   - The node kind `value` (a val, a lazy val or a var) is new, because the TASTy facts tell a def from a val, and a read of a val is a reference.
   - The arrow kind `dispatch` (from a base to an override, dashed with a hollow head) is new. The extractor draws one arrow from a base to each override, as the dspy4s tool does, and not one dynamic arrow from each caller to each override. Thus the view stays small, and it shows why a caller can run an override. The modifier `certainty="dynamic"` stays for other extractors.
   - The group kinds are `package`, `type` and `file`. The kinds `more` (D11) and the `external` group are not in the first version. The modifiers `count` and `synthetic` are not in the first version, because the look of a modifier is fixed, and these looks need the value. The tooltip of an arrow gives the number of references.
2. Done: `gx extract <file> --notation call-graph --tasty <dirs> --classpath <file> [--package P] [--focus M] [--callers N|all] [--callees N|all]` (`gx-core/jvm/.../extract/`). gx reads the Scala version in the headers of the TASTy files, runs the inspector (`CallGraphInspectorScript`) with scala-cli, and makes the view (`CallGraphView`). The default view is the focus, all its callers, and its direct callees. The ids are the names that a person writes.
3. Done: a gallery example, from the TASTy files of `shared` and `gx-core` (`call-graph-graph-explorer.dot`).
4. Done (2026-12-01): more foci in one view, with a comma between them (`--focus evolve,decide`). The walks start from all the foci at one time, so the depth of a member counts from the nearest focus. The view draws each arrow between two of its members. Thus it is not the union of the views of each focus: that union has no arrow from a caller of one focus to a callee of the other focus. The first use was the callers that `decide` and `evolve` of the dspy4s harness share.

### The drawing of a call graph: Flow (2026-12-28)

The first drawing put each member in a box for its type, and each type in a box for its package. Graphviz keeps the members of one box next to each other. Thus the callers and the callees of the focus did not have their own sides, and many arrows crossed. Flow has four changes:

1. **Layout and quiet looks.** `newrank=true` gives each member a rank from its calls only. The arrows leave a member on the right and arrive on the left. The fonts are small, the colors are light, and the look has no red frame.
2. **The type name in the node.** The drawing has no box for a package, a type or a file. The label of each member shows its type above its name, and a small square has the color of its package.
3. **Color for the side and the distance.** The callers of the focus are blue, the callees are amber, and the color gets lighter with the distance. The app finds the side and the distance when it draws.
4. **Stacks.** More than four overrides of one method draw as one node, "N overrides". A person opens and closes a stack.

Invariants and assumptions:

| Invariant | How the code keeps it |
|---|---|
| The source stays the same. The side, the distance, the label and the stacks are only in the drawn graph. | Structure: `GraphRules` gives a new graph, and no writer reads it. |
| A node or an arrow keeps its id in the drawn graph. | Structure: the ports go in the `tailport` and `headport` attributes, which are not a part of the id. Test. |
| An attribute in the source wins over the look, also over a look that comes from the distance. | Structure: one merge rule (`Notation.merge`). Test. |
| A label with markup in the source does not change. | Test. |
| The side and the distance of a member come from the full graph. A hide does not change a color. | Structure: `derived` reads only the full graph. Test. |
| The nearer side wins, and a caller wins when the two distances are equal. | Test. |
| Each override is in one stack or in no stack. The focus and a collapsed group are in no stack. | Structure: the stacks come from one fold over the bases, in the order of their ids. Property test. |
| To open one stack does not change an other stack. | Structure: the open stacks go out after the fold. Property test. |
| A selection of a stack is a selection of its overrides, so a hide or an edit acts on them. | One function, `resolveProxies`. Test. |
| The panels, the legend, the thumbnails and `gx export` agree with the canvas. | One function, `Notation.drawnView`. |
| No edit reaches the source with the id of a stack. | One step, `editTargets`, gives the members. An arrow to a stack is refused, a new node does not connect to it, and a label edit opens it. Tests (`StackOpsSpec`). |
| A library entry from an older build opens with all its stacks closed, and it keeps its bytes. | The field `openStacks` has a default and is the last field. Test. |

Two rules outside the notation also changed, because Flow showed their faults:

- viz-js draws a free layout and each engine other than `dot`. It measured Menlo as Times, so the names went out of their nodes. `FixedWidthFonts` gives it the width of Courier for a fixed-width font.
- On a dark theme, a label with too little contrast became white. Thus the type name was brighter than the member name. Now it moves only as far as it must (`DarkRemap.readable`).

Assumptions: a call graph has a focus. With no focus, or for a member that the focus does not reach, the color is neutral, and the square of the package is the only color. The number four is a choice, not a rule: a stack of three nodes saves no space.

Values that stay plain: a distance is an `Int` in an attribute, because each reader is in this module, and a wrong value gives only a wrong color.

Not in the first version:

- The overloads of a member are one node, because they have one full name. A call from one overload to an other looks like a recursion.
- The inspector does not tell a call from a use as a function value, so it writes no `certainty="reference"`.
- A statement in the body of a class or an object (not in a member) has no caller, so the view does not show it.
- sbt 2 prints its class path as file references. A user of sbt 2 writes the paths with a task (`nativeImageClasspath` in `build.sbt` is an example).

### The columns (2027-01-01)

In Flow, the color of a function tells its distance from the focus, but its place does not. In a large call graph, many arrows also cross. The Diagram panel has a switch, "Columns". It puts each function in the column of its number of calls to the focus (a caller) or from the focus (a callee). The drawing shows only the arrows on a shortest way. Each other arrow is a **detour**.

1. **The switch** starts off, because the columns hide arrows. The choice is metadata (`DiagramMetadata.columns`), so it also works on a locked diagram. The switch shows only when it has an effect: the view has a focus, and the `dot` engine draws the diagram (ADR 0005).
2. **The count.** While the columns hide arrows, a label above the Legend button tells how many. `gx export` writes the same number in a note.
3. **The detours of a selected function** show as curves under the nodes, in the color of the selection. Nothing moves. A curve is not an element of the drawing, so a click goes through it, and an export does not have it.
4. **The commands** still see each detour. "Select predecessors" finds a caller behind a detour.

The rule is in `CallGraphRules.columns` and `Columns`. On the side of the callers, an arrow stays when its callee is one call nearer to the focus than its caller. On the side of the callees, an arrow stays when its caller is one call nearer than its callee. Such an arrow gets `minlen` = the number of columns between its ends. `dot` then puts each function in its column.

Measured with the `dot` port of the app:

| Call graph | Drawing | Crossings | With no shared end | Arrows hidden |
|---|---|---|---|---|
| The gallery example, 22 nodes | Flow | 38 | 5 | 0 |
| | Columns | 21 | 0 | 8 |
| A private one, 267 nodes | Flow | 1,847 | 881 | 0 |
| | Columns | 451 | 64 | 153 |

Invariants and assumptions:

| Invariant | How the code keeps it |
|---|---|
| Each function with a way to or from a focus is in the column of its distance. | Property test on random graphs with the places of the `dot` port: cycles, more than one focus, boxes of a person, hidden and collapsed elements. |
| Each arrow that joins two columns goes to a later column. | Property test. |
| The columns hide only arrows, and with the switch off the drawing is the drawing of before. | Property test. |
| A layout value of the source does not break a column. | The drawn graph drops `minlen`, `constraint` and `weight` of an arrow, and `rank` of a group. It sets `newrank=true`. Property test. |
| Two or more foci have one column 0. | `dot` ranks each connected part alone, so the foci get a common rank. Property test. |
| A function with no way to or from a focus moves no column. | Its arrows get `constraint=false`. Property test. |
| The reader sees that arrows are hidden, and how many. | The label shows with the card of the legend open or closed. Test. |
| The canvas, the thumbnails and `gx export` agree. | One function, `Notation.drawnView`, and one rule for the engine, `MetadataView.drawsColumns`. Test. |
| A library entry from an older build opens with no columns, and it keeps its bytes. | The field has a default and is the last field. Test. |

Three choices that the code shows but does not explain:

- **The columns come from the view**, and the colors come from the full graph. Thus a hide can move a function to a different column, and its color stays. A column must be true for the arrows that the reader sees.
- **The box of a collapsed group that holds a focus is a focus.** With a hidden focus, there are no columns.
- **A loop stays**, because it crosses nothing.

Not in this version:

- A mark on each function with a detour. In the large example, 180 of 267 functions have one, so the marks are noise.
- A step in the undo history for the switch.

## 5. Open questions

- How does a Mermaid source name its notation?
