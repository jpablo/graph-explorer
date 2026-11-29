package org.jpablo.graphexplorer.viewer.backends.mermaid

import com.raquo.airstream.state.Var
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{ArrowHead, FillColor, Shape}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeId, ElementId, ElementIds, NodeId}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.util.{Failure, Success}

/** A canvas edit of a Mermaid flowchart must not lose a node shape or a link type.
  *
  * After a canvas edit, the app reads the flowchart with real Mermaid (`MermaidExtractor.textToGraph`) and prints all
  * of it again (`MermaidPrinter.graphToText`). The oracle is real Mermaid: it must read the printed text to the same
  * facts as the original text. The facts are the shape of each node, and the type, stroke and length of each link.
  *
  * Before the fix, these were lost with no warning (ADR 0005, "Defects found by the study", 1): the shapes `[/ /]`,
  * `[\ \]`, `[/ \]`, `[\ /]` and `> ]` came back as boxes; each v11 `@{ shape: … }` shape was lost; the invisible link
  * `~~~`, the ends `--o` and `--x`, and the link length `--->` were lost.
  */
class MermaidRoundTripLossSpec extends FunSuite:

  /** What real Mermaid reads from a text: node id → shape, and the links in order. */
  final case class Facts(shapes: Map[String, String], links: Vector[String]) derives CanEqual

  private def str(v: js.Dynamic): String =
    if js.isUndefined(v) || v == null then "-" else v.toString

  /** The facts that real Mermaid reads from `text`. */
  private def factsOf(text: String): Future[Facts] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI
        .getDiagramFromText(text)
        .toFuture
        .map: diagram =>
          val db       = diagram.asInstanceOf[js.Dynamic].db
          val vertices = MermaidBackend.jsMapToDict(db.getVertices().asInstanceOf[js.Dictionary[js.Any]])
          val shapes   = vertices.toMap.map((id, v) => id -> str(v.asInstanceOf[js.Dynamic].selectDynamic("type")))
          val edges    = db.getEdges().asInstanceOf[js.Array[js.Dynamic]].toVector
          val links = edges.map: e =>
            s"${str(e.start)}->${str(e.end)} type=${str(e.selectDynamic("type"))} " +
              s"stroke=${str(e.stroke)} length=${str(e.length)}"
          Facts(shapes, links)

  /** The text that the app writes after a canvas edit of `text`. */
  private def printed(text: String): Future[String] =
    readWithMermaid(text).map:
      case Success(graph) => MermaidPrinter.graphToText(graph, omitInternal = false)
      case Failure(e)     => fail(s"setup: real Mermaid rejects the fixture: ${firstLine(e)}\n$text")

  private def keeps(name: String, text: String)(using munit.Location): Unit =
    test(s"a canvas edit keeps $name"):
      for
        before <- factsOf(text)
        out    <- printed(text)
        after  <- factsOf(out)
      // Through the Scala.js test bridge, a munit failure arrives with no message. An AssertionError keeps it.
      yield
        if after != before then
          val lost  = (before.shapes.toSet -- after.shapes.toSet).toVector.sorted.mkString(", ")
          val links = before.links.zipAll(after.links, "(none)", "(none)").filter(_ != _)
          throw AssertionError(
            s"[MermaidRoundTripLossSpec] $name: shapes before → after differ for: $lost; " +
              s"after: ${after.shapes.toVector.sorted.mkString(", ")}; " +
              s"links before → after: ${links.map((b, a) => s"$b  →  $a").mkString(" | ")}; " +
              s"printed text: ${literal(out)}"
          )

  keeps(
    "the lean and trapezoid shapes",
    "flowchart LR\n  a[/lean right/] --> b[\\lean left\\]\n  c[/trapezoid\\] --> d[\\inverted/]"
  )

  keeps("the asymmetric shape", "flowchart LR\n  a>flag] --> b")

  keeps(
    "the v11 shapes",
    "flowchart LR\n  a@{ shape: doc, label: \"Doc\" } --> b@{ shape: delay, label: \"Delay\" }\n" +
      "  c@{ shape: hourglass, label: \"H\" } --> d@{ shape: lin-cyl, label: \"Disk\" }\n" +
      "  e@{ shape: notch-rect, label: \"Card\" } --> f@{ shape: bolt, label: \"Bolt\" }"
  )

  keeps("the invisible link", "flowchart LR\n  a ~~~ b\n  b --> c")

  keeps("the circle and cross ends", "flowchart LR\n  a --o b\n  b --x c\n  c o--o d\n  d x--x e")

  keeps("the link length", "flowchart LR\n  a ---> b\n  b ----> c\n  c -.-> d\n  d ===> e")

  keeps("a two-way link", "flowchart LR\n  a <--> b\n  b <-.-> c\n  c <==> d")

  // A control: the app keeps these today.
  keeps("the shapes that the app maps", "flowchart LR\n  a[box] --> b(round) --> c{diamond} --> d((circle)) --> e[(db)]")

  keeps(
    "the other bracket shapes",
    "flowchart LR\n  a(-ellipse-) --> b(((double))) --> c[[sub]] --> d{{hex}} --> e([stadium]) --> f[\\left\\]"
  )

  /** Each name that the shape data of Mermaid 11.12 accepts: the short name and the aliases of each shape of
    * `shapesDefs`, and the lowercase undocumented shapes. A name with `_` or an upper-case letter is not valid there.
    */
  private val ShapeDataNames = Vector(
    "rect", "proc", "process", "rectangle", "rounded", "event", "stadium", "terminal", "pill", "fr-rect",
    "subprocess", "subproc", "framed-rectangle", "subroutine", "cyl", "db", "database", "cylinder", "circle", "circ",
    "bang", "cloud", "diam", "decision", "diamond", "question", "hex", "hexagon", "prepare", "lean-r", "lean-right",
    "in-out", "lean-l", "lean-left", "out-in", "trap-b", "priority", "trapezoid-bottom", "trapezoid", "trap-t",
    "manual", "trapezoid-top", "inv-trapezoid", "dbl-circ", "double-circle", "doublecircle", "text", "notch-rect",
    "card", "notched-rectangle", "lin-rect", "lined-rectangle", "lined-process", "lin-proc", "shaded-process",
    "sm-circ", "start", "small-circle", "fr-circ", "stop", "framed-circle", "fork", "join", "hourglass", "collate",
    "brace", "comment", "brace-l", "brace-r", "braces", "bolt", "com-link", "lightning-bolt", "doc", "document",
    "delay", "half-rounded-rectangle", "h-cyl", "das", "horizontal-cylinder", "lin-cyl", "disk", "lined-cylinder",
    "curv-trap", "curved-trapezoid", "display", "div-rect", "div-proc", "divided-rectangle", "divided-process", "tri",
    "extract", "triangle", "win-pane", "internal-storage", "window-pane", "f-circ", "junction", "filled-circle",
    "notch-pent", "loop-limit", "notched-pentagon", "flip-tri", "manual-file", "flipped-triangle", "sl-rect",
    "manual-input", "sloped-rectangle", "docs", "documents", "st-doc", "stacked-document", "st-rect", "procs",
    "processes", "stacked-rectangle", "bow-rect", "stored-data", "bow-tie-rectangle", "cross-circ", "summary",
    "crossed-circle", "tag-doc", "tagged-document", "tag-rect", "tagged-rectangle", "tag-proc", "tagged-process",
    "flag", "paper-tape", "odd", "lin-doc", "lined-document", "state", "choice", "note", "icon", "anchor"
  )

  keeps(
    "every shape name of the shape data",
    ShapeDataNames.zipWithIndex
      .map((name, i) => f"  n$i%03d" + "@{ shape: " + name + ", label: \"" + name + "\" }")
      .mkString("flowchart LR\n", "\n", "")
  )

  keeps(
    "every link form",
    """flowchart LR
      |  n01 --- n02
      |  n02 ---- n03
      |  n03 -.- n04
      |  n04 -..- n05
      |  n05 === n06
      |  n06 ==== n07
      |  n07 ~~~~ n08
      |  n08 x--x n09
      |  n09 o-.-o n10
      |  n10 <-..-> n11
      |  n11 -- text --o n12
      |  n12 ==x n13
      |  n13 -.-x n14
      |  n14 ===o n15
      |  n15 --->|label| n16
      |  n16 x==x n17
      |  n17 -...-> n18""".stripMargin
  )

  // ------------------------------------------------------------------ canvas edits of a shape or a link

  /** The graph after a canvas row writes `value` to the attribute `attr` of `id`, as the toolbar does it
    * (`RowBuilder.simpleInputVar` on the lens of `ViewerState.elementAttributesUpdates`).
    */
  private def afterRowWrite(graph: ViewerGraph, id: ElementId, attr: AttributeId, value: String): ViewerGraph =
    val graphV  = Var(graph)
    val updates = graphV.zoomLazy(AttributesOps.elementAttributesUpdates(ElementIds.from(id)).get)(
      AttributesOps.elementAttributesUpdates(ElementIds.from(id)).update
    )
    RowBuilder.simpleInputVar(attr, updates).set(AttrStatus.Single(AttrValue(value)))
    graphV.now()

  /** A canvas row writes `value` to `attr` of the element that `pick` finds. Real Mermaid must then read the printed
    * text to the facts of `expected`.
    */
  private def rowWrite(name: String, text: String, pick: ViewerGraph => ElementId, attr: AttributeId, value: String)(
      expected: String
  )(using munit.Location): Unit =
    test(s"a canvas row write prints the new value: $name"):
      for
        graph <- readWithMermaid(text).map(_.fold(e => fail(s"setup: ${firstLine(e)}"), identity))
        edited = afterRowWrite(graph, pick(graph), attr, value)
        out    = MermaidPrinter.graphToText(edited, omitInternal = false)
        after  <- factsOf(out)
        want   <- factsOf(expected)
      yield
        if after != want then
          throw AssertionError(
            s"[MermaidRoundTripLossSpec] $name: want $want, got $after; printed text: ${literal(out)}"
          )

  private def node(id: String): ViewerGraph => ElementId = _ => NodeId(id)
  private def arrowFrom(id: String): ViewerGraph => ElementId =
    g => g.arrows.values.find(_.source == NodeId(id)).map(_.id).getOrElse(fail(s"setup: no arrow from $id"))

  rowWrite("a doc node becomes a box", "flowchart LR\n  a@{ shape: doc, label: \"A\" } --> b", node("a"), Shape.attrId, "box")(
    "flowchart LR\n  a[A] --> b"
  )

  // The DOT form of `lin-rect` is a box. Thus only the write itself can tell that the person wants a plain box.
  rowWrite("a lined box becomes a box", "flowchart LR\n  a@{ shape: lin-rect, label: \"A\" } --> b", node("a"), Shape.attrId, "box")(
    "flowchart LR\n  a[A] --> b"
  )

  rowWrite("a left lean becomes a right lean", "flowchart LR\n  a[\\A\\] --> b", node("a"), Shape.attrId, "parallelogram")(
    "flowchart LR\n  a[/A/] --> b"
  )

  rowWrite("a box becomes a diamond", "flowchart LR\n  a[A] --> b", node("a"), Shape.attrId, "diamond")(
    "flowchart LR\n  a{A} --> b"
  )

  rowWrite("a fill keeps the doc shape", "flowchart LR\n  a@{ shape: doc, label: \"A\" } --> b", node("a"), FillColor.attrId, "#ff0000")(
    "flowchart LR\n  a@{ shape: doc, label: \"A\" } --> b"
  )

  rowWrite("a cross end becomes an arrow", "flowchart LR\n  a --x b", arrowFrom("a"), ArrowHead.attrId, "normal")(
    "flowchart LR\n  a --> b"
  )

  rowWrite("an arrow becomes a circle end", "flowchart LR\n  a --> b", arrowFrom("a"), ArrowHead.attrId, "dot")(
    "flowchart LR\n  a --o b"
  )

  rowWrite("a long link keeps its length", "flowchart LR\n  a ---x b", arrowFrom("a"), ArrowHead.attrId, "none")(
    "flowchart LR\n  a ---- b"
  )

end MermaidRoundTripLossSpec
