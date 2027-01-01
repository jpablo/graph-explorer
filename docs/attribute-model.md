# Graph Explorer Attribute Model

This document explains how Graph Explorer represents DOT attributes in a simpler model and how it converts between DOT and the internal structures.

- Global defaults currently exist for nodes and edges (arrows).
- Per‑element attributes exist for nodes, edges, and groups.
- Style is expanded into sub‑attributes internally and recombined on export.

## Overview

1) DOT → Graphviz (flattened)
   - Graphviz parses DOT and returns a flattened structure: each element has its effective values. The structure also gives the `node[...]`/`edge[...]` statements and the statements that reach each element (`SourceDefaults`, [ADR 0007](adr/0007-the-model-knows-the-default-statements.md)). A reset uses them.
   - See: viewer/src/main/scala/org/jpablo/graphexplorer/viewer/state/InternalPhases.scala:116

2) Flattened → Internal model
   - We expand `style` into sub‑attributes but do not auto‑extract common attributes into global defaults at this time.
   - See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/VizViewerGraphElements.scala
   - The result is `ViewerGraphElements` with per‑element attributes and optional default node/edge attributes (when set by theme or code).
   - See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala

3) Internal → DOT
   - Before emitting DOT, style sub‑attributes are recombined into a single `style` string, simulating inheritance by merging defaults and locals.
   - DOT text is then generated including graph attributes, optional `node[...]`/`edge[...]` default blocks, and elements.
   - See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraph.scala:443 and shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElementsToText.scala

## Data Flow (Pipeline)

DOT text
 → Graphviz JSON (flattened, no defaults)
   - viewer/src/main/scala/org/jpablo/graphexplorer/viewer/state/InternalPhases.scala
 → SimpleGraph → VizViewerGraphElements
   - shared/src/main/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/vizjs/simplegraph/ToViewerGraph.scala
 → Expand style sub‑attributes (filled/bold/invis/border/corner)
   - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/VizViewerGraphElements.scala
 → ViewerGraph (two‑level) for UI + edits
   - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraph.scala
 → Recombine style + emit DOT (with optional node/edge defaults)
   - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala
   - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElementsToText.scala

## Global vs Local

- Global defaults
  - `elements.defaultNodeAttributes`
  - `elements.defaultArrowAttributes`
  - Note: there is no `elements.defaultGroupAttributes` field; groups use per‑element attributes only. A constant baseline exists for groups when constructing them; it is not a global default block.
  - See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala and shared/src/main/scala/org/jpablo/graphexplorer/viewer/models/ViewerElement.scala

- Local per‑element attributes
  - `ViewerNode.attributes`, `Arrow.attributes`, `ViewerGroup.attributes`
  - See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/models/ViewerElement.scala

- Access/update APIs (UI wiring)
  - Diagram (graph) attributes lens: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/AttributesOps.scala
  - Element attributes lens (by selection): shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/AttributesOps.scala
  - There is no dedicated “default attributes” lens at present; defaults are typically set by theme (`withDefaultTheme`) or code paths.
  - ViewerState integrates these lenses: viewer/src/main/scala/org/jpablo/graphexplorer/viewer/state/ViewerState.scala

## Style Expansion and Consistency

- `StyleSubAttributes` expands and contracts style:
  - Expansion on import: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/VizViewerGraphElements.scala
  - Recombination on export: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala
- Consistency cleanup: remove the `fillcolor` of a node if `filled` isn’t effectively set (to mirror Graphviz behavior). An arrow, a group and the root graph keep it (see [style-behavior.md](style-behavior.md)):
  - shared/src/main/scala/org/jpablo/graphexplorer/viewer/attributes/styleSubAttributes/StyleSubAttributes.scala

## Reading Effective Values

- Generic resolver `effectiveAttributeValue` returns from the provided attributes or the DOT default for that attribute.
- Global defaults (node/edge) are merged into style only at DOT export time via `combineStyleAttributes`; there is no general “effective value” merge across all attributes.
- See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraph.scala

## DOT Emission

- Recombine style sub‑attributes (defaults + locals):
  - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala
- Emit `graph [...]`, optional `node [...]` and `edge [...]` default blocks, groups as `subgraph` with `graph [...]`, then elements:
  - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElementsToText.scala
- The text for a file keeps the `node [...]` and the `edge [...]` statements of the source ([ADR 0007](adr/0007-the-model-knows-the-default-statements.md)). The text for a drawing has none of them, because each element has its values.
  - shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ScopeDefaults.scala
  - The printer keeps the statements that are in force at each place of the new text. It writes only the values of an element that are different from them. Thus the values are correct for each order of the elements.
  - An element with no value for an attribute of a statement gets a value that stops it: an empty value, or `label="\N"` for a node.
  - A statement stays at its place among the nodes and the groups. The text has the nodes of a scope before its arrows. Thus an `edge [...]` statement between two arrows goes before the first arrow that it reaches. The arrows that it does not reach come first.
  - The printer also gives the reach of each statement in the new text (`ViewerGraph.reprinted`). The app keeps it, thus the next reset gives the values of the new text.
- A new node or arrow gets the values of the statements at the end of its scope. A copy, a move and a removal of a group keep the look of each element.

## Special Handling

- Theme defaults for visible graphs (non‑destructive):
  - Set via `withDefaultTheme`; applied in `toVisibleGraph(...)`.
  - See: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/AttributesOps.scala and shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraph.scala

## Key Files & Functions

- Parse + flatten: viewer/src/main/scala/org/jpablo/graphexplorer/viewer/state/InternalPhases.scala
- Bridge to ViewerGraph: shared/src/main/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/vizjs/simplegraph/ToViewerGraph.scala
- Style expansion: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/VizViewerGraphElements.scala
- Two‑level structure: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala
- Effective value resolution: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraph.scala
- Recombine style + output DOT: shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElements.scala; shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/ViewerGraphElementsToText.scala
- UI wiring (lenses/signals): viewer/src/main/scala/org/jpablo/graphexplorer/viewer/state/ViewerState.scala; shared/src/main/scala/org/jpablo/graphexplorer/viewer/graph/AttributesOps.scala

## Tests (Behavior Coverage)

- Style expansion: shared/src/test/scala/org/jpablo/graphexplorer/viewer/graph/VizViewerGraphElementsSpec.scala
- Style recombination and invariants: shared/src/test/scala/org/jpablo/graphexplorer/viewer/graph/CombineStyleAttributesSpec.scala
- DOT output formatting (defaults, groups, elements): shared/src/test/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/vizjs/ViewerGraphToTextSpec.scala

## Notes

- Graphviz’s JSON is the flattened truth. Graph Explorer expands style for editing and recombines it at export.
- The model has two kinds of defaults. `defaultNodeAttributes` and `defaultArrowAttributes` hold the theme of a drawing. `SourceDefaults` holds the `node [...]` and the `edge [...]` statements of the source, with the scope and the place of each one.
