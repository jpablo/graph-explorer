# Graphviz `dot` → Scala Port — Plan & Conformance Tracker

> **STATUS: ✅ LAYOUT PIPELINE COMPLETE · ✅ SHAPE CATALOG COMPLETE · ✅ `dot`
> engine is pure-Scala (2026-07-12) · ✅ BYTE-EXACT 373/381
> (2026-12-01).** All milestones M0–M8 done. The viewer routes by layout
> engine: `dot`/unset → the pure-Scala port (the default and common case,
> byte-exact), and the **non-`dot` engines** (`neato`/`fdp`/`sfdp`/`twopi`/
> `circo`/`osage`/`patchwork`) → viz-js, which stays as a runtime dependency
> because those layout algorithms are **not ported**. Full exact-string
> gate vs `@viz-js/viz` 13.0.1 (dot_json + json0 + svg):
> **corpus 359/367 + shipped examples 14/14 = 373/381** (2026-12-01). The
> corpus diffs are 03-subgraph-cluster and 261–267, intentional
> deferrals (their goldens are gv's own default-mode cluster corruption;
> each file is gated byte-exact against its `newrank` twin, 03b and
> 261b–267b, in ClusterSpec instead). The `ExamplesByteExactSpec` deferred
> list is empty again: `layouts/manual-cellular-respiration` closed on
> 2026-12-01 (416, §7 entry "2026-12-01 (415–417)"). Five
> user-reported diagrams (165–169) landed 2026-07-16 and closed FIVE
> long-deferred subsystems: xlabels (`addXLabels`/`placeLabels`), flat-edge
> mincross (`flat_reorder`/`flat_breakcycles`/`left2right`), per-component
> mincross, dot1 RECURSIVE cluster ranking (`collapse_cluster`/
> `interclust1` slack + the ReMincross phase), plus HTML-in-record fields,
> HTML side ports through the unified channel, `dir`/arrow-type flags, and
> the UTF-8-byte width rule. (History: 91/96 at the M8 cutover → every
> "characterised precision floor" since fell to a real transcription bug —
> clip direction, int division, `arrow_gen` EPSILON — see the §7 log.)
> **Shape catalog closed:** 61/62 builtin node
> shapes are ported and byte-exact (`ShapeCatalogSpec`, 36 single-node probes) —
> the full `poly_init` periphery engine, `round_corners` (containers + all 20
> SBOL bio shapes), cylinder/star generators, M-variants, egg, and generic
> `polygon`+attrs. Only `epsf` (needs an external PostScript file) is out of
> scope. See §4.
>
> Living document. Every milestone and every feature row must be backed by an
> oracle test before its status flips to ✅. Do not mark anything "done" from
> code review alone — done means "the differential harness agrees with
> `@viz-js/viz` within tolerance."

## 0. Open work

The current worklist (kept in sync with the session task tracker; the
fails-when-fixed guards in `CorpusByteExactSpec` / `ExamplesByteExactSpec`
enforce the deferral halves of it):

- **Gallery layout chases** (graphviz.org/gallery sweep, 2026-07-16): all
  23 dot-engine gallery examples triaged, **14 fully byte-exact** — 8
  already passing, 171–174 (go-package, kennedyanc, neural-network, unix)
  closed by the color/labelloc batch, 175-world by `size=` canvas zoom +
  subgraph-endpoint SEQ-order edges, 176-switch by multicolor parallel
  edges + invis nodes + the nested-subgraphs wrap — plus crazy, byte-exact
  in both json formats while viz-js itself crashes rendering its svg.
  177-genetic-programming closed same-day (clustered GD_nlist model +
  cluster-label-width truncation + graph-label-before-clusters);
  178-git closed same-day (flat-edge minlen/weight ATTRS + ED_dist under
  flip + rgba paint splitting + html pencolor inheritance + nbsp text
  escapes + root-label fontsize/multi-line + subgraph label echo).
  179-lion-share closed same-day (the global ranking path now carries
  the edge `weight` ATTR into the NS — TB_balance's inweight==outweight
  gate reads it).
  180-psg closed same-day (the full HTML-4 named-entity table — &bull;
  measured as its UTF-8 bytes — plus the Mrecord ROUNDED outline path,
  record-only rects echo, the place_vnlabel post-pass, and svg_textspan
  fill semantics).
  182-pprof closed 2026-07-17 after a three-part instrumented-gv chase:
  edge `weight` reaching the dot1 interior/root NS solves, rank1's
  per-CONNECTED-COMPONENT solving (`decompose` + comp loop — one solve
  over a disconnected graph leaves the non-spanning part at the
  init_rank floor), the clustered mincross seed covering ALL declared
  nodes (decompose(g,1) maps cluster members to their rankleader), the
  ReMincross `sawclust` reorder rule (mark_lowclusters stamps EVERY
  node with its lowest cluster OR the root, so a fixed node between two
  comparables blocks their exchange), and svg edge tooltip/href anchors
  (`a_{id}` graphics + `a_{id}-label` label wraps).
  183-profile closed 2026-07-17, instrumentation-free: the GLOBAL
  ranking path now solves per connected component like gv rank1 — a
  whole-graph solve on a disconnected input dies in feasible_tree and
  silently skips the pivot loop, shipping init_rank longest-path ranks
  (diagnosed by scoring both rank assignments against the raw edge
  list: ours suboptimal + no reversed edges ⇒ solver stopped early).
  184-sdh, 185-siblings, 186-linux-kernel closed 2026-07-17 — the
  GALLERY SWEEP IS COMPLETE: all 23 dot-engine gallery examples
  byte-exact except crazy's svg (byte-exact in both json formats;
  viz-js ITSELF crashes rendering that svg). sdh: leader-level acyclic
  (rank=same unions create leader cycles), flat-aware decompose
  (search_component walks flat_out/flat_in too), non-adjacent
  unlabeled flat aux edges, and vnode-permeable flat adjacency
  (checkFlatAdjacent). siblings: the FULL gv font-metric LUT
  (Verdana + 7 more web fonts) + xml apostrophe/nbsp escapes + a
  capture.mjs fresh-instance retry around viz-js wasm self-corruption.
  linux-kernel: fixedsize=true for builtin polygons (bb replaced by
  user width/height), setlinewidth(N)/bold as RENDER-time penwidth
  (geometry keeps the attr-only channel), flat_mval + the reorder
  hasfixed gate (chain-isolated spacer nodes seat next to their flat
  neighbour), splines=false EDGETYPE_LINE routing (makeLineEdge
  direct >1-rank lines + routed-polyline straightening), and href
  anchor escaping with gv's flags-{0} set (no dash escapes).
- Current gate (2026-07-17, after 165–186):
  **corpus 158/159 + examples 8/8 = 166/167 byte-exact** in all three
  formats (corpus rendered through the sidecar-aware `corpusGraph` path,
  examples through the public `renderFormats` facade).
- **03-subgraph-cluster** — the single diff, a permanent INTENTIONAL
  corpus deferral (its goldens are gv's own default-mode cluster
  corruption; gated byte-exact vs the 03b `newrank` oracle in
  `ClusterSpec`), fails-when-fixed guarded. The dot1 cluster-ranking port
  (169) made the exception EXPLICIT in code: a rank set spanning cluster
  boundaries keeps the correct global (newrank) semantics
  (`Rank.rankedImpl` dispatch). 261–267 (2026-11-09) are seven more
  deferrals of this kind, each with its own newrank twin
  (`OracleHarness.newrankTwins`). The rule is now wider: a rank set with
  a member in a cluster that is not an ancestor of the set. See the §7
  entry "261–269".
- **191-scala-type-graph** — NEW corpus probe (2026-07-26), the one OPEN
  (non-intentional) corpus deferral. A user diagram: 10 clusters, HTML-table
  nodes with ports, `rankdir=LR`, and — the part nothing else in the corpus
  covers — every cluster setting its own `fontsize=11`, `labeljust=l`,
  `style="filled,rounded"` through a `graph [...]` statement
  (162-cluster-style only covers plain `filled` + `labeljust=c` at the
  default fontsize). It arrived diverging in four ways, all rooted in the
  cluster label; **the whole cluster-label subsystem is CLOSED (2026-07-27)**,
  five transcriptions deep:
  1. **label metrics** — `Cluster` measured every cluster label with the 14pt
     Times DEFAULTS instead of the cluster's own `fontsize`/`fontname`
     (they already inherit correctly onto `RSubgraph.attrs`). That alone made
     each box 21.2pt short: a one-line 11pt label's
     `fontsize*LINESPACING + 2*GAP` = 13.2 + 8.
  2. **`GD_border` under flip** (input.c:868) — a flipped root stores the
     PADded label box on the RIGHT/LEFT border **with x and y swapped**
     ("when rotated, the labels will be restored to TOP or BOTTOM"). The port
     only modelled the TOP border, so `contain_nodes`/`contain_subclust`
     reserved nothing: under flip that side border IS the label space, since
     `clust_ht` deliberately skips the rank-axis band (`if (!GD_flip)`).
  3. **`adjustRanks`/`adjustSimple`** (position.c:628, run from set_ycoords
     only when `lbl && GD_flip`) — the rotated label's WIDTH has to fit
     between the cluster's top and bottom ranks; the shortfall is split
     bottom/top and pushes the surrounding ranks along. Was entirely missing;
     it is what fixes the rank-axis span of the label-wider-than-content
     clusters (adapters_contracts 74 -> 144.4pt).
  4. **`place_flip_graph_label`** (postproc.c:698) — `lp` is computed in
     CANONICAL coords before the rotation, and `labeljust` moves the label
     along canonical **y** under flip. The port derived `lp` from the already
     rotated bb and ignored `labeljust` entirely.
  5. **svg emission** — `round_corners`' ROUNDED bezier path for
     `style=…,rounded` clusters (`RoundCorners.rounded`, now shared with the
     rounded node box, whose old inline copy also had the corner radius
     clamped to `min(rx,ry)` instead of gv's *third of the shortest side*),
     cluster paint through `fillPaint`/colxlate (hex lowercased) rather than
     the raw attr, and the label in the cluster's own font-size/fontcolor.

  All ten clusters now match the golden on `lwidth`/`lheight`, on the label's
  offset inside their own box, and on their rank-axis span; the rounded path
  is congruent for the eight whose box size already matches. Pinned by three
  position-independent tests in `ClusterSpec` (the corpus gate can't, while
  the file is deferred).

  **RANKING closed 2026-07-27, and it was an `acyclic` seed-order bug.** 2 of
  32 nodes (`RuntimeContext`, `FieldSpecType`) had been landing one rank off
  because the dot1 cluster-interior `acyclic` seeded its DFS in DECLARATION
  order. gv's `dot1_rank` is `class1 → minmax_edges → **decompose** →
  acyclic`, so the seeds walk GD_nlist *after* decompose has reordered it into
  per-component DFS order. Which back edge of a cycle gets reversed depends
  entirely on that: 191's `SignatureLayoutType -> FieldSpecType ->
  SignatureLayoutCompanion` triangle is entered at FieldSpecType under
  declaration order (reversing the three SLT→FST edges) but at the
  *Companion* under decompose order (reversing FST→SLC, which is gv's
  choice). The GLOBAL ranking path already seeded from its decompose order —
  only this level had been left behind. All 32 nodes now match gv's ranks,
  pinned by a partition test in `RankSpec` (position-independent: it groups
  nodes by the golden's rank-axis x).

  That chase also turned up a second bug, in mincross: `expand_cluster`'s
  `build_ranks(subg, 0)` was applying the per-rank FLIP REVERSAL to cluster
  interiors. `build_ranks` guards it on `GD_flip(g)` = `GD_rankdir(g) & 1`,
  and `graph_init` (input.c:586, the only place rankdir is parsed) runs on the
  ROOT alone — so a cluster subgraph's rankdir is always 0 and only the root's
  build_ranks reverses. Removing it made two of the four cluster blocks on
  191's 12-node rank match gv's interior order exactly.

  **MINCROSS chased 2026-07-27 with an instrumented gv build (§2.5).** Probes
  in `dot_mincross`/`mincross`/`class2` dumped gv's per-rank order and its
  crossing trajectory; ours was dumped through temporary hooks in `Order` and
  diffed phase by phase. Four findings, all landed:
  1. **The collapsed adjacency was built in the wrong order.** gv creates an
     inter-cluster chain while processing the ORIGINAL edge (`interclrep` →
     `make_chain`), so the first virtual edge is appended to the leader's
     `ND_out` right then. The port instead walked the finished class2 chains
     node-by-node, ordering a leader's adjacency by whichever member owns each
     chain's first segment — and since `interclrep` SWAPS a backward edge so
     the chain always runs low-rank → high-rank, that member is often the
     *head*'s cluster. In 191 `RuntimeContext→PredictType` is chain #1 but
     hangs off `PredictType` (declared 11th), so it sank below three later
     chains. Cost: exactly ONE crossing in the initial order (5041 vs gv's
     5040) — enough to steer the whole search elsewhere. Fixed by threading
     the class2 emission-ordered segment list into `orderClustered`.
     **`build_ranks(0)` now reproduces gv's order and count exactly.**
  2. **`reorder` was missing gv's `###` sawclust rule** (mincross.c:1487):
     once an UNSEATED (`mval < 0`) node carrying `ND_clust` is passed, every
     later clustered node is skipped outright. In the collapsed pass `ND_clust`
     is set exactly on the skeleton leaders (`build_skeleton`), so `columnOf`
     is the predicate; with no clusters the rule is inert. **With 1+2 the
     collapsed pass now matches gv step for step and converges on the same
     best_cross = 6** (verified against gv's `-v` trajectory).
  3. The cluster-interior `reorder` was missing the same rule (there EVERY
     slice member is clustered, so reorder can only ever compare an adjacent
     seated pair). Correct per source; no observable change on 191.
  4. The cluster-interior and ReMincross drivers were counting crossings
     UNWEIGHTED and port-blind, while gv's `ncross` is `ED_xpenalty`-weighted
     and carries the `local_cross` port term. Now threaded through.

  **LAZY CLUSTER EXPANSION landed 2026-07-27** — the structural gap above is
  closed. `merge2` now leaves every cluster collapsed to its rankleaders and
  `orderClustered` loops expand-then-refine one cluster at a time, exactly like
  `dot_mincross`'s `mincross_clust` loop, so while cluster 0 is refined the
  other nine are still single nodes. The post-collapse pipeline works in the
  `CNode` domain (`Nd(layout node)` | `Sk(cluster, rank)`) over a LIVE
  adjacency re-derived after each expansion: an unexpanded cluster contributes
  its CL_CROSS skeleton chain and swallows its own intra-cluster segments,
  while every edge touching it lands on the rankleader — a direct model of
  `map_interclust_node` (cluster.c:18), which is also exactly what
  `interclexp`/`make_interclust_chain` achieve by rewiring chain ENDPOINTS and
  leaving the intermediate vnodes alone. **Verified: 191's first cluster refine
  now starts at 52 crossings — gv's number to the unit (it was 237).**

  Three more transcription gaps fell out of the same chase, all in the
  cluster-interior driver:
  - `mincross_step`'s sweep bounds (mincross.c:1252): the down pass starts one
    rank INSIDE only when the cluster's minrank IS the root's — otherwise
    `first--` puts it on the cluster's own top rank (there is a rank above to
    take medians from). Symmetrically for the up pass. We started one rank in
    unconditionally, leaving both boundary ranks unordered.
  - `transpose_step` gates `out_cross` on `GD_rank(g)[r+1].n > 0`, and for a
    cluster that array is its own slice — zero past its maxrank, so its bottom
    rank contributes `in_cross` only.
  - `medians` must key on gv's `VAL = MC_SCALE*ND_order + port.order`, not the
    raw order. Dropping the port term ties two edges into the same node that
    gv separates, so a rank of ported HTML nodes never reordered at all
    (191's `core_contracts` first step: 40 -> 33 crossings).

  A previous entry is also CORRECTED: the `###` sawclust rule does **not**
  apply inside a cluster's own mincross. `expand_cluster` runs `class2(subg)`
  → `mark_clusters(subg)`, whose first loop sets `ND_clust(n) = NULL` for every
  node of subg (re-marking only subg's own sub-clusters), so the rule is inert
  there until `mark_lowclusters` re-stamps everything just before ReMincross —
  where it does apply, and always did. Reverted.

  **THE INTERIOR mincross_step IS CLOSED (2026-07-27).** Two more bugs, both
  found by diffing per-rank `mval`/order dumps against an instrumented gv:
  - **`port.order` for an edge end with NO port spec is 0, not 128.**
    `MC_SCALE/2` is what `compassPort` (shapes.c:2863) assigns to a port that
    IS specified and resolves to the node centre — a different thing entirely.
    `SegPorts.default` used 128 for both, so every mid-chain segment sat half
    a rank-slot off gv in `VAL(node, port)` whenever it competed with a real
    HTML/record port. Symptom: our medians were EXACTLY +128 on the nodes
    whose median came from a port-less segment, and exactly right on the ones
    fed by ported segments. (gv only ever assigns `port.order` in
    `compassPort` and in `dot_sameports`, which runs after mincross.)
  - **The cluster-interior and ReMincross `in_cross`/`out_cross` were counting
    raw unweighted inversions**, where gv (mincross.c:620) multiplies the two
    edges' `ED_xpenalty` and breaks an equal-order tie on the endpoints'
    canonical port `p.x`. That made `transpose` swap pairs gv leaves alone.

  With those, **every crossing count matches gv exactly, end to end**: the
  collapsed pass (5040 → … → 6, step for step), and all ten cluster refines —
  52, 23, 77, 67, 67, 68, 68, 68, 68, 195 as the starting counts, with
  `core_contracts` running 52→26→26→26→26→23… and `programs_para`
  195→148→138→154→132… iteration for iteration. **5 of 6 ranks now have gv's
  exact within-rank order** (pinned in `ClusterSpec`).

  **The XCoord chase (2026-07-27) found the residue is still mincross, and
  cleared a false lead.** The golden's final y values looked like they came in
  two fractional families (`499.16` vs `2003.20`), which cannot come from one
  translation of integer coordinates. Instrumenting `set_xcoords` and the end
  of `gv_postprocess` settled it: gv's canonical x IS integral
  (`RuntimeContext` 390, `PredictType` 1952) and the offset IS uniform
  (`Offset.y = -51.1574`, giving 2003.1574 and 499.1574) — the two families
  were nothing but `%.5g` output formatting. The same dump showed a large
  group of our nodes already carries gv's canonical x EXACTLY; the rest track
  the one remaining order difference. So there is no separate XCoord bug to
  chase yet.

  One more mincross fix came out of it: the **ReMincross pass had its own copy
  of `medians`, still keyed on the raw order** instead of gv's
  `VAL = MC_SCALE*ND_order + port.order`. (That was the third and last copy —
  the root pass always had it; the cluster-interior one was fixed above.) Its
  trajectory went from wandering — 132, 149, 125, 129, 123, … converging to
  119, i.e. BETTER than gv's 124 and therefore differently constrained — to
  shadowing gv within a single crossing at every iteration:
  gv 132/132/131/130/130/138/124/124/124/128/125/124…
  vs ours 132/133/132/131/131/139/123/123/123/129/126/125…

  **MINCROSS IS CLOSED (2026-07-27).** The last two: the cluster-interior
  `transpose` was missing gv's `candidate` gating (a rank clears its own flag on
  entry and re-arms itself plus both neighbours on a swap — sweeping every rank
  every pass visits swaps in a different order, and this pass is all ties), and
  `medians` was missing its `flat_mval`/`hasfixed` tail. The clustered path had
  never been given the FLAT edge reps at all, so a node whose only neighbours
  share its rank — 191's PredictorView/PredictorState, `insz=0 outsz=0`,
  reachable only through flat edges to ProgramPredictorsGiven — got no median
  and simply stayed where it started. Note `flat_mval` reads a never-computed
  mval as gv's calloc ZERO, not -1: a cluster's own `medians` walks only its own
  slice, so a flat neighbour outside the cluster still carries that zero, and
  that is exactly where the `+1` comes from. **Every rank now carries gv's exact
  within-rank order** (gated in `ClusterSpec`).

  **XCoord is the only phase left.** Two fixes so far: `selfRightSpace` was
  deriving port sides from the COMPASS alone, so a named record/HTML port came
  out as side 0 and the predicate always said "on the right" (it also used the
  wrong bit values — geom.h is BOTTOM=1 RIGHT=2 TOP=4 LEFT=8); and `incr_width`
  halves `GD_nodesep` with C INTEGER division, which only shows up when nodesep
  is ODD (191 sets 0.35 ⇒ 25 ⇒ 12, not 12.5 — the 18pt default gives 9 either
  way, which is why 190 corpus files never caught it). Together: all 22
  real-to-real aux constraints match gv, canonical x is exact for 11 of 32 nodes
  (was 1), and 9 of 10 cluster boxes are exactly gv's size.

  **XCoord narrowed to `make_edge_pairs` (2026-07-27).** After the
  `selfRightSpace` and `incr_width` fixes, every constraint that touches a
  cluster's `ln`/`rn` matches gv — all 22 real-to-real LR-chain constraints and
  all 40 around `programs_para`. Probing `make_edge_pairs` itself (position.c:330,
  keyed by each segment's originating edge so both sides can be compared) leaves
  exactly three divergences, and the remaining 108pt is among them:

  1. **18 missing slack pairs — CLOSED (2026-07-27), same cause.** gv emitted
     182, we emitted 164, and the 18 were the FLAT-LABEL vnodes: `flat_node`
     gives each one two out-edges (`vn→tail`, `vn→head`), and 9 labels × 2 = 18.
     Now emitted, with gv's ports (`vn→tail`: `-lw(vn)` → `rw(flatTail)`;
     `vn→head`: `rw(vn)` → `lw(flatHead)`) and at the head of the walk, since
     `fast_node` PREPENDS so the last label created leads `GD_nlist`. All 18
     match gv's `make_edge_pairs` probe exactly — order, `m0`, `m1` and weight,
     including the parallel `ProgramPredictorsGiven→PredictorView` pair where
     the `merge_oneway` REP carries the summed weight 2 and the merged-away
     member only its own 1.
  2. **omega weights — HALF CLOSED.** gv does not multiply at pair time; the
     omega was folded into `ED_weight` by `virtual_weight` when `make_chain`
     built the segment, and `endpoint_class` reads `ND_weight_class`.
     That counter is **never reset**, so it ACCUMULATES across every `class2`
     call — the root's, then each cluster's own during `expand_cluster` — and
     `virtual_weight` reads it at CHAIN-CREATION time. So an INTRA-cluster
     edge, whose chain the cluster's own class2 builds, sees endpoints already
     bumped a second time: 191's `a` is 1 after the root pass (SINGLETON) and 2
     after core_data's (ORDINARY), and its chain is built in the latter, so gv
     weights that segment 1 where a one-shot degree gives 2. Modelled now
     (`weightClass(id, ci)` in XCoord) — `DynamicPrediction>a` and
     `PredictType>DynamicPredictType` match gv exactly as a result.
     CLOSED as well: the two that remained were INTER-cluster, and
     `interclexp` → `make_interclust_chain` → `map_path` REBUILDS such a
     chain's END segments at expand time with a bare `virtual_edge(...)` —
     cluster.c never calls `virtual_weight` (the symbol is absent from the
     file), so a replaced end keeps the raw `ED_weight`, omega 1, while the
     MIDDLE segments keep what make_chain gave them. That is exactly gv's
     `{1,4}` for `PredictType>ExampleType` against our `{1,2,4}`. All four
     probed edges now carry gv's exact weights.

  **Deduction worth acting on:** none of the omega work moved 191's
  coordinates, and it CANNOT — omega is the NS objective, while a cluster's
  extent is a FEASIBILITY question decided by minlens. So the outstanding
  108pt has to live in a minlen. (It did — but not in a minlen VALUE: the rank
  was missing seven nodes. See the flat-label entry below; leads 1 and 3 above
  were both symptoms of it, and 1 is now closed.)
  3. **HTML port x-offsets** — `m0 = ED_head_port(e).p.x - ED_tail_port(e).p.x`
     differs on several edges: `DynamicValueRecord>PredictType` t=136 vs our 164,
     `LanguageModelType>PredictType` t=70 vs 83,
     `DynamicValueRecord>SignatureLayoutCompanion` h=26 vs 30,
     `FieldSpecType>SignatureLayoutCompanion` t=4 vs 3. So `PortAnchor`'s
     canonical port `p.x` for HTML cell ports is off — the same subsystem whose
     `side` field was wrong in the `selfRightSpace` fix, so the two may share a
     cause.

  Reproduce with a `getenv`-guarded probe in `make_edge_pairs` printing
  `orig-tail>orig-head`, `m0+1`, `m1+1`, `ED_weight`, and the matching hook at
  `XCoord`'s `edges += NSEdge(sn.name, ...)`; diff the two as multisets.

  **The 108pt: FLAT-EDGE LABELS — CLOSED (2026-07-27).** The deduction above
  was right (it had to be a minlen) but pointed at the wrong subsystem: the
  minlens were fine, the rank was simply missing SEVEN NODES. Probing the LR
  chain directly (`make_LR_constraints`, printing each aux edge's `len`/`rw`/
  `lw`) showed gv emitting 131 constraints to our 122, with the deficit
  concentrated entirely on the widest rank — **exactly 108** — and every
  missing constraint touching a node of half-width `5.40`.

  `5.40` is `10.8/2`, half a 14pt label's height, and only one place in gv
  produces it: `flat.c:165`, `ND_lw(vn) = ND_rw(vn) = dimen.x/2` with `dimen`
  SWAPped under flip. That is `flat_node` — the branch of `flat_edges` we had
  never ported. A labelled FLAT (same-rank) edge is handled two ways:

    - **adjacent** — nothing between the endpoints: fold the label's width into
      the pair's separation (`ED_dist`). We had this.
    - **NON-adjacent** — splice a virtual node carrying the label into rank
      `rank(tail) - 1`, at the slot `flat_limits` picks, shifting everything
      right of it. It is a full participant in that rank's LR chain. We had
      nothing, so the rank came out 108pt narrow — and it was the widest rank,
      so the whole drawing did.

  Ported as `Order.flatLabelSlots` + `LayoutNode.FlatLabel` (sizes via
  `Coord.flatLabelDim`). Three things had to be gv's, not ours:

  1. **"Adjacent" is not `|i - j| == 1`.** `checkFlatAdjacent` scans the slots
     between the endpoints and stops only at a NORMAL node or a LABELLED
     virtual — plain chain vnodes are transparent.
  2. **`flat_limits`' four-bound scan** (hard/soft left/right, converging from
     both ends of the rank, with the `HRB - HLB <= 1` early break) transcribed
     literally, including its two voter cases: an already-placed flat label
     votes by where its own endpoints sit, a forward chain vnode by which side
     its heads are on.
  3. **`GD_nlist` order decides the ties.** `flat_edges` walks the node list,
     and each insertion shifts the bounds for the next — so the walk order is
     observable. At `dot_position` time that list is NOT the decompose order:
     `merge_ranks` PREPENDS (`fast_node`) every expanded cluster's nodes,
     walking ranks ascending and each rank left to right, so each block lands
     at the head REVERSED and the last cluster expanded ends up FIRST.
     `orderClustered` now returns that list alongside the order. With the
     decl-order approximation two of the nine labels landed a slot off; with
     the real nlist all nine match gv's `flat_node` probe exactly (same rank,
     same `place`, same sequence).

  **Result on 191:** graph bb is now **byte-exact** (`0,0,2329.1,2308.2`; was
  108pt short), node positions 21/32 exact (was 12), cluster boxes 8/10 exact
  (was 5). Whole suite 779/779, no regressions. Gated by two tests in
  `EdgeLabel2Spec` (the nine placements, and the bb).

  **What is left on 191.** Every remaining node difference is in the RENDERED
  Y only — i.e. still the canonical-x/within-rank axis; the rank axis is
  exact everywhere. Two clusters are offset as blocks (`core_data` by 207,
  `typed` by 214) and six nodes differ by 5–71. Since the total extent is now
  right, the constraint SET is likely complete and this is the NS objective or
  its tie-breaks.

  **The constraint set is now PROVEN complete (2026-07-27).** Dumped all of
  ours and all of gv's and diffed them as multisets: **182 == 182, identical**.
  Lead (1) closed with the flat labels. Lead (3) — the HTML port `p.x` — is
  closed too, and was already fixed earlier in the same session: `PortAnchor`
  measured HTML cell boxes with a hardcoded 14pt Times, and 191's tables
  declare 10pt Helvetica. `PredictType`'s ports now read `m_withLm = -69` and
  `m_apply = -135`, exactly gv's; the 164/83 figures above are stale.

  **And the build ORDER now matches too — all 182, exactly.** The order fixes
  the slack nodes' indices and so the aux NS's node order and its tie-breaks.
  Three things had to be right:

  - **The node walk is `GD_nlist`, not a reconstruction of it.**
    `Order.Result.nlist` now carries the real list, captured where it is built:
    the `merge_ranks` blocks (prepended, last-expanded first) followed by what
    `decompose(g, 1)` left — the COLLAPSED graph's DFS order, which
    `orderClustered` already computes as `cSeed`, minus the rankleaders
    `remove_rankleaders` deletes. `CNode.Nd` is exactly the non-rankleader part.
  - **`ND_out` is appended to across two passes for a clustered node.** The
    cluster's own `class2` builds its INTRA-cluster chains; only then does
    `interclexp` → `map_path` rebuild the INTER-cluster ones with a fresh
    `virtual_edge` that APPENDS. So inter trails intra — `ProgramType`'s three
    inter-cluster edges are gv's last, not its first.
  - **`interclexp` walks the rankleaders' out-edges before their in-edges.** So
    within the inter group, segments where the node is the edge's ORIGINAL TAIL
    precede those where it is the head — and "original" matters, because a
    segment that merely runs out of this node since `acyclic` reversed its edge
    is still an in-edge to `interclexp`. That is `PredictType`'s
    `RuntimeContext>PredictType`, which we emitted 2nd and gv emits 9th.

  Current 191 state: bb byte-exact, 22/32 node positions exact, 8/10 cluster
  boxes exact. Each order fix shrank the residuals without yet flipping a node
  to exact — `core_data` went 207 → 185 → 150, `typed` 214 → 192 → 157,
  `DynamicPredictType` 21 → 2 → 1.

  **191'S LAYOUT IS NOW BYTE-EXACT (2026-07-27).** `dot_json` — every node
  position, every cluster box, the graph bb — matches gv exactly.

  Two more constraints were missing, and counting per phase found them.
  Instrument `make_aux_edge` with a phase tag and gv reports 149 / 364 / 135
  for `make_LR_constraints` / `make_edge_pairs` / `pos_clusters`. Ours were
  131 / 364 / 134:

  - **`pos_clusters`, 1 missing.** `keepout_othernodes` scans left from a
    cluster's leftmost node for the first with a different `ND_clust`, and a
    flat-label vnode is made by `virtual_node` in `dot_position` — long after
    `mark_clusters` — so its `ND_clust` is NULL and it ALWAYS differs. Our
    `vnodeNotRelated` only knew about chain vnodes, so the scan walked past it.
  - **`make_LR_constraints`, 18 missing — the ones that mattered.**
    "constraints from labels of flat edges on previous rank" (position.c:308),
    guarded by `ND_alg(u)`, which only `flat_node` sets. Each label vnode
    pushes its edge's two endpoints APART around itself: left at least
    `m0 + rw(left) + lw(vn)` before it, right at least `m0 + rw(vn) + lw(right)`
    after, with `m0 = ED_minlen · GD_nodesep / 2` in C integer division and the
    flat edge's minlen DOUBLED by the edge-label rank doubling (2 · 25 / 2 = 25
    on 191). gv orders the vnode's two out-edges by their heads' `ND_order` so
    `e0` is the left one, and skips either edge that would close a cycle in the
    aux graph AS BUILT SO FAR (`canreach`, a plain DFS over `ND_out`). Nine
    labels × 2 = 18. On 191 `canreach` never fires, but it is ported anyway.

  Adding those 18 took 191 from 22/32 node positions to **32/32** and 8/10
  cluster boxes to **10/10** in one step. In hindsight the whole 191 x-chase
  was one subsystem: `flat_node` and everything downstream of it.

  **191 IS CLOSED — byte-exact in all three formats (2026-07-27).** The
  splines followed the layout, in three steps:

  1. **`make_flat_labeled_edge`** (dotsplines.c:1374). The label already has a
     node, so gv puts the label right on it (`ED_label(e)->pos = ND_coord(ln)`)
     and threads the edge UNDER it through a five-box channel: the tail end, a
     box up to the label box's lower-left, a box spanning the label's own band,
     a box down the far side, the head end. `ln` is reached by chasing
     `ED_to_virt`, which for a merged parallel flat edge lands on the REP — so
     both of 191's `ProgramPredictorsGiven→PredictorView` edges label the same
     vnode and share an `lp`, though each got its own slot.
  2. **Port-aware flat ends.** Eight of the nine have a port, so `makeFlatEnd`
     plus `beginpath`/`endpath`'s FLATEDGE branch had to be ported (sides 0,
     BOTTOM and LEFT occur), including its `makeregularend` tail, its clearing
     of the ORIGINAL port's `clip` flag, and the constrained tangent — which is
     set from the port BEFORE gv branches on edge type, so it applies here too.
     Two supporting fixes fell out: `lw0` did not recognise a `__fl` name (a
     flat label reported half-width 1.0 instead of 5.4), and `maximal_bbox`'s
     `ND_node_type(n) == NORMAL` test filed one as a real node, separating by
     nodesep/2 where gv uses Splinesep — 6.5pt on every neighbouring label
     vnode's `lp`.
  3. **`selfTop`** (splines.c:887), for the single self-loop left over.
     `makeSelfEdge` runs BEFORE beginpath, so it sees the RAW port side mask,
     not the single bit a regular edge resolves to: `SignatureLayoutType`'s
     head cell spans the node, giving LEFT|RIGHT = 10, which is gv's "handle
     L-R specially" case. Note the call site passes `sizey / 2` and `selfRight`
     halves it AGAIN per loop while `selfTop` takes it as the step directly —
     that factor of two was the last wrong number in the file.

  191 is out of `deferredCorpus`. The corpus gate is now **163/164**, the one
  remaining deferral being 03, which is intentional and always will be.

  **Rank GAPS crashed the layout (2026-07-28, 192-rank-gap-callgraph).** A user
  call graph failed outright with `key not found: 1`. `dot` ranks each connected
  component separately and offsets them, so 192's seven isolated nodes (a legend
  cluster plus two unreferenced tables) sit at rank 0 while its connected body
  starts at rank 8 — ranks 1..7 hold nothing at all, real or virtual.
  `allocate_ranks` (mincross.c) sizes `GD_rank` over the WHOLE minrank..maxrank
  span, so an empty rank still exists with `n == 0` and every mincross loop walks
  past it doing nothing. Ours built `rows` from the ranks that actually carry
  nodes, so the first `rows(r)` on a gap threw — and the whole render failed with
  a message naming nothing. Fixed by allocating the full span in
  `orderClustered`; `RankGapSpec` gates it, including a test that 192 still gaps,
  because a gate on a graph that stopped exercising the bug is worse than none.

  Worth noting for the next reader: several attempts at a SMALL stand-in (cluster
  plus isolated nodes, with and without edge labels) all ranked without a gap.
  Whether a graph gaps depends on how its edge-less clusters collapse during
  dot1's recursive cluster ranking, so the gate is 192 itself.

  **It was not packing — it was `scan_and_normalize` (2026-07-28).** The
  components were never being merged wrongly; one of them was simply in the wrong
  place. gv (ns.c:730) takes its minimum over the NORMAL nodes ONLY and then
  shifts EVERY node by it:

  ```c
  for (n = GD_nlist(G); n; n = ND_next(n))
      if (ND_node_type(n) == NORMAL) Minrank = MIN(Minrank, ND_rank(n));
  for (n = GD_nlist(G); n; n = ND_next(n)) ND_rank(n) -= Minrank;
  ```

  So an `interclust1` SLACKNODE that the solve placed above the real nodes ends
  up at a NEGATIVE rank instead of dragging them down — gv's root component for
  192 finishes `real min 0, slack min -8`. We minimised over every node, slack
  included, which pushed the connected body down by 8 while the isolated
  component stayed at 0. Both symptoms followed from that one line: the two
  components stopped sharing rank 0 (so the legend stacked below instead of
  beside), and ranks 1..7 became empty, which is what actually threw.

  Worth recording how it was found, because the first two hypotheses were wrong.
  The 51 `interclust1` constraints turned out to be byte-identical to gv's —
  same count, same `t_len`/`h_len`, zero diff — which ruled out the construction
  and pointed at the solve. Probing gv per COMPONENT (the first probe read only
  `GD_nlist`, which `decompose` has already split, and so reported one component
  as the whole graph) gave `real min 0, slack min -8` and named the mechanism.

  192 now has gv's ranks exactly — `run=0`, `_start=2`, `db_table=24`, span
  0..32 — every component starts at 0, and `dot_json` is down to ONE differing
  line (bb width 2987 vs 3005). A free side-effect: 191's rank numbering lost the
  constant +2 offset it carried against gv's probes all through that campaign.

  **The X chase: MERGED MULTI-EDGES (2026-07-28).** Mincross was already exact —
  all 19 of 192's ranks carry gv's within-rank order — so this was XCoord, and
  the per-phase `make_aux_edge` count matched too (771 / 1728 / 150). Diffing the
  constraint VALUES found two things, both about a class of parallel edges (192
  declares three of its edges twice):

  1. **`incr_width` runs once per MERGED edge, not once per chain.**
     `merge_chain` (class2.c:147) walks the rep's chain calling
     `incr_width(g, aghead(rep))` on every intermediate vnode, so a class of k
     parallel edges leaves each vnode `1 + k·(nodesep/2)` wide. gv gives 192's
     `start_worker_if_fits->worker_table` chain half-width **19** where one edge
     would give 10. A LABEL vnode widens the same way, `nodesep + (k-1)·incr`.
     Intra-cluster chains are exempt for the reason they are already 1 wide —
     `incr_width` reads `GD_nodesep(subg)`, which is 0. This closed the
     LR-constraint phase outright: **771 of 771 identical**.
  2. **The ω scales the REP's weight only.** `make_chain` sets a segment's
     weight to `virtual_weight(rep)` = `ω · weight(rep)`; `merge_chain` then does
     `ED_weight(rep) += ED_weight(member)` with the member's RAW weight. Scaling
     the SUM over-weights every member — gv gets `ω·1 + 1 = 5` where `ω·(1+1)`
     gives 8.

  192's `dot_json` is now **byte-exact**, its bb matches (3004.6x1962.3), and
  node positions are **49 of 59**, up from 40.

  **What was left was 26 of the 1728 `make_edge_pairs` weights, all on one
  chain** — and measuring it first was worth it. Hard-coding gv's 26 weights as a
  throwaway override moved 192 only from 49/59 exact node positions to 53/59, so
  the per-segment work was NOT the whole story and doing it blind would have
  touched `class2`/`interclrep`/`interclexp` — the code all 163 byte-exact files
  depend on — for a partial result. Dumping the WHOLE aux graph from both sides
  instead (gv probe on `create_aux_edges`, 1690 nodes / 2649 edges / the seeds,
  index-aligned) showed the two are identical **except** those 26 weights. That
  turned "what else is wrong?" into a closed question and made the transcription
  worth doing.

  **192 CLOSED 2026-07-28, byte-exact in `dot_json` + `json0` + `svg`.** Three
  more fixes after the aux dump, each a general rule the corpus had never
  exercised:

  1. **`merge_chain` runs once per PASS, not once per class** (`MergePassSpec`).
     The passes are the root's `class2` plus one `interclexp` per cluster holding
     exactly ONE endpoint (a cluster holding both makes the edge
     `agcontains`-internal and interclexp skips it). Each pass adds the members'
     raw weight to EVERY segment — and each cluster pass first REBUILDS the end
     segment on its side (`make_interclust_chain` → `map_path` → `virtual_edge`,
     which re-copies `ED_weight(orig)`), wiping every merge added so far. So one
     chain ends up with three different weights; gv's own `merge_chain` probe on
     192's twice-declared `start_worker_if_fits -> worker_table`:

     ```
     pass 1 (root, nodesep=18):  all 4                  -> all 5
     pass 2 (WorkerPool, ns=0):  tail RESET to 1, 5s    -> 2, 6
     pass 3 (external_worker):   head RESET to 1        -> 3, 7, 2
     ```

     Note `nodesep=0` on the cluster passes: the `incr_width` inside merge_chain
     reads `GD_nodesep(g)`, never initialised on a cluster subgraph. **Widths
     count one merge, weights count three.** With this the aux graph is
     identical, edge for edge, and all **59 of 59** node positions are gv's.

  2. **A dyna port resolves against the ADJACENT CHAIN NODE, not the far
     endpoint** (`PortSideSpec`). `dot_splines_` collects the chain's FIRST
     SEGMENT into `edges[]`, so `hackflag = |Δrank(edges[ind])| > 1` is false for
     an ordinary chained edge and `endpath(P, hackflag ? &fwdedgeb.out : e, …)`
     gets the LAST segment — gv's probe reports `tailtype=VIRTUAL` for every
     `endpath` into a table node, never the real tail. 27 of 192's edges reach
     `db_table`/`ws_table`/… from vnodes to the RIGHT of the node while their
     tails are far to the LEFT, so `closestSide` had been entering every one of
     them on the wrong side (2251.1 vs 1958.9 — opposite edges of the cell).

  3. **`poly_inside` clips to the penwidth-inflated OUTLINE** (`PenwidthOutlineSpec`).
     We hardcoded `penwidth = 1.0` in `Polygon.init` — invisible on a
     default-penwidth corpus, wrong on any other. 192's `penwidth=2.35` Mdiamond
     pulled EIGHTEEN splines ~2pt short in both directions. It is
     `late_double(n, N_penwidth, …)`, i.e. the ATTRIBUTE only — not `style=bold`
     / `setlinewidth(N)`, which `gvrender_set_style` applies at render time and
     which never reach the shape geometry.

  The last 0.27pt was the same merged class again: `beginpath`/`endpath`'s side
  branch clears `clip` by walking `ED_to_orig` and writing to the **rep's**
  original edge (splines.c:489/691). A merged member has no chain, so nothing
  cleared ITS port and `clip_and_install` still clips that copy against the port
  box. Sharing the rep's flag collapsed the two copies onto one endpoint.
- **Older gaps** (found 2026-11-09 by the probes of 204–222; no corpus case
  yet; the clean `3f78a5a5` has each of them). Item 1 (`rank=same` inside a
  cluster) is closed: see the §7 entry "207–222".
  2. ~~**An unlabelled flat edge with a port is not drawn**, when a node is
     between its two nodes.~~ CLOSED: see the §7 entry "449–458".
  3. ~~**A cluster label band counts two times in the second
     `set_ycoords`.**~~ CLOSED: see the §7 entry "270–275".
  4. ~~**A flat edge in a cluster can give a mirror order.**~~ CLOSED: see
     the §7 entry "245–260".
  5. ~~**Two flat edges between one pair are straight.**~~ CLOSED: see the
     §7 entry "223–244".
  6. ~~**The `rank` echo of a subgraph in `dot_json`/`json0`.**~~ CLOSED:
     see the §7 entry "261–269". The writer now prints the value that the
     subgraph got when it was made (`RSubgraph.attrs`), with no root
     fallback (265–267, 269). gv prints an unknown value too (268:
     `"rank": "foo"`).
  7. ~~**`crossClusterRankSet` misses some cases**~~ CLOSED: see the §7
     entry "261–269". The rule is now `foreignClusterRankSet`.

  The port of the flat groups (223–244) found five more gaps. Items 10–12
  have no corpus case yet:
  8. ~~**`splines=line`/`false` and a non-adjacent flat edge.**~~ CLOSED:
     see the §7 entry "280–288".
  9. ~~**The arch height with edge labels.**~~ CLOSED: see the §7 entry
     "280–288". One case stays open, because gv has no defined behaviour
     there: edge labels, a flat arch on rank 1, and no rank −1. Then gv
     reads `GD_rank(g)[-1]`, out of bounds. viz-js drops the edge ("lost
     x z edge") for `{rank=source; s} s -> t [label=L]; {rank=same; x -> y
     -> z; x -> z}`, and a variant of that graph crashes it ("memory access
     out of bounds"). The port uses rank r−1 there.
  10. **An adjacent pair with a record end.** `make_flat_adj_edges` routes
      nothing for the group and gives a warning. The port routes each edge
      alone.
  11. ~~**An adjacent pair with ports.**~~ CLOSED (408, 409):
      `Spline.makeFlatAdjPorts` lays out the auxiliary graph of
      `make_flat_adj_edges` with the port's own pipeline, does the
      reposition step, routes it, and copies the splines back. Thirteen
      more probes (labels, LR/RL/BT, a turned edge, HTML ports, line and
      polyline) are byte-exact in the three formats. Under `GD_flip` gv's
      spline goes from the head to the tail (`ESpline.swapped`). Two
      approximations stay: a new heavy edge gets only `weight=10000` (gv
      gives it the root edge defaults too), and the Offset of the auxiliary
      `translate_drawing` comes from the box without the splines (it
      cancels, but the last bit of a double can change). A non-adjacent
      group that mixes ported and unported edges follows `edgecmp` since
      452 (§7, "449–458").
  12. **A labelled member under an unlabelled rep.** When class2 merges a
      labelled non-adjacent flat edge into an unlabelled one,
      `make_flat_labeled_edge` follows `ED_to_virt` to the rep, finds no
      label node, and puts the label at the tail node. The port does not
      copy this.

  The flat machinery of the clustered mincross (245–260) left these open.
  No corpus case shows any of them:
  13. **The root flat matrix between components.** gv does not clear
      `GD_rank(g)[r].flat` between the components of the root pass. A later
      component can read the matrix of an earlier one, with the ND_low values
      of the ranking step. The port gives each component its own matrix.
      Three probes, and a variant with one shared matrix, agree with gv.
  14. **The direction of a flat edge after `acyclic`.** The port makes the
      flat edges from the edge direction after the ranking step. gv's
      `flat_edge` uses the original direction. The two can differ when the
      ranking step reverses a flat edge. This is not checked.
  15. **An approximation in the cluster passes.** A node in a cluster that
      is not expanded yet reads its order as 0 (`flatMvalOf`). The other
      half of this item is closed (417): a node outside the current pass
      now keeps the median value of the last pass that covered it.
  16. **The `ordering` attribute.** `ordered_edges` is not ported. The port
      does not read `ordering` at all.

  The rank-set probes (261–269) found two gaps in the newrank path
  (`rankedGlobal`). No corpus case has them:
  17. ~~**A `rank` on the root under `newrank`.**~~ CLOSED (525): `NewRank`
      makes the root a set, as `compile_samerank` does.
  18. ~~**Root-level min and max sets under `newrank`.**~~ CLOSED (520, 526).
      This item said that dot2 records such a set only when it is in a
      cluster. That was wrong: `is_a_cluster` (utils.c:692) is true for the
      root, thus dot2 records it for the root. See the §7 entry "520–535".

  The probes of 280–288 found three more gaps. No corpus case has them yet,
  and a probe shows each of them:
  19. **A labelled non-adjacent flat edge in line mode.** With
      `splines=line`/`false`, `make_flat_labeled_edge` (dotsplines.c:1395)
      makes a 7-point line from the tail through the label point to the
      head. The port routes the label channel as a spline. Example:
      `splines=line; t -> a [label=X]; {rank=same; a -> m -> b; a -> b
      [label=Y]; a -> b}`.
  20. ~~**A `splines=polyline` arch.**~~ CLOSED (458): `Spline.routeFlat`
      gives the shortest path itself in polyline mode. See the §7 entry
      "449–458".
  21. ~~**A self-loop label.**~~ CLOSED: `Rank.hasEdgeLabel` now counts
      self-loops, and the two heights are 109. The old text: In gv, a self-loop label also sets
      `GD_has_labels & EDGE_LABEL`, so gv doubles the ranks and halves
      ranksep. `Rank.hasEdgeLabel` does not count self-loops. For
      `a -> a [label=L]; a -> b`, the bb height is 109 in gv and 108 in the
      port.
  The work on the end labels (2026-11-23, 295–305) found three more gaps:
  22. ~~**HTML entities in a plain label.**~~ CLOSED: see the §7 entry
      "306–311". Some code points stay open: gv writes 0x7F, 0x7FF and each
      value above 0xFFFF (`&#65536;`) as bytes that are not correct UTF-8.
      The port writes the correct character. viz-js shows U+FFFD there.
  23. ~~**A 2-cycle with a third path.**~~ CLOSED (420, 421): class2
      merges the back edge of an unlabelled 2-cycle into the chain of its
      opposite edge. See the §7 entry "2026-12-01 (420–425)".
  24. **The user's UML diagram** (23 KB: clusters, HTML nodes, `dir=back`)
      has another layout in the port also without its end labels (gv bb
      2577×1514, port 2475×1476). The set of `<text>` contents is the same.
  The work on the entities (2026-11-23, 306–311) found two more gaps:
  25. **A `\l`/`\r` line in a record field that grows.** `resize_reclbl`
      adds the growth of the field to `lp->space.x`, and `emit_label` puts a
      `\l` line at the left side of that space. The port uses the width of
      the text. Example: `r [shape=record, label="{ Map | + get(K) \l| +
      put(K, V, W)\l }"]` gives x=8 in gv and x=25.31 in the port.
  26. **`\E`, `\T`, `\H` and `\L`** (strdup_and_subst_obj0). The port
      expands only `\N` and `\G`. The other escapes show their letter.
      In an HTML-like label (440) they stay with their backslash: the port
      shows `\E` for `label=<\E>`, and gv shows `a->b` for an edge and an
      empty text for a node, a graph or a cluster.
  The work on 414 and the call graph example (2026-12-01) found two more
  gaps:
  27. ~~**Parallel fast edges in the cluster passes.**~~ CLOSED (416): see
      the §7 entry "2026-12-01 (415–417)". `Order.orderClustered` keeps one
      fast edge for each pair of live ends, with gv's ED_count and
      ED_xpenalty rules of `interclrep` and `map_path`. The `ports_eq` of
      `map_path` is exact since 442 and 443 (§7, "440–448").
  28. ~~**Nine of 182 random cluster graphs still differ.**~~ CLOSED
      (415–417): all 182 agree with gv now. The nine had three causes: the
      node order of the NS in `rank1` (415, the four rank cases), the fast
      edges of `map_path` (416, four order cases) and ND_mval across the
      cluster passes (417, one order case). The §7 entry "2026-12-01
      (415–417)" has the details.
  29. ~~**Random graphs with nested clusters.**~~ CLOSED (418, 419): the
      two graphs without parallel edges agree with gv now. See the §7 entry
      "2026-12-01 (418, 419)". The graphs with parallel edges and 2-cycles
      are item 30.
  30. **Random graphs with nested clusters, parallel edges and 2-cycles.**
      Mostly closed (420–425, see the §7 entry "2026-12-01 (420–425)"): of
      100 such graphs, 3 still differ in the nodes (15 before). Their
      reductions are not chased:
      - positions only (nest43m_25): `digraph G { subgraph cluster_8 { k9n1
        subgraph cluster_10 { k10n0 k10n1 } k8n2 } k12n0 k11n1 k11n1 ->
        k10n1; k9n1 -> k10n0; k12n0 -> k10n0; k8n2 -> k9n1; k12n0 ->
        k10n0; k12n0 -> k11n1 }`. With 424 the nodes agree for this
        reduction, and only the splines differ, so the full graph has one
        more cause.
      - order (nest43m_48): `digraph G { subgraph cluster_1 { k2n2 }
        subgraph cluster_3 { k4n1 k5n0 k5n1 k5n2 k3n0 } k0n0 subgraph
        cluster_6 { k7n0 k7n1 } k8n0 k4n1 -> k2n2; k5n1 -> k5n0; k3n0 ->
        k7n1; k5n0 -> k7n0; k3n0 -> k7n1; k8n0 -> k4n1; k0n0 -> k8n0; k5n2
        -> k0n0 }` (a parallel pair between two clusters; gv puts k4n1
        left of k3n0).
      - order (nest43m_79): three clusters with three 2-cycles across
        ranks and a parallel pair (12 edges).
  31. **Splines in random cluster graphs.** A stricter compare (the edges of
      json0 too) finds graphs whose nodes agree with gv and whose splines
      do not: 15 of the 182 graphs of item 28, 28 of the 300 graphs of the
      same generator, 43 of the 150 nested graphs without parallel edges,
      and 37 of the 100 nested graphs with them. There is more than one
      cause. In one nested graph, a flat edge goes above its rank, and its
      end point is at x = 51.86 in gv and 37.80 in the port. The 1-minimal
      reduction of that graph shows a smaller difference: `digraph G {
      subgraph cluster_4 { subgraph cluster_5 { k5n0 k5n1 } k4n0 }
      subgraph cluster_9 { k10n1 } r0 r0 -> k4n0; k10n1 -> k4n0; k5n0 ->
      r0; k5n1 -> k4n0 }`: the flat edge `r0 -> k4n0` ends at x = 178.62
      in gv and 178.63 in the port. Not chased.
  The work on the escapes of HTML-like labels (2026-12-29, 440) found one
  more gap:
  32. **`\G` in a graph with no name.** gv shows `%1` (`agnameof`), in a
      plain label and in an HTML-like label. The port uses an empty text
      (`LabelCtx.of`). Example: `digraph { a [label="x\G"] }`.
  The work on flat arrows with ports (2026-12-29, 449–458) found two more
  gaps:
  33. ~~**`samehead` and `sametail` with merged edges.**~~ CLOSED (459–469):
      see the §7 entry "459–469". `SamePort` follows `ED_to_virt` as
      `sameport` does, and the svg title has no port at the common end.
  34. ~~**`%.5g` with an exponent.**~~ The format is CLOSED (470–472): `g5`
      prints an exponent as C does. See the §7 entry "2026-12-30 (470–472)".
      A related case stays open. In json0 with polyline, gv prints
      `3.5527e-15` for a zero that it rounds in its own frame, and the port
      prints `0`. The svg agrees.
  The work on the layout index errors (2027-01-01, 520–535) found more gaps.
  Random graphs show each of them, and no corpus case has them:
  35. ~~**`source` and `sink` sets in dot1.**~~ CLOSED (550–555): the strict
      distance comes from the type of the root after the last set. See the §7
      entry "550–555".
  36. **`concentrate=true`.** The entries 536–549 close the large gap. Of 9050
      random graphs with clusters, 3522 were exact before, and 8938 are exact
      now. These points stay open:
      - gv reports "trouble in init_rank" and stops its x solve too early. The
        nodes have other coordinates than in the port. This occurs in about 0.3 %
        of the graphs. Each graph in which only `concentrate` changes the
        coordinates has this message.
      - ~~`splines=line` and `splines=curved` with merged edges, also without
        clusters.~~ CLOSED (560–567): gv draws one line or curve for EACH piece
        of a merged edge. See the §7 entry "560–567".
      - Two opposite edges with a different `dir`. `agfindedge` takes one of
        them, and the memory addresses of the node names decide which one. The
        port takes the order of the nodes for it (`InEdgeTree`). In about 0.4 %
        of such graphs, gv takes the other edge.
      - A multi-edge with different ports into a cluster (1 of 300 graphs):
        `digraph { concentrate=true; subgraph cluster_0 { a } b -> a [minlen=3,
        headport=w]; c -> a; b -> a; b -> a [tailport=e] }`.
      The other differences also occur without `concentrate`:
      - Item 37.
      - gv prints a coordinate as `7.1054e-15` and the port prints `0`. The svg
        agrees. Example: `digraph { a -> b; c -> d; d -> b [minlen=3]; a -> c;
        e -> b }`.
      - Two opposite flat edges in a cycle can give another order of the nodes.
        Example: `digraph { a -> b [minlen=0]; c -> a; b -> a [minlen=0]; d -> a;
        b -> c }`.
  37. **A flat arrow between two clusters.** gv draws some of these arrows two
      times. Example: `digraph { newrank=true; subgraph cluster_0 { n1; n0; n2 }
      subgraph cluster_1 { n3 } n0 -> n2; n1 -> n3; n2 -> n3; {rank=same; n0;
      n2} {rank=same; n0; n3; n1} }`.
  38. **Clusters with flat labels or `constraint=false` in dot1.** 43 of 400
      random graphs differ. The cause is not known. ~~`splines=curved` with a
      2-cycle into a cluster differs also.~~ CLOSED (571–580).
  39. **Attribute values that gv reads in a different way.** A negative
      `minlen`, a `constraint` value that is not a boolean, and `compact=true`.
      This is from a comparison of the two sources. No probe checks it.
  The work on item 35 (2027-01-01, 550–555) found one more gap:
  40. **A cycle through a cluster in dot1.** 1 of 15 000 random graphs has
      different ranks, and its reduction has no rank set: `digraph G { n1; n3;
      n6 -> n3; subgraph cluster_0 { n4; n5; n8; n4 -> n8; n5 -> n8 } n5 -> n6;
      n6 -> n4; n1 -> n8 [minlen=2]; n3 -> n6 }`. gv puts n6 on the rank of n8,
      and the port puts it on the rank of n1. The order of the node statements
      is necessary. The cause is not known.
  The work on `concentrate=true` with `splines=line` and `splines=curved`
  (2027-01-01, 560–567) found more gaps. Each of them also occurs without
  `concentrate`:
  41. ~~**`splines=line` with a label.**~~ CLOSED (568–570, 578): a labelled
      edge over more than one rank is two lines with a corner at the label. A
      labelled flat edge with a node between its ends is also two lines. See the
      §7 entry "568–580".
  42. ~~**`splines=curved` with common ends or labels.**~~ CLOSED (571–574, 577,
      580): the curves use the groups and the ports of the other `splines`
      values, and `addXLabels` gives a place to an unset label.
  43. ~~**`splines=line` with a port on a flat edge.**~~ CLOSED (575, 576, 579):
      the port had a wrong rule for the flat edges that `flat_rev` turns.
  44. **The order of the nodes in two small graphs, with all `splines` values.**
      `digraph { { rank=sink; c } a -> b; a -> d }`, where `c` has no edge: gv
      gives `a` another x coordinate. And `digraph { rankdir=LR; a -> b
      [minlen=0]; b -> a [minlen=0] }`: gv exchanges the two nodes.
  45. ~~**The attributes `class` and `comment` in the svg.**~~ CLOSED (590–594) for
      the root graph, the clusters, the nodes and the edges. See the §7 entry
      "590–594". That work found these gaps:
      - ~~Two clusters with the same name and different parents: json0 gives the
        two clusters the `bb` of the last one.~~ CLOSED (595). See the §7 entry
        "595". The random graphs of that work found the next two gaps.
      - A new subgraph in a subgraph that opens again. Example: `digraph {
        subgraph cluster_2 { subgraph q { subgraph { label=L } } } subgraph
        cluster_2 { label=h; subgraph q { subgraph q { } } } }`. gv gives the inner
        `q` the label `h`, and the port gives it an empty label. This is in
        `AttrResolver`. The cause is not known.
      - The path of one edge, in a graph with clusters, self-loops and two opposite
        edges. Example: `digraph { subgraph cluster_2 { label=L;
        subgraph { b -> b; subgraph { cluster=true; a } a -> b } a } a -> a
        [style=invis, label=l]; a -> b; a -> a; b -> a }`. One edge between `a`
        and `b` is about 1 point away from its path in gv. The cause is not known.
      - The root attributes `layers` and `stylesheet`: gv writes a group
        `class="layer"` for each layer, and the line `<?xml-stylesheet …?>`. The
        port reads neither of them.
      - A labelled edge of a node with the empty name has another path, in a graph
        with clusters. Example: `digraph { subgraph cluster_0 { "" -> b } d -> b;
        subgraph cluster_z { d -> b; "" -> a [label=l] } }`. With the name `c` in
        place of `""`, the graph is exact. The cause is not known.
  The work on items 41 to 43 (2027-01-01, 568–580) found more gaps. Random
  graphs show each of them, and no corpus case has them:
  46. ~~**`splines=curved` with a self-loop on a `point` or a `star` node.**~~
      CLOSED (581, 586): these two shapes do not read `ND_rw`. An arrow at a `star`
      also stopped at the wrong point with each `splines` value. See the §7 entry
      "581–586".
  47. ~~**An `xlabel` with `splines=line` or `splines=polyline`.**~~ CLOSED (582,
      583): the place of the label comes from `polylineMidpoint`.
  48. ~~**The `lp` of a label that has no node in the layout.**~~ CLOSED (584,
      585): the rule of `ortho` and `curved` holds for each `splines` value.
  49. **The last digit of a curve.** 1 of 9571 random graphs with
      `splines=curved` has `82.562` in gv and `82.563` in the port, in json0 only.
      The cause is not known.
  The work on items 46 to 48 (2027-01-01, 581–586) found more gaps. No corpus
  case has them:
  50. ~~**A `point` node with `peripheries=0`.**~~ CLOSED (587): the arrows and the
      ports use `point_inside`. See the §7 entry "587–598".
  51. ~~**The text of the `splines` value.**~~ CLOSED (588, 589, 596, 597). The port
      reads the value one time, as `edgeType` does. It also knows `compound`.
  52. ~~**A shape name in another case.**~~ CLOSED (598): an unknown name gives a
      box. Before, the port read `STAR` as `star`, and it did not draw the node for a
      name such as `other`.
  53. **A labelled edge without a path, in a graph with a cluster.** Two opposite
      edges have `minlen=0`, and a third edge connects the same nodes. gv draws
      each edge, and the port gives no path to one of them. Example: `digraph {
      subgraph cluster_1 { d; b } a -> b; c -> a [minlen=0]; b -> a [minlen=0,
      label=u]; a -> b [minlen=0, label=v] }`. Without the cluster, the graph is
      exact. 14 of 790 random graphs with clusters and labels have an edge without
      a path. The cause is not known.
  The work on items 50 to 52 (2027-01-01, 587–598) found three more gaps:
  54. **`shape=epsf`.** This shape needs a file (`shapefile`). Without the file, gv
      gives the node its default size, and it draws no outline and no label. The
      port draws a box with the label. Example: `digraph { a [shape=epsf]; a -> b
      }`.
  55. ~~**`samehead` or `sametail` at a node with a self-loop.**~~ CLOSED (599, 611,
      612): the clip of the shared port reads `ND_rw` with the self-loop space. See
      the §7 entry "599, 611–612".
  56. **The last digit at a `point` with `peripheries=0` and a port.** In 2 of 2799
      random graphs, one coordinate is 0.01 different. The exact value ends in 5
      there, so the last bit decides. The cause is not known. Example: `digraph {
      rankdir=LR; a [shape=point, width=0.3]; b [shape=point, peripheries=0]; c
      [shape=point, peripheries=0, width=0.4]; a -> b; b -> c; b -> c [tailport=nw];
      a -> b [headport=w]; a -> c; a -> b }`.
  The work on the integers in an HTML label (2027-01-01, 600–602) found more gaps. Its
  commits call them items 50 to 67:
  57. ~~**The other integer attributes of an HTML table.**~~ CLOSED (601, 602):
      `HtmlIntAttr` reads them all, with the range of each one. See the §7 entry
      "601–602". The random tables of that work found the next gaps. Each of them
      also occurs with plain integers:
  58. ~~**FIXEDSIZE in an HTML table.**~~ CLOSED (603, 608). See the §7 entry
      "603–610" for this item and for the items 59 to 63. `set_cell_widths` first makes
      a cell with FIXEDSIZE as large as its columns. Thus such a cell has free space
      only when its table grows.
  59. ~~**GRADIENTANGLE in an HTML table.**~~ CLOSED (604).
  60. ~~**The pen width of a BGCOLOR fill.**~~ CLOSED (605).
  61. ~~**HR and VR in an HTML table.**~~ CLOSED (606, 609).
  62. ~~**The label of an edge with the size 0.**~~ CLOSED (607).
  63. ~~**A port in a nested table, with `rankdir=LR`.**~~ CLOSED with item 58. The
      example is exact. The port now puts all the boxes in the frame of the outer
      table. No test isolates that cause.
  64. **The last digit of a place, with `rankdir=LR`.** 3 of 14000 random graphs with
      HTML tables have it. In one of them, the box of a cluster starts at
      `-5.6843e-14` in json0, and gv writes `0`. The old port has the same value.
      3000 random graphs with plain text labels do not have it. The cause is not
      known.
  The work on items 58 to 62 (2027-01-01, 603–610) found more gaps. The port had each
  of them before that work, and no corpus case has them:
  65. **A node with no width and no height.** The port gives the error `Infinite or
      NaN`, and the viewer shows no graph. Example: `digraph { n [shape=box width=0
      height=0 label=""] }`. `shape=cylinder` with `style=diagonals` gives the same
      error.
  66. **A port name in an HTML table.** gv compares the names without the case
      (`strcasecmp`), and the port with it. Example: `PORT="Ab"` and the edge
      `n:ab -> m`. Also, the port does not look for a PORT on a nested `<TABLE>`.
  67. **Unknown, empty and transparent colors.** gv writes `#000000`
      for an unknown name and for `COLOR=""`. It writes `none` for `transparent`, in
      `BGCOLOR`, in `COLOR` and in the `pencolor` of a cluster. The port writes the
      text of the attribute. Only the svg differs.
  68. **`STYLE="INVIS"` on a cell or a table.** gv does not draw the element and its
      content. The port draws them. For a cluster with `style=invis` and a table as its
      label, gv draws the table, and the port does not. Only the svg differs.
  69. **An HTML label on `shape=point`.** gv draws no label. The port draws it.
  70. **A font size below 1.** gv uses the size 1 (`MIN_FONTSIZE`). Examples:
      `fontsize=0` on an edge with a label, and `fontsize=0.5` on a node.
  71. **A radial gradient of the graph.** With `bgcolor="red:blue" style=radial`, the
      port writes `fill="red:blue"`, which is not a color.
  72. **`style=diagonals` on `box3d` and `component`.** gv draws no diagonals. The port
      draws four.
  73. **`constraint=false` in a small graph.** The order of the nodes in a rank can be
      different. 184 of 1142 random graphs with three or four nodes have this gap, and
      no graph without `constraint=false` has it. Example: `digraph { n3 -> n2
      [constraint=false]; n0 -> n3 }`. gv puts n2 on the left of n0. Item 38 has the
      same subject for clusters.
  74. **json0 of a self-loop with `minlen=0`.** The svg is exact. Example: `digraph {
      rankdir=BT; subgraph cluster_1 { label=c; n1 }; n0 -> n1; n0 -> n0 [minlen=0] }`.
  The work on item 55 (2027-01-01, 599, 611–612) found three more gaps. Its commit
  calls them items 65 to 67, and it calls the cases 611 and 612 by the numbers 603 and
  604:
  75. **`fixedsize=shape`.** The port reads it as `fixedsize=true`. gv gives the node
      the larger of the shape and the label (`poly_init`, shapes.c:2368). The clip
      uses the shape without `penwidth` (`poly_inside`, shapes.c:2433). Example:
      `digraph { a [fixedsize=shape, width=0.5, height=0.3, label="a long label"] }`.
  76. **`penwidth` in the auxiliary graph of adjacent nodes.** `setState`
      (dotsplines.c) does not set `N_penwidth` for that graph. Thus gv reads the
      attribute at the index of the main graph. The order of the attributes in the
      auxiliary graph can be different. The arrow then clips with another `penwidth`.
      Example:
      `digraph { {rank=same; a -> b [headport=w]}; a [shape=ellipse, penwidth=6] }`.
      The graph is exact with `penwidth` before `shape`.
  77. **A record with a shared port at its side.** The port is on the outline, out of
      each field. Thus `record_path` (shapes.c) sets no box. gv seems to use the box
      of the edge before. No experiment confirms this. Example: `digraph { b -> b; d ->
      e; e [shape=record]; e -> a [sametail=k]; e -> b [sametail=k]; b -> e; a -> d
      }`.

## 1. Goal & locked decisions

Replace the `@viz-js/viz` (Graphviz-in-WASM) runtime dependency with a
**pure-Scala reimplementation** of the Graphviz `dot` pipeline, usable from
Scala.js **and** the JVM.

| Decision | Choice | Consequence |
|---|---|---|
| Engine scope | `dot` only | No neato/fdp/circo/twopi/osage/sfdp. |
| Fidelity bar | Topologically faithful, visually close | Same ranks + within-rank order; geometry within numeric tolerance. Not bit-exact. |
| Strategy | Reimplement from understanding, oracle-tested | Idiomatic Scala from GKNV'93 + **version-matched** Graphviz C as behavioral reference; validate against viz-js. NOT legal clean-room isolation; NOT line-for-line transliteration. |
| Packaging | New pure cross-compiled sbt module `graphviz` | No project-specific or platform deps in shared sources. |
| Output contract | **Match viz-js output strings, not internals** | `dot_json` / `json0` / `svg` strings must parse identically downstream. |

### Key reframe (why this is scoped, not infinite)

`@viz-js/viz` is Graphviz's C code compiled to WASM — there is no JS to
transliterate. But this project only ever calls:

- `renderFormats(dot, ["dot_json"])` — [Graphviz.scala:28](viewer/src/main/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/Graphviz.scala#L28)
- `renderFormats(dot, ["svg", "json0"])` — [Graphviz.scala:45](viewer/src/main/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/Graphviz.scala#L45)

So the *functional contract* is: **DOT text → (`dot_json`, `json0`, `svg`)
using the `dot` engine.** Everything else in Graphviz is out of scope.

## 2. The anti-"miss something" methodology

### 2.1 Oracle harness (built FIRST, in M0, before any layout code)

`@viz-js/viz` stays in `package.json` permanently as the **test oracle**
(not runtime). A Node script feeds the corpus through real viz-js and dumps
golden files for *every intermediate Graphviz format*, so each pipeline stage
is independently verifiable instead of only diffing final pixels:

| Format captured | Pins down | Gates milestone |
|---|---|---|
| `dot` (echoes computed `pos`/`rank`/`width`/`height`) | ranks, node sizes, final coords | M1–M4 |
| `plain` / `plain-ext` | line-based node/edge positions (easy numeric diff) | M2–M5 |
| `json0` / `dot_json` | structured positions, splines, bboxes | M4–M5, M7 |
| `xdot` | low-level draw ops | M7 |
| `svg` | final render | M7–M8 |

Diffing is **tolerance-aware** (coordinates never match bit-for-bit):
- Structural fields (ranks, node order, edge endpoints, attribute values): exact.
- Geometry (x/y, widths, spline control points): within ε (start ε≈2px abs / 2% rel; tighten per milestone).

### 2.2 Conformance matrix (Section 5) — the checklist

Exhaustive by construction: rows derived from Graphviz's own `rtest`
regression suite + the DOT language grammar + the attribute reference, not
from memory. Every row carries: status, backing golden test, known deviation.

### 2.3 Corpus

1. The project's real diagrams (highest-value, must-pass set).
2. Graphviz upstream `graphs/` + `rtest/` regression inputs.
3. Hand-written edge-case probes (one DOT feature per file).

### 2.4 Reference source (version-matched — CRITICAL)

Local Graphviz clone: `/Users/jpablo/GitHub/graphviz` (EPL 2.0). Used as the
**behavioral reference** for tie-breaking, iteration caps, and magic
constants the GKNV'93 paper omits. We reimplement in idiomatic Scala — we do
**not** copy/translate source files (keeps us clear of EPL file-level
copyleft; confirm license-compat + attribution before distribution).

**Version-alignment protocol (non-negotiable):** the reference source must be
the exact Graphviz version `@viz-js/viz` 3.14.0 bundles.
- ✅ **RESOLVED:** bundled Graphviz = **`13.0.1`** (measured via
  `Viz.graphvizVersion`). Clone `main` is `14.1.5` (one major ahead — do
  NOT study `main`). The clone has an exact `13.0.1` tag.
- Pin once: `git -C /Users/jpablo/GitHub/graphviz worktree add ../graphviz-1301 13.0.1`
  and study **only** `../graphviz-1301`. Re-pin only if the oracle is bumped.

Source → milestone map (paths relative to the version-matched worktree):

| Graphviz file | Milestone |
|---|---|
| `lib/common/textspan_lut.{c,h}`, `lib/common/shapes.c` | M1 (font metrics table — **transcribe data directly**; node sizing) |
| `lib/dotgen/acyclic.c`, `rank.c`, `lib/common/ns.c` | M2 (cycle break, rank, network simplex) |
| `lib/dotgen/mincross.c` | M3 (ordering) |
| `lib/dotgen/position.c` | M4 (x-coords) |
| `lib/dotgen/dotsplines.c`, `lib/common/splines.c`, `routespl.c` | M5 (splines) |
| `lib/dotgen/cluster.c`, `flat.c`, `sameport.c` | M6 (clusters/ports/flat edges) |

Plus the GKNV 1993 paper "A Technique for Drawing Directed Graphs" for the
algorithm skeleton and rationale.

### 2.5 Instrument-and-port recipe (REUSABLE — the proven method)

Reading source 3× couldn't find the M4x ω bug; one instrumented build
found it in ~30 min, and one falsified the M5 cheap-spline path with hard
numbers. **When a model detail is unclear, instrument the real Graphviz —
don't keep re-reading.**

```bash
brew install bison                                   # need ≥3.0 (Apple's is 2.3)
GV=/Users/jpablo/GitHub/graphviz-1301                 # pinned 13.0.1 == oracle
# add a getenv-guarded fprintf probe in the relevant fn (e.g. make_aux_edge,
# routesplines, Proutespline), then:
cd "$GV" && rm -rf _dbgbuild
env PATH="/opt/homebrew/opt/bison/bin:$PATH" cmake -S . -B _dbgbuild \
    -DCMAKE_BUILD_TYPE=Release -DBISON_EXECUTABLE=/opt/homebrew/opt/bison/bin/bison
env PATH="/opt/homebrew/opt/bison/bin:$PATH" cmake --build _dbgbuild \
    --target dot gvplugin_core gvplugin_dot_layout -j4
mkdir -p _dbgbuild/_plug && find _dbgbuild -name 'libgvplugin_*.dylib' -exec cp {} _dbgbuild/_plug/ \;
DOT=$(pwd)/_dbgbuild/cmd/dot/dot
LIBS=$(find _dbgbuild -name '*.dylib' -exec dirname {} \; | sort -u | tr '\n' ':')
PLUG=$(pwd)/_dbgbuild/_plug
env DYLD_LIBRARY_PATH="$LIBS" GVBINDIR="$PLUG" "$DOT" -c        # writes config6
env PROBE=1 DYLD_LIBRARY_PATH="$LIBS" GVBINDIR="$PLUG" "$DOT" -Tplain corpus/NN.dot 2>&1 >/dev/null
```

Rules: probe must be `getenv`-guarded; **revert the source and `rm -rf
_dbgbuild` when done — the worktree must end pristine** (`git -C $GV
checkout -- <file>`). Derive the model from the dump, then **verify it
across ≥3 corpus graphs** (never oracle-fit one data point).

## 3. Module design

```
graphviz/                      crossProject(JS, JVM), CrossType.Pure
  src/main/scala/.../graphviz/
    dotlang/      DOT parser + AST          (fastparse; reuse shared/.../formats/dot/ast where possible)
    model/        layout graph model        (mutable internal repr; immutable façade)
    layout/       acyclic → rank → mincross → position → splines
    metrics/      pure font-metric tables   (builtin Times/Helvetica/Courier AFM — identical JVM & JS)
    output/       dotJson / json0 / svg string writers
    Graphviz.scala  renderFormats(dot, formats): MultipleRenderResult-shaped result
  src/test/scala/...           MUnit + differential harness
  reference/                   pinned Graphviz C + paper (read-only)
  corpus/                      *.dot inputs
  golden/                      captured viz-js outputs (committed)
```

Design rules:
- **No `scalajs-dom`, no JVM-only APIs in shared sources.** SVG is emitted as
  a **string**; the viewer keeps using its existing `parseSVG` to make a DOM
  element. Font metrics use embedded AFM tables (no canvas/Graphics2D).
- Public API mirrors the slice of `Viz` we use so M8 integration is a
  one-line call-site swap in [Graphviz.scala](viewer/src/main/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/Graphviz.scala)
  behind a feature flag (viz-js stays as fallback + oracle).
- sbt: `lazy val graphviz = crossProject(...).crossType(Pure)`; `viewer
  .dependsOn(graphviz.js)`; `root.aggregate(graphviz.js, graphviz.jvm)`.

## 4. Milestones

| ID | Milestone | Exit criterion (oracle-gated) | Status |
|----|-----------|-------------------------------|--------|
| M0 | Module scaffold + oracle harness + corpus + golden capture + DOT parser front-end | Harness green: parser round-trips corpus; golden files generated for all formats | ✅ Done — 10/10 tests; goldens frozen @ gv 13.0.1 |
| M1 | Attribute resolution + node-size / text-metrics (transcribe `textspan_lut`) | Node `width`/`height` within ε of echoed `dot` for corpus | ✅ Done — 21/21; sizes match golden < 0.001 in; records deferred to M6 |
| M2 | Cycle breaking + rank assignment (network simplex) | Ranks **exactly** match `json`/`dot` for corpus | ✅ Done — 29/29; rank partition exact for 01/02/04/05/06; 03 (clusters) → M6 |
| M3 | Crossing minimization / within-rank ordering | Within-rank node order matches oracle (acceptable documented deviations) | ✅ Done — 43/43; crossings == oracle (0) incl. `07-cross` 3→0; order matches |
| M4 | Coordinate assignment — **Y** (`set_ycoords`) | Rank-axis Y within tight ε (`plain`) | ✅ Done — 48/48; exact for label-free TB (01/06/07); edge-label rank-doubling deferred |
| M4x | Coordinate assignment — **X** = network simplex on aux graph | Node x within ε (`plain`/`json0`) | ✅ Done — 59/59; X matches `plain` golden for 01/06/07. Closed by instrumenting real gv 13.0.1 (built from pinned source) to dump the actual aux graph |
| M5 | Edge spline routing | Edge geometry within ε; same endpoints/clipping | ✅ Done — 66/66; full box-fit ported (box channel → `Pshortestpath` funnel → `Proutespline` → `clip_and_install`/`bezier_clip`); raw spline byte-exact vs instrumented gv 13.0.1; Hausdorff ≤0.024 in (01 incl. curved `a→c`, 07); 06 now direct-match (X-mirror closed 2026-07-11 via the `build_ranks` tail transpose). **06/82's residual is a CONFIRMED FP-floor `bezier_clip` difference (2026-07-12, §7): raw spline byte-identical to gv, clip algorithm+ellipse+semi-axes all identical, node-relative clip made no difference ⇒ a <0.05pt floating-point-precision floor, not closable by matching the algorithm; visually identical.** |
| M6 | Long tail: clusters, ports, compass, `rankdir`, record & HTML-like labels | Per-feature rows in §5 all ✅ | ✅ **Complete — corpus 91/96 byte-exact (2026-07-12).** Done: records (layout+svg), ports/compass, self-loops/parallel edges, edge-label rank-doubling+Y+lp+spline, svg graph/edge titles, bbox precision, arrow miter + true `arrow_length` + vee/crow, **02 rankdir=LR fully byte-exact**, **03 cluster geometry** (vs newrank oracle — §5.2), full `write_attrs` (dot_json/json0), svg styling + emit-order interleave, box-family + `rounded` + convex polygons + **`point`**, **HTML-like labels** (tables/ports/img/gradient/sub-sup/hr-vr), **node images** (all SCALE modes), **05** (tooltip anchor + multi-line labels + seed-truncation NS fix), **`rank=same/min/max/source/sink`** (source byte-exact; min/max ranking exact, X-order deferred), **`nodesep`/`ranksep`/`ranksep=equally`**, **rankdir=RL/BT** (fully byte-exact — the `ccwrotatepf` custom-formula fix), **flat (same-rank) edges** (adjacent simple/undirected/labeled **and non-adjacent** byte-exact — the non-adjacent case arches over the intervening nodes: `make_flat_edge` box channel + the up-and-over geodesic via a winding-consistent `funnelGeneral`, and the graph height grown by `update_bb_bz`'s tight-bezier bbox — 2026-07-12). ⬜ genuinely-remaining (each no-corpus or a deep tie-break, tracked §5/§7): cluster-aware mincross (**byte-exact 2026-07-12** — 94-cluster-contig (contiguity) + 95-cluster-chains (multi-rank clusters w/ free crossing edges) + 96-nested-cluster (nested), via `class2` skeleton collapse + recurse + expand). ⬜ residual floor only (fully characterised, §5/§7 — a precision-and-tie-break floor, not open work): the 06/82 FP-floor `bezier_clip` difference (<0.05pt, visually identical), the 81/84 rank=min/sink within-rank mincross mirror (Order/segOwner decouple), and the no-corpus items `\E`/`\T`/`\H` edge-label escapes, polygon peripheries (doubleoctagon), non-default `penwidth` outlines |
| M7 | Output writers: `dot_json` → `json0` → `svg` | Emitted strings parse to identical `SimpleGraph`; SVG visually-close | ✅ Done — 81/81; `dot_json`/`json0`/`svg` writers + `renderFormats` facade. Structural-exact + ε geometry vs goldens (strict, no mirror) for label-free TB (01/06/07); records/clusters/edge-labels are their own tracked deferrals |
| M8 | Integration behind flag; differential test on real project corpus; viz-js demoted to oracle | Project diagrams render via Scala backend; harness CI green | ✅ **Cutover landed 2026-07-12** — the Scala backend is now the **default** engine (`EngineMode.ScalaFirst`), with viz-js retained as an automatic **fallback** (hard-failure → viz-js, logged) + oracle. `gx.graphvizEngine` = `scala` (strict, no fallback) / `vizjs` (force old) / unset (ScalaFirst). `DifferentialSpec` promoted: the public `Graphviz.renderFormats` facade is **byte-exact vs the golden across every non-residual corpus file** + graceful-degradation/failure tests. Downstream (`read[SimpleGraph]`/`getEdgePos`/`parseSVG`) unchanged. viz-js demoted to safety-net + golden-capture. The former valid-but-wrong risk (flat edges, custom `ranksep`/`nodesep`, `rank=min/max`, RL/BT, clusters) is now closed — those features are byte-exact; only the fully-characterised residual floor (§5/§7) remains |

### ✅ LAYOUT PIPELINE COMPLETE · ✅ SHAPE CATALOG COMPLETE (2026-07-12)

**All milestones M0–M8 are done; the pure-Scala port is the engine for the `dot`
layout, dispatched by the viewer `Graphviz` class on the graph `layout`
attribute (`usesDotEngine`): `dot`/unset → Scala, everything else → viz-js.**
The port implements ONLY the `dot` engine; the other Graphviz layout engines
(`neato`/`fdp`/`sfdp`/`twopi`/`circo`/`osage`/`patchwork` — force-directed,
radial, circular, treemap) are **not ported**, so viz-js remains a runtime
dependency for them (the shipped `examples/neato/*` + `layout=twopi` examples
exercise this path). The `dot` path has no viz-js fallback — a hard failure
there is a port bug we want surfaced, not masked. The full `dot` LAYOUT
algorithm (rank →
mincross → x/y coords → splines → clusters/nesting/rankdir/records/HTML/images →
all three writers) is complete and **91/96 corpus byte-exact**.

**✅ The shape CATALOG is complete.** 61/62 gv builtin node shapes are ported and
byte-exact (`ShapeCatalogSpec` — 36 single-node `1XX-*` probes × 3 writers, plus
re-joined to `CorpusByteExactSpec`/`DifferentialSpec` end-to-end). Landed in five
faithful transcriptions of `lib/common/shapes.c`:
- **A — polygon engine** (`Polygon.init`): full `poly_init` convex branch —
  concentric peripheries (bisector-offset loop), the `sides≤2 + distortion → 120`
  promotion (egg), and generic `polygon` + user `sides/skew/distortion/
  orientation/regular/peripheries`. Closes doubleoctagon/tripleoctagon/egg/polygon.
- **B+E — `round_corners`** (`RoundCorners.scala`, a 1:1 transcription of
  `round_corners` + `alloc_interpolation_points`): the container shapes
  (note/tab/folder/box3d/component/underline) **and all 20 SBOL biology shapes**
  (promoter…lpromoter). 26 shapes from one function.
- **C — custom generators** (`Polygon.Gen`): cylinder (`cylinder_size`/`_vertices`
  + `cylinder_draw` two-bezier render) and star (`star_size`/`star_vertices`).
- **D — M-variants**: Mdiamond/Msquare via `diagonals_draw`, Mcircle via
  `Mcircle_hack` (two chords).

The one exception is **`epsf`** (embeds an external PostScript file — no sandbox
path and no realistic web use). With the catalog closed, viz-js no longer masks
any builtin shape on the `ScalaFirst` path; dropping it as the render fallback is
now a viable follow-up (would also want the minor no-corpus items below covered).

Corpus **91/96 byte-exact** through the writers and `renderFormats`. The 5
non-byte-exact corpus files are a **fully-characterised precision-and-tie-break
floor, not open work**:

| File(s) | Residual | Status |
|---------|----------|--------|
| 06, 82 | ~~`bezier_clip` <0.05pt "FP floor"~~ | **CLOSED 2026-07-13** — the "floor" was the reversed-edge clip DIRECTION: gv clips in the working parameterization and `swap_spline`s at install; the bisection is not direction-symmetric. Byte-exact. |
| 81, 84 | ~~rank=min/sink mirror~~ | **CLOSED 2026-07-13** — 84 by the cgraph edge-order fix; 81's residual was the clip-direction bug above. Byte-exact. |
| 03 | cluster layout | **Intentional divergence** — its golden is gv's own default-mode cluster corruption; we lay it out correctly and gate vs the `newrank` oracle (03b). |

The layout ALGORITHM has no unported feature, and the shape catalog is closed
(61/62, §4). The remaining gaps are minor no-corpus items — `epsf` (external
PostScript), `\E`/`\T`/`\H` edge-label escapes, non-default `penwidth` outlines
(the `outline` periphery uses `DEFAULT_NODEPENWIDTH`) — all corner-case
coverage-expansion, none affecting the core pipeline or the common corpus, all
reached by the viz-js fallback in the meantime.

## 5. Conformance matrix

Status legend: ⬜ not started · 🟡 partial · ✅ oracle-verified · ⛔ explicit non-goal · ⚠️ known deviation

### 5.1 DOT language (parser)
Parser ✅ = structurally asserted in `DotParserSpec` **and** the same corpus is
accepted by the viz-js oracle (there is no AST oracle; semantic resolution is
later milestones). Backing test: `graphviz/jvm/.../DotParserSpec.scala`.

| Feature | Status | Test | Notes |
|---|---|---|---|
| `graph` / `digraph` / `strict` | ✅ | DotParserSpec + StrictEdgeSpec | directed/strict flags + graph id; a strict graph has one edge for each pair of ends (484, 485); `key` is the name of an edge (EdgeKeySpec, 490, 491) |
| Node / edge / subgraph statements | ✅ | DotParserSpec | |
| `node`/`edge`/`graph` default attr statements | ✅ | AttrResolveSpec | scope resolution + inheritance + node/edge merge |
| Attribute lists, `=`, multi-`[]` | ✅ | DotParserSpec | flattened across `[..][..]` |
| Subgraphs & `cluster_*` | ✅ (newrank semantics) | DotParserSpec + ClusterSpec + CorpusByteExactSpec | parsed; resolved into `RGraph.subgraphs` tree (2026-05-29) with cluster-ness/rank/membership/anon-`%N`. **Cluster *geometry* CLOSED 2026-07-11** (see §7): `Cluster`/`Coord.yInfo`/`XCoord pos_clusters`/`Spline cl_bound` + writers — `03b-subgraph-cluster-newrank` byte-exact in all 3 formats; 03-verbatim gated to the same drawing (its own goldens are gv's default-mode corruption — don't-port-the-bug). Future (no corpus): cluster fontsize/labelloc/style, LR cluster labels, cluster-aware mincross, default-mode recursive-ranking parity |
| Ports `node:port` + compass `:n/:ne/...` | ✅ | DotParserSpec | incl. single-`:` compass disambiguation |
| Edge chains `a -> b -> c` | ✅ | DotParserSpec | undirected `--` chains too |
| Quoted / HTML `<...>` / concatenated `+` strings | ✅ | DotParserSpec | `\"`/line-continuation resolved; HTML kept verbatim |
| Comments `//`, `/* */`, `#` lines | ✅ | DotParserSpec | custom fastparse Whitespace |
| Escape sequences in labels (`\n \l \r \N \G \E`) | 🟡 | NodeSize + HtmlLabelEscapeSpec | `\n \l \r \N \G \\` interpreted for sizing; `\E \T \H` (edge ctx) = later |

### 5.2 Layout pipeline
| Stage | Status | Test | Notes |
|---|---|---|---|
| Acyclic (cycle breaking) | ✅ | RankSpec | DFS back-edge reversal, roots in declaration order (matches `acyclic.c`) |
| Rank assignment (network simplex) | ✅ | RankSpec + NetworkSimplexSpec | true NS (`init_rank` + tight feasible tree + cut-value pivots + normalize + TB balance). Oracle-verified end-to-end (corpus ranks unchanged) + unit tests for slack/non-unique/weighted/disconnected. LR balance (mode 2) is a stub until M4x X-wiring |
| `rank=same/min/max/source/sink` | ✅ (`same`; min/max extreme-pin ⬜) | RankSameSpec | **`rank=same` layout CLOSED 2026-05-29 — byte-exact.** `Rank.rankConstraintLeader` ports `collapse_sets` (class1.c): union-find merges each rank-constraint set to one representative; the NS solve runs on the collapsed leaders, then leader ranks expand back to every member. Acyclic + the working edges Order consumes stay on the *original* nodes (only the NS solve collapses) ⇒ additive: identity without rank constraints, unconstrained corpus unchanged. `11-ranksame` probe (`top→a; top→mid→b; {rank=same;a;b}` — forces `a` from rank 1 to rank 2): ranks, node positions, **`dot_json`/`json0`/`svg` all byte-exact**. Also fixed a latent subgraph-`label` emission bug (rank-only `%N` omits `label` unless `label` is a declared graph attr — `write_attrs`; 03's cluster-declared label still reaches its `%7`). ⬜ remaining: the `min`/`source`⇒global-min and `max`/`sink`⇒global-max *extreme* pin (only the same-rank merge is done; no corpus for min/max positioning) |
| `minlen`, `weight`, `ranksep`, `nodesep` | 🟡 | RankSpec | `minlen` honoured; `weight` n/a to longest-path; `ranksep`/`nodesep` are M4 (coords) |
| Virtual nodes for long edges | ✅ | OrderSpec | `class2` unit-span chains; verified via corpus long edges (01/02/05/06) staying 0-crossing |
| Mincross (weighted median + transpose) | 🟡 | OrderSpec | BFS init + `medians`/`reorder` + `transpose`, MaxIter loop. Gate = crossing-count parity (0 across corpus incl. `07` 3→0). pass-0/pass-1 init *alternation*, flat edges, ports, clusters deferred |
| Y-coord assignment (`set_ycoords`) | ✅ | CoordSpec | bottom rank = halfHt; step = halfHt+halfHt+ranksep(36pt). Exact label-free TB |
| X-coord assignment | ✅ | XCoordSpec | `XCoord`: aux graph (`make_LR_constraints` sep = rw+lw+nodesep; `make_edge_pairs` slack nodes; virtual half = 1+nodesep/2) → NS(balance=2) → bbox shift. Matches `plain` for 01/06/07 (strict, no mirror — 06's X-mirror closed by the `build_ranks` tail transpose, mincross.c:1349) |
| Edge-pair ω weight (`virtual_weight`) | ✅ | XCoordSpec | NOT ω=1/2/8-by-virtualness. `t = table[class(tail)][class(head)]`, class = ORDINARY(0)/SINGLETON(1, real & ≤1 incident edge)/VIRTUAL(2); table `[[1,1,1],[1,2,2],[1,2,4]]`. Verified vs instrumented gv 13.0.1 aux dump (07 singletons→C_SS=2; 01/06 branch→C_EE=1) |
| LR_balance (NS balance=2) | ✅ | NetworkSimplexSpec/XCoordSpec | `ns.c` LR_balance ported. With correct ω, a/c become a flat optimum in [b,v]; LR_balance centres them to match Graphviz |
| ~~Virtual-node X separation too wide~~ | **RESOLVED 2026-05-16** | XCoordSpec | **Misdiagnosis corrected.** Separation `minlen=55` was right all along (instrumented gv confirms b→v minlen=55). Real bug = wrong ω model (above). Found by building+instrumenting gv 13.0.1, not by re-reading source |
| Edge-label rank doubling (`ED_minlen*=2`) | ✅ | RankSpec + CoordSpec | **Closed (Y).** `Rank.hasEdgeLabel` ⇒ `acyclic` `minlen*=2` (`edgelabel_ranks`); `Coord` ranksep `(36+1)/2=18`; `make_chain` `label_vnode` half-height = `nLines·fontsize·LINESPACING/2` (`NodeSize.labelHeightPt`, reusing the M1 `\n\l\r` line split — single-line HTML label included) seated at mid rank `(rank t+rank h)/2`; root graph-label space `do_graph_label` = label box + YPAD `2·GAP` (GAP=4) at the labelloc side. CoordSpec 05 deferred-probe **promoted** → 05 in the strict Y list, matches golden ≤0.005 in. (HTML label *width*/table layout stays a separate M6 row — doesn't affect rank-axis Y.) 02 still needs LR (separate row) |
| `rankdir = TB/LR/BT/RL` | 🟡 (blocker 1 closed; blocker 2 quantified) | RankDirSpec | **Blocker (1) RESOLVED 2026-05-17, blocker (2) sharply quantified — honest negative.** (1) `gv_nodesize(n, flip)` ported as `NodeSize.layoutSize` (LR/RL ⇒ w/h swapped: layout `w=trueHeight`, `h=trueWidth`) and threaded through the canonical layout (Coord/XCoord/Spline). `nodeSize` stays the true-size `dot`-oracle contract — `layoutSize == nodeSize` for TB ⇒ **01/06/07/04/05 byte-identical** (106/106; RankDirSpec locks it). The transform (`translate_drawing`/`map_point`, Offset=`(−cbb.UR.y, cbb.LL.x)`; LR ⇒ `final=(cbb.UR.y−y, x−cbb.LL.x)` over the canonical node-extent bbox) is **verified byte-exact vs instrumented gv 13.0.1** — applied to our canonical 02 it gives the **rank axis (final X) within ~3 pt** of the golden (gated as progress). (2) **half-closed 2026-05-17**: edge `weight` threaded into the XCoord ω (faithful `make_edge_pairs` `ED_weight`; default-1 ⇒ 01/06/07 byte-identical, XCoordSpec green) — the `weight=2` `start→middle` edge now **aligns** `start`/`middle` on the canonical order axis (was 45 vs 18, now 18 vs 18, matching gv's `start≡middle`). Still REMAINS: the **edge-label vnode's X under flip** — the `go` label injects an order-axis virtual node our canonical X/mincross doesn't place like gv ⇒ order axis still ~25–34 pt off (not visually close). Genuine remaining sub-part. RankDirSpec carries a **self-flagging deferred-probe** (order-axis still deviates → fails-when-fixed). No fake gate; 02's `go` rank-doubling is ✅. **RECON 2026-07-06 — un-blocked (no gv instrumentation needed):** oracle probes (`json0` `lp` across label widths) show `lp.x = edgeX + labelWidth/2` uniformly ⇒ the edge-label vnode is **asymmetric** — the edge routes through its *left* reference edge (stays straight at `edgeX`), the label extends right by `labelWidth` (`ND_rw = labelWidth`, reserving that order-axis space). The port gives every `LayoutNode.Virtual` a symmetric 10pt. **This is the SAME vnode as blocker (2)** ⇒ one fix (tag the label vnode in `Order` + asymmetric `rw=labelWidth` in `XCoord.make_LR_constraints` + route the spline through the reference x + emit `lp`/label text) closes **both edge labels AND LR order-axis**. Tractable focused session; geometry fully derived. **UPDATE 2026-07-11 — instrumented gv 13.0.1 (§2.5 recipe); order axis ~30pt → ≤6pt, 7/8 canonical nodes byte-exact.** The 2026-07-06 recon was WRONG on two counts, corrected against the real gv canonical dump: (a) the label vnode `rw` is `dimen.y` (label *height*) for a flipped graph, not `labelWidth` (`class2.c label_vnode` swaps ht/rw when `GD_flip`); `lw = nodesep` (not 0 — the 0 was a post-spline artifact); (b) the LR order-axis mirror is NOT the label vnode — it's `build_ranks` **reversing every rank's BFS order when `GD_flip`** (`mincross.c:1334`). Both ported (`Order` flip-reverse; `Coord.labelVnodeWidths`/rankY swap on `Rank.flip`) — TB untouched, so the whole corpus stays byte-exact. gv's true X-solve (`start=46 middle=46 end=12 chains=0 __v1_3=35`, dumped post-`set_xcoords`) now matches mine on **7 of 8 nodes exactly**. ⬜ last residual: `end` (~5pt) — its position comes from `LR_balance` (`ns.c:768`) iterating `Tree_edge` in tight-tree DFS order and doing δ/2 reranks; my Set-based tree iterates by index, so the sequential reranks pick a different entering-edge slack (35 vs gv's 25). Reverse-index closes 02 but breaks 11-ranksame (confirmed) ⇒ needs gv's actual feasible-tree construction order, a deeper NS change. Spline routing + `lp` emission under LR also still pending (separate) |
| Cluster structural model + `dot_json` | ✅ (`dot_json` byte-exact; `json0`-geom/svg deferred) | ClusterSpec + DifferentialSpec | **CLOSED 2026-05-29 — the two "unknowns" cracked by oracle-probing, no instrumented-gv build.** Per §1 (match viz-js *strings*) 03 is geometry-free (viz-js doesn't lay clusters out ⇒ `bb`/`pos` degenerate). Landed: additive `RGraph.subgraphs` tree (`AttrResolver.walk` now keeps what it discarded) → `Output` emits `_subgraph_cnt`, subgraph objects **first** (preorder `label_subgs` gvid 0..cnt-1), real-node `_gvid` offset by `sgCnt`, top-level edges array **AGSEQ-sorted** (gv `qsort`) while `_gvid` stays node-traversal. **03 `dot_json` byte-exact.** The recon's "genuine unknown" (the node→subgraph ownership partition) did **not** need an instrumented `agfstnode(sg)` dump — it's directly observable in ordinary `-Tjson` output (`write_nodes(sg)` = raw `agfstnode(sg)`), so a handful of **probe DOT files through the version-matched oracle (viz-js == gv 13.0.1)** nailed it: **(rule 1 — ownership, SUPERSEDED 2026-07-11)** the observed "eviction" of rank-constrained nodes from cluster node lists was the first stage of gv's *default-ranking corruption* on cross-cluster ranksets (12.2.1 literally warns "deleted from cluster" then errors) — under the correct `newrank` semantics no eviction happens (03b golden keeps `a0` in `cluster_0`); membership is purely additive and the eviction code was removed. **(rule 2 — anon `%N`)** id = `counter*2+1` over the unnamed root + every (keyless) edge + anon subgraphs in parse order (id.c `idmap`) ⇒ the 3 cluster edges tick to 3 before `{rank=same}` ⇒ `%7`. **(rule 3 — root attrs)** gv `write_attrs` prints every declared graph-attr with the root's value, skipping empty *except* `label` ⇒ 03 root gets `label:""` (declared by a cluster) but not `rank` (empty at root). **json0 cluster geometry + svg cluster boxes CLOSED 2026-07-11** (cluster geometry subsystem, §7 — byte-exact vs the 03b newrank goldens). Nested-cluster membership union + non-`cluster`-prefixed subgraph edge cases have no corpus. |
| Spline routing — straight/clipped | ✅ | SplineSpec | All edges route via the real `routesplines` pipeline (no straight-leg special-case). `clip_and_install`+`bezier_clip` ported faithfully (ellipse `insidefn` semi-axes = (sizePt+penwidth)/2). **Arrow clip uses the TRUE `arrow_length_normal`** (≈11.53, not nominal 10 — `Arrow.lengthNormal`, 2026-05-17): the directed corpus spline is now **byte-exact** vs `plain` (07/01/04 Hausdorff ≤0.00004 in, was the documented sub-2px residual) |
| Spline routing — box-fit (bowed curves) | ✅ | SplineSpec | **Closed 2026-05-17 by instrument-and-port (§2.5); residual fully eliminated by the arrow-length port.** Ported box channel (`completeregularpath`/`maximal_bbox`/`rank_box`/`adjustregularpath`/`checkpath`; MINW=16, FUDGE=4, Splinesep=nodesep/4), channel polygon, `Pshortestpath` (since 495 the exact port of shortest.c, before it a taut funnel over box portals), `Proutespline` (recursive least-squares cubic fit + `solve3`). Verified vs instrumented gv 13.0.1: box channel, shortest path AND raw spline reproduce the probe **byte-for-byte** for 01 `a→c`. 01 `a→c` 0.25 → 0.024 → **0.00002 in** (the true `arrow_length` closed the last endpoint residual). Earlier Catmull-Rom cheap-approx (measured 0.25/0.54 in) stays a recorded dead end |
| Self-loops, parallel/multi-edges | ✅ | SplineSpec + OutputSpec + SvgSpec | **Parallel/multi-edge de-merge** (2026-05-17): `Spline` re-keyed `(tail,head)`→**g.edges index**; every consumer correlates by index. **Self-loops** (2026-05-17): added the `08-selfloop` corpus probe (01–07 goldens byte-identical on re-capture); ported `makeSelfEdge`→`selfRight` (no-port: 7-pt 2-cubic bowing right by `rw+(i+1)·nodesep`, `sizey` per the dotsplines.c rank-position rule) + the `make_LR_constraints` `selfRightSpace` (+`SELF_EDGE_SIZE`=18 to `ND_rw`, seen by `dot_compute_bb`/`Output.bbox`). Self-edges don't rank (excluded from acyclic/order); routed separately. **08 byte-exact** vs golden: spline (a→a + a→b), json0/dot_json `bb` (incl. the +18), svg. Additive: portless/non-self graphs byte-identical (01–07 green). Ports-on-self-edges (`selfTop/Left/Bottom`) CLOSED 2026-12-31 (488, 489, 493, 494: `SelfArrow`) |
| Port/compass-anchored edge endpoints | ✅ | SplineSpec + OutputSpec + RecordSpec | **Closed 2026-05-17 by instrument-and-port (§2.5).** Beyond the model/emission/anchor layer: ported the `beginpath`/`endpath` REGULAREDGE record-port branch — `RecordLabel.pos_reclbl` field `sides`; `compassPort` + `resolvePort`/`closestSide` (a `_`/no-compass port is dynamically resolved to the field side nearest the other node); the side box + ±1 router nudge; `record_path` pbox fallback (`b:n`, b has no TOP ⇒ side 0 ⇒ field box clipped to node height); constrained-tangent `Proutespline` (`evs`); `clip=false` ⇒ skip the ellipse shape-clip. **Also** ported `make_edge_pairs`'s port x-offset (`m0=(int)(headport.p.x−tailport.p.x)`, slack minlens `m0+1`/`m1+1`) into `XCoord` — struct2.x 65.99→**63.99** == golden (the f0-left/f2-right weighted-median balance). Verified: instrumented gv-13.0.1 box channel/start/end/raw spline reproduced byte-for-byte for **both** 04 edges; final splines match the `plain`/`json0` golden — Hausdorff ≤0.04 in (SplineSpec, mirror **disallowed**: 04 is TB & unmirrored, asserted), json0 `e,EX,EY` exact (≤0.5 pt) + spline ≤2 pt (OutputSpec, the `getEdgePos` contract). The ~0.5 pt `f2:s` begin-nudge is the documented spline-pipeline ±1 (now absorbed end-to-end). Reference worktree reverted pristine |

### 5.3 Node shapes & labels
| Feature | Status | Test | Notes |
|---|---|---|---|
| Poly shapes: box, ellipse, circle, square, plaintext, none, plain | 🟡 | NodeSizeSpec + StyleSvgSpec | sized & oracle-verified; **box/rect/rectangle/square render as a rectangle `<polygon>` + `poly_inside` box edge-clipping — `10-box` byte-exact; `style=rounded` ⇒ `<path>` with RBCONST=12 corner arcs — `13-rounded` byte-exact (2026-05-29)**; ellipse/circle = `<ellipse>`. Also fixed: svg `id="edgeN"` = AGSEQ index (was latent). Deferred: diamond/polygon/point; rounded corner-radius clamp for tiny boxes |
| `record` / `Mrecord` (layout/sizing) | ✅ | NodeSizeSpec + RecordSpec | **Closed.** `RecordLabel` ports `parse_reclbl` (grammar `f`, `f\|f`, `{…}` orientation toggle, `<port>`, `\`-escapes/hard-space) + `size_reclbl` (leaf = text dimen + PAD `XPAD 4·GAP`/`YPAD 2·GAP`; LR ⇒ Σx/maxy else Σy/maxx; per-line height = exact `fontsize·LINESPACING`, same finding as the 05 vnode) + `resize_reclbl` (min-size even-int split) + `pos_reclbl` + `record_init` (`+1pt` height kluge). `NodeSize` sizes record/Mrecord (no longer `None`). Verified **exact** vs the 04 `dot` golden: struct1 `1.833×0.51389`, struct2 `0.75×0.70278`; node-local field boxes + node centre == golden absolute `rects` to ≤0.05 pt. Record svg field-line *drawing* ✅ (2026-05-17, see §5.4 `svg`); field-port edge endpoints ✅ (§5.2 ports row). HTML-in-record + exotic escape/UTF-8/control = no-corpus deferrals |
| HTML-like labels (table layout) | ⬜ | | M6 |
| `width`/`height`/`fixedsize`/`margin` | ✅ | NodeSizeSpec | fixedsize true/shape, margin `x[,y]`, min-size floor, regular |
| Font metrics: Times/Helvetica/Courier | ✅ | NodeSizeSpec | `textspan_lut` transcribed (gen_font_metrics.py); Times oracle-verified |
| Non-builtin font fallback | 🟡 | FontMetrics | falls back to Times (matches `get_metrics_for_font_family`); not oracle-diffed |

### 5.4 Output writers
| Format | Status | Test | Notes |
|---|---|---|---|
| `dot_json` | ✅ | OutputSpec + AttrEmitSpec + ClusterSpec | `Output.dotJson`: hand-rolled (no serialization dep). name/`%1`/directed/strict/`_subgraph_cnt`/space-`bb`/subgraph objects (§5.2)/node+edge objects/edges. **Full `write_attrs` (2026-05-29):** every object emits its resolved attributes **alphabetically**, skipping empty values *except* `label` (`json.c` rule) — graph attrs (incl. subgraph-declared surfacing at root, e.g. cluster `label:""`), node attrs (`shape`/`style`/`fillcolor`/`tooltip`/…), edge attrs (`color`/`arrowhead`/`weight`/`style`, `label:""` once any edge is labelled; `tailport`/`headport` are just edge attrs). `stoj` `/`→`\/` escape. `_gvid` offset by `_subgraph_cnt`; edge array AGSEQ-sorted. **byte-exact** vs golden 01/06/07 **and 04** (records now emit `shape`); **02/05 objects+edges byte-exact**, their `bb` deferred (02 LR-layout, 05 graph-label bbox space). bb = **integer** box (floor/ceil of `dot_compute_bb`). |
| `json0` | ✅ | OutputSpec + AttrEmitSpec | `Output.json0`: dot_json attrs **merged alphabetically** with the layout keys (node `pos`/`width`/`height`, edge `pos` spline `e,EX,EY `) into one `write_attrs` stream — so the viewer's render path (`renderFormats(dot,["svg","json0"])`) now receives `fillcolor`/`shape`/`style`/… (previously dropped ⇒ unstyled). comma-`bb` = exact float node-extent (`%.5g`). **byte-exact** vs golden 01/06/07/04; geometry ±ε, **strict, no mirror** (06's X-mirror closed 2026-07-11, cf. XCoordSpec) |
| `svg` | ✅ | SvgSpec | `Output`/`Svg.svg`: header/`<svg>`/`viewBox`/flipped-y `translate`/background bit-exact; node `<ellipse>`+centered `<text>` (baseline y from `emit_label`+`yoffset_centerline`, source-derived not fitted); edge `<path d>` from the installed spline + normal-arrowhead `<polygon>` (full `arrow_type_normal0` + `miter_shape` ported 2026-05-17: `delta_tip` miter incl. the SVG `stroke-miterlimit=4` bevel fallback — **byte-identical** to the golden for non-virtual edges; was the long-deferred sub-2px residual). **Record nodes** (2026-05-17): ports `record_gencode`/`gen_fields` — outer box `<polygon>` + inter-field separator `<polyline>`s (LR table ⇒ vertical at child llx; TB ⇒ horizontal at child ury) + per-leaf centred field `<text>`; **byte-identical** to the 04 golden's per-node `<g>` blocks (exact, not ε — fully determined by the ✅ RecordLabel layout). `gvprintdouble` (`%.2f` trimmed). **Graph/edge titles** (2026-05-17): named graph ⇒ `<!-- Title: NAME -->` + graph `<title>`, anon ⇒ neither (`g.name`); edge `<title>` = `\E` (labels.c) = `tail[:port]op head[:port]` where port = `chkPort` `.name` (after first `:`, ⇒ `f2:s`→`s`), the edge *comment* stays portless (emit.c) — gated vs 04 + the corpus (closed the latent 06/07 untested gap). **Bbox precision** (2026-05-17): `Output.bbox` ports `position.c dot_compute_bb` — node-extent only (NORMAL nodes ± lw/rw + rank ht), **no spline, no floor/ceil**; svg `<svg>`/viewBox = ceil'd int canvas, `translate`/bg = the exact float. 04 svg header/transform/background now **byte-exact** vs golden (`translate(4 127.6)`, bg `135.98`). Well-formed + visually-close ε vs golden 01/06/07/04, strict (no mirror). **Arrow miter + true length ported** (2026-05-17): `Arrow` (shared by Svg + Spline) — arrowhead polygons **byte-identical**, and clipping by the real `arrow_length_normal` (≈11.53) made the directed corpus splines byte-exact, so directed `<path d>` + `<polygon>` now match the golden to float-ε. 06 (undirected ⇒ no arrow clip) now matches directly too — its former ≈0.013 in X-mirror residual was closed 2026-07-11 by the `build_ranks` tail transpose. **Styling + emit order** (2026-05-29, StyleSvgSpec, `09-styled` probe): node `fill` (`filled`⇒`fillcolor`/`color`/`lightgrey`, else `none`), `stroke`=`color`, text `fill`=`fontcolor`; edge `stroke`=`color` + `stroke-dasharray` (`dashed`⇒`5,2`/`dotted`⇒`1,5`) + arrowhead in the edge colour. **Emit order corrected to gv's node/edge interleave** (each edge emitted right after its head node is introduced — `a1,b3,a1→b3,a2,…`), previously all-nodes-then-edges (only latent because SvgSpec parses structurally). **`09-styled` svg byte-exact**; unstyled corpus (01/06/07/04/08) unchanged. Styled diagrams now render styled end-to-end (was black-on-none) |
| `MultipleRenderResult` shape (`status/output/errors`) | ✅ | GraphvizSpec | `Graphviz.renderFormats(dot, formats)` (pure, cross-compiled): parse→resolve→emit. `status`/`output` map/`errors` mirror [VizJS.scala:80](viewer/src/main/scala/org/jpablo/graphexplorer/viewer/backends/graphviz/vizjs/VizJS.scala#L80). Malformed DOT / unsupported format → `failure` (reported, not thrown). The M8 call-site seam |

### 5.5 Explicit non-goals (⛔)
- neato/fdp/circo/twopi/osage/sfdp engines
- Output formats other than `dot_json`/`json0`/`svg` (png, pdf, xdot, plain at runtime)
- Image/`imagepath` embedding, custom font files
- Bit-exact coordinate parity with Graphviz

## 6. Risk register
| Risk | Mitigation |
|---|---|
| Tie-breaking divergence (network simplex, mincross) | Exact-match ranks (M2) early; document & test accepted order deviations (M3) |
| Text metrics drift cascades into all coords | Embed AFM tables; verify node sizes (M1) before any layout work |
| Spline routing complexity | Loose ε first; tighten incrementally; `plain` format isolates the stage |
| HTML-like labels scope creep | Treat as its own sub-track in M6; ship without it behind a capability flag if needed |
| ~~NS-optimisation deferred (M2 uses longest-path)~~ | **RETIRED 2026-05-16.** `NetworkSimplex` implemented; `Rank` now uses true NS+TB-balance; corpus ranks unchanged (oracle-verified) + `NetworkSimplexSpec` covers slack/non-unique/weighted cases |
| Reference source ≠ oracle version (tie-break mismatch, unfixable diffs) | §2.4 version-alignment protocol; study only the version-matched worktree |
| Oracle drift on viz-js bump | Pin `@viz-js/viz` 3.14.0; on any bump re-pin source worktree + regenerate golden + diff review |
| ~~XCoord network-simplex non-termination on dense graphs~~ (found by M8 validation 2026-05-29) | **RESOLVED 2026-05-29.** Not cycling (a `maxIter` cap existed) — an **O(V·(V+E))-per-pivot blowup**: cut values were recomputed from scratch for every tree edge (plus a redundant `cutValue(leaving)` recompute), and `propagateTight` was O(V²). On sbt-deps' ~800-node/1234-edge aux graph that's ~10¹⁴ ops ≈ hang. Fixed by porting `ns.c` `dfs_range` + `dfs_cutval`: all cut values in one **O(V+E)** postorder pass over a rooted low/lim tree (reusing children's values), low/lim subtree membership for the entering-edge search, and adjacency-based `propagateTight`. **Byte-identical** cut values ⇒ corpus 140/140 unchanged. sbt-deps XCoord **∞ → 0.49s** (370 pivots, optimal); module-deps renders in 0.9s. Guard: NetworkSimplexSpec dense 400-node/2800-edge case. |

## 7. Progress log
- **2026-05-16** — Plan created. Reference source confirmed available at
  `/Users/jpablo/GitHub/graphviz` (EPL 2.0), clone HEAD `14.1.5-28-g233597cd4`
  — **too new**; must worktree at the viz-js-3.14.0-matched tag (TBD: read
  `Viz.graphvizVersion` in M0). "Clean-room" reframed to "reimplement from
  understanding". `textspan_lut.{c,h}` identified as a direct M1 accelerator.
- **2026-05-16** — M0 step 1 done early: measured `@viz-js/viz` 3.14.0
  bundles Graphviz **13.0.1** (`engines` include dot/neato/fdp/... — scope
  to `dot` confirmed sound; all oracle formats plain/json0/dot_json/xdot/svg
  present). Clone has an exact `13.0.1` tag → reference worktree can be
  pinned immediately. Version unknown is CLOSED before any code written.
- **2026-05-16** — **M0 complete.** `graphviz` cross-module scaffolded
  (CrossType.Full; shared main is platform-neutral, JVM-only oracle harness in
  `jvm/`). Reference worktree pinned: `/Users/jpablo/GitHub/graphviz-1301` @
  tag `13.0.1`. DOT front-end (`dotlang.Ast` + fastparse `DotParser`, custom
  `//`/`#`/`/* */` whitespace) parses the full seed corpus. Oracle capture
  (`oracle/capture.mjs`) froze 6 corpus files × 8 formats into `golden/` with a
  `_meta.json` version stamp; `OracleContractSpec` fails CI if the bundled
  Graphviz ever drifts from 13.0.1. Suite green: 10/10. Module scalacOptions
  relax `-Xfatal-warnings`/`pureFunctions` (tech-debt, §6) — re-tighten
  post-parser. Next: M1 (attribute resolution + `textspan_lut` font metrics).
- **2026-05-16** — **M1 complete.** Font metrics transcribed from the pinned
  `textspan_lut.c` via `oracle/gen_font_metrics.py` → generated
  `metrics/FontMetricsTables.scala` (Times/Helvetica/Courier, EPL-attributed);
  `FontMetrics` ports `estimate_text_width_1pt`. `model/AttrResolver` resolves
  AST → `RGraph` with DOT default-statement scoping/inheritance/merge.
  `layout/NodeSize` ports `poly_init` for ellipse/box/circle/square/plaintext
  (PAD = +16/+8 pt; ellipse spare-height branch; fixedsize/margin/min-size).
  Oracle-gated: every corpus node's width/height matches the `dot` golden to
  **< 0.001 in** (`middle`→0.76226, `node one`→1.28238 vs 1.2824). Records
  deferred to M6 (`nodeSize`→None). Suite green: 21/21. Next: M2 (cycle
  breaking + rank assignment / network simplex) — exact-match ranks vs `json`.
- **2026-05-16** — **M2 complete.** `layout/Rank`: ports `acyclic.c` DFS
  back-edge reversal (roots in node-declaration order) + longest-path
  `init_rank` (minlen-aware, normalised). Oracle-gated via `RankSpec`: rank
  partition recovered from golden node positions (rank-axis by `rankdir`)
  matches **exactly** for 01/02/04/05/06; cycle breaking verified on 05's
  3-cycle and 06's undirected mesh. Deliberate scoped deferrals (PORT.md
  §5.2/§6): network-simplex optimisation + `balance()` (no corpus exercises
  ranking slack; trigger documented), and `rank=same/*` (needs subgraph
  structure → M6 with clusters). 03 ranks computed but exact-match deferred.
  Suite green: 29/29. Next: M3 (mincross / within-rank ordering).
- **2026-05-16** — **M3 complete.** Realised methodology point: the seed
  corpus had ≤1 real node per rank, so it could not test crossing
  minimisation at all → added the first hand probe `07-cross.dot` (forces
  3 crossings, unique 0-crossing optimum). Regenerated goldens: **01–06
  byte-identical** (oracle determinism confirmed); only `07` added.
  `layout/Order` ports `class2` virtual-node chains + `build_ranks` pass-0
  BFS init + `medians`/`reorder` (weighted median) + `transpose` +
  MaxIter/MinQuit/Convergence loop. `OrderSpec` gates on crossing-count
  parity (the objective): 0 across the whole corpus incl. `07` (3→0), and
  per-rank real-node order matches the oracle (mirror allowed). Deviations
  documented (§5.2): pass-0/pass-1 init alternation simplified, flat
  edges/ports/clusters deferred to M6. Suite green: 43/43. Next: M4
  (x-coordinate assignment) — node positions within ε of `plain`/`json0`.
- **2026-05-16** — **M4 (Y) complete.** Investigating `position.c` revealed
  M4 is two problems: Y is deterministic `set_ycoords`; X is just
  `ND_rank` from a **network simplex on an auxiliary graph** (`set_xcoords`
  is one line). Split accordingly. `layout/Coord.yCoords` ports
  `set_ycoords` (ranksep 36pt + half-heights); `CoordSpec` gates rank-axis
  Y tight (≤0.005 in) for label-free TB (01/06/07) — exact. Found & made
  explicit: edge-label graphs (02/05) need Graphviz rank-doubling
  (`ED_minlen*=2`); `CoordSpec` keeps a *deferred-probe* that asserts 05
  stays mismatched so it self-flags when that lands. X deferred to **M4x**
  = the network-simplex kernel — this also fires M2's long-standing NS
  deferral trigger (one solver retires both). Suite green: 48/48.
- **2026-05-16** — **Network-simplex kernel landed (M4x-1).** `layout/
  NetworkSimplex` ports GKNV §2.3 / `ns.c`: longest-path `init_rank`, tight
  feasible spanning tree, cut-value primal pivots (cut values recomputed per
  pivot — correctness over the C's low/lim), normalize, TB balance. `Rank`
  swapped from the longest-path stand-in to true NS (`balance=1`) — **all
  prior oracle tests stay green** (corpus ranks unchanged ⇒ NS verified
  end-to-end on real input), plus `NetworkSimplexSpec` (7) covers the
  slack/non-unique/weighted/disconnected cases the unique-optimum corpus
  can't. **M2's long-standing NS deferral is RETIRED** (§6). Suite: 55/55.
  Next M4x-2: build the X auxiliary graph (`make_LR_constraints` +
  `make_edge_pairs` omega 1/2/8, virtual widths, LR balance) → x coords.
- **2026-05-16** — **M4x-2: X coordinates (partial).** `layout/XCoord`
  ports `create_aux_edges`+`set_xcoords`: per-rank separation edges
  (`rw+lw+nodesep`), per-segment ω-weighted slack nodes (ω 1/2/8),
  virtual half-width = 1+nodesep/2; solved by the proven `NetworkSimplex`,
  then bbox-shifted. `Order.Result` now exposes layout `segments`.
  **Result: 07 (fully constrained → unique optimum) matches the `plain`
  golden exactly, incl. straight columns.** 01/06 have virtual-node slack
  → multiple equal-cost optima; Graphviz's LR_balance (NS balance=2,
  stubbed) centres, our NS takes an extreme. Honest scope: gate 07 exact;
  01/06 are self-flagging deferred-probes (assert deviation, fail when
  LR_balance lands). New deferral row in §6/§5.2. Suite green: 59/59.
  Next: implement LR_balance to close 01/06 (M4x final), or M5 splines.
- **2026-05-16** — **M4x: LR_balance ported; 01/06 root-caused (still
  🟡).** Implemented `ns.c` LR_balance in `NetworkSimplex` (balance=2:
  cutvalue-0 tree edges → enter_edge → shift tail side by slack/2,
  feasibility-guarded). Hypothesis "01/06 need LR_balance" **falsified by
  data**: with it, 07 still exact, all 59 green, but 01/06 unchanged.
  Diagnostic localised the real blocker quantitatively — 01 Graphviz
  solution costs 90 (`a=c=54,b=27,v≈63`), ours 110 (`a=c=v=82,b=27`);
  Graphviz's optimum needs `v−b=36` but our real↔virtual separation
  `minlen=27+10+18=55` excludes it from the feasible region. So the gap
  is the virtual-node separation/width model, not balancing. Recorded as
  a quantified deferral with the concrete next investigation (re-derive
  virtual `ND_lw/ND_rw` and the real↔virtual `make_LR_constraints` width
  at x-coord time, post-`expand_leaves`). Suite green: 59/59.
- **2026-05-16** — **Dedicated M4x-close attempt: narrowed, not closed.**
  Re-read `class2.c`/`make_LR_constraints`/`make_edge_pairs`/`expand_leaves`
  + 01's `dot` spline. Confirmed: chain virtual = `plain_vnode` ⇒
  lw=rw=10; formula `rw(u)+lw(v)+nodesep`; nodesep=18 (07-verified). Our
  `minlen=55` is a faithful transcription. Yet 01's spline shows v≈(63,90),
  b=(27,90) ⇒ Graphviz's effective gap ≈36 (`≈27+9`, i.e. as if nodesep
  is not added for real↔virtual). Contradiction is real and now sharply
  localised: **something mutates ND_lw/ND_rw or the constraint between
  `class2` and the aux solve** (suspects: `compress_graph`, `pos_clusters`,
  `make_leafslots`, or `make_edge_pairs` port handling) — NOT the formula
  I can read, NOT LR_balance. Deliberately did not oracle-fit the constant
  (≡ fudging ε). Next: instrument the real aux graph (verbose viz-js build
  or back-derive from `json` spline knots, then VERIFY the rule on
  02/06/07, not just 01). No code change this turn; 59/59 green.
- **2026-05-16** — **M4x CLOSED via source instrumentation.** Built
  `dot` from the pinned gv 13.0.1 source (brew bison; cmake; core +
  dot_layout/core plugins) with a one-line probe in `make_aux_edge`
  dumping the real aux graph. This **falsified my earlier diagnosis**:
  the b→v separation IS `minlen=55` (we had it right); the bug was the
  edge-pair ω weight. Real model = `virtual_weight()` class table, not
  ω=1/2/8: `t = tbl[class(tail)][class(head)]`, class = ORDINARY /
  SINGLETON(real, ≤1 incident edge) / VIRTUAL; tbl `[[1,1,1],[1,2,2],
  [1,2,4]]`. Verified against instrumented dumps of 01/06/07 (07's
  a1/b3 are singletons → C_SS=2; 01/06 branch nodes → C_EE=1). Fixed
  `XCoord` accordingly; with correct ω, a/c form a flat optimum that the
  already-ported `LR_balance` centres → **01/06/07 all match `plain`
  exactly**. Reverted source instrumentation (reference pristine).
  XCoordSpec gates 01/06/07 exact. Suite green: 59/59. Lesson: 3 source
  reads couldn't find what 1 instrumented build found in ~30 min.
- **2026-05-16** — **M5 increment 1.** `layout/Spline`: route each edge
  tail→virtual-chain→head, clip ends to the node ellipse boundary, `ARROW_
  LENGTH`=10pt gap at a directed head, emit piecewise cubic Bézier.
  Exposed all-node coords (`Coord.rankY`, `XCoord.solveAll`). **07
  matches `plain` exactly** (no virtual nodes ⇒ Graphviz routes straight).
  Found via the oracle: graphs with virtual nodes have Graphviz bowing
  **even short edges** (06 `a→b` exits a's right side) via the box-router
  — so endpoint geometry too is part of the deferred `routesplines`/
  Piecewise box-fit. Honest gate: 07 strict; 01/06 structural + a
  self-flagging deferred-probe. Suite green: 64/64. Next: box-fit
  sub-port (own milestone) or M7 output writers.
- **2026-05-17** — **M5-close attempt: cheap path falsified, box-fit
  confirmed NS-scale.** Tried a Catmull-Rom smooth spline through
  [clip,virtual,clip] and gated on Hausdorff curve deviation (the
  "visually close" objective, not control-point parity). Measured:
  **01 (a→c) 0.2502 in, 06 (a→b) 0.5444 in** — 18–39 px, an order of
  magnitude past a 4 px bound. Root: Graphviz's box-router bows even
  short edges substantially (06 `a→b` ~0.2 in right) around virtual-node
  regions; no smooth curve through the virtual centers approximates that.
  Catmull-Rom also re-parameterised 07's (identical) straight curve,
  breaking its control-point match for no gain. Reverted the experiment
  (back to committed `ce576ac8`: straight legs, 07 exact, 01/06
  deferred-probe). **Conclusion: M5 cannot be honestly closed cheaply;
  the `routesplines`/`Proutespline` box-fit is a real sub-port (own
  milestone).** Negative result committed so the dead end stays shut.
  Suite green: 64/64.
- **2026-05-17** — **M5 CLOSED via source instrumentation (§2.5).** The
  cheap path was already falsified; closed M5 by porting Graphviz 13.0.1's
  *actual* router. Instrumented `routesplines_` (one getenv-guarded probe,
  reverted) to dump the box channel, shortest path and raw spline for
  01/06/07. Ported, in idiomatic Scala: the box channel
  (`completeregularpath` family — tail/head half-boxes, `rank_box`,
  `maximal_bbox` with neighbour bounds, `adjustregularpath`, `checkpath`;
  derived constants MINW=16/FUDGE=4/Splinesep=nodesep÷4 cross-checked
  against the dump), the channel polygon walk, `Pshortestpath` (taut-string
  funnel over the consecutive box portals — the geodesic, verified equal to
  the dump), `Proutespline` (recursive least-squares cubic fit + barrier
  containment + `solve3/2/1`), and `clip_and_install`/`bezier_clip`
  (de Casteljau `Bezier`, ellipse `insidefn` with outline = size+penwidth,
  `arrowEndClip`). **Verification (the §2.5 discipline): the box channel,
  shortest path AND raw spline reproduce the instrumented gv-13.0.1 dump
  byte-for-byte for 01 `a→c`** (the only genuinely-curved corpus edge) — a
  faithful reimplementation, not a curve fit. Diagnostic dispelled a
  confound: 06's 0.34–0.66 in "deviation" was the documented X-mirror
  (XCoordSpec already allows it), not a routing defect; the lone real
  defect was 01 `a→c` (0.25 in). Gate = dense-sample symmetric Hausdorff
  vs `plain`, mirror-aware (whole-drawing, consistent — cannot mask a
  per-edge defect). Result: 01 `a→c` **0.25 → 0.024 in**; 01 `a→b`/`b→c`
  0.017; 07 0.024 (no-virtual-node guard, tight Eps07=0.03; raw spline
  byte-exact, residual is sub-2px endpoint clip — `arrow_length` kept at
  the documented ARROW_LENGTH=10, NOT back-solved from one graph per the
  no-oracle-fit rule). SplineSpec's deferred-probe promoted to the strict
  curve-deviation gate (Eps=0.04 in ≈ 2.9 px, inside the §1 2–4 px band,
  derived from the spec not force-fit). Suite green: **66/66**; graphvizJS
  compiles (shared stays platform-neutral). Reference worktree reverted to
  pristine (`git checkout`; `rm -rf _dbgbuild`). Scope honoured: 02 LR /
  03 clusters / 04 records / 05 edge-labels remain their tracked deferrals.
  Lesson reconfirmed: instrumenting the real gv (M4x's method) beat
  re-reading source — the byte-exact box/path/spline match made the port
  self-evidently faithful.
- **2026-05-17** — **M7 increment 1: `dot_json` + `json0` writers.**
  After M5 closed, the layout is correct but not yet *emitted* in the §1
  contract formats. Added `output/Output.scala` — hand-rolled JSON string
  builders (zero serialization deps; shared stays platform-neutral). Format
  derived directly from the captured goldens (the oracle) and cross-checked
  against `plugin/core/gvrender_core_json.c` (label always emitted, empty
  attrs skipped, `name`=graph id or `%1`): `dot_json` = structure only
  (space-`bb`); `json0` adds computed node `pos`/`width`/`height`
  (comma-`bb`) and the edge spline `pos` string. Exposed the spline's
  arrow-attach point via `Spline.splinesEx`/`ESpline` (Graphviz's
  `bezier` `sp`/`ep`) for the `e,EX,EY ` prefix (head arrow only).
  Subtlety: edge `_gvid` is cgraph **node-traversal** order (each node's
  out-edges), not declaration order — `Output.doc` reproduces it; verified
  identical for directed (01/07) and undirected (06). `OutputSpec` gates
  tolerance-aware (§2.1): graph attrs / `_gvid` / tail / head / label /
  arrow-prefix exact; `bb` / `pos` / `width` / `height` / spline within ε,
  **whole-drawing X-mirror allowed** (06 — same layout-equivalence
  XCoordSpec/SplineSpec already document; not a writer defect). Number
  format ≈ C `%.5g` (last-digit rounding absorbed by ε). Suite green
  **72/72**; graphvizJS compiles. Honest scope: `svg` is increment 2 (its
  own sub-port — shapes/text/path `d`/arrowhead polygon/flipped-y), the
  `MultipleRenderResult` `renderFormats` facade is increment 3 (M8 prep);
  M7 stays 🟡 until those land.
- **2026-05-17** — **M7 increment 2: `svg` writer.** `output/Svg.scala`
  (dependency-free). Header/`<svg>`/`viewBox`/`scale rotate translate`
  (flipped-y)/background polygon are bit-exact (derived from goldens,
  cross-checked vs `gvrender_core_svg.c`). Per node: `<ellipse>`
  (cx,−cy,rx=lw,ry=ht/2) + centered `<text>`. The text baseline `y` was
  the oracle-fit trap (golden −157.8 vs centre −162); resisted hardcoding
  `0.3·fontsize` and instead traced it to source: `labels.c emit_label`
  `p.y = pos.y + dimen.y/2 − fontsize`, `dimen.y = fontsize·LINESPACING`
  (1.20), then `svg_textspan` `+= 0.1·fontsize` → reproduces −157.8
  exactly. Per edge: `<path d="M..C..">` from the installed spline
  (y-negated) + a normal-arrowhead `<polygon>` = `arrow_type_normal0`'s
  `a[1..3]` (tip = `ESpline.ep`, base = tip+û·10, ±perp·0.35·10); the
  `delta_tip`/`delta_base` miter is the **same documented sub-2px M5
  deferral** (honest under the visual ε gate, NOT oracle-fit). Numbers via
  `gvprintdouble` (`%.2f`, trailing-zero trim, near-0→0); `xml_string`
  escaping (`-`→`&#45;` so `a&#45;&gt;b`). `SvgSpec` gates well-formed +
  structural (svg dims/viewBox/titles/labels exact) + ε geometry
  (path/arrowhead Hausdorff ≤3pt), whole-drawing X-mirror allowed (06).
  Suite green **75/75**; graphvizJS compiles. M7 stays 🟡 — only the
  `MultipleRenderResult` `renderFormats` facade (increment 3, M8 prep)
  remains.
- **2026-05-17** — **M7 COMPLETE (increment 3: `renderFormats` facade).**
  `graphviz/Graphviz.scala` — pure, cross-compiled public entry point
  mirroring the viz-js slice the viewer uses: `renderFormats(dot,
  formats)` → `MultipleRenderResult`(`status`/`output` map/`errors`).
  parse (`DotParser`) → resolve (`AttrResolver`) → emit
  (`Output.dotJson`/`json0`/`Svg.svg`). Failures (malformed DOT,
  unsupported format, internal throw) are *reported* as `status:
  "failure"` + `errors`, never thrown — matching viz-js. No scalajs/JVM
  APIs (§3); the viewer keeps consuming the strings via its existing
  `read[SimpleGraph]`/`getEdgePos`/`parseSVG`. `GraphvizSpec` gates:
  corpus → success with all 3 formats byte-identical to the individual
  writers; format-subset honoured; malformed/unsupported → failure.
  Suite green **81/81**; graphvizJS compiles. This is the M8 call-site
  seam — integration is now a one-line flagged swap in the viewer's
  `Graphviz.scala`, viz-js demoted to oracle + fallback. Scope unchanged:
  M6 long-tail (records/clusters/ports/rankdir/edge-labels) remains its
  own milestone; M7 writers are gated for label-free TB (01/06/07) and
  will extend as M6 features land.
- **2026-05-17** — **M8 seam landed (integration behind a flag) +
  data-driven M6 backlog.** Wired `viewer.dependsOn(graphviz.js)` and a
  feature-flagged adapter in the viewer's `Graphviz`: a backend-neutral
  `renderOutputs(dot, formats)` routes through the pure
  `graphviz.Graphviz.renderFormats` when `localStorage
  gx.graphvizEngine == "scala"`, else viz-js (unchanged default +
  fallback + oracle). Downstream (`read[SimpleGraph]`/`getEdgePos`/
  `parseSVG`) is byte-identical for both engines, so it's a true
  call-site swap, not a fork. Viewer Scala.js compiles; default
  behaviour unchanged (flag off). `DifferentialSpec` exercises the
  *full* pipeline only through the public facade: the must-pass
  label-free TB set (01/06/07) renders end-to-end and matches the
  goldens (graph attrs / node & edge sets exact; svg well-formed) — the
  CI-green integration gate (**85/85**). The M6-feature corpus is
  asserted only to *degrade gracefully* (return, never throw — keeps the
  viewer fallback well-defined) and its structural delta vs golden is
  printed: **03 clusters diverge structurally** (node/edge sets — needs
  cluster subgraph semantics), **02/04/05 are structurally correct** and
  diverge only geometrically (edge-labels / ports). This turns the M6
  backlog from guesswork into a measured list and matches the existing
  §5 deferrals exactly. M8 stays 🟡: the integration mechanism is done
  and safe to ship, but full parity on the real `dist/examples`
  diagrams (records/HTML/clusters/rankdir-heavy) is gated behind M6 —
  not faked green. viz-js stays the default until M6 closes the gap.
- **2026-05-17** — **M6 increment: edge-label rank-doubling (structure).**
  First M6 sub-feature, picked because the M8 differential harness
  measured 02/04/05 as structurally-correct/geometry-pending. Ported
  `rank.c` `edgelabel_ranks`: `Rank.hasEdgeLabel(g)` (any edge with a
  non-empty `label`) ⇒ `acyclic` scales every `minlen` by 2, and `Coord`
  uses the compensating ranksep `(GD_ranksep+1)/2` with **int**
  `GD_ranksep` ⇒ 36→18 (verified the type in `types.h`, not assumed).
  Result for 05: real nodes land on `{0,2,4}` with odd label ranks
  reserved — `RankSpec` gates this and contrasts 01 (`{0,1,2}`, no
  doubling); the golden's 7/7/10 edge-`pos` control-point counts
  independently confirm Graphviz routes through exactly those reserved
  ranks. Scope held honestly: the **exact** 05 geometry (Y, spline bow)
  additionally needs the label-vnode *dimensions* (the `make_chain`
  `label_vnode` — `line1\nline2` text **and** the `<b>html</b>` HTML
  label, the latter its own M6 row) plus graph-label bottom space
  (`do_graph_label`); these stay deferred and the CoordSpec 05 probe's
  self-flag comment now names them precisely (assertion unchanged — it
  still correctly mismatches). `OrderSpec` made doubled-rank-aware: empty
  interleaved label ranks are dropped before the oracle compare — the
  same layout-equivalence principle as the mirror allowance, not a
  reverted regression. Suite green **86/86**; graphvizJS compiles.
  §5.2 edge-label row ⬜→🟡.
- **2026-05-17** — **M6: edge-label Y closed (CoordSpec probe promoted).**
  Followed §2.5 to derive the model from the 05 golden before coding:
  back-solving the Y system gave label-vnode full heights 33.60 / 16.80
  and graph-label space 24.80 — i.e. exactly `nLines·14·1.2` per label
  (2-line text → 33.6; the HTML label is one line → 16.8 — its
  table/width complexity is irrelevant to rank-axis height) and
  `1·14·1.2 + 2·GAP` (GAP=4 confirmed in const.h, YPAD=2·GAP in
  macros.h). Ported faithfully: `NodeSize.labelHeightPt` (reuses the M1
  `\n\l\r` line splitter), `Coord` seats the `make_chain` `label_vnode`
  half-height at the mid rank `(rank tail+rank head)/2` and reserves the
  `do_graph_label` root-label space on the labelloc side (default
  bottom). Result: 05 real-node Y = golden within ≤0.00004 in (tol
  0.005). The CoordSpec 05 self-flagging deferred-probe is **promoted**
  to the strict gate (05 added to the main Y-match list) — the same
  promotion pattern as M5/M7, not a loosened ε. Note resisted: the
  `(int)(fontsize·LINESPACING)` truncation in `make_label` (→16) does
  *not* apply to the label-vnode height — the oracle was unambiguous
  that it's the exact 16.8/line, so the exact form was used (derive from
  oracle, don't assume the first source formula found). Suite green
  **87/87**; graphvizJS compiles. §5.2 edge-label row 🟡→✅; HTML-label
  width/table + LR (02) + clusters (03) remain their own tracked rows.
- **2026-05-17** — **M6 `rankdir=LR`: model reverse-engineered, full port
  deferred (honest negative, recorded for the tracker).** Fully derived
  the transform from `postproc.c`: `translate_drawing` rotates every
  point `ccwrotatepf(p, rankdir·90) − Offset`; LR ⇒ `(bb.UR.y−y,
  x−bb.LL.x)`; layout runs with `gv_nodesize(n, flip)` swapping node w/h
  (`ht=width`). Landed the pure `Rank.rankdir`/`Rank.flip` helpers.
  Prototyped the flip + `RankDir.mapPoint` and **measured** the result
  against 02's golden instead of assuming: nodes form the right LR shape
  but the order-axis (post-rotation Y) is off ~0.35–0.47 in — not
  "visually close". Two real blockers surfaced, both from evidence:
  (1) flipping inside `NodeSize.nodeSize` **broke `NodeSizeSpec`** (it is
  the true-size `dot`-oracle contract; gv's flip is a layout-internal
  ND_lw/rw/ht mutation `translate_drawing` restores) — so the swap needs
  a separate layout-orientation size threaded through Coord/XCoord/Spline;
  (2) even so, the canonical X/order simplex must reproduce the
  edge-label-weighted straightening under flip. This is a genuine
  multi-part sub-port, not a transform one-liner. Per the project
  methodology: reverted the contract-breaking `NodeSize` change and the
  incomplete `RankDir`, kept the suite green (**88/88**) and graphvizJS
  compiling, and recorded the precise model + blockers here rather than
  shipping a fake-green LR gate or a loosened ε. Next session executes
  LR from this entry (the M5-style "plan in the tracker" pattern). 02
  stays LR-deferred; its `go` edge-label rank-doubling is ✅.
- **2026-05-17** — **M6 04 ports/compass: reframed via recon (records
  sub-track), scoped & oracle-identified.** The M8 differential harness
  reported 04 "structure ok", but recon shows 04's corpus is entirely
  `shape=record` and its ports are record *field* ports
  (`struct1:f0`, `struct2:b:n`) — so 04's geometry is gated behind the
  **records** sub-port, not bbox-compass (which has no corpus example).
  Same necessary-not-sufficient lesson as LR: the harness's structural
  check masked a deferral dependency. Records is a milestone-sized
  recursive sub-track (PORT.md §6 anticipated this): `parse_reclbl`
  (shapes.c:3380) record grammar + `record_init` (:3687) field-text
  sizing (reuses the M1 `FontMetrics`) + recursive box packing +
  `record_path` (:64) port anchors. **The oracle is ready and exact**:
  the 04 `dot` golden echoes `width`/`height` + per-field
  `rects="x0,y0,x1,y1 …"` and per-edge `pos`, so each stage (parse →
  field rects → node size → port-anchored endpoints) is independently
  gatable. Per methodology: did not start a large recursive port at the
  tail of a long session; recorded the precise scope, gv entry points
  and ready oracle in §5.2/§5.3 for a focused next session. Suite
  unchanged & green (**88/88**); no fake gate.
- **2026-05-17** — **M6 records (layout/sizing) CLOSED — exact.** First
  real chunk of the records sub-track. Followed §2.5: back-solved the 04
  `dot` golden *before* coding and verified the model reproduces it (incl.
  the subtle bits: per-line leaf height is the **exact** `fontsize·
  LINESPACING` not `make_label`'s `(int)` truncation — same call the 05
  edge-label vnode made; the `record_init` `height += 1pt` kluge; PAD =
  `XPAD 4·GAP` / `YPAD 2·GAP`; `{}` toggles orientation, top-level
  `LR=!realflip`). `RecordLabel` ports `parse_reclbl` +
  `size/resize/pos_reclbl` + `record_init`; `NodeSize` now sizes
  record/Mrecord (the M1-deferred `None` is retired). Result is
  byte-exact: struct1 `1.833×0.51389`, struct2 `0.75×0.70278` (vs the
  `dot` golden; NodeSizeSpec now *includes* them, no longer deferred),
  and every node-local field box + node centre == the golden absolute
  `rects` to ≤0.05 pt (`RecordSpec`). Recon paid off twice: it caught
  that "04 ports" was really records (avoiding a wrong-target port), and
  the pre-derived oracle made the implementation first-try exact. Suite
  green **90/90**; graphvizJS compiles. §5.3 record row ⬜→✅. Remaining
  record work tracked separately: field-port edge endpoints (§5.2 ports,
  increment 2) and record svg field-line drawing (M7-svg follow-up);
  HTML-in-record + exotic escapes stay no-corpus deferrals.
- **2026-05-17** — **M6 ports: model threaded + emitted (🟡).** Recon
  caught a model gap before any geometry work: `node:field:compass` was
  parsed by the AST (`NodeId.port`) but **silently dropped** by
  `AttrResolver`, so 04's two `struct1:f0→struct2:a` /
  `struct1:f2:s→struct2:b:n` edges both collapsed to portless
  `struct1→struct2` (and, being parallel, merged in `Spline`'s
  `(tail,head)` map). Fixed the foundation: `REdge` gains
  `tailPort/headPort: Option[ast.Port]` (**additive, default None** ⇒
  every portless edge is byte-identical, suite stays green),
  `AttrResolver` carries `NodeId.port`, and `Output` emits dot_json/json0
  `headport`/`tailport`. Gated structurally vs the 04 `dot_json` golden:
  the edge port set is exactly `{(struct1,struct2,f0,a),
  (struct1,struct2,f2:s,b:n)}` (91/91; graphvizJS compiles; 01/06/07
  JSON unaffected — no ports). Honest scope: this is the model/emission
  layer; geometric field-anchored endpoints + parallel-edge `Spline`
  de-merge + port-box clip are the next increment (oracle ready: 04
  `dot`/`plain` per-edge `pos`). §5.2 ports row ⬜→🟡. Same recon
  dividend as records: the gap was found and fixed cheaply instead of
  debugging wrong geometry later.
- **2026-05-17** — **M6 ports: `PortAnchor` resolver (record_port +
  compassPort).** Ported `compassPort` over `RecordLabel.fieldBox`:
  no-compass/`_`/`c` ⇒ field-box centre + `clip=true` (visible endpoint =
  post-clip box boundary); `n/s/e/w/ne/…` ⇒ constrained side/corner point
  + `theta`, `clip=false` (that point *is* the endpoint). Verified
  node-local against the 04 golden, isolated from node placement (same
  technique as RecordSpec rects): struct2 `b:n` head anchor == the golden
  `e,` endpoint **exactly** (≤0.05 pt); struct1 `f2:s` tail == golden
  start within ≤1 pt — and the ~0.5 pt residual is precisely the
  `beginpath`/`endpath` ±1 nudge (the spline pipeline's, *not* the
  resolver's), so it's gated honestly with that explained tolerance, not
  a fudge. no-compass `f0`/`a` resolve to the correct field-box centre
  exactly + assert `clip=true` (their visible endpoint needs the
  next-increment clip). Suite **93/93**; graphvizJS compiles. §5.2 stays
  🟡 — remaining is the genuinely deep Spline-core piece (box channel
  through the port boxes + no-compass clip-to-field-box + parallel-edge
  `Spline` key de-merge), scoped with the 04 `dot`/`plain` `pos` oracle
  for a focused next session.
- **2026-05-17** — **M6 ports CLOSED — 04 lays out + routes end-to-end
  (§2.5 instrument-and-port).** One getenv-guarded probe in
  `make_regular_edge` dumped, for **both** 04 edges, the resolved
  tail/head port (`side`/`p`/`theta`/`constrained`/`clip`), the full
  `P->boxes` channel, `P->start`/`P->end` and the raw `routesplines`
  spline. The dump **falsified the "clip the spline to the field box"
  framing**: Graphviz routes record ports through the *same* box-channel
  router with three deltas — (1) start/end come from `compassPort` +
  `resolvePort`/`closestSide` (a `_`/no-compass port is *dynamically*
  resolved to the field side closest to the other node, → constrained,
  `clip=false`), (2) the endpoint tangents are constrained (θ → `evs`
  into `Proutespline` — our `proutespline` already took `ev0/ev1`, just
  always `(0,0)`), (3) the ellipse shape-clip is skipped. Ported, idiomatic:
  `RecordLabel.pos_reclbl` field `sides`; `compassPort`/`resolvePort`/
  `closestSide`; the `beginpath`/`endpath` side box + ±1 nudge and the
  `record_path` pbox fallback (`struct2:b:n` — b has no TOP ⇒ side 0 ⇒
  field box clipped to node height, no nudge); constrained-tangent
  `proutespline`; `clipInstall(tailClip/headClip)` skipping the shape
  clip on a `clip=false` port. **Second defect the dump's node coords
  exposed:** `make_edge_pairs` also reads `ED_*_port.p.x` — ported the
  integer-truncated port x-offset into `XCoord` (slack minlens
  `m0+1`/`m1+1`, `m0=(int)(headport.x−tailport.x)`); `Order.Result`
  gained `segOwner` so each segment finds its edge's ports. struct2.x
  65.99→**63.99** = golden exactly (f0-left vs f2-right weighted-median
  balance) — without it the spline endpoints sat 2 pt off, a wrong
  *placement* masquerading as "visually close". Discipline: gated on the
  **golden**, not the probe; the instrumented box channel/start/end/raw
  spline reproduce byte-for-byte for both edges; final splines match
  `plain`/`json0` — SplineSpec Hausdorff ≤0.04 in with **mirror
  disallowed** (04 is TB & unmirrored — verified, asserted, not assumed),
  OutputSpec json0 `e,EX,EY` exact (≤0.5 pt) + spline ≤2 pt (the viewer
  `getEdgePos` contract). Parallel-edge de-merge: `Spline` re-keyed by
  `g.edges` index; every consumer (Output.doc/json0/dot_json, Svg,
  SplineSpec) correlates by index — additive, 01/06/07 byte-identical.
  No fake gate, no loosened ε, no oracle-fit constant (the `make_edge_
  pairs` int formula is the faithful source rule, cross-checked on both
  edges + the instrumented dump). Suite **95/95**; graphvizJS compiles;
  reference worktree reverted pristine (`git checkout`; `rm -rf
  _dbgbuild`). §5.2 ports + parallel/multi-edge rows ⬜/🟡 → ✅. Remaining
  M6: LR (02), 03 clusters, record svg field-line drawing, self-loops.
- **2026-05-17** — **M7-svg follow-up: record field-line drawing CLOSED —
  byte-exact.** With records (✅ layout) + ports (✅) done, the last
  record sub-item was the *drawing*. Ported `record_gencode` + recursive
  `gen_fields` (shapes.c) into `Svg.svg`: a record node emits the outer
  box `<polygon>` (`gvrender_box`, LL/UL/UR/LR/LL), then per table the
  inter-child separator `<polyline>`s (LR ⇒ vertical at `child.b.LL.x`
  spanning `child.lly..ury`; TB ⇒ horizontal at `child.b.UR.y` spanning
  `llx..urx` — exactly the C `AF[]`), then per leaf its centred field
  `<text>` (reusing the existing `emit_label` baseline `−(cy+dimY/2−
  fs+0.1·fs)` at the **field-box** centre). Non-record nodes keep the
  `<ellipse>` path unchanged (additive — 01/06/07 byte-identical).
  Boxes come straight from the ✅ `RecordLabel` root (node-local,
  un-klugd size) + node centre, so no new geometry. Gated **byte-
  identical** (not ε): both 04 record node `<g>` blocks == the viz-js
  golden's char-for-char (verified by extraction + diff). Honest scope:
  the graph `<title>`/`Title:` comment, edge `<title>` port suffix
  (`struct1:f0->struct2:a`) and bbox float precision (we int-ceil
  translate/bg vs gv's 2-dp) are **pre-existing svg gaps for any
  named/ported graph — NOT record-specific** (SvgSpec's `<ellipse>`-only
  `NodeRe` never tested them; 07 "cross" has the same untested title
  gap); recorded in §5.4 as a separate follow-up, not folded in here
  (one focused commit). Edge path/arrow numbers stay the documented
  sub-2px M5/M7 arrow-miter residual (within ε). Suite **96/96**;
  graphvizJS + viewer compile. §5.3 record row's "svg field-line drawing
  = M7-svg follow-up" → ✅; §5.4 `svg` row notes records + the remaining
  generic-svg gaps. Remaining M6: LR (02), 03 clusters, self-loops;
  remaining svg: graph/edge `<title>` + bbox 2-dp precision.
- **2026-05-17** — **svg graph/edge titles (closes the latent 06/07
  gap).** Continuing the deferred generic-svg follow-up. Traced the
  exact rule in source (not guessed): `svg_begin_edge` →
  `strdup_and_subst_obj("\E", e)` (labels.c) ⇒ edge `<title>` =
  `t_str[:tp]` + `->`/`--` + `h_str[:hp]` where `tp/hp = ED_*_port.name`
  = `chkPort` `.name` (utils.c) = the raw port spec **after its first
  `:`** (else whole) — so `struct1:f2:s` ⇒ port name `s`, while json0
  keeps the full `f2:s` (two genuinely different fields, now both
  modelled: `REdge.tailPortName`/`tailPortStr`). The edge *comment*
  stays portless (`emit_edge` uses bare `agnameof`). Named-graph ⇒
  `<!-- Title: NAME -->` + graph `<title>` (anon `%1` ⇒ neither). Found
  & fixed a real latent bug: 06 "mesh"/07 "cross" are *named* and their
  goldens carry the title, but our Svg never emitted it — SvgSpec's
  `<ellipse>`-only `NodeRe`/header regexes never tested it, so it sat
  green-but-wrong. SvgSpec corpus loop now asserts the `Title:` comment
  + graph `<title>` for **every** corpus graph (01 anon ⇒ none; 06/07
  named), and a 04 test gates the two ported edge `<title>`s
  (`struct1:f0->struct2:a`, `struct1:s->struct2:n`) + portless comment.
  Additive (no geometry); 04 svg now diverges from golden **only** by
  the tracked bbox 2-dp precision + the documented sub-2px M5/M7
  arrow-miter residual. Suite **97/97**; graphvizJS + viewer compile.
  §5.4 `svg` row updated; sole remaining svg item = `Output.bbox` float
  precision (cross-format: dot_json/json0/svg `bb`, its own commit).
  Remaining M6: LR (02), 03 clusters, self-loops.
- **2026-05-17** — **bbox precision CLOSED — byte-exact across all 3
  formats.** The deferred cross-format item. Source-traced (not guessed)
  `position.c dot_compute_bb` (root): graph bb = **node-extent only**
  (NORMAL nodes' `ND_coord ± ND_lw/ND_rw`; y from rank `ht1/ht2`),
  **no spline extent, no floor/ceil** — the splines are channel-bounded
  so gv deliberately omits them. The oracle then showed the three
  formats *disagree by design*: `-Tdot`/`json0` `bb` keep the **exact
  float** (`0,0,131.98,123.6`) while `dot_json` floor/ceils to the
  **integer** box (`0 0 132 124`), and svg uses a ceil'd **int canvas**
  (`width/height`/viewBox) but the **exact float** for `translate`/
  background. Rewrote `Output.bbox` to the exact node-extent (dropped the
  old spline-union + floor/ceil that the ε gates had tolerated); `dotJson`
  re-applies floor/ceil; `json0` + `Svg` use the exact value; `Svg` now
  *shares* `Output.bbox` (removed the duplicated, divergent inline
  computation). Result: `bb` is **byte-exact** vs the golden for the
  whole corpus in all three formats, and 04's svg header/transform/
  background match char-for-char — previously the only non-arrow 04 svg
  divergence. 01/06/07 unchanged (their extents are integer ⇒ exact ==
  the old floor/ceil; the ≥ε gates now pass at dev 0). New byte-exact
  gates: OutputSpec `bb` (dot_json int / json0 float) ×4, SvgSpec 04
  header/transform/bg ×1. Suite **97→102**; graphvizJS + viewer compile;
  no instrumentation needed (pure source trace + oracle measurement).
  04 svg now diverges from golden **only** by the global documented
  sub-2px M5/M7 arrow-miter residual (within ε; not 04-specific).
  Remaining M6: LR (02), 03 clusters, self-loops.
- **2026-05-17** — **M6 `rankdir=LR`: blocker (1) CLOSED, blocker (2)
  sharply quantified (honest negative, real progress).** Re-instrumented
  gv 13.0.1 (`translate_drawing`/`map_point` probe, reverted) to dump the
  **canonical** (pre-transform) coords + `Offset` + canonical bb + final
  coords for 02 (LR) and 01 (TB control). This nailed the model exactly:
  layout runs TB with `gv_nodesize(n, flip)` (LR ⇒ node w/h **swapped**),
  then `map_point` = `ccwrotatepf(p, rd·90) − Offset`; LR Offset =
  `(−cbb.UR.y, cbb.LL.x)` ⇒ `final = (cbb.UR.y − y, x − cbb.LL.x)`
  (reproduced 02's `start/middle/end` final coords + bb from the dump
  byte-exact). Ported §7 **blocker (1)**: `NodeSize.layoutSize`
  (`flip ? swap(w,h) : nodeSize`) threaded through Coord/XCoord/Spline;
  `nodeSize` untouched (true-size oracle). Because `layoutSize ==
  nodeSize` when not flipped, **every TB test stays byte-identical**
  (102→**106/106**, +4 RankDirSpec; 01/06/07/04/05/03 unchanged) — the
  safe-additive property held. Measured the result vs the 02 golden
  (not assumed): the **rank axis (final X) is now within ~3 pt** (gated
  as progress) — the layout-orientation size + transform are correct.
  §7 **blocker (2)** persists and is now precisely root-caused: the
  canonical **order axis** (XCoord under flip) doesn't reproduce gv's
  straightening — gv aligns `start`/`middle` at canon x≈46 via the
  `weight=2` edge + the `go` label-vnode; ours 45 vs 18 ⇒ final Y off
  7–34 pt (not visually close). Closing it needs edge `weight` in the
  XCoord ω (the documented M5+ deferral, which risks the
  instrument-won M4x ω contract) **plus** the edge-label vnode's X under
  doubled ranks — itself multi-part, beyond this focused commit.
  Per methodology: shipped the safe infrastructural progress + a
  **self-flagging deferred-probe** (RankDirSpec asserts the order-axis
  still deviates ⇒ fails-when-fixed), no fake gate, no loosened ε,
  reference worktree reverted pristine. §5.2 LR row ⬜→🟡. Remaining
  M6: LR order-axis (blocker 2), 03 clusters, self-loops.
- **2026-05-17** — **Arrow-miter residual CLOSED (svg-scoped).** The
  sub-2px `delta_tip`/`delta_base` arrowhead residual deferred since
  M5/M7. **Source-traced, not guessed** (`arrows.c` `arrow_type_normal0`
  + `miter_shape`): the normal head's tip is shifted by `delta_tip =
  P3 − P` where `P3` is the stroke line-join (miter) apex of the two
  arrow-base→tip segments, with the SVG `stroke-miterlimit=4` **bevel
  fallback** (midpoint of P1/P2) when exceeded. Ported `miterShape` +
  `arrowNormal0` into `Svg` and hand-verified byte-exact vs the 07 golden
  *before* wiring (delta_tip ≈ (0,−1.5135) reproduced the measured 1.52 pt
  shift exactly). Result: **07 arrowheads byte-identical** to the golden
  (no virtual nodes ⇒ exact spline ⇒ exact arrow base direction); 01's
  straight-edge arrowhead byte-identical too; the curved `a→c`/04 port
  edges now ≤0.5 pt (was ~1.5–2) — the remainder is purely the **upstream
  M5 spline-endpoint feed** into `u` (`Spline.clipInstall`'s nominal
  `ARROW_LENGTH` clip + `delta_base`-shortened attach), a distinct
  spline-pipeline item deliberately left out to keep this commit
  svg-scoped and off the M5 Hausdorff gates. `arrowsize`/`penwidth`
  threaded (corpus defaults ⇒ 10/1). New gate: SvgSpec asserts 07's 3
  arrowhead polygons **byte-identical**; the corpus ≤ε loop now passes
  with a far smaller residual (Eps comment corrected — the miter is no
  longer the deferral). Reference worktree untouched (pure source trace +
  numeric oracle check, no instrumentation). Suite **106→107**;
  graphvizJS + viewer compile. Remaining M6: LR order-axis (blocker 2),
  03 clusters, self-loops; remaining spline: the `clip_and_install`
  arrow attach (`delta_base` + true arrow length) — its own item.
- **2026-05-17** — **Spline arrow-attach: true `arrow_length` ⇒ directed
  corpus byte-exact (M5/M7 residual fully closed).** Followed the
  arrow-miter commit's own breakout item. Source-traced `arrows.c`
  `arrowEndClip`→`arrow_length`→`arrow_length_normal`: the spline is
  trimmed by `full_length − penwidth/2` where `full_length` is the
  `arrow_type_normal0` returned `q.x` (the miter-extended length) — for
  the defaults **≈11.53 pt, not the nominal `ARROW_LENGTH` 10** that M5
  deliberately kept (per the then-correct no-oracle-fit rule; now it's a
  faithful port, not a fit). Extracted `layout/Arrow` (miterShape +
  normal0 + lengthNormal), shared by `Svg` (polygon, de-duplicated from
  the prior commit) and `Spline.clipInstall` (`elen = Arrow.lengthNormal
  (penwidth, arrowsize)` replacing the hard-coded 10). **Measured result
  (not assumed):** every directed corpus edge spline is now **byte-exact**
  vs `plain` — 07 = 0.00000 in (×3), 04 ports ≤0.00003, and 01 `a→c`
  (the M5 curved showcase) **0.024 → 0.00002 in**. The nominal-10 was the
  *sole* remaining endpoint error source. 06 unchanged (undirected ⇒ the
  `g.directed` clip is skipped; its ≈0.013 in is the documented X-mirror,
  not arrow-related). Gates tightened to lock it: `Eps07` 0.03→0.005,
  new `EpsExact`=0.005 byte-exact gate for the directed corpus (01/07/04),
  04 spline gate Eps→EpsExact. `ep`/json0 `e,EX,EY` unaffected (captured
  pre-clip). Svg-/Spline-scoped, additive; pure source trace + numeric
  oracle check (no instrumentation; reference worktree untouched). Suite
  **107→109**; graphvizJS + viewer compile. Lesson: the long-tolerated
  "sub-2px" residual was never noise — it was one missing model term
  (stroke-miter arrow length); a constant axial offset always is.
  Remaining M6: LR order-axis (blocker 2), 03 clusters, self-loops.
- **2026-05-17** — **Self-loops CLOSED — byte-exact end-to-end.** Added
  the first new corpus probe since `07-cross`: `08-selfloop` (`a->a` +
  `a->b`, one feature per file, §2.3). Re-ran `oracle/capture.mjs`:
  01–07 goldens **byte-identical** (oracle determinism reconfirmed), 08
  frozen. Source-traced the whole self-edge path: `makeSelfEdge`→
  `selfRight` (no-port: a 7-point / 2-cubic curve bowing right of the
  node by `rw + (i+1)·nodesep`, `sgn=+1`, `sizey` from the dotsplines.c
  rank-position rule — minrank ⇒ `y(r)−y(r+1)`), routed in a new
  `Spline` pass keyed by the g.edges index (self-loops don't rank, so
  they're cleanly excluded from acyclic/order and handled apart). The
  spline came out **byte-exact on the first run** (the prior commit's
  true `arrow_length` makes the loop's clipped end exact too). A second,
  non-obvious piece the oracle exposed: 08's golden `bb` width is 72,
  not the 54 node-extent — `position.c make_LR_constraints` enlarges
  `ND_rw` by `selfRightSpace` (`SELF_EDGE_SIZE`=18, no-port) and
  `dot_compute_bb` sees it. Ported that into `Output.bbox` (the shared
  bb): a self-looped node's right extent grows +18/loop ⇒ 08 `bb`
  byte-exact across dot_json/json0/svg. Gates added: SplineSpec (08
  spline byte-exact + loop-shape), OutputSpec (08 bb + json0 self-loop
  `pos`), SvgSpec (08 canvas + edges). Additive — portless/non-self
  graphs byte-identical (01–07 green). Pure source trace + numeric
  oracle (no instrumentation; reference worktree pristine). Suite
  **109→114**; graphvizJS + viewer compile. Ports-on-self-edges
  (`selfTop/Left/Bottom`) stay a documented no-corpus deferral.
  Remaining M6: LR order-axis (blocker 2), 03 clusters.
- **2026-05-17** — **LR blocker (2) half-closed: edge `weight` → XCoord
  ω.** Threaded the originating edge's `weight` attr into the
  `make_edge_pairs` slack weight (`w = ω-class × ED_weight`), via the
  `Order.Result.segOwner`→`realEdges` map already added for ports.
  Faithful port (was the documented "× userWeight = M5+" deferral);
  **default weight 1 ⇒ 01/06/07 byte-identical** (XCoordSpec — the
  instrument-won M4x ω contract — stays green; suite 114/114). Measured
  effect on 02: the `weight=2` `start→middle` edge now **aligns** `start`
  and `middle` on the canonical order axis (was x 45 vs 18, now 18 vs 18
  — matching gv's `start≡middle`), a concrete piece of §7 blocker (2).
  The remaining ~25–34 pt order-axis error is the **edge-label vnode's X
  under flip** (the `go` label injects an order-axis virtual node our
  canonical X/mincross doesn't place like gv) — a genuine standalone
  sub-part, not closeable in this commit without a deeper mincross/
  vnode-X port. Per methodology: shipped the safe additive progress,
  narrowed the RankDirSpec self-flagging probe's narrative (assertion
  unchanged — order axis still deviates ⇒ still fails-when-fixed), no
  fake gate, no loosened ε. Pure source trace; reference pristine.
  graphvizJVM 114/114; graphvizJS + viewer compile. **This is the
  honest progress wall for LR this session** (the label-vnode-X-under-
  flip sub-port is the next discrete step). Remaining M6: LR
  label-vnode-X-under-flip, 03 clusters.
- **2026-05-17** — **03 clusters: recon reframes it (major de-risk),
  scoped — honest session-end wall.** Before starting the "hardest part
  of M6", did the records/ports-style recon-first. **Key finding: the
  pinned viz-js 3.14.0 oracle does NOT lay out clusters** — 03's
  `plain`/`dot`/`json0` carry `pos="0,0"`, `bb="0,0,0,0"` throughout.
  So 03 is **not** a recursive cluster-layout port; per §1 (match
  viz-js *strings*) it is a **structural model+emit** task with zero
  geometry. Derived the exact target from the dot_json golden:
  `_subgraph_cnt=3`; `objects` lists the 3 subgraph objects first
  (`cluster_0` nodes=[a1,a2] edges=[a1→a2]; `cluster_1` nodes=[b1];
  anon `{rank=same}`→`%7` nodes=[a0,b0]) then the 6 nodes; node `_gvid`
  offset by `_subgraph_cnt`; cluster objects carry `label`. Measured
  our gap: `_subgraph_cnt=0`, no subgraph objects, node `_gvid`
  unoffset — because `AttrResolver`/`RGraph` is **flat** (no subgraph
  tree, the long-standing M1 simplification). Closing 03 = an additive
  cluster/subgraph-tree in the resolved model + `Output` emission
  (safe: non-clustered corpus stays `_subgraph_cnt=0` ⇒ byte-identical)
  — foundational and milestone-sized. Per the project methodology
  (precedent: records/LR §7), recorded the precise scope + exact oracle
  structure + the model-level blocker in §5.2 for a focused next
  session rather than starting a foundational refactor at the tail of a
  long, 12-commit session. **This is the genuine progress wall**: both
  remaining items (LR label-vnode-X-under-flip; 03 subgraph-tree model)
  are deeper multi-part sub-ports, not safe focused session-tail
  commits. Suite green (114/114); graphvizJS + viewer compile;
  reference worktree pristine. Recon itself committed (the reframe —
  "geometry-free structural task", not "hardest recursive layout" — is
  the de-risking dividend).
- **2026-05-29** — **03 clusters: structural model + `dot_json` byte-exact —
  the "instrumented-gv" blocker dissolved by oracle-probing.** The 2026-05-17
  recon had scoped 03 as "additive subgraph-tree model **+** an
  instrument-derived ownership rule" and flagged the node→subgraph ownership
  partition as *"not inferable… needs an instrumented-gv `agfstnode(sg)`
  dump"*. Reading `plugin/core/gvrender_core_json.c` first showed
  `write_nodes(sg)` emits **raw `agfstnode(sg)` with no dedup** — i.e. the
  per-subgraph membership is *already visible* in ordinary `-Tjson` output, so
  no C build was needed: a handful of **probe DOT files through the
  version-matched oracle** (`@viz-js/viz` == gv 13.0.1, already in
  package.json) nailed every rule empirically. Cracked: **(1)** ownership —
  a `rank`-constraint subgraph evicts its nodes from any *cluster* list
  (plain subgraphs stay additive), and an evicted tail drops its edge from the
  cluster; **(2)** anonymous `%N` = `counter*2+1` over unnamed-root + every
  keyless edge + anon subgraphs in parse order (id.c `idmap`) ⇒ 03's three
  cluster edges tick to 3 ⇒ `%7`; **(3)** root `label:""` via gv `write_attrs`
  (skip-empty-**except-label**); **(4)** clustered graphs get a sentinel
  `bb="0 0 0 0"` because this viz-js bails on cluster layout. Landed additively:
  `RGraph.subgraphs`/`graphAttrKeys` (AttrResolver keeps what `walk` discarded)
  → `Output` emits subgraph objects first (preorder gvid), `sgCnt`-offset node
  gvids, AGSEQ-sorted edge array. **03 `dot_json` byte-exact** (ClusterSpec);
  DifferentialSpec 03 flips `nodes=DIFF edges=DIFF` → `nodes=ok edges=ok`.
  Non-clustered corpus byte-identical (`_subgraph_cnt=0`); suite **114→118**;
  graphvizJS + viewer compile; reference worktree pristine (read-only). The
  instrument-and-port recipe (§2.5) stayed in its box — probing the oracle is
  the cheaper first move when the datum is observable in a supported format.
  **Deferred (tracked §5.2/§5.4):** `json0` cluster-label geometry
  (`lheight`/`lwidth`/`lp` — viz-js emits a buggy *partial* layout for 03, not
  clean zeros) and svg cluster boxes; `rank=same` *layout* constraint (03
  needs none). Remaining M6: LR label-vnode-X-under-flip, HTML-like labels,
  `rank=same` layout, `json0`/svg cluster geometry.
- **2026-05-29** — **Full attribute emission in `dot_json`/`json0` — the
  M8-critical styling path.** The writers previously dropped *every* attribute
  except `label`, so a `fillcolor`/`shape`/`style` diagram rendered **unstyled**
  through the Scala backend (byte-exact layout, no colours). Ported gv
  `write_attrs` (`gvrender_core_json.c`): each object emits its resolved
  attributes **alphabetically**, skipping empty values *except* `label`
  (`json.c`), with the `stoj` `/`→`\/` escape. Nodes always carry `label`
  (default `\N`); edges carry `label` (default `""`) once *any* edge is
  labelled; `tailport`/`headport` are ordinary edge attributes (which is why
  04's port-only edges already sorted right). Graph attrs sort alphabetically
  too (fixed 02's `bgcolor`/`rankdir` order) and surface subgraph-declared keys
  at the root. For `json0` the layout keys (`pos`/`width`/`height`) merge into
  the *same* alphabetical stream — so the viewer's actual render format
  (`renderFormats(dot,["svg","json0"])`) now receives styling. Gated
  (AttrEmitSpec): **04 `dot_json` byte-exact** (records now emit `shape`);
  02/05 objects+edges byte-exact (their `bb` deferred — 02 LR, 05 graph-label
  bbox); 02 `json0` carries the style attrs; 01 unchanged. Suite **118→123**;
  graphvizJS + viewer compile. Additive — no geometry touched. This is the
  single most M8-practical fix in the tail: styling now flows end-to-end.
- **2026-05-29** — **SVG styling + gv emit-order interleave (`09-styled`
  probe).** Completes the M8 styling path end-to-end: the svg writer was
  black-on-none regardless of attrs, so styled diagrams rendered unstyled even
  though the layout was right. Added a hand-written styled probe (methodology
  §2.3), re-captured goldens (**verified all 8 existing goldens byte-identical**
  — only the new `09-styled/` + `_meta` timestamp changed; viz-js determinism
  confirmed). Ported gv node styling (`filled`⇒`fill`=`fillcolor`/`color`/
  `lightgrey`; `stroke`=`color`; text `fill`=`fontcolor`) and edge styling
  (`stroke`=`color`; `dashed`/`dotted`⇒`stroke-dasharray`; arrowhead in colour).
  The probe also surfaced a **latent emit-order bug**: gv interleaves nodes and
  edges (each edge emitted right after its head node is introduced —
  `a1,b3,a1→b3,…`), while the port emitted all nodes then all edges. Only
  latent because SvgSpec parses structurally; `09`'s byte-exact gate caught it.
  Refactored `Svg.svg` into the gv node/edge traversal. **`09-styled` svg
  byte-exact**; unstyled corpus (01/06/07/04/08) byte-identical. Suite
  **123→126**; graphvizJS + viewer compile. Styled diagrams now render styled.
- **2026-05-29** — **`rank=same` layout — byte-exact, the last common
  *layout* feature.** Ported `collapse_sets` (class1.c) as
  `Rank.rankConstraintLeader`: union-find merges each rank-constraint set to
  one representative, the network-simplex solve runs on the collapsed leaders,
  and leader ranks expand back to every member. Key design point — acyclic and
  the working edges `Order` builds its virtual chains from stay on the
  **original** nodes; only the NS solve collapses (Order needs `mid→b`, not
  `mid→leader`). Additive: identity without rank constraints. `11-ranksame`
  probe forces a real change (`a`: rank 1 → 2 to join `b`); **all of ranks,
  positions, `dot_json`/`json0`/`svg` byte-exact** first try — the collapse was
  the whole job, Order/Coord/XCoord placed the rest exactly. The probe also
  surfaced a latent bug: a rank-only `%N` subgraph must **omit** `label` unless
  `label` is a declared graph attr (`write_attrs` skip-empty-except-label over
  the root's attr dict) — 03's cluster-declared label still reaches its `%7`,
  but 11's doesn't. Suite **128→133**; graphvizJS + viewer compile. Remaining:
  the `min`/`max`/`source`/`sink` *extreme-rank* pin (merge done, no corpus).
- **2026-05-29** — **Root graph label (`do_graph_label`) — byte-exact
  (non-widening).** Cracked the geometry by probing three label widths through
  the oracle: `bb_width = max(node_extent, text_width + XPAD)` and lp.y =
  `GAP + labelBoxHeight/2`; `lheight`/`lwidth` are `%.2f`, `lp` is `%.5g`. For
  the common case (label narrower than the drawing ⇒ no re-centering): added
  `NodeSize.labelWidthPt`; `Output.bbox` now reclaims the label-reserved space
  Coord already shifts nodes by; `json0` emits `lp`/`lwidth`/`lheight` merged
  alphabetically into the root `write_attrs` stream; `Svg` renders the centered
  single-line label `<text>`. Snapped a sub-epsilon FP bb artifact (the
  `±pad` round-trip leaves ~1e-15 where gv has 0). `12-glabel` probe:
  `dot_json`/`json0`/`svg` **byte-exact**. Suite **133→138**; graphvizJS +
  viewer compile. ⬜ follow-ups (all understood, no blocker): label **wider**
  than drawing ⇒ global X re-centering (`bb=max(node,text+16)`, nodes shift
  `(Δ)/2`); multi-line + custom-fontsize graph labels; top `labelloc`.
- **2026-05-29** — **M8 real-diagram validation — the corpus-vs-reality gap,
  measured.** Ran the app's *shipped* example diagrams
  (`viewer/src/main/resources/examples/`) through the Scala facade **and**
  viz-js, structurally diffing node/edge sets. **Result: structure is correct
  everywhere.** data-structures (records), finite-state-machine (LR + edge
  labels), groups (clusters), html (HTML labels), logo (styling), shapes (60
  exotic shapes) all **MATCH** the viz-js node/edge sets — the parser /
  attribute resolver / subgraph-cluster model / emitters handle every real
  input; the known gaps (edge labels, HTML, LR, exotic-shape *rendering*) are
  geometry-only and don't corrupt structure. **The one hard finding:
  `sbt-project-dependencies` (36 nodes / 99 edges) HANGS** — pinpointed to
  `XCoord.xCoords` (`Rank`/`Order` finish; the aux-graph network simplex
  loops). A **non-termination robustness bug** that would freeze the viewer,
  completely invisible to the small oracle corpus. This reprioritizes the
  backlog: the NS hang jumps ahead of edge-labels/LR (a freeze is worse than a
  layout gap). Recorded in §6 risk register as **top priority**. Diagnostic
  harness was scratch (absolute paths + oracle side-dir) — removed after
  capturing the findings; suite stays 140/140.
- **2026-05-29** — **Fixed the XCoord network-simplex hang (M8's top
  finding).** Not an infinite loop — an O(V·(V+E))-per-pivot **blowup**: every
  cut value recomputed from scratch per tree edge (comment even flagged it:
  *"correctness over speed; the graphs here are tiny"*), a redundant
  `cutValue(leaving)` recompute in the search, and an O(V²) `propagateTight`.
  Fine for the 13-file corpus (tiny), ~10¹⁴ ops on a real 800-node aux graph.
  Ported `ns.c` `dfs_range` + `dfs_cutval`: rooted **low/lim** tree, all cut
  values in ONE O(V+E) postorder pass reusing children's values; low/lim
  subtree membership replaces the O(V²) `componentOf` in the entering search;
  `propagateTight` walks the tree adjacency (O(V+E)). **Cut values are
  byte-identical**, so pivot decisions / ranks / x-coords are unchanged —
  corpus **140/140 green**, no geometry moved. Perf: sbt-deps XCoord **∞ →
  3.7s → 0.49s** (the propagateTight O(V²)→O(V+E) fix was the 7.5×), 370 pivots
  (optimal, not capped); module-dependencies (213n) renders in 0.9s. Regression
  guard added (dense 400-node NS). **Note** a *separate* inefficiency surfaced:
  `renderFormats` recomputes the full layout ~7× (each of dot_json/json0/svg,
  and each consumer, re-runs Rank/Order/XCoord/Spline) — memoizing the layout
  per graph would cut sbt-deps' full render 2.7s → ~0.5s. Tracked, not a hang.
- **2026-07-06** — **Layout memoization — the ~7× recompute the NS-hang fix
  surfaced.** `renderFormats` emits dot_json/json0/svg, and each internally
  calls `Output.bbox` + `Spline`, so the pure per-graph stages (Rank NS,
  mincross, XCoord NS, Coord, spline routing) ran ~7× on one graph. Added a
  size-1 identity cache (`GraphMemo`, keyed by `RGraph` reference — same
  instance flows through a whole render) around `Rank.ranked`, `Order.order`,
  `Coord.rankY`, `XCoord.xSolve`, `Spline.splinesEx` (each split into a thin
  memoized entry + unchanged `*Impl`). Pure caching ⇒ **corpus 141/141
  unchanged**, byte-exactness untouched. `synchronized` compute makes
  concurrent *different*-graph access merely miss (never torn/wrong); a no-op
  on single-threaded Scala.js; only one graph's layout retained. Full 3-format
  render: sbt-project-dependencies **2.7s → 0.35s** (7.7×), module-dependencies
  **0.93s → 0.16s** (5.8×). Scoped to within-render redundancy — a re-render
  (new parsed `RGraph`) recomputes, which the viewer caches at its own level.
- **2026-07-06** — **"How far from done" audit + edge-label recon (un-blocks
  the last hard layout item).** M8 validation established structure is 100%
  correct on real diagrams; remaining work is **geometry/rendering** in 3
  buckets: (a) edge labels + rankdir=LR, (b) HTML-like table labels, (c) ~40
  exotic shapes (shapes.dot). Cracked (b→a): the edge-label vnode is
  **asymmetric** (`lp.x = edgeX + labelWidth/2`; edge routes through the left
  reference, label extends right by `labelWidth`) — derivable from `json0`
  `lp` probes, **no gv instrumentation**, and the SAME vnode that blocks LR
  ⇒ one focused port closes edge labels + LR together (§5.2 rankdir row). Honest
  completion estimate: **HTML labels is the one genuine long pole** (a parse +
  table-layout + render engine — its own sub-project; §6 already suggests a
  viz-js fallback flag); edge-labels/LR = one focused session; exotic shapes =
  bounded but many. Not one push; no architectural work left — all geometry.
- **2026-07-06** — **Edge labels — straight TB case byte-exact (increment 1).**
  Acting on the recon: `Spline.labelPositions` computes each labelled edge's
  `lp = labelVnode.x + labelWidth/2` at the mid rank (the vnode from
  `XCoord.solveAll`, keyed by g.edges index). `json0` emits `lp` (alphabetical,
  after `label`); `Svg` renders the edge label `<text>` at `lp` inside the edge
  `<g>` (same single-line baseline as node/graph labels). Probe `14-edgelabel`
  (`a→b[label]; b→c`): **dot_json/json0/svg all byte-exact.** Also fixed a
  **pre-existing Coord bug** the probe exposed: intermediate *virtual* ranks of
  a spanning/doubled edge get half-height 0.5 (`ND_ht=1`) — was 0, causing a
  systematic 1pt Y drift on any graph with a virtual-only rank (dense corpus
  never had one, so 01/05/06/07 unaffected — still byte-exact). Suite
  **143→145**; graphvizJS + viewer compile. ⬜ increment 2: the **asymmetric
  label vnode** (`rw = labelWidth` in XCoord/Spline) so the label reserves
  order-axis space against a rank neighbour — closes branches + rankdir=LR
  (finite-state-machine). Straight labels with no right-neighbour don't need it.
- **2026-07-07** — **Edge labels increment 2 — asymmetric label vnode (node
  positions byte-exact).** Ported `class2.c label_vnode`: a label vnode is
  asymmetric — `ND_lw = nodesep`, `ND_rw = labelWidth` (`dimen.x`; flip swaps
  with `dimen.y`) — so it reserves order-axis space and pushes its rank
  neighbour. `Coord.labelVnodeWidths` (vnode name → labelWidth) feeds asymmetric
  `rw`/`lw` into `XCoord.make_LR_constraints` (`rw(u)+lw(v)+nodesep`) and Spline
  bounds. **Safe by construction:** `rw==lw==half` for every non-label node, so
  the arithmetic is identical unless a label vnode is present ⇒ 01/06/07/14
  provably unmoved (corpus 145→148 green). `15-elbranch` (`a→b[WIDE]; a→c`):
  **node positions byte-exact** — `b`/`c` now spread to fit the label (was
  ignoring it). ⬜ increment 3: the label vnode's own x (`lp` off ~21pt) + the
  spline routing around it need `make_edge_pairs`'s label port-offset
  (position.c) — closes branch/LR `lp`+splines. Straight labels (14) already
  fully byte-exact.
- **2026-07-07** — **Edge labels increment 3 — diagnosed, hit a genuine
  `LR_balance` wall.** Measured 15-elbranch's rank-1 layout: the port's label
  vnode `__v0_1` lands at x=**27** (aligned with `b`), gv at ~**48.5**
  (`lp` 45.27 vs 66.73). Root cause is NOT a missing `make_edge_pairs` label
  offset (the first guess): the `a(63)→vnode→b(27)` straightening is a **flat
  optimum** over `[27,63]`, and the port's NS picks the *endpoint* while gv's
  **`LR_balance` centers** the vnode (nudged by the separation against the
  `a→c` virtual). So increment 3 = an `LR_balance` flat-optimum-centering
  subtlety **inside the correctness-critical aux-graph solve** — matching
  gv's exact position needs either an instrumented-gv aux-graph dump or a
  careful `LR_balance`/asymmetric-separation study. Deferred as a focused,
  well-rested task (rushing the NS silently risks the whole port's
  byte-exactness). Increments 1 (straight, byte-exact) + 2 (branch node
  positions byte-exact) stand; the residual is only the label *text* x + its
  spline on branch/LR edges.
- **2026-07-07** — **Edge labels increment 3 — aux-graph traced; residual
  RE-LOCATED from the NS to the spline router. Three faithful NS/aux fidelity
  fixes landed (corpus-neutral, 148/148).** Went back into increment 3 with
  the gv 13.0.1 source (`/Users/jpablo/GitHub/graphviz-1301`, exact oracle
  version) instead of guessing. Read the real `ns.c:768 LR_balance`,
  `position.c:214 make_LR_constraints` + `:325 make_edge_pairs`,
  `class2.c:20 label_vnode`, and `mincross.c:1804` ω-table. **Landed three
  faithful ports** (all keep corpus byte-exact — the affected coords aren't in
  any golden, so they're fidelity-only today):
  1. **`LR_balance` rewrite** — replaced my component-shift-**with-revert-hack**
     by gv's exact `rerank(down-node subtree, ±δ/2)` (down node = smaller
     `ND_lim`); gv needs no feasibility revert because the direction guarantees
     the tight edge loosens (0→δ/2) and `f` tightens (δ→δ/2). Strictly better
     code even if corpus-neutral.
  2. **Odd-rank `nodesep=5`** (`position.c:226`, `sep[i&1]`): with edge labels,
     gv shrinks same-rank separation on the odd (label) ranks 18→5. Was missing.
  3. **`ROUND` not `ceil`** for aux minlens (`make_aux_edge`, `:190`).
  **Instrumented my own aux graph** for `15-elbranch` (temp NS stderr trace):
  weights come out `a→v0=1`, `v0→b=2` — **byte-exact to gv's ω-table**
  (`table[ORD][VIRT]=C_EE=1`, `table[VIRT][SING]=C_VS=2`); the asymmetry is
  real, not a bug. The port's x-solve reaches the **global weighted-length
  optimum** (objective 72: `v0=b=27`, `v1=c=99`). The spline waypoints I'd been
  reading as gv's vnode centres (`48.46`, `85`) imply objective ~107 — **higher
  than optimal**, which a correct NS + cutvalue-0-only `LR_balance` can't
  produce. ⇒ **those are Bézier control points offset by the label/spline
  router (`dotsplines`), not the NS coordinates.** So the increment-3 residual
  (branch/LR `lp` ~21pt off + its spline) is **not in the aux-graph solve at
  all** — the solve is optimal — it's in the spline-around-label offset stage.
  Closing it byte-exact still needs an instrumented-gv `ND_coord.x` dump to
  separate solve-position from spline-offset; that's the heavy path. Increments
  1 (straight, byte-exact) + 2 (branch node positions byte-exact) + these three
  fidelity fixes stand. Net: the earlier "flat-optimum in `LR_balance`"
  diagnosis is **superseded** — the NS is faithful and optimal; the residual
  moved one stage downstream.
- **2026-07-07** — **Convex builtin polygon shapes (12 shapes, byte-exact).**
  Ported `poly_init` vertex generation + sizing (shapes.c) into a new
  `Polygon` module: SQRT2 fit-in-ellipse → `1/cos(π/sides)` fit-in-polygon
  inflation → sector-angle vertex gen (with distortion/skew/orientation) →
  re-derive final bb from vertex extents → rescale. `NodeSize` routes
  diamond/triangle/invtriangle/trapezium/invtrapezium/parallelogram/pentagon/
  house/invhouse/hexagon/septagon/octagon through it (shared `polyMetrics`
  front-end so the layout size and the drawn vertices stay consistent); `Svg`
  draws periphery-0 vertices as a `<polygon>` (translate by node centre, negate
  y, close). **10 single-node probes (16–25) byte-exact** on dot_json + svg —
  covers orientation-45 (diamond), 180 (inv\*), odd sides (triangle),
  distortion (house −0.64, trapezium), skew (parallelogram 0.6), plain n-gons
  (pentagon/hexagon/octagon). Three output-layer fixes fell out and are gated
  by the new probes:
  1. **dot_json omits empty `"edges"`** — gv drops the array entirely for an
     edgeless graph (was always emitting `"edges": []`).
  2. **bb quantization = `ROUND`, not floor/ceil** — gv ROUNDs each GD_bb
     corner (dot_json) and `ROUND(pageSize+2·margin)` the svg canvas
     (emit.c:1288). floor/ceil only ever matched because no prior corpus max
     had a fractional in (0, .5); triangle 61.291 → 61 (not 62) exposed it.
  3. **snap near-integer bbox extents** — a polygon size through sqrt/trig
     carries ~1e-13 noise; harmless except when it straddles the rounding
     boundary (house maxY 36.0000001). Snap-to-nearest-int within 1e-6 keeps
     genuine fractionals (triangle 49.6) untouched. Suite: graphvizJVM 178,
     viewer 42, JS compiles. ⬜ deferred: edges INTO polygons (poly_inside /
     poly_path clipping), special-option shapes (note/tab/folder/box3d/
     cylinder, SBOL set, star), circle/square regular variants beyond ellipse/
     box, Mdiamond/Msquare/Mcircle diagonals, peripheries≥2.
- **2026-07-07** — **Edges into polygon nodes: `poly_inside` clip (byte-exact).**
  Ported `poly_inside` (shapes.c) so edge splines clip to the polygon boundary
  instead of the ellipse/box fallback. `Polygon.init` now also emits the
  **outline** periphery (periphery-0 pushed out by penwidth/2 along each vertex
  bisector — `poly_init`'s peripheries/outline loop); `Spline.insideFn` gains a
  polygon branch using `same_side` (shapes.c:371) against that outline: a point
  is inside ⇔ it's on the node-centre's side of every outline edge (order-
  independent, so the full loop equals gv's optimised segment walk bit-for-bit;
  the `≥0` half-plane test matches so the bezier binary-clip converges to gv's
  exact endpoint). Two probes byte-exact: **26-diamondedge** (vertical clip
  through a diamond vertex, −71.7) and **27-polymix** (triangle→hexagon +
  triangle→diamond branch — angled clips on slanted outline edges). Guarded by
  `Polygon.descOf` so ellipse/box clipping is untouched (corpus 178→183 green,
  JS compiles). ⬜ still deferred: non-default penwidth outline, LR/flip vertex
  rotation, `poly_path` box routing (only matters for multi-segment splines
  through a polygon's port), special-option shapes.
- **2026-07-07** — **`doublecircle` (ellipse peripheries=2, byte-exact).**
  `ShapeKind` gains a `peripheries` count (doublecircle ⇒ 2); `nodeSize` grows
  the final bb by `2·GAP·(peripheries−1)` (poly_init ellipse branch: bb → 2·P
  with `P += GAP` per ring); `Svg` draws `peripheries` concentric ellipses from
  the inner label-fit ring outward (18, 22). `NodeSize.peripheriesOf` resolves
  the shape default + explicit `peripheries` attr. Edge clipping needs no change
  — the node size already IS the outer ring, so the ellipse `insideFn` clips
  there. **28-doublecircle** byte-exact (svg + dot_json), corpus 183→186, JS
  compiles. ⬜ deferred: polygon peripheries (doubleoctagon/tripleoctagon — the
  bisector-offset ring draw), filled multi-periphery fill rules.
- **2026-07-08** — **HTML-like labels: parser + text labels (byte-exact).**
  New `html` package: `HtmlParser` (XML-ish tokenizer + recursive parse →
  `HtmlLabel` = text block or table; handles `<b>/<i>/<u>/<s>/<sub>/<sup>/
  <font>` styling, `<br/>`, entities, `<table>/<tr>/<td>`) and `HtmlLayout`
  (`size_html_txt` port). The parser's `html` flag is now preserved through
  `Attrs` (`htmlKeys` set, `isHtml`) from the already-existing `idHtml` lexer
  rule. `NodeSize` sizes an HTML text label from its parsed content box, then
  reuses the SAME poly_init PAD+fit — so `<hello>` is byte-identical to
  `"hello"` (confirmed: both rx=30.35). `Svg` renders HTML text left-anchored
  (`text-anchor=start`) with per-run font attrs; the baseline reuses the
  quoted-label placement, minus 1pt when the block is **non-simple**
  (`size_html_txt` `simple` flag: bold/italic/mixed-font sets
  `yoffset_centerline=1`, emit_htextspans/svg_textspan:453). Also: dot_json
  omits an empty `edges` array — already handled — and escapes `/`→`\/`.
  Probes byte-exact (svg + dot_json): 30-htmltext `<hello>`, 31-htmlbold,
  32-htmlitalic, 33-htmlfont (`<font color>`), 34-htmlmulti (`<br/>`
  multi-line). Suite: graphvizJVM 195, JS compiles. ⬜ next: table layout
  (`size_html_tbl`/`pos_html_tbl`) — parser already builds the table tree.
- **2026-07-08** — **HTML-like labels: table engine (byte-exact).** Ported
  `size_html_tbl` / `size_html_cell` / `pos_html_tbl` / `pos_html_cell`
  (htmltable.c) into `HtmlTableLayout`: cell size = content + 2·(cellpadding +
  cellborder); table box = (ncols+1)·spacing + 2·border + Σ colWidths (and the
  row analogue); grid positions place each cell box, content centred in the
  border+pad inset. `Svg.htmlTable` draws cell borders + centred content
  (recursing for nested tables), then the outer table border last (gv emit
  order); cell text reuses `htmlText` centred at the cell's content box. Also:
  `plaintext`/`none`/`plain` now draw **no shape border** (Svg) and clip edges
  as a **box** with no penwidth (Spline `insideFn`; they are `sides=4`,
  `peripheries=0`). Probes byte-exact (svg + dot_json): 35-htmltable1 (single
  cell), 36-htmltable2 (2×2 grid), 37-htmltableel (table inside the default
  ellipse), 38-htmltableedge (two plaintext table nodes + a clipped edge).
  Suite: graphvizJVM 213, viewer 42, JS compiles. HTML labels now cover a
  byte-exact core: text (plain/bold/italic/font/multi-line) + tables
  (single/multi-cell, on-ellipse, edge-connected). ⬜ deferred: colspan/rowspan,
  cell `bgcolor`/`align`/`valign`/`port`, `<img>/<hr>/<vr>`, `sub`/`sup`
  vertical offset, non-default per-cell fonts inside tables.
- **2026-07-08** — **HTML labels: cell/table `bgcolor` + `border=0` (byte-exact).**
  `Svg.htmlTable` now fills a table-bgcolor polygon behind the cells and a
  per-cell bgcolor polygon (fill only, no stroke) before each cell border
  (gv emit order). `border=0`/`cellborder=0` already fell out of the layout
  (cell border 0 ⇒ no polygon, table border 0 ⇒ no outer box; the size uses the
  smaller insets). Probes byte-exact: 39-htmlbgcolor (`<td bgcolor>`),
  40-htmlnoborder (`border=0 cellborder=0`). Suite: graphvizJVM 219, JS
  compiles. ⬜ deferred: cell `align`/`valign` (TD attr → span alignment),
  colspan/rowspan, `<img>/<hr>/<vr>`, `sub`/`sup` offset, gradient fills.
- **2026-07-08** — **HTML labels: cell `align` (byte-exact).** `HtmlSpan.align`
  is now `Option` (`None` inherits); `htmlText` takes an explicit `alignWidth`
  (the cell content area, or the text box for a standalone label) + a default
  align, and justifies each line within it (left = area left, right = area
  right − line, centre = line-centred) — matching `emit_htextspans`. Cell text
  inherits the `<td align>` attr. Probe byte-exact: 41-htmlalign (a narrow
  `align=left` cell in a column sized by a wider sibling → content pinned to the
  area's left edge). Suite: graphvizJVM 222, viewer 42, JS compiles. **HTML
  labels now cover a broad byte-exact core** (24 gated cases): text
  (plain/bold/italic/font/multi-line), tables (single/multi-cell, nested,
  on-ellipse, edge-connected), bgcolor, border variants, and cell alignment.
  ⬜ deferred: colspan/rowspan, valign, cell `port`, `<img>/<hr>/<vr>`, sub/sup
  vertical offset, gradient fills.
- **2026-07-08** — **HTML labels: colspan/rowspan (byte-exact).** Ported
  `processTbl`/`findCol` (grid assignment: cells placed row-major at the
  leftmost free column that fits the colspan, skipping rowspan-occupied cells)
  and `set_cell_widths`/`set_cell_heights` (CSS-style span distribution:
  single-span cells set the column/row minimum, then spanning cells widen their
  columns/rows evenly if wider than the span + internal spacing) into
  `HtmlTableLayout`. Cell boxes span `colStart(col+colspan)` /
  `rowStart(row+rowspan)`. Probes byte-exact (svg + dot_json): 42-htmlcolspan
  (`colspan=2` header over 2 cells), 43-htmlrowspan (`rowspan=2` side cell),
  44-htmlspanmix (rowspan + colspan together — `findCol` skips the
  rowspan-occupied column). Suite: graphvizJVM 231, viewer 42, JS compiles.
  HTML labels now cover **30 byte-exact gated cases**. ⬜ deferred: valign,
  cell `port`, `<img>/<hr>/<vr>`, sub/sup vertical offset, gradient fills.
- **2026-07-09** — **HTML labels: cell `valign` (byte-exact).** `Svg.htmlTable`
  now positions each cell's content box within its (taller) content area by the
  `<td valign>` attr: `top` ⇒ content top at the area top (contentCy =
  contentBox.ury − contentH/2), `bottom` ⇒ content bottom at the area bottom,
  `middle` (default) ⇒ centred. Content height comes from `HtmlLayout.size`
  (text or nested table). Probes byte-exact (svg + dot_json): 45-htmlvaligntop,
  46-htmlvalignbot (an `x` cell beside a 3-line `a/b/c` cell → baseline shifts
  to the area top/bottom). Suite: graphvizJVM 237, viewer 42, JS compiles. HTML
  labels: **34 byte-exact gated cases**. ⬜ deferred: cell `port` (edge → cell),
  `<img>/<hr>/<vr>`, sub/sup vertical offset, gradient fills, row/table-level
  valign inheritance.
- **2026-07-09** — **HTML labels: cell `port` (byte-exact TB).** Edges can now
  target a specific `<td port="name">`. `HtmlTableLayout.cellPortBox` looks up
  the port cell's box; `PortAnchor.resolve` falls back to it for HTML nodes;
  `Spline.htmlPortEnd` routes the endpoint like the record **dyna** port — pick
  the cell side closest to the other endpoint, aim at its midpoint with the ±1
  begin/endpath nudge and a constrained tangent (`clip=false`). Since the table
  is centred on the node, the cell box doubles as the node-local field box.
  Probes byte-exact (svg + dot_json): 47-htmlport (`a:p1 -> b`, tail exits the
  cell bottom → (26.5, −78)), 48-htmlporthead (`a -> b:p2`, head enters the cell
  top). Record ports unaffected (guarded on `isHtml`). Suite: graphvizJVM 243,
  viewer 42, JS compiles. HTML labels: **38 byte-exact gated cases**. ⬜ deferred:
  compass on cell ports (`:p:n`), non-TB port sides, nested-table cell ports,
  `<img>/<hr>/<vr>`, sub/sup offset, gradient fills.
- **2026-07-10** — **HTML labels: compass on cell ports (byte-exact, natural
  dirs).** `Spline.htmlPortEnd` now honours a compass on a cell port
  (`a:cell:n`): compassPort maps `n/s/e/w` + corners to the exact cell edge
  point + outward tangent, plus the 1-unit begin/endpath nudge and a constrained
  tangent (`clip=false`); `c`/`_`/absent fall back to the dyna closest-side.
  Probes byte-exact: 50-htmlports (`a:p1:s -> b`, tail exits cell bottom),
  49-htmlportheadn (`a -> b:p2:n`, head enters cell top). ✅ the compass POINT
  resolves for all 8 directions; the SVG spline is byte-exact for the **natural**
  directions (tail-south / head-north — no obstacle). ⬜ against-grain compass
  (e.g. tail-north, which loops around the node) resolves the point but needs
  node-as-obstacle routing for the byte-exact loop; `e/w` on internal cells
  likewise route around. Suite: graphvizJVM 249, viewer 42, JS compiles. HTML
  labels: **42 byte-exact gated cases**. ⬜ still deferred: obstacle-routed
  compass, nested-table cell ports, `<img>/<hr>/<vr>`, sub/sup offset, gradients.
- **2026-07-10** — **HTML labels: sub/sup, nested-cell ports, hr/vr, gradient
  fills (byte-exact).** Cleared the tail:
  - **sub/sup** — `<sub>`/`<sup>` emit `baseline-shift="sub"|"super"` (same font
    size + baseline; the non-simple −1pt offset already applied). 51-htmlsubsup.
  - **nested-table cell ports** — `cellPortBox` now recurses into nested tables,
    offsetting the found inner-cell box by the accumulated content-box centres.
    Resolution gated by a unit test (inner centred cell ⇒ centre ≈ 0); the
    spline THROUGH the nested structure isn't byte-exact (routing class).
  - **`<hr/>`/`<vr/>`** — parser tracks row/column rule boundaries; layout emits
    the rule y/x (`rowStart(b)+space/2`, `colStart(b)−space/2`); Svg draws the
    degenerate black polygon (HR full table width; VR full height minus the
    bottom gap). 52-htmlhr, 53-htmlvr.
  - **gradient bgcolor** — `bgcolor="c0:c1"` emits a `<defs>` linearGradient
    (left→right across the box, doc-wide `l_N` id) + `fill="url(#l_N)"`; solid
    otherwise. Table + cell via a shared `bgFill`. 54-htmlgradient.
  Suite: graphvizJVM 262, viewer 42, JS compiles. HTML labels: **51 byte-exact
  gated cases** + the nested-port resolution unit test. ⛔ genuinely deferred
  (not isolated adds): obstacle-routed edges (against-grain compass loops, `e/w`
  on internal cells — needs general spline obstacle avoidance) and `<img>`
  (external image files — can't gate byte-exact). The HTML label engine is
  otherwise complete.
- **2026-07-10** — **Obstacle-routed edges: against-grain compass port
  (byte-exact).** An against-grain TOP-side tail port (`a:cell:n -> b` with b
  BELOW) exits the cell top and must loop around the node. Ported `beginpath`'s
  TOP construction (splines.c:419): three boxes — `b0` above the node, `b` down
  the go-left/right side (chosen by port.x vs node.x), and the `maximal_bbox`
  clamped copy (make_regular_edge) — threaded into the port box channel via
  `End.top/portY/goLeft` + a `topBoxes` builder. Turned out to be **purely a
  spline problem** (the layout shift — node a x=27→34 to make room — already
  falls out of the PortAnchor x-coord offset). Two fixes closed it byte-exact:
  the 3-box channel, and **dropping boxes that `checkpath`'s overlap-repair
  collapses to zero area** (the clamped maximal_bbox fully overlaps the side box
  → degenerate → `buildPolygon` was pinching the channel and rejecting the
  correct left-bulge spline). 55-htmlporttailn byte-exact. Records + all
  existing edges unaffected (topBoxes only fires for against-grain compass; the
  degenerate-filter is a no-op when no box collapses). Suite: graphvizJVM 265,
  viewer 42, JS compiles. HTML labels: **52 byte-exact gated cases**.
  ⬜ remaining: `e/w` on internal cells (same obstacle mechanism, LEFT/RIGHT side
  box), `<img>` (external files — out of scope).
- **2026-07-10** — **HTML labels: `<img>` + FIXEDSIZE cells (byte-exact
  layout).** A `FIXEDSIZE="TRUE"` cell's box IS its `WIDTH`×`HEIGHT` (points) —
  the content size is ignored (`size_html_cell` sets sz=0 for a fixed cell), so
  an `<img>` cell lays out byte-exact from the DOT alone (no file read needed;
  viz-js emits no `<image>` without the file either). `HtmlParser` now tolerates
  `<img>` (contributes no text); `HtmlTableLayout` sizes a fixed cell to
  width×height. Probes byte-exact (svg + dot_json): 56-htmlimg (single fixed img
  cell 50×40), 57-htmlimgmix (fixed img cell + text cell). Suite: graphvizJVM
  271, viewer 42, JS compiles. HTML labels: **54 byte-exact gated cases**.
  ⛔ genuinely out of scope: the image FILE render (`<image>` element needs the
  external file's pixel dimensions — an I/O dependency); `e/w` compass on an
  *internal* cell (gv resolves the blocked-side port through internal-cell
  special-casing that diverges from the documented side construction).
- **2026-07-10** — **Raster image render: `<image>` element for HTML `<IMG>`
  cells (byte-exact).** Reframed the previously-"out of scope" image FILE render:
  graphviz can't read the file in the sandbox, but it doesn't need to — the
  natural size is caller-supplied metadata (viz-js's `images` render option),
  and only *that* triggers an `<image>` element (probed: no `images` option ⇒ no
  `<image>`, ever). Modelled the metadata as `RGraph.images: Map[src→ImageDim]`
  (mirrors the option), threaded through `HtmlLayout`/`HtmlTableLayout` sizing
  and `Svg`. Derived rules from gv source + oracle: the drawn box = `(int)(natural
  × 72/96)` — **truncated** to whole points because `size_html_img` stores an
  integer `box` (a 50pt image ⇒ 37pt, not 37.5); the img cell's content = that
  drawn box, then standard plaintext-HTML node sizing (`max(54,dw+2·7.92) ×
  max(36,dh+2·3.96)`, ROUND-quantized) wraps it — the same path text/table
  labels already use. The `<image>` attrs (`gvloadimage_core.c`: `width=UR.x−LL.x`,
  `height=UR.y−LL.y`, `x=LL.x`, `y=−UR.y`) print via C `%g` (6 sig-figs, strip
  zeros) — a new `g6` formatter, distinct from the `%.2f` `gvprintdouble` used
  for path/polygon coords. Parser now yields `HtmlLabel.Image(src, scale)` for an
  img-only cell / bare-image label. Capture harness reads a `<name>.images.json`
  sidecar (fresh viz instance per image file — viz-js caches sizes by name).
  Byte-exact (svg + dot_json): 58-htmlimgnat (natural 72×36 cell), 59-htmlimgrow
  (img + text cells in a row), 60-htmlimgfrac (50×34 ⇒ truncation to 37×25).
  Suite: graphvizJVM 280, viewer 42, JS compiles. HTML labels: **57 byte-exact
  gated cases**. ⬜ remaining image work: `SCALE="TRUE"` aspect-fit + centering
  (image smaller than a FIXEDSIZE content box — exercises `g6`'s fractional
  path, e.g. `26.4`/`-40.2`) and the node-level `image=`/`shape=image` attribute
  (ellipse/box fit via `poly_inside`, the `x="3.51219"`-style coords).
- **2026-07-10** — **HTML `<IMG SCALE="TRUE">` aspect-fit + centre (byte-exact).**
  Ported `gvrender_usershape` (gvrender.c:670): the target box starts as the cell
  content box; `SCALE="TRUE"` fits the image preserving aspect using the *smaller*
  of the two axis scales (`s = min(pw/iw, ph/ih)`), then centres it (imagepos
  "mc") in whichever axis it ends up smaller (`b.LL += (p−i)/2`, `b.UR −= …`).
  Key realisation: the fit is **invariant to the image's absolute unit** — the
  `iw` factor cancels in `iw·min(pw/iw, ph/ih)` — so the raw natural pt size
  feeds the fit directly (no 72/96 DPI factor, and *not* the truncated drawn
  size, whose truncation would break proportionality: `nat54 → 40 ≠ 40.5`). This
  generalised the increment-1 emit (default/FALSE still = content box, correct
  when the image ≥ the box, i.e. every natural/non-fixed cell). Byte-exact (svg +
  dot_json): 61-htmlimgscale (72×36 in a 50×40 cell ⇒ 44×22), 62-htmlimgscalefrac
  (20×60 tall image ⇒ 14.6667×44 @ 38.6667 — the fractional `g6` path), 63-
  htmlimgscaleup (40×40 enlarged to 54×54, horizontally centred @ x=24). Suite:
  graphvizJVM 289, viewer 42, JS compiles. HTML labels: **60 byte-exact gated
  cases**. ⬜ remaining image work: node-level `image=`/`shape=image` (ellipse/box
  fit via `poly_inside`, `x="3.51219"`-style coords); `SCALE=WIDTH/HEIGHT/BOTH`
  and non-centre `imagepos` (single-axis scaling — the fit no longer unit-cancels,
  so these need the exact `gvusershape_size_dpi` value first).
- **2026-07-10** — **Node-level `image=` / `shape=image` (box, byte-exact).** A
  node's `image=` grows its bb to hold the image: `bb = max(labelbox, drawnimage
  + 2)` (shapes.c poly_init, `imagesize += 2` fixed padding; drawn = `(int)(nat ×
  72/96)` as the cell path). The image is then placed by `gvrender_usershape`
  against the *full node box* with SCALE default FALSE (natural size, no scaling)
  and centred (imagepos "mc") wherever it ends up smaller — factored into a
  shared `usershapeImage` helper the HTML `<IMG>` path now also uses (so a small
  FALSE image in a fixed cell centres correctly too, not just fills). `shape=
  image` is classified + drawn as a box (border + image + centred label — matches
  the oracle, which draws the border). Scoped to box-family shapes: an ellipse
  must *contain* the image via a SQRT2 poly_inside (the `x="3.51219"`-style
  fractional coords) — deferred. Byte-exact (svg + dot_json): 64-nodeimage
  (100×60 fills a 77×47 node), 65-nodeimagebox (40×40 centred-x in a 54×36 min
  node ⇒ 40×36 @ x=7), 66-nodeimagewh (explicit 1×1in ⇒ 40×40 centred both axes @
  16,−56). Suite: graphvizJVM 298, viewer 42, JS compiles. New `NodeImageSpec`.
  ⬜ remaining: ellipse + `image=` (SQRT2 containment); `SCALE=WIDTH/HEIGHT/BOTH`
  + non-centre `imagepos`.
- **2026-07-10** — **Ellipse / circle `image=` (SQRT2 containment, byte-exact).**
  Turned out to be almost entirely un-gating what already existed: the image
  size folds into the node bb (previous entry, now for all shapes), and the
  ellipse branch already inflates that bb ×SQRT2 to *contain* it. The image is
  then placed by the same `usershapeImage` helper against the node's *bounding
  box* (`2rx × 2ry`) at natural size, centred — so the `x="4.44722"`-style
  fractional coords are just `(2rx − natW)/2` with `2rx = (drawn+2)·SQRT2`, and
  the `%g` (`g6`) decimals finally get exercised on real geometry. Only two
  edits: drop the box-only guard on the size fold, and broaden the emit to
  ellipse-family (`!borderless && no poly desc`). Byte-exact (svg + dot_json):
  67-ellipseimage (100×60 in a 108.9×66.5 ellipse ⇒ image @ 4.44722,−63.234),
  68-circleimage (regular ⇒ 4.44722,−84.4472), 69-ellipseimagesm (40×40 ⇒
  7,−42.6274). Suite: graphvizJVM 307, viewer 42, JS compiles. Image support now
  covers HTML `<IMG>` cells (natural + SCALE=TRUE) and box/ellipse node `image=`.
  ⬜ remaining (narrow): convex-polygon `image=` (diamond/…), `SCALE=WIDTH/HEIGHT/
  BOTH` + non-centre `imagepos` (single-axis scaling needs the exact
  `gvusershape_size_dpi` 96-dpi value the aspect-preserving paths let us skip).
- **2026-07-10** — **`SCALE=WIDTH/HEIGHT/BOTH` (byte-exact).** Completed the
  `gvrender_usershape` scale matrix in `usershapeImage`: `WIDTH` fills the box
  width and keeps natural height, `HEIGHT` the converse, `BOTH` fills both (no
  aspect). The "needs the exact 96-dpi isz" worry dissolved — the node FALSE
  cases already pinned `isz = natural pt` (72 dpi ⇒ the pt value), so the
  single-axis modes just use `natW/natH` directly. Each still centres in the
  unfilled axis where the image is smaller. Byte-exact (svg + dot_json):
  70-htmlimgwidth (72×20 in a 54×44 box ⇒ 54×20 @ 14,−42, centred-y),
  71-htmlimgheight (30×24 ⇒ 30×44 @ 26,−54, centred-x), 72-htmlimgboth (⇒ 54×44
  fills). Suite: graphvizJVM 316, viewer 42, JS compiles. HTML labels: **63
  gated cases**. Image `SCALE` is now complete (FALSE/TRUE/WIDTH/HEIGHT/BOTH).
  ⬜ remaining: convex-polygon `image=` (diamond/…, poly_inside box); non-centre
  `imagepos` (tl/tr/bl/br/… — the only uncovered `gvrender_usershape` branch).
- **2026-07-10** — **`imagepos` non-centre placement (byte-exact) + empty-label
  fix.** The last `gvrender_usershape` branch: `imagepos="<v><h>"` (v∈t/m/b,
  h∈l/c/r, default `mc`) positions a smaller-than-box image in a corner/edge
  instead of centring — applied per-axis only where the image is smaller.
  Threaded a `pos` arg into `usershapeImage` (HTML cells stay `mc`, hardcoded by
  `emit_html_img`; nodes read the `imagepos` attr). Surfaced + fixed a latent
  bug: `label=""` was emitting an empty `<text></text>` — `emit_label` draws
  nothing for an empty label, so `Svg` now guards on `lbl.nonEmpty`. Byte-exact
  (svg + dot_json): 73-nodeimgpostl (@0,−144), 74-nodeimgposbr (@104,−40),
  75-nodeimgpostc (@52,−144). Suite: graphvizJVM 325, viewer 42, JS compiles.
  `gvrender_usershape` is now fully covered (all SCALE modes + all 9 imagepos).
  ⬜ remaining: convex-polygon `image=` (diamond/…) — the only image case left,
  needs the polygon's `poly_inside` box instead of the bounding box.
- **2026-07-10** — **Convex-polygon `image=` (byte-exact) — image feature
  complete.** `gvrender_usershape` gets `AF` = the innermost-periphery *vertices*
  and bounding-boxes them, so the placement box is the vertex bbox — which for
  box/ellipse equals the node box (my earlier shortcut) but for a triangle sits
  asymmetrically inside it (162 of 216 pt tall). Fixed by taking the box from
  `NodeSize.polygon(n,g).vertices` when the shape is a convex polygon, node box
  otherwise. Byte-exact (svg + dot_json): 76-diamondimage (symmetric ⇒ node box),
  77-triangleimage (vertex bbox ≠ node box ⇒ image @ 88,−155). Suite: graphvizJVM
  331, viewer 42, JS compiles. **Raster image support is now complete**: HTML
  `<IMG>` cells and node `image=`/`shape=image` across all shapes (box, ellipse,
  every convex polygon), all SCALE modes (FALSE/TRUE/WIDTH/HEIGHT/BOTH), and all
  9 `imagepos` placements. ⛔ genuinely out of scope: `shape=custom`/`shapefile`
  (external PostScript/shape files); a borderless `shape=none` + `image=` (no
  gated case — rare); actual raster *pixels* (the `<image>` refs the file by
  name — a browser/consumer concern, never the renderer's).
- **2026-07-11** — **rankdir LR order axis: instrumented gv, ~30pt → ≤6pt (7/8
  canonical nodes byte-exact).** Built instrumented gv 13.0.1 (§2.5 recipe) and
  dumped the true canonical layout + X-solve for 02. Two gv-faithful fixes:
  (1) `Order` reverses each rank's BFS order when the graph is flipped
  (`build_ranks`, mincross.c:1334) — this, not the label vnode, is what mirrors
  the LR order axis; (2) `Coord` swaps the label vnode's `rw`/`ht` for a flipped
  graph — `rw = dimen.y` (label height), `ht = dimen.x` (label width), `lw =
  nodesep` (class2.c `label_vnode`). Both fire only for flipped/edge-label graphs
  ⇒ the whole TB corpus stays byte-exact (RankSame/XCoord/Coord/Spline all green,
  331 JVM + 42 viewer). gv's real X-solve (`start=46 middle=46 end=12 chains=0
  __v1_3=35`) now matches mine on 7/8 nodes. The recon (2026-07-06) was wrong: it
  blamed the label vnode `rw` and missed the `build_ranks` flip. ⬜ last ~5pt is
  the `end` node: gv's `LR_balance` (ns.c:768) iterates `Tree_edge` in tight-tree
  DFS order and does δ/2 reranks; my Set-based tree iterates by index → a
  different entering-edge slack (35 vs 25). Reverse-index closes 02 but breaks
  11-ranksame — so a faithful close needs gv's feasible-tree construction order
  (deeper NS change). gv worktree reverted to pristine; `_dbgbuild` removed.
- **2026-07-11** — **NetworkSimplex re-transcribed 1:1 from `ns.c`; 02-LR CLOSED
  byte-exact + node-order audit.** Root-cause reframe (user's insight): the port
  had *reimplemented* the order-sensitive core idiomatically (a `Set`-based tree,
  per-pivot cutvalue recompute, index-scan feasible tree) instead of transcribing
  gv — so every order tie (02's `end`, 11's `top`) needed instrumentation to
  reverse-engineer. Fix: **transcribe, don't reimplement.** `NetworkSimplex` is
  now a faithful port of `ns.c` — subtree-merge `feasible_tree` (size min-heap +
  union-find), the `leave_edge`→`enter_edge`→`update` pivot loop with incremental
  cut values (`treeupdate`) and low/lim (`dfs_range`), ordered `Tree_edge` list,
  `TB_balance`/`LR_balance`. That alone closed 02 by construction (order axis
  ≤6pt → **0.0**). It then exposed the same debt one level up, which the audit
  fixed in `XCoord`: (a) the NS node order must be gv's `GD_nlist` = `decompose`'s
  DFS (decl-order seeds, out-edges first) with slack nodes prepended; (b)
  `make_edge_pairs` creates slacks per-node (GD_nlist order), not per-segment;
  (c) the aux graph is seeded with gv's `make_LR_constraints` initial ranks
  (feasible ⇒ gv skips `init_rank`), and *that* seed decides which feasible_tree
  is built. Each was verified against instrumented gv (`NODE`/`AUX`/`XSOLVE`/
  `TREEEDGE`/`LRBAL` dumps). Result: **02-LR node positions byte-exact (both
  axes)** — RankDirSpec promoted from self-flagging deferred-probe to a STRICT
  gate — and **11-ranksame stays byte-exact**, now via the same faithful NS (no
  special-casing). Whole corpus unchanged: graphvizJVM 330, viewer 42, JS
  compiles. gv reverted pristine, `_dbgbuild` removed. ⬜ 02 full svg still needs
  LR spline routing + `lp` emission (separate); the *layout* is now exact.
- **2026-07-11** — **`Order`/mincross driver re-transcribed faithfully (audit
  follow-up).** Audit of `Order`/`Spline` found `Order`'s mincross *driver* was
  reimplemented (pass-0 init only; the header's own "simplified to pass-0"). Now
  a faithful port of `mincross` (mincross.c:745): the pass-0/1/2 driver with
  `save_best`/`restore_best`, **both** `build_ranks` passes (pass 0 = in-free
  seeds following out-edges, pass 1 = out-free following in), and seeds iterated
  in `decompose`/`GD_nlist` order (not declaration order). Corpus unchanged
  (graphvizJVM 330, viewer 42, JS): 01/07 stay byte-exact, no regression. **But
  it did NOT close 06's mirror** — diagnosis correction: 06's `b`/`c` order is a
  mirror because 06 has a *flat edge* (`b -- c`, same rank), and flat-edge
  handling (`flat_reorder`/`flat_breakcycles`/`flat_search` + the flat adjacency
  model) is a genuinely deferred FEATURE, not the idiomatic drift the audit was
  about. So the driver drift is closed; ⬜ 06 byte-exact now blocks on the
  flat-edge port (a bounded but feature-sized increment). `Spline` audit:
  label-free splines are Hausdorff/mirror-gated (values measure byte-exact);
  byte-exact svg IS enforced for HTML/record/image/rank; LR/flat/label spline
  routing unhandled — feature work, not drift.
- **2026-07-11** — **06's X-mirror CLOSED — the missing `build_ranks` tail
  transpose (mincross.c:1349). Prior flat-edge diagnosis was WRONG.** Instrumented
  gv 13.0.1 (§2.5) to dump `install_in_rank` order, `ND_out`/`ND_in`, flat-edge
  lists, and the rank order at every stage of `mincross`. Findings, in order: (a)
  gv's `build_ranks` install sequence for 06 is `[b, v_ac]` — **identical to
  ours**, and `ND_out(a)=[b, v_ac]` matches too, so the BFS is faithful; (b)
  `HAS_FLAT=0` with **zero flat edges** — 06 has NO flat edge (`b`/`c` are
  different ranks; the previous entry's "`b--c` same rank" was a
  pattern-match error, not read from gv); (c) yet gv's rank 1 comes out `[v_ac,
  b]`. Pointer-tagged probes pinned the swap to a single call **inside**
  `build_ranks`, after the install + `GD_flip` loop: `if (g == dot_root(g) &&
  ncross > 0) transpose(g, false)` (mincross.c:1349-1350). The fresh BFS install
  leaves 1 crossing; this tail transpose removes it → `[v_ac, b]`, and since
  `cur_cross` is then 0 the driver's iteration loop breaks immediately. Our
  `buildRanks` installed and returned **without** this transpose, seeding the
  driver with a mirror-equivalent (also-0-crossing) order whose later median
  passes settled to the opposite tie-break — exactly 06's X-mirror. **Fix:** one
  line — `if ncross > 0 then transpose(false)` right after `buildRanks(pass)` in
  the driver (semantically identical to gv's in-`build_ranks` placement; moved to
  the driver only to avoid a Scala forward-reference over `val mval`). 06 is now
  **byte-exact**: node X `a=54,b=82,c=27,d=54` == golden, `directDev=0.0000`, no
  mirror. **Gates promoted to strict (mirror allowance removed):** `XCoordSpec`
  (direct golden X), `SplineSpec` (identity-only Hausdorff), `OutputSpec` json0
  (direct node + spline dev, dropped the `mir` escape), `OrderSpec` (exact
  within-rank order incl. 02-LR). Whole label-free TB corpus + 02-LR now match
  the oracle order/geometry **directly**. graphvizJVM 330/330 green. Lesson
  (reinforces [[transcribe-not-reimplement]]): a two-line tail of a C function is
  still part of the function — omitting it is transcription drift, and it
  presented as a "missing feature" (flat edges) under pattern-matching. gv
  worktree reverted pristine; `_dbgbuild` removed.
- **2026-07-11** — **15-elbranch edge-label lp + spline byte-exact — ported the
  `maximal_bbox` label clamp + `recover_slack`/`resize_vn`.** 15 (`a→b[WIDE]`;
  `a→c`) had byte-exact node positions + dot_json but its edge `lp` was off by
  labelWidth/2 and the a→b spline was 1 cubic where gv bows 2. Instrumented gv
  13.0.1 (§2.5): dumped `install`/`maximal_bbox`/`recover_slack`/`place_vnlabel`
  and the pre/post-routesplines channel boxes for 14 + 15. Root cause, two gv
  steps never transcribed: (a) **`maximal_bbox`'s label-vnode clamp**
  (dotsplines.c:2276) — a label vnode routes its edge to the LEFT of the label,
  so the box right bound starts at `x+10` (not `x+rw`) and, after the neighbour
  clamp, `-= rw` (leaving the label its own strip): for 15 UR = round(38.5) −
  36.538 = 2.462, the narrow box that bends the spline into 2 cubics; (b)
  **`recover_slack`/`resize_vn`** (dotsplines.c:2126) — after each edge routes,
  every virtual node is snapped to the box it threads: a label vnode to that
  box's RIGHT edge, a plain vnode to its centre; `place_vnlabel` then puts
  `lp = snapped_x + labelWidth/2`. This is **order-dependent** — a→b routes
  first and its snap makes a→c's box start *past* the label (LL = 39.0 = 2.462 +
  labelWidth), so a→c's spline is correct too. Ported both into `Spline`
  (`maximalBbox` label branch; a stateful `recoverSlack` mutating shared
  x/lw/rw between edges; `halfHt` now counts virtual/label vnodes so a
  pure-virtual rank has real box height). The snapped label x is read off the
  **byte-exact routed spline** (its on-curve point at the label-box top) rather
  than reproducing gv's `checkpath` box-collapse — additive, so 01/04/06/07
  splines are untouched. `EdgeLabel2Spec` now gates 15 json0 (lp + spline pos) +
  svg byte-exact; 14 (isolated label) + 12 (graph label) stay byte-exact.
  graphvizJVM 332/332, JS green. gv worktree reverted pristine; `_dbgbuild` gone.
- **2026-07-11** — **`map_point` transform WIRED into the output pipeline — 02-LR
  node pos + bb + lp byte-exact via the real writer.** The LR rotation had been
  a *test-only* computation (`RankDirSpec.finalLR`); `Output.json0` still emitted
  canonical (TB) coordinates for 02. Ported `postproc.c` `map_point` as
  `layout/DrawTransform`: `ccwrotate(p, rankdir·90°)` then subtract the min
  corner of the rotated canonical node-extent bbox (identity for TB — the whole
  corpus stays bit-exact). Wired it through `Output.json0`: node `pos`, edge
  `lp`, spline points, and a rotated-frame `finalBBox` all pass through `tf`.
  Result: 02's `bb` (0,0,249.88,70), all three node positions, and the `go` edge
  `lp` (79,60.4) are now **byte-exact through the actual pipeline** (RankDirSpec
  gate promoted). ⬜ Remaining for full 02: edge spline `pos` under LR is *close*
  but not exact (span-1 edges ~0.1–0.9 pt, the long `start→end` more) — a
  canonical LR-routing refinement; plus svg wiring + the `vee` arrowhead.
  graphvizJVM 333/333, JS green. TB corpus untouched (identity transform).
- **2026-07-11** — **`vee` arrowhead (crow) ported — 02's short/labelled edge
  splines byte-exact.** After the transform landed, 02's edge spline `pos` was
  *close* but off ~0.1–0.4 pt. Instrumented gv's canonical (pre-`map_point`)
  02 splines: the raw routing is **identical** to mine (same degenerate straight
  cubic, modulo the +10 canonical x-shift the transform absorbs) — the drift was
  entirely in the **head arrow clip**, growing toward the head. 02 uses
  `arrowhead=vee` = `ARR_TYPE_CROW | ARR_MOD_INV`, a crow arrow with its own
  `arrow_length_crow` (≈11.22 at the defaults, vs `arrow_length_normal` ≈11.53);
  I was clipping with the normal length. Ported `arrow_type_crow0` + `arrow_
  length_crow` (plain vee: INV, no L/R) into `Arrow` (reusing `miterShape`), and
  made the spline clip pick the length by `arrowhead`. Result: `start→middle` +
  `middle→end` spline `pos` now **byte-exact** (RankDirSpec gate). ⬜ The long
  `start→end` edge still deviates: its rank-1 box is clamped by the label vnode's
  *resized* `lw`, which we approximate from the maximal_bbox rather than gv's
  checkpath-narrowed corridor (`recover_slack` bypass) — the last spline blocker,
  plus the `vee` svg polygon + svg transform wiring for the full-02 svg gate.
  graphvizJVM 334/334, JS green. TB corpus untouched (arrowhead defaults normal).
- **2026-07-11** — **02-LR FULLY byte-exact (dot_json + json0 + svg) — `rankdir`
  closed.** Two final pieces landed. (1) **`limitBoxes`** (routespl.c:242): after
  routesplines fits the spline, gv resets every channel box's x-range and
  re-fills it by finely sampling the spline (INIT_DELTA·boxn pts/segment) — each
  box's `[LL.x, UR.x]` = min/max spline x among samples in its y-range. Ported it
  and switched `recover_slack` back to the narrowed boxes (dropping the 15-era
  spline-shortcut): the label vnode now gets its exact `lw = box.UR − box.LL`,
  which is what clamps the long `start→end` edge's box channel — closing the last
  spline. json0 **byte-exact**. (2) **svg transform wiring + vee polygon**:
  threaded `DrawTransform` through every svg coordinate (node centres, spline
  points, arrow tip/vector, edge-label text) — node/label extents stay true-size
  (rotating the swapped layout size gives back true size, so only centres
  transform) — and emit the `vee` head as gv's 8-point crow `<polygon>`
  (`gvrender_polygon a,8,1`). Also fixed dotJson's `bb` to use the rotated-frame
  `finalBBox`. 02 (LR + rounded/filled boxes + gray/dashed + vee + `go` label)
  is now byte-exact end-to-end; **promoted into DifferentialSpec must-pass**.
  graphvizJVM 336/336, JS green, TB corpus untouched (identity transform). The
  `rankdir` §5 row is ✅ for LR; RL/BT follow the same `DrawTransform`
  construction (no corpus) and spline routing under RL/BT is the only open sub-part.
- **2026-07-11** — **Whole-corpus byte-exact: 73/76 (all 3 formats) + a locking
  gate.** After closing 02/04, a full-corpus exact-string sweep found two quick
  systematic wins and pinned the true residuals. (1) **04 record `rects`**: json0
  emits each leaf field's absolute box from the RecordLabel layout → 04 byte-exact
  (promoted to must-pass). (2) **empty json0 edges**: gv omits the `"edges"` key
  for an edgeless graph (dotJson already did); json0 emitted `"edges": []` —
  omitting it closed every edgeless shape/HTML single-node test, jumping the
  exact count 20→53. With the image size sidecar loaded (as the gated specs do),
  **73 of 76 corpus files are byte-exact across dot_json + json0 + svg**. New
  `CorpusByteExactSpec` gates all three formats for every file (414 tests total),
  with the 3 exclusions asserted fails-when-fixed. Remaining: **03** (viz-js
  leaves clusters unlaid-out — buggy oracle, dot_json matches), **05** (HTML/
  multi-line edge-label metrics + `tooltip` `<a>` anchor + graph-label centering),
  **06** (undirected-mesh spline residual ~0.05 pt, Hausdorff-gated). graphvizJVM
  414/414, JS green.
- **2026-07-11** — **Cluster geometry subsystem, byte-exact vs gv's own
  `newrank` oracle (03b) — the "don't port the bug" rule applied end-to-end.**
  Recon first: 03's `{rank=same; a0; b0}` across two clusters is NOT a viz-js
  bug — gv 13.0.1 CLI emits the same degenerate 0×0 sentinel and gv 12.2.1
  hard-errors (`install_in_rank`) after "a0 … deleted from cluster": the
  DEFAULT recursive cluster ranker cannot represent a cross-cluster rankset.
  The input is satisfiable (unique min-edge-length ranks, provable by hand),
  and gv itself ships the correct semantics as `newrank=true` — which our
  engine already implements by construction (global ranking). So the oracle is
  **gv 13.0.1 + newrank**: new corpus file `03b-subgraph-cluster-newrank`
  (goldens re-captured; the other 76 reproduced byte-identically). Transcribed
  the full cluster geometry: **Y** — `set_ycoords`/`clust_ht` (`Coord.yInfo`):
  per-rank `pht` vs cluster-inflated `ht1/ht2`, label band = padded
  `GD_border[TOP]`, `max(d0, ht2+ht1+CL_OFFSET)` rank spacing, root `GD_ht1/2`
  + baked `translate_drawing` shift; **X** — `pos_clusters` in the aux NS
  (`XCoord`): `ln`/`rn` border slacknodes per cluster (`make_lrvn` + label
  min-width edge), `contain_clustnodes` (weight-128 compaction),
  `keepout_othernodes`, `contain_subclust`, `separate_subclust`, all margin
  CL_OFFSET=8, slacknodes heading GD_nlist (fast_node prepend order);
  **splines** — rank `ht1/ht2` now cluster-inflated + `cl_bound` clips a
  channel at a foreign cluster's bb ± Splinesep; **writers** — real bb
  (sentinel deleted), json0 cluster `bb`/`lheight`/`lp`/`lwidth`, generalized
  subgraph `write_attrs` echo (root-declared attrs surface in every subgraph
  object), svg `<g class="cluster">` border + label. The default-mode
  "eviction" of rankset nodes from clusters (the first stage of gv's
  corruption) is gone — 03b's golden keeps `a0` in `cluster_0`. **03b came out
  byte-exact in all 3 formats on the first full run** (the geometry was
  hand-derived from the C before coding — 76.8 stretched rank gap, boxes
  [8,78]/[86,156], lp 288.4 — every number verified pre-implementation).
  **03-verbatim now renders the same correct drawing**: svg byte-identical to
  the 03b golden; jsons equal modulo the `newrank` attribute echo — gated in
  the rewritten ClusterSpec. Corpus: **74/77 byte-exact** (03 differs only
  from its own corrupted goldens — by design). Future work (no corpus yet):
  cluster fontsize/labelloc/style attrs, flipped (LR) cluster labels,
  cluster-aware mincross where plain ordering ≠ cluster ordering, and
  default-mode (recursive-ranking) cluster parity. graphvizJVM 418/418, JS
  green.
- **2026-07-12** — **05-strings-comments CLOSED byte-exact — the deepest NS
  residual was a 1-line seed-truncation bug, not an unmatchable tie-break.**
  Three parts. (1) **node tooltip/href anchor** (`emit_begin_node` +
  `svg_begin_anchor`): a node with non-empty `href`/`URL`/`tooltip` wraps its
  shape+label in `<g id="a_{objId}"><a …>…</a></g>`; tooltip uses the
  raw/dash/nbsp escape set. (2) **multi-line plain labels** (`emit_label` +
  `svg_textspan`): split on `\n`/`\l`/`\r`, stack from the top, anchor per
  justification — reduces to the existing single-line `textAt`; wired into
  node + edge labels (edge labels also branch HTML vs plain). (3) **the last
  ~3pt on `node one`** — traced via instrumented gv (§2.5) to a genuine
  root cause, NOT a degenerate tie-break as long suspected: `make_LR_constraints`
  left-packs the aux-graph SEED as `ND_rank(v) = (int)(last + width)` — running
  int rank + RAW width, TRUNCATED — while the edge minlen is a separate
  `ROUND(width)`. We used `ROUND` for both, inflating the seed +1 on the `__v2`
  back-edge chain; that +1 flipped `init_graph`'s feasibility so we skipped
  `init_rank` where gv runs it → a different (equally-optimal) `feasible_tree`
  → node one at 60 vs 63. Truncating the seed (edge stays ROUND) made our raw
  seed match gv's exactly (`[41,54,…,73,55,42]`, feasible=false), `init_rank`
  runs identically, node one = 63. **05 byte-exact in all 3 formats**,
  promoted out of the deferral set. The instrument-and-port method paid off
  again: what looked like an unmatchable degenerate basis was a concrete
  rounding divergence. Corpus: **75/77 byte-exact** (only 03 — gated vs its
  newrank oracle — and 06 — accepted 0.05pt spline). graphvizJVM 418/418, JS
  green, gv worktree pristine.
- **2026-07-12** — **Post-cutover feature sweep: nodesep/ranksep, rank=min/max,
  point.** With the corpus byte-exact and M8 cut over to the Scala engine, a
  pass over the common still-unported attributes that arbitrary user DOT hits:
  (1) **`nodesep`/`ranksep`** (+ `ranksep="… equally"` ⇒ exact_ranksep) threaded
  from the graph attrs (were hardcoded 18/36) through Coord/XCoord/Spline —
  corpus 78/79/80 byte-exact. (2) **`rank=min/max/source/sink`** via
  `minmax_edges` (collapse to minset/maxset, reverse the leader's edges on the
  working graph, add zero-weight pins) — ranking byte-exact, `source` fully
  byte-exact (83); `min`/`max`/`sink` need edge reversal whose mincross BFS
  seeds a mirrored within-rank order (valid layout, deferred — 81/82/84).
  Also fixed the XCoord origin shift to use NORMAL nodes only (gv
  `dot_compute_bb`), which a reversed min/max chain exposed. (3) **`shape=point`**
  (point_init: filled circle, no label) — corpus 85 byte-exact. Corpus now
  **84/86 byte-exact**; graphvizJVM 491/491, JS green, gv worktree pristine.
- **2026-07-12** — **RL/BT rankdir + flat edges (the two "deep subsystems"),
  both cracked fast.** (1) **RL/BT** looked like a spline-routing subsystem but
  was a **2-line bug**: `DrawTransform` used the textbook rotations for 180/270,
  but gv's `ccwrotatepf` (geom.c) is a CUSTOM map — 90→(-y,x), 180→(x,-y) [a
  vertical flip], 270→(y,x) [a transpose]. Fixed the formulas + made the writers
  use `finalBBox` whenever rankdir≠TB (BT rotates though flip=false). Splines
  needed nothing (they route canonically + map through tf). 86/87/88/89
  byte-exact incl. label-vnode-under-flip + styled boxes. (2) **Flat (same-rank)
  edges** — ranking/positions were already exact (rank=same); only the spline
  was missing. Added `makeSimpleFlat` ([tp,(2tp+hp)/3,(2hp+tp)/3,hp] + clip),
  and for LABELED flat edges `makeSimpleFlatLabels` ([tp,tp,hp,hp] + label
  placement) plus the `make_LR_constraints` flat_out separation bump
  (`max(ED_minlen·nodesep+width, width+nodesep+ROUND(ED_dist))`, ED_minlen
  doubled under edge labels — which is why a narrow "x" still lands at the
  2·nodesep floor). Coord excludes flat labels from rank-height inflation.
  90/91/92 byte-exact. ⬜ only non-adjacent (box-routed) flat edges remain
  (guarded-skip today). Corpus now **90/93 byte-exact**; graphvizJVM 512/512,
  JS green, gv worktree pristine.
- **2026-07-12** — **Non-adjacent flat edge (`93-flat-nonadj`) byte-exact — the
  last flat sub-case.** Two distinct pieces, both faithful ports. **(1) Routing
  (Spline).** A non-adjacent flat edge can't run straight (it skips ≥1 node), so
  `make_flat_edge` arches it up-and-over. Reconstructed the box channel from gv
  (all 5 boxes byte-exact): the tail/head flat-end box is `maximal_bbox` with
  `LL.y` pulled to `node.y` (the `makeregularend` extension is degenerate and
  dropped ⇒ one box/end); the 3-box channel steps up by `stepy = vspace/(cnt+1)`
  and widens by `stepx = Multisep/(cnt+1)`. Three gv details unlocked the exact
  x-extents: `ND_mval = ND_rw` during spline routing (so the neighbour clamp is
  `left.x + left.rw + nodesep/2`), `LeftBound/RightBound ∓ MINW` **once per
  rank** (the decrement is inside the rank loop), and `vspace = GD_ranksep` at
  the top rank. The corridor is **not y-monotone** (up-then-down), which the old
  `funnel` (a y-monotone stand-in for `Pshortestpath`) can't route — so added
  `funnelGeneral`: each gate is the real shared edge between consecutive boxes,
  its two ends wound consistently by the local travel direction (`rot90cw`) so
  the two boundary chains stay coherent through the U-turn. It **reduces to the
  old gates bit-for-bit for a descending channel** (proven: `d.y<0 ⇒ _1 = smaller
  x`, gate at `y=a.lly`), so every regular edge is untouched. `buildPolygon` was
  already a faithful 1:1 transcription of gv's polygon walk (its "down-only" was
  a mislabel — gv's `flip` is false for the arch, and the walk matches). **(2)
  Graph height (Output).** The arch rises above its rank, so the drawing must
  grow — ported `update_bb_bz` (emit.c): dot grows `GD_bb` per installed spline
  by the spline's **tight** bezier bbox via adaptive de Casteljau subdivision
  (`check_control_points`: within `HW=2pt` of the chord). The naive control-hull
  overshoots (133.94); subdivision recovers the true peak (131.955 → `131.96`).
  A no-op for node-contained regular edges (why node-only `bbox` matched every
  prior file). Promoted `93` out of both deferred sets. Corpus now **88/93
  byte-exact** (residuals: 03 gated vs newrank, 06 accepted 0.05pt spline,
  81/82/84 min/max mincross-order mirror); graphvizJVM **515/515**, JS green, gv
  worktree pristine.
- **2026-07-12** — **Cluster-aware mincross — single-level contiguity byte-exact
  (94-cluster-contig).** Cluster-unaware mincross interleaved cluster nodes
  within a rank (`r→{a,b,c,d}` with clusters `{a,c}`/`{b,d}` gave `a,b,c,d`; gv
  keeps `a,c` left, `b,d` right). Ported gv's collapse mechanism: `runMincross`
  extracted from `orderImpl` as a generic reusable solver (verified byte-
  identical on the whole corpus first), then `orderClustered` reproduces
  `class2`/`cluster.c` — each top-level cluster is collapsed to a **skeleton
  chain** (one virtual rankleader per rank, `build_skeleton`), every edge
  touching a cluster node is redirected to the skeleton (`interclrep`/
  `leader_of`) and intra-cluster edges dropped, so the top-level mincross sees
  each cluster as ONE column and physically can't interleave it. Each cluster's
  interior is ordered by a recursive `runMincross` on its induced subgraph, then
  each skeleton is expanded back into that order. **94-cluster-contig byte-exact
  end-to-end** (order + XCoord cluster constraints for multi-node-per-rank
  clusters + geometry — the last two already existed from 03b but were only
  exercised at ≤1 node/rank). Additive: only clustered graphs hit the path, so
  03/03b + all 86 non-cluster files stay byte-identical. ⬜ **95-cluster-chains**
  deferred (fails-when-fixed) — but the **mincross ORDER is byte-identical to
  gv** (verified node-by-node) and the RELATIVE geometry matches exactly; the
  residual is a uniform **~10.5pt X shift**, isolated to the XCoord post-solve
  normalization (`XCoord` shift = `min(real-node left, cluster-ln − 8)`): with a
  FREE edge routing left of a cluster, gv keeps the cluster border at its raw
  solve x (18.531) and gets its bb origin 0 from the edge SPLINE (`update_bb_bz`),
  whereas my heuristic forces the border to 8. So 95 is an XCoord-anchor gap,
  NOT a mincross one. Nested clusters also TODO (recurse the collapse per level;
  CLOSED 2026-11-09, see the §7 entry of that date).
  Corpus **89/95** byte-exact; graphvizJVM 520/520, JS green, gv worktree pristine.
- **2026-07-12** — **95-cluster-chains deep-dive (instrumented gv): XCoord is
  byte-identical to gv; residual localized to Spline + Output.** Built
  instrumented gv 13.0.1, probed `make_aux_edge` + `set_xcoords`. The raw
  `set_xcoords` values (a0@56, b0@166, top@138, rank-1 free vnodes @1,111,221,
  259) equal my `XCoord.solveAll` coords + a constant 13 — **the aux-NS solve,
  free virtuals included, matches gv exactly.** (The earlier "free vnodes differ"
  read was an artifact of comparing to imprecise spline-extracted positions.) So
  the ~10.5pt residual is NOT XCoord. Two downstream causes, both precisely
  located: **(1) Output** — gv's `translate_drawing` derives the origin from the
  FULL bb *including splines* (post-routing); my XCoord shift is pre-spline, so a
  spline overhanging left of a cluster leaves my origin ~10.5pt off (a no-op for
  every current byte-exact file, since none overhang). **(2) Spline** — a
  `recover_slack` cascade: top→b1's virtual snaps to a box that then widens
  top→b2's `maximal_bbox` (inner edge 199 vs the symmetric ~227), so its funnel
  hugs the near edge instead of routing through the vnode@246 → the right spline
  is short (max 209.6 vs gv 233.9); top→a2 (left) is byte-identical. gv worktree
  reverted pristine; no source changes (diagnosis only). Corpus 89/95 byte-exact.
- **2026-07-12** — **95-cluster-chains CLOSED byte-exact — four faithful fixes,
  each found via instrumented gv.** The instrumented dump proved `XCoord` was
  already byte-identical to gv; the residuals were all downstream. **(1) Spline
  `maximal_bbox`** — gv's left-neighbour clamp uses `ND_coord(left).x +
  ND_mval(left)`, where `ND_mval` is the PRE-spline rw (a safe copy from
  `set_xcoords`), not the `recover_slack`-snapped `ND_rw`; using the snapped rw
  let top→b2's box creep 7pt left so its funnel hugged the near edge (spline max
  209.6 vs gv 233.9). Added `mvalRw` (rw sans the snap override). **(2) Output
  `translate_drawing`** — the origin comes from the FULL bb *including splines*
  (post-routing), so a spline overhanging a cluster shifts everything; composed
  `(−lx,−ly)` into `tf` + cluster bbs + graph bb (a no-op for all 89 files whose
  splines stay inside the node/cluster box). **(3) cluster edge membership** — a
  CLUSTER owns every edge with both endpoints inside it (95's root-declared
  `a0->a1->a2` belongs to cluster_0), but a PLAIN `{rank=same}` subgraph keeps
  only its directly-declared edges (90's `a->b`). **(4) edge `_gvid`/emit order**
  — `agfstout` returns out-edges by HEAD-node id (declaration), not edge AGSEQ,
  so top→a0,a1,a2,b0,b1,b2 — not top→a0,b0,a1,…; sorted both the json0 gvid pass
  and the svg emit loop. All four are gv-faithful and provably no-op wherever the
  old and new orders coincide (every prior byte-exact file). Corpus **90/95
  byte-exact**; graphvizJVM 521/521, JS green, gv worktree pristine.
- **2026-07-12** — **96-nested-cluster byte-exact — nesting was almost free.**
  A cluster inside a cluster (cluster_1{a,b} ⊂ cluster_0{a,b,c}). The ordering,
  XCoord (`contain_subclust`/`separate_subclust` already ported for 03b) and
  cluster geometry ALL produced byte-exact node positions + bboxes on the first
  run — the collapse/recurse structure already generalised. The only gaps were
  in the Output writer's subgraph emission: (1) a subgraph's `nodes`/`edges`
  membership must be **transitive** (cgraph: a nested cluster's nodes belong to
  the parent too, so cluster_0 rolls up cluster_1's a,b + edge a→b); (2) a
  subgraph object emits a **`"subgraphs"`** array of its child gvids (after
  `_gvid`, before `nodes`). Both additive — no-op for the flat single-level
  clusters. Corpus **91/96 byte-exact**; graphvizJVM 524/524, JS green, gv
  worktree pristine (no instrumentation needed).
- **2026-07-12** — **06/82 residual CONFIRMED (instrumented gv) as a
  floating-point-floor clip difference — NOT Proutespline, not closable by
  matching the algorithm.** Chased the <0.05pt residual on 82's curved `a→c`
  edge (positions byte-exact; only this spline differs). Instrumented gv's
  `routesplines_` to dump the `Pshortestpath` polyline + `Proutespline` output:
  gv's raw `a→c` spline is a **straight line** (control points = doubled
  endpoints) — Proutespline does no least-squares here — and my raw spline is
  **byte-identical to gv's in the final frame** (`(55,89)→(27,19)`). So the
  0.048pt lives entirely in the `bezier_clip` of that straight line against the
  node ellipse. Verified EVERY clip input matches gv: the binary-search
  algorithm (faithful transcription — split, 0.5 termination, do-while), the
  ellipse `insidefn` (`hypot(P/box_UR) < 1`, scale=1 for TB), and the semi-axes
  (`box_URx = (size+penwidth)/2 = 27.5`). Best hypothesis was coordinate
  MAGNITUDE — gv clips "in node coordinates" (splines.c) i.e. small numbers,
  mine in absolute coords, and float rounding over ~11 bisection steps could
  diverge. Implemented the node-relative clip to match gv exactly ⇒ **byte-
  identical output** (no effect), ruling magnitude out too. Conclusion: with
  identical input + identical algorithm, a 0.048pt difference remains — a true
  FP-precision floor (gv's exact `hypot`/de Casteljau bit-pattern), below the
  algorithmic level, with zero visual change (splines pixel-identical, goldens
  differ in the 2nd decimal). Reverted all probes; gv worktree pristine; no
  source change. 06/82 stay accepted FP-floor residuals; the port's 5 residuals
  are now a fully-characterised precision-and-tie-break floor, not open work.
- **2026-07-12** — **Shape catalog closed (61/62 builtins byte-exact).** Filled
  the last real coverage gap: the ~36 node shapes that were crashing the
  pure-Scala path (`NodeSize` → `Infinity` → viz-js fallback) are now ported and
  byte-exact vs the viz-js oracle. Added 36 single-node `1XX-*` corpus probes +
  goldens and a `ShapeCatalogSpec` ratchet (grown per category; the probes are
  now also re-joined to `CorpusByteExactSpec`/`DifferentialSpec` end-to-end).
  Five faithful transcriptions of `lib/common/shapes.c`:
  (A) `Polygon.init` extended to the full `poly_init` convex branch — concentric
  peripheries via the bisector-offset loop, `sides≤2+distortion → 120`-gon (egg),
  and generic `polygon` + user `sides/skew/distortion/orientation/regular/
  peripheries` (`NodeSize.polyDescOf`, `late_int`/`late_double` overlay);
  (B+E) `RoundCorners.scala` — a 1:1 port of `round_corners` +
  `alloc_interpolation_points` closing the container shapes (note/tab/folder/
  box3d/component/underline) **and all 20 SBOL biology shapes** in one function
  (26 shapes); (C) `Polygon.Gen` custom generators — cylinder (`cylinder_size`/
  `_vertices` + `cylinder_draw` two-bezier render) and star (`star_size`/
  `_vertices`); (D) M-variants — Mdiamond/Msquare via `diagonals_draw`, Mcircle
  via `Mcircle_hack`. AF order + coordinate mapping (node-local y-up TR,TL,BL,BR →
  translate + negate-y) verified by hand against the DOGEAR / cylinder / Mcircle
  goldens before coding; all 108 probe assertions passed with no post-hoc fitting.
  Only `epsf` (external PostScript file) remains out of scope. viz-js no longer
  masks any builtin shape on the `ScalaFirst` path. 740 tests green; gv worktree
  pristine. Also: fixed a stray NUL byte in `Svg.scala` (a `'\u0000'` sentinel
  saved as a raw NUL) that made the file read as binary to grep/rg/editors.
- **2026-07-12** — **viewer routes by layout engine (viz-js kept for non-`dot`).**
  Replaced the old `ScalaFirst`-with-fallback dispatch with engine-aware routing
  in the viewer `Graphviz` class: `Graphviz.usesDotEngine(dot)` reads the graph
  `layout` attribute (regex; unset ⇒ `dot`) and sends `dot`/unset graphs to the
  pure-Scala port and every other engine to viz-js. Removed the `EngineMode`
  enum + `gx.graphvizEngine` localStorage toggle (the choice is now the engine,
  not a global mode). **Correction:** an earlier same-day attempt to drop viz-js
  entirely was wrong — the port implements ONLY the `dot` engine, and the app
  ships `neato`/`twopi` examples (`examples/neato/*`) that viz-js must lay out;
  removing it silently mis-rendered them as `dot`. It also surfaced a
  *pre-existing* latent bug: the old `ScalaFirst` fallback only caught *hard*
  failures, so a `neato` graph (which `renderScala` "succeeds" at, as `dot`)
  never fell back — engine routing fixes that. `@viz-js/viz` stays a runtime
  dependency; `simplegraph` (engine-neutral JSON parsing in `VizJsGraph.scala`)
  and the `VizJS` binding are retained. The `dot` path has no viz-js fallback by
  design (surface port bugs). Verified in-browser: dot examples (doublecircles/
  clusters/records/HTML) render via the port, `neato` examples (Colors, Twelve
  Colors) render via viz-js with the correct force-directed layout, no console
  errors. gv worktree pristine.
- **2026-07-13** — **cgraph edge-set ordering ported; 84-ranksink CLOSED.**
  Chased the groups.dot cluster mirror via differential oracle probes + an
  instrumented gv build (mincross build_ranks/enqueue/nlist trace; worktree
  reverted after). The root cause was in the FLAT path all along: cgraph orders
  each node's out-edge set by **(head-node declaration seq, edge seq)** — NOT
  edge-declaration order (`edge.c agedgeseqcmpf`; the out-half's key node is
  the head). Every transcription that iterates out-edges inherited my wrong
  edge-declaration assumption; it only coincides when nodes are edge-implied,
  which the whole corpus was — pre-declared nodes (cluster members before
  edges) exposed it. `Order.orderImpl` now emits class2 chains per node in
  declaration order, out-dedges sorted by (original-head seq, edge idx),
  reversed edges iterated at their original tail. Closed: 84-ranksink
  (byte-exact — its "mirror" was this) + the new minimal probe
  164-cluster-mirror. Re-opened honestly: 95-cluster-chains was byte-exact via
  two cancelling divergences; with faithful input order its collapsed-pass
  INITIAL orders now match gv exactly (instrumented), and the residual is the
  collapsed-pass mincross optimum (gv floats free vnodes outside the skeletons
  — suspect install_cluster + skeleton-edge xpenalty semantics). 163-groups'
  mirror is the same class (its cross-cluster edges make the collapsed
  iterations decide the sides). Next deep-dive: collapsed-pass parity
  (install_cluster, xpenalty, remincross). **Audit TODO:** other `agfstout`
  transcription sites (Rank.acyclic DFS, decompose) still assume declaration
  order — same latent divergence class, no corpus trigger yet. 752 green.
- **2026-07-13** — **Cluster left-right mirror CLOSED** (three stacked causes,
  each found via instrumented gv, worktree reverted after each round):
  (1) cgraph edge-set order — out-edges iterate by (head-node seq, edge seq)
  (closed 84-ranksink + probe 164); (2) `install_cluster` whole-column install
  + `CL_CROSS=1000` skeleton-edge xpenalty with `xp(e1)*xp(e2)` crossing
  weights (re-closed 95 faithfully after the edge-order fix exposed its
  two-cancelling-errors pass); (3) intra-cluster chain vnodes belong to the
  CLUSTER (gv mark_clusters), not the collapsed graph — `cOf` now classifies
  `Virtual(idx,_)` by its owning edge's original endpoints — plus the
  build_ranks tail transpose is root-graph-only (`rootGraph` flag; with the
  CL_CROSS weights it floats cross-cluster chains out from between skeleton
  columns). 163-groups now matches gv's mincross exactly (verified vs the
  instrumented `mincross-END` snapshots); its remaining deltas are the
  pre-characterized non-mirror items (Mdiamond/Helvetica width, a dot_json
  cluster edges-array order nuance, sub-pt cross-cluster spline). 753 green.
- **2026-07-13** — **Mdiamond/font-list width closed.** Differential probes
  (box/diamond/Mdiamond × Times/Helvetica-list) vs the oracle showed gv returns
  IDENTICAL sizes for both fonts: `get_metrics_for_font_family` does
  whole-string permissive matching (case + non-letters ignored) per alias and
  never splits CSS-style font lists — "Helvetica,Arial,sans-serif" matches
  nothing → Times fallback. My `family()` had an invented substring fallback
  (resolved the list to real Helvetica) and `canon()` kept digits; both fixed
  to exact gv semantics. 163's NodeSizeSpec deferral removed. Also: XCoord's
  cluster slice now contains intra-cluster chain vnodes (same rule as Order).
  Remaining 163 residual: the cluster INTERIOR refinement pass — gv's
  mincross_clust iterates with GLOBAL ncross/medians (reverse-pass tie-swaps
  flip equal-median pairs, kept via `<=` save) and expands clusters
  SEQUENTIALLY; my interior pass is cluster-local. Plus the dot_json cluster
  edges-array order + the sub-pt spline. 754 green.
- **2026-07-13** — **Cluster interior refinement pass ported** (mincross_clust).
  Interior install = build_ranks(subg,0) BFS in nlist order (gv's
  `walkbackwards` is a double reversal: fast_node PREPENDS, so walking backward
  restores declaration order — taking it literally regressed 94). Interior
  refinement = mincross(subg,2) run per cluster against the GLOBAL order:
  medians use global positions, ncross counts the whole root, reverse-pass
  tie-swaps flip equal-median pairs, `<=` keeps the latest. 163-groups' final
  per-rank mincross orders now match gv's instrumented snapshots EXACTLY.
  Remaining 163: XCoord in-cluster vnode solve (+18pt, same order different NS
  equilibrium), dot_json cluster edges-array listing order, sub-pt spline.
  754 green.
- **2026-07-13** — **163-groups (the user's diagram) FULLY BYTE-EXACT** — the
  XCoord instrumentation round closed the last three gaps in one sitting:
  (1) intra-cluster chain vnodes keep lw=rw=1 — gv's incr_width reads
  GD_nodesep(subg), never initialized on cluster subgraphs (a gv quirk, ported
  deliberately into XCoord + Spline); the a-column and cluster borders now
  match the golden exactly; (2) the svg font-family attribute is the
  ps_font_equiv.h alias echo — matched names emit family[,svgFamily]
  (+weight/stretch/style), unmatched names (CSS font lists) pass VERBATIM,
  independent of the Times metrics fallback; (3) Msquare/underline/image and
  all special-corner shapes clip edges as a BOX (poly_inside), not an
  inscribed ellipse; plus the subgraph edges arrays list edges in cgraph
  declaration order. dot_json + json0 + svg all byte-exact; promoted into the
  corpus gate. Remaining deferrals: 03 (intentional), 06/82 (FP floor),
  81 (rank=min mirror), 162 (one cross-cluster spline ~0.5pt). 755 green.
- **2026-07-13** — **The "FP-precision floor" is dead: 06, 81, 82 all
  byte-exact.** The 81-rankmin chase found its mirror already gone (killed by
  the session's earlier fixes) and the residual spline off 0.06–0.17pt. An
  instrumented raw-spline dump (clip_and_install input) showed the raw geometry
  IDENTICAL to gv — but parameterized in the OPPOSITE direction: gv routes and
  clips rank-reversed edges in the WORKING direction (orig-head → orig-tail,
  `swap_ends_p`) and flips the finished spline at install
  (`swap_spline`). `bezier_clip`'s bisection is not direction-symmetric, so my
  original-direction clipping landed the cut a hair off — the exact mechanism
  behind what 2026-07-12's exhaustive chase mis-diagnosed as an unclosable
  float-precision floor (it compared identical inputs through the clip but
  never questioned the parameter DIRECTION). `clipInstall` gains
  `reversedWork` (clip roles swapped, `arrowStartClip` for the head arrow at
  the working start, points reversed at install); the three regular-edge call
  sites keep the routed path top-down and pass `reversedWork = rt > rh`. All
  three fails-when-fixed guards fired at once. Deferrals now: 03 (intentional)
  + 162 (one ~0.5pt cross-cluster spline). 758 green; gv pristine.
- **2026-07-13** — **162-cluster-style closed: corpus 137/138, the only
  deferral left is 03 (intentional).** The last residual — ONE cross-cluster
  spline bending 1pt east of gv's — fell to a single character class:
  `dot_splines_` initialises `.Splinesep = GD_nodesep(g) / 4` where
  `GD_nodesep` is an **int** (types.h), so C INTEGER division gives 4 for the
  default nodesep 18; the port computed `NodeSep / 4.0 = 4.5`. (Contrast
  `maximal_bbox`'s `GD_nodesep(g) / 2.` — the trailing dot makes that one
  float.) The cluster-wall channel clamp `round(bb.UR.x + Splinesep)`
  (`maximal_bbox` → `cl_bound`) then produced 83 vs gv's 82, and the routed
  spline pivots exactly at that corridor corner. Found by dumping gv's
  `routesplines` input boxes (`[bx]` probe): gv's head-rank box for `a0->b0`
  starts at x=82 = cluster_0's wall 78 + 4. My `clBound` transcription was
  already faithful — only the constant was off; every other Splinesep use had
  rounded away the 0.5 in the corpus so far. One-line fix in `Spline.scala`.
  162's fails-when-fixed guard fired; promoted in CorpusByteExactSpec +
  DifferentialSpec. 759 green; gv worktree reverted + `_dbgbuild` removed
  (pristine).
- **2026-07-16** — **Shipped-examples byte-exact gate.** New
  `capture-examples.mjs` freezes viz-js goldens (3 formats, engine=dot) for
  every `viewer/src/main/resources/examples/**` .dot file, and
  `ExamplesByteExactSpec` gates the ones the app routes to the Scala port —
  reading the SHIPPED sources directly (no corpus copy to drift) and routing
  with the same shared `EngineRouting.usesDotEngine` the viewer uses (the
  predicate moved from the viewer into the shared module for exactly this).
  First run: 2/8 byte-exact (empty-graph, groups); 6 deferrals triaged, each
  guarded fails-when-fixed: (a) data-structures + finite-state-machine +
  sbt-project-dependencies — ONE mechanism, `finalBBox`'s documented
  rotated-frame gap (no spline-overhang/self-edge/label growth); all node
  positions byte-exact, only the bb line differs; (b) logo — real LR layout
  divergence (nodesep=0.42/pad; positions differ); (c) html — HTML-table
  label layout diverges (user-reported); (d) unsupported/
  multiple-edges-with-commas — DotParser rejects `a -> b, c` edge lists
  (valid DOT). failing/leading-newline is excluded outright: viz-js ITSELF
  crashes on it ("table index is out of bounds"), so no golden exists.
  These deferrals are the correctness worklist. 693 green.
- **2026-07-16** — **`translate_bb` transcribed: the final-frame bbox is the
  transformed CANONICAL box, not a node-extent scan.** gv never re-derives a
  rotated-frame bb: `dot_compute_bb` builds the canonical box (with the
  LAYOUT — swapped — node sizes: ND_lw/rw/GD_ht1), `clip_and_install` grows
  it per spline during routing, `gv_postprocess` adds the root label (for a
  FLIPPED graph the label height lands on canonical X; BT inverts
  top/bottom; a label wider than the drawing widens the bb symmetrically —
  postproc.c:617), the per-rankdir `Offset` comes from that grown box
  (postproc.c:656), and `translate_bb` maps its corners. All of that is now
  `layout/GraphBB` (bbox moved out of Output — gv computes it in layout;
  writers read it) + `DrawTransform.of`'s Offset formulas. Two bugs fixed en
  route: canonical bb used TRUE node sizes (±(w−h)/2 off on both axes for
  flipped ellipses — 86-rankdir-rl), and the label/finalBBox handling for
  rotated graphs was a node-extent approximation. Corpus 694-green.
  **Example re-triage (json0, not dot_json — dot_json has no positions!):**
  the 3 LR examples are NOT one-bb-line: fsm = LR+edgelabel position
  divergence; sbt = node heights 50 vs 58.4pt (font-list sizing);
  data-structures = record `rects` malformed under LR. Deferral notes
  updated in ExamplesByteExactSpec.
- **2026-07-16** — **Example-gate sweep: commas + logo + html CLOSED (5/8
  examples byte-exact), plus the full `size_html_txt` transcription.** Root
  causes, in order: (1) cgraph `nodelist` grammar (`a, b, c` statements +
  comma edge endpoints) + edge endpoints declare their node in textual
  order (appendnode); (2) `constraint=false` edges excluded from the
  ranking graph; (3) `Rank.acyclic` iterates out-edges in `agfstout` order
  — the long-documented open audit; closed fsm's rank mirrors too; (4)
  flat edges clip in the ORDER-normalized working direction (`swap_ends_p`
  within-rank tie-break); (5) `arrowhead=none` ⇒ no trim/`ep`; (6) the
  clip outline is penwidth-inflated (`poly_init` outline ring); (7) svg:
  `pad` attr, `bgcolor` canvas, lowercased hex colors, node/edge
  `stroke-width`, invis edges emit comment-only; (8) the svg HTML renderer
  hardcoded FontSize/Times while sizing honored the node font — the
  user-reported oversized-tasks html bug; (9) **size_html_txt transcribed
  in full**: non-`simple` blocks (any style flag/mixed fonts) use RAW max
  font size per line (not ×LINESPACING), baselines advance by `lfsize`,
  single-span blocks are `mxysize` tall, and the emitter places text at
  `−(baseline + yoffset_centerline)` with the non-simple constant 1 —
  fixed sbt's 36 node heights (50 vs 58.4pt).
  **Remaining (deferred, fails-when-fixed):** fsm = pure XCoord aux
  divergence (order identical, 3 nodes −18/−35 in canonical X; LR + edge
  labels); data-structures (1 rank) + sbt (9 ranks) = mincross
  within-rank-order divergences (records/duplicate parallel edges).
  Corpus 137/138 untouched throughout.
- **2026-07-16 (later)** — **fsm CLOSED (6/8 examples byte-exact): five
  transcriptions, one deep one.** (1) `make_LR_constraints` inflates a
  self-looped node's `ND_rw` by Σ `selfRightSpace` (18 + flip-aware label
  width) BEFORE the aux x solve, parking the original in `ND_mval` —
  XCoord/GraphBB now do the same (fsm's −18/−35 canonical-X gaps).
  (2) `dot_splines_` routes edges in `edgecmp` order (type desc, |Δrank|,
  |Δx|, AGSEQ) — recover_slack's in-flight vnode moves make the order
  load-bearing. (3) **The canonical x frame must be gv's RAW aux-solve
  ranks** (integers, unnormalized): our old normalization shifted by a
  FRACTIONAL amount (leftmost real's `x − lw`), and `maximal_bbox`'s
  `round()` is not translation-invariant — every spline-phase rounding
  landed on a different lattice, cascading 0.033pt drifts through
  recover_slack. Found by instrumented-gv `[x]`/`[bx]`/`[rs]` probes: the
  static solves were IDENTICAL up to the shift; the first divergent box
  bound was `round(128.033)` vs `round(19.000)`. The unit specs
  (XCoordSpec/SplineSpec/RankSameSpec) now translate by the canonical bb
  before comparing against the (post-translation) plain goldens.
  (4) `selfRight` accumulates dx across a node's loops and bumps by
  `labelWidth − stepx` after a labelled loop. (5) self-edge labels get
  `lp = (n.x + dx + width/2, n.y)` — fsm's S(a)/S(b). gv worktree
  reverted; corpus 137/138 + examples + 693/52 green.
- **2026-07-16 (later still)** — **Port-aware mincross transcribed** (the
  ds/sbt chase, task #61 part 1): dot's crossing machinery SEES record/cell
  ports — (1) `medians` keys neighbours by `VAL = MC_SCALE·order +
  port.order` (the angular ordinal shapes.c:2863 stores; 128 for portless)
  with gv's INT arithmetic (case-2 and equal-span medians use C int
  division); (2) `in_cross`/`out_cross` break equal-order ties on the
  tails'/heads' CANONICAL port p.x; (3) `ncross` adds `local_cross` — 
  crossings among one ported node's own edges from port ordering; (4)
  `transpose` uses gv's candidate-rank flags; (5) ports are stored
  CW-ROTATED into the canonical frame (`cwrotatepf(p, 90·rankdir)`) — 
  `PortAnchor.canonical` is the single home, and `XCoord.portX` now uses it
  (its true-frame x was a latent LR bug). Per-segment ports: a chain's
  first/last segment carries the working tail's/head's port (reversed
  dedges swap ends). Verified with MCTRACE probes: our build_ranks +
  every mincross iteration now match gv EXACTLY on data-structures
  (crossings included, cross=5 init). ds is down to ONE rigid −7 aux
  subtree; corpus 137/138 + examples + 693/52 green throughout; gv
  worktree pristine.
- **2026-07-16 (later still 2)** — **ds −7 aux subtree CLOSED: `make_edge_pairs`
  working-orientation ports** (task #61 part 2). Method: twin aux-graph
  dumps — an XTRACE `fprintf` in gv `make_aux_edge` (position.c:176) vs a
  temporary dump of `XCoord`'s NSEdge buffer; both sides create aux edges
  in transcription-identical order so a line diff pins divergent
  constraints directly. Result: 71/71 aux edges, exactly FOUR minlens
  differed, all on ds's two acyclic-REVERSED ported edges
  (`node7:f1→node1:f0`, `node11:f2→node1:f0`). Root cause: the
  `make_edge_pairs` port match in `XCoord` keyed on the ORIGINAL
  orientation (`id == re.tail ⇒ re.tailPort`), but segments run in WORKING
  orientation — gv swaps the ports onto the reversed edge at reversal, so
  the first segment of a reversed chain tails the original HEAD carrying
  the original head's port. Fix: match either end and use that end's own
  port (the same working-orientation rule Order got in part 1). The aux
  graphs are now byte-IDENTICAL and every ds node position matches gv
  exactly. ds's remaining diff is edge SPLINES + bb only — a separate,
  newly-scoped subsystem (route-time `resolvePort`/`closestSide` dyna
  ports, ported `beginpath`/`endpath` channels, field-box `bp` clipping —
  see §0). Corpus 137/138 + examples + all suites green; gv pristine.
- **2026-07-16 (later still 3)** — **data-structures CLOSED (7/8 examples
  byte-exact): route-time port resolution + ported channels + pathscross**
  (task #61 part 3). The spline phase now transcribes gv's real port
  machinery: (1) **`GvPort`** (PortAnchor) — full `compassPort` struct
  (canonical p via `cwrotatepf`, `invflip_side`/`invflip_angle`, clip,
  constrained θ, `dyna`, TRUE-frame `bp` field box) + `record_port`
  (unknown names fall back to name-as-compass over the record box) +
  `resolvePort`/`closestSide` (dyna ports pick the accessible field side
  closest to the OTHER endpoint in the FINAL frame — per edge, at route
  time). (2) **`beginPathR`/`endPathR`** (Spline) — the splines.c:387/584
  REGULAREDGE side branches (canonical TOP loops / BOTTOM / LEFT / RIGHT +
  the ±1 nudges + orig-clip clearing), `record_path` corridors
  (`flip_rec_boxf` = transpose for LR/RL), and the `makeregularend`
  fill boxes; both feed one UNIFIED make_regular_edge channel (ported or
  portless, adjacent or chained — the old TB-adjacent-only `portEnd`
  deleted; HTML cell ports keep their verified legacy branch). Multi-rank
  chains use working-orientation ports (dotsplines.c:1784 `hackflag`; the
  tail dyna resolves vs the FIRST VNODE, the head vs the working TAIL).
  (3) **clip flags off the ORIG port** — initial-resolution clip (false
  for explicit compass, true for dyna/centre) minus side-branch clearing;
  a clipping ported end clips against its FIELD box (`record_inside`:
  ccw-rotate + INSIDE(bp ± penwidth/2)); records/Mrecords clip as boxes.
  (4) **exact `adjustregularpath`** with gv's fb/lb parity rules (incl.
  the size_t-underflow quirk at fb−1). (5) **`pathscross` + gv's real
  `neighbor`** (dotsplines.c:2310/2334): a plain virtual in-rank
  neighbour whose chain CROSSES vn's within two steps is SKIPPED, widening
  `maximal_bbox` past it (ds: node7's channel reaches past the crossing
  V(4,*) chains — this was the last 2-edge/bb residual, found by twin
  `resize_vn` snap traces + route/box dumps vs instrumented gv). Plus two
  svg-writer closes surfaced by ds: record field `<text>` now renders in
  the NODE's fontname/fontsize (was hardcoded Times/14; font-size prints
  fixed %.2f), and edge `<g id>` honours an explicit `id` attr (getObjId).
  Corpus 137/138 (04-ports-compass stays byte-exact THROUGH the new
  machinery — the old approximation is gone), examples 7/8, all suites
  green, gv worktree pristine. Only sbt-project-dependencies remains (§0:
  class2 multi-edge merging + splines=polyline).
- **2026-07-16 (later still 4)** — **class2 multi-edge merge ported** (task
  #61, sbt part 1). gv merges CONSECUTIVE same-endpoint multi-edges in the
  agfstout iteration (class2.c:207): flat parallels via `merge_oneway`,
  inter-rank parallels via `merge_chain` when both are unlabeled with
  equal ports — ONE chain per class, `ED_weight`/`ED_xpenalty` summed,
  `prev` staying the rep so a 3rd duplicate joins the class. Ported:
  `Order` computes `mergedInto` classes in the emit loop (merged dedges
  get no chain; crossing counts weight segments by class size via the
  existing `runMincross` xpenalty hook), `Result` carries `mergedInto`,
  `XCoord` sums the class members' weight attrs into the make_edge_pairs
  slack weight, and `Spline` routes only reps, installing each member's
  copy with the dotsplines.c:1948 interior offsets (−Multisep·(cnt−1)/2,
  then +Multisep per member, declaration order, per-member clip); flat/
  HTML merged classes (no corpus) inherit the rep's spline verbatim.
  Corpus 137/138 + examples 7/8 + all suites green (04's parallels have
  DIFFERENT ports ⇒ correctly not merged). sbt: ranks/x already exact;
  within-rank order still diverges — next: the MCTRACE loop (probes in
  `3c2f3d48^`), then `splines=polyline`.
- **2026-07-16 (later still 5)** — **sbt MCTRACE chase: layout fully
  CLOSED (dot_json + json0 byte-exact; svg within a 2-line FP print
  floor).** Five root causes, found by iteration-level probes vs
  instrumented gv:
  1. **Ranking multi-edge merge** (class1.c:94): the ranking NS carries
     ONE edge per (t,h) pair (`merge_oneway`/`basic_merge`: minlen max,
     weight summed) — unmerged duplicates left the same objective but a
     different feasible-tree path. `Rank` now collapses NS edges by pair.
  2. **TB_balance ties are LIBC-qsort-shaped** (ns.c:835): balanced nodes
     (inweight == outweight) move to the least-populated rank in [lo,hi],
     iterated in `Tree_node` order sorted by rank ONLY — an UNSTABLE
     comparator, so the equal-rank permutation is the libc's. The oracle
     (viz-js) is emscripten/**musl** = smoothsort, and macOS gv actually
     DISAGREES with the golden here (verified: golden follows musl) — the
     instrumented build is not a valid oracle for qsort ties (we patched
     its TB_balance with musl qsort to restore it). Ported **`MuslSort`**
     (musl smoothsort 1:1, verified permutation-identical to compiled C)
     + the `Tree_node` input order = the ranking graph's DECOMPOSE order
     (class1 fast graph, decl-order seeds, out-before-in), threaded as
     `tbOrder` into `NetworkSimplex.solve`.
  3. **sbt HAS edge labels** ("Evicted By" ×32 — rank doubling, label
     vnodes with LR-flipped rw = label height): already handled, but it
     raises the smode threshold to 4+1.
  4. **smode/straight_path** (dotsplines.c:1836): chains with ≥threshold
     x-aligned vnodes route in SEGMENTS — endpath default + θ=π/2 at a
     split vnode, the straight stretch emitted as duplicated points
     (straight_path), beginpath default + θ=−π/2 at the stretch end; each
     segment limit-boxes + recover_slacks separately. Transcribed as the
     new chain driver in Spline (portless corpus unaffected — verified by
     241/241 identical `resize_vn` snaps vs gv).
  5. **`splines=polyline`** (routespl.c:471): the route is the funnel
     polyline through `make_polyline` (endpoints ×2, corners ×3), no
     Proutespline. And the polyline's degenerate cubics exposed a
     boundary-semantics bug: **poly_inside is boundary-INCLUSIVE for
     polygons** (strict bbox rejection + `same_side >= 0`) — our box clip
     used strict `<`, and a polyline midpoint landing EXACTLY on the
     outline (t=0.5 of an (a,a,b,b) cubic aiming at the node centre)
     flipped the whole clip bisection. Also svg: dashed/dotted NODE
     borders now emit stroke-dasharray (like edges).
  Remaining: 2 svg values at a %.2f print boundary (§0). Corpus 137/138,
  examples 7/8 + sbt-layout-exact, all suites green, gv worktree pristine.
- **2026-07-16 (later still 6)** — **sbt fully CLOSED — 8/8 examples
  byte-exact; the examples deferred list is EMPTY.** The "2-line FP print
  floor" was NOT an FP floor: gv's `arrow_gen` (arrows.c:25)
  EPSILON(1e-4)-stabilizes the arrowhead direction vector — `s =
  ARROW_LENGTH/(hypot(u)+EPS)` and ±EPS added to each component BEFORE
  scaling — a real ~1e-4 term our Svg omitted, visible only where a
  polygon corner lands exactly on a `%.2f` print boundary (2 of ~4700 sbt
  svg values). Method that pinned it: rebuilt the instrumented gv with
  **`-ffp-contract=off`** (Apple clang default-contracts FMA, making the
  native build's low bits diverge from BOTH the WASM golden and the JVM)
  + the musl-qsort TB_balance patch — its clip_and_install doubles then
  matched ours BIT-EXACTLY (one 1-ulp `ep` on an unrelated edge), proving
  the layout pipeline exact at the bit level and isolating the flip to
  the render-side arrow math, where 17-digit dumps showed a ~6e-5 gap —
  too big for libm ulps — leading straight to arrow_gen's EPSILONs.
  Lesson for future bit-level chases: compare against a
  `-ffp-contract=off` build, and remember pure +−*/√ pipelines should be
  BIT-identical across C/WASM/JVM — any bigger gap is a missing term,
  not "FP noise". Corpus 137/138 (unchanged — the EPSILON shift never
  crosses a print boundary there and now matches gv's true arithmetic),
  examples 8/8, all suites green, gv worktree pristine.
- **2026-07-16 (final)** — **Full byte-exact sweep confirms 144/145.**
  Re-ran the whole-corpus + shipped-examples exact-string sweep (all
  three formats; corpus via the sidecar-aware `corpusGraph` path — the
  raw-source path false-negatives the 20 image files, exactly as the
  sweep memory warns): corpus 136/137 + examples 8/8 = **144/145**, the
  single diff being the intentional 03-subgraph-cluster deferral. Status
  header + §0 updated; this is the port's steady state: every gated
  input the app can produce through the `dot` engine matches viz-js
  13.0.1 character-for-character.
- **2026-07-16 (165–169)** — **Five user-reported diagrams added and closed
  same-day; corpus 141/142, total gate 149/150.** Each landed a deferred
  subsystem or a frame bug:
  - **165-htmlsides**: per-CELL HTML border/cellpadding resolution
    (size_html_cell chain; `sides` never enters sizing), `doBorder` side
    polylines (all 14 combos), `poly_gencode`'s peripheries==0-but-filled
    box for filled plaintext.
  - **166-uml-class**: HTML-in-record fields (parse_reclbl html mode; each
    field an LT_HTML sub-label), the **xlabel subsystem** (`addXLabels` +
    `placeLabels`/`xladjust` in the new `XLabels.scala`; placed labels grow
    the bb pre-translation), `dir`/arrow-type flags (`arrow_flags`,
    empty/diamond/odiamond, symmetric tail clips + `sp`), HTML side ports
    through the unified record channel (`gvHtmlPort` + pos_html_tbl sides
    mask; legacy path retired), nested-table STRETCH (pos_html_tbl),
    record clips against the FIELD-TREE root box, record field text through
    the label machinery (raw `\N` sizes as the node name — the resize
    int-floor had hidden the wrong base), `estimate_text_width_1pt` walks
    UTF-8 BYTES (2-byte chars = two space widths), x11 gray-ramp colors.
  - **167-grid**: `graph [rank=same]` as an INHERITED default (rank_set_class
    resolves through cgraph defaults), the long-deferred **flat-edge
    mincross machinery** (`flat_breakcycles` matrix + `flat_reorder`
    postorder toposort + the `left2right` guard in reorder AND transpose),
    locally-declared-empty subgraph attrs shadow root defaults. Chased with
    an instrumented gv (MCTRACE stage dumps).
  - **168-orientation**: **per-component mincross** (decompose +
    init_mccomp slices — the LR flip reverses each component's rank slice
    separately; one global reversal mirrors the component stacking),
    `poly_inside` rotates the canonical query into the TRUE frame
    (ccwrotatepf — first LR × rotated-polygon case), `label=""` ⇒ dimen
    (0,0), and the 0×0-node clip semantics (zero-size skips the scale
    division ⇒ scalex stays 0 ⇒ contains EVERY point — the spline
    collapses to gv's degenerate stub).
  - **169-cluster-attr**: `is_a_cluster` accepts the `cluster` ATTR (and the
    name prefix case-insensitively), **dot1 recursive cluster ranking**
    (interior solves + leader collapse + `interclust1` slack pairs with
    CL_BACK=10 — soft constraints absent from acyclic, so cluster-crossing
    cycles never break edges; root solve unbalanced; all six pre-existing
    cluster files stayed byte-exact through the new path), the
    **ReMincross** whole-graph refine phase (free nodes weave between
    cluster columns; boundaries pinned), the cylinder outline
    duplicate-vertex bisector SEED (atan2(0,0) corrupted the ring),
    `poly_inside`'s cached-segment walk (gv-exact on concave rings),
    edge-label vnodes growing the bb (lw=nodesep, rw=label width), and
    cluster `penwidth` ⇒ stroke-width.
  All suites green (graphvizJVM 708, sharedJVM/JS 172 each, viewer 52);
  gv worktree pristine after both instrumented chases.
- **2026-11-09 (198–203)** — **Nested-cluster mincross, and four smaller
  rules; corpus 173/174, total gate 181/182.** Each input has only explicit
  edges. The Graphviz C source was not on the disk, so each rule comes from
  the known 13.0.1 code and an oracle check on several probes.
  - **198-svg-round-half-even**: C `printf` rounding. viz-js is
    emscripten, so its libc is musl. musl rounds the EXACT binary value, and
    an exact tie goes to the even digit: 92.625 prints as "92.62". The writers
    took the shortest decimal string with HALF_UP and printed "92.63". One
    helper (`Output.cFixed`) now serves each C printf emulation (`d2`, `f2`,
    `g5`, `g6`, the `%f` of an alpha).
  - **199-nested-cluster-mincross, 203-nested-cluster-interior-sawclust**:
    the recursive cluster mincross (`mincross_clust`). The root pass now
    collapses only the TOP-LEVEL clusters, and each one is one column for all
    of its nodes. When cluster K expands, each child cluster of K is a
    skeleton column in K's interior (`build_skeleton`, `interclrep`,
    `install_cluster`), and the child expands only after the refine of K. A
    node finds its rankleader through the first cluster on its path that is
    not expanded (`map_interclust_node`). In K's interior pass, ND_clust is
    set only on the child rankleaders, so the `###` sawclust rule of
    `reorder` applies to them (203). A chain vnode belongs to the deepest
    cluster that holds both ends of its edge (`node_induce`). XCoord takes
    the slice of a cluster as the span from its leftmost to its rightmost
    node, nested ones too (`rec_reset_vlists`/`furthestnode`). Before, the
    port collapsed each innermost cluster as a separate root column, so a
    vnode from outside could land between two parts of one cluster (199:
    `a, v, b`, and gv gives `a, b, v`). Nine more nested probes (three
    levels, sibling child clusters, `rankdir=LR`, a long edge into a child,
    a child in a plain `{}`) agree with gv.
  - **200-cluster-inner-subgraph-order**: `agfstnode(subg)` gives the nodes
    of a subgraph in the GLOBAL creation order (AGSEQ), not in body order.
    For `cluster_s { { a -> c } b }` it is `a, c, b`. `Cluster.transNodes`,
    the dot1 `allNodes` and the rank-set members now use that order.
  - **202-plain-subgraph-inner-edges**: cgraph `installedge` puts an edge in
    each outer subgraph too. So a PLAIN subgraph also lists the edges of its
    plain descendants, and each root edge that `node_induce` puts in a
    descendant cluster. The svg cluster id is `clust<AGSEQ>`, and AGSEQ
    counts the plain subgraphs too (`RSubgraph.seq`): in 202, `cluster_q`
    is `clust6`.
  - **201-subgraph-edge-inner** needs both the nested mincross and the
    node order.
  graphvizJVM 837/837. One older gap came out of the probes: a flat edge
  between two clusters (closed by the next entry).
- **2026-11-09 (204–206)** — **The root's GD_ht1/GD_ht2 stay out of the rank
  heights; corpus 176/177, total gate 184/185.** b89058c7 (193) pushed the
  root's ht2 into ht2(minR) and its ht1 into ht1(maxR), and said that this
  is an identity without an `abomination` rank. That is false with clusters:
  the root's ht2 is the cluster's ht2 + CL_OFFSET (34 against 26). gv's
  `clust_ht` updates the global ranks only `if (g != dot_root(g))`, and only
  `dot_compute_bb` and `translate_drawing` read the root's values. The y
  loop never reads ht2(minR) or ht1(maxR), so the push changed only the
  spline boxes of the top and bottom ranks.
  - **204-flat-edge-between-clusters**: the flat arch `a1 -> b3` over `a3`
    on rank 0 went 8pt too high (bb `0 0 308 166`; gv `0 0 308 157`).
  - **205-flat-label-bottom-rank-clusters**: the same for ht1 on the bottom
    rank (`make_flat_labeled_edge`'s `ydelta`).
  - **206-flat-label-top-rank-clusters**: with an `abomination` rank, a
    top-level cluster on the OLD top rank keeps its ht2 + CL_OFFSET in the
    root's ht2 (the first set_ycoords pass ran before the new rank), so the
    root-level `clust_ht` loop now reads `realMinR` too, as the node scan
    already did.
  193 stays byte-exact without the push: GraphBB reads the root's ht2
  directly. Thirteen probes: the eight that the change touches agree with
  gv; the other five fail on the clean code too, for the three older gaps in
  §0 and for no new reason. graphvizJVM 846/846.
- **2026-11-09 (207–222)** — **Rank sets in the dot1 ranker; corpus 192/193,
  total gate 200/201.** `rankedDot1` (the path for graphs with clusters) had
  no rank-set step, so each `rank=same|min|max|source|sink` subgraph was
  lost, at the root and in each cluster (207: a, m, b on three ranks; gv
  puts them on one). `rankedDot1` is now one level helper, `rankLevel`,
  that runs gv's `dot1_rank` for the root and, through `collapse_cluster`,
  for each cluster:
  - `collapse_sets`: a cluster comes first (`is_cluster` before the `rank`
    attr, 216), then a set (`agget(S, "rank")` with the scope defaults and
    the exact keywords, 222). The walk goes into a plain subgraph, but not
    into a set or a cluster (221). A set unions its members (with the nodes
    of nested subgraphs) to its first member in AGSEQ order; min and
    source sets join the minset of the level, max and sink sets its maxset.
  - `class1`: the `interclust1` slack edges go to the UF roots, so the slack
    edge of a set member goes to its set root (213, 214).
  - `minmax_edges`, `decompose`, `acyclic` on the leader fast graph (215: a
    cycle that only the union makes), `minmax_edges2`, then `rank1` per
    component. `minmax_edges` also reverses a slack aux edge into the
    minset (219).
  - Each edge gets its orientation from the lowest level that holds both of
    its ends.
  The class1 fast graph is now one class, `FastGraph`, that `rankedGlobal`
  also uses. Each graph without `newrank` and without a cross-cluster set
  now goes to `rankedDot1`, also a graph without clusters, as in gv. The
  corpus stayed byte-exact, and the old path gave wrong ranks for a set in
  a set and for an unknown `rank` value. `rankedGlobal` now serves only
  `newrank` and the 03 exception. Corpus cases 208–222 cover a set at the
  root next to a cluster, min/max/source/sink in a cluster, a nested
  cluster, slack edges, the leader cycle, `rankdir=LR`, and a flat cycle.
  The probes found four older gaps that are not ranking (§0, items 4–7).
  graphvizJVM 894/894.
- **2026-11-09 (223–244)** — **Flat edges between one pair route as one
  group; corpus 214/215, total gate 222/223.** The port routed each flat
  edge alone, so `{rank=same; a -> b; b -> a}` gave two straight lines on
  top of each other (§0 item 5). gv's `dot_splines_` gives `make_flat_edge`
  all the edges of one main edge (`getmainedge`) at once. The local C clone
  of §6 is not on this host, so the C came from the 13.0.1 tag on GitLab.
  - **The main edge.** class2 merges a same-direction duplicate
    (`merge_oneway`). The last pass of `flat_reorder` turns each flat edge
    that points right to left (left to right under `GD_flip`), and
    `flat_rev` merges it into the opposite edge. This pass also turns the
    weight-0 and `constraint=false` edges, which `flat_search` skips (231,
    233). Thus, in one graph, all edges of a pair in the two directions have
    one main edge, in AGSEQ order. An edge between two clusters, or between
    a cluster and the root, comes from `interclexp` after these passes, so
    only one direction shares a main edge there (237, 238, 240).
    `Spline.flatGroupKey` has this rule.
  - **Adjacent ends** (`make_flat_adj_edges`): `makeSimpleFlat` puts the
    `cnt` edges between ±ND_ht/2 (223–226, 230 in LR with ND_ht = 54, 234
    in a cluster). `makeSimpleFlatLabels` sorts the edges with
    `edgelblcmpfn` (musl qsort), draws the first one straight with its label
    above, and sends the others down and up in turn round an 8-point polygon
    (228, 229, 232, 236, 243, 244). `simpleSplineRoute` needs
    `Pshortestpath` (pathplan/shortest.c) for a general simple polygon, now
    ported in full: the ear-clip triangulation, the triangle strip, and the
    funnel deque.
  - **Non-adjacent ends**: the `make_flat_edge` box loop with
    stepx = Multisep/(cnt+1) and stepy = vspace/(cnt+1) (227, 241). A
    labelled edge routes alone, and its label node follows `ED_to_virt`: the
    turned `b -> a` puts its label on the node of `a -> b` (235, 239, 242
    in LR). Between two clusters each direction keeps its own label node
    (191).
  The probes found five more gaps (§0, items 8–12). graphvizJVM 960/960.
- **2026-11-09 (245–260)** — **The clustered mincross has the flat
  machinery; corpus 230/231, total gate 238/239.** In a graph with
  clusters, a flat edge did not fix the order of its ends (§0 item 4). For
  `cluster_c { p; q; p -> q [minlen=0]; r -> p }`, `build_ranks(clust)`
  walks GD_nlist backward, seeds q before r, and gives `q, p`. gv's
  `flat_reorder(clust)` then puts p first, but `Order.orderClustered` had
  only `flat_mval`. Now:
  - **The root pass** gets the flat edges whose two ends are root nodes
    (`interclrep` drops a flat edge with an end in a cluster), so
    `runMincross` runs `flat_breakcycles`/`flat_reorder`/`left2right` there
    (249: `m -> n` at the root). `decomposeOrder` follows the flat lists
    too (`search_component`).
  - **Each cluster** (`mincross_clust`): `expandCluster` adds the flat edges
    of the cluster (`class2(subg)`) and the flat edges across its boundary
    as root edges (`interclexp`, with `find_flat_edge`). `refineCluster`
    then runs `flat_breakcycles` and `flat_reorder` on the slice of each
    rank, and `left2right` reads the matrix of the cluster in `reorder`
    (muststay) and in `transpose_step` (245–252: nested, LR, a label, edges
    to and from a root node).
  - **ReMincross**: `left2right(root)` pins a pair of two clusters, and
    reads the ROOT matrix for the other pairs. gv reads it at ND_low, which
    the cluster's `flat_breakcycles` set again to the slice index. So a
    root flat edge can pin two nodes of one cluster (258). This is
    deterministic gv behaviour, so the port copies it.
  - **`zapinlist`**: gv removes an item from an edge list by moving the last
    item into its slot. `flat_rev` now does the same, in both paths (259,
    260 without and with a cluster: gv gives `x, a, d, c`).
  - `flat_mval` reads the flat lists as they are now, with the weight-0
    edges too.
  253–257 were green before and guard the change: a root flat pair next to
  a cluster, crossing pressure, a flat chain, a flat cycle, and a weight-0
  edge. Two more probes check that a flat pair across a cluster boundary
  still routes as two groups. The probes left four gaps (§0, items 13–16).
  graphvizJVM 1008/1008.
- **2026-11-09 (261–269)** — **A rank set with a member in a foreign
  cluster is the 03 case; corpus 239/247, total gate 247/255.** The 03 rule
  of `Rank.rankedImpl` sent a graph to `rankedGlobal` only when the DIRECT
  members of a set were in two different TOP-level clusters (§0 item 7).
  Oracle probes showed that gv's dot1 fails in more cases:
  - `collapse_rankset` unions ALL nodes of the set (`agfstnode`, also the
    nodes of nested subgraphs) and gives each one a set type.
    `mark_clusters` resets only the CLUSTER-typed nodes, so it deletes each
    set member from a child cluster ("already in a rankset, deleted from
    cluster"). When the set comes before the cluster, `node_induce` deletes
    the member instead. `collapse_sets` does not go into a set, so a
    cluster inside a set is never collapsed, and gv does not draw it.
  - Thus gv drops the set (262, 264), deletes the member from its cluster
    (263, 266), does not draw a cluster (265), or gives the 0×0 drawing of
    03 (261: a root set whose members are ALL in one cluster, so "crosses a
    boundary" was too narrow). 267 gets its `rank=same` from the cluster
    around it: cgraph gives a new subgraph the values of its parent.
  - The rule is now `foreignClusterRankSet`: a plain subgraph S with a
    valid `rank` (exact keyword, from `RSubgraph.attrs`) that has a node,
    also through a nested subgraph, in a cluster that is not an ancestor
    of S. A cluster inside S counts. Each of 261–267 is a deferral with a
    newrank twin (261b–267b), and `ClusterSpec` gates the verbatim file
    against the twin, as for 03/03b (`OracleHarness.newrankTwins`).
  - gv dot is sound for two more probes, so they are plain corpus cases:
    268 (`rank=foo` across two clusters is not a set; the old rule took it
    as one) and 269 (a root `rank=same` after the subgraphs does not reach
    them: `bindattrs` declares `rank` with "" first, and the root update
    keeps the old value in each existing subgraph; the old rule read the
    root value).
  - `rankConstraints` (the global path) had the same misses. It now follows
    dot2 `compile_samerank`: the members of a set are all nodes of the
    subgraph, the kind is an exact keyword from `RSubgraph.attrs`, and a
    cluster can be a set. 265b–267b need this.
  - The writer's `rank` echo now reads `RSubgraph.attrs`, with no root
    fallback (§0 item 6): gv lists `"rank": "same"` for a cluster or a
    plain subgraph inside a set, and nothing for 269's clusters.
  No earlier corpus case changed. The probes found two newrank gaps (§0,
  items 17–18). graphvizJVM 1070/1070.
- **2026-11-09 (270–278)** — **The second `set_ycoords` pass starts from
  the first one; corpus 248/256, total gate 256/264 (with 261–269).** gv's `dot_position`
  runs `set_ycoords`, then `flat_edges`, and runs `set_ycoords` again when
  `flat_edges` makes a label vnode for a labelled flat edge that is not
  adjacent (§0 item 3). Nothing resets the height state between the two
  passes. The port ran one pass, and copied the carry-over only for the
  root, with two `realMinR` special cases. Now `Coord.yInfoImpl` has a local
  function, `setYcoords`, for one pass. It runs one time, or two times when
  `Order` gives flat label vnodes, on one shared state:
  - **The carried state**: the rank heights `pht`/`ht1`/`ht2`, the
    `GD_ht1`/`GD_ht2` of each cluster and of the root, and the growth that
    `adjustRanks` gave in the first pass. The node scan uses gv's rule: when
    `pht` grows, `ht1`/`ht2` go back to the node value (`rankHt`).
  - **A label band counts two times.** `clust_ht` starts from the carried
    `GD_ht2` and adds `GD_border[TOP].y` again (270: the top of cluster_p is
    107 + 26 + 2 × 24.8 = 182.6, not 157.8). The same occurs at the bottom
    with `labelloc=b` (271), in nested clusters (272), for clusters below
    the top rank (274), for a flat edge in a labelled cluster (275), with
    `rankdir=BT` (276), and with `ranksep=equally` (277).
  - **Under flip**, `clust_ht` adds no band. But the `adjustSimple` growth of
    the first pass stays in `GD_ht1`/`GD_ht2` and in the rank heights, and
    the second pass spaces the ranks from these values (278: the old code
    made the LR drawing 48pt too narrow). 273 was green before, and guards
    this path.
  - **The flat label vnode** has `ND_clust == NULL`, because `make_vn_slot`
    makes it after `mark_lowclusters`. So it changes only the heights of its
    rank, and never the `GD_ht2` of the root. The `abomination` rank starts
    at 1 in all four heights. `flat_node` gives rank r−1 at least the label
    half-height before the second pass.
  - **`add_box`** (splines.c:346) adds a box only when LL < UR on both axes.
    With two bands, the floor of the label box in `make_flat_labeled_edge`
    is below the top of the end boxes. gv drops the inverted boxes. The port
    kept them, `checkpath` failed, and the edge became a straight line. The
    flat-label branch now has the same filter as the regular edges.
  The C came from the 13.0.1 tag on GitLab. Two more probes (nested labels
  in LR, a tall flat label without clusters) agree with gv on the old and on
  the new code. graphvizJVM 1097/1097 (with 261–269).
- **2026-11-09 (280–288)** — **The flat arch with edge labels, and flat
  edges in line mode; corpus 257/265, total gate 265/273 (with
  261–278).** Two gaps of `make_flat_edge` (dotsplines.c:1562) in
  `Spline.scala` are closed (§0 items 8 and 9).
  - **The arch height** (`makeFlatArch`). gv tests `r > 0`, not the lowest
    rank. When the graph has edge labels, gv measures `vspace` to rank r−2,
    not to r−1, because r−1 is a label rank. The port always used r−1, so
    each arch on a rank below a labelled edge was too low (280, 281 with
    the label two ranks up, 283 in LR, 284 with a cluster). On rank 1 with
    a label, r−2 is the `abomination` rank −1 (282). 288 passed before and
    guards the `r > 0` test: a rank 0 under rank −1 takes `GD_ranksep`.
    gv has no defined behaviour on rank 1 when rank −1 does not exist (§0
    item 9). The port uses r−1 there.
  - **Line mode.** With `splines=line`/`false`, an unlabelled non-adjacent
    flat edge goes to `makeSimpleFlat`, as in gv. This test comes before
    the port test and the bottom-port test. A straight line (285), a
    spindle of two edges (286), and compass ports (287). `makeSimpleFlat`
    now adds the ports of `edges[ind]` to tp and hp, as gv does, also when
    edges[ind] goes from hn to tn. Each end reads its clip flag and `bp`
    from the port of its own edge, so a compass end stays on the port
    point. The group follows `edgecmp`: an edge with ports compares its own
    ports, and an edge without ports compares the ports of the main edge.
    Without ports, `makeSimpleFlat` gives the same values as before.
  The probes found three more gaps (§0, items 19–21). graphvizJVM
  1124/1124 (with 261–278), all modules 2915.
- **2026-11-23 (289–293)** — **HTML-like labels on clusters and on the root
  graph.** A cluster label `label=<<b>…</b><br/>…>` showed its markup as
  text, and the layout measured the markup as plain text. The cause:
  `RSubgraph` kept only the label string, not its `LT_HTML` flag, and
  `Cluster`, `Coord.graphLabelPad`/`graphLabelPaddedWidth`, the root
  `lwidth`/`lheight` in `Output`, and `Svg` used the plain-text size and
  `textAt`/`textLines`. Now `RSubgraph.labelHtml` keeps the flag,
  `NodeSize.graphLabelDimPt` gives the `make_html_label` size (the node
  HTML layout), and `Svg.htmlLabel` draws the label with `htmlText` /
  `htmlTable` at `lp`. A table in a graph or cluster label takes its
  border colour from `pencolor`, else `color` (`getPenColor`). Probes:
  289 (the user's cluster, `labeljust=l`), 290 (root label), 291 (cluster
  table with `color`, `labeljust=r`, `labelloc=b`, and an inline `<i>`),
  292 (root label wider than an LR drawing, `labelloc=t`). 292 also found
  an old gap in `htmlText`: `text-decoration` came after `fill`, and `<s>`
  drew nothing. svg_textspan puts weight, style, text-decoration,
  baseline-shift, font-size, fill, in that order (293). All byte-exact.
- **2026-11-23 (294)** — **A PostScript font alias with `<b>`/`<i>` wrote
  an attribute two times.** With `fontname="Helvetica-Bold"`, `svgFontAttrs`
  writes `font-weight="bold"` from the alias, and `htmlText` wrote it again
  for a `<b>` run (and for every run, because it also took bold from the
  font name). The SVG was not well-formed XML, and the viewer canvas was
  empty. `svg_textspan` writes the `<b>` weight only when the alias gives
  no weight, and the `<i>` style only when the alias gives no style. Only
  the HTML flags set bold and italic, never the font name. The same name
  rule was wrong in the text widths: `estimate_textspan_size` takes bold
  and italic from the flags only, and `Helvetica-Bold` matches no metrics
  family, so it uses the Times widths. `HtmlLayout.itemWidth`,
  `NodeSize.polyMetrics` and `RecordLabel.textDimen` now use the flags
  only (a plain or record label has no flags). Probe 294: an HTML cluster
  label and two HTML nodes in `Helvetica-Bold`/`Helvetica-Oblique`, a
  quoted `Times-Bold` box and a `Helvetica-BoldOblique` record. Byte-exact.
  Backing test: `HtmlFontAliasSpec`. graphvizJVM 1162/1162.
- **2026-11-23 (295–305)** — **The labels at the ends of an edge
  (`headlabel`, `taillabel`).** The port did not draw them. A UML diagram
  lost its 31 multiplicities. Ported, as in gv 13.0.1:
  - `common_init_edge`/`initFontLabelEdgeAttr` (utils.c:461, 530): the
    text and the font. `labelfontsize`/`labelfontname`/`labelfontcolor`
    default to the font of the edge. A plain end label decodes its HTML
    entities (`htmlEntityUTF8`). `XLabels.endLabel`.
  - `place_portlabel` (splines.c:1338), called by the dotsplines.c:454
    loop only when the graph declares `labelangle` or `labeldistance`. It
    sets the label at 10 × `labeldistance` from the end of the spline, at
    the angle of the spline end plus `labelangle` (default -25). The loop
    calls updateBB for each head label also when the edge has no value of
    its own. Then the label is not set and its pos is (0,0), and gv grows
    the bb by a box at the canonical origin. The port keeps this box
    (`XLabels.Result.stray`, probe 298).
  - `addXLabels` (postproc.c:402): each other end label is an external
    label, anchored at `edgeTailpoint`/`edgeHeadpoint`. The object order per
    out-edge is label, tail label, head label, xlabel. The set cluster
    labels are now obstacles too (`addClusterObj`, postorder); the port had
    left them out.
  - **The R-tree of lib/label** (index.c, node.c, split.q.c, rectangle.c,
    `xlhdxload`): probe 304 placed one tail label on another side. On the
    no-zero-overlap path, `recordIntrsx` keeps the first object of bucket
    5, thus the ORDER of the candidates changes the area sums. gv loads the
    objects in Hilbert order into an R-tree (64 slots per node, quadratic
    split), and `RTreeSearch` gives the hits of a leaf in reverse slot
    order. The port had a linear scan in object order. Now `XLabels.RTree`
    builds the same tree, with two gv quirks: `CombineRect` takes `fmin`
    for the upper sides too, and the areas are `uint64_t` (a subtraction
    can wrap). For equal Hilbert keys the port puts the later object first
    (an approximation of the cdt Dtobag splay order).
  - Output: svg draws the head label, then the tail label, after the xlabel
    (`emit_end_edge`), with the anchor `{id}-headlabel`/`{id}-taillabel`
    when `headURL`/`headhref` (else the URL of the edge) or an explicit
    `headtooltip` is set; json0 writes `head_lp`/`tail_lp` (output.c:385).
    HTML end labels use `Svg.htmlLabel`. dot_json needed no change.
  Probes: 295 (plain, parallel edges, self-loop, two lines), 296 (`dir`
  back/both/none, `arrowtail`), 297 (`fontname`/`fontsize`/`fontcolor` and
  the `labelfont*` attributes), 298 (`labelangle`/`labeldistance`, the
  clamp at -180, the stray box), 299 (with `label`, `xlabel` and node
  xlabels), 300 (clusters with labels), 301 (`rankdir=LR`), 302 (HTML end
  labels), 303 (`URL`/`headURL`/`tailtooltip`/`headtarget`, entities), 304
  (crowded end labels near cluster labels, the R-tree order), 305 (LR,
  clusters, `dir=back`, angle, and all label kinds). All byte-exact. The
  probes found the open items 22–24 (§0). Backing test: `EdgeEndLabelSpec`
  (its numbers are now the 13.0.1 values; gv 14.1.5 gives other ones).
  graphvizJVM 1198/1198, viewer 670/670.
- **2026-11-23 (306–311)** — **HTML entities in each plain label.**
  `make_label` (labels.c) calls `htmlEntityUTF8` for each plain label. The
  port did this for `headlabel`/`taillabel` only. A node, edge, xlabel,
  cluster, root or record label showed its raw text (`Vec&lt;T&gt;` on the
  screen, `&amp;lt;` in the svg), and its size came from the raw text.
  Ported, as in gv 13.0.1:
  - **One place.** `NodeSize.labelLinesJust` is the make_label path of
    each plain label kind, in the order of C: `strdup_and_subst_obj0`
    (`\N`, `\G`; each other escape stays), then `htmlEntityUTF8` (or
    `latin1ToUTF8`), then `make_simple_label` (`\n`/`\l`/`\r`, a newline
    character, `\c` → `c`). Thus `&#92;n` is a line break, and `\N` gives
    the node name with its entities decoded. `NodeSize.LabelCtx` carries
    the names and the charset. For an edge or a graph, `\N` stays and
    shows `N` (before, it gave ""). In a cluster label, `\G` is the name
    of the cluster. The decoder is in `Entities`; `XLabels.endLabel` now
    keeps the raw text.
  - **`htmlEntity` (utils.c).** A name has at most 8 characters before the
    `;` (`ENTITY_NAME_LENGTH_MAX`), thus `&thetasym;` stays. `&#` takes at
    most 6 decimal digits, `&#x` at most 5 hex digits. A `;` is necessary.
    `&#;`, `&#x;` and `&#0;` give `&` and drop the rest. An unknown name, a
    bare `&` and `&amp` (no `;`) stay as they are.
  - **`charset=latin1`** (findCharset, input.c): `latin1ToUTF8` reads each
    byte as a Latin-1 character, thus `café` shows `cafÃ©`. The json
    writers (`stoj`) then call `latin1ToUTF8` for each name and value, so
    `"label": "x<y"` for `x&lt;y`. Without latin1 the json keeps the RAW
    attribute.
  - **svg.** The text spans escape the decoded text (`{raw}`: `Vec&lt;T&gt;
    &amp; Option`). A plain cluster label now goes through `textLines`
    (before, `textAt` drew one raw line). The names in `<title>` and in the
    comments keep an entity (`xml_isentity`, flag `raw` not set):
    `n&amp;m`, not `n&amp;amp;m`. `xmlHref` uses the same test.
  - **Tooltips.** A default tooltip is the text of make_label (`lp->text`:
    decoded, `\N` expanded, `\l` kept). An explicit tooltip goes through
    `preprocessTooltip` (emit.c): the entities, `interpretCRNL`, then
    `strdup_and_subst_obj`.
  Probes: 306 (node, edge, xlabel, end, cluster and root labels; named,
  decimal and hex entities), 307 (entities with `\N`, `\G`, `\l`, `\r`,
  `&#92;n`, a newline character, node names with entities), 308 (record and
  Mrecord fields), 309 (unknown and bad entities, a bare `&`), 310
  (`charset=latin1`), 311 (default and explicit tooltips). All byte-exact
  in svg, json0 and dot_json. The probes found the open items 25–26 (§0).
  Backing test: `PlainLabelEntitySpec`. graphvizJVM 1222/1222, viewer
  671/671.
- **2026-12-01 (414)** — **Cluster edges between one pair of leaders merge
  in the collapsed pass, and a chain between two child clusters is narrow;
  corpus 345/353, total gate 358/367.** Two causes, found with the
  instrumented gv (§2.5).
  - **414-cluster-siblings-order**, a 1-minimal reduction of the shipped
    example `notations/call-graph-graph-explorer`: six sibling clusters at
    the root. The ranks agreed, but the order of the clusters in the ranks
    did not. Cause: `interclrep` (class2.c:112). When the two rankleaders of
    a cluster edge have a fast edge already (`find_fast_edge(t, h)`), gv
    merges the edge into that fast edge with `merge_chain`. The
    ED_xpenalty adds up, and gv makes no second edge. Thus `b1 -> d1` and
    `b1 -> d2`, with d1 and d2 in cluster_d, give ONE edge `Sk(b) -> Sk(d)`
    with xpenalty 2. The port made two parallel edges with xpenalty 1. The
    crossing count is the same, but the median is not. The first different
    value is at pass 0, iter 1, rank 1: on the up pass, `medians` of Sk(b)
    reads [d, d, e] in the port (median 0) and [d, e] in gv (mean 128).
    Fix: the collapsed pass of `Order.orderClustered` merges a segment with
    two real ends and an end in a cluster into the fast edge of its leader
    pair, and it reads the ED_xpenalty of each fast edge (`cWt`). Before,
    each edge had xpenalty 1 in that pass. Now a merged multi-edge, a
    `constraint=false` edge (0) and a `group` edge (CL_CROSS) keep their
    xpenalty, because `virtual_edge` copies it.
  - **The example** had a different cause: its mincross order was already
    gv's. A chain between two sibling child clusters of one cluster (for
    example `WrittenEffects.rules -> Rule.||` in the package cluster
    `settings`) comes from the `class2` of that parent cluster.
    `incr_width` (class2.c:43) reads `GD_nodesep` of that cluster, which gv
    does not set (0), so the vnodes keep lw = rw = 1 (the gv probe shows
    1). The port used 1 only when the two ends had the same INNERMOST
    cluster, and gave these vnodes 1 + nodesep/2 = 10. The drawing was 33pt
    too wide (bb 1133 vs 1100). Fix: `Cluster.chainInCluster` (the two ends
    have the same top-level cluster) for `XCoord` and `Spline`. The example
    is byte-exact and out of `deferred`.
  - **Fuzz check**: 182 graphs (414, the example and 180 random graphs with
    sibling and nested clusters) against viz-js. At HEAD 35 differ; with
    the two fixes 9 differ. No graph that agreed before differs now. The
    nine are §0 item 28; §0 item 27 is a related gap without a case.
  - **Build note**: Homebrew bison was not installed. Apple's bison 2.3
    built the grammars through a shim that rewrites the four Bison-3
    directives (`%require`, `%define api.prefix`, `%define api.pure full`,
    `%param`) and moves the `%code requires`/`%code provides` blocks into
    the prologue and the header. gv worktree pristine after.
  graphvizJVM 1499/1499 (before: 1497/1499, 414 failed in
  `CorpusByteExactSpec` and `DifferentialSpec`).
- **2026-12-01 (415–417)** — **The nine random cluster graphs of §0 item 28
  agree with gv; corpus 348/356, total gate 362/370.** Three causes, found
  with the instrumented gv (§2.5: probes in `rank1`, in `mincross_clust`
  after `expand_cluster`, and in `flat_mval`).
  - **415-cluster-rank-tie** (the four rank cases). A cycle across three
    clusters gives several rank sets with the same NS cost (35 in 415), so
    the order of the NS input decides. `rank1` (rank.c:373) runs the NS on
    each component, and GD_nlist is the component list of `decompose`: the
    nodes in the order of the walk, with the slack nodes of `interclust1`
    where the walk finds them. `init_graph`, `init_rank` and
    `feasible_tree` walk that list. The port gave the NS the UF roots in
    node order, then all the slack nodes. Fix: `Rank.rankedDot1` runs
    `NetworkSimplex.solve` on each list of `fg.decompose`. gv puts c3n0 on
    rank 3, and the port put it on rank 0. `rankedGlobal` keeps
    `solvePerComponent`. One of the four (rnd7_52) also needs 416.
  - **416-cluster-edge-count** (four order cases, and the shipped example
    `layouts/manual-cellular-respiration`, which is out of `deferred` now).
    A one-rank edge with an end in a cluster is one fast edge in gv.
    `interclrep` merges such edges into the fast edge of their leader pair
    (414 did this for the collapsed pass only). When a cluster expands,
    `map_path` (cluster.c:75) moves each edge of a fast edge F to its new
    pair of live ends, in the interclexp order. While ED_count(F) > 1, the
    edge makes a new fast edge (and ED_count(F) − 1), or `merge_oneway`
    adds its xpenalty to the fast edge of its pair. When ED_count(F) is 1,
    the edge makes a new fast edge, or it adds 1 to the ED_count of the
    fast edge of its pair, and the xpenalty stays. In 416, the probe after
    the expansion of cluster_1 shows `c1n1 -> cluster_2 (count 2,
    xpenalty 1)`. `rebuildAdjacency` made one entry for each segment, so
    the medians of c1n1 read [cluster_2, cluster_2, cluster_3] (the median
    is cluster_2), and gv reads [cluster_2, cluster_3] (the mean). Thus the
    port put c1n1 left of c1n0. Fix: `Order.orderClustered` keeps a `FastE`
    record (the pair, ED_count, ED_xpenalty, the ports) for each such
    edge. `createFEs` is `interclrep` for the class2 of one graph,
    `splitFEs` is `map_path` in the interclexp order and then
    `remove_rankleaders`, and `rebuildAdjacency` adds one entry for each
    live record. The ports of a record follow `virtual_edge`: an end at a
    rankleader has no port. This closes §0 item 27.
  - **417-cluster-flat-mval** (one order case). The flat edge c2n0 -> c3n1
    goes between two clusters. In the passes of cluster_3,
    `flat_mval(c3n1)` reads ND_mval(c2n0), and the probe shows −1: the
    passes of cluster_2 set it (c2n0 has no fast edge). So gv does not move
    c3n1. The port made a new `Mval` for each pass and read 0, so c3n1 got
    the value 1 and went left of c3n0. Fix: the cluster passes and
    ReMincross share one `Mval` (`mvalG`). It starts with the values that
    the root pass left (`FlatSink.mval`), and `rebuildAdjacency` gives each
    value to the new record of its node. This closes one half of §0 item
    15.
  - **Fuzz check**: the 182 graphs of item 28: 9 differ at `6011c3bc`, 0
    now. A new set of 300 graphs from the same generator (seeds 23, 29,
    31): 10 differ at `6011c3bc`, 0 now. A second generator with nested
    clusters (depth up to 3): 150 graphs without parallel edges, 36 → 2;
    100 graphs with parallel edges and 2-cycles, 35 → 15. In each set, no
    graph that agreed before differs now. Each case was reduced two times:
    at `6011c3bc`, and with only the fix of its own cause taken out. The
    two reductions are the same. Each new corpus case fails in
    `CorpusByteExactSpec` without its own fix, and passes with it. The
    graphs that still differ are §0 item 29.
  - **Tools**: the reducer keeps the class of the difference (RANK: a rank
    differs; ORDER: the same ranks, an order in a rank differs; POS: the
    same ranks and orders, a position differs). With a rank index for each
    node, four of the nine differ in the ranks (item 28 said one). The
    build used the bison shim of the 414 entry. gv worktree pristine
    after.
  graphvizJVM 1507/1507 (at `6011c3bc` the three new cases fail in
  `CorpusByteExactSpec`), viewer 1478/1478.
- **2026-12-01 (418, 419)** — **The two nested-cluster graphs of §0 item 29
  agree with gv; corpus 350/358, total gate 364/372.** Two causes, found
  with the instrumented gv (probes: the rank rows and the count after each
  `mincross_step`, and the aux graph of the x solve before `rank`).
  - **418-cluster-stale-cross** (an order case). `ncross`
    (mincross.c:1645) keeps one count for each rank (`cache_nc`, the
    crossings between r and r + 1) and a flag (`valid`). gv clears a flag
    only in `build_ranks`, `merge_ranks`, `flat_reorder` (rank r only),
    `reorder` (r and r − 1 when the order changed), `transpose_step` (r,
    and r − 1 and r + 1 inside the ranks of the graph of the pass) and
    `restore_best` (the ranks of the graph of the pass). So in a cluster
    pass a swap on the top rank of the cluster does not clear the count
    between that rank and the rank above it. In 418 the pass of cluster_13
    gives the order `k16n2 k16n1 k16n0 k14n0` the count 5 at iteration 0
    and 6 (stale) at iteration 3, so gv keeps another best order. The port
    counted from the start each time. Fix: `Order.orderClustered` keeps
    the cache with these rules. The root pass gives its last state
    (`FlatSink.nc`): in the root pass each change clears the right ranks,
    so a valid rank has the count of the final order of the LAST component
    (0 for a rank with no node of that component). After `restore_best`
    with a best count of 0, each rank is invalid.
  - **419-cluster-out-order** (positions only). `make_edge_pairs`
    (position.c) makes the slack nodes in the order of ND_out of each node,
    and a tie in the x solve reads that order. With clusters, ND_out
    changes in the cluster passes. In 419, class2(cluster_5) makes
    k5n1 -> cluster_9 first, and interclexp(cluster_5) appends
    k5n1 -> k3n0. When cluster_9 expands, `map_path` appends k5n1 -> k9n0,
    and `remove_rankleaders` deletes k5n1 -> cluster_9 with `zapinlist`,
    which puts the last edge (k5n1 -> k9n0) in its slot. The port ordered
    ND_out with a rule (the edges of the cluster first, then the edges
    with the node as the original tail, then as the original head), so it
    made the pair of k5n1 -> k3n0 first: k5n1 at x=58, gv 56. Fix: the
    fast-edge records of 416 are now a list model (`SimE`), and
    `createFEs` is now `class2Level`. Each class2 appends the skeleton
    edges of its child clusters, then its edges in the class2 order. `map_path` appends a new first or last segment of a
    chain (or a new one-rank fast edge) and deletes the old one.
    `remove_rankleaders` deletes the edges of the rankleaders, and each
    delete is `zapinlist`. `Order.Result.outOrder` gives ND_out of each
    real node, and `XCoord` orders the out-segments of a node by it. The
    old rule stays only for concentrate=true (`Concentrate.result` gives
    other segments).
  - **Fuzz check**: the nested set without parallel edges: 150 of 150
    agree (2 differed). The sets of 182 and 300 graphs: all agree still.
    The nested set with parallel edges and 2-cycles: 15 differ, as before
    (§0 item 30). No graph that agreed before differs now. Each case was
    reduced again with only its own fix taken out, and the reductions are
    the same. 418 fails in `CorpusByteExactSpec` without the cache, and
    419 fails without the list model.
  graphvizJVM 1513/1513, viewer 1478/1478.
- **2026-12-01 (420–425)** — **2-cycles and parallel edges: §0 item 23 is
  closed, item 30 is mostly closed; corpus 356/364, total gate 370/378.**
  Five causes, found with the instrumented gv (the aux graph of the x solve
  before `rank`, and the edges of json0):
  - **420-two-cycle, 421-two-cycle-chain** (item 23). For a back edge,
    class2 (class2.c:256) walks the out-edges of its head. The first
    opposite edge gets its chain at once, and when the two edges are
    unlabelled with equal ports, `merge_chain` merges the back edge into
    that chain (ED_count, ED_xpenalty and ED_weight add, `incr_width` on
    each vnode). Then `make_regular_edge` draws the two edges as one
    bundle, Multisep apart, the back edge reversed (MAKEFWDEDGE). The port
    did this with concentrate=true only (the edge IGNORED). Fix: without
    concentrate, `Order` puts the back edge in the class of the opposite
    edge (`mergedInto`), when the two ends are direct members of one graph
    (an edge with an end in a child cluster goes to `interclrep` first).
    `Spline` gives each member of a bundle its own `reversedWork`, and the
    rep is the first member. In 420 the two edges were on one line; in
    421 the x coordinates differed.
  - **422-cluster-two-cycle.** `interclrep` and then `map_path` put two
    edges of a 2-cycle across a cluster border into ONE fast edge (the
    second one only adds 1 to ED_count). `make_edge_pairs` makes one slack
    pair for it, and `getmainedge` leads both edges to the edge that made
    the fast edge, so they are one bundle. Fix: the fast-edge records of
    `Order` know their maker (`FastE.creator`) and the edges whose weight
    they carry (the maker and each `merge_oneway`). `Result.fastRep` (by
    dedge) and `Result.fastWeightSegs` (by segment) export this. `XCoord`
    makes a slack pair only for the maker's segment, with the summed
    weight, and `Spline` makes the other edges members of the maker's
    bundle (`bundleRep`).
  - **423-cluster-flat-two-cycle.** A flat 2-cycle across a cluster
    border: the interclexp of the cluster makes two root flat edges, and
    no `flat_rev` merges them (no flat_breakcycles sees an edge with an
    end outside its graph). `make_LR_constraints` (position.c) makes an
    aux edge for the first one, and the second one finds it
    (`find_fast_edge(t0, h0)`) and only raises it: MAX of minlen and of
    weight. The port made an aux edge for each direction. Fix: with
    clusters, `Order.Result.flatOut` gives ND_flat_out after mincross, and
    `XCoord` makes the flat constraints from it as gv does: each adjacency
    edge starts with weight 0, and each flat edge raises an aux edge that
    exists, or makes one when it is unlabelled. Without clusters the old
    path stays.
  - **424-nested-parallel-weight.** Each interclexp that sees a parallel
    pair merges the second edge into the new chain of the first one again
    (`merge_chain`, the weight adds), and interclexp uses `agcontains`,
    which counts the nodes of nested clusters. `XCoord.mergeVisitors` and
    `rebornAt` read `CInfo.members`, which has the direct members only, so
    an edge into a nested cluster missed the pass of each outer cluster.
    Fix: they read the node set of each cluster with its nested clusters.
  - **425-flat-minlen-trunc.** In `make_LR_constraints`, `int m0 =
    ED_minlen(e) * nodesep + width` truncates, and `make_aux_edge` gets that
    int. The port rounded it (120 where gv has 119).
  - **Fuzz check** with the stricter compare (json0 nodes, boxes and edge
    splines): the nested graphs with parallel edges and 2-cycles went from
    30 to 60 of 100 that agree in full, and from 15 to 3 that differ in the
    nodes (§0 item 30). The other sets did not change (§0 item 31 has
    their spline gaps). No graph that agreed before differs now. Each
    case was reduced again with only its own fix taken out (the item 23
    example reduced to four edges), and each new corpus case fails in
    `CorpusByteExactSpec` without its own fix.
  graphvizJVM 1531/1531, viewer 1478/1478.
- **2026-12-01 (426)** — **A graph with no nodes gets the bb of its root
  label.**
  - **426-empty-root-label**: `digraph G { label="Root" }`. gv gives the
    dot_json `bb` "0 0 43 25". The port gave "0 0 0 0", and the json0 `lp`
    x was 0, thus the label was at the left edge. A graph with nodes was
    correct. The gap shows for each label length, for `labelloc=t`, for
    `labeljust` and for each `rankdir`.
  - **Cause**: `dot_layout` (dotinit.c:515) calls `doDot` only when
    `agnnodes(g)` > 0. With no nodes, `GD_bb` keeps the zero value of the
    new `Agraphinfo_t` record. `gv_postprocess` (postproc.c:598) then
    grows that box. It adds the PADded `dimen.y` on the rank axis. The label
    is wider than the empty box, thus it also widens the box to
    [-dimen.x/2, dimen.x/2]. `translate_drawing` moves LL to the origin, and
    `place_root_label` puts the label in the result. The port started
    `bboxImpl` from the min/max seeds of `computeBB`. The label growth kept
    that box inverted, and the guard for an empty drawing then gave
    (0,0,0,0).
  - **Fix**: `GraphBB.bboxImpl` starts from (0,0,0,0) when the graph has no
    nodes. Else it starts from `layoutBB`, which is the old code before the
    root label. The json0 `lp` of a bottom label is now `LL.y + d.y/2` in
    the translated frame (`ly + Gap + lh/2 + dy`). Before, it added `dy` to
    `Gap + lh/2`, and that is correct only when the canonical LL.y is 0.
  - **Checks**: 18 variants against viz-js in json0, dot_json and svg:
    short, long and two-line labels, an HTML label, `labelloc=t`,
    `labeljust=l|r`, `rankdir=LR|BT` with each `labelloc`, `rankdir=RL`
    with `labeljust=r`, `pad`, node and edge defaults, an undirected graph,
    one node, and no label. 17 are byte-exact. The 18th is the item below.
  - **Found**: a graph with no nodes and a cluster
    (`digraph { subgraph cluster_a {} }`) did not render. `Cluster.bbs`
    threw "key not found: 0" from `Spline.splinesExRoute`. This failure was
    there before this change. The entry 427–428 fixes it.
  Corpus 357/365, total gate 371/379. graphvizJVM 1534/1534.
- **2026-12-01 (427–428)** — **A cluster with no nodes is not a cluster,
  and `node_induce` deletes a node of an earlier sibling cluster.**
  - **427-empty-graph-cluster**: a root label and a cluster with no nodes.
    The port did not render it ("key not found: 0" in `Cluster.bbs`).
    **428-empty-cluster**: one node and a nested pair of empty clusters.
    The port drew both clusters, wrote their `bb`/`lp` in json0, and grew
    the graph bb (68x50.8). gv draws no cluster and gives 54x36.
  - **Cause**: `collapse_cluster` (rank.c:254) calls `node_induce` and then
    returns for a cluster with no nodes, before `make_new_cluster`. Thus the
    cluster gets no `GD_clust` entry: no box, no label, no ranks, no
    drawing. In newrank, `compile_samerank` (rank.c:567) returns for an
    empty subgraph, and `dot_mincross` (mincross.c:388-399) removes a
    top-level cluster that `node_induce` made empty. With no nodes in the
    graph, `dot_layout` does not call `doDot`, thus no cluster exists. The
    port registered each `cluster*` subgraph.
  - **`node_induce`** (rank.c:172) was not in the port. It deletes from a
    cluster each node that an earlier cluster of the same level holds, and
    `agdelete` also removes the node and its edges from each subgraph inside
    that cluster. A plain parent keeps the node. Thus a node that two
    sibling clusters hold stays only in the first one, and the second one
    can become empty.
  - **Fix**: `Cluster.induced(g)` gives the subgraph tree after
    `node_induce` (the same tree when no node is deleted). `Cluster.compute`
    registers a cluster only when it has a node in that tree. The dot1
    ranker (`rankedDot1`), the newrank sets (`rankConstraints`),
    `foreignClusterRankSet` and the json writers (`Output.doc`) read that
    tree. The svg id `clust<seq>` now comes from `CInfo.seq` (the AGSEQ of
    the subgraph), because an empty cluster is not in `Cluster.clusters`
    but keeps its seq: in `cluster_a { a } cluster_e { } cluster_b { b }`,
    cluster_b is `clust3`.
  - **Checks**: 46 variants against viz-js, byte-exact in json0, dot_json
    and svg: the 18 of the 426 entry, 17 graphs with empty clusters (labels,
    HTML, URL, xlabel, styles, nested, LR, undirected, newrank, an empty
    cluster between two clusters) and 11 graphs with a node that two
    clusters hold (partial and full, dot1 and newrank, nested, through a
    plain parent, an edge in the later cluster, a rank set in the later
    cluster). Before the fix, 28 of the 46 differed. `ClusterSpec` has three
    new tests. The structure path (`Graphviz.structureJson`) also uses
    `Output.doc`, thus the viewer now gets the gv membership for a node in
    two sibling clusters.
  - **Not transcribed**: in newrank, a NESTED cluster that `node_induce`
    makes empty stops gv 13.0.1 with an assert ("corrupted rank bounds",
    cluster.c:232). The port skips that cluster. The `ND_ranktype` delete
    of a node that an earlier rank set holds is the 03 case, and it stays
    out (§0).
  Corpus 359/367, total gate 373/381. graphvizJVM 1543/1543, viewer
  1478/1478.
- **2026-12-29 (429–439)** — **A 2-cycle with compass ports: each arrow
  starts and ends at its own ports.**
  - **429-two-cycle-ports** (equal nodes), **430** (different heights),
    **431** (a chain over two ranks), **432** (parallel arrows), **433**
    (rankdir=LR, in a cluster). For `a:s -> b:n; b:s -> a:n`, gv draws
    `b -> a` from the bottom of b, round the nodes, to the top of a. The
    port drew the two arrows as one bundle, so `b -> a` went from the top of
    b to the bottom of a.
  - **434–439** hold the details that 429–433 do not need: ports with one name
    at different points (434), record ports and an opposite edge that is merged
    already (435), back edges with only a tail port over two ranks (436), a
    center port (437), two arrows in each direction between clusters (438),
    and a group of back edges over two ranks (439). Each one failed before.
  - **Cause 1, the groups**: the loop of `dot_splines_` (dotsplines.c:358)
    stops a group at an edge with other ports (`portcmp`). Before that test,
    `MAKEFWDEDGE` swaps the ports of a back edge. `edgecmp`
    (dotsplines.c:629) sorts by the same ports. `make_regular_edge` then
    routes each group along the chain of the main edge, from the ports of the
    first edge of the group. The port copied the route of the main edge for
    each merged edge. Over more than one rank, the chain is in the list as
    its first virtual edge, which has no head port. Thus two parallel edges
    `a:s -> c:n` also make two groups there.
  - **Cause 2, the merge**: `ports_eq` (position.c:1008) compares the points
    of the ports. The port compared the names. In 430 the points differ, so
    class2 makes two chains. (The entry "440–448" has the exact rule.)
  - **Fix**: `Spline.regularGroups` gives the groups, and `Job` holds the main
    edge (the path) and the group (the ports). `Order.portsEq` compares
    `PortAnchor.gvPort` with `PortAnchor.portcmp`. A center port (`a:c`) on a
    polygon node is not `defined` (`compassPort`, shapes.c). The class2 step
    makes no second chain for an opposite edge that is merged already.
    `XCoord` reads `mergedInto`, so it did not change.
  - **Checks**: 19 small graphs against viz-js in svg and json0. Before, 3
    agreed, and now all 19 agree. Of 300 random graphs with 2-cycles and
    compass ports, 40 agreed before and 249 agree now. No graph got worse.
  - **Different from gv on purpose**: `splines=curved`. `dot_splines_` puts
    `getmainedge` at the start of the group for `makeStraightEdges`
    (dotsplines.c:399), also when the main edge is in another group. Thus gv
    draws `a -> b` two times and gives `b -> a` no path. The port keeps one
    bundle, so the two arrows have a path.
  - ~~**Open**~~: the three older gaps that this work found (the width of a
    merged chain, the `ports_eq` of `map_path`, and `splines=line` over more
    than one rank) are CLOSED. See the entry "440–448".
  Corpus 370/378. graphvizJVM 1587/1587, sharedJVM 1491/1491.
- **2026-12-29 (440)** — **`\N`, `\G` and `\\` in an HTML-like label.**
  - **440-html-label-escapes**: a node, a table, a nested table, a record,
    an xlabel, an arrow with its end labels, a cluster and the root graph,
    each with an HTML-like label that has escapes. The port drew the text
    `\N` and gave the node the size of that text.
  - **Cause**: `make_label` (labels.c) does not expand the escapes of an
    HTML-like label. `size_html_txt` (htmltable.c:991) does it: after the
    parse, it sends the text of each run through `strdup_and_subst_obj`
    (`escBackslash = 1`). The port parsed the markup and used the raw text.
  - **Consequences of the order**: a name with `<` or `&` is literal text.
    The scan does not read the escapes of the name. `\\N` is the text `\N`.
    An entity can make an escape (`&#92;N`). `\n` stays the text `\n`.
  - **Fix**: `NodeSize.htmlLabel(raw, ctx)` parses the markup and expands
    the escapes of each run (`HtmlLabel.mapText`). It is the only function
    that `layout/` and `output/` use to read an HTML-like label, thus the
    size, the cell ports and the drawing see the same text. The json
    writers keep the raw attribute. `HtmlParser.parse` keeps the raw text
    for the label editor. The svg writer draws no `<text>` for a run that
    becomes empty (`gvrender_textspan`), for example `\N` of the node `""`.
  - **Checks**: `HtmlLabelEscapeSpec` has 13 cases with viz-js values, and
    a property: `\N` gives the same svg as the name, written as literal
    text. Mutations: a wrong context for the two cell port functions, the
    arrow label or the cluster label makes a test fail, and also a drawing
    without the check for an empty run.
  - **Open**: item 26 (`\E`, `\T`, `\H`, `\L`) and item 32 (`\G` in a graph
    with no name).
- **2026-12-29 (440–448)** — **Merged arrows: the width of the chain, the
  ports, the weights, and `splines=line`.** Each new file failed before its
  correction.
  - **440-merged-chain-width**: `merge_chain` (class2.c) calls `incr_width` on
    each vnode of a chain, once for each merged edge. `XCoord` used that width,
    but `Spline.vHalf` did not. So `maximal_bbox` and `recover_slack` had a
    box that was too narrow. `Coord.mergeExtra` is now the one definition,
    and the two steps read it.
  - **441-ports-eq-undefined-tail**: `ports_eq(e, f)` is not symmetric. The
    head ports need the same `defined` flag and the same point. The tail ports
    compare their points only when the tail port of `e` is defined, and C does
    not compare the two `defined` flags. class2 calls it with the later edge
    first. `mergeable(prev, e)` has the earlier edge first. Thus an arrow
    without ports can merge into an arrow with a tail port. `clip_and_install`
    then reads the clip flag and the box from the port of each edge itself.
    `PortAnchor.EdgePorts.portsEq` is the exact rule, and `Spline.installGroup`
    clips each member with its own ports.
  - **442-cross-cluster-back-ports**, **443-cross-cluster-role-ports**:
    `map_path` (cluster.c:89 and 110) calls `ports_eq(orig, F)`. `orig` is in
    its own direction, and the fast edge F is in the direction of the ranks.
    An end of F at a rankleader has the zero port. `mapPathFE` compared the
    two edges in the direction of the ranks. `FastE.gvPorts` now holds the
    ports of F.
  - **443** and **446-mincross-ports-by-edge**: mincross read the ports and
    the xpenalty of a fast edge by its node pair. Two arrows between one pair
    can have different ports, and the last one won. `Order.SegData` now holds
    the data of each fast edge, with the index of the lists `out` and `in`.
    446 has no cluster. It gave other node positions than gv.
  - **444-line-compass-ports**, **445-line-merged-edges**: with `splines=line`
    over more than one rank, `makeLineEdge` (dotsplines.c:1700) gives a line
    from port to port. Then the usual end of `make_regular_edge` runs. It
    clips only an end whose port has `clip` = true, and a compass port has
    `clip` = false. For a group of more than one edge, it makes one copy for
    each edge and moves the two inner points by Multisep. The port clipped
    each end, and it gave no line of its own to a merged edge.
  - **447-cross-cluster-merged-weight**: for `a -> c; a -> c; c -> a` with c in
    a cluster, `interclexp` makes the fast edge for `c -> a`. The first
    `a -> c` joins it and adds only 1 to ED_count. The second `a -> c` goes
    through `merge_chain`, which adds its ED_weight and its ED_xpenalty. The
    port added nothing for it. `Order.WeightPart` names the two cases.
  - **448-cross-cluster-chain-xpenalty**: `map_path` makes the end segment of a
    chain again, with the ED_xpenalty of one edge. Then `merge_chain` adds the
    merged edges to each segment, once for each `interclexp` that sees them.
    So the segments of one chain have different xpenalties. The port had one
    value for the chain.
  - **Checks**: nine sets of 200 random graphs against viz-js, in json0 and
    svg. The table gives the number of exact graphs. No graph got worse.

    | Set | Before | After |
    |---|---|---|
    | no ports | 195 | 200 |
    | compass ports | 165 | 200 |
    | record ports, LR | 157 | 197 |
    | clusters | 190 | 200 |
    | clusters and compass ports | 97 | 184 |
    | line, no ports | 146 | 200 |
    | line, compass ports | 100 | 200 |
    | line, record ports, LR | 119 | 200 |
    | line, clusters and compass ports | 83 | 200 |

  - **Open**:
    - ~~16 graphs of the set with clusters and compass ports. In each one, the
      port does not draw a flat arrow with a port that passes a node (§0,
      older gap 2).~~ CLOSED: see the entry "449–458".
    - 3 graphs of the record set. The nodes agree, and the route of one or
      more arrows has an offset of about 1 pt at a rank border. The cause
      is not known. Example: `rankdir=LR; node [shape=record]; a [label="{<i>
      a|<p> x|<q> q}"]; b [label="{<i> b|<p> xxxxxx|<q> q}"]; c [label="{<i>
      c|<p> xxxx|<q> q}"]; b -> a; a -> b:q; a -> c:q:sw; a -> c:q:sw`.
    - `makeLineEdge` gives a labelled edge over more than one rank a route of
      seven points through the label. The port draws one straight line.
  Corpus 379/387. graphvizJVM 1614/1614, sharedJVM 1491/1491, viewer 1673/1673.
- **2026-12-29 (449–458)** — **A flat arrow with a port, when a node is
  between its two nodes** (§0, older gap 2). The port drew no line for it.
  Each new file fails with the code before this change.
  - **The way** (449–451): `make_flat_edge` (dotsplines.c:1562) reads the
    sides of the ports of the first edge, before `beginpath` resolves them.
    A bottom port goes below the rank (`make_flat_bottom_edges`), if the
    other end has no top port. All other arrows go above the rank.
    `Spline.makeFlatRoute` does the two ways, and `FlatVia` names them. It
    replaces `makeFlatArch`, which did only the way above, without ports.
  - **The ends** (449–451, 457): `flatEnd` now has the `sidemask = BOTTOM`
    branches of `beginpath` and `endpath`. Three facts are easy to miss.
    `makeregularend` uses `ht2` for the bottom, too. The vspace below the
    rank uses `pht1` and `pht2`, which do not have the cluster margin
    (`YInfo.pht`). The bottom branch of `endpath` reads `P->start.p`, and not
    `P->end.p`. A center port of a record field keeps side 0, so its box
    comes from `record_path`.
  - **The group** (452): `edgecmp` compares the ports of an edge, or the
    ports of the main edge if the edge has none. `Spline.flatGroup` is the
    one rule for the usual mode and for line mode. `beginpath` and `endpath`
    clear the clip flag only on the first edge of a group. Each other edge
    clips with its own port.
  - **453** is the cluster example of §0, and **454** has `rankdir=LR`.
  - **455-flat-port-half-round**: `maximal_bbox` uses C `round()`, which
    rounds a half away from zero. gv makes the layout around x = 0, so an x
    can be negative, and `math.round` gave another value. `cRound` is now the
    one definition.
  - **456-flat-port-line**: `flat_rev` turns only the first wrong-way edge of
    a pair, because class2 merges the others into it. The port turned each
    of them, so `splines=line` changed the places of their ports.
  - **458-flat-port-polyline**: `routepolylines` gives the shortest path
    itself. The port made a spline (§0, item 20).
  - **Checks**: random graphs against viz-js, in dot_json, json0 and svg. The
    table gives the number of exact graphs. No graph got worse.

    | Set | Graphs | Before | After |
    |---|---|---|---|
    | compass ports | 650 | 249 | 650 |
    | compass ports, LR/RL/BT | 650 | 279 | 650 |
    | compass ports, clusters | 350 | 338 | 350 |
    | compass ports, clusters, LR | 350 | 334 | 349 |
    | compass ports, node shapes and separations | 650 | 248 | 647 |
    | compass ports, polyline | 650 | 206 | 649 |
    | compass ports, line | 650 | 623 | 649 |
    | HTML ports | 650 | 270 | 649 |
    | record and HTML ports, ellipse between | 500 | 73 | 471 |
    | no ports, polyline | 350 | 104 | 350 |

    In all sets together, 12,968 arrows have no label and pass a node, and
    12,961 of them agree (4,250 before). The other seven have the causes of
    §0, items 33 and 34. The other graphs that differ have a regular arrow or
    an adjacent arrow that differs.
  - **Open**:
    - §0, items 33 and 34.
    - Labels. Of 198 random graphs with compass ports and labels, 27 differ
      (128 before). Most of them have a labelled flat arrow with a port
      between adjacent nodes.
    - `ordering=out` with a flat arrow gives other node positions:
      `ordering=out; t -> a; t -> b; t -> c; {rank=same a b c} a -> c`.
    - A few regular arrows and adjacent flat arrows (8 of 6,600 graphs that
      have no record, no label and no `samehead`). The code before this change
      gives the same bytes for these arrows. Example: `rankdir=LR; subgraph cluster_0 { a; b }
      c -> a:ne; b:se -> c:n; c:ne -> d:n` (`c -> a:ne` has another route).
  Corpus 389/397. graphvizJVM 1644/1644, sharedJVM 1491/1491,
  viewer 1673/1673.
  With the entry "440" (`440-html-label-escapes`): corpus 390/398,
  graphvizJVM 1661/1661.
- **2026-12-30 (470–472)** — **The writers print each number in the format of
  C: an exponent in json0, two decimals in a pen width.**
  - **470-small-value-exponent** (gv `9.9509e-05`, the port `0.000099509`),
    **471-wide-exponent** (a drawing of 100112 points, gv `1.0011e+05`, the
    port `100112`), **472-penwidth-two-decimals** (gv `2.67`, the port
    `2.675`). The layout agreed in all three. Only the text of the numbers
    differed.
    This closes the format part of §0 item 34 (`%.5g` with an exponent).
  - **The rule** of C `%.<p>g`: round to p digits first. Then print an exponent
    if the exponent of the rounded value is less than −4, or is p or more.
    `Output.cGeneral` has this rule for `g5` (`%.5g`) and `g6` (`%g`). `g6`
    read the exponent before it rounded, so 999999.6 gave `1000000` and not
    `1e+06`.
  - **The callers of `g5`**, against the C source:
    - json0 (`attach_attrs`, output.c): `%.5g`. `g5` is correct.
    - The `bb` of dot_json (`gvLayout`, gvc.c:70): `%.0f`. It keeps all its
      digits: `0 0 100112 186`. It uses `cFixed(_, 0)` now.
    - The svg `stroke-width` (`svg_grstyle`, gvrender_core_svg.c:195):
      `gvprintdouble`, thus two decimals. There is no attribute when the width
      is less than 0.005 from 1. `Svg.strokeWidth` has this rule for the seven
      places that used `g5`.
  - **The readers**: `getNodePos`, `ArrowPositionParser`, `PlanarHints`,
    `ClusterLabelRoom` and `markLabelCenters` parse with `toDouble`, so they
    accept an exponent. `Json0ExponentSpec` (shared and viewer) tests all of
    them but `PlanarHints`, also in JavaScript. A json0 value of 100000 or
    more now has five digits, as in viz-js. `preciseNodePositions` takes the
    center of a node from the svg, so a node keeps its two decimals.
  - **Checks**: `g5` and `g6` agree with C `printf` for 200000 random values.
    Of 400 random graphs with wide nodes and pen widths of three decimals, 397
    agree with viz-js in dot_json, json0 and svg. No graph differs only in the
    format of a number.
  - **Open** (older gaps that this work found):
    - The related case of item 34 stays: with polyline, gv prints
      `3.5527e-15` for a zero that it rounds in its own frame. The port prints
      `0`. The cause is the value, not the format.
    - The svg separator lines of a record have no `stroke-width`. gv draws
      them with the pen of the node.
    - `rotate=90` (`landscape`): the svg and the `bb` of dot_json keep the
      page upright. gv swaps the two sides.
    - A coordinate of the port can have an error in its last bit. In a graph
      with rankdir=LR and a root label, gv has a node at 307305. The port has
      it at 307305.00000000006. 307305 is a tie for five digits, so gv prints
      `3.073e+05` and the port prints `3.0731e+05`.
    - The svg position of a `taillabel` next to a node of 3271 inches differs.
      It is x = 286112.61 in gv and 286108.72 in the port.
  Corpus 393/401. graphvizJVM 1679/1679, sharedJVM 1512/1512, viewer
  1700/1700.
- **2026-12-30 (459–469)** — **`samehead` and `sametail`: the port of a
  group reaches the merged edges** (§0, item 33). Each new file fails with
  the code before this change.
  - **The rule** (`sameport`, sameport.c:160): the port goes to each edge of
    the group, and then along `ED_to_virt`. From each of these edges it goes
    down and up. It continues only from an edge of the type VIRTUAL, and only
    through a virtual node with one way. `SamePort` finds these ends. The
    later group of a node wins: all `samehead` groups, then all `sametail`
    groups (466).
  - **A regular arrow** (459): the way goes to the chain, and not to the main
    edge of the chain. Thus `chainPorts` is apart from `samePorts`. The route
    reads the port of the chain. The clip and the title read the port of the
    main edge.
  - **A chain between clusters** (464): `interclrep` gives the type
    CLUSTER_EDGE to its segments, so the port does not go to the far end.
    That end keeps its own port (`EdgeMerge.clusterSegment`).
  - **A flat arrow** (460, 462, 467): the way goes to the first edge of its
    direction. If `flat_rev` turned that edge, the way then goes to the
    opposite edge (`EdgeMerge.flatWay`).
  - **The svg title** (461, 468): the port of a group has no name. The title
    and `\E` do not show the port at that end, also with `splines=none`.
  - **`splines=ortho`** (465): `orthoEdges` reads the ports of the group.
  - **`concentrate=true`** (469): `mergevirtual` and `merge_oneway` also set
    `ED_to_virt`, so `Concentrate.FE` has `virt`. Two more rules of gv came
    from this file. `edgecmp` compares the ports of a piece after
    `dot_sameports`, or the ports of the main edge if the piece has none. A
    piece that starts at a merged node reads the clip flag of the tail port
    for its head end (splines.c:262).
  - **Neighbor nodes** (463): the port of a group is defined, so
    `make_flat_adj_edges` makes its auxiliary graph. `edgecmp` does not
    compare the labels there. The port put the edges without a label first,
    and that was also wrong for two of 294 graphs without a group.
  - **Three small facts**:
    - If the directions of a group cancel out, gv gives it the point
      `(nan, nan)`. `portcmp` then says that it is equal to each other port
      (`GvPort.nan`, 463). For the route, this project uses the node center.
    - `lb` of `adjustregularpath` is a `size_t`. After an empty tail box it
      can be less than zero, and then each box is in its range (464).
    - `shape_clip0` clips in the coordinates of the node. A cut can fall
      exactly on a vertex, and then the last bit decides (460).
  - **Checks**: random graphs against viz-js, in dot_json, json0 and svg. All
    these sets have `samehead` and `sametail`. The table gives the number of
    exact graphs. No graph got worse.

    | Set | Graphs | Before | After |
    |---|---|---|---|
    | no ports | 900 | 620 | 898 |
    | compass ports | 1,798 | 1,233 | 1,792 |
    | compass ports, clusters | 900 | 541 | 899 |
    | compass ports, LR/RL/BT | 1,498 | 886 | 1,496 |
    | compass ports, line | 899 | 532 | 895 |
    | compass ports, polyline | 899 | 530 | 892 |
    | compass ports, `dir` | 300 | 173 | 300 |
    | compass ports, node shapes and separations | 600 | 335 | 592 |
    | HTML nodes | 897 | 540 | 894 |
    | `splines=ortho` | 238 | 138 | 237 |
    | `concentrate=true` | 606 | 503 | 606 |
    | labels | 874 | 471 | 791 |

    In 3,176 graphs without `samehead` and `sametail`, two more agree and
    none got worse. A mutation test shows that the corpus pins the last five
    corrections: 460, 463, 464 or 469 fails without them.
  - **The graphs that still differ**: 34 graphs without a label.
    - 25 graphs have a group with directions that cancel out. gv writes `nan`
      in their coordinates, and the port draws a line. This difference stays.
    - 3 polyline graphs have the cause of §0, item 34.
    - 6 graphs also differ without `samehead` and `sametail` (see Open).
  - **Open**:
    - Labels. 83 graphs differ. gv gives an error or `nan` for 28 of them.
      The other 55 also differ without `samehead` and `sametail`.
    - (Closed by 473–474.)
      The clip of a usual arrow runs in absolute coordinates in the port, and
      in node coordinates in gv (`shape_clip0`). Thus the last digit in the
      svg can differ. An experiment with node coordinates in
      `clipInstall.shapeClip0` makes four of the 6 graphs exact. Example:
      `nodesep=0.1; ranksep=1; a [shape=point]; b [shape=diamond,
      label="b\nb"]; {rank=same d c e a b} d -> c -> e -> a -> b; a -> c:ne`.
    - Adjacent nodes with a record shape: gv draws no arrow and gives an
      error. This does not change, and the table does not show that set.
  Corpus 404/412. graphvizJVM 1712/1712, sharedJVM 1512/1512,
  viewer 1700/1700.
- **2026-12-30 (473–474)** — **The cut of an arrow at a node runs in the
  coordinates of the node.**
  - **Cause**: `shape_clip0` (splines.c:161) subtracts `ND_coord` from the four
    points, runs `bezier_clip`, and adds `ND_coord` again. The port ran
    `bezierClip` on the page points, and each inside test subtracted the
    center. The two orders round differently. When a point of the search falls
    exactly on the outline, the last bit decides between inside and outside.
  - **473-clip-head-node-coordinates**: the head end. A digit of an arrow head
    in the svg was different. **474-clip-tail-node-coordinates**: the tail end.
    A number in json0 was different. Each file fails without its half of the
    change.
  - **Fix**: in `Spline.clipInstall`, the inside tests take a point relative to
    the node center (`atNode`), as `insidefn` does. `shapeClip0` moves the
    curve to the node and back.
  - **Ortho (313j)**: the move to the node and back must give the same bits as
    in C, because `arrowOrthoClip` compares two y with `==`. The port gave the
    clip the y of its own frame (after the `translate_drawing` shift), and a
    vertical segment became a horizontal one. Thus `orthoSplines` now runs the
    clip in the C frame, and takes the result back with `dy`. The golden of
    313j is the test for this.
  - **Checks**: random graphs against viz-js, in svg and json0. In 13,600
    graphs with node shapes, records, separations, compass ports and the four
    directions, 5 more are exact and none got worse. The change moved one more
    arrow there, between two adjacent record nodes. gv draws no such arrow. In
    2798 graphs with `splines=ortho` and HTML ports, the exact ones go from
    2529 to 2567: 41 better, 3 worse.
  - **Open**: in those 3 graphs, viz-js prints `0` in json0 and the port prints
    `3.5527e-15`. The native `dot` 14.1.5 prints `3.5527e-15` too, at the same
    points. This was tested on one of the 3 graphs, with fixed node sizes. The
    cause of the `0` in viz-js is not known.
  Corpus 406/414. graphvizJVM 1718/1718, sharedJVM 1536/1536,
  viewer 1805/1805.
- **2026-12-30 (475–476)** — **The fill color of an arrow, and an empty
  color.** The port drew the head and the tail of an arrow with the line
  `color`, and it did not read `fillcolor`.
  - **475-arrow-fillcolor**: `emit_edge_graphics` (emit.c:2216) fills the
    arrows with `fillcolor`. An absent or an empty value is the line color.
    The `filled` style changes nothing. For a color list, the arrows take the
    colors of the list, but a `tapered` edge uses `fillcolor`.
  - **A list as one color**: `gvrender_set_fillcolor` (gvrender.c:450) uses
    only the first color of a list. The svg driver writes the full text if
    the first color is an SVG name: `red:yellow` stays `red:yellow`, and
    `#FF0000:yellow` gives `#ff0000`. `svgColor` now has this rule.
  - **476-empty-color**: an empty `color` or `fillcolor` is an unset value for
    a node (`penColor` and `findFillDflt`, shapes.c:387) and for an arrow. The
    port wrote `stroke=""` and `fill=""`. The two node branches of `Svg` now
    share one `stroke` and one `findFillDflt`.
  - **Checks**: the two new files fail with the code before this change. Of
    1,500 random graphs with colors, styles and arrow shapes, 1,500 agree with
    viz-js in svg. The set has none of the open gaps below.
  - **Open** (all are older than this change, and viz-js confirms each one):
    - A color list with weights on an arrow (`color="blue;0.5:green"`). gv
      splits the line (`multicolor`, emit.c:2028). The port writes the text of
      the list as one color, so a browser draws no line.
    - The lines between the fields of a record are always black, solid and
      thin. gv uses the `color`, the `penwidth` and the dash of the node.
    - The border of an HTML table in an arrow label is black. gv uses the
      `color` of the arrow.
    - `colorscheme`, and a color such as `/blues9/5`. The port writes the text
      of the attribute.
    - An unknown color name. gv writes `#000000`, and the port writes the name.
    - `transparent`. gv writes `none`. The drawing is the same.
    - `shape=point` with `style=dashed`. gv draws no dash.
    - `color=":"` on an arrow stops the render (`empty.head`).
  Corpus 408/416. graphvizJVM 1727/1727. `testFull` passes in all modules.
- **2026-12-30 (477–481)** — **Three colors: a color list with weights on an
  arrow, the lines of a record, and the border of an HTML table in a label.**
  - **477-weighted-edge-color**, **480-weighted-color-concentrate**:
    `multicolor` (emit.c:2028) cuts the line of an arrow into one piece for
    each color. The port wrote the text of the list as one color, so a browser
    drew no line. `MultiFill.splitLine` is the loop of `multicolor` with
    `splitBSpline`. Four facts are easy to miss:
    - The branch comes before `tapered`, and `fillcolor` has no effect.
    - The tail arrow takes the first color, also if its weight is 0. The head
      arrow takes the color of the last piece that C drew.
    - With `concentrate=true`, C cuts each bezier of `ED_spl(e)` with the full
      list.
    - After a bad weight (`blue;x:green`), C draws with black. But `numc` still
      counts the `:`, so the line has the offset of the first parallel line.
  - **478-record-field-lines**: `gen_fields` (shapes.c:3855) draws the lines
    between the fields with the pen of the node. The pen has the color, the
    width, the dash and the opacity. The port drew them black, solid and thin.
  - **479-html-table-pen**: `make_html_label` gives a table without COLOR the
    `pencolor`, else the `color`, of the object that owns the label. The port
    used black for each label of an arrow. It also used black for a record
    field and for the `xlabel` of a node. `htmlTable` now has no default for
    `defPen`, so the compiler finds a call that does not give it.
  - **A list as one color**: `gvrender_set_pencolor` uses the text before the
    first `:`. A name with a weight (`blue;0.5:green`) and an empty name
    (`:red`) are not known colors, so C writes `#000000`. A hex value or an HSV
    value before the `;` stays correct. `rgbaSplit` has this rule.
  - **481-transparent-gradient** guards a regression of that rule. For
    `#11223300;0.3:blue`, the paint of the first color is `none`. The code used
    `none` as "not filled", so it drew no gradient. A gradient now sets the
    filled flag itself. This file was exact before the change.
  - **Checks**: 477–480 fail with the code before this change. Random graphs
    against viz-js, in svg, with a new viz-js instance for each graph. The
    table gives the number of exact graphs, from 400 for each set. The sets
    leave out some older gaps: `dashed,dotted` together, unknown color names,
    and `fillcolor` on an arrow.

    | Set | Before | After |
    |---|---|---|
    | arrows with weights | 1 | 400 |
    | arrows with weights, `concentrate=true` | 8 | 355 |
    | records | 8 | 399 |
    | records with HTML tables | 6 | 393 |
    | tables in `label` | 38 | 398 |
    | tables in `xlabel`, `headlabel`, `taillabel` | 41 | 400 |
    | tables in the `xlabel` of a node | 73 | 400 |

    Of the 55 graphs that differ, 48 have a layout that also differs without
    the colors. Five have a bad weight and `concentrate=true` (see below). Two
    have two gradients with a total weight above 1. C warns only one time in a
    process, and the port acts as a new process for each graph. In 1,800
    graphs with one filled object, 1,476 are exact (780 before), and no graph
    got worse.
  - **Open** (all are older than this change, and viz-js confirms each one):
    - A `<hr/>` or `<vr/>` line of an HTML table is black. gv uses the pen of
      the table.
    - The port writes the text of the `bgcolor` of the graph. This is wrong
      for an X11 name, an HSV value, `#rrggbbaa` and a list. gv draws a
      gradient for a list.
    - A cluster with a transparent pen (`color="#00FF0080"`): the port writes
      `fill-opacity` for the pen, and gv writes `stroke-opacity`. With a
      transparent fill also, the svg has `fill-opacity` two times, so it is
      not correct XML.
    - `style="dashed,dotted"`: the port draws a dash. gv uses the last one.
    - `#f00` stays `#f00`, and an HSV value with an alpha stays text.
    - Parallel lines with `concentrate=true`: if the merge gives an arrow more
      than one bezier, the port draws only the first one. Example:
      `edge [color="red:blue"] {a b c}->d->{e f} {a b c}->e`.
    - `color=":"` on an arrow stops the render.
    - `shape=component` with `style=diagonals` has other corners.
      `shape=cylinder` with `peripheries=0` and `style="filled,diagonals"`
      stops the render.
  Corpus 413/421. graphvizJVM 1749/1749. `testFull` passes in all modules.
- **2026-12-31 (482)** — **The attribute list of an arrow wins over the port of
  the arrow end.**
  - **482-port-attribute-order**: for `c:s -> d [tailport=n]`, gv draws `c:n`.
    The port drew `c:s`. `newedge` (grammar.y) makes the edge with the values
    of the `edge [...]` statements. Then `mkport` writes the port of the arrow
    end, and `applyattrs` writes the attribute list. The last write wins, also
    with an empty value: `c:s -> d [tailport=""]` has no port. A port of an
    `edge [...]` statement does not win over the arrow end, as before.
    `AttrResolver` has this order in `endPort`.
  - No other file of the corpus or of the examples has this case. The
    `dot_json`, `json0` and `svg` of all 481 `.dot` files of the repository
    did not change.
  - ~~**Open**~~ (closed by 483, 486, 487): a port with only a compass point on a
    record node, for example `r:w -> e` or `r -> e [tailport=w]`, gives other x
    coordinates than gv in some graphs. The two forms also give different
    results: the parser makes `r:w` a compass point, but `chkPortSplit` keeps
    `w` as a cell name. A test used 400 graphs with a part of the statements
    of 482 and of `r:f1 -> e [tailport=w]`. The 181 graphs with no such record
    port are exact, and 184 of the other 219 are not. Example:
    `digraph G { r [shape=record label="<f0> A|<f1> B|<f2> C"] r:w -> e
    subgraph s { g:e -> j:w } }`.
  Corpus 414/422. graphvizJVM 1772/1772. `testFull` passes in all modules.
- **2026-12-31 (483, 486, 487)** — **A port with only a compass point on a record
  node: each step of the layout reads the same point.** This closes the open
  item of 482.
  - **483-record-compass-port**, **486-compass-name-cell**: these files fail
    with the code before this change. **487-curved-port-points** fails with
    the ports in the attribute form, before this change also.
  - **The rule**: cgraph keeps the port of an arrow end as one string. `chkPort`
    (utils.c:486) cuts it at the first `:` and gives the first part, the name,
    to `record_port` or `poly_port` (shapes.c). They look for a cell with that
    name. If no cell has it, they read the NAME as a compass point of the node.
    Then they ignore the second part. The result is one struct, and `p` of this
    struct goes to mincross (`VAL`), to `make_edge_pairs` and to the route.
  - **Cause of the x fault**: the port had two functions for this rule.
    `PortAnchor.gvPort` was for the route. `PortAnchor.canonical` was for the
    order and the x coordinates, and it knew only the cells of a record. For
    `r:w` it gave the point (0, 0). Thus the slack node of the arrow pulled `e`
    below the center of `r`. In gv, `e` goes below the west side. `canonical`
    now takes its point from `gvPort`, and the second copy of the rule
    (`resolve`, `fromBox`, `htmlCellPort`) is gone.
  - **Cause of the two results**: the parser makes `r:w` a compass point, but
    `[tailport=w]` stays a name. `AttrResolver.chkPort` now gives the name for
    the two forms. Thus a cell with the name `w` also wins for `r:w`, in a
    record and in an HTML table.
  - **Two more faults of the same rule**, on a node with no cell:
    - `a:foo:w` is `a`, and `a:w:s` is `a:w`. The port used the second part.
    - `a:_` is the center of the node, and the node clips the arrow
      (`resolvePort`, shapes.c). The port did not clip it, so the arrow started
      at the center.
  - **`splines=curved`** (487): a back arrow goes in the group of its opposite
    arrow if the ports are equal. C compares the points (`ports_eq`), but this
    code compared the names. The points of `r:n` and `d:n` are different when
    the two nodes have different heights. The order step had the correct
    comparison.
  - **Checks**: random graphs with one or two record nodes, against viz-js, in
    dot_json, json0 and svg. Of the ports on a record, 70 of 100 have only a
    compass point. The table gives the number of exact graphs, from 400 for
    each set. No graph got worse.

    | Set | Before | After |
    |---|---|---|
    | records | 73 | 399 |
    | LR/RL/BT | 54 | 398 |
    | arrows in a subgraph | 38 | 398 |
    | clusters | 57 | 392 |
    | clusters, LR/RL/BT | 65 | 395 |
    | cells with the names of compass points | 55 | 400 |
    | the same, LR/RL/BT | 55 | 399 |
    | the same, with HTML tables | 115 | 400 |
    | node shapes and sizes | 65 | 399 |
    | separations and sizes | 59 | 399 |
    | `samehead` and `sametail` | 57 | 399 |
    | `concentrate=true` | 60 | 395 |
    | `splines=ortho` | 63 | 400 |
    | `splines=line` | 57 | 400 |
    | `splines=polyline` | 57 | 390 |
    | `splines=curved` | 46 | 369 |
    | labels | 54 | 268 |

    The last three sets have more differences. A control has boxes in the place
    of the records, and the same number of compass ports. It gives almost the
    same result: 390 with polyline, 361 with curved, and 284 with labels. Thus
    most of these differences do not come from the records.
  - The `dot_json`, `json0` and `svg` of the 482 other `.dot` files of the
    repository did not change.
  - **Open** (all are older than this change, and viz-js confirms each one):
    - ~~A corner port against the direction of the arrow gives another route:
      `a:se -> b:se` with `b [shape=box]`, and with `splines=polyline`,
      `a -> b:se`. A record cell and a box have the same difference.~~
      (closed by 495, 496, 497)
    - ~~A long arrow that is almost vertical: the port makes its last part
      straight, and gv does not. Example: `r [shape=box width=0.93 height=0.7];
      subgraph s { r:w -> a; r -> b:sw } r -> c; a -> r; a -> b; a -> c;
      r -> b [tailport=w]`, the arrow `a -> b`.~~ (closed by 495, 496, 497;
      the arrow with the difference is `r -> c`)
    - With `splines=curved`, the two arrows of one chain, for example
      `k -> r [headport=n]; r -> k [headport=n]`. gv gives the two curves to
      one arrow and no `pos` to the other arrow. The port gives one curve to
      each arrow.
    - ~~**Open**~~ (closed by 488, 489, 493, 494): a self arrow with a port on
      the left or on the bottom. `selfLeft` and
      `selfBottom` are not ported, and `selfRight` does not read the ports. The
      loop goes to the right. gv reserves no space there, so the loop can touch
      the next node. Before this change, `r:w -> r:w` on a record had that
      space, but `r -> r [tailport=w headport=w]` did not.
    - A second part that is not a compass point (`r:f0:foo`). gv keeps it in
      json0 and in the title, and it uses the center of the cell. The port
      removes it, and the route selects a side of the cell.
  Corpus 417/425. graphvizJVM 1839/1839. `testFull` passes in all modules.
- **2026-12-31 (495, 496, 497)** — **A route along a side of its box channel has
  no additional point.** This closes the first two open items of 483, 486, 487.
  The two items have one cause.
  - **495-corner-port-against-direction**, **496-corner-port-polyline**,
    **497-long-arrow-along-box**: these files fail with the code before this
    change.
  - **Cause**: the port had two functions for the shortest path in a channel of
    boxes. `pshortestpath` is an exact port of shortest.c, and it was only for
    flat arrows. A regular arrow used `funnel`, a funnel over the sides that
    two boxes share. The two functions agree, but not when an end point has the
    same x as a side of the channel. Then the path goes straight along this
    side, and `funnel` kept the box corner in the middle of the straight line.
    For `a:se -> b:se`, `funnel` gave the end of the path as (16,36) (16,0)
    (16,-1). `Pshortestpath` gives (16,36) (16,-1).
  - **Effect**: the additional point changes the fit of `Proutespline`, and it
    adds a segment with `splines=polyline`. A corner port on the far side of a
    box gives such an end point, because its x is the x of the side of the
    node. The outer cell of a record gives the same. In 497, the center of `c`
    has the same x as the left side of the box of a virtual node.
  - **Correction**: `routeBoxes` is now the one function for `routesplines_`
    (routespl.c:289) after the list of boxes is complete. Regular arrows, flat
    arrows and flat arrows with a label use it, and it calls `pshortestpath`.
    `funnel`, `funnelGeneral` and `funnelCore` are gone.
  - **Two results of this change**:
    - A flat arrow with a label and `splines=polyline` is now a polyline, as in
      gv. Before, it was a spline.
    - When `Pshortestpath` fails, gv draws no line for the arrow, and the port
      now does the same. No graph of the checks gave this case.
  - **Checks**: random graphs with compass ports, against viz-js, in dot_json,
    json0 and svg. The table gives the number of exact graphs, from 200 for
    each set. No graph got worse.

    | Set | Before | After |
    |---|---|---|
    | records, `splines=polyline` | 192 | 200 |
    | the same, LR/RL/BT, sizes | 193 | 200 |
    | the same, clusters | 192 | 197 |
    | the same, cells with the names of compass points | 199 | 200 |
    | the same, HTML tables | 200 | 200 |
    | boxes, `splines=polyline` | 199 | 200 |
    | the same, LR/RL/BT | 197 | 200 |
    | the same, separations | 195 | 200 |
    | the same, flat arrows | 200 | 200 |
    | the same, labels | 197 | 200 |
    | the same, flat arrows and labels | 190 | 195 |
    | records | 200 | 200 |
    | records, arrows in a subgraph | 200 | 200 |
    | records, `splines=line` | 200 | 200 |
    | boxes | 200 | 200 |
    | boxes, node shapes | 200 | 200 |
    | boxes, arrows in a subgraph | 200 | 200 |
    | boxes, clusters | 200 | 200 |
    | boxes, `concentrate=true` | 193 | 193 |
    | boxes, flat arrows and labels | 137 | 137 |
    | boxes, flat arrows and labels, more ports | 129 | 129 |
    | no ports, flat arrows and labels | 142 | 142 |

    The three graphs with clusters that stay different have a flat arrow next
    to a record node. gv draws no arrow there (§0, item 10).
  - The `dot_json`, `json0` and `svg` of the 485 other `.dot` files of the
    repository did not change. The time for these files is the same.
  - **Open** (all are older than this change, and viz-js confirms each one):
    - ~~A port against the direction of the arrow in a graph with edge labels.
      Example: `r [shape=box width=1.07 height=1.05]; r:n -> d [label=x]`. The
      box above or below the node is too high. `beginPathR` and `endPathR` read
      `Coord.rankSepBasePt / 2`. C reads `GD_ranksep(g) / 2`, an integer
      division, and rank.c:100 makes `GD_ranksep` smaller when the graph has
      edge labels.~~ (closed by 498, 499)
    - A flat arrow with a label and `splines=line`. gv draws a line of 7 points
      through the label (`make_flat_labeled_edge`). The port makes a spline.
    - A flat arrow with a label and a port between two nodes of one rank, for
      example `r0:s -> g [label=x]` in some graphs. gv draws the arrow, and the
      port draws nothing. The cause is not known.
  Corpus 420/428. graphvizJVM 1852/1852. `testFull` passes in all modules.
- **2026-12-31 (498, 499)** — **The box above or below a node has the height that
  gv gives it.** This closes the first open item of 495, 496, 497.
  - **498-port-box-height-labels**, **499-port-box-height-ranksep**: these files
    fail with the code before this change.
  - **The rule**: a port on the far side of a node sends the arrow round the
    node. `beginpath` and `endpath` (splines.c) put a box above or below the
    node for this. Its height is `GD_ranksep / 2`, an integer division. When
    the graph has edge labels, `edgelabel_ranks` (rank.c:100) first makes
    `GD_ranksep` smaller: `(GD_ranksep + 1) / 2`.
  - **Cause**: `beginPathR` and `endPathR` read `Coord.rankSepBasePt`, the
    value of the attribute `ranksep` in points. With labels and the default
    `ranksep`, the height was 18 and not 9. All arrows of the graph had this
    fault, also those with no label. With no labels, the error was less than
    1 pt: with `ranksep=0.6`, the height was 21.6 and not 21 (499).
  - **Correction**: `halfRanksep` in `Spline` is now the one value for this
    height. The flat arrows had the correct value before, and they use it too.
    `Coord.rankSepBasePt` is private now, so a later step of the layout cannot
    read it in error.
  - **Checks**: random graphs with compass ports, against viz-js, in dot_json,
    json0 and svg. The table gives the number of exact graphs, from 200 for
    each set. No graph got worse, also not in the 22 sets of 495, 496, 497.

    | Set | Before | After |
    |---|---|---|
    | boxes, labels | 137 | 200 |
    | the same, LR/RL/BT | 153 | 199 |
    | the same, separations | 120 | 200 |
    | the same, `splines=polyline` | 200 | 200 |
    | boxes, flat arrows and labels | 137 | 198 |
    | the same, more ports | 129 | 200 |
    | the same, more ports, a second seed | 118 | 199 |
    | records, labels | 130 | 200 |
    | the same, LR/RL/BT, sizes | 147 | 200 |
    | the same, arrows in a subgraph | 127 | 200 |
    | the same, clusters | 141 | 194 |
    | cells with the names of compass points, HTML tables, labels | 148 | 200 |
    | no ports, flat arrows and labels | 142 | 145 |
    | boxes, separations, no labels | 199 | 200 |

  - The `dot_json`, `json0` and `svg` of the 485 `.dot` files that are older
    than 495 did not change.
  - **Open** (older than this change): six graphs of the set of records with
    clusters stay different. Two of them have other x coordinates. In the other
    four, gv does not draw an arrow of a record node. For two of these, gv
    writes an empty `<g class="edge">` in the svg, and the port writes nothing.
  Corpus 422/430. graphvizJVM 1864/1864. `testFull` passes in all modules.
- **2026-12-31 (488, 489, 493, 494)** — **A self arrow with ports goes to the
  side of its ports.** `SelfArrow.scala` is new. It has the port of
  `makeSelfEdge` (splines.c) with its four routes: right, left, top and bottom.
  - **Cause**: the port had only `selfRight`, and a part of `selfTop`. A loop
    with a port on the left or on the bottom went to the right. `selfRight` did
    not read the ports. `Coord.selfRightSpace` had its own copy of the rule for
    the side. That copy did not know a compass port on a node with no cell.
    Now the space and the route both use `SelfArrow.sideOf`.
  - **Groups of loops**: gv sorts the loops of the whole graph with `edgecmp`.
    Loops with no port come first. Then the order is: the main edge, the points
    of the ports, and the sequence. Adjacent loops with the same main edge and
    equal ports are one group. The main edge of a node is its first loop. A
    loop with no port compares the ports of its main edge. Thus it can take
    that first loop into its group (493).
  - **Labels of loops**: `updateBB` adds each label to the bb. `set_ycoords`
    reads the label height for the height of the rank. The port did neither.
    `GraphBB` also used the edge index in a list that did not have the loops.
    Thus a loop before a labelled arrow could give the wrong bb.
  - **`sizey`**: gv uses the rank above only if `r > 0`. The port compared with
    the minimum rank, and that rank is −1 when a flat arrow has a label.
  - **Flat labels**: `flat_node` and the constraints of the label read `ND_rw`
    before gv adds the space of the loops. The port read it after.
  - **`splines=curved`** (494): gv puts the main edge in the place of the first
    edge of each group. Thus the main loop gets one curve for each group, and
    the first loop of another group gets no `pos`. The bb also grows after each
    route, and the next curve reads its center.
  - **HTML tables**: `size_html_tbl` starts from the space and the borders, and
    then adds each row and each column. The port added in a different order, so
    the last bit was different. A loop on a cell shows this bit in its points.
  - **Checks**: random graphs with self arrows and ports, against viz-js, in
    dot_json, json0 and svg. The nodes are boxes, ellipses, records and HTML
    tables. Each set has 200 graphs. "Directions" means that each graph has one of the four
    `rankdir` values. The table gives the number of exact graphs. No graph got
    worse.

    | Set | Before | After |
    |---|---|---|
    | plain | 9 | 200 |
    | directions | 10 | 198 |
    | labels | 6 | 200 |
    | labels, directions | 6 | 200 |
    | clusters, labels | 4 | 197 |
    | clusters, labels, directions | 6 | 198 |
    | node shapes and sizes | 12 | 200 |
    | node shapes and sizes, directions | 10 | 200 |
    | separations, labels | 8 | 200 |
    | graph label, labels, directions | 7 | 196 |
    | `headclip` and `tailclip` | 7 | 200 |
    | `xlabel`, labels | 0 | 200 |
    | `xlabel`, directions | 5 | 200 |
    | `concentrate=true` | 13 | 200 |
    | `concentrate=true`, labels, directions | 4 | 198 |
    | flat arrows, no records | 6 | 200 |
    | flat arrows, labels, directions, no records | 7 | 200 |
    | `splines=line` | 8 | 200 |
    | `splines=polyline`, directions | 9 | 200 |
    | `splines=curved` | 47 | 200 |
    | `splines=curved`, directions | 43 | 200 |
    | `splines=ortho` | 122 | 196 |
    | `splines=ortho`, labels, directions | 93 | 200 |

    Four more sets of 300 graphs, with new seeds, gave 298, 298, 300 and 300.
  - The `dot_json`, `json0` and `svg` of the 485 other `.dot` files of the
    repository did not change.
  - **Open** (none of these comes from the route of a loop):
    - The last digit of a number. In the table, each difference that remains is
      of this kind. The port adds the shift of the drawing to y before the
      route, and gv adds it after. `GraphBB.snap` also rounds the bb. The
      graphs have `rankdir=BT`, clusters, or a graph label below.
    - A set with flat arrows and records gives 109 of 200. A set with flat
      arrows and clusters gives 65 of 200. The same graphs without the loops
      have the same differences. The cause in the first set is an adjacent pair
      with a record end (§0 item 10). The cause in the second set is a
      `rank=same` set with members in a cluster (the entry "261–269").
  Corpus 426/434. graphvizJVM 1900/1900. `testFull` passes in all modules.
- **2026-12-31 (484, 485)** — **A strict graph has at most one arrow between the
  same two nodes.**
  - **484-strict-duplicates**: for `strict digraph { a:s -> b; a -> b
    [tailport=n]; }`, gv gives one edge, `a:n -> b`. The port gave two edges.
    In a strict graph, `agedge` (edge.c) first looks for an edge with the same
    ends. When it finds one, `newedge` (grammar.y) writes the ports of the arrow
    ends and the attribute list on that edge.
  - The edge keeps each value that the later statement does not write. It does
    not get the values of a later `edge [...]` statement. A duplicate takes no
    anonymous id, thus the names `%<n>` of the later subgraphs change. A
    duplicate in a subgraph puts the edge in that subgraph also.
  - **485-strict-undirected**: `a -- b` and `b -- a` are the same edge. The
    ports of the arrow ends change over, but `tailport` and `headport` do not.
    Thus `a:s -- b; b:n -- a [tailport=w]` gives `a:w -- b:n`.
  - `StrictEdges` has the rule (now `EdgeTable`, see the next entry). The
    resolver and the index of the text patches (`DotIndex`) both use it. An edge
    of the index now has all statements that write it. A new value goes in the last statement that sets it, or else in
    the last statement of the arrow. A remove changes each statement that sets
    the value.
  - The `dot_json`, `json0` and `svg` of the 482 other `.dot` files did not
    change. A test compared 1600 random strict graphs with viz-js. The structure
    (`dot_json` with no `bb`) is equal for 1552 of them. The late nodes of a
    subgraph end and the empty label (see below) are the cause for the other 48.
  - These older differences were open: the name of an edge (`key`), the late
    nodes of a subgraph end, and the empty label. The next entry corrects them.
  Corpus 416/424. graphvizJVM 1802/1802. `testFull` passes in all modules.
- **2026-12-31 (490, 491, 492)** — **The name of an edge (`key`), the late nodes of
  a subgraph end, and the empty label of an edge.**
  - **490-edge-keys**: `agedge` (edge.c) uses the attribute `key` as the name of
    the edge. A statement with the same ends and the same `key` writes the edge
    that has the name, also in a graph that is not strict. The last `key` of the
    list counts. A string and an HTML-like string are different names, and an
    empty string is a name. `edge [key=x]` has no effect.
  - An edge with a name takes no anonymous id. A name that starts with `%` takes
    one, for the first edge of the graph with that name (`agmapnametoid`).
  - **491-strict-keys**: `agedge` looks in the subgraph of the statement first,
    and then in the root. When a strict graph has no edge with the new name, it
    makes one only if that subgraph has no edge from the tail to the head. Thus
    `strict graph { a -- b; b -- a [key=x] }` has two edges, and a second
    `a -- b [key=x]` writes nothing.
  - `EdgeTable` has these rules and the counter of the anonymous ids. The
    resolver and `DotIndex` both use it. It replaces `StrictEdges`.
  - `key` is not an attribute, so `dot_json` and `json0` do not have it. The
    structure JSON has it, and `LabelForms.withFormsOf` adds it to the graph of
    viz-js. `_html` gives its form, because a print of `key=<x>` as `key="x"`
    joins two arrows. Thus a print of the whole text keeps each arrow.
  - **492-late-subgraph-end**: gv makes the edges at the end of the statement
    (`endedge`). Thus, for `x -> subgraph t { a } -> subgraph t { b }`, the first
    end also has `b`. The port now reads all ends first.
  - 492 also has an `edge [label=x]` statement after all edges. gv declares the
    attribute for the whole graph, and then prints `"label": ""` for each edge.
    A list of an edge statement declares it too, also when the statement makes
    no edge (`RGraph.edgeAttrKeys`).
  - The `dot_json`, `json0` and `svg` of the 482 older `.dot` files did not
    change. A test compared 2000 random graphs with viz-js. The structure
    (`dot_json` with no `bb`) is equal for all 1000 graphs that are not strict,
    and for 993 of the 1000 strict graphs. The first limit below is the cause
    for the other 7. A `key` has no effect on the layout of gv.
  - **Open**:
    - In a strict graph, a subgraph can have more than one edge with the same
      ends, when they have different names. A statement with no `key` then
      writes one of them. The search tree of cgraph selects it, and its order
      comes from the memory addresses of the names. The port takes the edge that
      the statements wrote last. This is a guess, and it is frequently wrong.
    - gv gives an anonymous id also to a node or a subgraph whose name starts
      with `%`, and changes its printed name. The port does not.
  Corpus 419/427. graphvizJVM 1838/1838. `testFull` passes in all modules.
- **2026-12-31 (510)** — **A node list as an end of an edge statement keeps its
  ports.**
  - **510-node-list-end**: for `a:n, b:s -> c`, gv gives `a:n -> c` and
    `b:s -> c`. The port made an anonymous subgraph of the list. Thus the ports
    were lost, the JSON had a subgraph `%3`, and the names `%<n>` of the later
    subgraphs changed.
  - A node list is not a subgraph (`appendnode` in grammar.y). Each node is in
    the scope of the statement. The edges come in the order of the list, and not
    in the order of the nodes. A node can be in the list two times.
  - Check: 2000 random graphs, 1516 of them with a node list as an end, against
    viz-js 3.14.0. The structure is equal in 1501 of the 1516. The other 15 are
    strict graphs with more than one possible edge for an edge statement (see
    the open point of the entry 490, 491, 492). The 482 other files did not
    change.
  Corpus 420/428. graphvizJVM 1854/1854. `testFull` passes in all modules.
- **2026-12-31 (merge)** — **The default statements of an edge that more than one
  statement writes.** The entries 484 to 510 and the default statements of ADR
  0007 come from two branches. This entry is for the case where they meet.
  - gv gives the `edge [...]` values only when it makes the edge. Thus, for
    `strict digraph { edge [color=red]; a -> b; edge [color=green]; a -> b }`,
    the edge is red, and only the first statement reaches it
    (`REdge.defaults`). A `key`, the other order of the ends, and a different
    subgraph give the same result. `dot -Tcanon` and viz-js agree.
  - The `key` of an `edge [...]` statement is not in `RGraph.defaults`, because
    it has no effect.
  - The outputs of 500 `.dot` files are equal to those of the branch with ADR
    0007 and the other entries from 483 to 499, with the exception of 484, 485,
    490, 491, 492 and 510.
  Corpus 432/440. graphvizJVM 1992/1992. `testFull` passes in all modules.
- **2027-01-01 (520–535)** — **A node in a min set and in a max set, empty ranks
  of a cluster, and the order of flat labels.** Five random
  graphs stopped the layout with an index error.
  - **Cause 1: a cycle in the rank graph** (`NetworkSimplex.tbBalance`). A node in
    a min set and in a max set makes the two sets one set. Each edge between that
    set and a different node then makes a cycle.
  - With `newrank`, `rankedGlobal` was only near to `dot2_rank`. `NewRank` is now
    a transcription of it. Its parts are the sets of each cluster, the turned
    edges, `break_cycles`, and the connected components. One quirk of gv decides
    the ranks: a cluster keeps the leader that a set had when gv read it (523).
  - Without `newrank`, gv cannot rank such a level. It reports "trouble in
    init_rank", and draws nodes on top of each other or stops. The port puts all
    nodes of that level on one rank, which is the rule of dot2 ("degenerate").
    527 and 529 compare with their `newrank` twins, as 261–267 do. 528 is equal
    to the drawing of gv itself.
  - **Cause 2: the order of flat labels** (`ortho/Trapezoid`). The mincross can
    put two label nodes in an order that contradicts the order of their arrows.
    The x constraints then have a cycle, the nodes overlap, and the `ortho` router
    stops. `checkLabelOrder` (mincross.c:342) corrects the order, and the port did
    not have it (531, 532, `FlatLabelOrderSpec`).
  - **One difference from gv is intentional.** `isBackedge` (mincross.c) has the
    wrong sign. Thus gv skips a group in which each pair of labels is in the wrong
    order, and its nodes overlap. The port sorts that group too.
  - **Empty ranks (521, 530)**: with `newrank`, a cluster can have a rank with no
    node. `fillRanks` (mincross.c:1071) adds a small node there, and `removeFill`
    takes it out before the splines. `FillRanks` does the two phases on a copy of
    the graph. After `removeFill`, `ND_order` keeps the old position, and the
    splines read it (`Order.Result.orderBefore`).
  - **Two faults of the x constraints**. The added nodes made them visible in
    graphs that were exact before. `ND_weight_class` counts an arrow one time for
    EACH cluster that holds its two ends, also when one end is in a child cluster
    (533). A flat label can come into the box of a cluster that holds one end of
    its arrow (534, 535). The port kept each label out of the box.
  - Check: 10 500 random graphs against viz-js, with the engine before and after
    this change. No graph that was exact became different. 2693 more graphs are
    exact. The old engine stopped for 104 of the graphs, and the new engine stops
    for none. Each `newrank` graph that viz-js draws has the same ranks as in gv.
  Corpus 448/458. graphvizJVM 2059/2059. `testFull` passes in all modules.
- **2027-01-01 (536–549)** — **`concentrate=true` with clusters.** About 60 % of
  the random graphs with `concentrate=true` and clusters had other coordinates
  or other paths than in gv. The port treated the merge as if the graph had no
  clusters.
  - **The edges before the merge.** class2 never marks an edge with an end in a
    child cluster as IGNORED (536, 537). `samedir` is false for an edge that also
    draws its opposite edge (538). Several edges of a cluster can share one fast
    edge. The merge now starts from the real fast edges, in the order of `ND_out`
    after the mincross, with the full weights (539).
  - **The clusters after the merge.** `rebuild_vlists` (conc.c:125) computes the
    row of each cluster again (`Concentrate.Slice`). It stops at the first rank
    without a leader. The later rows keep the old position and the old size
    (540). A row can have no first node, and gv then reads the position 0 (545).
    `cl_bound` reads the cluster of a removed node (541).
  - **The groups of `dot_splines_`.** The sort has all the edges: the pieces, the
    copies of a multi-edge, the flat edges, and the loops. The sort is not
    stable. Thus each item can change the order of the others.
  - Only the last piece of a main edge draws the copies (542). The array also has
    the merged flat edges (543). A flat edge that `flat_rev` turned is in the
    list of its head (544). The clip at a head port has the flag of that port
    (546).
  - **Flat labels.** `flat_edges` runs after `dot_concentrate`, so `flat_limits`
    reads the merged ranks (547).
  - **The arrows of two opposite edges.** `agfindedge` searches the splay tree of
    cdt. `InEdgeTree` is a port of that tree (548, 549).
  - Check: 13 200 random graphs against viz-js, with the engine before and after
    this change. 9050 have `concentrate=true` and clusters. No graph that was
    exact became different, and no graph without `concentrate` changed. The same
    is true for 2880 graphs with other `splines` values, with `compound=true`, or
    with no direction. Each new corpus case fails without its
    own correction. Item 36 in §0 has the points that stay open.
  Corpus 462/472. graphvizJVM 2120/2120. `testFull` passes in all modules.
- **2027-01-01 (550–555)** — **The strict distance of a `source` or `sink` set
  without `newrank`.**
  - gv keeps one type for each node (`ND_ranktype`), and each set writes its kind
    on its members. `minmax_edges` (rank.c:316) reads only the type of the root,
    after the last set. Thus a later `min` or `same` set can remove the strict
    distance of a `source` set. The port used the strict distance when a `source`
    set existed on the level.
  - 550 and 551 have a later set, for the min side and for the max side. 552 has
    the same rule in a cluster. 555 has four sequences where the distance stays
    strict.
  - Two details of `collapse_rankset` decide 553 and 554. The first min set puts
    its first member in `GD_minset`, and not the root of that node. And
    `UF_union(u, u)` gives `u`, and not its root. In the two cases, the root
    keeps the type of an earlier `same` set.
  - Only `rankedDot1` changed. In dot2, a `source` set is a `min` set, and a
    `sink` set is a `max` set (rank.c:598). The 03 exception keeps its own rule.
    2500 graphs with `newrank`, or with a set over the border of a cluster, have
    the same output before and after.
  - Check: 15 000 random graphs with rank sets against viz-js. 606 of them had
    different ranks before, and 1 has after (§0, item 40). 578 more graphs are
    exact, and no graph that was exact became different. These numbers do not
    include the graphs where gv reports "trouble in init_rank".
  Corpus 454/464. graphvizJVM 2093/2093. `testFull` passes in all modules.
  The entries 536–549 and 550–555 come from two branches. With both of them:
  corpus 468/478, graphvizJVM 2138/2138. `testFull` passes in all modules.
- **2027-01-01 (560–567)** — **`concentrate=true` with `splines=line` and
  `splines=curved`.** The port gave each merged edge one path. gv gives a path to
  each group of the loop of `dot_splines_` (dotsplines.c:376), and each piece of a
  merged edge is a group.
  - **One set of groups.** `concGroups` is that loop, for all `splines` values.
    A piece stops a group. Ports divide the self-loops of a node and the flat
    edges of a pair (566, 567). Two adjacent nodes have one group for all their
    flat edges (`ED_adjacent`).
  - **Curved.** With `concentrate`, `makeStraightEdges` draws only the main edge
    of a group. Thus a main edge has one curve for each of its groups (560), with
    the arrows of its opposite edge (562). Each curve can change the bounding box,
    so the curves of one edge can be different. `edge_normalize` turns the list of
    the curves of a back edge (563).
  - **An edge without a path.** The other edges of a curved group have no
    spline. gv writes such an edge in the svg when it has a label, and it writes no
    `lp`, `head_lp` or `tail_lp` in json0. `map_edge` does not move its label
    (565). `splines=none` now uses the same rule.
  - **Line.** `makeLineEdge` reads the ranks and the ends of the ORIGINAL edge.
    A piece that starts at a merged node gets a line from the head to the tail,
    also for a forward edge. The arrow is then at the tail (561). When the merge
    removed the chain of an edge with an end in a cluster, the port stopped with an
    error. It now draws the line without the chain (564).
  - Check: 40 194 random graphs against viz-js, with the engine before and after
    this change. 33 413 have `concentrate=true`: 18 368 were exact before, and
    32 522 are exact now. For `curved`, 3543 of 15 178 became 14 816. For `line`
    without labels, 9074 of 11 786 became 11 756. No graph that was exact became
    different, and no graph without `concentrate` changed. Each difference that
    stays also occurs without `concentrate` or with the default splines (§0, items
    36 and 41–44).
  - 20 mutants of the new rules: the cases 560–567 find each of them.
  Corpus 476/486. graphvizJVM 2162/2162. `testFull` passes in all modules.
- **2027-01-01 (568–580)** — **`splines=line` with labels and flat ports, and
  `splines=curved` with common ends and labels.** This closes items 41 to 43.
  - **Line with a label (568, 569).** `makeLineEdge` (dotsplines.c:1700) draws
    two lines with a corner. The corner is at a corner of the label box, and the
    side of the label (`leftOf`) selects it. `place_vnlabel` runs before the loop
    for this value.
  - **Line with a labelled flat edge (570, 578).** `make_flat_labeled_edge` also
    draws two lines. The corner is half of `dimen.y` from the center of the label,
    also when `rankdir` turns the drawing. `beginpath` and `endpath` do not run, so
    a port keeps its point and its clip flag.
  - **The turned flat edges (575, 576, 579).** The port compared the clusters of
    the two ends to know if `flat_rev` turned an edge. That rule is wrong:
    `flat_reorder` of one cluster also turns an edge to a node out of the cluster,
    and gv can restore an older order after the last `flat_reorder`. `flatTurned`
    now reads `ND_flat_out` after the mincross (`Order.Result.flatOut`). The ports
    of the group follow from it. The same rule corrected 2 `ortho` graphs.
  - **One set of groups for curved (571, 572, 580).** The curved branch had its own
    copy of the group rules, and it read the ports of the source text. It now
    uses the groups of the other values and the ports after `dot_sameports`. gv puts
    the main edge in the place of the first edge of each group (dotsplines.c:399).
    Thus an edge can have two curves, and another edge has none.
  - **Unset labels in curved (573, 574).** The label of a self-loop or of an adjacent
    flat edge stays unset. `addXLabels` gives it a place if the graph has an
    external label. Else json0 has the point (0,0) of the C frame.
  - **An edge with more than one curve (577).** The place of its `xlabel` comes from
    all its curves, and its head label is on the last one. This also corrects
    `concentrate=true` with the default splines.
  - Check: 32 297 random graphs against viz-js, with the engine before and after
    this change. 27 286 were exact before, and 31 694 are exact now. No graph that
    was exact became different. The 9986 graphs with the default splines and
    without `concentrate` have the same output before and after.

    | random graphs | count | exact before | exact after |
    |---|---|---|---|
    | `line`, labels | 5985 | 3316 | 5907 |
    | `line`, no labels | 2800 | 2755 | 2760 |
    | `line`, `xlabel` | 400 | 78 | 98 |
    | `curved` | 9571 | 7772 | 9506 |
    | `concentrate`, default splines | 2362 | 2277 | 2333 |
    | `ortho`, `polyline` | 1193 | 1166 | 1168 |
    | default splines | 9986 | 9922 | 9922 |

    Each `line` or `curved` graph that still differs is one of items 46, 47 and
    49, or it differs also with the default splines.
  - 16 mutants of the new rules: the cases 568–580 find each of them.
  Corpus 489/499. graphvizJVM 2201/2201. `testFull` passes in all modules.
- **2027-01-01 (590–594)** — **`class` and `comment` in the svg.** The port wrote
  neither of them.
  - **One function for each C function.** `groupStart` is `svg_print_id_class`
    (gvrender_core_svg.c:97): it opens the group of the root graph, of a cluster,
    of a node and of an edge, and the value of `class` comes after the kind.
    `commentLine` is `gvrender_comment` with `svg_comment`: an empty text gives no
    line. Thus a node with the empty name has no name comment (594).
  - **The place of `comment`.** For a node and an edge, it comes after the name
    comment and before the test of `style=invis` (590). For the root graph, it comes
    before the `Title` comment (591). gv does not write the `comment` of a cluster.
  - **The value.** The escape of both is `gvputs_xml`. There is no substitution of
    `\N`, `\E`, `\G` or `\n`, and an entity stays (592). A cluster gets the `class`
    that the root graph has when the cluster starts (591): `RSubgraph.attrs` already
    has this value.
  - A `class` with an entity that XML does not define, for example `&copy;`, gives
    an svg that is not valid XML, as in gv. A browser then shows a parse error. A
    node name with such an entity already had this result, in the `<title>`.
  - **Clusters with the same name.** The svg found the attributes of a cluster by
    its name, so a cluster got the `class` and the colors of a later cluster with
    the same name. It now uses `RSubgraph.seq` (`ClusterSpec`).
  - The viewer reads the svg with class selectors (`g.node`, `g.edge`) and
    `classList`. No code needs the exact value `class="node"`. The tests of the
    repository that do need it have no `class` in their graphs.
  - Check: 4000 random graphs with `class` and `comment` at each level against
    viz-js. 57 were exact before, and 3999 are exact now. The one that stays is the
    graph with the empty name of §0, item 45. The lines of the drawing are the same
    before and after in all 4000.
    In 2000 more graphs, the clusters often have the same name: with the lookup by
    name 1914 are exact, and with the lookup by `seq` all of them.
  - 17 mutants of the new rules: the cases 590–594 find each of them.
  Corpus 481/491. graphvizJVM 2178/2178. `testFull` passes in all modules.
- **2027-01-01 (595)** — **json0 of subgraphs with the same name.** json0 found
  the `bb`, `lp`, `lheight` and `lwidth` of a cluster by its name. Thus two clusters
  with the same name and different parents got the values of the last one. A plain
  subgraph with the name of a cluster got a box that gv does not write.
  `cluLayoutAttrs` now uses `RSubgraph.seq`, as the svg does (590–594).
  - Check: 2000 random graphs with many subgraphs of the same name against viz-js.
    806 were exact in json0 before, and 1994 are exact now. No graph that was exact
    became different. Of the 6 that stay, 5 have another layout, and 1 has another
    inherited label (§0, item 45).
  Corpus 482/492. graphvizJVM 2181/2181. `testFull` passes in all modules.
  The entries 568–580 and 590–595 come from two branches. With both of them:
  corpus 495/505, graphvizJVM 2220/2220. `testFull` passes in all modules.
- **2027-01-01 (581–586)** — **Self-loops on `point` and `star`, the place of an
  `xlabel` with `line` and `polyline`, and labels without a place.** This closes
  items 46 to 48.
  - **Curved with a self-loop (581).** `clipInstall` scales each point for the space
    of the self-loops in `ND_rw`, as `poly_inside` does. `point_inside` and
    `star_inside` do not read `ND_rw`, so `point` and `star` have no scale now.
  - **Arrows at a star (581, 586).** The port used `poly_inside` for a `star`, but gv
    uses `star_inside` (shapes.c:4113). There, a point is inside when it is on the
    outer side of one long line of the star at most. Thus an arrow at a `star`
    stopped at the wrong point with each `splines` value, also without a self-loop.
    The arrows and the compass ports now use `Polygon.starInside`.
  - **The place of an `xlabel` (582, 583).** `edgeMidpoint` (splines.c:1297) uses
    `polylineMidpoint` for `line` and `polyline` also. The port used it for
    `ortho` only.
  - **Labels without a place (584, 585).** A labelled edge with `minlen=0` can go over
    one rank. Then its label has no node in the layout. json0 has the point (0,0) of
    the C frame for it. If the graph has an external label, `addXLabels` gives the
    label a place, and the svg draws it. The port had this rule for `ortho` and
    `curved` only.
  - Check: 40 669 random graphs against viz-js, with the engine before and after this
    change. 35 981 were exact before, and 40 124 are exact now. No graph that was exact
    became different.

    | random graphs | count | exact before | exact after |
    |---|---|---|---|
    | `star` nodes, all `splines` values | 2794 | 604 | 2690 |
    | `line` and `polyline`, `xlabel` | 2795 | 767 | 2725 |
    | `line` and `polyline`, no `xlabel` | 9580 | 9442 | 9472 |
    | `curved` | 9971 | 9900 | 9930 |
    | default splines, labels with `minlen=0` | 1984 | 1834 | 1868 |
    | default splines, others | 13147 | 13041 | 13046 |
    | `ortho` | 398 | 393 | 393 |

    8372 of these graphs are new. Each new graph that still differs also differs
    with the default splines. The exceptions are two graphs with item 50 and one
    graph with `7.1054e-15` in place of `0` (item 36).
  - 11 mutants of the new rules: the cases find each of them.
  Corpus 501/511. graphvizJVM 2238/2238. `testFull` passes in all modules.
- **2027-01-01 (587–589, 596–598)** — **A point with `peripheries=0`, the value of
  `splines`, and the name of a shape.** This closes items 50 to 52.
  - **Point (587).** `point_init` makes an outline outside the node only when
    `peripheries` is 1 or more. The port used the test of an ellipse, which always
    has the outline. `NodeSize.pointInside` is now the test for the arrows and for
    the ports.
  - **The value of `splines` (596, 597).** Five functions of the port read the text,
    each with its own rule for the case and the spaces. `EdgeType.of` now reads it
    one time, as `edgeType` (utils.c:1370) does. It ignores the case, and it keeps the
    spaces. An unknown value gives splines.
  - **`splines=compound` (588, 589).** dotsplines.c and `edgeMidpoint` test for
    `EDGETYPE_SPLINE`, so `compound` gives polylines. But `simpleSplineRoute` makes
    a polyline only for `EDGETYPE_PLINE`. Thus the labelled edges between two
    adjacent nodes stay splines.
  - **The name of a shape (598).** `bind_shape` compares the exact name, and an unknown
    name gives a box. Examples: `mrecord`, `Star` and `other`. For a name that is in
    no table, the port gave the node no size. The svg then had its edges, but not
    the node.
  - **The type of the name.** The shape tables now take a `ShapeName`. Only
    `ShapeName.apply` makes one, so the text of the attribute cannot reach the tables.
    The app writes 61 shape names, and gv knows each of them.
  - Check: 47 459 random graphs against viz-js, with the engine before and after this
    change. 41 794 were exact before, and 46 853 are exact now. No graph that was exact
    became different. The 6790 new graphs:

    | random graphs | count | exact before | exact after |
    |---|---|---|---|
    | `splines=compound` | 1200 | 87 | 1133 |
    | other texts of `splines` | 797 | 425 | 764 |
    | shape names in another case, unknown names | 1994 | 489 | 1954 |
    | `point` with `peripheries` and `penwidth` | 2799 | 669 | 2794 |

    Five graphs with points still differ: three have gap 55, and two have gap 56.
    Each other graph that still differs also differs with the default splines, or with
    the exact shape names.
  - 13 mutants of the new rules: the cases find each of them.
  Corpus 507/517. graphvizJVM 2257/2257. `testFull` passes in all modules.
- **2027-01-01 (600)** — **The size of a font in an HTML label is an integer.**
  The port read POINT-SIZE as a number with a fraction. Thus it drew and measured
  `<FONT POINT-SIZE="10.5">` at 10.5, and gv does both at 10.
  - **The rule is `doInt`** (htmllex.c:201), with the range 0 to 255. `strtol` reads
    the integer at the start of the value, and the text after it has no effect:
    `10.9` is 10, `+12` is 12, `13pt` is 13, and `1e1` is 1.
  - **A value that gv refuses** keeps the size of the font around it. Such a value
    has no integer at its start, or its integer is not in the range.
  - **Zero** gives the size of the label, and not the size of the font around it.
    `pushFont` (htmlparse.y) keeps the 0, and htmltable.c uses a size only when it
    is more than 0.
  - The label writers keep a fraction in the markup. The round-trip tests now use
    whole sizes, because a fraction does not read back.
  - Check: 1000 random graphs with POINT-SIZE values of all these forms against
    viz-js, in json0 and svg. 23 were exact before, and all of them are exact now.
  - 7 mutants of the rule: the case 600 finds each of them.
  Corpus 496/506. graphvizJVM 2223/2223. `testFull` passes in all modules.
- **2027-01-01 (601–602)** — **The integer attributes of an HTML table.** This
  closes item 57 of §0. The port read BORDER, CELLBORDER, CELLPADDING, CELLSPACING,
  COLSPAN and ROWSPAN with `toIntOption`, and WIDTH and HEIGHT with
  `toDoubleOption`. Thus `BORDER="2.9"` had no effect, and `BORDER="-3"` had one.
  - **One reader.** `HtmlIntAttr` has the rule of `doInt` and the range of each
    attribute. POINT-SIZE (600) now uses it too. The parser, `HtmlTableLayout`, and
    in the app `HtmlLabelOps` and `ProseLabel` use it, so no other code has a range.
  - **The ranges** (htmllex.c): BORDER and CELLPADDING 0 to 255, CELLBORDER 0 to
    127, CELLSPACING -128 to 127, WIDTH and HEIGHT 0 to 65535, COLSPAN and ROWSPAN 1
    to 65535. gv refuses a COLSPAN of 0. A WIDTH of 0 is the same as no WIDTH.
  - **A negative CELLSPACING** is legal, and the cells then lie over each other. The
    port used the default 2 for it.
  - **WIDTH and HEIGHT without FIXEDSIZE** are the smallest size of a cell or a
    table (the end of `size_html_cell` and of `size_html_tbl`). The port ignored
    them there, and ignored them on a table in all cases. The columns of a table do
    not grow with its WIDTH: the free space is on the right and at the bottom.
  - **A large COLSPAN with a large ROWSPAN** does not stop the port now. It accepted
    `COLSPAN="65536"` and `ROWSPAN="70000"`, and filled a grid of that size.
  - Check: 5000 random graphs with values of all these forms against viz-js, in
    json0 and svg. 4997 are exact. The other 3 are items 63 and 64 of §0. In an
    earlier set, 8 of 1133 were exact before. The sets do not have the cases of items
    58 to 62. 3000 random graphs with plain integers give the same result before and
    after the change.
  - 61 mutants of the ranges, the reader and the layout: the cases 600 to 602 find
    each of them.
  Corpus 498/508. graphvizJVM 2229/2229. `testFull` passes in all modules.
  The entries 581–598 and 600–602 come from two branches. With both of them:
  corpus 510/520, graphvizJVM 2266/2266. `testFull` passes in all modules.
- **2027-01-01 (603–610)** — **The layout and the drawing of an HTML table.** This
  closes items 58 to 63 of §0.
  - **The layout has two steps, as in gv.** The first step gives each cell and each
    table its size (`size_html_tbl`, `set_cell_widths`). The second step gives each of
    them its place (`pos_html_tbl`, `pos_html_cell`). Before, each nested table had its
    own layout and its own center. Now all the boxes are in the frame of the outer
    table.
  - **FIXEDSIZE** (603). Only the value TRUE has an effect. A table or a cell with
    FIXEDSIZE keeps its size, and ALIGN and VALIGN place it in the free space.
  - **Three errors of gv that the port copies** (603). RIGHT moves both sides of the
    box. TOP moves both sides of a cell, but not of a table. LEFT gives a table a box
    whose width is the HEIGHT of the table.
  - **The lines of a text in a cell** (608). ALIGN and VALIGN place the block of the
    text. BALIGN places each line that has no alignment of its own. The port used ALIGN
    for the lines. A block that is higher than its cell starts at the top.
  - **Gradients** (604). GRADIENTANGLE has the range 0 to 360. STYLE="RADIAL", the
    fraction of a color (`red;0.3:blue`) and a list with one color (`red:`) now have
    their effect.
  - **The pen** (605). gv has one pen for a full label. Each border sets its width and
    its dashes, and the next fill uses them. A label starts with a solid pen of 1.
  - **HR and VR** (606, 609). gv draws one rule for each cell. A VR belongs to the cell
    before it, and not to the column. Thus `HtmlCell.vruled` replaces
    `HtmlTable.vrAfter`. In an incomplete row, the last HR goes to the end of the table.
    A rule has the COLOR of the table and the dashes of the last border.
  - **The table editor of the app** uses the same model. A new row copies the VR of the
    row next to it. The editor removes a VR after the last cell of a row, because gv
    refuses such a label.
  - **The height of the rank of an edge label** (607). `make_chain` puts the label node
    in the place of the plain node. Thus a label with the size 0 gives no height. An
    edge with `minlen=0` and no rank between its ends gives no height for its label.
  - **A rounded box with no width or no height** (610). The corners are 0/0, and gv
    writes `nan`. The port gave the error `Infinite or NaN` for the full graph. It now
    writes `nan` too, and the browser does not draw that path.
  - Check: 14000 random graphs with tables of all these forms, against viz-js. 13997
    are exact in json0 and svg, and the other 3 are item 64. Before the change, 33 of the
    first 2000 were exact. 11000 random graphs of the earlier work are all exact.
  - 66 mutants of the new rules. The corpus finds 62 of them. The other 4 give the
    output of gv for each label that gv accepts. An angle of 360 is the same as 0. gv
    refuses an HR after the last row and a VR after the last cell.
  - viz-js can stop with a memory error in `json` and `xdot`. This occurs when a cell
    with a dashed border comes before a rule. `doBorder` keeps a pointer to a local
    array. Thus 609 is a small case of its own.
  Corpus 506/516. graphvizJVM 2253/2253. `testFull` passes in all modules.
  With the entries 581–598 of the other branch: corpus 518/528, graphvizJVM 2290/2290.
- **2027-01-01 (599, 611–612)** — **`samehead` and `sametail` at a node with a
  self-loop.** This closes item 55.
  - **The rule.** make_LR_constraints (position.c:256) adds the space of the
    self-loops to `ND_rw`. `dot_sameports` runs before `resetRW`, so `sameport` clips
    with this space. `poly_inside` divides by it, and the boundary is not on the drawn
    outline. A record, a star and a point do not read `ND_rw`.
  - **The change.** `clipInstall` has this rule for `splines=curved`. Now the clip of
    the shared port gives it the same map, `selfLoopSpace`.
  - **The length of the cut line (612).** It also reads `ND_rw` with this space. The
    port had this rule, but no case tested it.
  - Check: 53 774 random graphs against viz-js, with the engine before and after this
    change. 52 374 were exact before, and 53 059 are exact now. No graph that was exact
    became different. The new graphs:

    | random graphs | count | exact before | exact after |
    |---|---|---|---|
    | shared ports, and some self-loops | 3993 | 3984 | 3993 |
    | shared ports at nodes with wide self-loops | 2322 | 1537 | 2210 |

    112 of the last graphs still differ. 100 of them also differ without the shared
    ports or without the self-loops. Of the other 12, 9 have the noise of item 34,
    2 have gap 77, and 1 has gap 76.
  - 4 mutants of the rule: the cases find each of them.
  Corpus 510/520. graphvizJVM 2266/2266. `testFull` passes in all modules.
- _(append dated entries as milestones land)_
