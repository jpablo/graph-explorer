# Structure editor: analysis and design exploration

Status: proposal (2026-12-02). Each question has an answer (2026-12-03): the decisions are in M.11 to M.18. ADRs follow. This branch has no code changes.
Branch: `claude/structure-editor-design-7b88f5`.

## Summary

- Today the three ways meet in one model, `ViewerGraph`, and they have one way back to the text: the printer writes the whole source again.
- That reprint removes DOT comments, moves statements, puts inherited values on each element, and can change the drawing. Part A.5 shows an experiment: one `color=red` edit moves the labels of two clusters.
- `gx` is not a third path. It runs the path of the UI actions (`SourceCommands`, the same printers, the same loss check) on the JVM. Its result reaches an open window through the path of the source editor (a file change, then `replaceDocument`).
- A property panel on the current lens (D0) is cheap, but each friendly edit then rewrites the file of the person.
- **First recommendation (part C):** build the inspector (D5) on one edit vocabulary (D1), with a text-patch back end (D2) first for the attribute edits of DOT.
- **Revised recommendation (part M), after the first review:** the app must read and write more languages at several levels (Mermaid types, PlantUML), lower a semantic diagram to the diagram level without loss, and print a semantic format. So the hub gets two levels: a typed graph with a schema for each notation (H2). A notation that does not fit the graph, such as the sequence diagram, gets its own model (H3, M.12). Each diagram has one primary file: a foreign file that `gx` and the app open in place, or a native JSON file that holds the full model (T4, M.11). A foreign file can have an overlay file next to it, in the native format, for the values that its language cannot say. The renderer decides what the person sees, and the file language is storage: a new diagram gets the home language of its notation, or DOT with no notation (M.13). The first step is a spike of the hub with the class diagram, first in Mermaid and then in PlantUML (M.14). M.15 records the answers about the inspector and the edits. A translation has three actions: Export, Save as, and Change the language in place (M.16). PlantUML draws in the app with `@plantuml/core`, with no Java and no server (M.17). Sequence edits come last, with their own model (M.18). The right panel has two modes, Elements and Source, and the inspector moves into Elements (M.19).

## Terms

This document uses the terms of `CONTEXT.md`: diagram, source, element, node, arrow, group, metadata, layout, live view. It also uses these terms. They are proposals for the glossary, not decisions.

- **Way**: one of the means to change a diagram: the source editor, the UI actions, `gx`, and the new structure editor.
- **Edit**: one change that a person or a tool asks for, in terms of the model, not of a language. Example: "set `color` to `red` on the node `api`".
- **Patch**: a change of the source text: a text range and the new text for it.
- **Scope**: the place that gives a value to an element: the element itself, a default of a group or of the diagram (`node [...]`, `edge [...]`, `graph [...]`), a class, the notation (ADR 0006), or the default of the renderer.
- **Label part**: a row or a cell of an HTML-like table label, or a field of a record node. A label part is not an element. It lives inside the label of its node.
- **Focus**: the one thing that the structure editor shows: the diagram, an element, or a label part.
- **Text form**: the spaces, the line breaks, the quotes and the order of the statements of a source (the formatting).

## Part A. The current ways to change a diagram

All claims come from the code. A reference `File.scala:12` is a path under the repository. The diagram [current-paths.dot](current-paths.dot) shows the three paths.

### A.0 The shared core

Each view of a diagram has one `GraphState(text, viewerGraph, format, lastOrigin, graphInSync)` (`viewer/.../state/InternalPhases.scala:17-28`). Two `Var`s are lenses on it:

- `sourceText` (`InternalPhases.scala:206-240`). A new text sets `graphInSync = false` at once, and a paced parse follows (`EditorPacing`). When the parse of the same text lands, the graph and `graphInSync = true` go into the state (`InternalPhases.scala:125-160`).
- `fullGraphV` (`InternalPhases.scala:241-268`). A new graph goes through `applyGraphEdit` (`InternalPhases.scala:272-292`): the printer of the format writes the **whole text** again with `graphToText(newGraph, omitInternal = true)`. The edit is ignored while the graph is out of sync, and refused when the diagram is locked or when the file would lose content (A.1, "Guards").

The model has no memory of the text:

- **The DOT parse flattens the scopes.** DOT text goes to `ScalaGraphviz.structureJson` (the parser and the attribute resolver of the Graphviz port) for the `dot` engine, or to viz-js `dot_json` for the other engines (`viewer/.../backends/graphviz/Graphviz.scala:98-115`). The JSON gives each element its effective values. `toViewerGraph` copies them (`shared/.../simplegraph/ToViewerGraph.scala:103-114`). The model then has no `node [...]` defaults: `defaultNodeAttributes` stays empty after a DOT read (`VizViewerGraphElements.scala:55-64`).
- **No positions.** The AST of the port has no text ranges and no comments (`graphviz/shared/.../dotlang/Ast.scala`). Mermaid goes through mermaid.js in the viewer (`MermaidExtractor.scala:55-57`).
- **The printers write a canonical form.** The DOT printer writes the header, the root `graph`, `node` and `edge` statements, the clusters in `_gvid` order, the nodes, then the arrows in the subgraph that declared them (`shared/.../graph/ViewerGraphElementsToText.scala`). It quotes each id and value, and it writes one attribute on each line when a list has more than one. The Mermaid printer also writes its own order. It puts the `%%` comments of a flowchart back before their anchor statements (`MermaidComments.scala`, `FromViewerGraph.scala:205-224`).

### A.1 Way 1: the source editor

**What it reads and changes.** The editor is CodeMirror 6 in the Sources tab (`components/codeMirror/CodeMirror.scala`, mounted in `rightPanel/SourceTab.scala:90`). Each key sets `sourceText` at once (`CodeMirror.scala:56-79`). Only the parse waits. So the text is the truth, and the model follows it.

**How a change of another way gets back into the editor.** For each new `sourceText`, the editor gets one change that replaces the whole document, from 0 to the end (`CodeMirror.scala:100-109`). There is no diff, and the code does not keep the cursor or the scroll. A canvas edit, an undo, a paste, a file reload and a `gx` change all arrive in this way.

**Features.** `basicSetup`, `indentWithTab` and `@viz-js/lang-dot` (`CodeMirror.scala:36-42`). That language package gives only highlight, folds and indents: no completion, no lint, no hover. The grammar is always DOT, so a Mermaid source gets the DOT highlight. A parse error shows as a box under the editor, not on a line (`SourceTab.scala:96-123`). No code connects an element to a text range in either direction.

**Persistence.**

- Web: each change of the text goes to `localStorage` at once (`DiagramPersistence.scala:175`, `Persistence.scala:409-420`).
- Desktop: the text stays in memory. A save (⌘S, or the unsaved-changes dialog) writes the file with a compare-and-swap and keeps the line endings (`desktop/FilePersistence.scala:248-351`).
- A change of the file from outside (another editor, `gx`) comes back through a poll of the Tauri shell (`desktop/src-tauri/src/main.rs:3206-3358`). A clean view takes the new text with `replaceDocument`, which replaces the text and parses it again (`Persistence.scala:130-154`, `InternalPhases.scala:423-430`). A view with an unsaved edit keeps its text, and a banner offers "Load the file" or "Keep my edit" (`DocumentConflictBanner.scala`).

**Undo.** One history for the view (`state/UndoOps.scala`). A step holds the whole text, the hidden and collapsed elements, the layout, the renderer and the selection. Keys in the editor join the current gesture, and changes less than one second apart merge (`UndoHistory.scala:14-30`). Undo writes the earlier text back, byte for byte.

**Guards.** `RoundTripLoss.scan` lists the content that a reprint drops: DOT comments and `strict`, and some Mermaid lines (directives, `click` callbacks, icons, link ids, accessibility text, state-diagram notes and regions) (`shared/.../backends/RoundTripLoss.scala:13-64`). The text form, the order of statements and the default statements are not in the list. The viewer checks the list only for a diagram with a file (`keepTextWhole = isFileBacked`, `ViewerState.scala:205`). A diagram of the web app loses that content with no message.

| | |
|---|---|
| **Strengths** | Full control and the full language. The text reaches the store at each key, so no typed text is lost. The `graphInSync` guard keeps a stale graph from a print over typed text. One undo for text and canvas. Careful file saves: compare-and-swap, line endings, a conflict banner. |
| **Weaknesses** | The person must know the syntax. A change from another way replaces the whole document, so the cursor and the scroll go. No completion, lint, hover or element link. Mermaid gets the DOT highlight. |
| **Improvements** | Apply a change of another way as a small CodeMirror change (needs D2). A language mode for Mermaid. Completion and hover from the attribute schema, and "no effect" diagnostics from ADR 0005 (D10). Show the text range of the selected element. |

### A.2 Way 2: the UI actions

**What they read and change.** The UI actions read the model and write one of three kinds of state:

| Kind of state | Actions | How the write goes |
|---|---|---|
| The source, through the model | attribute rows of the selection toolbar and of the Diagram panel, label dialogs, new node, new arrow, move an arrow end, group, ungroup, move to a group, rank alignments, combine into a record or a table, split, transpose, cell edits, add or remove a row or a column of a table, reverse, duplicate, delete | `fullGraphV`, then the reprint (A.0) |
| Metadata | hide, show, fold, unfold, tags, notes, lock, the renderer and the format | metadata `Var`s, then the library entry |
| Layout | drag, nudge, Freeze, Arrange, bend points | `layout.set`, then `<file>.layout.json` |

Only 14 source operations go through `SourceCommand` (12 call sites of `runSourceCommand`): group, ungroup, the five rank-alignment commands, combine into a record or a table, split a record or a table, transpose, reset, and `SetAttribute` for "Match width". The other source edits use a lens on `fullGraphV` (the attribute rows: `ViewerState.scala:1004`, `AttributesOps.scala:58`) or call `fullGraphV.update` directly (new node, new arrow, cell edits, delete, duplicate). So the vocabulary that `gx` uses covers a small part of the UI.

**The attribute UI.**

- The selection toolbar (`components/AttributesToolbar.scala`) rebuilds when the selection changes, and not when the graph changes. A rebuild on each write destroyed the control in use, for example a slider (`AttributesToolbar.scala:38-47`). The rows track the graph through the lens.
- For several elements, a key is `Single` when all elements have the same value, and `Multiple` when not (`AttributesOps.scala:113-141`). A write keeps the own value of each element for a `Multiple` key. A mixed selection (a node and an arrow) gets no rows.
- The known attributes are about 90 `DotAttribute` objects (`shared/.../formats/dot/attributes/DotAttributes.scala`), the HTML cell attributes (`HtmlCellAttributes.scala`) and the Mermaid vocabulary (`MermaidVocabulary.scala`). Each view writes its row list by hand, and `Settings` repeats the lists for the rules. An attribute has no type beyond "a list of values" or "text".
- The rules of ADR 0005 (`settings/Settings.scala:376-379`) hide a row that has no effect, and show "No effect on n of m" for a selection.
- The rows show the own values of each element, plus the Mermaid class and inline style (`AttributesOps.scala:107-111`). They do not show inherited values. A value of the notation shows as the default, with the note "From the X notation", and the UI never writes it.
- One set of rows serves DOT and Mermaid, always with the Graphviz attribute names. The Mermaid printer turns them into Mermaid syntax.

**What the UI can focus on today.**

- A node, an arrow or a group. A collapsed group is selected as its box, a proxy node id. The toolbar then shows node rows, while the lens writes to the group.
- The diagram is not a selection: it is a section of the right panel (`state/UIState.scala:10-11`).
- A cell of a record or of an HTML-like table: `SelectedCell(nodeId, path)` (`state/RecordCellOps.scala:21`). For a table, the path is `List(row, cell)` of the top table only, so a cell of a nested table has no address (`HtmlLabelOps.scala:28`). The toolbar edits the attributes of one HTML cell (`bgcolor`, `color`, `align`, `valign`, `colspan`, `rowspan`, `border`, `padding`, `port`). A record cell has a port and text, but no attributes.
- A table row and a table are not a focus. The row and column commands use the path of the selected cell.

**Undo.** A step is a snapshot (A.1). A pointer down or a key outside a text field starts a gesture, and the writes of one gesture inside one second are one step. Tags, notes, the lock, the format and a rename are not undo steps.

| | |
|---|---|
| **Strengths** | No syntax. Direct work on the canvas. One write funnel (`fullGraphV`) applies the lock, the sync guard and the loss guard to each edit. The rows take any `Var[AttributeUpdates]`, and the HTML cell rows already use this. Clear rules for a selection of several elements. Snapshot undo for each action, with no work for each operation. |
| **Weaknesses** | Each source edit reprints the whole text (A.5). A file with comments refuses the edit with "Make the change in the text instead". Two write paths: most actions do not use `SourceCommand`. The rows do not show inherited values, so a row can show a default that the element does not have. Row lists are written by hand in four views and in `Settings`. Only one cell at a time, no row or table focus, no record cell attributes. A collapsed box shows node rows for a group. |
| **Improvements** | Send each action as an `Edit` (D1). Patch the text, not reprint it (D2). Show the scope of each value (D4). One schema for the attribute rows and for the rules. A focus for a row, a table and the diagram. |

### A.3 Way 3: the `gx` command line

**What it reads and changes.** A change command (`set`, `reset`, `group`, `ungroup`, `combine-record`, `split-record`, `transpose-record`) runs `changeWith` (`gx-cli/.../gx/Cli.scala:835-873`):

1. It reads the file, with a SHA-256 hash and the line ending (`Documents.scala:50-57`).
2. It parses the text with `DiagramText.parseNamed`. DOT goes through the same `ScalaGraphviz.structureJson` as the viewer. Mermaid goes through `MermaidFlowchartParser`, a Scala reader for flowcharts only (`gx-core/jvm/.../DiagramText.scala:41-68`).
3. It refuses a locked diagram (`Cli.scala:998-1006`).
4. It runs `SourceCommands.run` (`Cli.scala:797-805`). `set --diagram` uses the lens `AttributesOps.diagramAttributesUpdates` of the viewer instead (`Cli.scala:698-722`).
5. It prints the **whole text** with the printers of the viewer (`DiagramText.scala:91-96`).
6. It refuses a text that drops listed content, unless the person gives `--reformat` (`Cli.scala:845-857`).
7. It writes the file with a compare-and-swap on the hash, and an atomic move (`Documents.scala:72-81`, `AtomicFiles.scala:51-78`). A conflict gives exit code 5.

The metadata commands (`hide`, `collapse`, `tag`, `note`, `lock`, ...) write the library entry through `MetadataCommands`, never the file. Only `gx` uses `MetadataCommands`; the viewer sets its metadata `Var`s directly. No `gx` command writes the layout. `open`, `select` and `fit` go to the desktop over the socket (`LiveViewCommand`). A source edit never goes over the socket. `LiveViewCommand.PushText` exists, but no `gx` command sends it.

**How a change gets back.** `gx` does not tell the desktop. The desktop sees the new file through its poll, and the view takes it with `replaceDocument` (A.1). After the first gesture of the person, the change becomes an undo step of the view, and it can merge with the last step of the person when it comes less than one second later (`UndoOps.scala:193-218`). An arrow id holds its order (`seq`) in the source, so a reprint that changes the order of arrows can drop a selected arrow (an inference; no test covers it).

**Is `gx` a third path?** No. It is the path of the UI actions without a screen: the same `SourceCommand` values, the same operations on `ViewerGraph`, the same printers and the same loss check. Its result reaches the view by the path of the source editor. What only `gx` has: the file as the transport, a separate process for each command, `--reformat`, the JVM parsers (for Mermaid, a different parser), and the only use of `MetadataCommands`.

Differences of the parse from the viewer:

- For a DOT source with an engine other than `dot`, the viewer reads viz-js and `gx` reads the port.
- For Mermaid, the viewer reads mermaid.js and `gx` reads its own flowchart reader. The `gx` reader refused `B -- yes --> C` in our experiment, and the viewer draws it. `gx` cannot change a state diagram.
- The viewer removes a `\n` at the start of each `label="` value before the parse (`Graphviz.scala:119-123`), and `gx` does not.

| | |
|---|---|
| **Strengths** | Works without the desktop, and agents use it well (`--json`, element names that are safe in a shell). The file is the only copy. The write is atomic and safe with a compare-and-swap. The same edit code as the UI. |
| **Weaknesses** | Each command rewrites the whole file: the text form, the order and the default statements go, and the drawing can change with no message (A.5). Ten commands give ten rewrites and ten reloads in the view. Mermaid and the non-`dot` engines get a different parse than the viewer. The rank-alignment and table commands of `SourceCommand` have no `gx` verb. Two implementations of the metadata tier. |
| **Improvements** | Write a patch, not a reprint (D2). Send an `Edit` to the live view when the desktop shows the diagram, so the edit joins its undo history with a name. Accept several edits in one command (one read, one write). Use one parse for both hosts. |

### A.4 How the ways stay in sync

| Pair | Mechanism | Gap |
|---|---|---|
| Source editor → model | Each key sets the text; a paced parse sets the graph. | None for the content. The canvas waits for the parse. |
| UI action → source editor | The printer writes the whole text; the editor gets a whole-document change. | The text form, the default statements and, on the web, the comments go. The cursor goes. |
| Model edit while out of sync | `applyGraphEdit` ignores it. | The person gets no message for an ignored edit. |
| `gx` → open desktop view | A file write, the poll of the shell, then `replaceDocument`. | A full parse; the change is an unnamed undo step. A view with an unsaved edit gets a conflict banner. |
| Desktop view → `gx` | The person saves the file; `gx` reads the file. | `gx` does not see unsaved edits. |
| Web app ↔ `gx` | None. The web app has no files. | - |
| Metadata (all ways) | The library entry; the shell polls it every 400 ms. | Two implementations (`MetadataCommands` in `gx`, the `Var`s in the viewer). |

### A.5 What an edit does to the source: an experiment

The files are in [examples/](examples/). The commands ran with an isolated `GX_HOME` and `gx` 0.9.6.

**DOT.** `gx set payments.dot node:web color=red` on [payments-before.dot](examples/payments-before.dot):

1. The first run stopped with exit 4: "gx writes the whole file again, and that removes the comments". This guard works.
2. With `--reformat`, the result is [payments-after-gx-set.dot](examples/payments-after-gx-set.dot). Compared with the source:
   - All comments are gone.
   - The root `node [shape=box, style=rounded, fontname="Helvetica"]` is gone. Each node now has `shape`, `fontname` and `style` of its own.
   - The `node [...]` default of `cluster_front` is gone. `web` and `mobile` now have `fillcolor` and `style` of their own.
   - The statement `graph [labelloc=b]` was the last statement. It moved to the top of the root graph.
   - The arrow `api -> db` was a root statement. It moved into `cluster_back`.
   - Each id and value has quotes, and each attribute list has one attribute on each line.
3. **The drawing changed.** Graphviz `dot` puts the labels of both clusters at the top for the source, and at the bottom for the result, because `labelloc=b` now comes before the clusters.
4. The same edit on a copy with no comments wrote the file with exit 0 and no message, and the cluster labels moved in the same way. The loss check protects comments, but not the meaning.

This is the open topic about the DOT writer (the memory note "discuss-dot-writer-inheritance"): the writer hoists root graph attributes and bakes inherited values.

**Mermaid.** `gx set checkout.mmd node:A fillcolor=yellow` on [checkout-before.mmd](examples/checkout-before.mmd) gave [checkout-after-gx-set.mmd](examples/checkout-after-gx-set.mmd). The `%%` comment stayed. The order changed: the `classDef` moved to the top, the nodes moved before the arrows, `class D warn` became `D[Retry]:::warn`, and the new value became a `style A fill:yellow` line. The model names the value `fillcolor`, the Graphviz name, and the printer turns it into Mermaid syntax. A first version of the file with `B -- yes --> C` failed in `gx` with "unsupported or invalid statement".

### A.6 Summary of part A

| | Source editor | UI actions | `gx` |
|---|---|---|---|
| Reads | the text | the model (`ViewerGraph`) | the file, then the model |
| Changes | the text | the model | the model |
| Back to the text | it is the text | whole reprint | whole reprint, then a file write |
| Comments | kept | web: lost; desktop file: edit refused | refused without `--reformat` |
| Text form, order | kept | lost | lost |
| Inheritance | kept | baked into each element | baked into each element |
| Sync to the other ways | whole-document change in the editor | the same | file poll, then `replaceDocument` |
| Needs the syntax | yes | no | the attribute names (Graphviz names) |

## Part B. The design space

### B.1 What a design must decide

Each design below is a choice on six questions. The current design gives one answer to each question, and a small change to one answer can miss a better combination.

| Question | The answer today |
|---|---|
| Q1. What is the truth: the text, the model, or a tree with all the text? | The text. The model is a parse of the text, and a graph edit replaces the text. |
| Q2. How does an edit get into the text? | The printer writes the whole text again. |
| Q3. What can a way ask for? | Each way has its own list. `SourceCommand` covers some UI edits and all `gx` edits. |
| Q4. Where does the person edit? | Text, toolbars, panels, canvas gestures, the command line. |
| Q5. What does the model know about inheritance? | Nothing. The parse gives each element its effective values. |
| Q6. How is an element identified? | By its name (node, group) or by its ends and its order (arrow). A cell has a path in its label. No element knows its text range. |

### B.2 Laws for any design

These laws make "the edit does not damage the source" exact. A test can check each one. The names `parse`, `print` and `apply` are the operations of a design, not code that exists.

- **L1. Agreement.** The text and the model agree after each edit: `parse(applyToText(t, e)) == applyToModel(parse(t), e)`.
- **L2. No change, no edit.** An edit that changes no value leaves the text the same, byte for byte.
- **L3. Locality.** The text outside the part that the edit names stays the same, byte for byte. Comments, spaces, quotes and the order of statements stay.
- **L4. Meaning.** The drawing of each element that the edit does not name stays the same. No value moves from one scope to another scope.
- **L5. Undo.** Undo gives back the text before the edit, byte for byte.

Today the reprint keeps L1 (with known gaps) and L2 (the guard in `applyGraphEdit`). It keeps L5. It breaks L3 always, and L4 in the experiment of part A.5.

### B.3 The designs

Cost: S is days, M is one to three weeks, L is one to two months, XL is more. Risk is the chance that the design does not do its job, or that it breaks a thing that works today.

#### D0. Property panel on the lens of today (the minimal design)

- **Idea.** A panel next to the source editor shows the attribute rows of the selection: the rows that the selection toolbar shows today, with the rules of ADR 0005. It writes through `elementAttributesUpdates` and `diagramAttributesUpdates`, thus through the reprint.
- **Makes easy.** A fast first version. It reuses the rows, the previews and the effect rules. It works for DOT and Mermaid as the toolbar does.
- **Makes hard.** Each edit prints the whole source again. In the web app a DOT edit removes the comments with no message. In the desktop app the edit is refused for a file with comments. Inherited values become values of each element, and the drawing can change (part A, A.5). The panel shows flat values, and it cannot say where a value comes from, except for the notation look. A table row is not a focus.
- **Cost.** S.
- **Risk.** Low for the code. High for the product: a friendly panel makes more edits, and each edit rewrites the file of the person.

#### D1. One edit vocabulary for all ways

- **Idea.** Each way asks for a change as one value of one type, `Edit`, which grows from `SourceCommand`. Examples: set or remove an attribute at a scope, set a label, add or remove a node, an arrow or a group, move a node into a group, add a row to a table, set an attribute of a cell. The UI, `gx`, the socket, a palette and an agent send the same values. Each back end has one interpreter. The text editor stays free text.
- **Makes easy.** The same edit has the same result from each way. The ADR 0005 check "does this setting have an effect" has one home. One test suite covers all ways. Undo steps get names. The app can log, replay and preview edits.
- **Makes hard.** Much UI code calls the `ViewerGraph` operations directly (part A, A.2). Continuous gestures (a drag) are layout edits, not source edits, and they need their own small vocabulary.
- **Cost.** M, and it can grow one edit at a time. The code already started it (`SourceCommands`, "D7.1" in its comments).
- **Risk.** Low.

#### D2. Text patches: the text stays the truth

- **Idea.** The parse keeps a text range for each statement, each attribute and each id: a concrete syntax tree (CST). An `Edit` becomes the smallest text patch. Examples: change one value; add `color=red` to the attribute list of a statement; add `web [color=red];` in the right scope when the node has no statement of its own. The normal parse of the new text gives the new model. When no small patch exists, the patch replaces the smallest statement or block that holds the change. The reprint of the whole text stays only as the last fallback, with the refusal of today.
- **Makes easy.** Comments, the text form, the order of statements and the scopes stay. The diff is small and easy to read in git and for an agent. CodeMirror gets the patch as a change, so the cursor, the scroll and the undo of the editor work. `gx --reformat` becomes rare. The text ranges also give "select on the canvas, show in the text" and the reverse.
- **Makes hard.** Each language needs a patch planner (DOT, Mermaid flowchart, Mermaid state). The planner must choose the scope of a new value (see D4 and question 2). Structure edits (combine into a table) change much text. A patch must agree with the parse (L1), so the design needs a strong test bed. The Graphviz corpus in `graphviz/corpus` is a good one.
- **Cost.** M for the attribute edits of DOT. L for all edits in DOT and Mermaid.
- **Risk.** Medium. Property tests on L1 to L4 over the corpus make it lower. The DOT parser of the port (`graphviz/.../dotlang/DotParser.scala`) is a start: it gives a faithful tree, but with no ranges and no comments.

#### D3. The model is the truth, and the text is a view

- **Idea.** The app keeps a full-fidelity document tree as its state: the statements, the scopes, the comments and the spaces. Each way edits the tree. The text editor shows the print of the tree, and each key goes through an incremental parse into the tree (as in Roslyn, or in a structured editor with a text view).
- **Makes easy.** One state for all ways. An edit can go to any scope. The print is exact. A UI edit does not wait for a parse.
- **Makes hard.** Text that the person types is often invalid for a short time, so the tree needs an error-tolerant parse. That parse is the D2 parser and more. `InternalPhases` and all the operations change, because they work on `ViewerGraph`. `gx` must change in the same way. The truth moves from the file into the memory of one process, which fits badly with ADR 0001 and with outside writers such as `gx` and other editors.
- **Cost.** XL.
- **Risk.** High.

#### D4. A scoped model: each value knows its scope

- **Idea.** The parse keeps where each value is set: on the element, in a `node [...]` or `edge [...]` statement of a group or of the diagram, in a class, in the notation, or as a default of the renderer. The model gives the effective value on read. Today the parse flattens the scopes before the model gets the graph, because the DOT parse goes through the structure JSON of Graphviz (part A, A.0).
- **Makes easy.** The inspector can show "color: blue, from the group Front". An edit can target a scope ("all nodes of Front"). "Reset to the inherited value" is a clear action. The DOT writer stops baking inherited values (the open topic about the DOT writer).
- **Makes hard.** The model changes for each reader. The renderers want effective values, so the resolved graph stays as one view (as `drawnGraph` is today). The order rules of DOT must be exact: a default applies only to the statements after it, and a root attribute after a cluster does not reach that cluster. Mermaid has a different set of scopes (`classDef`, `class`, `style`, `linkStyle`).
- **Cost.** L. The Graphviz port already resolves the scopes for its layout, so the work is to keep the scope of each value, not to write the resolution again.
- **Risk.** Medium to high, because the semantics of Graphviz are subtle.

#### D5. An inspector of the focus

- **Idea.** One panel follows the focus: the diagram, a group, a node, an arrow, or a label part (a row or a cell of an HTML-like table, or a field of a record node). A path at the top shows the focus and lets the person move up: diagram › group › node › row › cell. The panel shows the identity (id, kind, label), the settings that apply (ADR 0005), the scope of each value, and actions (reset, apply to the group). It writes through D1 edits.
- **Makes easy.** Goals 1 to 3 of the task. One place to learn. Keyboard control. The same panel for DOT and Mermaid, because it shows the model, not the syntax.
- **Makes hard.** A label part is not an element today: it lives inside the label string of its node. The selection and the focus must hold a node and a path in its label. HTML-like tables have their own attribute set (`bgcolor`, `border`, `align`, `port`, ...), so the rules of ADR 0005 need a cell context (the `Cell` kind already exists in the decision). Graphviz gives a `<tr>` no attributes, so a row edit sets the attribute on each cell of the row.
- **Cost.** M for the UI, with D1.
- **Risk.** Low to medium.

#### D6. A structure outline, up to a projectional editor

- **Idea.** A tree of the diagram: diagram, groups, nodes, label parts, and arrows under their scope. The person moves a node into a group with a drag, renames in place, and reorders rows. The inspector (D5) is the detail pane. In the strong form, the text editor becomes optional, and the person never sees the syntax.
- **Makes easy.** Goal 3 in full. Navigation in a big diagram. Table rows as items of the tree.
- **Makes hard.** The strong form needs D3. DOT that people write has statements that a tree shows badly: an arrow to a subgraph (`a -> {b c}`), and attribute statements between other statements. The Elements panel (`ElementsList.scala`) already shows a list, so the two must become one.
- **Cost.** M for an outline on top of D5. XL for a full projectional editor.
- **Risk.** Medium for the outline. High for the strong form.

#### D7. A command palette

- **Idea.** A list of all edits and commands that the person can search, filtered by the focus and by the effect rules of ADR 0005. A command asks for its parameters in small prompts.
- **Makes easy.** Speed for expert users, and a way to find commands. The same names as `gx`.
- **Makes hard.** It needs D1 with a name and a parameter schema for each edit. It gives little help to choose a value, for example a color.
- **Cost.** S to M with D1. `Commands.scala` and the command window exist (M.21).
- **Risk.** Low.

#### D8. Edits in natural language

- **Idea.** The person writes "make the database nodes cylinders". A language model answers with a list of D1 edits. The app shows the patch (D2) as a preview, and the person accepts or refuses it.
- **Makes easy.** Bulk edits, and edits by meaning, with no syntax.
- **Makes hard.** A network connection, a key and a cost. A wrong edit, so the preview is necessary. The web app has no safe place for a key. The text of the diagram goes to a service. Today an agent already does this from outside the app, with the `gx` skill.
- **Cost.** M with D1 and D2.
- **Risk.** Medium for the quality, and a privacy decision.

#### D9. Classes and kinds as the main way to style

- **Idea.** Change the habit: the person sets a style once on a class or a kind (DOT `class`, Mermaid `classDef`, the kinds of ADR 0006). The inspector edits the class, and a value on one element is the exception.
- **Makes easy.** Diagrams that agree with themselves, small sources, and one edit for many elements.
- **Makes hard.** DOT has no class styles: Graphviz uses `class` only for SVG. The app must add a style sheet for DOT, as the notations do, and plain Graphviz does not draw it, so an export is necessary.
- **Cost.** L.
- **Risk.** Medium to high, because it changes the direction of the product.

#### D10. A smart text editor

- **Idea.** Make way (1) friendly: completion of attribute names and values from the schema of `DotAttributes`, help on hover, color swatches and pickers in the text, "this setting has no effect" (ADR 0005) as a diagnostic, quick fixes, and a link from a statement to its element on the canvas.
- **Makes easy.** People who like text keep the text. The diffs are small by nature. No new state.
- **Makes hard.** It does not meet goal 3: the person still sees the syntax. Good features need the text ranges of D2. CodeMirror needs a language mode for DOT and for Mermaid.
- **Cost.** M.
- **Risk.** Low.

### B.4 Designs that change the three current ways

- **The source editor.** D2 lets a UI edit reach the editor as a small change, not as a new document, so the cursor stays. D10 makes the editor friendly. D3 makes it a view of the tree. D6 in its strong form makes it optional.
- **The UI actions.** D1 sends each action as an `Edit`. D2 replaces the reprint for most actions, so the refusal "make the change in the text instead" becomes rare. D4 lets an action target a scope.
- **gx.** D1 is mostly done for `gx`. With D2, `gx set` writes a patch, and `--reformat` is necessary only for structure edits. A further change: when the desktop shows the diagram, `gx` can send the `Edit` to the live view, so the edit joins the undo history of the view (part A, A.3).

### B.5 Comparison with the minimal design

"Goal 1, 2, 3" are the three requirements of the task: a friendly way, a focus on one element (with table rows), and no need to know the syntax. "Keeps the source" means L3 and L4.

| Design | Goal 1 | Goal 2 | Goal 3 | Keeps the source | Inheritance shown | Cost | Risk |
|---|---|---|---|---|---|---|---|
| D0 property panel | yes | no rows | yes | no | no | S | low code, high product |
| D1 one vocabulary | - | - | - | no change | no | M | low |
| D2 text patches | - | - | - | yes | no | M (DOT attributes) to L | medium |
| D3 model is the truth | - | - | - | yes | possible | XL | high |
| D4 scoped model | - | - | - | helps L4 | yes | L | medium-high |
| D5 inspector | yes | yes | yes | as its back end | with D4 | M | low-medium |
| D6 outline / projectional | yes | yes | yes | as its back end | with D4 | M to XL | medium-high |
| D7 palette | partly | partly | partly | as its back end | no | S-M | low |
| D8 natural language | yes | partly | yes | as its back end | no | M | medium |
| D9 classes and kinds | partly | no | partly | as its back end | yes | L | medium-high |
| D10 smart text editor | partly | partly | no | yes | partly | M | low |

A "-" means that the design is not a surface: it does not serve the person directly. It makes the surfaces better. The useful combinations are:

- **P0 = D0.** Fast, and it makes the damage of the reprint larger.
- **P1 = D1 + D2 + D5, then D4.** The recommendation (see below).
- **P2 = D3 + D6.** The large bet: a structured editor with a text view.

The diagram [design-space.dot](design-space.dot) shows which design builds on which.

## Part C. Recommendation

This is the first recommendation. Part M adds requirements for more languages, and M.10 changes the order. The reasons in C.2 and the hard cases in C.4 stay valid.

### C.1 What to build first

Build P1: the inspector (D5) on one edit vocabulary (D1), with text patches (D2) as the way back to the text. Build it in this order. Each step is useful alone, and each step helps the three current ways too.

1. **The first `Edit` values (D1).** Add the attribute edits at a focus to the vocabulary: set or remove an attribute on an element, on the diagram, and on a table cell (a node and a path). Send the attribute rows of the toolbar and of the Diagram panel through them. The behavior does not change. Size: small.
2. **DOT text patches for attribute edits (D2, first slice).** Keep a text range for each statement, attribute list, attribute and id, and keep the comments. The DOT parser of the port is the start. Write a planner for "set" and "remove" on a node, an arrow, a group and the diagram. Use it first in `gx set`, because the corpus can test it with no screen (laws L1 to L5 as property tests). Then use it in the viewer for the same edits, and give the editor the patch as a small change. Size: medium.
3. **The inspector (D5) for the diagram, a group, a node and an arrow.** A pane next to the source editor, so the person sees the text and the form together. A path at the top shows the focus. The pane reuses the rows, the previews and the rules of ADR 0005, and it writes `Edit` values. Size: medium.
4. **The scope of each value (D4), for display.** The inspector shows "from the group Front" or "default of Graphviz". The first version writes each edit on the focus, which is always local and correct. A choice "write to the group" comes after. Size: large, but it can start read-only.
5. **Label parts.** Rows and cells of HTML-like tables as a focus, with a patch inside the label value. Record fields after that. Size: medium.
6. **Mermaid patches** for the flowchart. Size: medium.
7. **Later:** a command palette (D7) and a smart text editor (D10) on the same vocabulary and the same text ranges. Edits in natural language (D8) after a decision about the service and the privacy.

The diagram [proposed-paths.dot](proposed-paths.dot) shows the result. The mock-up [inspector-mockup.dot](inspector-mockup.dot) shows the inspector with a table cell as the focus.

### C.2 Why this order

- **The damage is in the way back to the text, not in the surface.** A friendly panel on the reprint (D0) makes more edits, and each edit rewrites the file (A.5). So the first work makes the most frequent edit safe: an attribute edit in DOT.
- **Each step gives value to all ways.** After step 2, `gx set` needs no `--reformat` for an attribute, the desktop stops the refusal of attribute edits on a file with comments, the web app stops the loss of comments for these edits, and the editor keeps its cursor.
- **The risk can be tested.** The laws L1 to L5 are exact, and the Graphviz corpus gives many real sources. A failed patch can fall back to the reprint and its guard of today.
- **The inspector needs no new state.** It reads the model of today and writes `Edit` values. So it can grow while the back end changes under it.
- **The large bets stay open.** D3 and the strong form of D6 are not necessary for goals 1 to 3. The text ranges of D2 are also the first part of a full-fidelity tree, if D3 is necessary later.
- **D4 is necessary for honest inheritance, but not first.** An edit on the focus is correct without it. D4 changes what the inspector can show and where it can write.

### C.3 What not to build now

- **D0 alone.** It is cheap, but it moves the problem to more users.
- **D3 (the model is the truth).** The cost is XL, and it fits badly with ADR 0001 and with outside writers.
- **D6 in its strong form, and D9.** They change the direction of the product. Decide them after the inspector exists.
- **D8.** It needs D1 and D2, and a decision about a service.

### C.4 Hard cases for the patch planner

These cases decide the size of step 2. The corpus tests show how often each case occurs.

- **A node with no statement of its own** (it is only in arrows). The planner adds `web [color=red];`. A node statement inside a subgraph makes the node a member of that subgraph, so the planner must add the statement in the root graph or in the scope of the first mention.
- **An arrow statement with more than two ends** (`a -> b -> c [color=gray]`). One attribute list serves two arrows. A change of one arrow splits the statement.
- **`style`.** The model splits `style` into parts (filled, rounded, ...). The patch must write the one `style` string of the source.
- **A value that the element only inherits.** An edit on the focus adds an own value. This changes the meaning only for the focus, as the person asked.
- **A default after a statement.** In DOT, `node [color=blue]` applies only to the statements after it. A new statement at the end of a scope can get defaults that the element did not have before. The planner must check the order.

## Part M. Many languages at several levels

Added after the first review (2026-12-02). The review added three requirements. Part M examines them, and it changes the order of part C.

### M.1 The new requirements

- **R4. Languages at different levels.** Add input languages: all Mermaid diagram types (most are render-only today), PlantUML, and more later. Mermaid and PlantUML mostly describe meaning (a class, a message). DOT describes a diagram (a box, an arrow).
- **R5. Lower without loss.** Translate from a high level to the diagram level, and keep the high-level information.
- **R6. Output at either level.** Write a diagram-level format (DOT), or a semantic format (PlantUML, a Mermaid class diagram) when the model has enough information.
- And the app must understand the structure of each language, so that an edit has a meaning: "add a method to this class", not only "change this label".

### M.2 What the code has today for this

- **One model level.** `ViewerGraph` is at the diagram level, with the Graphviz attribute names.
- **A semantic level inside DOT.** A notation and the `kind` of each element (ADR 0006) give meaning to the diagram elements. `gx extract` reads code and writes DOT with kinds: it lowers the meaning to the diagram level and keeps it. `Notation.drawn` adds the look of each kind. This is R5 for two notations (type hierarchy, call graph).
- **Extractor, printer, renderer** (ADR 0002, `viewer/.../backends/DiagramLanguages.scala`). There are two languages: DOT and Mermaid. A printer takes a `ViewerGraph`. A renderer draws the text that its printer makes from the visible graph. The renderer menu (Auto, Graphviz, Mermaid) selects the renderer, so a DOT diagram can show through the Mermaid flowchart printer.
- **Render-only types.** Only a Mermaid flowchart and a `stateDiagram-v2` get a graph (`MermaidExtractor.scala:40-43`). A class diagram, an ER diagram or a sequence diagram has only the Mermaid renderer, which draws the source. The app does not understand these diagrams, and it cannot edit them.
- **A loss report for one language.** `RoundTripLoss` names what a reprint of one text drops. It is the seed of a loss report for a translation.

### M.3 Two questions that the first draft mixed

- **The truth**: the copy that wins when two copies disagree, and the copy that persists. ADR 0001 made the file the only copy.
- **The hub**: the model that each language maps into and out of, and that edits act on.

R4 to R6 ask for a rich hub, with levels. They do not force the truth to move into the model. A rich hub works with the text as the truth: each parse gives the hub, and each edit goes back into the text of its language. The two questions have separate answers (M.5 and M.6).

### M.4 A hub with levels

The diagram [levels.dot](levels.dot) shows this part.

- **Level S (semantic).** A diagram with a notation. Each element has a kind with an exact meaning. A relation has a kind (inheritance, composition, a message). An element can have parts (the members of a class, the attributes of an entity). Some notations have an order (the messages of a sequence diagram). A notation has a schema: its kinds, the attributes of each kind with their types, the parts, and the relations that it permits.
- **Level D (diagram).** Nodes, arrows, groups, label parts and visual attributes: the `ViewerGraph` of today.
- **Level P (drawing).** Positions, routes and the SVG (ADR 0004).

Three maps connect the levels:

- **Lower (S to D).** The notation gives each kind a shape and a look, as ADR 0006 does today. Each D element keeps a trace: the notation, its kind, and the id of its S element. A part becomes a label part, for example a member becomes a row of a table label. In DOT, the trace is attributes (`notation`, `kind`, and a kind on each cell), so a lowered DOT file can be lifted again.
- **Lift (D to S).** It is possible when the D elements have the kinds of a known notation. An element with no kind stays at level D.
- **Layout (D to P).** The engines.

Not every notation lowers well to nodes and arrows. A sequence diagram has lifelines and an order in time, and Graphviz draws it badly. Such a notation keeps its own renderers (Mermaid, later PlantUML), and it translates only at level S.

New laws, in addition to L1 to L5 (B.2):

- **L6. Lift undoes lower.** `lift(lower(s)) == s` for each notation that lowers, so no meaning is lost.
- **L7. A translation names each loss.** `parse(print(m))` gives `m` without the items of the loss report, and nothing else is different.

### M.5 Options for the hub

- **H1. Only level D, with the meaning in attributes (today).**
  - Makes easy: one model, the edits of today, no new types.
  - Makes hard: parts and order have no home; a translation reads meaning from text attributes; each notation adds attributes with no schema, so the inspector cannot know them.
  - Cost: S for each notation. Risk: the model becomes a set of conventions that no code checks.
- **H2. One typed graph, with a schema for each notation.** The structure of level D (elements and parts) plus a small metamodel: for each notation, the kinds, the typed attributes of each kind, the parts and the relation kinds. Level S is the same graph, read through the schema.
  - Makes easy: a new language is an extractor and a printer for the graph, and maybe a new schema. Edits stay generic (set an attribute, add a part, add an element of a kind), and the schema checks them. The inspector and the rules of ADR 0005 read the schema, so a new notation gets a form with no new UI code. The table rows of the first requirement and the members of a class are the same thing: parts.
  - Makes hard: order (sequence diagrams) and blocks over a range of messages (`alt`, `loop`) do not fit a graph well. The schema format is a new design.
  - Cost: L. Risk: medium.
- **H3. A typed model for each notation** (case classes for a class diagram, a sequence diagram, ...), with a function for each that lowers it to level D.
  - Makes easy: exact types, and the compiler checks each translation.
  - Makes hard: each notation needs its own edits, its own inspector views and its own tests. The work grows with each notation.
  - Cost: L for each notation. Risk: medium.

### M.6 Options for the truth, with R4 to R6

- **T1. The source in its own language stays the truth (ADR 0001).** Each language has an extractor (to the hub, with the text range of each statement) and a writer (an edit of the hub to a change of the text). A translation makes a new source in another language.
  - Makes easy: people and agents keep their files in DOT, Mermaid or PlantUML, in git and in other tools. `gx` and other editors write the same file. No sync.
  - Makes hard: each language needs a writer. An edit that the language cannot say has no place (see T3).
- **T2. A native file of Graph Explorer is the truth.** A model in memory does not persist, so "the model is the truth" means "its serialization is the truth". DOT, Mermaid and PlantUML files are imports and exports.
  - Makes easy: the model can be as rich as necessary, at each level. Each language needs only an import parser and an export printer, and a printer is much cheaper than a writer that keeps the text form. Each translation starts from the model.
  - Makes hard: an edit of an exported file outside the app. There are three choices. (a) Forbid it: the export is generated and locked, as an extracted diagram is (ADR 0006); no sync. (b) Import it again when the person asks: compare the edited file with the last export, and apply the difference to the model as edits; this is a merge, and two changes of one element conflict. (c) Import it again automatically: this is the two-copy sync that ADR 0001 removed. Also, a persisted model is a contract: each change of its schema needs a migration of each native file.
- **T3. T1, plus an overlay file for what the language cannot say.** The overlay is a file next to the source, as `<file>.layout.json` is for the layout (ADR 0004). It holds values by the id of the element, for example the color of one message in a Mermaid sequence diagram.
  - Makes easy: the app can edit beyond the language, and the extra data has a known place.
  - Makes hard: other tools do not see the overlay. A rename of an element outside the app breaks the overlay, as it breaks the layout today.
- **T4. One primary file for each diagram.** Each diagram has exactly one file that a person or a tool edits. Its language can be a foreign language (DOT, Mermaid, PlantUML) or the native format. A foreign file holds what its language can say. A native file holds the full model. Each export is generated and locked (choice (a) of T2). "Convert to native" is one explicit step, and after it the old file is an export.
  - Makes easy: `gx` and the app work in place on a file that exists. A diagram that needs more than its language can say gets the native file. One diagram, one file that a person edits, so ADR 0001 stays true.
  - Makes hard: two kinds of boundary (a foreign writer and the native reader and writer). The UI must show which file is the primary file, and which files are exports.

**The frame behind T1 to T4.** In each design, the full information of a diagram has two parts: what the language can say, and the rest (the complement). A design answers two questions: where the complement lives, and which copy wins when two copies change. For a foreign file, the complement can live in these places:

| Place | Example | Travels with the file (git, copies) |
|---|---|---|
| Nowhere: the app refuses the edit | "Mermaid cannot color one message" | - |
| In the file, through the extension point of the language | DOT accepts any attribute name (`kind` and `notation` work in this way); a `gx:` key in the Mermaid front matter; a PlantUML block comment | yes |
| A sidecar file next to the source | as `<file>.layout.json`; the overlay of M.11 | only when the person commits it |
| The library metadata | as the hidden elements and the tags | no |

The library metadata is the wrong place for the complement. In `CONTEXT.md`, metadata is information about a diagram, and it stays in the library of one computer, by the path of the file. A value that changes what the diagram says or shows is content, so it must travel with the file. The app already made this choice three times, with three answers: kinds go in the DOT file, the layout goes in a sidecar, and hidden elements go in the library. M.11 puts the complement in a sidecar, in the native format.

**The native format.** JSON, with a schema version, a fixed key order and one element on each line, so that a diff is easy to read. `ViewerGraph` already derives a JSON `ReadWriter`, and the metadata already has a migration mechanism (`MetadataMigration`). Protobuf is good for IPC, but a person and an agent cannot read or edit it, and git cannot show a diff. A text language of Graph Explorer can come later, as a second parser and printer of the same model. Structurizr is a precedent: one model in its own language, many views, and exports to PlantUML, Mermaid and DOT.

### M.7 Writers: the cost for each language

The first draft counted a fine patch planner for each language. That cost grows with each language. A cheaper writer is enough for most languages:

1. **A fine patch** changes one value or adds one attribute (D2). It is worth its cost for DOT, because DOT statements are free in form and attribute lists are frequent edits.
2. **A statement splice** prints only the statements that the edit changes, with the printer of the language, and puts them in place of the old lines. Mermaid and PlantUML are line languages: one statement is one line or one block. So the splice keeps the comments and the text form of every other statement. It needs a parser that gives the line range of each statement and the elements that it states, and a printer that prints one statement.
3. **A whole reprint**, with the loss check of today, is the last fallback.

Each language needs its own parser with statement ranges in any design, also in T2, because an import needs a parse into the hub. The app reads mermaid.js through `getDiagramFromText`, which gives no text ranges, and this code base has no PlantUML parser. The Scala `MermaidFlowchartParser` exists, and it is a start.

### M.8 Translation and "enough information"

- A target says what it needs: a level, the notations that it prints, and the features of each notation (members, multiplicities, notes, styles).
- A translation gives a loss report: the elements, parts and attributes that the target cannot hold (L7).
- The renderer menu can list the targets that the model can reach (M.13 gives the four outcomes of a change of the renderer). At level S: the targets that print its notation (PlantUML class, Mermaid class). At level D: each target that draws a graph (Graphviz). The menu marks a target that loses information, and it shows the loss report.
- A PlantUML renderer needs a PlantUML engine: a JVM jar on the desktop, or a server. A server gets the text of the diagram, so that is a privacy decision. An export to a `.puml` file needs no engine. M.17 found a third engine: `@plantuml/core`, the official engine compiled to JavaScript, which runs in the app.

### M.9 Edits at two levels

- **Level D edits** (attributes, groups, label parts) apply to each diagram, as in part C.
- **Level S edits** come from the schema of the notation: add a member to a class, change the multiplicity of a relation, change a relation from inheritance to composition, add a message between two participants. The inspector shows the S fields of the focus first, then its look.
- **A level D edit on an element with a trace** is checked against level S. A label edit of a class node is a rename of the class. A style edit stays at level D. For a semantic source, the writer puts it in the style syntax of the language (PlantUML `#color` or `skinparam`, Mermaid `style` or `classDef`), or in the overlay (T3, M.11), or it refuses the edit with a reason (ADR 0005).

### M.10 The revised recommendation

- **The hub: H2** (decided, M.12). One typed graph with a schema for each notation. It grows from `ViewerGraph`, from the notations and kinds of ADR 0006, and from the rules of ADR 0005, so it extends what exists. H3 stays an option for a notation that is not a graph, such as the sequence diagram.
- **The truth: T4.** One primary file for each diagram: a foreign file with an overlay file, or a native JSON file (see M.11). The first draft of this part recommended T1, and it said that T2 brings back the sync problem of ADR 0001. That is true only when an export can be edited and imported again. T4 locks each export.
- **The writers:** a statement splice for each language as the default, a fine patch only for DOT attributes, and the whole reprint as the last fallback.

The new order of the work. It replaces the order of C.1:

0. **A design spike of the hub, on the JVM, with no UI.** Take one semantic notation with two languages: the class diagram, from Mermaid `classDiagram` and from PlantUML class. Write its schema, a parser for each language with statement ranges, the function that lowers it to level D with the trace, and the printers. Test the laws L1, L6 and L7: Mermaid class to the hub, to native JSON and back with no loss, to DOT, lifted again, to PlantUML. Also a Mermaid class file with an overlay, to the hub and back with no loss (M.11). The class diagram is a good first case: it has parts (members), as the table rows of the first requirement, and both languages are line languages. The spike tests the most uncertain decision (H2) before the work that depends on it. M.14 gives its scope: Mermaid first, then PlantUML, a core subset of each language, and opaque lines for the rest.
1. **The `Edit` vocabulary, with two levels** (D1). Level D edits from part C, and level S edits from the schema.
2. **The writers.** The fine DOT patches for attributes first (part C, step 2), then a statement splice for the Mermaid flowchart, then PlantUML. The spike gives the statement splice for the Mermaid class diagram (M.15, question 4).
3. **The inspector on the schema** (D5). The focus path, the S fields, the look, and the scope of each value (D4).
4. **Translation targets** in the renderer menu and in an export, with the loss report. M.16 gives the three actions: Export, Save as, and Change the language.
5. **More notations:** ER, state, component, then the sequence diagram (with H3 if the spike shows that a graph does not fit). M.14 gives the reasons for this order. M.18 gives the plan for the sequence diagram.

M.15 adds two small fixes that do not depend on the hub: the DOT writer (question 3), and one rule for lossy edits (question 6). They can come at the same time as the spike.

### M.11 Decision: one primary file for each diagram (T4), with an overlay file

Status: proposed on 2026-12-02, from the answers of the user. The first answer to question 11 kept the complement in the foreign file. The user changed that answer on the same day: the complement goes into an overlay file in the native format. An ADR follows when the open points below are closed.

**The input.** Until now, agents (with `gx`) and the person (in the UI) made and changed the diagrams. The person also wants to point `gx` at a file that exists, and use it. The extra information can become large, and the person wants a precise syntax that a program can check.

**The decision.**

- Each diagram has one primary file. Only the primary file is edited, by the app, by `gx`, or by other tools.
- The primary file can be a foreign file (DOT, Mermaid, PlantUML) or a native JSON file. `gx` and the app open a foreign file in place, with no import step.
- A native file holds the full model at each level (H2). Each export from it is generated and locked, as an extracted diagram is.
- **A foreign file can have one overlay file next to it:** `<file name>.gx.json`, for example `arch.mmd.gx.json`. The overlay holds the complement: only the values that the language of the file cannot say. In the web app, the library entry holds the overlay, as it holds the layout (ADR 0004).
- "Convert to native" is one explicit step for a diagram that no language fits well.
- The library metadata stays for information about a diagram (tags, notes, hidden and collapsed elements). It never holds content.

**One format, two forms.** A native file holds the full model. An overlay holds the complement of one foreign file. The two forms have one schema, one schema version and one migration. The app checks a file of each form when it loads the file. It refuses a file that does not agree with the schema, and it gives the reason.

**Rules for the overlay.**

- **Each value has one place.** A value is in the foreign file or in the overlay, never in both. Thus the two files need no sync, and ADR 0001 stays true for each value.
- **The language first.** When the language can say a value, the writer puts the value in the foreign file: a DOT attribute, a Mermaid `style` or `classDef`, a PlantUML stereotype or `skinparam`. The overlay holds only the rest. Thus other tools draw each value that they can draw.
- **The foreign file wins.** Another tool can add a value to the foreign file that the overlay also holds. Then the app uses the value of the foreign file, and the next write of the overlay removes its copy.
- **The foreign file alone is a correct diagram.** With no overlay, the app and other tools draw it with less information, but with no wrong value.
- **Keys.** The key of a node or a group is its id. The key of an arrow is the key of ADR 0004 (`a->b#1`, from `FreeLayout.arrowKeys`). The key of a label part is the key of its node and the path of the part.
- **Orphan values stay.** A rename of an element outside the app leaves its values with no element. The app keeps them, as the layout keeps an id that the graph does not have (ADR 0004). The app shows them in a list. The person attaches each value to an element or deletes it.
- **The hash of the foreign file.** The overlay records the hash of the foreign file at its last write. A different hash tells the app that another tool changed the file. Then the app looks for orphan values.
- **The order of the writes.** The app and `gx` write the foreign file first, then the overlay. Each write is atomic, with compare-and-swap. When a process stops between the two writes, the hash is different, and the rule above applies.
- **`gx` uses the same rules.** Thus `gx set` writes a value that the language cannot say to the overlay.

**DOT `notation` and `kind` (ADR 0006).** They stay in the DOT file. A DOT attribute is syntax of the language, not a comment: each DOT parser reads it, and Graphviz keeps it. New data does not get new DOT attributes. New data goes into the overlay, and so does each value with a structure (the members of a class, the signatures, the links to the code).

**Why not the extension point of the language.** The first answer to question 11 put the complement into the file: attributes with a prefix in DOT, a `gx:` key in the Mermaid front matter, and a block comment in PlantUML. A comment has no schema, so no program checks it. Other tools drop or move comments, and the DOT printer of the app removes all comments today (A.0, A.5). A large complement makes the file hard to read and hard to merge in git.

**Why not an import of all into the native file.** After an import, the app does not read the foreign file again. An agent or an editor then changes a file that the app ignores: this is the two-copy problem of T2. Also, `gx` then needs an import step before it can use a file that exists.

**Costs.**

- The two files must travel together: a commit, a copy or a move must take both. A rename in the app moves the overlay, as it moves the layout file (`rename_document`). A move outside the app loses the overlay, as it loses the layout file today.
- A person can want no extra file in a repository of another project. A diagram with no overlay still works, with less information.

**To check in the spike.** A Mermaid `classDiagram` with an overlay that holds a Graphviz look goes to the hub and back with no loss (L6). An edit of the Mermaid file in another editor that keeps the element ids keeps each overlay value. An edit that renames a class gives an orphan value, and the app shows it.

**What this changes.** For a foreign file, T4 now includes T3: the overlay is T3 with the schema of the native format. A foreign file and its overlay can hold the full model, so the native file is necessary less often.

**Open points.**

- The name of the overlay file: `<file name>.gx.json`.
- One sidecar for each diagram. The layout file (ADR 0004) can become a section of the overlay, with sections such as `layout`, `look` and `meaning`. ADR 0004 already moved the layout files to a new name one time. This is not a part of the spike.
- Question 16 below. M.13 answers it.

### M.12 Decision: the hub is H2, with H3 only for a notation that does not fit

Status: proposed on 2026-12-02, from the answer of the user to question 10. An ADR follows with the ADR of M.11.

**The decision.**

- The hub is one typed graph (H2). It has things (nodes), connections (arrows), groups, and parts in a thing (for example the rows of a table label, or the members of a class).
- Each notation adds a schema: its kinds, the typed attributes of each kind, its parts, and the relation kinds that it permits. The inspector, the edits and the checks read the schema, so they work for each notation with a schema.
- A notation gets its own model (H3) only when it does not fit the graph. The sequence diagram is the likely case: the order of its messages in time is its main information, and a block (`alt`, `loop`) covers a range of messages, not a group of things. The spike or later work shows each such case. M.18 plans a small spike for the sequence diagram.
- A notation with its own model still lowers to level D when it can, and it translates at level S.

**H2 grows from the code of today.** `Notation` (`shared/.../notation/Notation.scala`) already has the kinds of each type of element, with a meaning, modifiers and a look. `Notation.drawn` already applies the looks, and that is a first form of "lower". H2 adds three things: typed attributes on each kind, parts, and the rules for relations. "Lower" then also turns the parts into the rows of a label.

**The schemas are Scala values**, as `TypeHierarchy.notation` is today. Tests check each schema. A schema in a file that a user loads can come later.

**The test in the spike.** The class diagram goes from Mermaid to the hub, to native JSON and back with no loss (L6), and to DOT and to PlantUML. The inspector form comes from the schema alone. When the round trip of a notation needs code outside its schema, its extractor and its printer, H2 does not fit that notation well.

### M.13 Decision: the renderer decides what the person sees, and the file language is storage

Status: proposed on 2026-12-02, from the answers of the user to question 16. An ADR follows with the ADRs of M.11 and M.12. It changes one rule of ADR 0002 (see below). The interactions of each renderer are a later discussion.

**The input.** The person sees the drawing, and the renderer (the engine and its layout) decides the drawing. The file language matters less, when the file holds all the data that the renderer needs. A file in the home language of a notation guarantees that data, because its parser refuses a file with missing data. But that is not necessary. For example, a DOT file can hold a sequence diagram when it has the kinds of the sequence notation.

**Three separate things.**

- **The file language** stores the diagram: DOT, Mermaid, PlantUML, or the native format.
- **The notation** gives the meaning: a class, a message in time order, an entity.
- **The renderer** draws the diagram: Graphviz with a layout engine, or the Mermaid sequence renderer.

**A renderer needs data at one level.** Graphviz needs level D: nodes, arrows, groups and attributes. The Mermaid sequence renderer needs level S of the sequence notation: participants, messages in order, and blocks (`alt`, `loop`). Each renderer names the notation that it draws, and the schema of that notation (M.12) lists the data that it needs. The app reads a file into the hub, reads the hub as that notation, and prints the input of the renderer. Thus a DOT file with `notation=sequence` and the kinds of the sequence notation can go to the Mermaid sequence renderer.

**What the file language still decides.**

- What other tools and agents see in the file.
- The cost of each edit. For example, the order of messages in DOT needs a convention.
- Whether the parser guarantees the data.

**The home language of a notation (answer to question 16).**

- A diagram with a notation is a specialized diagram. The schema of the notation names one home language: the language that holds the most of its meaning in its own syntax, so that the overlay stays small. When two languages are equal, the home language is the one that more tools can show.
- A diagram with no notation is a general diagram. Its language is DOT, the most versatile language at level D (any attribute, clusters, HTML-like tables, ports, several layout engines). The app also supports DOT best today.
- The home language is a default, not a requirement. A person or an agent can write any language that holds the data of the notation, and `gx` and the app keep that language.
- "Create diagram" makes a general DOT diagram, as before. Each notation gets its own entry, for example "Create new class diagram", which picks the notation, its default renderer and its home language (see "The entries to make a diagram" below).
- A diagram can change its notation. For example, the person adds class members to a general DOT diagram. The app then offers a change of the language to the home language of the new notation (question 12 (b), "Change the language" in M.16), but it does not force the change.

The first proposal for the home languages:

| Notation | Home language | Reason |
|---|---|---|
| General (no notation) | DOT | the most versatile language at level D |
| Class diagram | Mermaid `classDiagram` | classes, members and relations are syntax; GitHub shows it |
| Sequence diagram | Mermaid `sequenceDiagram` | Graphviz draws it badly; the app already shows it with Mermaid |
| ER diagram | Mermaid `erDiagram` | entities and attributes are syntax |
| State diagram | Mermaid `stateDiagram-v2` | the app already reads its graph |
| Type hierarchy, call graph (extracted) | DOT with `notation` and `kind` | their look needs Graphviz (ADR 0006) |

PlantUML can replace Mermaid for a notation later. M.17 gives the engine (`@plantuml/core` in the app), so this is now possible, for example for the component diagram.

**The entries to make a diagram.** The person must be able to make a specialized diagram, not only a general one. Before this decision, the library had one button, "Create Diagram", and the palette had one command, "Create new diagram". Both made an empty DOT diagram (`minimalGraphText`).

- "Create diagram" is a button with a menu. The button makes a general DOT diagram, as before. The menu has one entry for each notation: class diagram, sequence diagram, ER diagram, state diagram.
- The ⌘K palette has one command for each entry, for example "Create new class diagram". `gx` gets the same choice.
- Each entry makes a file in the home language of its notation, with a small starter text, for example two classes, one member and one relation. The starter text shows the notation, and it gives the person an element to select.
- The name of a new diagram gives its kind, for example "Untitled class diagram".
- An extracted notation (type hierarchy, call graph) has no entry, because it comes from the code through `gx extract`.

The entries come in two steps:

1. **With no hub.** Each entry makes the file and its starter text. Mermaid draws each kind today. Only a flowchart and a state diagram have a graph, so the person edits a class, ER or sequence diagram in the text. This step does not depend on the rest of the design. Status: done. PR #89 put it into `viewer` as the commit `ae4795a6`. `SpecializedDiagram` (`shared/.../backends/SpecializedDiagram.scala`) holds the notations, their home languages and their starter texts. The web app is checked, and the desktop app is not checked.
2. **With the hub (M.12).** Each entry also sets the notation. The inspector shows the form of its schema, and the canvas edits work.

**A change of the renderer: four outcomes.**

| The data | What the app does | Example |
|---|---|---|
| Complete | It draws. | A Mermaid class file with the class renderer. |
| Missing, with a default | It draws with the defaults, and it shows which values are defaults. | A general DOT graph with the sequence renderer: each node is a participant, and each arrow is a message, in the order of the file. |
| Present, but the renderer cannot show it | It draws, and it lists what does not show (ADR 0005, L7). | HTML-like table cells with the Mermaid flowchart renderer. |
| A structure that the renderer cannot hold | It refuses, and it gives the reason. | A mindmap needs a tree, and the graph has a cycle. |

**The test for a structure that does not fit.** A default can add a value. A default never removes an element or a connection. When the change of renderer must remove one, the app refuses it. In its place, the app can offer an explicit conversion that names each element and connection that it drops.

**The defaults.**

- A change of the renderer writes nothing into the file. It is a choice of the view, and a locked file or a file of another person must not change when a person only looks at it in a different way.
- Each notation defines a default reading of a plain graph, for example "a node with no kind is a participant". The app computes the defaults each time that it draws.
- The inspector marks each such value as "default of the renderer", as the mock-up marks "default of Graphviz".
- An edit of one value writes only that value into the file.
- "Keep as a sequence diagram" (one name for each notation) writes the notation and the defaults that the drawing used into the file, as one step of the undo history.

**The choice of the renderer.** The notation is in the file, so it travels with the file, and it gives the default renderer. A renderer that the person selects stays in the library metadata, as ADR 0002 says.

**The change to ADR 0002.** ADR 0002 says that a kind of Mermaid diagram with no graph (a sequence diagram) works only with the Mermaid renderer and its raw source. With this decision, the Mermaid sequence renderer can also draw a sequence that the hub prints from another language.

### M.14 Decision: the class diagram is the first notation

Status: proposed on 2026-12-03, from the answer of the user to question 13. It sets the scope of the spike (M.10, step 0).

**What exists today** (`viewer` at `ae4795a6`).

- No Scala parser reads `classDiagram` or `erDiagram`. Only mermaid.js reads them, and only to draw them.
- The repository has no PlantUML code.
- A JVM graph of `stateDiagram-v2` exists (`MermaidStateGraph`).
- `TypeHierarchy.notation` has UML class concepts: the kinds `class`, `abstract`, `trait` and `enum`, the arrows `extends` and `implements`, and the group `package`. It has no members.

**The candidates.**

| Candidate | What it tests of H2 | Second language | Cost |
|---|---|---|---|
| Class | parts (members), relation ends with multiplicity, stereotypes, namespaces, generics | PlantUML class: complete | large grammars, and no parser today |
| ER | parts (attributes with keys), cardinality at the two ends | PlantUML has only `entity` in its class syntax | small grammar, but a weak second language |
| State | nested states, start and end states, no parts | PlantUML state | low, but it tests little of H2 |

**The decision.**

1. **The class diagram is the first notation.** It tests the most uncertain parts of H2: parts, relation ends and stereotypes. When H2 fits the class diagram, ER and state are smaller cases of it.
2. **Mermaid first, PlantUML second.** In the spike, Mermaid `classDiagram` comes first, and PlantUML class comes after it. The spike needs a PlantUML parser and a printer, but no PlantUML renderer. Thus question 14 can wait. (M.17 answers it later: the spike can check its printer against the MIT jar of PlantUML.)
3. **A core subset of each language.** The parsers read classes with members, annotations and stereotypes, the relation kinds with cardinality and labels, namespaces or packages, and notes. A statement outside the subset is an opaque line. The statement splice keeps it, and the hub cannot edit it. When a translation drops it, the loss report names it (L7). Examples: `style`, `click`, `link` and `cssClass` in Mermaid; `skinparam`, `hide` and `show` in PlantUML.
4. **PlantUML preprocessor lines.** A PlantUML file with preprocessor lines (`!include`, `!define`, `!procedure`) is read-only in the spike. The text of such a file is not the diagram until the preprocessor runs.
5. **The type hierarchy.** The spike also checks if the type hierarchy fits in the class schema. If it fits, `gx extract` can also print a Mermaid or PlantUML class diagram. L7 then names what does not fit, for example the arrows `instance` and `self-type`.

**The order of the notations after the class diagram.**

| Order | Notation | Reason |
|---|---|---|
| 2 | ER | It is small, and it uses the same parts. |
| 3 | State | The app has its graph today. It adds nested states, and start and end states. |
| 4 | Component | PlantUML is strongest here. Mermaid has no UML component diagram. |
| 5 | Sequence | It is not a graph, so it can need H3 (M.12). The user parked sequence edits on 2026-11-14. M.18 gives the plan. |

**What the spike gives.** A report with three parts: whether the class diagram fits H2 (M.12, "The test in the spike"), the core subset of each language, and the files of a small corpus of real class diagrams that the parsers refuse or read only in part.

### M.15 Decision: the inspector and the edits (questions 2 to 9)

Status: proposed on 2026-12-03. The user accepted the eight recommendations together. The facts come from `viewer` at `ae4795a6`.

**2. Inheritance.** An edit of an inherited value goes on the focus, as an own value. The inspector also gives two explicit choices: "write to the group", and "write to the kind" for the look of a notation kind (in the overlay of M.11, or in the native file). Reason: the result is local and easy to predict (L4), and it does not need D4 first.

**3. The DOT writer.** Fix the writer soon, before the patches. `ViewerGraphElementsToText` keeps the order of the source, and `ToViewerGraph` (vizjs `simplegraph`) stops the storage of inherited values as own values of a cluster. Reason: the whole reprint stays as the last fallback of each writer (M.7), and the structure edits use it for a long time. Today one reprint can change the drawing (A.5, and `graphviz/corpus/413-root-label-order-nested.dot`). After the fix, an edit of the root label reaches the clusters again, as in Graphviz.

**4. The first language.** The DOT attribute patches come first, then the statement splice of the Mermaid flowchart. The spike gives the statement splice of the Mermaid class diagram (M.14). Reason: most of the damage today is in DOT (A.5), and DOT is the language of a general diagram (M.13). This changes step 2 of M.10.

**5. The place of the inspector.** A pane next to the source editor. The selection toolbar stays for quick edits. When the inspector holds all the rows of the Diagram panel, the Diagram panel becomes the "diagram" focus at the root of the path, and the separate panel goes away. Reason: the person keeps the known controls while the inspector grows, and sees the text and the form together.

**Changed by M.19, then by M.20.** The inspector moves into the right panel, and the Diagram panel goes. M.20 gives the inspector the full height of the panel.

**6. Lossy edits in the web app.** One rule for the web app and the desktop app.

- Today only a file-backed diagram refuses a canvas edit that removes content (`keepTextWhole = isFileBacked`, `InternalPhases.lossyEditRefusal`). The web app removes the comments with no message.
- The new rule: the app refuses the edit, and it gives the choice "Apply and reformat", as `gx --reformat` does. The desktop app gets the same choice in place of "Make the change in the text instead" alone.
- Undo (PR 80) puts back the text after a reformat. Reason: a loss with no message is the worst result.

**7. `gx` and the live view.** `gx` writes to the file only (ADR 0001). This works when the app is closed, and the hash check stays. Undo already records a change of `gx` as one step, because `UndoOps` watches the text. Later, `gx` can send a hint to an open view with the name of its command. Then the undo step gets that name, in place of a name from a diff of the text.

**8. Label parts.** The order stays: the rows and cells of HTML-like tables first, record fields after, nested tables last. Class members are parts at level S, and "lower" makes them the rows of a table label (M.12). Thus one focus path (diagram › node › row › cell) serves the two levels. The roadmap item "editable ports" (arrows that attach to cells) comes with the step for cells.

**9. Natural language.** D8 is not in the app now. Agents already do this from outside the app with the `gx` skill, and the text goes only to the agent that the person chose. Look at D8 again after D1 and D2: the `Edit` vocabulary is the output of a model, and the patch preview is the check.

**What this adds to the order of the work.** Two small fixes do not depend on the hub. They can come now, at the same time as the spike:

- The DOT writer (question 3).
- One rule for lossy edits, with "Apply and reformat" (question 6).

### M.16 Decision: a translation has three actions

Status: proposed on 2026-12-03, from the answer of the user to question 12: (b). The facts come from `viewer` at `ae4795a6`.

**What exists today.**

- The language selector of the source tab reads the same text in the new language. It does not convert the text. The one exception is an empty diagram: the app then prints the empty graph in the new language (the `formatSelection` observer in `InternalPhases`).
- The exports go only to DOT. "Copy as DOT" (`ExportOps.dotExportText`) copies the graph on the canvas with the looks of its notation. `gx export` reads only a DOT file.
- The desktop app has `rename_document`, which moves a file and its layout file together.

**Why a translation is still necessary.** M.13 says that a change of the renderer needs no translation. Thus a translation has three uses:

1. A file for another tool. For example, GitHub shows Mermaid, and a wiki can show PlantUML.
2. A better language for edits. For example, the person adds class members to a general DOT diagram, and the app offers the home language of the class notation (M.13).
3. "Convert to native" (T4, M.11). After it, the old file is an export.

**The decision: three separate actions.**

| Action | Result | The source file |
|---|---|---|
| Export | A file or the clipboard. The app forgets it after the write. | No change. It also works on a locked diagram. |
| Save as \<language\> | A new, separate diagram in the library, with an overlay for the complement (M.11). It has no link to the source. | No change. It also works on a locked diagram. |
| Change the language | The same diagram, in a new language. | The app writes the new file and removes the old file. |

**Rules for "Change the language".**

- The app offers it, and it never forces it. M.13 offers it when the notation of a diagram changes.
- A locked diagram refuses it.
- Before the write, the app shows the loss report in two parts. The first part is the values that go into the overlay: the app keeps them, but other tools do not see them. The second part is what goes away: comments, opaque lines (M.14) and the text form.
- The confirmation names the old path and the new path, because a link to the old path breaks (for example, an image link in a README). In git, the change shows as a delete and an add.
- The app renames the file to the new extension. It also moves the layout file and the overlay, as `rename_document` does today. The tags, the notes and the hidden elements stay with the diagram.
- One undo step puts back the old file, its name and its sidecars. Today `UndoOps` does not hold the name of the file, so this is new work.
- "Convert to native" is this action with the native format as the target.

**`gx`.** `gx convert <file> --to <language>` writes a new file, as "Save as" does. With `--in-place`, it changes the language with the same rules. The loss needs a flag to accept it, as `--reformat` does today.

**The language selector keeps its meaning:** "read this text as language X". "Change the language" is a separate, explicit action. When a person corrects a wrong detection of the language, the file must not change.

**When.** The three actions need the printers of the hub, so they come after the spike (M.10, step 4). The export to DOT exists today.

### M.17 Decision: a PlantUML renderer in the app, with `@plantuml/core`

Status: proposed on 2026-12-03, from the answer of the user to question 14. The answer is a fourth option, (d), together with (a).

**The new fact.** PlantUML publishes `@plantuml/core` on npm: the official PlantUML engine, compiled to JavaScript with TeaVM. It draws in the browser, with no server, no Java and no Graphviz binary. It has two functions: `render`, and `renderToString`, which gives the SVG as text. From version 1.2026.6, the license is MIT. Earlier versions are GPL-3.0. Graph Explorer uses the Apache 2.0 license, and MIT fits it.

**Facts about the app** (`viewer` at `ae4795a6`).

- The desktop app ships no JVM, and `gx` is a GraalVM native image. Thus a local jar (b) needs Java on the computer of the person.
- A PlantUML server (c) gets the text of each diagram, so it needs a decision about privacy.

**The decision.**

1. **A PlantUML renderer in the app, with `@plantuml/core` 1.2026.6 or later.** It runs in the web app and in the web view of the desktop app. The text of the diagram stays on the computer.
2. **An export to `.puml`**, from the printer of the hub (M.16).
3. **No local jar (b) and no server (c).** The renderer of point 1 does their work with no Java, no server and no question about privacy.

**What this unlocks.**

- PlantUML can be the home language of a notation where it is strongest, for example the component diagram (M.13, M.14).
- The spike can check its PlantUML printer against the real engine: in JVM tests, with the MIT jar of PlantUML on Maven Central (`net.sourceforge.plantuml:plantuml-mit`), as a test dependency only.

**Checks before the renderer ships.**

- **Size.** `plantuml.js` is 7.2 MB, and `viz-global.js` is 1.4 MB. The app loads them only when it draws a PlantUML diagram. The app bundles them, and it does not load them from a CDN.
- **A second copy of Viz.js.** The engine needs `viz-global.js` as a classic script, and the app already has `@viz-js/viz` 3.14.0. Check if the engine can use the copy of the app.
- **Remote includes.** `!include` with a URL can make the engine fetch a file from the network. The renderer blocks it, or it asks the person first.
- **Speed.** Measure the TeaVM engine on large diagrams.
- **Selection.** It is not known if the SVG of PlantUML has ids that the app can map to elements. Thus the first version only draws, as the Mermaid sequence renderer does today. Canvas edits come after a check. The interactions of each renderer are a later discussion (M.13).

**Sources.** The README of `@plantuml/core` 1.2026.6 (`https://cdn.jsdelivr.net/npm/@plantuml/core@1.2026.6/README.md`), `https://github.com/plantuml/plantuml-core`, and the license builds on `https://plantuml.com/download`.

### M.18 Decision: sequence edits are in scope, last, with their own model

Status: proposed on 2026-12-03, from the answer of the user to question 15.

**What exists today** (`viewer` at `ae4795a6`).

- The app draws a Mermaid sequence diagram, but the diagram is view-only (`docs/mermaid-support.md`). No Scala code reads `sequenceDiagram`.
- On 2026-11-14 the user parked "make Mermaid sequence diagrams editable on the canvas (design first)". That work has no code: no branch, worktree or vf task exists for it.

**The decision.**

1. **Not now.** The work stays parked until the hub works for graphs. The order of M.14 stays: class, ER, state, component, then sequence. Until then, the app draws a sequence diagram with Mermaid and, after M.17, also with PlantUML.
2. **Its own model (H3).** The main data of a sequence diagram is the order of its messages in time. A block (`alt`, `loop`, `par`) covers a range of messages, not a group of things. A graph does not hold this data well. The model has participants, messages in order, activations, notes, blocks, and boxes of participants.
3. **A small sequence spike first.** It has the shape of the class spike (M.14): the model, a Mermaid `sequenceDiagram` parser with statement ranges, a printer, the statement splice, and a round trip through PlantUML sequence (L6). The spike also gives the final answer about H3. If an order attribute and the block ranges fit H2, the sequence diagram uses H2.
4. **Edits, step 1: the inspector and the text splice.** The person changes the S fields of the focus: the text of a message, its arrow kind, the name of a participant, or the condition of a block. The person also adds a message after the focus, and moves a message up or down. This step needs no canvas gestures. Thus it works in the same way with the Mermaid renderer and the PlantUML renderer.
5. **Edits, step 2: canvas gestures.** A click selects a message, a drag changes the order of the messages, and a drag between two lifelines makes a new message. These gestures come with the later discussion about the interactions of each renderer (M.13), because each renderer gives a different SVG.
6. **DOT holds a sequence only for storage (M.13).** It uses the kinds of the sequence notation and an order attribute. Graphviz does not draw a sequence diagram (M.5).

The change to ADR 0002 of M.13 stays: the Mermaid sequence renderer can draw a sequence that the hub prints from another language.

### M.19 Decision: the right panel has two modes, Elements and Source

Status: accepted on 2026-12-05. It changes decision 5 of M.15. The facts come from `viewer` at `761c8721`. M.20 changes items 1, 2 and 3: the Elements list moves to the left panel. M.27 does item 6: the raw Tree is gone.

**The problem.** Four surfaces change the attributes of an element: the selection toolbar, the DOT source tree (the "Tree" of the Source panel), the inspector under the source editor, and the source text. They are on two layers:

- The source layer: the text and the Tree. They show the statements, the `node [...]` defaults, the order of the statements, and the place where a value is written. The Tree works for DOT only.
- The model layer: the toolbar, the inspector and the Elements list. They show the elements, with their values as controls. They are the same for each language.

The Source panel showed the Tree and the inspector together, so the same values showed two times.

**The decision.**

1. **Two modes.** The right panel has two modes: Elements and Source. Only one mode shows at a time.
2. **Elements mode.** The Elements tree is on top and the inspector is below it, with a divider that the person can move. The tree holds the structure: groups, nodes, arrows, and the parts of a label. The inspector holds the values of the focus. The tree shows no attribute values. Figma, Xcode and Unity use this layout.
3. **The Elements list always docks.** The floating palette and its pin go, because an inspector cannot work in a card that closes after a click. The `/` key opens the Elements mode with the filter focused.
4. **The Diagram panel goes.** Its rows are the "Diagram" focus at the root of the path of the inspector. With no selection, the inspector shows the diagram.
5. **The toolbar does not repeat the inspector.** While the Elements mode shows, the selection toolbar hides the attribute rows of the selection. It keeps the controls that the inspector does not have: the controls of a table cell or a record cell, "Straighten", the kind filter of a mixed selection, and the chip of the hidden elements. In Source mode, and when the right panel is closed, the toolbar shows all its rows.
6. **The raw Tree goes later.** First the inspector shows the `node [...]` and `edge [...]` defaults of the diagram or of a group, the source of each value ("own", "from the group Front", "Graphviz default"), and a "Show in source" action. Then the Tree goes. The statement order and forms such as `a -> {b c}` stay in the text only: they are syntax, and they are rare.

**The cost.** The person does not see the text and the controls together. In Source mode, the toolbar edits the focus, and the text shows each patch.

**Stored settings.** The settings store the section of the right panel as a number. Each section keeps its number: 0 for none, 2 for Elements, 3 for Source. The old number 1 (the Diagram panel) opens the Elements mode, which shows the diagram when nothing is selected. The settings of the pin and of the inspector toggle go. An old stored value with these keys still loads. A new setting, `elementsListShare`, keeps the place of the divider: the part of the height that the Elements list gets (0.45 by default, from 0.15 to 0.85).

### M.20 Decision: the lists are at the left, and the inspector and the source are at the right

Status: accepted on 2026-12-30, after a mockup in the app. It changes items 1, 2 and 3 of M.19, and the setting of the divider. It is step 2 of the UI revamp. M.28 changes items 1, 3 and 4: the left panel has only the Elements list, and the title opens the diagrams. M.31 makes the width of the left panel adjustable.

**The problem.** The Elements list and the inspector shared the height of the right panel. In a window of a usual height, each part showed only some rows. The title bar had about 20 controls, for the document, the actions on the drawing, and the panels.

**The decision.**

1. **The left panel has two sections: Library and Elements.** They answer "where am I": the diagram in the library, and the element in the diagram.
2. **The right panel has two sections: Inspector and Source.** Each one has the full height. The Inspector shows the focus. With no selection, it shows the diagram.
3. **Each panel keeps its section.** Words at the top of a panel select its section. A button at each end of the title bar opens and closes its panel, and the panel opens again with its last section. If the right panel is closed when the app starts, the button opens the Inspector. The key ⌘B (Ctrl+B) does the same for the left panel.
4. **The `/` key** opens the Elements section of the left panel with the filter focused.
5. **The title bar is for the document:** its place in the library, its title, its menu (rename, import and export), the search of the commands, the history and the settings.
6. **The actions on the drawing are at the bottom of the canvas,** in one row with the zoom bar at the left and the renderer at the right. On a narrow canvas and in 3D, the actions have a line of their own.
7. **Fit keeps the drawing clear of the bars.** It measures the bars, because they can have one, two or three lines. Auto fits again when the number of lines changes.

M.19 stays for the rest. The selection toolbar hides the attribute rows while the Inspector shows (item 5), and the raw Tree goes later (item 6). M.27 removes it.

**The cost.** The Library and the Elements list do not show together. The rows of an element and the text of the source do not show together, as in M.19.

**Stored settings.** The right panel keeps its numbers: 0 for none, 2 for the Inspector, 3 for the Source. The old number 1 (the Diagram panel) opens the Inspector. A new setting, `leftPanelSection`, keeps the name of the section of the left panel. No name, or an unknown name, gives Library. The setting `elementsListShare` goes, because the two parts have no divider. An old stored value with this key still loads.

### M.21 Decision: one command window, and menus of our own

Status: accepted on 2026-12-30, after a mockup in the app. It is step 2b of the UI revamp. It builds a part of D7: the window finds the commands, but a command does not ask for parameters there.

**The problem.** The results of the command search covered the right panel, and the search knew only the commands. The menus opened when a button got the focus with no click. The Escape key did not close them, the arrow keys did not move in them, and a screen reader saw no menu.

**The decision.**

1. **One command window finds three things:** the commands, the elements of the diagram, and the other diagrams of the library. It is a dialog in the center of the app. The key ⌘K (Ctrl+K) opens and closes it.
2. **With no search text, the window shows the commands that apply now,** in their sections. A command that is in two sections shows one time.
3. **A hidden element is a result too.** The window shows it again on the canvas, and selects it.
4. **The menus have one widget, `PopupMenu`,** with groups, icons and the keys of each command. The keyboard can do all of it: the arrow keys, Home, End, the first letters of a row, Enter and Escape.
5. **The widget is our own code on the `popover` of the browser,** and the window uses the `<dialog>` of the browser. The app gets no new package. The daisyUI classes for the buttons and the fields stay. The code is in `viewer/widgets`, so a change to a library later stays in one place.
6. **The names of the commands say what they do** with no menu around them, because the search shows them alone. Example: "as DOT" is now "Copy as DOT".

**The other candidates.** A test page compared the menu of daisyUI, Zag.js 1.50 and our own code.

| Check | daisyUI | Zag.js | Our own code |
|---|---|---|---|
| Escape and the arrow keys work | no | yes | yes |
| The focus alone opens the menu (a fault) | yes | no | no |
| The place is correct in a bar with `backdrop-filter` | not tested | no | yes |
| Size, with gzip | none | 35 KB for the menu, 53 KB with a dialog and a combobox | no package |

**The cost.** We keep the code for the place and the keys of a menu. The `popover` needs Safari 17, Chrome 114 or Firefox 125.

**Not in this step.** The pickers of the inspector and the cards of the selection bar keep the behavior of daisyUI. (M.32 changes this.)

### M.22 Decision: one card for each object of the library, and a next step on each empty screen

Status: accepted on 2026-12-31, after a mockup in the app. It is step 3 of the UI revamp.

**The problem.** A diagram had a card with a picture, and a board had only a line of text. Each card showed two dates and the word `digraph`, and each row showed a delete button. An empty library, a search with no result, a new diagram and an empty Elements list showed an empty area with no text. A person did not know if the app was empty, slow or broken.

**The decision for the library page.**

1. **The page has two sections, Diagrams and Boards,** each with a count. A board has the same card and the same row as a diagram. Its picture shows the drawings of its items at their places.
2. **A card shows one date: the date of the sort.** "Creation date" shows "Created 2 days ago". "Last modified" and "Title" show "Modified 2 days ago". After one week, the text is a date. The tooltip has the full dates.
3. **The kind of a diagram shows only when it tells something.** Almost each DOT diagram is a `digraph`, so this word does not show. A `graph` shows as "undirected".
4. **The delete button shows when the pointer or the keyboard focus is on the card.** On a touch screen it always shows.
5. **The search also finds boards.** A filter by kind leaves the boards out, because a board has no kind. A section with no result goes away.
6. **The labels use sentence case,** for example "Create diagram".

**The decision for the empty screens.**

1. **An empty area says what it is, and gives the next step when there is one.** All of them use one widget, `EmptyState`.
2. **The first start of the app is a state of its own:** no diagram and no board. The page shows "Make your first diagram" and four examples. The search, the filters and the sections do not show, because they have nothing to work on.
3. **"Nothing found" names the search text and the filter in use,** and it has a button that removes each of them. It never shows for an empty library.
4. **The hint on an empty canvas has three steps:** add a node, paste a diagram, and write the source. It shows the keys of the commands. When all the elements are hidden, the hint says so and shows them again.
5. **The hint takes no pointer events, but its buttons do.** Thus a drop, a paste and a pan work under it. It does not show before the first parse ends, and it does not show for a source with an error.

**The structure.** The type `LibraryContent` has the content of the Library tab. It is either a cause, or at least one diagram or board. Thus the page cannot be empty with no text.

**The cost.** The picture of a board needs the drawing of each of its diagrams. The page draws it only when the card comes in view.

**On the desktop.** The card of a board shows no date, because the time of the library entry is not the time of the board file.

### M.23 Decision: Preferences is a window with sections

Status: accepted on 2026-12-31, after a mockup in the app. It is step 4 of the UI revamp, and the last step.

**The problem.** Preferences was one flat list with a title, a menu of themes, a row of small patterns and some switches. The menu showed only the names of the themes and a few colors. After a person chose a theme one time, the app could not follow the system again. A switch had no text that explained it.

**The decision.**

1. **The window has a list of sections at the left, and one section at the right:** Appearance, Canvas, Editing and Experimental. The window keeps its size when the section changes. On a narrow screen, the list is a row at the top.
2. **Each theme is a card with a small picture of the app.** The picture uses the real colors, the canvas and the pattern of that theme. The card of the theme in use has a ring.
3. **"Follow the system" is a switch.** It gives Islands on a light system, and Islands dark on a dark system. When a person chooses a theme, the switch goes off. When the switch goes on, the chosen theme goes away.
4. **A pattern is a tile with a name.** The first tile is the pattern of the theme.
5. **Each switch has a short text that explains it.**
6. **"Wrap long lines in the source" is also in Preferences.** It is the same setting as the button in the Source tab.
7. **Each change applies at once.** Thus the window has no button row. Escape, the close button and a press outside the window close it.
8. **Each page opens the same window.** ⌘, (Ctrl+, on Windows and Linux) opens it in the editor, in the library page, on a board and on a page for an address that shows nothing. In the desktop app on a Mac, "Settings…" in the app menu opens it too, with the same rule as the key. In the editor, the command window finds it. With a dialog open, the key and the item do nothing.

**The structure.** The section is an `enum`, so exactly one section shows. The theme and the switch share one `Option[String]`: `None` follows the system. Thus the two controls cannot disagree. The stored settings did not change, because `None` was legal before. A stored theme that the app no longer has reads as "follow the system".

**The cost.** Editing and Experimental have only one or two settings, so these sections are almost empty. They stay, because a later setting then has a place.

### M.24 Decision: the Elements view is a calm tree

Status: accepted on 2026-12-31, after a mockup in the app. There were three proposals. A is a calm tree. B is a tree that also shows the connections of each node. C is a table as a separate view. This decision is A. M.25 adds B on top of it, and M.26 adds C.

**The problem.** The rows had no fixed order. Some marks had a wrong color, and no mark showed the shape of its node. The list did not follow a selection on the canvas, and the keyboard could not move in it. A row of chips and three buttons stood above the list all the time.

**The decision.**

1. **The list is one tree with two sections, Nodes and Arrows.** The groups come first, and then the nodes, each in the order of the source. The arrows follow the order of their nodes. The Arrows section starts closed.
2. **The mark of a node has its shape, its fill and its line.** The mark of a group has the fill and the line of the group. The colors follow the theme, as on the canvas. A node that is only an HTML table has the mark of a table.
3. **An arrow has no mark,** because its name has an arrow between the two nodes.
4. **A click on a row selects the element. The chevron opens and closes the row.** Thus a click on a group does not move the rows below it.
5. **The list follows the canvas.** A selection opens the parents of its row, and the list scrolls to the row. Nothing else scrolls.
6. **The arrow keys move in the list.** Up and down select the next row. Left and right close and open a row. Escape gives the focus to the canvas. The list gives each key that it does not use to the canvas.
7. **One button in the filter field has all the options.** It selects the kind of the elements, and it shows or hides the hidden elements. It also opens or closes all the groups. When the list shows one kind, a small label says so, and a click on it goes back.
8. **A filter opens each row with a match.** The tree comes back as it was when the filter is empty. The number of results and "Select all" show only during a filter.

**The structure.** `ElementOutline` is pure: it gives the rows, the target of each key, and the scroll. The view keeps only the closed rows and the row of the keys. The selection of the list is the selection of the canvas, so the two cannot disagree.

**The cost.** Graphviz counts the groups and the nodes apart. Thus the list cannot show a node before a group, also when the source has that order. A name that is wider than the panel needs a scroll to the side. A mark has no fill for an HSV color or for a color of a color scheme. For a gradient, it shows only the first color.

### M.25 Decision: a node of the Elements view opens its arrows

Status: accepted on 2026-12-31, after a mockup in the app. It is proposal B of M.24, on top of the calm tree. It changes points 1, 3 and 8 of M.24.

**The problem.** The arrows were in a list of their own. To see what a node connects to, the person searched that list for the name of the node. To follow an arrow in a large diagram, the person looked for its other end on the canvas.

**The decision.**

1. **A node opens and shows its arrows.** First come the arrows that leave the node, and then the arrows that come to it. Each row has the direction, the name of the other node, and the label of the arrow. It also has the group of the other node, when that is a different group.
2. **An arrow is below each of its two nodes.** Thus the section Arrows goes, and the titles of the sections go with it. The option "Arrows" of the list still gives the flat list. When an arrow is selected, its two rows have the color of the selection.
3. **The row of a node ends with its number of arrows,** for example "2 in, 1 out". An undirected graph has "3 arrows". An arrow from a node to itself is in both numbers, and it has one row.
4. **A node starts closed, and a group starts open.** The cells of a record or of a table are also below the node, before the arrows.
5. **The row of an arrow leads to the other node.** A double click, the control at the end of the row, the right arrow key and Enter do this. The list and the canvas then show the node. When the filter leaves this node out, the filter becomes empty.
6. **A filter reads the nodes, the groups, and the labels of the arrows.** A node that matches starts closed. When the label of an arrow matches, its two nodes are open, and they show only the arrows that match.
7. **The eye of an arrow tells if the canvas shows the arrow.** An arrow to a hidden node is thus dim. A click on its eye also shows the two nodes.
8. **The line below the list gives the number of nodes and arrows.** During a filter, it gives the number of results and "Select all".

**The structure.** `ElementOutline` stays pure. A row has a key with its node and its arrow, so the two rows of an arrow are two rows. The view keeps only what the person opened or closed. One rule, `VisibilityRules.arrowVisible`, says if an arrow is visible. The move of the canvas to an element now uses the scale of the drawing. Before, it used the size of the window, and the element stayed out of a canvas with panels beside it. The move also brings the element out of the area of the legend, of the toolbar and of the bars (`CanvasReveal.move`). `CanvasRevealSpec` tests this.

**The cost.** An arrow shows two times when its two nodes are open. The list shows the direction in the source, so `dir=back` does not turn an arrow around. A long name goes under the text at the end of its row.

### M.26 Decision: a table of the nodes is below the canvas

Status: accepted on 2027-01-01, after a mockup in the app. It is proposal C of M.24. The tree of M.24 and M.25 stays as it is.

**The problem.** The tree answers "where is this node" and "what does it connect to". It does not answer "which nodes have this fill" or "which node has the most arrows". To change many nodes together, the person selected them one by one on the canvas.

**The decision.**

1. **The table is a panel below the canvas,** so that the drawing stays in view. A button beside the filter of the Elements list opens it, and the command "Table of nodes" too. The person can drag its top edge. The app stores the height, and if the table is open.
2. **A row is a node.** The columns are Name, Shape, Fill, Group, In and Out. An undirected graph has one column, Arrows. A diagram with no group has no column Group. The arrows have no table, because M.25 shows them.
3. **The values are the ones of the inspector.** When Mermaid draws the diagram, the shape is the figure of Mermaid, and the fill includes the styles and the classes of the text. The fill is the color that the canvas draws. Thus a node with only `style=filled` has the fill "lightgrey" in the table, and the inspector shows "None". The marks of the Elements list follow the same rule.
4. **A filter is one field that reads as a sentence,** for example "Group is process #2". A node must match all the filters. A filter with no value leaves no node out.
5. **A filter is live.** When an edit changes the value, the row leaves the table. The node stays selected, so the next edit still changes it.
6. **A click on a title sorts the rows:** up, then down, then the order of the source. A node with no value is always last.
7. **The selection of the table is the selection of the canvas.** A click selects one row, Shift selects a range, and the command key adds or removes one row. "Select all" selects each row that the filters find. The inspector then changes all these nodes.
8. **A double click, Enter, and the control at the end of a row go to the node on the canvas.** A click does not move the canvas. The eye hides the node, and its row stays.

**The structure.** `NodeTable` is pure: it gives the columns, the rows, the choices of a filter, and the target of each key. `ElementOutline.nodeFacts` gives the values, so the table and the tree have the same names and marks. The view keeps the filters and the sort. A different diagram starts with none.

**The cost.** The canvas needs a long time to select many nodes, and "Select all" of the table waits for it. A long list of nodes has no virtual scroll: with 600 nodes, the table opens in 0.2 seconds. In a narrow panel, the names and the groups end with an ellipsis, and the table scrolls to the side.

### M.27 Decision: the inspector says where a value comes from, and it edits the defaults

Status: accepted on 2027-01-01, after a mockup in the app. It does item 6 of M.19, and it is step 5 of [ADR 0007](../adr/0007-the-model-knows-the-default-statements.md).

**The problem.** A small ring showed that a value came from a default statement, and only its tooltip said which one. A default of Graphviz looked the same as a value of the text. To see or change a `node [...]` statement, the person used the text or the raw Tree. When the selection had different values, a field showed the default of Graphviz, which could be the value of no selected element.

**The decision.**

1. **A row says where its value comes from.** An own value has a dark name and the blue dot, and a click on the dot removes it. A value of a default statement has the text "from Front" or "from Diagram" under its name, and a click opens that default. A value of the notation or of a Mermaid class has such a text with no click. A default of Graphviz is gray and has no text, because most rows are of this kind.
2. **The ring goes from the inspector,** because the text says the same. The cards of the selection toolbar keep the ring: they have no space for a text.
3. **The defaults are parts of the inspector.** The diagram and a group have three tabs: "Values", "Node defaults" and "Arrow defaults". The rows are the rows of a node or of an arrow. A line says how many elements start with these values.
4. **Each statement is its own set of values.** When a scope has two `node [...]` statements, the person selects one by its line. The inspector does not join them, because each one reaches different elements.
5. **In a defaults tab, each value of the statement is an own value,** also when it is equal to the default of Graphviz. Thus the person can see and remove `shape=box`.
6. **"Show in source"** opens the text and selects the statement of the focus.
7. **A field says "Mixed"** when the selection has different values. A row of buttons shows no active button. The rows of buttons, the switches and the text boxes cannot say "Mixed", so they keep the warning mark.
8. **The raw Tree is gone.** The Source section shows only the text.

**The structure.** `DefaultEdits` is pure: it changes the attribute lists of one statement, or it adds or removes one statement. Each element statement stays as it is in the text. Thus an element with an own value keeps it, also when the value is equal to the old default. `SourcePlaces` gives the place of a statement in the text. `DefaultsForm` connects the rows to the text, and `InspectorPart` says which tab shows.

**Limits.**

- The tabs and "Show in source" are for DOT only. The `classDef default` and `linkStyle default` of Mermaid have no tab.
- The ports, the external label and the URL are not in the defaults tabs.
- A group shows no source for a value that it gets from the graph around it.
- An edit of a default can be refused, for example when a comment is in the part of the text that the edit removes. The app then gives a message, and the text does not change.

### M.28 Decision: the title opens the list of the diagrams

Status: accepted on 2027-01-01, after a mockup in the app. It changes items 1, 3 and 4 of M.20. The owner chose it from three ideas. The other two were a panel that goes up one level, and two sections in one panel.

**The problem.** The title bar has the path "Library › this diagram", and the left panel had the words "Library" and "Elements". Thus "Library" was on the screen two times, with two meanings: the library page, and a short list of the diagrams. The two words of the panel were at one level, but the path says that they are on two levels. The library has the diagrams, and a diagram has the elements.

**The decision.**

1. **The title of the diagram opens the list of the diagrams.** "Library" in the path is the only "Library" of the page, and it goes to the library page.
2. **The left panel has only the Elements list.** Its title is "Elements". The key ⌘B opens and closes it, and the `/` key opens it with the filter focused.
3. **The list is a grid of previews.** It has a search field, a filter (All, My diagrams, Examples), the diagrams, the built-in examples, and "New diagram". The open diagram is the first one, and then the diagrams that the person opened in this window. The open diagram has a mark and the highlight. The search has the same rules as the command window.
4. **Enter opens the card with the highlight.** The arrow keys move the highlight in the grid. A word with no match gives no highlight, so Enter then does nothing. "New diagram" runs only after the person moves to it.
5. **"Rename diagram" is in the menu of the diagram,** beside the title. Before, a click on the title also did it. That menu has three dots, because the title now has the arrow.

**The invariants.** At most one card has the mark, and the grid takes the mark and the title from the same view. The highlight at the start is never "New diagram" (`SwitcherCards.start`). The grid, the quick switch (M.29) and the library page have the same pictures, from the same cache.

**The cost.** The list does not stay open while the person goes from one diagram to the next. A rename needs one more click. The list has no boards, as before.

**Stored settings.** The setting `leftPanelSection` goes. An old stored value with this key still loads.

### M.29 Decision: a quick switch between the recent diagrams

Status: accepted on 2027-01-01, after a mockup in the app. The owner asked for a fast way between two diagrams, "something almost like a tiny window manager". It has the cards of M.28.

**The problem.** A person who works on two diagrams needs three steps for each change between them: open the list, find the row, click it. Two more things made the change expensive. The diagram opened again with a new fit and with no undo steps. On the desktop, a file with unsaved changes opened a question before the change.

**The decision.**

1. **Hold Ctrl and press Tab.** A row of up to five previews shows. The first one is the open diagram, and the highlight starts on the diagram before it. Each Tab moves the highlight, and Shift+Tab moves it back. The release of Ctrl opens the diagram. Escape closes the row.
2. **One fast Ctrl+Tab goes to the diagram before, and the next one returns.** The row shows only after 120 milliseconds, so a fast press has no flash.
3. **The row has the diagrams and the examples that the person opened in this window.** Then it has the other diagrams of the library, by their last change. It works on each page of the app.
4. **In a browser, the key is Ctrl+`.** A browser keeps Ctrl+Tab for its own tabs. The command window and the help show the key of the platform.
5. **A diagram keeps its place.** The zoom, the position and the undo steps of the last ten diagrams stay in memory until the window closes. The edits of an example stay in the same way.
6. **The app asks about unsaved changes only when the window closes.** The work of a file stays in memory, and the file shows a point at its name in the title and on its card. The question has all the files with unsaved changes. See section 7.4 of `docs/desktop-open-targets-and-persistence.md`.

**Invariants and assumptions.**

- The highlight is always on a card of the row, and a row without a different diagram does not open (`QuickSwitch.start`, pure, with tests).
- The undo steps come back only when the diagram has the content that the steps end at (`UndoOps.Saved.endsAt`). After a change by a different tool, the steps go away, because an undo would remove that change. The places that a render computes do not count.
- A file has its unsaved work in one place: in its view, or in its session (`Draft`). The session of a file with a draft stays. The shell knows that there is unsaved work during the full change of the view.
- A change on disk while the work waits is a conflict, and the two versions stay.
- While a dialog or a menu is open, the key belongs to it.
- Assumption: the page gets the release of Ctrl. When it does not, for example after a change to a different window, the row closes and opens nothing.

**The cost.** The memory goes away with the page. Thus a reload or a crash of the app loses the unsaved work of each file that waits. The card of a file with unsaved changes shows the version on disk.

### M.30 Decision: the app shows the file of a diagram

Status: accepted on 2027-01-01, after a before and after pair. The owner asked for the three places. It adds to M.28 and M.29. On the same day, the owner asked for the two places of point 7, and accepted their look.

**The problem.** On the desktop each diagram is a file, and a person knows a file by its folder and its name. The app showed only the title. Two diagrams with one title looked the same, and the search did not find a file by its name.

**The decision.**

1. **A card and a row of the library have a quiet line under the name,** for example `demo/orders.dot`. The full path shows under the pointer.
2. **The path is relative to the diagrams folder.** In the other folders it starts with `~` for the home folder, or it is the full path.
3. **No text shows two times.** A diagram with no title has the name of its file as its name. Then only the extension is quiet text after the name, and the line has only the folder. A file in the diagrams folder has no line.
4. **The title of the editor has the file on the same line.** The grid of M.28 and the quick switch of M.29 show it on their cards. The page of a board shows the file of the board.
5. **The search of the library and the search of the grid read this path.** They do not read the full path, because the first folders are equal for almost all the files.
6. **A narrow place cuts the folder first, and it cuts it at the start.** Then it cuts the title, and the name of the file is last.
7. **The command window and the menu "Add diagram" of a board show the file too.** The command window has it on the line of the name, and its search reads the path. There the path can always have half of the row, because the folder can be the only difference between two rows. The menu has it under the name.

**Invariants and assumptions.**

- A file has one text in all the places (`ShownFile.of`, pure, with tests). Two different files have two different texts. The name and the text beside it give the full text again (`FileNote`, with a property test).
- The web app has no files, so it has no line and no empty space.
- Assumption: the shell gives the paths and the two folders in the canonical form. The command `diagrams_folder` gives the home folder.
- When the shell gives no folders, the app shows the full paths and writes a warning in the console.

### M.31 Decision: the person sets the width of the left panel

Status: accepted on 2027-01-01, after a before and after pair. It adds to M.20.

**The problem.** The left panel had a fixed width of 272 px. Long names of elements did not fit, and only the right panel had an edge that a person can drag.

**The decision.**

1. **A person drags the edge between the left panel and the canvas.** The handle looks and acts like the handle of the right panel. A double-click gives the default width again.
2. **The width goes from 200 px to 40% of the window.** The default stays 272 px.
3. **A panel that is wider than the default gives way to the right panel and to a smaller window.** It leaves 360 px for the canvas, if it can. It does not go below 272 px for this, and it gets its width back later.
4. **The width is a setting of the viewer.** It is the same after a new start and in each diagram. It is not a step of the undo history.

**Invariants and assumptions.**

- The chosen width and the shown width are two values. Only the person changes the chosen width, and only the chosen width is stored. The shown width comes from the chosen width, the width of the window and the right panel (`LeftPanelWidth.shown`, pure, with property tests).
- The default width is not stored. Thus old settings and new settings with no drag are equal.
- The width is directly on the panel, and not in a custom property above the rows. WebKit computes the style of each row again when such a property changes (`LeftPanelResizeSpec`).

**Limits.** In a window below about 950 px with the two panels open, the canvas can get less than 360 px, as before. In WebKit a drag in a large diagram is slow, because the canvas draws again in each frame. The edge of the right panel has the same cost.

### M.32 Decision: the pickers and the cards use the menu of the app

Status: accepted on 2027-01-02, after a mockup in the app. It continues M.21, which left these parts out.

**The problem.** The lists of colors, shapes and arrow ends, and the cards of the selection bar, were dropdowns of daisyUI. The focus alone opened them, so the Tab key opened one card after the other. The arrow keys did nothing, and Escape removed the selection too. A screen reader got no name and no value. The edge of a panel cut some lists.

**The decision.**

1. **A picker is a menu with one current value.** It uses the `PopupMenu` of M.21, with the same keys and the same place rules. A screen reader gets a list box, and the button says its name and its value, for example "Shape: box".
2. **A list has one of three layouts.** A short list has a picture, a name, and a check mark on the current value. The shapes and the arrow ends are a grid of pictures. The colors are a palette: one column for each hue, and one line for each shade, with no scroll.
3. **The last line of a grid gives the name of the value below the highlight.** A color also has its code there.
4. **A choice closes the list,** as in the menus. Before, a list of colors or shapes stayed open.
5. **A card is a dialog, and it stays open while a person uses its controls.** Its rows have the same look as the rows of the inspector, from the same style rules. A picker inside a card opens over the card.
6. **The three options in a row are a radio group.** The arrow keys move the focus, and Enter or Space chooses. Thus a walk through the options makes no undo steps.
7. **The native lists stay,** for example Engine and Routing. The browser gives them the keys, the names and the place.

**Invariants and assumptions.**

- A picker or a card is in the page only while it is open, and a closed palette observes none of its colors. Thus a click on an element stays fast (`SelectionCostSpec`).
- At most one picker or card is open, with one exception: a picker inside the open card.
- A key with no command key never goes from an open picker or card to the canvas. Escape closes only the inner one, and the selection stays.
- A write of a control in a card does not make the control again. One pull of a slider is one undo step.
- Assumption: the palette has 22 hues with 11 shades each, one hue after the other. A test reads `TailWindColors`.

`PickersAndCardsSpec` has the tests for these rules.

**The cost.** The palette opens more slowly than before, because all 253 colors are in the window. The first time takes 27 to 29 ms in Chromium (before: 12 to 16 ms), and 63 to 87 ms in WebKit (before: 48 to 62 ms).

**Not in this step.** A field for a color code, and black and white in the palette.

## Questions for you

These decisions are yours. My recommendation is first in each item. Questions 10 to 16 come from part M. M.11 answers question 1: one primary file for each diagram (T4), with the hub H2. It also answers question 11: an overlay file. M.12 answers question 10: H2, with H3 only for a notation that does not fit. M.13 answers question 16: the home language of the notation, and DOT for a general diagram. M.14 answers question 13: the class diagram first, then ER, state, component and sequence. M.15 answers questions 2 to 9. M.16 answers question 12: three actions, with a change of the language in place. M.17 answers question 14: a PlantUML renderer in the app with `@plantuml/core`, and an export to `.puml`. M.18 answers question 15: sequence edits are in scope, last, with their own model. M.19 and M.20 change the answer to question 5.

1. **Answered (M.11): one primary file for each diagram (T4), and text patches (D2).** **The truth.** Keep "the text is the only truth" and patch it (D2). Or move to "the model is the truth" (D3).
2. **Answered (M.15): (a), on the focus, with "write to the group" and "write to the kind".** **Inheritance.** When the person edits a value that a scope gives (a group default), where does the edit go by default? (a) On the focus, as an own value, with an explicit "write to the group" choice. (b) On the scope that gives the value. (c) Ask each time.
3. **Answered (M.15): (a), fix the order of the writer soon.** **The DOT writer topic.** With D2, the reprint stays only for structure edits (group, combine, ...). (a) Fix the order of the writer soon (keep the source order, and drop values that a cluster only inherits), because those edits still reprint. (b) Wait, and make the structure edits use region patches later.
4. **Answered (M.15): DOT attribute patches first, then the Mermaid flowchart splice.** **The first language.** (a) DOT first, Mermaid flowchart after. (b) Both in the first version.
5. **Answered (M.15): (a) now; later the Diagram panel becomes the "diagram" focus. Changed (M.19, M.20): the inspector is a section of the right panel, and the Diagram panel goes.** **The place of the inspector.** (a) A pane next to the source editor, and the selection toolbar stays for quick edits. (b) The inspector replaces the rows of the toolbar. (c) The inspector replaces the Diagram panel and the toolbar rows.
6. **Answered (M.15): one rule for both apps, a refusal with "Apply and reformat".** **The web app.** Until patches cover an edit, should the web app refuse a lossy edit as the desktop does, or keep the silent loss of today?
7. **Answered (M.15): (b), the file only; later a hint with the name of the command.** **`gx` and the live view.** When the desktop shows the diagram, should `gx set` send the `Edit` to the view (a named undo step, no reload), or keep the write to the file only?
8. **Answered (M.15): yes, this order.** **Label parts.** HTML-like table rows and cells first, record fields later, nested tables last. Is this order right?
9. **Answered (M.15): not in the app now.** **Natural language.** Is D8 in scope at all? If yes, which service, and does the text of a diagram go to it?
10. **Answered (M.12): (a) H2, with H3 only for a notation that does not fit the graph.** **The hub.** (a) H2: one typed graph with a schema for each notation. (b) H3: a typed model for each notation. (c) H1: stay at level D, with meaning in attributes.
11. **Answered (M.11): (c), an overlay file next to the source, in the native format.** The first answer was (b). The user changed it on 2026-12-02, because a comment has no schema and the complement can become large. **Edits beyond the language of a foreign file.** When the language of the primary file cannot say an edit (a color on one Mermaid message), should the app (a) refuse it with a reason and offer "convert to native", (b) keep the value in the file through the extension point of the language (a DOT attribute, a `gx:` key in the Mermaid front matter, a PlantUML comment), or (c) keep it in a sidecar file next to the source? A file in a repository of another project is a reason for (a): a conversion there changes a file that other people edit.
12. **Answered (M.16): (b), as three actions: Export, Save as, and Change the language.** **A translation.** Should it (a) make a new diagram file in the target language, or (b) also offer to change the language of the diagram in place?
13. **Answered (M.14): the class diagram first, in Mermaid and then in PlantUML; then ER, state, component and sequence.** **The first notations and languages.** Is the class diagram (Mermaid and PlantUML) the right first case? Which notations come next: ER, state, component, sequence?
14. **Answered (M.17): (d), a renderer in the app with `@plantuml/core`, and (a), an export to `.puml`.** **PlantUML output.** (a) Export to a `.puml` file only. (b) Also a live renderer with a local PlantUML jar on the desktop. (c) Also a PlantUML server, which gets the text of the diagram.
15. **Answered (M.18): yes, last, with their own model; the inspector first, canvas gestures later.** **Sequence diagrams.** Are edits of a sequence diagram in scope? It is not a graph: it has an order in time, so it can need its own model (H3).
16. **Answered (M.13): the home language of the notation, and DOT for a diagram with no notation.** The renderer decides what the person sees, and the file language is storage. **The language of a new diagram.** When the app or `gx` makes a new diagram, which primary file does it get? (a) The native file, when the app makes it, and the language that an agent writes, when an agent writes the text (agents write Mermaid and DOT well, and JSON less well). (b) Always the native file. (c) Always DOT or Mermaid, as today, with a conversion when necessary. The answer to question 11 makes (c) stronger, because the overlay of a foreign file can hold the complement.

## Findings outside this task

I did not fix these. Each one needs a test first.

- **Undo can change the text of a locked diagram** (from the code; no test covers it). Undo is always on (`Commands.scala:780-787`). It restores a text through `ImportOps.restoreSource`, and for a text that declares its language that goes to `replaceDocument`, which does not check the lock (`ImportOps.scala:65-70`, `InternalPhases.scala:80-82`).
- **A Mermaid source gets the DOT highlight** in the editor (`CodeMirror.scala:40`).
- **The `gx` Mermaid reader refuses `B -- yes --> C`**, which mermaid.js in the viewer draws (A.5).
- **A collapsed box shows node rows, and the lens writes to the group** (`AttributesToolbar.scala:198`, `ViewerState.scala:871`).
- **A `gx` change can merge with the last undo step of the person**, when it comes less than one second after the gesture (`UndoHistory.scala:25-30`).

## Appendix: files

- [analysis.md](analysis.md): this document.
- [current-paths.dot](current-paths.dot): the three ways today.
- [design-space.dot](design-space.dot): the designs, and which design builds on which.
- [proposed-paths.dot](proposed-paths.dot): the recommended design.
- [inspector-mockup.dot](inspector-mockup.dot): a mock-up of the inspector with a table cell as the focus.
- [levels.dot](levels.dot): the languages, the levels of the hub, and the output targets (part M).
- [examples/](examples/): the sources of the experiment in A.5, before and after `gx set`.
