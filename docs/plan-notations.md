# Plan: notations and their extractors

Status: in progress, on the branch `worktree-diagram-notations`. Steps 1 to 7 of section 3 are done (2026-11-29). The gallery has three type hierarchy examples (`viewer/src/main/resources/examples/notations/`). Decision: `docs/adr/0006-a-notation-gives-each-element-a-kind.md`. Terms: `CONTEXT.md`. Research: `docs/research/code-diagram-notations.md`, with its notes in `docs/research/code-diagram-notations-notes/`.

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
| D8. Scala compiler data | SemanticDB (selected 2026-11-29, after the spike in `docs/research/d8-tasty-query-vs-semanticdb.md`). It works with each Scala version of a project and needs no classpath. Decide again for the call graph, because tasty-query gives typed method bodies. |
| D9. Other languages | Finish the Scala path first. Then call `ast-grep outline --json` as a subprocess. |
| D10. Extracted diagrams | A DOT file that the library marks `locked`. Each run writes it again (ADR 0006). |
| D11. View limits | None in the first version. Thus the `more` kind of the research proposal is not in the first version. |
| D12. First string diagrams | The signature view and the pipeline view. A body view only for code with no branches. |

## 3. Order of work

The type hierarchy is the first notation, end to end. UML gives its meaning, compiler data gives it exactly, and it has a small set of kinds.

1. Done: write the type hierarchy notation: its kinds, modifiers, and looks (`shared/.../notation/TypeHierarchy.scala`).
2. Done: make the viewer add the look of each kind when it draws a diagram that has a `notation` attribute (`Notation.drawn`). An attribute in the source wins. A `node [...]` default of the source also wins, because the load gives it to each node.
3. Done: show where each value comes from in the attribute panels (the notation or the source). A row with no source value shows the value of the notation, with a hollow ring and the note "From the <title> notation." A write puts only its own value into the source.
4. Done: draw the legend overlay (`Legend` in `shared/`, `NotationLegend` in the viewer). It has one row for each kind and each modifier that the view shows, with a sample that the dot engine draws with the look of the notation. A hidden element adds no row. The row shows the look of the notation, also when a source attribute changes the look of an element.
5. Done: the D8 spike on `shared/` (`docs/research/d8-tasty-query-vs-semanticdb.md`, code in `spike/d8-type-hierarchy/`). Both sources give the same type hierarchy. We selected SemanticDB: tasty-query reads TASTy only up to its own Scala version, and it needs the Scala library jars of the project.
6. Done: `gx extract <file> --notation type-hierarchy --semanticdb <dir> [--package P] [--focus T]` (`gx-core/jvm/.../extract/`). It reads SemanticDB with a small protobuf reader and no new dependency, and it writes a locked DOT file. The ids are the full names of the types. The file keeps the parameters in graph attributes (`gx_extract`, `gx_semanticdb`, `gx_package`, `gx_focus`), so `gx extract <file>` makes it again. gx extract writes only a new file or a file that it made. SemanticDB does not keep the right side of an opaque type, so the extractor writes no `opaque-of` arrow.
7. Done: `gx export <file> [--all]` prints the DOT text with the looks of the notation, so plain Graphviz draws what the app draws. It leaves out the hidden elements and collapses the collapsed groups (`MetadataView`, the rule of the app and its thumbnails too); `--all` keeps each element. It has no legend: a `--legend` option can come later.

After the type hierarchy: the call graph, the architecture notation at the module level, and the string diagram.

## 4. Open questions

- How does a Mermaid source name its notation?
