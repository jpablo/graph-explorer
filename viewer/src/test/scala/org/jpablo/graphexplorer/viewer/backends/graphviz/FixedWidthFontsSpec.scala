package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.layoutworker.FixedWidthFonts
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global

/** viz-js measures a font that it does not know as Times, so the text of a call graph (Menlo) went out of its nodes in
  * a free layout.
  */
class FixedWidthFontsSpec extends FunSuite with TestHelpers:

  private def node(font: String) =
    s"""digraph { layout=neato; a [fontname=$font shape=box label=<<B>optionAppliesWhenOn</B>>]; }"""

  test("viz-js gives a node with a fixed-width font the width of Courier, and the SVG keeps the name of the font"):
    withGraphviz: graphviz =>
      def drawn(font: String) = graphviz.textToSvg(DotText(node(font))).get
      def width(font: String) = drawn(font).nodeSizes.values.map(_._1).max
      val courier             = width("Courier")
      for (font, name) <- Seq("Menlo" -> "Menlo", "\"Menlo\"" -> "Menlo", "Monaco" -> "Monaco", "\"SF Mono\"" -> "SF Mono") do
        assertEqualsDouble(width(font), courier, 0.001, font)
        val text = drawn(font).svg.ref.querySelector("g.node text")
        assertEquals(text.getAttribute("font-family"), s"$name,monospace", font)
      assert(width("Times") < courier * 0.95, s"the test proves nothing: Times has the width ${width("Times")}, and Courier $courier")

  test("the way through viz-js gives back the same names, and it does not change other text"):
    val dot =
      """a [fontname="Menlo" label=<<FONT FACE='SF Mono'>Menlo</FONT>>]; b [fontname=Monaco, labelfontname = "Menlo"]; c [fontname="Menlo Bold"]; d [fontname="menlo"]"""
    val toViz = FixedWidthFonts.toViz(dot)
    assertEquals(FixedWidthFonts.fromViz(toViz), dot)
    assert(toViz.contains(">Menlo</FONT>") && toViz.contains("Menlo Bold") && toViz.contains("\"menlo\""), toViz)
    assertEquals("Menlo\"|SF Mono'|Monaco".r.findAllIn(toViz).toList, Nil)
