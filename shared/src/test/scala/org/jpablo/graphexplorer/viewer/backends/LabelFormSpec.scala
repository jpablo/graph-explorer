package org.jpablo.graphexplorer.viewer.backends

import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.NodeId
import upickle.default.read

/** The form of a DOT label (`"..."` or `<...>`) stays the same from the reader to the printer.
  *
  * The form is a fact of the source. The content cannot give it: `"Map<b> k"` is a string with a tag name, and `<hello>`
  * is an HTML-like label with no tag. Graphviz refuses `label=<Map<b> k>`, and it reads `\N` and the entities of the two
  * forms with different rules. See also `RecordPortTagLabelSpec`.
  */
class LabelFormSpec extends FunSuite:

  private def graphOf(dot: String)(using Location): ViewerGraph =
    toViewerGraph(read[SimpleGraph](ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)))

  /** The text of the file and the text of the layout. */
  private def texts(graph: ViewerGraph): List[(String, String)] =
    List(
      "file"   -> ViewerGraph.viewerGraphToText(graph, omitInternal = true),
      "layout" -> ViewerGraph.viewerGraphToText(graph, omitInternal = false)
    )

  private def writes(graph: ViewerGraph, expected: String)(using Location): Unit =
    texts(graph).foreach: (what, text) =>
      assert(text.contains(expected), s"$what: the text does not have $expected\n$text")

  // A string with a tag name in it, and an HTML-like label with no tag. The content check is wrong for each of them.
  private val values = List("a string with a tag name" -> "\"Map<b> k\"", "an HTML-like label with no tag" -> "<hello>")

  for (what, value) <- values do
    test(s"$what keeps its form on a node"):
      writes(graphOf(s"digraph G { a [shape=box, label=$value] }"), s"label=$value")

    test(s"$what keeps its form in the `node` statement"):
      writes(graphOf(s"digraph G { node [label=$value]; a; b }"), s"label=$value")

    test(s"$what keeps its form in an xlabel"):
      writes(graphOf(s"digraph G { a [xlabel=$value] }"), s"xlabel=$value")

    for key <- List("label", "xlabel", "headlabel", "taillabel") do
      test(s"$what keeps its form in the $key of an arrow"):
        writes(graphOf(s"digraph G { a -> b [$key=$value] }"), s"$key=$value")

    test(s"$what keeps its form in the label of a cluster"):
      writes(graphOf(s"digraph G { subgraph cluster_c { label=$value; a } }"), s"label=$value")

    test(s"$what keeps its form in the label of the diagram"):
      writes(graphOf(s"digraph G { label=$value; a }"), s"label=$value")

  test("a string with a line break tag stays a string, and Graphviz draws the tag as text"):
    writes(graphOf("""digraph G { a [label="a<br/>b"] }"""), """label="a<br/>b"""")

  test("an HTML-like label with \\N stays in the HTML form"):
    writes(graphOf("""digraph G { a [label=<\N of \G>] }"""), """label=<\N of \G>""")

  test("the label of a cluster with the text of the outer cluster keeps its own form"):
    val text = ViewerGraph.viewerGraphToText(
      graphOf("""digraph G { subgraph cluster_o { label="<b>x</b>"; a; subgraph cluster_i { label=<<b>x</b>>; b } } }"""),
      omitInternal = true
    )
    assert(text.contains("label=\"<b>x</b>\""), s"the outer cluster lost its string:\n$text")
    assert(text.contains("label=<<b>x</b>>"), s"the inner cluster lost its HTML form:\n$text")

  test("a value with markup of a key that is not a label key stays a string"):
    writes(graphOf("""digraph G { a [tooltip="<b>x</b>"] }"""), """tooltip="<b>x</b>"""")

  // ---- the operations on a record write record syntax, thus a string ---------------------------

  test("Transpose keeps the string of a record with the port <b>"):
    val graph = graphOf("""digraph G { r [shape=record, label="<a> x | <b> y"]; s -> r:b }""").transposeRecord(NodeId("r"))
    texts(graph).foreach: (what, text) =>
      assert(!text.contains("label=<"), s"$what: the record label is in the HTML form:\n$text")
      assert(text.contains("<b> y"), s"$what: the record lost its port:\n$text")

  test("Split Record gives each node its text as a string"):
    val graph = graphOf("""digraph G { r [shape=record, label="Map\<b\> | y"] }""").splitRecordNode(NodeId("r"))
    writes(graph, """label="Map<b>"""")
