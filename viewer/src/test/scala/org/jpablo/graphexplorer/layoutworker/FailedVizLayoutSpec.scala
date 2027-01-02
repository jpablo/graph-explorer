package org.jpablo.graphexplorer.layoutworker

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.formats.dot.DotText

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.util.{Failure, Success, Try}

/** A layout that viz-js refuses gives the message of Graphviz, on the page and in the layout worker.
  *
  * The result of a failed viz-js render has no `output` (`FailureResult` in the types of viz-js). Before the
  * correction, the page and the worker read `output` first. Thus each failure of an engine other than `dot` showed
  * "undefined is not an object (evaluating 'Object.keys(dict)')", and the message of Graphviz was lost.
  */
class FailedVizLayoutSpec extends FunSuite:

  /** Each text, and a part of the message that Graphviz gives for it. */
  private val refused = List(
    ("an unknown layout", "digraph { layout=nosuchengine; a -> b }", """Layout type: "nosuchengine" not recognized"""),
    ("a syntax error with neato", "digraph { layout=neato; a -> }", "syntax error in line 1")
  )

  private def page: Future[Graphviz] = VizJS.instance().toFuture.map(new Graphviz(_))

  private def worker: Future[VizLayout] = VizStandalone.instance().toFuture.map(VizInstance.layout(_))

  private def assertMessage(result: Try[Any], part: String): Unit =
    result match
      case Failure(error) => assert(error.getMessage.contains(part), s"the message is: ${error.getMessage}")
      case Success(value) => fail(s"no failure: $value")

  for (name, dot, part) <- refused do

    test(s"$name: the read of the text gives the message of Graphviz"):
      page.map(gv => assertMessage(gv.textToSimpleGraph(dot), part))

    test(s"$name: the drawing gives the message of Graphviz"):
      page.map: gv =>
        assertMessage(gv.textToSvg(DotText(dot)), part)
        assertMessage(gv.textToSvgOnly(DotText(dot)), part)

    test(s"$name: the answer of the worker is a failure with the message of Graphviz, and with no output"):
      worker.map: viz =>
        val request = LayoutRequest.of(dot, Seq("svg", "json0"), ImageDim.empty)
        val answer  = LayoutWorkerMain.answer(LayoutProtocol.encodeRequest(5, request), Some(viz))
        LayoutProtocol.decodeResponse(answer).get match
          case (5, Right(LayoutOutputs(status, output, errors))) =>
            assertEquals(status, "failure")
            assertEquals(output, Map.empty[String, String])
            assert(errors.contains(part), s"the message is: $errors")
          case other => fail(s"the answer is: $other")

  test("a layout that viz-js accepts keeps each output, on the page and in the worker"):
    val dot = "digraph { layout=neato; a -> b }"
    for
      gv  <- page
      viz <- worker
    yield
      assert(gv.textToSimpleGraph(dot).isSuccess)
      val out = viz.renderFormats(dot, Seq("svg", "json0"), ImageDim.empty)
      assertEquals(out.status, "success")
      assertEquals(out.output.keySet, Set("svg", "json0"))

  /** The layout of a viz-js instance that gives `result` for each text. */
  private def outputsOf(result: js.Dynamic): LayoutOutputs =
    val renderFormats: js.Function3[js.Any, js.Any, js.Any, js.Dynamic] = (_, _, _) => result
    VizInstance.layout(js.Dynamic.literal(renderFormats = renderFormats)).renderFormats("graph {}", Seq("svg"), ImageDim.empty)

  test("a failure keeps each message"):
    val errors = js.Array(js.Dynamic.literal(message = "one"), js.Dynamic.literal(message = "two"))
    val out    = outputsOf(js.Dynamic.literal(status = "failure", output = js.undefined, errors = errors))
    assertEquals(out, LayoutOutputs("failure", Map.empty, "one; two"))

  test("a success with no output is an error, and not an empty drawing"):
    val error = intercept[IllegalStateException]:
      outputsOf(js.Dynamic.literal(status = "success", output = js.undefined, errors = js.Array[js.Any]()))
    assert(error.getMessage.contains("with no output"), error.getMessage)
