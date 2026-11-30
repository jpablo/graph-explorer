# String diagrams and typed process / dataflow diagrams

Scope: the formal notation of string diagrams, the software tools that draw them, the engineering node-editor notations that use typed ports, the layout of port-based diagrams (Graphviz, ELK, special algorithms), and how to draw typed functional code in this style. The research date is 2026-11-29. Repository dates come from the GitHub API on that date (fields `pushed_at`, `archived`, latest release).

## Formal notation: boxes, wires, composition, direction, and special boxes (Selinger and others)

### Takeaway
In a string diagram, a box is a morphism (a process or function), a wire is an object (a type), sequential composition connects the outputs of one box to the inputs of the next, and the tensor puts diagrams side by side. The unit type is "no wire". For a symmetric monoidal category, two diagrams are equal when they are isomorphic as graphs, so a graph layout engine can draw them correctly. Selinger and Piedeleu-Zanasi draw the flow left to right. DisCoPy draws top to bottom. Copy and discard are small dots. Feedback is a loop from an output back to an input.

### Cited Findings

Core elements (Selinger, "A survey of graphical languages for monoidal categories", arXiv:0908.3347, 2009; in Springer Lecture Notes in Physics 813, 2011):
- The survey is "a reference guide to various notions of monoidal categories" and their graphical languages. It treats topology informally and omits most proofs. — [arXiv abstract](https://arxiv.org/abs/0908.3347)
- Selinger draws wires with a left-to-right arrow. He marks boxes in the upper-left corner. The mark becomes important later, for rotated boxes and adjoints (Remark 2.2). — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- A composite `fn ∘ … ∘ f1` is a row of boxes `f1 f2 … fn` from left to right (proof of Theorem 2.1). — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- The graphical language of monoidal categories (Table 2 and the paragraph "Graphical language"): "A tensor product of objects is represented by writing the corresponding wires in parallel. The unit object is represented by zero wires. A morphism variable f : A1 ⊗ … ⊗ An → B1 ⊗ … ⊗ Bm is represented as a box with n input wires and m output wires. A tensor product of morphisms is represented by stacking the corresponding diagrams." — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Selinger writes tensor products "in the bottom-to-top order": with left-to-right flow, the first factor A1 is the lowest wire. — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- The identity is a plain wire. Isomorphism of diagrams means "the boxes and wires of the first are in bijective correspondence with the boxes and wires of the second, preserving the connections between boxes and wires." — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Equality of diagrams depends on the structure:
  - Plain (planar) monoidal categories: equality up to planar isotopy (Theorem 3.1, Joyal and Street). Boxes and wires move in a rectangle without crossing each other and without detaching from the boundary. Caveat 3.2: the proof covers only "progressive" isotopies, "with all arrows oriented left-to-right". — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
  - Braided monoidal categories: equality up to isotopy in 3 dimensions (Theorem 3.7). Balanced: framed 3D isotopy (Theorem 3.9). — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
  - Symmetric monoidal categories: equality "up to isomorphism of diagrams", "without any reference to 2- or 3-dimensional structure" (Theorem 3.12). The symmetry (swap) is a wire crossing, and in the symmetric case over and under crossings are the same. — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Duals, cups, and caps (Section 4): in autonomous categories "some wires are allowed to run from right to left". An exact pairing of A and B is a unit η : I → B ⊗ A and a counit ε : A ⊗ B → I that satisfy two "adjunction triangles" (the zig-zag laws). B is the right dual A*. The cup and the cap are the drawings of η and ε. The adjoint mate f* of f : A → B "can be represented by a rotated box" (this is why the box needs the corner mark). — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Traces / feedback (Section 5): the right trace of f : A ⊗ X → B ⊗ X is "a loop from the output X to the input X". Parts of wires can run right to left, "but each wire must be oriented left-to-right near the endpoints". — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Dataflow versus control flow (Remark 6.7): traces in product categories model dataflow (fixed points). Traces in coproduct categories model control flow (iteration). "data flow diagrams have a notion of 'copying' data, whereas control flow diagrams have a dual notion of 'merging' control paths." The duality is due to Bainbridge. — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Cartesian (finite product) categories (Section 6.1): a cartesian category is a symmetric monoidal category with natural copy maps ΔA : A → A ⊗ A and erase maps ◇A : A → I. Both are drawn as a small dot (•) with one input wire, and two output wires (copy) or no output wire (erase). Projection π1 erases the second wire. Pairing ⟨f, g⟩ is a copy followed by f and g in parallel. Coherence holds "up to isomorphism of diagrams and the diagrammatic manipulations shown in Table 8" (commutative comonoid laws and naturality), not up to isotopy alone (Theorem 6.1). — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Coproduct categories use the dual "merge" maps (Section 6.2). Section 6.6 ("Cartesian center") covers categories that keep copy and erase but drop naturality (the basis of Markov / copy-delete categories). — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Dagger categories (Section 7): the adjoint f† : B → A is drawn as the mirror image of the box for f. "More generally, the adjoint of any diagram is its mirror image." — [Selinger PDF](https://arxiv.org/pdf/0908.3347)

Computer-science presentation (Piedeleu and Zanasi, "An introduction to string diagrams for computer scientists", arXiv:2305.08768, v3 2023-11-22):
- The paper treats string diagrams as a syntax with semantics, based on formal language theory, not on category theory first. — [arXiv abstract](https://arxiv.org/abs/2305.08768)
- Built-in operations are identity, symmetry, and "null" (the empty diagram). Terms combine "sequentially (left) or in parallel (right)". For sequential composition "the output of the leftmost term needs to match the input of the rightmost term", so the flow is left to right. For parallel composition the inputs (outputs) are the concatenation of the input (output) words. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- Dotted frames show the term structure. The drawing "sits in between terms and string diagrams": some equal terms look the same (interchange law), and the drawing does not distinguish ways to braid wires. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- Copy and discard: a cocommutative comonoid gives "a form of copying and discarding, which allows us to interpret the wires of our diagrams as variables". Example: the term `x, y, z ⊢ f(g(x), g(x), y)` becomes x copied into two g boxes, y passed to f, and z discarded. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- Frobenius monoids and spiders: by the "spider theorem", a connected diagram of a special commutative Frobenius monoid depends only on its numbers of left and right wires. This justifies one generalised vertex, the "spider", with any arity and co-arity. Two interacting Frobenius structures are often drawn as red and green dots (the ZX-calculus colors). In hypergraph categories the Frobenius structure is drawn as black nodes that act as junctions between hyperedges (boxes). — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- The paper covers traced, copy-delete, and hypergraph categories as separate sections (4.2.1, 4.2.4, 4.2.8), and it shows diagrams as open hypergraphs (cospans of hypergraphs) with a left and a right interface. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)

Functorial boxes, bubbles, effects, and higher-order functions:
- Melliès, "Functorial boxes in string diagrams", invited paper at Computer Science Logic 2006 (Szeged). It adds boxes that stand for a (monoidal) functor applied to a sub-diagram, like the exponential box of linear-logic proof nets. The author calls it a rediscovery of an idea by Cockett and Seely. — [Melliès PDF on nLab](https://Ncatlab.org/nlab/files/MelliesFunctorialBoxesInStringDiagrams.pdf); [n-Category Café post, 2008](https://classes.golem.ph.utexas.edu/category/2008/08/mellis_on_functorial_boxes.html)
- "Functorial String Diagrams for Reverse-Mode Automatic Differentiation" (arXiv:2107.13433, 2021) builds largely on Melliès' functorial-box syntax. — [arXiv PDF](https://arxiv.org/pdf/2107.13433)
- Effects: Román, "Promonads and String Diagrams for Effectful Categories" (ACT 2022, EPTCS 380; arXiv:2205.07664). Slogan (Theorem 2.14): "Premonoidal categories are Monoidal categories with a Runtime." Effectful boxes connect to one extra wire, the "runtime", that blocks the interchange of effectful morphisms and so fixes their order. The technique comes informally from Jeffrey. — [arXiv abstract](https://export.arxiv.org/abs/2205.07664); [Román notes page](https://mroman42.github.io/notes/pieces/Promonads-and-String-Diagrams-for-Effectful-Categories-Roman-2022)
- Monads: "The graphical theory of monads" (Cambridge Core, article ID S095679682500005X, 2025; the ID prefix suggests the Journal of Functional Programming, not verified) presents the formal theory of monads with string diagrams for 2-categories. — [Cambridge Core](https://www.cambridge.org/core/product/15AD68F2BC02195A7A2F16075BF0A44D)
- Marsden, "Category Theory Using String Diagrams" (arXiv:1401.7220, 2014) is a tutorial on string diagrams for functors and natural transformations. — [arXiv PDF](https://arxiv.org/pdf/1401.7220)
- Higher-order functions: Ghica and Zanasi, "String Diagrams for λ-calculi and Functional Computation" (arXiv:2305.18945, v3 2024-12-04). It derives a "hierarchical hypergraph syntax" from Cartesian closed categories and covers type inference, closure conversion, and automatic differentiation. — [arXiv abstract](https://arxiv.org/abs/2305.18945)
- Reader and Di Giorgio, "String Diagrams for Closed Symmetric Monoidal Categories" (arXiv:2512.06499, 2025-12-06). It adds "special bracket wires representing internal homs" and proves the calculus sound and complete. — [arXiv abstract](https://arxiv.org/abs/2512.06499). The paper mentions an older "bubble-and-clasp" notation, where higher-order structure is "a bubble enclosing a diagram". — [search result excerpt for arXiv:2512.06499](https://www.arxiv.org/pdf/2512.06499)
- Baez and Stay, "Physics, Topology, Logic and Computation: A Rosetta Stone" (arXiv:0903.0340) uses closed symmetric monoidal categories with an internal hom (⊸) and a currying isomorphism as a common language. Their slides show currying as `z = f(y)(x)`. — [arXiv PDF](https://arxiv.org/pdf/0903.0340v3); [Rosetta slides](https://math.ucr.edu/~mike/rosettaslides.pdf)

Direction conventions seen in sources:
- Left to right: Selinger ([PDF](https://arxiv.org/pdf/0908.3347)), Piedeleu-Zanasi ([PDF](https://arxiv.org/pdf/2305.08768)), Catlab `WiringDiagramLayouts` default `orientation = LeftToRight` ([source](https://github.com/AlgebraicJulia/Catlab.jl/blob/main/src/graphics/WiringDiagramLayouts.jl)), the Haskell arrows page ([haskell.org/arrows](https://www.haskell.org/arrows/)).
- Top to bottom: DisCoPy (domain at the top, codomain at y = 0) ([drawing.py](https://github.com/discopy/discopy/blob/main/discopy/drawing/drawing.py)); Catlab `to_graphviz` default `rankdir="TB"` ([Catlab docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)); Max/MSP (inlets on top, outlets at the bottom) ([Max docs](https://docs.cycling74.com/legacy/max8/vignettes/glossary_common_terms)).
- Catlab supports all four orientations: `@enum LayoutOrientation LeftToRight RightToLeft TopToBottom BottomToTop`. — [WiringDiagramLayouts.jl](https://github.com/AlgebraicJulia/Catlab.jl/blob/main/src/graphics/WiringDiagramLayouts.jl)

### Inferences
- Scala functions with tuples form a cartesian (symmetric monoidal) structure. Selinger's Theorem 3.12 and Theorem 6.1 mean that only the connectivity counts, plus the copy/erase laws. So a drawing from a general graph layout engine (Graphviz `dot`, ELK) is a correct string diagram if it keeps (a) the box-to-port connections and (b) a visible order or label for the ports of each box. Isotopy does not have to be kept.
- The port order on a box carries meaning (which argument is which). The engine can move boxes freely, but it must keep the port order, or each port must have a label.
- A notation for code can use four special nodes, each with one exact meaning:
  - copy: the program uses a value two or more times (a filled dot).
  - discard: the program does not use a value (a dot with no output).
  - merge: two control paths join, for example after `if` or `match`. Use a different marker, such as a white dot, after the coproduct duality of Selinger.
  - feedback: recursion or a fold (a back edge from an output to an input).
- Cups, caps, and spiders are necessary only for relations, quantum processes, or undirected "open systems" diagrams. Ordinary functional code does not need them.
- The "runtime wire" of Román gives an exact drawing rule for effects. Each effectful box (a Kleisli arrow `A => F[B]`) connects to one extra thin wire that goes through all effectful boxes in program order. Pure boxes do not connect to it.

### Gaps
- I did not verify Selinger's exact drawing of η and ε (cup orientation in each table). The text defines them, but the figures did not extract to text.
- I did not find a primary source for the frequent claim that physics and ZX-calculus texts draw bottom to top. Treat it as unverified.
- I did not read the full Reader-Di Giorgio paper, so I cannot describe the exact shape of its "bracket wires". I could not confirm that the clasp notation is from Baez-Stay.
- I did not find a source for "Markov category" drawing rules beyond Selinger's cartesian center section. The copy/discard drawing is the same as for cartesian categories.
- I did not read Hinze and Marsden's book "Introducing String Diagrams" (2023), so its conventions are not covered.

## Wiring diagrams, operads, hypergraph categories, and the "open systems" view

### Takeaway
Fong and Spivak use wiring diagrams in three ways: for monoidal preorders and co-design (directed), for signal flow graphs (props), and for circuits (hypergraph categories, cospans, and operads). In the operad view, a wiring diagram is an outer box with ports that contains inner boxes, and wires connect ports through junctions. Nesting of a diagram into a box of another diagram is operad composition. Catlab implements both directed and undirected wiring diagrams and draws them with Graphviz.

### Cited Findings
- Fong and Spivak, "Seven Sketches in Compositionality" (arXiv:1803.05316, v3 2018-10-12; Cambridge University Press 2019). — [arXiv abstract](https://arxiv.org/abs/1803.05316)
- The chapters that are relevant to this topic, from the table of contents: 2.2.2 "Introducing wiring diagrams" (monoidal preorders); Chapter 4 "Co-design: profunctors and monoidal categories" with 4.2.3 "Back to co-design diagrams" and 4.4.2 "A reflection on wiring diagrams"; Chapter 5 "Signal flow graphs: Props, presentations, & proofs" with 5.3.2 "The iconography of signal flow graphs" and 5.4.3 "Signal flow graphs: feedback and more"; Chapter 6 "Circuits: hypergraph categories and operads" with 6.2.5 "Cospans", 6.3.1 "Frobenius monoids", 6.3.2 "Wiring diagrams for hypergraph categories", 6.4.2 "Decorated cospans", 6.5.1 "Operads design wiring diagrams", 6.5.3 "The operad for hypergraph props". — [Seven Sketches PDF](https://arxiv.org/pdf/1803.05316)
- Piedeleu-Zanasi represent a string diagram as an open hypergraph: hyperedges are boxes, nodes are wires, and two discrete hypergraphs are the left and right interfaces. Sequential composition glues the right interface of one to the left interface of the next. Parallel composition stacks them. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- In hypergraph categories, "black nodes" (Frobenius spiders) wire hyperedges together. A network of black nodes is characterized by the spider theorem, so the drawing can use one junction dot per connected network. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- Chyp represents diagrams as cospans of "monogamous acyclic hypergraphs" ("Chyp" = "Cospans of HYPergraphs"). "only connectivity matters", so `a * b ; c * d` and `(a ; c) * (b ; d)` are the same object. — [Chyp README](https://github.com/akissinger/chyp)
- Cartographer (Sobociński, Wilson, Zanasi, CALCO 2019) bases its layout on the correspondence between string diagrams and cospans of hypergraphs, and its rewriting on convex double-pushout rewriting. — [Dagstuhl LIPIcs.CALCO.2019.20](https://drops.dagstuhl.de/entities/document/10.4230/LIPIcs.CALCO.2019.20)
- Catlab draws directed wiring diagrams with `dot` and undirected wiring diagrams with `neato` and `fdp`. Undirected boxes are circles. Junctions are small filled ellipses. With `implicit_junctions=true`, a junction with exactly two incident ports is hidden. The `@relation` macro gives boxes a `name` and junctions a `variable` attribute. — [Catlab Graphviz wiring diagrams docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)
- By default Catlab draws copies and merges as several wires from one port, "because that is how they are stored internally". `add_junctions!` turns them into junction nodes. — [Catlab docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)
- AlgebraicJulia also has `WiringDiagrams.jl` ("Wiring diagrams for the new Atlantis", last push 2026-01-13) and `AlgebraicPetri.jl` (last push 2025-08-27). — [GitHub WiringDiagrams.jl](https://github.com/AlgebraicJulia/WiringDiagrams.jl); [GitHub AlgebraicPetri.jl](https://github.com/AlgebraicJulia/AlgebraicPetri.jl)
- A TikZ library for wiring diagrams exists: `appliedcategorytheory/TikZWD` (last push 2019-02-19). — [GitHub TikZWD](https://github.com/appliedcategorytheory/TikZWD)

### Inferences
- The operad view matches Graph Explorer's model well. An outer box with ports is a DOT cluster / Mermaid subgraph with boundary port nodes. An inner box is a node. A wire is an arrow. A junction is a small point node. "Substitute a diagram into a box" is "expand a node into a group".
- For directed code diagrams, the team can keep Catlab's default: several arrows leave one output port, and there is no explicit copy node. An option can then turn these into explicit copy dots (Catlab's `add_junctions!`).
- Undirected wiring diagrams (relations, constraints, "open systems") need a different engine (`neato`/`fdp`), because they have no main direction. This is a separate notation from typed function diagrams.

### Gaps
- I did not read Spivak's "The operad of wiring diagrams" (arXiv:1305.0297) directly. Its definitions are not quoted here.
- I did not find a precise, current description of the diagrams that CatColab supports. The help page did not return content.

## Software tools that draw or edit string diagrams (status as of 2026-11-29)

### Takeaway
The active, maintained tools are DisCoPy (Python), Catlab.jl and CatColab (Julia / web), homotopy.io (Rust/WASM), PyZX and ZXLive (ZX-calculus), and sd-visualiser (Rust). Chyp is usable but has had few commits since 2024. Quantomatic is archived. Globular and TikZiT are stale. I found no Scala library for string diagrams. Most tools do their own layout (compositional or by optimization). Only Catlab and Conal Elliott's concat use Graphviz.

### Cited Findings

| Tool | What it draws | Input | Layout method | Status (2026-11-29) |
|---|---|---|---|---|
| DisCoPy | String diagrams for monoidal categories, quantum circuits, NLP | Python API | Compositional: `from_box`, `then`, `tensor`, `make_space`, `stretch`; top to bottom; matplotlib backend (TikZ also) | Active. Release 1.2.2 (2025-12-19), last push 2026-11-20, 446 stars |
| Catlab.jl | Directed and undirected wiring diagrams | Julia expressions, `@relation`, `@program` | Graphviz (`dot`, `neato`, `fdp`) via `to_graphviz`; TikZ and Compose.jl via `WiringDiagramLayouts` | Active. v0.17.7 (2026-11-24) |
| CatColab | Collaborative "formal, interoperable, conceptual modeling" in domain logics | Web app (catcolab.org, next.catcolab.org) | Not confirmed | Active. Created 2024-03-23, last push 2026-11-27; README says "under active development" |
| Chyp | Interactive theorem prover for symmetric monoidal categories | `.chyp` files: `gen f : 2 -> 1`, `let a = g * h ; h * f`, `rule`, `rewrite … by …` | Layout by convex optimization with cvxpy; PySide6 (Qt6) GUI | Usable. `pip install chyp`; last commit on default branch 2024-10-15; repo push 2026-05-25 |
| Quantomatic | Graph rewriting for monoidal theories (quantum) | — | — | Archived on GitHub; README: "no longer being actively maintained"; points to ZXLive and Chyp |
| ZXLive | Graphical tool for the ZX-calculus | GUI | — | Active. Created 2023-04-07, last push 2026-11-19 |
| PyZX | ZX-calculus circuit rewriting and optimization | Python | — | Active. v0.10.8 (2026-11-01) |
| homotopy.io (homotopy-rs) | Proof assistant for higher-dimensional (n-categorical) string diagrams | Web GUI | Linear-programming layout (Tataru and Vicary) | Active. Last push 2026-11-29. Old `homotopy-webclient` last push 2024-05-06 |
| Globular | Higher-category diagram proof assistant | Web GUI | — | Stale. `jamievicary/globular` last push 2018-08-22 |
| Cartographer | Editing and rewriting string diagrams in SMCs | GUI | Cospans of hypergraphs | Tool paper CALCO 2019; no repository found |
| wiggle.py | 3D string diagram renderer (Simon Burton, `huygens.wiggle`) | Python API (`Cell0`, `Cell1`, `Cell2`, `@`) | Linear programming with custom constraints | Status not confirmed |
| TikZiT | GUI editor for PGF/TikZ graphs, used for string diagrams | `.tikz` | Manual | Stale. Last release v2.1.6 (2020-08-19), last push 2024-04-17 |
| sd-visualiser | String diagrams for programs with semantics in closed monoidal categories (hierarchical hypergraphs) | `sd-lang` (based on Spartan), LLVM MLIR | Uses COIN-OR CBC (optimization) | Active. Last push 2026-11-29 |
| tangle (varkor) | Web string diagram editor | GUI | Manual | Last push 2025-04-22 |
| concat (Conal Elliott) | "Circuit graphs" from Haskell via compiling to categories | Haskell + GHC plugin | Graphviz `dot` must be installed | Stale. Last push 2024-02-28; graphics examples worked with GHC 8.0.2 / 8.2.2 |
| Statebox | Diagrams for Petri-net style processes | — | — | No `statebox/statebox` repo; org's `cql` last push 2023-04-14 |

Sources for the table:
- DisCoPy: [GitHub](https://github.com/discopy/discopy) ("The Python toolkit for computing with string diagrams"); layout from [drawing.py](https://github.com/discopy/discopy/blob/main/discopy/drawing/drawing.py). A `Drawing` is a `PlaneGraph` (a networkx graph plus `Point` coordinates) with designated `dom`, `cod`, `boxes`, `width`, `height`. `then` uses `make_space` "to align the output wires of `self` and the input wires of `other` while keeping them straight". `tensor` draws "two diagrams side by side". `dagger` is "the reflection of a drawing along the horizontal axis". The draw method sets an `asymmetry` of 0.125 when a box is a conjugate, transpose, or dagger. A plain identity has height 0.5 and a box has height 1. — [drawing.py](https://github.com/discopy/discopy/blob/main/discopy/drawing/drawing.py)
- Catlab: [GitHub](https://github.com/AlgebraicJulia/Catlab.jl); graphics modules `Graphviz.jl`, `GraphvizWiringDiagrams.jl`, `GraphvizCategories.jl`, `TikZWiringDiagrams.jl`, `ComposeWiringDiagrams.jl`, `WiringDiagramLayouts.jl` — [src/graphics](https://github.com/AlgebraicJulia/Catlab.jl/tree/main/src/graphics). `WiringDiagramLayouts` is "Backend-agnostic layout of wiring diagrams via morphism expressions"; the first step converts the wiring diagram to a symbolic expression. Options include `default_box_shape = :rectangle`, `outer_ports_layout = :isotonic`, `anchor_wires = [:id,:braid]`, `base_box_size = 2`, `sequence_pad = 2`, `parallel_pad = 1`, `junction_size = 0.25`. — [WiringDiagramLayouts.jl](https://github.com/AlgebraicJulia/Catlab.jl/blob/main/src/graphics/WiringDiagramLayouts.jl)
- CatColab: [GitHub README](https://github.com/ToposInstitute/CatColab)
- Chyp: [GitHub README](https://github.com/akissinger/chyp)
- Quantomatic: [GitHub zxcalc/quantomatic](https://github.com/zxcalc/quantomatic) (README and archived flag)
- ZXLive: [GitHub](https://github.com/zxcalc/zxlive); PyZX: [GitHub](https://github.com/zxcalc/pyzx)
- homotopy.io: [GitHub homotopy-rs](https://github.com/homotopy-io/homotopy-rs); layout paper: Tataru and Vicary, "A layout algorithm for higher-dimensional string diagrams" (arXiv:2305.06938), which treats layout as an optimization problem and compares with wiggle.py ("Both use linear programming to compute the layout") — [arXiv](https://arxiv.org/abs/2305.06938); [Tataru SYCO 10 slides](https://www.cl.cam.ac.uk/events/syco/10/slides/tataru.pdf)
- wiggle.py: [Burton SYCO 11 slides](https://www.cl.cam.ac.uk/events/syco/11/slides/burton.pdf); [Tataru-Vicary HTML](https://arxiv.org/html/2305.06938v2)
- Globular: [GitHub jamievicary/globular](https://github.com/jamievicary/globular)
- Cartographer: [Dagstuhl](https://drops.dagstuhl.de/entities/document/10.4230/LIPIcs.CALCO.2019.20); [UCL PDF](https://discovery-pp.ucl.ac.uk/10081115/1/LIPIcs-CALCO-2019-20.pdf)
- TikZiT: [GitHub](https://github.com/tikzit/tikzit)
- sd-visualiser: [GitHub](https://github.com/sd-visualiser/sd-visualiser)
- tangle: [GitHub](https://github.com/varkor/tangle)
- concat: [GitHub](https://github.com/compiling-to-categories/concat)
- Statebox: [GitHub statebox/cql](https://github.com/statebox/cql)

Other libraries found on GitHub (search "string diagrams", 2026-11-29):
- Haskell: `celrm/stringdiagrams`, the code for "Rendering String Diagrams Recursively" (last push 2023-08-13) — [GitHub](https://github.com/celrm/stringdiagrams); the `diagrams` vector-graphics EDSL (last push 2025-04-18) — [GitHub](https://github.com/diagrams/diagrams); `tikzsd` (TikZ code generator, 2021) — [GitHub](https://github.com/anthonyywangmath/tikzsd); `Box-of-Strings` (GUI to prove equality of morphisms, last push 2026-11-10) — [GitHub](https://github.com/Voorn/Box-of-Strings); `gla-layout` (layout for Graphical Linear Algebra diagrams, 2018) — [GitHub](https://github.com/statusfailed/gla-layout).
- OCaml / LaTeX: `smimram/strid` (string diagram generator for LaTeX, last push 2026-05-28) — [GitHub](https://github.com/smimram/strid); `smimram/satex` (2026-07-22) — [GitHub](https://github.com/smimram/satex); `damien-pous/string-diagrams` (editor, 2026-07-28) — [GitHub](https://github.com/damien-pous/string-diagrams); `paolobrasolin/string-diagrams` (LaTeX package, 2026-11-26) — [GitHub](https://github.com/paolobrasolin/string-diagrams).
- Python: `yarrow-id/diagrams` ("string diagrams for the working programmer", 2023) — [GitHub](https://github.com/yarrow-id/diagrams); StringDale (LLM agent workflows as string diagrams, 2026-01-08) — [GitHub](https://github.com/DeanLight/stringdale). Wilson and Zanasi, "The Cost of Compositionality: A High-Performance Implementation of String Diagram Composition" (arXiv:2105.09257) — [arXiv](https://arxiv.org/pdf/2105.09257).
- Lean 4: `apellis/string-diagrams-lean` (last push 2026-11-28) — [GitHub](https://github.com/apellis/string-diagrams-lean).
- TypeScript: `epatters/wiring-diagram-canvas` ("Wiring diagrams in HTML canvas", 2024-07-15) — [GitHub](https://github.com/epatters/wiring-diagram-canvas).

### Inferences
- Catlab's `GraphvizWiringDiagrams` is the only maintained, documented example of a string-diagram tool that emits DOT. Graph Explorer can copy its DOT encoding (next section) directly.
- DisCoPy and Catlab's `WiringDiagramLayouts` lay out the diagram from its algebraic term (sequence and tensor). This gives straight wires and aligned layers, but it needs the term, not only the graph. Graph Explorer has a graph (DOT/Mermaid), so a graph engine (Graphviz `dot` or ELK layered) is the realistic path. A term-based layout is possible only when the diagram comes from code extraction.
- No Scala tool exists. A Scala 3 data model can follow Chyp / Cartographer: an open hypergraph (boxes = hyperedges with ordered input and output ports, wires = nodes, plus ordered boundary lists).

### Gaps
- A GitHub search for "string diagram scala" returned no repositories. I found no Scala or Scala.js library.
- I did not find Idris string-diagram libraries.
- I could not confirm the repository or the maintenance of Cartographer and wiggle.py.
- The archive date of Quantomatic is not in the API data. The last push was 2026-03-13 and the repository is archived now.
- I did not confirm how PyZX and ZXLive lay out diagrams.

## Engineering dataflow and node-editor notations with typed ports

### Takeaway
Node editors agree on a few rules: inputs on the left, outputs on the right (Unreal, ComfyUI, the Haskell arrows pictures), or inputs on top and outputs at the bottom (Max/MSP). Port and wire color encode the data type (Unreal, ComfyUI, LabVIEW, Enso). Wire style or thickness encodes the shape of the data (LabVIEW arrays are thicker, Max/MSP audio cords are striped). Many editors separate control flow from dataflow with a different pin and wire kind (Unreal exec pins). A port connects only to a port of a compatible type.

### Cited Findings
- Unreal Blueprints: "Pins on the left are input pins, while those on the right of the node are outputs." Execution pins control the flow of execution. Exec and data pins are "displayed as an outline when not wired, and solid when wired". "Exec wires are displayed as white arrows spanning from an output exec pin to an input exec pin." Data wires "are displayed as colored arrows". "The color of a data wire is dependent upon the type of data, just as the color of the data pins." — [Epic docs, Nodes](https://dev.epicgames.com/documentation/en-us/unreal-engine/nodes-in-unreal-engine)
- Unreal: data pins must match type to connect. A tooltip shows compatibility when the user drags a connection. — [Epic docs, Blueprint variables](https://dev.epicgames.com/documentation/en-us/unreal-engine/blueprint-variables-in-unreal-engine). A UE4-era forum thread lists dark red for Boolean, aqua green for Integer, yellow-green for Float (community source, possibly old). — [Unreal forum](https://forums.unrealengine.com/t/ue4-node-lines-colour-meanings/404255)
- ComfyUI: sockets are color coded, and a port connects only to a port of the same color. MODEL (diffusion model) lavender, CLIP yellow, VAE rose, LATENT pink, CONDITIONING orange, IMAGE (pixel image) blue, MASK green, number light green. The type identifiers are uppercase strings such as `MODEL`, `CLIP`, `VAE`, `LATENT`, `CONDITIONING`. — [ComfyUI docs, links](https://docs.comfy.org/essentials/core-concepts/links); [ComfyUI datatypes](https://docs.comfy.org/custom-nodes/backend/datatypes)
- LabVIEW: wires have "different colors, styles, and thicknesses depending on their data types". Arrays are thicker wires with the color and style of the element type, and more dimensions give a thicker wire. Clusters of numerics are brown. These details come from NI forum answers, not from the official manual page (the official page did not load). — [NI forum](https://forums.ni.com/t5/LabVIEW/I-need-some-documentation-of-wire-data-types/m-p/138217); [Oregon State LabVIEW notes](https://sites.science.oregonstate.edu/~mcintyre/COURSES/ph415/me295/modules/labview/datatypes/connect.html). For LabVIEW classes the user can change the wire colors and width. — [NI docs, class wire appearance](https://ni.com/docs/en-US/bundle/labview/page/changing-the-wire-appearance-of-a-labview-class-or-interface.html)
- Max/MSP: there are "three different types of patch cords" (Max, MSP audio, Jitter), each with a unique look. Audio signal cords are yellow and striped (yellow and black in the Max 5 MSP tutorial). An inlet is a "port" at the top of an object, and the user drags from an outlet at the bottom of one object to an inlet of another. Two signals into one inlet are summed. — [Max 8 patch cords](https://docs.cycling74.com/legacy/max8/vignettes/patch_cords); [Max 5 MSP tutorial ch. 4](https://docs.cycling74.com/legacy/max5/tutorials/msp-tut/mspchapter04.html); [Max glossary](https://docs.cycling74.com/legacy/max8/vignettes/glossary_common_terms)
- Blender geometry nodes: socket shape encodes "field or single value". Manuals 3.x–4.x: a circle needs a single value, a diamond is a field, a diamond with a dot is a field with the same value for every element. Blender 5.0 (blog post, 2025-08) changes the meanings: a vertical bar is the single-value shape, a diamond expects or gives a field, a circle means "different kinds of data depending on the inputs", and the diamond with a dot is no longer used. The 5.1 manual page still describes the circle as single value, so the manual and the announcement do not agree. — [code.blender.org "New Socket Shapes"](https://code.blender.org/2025/08/new-socket-shapes/); [Blender 5.1 manual, fields](https://docs.blender.org/manual/en/5.1/modeling/geometry_nodes/fields.html); [Blender 3.0 manual, fields](https://docs.blender.org/manual/en/3.0/modeling/geometry_nodes/fields.html)
- Enso: an Enso dev blog post reports that "ports and edges from ports are now coloured according to their type". Release 2025.2.1 makes type annotations visible in the graph editor. The textual language has a 1-1 correspondence with the visual language. — [Enso dev blog](https://medium.com/@enso_org/enso-dev-blog-friday-17th-july-702456f6f94); [Enso 2025.2.1-rc2 notes](https://newreleases.io/project/github/enso-org/enso/release/2025.2.1-rc2); [Julia Discourse](https://discourse.julialang.org/t/enso-language-and-ide/64522). The repository now describes the product as "Enso Analytics … a self-service data prep and analysis platform"; last push 2026-08-10, last nightly 2026-08-05. — [GitHub enso-org/enso](https://github.com/enso-org/enso)
- Haskell arrows (haskell.org page, maintainer Ross Paterson): "A computation takes inputs of some type and produces outputs of another type." `>>>` connects "the output of the first to the input of the second". `first` applies a computation to part of the input, "with the rest copied through to the output". The pictures read left to right. — [haskell.org/arrows](https://www.haskell.org/arrows/)
- Railway-oriented programming (Scott Wlaschin, talks in 2014): a two-track type (success / failure). `bind` (`>>=`) and Kleisli composition (`>=>`) connect monadic functions. `map` connects non-monadic functions. "tee" connects unit (side-effect) functions. `&&&` combines validations in parallel. — [fsharpforfunandprofit.com/rop](https://fsharpforfunandprofit.com/rop/)

### Inferences
- The shared vocabulary of these tools: (1) a node is a box with a title; (2) input ports are on one side and output ports are on the opposite side, in a fixed order; (3) a port has a type, shown by color and often by a label; (4) a wire takes the color of its type; (5) a different wire style shows a different kind of connection (control vs data, signal vs message, scalar vs array); (6) an unconnected port is drawn hollow, a connected port filled (Unreal).
- For Scala code, the team can map: type families to wire colors (a small fixed palette, with a legend), effect types (`IO`, `Future`, `Either`) to a wire style (for example dashed) or to the runtime wire, and collection types (`List[A]`, `Seq[A]`) to a thicker wire, after LabVIEW.
- The railway picture is a special case of a string diagram for `Either`: each "switch" box has one input and two outputs (success and failure), and the failure tracks merge. This maps to Selinger's coproduct "merge".

### Gaps
- I could not load the official LabVIEW manual table of wire colors per type, so the LabVIEW details come from forums.
- I could not load the Blender docs on socket colors per data type.
- Node-RED: the user guide page did not state the port rules (one input on the left, several outputs on the right). I have no verified source.
- Houdini, Apache Beam (Dataflow job graph), and the Spark UI DAG visualization were not researched in depth. I have no cited facts on them.
- The railway diagrams are on slides only. I did not verify their exact drawing rules.

## Layout of port-based diagrams: Graphviz, ELK, and special algorithms

### Takeaway
Graphviz can draw boxes with ordered typed ports by an HTML-like table label (`shape=none`, `margin=0`, cells with `PORT`), with edges written `node:port:compass`, and `rankdir=LR`. Catlab does exactly this. The main limit: `splines=ortho` does not handle ports, so port diagrams need the default splines or `polyline`. ELK layered (elkjs) is the stronger engine for port diagrams: it supports port sides and port order (`FIXED_SIDE`, `FIXED_ORDER`, `FIXED_POS`) with orthogonal routing and hierarchy. Special string-diagram layouts are either compositional (DisCoPy, Catlab, Rubio-Madrigal and Hedges) or optimization-based (Chyp, homotopy.io, wiggle.py, sd-visualiser).

### Cited Findings

Graphviz:
- Record shapes: label grammar `field ( '|' field )*`; `<port>` names a field; braces flip the direction; with `rankdir=LR` or `RL` "the top-level fields are displayed vertically". Records "have largely been superseded" by HTML-like labels; the docs suggest `shape=none` with `margin=0` and an HTML label. Non-trivial edges between adjacent same-rank record nodes can cause problems. — [Graphviz shapes](https://graphviz.org/doc/info/shapes.html)
- HTML-like labels: `TABLE`, `TR`, `TD`, `IMG`, `HR`, `VR`, `FONT`, `BR`, `B`, `I`, `U`, `O`, `SUB`, `SUP`, `S`. `PORT` is legal on `TABLE` and `TD` and "attaches a portname to the object". `BGCOLOR` (two colors with a colon give a gradient), `BORDER` (default 1), `CELLBORDER`, `CELLSPACING` and `CELLPADDING` (default 2), `SIDES` (any of L, T, R, B), `STYLE="ROUNDED"` or `"RADIAL"` on tables, `COLUMNS="*"` / `ROWS="*"` for rules. — [Graphviz shapes](https://graphviz.org/doc/info/shapes.html)
- Port positions: `portname(:compass_point)?` or `compass_point`, with compass values `n, ne, e, se, s, sw, w, nw, c, _`. `_` means "an appropriate side of the port adjacent to the exterior of the node". With a port name and no compass point, the default is `_`. `headport` and `tailport` take the same values, or the port is written inline (`node1:port1 -> node2:port5:nw`). A port named like a compass point (for example "w") hides the compass point. — [Graphviz portPos](https://graphviz.org/docs/attr-types/portPos/)
- `splines=ortho`: "Currently, the routing does not handle ports or, in dot, edge labels." `polyline`, `curved`, `line`, `spline`, and `none` are the other values. — [Graphviz splines](https://graphviz.org/docs/attrs/splines/)
- Catlab's DOT encoding for wiring diagrams: each box is a node with `shape="none"` and an HTML table label. Each port is a cell with `PORT="in1"`, `PORT="out1"`, and the box name is in its own bordered cell. Edges connect ports directly, for example `n0in1:s -> n1:in1:n` (top-to-bottom). Outer boundary ports are invisible nodes in `rank="source"` and `rank="sink"` subgraphs. Options: `orientation=LeftToRight` / `BottomToTop`, `outer_ports=false`, `box_labels`, `port_labels=false`, `junction_labels`, `labels=true, label_attr=:headlabel` (wire labels), `node_attrs`, `edge_attrs`, `cell_attrs` (for example `bgcolor => "lavender"`). A trace is drawn as a curved edge back to the box, labeled with the traced object. — [Catlab docs](https://algebraicjulia.github.io/Catlab.jl/stable/generated/graphics/graphviz_wiring_diagrams/)
- Conal Elliott's concat needs Graphviz `dot` on the path and lists "Circuit graphs" as a working application. — [GitHub concat](https://github.com/compiling-to-categories/concat)

ELK (Eclipse Layout Kernel) and elkjs:
- ELK Layered "Arranges as many edges as possible into one direction by placing nodes into subsequent layers". It supports orthogonal routing with arbitrary port constraints, which suits block diagrams such as actor-oriented models and circuit schematics. With the option on the top level, it lays out compound graphs with cross-hierarchy edges. — [ELK Layered reference](https://eclipse.dev/elk/reference/algorithms/org-eclipse-elk-layered.html)
- Relevant ELK Layered options and defaults: `portConstraints` (UNDEFINED), `portAlignment.default` (JUSTIFIED), `spacing.portPort` (10), `nodeLabels.placement`, `nodeLabels.padding` (5), `hierarchyHandling` (INHERIT), `layered.feedbackEdges` (false), `layered.layering.strategy` (NETWORK_SIMPLEX), `layered.nodePlacement.strategy` (BRANDES_KOEPF), `edgeRouting` (ORTHOGONAL). — [ELK Layered reference](https://eclipse.dev/elk/reference/algorithms/org-eclipse-elk-layered.html)
- `PortConstraints` values: UNDEFINED "Undefined constraints"; FREE "All ports are free"; FIXED_SIDE "The side is fixed for each port"; FIXED_ORDER "The side is fixed for each port, and the order of ports is fixed for each side"; FIXED_RATIO (side, order, and relative position fixed); FIXED_POS "The exact position is fixed for each port". The option applies to nodes. Related options: Port Side (`org.eclipse.elk.port.side`) and Port Index. — [PortConstraints.java](https://github.com/eclipse-elk/elk/blob/master/plugins/org.eclipse.elk.core/src/org/eclipse/elk/core/options/PortConstraints.java); [ELK option page](https://eclipse.dev/elk/reference/options/org-eclipse-elk-portConstraints.html)
- ELK JSON: "Nodes can have an arbitrary number of ports." A port has `id`, position, size, optional `labels`, and `layoutOptions`. Extended edges use `sources` and `targets` with "node and / or port identifiers". A node can contain `children` and `edges`; "Any edge may be defined under any node, regardless of its end points". The example option is `"elk.direction": "RIGHT"`. — [ELK JSON format](https://eclipse.dev/elk/documentation/tooldevelopers/graphdatastructure/jsonformat.html)
- elkjs: `new ELK()`, `elk.layout(graph)` returns a Promise; option keys start with `elk.`; Web Workers are supported (`workerUrl` to `elk-worker.js`). — [GitHub elkjs](https://github.com/kieler/elkjs). Latest release 0.12.2 (2026-11-25); last push 2026-11-25; 2,921 stars. — [GitHub API, kieler/elkjs](https://github.com/kieler/elkjs)

Special layout algorithms for string diagrams:
- Rubio-Madrigal and Hedges, "Rendering string diagrams recursively" (arXiv:2404.02679, 2024-04-03): compute the layout by a fold over the algebraic term (sequential and parallel composition), in contrast with "non-compositional approaches that use graph layout techniques". They store diagrams in binary space-partition trees, and the outline of a diagram is a right trapezoid, not a rectangle. Implementation in Haskell with the Diagrams library. — [arXiv](https://arxiv.org/abs/2404.02679v1)
- Tataru and Vicary (arXiv:2305.06938): a layout algorithm for higher-dimensional string diagrams (homotopy.io), as an optimization problem solved by linear programming. — [arXiv](https://arxiv.org/abs/2305.06938)
- DisCoPy: compositional layout with `make_space` to keep wires straight at each composition. — [drawing.py](https://github.com/discopy/discopy/blob/main/discopy/drawing/drawing.py)
- Catlab `WiringDiagramLayouts`: converts the diagram to a morphism expression, then lays it out from the expression; `anchor_wires = [:id, :braid]`. — [WiringDiagramLayouts.jl](https://github.com/AlgebraicJulia/Catlab.jl/blob/main/src/graphics/WiringDiagramLayouts.jl)
- Chyp: cvxpy (convex optimization). — [Chyp README](https://github.com/akissinger/chyp). sd-visualiser depends on COIN-OR CBC (a MILP solver). — [sd-visualiser README](https://github.com/sd-visualiser/sd-visualiser)

### Inferences
- A DOT template for one typed function box in left-to-right flow, after Catlab's encoding (the template is my synthesis, not copied from a source):
  ```dot
  digraph G {
    rankdir=LR; node [shape=none margin=0]; edge [arrowhead=none];
    parse [label=<
      <TABLE BORDER="0" CELLBORDER="1" CELLSPACING="0">
        <TR><TD PORT="in0">String</TD><TD ROWSPAN="2" BGCOLOR="lightgrey">parse</TD><TD PORT="out0" ROWSPAN="2">Int</TD></TR>
        <TR><TD PORT="in1">Radix</TD></TR>
      </TABLE>>];
    a -> parse:in0:w; b -> parse:in1:w; parse:out0:e -> next:in0:w;
  }
  ```
  Use `:w` for input ports and `:e` for output ports in `LR`; use `:n` and `:s` in `TB` (as Catlab does).
- Do not use `splines=ortho` for port diagrams in Graphviz, because the docs say it ignores ports. Use the default splines or `splines=polyline`.
- Graphviz keeps port order inside a node because the HTML table fixes it. But `dot` can still put the boxes in an order that makes wires cross. ELK with `portConstraints=FIXED_ORDER` and `port.side=WEST/EAST` considers port order during crossing minimization. ELK is thus the better engine for this notation; Graphviz is acceptable for small diagrams.
- Graph Explorer already handles DOT clusters. A functorial box, a closure bubble, or an operad outer box maps to a cluster. ELK `hierarchyHandling=INCLUDE_CHILDREN` lays out wires that cross the boundary of such a box.
- Boundary inputs and outputs of the whole diagram can follow Catlab: invisible (or small) nodes in `rank=source` and `rank=sink` subgraphs, so that all inputs are at the left edge and all outputs at the right edge.

### Gaps
- I did not test whether Graphviz `dot` keeps the input order of the boundary nodes in a `rank=source` subgraph with `LR`. This needs a check with the real binary.
- I did not find the full list of values for `org.eclipse.elk.port.side` on the ELK page. The values WEST/EAST/NORTH/SOUTH come from general ELK knowledge, not from a page that I read.
- I found no study that compares Graphviz and ELK on string diagrams.

## Drawing typed functional code as string diagrams (signatures, currying, pipelines, monads, type parameters)

### Takeaway
There are exact sources for most constructs: a function `A × B → C` is a box with two input wires and one output wire; `f andThen g` is sequential composition; tuple building is copy + parallel boxes; unused arguments are discard dots; monadic code can use Román's runtime wire or Melliès' functorial boxes; curried and higher-order functions need closed structure (bubbles, bracket wires, or hierarchical hypergraphs). Type parameters have no agreed drawing in the sources that I read. Code-to-diagram precedents are Conal Elliott's concat (Haskell to Graphviz circuit graphs), sd-visualiser (sd-lang and MLIR to hierarchical string diagrams), and Catlab's `@program` / wiring diagrams.

### Cited Findings
- Box with n inputs and m outputs for `f : A1 ⊗ … ⊗ An → B1 ⊗ … ⊗ Bm`; composition is a row of boxes; tensor is stacking. — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Pairing `⟨f, g⟩ : C → A × B` is a copy of C followed by f and g in parallel; projections erase one wire. — [Selinger PDF](https://arxiv.org/pdf/0908.3347)
- Variables as wires: `x, y, z ⊢ f(g(x), g(x), y)` is drawn with a copy of x, two g boxes, and a discard of z. — [Piedeleu-Zanasi PDF](https://arxiv.org/pdf/2305.08768)
- Arrows: `>>>` connects output to input; `first` acts on part of the input and passes the rest through. — [haskell.org/arrows](https://www.haskell.org/arrows/)
- Effects: effectful morphisms connect to a runtime wire that fixes their order ("Premonoidal categories are Monoidal categories with a Runtime"). — [Román, arXiv:2205.07664](https://export.arxiv.org/abs/2205.07664)
- Functorial boxes depict a functor applied to a sub-diagram. — [Melliès PDF](https://Ncatlab.org/nlab/files/MelliesFunctorialBoxesInStringDiagrams.pdf)
- Higher-order: hierarchical hypergraphs for λ-calculi and Cartesian closed categories. — [Ghica-Zanasi, arXiv:2305.18945](https://arxiv.org/abs/2305.18945). Bracket wires for internal homs. — [Reader-Di Giorgio, arXiv:2512.06499](https://arxiv.org/abs/2512.06499). sd-visualiser draws "string diagrams encoded as hierarchical hypergraphs, representing terms in a closed monoidal category". — [sd-visualiser README](https://github.com/sd-visualiser/sd-visualiser)
- Currying in the Rosetta Stone: internal hom ⊸ and a currying isomorphism; `z = f(y)(x)` for `f : Y → Z^X`. — [Rosetta slides](https://math.ucr.edu/~mike/rosettaslides.pdf); [arXiv:0903.0340](https://arxiv.org/pdf/0903.0340v3)
- Railway-oriented programming: `bind`, `>=>` (Kleisli composition), `map`, "tee", and `&&&` connect functions into a two-track (success/failure) pipeline. — [fsharpforfunandprofit.com/rop](https://fsharpforfunandprofit.com/rop/)
- Code to diagrams: concat compiles Haskell to categories and produces "circuit graphs" with Graphviz. — [GitHub concat](https://github.com/compiling-to-categories/concat). sd-visualiser reads `sd-lang` and LLVM MLIR. — [sd-visualiser README](https://github.com/sd-visualiser/sd-visualiser). StringDale builds LLM agent workflows as string diagrams. — [GitHub stringdale](https://github.com/DeanLight/stringdale)
- Milewski's 2018 post "Free Monoids, Part II" uses string diagrams to prove monoid laws by sliding and straightening strings. — [bartoszmilewski.com](https://bartoszmilewski.com/2018/07/30/free-monoid-from-free-algebra-part-2/)

### Inferences
These drawing rules are my synthesis from the cited conventions. They are a proposal for the team, not a published standard.
- `def f(a: A, b: B): C` → a box `f` with input ports `a: A` and `b: B` (in parameter order, top to bottom) and one output port `C`. A tuple type `(A, B)` is two parallel wires, not one wire.
- `f andThen g` / `g compose f` → box f, then box g, with the wire of type B between them. A chain `x.pipe(f).pipe(g)` draws the same.
- A value that is used twice → a copy dot. A parameter that is not used → a discard dot. These dots are the only implicit nodes.
- A curried function `A => B => C`: a box for the outer function whose output wire has the type `B => C`, drawn as a function-typed wire (for example a double line). Application of a function-typed wire uses an `eval`/`apply` box with two inputs (the function and B). A lambda that captures variables is a bubble (a cluster) around its body. The captured wires enter the bubble, and the bubble's single output is the function-typed wire. This follows the closed-structure bubbles and Ghica-Zanasi hierarchical hypergraphs.
- A for-comprehension over a monad `F`: each generator `x <- fa` is a Kleisli box `A => F[B]`. Two readings fit the sources. (1) Runtime wire: draw plain `A` and `B` wires and thread one extra "effect" wire through each Kleisli box in order (Román). (2) Functorial box: draw the pure part inside a box labeled `F` (Melliès). Option (1) is simpler to lay out in Graphviz (one extra edge chain). Option (2) maps to a cluster.
- `Either`-based validation → the railway picture: a box with two output ports (success, failure), and the failure wires merge into a merge dot (the coproduct merge of Selinger).
- A function with type parameters, `def f[A](xs: List[A]): Option[A]` → draw the type variable in the wire labels (`List[A]`, `Option[A]`) and the type parameter list in the box header. The category theory reading is a natural transformation between functors `List ⇒ Option`, which 2-categorical string diagrams draw as a dot on functor wires (Marsden; "The graphical theory of monads"). That form is too abstract for a code diagram.
- `if`/`match` → control flow, which is the coproduct (merge) side of Selinger's duality, not the dataflow side. The team can keep branching out of the "typed function" kind or draw it with railway-style tracks.

### Gaps
- I found no published "string diagrams for Scala" notation and no "string diagrams for Haskell" library with a fixed visual style beyond the cited papers.
- I did not find a source that draws type parameters (polymorphism) in an engineering-style string diagram.
- I did not verify how concat's Graphviz output looks (node shapes, port encoding). The README only says that `dot` must be installed.
- I did not research profunctor optics diagrams.
