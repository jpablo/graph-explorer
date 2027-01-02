package org.jpablo.graphexplorer.layoutworker

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.viewer.backends.graphviz.{BundledExampleSources, DotPrinter}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.BgColor
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.AttrStatus
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The layout worker gives one drawing for one text: the layouts before it have no effect.
  *
  * `fdp` and `sfdp` read state that an earlier layout leaves in the memory of a viz-js instance:
  *   - `fdp` compares the addresses of two nodes (`if (hd > tl)` in `lib/fdpgen/layout.c`), and the memory of an
  *     instance is different after each layout.
  *   - `sfdp` calls `rand()` before it sets the seed (`gv_permutation` in `lib/sfdpgen/Multilevel.c`).
  *
  * Before the correction, the worker used one instance for all the layouts. Thus an edit of the background of an `fdp`
  * diagram moved all its nodes.
  *
  * The checks throw AssertionError: see `LayoutExamplesSpec`.
  */
class RepeatedLayoutSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  override def munitTimeout = scala.concurrent.duration.Duration(60, "s")

  private def check(condition: Boolean, message: => String): Unit =
    if !condition then throw AssertionError(message)

  private def example(name: String): String =
    BundledExampleSources.byPath.collectFirst { case (path, text) if path.endsWith(s"/$name.dot") => text }
      .getOrElse(throw AssertionError(s"no example $name"))

  private val services = example("force-directed-placement-services-by-team")
  private val packages = example("multilevel-force-directed-placement-npm-dependencies")

  /** A layout worker on the page of the test. It runs the program of the worker, with a scope of its own. */
  private final class TestWorker(load: () => js.Promise[js.Dynamic] = () => VizStandalone.instance()):
    private var nextId  = 0
    private val answers = scala.collection.mutable.Map.empty[Int, Promise[LayoutOutputs]]
    private val post: js.Function1[js.Any, Unit] = message =>
      val (id, result) = LayoutProtocol.decodeResponse(message).get
      answers(id).complete(result.left.map(AssertionError(_)).toTry)
    private val scope = js.Dynamic.literal(postMessage = post)
    LayoutWorkerMain.serve(scope, load)

    def layout(dot: String): Future[LayoutOutputs] =
      nextId += 1
      val answer = Promise[LayoutOutputs]()
      answers(nextId) = answer
      scope.onmessage(js.Dynamic.literal(data = LayoutProtocol.encodeRequest(nextId, LayoutRequest.of(dot, Seq("json0", "svg"), ImageDim.empty))))
      answer.future

    /** The layouts of `texts`, one after the other, as the page asks for them. */
    def layouts(texts: String*): Future[Vector[LayoutOutputs]] =
      texts.foldLeft(Future.successful(Vector.empty[LayoutOutputs])): (done, text) =>
        done.flatMap(outputs => layout(text).map(outputs :+ _))

  /** The place of each node and the path of each arrow, by the id of its element. */
  private def places(out: LayoutOutputs): Map[String, String] =
    check(out.status == "success", s"the layout failed: ${out.errors}")
    val json     = js.JSON.parse(out.output("json0"))
    val elements = Seq(json.objects, json.edges).flatMap(_.asInstanceOf[js.Array[js.Dictionary[js.Any]]].toSeq)
    val found    = elements.flatMap(e => e.get("pos").map(pos => e.get("id").orElse(e.get("name")).getOrElse(e("_gvid")).toString -> pos.toString))
    check(found.nonEmpty, "the layout has no places")
    found.toMap

  private def checkSamePlaces(name: String, first: LayoutOutputs, second: LayoutOutputs): Unit =
    val (a, b) = (places(first), places(second))
    val moved  = (a.keySet ++ b.keySet).filter(id => a.get(id) != b.get(id))
    check(moved.isEmpty, s"$name: ${moved.size} of ${a.size} elements moved, for example ${moved.toSeq.sorted.take(3).mkString(", ")}")

  /** The text that the app gives to Graphviz for `graph`. */
  private def layoutText(graph: ViewerGraph): String =
    DotPrinter.graphToText(graph.toVisibleGraph(), omitInternal = false)

  test("an edit of the background of an fdp diagram keeps the place of each node and of each arrow"):
    withGraphvizAsync: graphviz =>
      val state = ViewerState(ViewTarget.diagram("local"), graphviz, initialSource = Some(services))
      for
        _ <- Waits.settle(state.loadStatus.now() == DiagramLoadStatus.Ready)
        before = layoutText(state.fullGraphNow())
        _      = state.diagramAttributesUpdates.update(_ + (BgColor.attrId -> AttrStatus.Single(AttrValue("#ffeeee"))))
        after  = layoutText(state.fullGraphNow())
        drawn <- TestWorker().layouts(before, after)
      yield
        // The edit changes only the background in the text for Graphviz: the order of the statements stays.
        val added = after.linesIterator.toVector.diff(before.linesIterator.toVector).map(_.trim.stripSuffix(","))
        check(
          added.contains("""bgcolor="#ffeeee"""") && after.linesIterator.filterNot(_.contains("bgcolor")).map(_.trim.stripSuffix(",")).toVector
            == before.linesIterator.map(_.trim.stripSuffix(",")).toVector,
          s"the edit changes more than the background: $added"
        )
        checkSamePlaces("fdp, before and after the edit", drawn(0), drawn(1))

  for (engine, text) <- List("fdp" -> services, "sfdp" -> packages) do
    test(s"$engine gives the same drawing for the same text, also after the layout of a different diagram"):
      TestWorker()
        .layouts(text, text, services, packages, text)
        .map: drawn =>
          checkSamePlaces(s"$engine, the second layout", drawn(0), drawn(1))
          checkSamePlaces(s"$engine, after other diagrams", drawn(0), drawn(4))
