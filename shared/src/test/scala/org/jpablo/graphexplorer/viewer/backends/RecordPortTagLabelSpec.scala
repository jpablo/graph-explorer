package org.jpablo.graphexplorer.viewer.backends

import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import upickle.default.read

/** A record label with a port that has the name of an HTML tag (`<b>`, `<i>`) is a string, not an HTML-like label.
  *
  * Found on 2026-12-30: the printer decided by the content of the label only. It wrote `label="<a> x | <b> y"` as
  * `label=<<a> x | <b> y>`. The ports then became text or tags, and an arrow to `r:b` lost its port.
  *
  * Each test reads a DOT text and writes it again. The form of the label (`"..."` or `<...>`) must stay.
  */
class RecordPortTagLabelSpec extends FunSuite:

  private def graphOf(dot: String)(using Location): ViewerGraph =
    toViewerGraph(read[SimpleGraph](ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)))

  /** The text of the file and the text of the layout. */
  private def texts(dot: String)(using Location): List[(String, String)] =
    val graph = graphOf(dot)
    List(
      "file"   -> ViewerGraph.viewerGraphToText(graph, omitInternal = true),
      "layout" -> ViewerGraph.viewerGraphToText(graph, omitInternal = false)
    )

  private def writes(dot: String, expected: String)(using Location): Unit =
    texts(dot).foreach: (what, text) =>
      assert(text.contains(expected), s"$what: the text does not have $expected\n$text")

  for port <- List("b", "i", "B", "br", "hr", "table", "td", "tr", "font") do
    test(s"a record label with the port <$port> stays a string"):
      writes(s"""digraph G { r [shape=record, label="<a> x | <$port> y"] }""", s"""label="<a> x | <$port> y"""")

  test("a record label with an escaped closing tag stays a string"):
    writes("""digraph G { r [shape=record, label="\<b\>x\</b\>"] }""", """label="\<b\>x\</b\>"""")

  test("a record whose shape comes from the `node` statement keeps its string label"):
    writes("""digraph G { node [shape=Mrecord]; r [label="<b> x | <i> y"] }""", """label="<b> x | <i> y"""")

  test("the ports of the written record are the ports of the source"):
    texts("""digraph G { r [shape=record, label="<a> x | <b> y"]; s -> r:b }""").foreach: (what, text) =>
      val svg = ScalaGraphviz.renderFormats(text, Seq("svg")).output.getOrElse("svg", fail(s"$what: no drawing of\n$text"))
      val drawn = "<text[^>]*>([^<]*)</text>".r.findAllMatchIn(svg).map(_.group(1).trim).toList
      assertEquals(drawn.sorted, List("s", "x", "y"), s"$what: the drawing shows other texts:\n$text")

  // ---- an HTML-like label stays an HTML-like label ---------------------------------------------

  test("an HTML-like label of a node that is not a record stays in the HTML form"):
    writes("""digraph G { a [shape=box, label=<<b>x</b>>] }""", "label=<<b>x</b>>")

  // Graphviz splits the markup at `|`, and each field is an HTML-like label. A `<b>` in it is a tag and not a port.
  test("an HTML-like label of a record stays in the HTML form"):
    writes("""digraph G { r [shape=record, label=<<b>x</b> | <i>y</i>>] }""", "label=<<b>x</b> | <i>y</i>>")
