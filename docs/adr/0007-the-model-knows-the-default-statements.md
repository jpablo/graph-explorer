# The model knows the default statements of a DOT text

Status: accepted (2026-12-31), with the seven decisions at the end. The facts come from `viewer` at `75f850983`. The code has all the steps. "The build of the steps 3 and 4" and "The build of step 5" have the differences from this design.

## The problem

A DOT text can give values to many elements with one statement, `node [...]` or `edge [...]`. The load copies these values to each element, and then the model does not know the statements. This has three results:

- **A reset gives a wrong value.** With `edge [style=dashed]`, a dotted arrow that loses its own style becomes `solid`. The correct value is `dashed`.
- **The text loses its statements.** `DotPatches` has no patch for such an edit (`Fallback.InheritedValue`). The caller then prints the whole text. The new text has no `node` or `edge` statement, and each element has its own copy of the values.
- **A panel cannot tell that a value comes from a default.** It shows a reset button that cannot work.

This is not a rare case. The repository has 481 DOT files, and 113 of them have default statements. In these 113 files, 2,198 of 2,347 nodes get a value from a default. For the arrows, the number is 2,204 of 2,856.

## Terms

| Term | Definition |
|---|---|
| Default statement | A `node [...]` or an `edge [...]` statement of the text. |
| Scope | The root graph or one subgraph. |
| Base value | The value that the default statements give to one element. All the base values of an element are its **base**. |
| Effective value | The value that the element has. The model holds it today. |
| Own value | An effective value that is not equal to the base value. |
| Whole print | The printer writes the full text again. |
| Patch | A small change of the text, from `DotPatches`. |

## The evidence

We ran `gx` from the present source on three small files. In the tables, `f` is the file. The whole print can write each attribute on its own line, and the tables join these lines.

**Nodes.** The text is `node [color=red, style=dashed]; a [color=blue]; b; a -> b;`

| Edit | Text after the edit | Correct? |
|---|---|---|
| `gx set f a color=` | `"a" [style="dashed"]; "b" [color="red", style="dashed"]; "a" -> "b";` | No. `a` is black, and it must be red. The statement is lost. |
| `gx set f b color=` | `"a" [color="blue", style="dashed"]; "b" [style="dashed"]; "a" -> "b";` | No. The default gives the color, and the edit cannot remove it from one node. |
| `gx reset f a` | `"a"; "b" [color="red", style="dashed"]; "a" -> "b";` | No. `a` lost the default values. |
| `gx set f b style=` | `"a" [color="blue", style="dashed"]; "b" [color="red"]; "a" -> "b";` | No. As above. |
| `gx group f b --label X` | Each node has its own copy. No `node` statement. | The values are correct. The statement is lost. |
| `gx set f b color=red` | The same text (`unchanged`). | Yes. |
| `gx set f b color=green` | `node [color=red, style=dashed]; a [color=blue]; b [color=green]; a -> b;` | Yes. A patch. |

**Arrows.** The text is `edge [style=dashed]; a -> b [style=dotted]; b -> c;`

| Edit | Text after the edit | Correct? |
|---|---|---|
| Remove the `style` of `a -> b` | `"a"; "b"; "c"; "a" -> "b"; "b" -> "c" [style="dashed"];` | No. `a -> b` is solid, and it must be dashed. The statement is lost. |
| `style=solid` on `a -> b` | `edge [style=dashed]; a -> b [style=solid]; b -> c;` | Yes. A patch. |

**A default in a subgraph.** The text is `node [shape=box]; a; subgraph cluster_x { node [color=green]; b [color=blue]; c; } node [color=red]; d;`

| Edit | Text after the edit | Correct? |
|---|---|---|
| `gx set f b color=` | `"a" [shape="box"]; subgraph "cluster_x" { graph [cluster="true"]; "b" [shape="box"]; "c" [shape="box", color="green"]; } "d" [shape="box", color="red"];` | No. `b` is black, and it must be green. Three statements are lost. |
| `gx set f c color=` | As above, with `"b" [shape="box", color="blue"]; "c" [shape="box"];` | No. |

No message tells the person that the statements go away. `RoundTripLoss` does not name them.

## The rules of Graphviz

We checked each rule with `dot` 14.1.5 (`-Tcanon` and `-Tsvg`). The resolver of our engine (`AttrResolver` in `Resolved.scala`) has the same rules.

- **G1.** A default statement applies only to the elements after it in its scope. For `a; node [color=red]; b;`, `dot -Tcanon` writes `a [color=""]`.
- **G2.** A node gets the node defaults of its **first mention**. A later mention in a different subgraph changes nothing. An arrow end is also a mention.
- **G3.** An arrow gets the edge defaults of the place of its statement.
- **G4.** A subgraph starts with the defaults of its parent. Its own defaults win over them. This is also true when the statement of the parent comes later in the text.
- **G5.** A second body of a named subgraph keeps the defaults of the first body.
- **G6.** An empty value (`color=""`) stops a default. The picture is the same as with no default. We compared 28 cases for a node and 29 cases for an arrow. There is one exception: an empty `label` of a node gives an empty label. Thus the text needs `label="\N"`.

## Invariants and assumptions

The invariants of the selected design, and how the code keeps each one:

| | Invariant | Kept by |
|---|---|---|
| I1 | An element holds its effective values. The code that reads them does not change. | Structure: the fields of today stay. |
| I2 | The base of an element is the result of the statements that reach it, in order. | Structure: one function calculates it. No field stores it. |
| I3 | An own value is an effective value that is not equal to the base value. | Structure: one function calculates it. |
| I4 | The load of a whole print gives the same effective values as the model, also after each structure edit. | Property test, and the corpus. |
| I5 | A second whole print gives the same text. | Property test, and the corpus. |
| I6 | After a reset, the row has its base value. | Property test. |
| I7 | The load of a patched text gives the edited model (law L1). | The code: `DotPatches` verifies each patch today. |
| I8 | A patch does not change a default statement. | Property test on the text of the statements. |
| I9 | The engine and `DotIndex` give the same base. | A test over the corpus. |
| I10 | The drawn text has no default statement of the source. | The code: `toVisibleGraph` removes them. A test. |
| I11 | A Mermaid graph has no default statement. | Structure: only the DOT reader makes them. |

The assumptions:

| | Assumption | Verified by |
|---|---|---|
| A1 | The rules G1 to G6. | The checks above, and tests in step 1. |
| A2 | The text is the only copy (ADR 0001). Thus each load gives the statements again, and nothing else stores them. | ADR 0001. |
| A3 | `viz-js` and our engine give the same elements for one text. `LabelForms` uses this today to merge the label forms. | The tests of `LabelForms`. |

The functions are pure. The design adds no effect, no task and no resource. An edit has the outcomes of today: a patch, a whole print, no change, or a refusal.

**Where the rule is hard, and where it is soft.** A wrong base gives a wrong reset, but not a wrong picture. The printer does not use the stored base. It calculates the defaults at the place where it writes each element, and it writes the difference. Thus I4 holds also when an edit forgets to update the reach of an element.

## The designs

### Design A. An element holds only its own values

This is design D4 of the [structure editor](../structure-editor/analysis.md). The model gives the effective value on read.

### Design B. An element holds its effective values, and the model also holds the statements (selected)

The model gets one new value: the default statements, and which statements reach each element. The base of an element comes from this value.

### Design C. More patches, and no change of the model

`DotPatches` removes the own attribute when a default gives the value.

### Design D. The printer finds common values

The printer writes a `node [...]` statement for the values that many elements share. An old version did this, and commit `1f1892da9` removed it.

### The comparison

| Part | A. Own values only | B. Effective values and statements | C. Patches only | D. Common values |
|---|---|---|---|---|
| Reader | Gives own values and statements | Gives the statements and the reach. The values stay. | No change | No change |
| Model | Each reader must resolve. 291 lines in 91 files read attributes today. | One new field | No change. It still cannot say the base. | No change |
| Printer | Writes the own values and the statements | Writes the statements and the differences | No change. A structure edit still loses the statements. | Writes statements that the person did not write |
| Patches | Direct | A removal goes back to the base | The verification (L1) fails: the model has no style, and the text gives `dashed` | No change |
| Panels | Know the source of each value | Know the source of each value | Do not know it | Do not know it |
| `gx` | `attrs` must resolve | `attrs` stays. `reset` gets patches. | `reset` stays wrong after a whole print | No change |
| Notations | `Notation` must resolve before the look | A reset row uses the base | No change | No change |
| Mermaid | Needs its own resolver for `classDef` | No change | No change | No change |
| Cost and risk | Large. High risk, because a missed reader draws a wrong value with no error. | Medium. A missed place gives a wrong reset, not a wrong picture. | Small, but it does not correct the fault | Small, but it does not correct the fault |

**Design C cannot stand alone.** The model must say which value a reset gives. Its patches are a part of design B.

**Design A is cleaner, and it costs too much.** Its advantage is that the model has each value one time. All the renderers, the notations and the panels need the effective values, thus they need a resolved copy too.

## The decision: design B

One rule decides all the cases: **an element has an own value only where it is different from its base.** The groups have this rule since 2026-12-03 ([PR 90](https://github.com/jpablo/graph-explorer/pull/90)).

### The data

```scala
/** One `node [...]` or `edge [...]` statement. `scope` is `None` for the root graph. */
final case class DefaultStatement(scope: Option[GroupId], target: DefaultTarget, values: Attributes)

/** The default statements of a DOT text, in text order, and the statements that reach each element, from the outer
  * scope to the inner scope. */
final case class SourceDefaults(
    statements: VectorMap[StatementId, DefaultStatement],
    nodes:      Map[NodeId, Vector[StatementId]],
    arrows:     Map[ArrowId, Vector[StatementId]]
)
```

- The base of an element is `reach.foldLeft(Attributes.empty)((base, id) => base ++ statements(id).values)`.
- An element that an edit makes, copies or moves gets the reach of the end of its scope. This is each statement of its scope and of the outer scopes.
- Step 4 adds the place of each statement in its scope, as `attributePlaces` does for the graph attributes.
- The engine knows the reach, because `AttrResolver` already resolves the scopes. It writes the statements and the reach into the structure JSON, as it writes `_own` and `_html` today. Thus the rules G1 to G5 have one definition for the model.
- `LabelForms` gives the same data to a text with a different engine (`neato`, `fdp`).
- `defaultNodeAttributes` and `defaultArrowAttributes` do not change. They hold the theme defaults of the drawn text. There, an absent value means "use the default". In `SourceDefaults`, an absent value means "the element has no value".

### The whole print

The printer walks the scopes. It writes each default statement, and it keeps the defaults that apply at that place. For each element it writes the difference:

- An effective value that is equal to the default: nothing.
- An effective value that is different, or that the default does not have: the value.
- No effective value, and the default has one: an empty value. For a node label it is `\N`.

A prototype outside the repository tested this printer on the 113 files:

| Measurement | Today | Prototype |
|---|---|---|
| Attributes in the text of the 113 files | 19,933 | 8,249 |
| Default statements that stay, of 255 | 0 | 254 (the other one is empty) |
| Files with different effective values after a load | 0 | 0 |
| Files with a different picture from `dot`, against the whole print of today | – | 0 |
| Cases of random edits with different values after a load, of 1,344 | – | 0 |
| Files where the second print is different | – | 4 |

The edits were a new group, a move, an ungroup, a removal and a copy. There were also a new node, a new arrow and a reset. Each case had one to three edits. As a control, we removed the rule for empty values. The same test then failed for 11 files with no edit, and for 930 of the 1,344 cases.

A picture test must not use `fdp`. For one file, 1 of 8 runs of `dot -Tsvg` with the same text gave a different picture.

In the 4 files with a different second print, the values stay the same. In three of them, the order of the attributes of an element changes. In two of them, a statement moves down to the first element that it reaches. The third print is stable in `color-wheel.dot`. Step 4 must correct this (I5).

### The patches

- **A removal.** The patch removes the own attribute. The load then gives the base value, and the verification passes.
- **A removal of a value that a list sets** (`a, b [color=blue]`). With a base value, the patch adds a statement for the one node: `a [color=red]`. With no base value, the fallback of today stays.
- **`gx reset`.** It gets patches, as `gx set` has today.
- **`InheritedValue`** stays as a guard. A property test shows that no reset reaches it.

## What each action does under a default

The examples use `node [color=red]`.

| Action | Result in the model | Result in the text |
|---|---|---|
| A new value that is different from the default | The element gets an own value, as today (M.15, answer 2). | `a [color=green]` (patch) |
| Reset of a row, `gx set f a color=` | The row gets its base value: red. | The own attribute goes away (patch). |
| `gx reset f a` | Each value goes back to the base. The label, `cluster` and the role stay, as today. | As above. |
| Removal of a value that the element only inherits | No change. The row has no reset button. | No change (`unchanged`). |
| Stop a default for one element | The person selects an explicit value: black, `solid`, `none`. | `a [color=black]` |
| A new value equal to the default, on an element with only the default | No change. | No change. |
| A new value equal to the default, on `a [color=blue]` | The own value goes away. | `a;` (patch) |
| Move to a different group | The look stays. The base is the base of the new group. | The differences become own values. |
| Ungroup | The look stays. The statements of the removed group go away. | As above. |
| New node or arrow | It gets the defaults at the end of its scope, as text at that place does. | `n;` with no attributes |
| New group | It starts with the defaults of its parent. | No default statement of its own |
| Copy | The copy has the look of the original. | Only the differences from the base of its scope |
| Combine, split and other structure edits | The look stays. | Only the differences |

Three cases need care:

- **`style` has parts.** DOT replaces the whole `style`, and the panel has one row for each part. The reset of one part gives that part of the base style. When all the parts are equal to the base style, the own `style` goes away.
- **`fillcolor` with no fill.** The load removes the `fillcolor` of a node with no fill. The base must keep it, because an own `style=filled` uses the `fillcolor` of the default. Thus an edit first joins the base and the own values, and then removes an unused `fillcolor`.
- **Ports.** `tailport` and `headport` are fields of `Arrow`, not attributes. The base has them as attributes, and the printer compares them with the fields.

## The agreement with Mermaid

`classDef default` has the role of a `node` statement in the root graph. `linkStyle default` has the role of an `edge` statement in the root graph. The design gives the same behaviour in the two languages:

| Case | Mermaid today | DOT with this design |
|---|---|---|
| A value from a default only | The row shows the value with no reset button | The same |
| Reset of an own value | The value of the class again | The value of the statement again |
| A new value equal to the default, on an element with only the default | No change | The same |
| A new value equal to the default, on an element with an own value | The text keeps an own value (`style a stroke:red`) | The own value goes away |
| Whole print | Keeps `classDef default` | Keeps `node [...]` (step 4) |

The fourth row is different. The Mermaid model holds the style line of each element apart from the classes. Thus it knows an own value that is equal to the value of the class. The DOT model holds only the effective value. The picture is the same in the two languages. Decision 2 accepts this difference.

The panels get one function for the two languages. It gives the source of each row: an own value, a class, a default statement, or the notation. `classOnlyRows` becomes a part of it.

## The notations

A default wins over the look of a `kind`, as today (ADR 0006). The reason is that the person wrote it in the source. One place changes: `drawnLookOf` calculates the value after a reset as "the source with no value for the key". It must use the base value of the key.

## The steps

Each step can go into `viewer` alone. Steps 3 and 4 need step 2, and they do not need each other.

**Step 1. The engine and the reader give the statements and the reach.** No behaviour changes.

- Code: `Resolved.scala`, `Output.scala` (`dotJsonStructure`), the readers in `simplegraph`, `LabelForms`, `ViewerGraphElements`, `toVisibleGraph`.
- Tests: one small text for each rule G1 to G5. The base of the engine is equal to the base of `DotIndex` for each file of the corpus (I9). The effective values are equal to the base with the own statements on top. The drawn text of each file does not change (I10). A Mermaid graph has no statement (I11).

**Step 2. A reset goes back to the base.** This corrects the reported fault.

- Code: `updateAttributes`, `resetAttributes`, `DotPatches`, `gx reset`, `drawnLookOf`.
- Tests: first, write the tables of "The evidence" as tests, and see that they fail. Property tests for I6, I7 and I8, with texts that have defaults in the root and in subgraphs. Tests for the three cases that need care.
- `StyleRemovalSpec` has a section "a default of the text" that expects the behaviour of today. It must change. `docs/style-behavior.md` ("The removal of the `style`") must change too.
- Limit of this step: a structure edit still loses the statements. The values stay correct.

**Step 3. The panels and `gx attrs` show the source.**

- Code: `classOnlyRows`, `RowBuilder`, the note of a row, `gx attrs --json`.
- The row shows a note, for example "From the node defaults of the group X.", and no reset button.
- Tests: the note and the button for an own value and for an inherited value. The same for a selection of several elements. In such a selection, the reset removes the value of each element that has an own value, as in Mermaid.

**Step 4. The whole print keeps the statements.**

- Code: `ViewerGraphElementsToText`, and the operations that make, move and copy elements.
- Tests: I4 and I5 as property tests, with random structure edits, and over the corpus. The number of default statements stays. The picture of the engine for each corpus file is equal to the picture before this step. Remove the rule for empty values one time, and check that the I4 test fails.
- `docs/attribute-model.md` must change.

### The build of the steps 3 and 4

The code is different from the text above in these points:

- **The value that stops a `style` is an empty value**, not `solid`. The load of an empty `style` gives no style. With `solid`, a node with a `kind` loses the style of its look.
- **The reach has the scopes of the element** (`Reach(scopes, statements)`). When the present scopes are different, an edit made or moved the element. The element then gets the statements at the end of its scope. Thus no edit must update the reach.
- **The place of a statement** is the next group of its scope and the next new node of the text (`StatementPlace`). The engine gives it in the structure JSON.
- **The printer gives the new reach with the text** (`ViewerGraph.reprinted`). A statement can reach other elements in the new text. For example, the text has all the nodes of a scope before its arrows.
- **An `edge` statement between two arrows** goes before the first arrow that it reaches, and the arrows that it does not reach come first. This changes the order of the arrows in the text of a scope.
- **The order of the nodes stays**, because it is an input of the layout. Sometimes the root graph must name a node of a group before the group. Then the `node` statement of the group does not reach the node, and the node gets its values. A node that an edit moved to a group gets its first mention in the group.
- **The source of a row** is `ValueSource`: an own value, a Mermaid class, or a default statement. The notation is not in this type, because its look is not a value of the source.
- **An own value over a statement always has a reset button**, also when it is equal to the default of Graphviz. An empty value that stops a statement is such an own value.
- A row of a Mermaid class has no note, as before.

**Step 5. A person changes the default itself.** This is "write to the group" of M.15 and item 6 of M.19 in the [structure editor](../structure-editor/analysis.md). The decision is M.27 there.

### The build of step 5

Accepted on 2027-01-01. The design said that step 5 needs the own keys of nodes and arrows from the engine. The reason was an explicit value that is equal to the old default: it must stay when the default changes. The build does not need the keys, because **an edit of a default is an edit of the text, not of the model**. The text knows `b [color=red]` under `node [color=red]`, and the edit does not touch the statement of `b`.

- **The sample.** `DefaultEdits` makes a small DOT text. It has the statements that come before the edited one, and one element with the attribute lists of the edited statement, character by character. The rows read the values of this element. A write is an edit of this element, with all the rules of an element edit (`AttributeForms`, `DotPatches.plan`). The new lists then go back to the statement.
- **One region.** The patch changes the lists of one statement, or adds or removes one statement. A new statement goes before the first node, arrow or subgraph of its scope, so it reaches each element there.
- **The check.** A test reads the default statements of the corpus and compares the sample with the model. The two agree for all the 141 statements that the test can compare.

## The types

One value gets its own type, and two values stay plain:

- `StatementId` is a type. Without it, the `_gvid` of an element can go in its place. A reset then gives a wrong color with no error.
- The scope is an `Option[GroupId]`, as in the other maps of the model.
- The note of a row is text. It is only for display.

## Known limits

- **An own value that is equal to the default.** The model cannot tell `b [color=red]` from `b` under `node [color=red]`. A patch of a different value keeps the text of `b`. A whole print drops the copy. The groups have the same limit since PR 90.
- **A node in two subgraphs.** The text `subgraph X { node [width=2]; h; } subgraph Y { h; k; }` gives `h` the default of `X`. A whole print writes `h` only in `Y`, as today, with `width=2` as an own value. The picture stays. Before the print, a reset gives 2. After the print, a reset gives no width.
- **A whole print still loses the comments and the layout of the text.** This design does not change that.

## The decisions

The owner accepted these seven decisions together on 2026-12-31.

1. **The design.** We build design B, in the steps 1 to 4. Steps 1 and 2 correct the reported fault. Step 4 stops the loss of the statements.
2. **An own value that is equal to the default** counts as inherited, as for the groups. The cost: a person selects the default color on a blue node, and the text loses the attribute. Step 5 did not change this decision: the text keeps the explicit value when the default changes, and the panel shows such a value as inherited.
3. **A move to a different group** keeps the look of the node. A move then changes only the place, as today. A reset gives the defaults of the new group. We did not select a move that takes the new defaults at once.
4. **A new element** takes the defaults of its scope, because plain Graphviz does this too. We did not select a plain look, because the text then gets empty values.
5. **A statement stays at its place** in a whole print. We did not select the top of the scope with the last values. In 19 of the 113 files, a scope has two or more statements of one kind, and the top joins them. The place in the text keeps 254 of 255 statements, and the top keeps 218. The number of attributes is almost the same (8,249 and 8,225).
6. **No refusal before step 4.** The app and `gx` do not refuse an edit that removes the default statements. After step 2 the values stay correct. A refusal blocks each structure edit of a file with default statements, which is 113 of 481 files. Step 4 removes the loss.
7. **Step 5 waits** for item 6 of M.19, when the inspector shows the defaults. This is done (M.27).
