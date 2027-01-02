package org.jpablo.graphexplorer.viewer.components.labelEditor

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.LabelText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** The label dialog previews a label as the canvas draws it.
  *
  * `LabelPreview.previewDot` makes a small DOT graph for one element. The
  * graph has the label of the dialog, and the shape, the style, the colors
  * and the font of the element, also the ones that the element gets from the
  * `node [...]` and `edge [...]` defaults of the diagram. These tests render
  * that DOT with the Graphviz port, as the canvas does.
  *
  * The checks throw AssertionError, not munit's `assert`: through the Scala.js
  * test bridge and the sbt client, a munit FailException arrives with no message.
  */
class LabelPreviewSpec extends FunSuite:

  private def check(condition: Boolean, message: => String): Unit =
    if !condition then throw AssertionError(message)

  private val diagram =
    """digraph G {
      |  node [shape=box, style="rounded,filled", margin="0.18,0.12"];
      |  edge [fontname="Menlo", fontsize=11];
      |  subgraph cluster_steps { label="Steps"; fontname="Georgia"; fontsize=18;
      |    split [fillcolor="#EBF6F3", color="#438173",
      |      label=<<FONT FACE="Menlo" POINT-SIZE="16"><B>Range.split[0, 3]</B></FONT>>];
      |    left;
      |  }
      |  split -> left [label="left: Range[0, 0]"];
      |}""".stripMargin

  private def graphOf(dot: String): ViewerGraph =
    ScalaGraphviz.structureJson(dot) match
      case Right(json) => dotToViewerGraph(read[SimpleGraph](json))
      case Left(err)   => throw AssertionError(s"setup: the fixture does not parse: $err")

  private val graph: ViewerGraph = graphOf(diagram)

  private def arrowId: ArrowId =
    graph.arrows.keys.headOption.getOrElse(throw AssertionError("setup: the fixture has no arrow"))

  private def groupId: GroupId =
    graph.groups.keys.headOption.getOrElse(throw AssertionError("setup: the fixture has no group"))

  /** The SVG of the preview DOT. */
  private def svg(element: ElementId, label: String, in: ViewerGraph = graph): String =
    val dot = LabelPreview.previewDot(in, element, labelText(label))
    val r   = ScalaGraphviz.renderFormats(dot, Seq("svg"))
    check(r.status == "success", s"the preview DOT does not render: ${r.errors}\n$dot")
    r.output("svg")

  private val number = """-?\d+(?:\.\d+)?""".r

  private def attribute(element: String, name: String): Option[String] =
    s"""\\b$name="([^"]*)"""".r.findFirstMatchIn(element).map(_.group(1))

  /** The box (left, top, right, bottom) that the outline of the first node covers with its stroke, and the box of the
    * viewBox. Both are in the coordinates of the viewBox. Graphviz draws the graph in a group with `translate(x y)`,
    * and the outline of a node is a `<path>` (a rounded box) or a `<polygon>`.
    */
  private def outlineAndViewBox(out: String): (List[Double], List[Double]) =
    val viewBox =
      attribute(out, "viewBox").map(number.findAllIn(_).map(_.toDouble).toList) match
        case Some(List(x, y, w, h)) => List(x, y, x + w, y + h)
        case other                  => throw AssertionError(s"the preview SVG has no viewBox ($other):\n$out")
    val (dx, dy) =
      """class="graph" transform="scale\(1 1\) rotate\(0\) translate\((-?[\d.]+) (-?[\d.]+)\)"""".r
        .findFirstMatchIn(out)
        .map(m => (m.group(1).toDouble, m.group(2).toDouble))
        .getOrElse(throw AssertionError(s"the preview SVG has no plain translate on the graph:\n$out"))
    val node = out.indexOf("class=\"node\"")
    check(node >= 0, s"the preview SVG has no node:\n$out")
    val outline = "<(path|polygon)\\b[^>]*>".r
      .findFirstIn(out.substring(node))
      .getOrElse(throw AssertionError(s"the preview node has no outline:\n$out"))
    val points = attribute(outline, "d")
      .orElse(attribute(outline, "points"))
      .map(number.findAllIn(_).map(_.toDouble).toList.grouped(2).collect { case List(x, y) => (x + dx, y + dy) }.toList)
      .getOrElse(Nil)
    check(points.nonEmpty, s"the outline has no points: $outline")
    val half = attribute(outline, "stroke-width").flatMap(_.toDoubleOption).getOrElse(1.0) / 2
    val xs   = points.map(_._1)
    val ys   = points.map(_._2)
    (List(xs.min - half, ys.min - half, xs.max + half, ys.max + half), viewBox)

  /** The `<text>` elements of an SVG. */
  private def texts(svgText: String): List[String] =
    "<text[^>]*>[^<]*</text>".r.findAllIn(svgText).toList

  test("a node label previews with the shape, the style and the colors of the node"):
    val out = svg(NodeId("split"), """<FONT FACE="Menlo" POINT-SIZE="16"><B>NEW</B></FONT>""")
    check(out.contains("#ebf6f3") || out.contains("#EBF6F3"), s"the preview has no fill color of the node:\n$out")
    check(out.contains("#438173"), s"the preview has no border color of the node:\n$out")
    // A rounded box is a path; a plain box would be a polygon.
    check(out.contains("<path"), s"the preview shape is not a rounded box:\n$out")

  test("a node label previews the text of the dialog, not the old label"):
    val t = texts(svg(NodeId("split"), """<FONT FACE="Menlo" POINT-SIZE="16"><B>NEW</B></FONT>"""))
    check(t.exists(_.contains(">NEW<")), s"the preview does not show the new label: $t")
    check(!t.exists(_.contains("Range.split")), s"the preview still shows the old label: $t")
    check(t.exists(_.contains("Menlo,monospace")), s"the preview does not use the font of the label: $t")

  test("the drawing of a node holds the whole border of the node, also a thick border"):
    // The SVG clips its content at the viewBox. A border on the edge of the viewBox lost the outer half of its line.
    for
      style    <- List("rounded,filled", "filled")
      penwidth <- List(1, 5)
    do
      val g = graphOf(
        s"""digraph G { node [shape=box, style="$style", fontname=Menlo, fillcolor=lightblue, penwidth=$penwidth];
           |  e1r_nil [label="nil"]; }""".stripMargin
      )
      val (border, view) = outlineAndViewBox(svg(NodeId("e1r_nil"), "nil", in = g))
      val inside =
        border(0) >= view(0) && border(1) >= view(1) && border(2) <= view(2) && border(3) <= view(3)
      check(
        inside,
        s"style=$style, penwidth=$penwidth: the border (left, top, right, bottom) $border is not inside the viewBox $view"
      )

  test("the drawing of a node holds the whole border, also when the node size is not a whole number of points"):
    // Graphviz rounds the size of the drawing to whole points. A label of four lines makes a node 75.2 points high,
    // and the rounding takes 0.2 points from the bottom side of the drawing.
    val label          = "a\nb\nc\nd"
    val g              = graphOf("""digraph G { node [shape=box, style=filled, fontname=Menlo]; n [label="a\nb\nc\nd"]; }""")
    val (border, view) = outlineAndViewBox(svg(NodeId("n"), label, in = g))
    val inside         = border(0) >= view(0) && border(1) >= view(1) && border(2) <= view(2) && border(3) <= view(3)
    check(inside, s"the border (left, top, right, bottom) $border is not inside the viewBox $view")

  test("a node gets the node defaults of the diagram"):
    // The node `left` has no attributes of its own. Its shape comes from `node [...]`.
    val out = svg(NodeId("left"), "plain text")
    check(out.contains("<path"), s"the preview of a default node is not a rounded box:\n$out")

  test("a plain label keeps its quotes and its line breaks"):
    val t = texts(svg(NodeId("left"), "say \"hi\"\nsecond line"))
    check(t.exists(_.contains("say &quot;hi&quot;")) || t.exists(_.contains("say \"hi\"")), s"the quotes are lost: $t")
    check(t.exists(_.contains("second line")), s"the second line is lost: $t")

  test("an arrow label previews with the font of the arrow, with no box"):
    val out = svg(arrowId, "right: Range[2, 3]")
    val t   = texts(out)
    val label = t.find(_.contains("right: Range[2, 3]"))
    check(label.isDefined, s"the preview does not show the arrow label: $t")
    check(label.exists(_.contains("Menlo,monospace")), s"the arrow label does not use the arrow font: $label")
    check(label.exists(_.contains("font-size=\"11.00\"")), s"the arrow label does not use the arrow font size: $label")
    check(!out.contains("<path") && !out.contains("<polygon fill=\"#"), s"the arrow label preview has a box:\n$out")

  test("a group label previews with the font of the group"):
    val t     = texts(svg(groupId, "All steps"))
    val label = t.find(_.contains("All steps"))
    check(label.isDefined, s"the preview does not show the group label: $t")
    check(label.exists(_.contains("Georgia")), s"the group label does not use the group font: $label")
    check(label.exists(_.contains("font-size=\"18.00\"")), s"the group label does not use the group font size: $label")

  test("\\N and \\G of a record draw the same names as the canvas, also for a name with quotes and with no name"):
    // The preview graph takes its name and the id of its node from the diagram, so its DOT text must stay correct.
    def drawn(out: String): List[String] = texts(out).map(_.replaceAll("<[^>]*>", ""))
    for (name, node) <- List(""" "my \"g\"" """ -> "a \"b\"", """ "" """ -> "r", " " -> "r") do
      val dot = s"""digraph$name{ "${node.replace("\"", "\\\"")}" [shape=record, label="node \\N | graph \\G."] }"""
      val g   = graphOf(dot)
      // The canvas draws the text that the printer writes for the graph.
      val canvas = ScalaGraphviz.renderFormats(ViewerGraph.viewerGraphToText(g, omitInternal = false), Seq("svg"))
      check(canvas.status == "success", s"setup: the canvas does not draw $dot: ${canvas.errors}")
      val expected = drawn(canvas.output("svg"))
      val preview  = drawn(svg(NodeId(node), "node \\N | graph \\G.", in = g))
      check(expected.length == 2 && preview == expected, s"the preview of $dot draws $preview, not $expected")

  test("\\N and \\G of an arrow, a group and the title draw the same texts as the canvas"):
    // `clusterB` and `cluster_B` give one group id, so the name of the group is not its id. An entity can make an escape.
    def dot(label: String) =
      s"""digraph Gr { label=$label; subgraph clusterB { label=$label; a } subgraph cluster_B { label=$label; b } a -> b [label=$label] }"""
    def drawn(out: String): List[String] = texts(out).map(_.replaceAll("<[^>]*>", "")).filter(_.contains("|"))
    val text = """\G|\N|\\N|&#92;N"""
    for (label, shown) <- List(s"\"$text\"" -> text, s"<<B>$text</B>>" -> s"<B>$text</B>") do
      val g      = graphOf(dot(label))
      val canvas = ScalaGraphviz.renderFormats(ViewerGraph.viewerGraphToText(g, omitInternal = false), Seq("svg"))
      check(canvas.status == "success", s"setup: the canvas does not draw the diagram: ${canvas.errors}")
      // A group that is not in the graph is for the title, as in the Edit Title dialog.
      val elements = g.groups.keys.toList ++ g.arrows.keys ++ List(NewLabelIds.group(g))
      val preview  = elements.flatMap(id => drawn(svg(id, shown, in = g)))
      val expected = drawn(canvas.output("svg"))
      check(expected.length == 4 && preview.sorted == expected.sorted, s"the preview draws $preview, not $expected")

  test("an external label of a record node is plain text"):
    val g   = graphOf("""digraph G { r [shape=record, label="a"] }""")
    val dot = LabelPreview.previewDot(g, NodeId("r"), LabelText("a\\<b | c", html = false), asText = true)
    check(dot.contains("""label="a\<b | c""""), s"the external label does not have the escapes of plain text:\n$dot")
    val out = ScalaGraphviz.renderFormats(dot, Seq("svg"))
    check(out.status == "success", s"the preview DOT does not render: ${out.errors}\n$dot")
    check(texts(out.output("svg")).exists(_.contains("a&lt;b | c")), s"the preview draws ${texts(out.output("svg"))}")
