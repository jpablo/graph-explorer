package org.jpablo.graphexplorer.graphviz.output

import org.jpablo.graphexplorer.graphviz.model.{EdgeList, RDefault, RGraph}
import org.jpablo.graphexplorer.graphviz.layout.{Coord, NodeSize, Spline, XCoord}

/** Phase 5 of the `dot` pipeline: output writers (increment 1 — `dot_json`
  * and `json0`).
  *
  * Hand-rolled JSON string builders (no serialization dependency — shared
  * sources stay platform-neutral, PORT.md §3). The functional contract
  * (PORT.md §1) is to match `@viz-js/viz`'s output **strings** closely
  * enough that the viewer's `read[SimpleGraph]` / `getEdgePos` consume them
  * identically; gated structurally against the captured goldens.
  *
  *  - `dot_json`: structure only — `name`/`directed`/`strict`/`bb` (space-
  *    separated)/`_subgraph_cnt`/`objects`(`_gvid`,`name`,`label`)/`edges`
  *    (`_gvid`,`tail`,`head`).
  *  - `json0`: adds the computed layout — node `pos`/`width`/`height`, edge
  *    `pos` spline string (`e,EX,EY ` prefix iff a head arrow is drawn),
  *    `bb` comma-separated.
  *
  * Scope: label-free TB (01/06/07); records/clusters/edge-labels are their
  * own tracked deferrals (PORT.md §5).
  */
object Output:

  /** The fixed-point rounding of C `printf("%.<n>f")`, as viz-js does it.
    * viz-js is emscripten, so its libc is musl. musl rounds the EXACT
    * binary value to `n` decimals, and an exact tie goes to the even digit:
    * 92.625 gives "92.62", and 1.005 (binary 1.00499…) gives "1.00".
    * `BigDecimal(x)` starts from the shortest decimal string, so HALF_UP on
    * it gives "92.63" and "1.01". Use this helper for each C printf
    * emulation of the writers.
    *
    * The result has no exponent. A negative value that rounds to zero
    * gives "0.00" here, but C gives "-0.00": the callers keep their own
    * zero rules. */
  private[output] def cFixed(x: Double, n: Int): String =
    new java.math.BigDecimal(x).setScale(n, java.math.RoundingMode.HALF_EVEN).toPlainString

  /** The general format of C `printf("%.<p>g")`, as viz-js (musl) does it.
    * The function rounds the EXACT binary value to `p` significant digits,
    * and an exact tie goes to the even digit. `exp` is the decimal exponent
    * of the ROUNDED value: 99999.6 with p = 5 has the exponent 5, not 4. If
    * exp < -4 or exp >= p, the result is `d.ddde±NN`, with two exponent
    * digits or more. Else the result is a plain decimal. The two forms have
    * no trailing zeros and no trailing point.
    *
    * Assumption: `x` is finite, because each caller gives a layout value.
    * `BigDecimal` throws for a NaN or an infinity. -0.0 gives "0" here, but
    * C gives "-0".
    *
    * The function rounds the absolute value and then adds the sign. On
    * Scala.js 1.22, `BigDecimal(x)` is wrong for x < -2^63: -1e25 gives
    * 3.96e28. */
  private[output] def cGeneral(x: Double, p: Int): String =
    val mc   = new java.math.MathContext(p, java.math.RoundingMode.HALF_EVEN)
    val r    = new java.math.BigDecimal(math.abs(x)).round(mc)
    val exp  = r.precision - r.scale - 1
    val sign = if x < 0 then "-" else ""
    if exp < -4 || exp >= p then
      val mantissa = r.movePointLeft(exp).stripTrailingZeros.toPlainString
      val expSign  = if exp < 0 then "-" else "+"
      f"$sign${mantissa}e$expSign${math.abs(exp)}%02d"
    else sign + r.stripTrailingZeros.toPlainString

  /** C `printf("%.5g")`: the format of each layout value that
    * `attach_attrs` (lib/common/output.c) writes, thus of json0. The result
    * has an exponent if 0 < |x| < 0.0001 or |x| >= 100000, after the
    * rounding ([[cGeneral]]). -0.0 gives "0", but C gives "-0". No golden
    * has a "-0". */
  private[output] def g5(x: Double): String = cGeneral(x, 5)

  /** stoj (gvrender_core_json.c): a JSON string. For `charset=latin1`
    * (`sp->isLatin`), stoj first calls latin1ToUTF8: then each name and each
    * value decodes its entities (`"label": "x<y"` for `x&lt;y`), and each
    * byte of a UTF-8 character becomes a Latin-1 character. Else the json
    * outputs keep the RAW text (`"label": "x&lt;y"`). */
  private def esc(s0: String, latin1: Boolean): String =
    val s = if latin1 then org.jpablo.graphexplorer.graphviz.html.Entities.latin1ToUTF8(s0) else s0
    val b = new StringBuilder
    s.foreach {
      case '"'  => b ++= "\\\""
      case '\\' => b ++= "\\\\"
      case '/'  => b ++= "\\/" // gv `stoj` escapes forward slash (json.c)
      case '\n' => b ++= "\\n"
      case '\r' => b ++= "\\r"
      case '\t' => b ++= "\\t"
      case c    => b += c
    }
    b.toString

  /** Object attributes as gv `write_attrs` emits them: **alphabetical** by
    * name, skipping empty values *except* `label` (which always prints). */
  private def attrPairs(attrs: Map[String, String]): Vector[(String, String)] =
    attrs.toVector.filter { case (k, v) => v.nonEmpty || k == "label" }.sortBy(_._1)

  private val Gap         = 4.0  // const.h GAP (YPAD = 2*GAP)

  // ── root graph label (`do_graph_label`) ─────────────────────────────────
  // Geometry (pad + labelloc) lives in Coord — the layout computes it once,
  // exactly as gv stores GD_label; the writers only read it.
  private def rootLabelText(g: RGraph): Option[String] = g.rootAttrs.get("label").filter(_.nonEmpty)
  private def labelTop(g: RGraph): Boolean = Coord.graphLabelTop(g)
  private def labelHtPt(g: RGraph): Double = Coord.graphLabelDim(g).fold(0.0)(_._2)
  private def gLabelPad(g: RGraph): Double = Coord.graphLabelPad(g)
  /** C `printf("%.2f")` — the `lwidth`/`lheight`/`lp`-dimension format. */
  private def f2(x: Double): String = cFixed(x, 2)

  /** Layout-independent bits shared by both formats. */
  private final case class Doc(
      name:       String,
      directed:   Boolean,
      strict:     Boolean,
      rootAttrs:  Vector[(String, String)],     // root graph attrs, write_attrs-filtered
      sgCnt:      Int,                           // _subgraph_cnt
      subgraphs:  Vector[Doc.SG],                // preorder, gvid = 0..sgCnt-1
      nodes:      Vector[(String, Int)],         // id → _gvid (offset by sgCnt)
      edges:      Vector[Doc.E]                  // top-level array, AGSEQ order
  )
  private object Doc:
    // _gvid, tailGvid, headGvid, tailport, headport, g.edges index
    final case class E(gv: Int, t: Int, h: Int, tp: Option[String], hp: Option[String], idx: Int)
    // a subgraph object: gvid, resolved name, label, rank, member-node gvids,
    // member-edge gvids (both already ownership-filtered + ordered). emitLabel
    // = whether `label` is a declared graph attr (write_attrs prints empty
    // `label` only then — so 03's cluster-declared label reaches %7, but 11's
    // rank-only subgraph omits it).
    final case class SG(gvid: Int, name: String, label: String, rank: Option[String],
        nodeGvids: Vector[Int], edgeGvids: Vector[Int], subgraphGvids: Vector[Int],
        emitLabel: Boolean, attrs: Map[String, String] = Map.empty, htmlKeys: Set[String] = Set.empty,
        ownKeys: Set[String] = Set.empty, seq: Int = 0)

  private val docMemo = org.jpablo.graphexplorer.graphviz.layout.GraphMemo[Doc]()
  private def doc(g: RGraph): Doc = docMemo(g)(docImpl(g))
  private def docImpl(g: RGraph): Doc =
    import org.jpablo.graphexplorer.graphviz.model.RSubgraph
    // Preorder DFS over the subgraph tree = cgraph `label_subgs` order: each
    // subgraph gets `_gvid` 0..sgCnt-1; real-node `_gvid` is then offset by
    // sgCnt (write_graph: `ND_gid = sgcnt + ncnt++`). The tree is the one
    // after node_induce (Cluster.induced): the writers run after the layout,
    // thus a cluster does not list a node that an earlier sibling cluster
    // holds.
    val sgFlat = Vector.newBuilder[RSubgraph]
    def preorder(s: RSubgraph): Unit = { sgFlat += s; s.children.foreach(preorder) }
    org.jpablo.graphexplorer.graphviz.layout.Cluster.induced(g).foreach(preorder)
    val flat  = sgFlat.result()
    val sgCnt = flat.size

    val nodeIdx  = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    def nodeGvid(id: String): Int = sgCnt + nodeIdx(id)
    val nodes = g.nodes.map(n => n.id -> nodeGvid(n.id))

    // Edge _gvid = cgraph node-traversal order (write_graph): for each node
    // (declaration order), its out-edges as `agfstout` returns them — ordered by
    // HEAD node id (declaration order), then AGSEQ for parallel edges — NOT edge
    // declaration order. (Coincides with AGSEQ unless a node's out-edges name
    // their heads out of node order, e.g. 95's `top->a0;top->b0;top->a1;…`.)
    // `idx` = position in `g.edges` (= AGSEQ = the Spline key) so parallel/port
    // multi-edges map to their own spline. The top-level array is then
    // AGSEQ-sorted (gv qsort by seq in write_edges); `_gvid` keeps this value.
    // O(E) per-tail grouping (groupBy keeps declaration order within a group)
    // instead of scanning all edges once per node.
    val edgesByTail = g.edges.zipWithIndex.groupBy(_._1.tail)
    var k = 0
    val edgesByK =
      g.nodes.iterator.flatMap { n =>
        edgesByTail.getOrElse(n.id, Vector.empty)
          .sortBy { case (e, ix) => (nodeIdx.getOrElse(e.head, Int.MaxValue), ix) }
          .map { case (e, ix) =>
            val r = Doc.E(k, nodeGvid(e.tail), nodeGvid(e.head), e.tailPortStr, e.headPortStr, ix)
            k += 1; r
          }
      }.toVector
    val edgeGvidByIdx = edgesByK.iterator.map(e => e.idx -> e.gv).toMap
    val edges         = edgesByK.sortBy(_.idx)

    // Membership is additive (cgraph containment), less the nodes that
    // node_induce deletes from a cluster (Cluster.induced). NOTE: gv's
    // DEFAULT ranking also *deletes* rank-constrained nodes from clusters
    // ("%s was already in a rankset, deleted from cluster" — the very
    // corruption that breaks 03-subgraph-cluster). Our engine implements the
    // global-ranking (`newrank`) semantics there, where no such eviction
    // happens — matching the gv-13.0.1-with-newrank oracle (03b golden:
    // cluster_0 keeps a0).
    // Within a subgraph, nodes/edges list in global id (gvid / AGSEQ)
    // order, matching `agfstnode(sg)` / the `qsort`.
    // A subgraph contains its own nodes AND all its descendant subgraphs'
    // (cgraph: a nested cluster's nodes are members of the parent too) — so
    // cluster_0 rolls up the nested cluster_1's a,b. Emitted in gvid order.
    def transitiveNodeIds(s: RSubgraph): Set[String] =
      s.nodeIds.toSet ++ s.children.flatMap(transitiveNodeIds)
    def memberNodes(s: RSubgraph): Vector[String] =
      val declared = transitiveNodeIds(s)
      g.nodes.iterator.map(_.id).filter(declared).toVector
    val labelDeclared = g.graphAttrKeys.contains("label")
    // The edges of a cluster: each edge with BOTH ends in it.
    def clusterEdges(s: RSubgraph): Set[Int] =
      val ids = transitiveNodeIds(s)
      g.edges.indices.filter(ix => ids(g.edges(ix).tail) && ids(g.edges(ix).head)).toSet
    // The edges of a plain subgraph: its declared edges, plus the edges of
    // each descendant. cgraph `installedge` puts an edge in its subgraph and
    // in each outer subgraph. A plain descendant gives its declared edges
    // (and the edges of its own descendants). A cluster descendant gives
    // each edge with both ends in it, because node_induce puts the root
    // edges in the cluster.
    def plainEdges(s: RSubgraph): Set[Int] =
      s.edgeIdxs.toSet ++ s.children.flatMap(c =>
        if c.isCluster then clusterEdges(c) else plainEdges(c))
    val subgraphs = flat.zipWithIndex.map { case (s, gv) =>
      val mem      = memberNodes(s)
      val memSet   = mem.toSet
      // A CLUSTER owns every edge with BOTH endpoints inside it (cgraph
      // containment adds them during cluster processing) — membership, NOT the
      // declaration site: 95's `a0->a1->a2` is declared at root yet belongs to
      // cluster_0; 03b's cross-cluster `a2->b1` is excluded (b1 ∉ cluster_0). A
      // PLAIN subgraph (`{rank=same;…}`) gets its directly-declared edges and
      // the edges of its descendants ([[plainEdges]]); 90's `a->b` declared
      // at root stays OUT of its rank=same block. In 202, `subgraph s {
      // subgraph t { a -> c } b }` lists `a -> c`; `subgraph w { subgraph
      // cluster_q { f; g } h }` lists the root edge `f -> g`; but `subgraph
      // p { subgraph r { k } m }` does not list the root edge `k -> m`.
      val edgeGids =
        // gv lists a subgraph's edges in EDGE DECLARATION order (the cgraph
        // edge sequence), NOT sorted by gvid — gvids are assigned by the
        // writer's output order, so the array can look scrambled (163-groups:
        // cluster_0 = [0,4,3,1]).
        if s.isCluster then
          g.edges.iterator.zipWithIndex
            .collect { case (e, ix) if memSet(e.tail) && memSet(e.head) => edgeGvidByIdx(ix) }
            .toVector
        else plainEdges(s).toVector.filter(ix => memSet(g.edges(ix).tail)).sorted.map(edgeGvidByIdx)
      // child subgraph gvids (preorder ⇒ each child's gvid is its index in flat).
      val childGvids = s.children.map(c => flat.indexWhere(_ eq c)).filter(_ >= 0)
      Doc.SG(gv, s.id, s.label, s.rank, mem.map(nodeGvid), edgeGids, childGvids, labelDeclared,
        s.attrs, s.htmlKeys, s.ownKeys, s.seq)
    }

    // Root graph attributes — gv `write_attrs`: every declared graph-attr key
    // (agnxtattr order), the root's value (default "" if only set in a
    // subgraph), skipping empty values *except* `label` (which always prints).
    val rootAttrs = attrPairs(g.graphAttrKeys.iterator.map(k => k -> g.rootAttrs.getOrElse(k, "")).toMap)

    Doc(g.name.getOrElse("%1"), g.directed, g.strict, rootAttrs,
      sgCnt, subgraphs, nodes, edges)

  // Graph bbox (canonical dot_compute_bb box + translate_bb final frame)
  // lives in layout.GraphBB — gv computes it in layout; writers only read.

  /** gv `ROUND` macro: round half **away from zero** (not Java's half-up). */
  private[output] def gvRound(x: Double): Double =
    if x >= 0 then math.floor(x + 0.5) else math.ceil(x - 0.5)

  /** One subgraph object block (4-space indented, no trailing comma), shared
    * by both writers. gv field order: name, attrs (alphabetical), _gvid,
    * [nodes], [edges]. `attrs` come from [[sgAttrs]] (+ json0's cluster
    * layout attrs), already filtered + sorted. `extras` has the fields that
    * only the structure JSON has ([[dotJsonStructure]]), or nothing. */
  private def sgBlockJson(
      sg:     Doc.SG,
      attrs:  Vector[(String, String)],
      latin1: Boolean,
      extras: Iterable[String] = Nil
  ): String =
    def jesc(s: String) = esc(s, latin1)
    val fields = Vector.newBuilder[String]
    fields += s"""      "name": "${jesc(sg.name)}""""
    attrs.foreach((k, v) => fields += s"""      "${jesc(k)}": "${jesc(v)}"""")
    fields += s"""      "_gvid": ${sg.gvid}"""
    extras.foreach(f => fields += s"      $f")
    if sg.subgraphGvids.nonEmpty then
      // write_subgs (!top): one indent before the FIRST entry only; the
      // ",\n" separator leaves every later gvid at column 0.
      fields += s"""      "subgraphs": [\n        ${sg.subgraphGvids.mkString(",\n")}\n      ]"""
    if sg.nodeGvids.nonEmpty then
      fields += s"""      "nodes": [\n        ${sg.nodeGvids.mkString(",")}\n      ]"""
    if sg.edgeGvids.nonEmpty then
      fields += s"""      "edges": [\n        ${sg.edgeGvids.mkString(",")}\n      ]"""
    "    {\n" + fields.result().mkString(",\n") + "\n    }"

  /** A subgraph's attribute stream (gv `write_attrs`): every declared
    * graph-attr key, with the value `agxget` gives for the subgraph.
    *
    * That value is in [[RSubgraph.attrs]]. A subgraph gets the values of its
    * parent when cgraph makes it (`agmakeattrs`), and its own values win.
    * Thus 03b's root `newrank` appears in every cluster object. A key that
    * the root declares after the subgraph does not go to the subgraph: the
    * new symbol gives the subgraph "" (`addattr`), and
    * `unviewsubgraphsattr` keeps that value (413). Thus there is no root
    * fallback. Empty values are skipped except an (always-printed) declared
    * `label`. */
  private def sgAttrs(g: RGraph, sg: Doc.SG): Vector[(String, String)] =
    g.graphAttrKeys.iterator.map(k => k -> sg.attrs.getOrElse(k, ""))
      .toVector
      .filter { case (k, v) => v.nonEmpty || (k == "label" && sg.emitLabel) }
      .sortBy(_._1)

  def dotJson(g: RGraph): String = dotJsonWith(g, boundingBox(g), withExtras = false)

  /** `dot_json` minus the one field that needs a layout (P8 / D2.3), plus the form of each value, the own keys of
    * each subgraph and the name of each edge.
    *
    * `bb` is the ONLY layout-dependent value this writer emits — everything
    * else comes from [[doc]], which is a pure function of the resolved graph.
    * Computing it is also what makes a structural query cost ~89ms instead of
    * ~2ms: the bounding box is not known until the whole graph has been laid
    * out.
    *
    * The substitute is safe rather than approximate. `SimpleGraph` has no `bb`
    * field and `ExtraAttrs.layoutOnlyKeys` drops the key before capture, so no
    * reader downstream can observe the difference — the resulting `ViewerGraph`
    * is identical, by construction rather than by testing. Anything that wants
    * a real box wants a layout, and should ask for `json0`.
    *
    * `dot_json` has only the text of a value, so a reader cannot tell
    * `label="Map<b> k"` from `label=<...>`. This format also has the array
    * `_html`: the keys with an HTML-like value. The root always has it, also
    * when it is empty. Thus a reader knows that the JSON gives the forms. A
    * node, a subgraph and an edge have it only when it has a key.
    *
    * `dot_json` has the effective values of a subgraph, so a reader cannot tell
    * an own value from an equal value of the parent. In this format, each
    * subgraph also has the array `_own`: the keys that the subgraph sets
    * itself, in alphabetical order. A subgraph always has it, also when it is
    * empty. `_own` also has the key of an empty value. The JSON has no field for
    * such a value, except for `label`.
    *
    * `dot_json` does not have the name of an edge. In this format, an edge with
    * a name has the field `key` with the text of the name, also when it is
    * empty. When the name is an HTML-like string, `_html` has `key`. Thus a print
    * of the whole text keeps the name.
    *
    * `dot_json` gives each element the values of the `node [...]` and the
    * `edge [...]` statements, and it does not give the statements. This format
    * also has them:
    *   - The root has the array `_defaults`: each statement, in text order. The
    *     root always has it, also when it is empty. A statement has `target`
    *     (`Node` or `Edge`), `scope` (the `_gvid` of its subgraph; the root
    *     graph has no `scope`), `values`, and `_html` when it has a key.
    *     `beforeGroup` is the `_gvid` of the next child subgraph of the scope,
    *     and `beforeNode` is the `_gvid` of the next new node. Each of them is
    *     0 when nothing of the scope comes before the statement, and it is not
    *     there when no such element comes after the statement.
    *     `values` also has the empty values, because an empty value stops the
    *     value of an earlier statement.
    *   - A node or an edge has the array `_reach` when a statement reaches it:
    *     the positions in `_defaults`. A later one wins.
    *
    * An attribute of the text with the name of one of these fields is not in
    * this format, because the reader would read it as the field.
    */
  def dotJsonStructure(g: RGraph): String = dotJsonWith(g, StructureOnlyBB, withExtras = true)

  /** The field `_html` of an element with the attributes `attrs` (see [[dotJsonStructure]]). */
  private def htmlField(attrs: Iterable[String], htmlKeys: Set[String], latin1: Boolean): String =
    keysField("_html", attrs.filter(htmlKeys), latin1)

  /** The names of the fields that only [[dotJsonStructure]] has. */
  private val StructureFields = Set("_html", "_own", "_defaults", "_reach")

  /** The field `_defaults` of the root (see [[dotJsonStructure]]). */
  private def defaultsField(g: RGraph, d: Doc, latin1: Boolean): String =
    val gvidOfSeq = d.subgraphs.iterator.map(s => s.seq -> s.gvid).toMap
    // The child subgraphs of each scope, in their order.
    val childrenOf = d.subgraphs.iterator.map(s => s.seq -> s.subgraphGvids).toMap
    val inner      = d.subgraphs.iterator.flatMap(_.subgraphGvids).toSet
    val topLevel   = d.subgraphs.map(_.gvid).filterNot(inner)
    def before(s: RDefault): (Option[Int], Option[Int]) = s.place match
      case RDefault.Place.Top                    => (Some(0), Some(0))
      case RDefault.Place.After(children, nodes) =>
        (childrenOf.getOrElse(s.scope, topLevel).lift(children), d.nodes.lift(nodes).map(_._2))
    val statements = g.defaults.map { s =>
      val (beforeGroup, beforeNode) = before(s)
      val values = s.attrs.toMap.toVector.filterNot((k, _) => StructureFields(k)).sortBy(_._1)
      val fields =
        Vector(s""""target": "${s.target}"""") ++
          gvidOfSeq.get(s.scope).map(gvid => s""""scope": $gvid""") ++
          beforeGroup.map(gvid => s""""beforeGroup": $gvid""") ++
          beforeNode.map(gvid => s""""beforeNode": $gvid""") ++
          Vector(values.map((k, v) => s""""${esc(k, latin1)}": "${esc(v, latin1)}"""").mkString(""""values": {""", ", ", "}")) ++
          Option.when(s.attrs.htmlKeys.nonEmpty)(htmlField(values.map(_._1), s.attrs.htmlKeys, latin1))
      fields.mkString("{", ", ", "}")
    }
    s""""_defaults": [${statements.mkString(", ")}]"""

  /** The field `_reach` of an element with the default statements `defaults` (see [[dotJsonStructure]]). */
  private def reachField(defaults: Vector[Int]): Option[String] =
    Option.when(defaults.nonEmpty)(s""""_reach": [${defaults.mkString(", ")}]""")

  /** A field with an array of attribute keys. */
  private def keysField(name: String, keys: Iterable[String], latin1: Boolean): String =
    s""""$name": [${keys.map(k => s"\"${esc(k, latin1)}\"").mkString(", ")}]"""

  /** Deliberately degenerate, so a reader that DOES look at `bb` sees an
    * obviously empty box instead of a plausible wrong one. */
  private val StructureOnlyBB = "0 0 0 0"

  private def boundingBox(g: RGraph): String =
    // dot_json `bb` is the **integer** box (space-sep) — gv's `-Tjson`
    // structural dump ROUNDs each GD_bb corner (ROUND macro = round-half-away-
    // from-zero); json0 keeps the exact float. (Earlier floor/ceil only ever
    // matched because no corpus max had a fractional in (0, 0.5) until the
    // polygon shapes — triangle 61.291 → 61, not ceil's 62.)
    // gvLayout (lib/gvc/gvc.c) prints each corner with `%.0f`, not with
    // `%.5g`: the wide graph 471 gives "100112", with no exponent.
    val (lx, ly, ux, uy) =
      if org.jpablo.graphexplorer.graphviz.layout.DrawTransform.rotated(g) then
        org.jpablo.graphexplorer.graphviz.layout.GraphBB.finalBBox(g)
      else { val (a, b, c, dd) = org.jpablo.graphexplorer.graphviz.layout.GraphBB.bbox(g); (a.value, b.value, c.value, dd.value) }
    // translate_drawing: shift the full bb to the origin (a no-op unless a
    // spline overhangs the node/cluster box — see json0).
    val (blx, bly, bux, buy) =
      (gvRound(0.0), gvRound(0.0), gvRound(ux - lx), gvRound(uy - ly))
    Vector(blx, bly, bux, buy).map(cFixed(_, 0)).mkString(" ")

  private def dotJsonWith(g: RGraph, bb: String, withExtras: Boolean): String =
    val d = doc(g)
    val latin1 = org.jpablo.graphexplorer.graphviz.html.Entities.isLatin1(g.rootAttrs.get("charset"))
    def jesc(s: String) = esc(s, latin1)
    // The attributes that the format can give: the structure has fields of its own.
    def written(attrs: Vector[(String, String)]): Vector[(String, String)] =
      if withExtras then attrs.filterNot((k, _) => StructureFields(k)) else attrs
    // The `_html` field of a node, a subgraph or an edge, when it has a key.
    def forms(attrs: Vector[(String, String)], htmlKeys: Set[String]): Option[String] =
      Option.when(withExtras && attrs.exists((k, _) => htmlKeys(k)))(htmlField(attrs.map(_._1), htmlKeys, latin1))
    val sb = new StringBuilder
    sb ++= "{\n"
    sb ++= s"""  "name": "${jesc(d.name)}",\n"""
    sb ++= s"""  "directed": ${d.directed},\n"""
    sb ++= s"""  "strict": ${d.strict},\n"""
    // write_attrs walks the attribute dict in strcmp order, and `bb` is one
    // more key in it: an upper-case key such as `URL` comes before `bb`.
    (written(d.rootAttrs).filterNot(_._1 == "bb") :+ ("bb" -> bb)).sortBy(_._1).foreach { case (k, v) =>
      sb ++= s"""  "${jesc(k)}": "${jesc(v)}",\n""" }
    if withExtras then
      sb ++= s"  ${htmlField(d.rootAttrs.map(_._1), g.rootAttrs.htmlKeys, latin1)},\n"
      sb ++= s"  ${defaultsField(g, d, latin1)},\n"
    sb ++= s"""  "_subgraph_cnt": ${d.sgCnt}""" // comma deferred: gv omits "objects" when empty
    val byId = g.nodes.iterator.map(n => n.id -> n).toMap
    // gv auto-declares node `label` (default \N) always, edge `label` (default
    // "") only when a statement declares it ⇒ every edge then prints `label`
    // too ([[RGraph.edgeAttrKeys]]).
    val edgeLabels = g.edgeAttrKeys.contains("label")
    // objects = subgraph objects (preorder) FIRST, then real nodes (offset gvid)
    def nodeBlock(id: String, gv: Int): String =
      val node  = byId(id)
      val attrs = node.attrs
      val pairs = written(attrPairs(attrs.toMap.updatedWith("label")(v => Some(v.getOrElse("\\N")))))
      val fields = Vector.newBuilder[String]
      fields += s"""      "_gvid": $gv"""
      fields += s"""      "name": "${jesc(id)}""""
      pairs.foreach((k, v) => fields += s"""      "${jesc(k)}": "${jesc(v)}"""")
      forms(pairs, attrs.htmlKeys).foreach(f => fields += s"      $f")
      if withExtras then reachField(node.defaults).foreach(f => fields += s"      $f")
      "    {\n" + fields.result().mkString(",\n") + "\n    }"
    def sgBlock(sg: Doc.SG): String =
      val attrs = written(sgAttrs(g, sg))
      val own   = Option.when(withExtras)(keysField("_own", sg.ownKeys.toVector.sorted, latin1))
      sgBlockJson(sg, attrs, latin1, forms(attrs, sg.htmlKeys) ++ own)
    val objBlocks = d.subgraphs.map(sgBlock) ++ d.nodes.map((id, gv) => nodeBlock(id, gv))
    // gv omits the "objects" array entirely for an empty graph (and an empty
    // objects set implies no edges — edges auto-declare their endpoints).
    if objBlocks.nonEmpty then
      sb ++= ",\n  \"objects\": [\n"
      sb ++= objBlocks.mkString(",\n")
      sb ++= "\n  ]"
    def edgeBlock(e: Doc.E): String =
      val edge = g.edges(e.idx)
      val name = edge.key.filter(_ => withExtras)
      var a = edge.attrs.toMap
      e.tp.foreach(p => a += "tailport" -> p) // ports are just edge attributes
      e.hp.foreach(p => a += "headport" -> p)
      if edgeLabels then a = a.updatedWith("label")(v => Some(v.getOrElse("")))
      val pairs = written(attrPairs(a)) ++ name.map(EdgeList.NameKey -> _.value)
      val fields = Vector.newBuilder[String]
      fields += s"""      "_gvid": ${e.gv}"""
      fields += s"""      "tail": ${e.t}"""
      fields += s"""      "head": ${e.h}"""
      pairs.foreach((k, v) => fields += s"""      "${jesc(k)}": "${jesc(v)}"""")
      val htmlKeys = edge.attrs.htmlKeys ++ name.filter(_.html).map(_ => EdgeList.NameKey)
      forms(pairs, htmlKeys).foreach(f => fields += s"      $f")
      if withExtras then reachField(edge.defaults).foreach(f => fields += s"      $f")
      "    {\n" + fields.result().mkString(",\n") + "\n    }"
    // gv omits the "edges" array entirely when the graph has no edges.
    if d.edges.nonEmpty then
      sb ++= ",\n  \"edges\": [\n"
      sb ++= d.edges.map(edgeBlock).mkString(",\n")
      sb ++= "\n  ]"
    sb ++= "\n}\n"
    sb.toString

  def json0(g: RGraph): String =
    val d = doc(g)
    val latin1 = org.jpablo.graphexplorer.graphviz.html.Entities.isLatin1(g.rootAttrs.get("charset"))
    def jesc(s: String) = esc(s, latin1)
    // map_point (postproc.c): rotate canonical coords into the drawing frame.
    val tf0 = org.jpablo.graphexplorer.graphviz.layout.DrawTransform.of(g)
    val (lx, ly, ux, uy) =
      if org.jpablo.graphexplorer.graphviz.layout.DrawTransform.rotated(g) then org.jpablo.graphexplorer.graphviz.layout.GraphBB.finalBBox(g)
      else { val (a, b, c, dd) = org.jpablo.graphexplorer.graphviz.layout.GraphBB.bbox(g); (a.value, b.value, c.value, dd.value) }
    // translate_drawing (postproc.c): the FULL bb (incl. spline overhang) lands
    // at the origin. A no-op wherever the layout already starts at 0 (every file
    // whose splines stay within the node/cluster box) — non-trivial only when a
    // spline overhangs a cluster (95). Compose into `tf` so every coord shifts.
    val dx = -lx; val dy = -ly
    val tf: (Double, Double) => (Double, Double) = (x, y) => { val (a, b) = tf0(x, y); (a + dx, b + dy) }
    val byId  = g.nodes.iterator.map(n => n.id -> n).toMap
    val xs    = XCoord.xCoords(g)
    val (_, yOf) = Coord.rankY(g)
    val ranks = org.jpablo.graphexplorer.graphviz.layout.Rank.assign(g)
    val spl   = Spline.splinesEx(g)
    val lps   = org.jpablo.graphexplorer.graphviz.layout.XLabels.outputLabelPositions(g)
    val sb = new StringBuilder
    sb ++= "{\n"
    sb ++= s"""  "name": "${jesc(d.name)}",\n"""
    sb ++= s"""  "directed": ${d.directed},\n"""
    sb ++= s"""  "strict": ${d.strict},\n"""
    // root graph attrs + `bb` + the label geometry (lp/lwidth/lheight),
    // merged in strcmp order into the write_attrs stream (do_graph_label).
    val rootKv = scala.collection.mutable.LinkedHashMap.empty[String, String]
    d.rootAttrs.foreach { case (k, v) => rootKv(k) = s""""${jesc(v)}"""" }
    rootKv("bb") = s""""${g5(lx + dx)},${g5(ly + dy)},${g5(ux + dx)},${g5(uy + dy)}""""
    rootLabelText(g).foreach { _ =>
      val lhPt = labelHtPt(g)
      val lwIn = Coord.graphLabelDim(g).fold(0.0)(_._1) / 72.0
      rootKv("lheight") = s""""${f2(lhPt / 72.0)}""""
      // place_root_label (postproc.c:177) reads the bb after translate_drawing:
      // a bottom label sits at LL.y + d.y/2, and LL.y is 0 in that frame.
      rootKv("lp")      = s""""${g5(Coord.graphLabelX(g, lx, ux) + dx)},${g5((if labelTop(g) then uy - Gap - lhPt / 2.0 else ly + Gap + lhPt / 2.0) + dy)}""""
      rootKv("lwidth")  = s""""${f2(lwIn)}""""
    }
    rootKv.toVector.sortBy(_._1).foreach { case (k, v) => sb ++= s"""  "${jesc(k)}": $v,\n""" }
    sb ++= s"""  "_subgraph_cnt": ${d.sgCnt}""" // comma deferred: gv omits "objects" when empty
    val edgeLabels = g.edgeAttrKeys.contains("label") // as in dotJsonWith
    // json0 = dot_json attrs with the layout keys (height/pos/width for nodes,
    // pos for edges) merged into the same alphabetical `write_attrs` stream.
    def nodeBlock(id: String, gv: Int): String =
      val n  = byId(id)
      val sz = NodeSize.nodeSize(n, g)
      val px = xs.get(id).fold(0.0)(_.value)
      val py = yOf(ranks(id)).value
      val a  = n.attrs.toMap.updatedWith("label")(v => Some(v.getOrElse("\\N")))
      val kv = scala.collection.mutable.LinkedHashMap.empty[String, String]
      attrPairs(a).foreach((k, v) => kv(k) = s""""${jesc(v)}"""")
      // output.c:304 writes PS2INCH(ND_lw + ND_rw): a node can keep its
      // self-loop space in ND_rw (Spline.keptSelfRw).
      val keptRw = Spline.keptSelfRw(g).get(id)
      sz.foreach { s =>
        kv("height") = s""""${g5(s.height.value)}""""
        kv("width")  = s""""${g5(keptRw.fold(s.width.value)(Spline.keptWidthIn(s.widthPt.value, _)))}""""
      }
      val (tpx, tpy) = tf(px, py)
      kv("pos") = s""""${g5(tpx)},${g5(tpy)}""""
      // placed external label (addXLabels) — json0-only `xlp`
      org.jpablo.graphexplorer.graphviz.layout.XLabels.place(g).nodes.get(id).foreach { p =>
        val (x, y) = tf(p.cx, p.cy); kv("xlp") = s""""${g5(x)},${g5(y)}""""
      }
      // record nodes emit `rects` — every leaf field box in absolute coords
      // (node centre + node-local box, y-up), space-joined in field order.
      // The FIELD boxes are already in the drawn (final) orientation —
      // recordLayout is flip-aware — so only the node CENTRE goes through
      // the rankdir transform; pushing the local offsets through `tf` too
      // double-rotated them (LR rects came out with llx > urx). Same shape
      // as Svg's record path (transformed centre + local box).
      // output.c:312: ONLY the shape named exactly "record" echoes rects —
      // Mrecord does NOT (psg's Mrecord+html nodes carry no rects attr).
      if n.attrs.get("shape").map(_.toLowerCase).contains("record") then
        NodeSize.recordLayout(n, g).foreach { root =>
          def leaves(f: org.jpablo.graphexplorer.graphviz.layout.RecordLabel.Field): Vector[org.jpablo.graphexplorer.graphviz.layout.RecordLabel.Field] =
            if f.isLeaf then Vector(f) else f.flds.flatMap(leaves)
          val rects = leaves(root).map { f =>
            s"${g5(tpx + f.llx)},${g5(tpy + f.lly)},${g5(tpx + f.urx)},${g5(tpy + f.ury)}"
          }.mkString(" ")
          kv("rects") = s""""$rects""""
        }
      val fields = Vector.newBuilder[String]
      fields += s"""      "_gvid": $gv"""
      fields += s"""      "name": "${jesc(id)}""""
      kv.toVector.sortBy(_._1).foreach((k, v) => fields += s"""      "${jesc(k)}": $v""")
      "    {\n" + fields.result().mkString(",\n") + "\n    }"
    // json0 cluster objects add the layout attrs (bb + label geometry),
    // merged alphabetically into the same write_attrs stream. `lp` comes from
    // place_graph_label, which runs in CANONICAL coordinates (before the
    // rankdir rotation) — so it is computed there and pushed through the same
    // transform as the box, not derived from the already-rotated bb.
    // The key is the `seq` of the subgraph. A name is not sufficient: two
    // subgraphs with different parents can have the same name (595).
    val cluLayoutAttrs: Map[Int, Vector[(String, String)]] =
      val cls = org.jpablo.graphexplorer.graphviz.layout.Cluster.clusters(g)
      if cls.isEmpty then Map.empty
      else
        val cbbs = org.jpablo.graphexplorer.graphviz.layout.Cluster.bbs(g)
        val flip = org.jpablo.graphexplorer.graphviz.layout.Rank.flip(g)
        cls.zipWithIndex.map { (c, i) =>
          // translate_bb: the CANONICAL cluster box maps corner-wise through
          // the rankdir transform (identity+offset for TB).
          val bb   = org.jpablo.graphexplorer.graphviz.layout.Cluster.finalBB(g, cbbs(i), tf)
          val base = Vector("bb" -> s"${g5(bb.llx)},${g5(bb.lly)},${g5(bb.urx)},${g5(bb.ury)}")
          val lbl  =
            if c.hasLabel then
              val (lpx, lpy) = tf.tupled(c.labelLp(cbbs(i), flip))
              Vector(
                "lheight" -> f2(c.lheightPt / 72.0),
                "lp"      -> s"${g5(lpx)},${g5(lpy)}",
                "lwidth"  -> f2(c.lwidthPt / 72.0))
            else Vector.empty
          c.seq -> (base ++ lbl)
        }.toMap
    val objBlocks = d.subgraphs.map { sg =>
      val attrs = (sgAttrs(g, sg) ++ cluLayoutAttrs.getOrElse(sg.seq, Vector.empty)).sortBy(_._1)
      sgBlockJson(sg, attrs, latin1)
    } ++ d.nodes.map((id, gv) => nodeBlock(id, gv))
    // gv omits the "objects" array entirely for an empty graph (see dotJson);
    // the "edges" array is likewise omitted for an edgeless graph.
    if objBlocks.nonEmpty then
      sb ++= ",\n  \"objects\": [\n"
      sb ++= objBlocks.mkString(",\n")
      sb ++= (if d.edges.nonEmpty then "\n  ],\n" else "\n  ]\n")
    else sb ++= "\n"
    def edgeBlock(e: Doc.E): String =
      var a = g.edges(e.idx).attrs.toMap
      e.tp.foreach(p => a += "tailport" -> p)
      e.hp.foreach(p => a += "headport" -> p)
      if edgeLabels then a = a.updatedWith("label")(v => Some(v.getOrElse("")))
      val kv = scala.collection.mutable.LinkedHashMap.empty[String, String]
      attrPairs(a).foreach((k, v) => kv(k) = s""""${jesc(v)}"""")
      // output.c:349 writes the label positions only for an edge with a spline.
      lps.get(e.idx).filter(_ => spl.contains(e.idx)).foreach { p => val (lpx, lpy) = tf(p.x, p.y); kv("lp") = s""""${g5(lpx)},${g5(lpy)}"""" }
      // splines=curved does not set the label of a self-loop or of an
      // adjacent flat edge. output.c:375 still writes ED_label(e)->pos, and
      // map_edge (postproc.c) moved the unset (0,0) with the drawing.
      if !lps.contains(e.idx) && spl.contains(e.idx) && Spline.edgeTypeCurved(g) &&
         g.edges(e.idx).attrs.get("label").exists(_.nonEmpty) then
        val (lpx, lpy) = tf(0.0, 0.0); kv("lp") = s""""${g5(lpx)},${g5(lpy)}""""
      org.jpablo.graphexplorer.graphviz.layout.XLabels.place(g).edges.get(e.idx).foreach { p =>
        val (x, y) = tf(p.cx, p.cy); kv("xlp") = s""""${g5(x)},${g5(y)}""""
      }
      // output.c:385: `head_lp`/`tail_lp` for each edge with an end label.
      // gv writes the pos also for a label that it did not set: (0,0).
      locally {
        import org.jpablo.graphexplorer.graphviz.layout.XLabels
        val xl = XLabels.place(g)
        val ge = g.edges(e.idx)
        def endLp(key: String, head: Boolean, placed: Map[Int, XLabels.Placed]): Unit =
          XLabels.endLabel(ge, head).foreach { _ =>
            val (cx, cy) = placed.get(e.idx).fold((0.0, 0.0))(p => (p.cx, p.cy))
            val (x, y)   = tf(cx, cy)
            kv(key) = s""""${g5(x)},${g5(y)}""""
          }
        if spl.contains(e.idx) then // output.c:349
          endLp("head_lp", true, xl.heads)
          endLp("tail_lp", false, xl.tails)
      }
      spl.get(e.idx).foreach { es0 =>
        def m(p: Spline.XY): (Double, Double) = tf(p.x, p.y)
        // output.c:355 writes the START arrow's attach point before the END
        // one. Only an edge with arrows at BOTH ends can tell the two orders
        // apart, which is why this went unnoticed until `dir=both` reached the
        // corpus.
        // output.c:351: the beziers of ED_spl(e) are separated by ';'.
        kv("pos") = es0.beziers.map { es =>
          val pre = es.sp.map(p => { val (x, y) = m(p); s"s,${g5(x)},${g5(y)} " }).getOrElse("") +
                    es.ep.map(p => { val (x, y) = m(p); s"e,${g5(x)},${g5(y)} " }).getOrElse("")
          val pts = es.pts.map(p => { val (x, y) = m(p); s"${g5(x)},${g5(y)}" }).mkString(" ")
          s"$pre$pts"
        }.mkString("\"", ";", "\"")
      }
      val fields = Vector.newBuilder[String]
      fields += s"""      "_gvid": ${e.gv}"""
      fields += s"""      "tail": ${e.t}"""
      fields += s"""      "head": ${e.h}"""
      kv.toVector.sortBy(_._1).foreach((k, v) => fields += s"""      "${jesc(k)}": $v""")
      "    {\n" + fields.result().mkString(",\n") + "\n    }"
    if d.edges.nonEmpty then
      sb ++= "  \"edges\": [\n"
      sb ++= d.edges.map(edgeBlock).mkString(",\n")
      sb ++= "\n  ]\n"
    sb ++= "}\n"
    sb.toString

end Output
