package org.jpablo.graphexplorer.viewer.components.attributes.previews

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidRenderer, MermaidShapes}
import org.jpablo.graphexplorer.viewer.components.attributes.previews.MermaidShapePreview.{Data, Part}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.settings.*
import org.scalajs.dom
import upickle.default.read

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*

/** The previews of the Mermaid figures, and the oracle of the shape palette with real Mermaid (ADR 0005, the shape
  * palette by renderer).
  *
  * The previews are static data ([[MermaidShapePreviews]]): this test draws each figure of the palette with real
  * Mermaid, as the canvas does, and makes the data from the drawing. When the data in the source differs, the test
  * fails and prints the new source of `MermaidShapePreviews.scala` between the lines `PREVIEWS-BEGIN` and
  * `PREVIEWS-END`. Each line of it starts with `PREVIEWS|`.
  *
  * Mermaid draws its figures with rough.js. A curve of rough.js has control points with a random part, and the end
  * points of each segment are on the figure. Thus the data keeps the end points only: each segment is a line. A
  * figure has many short segments where it is round, so the preview looks the same at the size of the palette.
  *
  * The oracle: each Mermaid figure that the palette offers draws its own figure (not the default box, and not another
  * figure of the palette). A DOT source that Mermaid draws offers the Graphviz shapes that Mermaid draws exactly, and
  * each other Graphviz shape draws as the default box.
  */
class MermaidShapePreviewSpec extends FunSuite:

  // Each test draws one Mermaid diagram (about 1 s here). A CI runner can be 4 to 7 times slower, and the first
  // Mermaid render of the browser loads the library.
  override val munitTimeout = 120.seconds

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[MermaidShapePreviewSpec] $clue")

  /** The label of the nodes of the previews. A short label gives the proportions of a node in a diagram. */
  private val previewLabel = "Shape"

  // ------------------------------------------------------------------ the normalization of the drawings

  /** A number with at most one decimal, with no `.0` and no `-0`. */
  private def num(d: Double): String =
    val r = math.round(d * 10) / 10.0
    if r == 0 then "0" else if r == r.floor then r.toLong.toString else r.toString

  private val Number  = """-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""".r
  private val Command = """([MmLlHhVvCcSsQqTtAaZz])([^MmLlHhVvCcSsQqTtAaZz]*)""".r

  /** The path data `d` with only the end points of the curves, and with the numbers rounded. A subpath that is the
    * same as an earlier one goes away (rough.js draws each line two times).
    */
  def normalizePath(d: String): String =
    val commands = Command.findAllMatchIn(d).toList.map: m =>
      val c    = m.group(1)
      val args = Number.findAllIn(m.group(2)).toList.map(_.toDouble)
      def ends(n: Int, to: String) = args.grouped(n).map(g => s"$to ${g.takeRight(2).map(num).mkString(" ")}").mkString(" ")
      c match
        case "C" => ends(6, "L")
        case "c" => ends(6, "l")
        case "S" | "Q" => ends(4, "L")
        case "s" | "q" => ends(4, "l")
        case "Z" | "z" => c
        case _ => (c :: args.map(num)).mkString(" ")
    val subpaths = commands.mkString(" ").split("(?=M )").map(_.trim).filter(_.nonEmpty)
    subpaths.distinct.mkString(" ")

  /** The transform `t` with the numbers rounded. */
  private def normalizeTransform(t: String): String = Number.replaceAllIn(t, m => num(m.matched.toDouble))

  private def attr(e: dom.Element, name: String): Double = Option(e.getAttribute(name)).flatMap(_.toDoubleOption).getOrElse(0.0)

  /** The path of a geometry element, in its own coordinates. */
  private def pathOf(e: dom.Element): Option[String] =
    def p(xs: Double*) = xs.map(num)
    e.tagName.toLowerCase match
      case "path" => Option(e.getAttribute("d")).map(normalizePath)
      case "rect" =>
        val (x, y, w, h) = (attr(e, "x"), attr(e, "y"), attr(e, "width"), attr(e, "height"))
        val r            = math.min(attr(e, "rx").max(attr(e, "ry")), math.min(w, h) / 2)
        if r <= 0 then Some(s"M ${p(x, y).mkString(" ")} h ${num(w)} v ${num(h)} h ${num(-w)} Z")
        else
          Some(
            s"M ${p(x + r, y).mkString(" ")} h ${num(w - 2 * r)} a ${p(r, r).mkString(" ")} 0 0 1 ${p(r, r).mkString(" ")} " +
              s"v ${num(h - 2 * r)} a ${p(r, r).mkString(" ")} 0 0 1 ${p(-r, r).mkString(" ")} h ${num(-(w - 2 * r))} " +
              s"a ${p(r, r).mkString(" ")} 0 0 1 ${p(-r, -r).mkString(" ")} v ${num(-(h - 2 * r))} " +
              s"a ${p(r, r).mkString(" ")} 0 0 1 ${p(r, -r).mkString(" ")} Z"
          )
      case "circle" | "ellipse" =>
        val (cx, cy) = (attr(e, "cx"), attr(e, "cy"))
        val (rx, ry) =
          if e.tagName.toLowerCase == "circle" then (attr(e, "r"), attr(e, "r")) else (attr(e, "rx"), attr(e, "ry"))
        Some(
          s"M ${p(cx - rx, cy).mkString(" ")} a ${p(rx, ry).mkString(" ")} 0 1 0 ${p(2 * rx, 0).mkString(" ")} " +
            s"a ${p(rx, ry).mkString(" ")} 0 1 0 ${p(-2 * rx, 0).mkString(" ")} Z"
        )
      case "polygon" | "polyline" =>
        val pts = Number.findAllIn(Option(e.getAttribute("points")).getOrElse("")).toList.map(_.toDouble).grouped(2).toList
        Option.when(pts.nonEmpty):
          val line = pts.map(_.map(num).mkString(" ")).mkString("M ", " L ", "")
          if e.tagName.toLowerCase == "polygon" then s"$line Z" else line
      case "line" =>
        Some(s"M ${p(attr(e, "x1"), attr(e, "y1")).mkString(" ")} L ${p(attr(e, "x2"), attr(e, "y2")).mkString(" ")}")
      case _ => None

  /** The fill of the background of a Mermaid node (`mainBkg` of the default theme). */
  private val background = "rgb(236, 236, 255)"

  /** True when Mermaid fills the element with a dark color: not the background of a node. */
  private def filled(e: dom.Element): Boolean =
    val fill = dom.window.getComputedStyle(e).getPropertyValue("fill").trim
    fill.nonEmpty && fill != "none" && fill != background && !fill.startsWith("rgba(0, 0, 0, 0)")

  private def stroked(e: dom.Element): Boolean =
    val style = dom.window.getComputedStyle(e)
    val width = style.getPropertyValue("stroke-width").trim.stripSuffix("px").toDoubleOption.getOrElse(1.0)
    style.getPropertyValue("stroke").trim != "none" && width > 0

  private def isLabel(e: dom.Element): Boolean =
    e.classList.contains("label") || e.tagName.toLowerCase == "foreignobject" || e.tagName.toLowerCase == "text"

  /** The parts of the outline of the children of `e`. A part that only fills the background goes away. */
  private def partsOf(e: dom.Element): List[Part] =
    (0 until e.children.length).toList.map(e.children(_)).filterNot(isLabel).flatMap: child =>
      val own: List[Part] =
        if child.tagName.toLowerCase == "g" then partsOf(child)
        else
          pathOf(child).toList.flatMap: d =>
            if filled(child) then List(Part.Path(d, filled = true))
            else if stroked(child) then List(Part.Path(d))
            else Nil
      Option(child.getAttribute("transform")).filter(_.trim.nonEmpty) match
        case Some(t) if own.nonEmpty => List(Part.Group(normalizeTransform(t), own))
        case _                       => own

  /** The preview data of the Mermaid node `node`: its outline, and the box around the outline. */
  private def dataOf(node: dom.Element): Data =
    val labels = node.querySelectorAll(".label, foreignObject, text")
    (0 until labels.length).foreach(i => labels(i).asInstanceOf[dom.svg.Element].setAttribute("display", "none"))
    val bb = node.asInstanceOf[dom.svg.Locatable].getBBox()
    Data(List(bb.x - 1, bb.y - 1, bb.width + 2, bb.height + 2).map(num).mkString(" "), partsOf(node))

  /** The markup of the outline of `node` with the end points only, for a comparison of two figures. */
  private def outline(node: dom.Element): String =
    val kids = (0 until node.children.length).toList.map(node.children(_)).filterNot(isLabel)
    val dAttr = """\sd="([^"]*)"""".r
    val markup = kids.map(_.outerHTML).mkString.replaceAll("""\sid="[^"]*"""", "").replaceAll("""<foreignObject.*?</foreignObject>""", "")
    dAttr.replaceAllIn(markup, m => scala.util.matching.Regex.quoteReplacement(s""" d="${normalizePath(m.group(1))}""""))

  // ------------------------------------------------------------------ the drawings

  /** The declaration of the node `id` with the figure `p` and the label `label`, as the printer writes it. */
  private def declaration(id: String, p: MermaidShapes.PaletteShape, label: String): String =
    MermaidShapes.bracketsOf(p.written) match
      case Some((open, close)) => s"$id$open\"$label\"$close"
      case None                => s"$id@{ shape: ${p.written}, label: \"$label\" }"

  /** The nodes of the drawing of each figure of the palette, by name. The drawing stays in the document for the
    * computed styles and the boxes.
    */
  private def drawPalette(label: String): Future[(Map[String, dom.Element], () => Unit)] =
    val ids  = MermaidShapes.palette.zipWithIndex.map((p, i) => p.name -> s"n$i")
    val text = (List("flowchart LR") ++ MermaidShapes.palette.zip(ids).map((p, id) => "  " + declaration(id._2, p, label))).mkString("\n")
    MermaidRenderer().textToSvg(text).map: r =>
      val svg = r.svg.ref
      dom.document.body.appendChild(svg)
      // Mermaid gives a node of a flowchart the DOM id `flowchart-<id>-<number>`.
      val DomId = """.*flowchart-(n\d+)-\d+""".r
      val nodes = svg.querySelectorAll("g.node")
      val byId = (0 until nodes.length).map(nodes(_)).flatMap: n =>
        Option(n.getAttribute("id")).collect { case DomId(id) => id -> n }
      .toMap
      val found = ids.flatMap((name, id) => byId.get(id).map(name -> _)).toMap
      check(found.size == ids.size, s"Mermaid draws no node for ${ids.map(_._1).filterNot(found.contains)}")
      (found, () => svg.remove())

  // ------------------------------------------------------------------ the source of the data

  private def literal(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  private def emit(p: Part): String = p match
    case Part.Path(d, true)  => s"Path(${literal(d)}, filled = true)"
    case Part.Path(d, false) => s"Path(${literal(d)})"
    case Part.Group(t, ps)   => s"Group(${literal(t)}, List(${ps.map(emit).mkString(", ")}))"

  private def groups(ps: List[Part]): Boolean = ps.exists:
    case Part.Group(_, _) => true
    case _                => false

  private def source(data: List[(String, Data)]): String =
    val parts   = List("Path") ++ Option.when(data.exists(d => groups(d._2.parts)))("Group").toList
    val entries = data.map((n, d) => s"    ${literal(n)} -> Data(${literal(d.viewBox)}, List(${d.parts.map(emit).mkString(", ")}))")
    s"""package org.jpablo.graphexplorer.viewer.components.attributes.previews
       |
       |// Generated by MermaidShapePreviewSpec (viewer) from real Mermaid 11.12. Do not edit: run the spec, and copy the
       |// text that it prints.
       |object MermaidShapePreviews:
       |  import MermaidShapePreview.Data
       |  import MermaidShapePreview.Part.{${parts.mkString(", ")}}
       |
       |  val byName: Map[String, Data] = Map(
       |${entries.mkString(",\n")}
       |  )
       |""".stripMargin

  test("the previews of the palette are the drawings of real Mermaid"):
    drawPalette(previewLabel).map: (nodes, remove) =>
      val data = MermaidShapes.palette.map(p => p.name -> dataOf(nodes(p.name)))
      remove()
      // Mermaid sizes each figure from its label, and the width of a label comes from the fonts of the platform. The
      // data in the source comes from macOS, so only macOS can compare it number for number. A Linux CI runner gets
      // other numbers for almost every figure. On other platforms the test checks only that the data has a figure
      // for each figure of the palette, and no other figure. The other tests of this spec check the figures with real
      // Mermaid on every platform.
      val exact = dom.window.navigator.userAgent.contains("Macintosh")
      val wrong =
        if exact then data.filterNot((n, d) => MermaidShapePreviews.byName.get(n).contains(d)).map(_._1)
        else data.filterNot((n, _) => MermaidShapePreviews.byName.contains(n)).map(_._1)
      val extra = MermaidShapePreviews.byName.keySet -- data.map(_._1)
      if exact && (wrong.nonEmpty || extra.nonEmpty) then
        println("PREVIEWS-BEGIN")
        source(data).linesIterator.foreach(l => println(s"PREVIEWS|$l"))
        println("PREVIEWS-END")
      check(wrong.isEmpty && extra.isEmpty, s"the previews differ from real Mermaid for $wrong; no figure for $extra")
      val empty = data.collect { case (n, d) if d.parts.isEmpty => n }
      // Only `text` has no outline: the palette shows its name.
      check(empty == List("text"), s"these figures have no outline: $empty")

  test("each Mermaid figure that the palette offers draws its own figure, not the default box"):
    val offered = Settings.offered(Kind.Node, org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidShape,
      Context(Kind.Node, Language.MermaidFlowchart, Mode.Auto, Drawer.Mermaid, shape = Some(Shape.box)))
    check(offered.size == MermaidShapes.palette.size, s"a Mermaid flowchart offers $offered")
    drawPalette(ShapeProbe.label).map: (nodes, remove) =>
      val outlines = offered.map(n => n -> outline(nodes(n)))
      remove()
      val same = outlines.groupBy(_._2).values.map(_.map(_._1)).filter(_.size > 1).toList
      check(same.isEmpty, s"these figures draw the same figure: $same")

  // ------------------------------------------------------------------ a DOT source that Mermaid draws

  private def graphOf(dot: String) =
    val json = ScalaGraphviz.structureJson(dot).fold(e => throw AssertionError(s"could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  test("a DOT source that Mermaid draws offers the Graphviz shapes that Mermaid draws exactly; the others draw a box"):
    val shapes  = Shape.palette.map(_.toString)
    val dot     = shapes.map(s => s"""  n_$s [shape="$s" label="${ShapeProbe.label}"]""").mkString("digraph G {\n", "\n", "\n}\n")
    val offered = Settings.offered(Kind.Node, Shape, Context(Kind.Node, Language.Dot, Mode.Auto, Drawer.Mermaid, shape = Some(Shape.box)))
    MermaidRenderer().graphToSvg(graphOf(dot)).map: r =>
      val svg = r.svg.ref
      dom.document.body.appendChild(svg)
      val nodes    = svg.querySelectorAll("g.node")
      val byId     = (0 until nodes.length).map(nodes(_)).flatMap(n => Option(n.getAttribute("data-node-id")).map(_ -> n)).toMap
      val outlines = shapes.map(s => s -> byId.get(s"n_$s").map(outline)).toMap
      svg.remove()
      val missing = outlines.collect { case (s, None) => s }
      check(missing.isEmpty, s"Mermaid draws no node for $missing")
      val box   = outlines("box")
      val wrong = shapes.filter(_ != "box").filter(s => (outlines(s) != box) != offered.contains(s))
      check(wrong.isEmpty, s"the rule and the drawing of Mermaid disagree for $wrong (offered: $offered)")
      val same = offered.groupBy(outlines).values.filter(_.size > 1).toList
      check(same.isEmpty, s"these offered shapes draw the same figure in Mermaid: $same")
