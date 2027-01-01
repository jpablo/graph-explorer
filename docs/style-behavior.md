**Style Attribute Behavior**

This document explains how the DOT `style="..."` attribute works in Graph Explorer, how it maps to our internal model, and how global (default) and local (element) styles interact.

The rules below reflect the current implementation as of Sep 7, 2025.

**Overview**
- DOT `style` is a composite, comma‑separated attribute. Graphviz treats it as a single value, not merged across scopes.
- In Graph Explorer, we expand `style` into sub‑attributes in the internal model and only re‑combine it when exporting to DOT.
- Supported sub‑attributes:
  - Fill: `filled`
  - Bold: `bold`
  - Invisible: `invis`
  - Border style: `solid` (default), `dashed`, `dotted`, `bold`, `invis`, `tapered` (edges)
  - Corner style (nodes/groups): `normal` (default), `rounded`

Internal attribute names used in code:
- `FillStyle`, `BoldStyle`, `InvisibleStyle`, `BorderStyle`, `CornerStyle` (expanded sub‑attributes)
- `FillColor`, `Color` (colors)

**Model vs. DOT**
- Internal (ViewerGraphElements): stores expanded sub‑attributes; there is no `style` attribute on elements.
- DOT export: `combineStyleAttributes` merges the sub‑attributes (including defaults) back into a single `style` string per DOT’s expectations.

**Pipelines**
- DOT → Viewer (import)
  - `VizViewerGraphElements.expandStyleAttributes` parses `style` into sub‑attributes.
  - For a node, `removeIncorrectCombos` removes `fillcolor` if `filled` is not present. (For a node, Graphviz ignores `fillcolor` without `filled`; we normalize to avoid confusion.)
  - An arrow keeps its `fillcolor`, because Graphviz draws it with each style (see "The fill color of an arrow").
  - A group and the root graph keep their `fillcolor`, also with no fill (see "The fill of a group").
  - Result: no `style` attribute remains; only sub‑attributes exist.

- Viewer → DOT (export)
  - `ViewerGraphElements.combineStyleAttributes` merges sub-attributes into `style` and simulates inheritance:
    - Local (element) sub-attributes are merged with defaults to produce a single `style` value for each element.
    - Default attributes (e.g., `node [ ... ]`) also get a `style` if non-empty.
  - Invariants/assertions:
    - A node must not have `fillcolor` present unless `FillStyle=true`. Violations assert during combine. This rule does not apply to a node with a `kind`, to an arrow, to a group or to the root graph.

**Write‑Path Normalization (Core)**
- To keep the model coherent without pushing logic to export, we normalize at attribute update time:
  - When `fillcolor` is set to a concrete color (not `none`) → also set `FillStyle=true`.
  - A new raw `style` or a new role changes this rule (see "A new `style` of a node" and "A new `kind`").
  - When `fillcolor` is set to `none` → set `FillStyle=false`.
  - A group, or a node with a `kind`, gets `FillStyle=true` only when the drawing does not fill it without that part (see "The fill of a group" and "The fill of a node with a `kind`").
  - An arrow gets only the `fillcolor`. The write does not change its `FillStyle` (see "The fill color of an arrow").
  - This normalization currently runs in element/group update paths (`updateAttributes`). There is no dedicated default‑attributes update lens; when defaults are set programmatically, callers should ensure consistency if they touch fill.
  - Note: If only `FillStyle` is toggled without changing `fillcolor`, we do not re‑write `fillcolor`. The UI should co‑edit both when necessary to keep the invariant. If not, the combine step will assert if it encounters a node with a `fillcolor` and `FillStyle=false`.

**A new `style` of a node**
- A new raw `style` replaces the whole style of a node, also its fill, as in Graphviz. An example is `gx set a style=dashed`.
- The write changes the raw `style` into its sub‑attributes, as the load does. Thus a later write of `fillcolor` keeps each token of the new style.
- With a style that has no fill, the unused `fillcolor` goes away, as in a load. A node with a `kind` keeps its `fillcolor`.
- With a style that fills (`filled` or `radial`), the `fillcolor` stays.
- A `fillcolor` that the same write changes fills the node: `style=dashed` and `fillcolor=red` give `style="filled,dashed"`.
- An empty `style` is a reset: the node gets `BorderStyle=solid`, and the export writes `style="solid"`. Thus the node has no fill, also with `node [style=filled]` or with the look of a `kind`.
- The Style row of the panel writes `BorderStyle`, not a raw `style`. Thus it keeps the fill.
- A raw `style` that is equal to the tokens with no sub‑attribute is also a new style. An example is `gx set a style=radial` on `style="radial,dashed"`: the dashed border goes away. The panel carries over the same value together with the sub‑attributes, and then the style does not change.
- An arrow and a group also get the sub‑attributes (see "A new `style` of an arrow" and "The fill of a group").
- A Mermaid node keeps its corner sub‑attribute, because the corner is its shape: `style=dashed` on `a(x)` gives `a(x)` with a dashed border, and not `a[x]`. The figure `delay` is also a box with round corners. All the other sub‑attributes and the old CSS go away. A corner in the new style wins: `style=rounded` on `a[x]` gives `a(x)`. See "The removal of the `style`" for the signs of a Mermaid element.

**A new `style` of an arrow**
- The Style row of the arrow panel reads and writes the raw `style`. It reads the whole style, as the export writes it: `dashed` for `style=dashed`, and `dashed,tapered` for `style="tapered,dashed"`. Thus the row shows the same value before and after a load.
- A `style` that is equal to this whole text changes nothing. Each other `style` replaces the whole style: `style=tapered` on `style="tapered,dashed"` gives `style="tapered"`.
- The write changes the raw `style` into its sub‑attributes, as the load does. The raw attribute keeps only the tokens with no sub‑attribute, for example `tapered`.
- An empty `style` is a reset: the arrow gets `BorderStyle=solid`, and the export writes `style="solid"`. Thus the arrow has no dashed line, also with `edge [style=dashed]` or with the look of a `kind`.
- The reset of the Style row removes the `style` (see "The removal of the `style`").
- A Mermaid arrow has a raw `style` with no sub‑attributes after a load. It gets the sub‑attributes at the first new style. The stroke of the link is the same with the two forms.

**The removal of the `style`**
- `gx set <file> <element> style=` removes the whole style of a node, a group or an arrow: the raw `style` and the sub‑attributes. The reset of the Style row of an arrow does the same. The panel of a node and of a group has a row for each sub‑attribute, and no row for the raw `style`.
- The element then has no style of its own. The look of its `kind` applies again. A group gets the style of its parent again.
- The removal is not an empty `style`. An empty `style` is a reset: it writes `style="solid"`, which also stops the look and the style of the parent.
- The rule for the `fillcolor` is the rule of a new `style` with no fill:
  - A node with no `kind` loses its `fillcolor`, because nothing uses it. Example: `a [style=filled, fillcolor=red]` becomes `a`.
  - A node with a `kind` and a group keep the `fillcolor`, because the look or the parent can fill them.
  - A `fillcolor` that the same write changes fills the element.
- A change of a sub‑attribute in the same write wins over the removal. The element then loses only the tokens with no sub‑attribute.
- Under a `node [...]` or an `edge [...]` statement with a `style`, the removal gives the element the style of the statement again (see "The default statements of a DOT text").
- A Mermaid node or subgraph loses only its CSS declarations (`style a fill:#f9f`). The sub‑attributes stay, because the corner of the node `a(x)` is its shape. The code finds a Mermaid element by its CSS, or else by two signs: the graph has the id `mermaid`, and the element has no `_gvid`. Each element of a DOT text has a `_gvid`.
- Known limit: with no notation, the load does not keep a `style=""` of a group in a group with a style. It gives the style to the parent after the group, which has the same drawing. Thus the group has no style that the removal can remove, and `style=""` stays in the text.

**The default statements of a DOT text**
- The load gives each value of a `node [...]` or an `edge [...]` statement to the elements. The model also keeps the statements, and which statements reach each element (`SourceDefaults`, [ADR 0007](adr/0007-the-model-knows-the-default-statements.md)). The base of an element is the values that these statements give to it (`ViewerGraphElements.baseOf`).
- A removal gives the element its base value again. With `node [color=red]; a [color=blue]`, the reset of the color gives red, and the text becomes `a;`. The statement and the comments stay, because the edit is a small patch.
- An element has an own value only where the value is different from its base. Thus a write of `color=red` to `a` also gives the text `a;`.
- `gx reset`, and "Reset all attributes" in the app, remove the own values and keep the label. An arrow also keeps its `key`, because the `key` is its name. The element then has its base values. A copied arrow gets no `key`, and an arrow loses it when an edit gives it the ends of a different arrow with that `key`.
- **The parts of a style.** An own `style` replaces the whole style of the statement in Graphviz. The reset of one part gives that part of the statement, and the other parts stay as the drawing has them. Under `node [style=dashed]`, the reset of the border of `a [style="filled,dotted"]` gives `style="filled,dashed"`.
- When the reset removes the last own part, the element gets `style="solid"`. With no `style`, it gets the whole style of the statement, which it did not have before. The removal of the raw `style` is different: it gives the whole style of the statement.
- **The fill of a node.** The reset of the Fill row gives the color and the fill of the statement, because `fillcolor=none` removes the two. A node with no fill does not have the `fillcolor` of its statement. When a write fills the node, it gets that color.
- The load drops a `fillcolor` that the style of the node does not use. When an edit fills such a node, the patch removes the old `fillcolor` from the text. Else the old color comes back with the next load.
- **The ports.** The reset of a port gives the port of the `edge [...]` statement. An arrow end at a cell keeps its cell and gets the compass point.
- The row of a notation shows no look of the `kind` for a key that has a base value, because the base value wins over the look.
- A node list (`a, b [color=blue]`) sets one value for more than one node. The reset of `a` then adds the base value: `a [color=red]`. With no base value, the edit has no patch.
- **The print of the whole text.** A structure edit, for example a new group, prints the whole text. The text keeps the statements, and each element has only its own values. An element with no `style` under a statement with a `style` gets `style=""`. The load of an empty `style` gives no style, thus an element with a `kind` keeps the style of its look. A `solid` replaces that style.
- **The source of a value in the panels.** A row whose value comes from a statement has a ring in place of the reset button. The tooltip names the statement, for example "From the node defaults of the group X." For several elements with an own value on one of them, the row has the reset button, and the reset removes the own values. An own value has the reset button also when it is equal to the default of Graphviz, or when it is empty. The Fill row has the button when the own `style` of a node removes the fill of a statement.
- `gx attrs --json` gives the same source for each attribute, in `inherited`.

**The CSS of a Mermaid text in the rows of a panel**
- The model keeps the CSS of a Mermaid text as it is. The line `style a fill:#f9f` is the raw `style` of the node or of the subgraph. The line `linkStyle 0 stroke:#f00` is the attribute `mermaid_edgeStyle` of the arrow. The body of a `classDef`, and `linkStyle default`, are attributes of the graph.
- A row shows the value of a CSS declaration when the element has no attribute of its own for the row:

| CSS | Node | Subgraph | Link |
|---|---|---|---|
| `fill` | `fillcolor` | `fillcolor` | no row |
| `stroke` | `color` | `pencolor` | `color` |
| `stroke-width` | `penwidth` | `penwidth` | `penwidth` |
| `color` | `fontcolor` | `fontcolor` | `fontcolor` |
| `font-family` | `fontname` | `fontname` | `fontname` |
| `font-size` | `fontsize` | `fontsize` | `fontsize` |
| `stroke-dasharray` | `borderstyle` | no row | `style` |

- A dash pattern gives `dotted` for `2 2`, `solid` for `none` and for zeros, and `dashed` for each other pattern. The printer writes `6 4` for `dashed` and `2 2` for `dotted`.
- A write of a row takes the place of its declaration. This rule applies to a new value and to a reset:
  - The write removes the declaration of that row from the style line of the element. The other declarations, the classes and the shape of the node stay.
  - A new value goes into the attribute of the row, and the printer writes it in the style line.
  - `solid` in the Border row, and `none` in the Fill row, thus remove the declaration. The class or the theme of Mermaid then gives the value.
- CSS as the `style` of a link, for example `gx set <arrow> style="stroke-dasharray:3 3"`, is not a value of the Style row. Each declaration of that CSS stays, and it wins over the same declaration of the `linkStyle` line.
- A write of one row does not change the other rows. The panel gives back all the values that it read. A value that the CSS already gives is not a change, thus the write does not copy it to the element.
- A value can also come from a class (`classDef x`, with `:::x` or `class a x`), from `classDef default`, or from `linkStyle default`. Other elements can use it, thus a row does not remove it:
  - The row shows the value with no reset button.
  - A new value goes into the style line of the element, and it replaces the value of the class for that element only.
  - The reset of that new value gives the value of the class again.
  - In a selection of several elements, the reset removes the value of each element that has it in its own style line.
- Known limits:
  - The Border row of a subgraph has no effect with Mermaid, because the printer does not write the dash of a subgraph. Thus no row removes a `stroke-dasharray` of a subgraph.
  - The row of an invisible node does not read `opacity:0` from the CSS.
  - `solid` in the Border row does not stop a dash that comes from a class.

**A new `kind`**
- The source holds the role of an element (its `kind` and its modifiers), not the look (ADR 0006).
- A write that changes the role adds no style to the source. The new look then decides the fill, also when the old look filled the element.
- The same `kind` in a write is not a change. The panel gives back all the values that it read.
- A write that changes the role and also starts a style uses the other style parts of the new look. An example is a new `fillcolor` with a new look that has no fill.
- A write that changes the role and gives style parts gives the whole style. The element gets no other part from the look. A copy of an element is such a write.

**The fill of a node with a `kind`**
- A node with no `kind` always uses its `fillcolor`: the load removes an unused one.
- A node with a `kind` keeps its `fillcolor` at the load, because the look can fill the node (ADR 0006). Thus the node can have an unused `fillcolor`. An example is `a [kind=trait, style=dashed, fillcolor=red]`.
- The fill comes from the own style of the node, or else from its look. The graph defaults give the fill when neither one gives it. With no known notation, a `kind` gives no look.
- The Fill row of the panel shows no color when the drawing does not fill the node. A `fillcolor=none` in the source shows as `none`.
- A row with no source value shows a value of the look only when the drawing has that value. Thus `a [kind=trait, style=dashed]` shows no fill color and no rounded corners of a trait.
- A row with a source value keeps the value that the drawing has after a reset of the row. The reset dot reads it.
- A write to a node with a `kind`:
  - A new `fillcolor` fills the node. The node gets `FillStyle=true` only when the drawing does not fill it with its attributes after the write. When the look fills the node, the text gets only the `fillcolor`.
  - A choice of the unused color in the Fill row, or a direct write of the same color, also fills the node.
  - A write of an attribute that is not a part of the style does not change the fill, and it adds no style to the source. A `fillcolor=none` also stays.
  - `fillcolor=none` removes the `fillcolor` and sets `FillStyle=false`. The node keeps the other style parts of its look.
  - The removal of the `kind` removes a `fillcolor` that the node then does not use.

**The fill color of an arrow**
- Graphviz fills the head and the tail of an arrow with its `fillcolor`, or else with its `color`. The `style` does not decide:
  - `a -> b [fillcolor=red]` has a red head, also with no `filled` in the style.
  - `a -> b [fillcolor=none]` has an open head.
  - `filled` in the style of an arrow changes nothing.
- Thus the `fillcolor` of an arrow is the value of the text. The load, a write, the look of a notation and the export keep it with each style.
- A new `style` replaces the style of the arrow, and the `fillcolor` stays.
- A write of `fillcolor` changes only that value. It adds no `filled`, and `fillcolor=none` stays in the text.
- With a color list (for example `color="red:blue"`), Graphviz uses the colors of the list for the head and the tail. The `fillcolor` then has an effect only with `tapered`, but it always stays in the text.

**The own values of a group**
- In Graphviz, a subgraph copies the graph attributes of its parent. Thus an own value that is equal to the inherited value has no effect, and the load does not keep it. The export writes the value one time, in the parent.
- Under a notation, an own value has an effect also when it is equal to the inherited value. The drawing of a group uses the own values, then the look of its `kind`, then the values of the parent. Example: with `style=filled` in the root graph, the look `rounded` replaces the fill of a `package`, but an own `style=filled` replaces the look.
- Thus, when the root graph has a `notation`, a group keeps each value that its own subgraph sets.
  - A group has a `kind` only when its own subgraph sets it. It does not get the `kind` of its parent group.
  - An own `style=""` is a reset. The model keeps it as `BorderStyle=solid`, also when the group inherits no style.
  - An other own value with an empty text stays empty, and it replaces the value of the look.
  - The rule also applies to a notation that this build does not know, because a newer build can know it.
- The structure JSON of our engine gives the own keys of each subgraph in the field `_own`. C Graphviz does not give them. For an engine other than `dot`, `LabelForms.withFormsOf` adds them to the JSON of viz-js.
- Known limit: the model has one place for each key of a scope. A scope can set a key two times, with a group between the two statements. That group can then get the first value as an own value. This does not apply to `kind`.

**The fill of a group**
- In Graphviz, a subgraph inherits `style` and `fillcolor` one by one. Thus the fill and the color of one cluster can come from two scopes:
  - `style=filled; subgraph cluster_a { fillcolor=blue }`: the root graph gives the fill, and the cluster gives the color.
  - `fillcolor=blue; subgraph cluster_a { style=filled }`: the root graph gives the color, and the cluster gives the fill.
- The `fillcolor` of a group or of the root graph is the value of the text. It does not tell that the group has a fill.
- `ViewerGraphElements.isFilled` tells if the drawing fills a group. The nearest scope with a style decides, from the group up to the root graph.
  - Under a notation, a group with no style of its own has the style of the look of its `kind`. This rule also applies to each parent group. A `kind` gives the root graph no look.
  - Thus the result is the same for the source graph and for `Notation.drawn` of that graph. With no known notation, a `kind` has no effect on the fill.
- `ViewerGraphElements.ownFillColor` gives the `fillcolor` of a group only when the group has a fill. The panel and the Mermaid writer use it. Thus they show no color for a group with no fill.
- The mark of a group in the Elements list has the color that Graphviz draws (`ElementText.groupFill`). With a fill, this is `fillcolor`, or else `color`, `bgcolor`, or light gray. With no fill, only `bgcolor` gives a color.
- The export keeps `filled` in the `style` of a group or of the root graph also when `fillcolor` or `color` is `none`, because a nested group inherits `filled`. It also keeps `filled` for a node. Graphviz then finds the fill in the colors: `fillcolor`, or else `color`. An arrow keeps the `filled` of its text, but it has no effect.
- A write to a group:
  - A new `fillcolor` fills the group. The group gets `FillStyle=true` only when the drawing does not fill it with its attributes after the write.
    - Under a notation, the look of the `kind` can fill the group. The write then adds no style, and the text gets only the `fillcolor`.
    - The look can also have a style with no fill. That style replaces the inherited style, thus the group gets `FillStyle=true`.
  - A write of an other attribute keeps the fill of a group with a `fillcolor`, and it does not fill a group with an unused `fillcolor`. A new `kind` is an exception (see "A new `kind`").
  - A new `style` attribute replaces the whole style, also the fill. The `fillcolor` stays.
    - The write changes the raw `style` into its sub‑attributes, as for a node. Thus a `fillcolor` in the same write or in a later write keeps each token: `style=dashed` and `fillcolor=red` give `style="filled,dashed"`.
    - An empty `style` gives `BorderStyle=solid`.
    - A raw `style=solid` stays a raw `style`. It has only default values, so a later write loses nothing. It tells `DotPatches` that the edit wrote the value.
  - `fillcolor=none` removes the `fillcolor` and sets `FillStyle=false`.

**Global vs. Local Precedence**
- We simulate inheritance at export by merging defaults and locals:
  - Element explicit `FillStyle=false` overrides default `FillStyle=true`.
  - If element does not specify `FillStyle`, and default has `FillStyle=true`, element is considered filled.
  - For `BorderStyle` and `CornerStyle`, the combined `style` string of an element has only the values that are not the default. The export omits the defaults (`solid`, `normal`) to keep the DOT text short.
  - A node or an arrow can have style sub‑attributes and an empty combined `style` string. Then the export writes `style="solid"`.
  - An element with a `kind` also gets `solid` when its style sub‑attributes give no other value.
- The export does not merge the style of a group with the style of its parent. In Graphviz, a subgraph copies the full `style` of its parent, and its own `style` replaces that copy:
  - A group with only default sub‑attributes stops the copy. The model keeps it as `BorderStyle=solid`, also when the source has `style=""`.
  - The export writes `style="solid"` for such a group only when the group inherits a style that `solid` changes, for example `filled`. A group with a `kind` always gets it.
  - Under a notation, the look of a parent group is also a style that the group inherits. With a notation that this build does not know, the export writes each `solid`, because the look is not known.
  - The place of the statement of the parent has an effect: a group before that statement does not inherit it.
  - The root graph inherits no style, so the export writes no `solid` for it.
  - A text patch (`DotPatches`) uses the same rule when an edit gives a group only default sub‑attributes. A `solid` that the text already has stays in the text.

Key point about Graphviz behavior:
- Graphviz only paints the fill of a node or of a group if `filled` appears in the element’s effective `style` list. A `fillcolor` alone (default or local) has no effect without `filled`.
- An arrow is different: a `fillcolor` alone colors its head and its tail (see "The fill color of an arrow").

**Reset Semantics**
- In DOT, `style=""` resets to normal defaults but does not merge — it replaces. Because we expand/merge sub‑attributes, we simulate inheritance explicitly: local + defaults → merged `style` at export.
- Practical reset in the app is performed by removing sub‑attributes on the element so that defaults apply (or by setting explicit false/normal/solid where appropriate).

**Examples**

1) Default fill only (defaults specify a fill)

Internal defaults (after normalization):
- `defaultNodeAttributes`: `FillColor="#ffc9c9"`, `FillStyle=true`, plus other defaults (e.g., `shape`, `sides`).

Exported DOT:
```dot
digraph "G" {
  node [
    sides="5",
    shape="box",
    fillcolor="#ffc9c9",
    style="filled"
  ];
  "a" [ label="" ];
}
```
Node `a` inherits `filled` from the defaults and renders filled.

2) Default filled, element explicitly unfilled (element resets)

Internal (element): `FillStyle=false` (UI should also set `fillcolor=none`).

Exported DOT (element must reset/replace default style):
```dot
digraph "G" {
  node [ fillcolor="#ffc9c9", style="filled" ];
  "a" [ label="" ];                 // inherits filled
  "b" [ label="b" ];                 // inherits filled
  "c" [ label="c", style="solid" ]; // explicitly resets → NOT filled
}
```

Notes:
- Omitting a `style` on the element would still inherit the default `style="filled"`. To avoid fill, the element must provide a style that replaces it. In DOT, `style=""` and `style="solid"` both do this, and they give the same drawing.
- The export writes `style="solid"`, and not `style=""`. The structure JSON of Graphviz has no empty `style`, so the next import of `style=""` gives an element with no style. The next export then has a different text.
- If `c` mistakenly still carries a non‑`none` `fillcolor` with `FillStyle=false`, combine asserts to surface the inconsistency.

Equivalent initial DOT source for this scenario (if authored directly):
```dot
digraph "G" {
  node [ fillcolor="#ffc9c9", style="filled" ];
  "c" [ style="" ]; // or: "c" [ style="solid" ]
}
```

3) Defaults and locals combined

Internal (defaults): `CornerStyle=rounded`, `FillStyle=true`.
Internal (node): `BorderStyle=dashed`.

Exported DOT for the node:
```dot
"x" [ style="filled,rounded,dashed" ];
```
Order within `style` is deterministic from our combiner (`filled`, `bold`, `corner`, `border`).

**What Lives Where**
- Import (DOT→Viewer): parse and normalize (remove incorrect combos), expand to sub‑attributes.
- Core write paths: normalize fill invariants when attributes change (defaults and elements).
- Export (Viewer→DOT): merge defaults + locals, assert invalid states, and render `style` strings.

**UI Guidance**
- Minimal flow (recommended): the UI may send only `FillColor` updates; the core normalizes `FillStyle`.
  - Pick a color → set `FillColor="#rrggbb"` (or named). Core sets `FillStyle=true`.
  - Pick Transparent/None → set `FillColor="none"`. Core sets `FillStyle=false`. The export writes a `style` with no `filled` on that element, so the element does not get the default `filled`. When no other style value applies, the export writes `style="solid"`.
- If the UI exposes a separate “Filled” toggle:
  - Turning OFF must also set `FillColor="none"` to keep the invariant. If a node has `FillColor != none` with `FillStyle=false`, combine asserts.
  - Turning ON without choosing a color leaves `FillColor` unchanged (core does not synthesize a color). The element will be filled using its current `FillColor` if any, otherwise it inherits/defaults.
- Apply updates through the lenses so normalization runs:
  - Per element/group: use `elementAttributesUpdates(...).update(...)` with `AttributeUpdates.of(FillColor -> "...")`.
  - Defaults are typically set by theme or programmatically (e.g., `withDefaultTheme`); there is no dedicated default‑attributes lens at present.
- For resets, prefer removing element sub‑attributes (or setting `style=""` in DOT) rather than relying on omission, since DOT merges are not implicit.

**References in Code**
- The fill of a group: `ViewerGraphElements.isFilled`, `ViewerGraphElements.ownFillColor`, `AttributesOps.normalizeGroupFill`.
- The fill of a node with a `kind`: `ViewerGraphElements.isFilledWith`, `Notation.fills`, and the same `ownFillColor` and `normalizeGroupFill`.
- The values of a look in the rows of a panel: `Notation.lookValues`. It uses `Notation.drawnOf`, which also gives the drawing.
- A new raw `style`: `AttributesOps.styleWrite` (the decision), `AttributesOps.withLoadedStyle` (a node or an arrow), `AttributesOps.withLoadedGroupStyle` (a group).
- The value of the Style row of an arrow: `StyleSubAttributes.styleText`.
- The CSS of a Mermaid text in the rows: `MermaidCssRows` (the table), `AttributesOps.updateAttributes` (the write), `ViewerGraph.rowSources` (the source of each row, which decides the reset button).
- Expand/import: `VizViewerGraphElements.expandStyleAttributes`, `StyleSubAttributes.fromStyleString`, `StyleSubAttributes.removeIncorrectCombos`.
- Combine/export: `ViewerGraphElements.combineStyleAttributes`, `StyleSubAttributes.toStyleStrings`.
- A `solid` of a group that changes nothing: `ViewerGraphElements.isNeedlessSolid`.
- The own values of a group: `ownGraphValues` in `ToViewerGraph.scala`, `SimpleGraphCluster._own`, `Output.dotJsonStructure`.
- Normalization at updates: `AttributesOps.normalizeFill` (applied via `updateAttributes`).
