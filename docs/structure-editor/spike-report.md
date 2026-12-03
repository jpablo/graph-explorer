# Spike report: the hub for the class diagram (M.10, step 0)

Date: 2026-12-03. Branch: `claude/angry-wing-778185`.
The design is in `docs/structure-editor/analysis.md` (PR #91), part M (M.7, M.10, M.11, M.12, M.14).

The spike runs on the JVM and has no UI. The code is in `shared/`, in the package `org.jpablo.graphexplorer.viewer.hub`.
The tests are in `shared/.jvm/src/test/scala/.../viewer/hub/`, and the corpus is in `shared/.jvm/src/test/resources/hub/corpus/`.

## Summary

1. **The class diagram fits H2.** One Scala value (`ClassDiagram.notation`) holds the schema. "Lower" and "lift" read only the schema and the trace, and they keep each model (L6). The round trip needs no code for the class diagram outside its schema, its readers and its printers. This is the test of M.12.
2. **The core subsets are small and clear.** Mermaid and PlantUML share one subset: classes with members, kinds, generics, stereotypes and labels; relations with multiplicities and labels; groups; notes; the title and the direction. Each other statement is opaque, and the splice keeps it byte for byte.
3. **The parsers read all the corpus files.** They refuse no file. Two Mermaid files and seven PlantUML files have opaque or partial statements. One of the PlantUML files is read-only.
4. **The type hierarchy fits the class schema, with named losses.** Four arrow kinds have no relation kind in the class schema. `external` and `focus` are facts of the view, not of the type.

## What the spike built

| Part | File | Tests |
|---|---|---|
| The class schema (typed attributes, parts, relation rules) | `notation/ClassDiagram.scala`, `notation/UmlMember.scala` | in each spec below |
| The model of level S, the edits, the schema check | `hub/SGraph.scala`, `hub/Edit.scala`, `hub/Schema.scala` | |
| The losses, `Loss.strip` and the trace | `hub/Loss.scala` | |
| The statement splice (M.7, writer 2) | `hub/Source.scala` | `MermaidSpliceSpec`, `PlantUmlSpliceSpec` |
| The Mermaid `classDiagram` reader, printer and losses | `hub/mermaid/MermaidClass.scala` | `MermaidClassSpec` (112) |
| The PlantUML class reader, printer and losses | `hub/plantuml/PlantUmlClass.scala` | `PlantUmlClassSpec` (71) |
| "Lower" to `ViewerGraph` and "lift" back | `hub/Lowering.scala` | `LoweringSpec` |
| The native file (`"format": "gx"`) | `hub/NativeFormat.scala` | `NativeFormatSpec` |
| The overlay `<file>.gx.json` (M.11) | `hub/Overlay.scala` | `OverlaySpec`, `TranslationSpec` |
| The fit of the type hierarchy | `hub/TypeHierarchyFit.scala` | `TypeHierarchyFitSpec` |

The hub has 244 tests. The full `sharedJVM` suite (1393 tests) passes, and `sharedJS` compiles.

### The laws and their tests

| Law | Meaning | Test |
|---|---|---|
| L1 | `parse(applyToText(t, e)) == applyToModel(parse(t), e)` for each edit that the language holds | 300 lists of up to 6 edits on each language. For PlantUML, 978 of 1034 generated edits give a model that PlantUML holds, so the test is not empty. |
| L2 | No change of the model gives no change of the text | Each corpus file, and 300 lists of edits on each language |
| L3 | An edit of one element changes only the statements of that element | 300 cases on each language |
| L6 | `lift(lower(m)) == m` | 500 models, directly and through the DOT text that the app saves and reads; each corpus model; the three type hierarchy examples |
| L7 | `parse(print(m)) == Loss.strip(m, losses(m))`: each loss has a name | Each corpus file in each language; 300 models from both corpora in each language; Mermaid to PlantUML to Mermaid |
| M.11 | The file and its overlay give the model without the residual losses | 300 models in each language, with a new print and with a splice |

## (a) Does the class diagram fit H2?

**Yes.** The evidence:

- **The schema is a Scala value.** `ClassDiagram.notation` has 5 node kinds (4 class kinds and `note`), 9 relation kinds (with `anchor` for a note), 2 group kinds (`namespace`, `package`), and 2 diagram attributes. Each kind has typed attributes (`Text`, `Flag`, `OneOf`). A class has 2 kinds of part, `attribute` and `method`. Each part kind has a row format: "lower" writes a part as one row of the label, and "lift" reads the row back. The relation kinds name their ends, and a modifier gives the second marker of a relation.
- **"Lower" and "lift" read only the schema and the trace.** `Lowering.scala` has no code for the class diagram. A row of a label has the trace `kind:index:thing` in its `ID`, so "lift" finds each part again.
- **L6 holds directly and through DOT.** The DOT path is the path of the app: `viewerGraphToText`, Graphviz `dot_json`, and `toViewerGraph`.
- **The native file goes back to the same model**, and a read refuses a file that does not agree with the schema. The read gives the reason.
- **Two languages share one model.** The hub reads six PlantUML translations of Mermaid corpus files as the same model as the Mermaid files. The Mermaid model agrees with Mermaid 11.12 (the oracle). Thus the Mermaid oracle is also an oracle for these PlantUML reads.

**Limits that the spike found:**

1. **Three losses of the app on the DOT path.** They are not losses of the hub. The tests name them and do not count them:
   - The `dot_json` reader of the app (`VizViewerGraphElements.expandStyleAttributes`) drops a `fillcolor` of the graph.
   - The DOT writer of the app (`ViewerGraphElementsToText`, line 406) writes the arrows at the top of the graph in the order of a hash map. Thus the order of two parallel arrows, and their keys `a->b#n`, can change.
   - Graphviz gives each cluster the values of the graph. A cluster value that is the same as the graph value is thus lost. The DOT reader of the app (`toViewerGraph`) drops a value that a cluster only inherits, as the decision of 2026-12-03 says. `lift` keeps each value of a group, so the direct path keeps this value.
2. **The text of a member stays as the source writes it.** The `text` of an attribute is free text, because Mermaid and PlantUML write the name and the type in different orders. Thus a translation does not change the generic syntax in a member: `List~int~` from Mermaid stays `List~int~` in PlantUML. The `generic` attribute of a class has no such problem: the hub keeps `T` for both `~T~` and `<T>`.
3. **The inspector form is not built.** The spike has no UI. The schema has the data that a form needs (the types, the meanings, the parts), but no test shows a form.
4. **The overlay holds most looks.** The rule "the language comes first" (M.11) applies only to the Mermaid style class `:::`. Each other look goes into the overlay. Atomic writes and compare-and-swap of the overlay are not in the spike, because `shared` has no file IO.

## (b) The core subset of each language

### Mermaid `classDiagram`

| Read | Statements |
|---|---|
| Header | `classDiagram`, `classDiagram-v2`, a front matter with `title` |
| Diagram | `direction TB\|BT\|LR\|RL` |
| Class | `class X`, `~T~`, `["label"]`, `:::style`, a body `{ ... }`, `X : member` |
| Kind and stereotype | `<<interface>>`, `<<abstract>>`, `<<enumeration>>` set the kind. Another annotation is the stereotype. |
| Member | the visibility `+ - # ~`, `$` (static), `*` (abstract), `name(params) type` |
| Relation | the markers `<\|`, `*`, `o`, `<`, `\|>`, `>` on `--` or `..`, a marker at each end, `"1"` multiplicities, `: label` |
| Group | `namespace N { ... }` |
| Note | `note "text"`, `note for X "text"` |
| Comment | `%%` |

| Opaque (kept, not edited) | Partial (a new print drops a part) | Refused (an error) |
|---|---|---|
| `style`, `classDef`, `cssClass`, `click`, `callback`, `link`, `accTitle`, `accDescr`, a directive `%%{...}%%`, a front matter key other than `title` | a lollipop interface `()--`, a dashed composition or aggregation, a second annotation, a `%%` line in a class body, a note for a class that the diagram does not have | not a class diagram, a class body with no `}`, an empty front matter or one with no end, a namespace in a namespace |

Mermaid facts that the oracle showed:

- Mermaid crashes on `<<X>> Undeclared`.
- Mermaid refuses an empty front matter, an empty namespace and a nested namespace.
- `note for B` makes no class `B`.
- Mermaid shows `+getInstance(): Singleton` as `+getInstance() : : Singleton`. The hub strips the leading `:` of the return type.
- `getDiagramFromText` removes each `%%` line, also in a class body, and it drops the title.

### PlantUML class diagram

| Read | Statements |
|---|---|
| Header | `@startuml`, `@enduml`. The hub reads the first diagram of a file. |
| Diagram | `title X` (one line), `left to right direction`, `top to bottom direction` |
| Class | `class`, `abstract class`, `abstract`, `interface`, `enum`; `"label" as X`; `<T>`; `<<stereotype>>`; a body `{ ... }`; `X : member` |
| Member | the modifiers `{static}`, `{classifier}`, `{abstract}`, `{field}`, `{method}`; the visibility `+ - # ~`; `name(params) : type` |
| Relation | the markers `<\|`, `^`, `*`, `o`, `<`, `\|>`, `>` on a line of `-` or `.`, a direction word or a hint in `[...]` in the line, `"1"` multiplicities, `: label` |
| Group | `package P <<stereotype>> { ... }`, `namespace N { ... }`, nested |
| Note | `note "text" as N`, `note as N ... end note`, `note left of X : text`, `note left of X ... end note`, `N .. X` |
| Comment | `'`, `/' ... '/` |

| Opaque (kept, not edited) | Partial (a new print drops a part) | Read-only |
|---|---|---|
| `skinparam`, `hide`, `show`, `set`, `scale`, `remove`, `restore`, `allowmixing`, `caption`, `mainframe`, `newpage`, `header`, `footer`, `legend`, a title of more than one line, `together { }`, `note on link`, a block such as `object X { }` or `map X { }`, an empty package on one line, a relation of a package, a line before `@startuml` or after `@enduml` | a color `#...`, `extends` or `implements` on a class line, a keyword such as `entity` (a new print writes `class`), a name with dots, a separator line in a body, a second stereotype, a package label, a namespace (PlantUML qualifies its names, the hub does not), the markers `+`, `#`, `x`, `}`, `{` (the hub does not read the relation), a class in a package with no declaration | a file with a preprocessor line (`!include`, `!define`, `!procedure`, ...) |

A save refuses a change to the text of a read-only file, and gives the reason. A look that only the overlay holds does not change the text, so the save accepts it.

**No PlantUML program was on this computer.** The rules come from the PlantUML documentation. The translations of the Mermaid corpus check the reader through the Mermaid oracle. M.17 names a better oracle: the MIT jar of PlantUML (`net.sourceforge.plantuml:plantuml-mit`) as a test dependency only. The change is small: one line in the `jvmSettings` of `shared` in `build.sbt`. But sbt then downloads the jar from Maven Central, and a download waits for the approval of the user. Thus the spike does not use the jar yet.

## (c) The corpus files that the parsers refuse or read only in part

**The parsers refuse no corpus file.** The tests write the full report to `shared/.jvm/target/hub/mermaid-corpus.txt` and `plantuml-corpus.txt`.

### Mermaid: 18 real files

| File | What the hub does not read |
|---|---|
| `docs-styles.mmd` | 4 opaque statements (`classDef`, `style`, `click`, `callback`), and 1 partial statement (a lollipop interface) |
| `dspy4s-module.mmd` | 15 opaque `style` statements |
| the other 16 files | nothing |

The print of each Mermaid file has no loss.

### PlantUML: 10 hand-written files

No real PlantUML class diagram was on this computer, so the corpus is hand-written (see its `README.md`). Six files are translations of Mermaid corpus files. Four files show the syntax that the Mermaid corpus does not have.

| File | What the hub does not read |
|---|---|
| `docs-preprocessor.puml` | read-only (4 preprocessor lines, and the body of the procedure is opaque) |
| `docs-outside.puml` | 12 opaque statements (text before `@startuml`, `header`, `footer`, a title on two lines, `caption`, `object`, `map`, `note on link`, `legend`, a second diagram), and 3 partial statements (`entity`, `extends`, `implements`) |
| `docs-relation-syntax.puml` | 3 partial statements (a hint `[#red]`, the markers `+` and `x`) |
| `docs-features.puml` | 4 opaque statements (`hide`, `skinparam`, the two lines of `together`), and 1 partial statement (a separator line) |
| `dspy4s-module.puml` | 1 opaque statement (`skinparam`), and 15 partial statements (a color on each class) |
| `agents-c4-code-diagram.puml`, `docs-namespace.puml` | 1 partial statement each (a namespace) |
| the other 3 files | nothing |

### Mermaid to PlantUML

The Mermaid corpus goes to PlantUML with two losses:

- `docs-direction.mmd`: PlantUML has no direction `RL`.
- `docs-styles.mmd`: PlantUML has no style class `:::`.

## The type hierarchy in the class schema (M.14, point 5)

**The type hierarchy fits, with named losses.** Thus `gx extract` can also print a Mermaid or a PlantUML class diagram.

`TypeHierarchy.notation` has kinds and modifiers, but no typed attributes. `TypeHierarchyFit.notation` is the same notation as a schema of H2: the label and each modifier become a typed attribute. With this schema, L6 holds on the three type hierarchy examples of the app, directly and through DOT. Without it, "lift" loses the label of a node, because the schema of today has no `label` attribute.

| Type hierarchy | Class schema |
|---|---|
| `class`, `abstract`, `enum` | the same kind |
| `trait` | `interface` |
| `object`, `enum-case`, `enum-value`, `alias` | `class` with the stereotype `object`, `case`, `value` or `alias` |
| `sealed` | the stereotype `sealed`. A loss when the stereotype holds the kind, for example on an `object`. |
| the node label | `displayName` |
| `extends`, `implements` | `inheritance`, `realization` |
| the arrow label | `label` |
| `package` | `package` |
| `instance`, `self-type`, `alias-of`, `opaque-of` | **a loss**: the class schema has no such relation |
| `external`, `focus` | **a loss**: these are facts of the view, not of the type |
| `resolved` | **a loss**: this is a fact of the extractor |
| the package label | **a loss**: a package of the class schema shows its id |

`toClass` gives the class diagram and the losses. `fromClass(toClass(m)) == Loss.strip(m, losses)` holds on the three examples and on 300 generated type hierarchies. The class diagrams of the examples agree with the class schema, and they go to Mermaid and to PlantUML (L7).

A UML class diagram writes an enum value as a member of the enum. The fit keeps each enum value and enum case as a class with a stereotype, so that the `extends` arrows stay.

## Open points

1. **A PlantUML oracle.** Add `plantuml-mit` as a test dependency (M.17), and check the reader and the printer on the corpus and on the prints.
2. **Real PlantUML files.** Add real PlantUML class diagrams to the corpus, with their licenses.
3. **Generic syntax in member text.** Decide if a translation changes `~T~` to `<T>` in member text, or if the member text gets a structure.
4. **The overlay file IO.** Atomic writes and compare-and-swap of `<file>.gx.json`, outside `shared`.
5. **The DOT path of the app.** Fix the two app losses (a graph `fillcolor`, and the order of parallel arrows), or keep them in the tests as known losses.
6. **A schema with typed modifiers.** Move `TypeHierarchy.notation` to typed attributes, as `TypeHierarchyFit.notation` does, before a second notation uses the hub.
