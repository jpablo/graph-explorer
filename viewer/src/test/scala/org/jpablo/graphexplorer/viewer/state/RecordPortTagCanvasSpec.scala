package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

/** The canvas draws a record with a port that has the name of an HTML tag as Graphviz draws the source.
  *
  * Found on 2026-12-30. The canvas draws the text of the DOT printer, and not the source. The printer wrote
  * `label="<a> x | <b> y"` as `label=<<a> x | <b> y>`, thus the canvas was wrong with no edit.
  */
class RecordPortTagCanvasSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "RecordPortTagCanvasSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** The texts of a drawing, in order. */
  private def texts(svg: dom.svg.SVG): Vector[String] =
    svg.querySelectorAll("text").toSeq.map(_.textContent.trim).toVector.sorted

  // The app reads the text of `dot` with its own engine. It reads the text of each other engine with viz-js, which does
  // not give the form of a label.
  for
    engine <- List("dot", "neato")
    port   <- List("b", "i")
  do
    test(s"the canvas draws a record with the port <$port> as Graphviz draws the source, with the engine $engine"):
      val dot   = s"""digraph G { layout=$engine; r [shape=record, label="<a> x | <$port> y"]; s -> r:$port }"""
      val owner = ManualOwner()
      TestHelpers.sharedGraphviz
        .flatMap: graphviz =>
          val state = ViewerState(ViewTarget.diagram("record-port-tag-canvas"), graphviz, initialSource = Some(dot))(using owner)
          var shown = Option.empty[Vector[String]]
          state.svgWithPositions.foreach(d => shown = d.map(p => texts(p.svg.ref)))(using state.owner)
          val expected = graphviz.textToSvgOnly(DotText(dot)).toOption.map(texts)
          check(expected.contains(Vector("s", "x", "y")), s"precondition: Graphviz draws $expected")
          // Before the load, the canvas has an empty drawing. The node `s` shows that the drawing is of this diagram.
          Waits
            .settle(shown.exists(_.contains("s")), timeoutMs = 10000)
            .map: _ =>
              check(shown.exists(_.contains("s")), s"precondition: the canvas did not draw the diagram: $shown")
              check(shown == expected, s"the canvas draws $shown, and Graphviz draws $expected")
        .transform(outcome => { owner.killSubscriptions(); outcome })

end RecordPortTagCanvasSpec
