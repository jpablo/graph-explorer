package org.jpablo.graphexplorer.graphviz

import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RGraph}
import org.jpablo.graphexplorer.graphviz.output.{Output, Svg}

import java.io.File
import scala.io.Source

/** JVM-only test infrastructure for differential testing against the pinned
  * `@viz-js/viz` oracle (Graphviz 13.0.1). Locates the corpus/golden trees and
  * provides tolerance-aware numeric comparison for later layout milestones.
  *
  * Goldens are produced by `node graphviz/oracle/capture.mjs` (PORT.md §2.1).
  */
object OracleHarness:

  /** Repo root = nearest ancestor of cwd containing `build.sbt`. Robust to
    * whichever sub-project's baseDirectory sbt uses as the working dir.
    */
  lazy val repoRoot: File =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))

  lazy val moduleDir: File = File(repoRoot, "graphviz")
  lazy val corpusDir: File = File(moduleDir, "corpus")
  lazy val goldenDir: File = File(moduleDir, "golden")

  def readFile(f: File): String =
    val s = Source.fromFile(f, "UTF-8"); try s.mkString
    finally s.close()

  /** All corpus base names (e.g. `01-minimal`), sorted. */
  def corpusNames: List[String] =
    Option(corpusDir.listFiles())
      .getOrElse(Array.empty[File])
      .filter(_.getName.endsWith(".dot"))
      .map(_.getName.stripSuffix(".dot"))
      .toList
      .sorted

  def corpusSource(name: String): String = readFile(File(corpusDir, s"$name.dot"))

  /** Parse + resolve a corpus file — the pipeline entry every spec needs —
    * with the image sidecar applied when one exists (a no-op otherwise). */
  def corpusGraph(name: String): RGraph =
    AttrResolver.resolve(DotParser.parse(corpusSource(name)).toOption.get)
      .copy(images = corpusImages(name))

  /** Whether a corpus file has an `<name>.images.json` size sidecar. */
  def hasImages(name: String): Boolean = File(corpusDir, s"$name.images.json").isFile

  /** Corpus files excluded from the byte-exact gates. The single home of the
    * deferral list — CorpusByteExactSpec (which also guards each entry with a
    * fails-when-fixed test) and DifferentialSpec both read it.
    *   - 03-subgraph-cluster: its goldens are gv's own DEFAULT-mode cluster
    *     corruption; we lay it out correctly under `newrank` semantics and
    *     gate byte-exact vs the 03b goldens in ClusterSpec instead.
    *   - 191-scala-type-graph: CLOSED 2026-07-27, byte-exact in all three
    *     formats. It arrived diverging in four subsystems and closed one at a
    *     time: cluster labels (own font, labeljust, place_flip_graph_label),
    *     ranking (decompose seed order), mincross (six fixes — every rank's
    *     within-rank order now matches gv), and x-coords, which turned out to
    *     be a SINGLE missing subsystem wearing four disguises: `flat_node`.
    *     A labelled NON-adjacent flat edge gets a virtual node for its label in
    *     the rank above, and we had none. That cost the widest rank 108pt (the
    *     vnodes themselves), 18 slack pairs (their out-edges), a
    *     keepout_othernodes edge (their NULL ND_clust), and — the one that
    *     actually pinned the layout — 18 make_LR_constraints edges holding each
    *     flat edge's endpoints apart AROUND its label. Then the splines:
    *     make_flat_labeled_edge with port-aware flat ends (beginpath/endpath's
    *     FLATEDGE branch), and `selfTop` for the one self-loop whose head port
    *     spans the node (side LEFT|RIGHT ⇒ gv's "handle L-R specially").
    *     Gated by the corpus sweep itself plus EdgeLabel2Spec's placement test.
    *   - 192-rank-gap-callgraph: CLOSED 2026-07-28, byte-exact in all three
    *     formats. See [[MergePassSpec]] / [[PenwidthOutlineSpec]] /
    *     [[PortSideSpec]] for what it cost. It arrived CRASHING the layout
    *     outright (`key not found: 1`) and closed in five steps: the crash
    *     (`scan_and_normalize` minimises over NORMAL nodes only, so a slack node
    *     lands at a negative rank instead of dragging the graph down), two
    *     merged-multi-edge widths/weights, then the per-PASS merge accounting,
    *     the penwidth outline, and the dyna-port side.
    */
  lazy val deferredCorpus: Set[String] = Set("03-subgraph-cluster") ++ newrankTwins.keySet

  /** The 03 cases: a verbatim corpus file whose own goldens are gv's
    * default-mode corruption, and the `newrank` twin that is its oracle.
    * Each twin is the verbatim file plus `newrank = true;` on its second
    * line. [[ClusterSpec]] gates each verbatim file against its twin, and
    * [[CorpusByteExactSpec]] gates each twin against its own goldens.
    *   - 261–267 (2026-11-09, PORT.md §0 item 7): a rank set with a member
    *     inside a cluster that does not hold the set. gv's dot1 then drops
    *     the set, evicts the member from its cluster, drops the cluster, or
    *     gives the 0×0 drawing of 03.
    *   - 527, 529 (2027-01-01): a node is in a min set and in a max set. gv's
    *     dot1 then gets a cycle that it cannot rank ("trouble in init_rank"),
    *     and the ranks of its drawing are wrong. Both gv's newrank and the
    *     port put all the nodes on one rank.
    */
  val newrankTwins: Map[String, String] = Map(
    "261-rank-same-root-over-one-cluster"    -> "261b-rank-same-root-over-one-cluster-newrank",
    "262-rank-same-crosses-nested-cluster"   -> "262b-rank-same-crosses-nested-cluster-newrank",
    "263-rank-same-before-nested-cluster"    -> "263b-rank-same-before-nested-cluster-newrank",
    "264-rank-same-root-into-nested-cluster" -> "264b-rank-same-root-into-nested-cluster-newrank",
    "265-rank-same-holds-cluster"            -> "265b-rank-same-holds-cluster-newrank",
    "266-rank-same-subgraph-into-cluster"    -> "266b-rank-same-subgraph-into-cluster-newrank",
    "267-rank-inherited-from-cluster"        -> "267b-rank-inherited-from-cluster-newrank",
    "527-rank-min-max-meet"                  -> "527b-rank-min-max-meet-newrank",
    "529-rank-min-max-meet-across-clusters"  -> "529b-rank-min-max-meet-across-clusters-newrank"
  )

  /** Image-dimension sidecar for a corpus file (`<name>.images.json`), mirroring
    * the `images` option passed to viz-js at capture time. Returns natural sizes
    * (points) keyed by `src`. A `px` value is converted to points (× 72/96);
    * `pt`/bare stay as-is. Empty when there is no sidecar. */
  def corpusImages(name: String): Map[String, org.jpablo.graphexplorer.graphviz.html.ImageDim] =
    import org.jpablo.graphexplorer.graphviz.html.ImageDim
    val f = File(corpusDir, s"$name.images.json")
    if !f.isFile then Map.empty
    else
      def toPt(v: String): Double =
        val num = v.replaceAll("[a-zA-Z]+\\s*$", "").trim.toDouble
        if v.trim.toLowerCase.endsWith("px") then num * ImageDim.Scale else num
      ujson.read(readFile(f)).arr.iterator.map { o =>
        o("name").str -> ImageDim(toPt(o("width").str), toPt(o("height").str))
      }.toMap

  /** A captured oracle output, e.g. `golden("01-minimal", "plain")`. */
  def golden(name: String, format: String): String =
    readFile(File(File(goldenDir, name), format))

  def metaJson: String = readFile(File(goldenDir, "_meta.json"))

  /** The Graphviz version the goldens were captured from. */
  def goldenGraphvizVersion: Option[String] =
    ujson.read(metaJson).obj.get("graphvizVersion").map(_.str)

  // ── Tolerance helpers (used from M2 onward to diff layout coordinates) ──────
  final case class Tol(abs: Double = 2.0, rel: Double = 0.02)

  def close(a: Double, b: Double, t: Tol = Tol()): Boolean =
    val diff = math.abs(a - b)
    diff <= t.abs || diff <= t.rel * math.max(math.abs(a), math.abs(b))

  // ── `plain`-golden parsing (shared by CoordSpec / XCoordSpec / …) ──────────

  /** Strip the quotes Graphviz `plain` puts around names with special chars. */
  def unquote(s: String): String =
    if s.startsWith("\"") && s.endsWith("\"") then
      s.substring(1, s.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
    else s

  // plain: `node <name> <x> <y> <w> <h> ...` (name quoted if it has spaces)
  private val PlainNode =
    """(?m)^node ("(?:[^"\\]|\\.)*"|\S+) (\S+) (\S+) """.r

  /** Node lines of a `plain` golden: name → (x, y) in inches. */
  def plainNodePositions(name: String): Map[String, (Double, Double)] =
    PlainNode
      .findAllMatchIn(golden(name, "plain"))
      .map(m => unquote(m.group(1)) -> (m.group(2).toDouble, m.group(3).toDouble))
      .toMap

  /** Symmetric Hausdorff distance between two point sets (spline-shape
    * comparison; shared by SvgSpec / OutputSpec). */
  def hausdorff(a: Vector[(Double, Double)], b: Vector[(Double, Double)]): Double =
    def dir(p: Vector[(Double, Double)], q: Vector[(Double, Double)]) =
      p.iterator.map(x => q.iterator.map(y => math.hypot(x._1 - y._1, x._2 - y._2)).min).max
    math.max(dir(a, b), dir(b, a))

  /** Assert the writers reproduce this corpus file's goldens byte-for-byte —
    * the per-file triple the feature specs re-encoded ~9 times over. */
  def assertGoldenExact(name: String, g: RGraph,
                        formats: Seq[String] = Seq("dot_json", "json0", "svg")): Unit =
    formats.foreach { fmt =>
      val ours = fmt match
        case "dot_json" => Output.dotJson(g)
        case "json0"    => Output.json0(g)
        case "svg"      => Svg.svg(g)
        case other      => sys.error(s"unknown format $other")
      munit.Assertions.assertEquals(ours, golden(name, fmt), s"$name $fmt")
    }

end OracleHarness
