package org.jpablo.graphexplorer.viewer.components.attributes.previews

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.scalajs.dom

/** The previews of the shapes `plain`, `plaintext` and `underline` show the text "abc" in the text color of their
  * place, with no box behind it.
  *
  * These previews drew a light grey box (`fill:lightgrey`) behind black text (the default fill of svg text), in each
  * theme. Graphviz draws no box for these shapes. In the dark theme the box was a light patch in a dark menu (found on
  * 2026-12-01). The other previews draw their lines in `currentColor`.
  *
  * The unit tests run without the CSS of the app, so the preview must give these colors without it.
  */
class TextShapePreviewSpec extends FunSuite:

  private val light = "rgb(220, 221, 222)"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[TextShapePreviewSpec] $clue")

  private val textShapes = Seq(Shape.plain, Shape.plaintext, Shape.underline)

  private def withPreview(shape: Shape)(body: dom.Element => Unit): Unit =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.color = light
    dom.document.body.appendChild(box)
    val root = render(box, div(ShapePreview(shape).map(_()).getOrElse(emptyNode)))
    try body(box)
    finally
      root.unmount()
      box.remove()

  test("the text of each text shape preview has the text color of its container"):
    textShapes.foreach: shape =>
      withPreview(shape): box =>
        val text = box.querySelector("text")
        check(text != null, s"$shape: the preview has no text")
        val fill = dom.window.getComputedStyle(text).getPropertyValue("fill")
        check(fill == light, s"$shape: the text has the fill $fill, not the text color $light")

  test("no text shape preview fills a box behind its text"):
    textShapes.foreach: shape =>
      withPreview(shape): box =>
        box.querySelectorAll("polygon, rect, path, ellipse").toSeq.foreach: el =>
          val fill = dom.window.getComputedStyle(el).getPropertyValue("fill")
          check(fill == "none", s"$shape: a ${el.tagName} of the preview has the fill $fill")
