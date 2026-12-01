# A notation gives each element a kind, and the app draws the look of each kind

Status: accepted (2026-11-29)

Graph Explorer gets four notations: architecture, type hierarchy, call graph, and string diagram. The research ([code-diagram-notations.md](../research/code-diagram-notations.md)) found that only UML and string diagrams give a standard meaning to their arrows. Other tools give one line style meanings that do not agree: a dashed arrow is a dynamic call in go-callvis and a removed frame in pprof. Thus we write one channel grammar for all notations, and the app, not each file, holds the look of each kind.

## The decision

- A diagram has zero or one notation. A DOT source names it in the graph attribute `notation`, for example `notation="type-hierarchy"`. To show two notations together, put two diagrams on a board.
- Each element names its kind in the attribute `kind`, for example `kind="trait"`. An element can also have modifier attributes, for example `external="true"` or `certainty="dynamic"`.
- The source holds the kinds and the modifiers, not the look. The app adds the look of each kind and each modifier when it draws the diagram. An attribute in the source wins over the same attribute of the look, as in CSS.
- A `style` in the source replaces the whole style of the look. DOT has no token for "not rounded" or "not filled", so a source cannot remove one part of the look's style. When the panel changes one part of the style of an element, it writes the whole drawn style with the change, so the other parts stay and the choice survives a save and a load. (Changed after the review of the first version, which merged the style part by part.)
- The app draws the legend as an overlay. The legend has one row for each (kind, look) pair that the view shows. The source holds no legend.
- An extracted diagram is a DOT file that the library marks `locked`. Each run of the extractor writes the file again.

All notations use one channel grammar:

| Channel | Meaning |
|---|---|
| Node shape | the kind of the element |
| Line style | what the program does: solid = direct and known at compile time; dashed = indirect (dispatch, a queue, async); dotted = a reference with no use |
| Arrow lightness | how sure the extractor is: dark = compiler data; light grey = a guess by name, or no target found |
| Hue | a category, only as a second channel, with at most 6 values from the Okabe-Ito palette |
| Red | a warning only |

One exception applies: the type hierarchy keeps the UML dashed line for `implements`, because UML is the standard there.

The arrows of each notation go in one direction:

| Notation | Tail | Head |
|---|---|---|
| Architecture, system and container level | the element that starts the interaction | the element that it calls |
| Architecture, module level | the importer | the imported module |
| Type hierarchy | the subtype | the supertype (supertypes on top) |
| Call graph | the caller | the callee (callers on the left) |
| String diagram | the port that makes a value | the port that uses the value (left to right) |

## Considered options

- **The notation and the kinds in the metadata.** The source stays plain DOT. We did not select it, because a rename of a node in the file loses its kind, and `gx` and other tools cannot see the kinds.
- **The extractor writes the look into the file.** The file looks the same in any Graphviz. We did not select it, because a change of one look needs a new run of each extractor, and each hand-written file must copy the attributes. A `gx` export gives other tools the full attributes.
- **Rules for each notation.** Each notation selects its own channels. We did not select it, because then one line style has two meanings in two notations.
- **A live data source for an extracted diagram** (ADR 0002 permits it). We did not select it now, because a run on a big repository is slow, and the web app cannot run an extractor.
- **A legend in the source.** Plain Graphviz shows it too. We did not select it, because it adds nodes that are not a part of the program.

## Consequences

- Plain Graphviz and other tools draw an extracted file with no look. `gx` must have an export that writes the full attributes.
- An extractor gives each element a stable ID, for example the full name of a type. Thus the layout file and the hidden elements of the metadata stay valid after a new run.
- The app does not write to a locked file. A person who wants to add a note to an extracted diagram puts the diagram and a note on a board.
- The attribute panels must show which value comes from the notation and which value comes from the source (see ADR 0005).
- In Mermaid, a kind is a class (`:::kind_trait`), and the app adds the `classDef` lines. How a Mermaid source names its notation is still open. The first version targets DOT only.
- The engine is the `dot` port. It supports HTML-like labels and ports, which string diagrams need. A notation does not use `splines=ortho` with ports, because Graphviz ignores ports in that mode.
