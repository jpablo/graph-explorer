package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import java.io.File

/** Byte-exact gate for the SHIPPED viewer examples — the diagrams a user
  * actually sees on the library page, read straight from the `.dot` files
  * under `viewer/src/main/resources/examples` (recursive) so the gate can
  * never drift from what the app serves.
  *
  * Scope: only examples the app routes to the Scala port — decided by the
  * SAME shared [[EngineRouting.usesDotEngine]] predicate the viewer ships.
  * Non-`dot` examples (neato/fdp/…) render via viz-js in the app and are
  * identical to the oracle by construction.
  *
  * Goldens come from `node graphviz/oracle/capture-examples.mjs` (pinned
  * viz-js 3.14.0 / Graphviz 13.0.1, engine=dot). A missing golden FAILS the
  * test (run the capture) — never silently skips.
  *
  * Divergent examples live in `deferred` — each is a REAL known gap (unlike
  * the corpus, these are found-in-the-wild inputs) and is guarded
  * fails-when-fixed so the list can't rot. Closing them is the worklist.
  */
class ExamplesByteExactSpec extends FunSuite:

  /** Known divergences (each guarded fails-when-fixed below). Third triage
    * 2026-07-16 (position-recovered rank orderings): every remaining gap is
    * layout-ORDER/X, all sizes byte-correct after the size_html_txt
    * transcription:
    *   [finite-state-machine — CLOSED 2026-07-16: selfRightSpace rw
    *   inflation in the aux solve + bbox; edgecmp routing order; the
    *   UNSHIFTED raw solve frame (round() isn't translation-invariant);
    *   accumulated selfRight loops + self-edge label lp.]
    * (EMPTY — every shipped dot-engine example is byte-exact.)
    * CLOSED 2026-07-16 (same session, in order):
    *   - sbt-project-dependencies — the LAST close: after ranks (class1
    *     multi-edge merge + musl-qsort TB_balance), mincross (merged
    *     chains), smode straight-splits, splines=polyline and the
    *     boundary-inclusive box clip, the final 2-svg-line residual was NOT
    *     an FP floor at all: gv's arrow_gen EPSILON(1e-4)-stabilizes the
    *     arrowhead direction vector (`s = ARROW_LENGTH/(len+EPS)`, ±EPS per
    *     component before scaling) — a real ~1e-4 formula term our Svg
    *     omitted, exposed only where a polygon corner landed on a %.2f
    *     print boundary. Found by ulp-level triangulation: an
    *     -ffp-contract=off + musl-qsort instrumented gv whose install
    *     doubles matched ours BIT-EXACTLY, isolating the divergence to the
    *     render-side arrow math.
    *   - data-structures — three sub-chases: (1) port-aware mincross;
    *     (2) make_edge_pairs working-orientation ports (aux graph
    *     byte-identical — every node position exact); (3) route-time port
    *     resolution (resolvePort/closestSide dyna ports), ported
    *     beginpath/endpath channels in the canonical frame, field-box
    *     (port.bp) clipping, exact adjustregularpath fb/lb parity, and
    *     gv's pathscross-aware maximal_bbox neighbours (crossing chains
    *     are scanned past, widening the channel).
    *   - unsupported/multiple-edges-with-commas — cgraph nodelist grammar
    *     (`nodelist : node | nodelist ',' node`) ported + edge endpoints
    *     declare their node in textual order (appendnode).
    *   - logo — five fixes: constraint=false edges excluded from ranking;
    *     acyclic DFS iterates out-edges in agfstout order; `pad` attr sets
    *     the svg canvas pad; arrowhead=none ⇒ no trim/ep; flat edges clip
    *     in the order-normalized WORKING direction (swap_ends_p tie-break);
    *     penwidth-inflated clip outline + stroke-width/bgcolor/hex-lowercase
    *     in svg.
    *   - html — layout had already converged; the svg HTML renderer was
    *     hardcoding FontSize/Times while the sizing honored the node's
    *     fontsize/fontname — base font now threads through htmlText/htmlTable
    *     (this was the user-reported oversized-tasks rendering). */
  /** layouts/manual-cellular-respiration (added 2026-11-29): with the dot engine the
    * port gives a drawing 18pt wider than gv (bb 4118 vs 4100 in dot_json). The app
    * draws this example in the Manual mode (neato with pinned nodes, viz-js), so the
    * difference does not show in the app. It is a layout-X gap of the port, possibly
    * one of the position gaps of 2026-11-29 (compass ports with an x offset, record
    * field ports, a 2-cycle across a rank).
    *
    * notations/call-graph-graph-explorer (added 2026-12-01): the port gives a drawing
    * 33pt wider than gv (bb 1133 vs 1100 in dot_json). The example has rankdir=LR,
    * nested clusters for packages and owners, and node tooltips. The app draws it
    * with the port, so the difference shows in the app. It is a layout-X gap of the
    * port. */
  private val deferred = Set(
    "layouts/manual-cellular-respiration",
    "notations/call-graph-graph-explorer")

  /** Not gateable: the ORACLE itself fails on these (no golden exists).
    *   - failing/leading-newline: viz-js 3.14.0 crashes with "RuntimeError:
    *     table index is out of bounds" on dot_json/svg (hence the folder
    *     name) — there is nothing to be byte-exact against. */
  private val oracleBroken = Set(
    "failing/leading-newline")

  private lazy val examplesDir: File =
    File(OracleHarness.repoRoot, "viewer/src/main/resources/examples")
  private lazy val goldenDir: File =
    File(OracleHarness.moduleDir, "golden-examples")

  /** All shipped .dot examples, as `relative/path` names without extension. */
  private def exampleNames: Vector[String] =
    def walk(d: File, prefix: String): Vector[String] =
      Option(d.listFiles()).getOrElse(Array.empty[File]).toVector.sortBy(_.getName).flatMap { f =>
        if f.isDirectory then walk(f, s"$prefix${f.getName}/")
        else if f.getName.endsWith(".dot") then Vector(prefix + f.getName.stripSuffix(".dot"))
        else Vector.empty
      }
    walk(examplesDir, "")

  private def source(name: String): String =
    OracleHarness.readFile(File(examplesDir, s"$name.dot"))

  private def golden(name: String, fmt: String): String =
    val f = File(File(goldenDir, name), fmt)
    assert(f.isFile, s"missing golden $name/$fmt — run `node graphviz/oracle/capture-examples.mjs`")
    OracleHarness.readFile(f)

  /** dot-engine examples only — the slice the Scala port must reproduce. */
  private lazy val dotEngineExamples: Vector[String] =
    exampleNames.filterNot(oracleBroken).filter(n => EngineRouting.usesDotEngine(source(n)))

  private def allThreeExact(name: String): Boolean =
    val r = Graphviz.renderFormats(source(name), Seq("dot_json", "json0", "svg"))
    r.status == "success" &&
      Seq("dot_json", "json0", "svg").forall(f => r.output(f) == golden(name, f))

  dotEngineExamples.filterNot(deferred).foreach { name =>
    test(s"example $name: renderFormats byte-exact (dot_json + json0 + svg)"):
      val r = Graphviz.renderFormats(source(name), Seq("dot_json", "json0", "svg"))
      assertEquals(r.status, "success", r.errors.toString)
      assertEquals(r.output("dot_json"), golden(name, "dot_json"), s"$name dot_json")
      assertEquals(r.output("json0"), golden(name, "json0"), s"$name json0")
      assertEquals(r.output("svg"), golden(name, "svg"), s"$name svg")
  }

  // Guard the deferral list: each entry must still differ, so it is removed
  // (and promoted into the gate) the moment it is actually closed.
  deferred.foreach { name =>
    test(s"example $name: still a documented deferral (fails-when-fixed)"):
      assert(!allThreeExact(name), s"example $name is now byte-exact — remove it from `deferred`")
  }

end ExamplesByteExactSpec
