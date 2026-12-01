package org.jpablo.graphexplorer.viewer.backends.graphviz

import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, ArrowPosition, Point}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.{ImageSize, RenderOptions, Viz, VizJS}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.domUtils.{parseSVG, querySelectorAllT}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import upickle.default.*

import scala.concurrent.Future
import scala.scalajs.js
import scala.util.Try

case class SvgWithPositions(
    svg:           ReactiveSvgElement[dom.svg.SVG],
    edgePositions: Map[String, ArrowPosition],
    /** The center of each drawn node, by its id, with the y axis up (as in Graphviz). Graphviz gives points, and
      * Mermaid gives pixels. Freeze reads the current place of each node here (ADR 0004).
      */
    nodePositions: Map[String, Point] = Map.empty,
    /** The width and the height of each drawn node, by its id, in points (Graphviz only). An arrow with bend points
      * ends on the box of a node with no shape in the SVG (see `BendRender`).
      */
    nodeSizes: Map[String, (Double, Double)] = Map.empty,
    /** The label of each subgraph, by its name (Graphviz only). A free layout gives each group the room for its label
      * (see `ClusterLabelRoom`).
      */
    groupLabels: Map[String, ClusterLabelRoom.GroupLabel] = Map.empty,
    /** The warnings of Graphviz for this render, for example "some nodes with margin (3.20,3.20) touch". */
    warnings: String = "",
    /** In a free layout: Some when `neato` drew each arrow straight, because nodes touch. It holds the ids of two nodes
      * that touch, or nothing when the geometry finds none (see `GraphvizRenderer.drawGraph`).
      */
    touching: Option[Seq[String]] = None,
    /** In a free layout: the place that the renderer computed for each drawn node with no stored place, by its id, in
      * the frame of the layout. The drawing has each such node at this place. The state stores the places (ADR 0004).
      */
    placed: Map[String, LayoutPoint] = Map.empty,
    /** The layout that the renderer drew this drawing with (Graphviz only): the pins of the drawing. The offset from
      * the drawing to the layout comes from it (`ManualLayoutOps.layoutOffsetNow`). The layout of the state can be
      * newer than the drawing, for example right after a move and before the new drawing.
      */
    layout: Option[DiagramLayout] = None,
    /** In a free layout: a drawn node and a group, when the label band of the group covers the node at the top and at
      * the bottom of the box (see `ClusterLabelRoom`). The node is not in the group. The group is its label, or else
      * its name.
      */
    bandCover: Option[(String, String)] = None
)

/** Backend-neutral render result (the slice both engines expose). */
private case class RenderOutputs(status: String, output: Map[String, String], errors: String)

class Graphviz(viz: Viz):

  /** Engine-aware dispatch. The pure-Scala backend implements **only** the
    * `dot` layout engine (byte-exact vs viz-js — see graphviz PORT.md;
    * `CorpusByteExactSpec`/`DifferentialSpec`/`ShapeCatalogSpec` are the guard),
    * so it renders every `dot`/unset graph. The other Graphviz engines
    * (`neato`/`fdp`/`sfdp`/`twopi`/`circo`/`osage`/`patchwork`) are **not**
    * ported and are delegated to viz-js, which reads the `layout` attribute
    * itself. The engine is decided from the graph `layout` attribute
    * ([[Graphviz.usesDotEngine]]).
    *
    * The `dot` path has no viz-js fallback on purpose: a hard failure there is a
    * port bug we want visible (it surfaces to the `Try`-wrapped callers), not
    * silently masked. Downstream consumption (`read[SimpleGraph]` /
    * `getEdgePos` / `parseSVG`) is identical for both engines. */
  private def renderScala(dot: String, formats: Seq[String], images: ImageDim.Table): RenderOutputs =
    val r = ScalaGraphviz.renderFormats(dot, formats, images)
    RenderOutputs(r.status, r.output, r.errors.map(_.message).mkString("; "))

  private def renderViz(dot: String, formats: Seq[String], images: ImageDim.Table): RenderOutputs =
    // viz-js reads a size with a unit. The table has points.
    val sizes = images.toSeq.map((name, dim) => ImageSize(name, s"${dim.w}pt", s"${dim.h}pt"))
    val options = if sizes.isEmpty then js.undefined else RenderOptions(images = js.Array(sizes*))
    val r = viz.renderFormats(dot, js.Array(formats*), options)
    RenderOutputs(r.status, r.output.toMap, r.errors.toSeq.map(_.message).mkString("; "))

  /** Graphviz draws an image only when it has the size of the image. The size of an embedded image (a `data:` URI)
    * comes from the text itself (see [[DotImages]]).
    */
  private def renderOutputs(dot: String, formats: Seq[String], extra: ImageDim.Table = ImageDim.empty): RenderOutputs =
    val images = DotImages.table(dot) ++ extra
    if Graphviz.usesDotEngine(dot) then renderScala(dot, formats, images)
    else renderViz(dot, formats, images) // non-dot layout engine → viz-js (not ported)

  /** Used to parse the DOT text in CodeMirror and render it to a graph.
    *
    * This is the first step in the rendering process.
    *
    * For the `dot` engine, the graph comes from `ScalaGraphviz.structureJson`, which reads the text and makes no
    * layout. A `dot_json` render makes a full layout only for the `bb` field, and [[SimpleGraph]] does not read that
    * field. On a big diagram the layout took about 2.4 s on each load and on each edit. `StructureAgreementSpec`
    * (gx-core) shows on the whole corpus that both reads give the same graph. The other engines go to viz-js, which
    * has no read without a layout, so they keep the `dot_json` render.
    */
  def textToSimpleGraph(dotText: String): Try[SimpleGraph] =
    Try {
      val text = sanitizeText(dotText)
      val json =
        if Graphviz.usesDotEngine(text) then
          ScalaGraphviz.structureJson(text) match
            case Right(structure) => structure
            case Left(err)        => throw new Exception(s"Graphviz parsing failed: $err")
        else
          val result = renderOutputs(text, Seq("dot_json"))
          // Status FIRST, like textToSvg and textToSvgOnly. Reading `output` straight
          // off a failed render threw `key not found: dot_json` — a NoSuchElementException
          // from the outputs Map, shown to the user as if it were a diagnosis, while
          // the actual syntax errors sat unread in `result.errors`.
          if result.status != "success" then
            throw new Exception(s"Graphviz parsing failed: ${result.errors}")
          result.output("dot_json")
      read[SimpleGraph](json)
    }

  // TODO: investigate why is this needed
  private def sanitizeText(text: String): String =
    // Remove leading newlines in labels:
    // label="\na\nb" -> label="a\nb"
    // label = "\na\nb" -> label = "a\nb"
    text.replaceAll("""(label\s*=\s*")\\n+""", "$1")

  /** Thumbnail fast path: ONE render pass requesting only `svg`. Unlike
    * [[textToSvg]] it skips the json0 render, its JSON parse, and the
    * edge-position extraction — none of which a static thumbnail reads.
    */
  def textToSvgOnly(dot: DotText): Try[dom.svg.SVG] =
    Try {
      val result = renderOutputs(sanitizeText(dot.value), Seq("svg"))
      if result.status == "success" then parseSVG(result.output("svg")).ref
      else throw new Exception(s"Graphviz rendering failed: ${result.status} - ${result.errors}")
    }

  /** The last step in the rendering process. `images` gives the size of each image that the text does not hold
    * (an image file next to the diagram, see `LocalImages`).
    */
  def textToSvg(dot: DotText, images: ImageDim.Table = ImageDim.empty): Try[SvgWithPositions] =
    Try {
      // all formats js.Array("canon", "dot", "xdot", "json0", "json", "svg", "dot_json")
      val result = renderOutputs(dot.value, Seq("svg", "json0"), images)
      if result.status == "success" then
        val result_svg   = result.output("svg")
        val result_json0 = result.output("json0")
        val graph        = read[SimpleGraph](result_json0)
        val edgePos      = simplegraph.getEdgePos(graph)
        val svg          = parseSVG(result_svg)
        Graphviz.hideGraphName(svg.ref)
        Graphviz.addEdgeHitAreas(svg.ref)
        Graphviz.markLabelCenters(svg.ref, graph)
        val nodePos      = Graphviz.preciseNodePositions(svg.ref, simplegraph.getNodePos(graph))
        SvgWithPositions(svg, edgePos, nodePos, Graphviz.nodeSizes(graph), ClusterLabelRoom.labels(graph), result.errors)
      else
        dom.console.group("Graphviz.renderToSvg")
        dom.console.error(dot.value)
        dom.console.error(result.errors)
        dom.console.groupEnd()
        throw new Exception(s"Graphviz rendering failed: ${result.status} - ${result.errors}")
    }

object Graphviz:

  /** The center of each node of a render, with two decimals (ADR 0004).
    *
    * `json0` gives the `pos` of a node with five significant digits: a node at x = 12372.68 reads 12373. A free
    * layout reads places from the drawing (the offset of the drawing, the boxes of the nested groups, Freeze), so a
    * drawing wider than about 1000 points had an error of up to half a point. The SVG has two decimals. Thus the
    * center of the shape of the node in the SVG (an ellipse, or the box of a polygon or of a path) replaces the place
    * of `json0`, when the two agree in the precision of `json0`. A shape with its center away from the place of the
    * node (a `triangle`, a node with no shape) keeps the place of `json0`.
    */
  private[graphviz] def preciseNodePositions(svg: dom.svg.SVG, positions: Map[String, Point]): Map[String, Point] =
    if positions.isEmpty then positions
    else
      // The error of a value with five significant digits, and the two decimals of the SVG.
      def tolerance(v: Double): Double =
        val a = math.abs(v)
        (if a < 1 then 5e-6 else 0.5 * math.pow(10, math.floor(math.log10(a)) - 4)) + 0.011
      val centers = svg.querySelectorAllT[dom.Element]("g.node").iterator.flatMap: g =>
        for
          title <- Option(g.querySelector(":scope > title")).map(_.textContent)
          p     <- positions.get(title)
          shape <- BendRender.shapeOf(g)
        yield
          val c = shape match
            case org.jpablo.graphexplorer.gxcore.layout.BendPath.NodeShape.Ellipse(center, _, _) => Point(center.x, -center.y)
            case org.jpablo.graphexplorer.gxcore.layout.BendPath.NodeShape.Polygon(ps) =>
              Point((ps.map(_.x).min + ps.map(_.x).max) / 2, -(ps.map(_.y).min + ps.map(_.y).max) / 2)
          title -> (if math.abs(c.x - p.x) <= tolerance(p.x) && math.abs(c.y - p.y) <= tolerance(p.y) then c else p)
      positions ++ centers

  /** The width and the height of each node of a render, in points. Graphviz gives them in inches. */
  private[graphviz] def nodeSizes(graph: SimpleGraph): Map[String, (Double, Double)] =
    graph.objects.getOrElse(Nil).iterator
      .collect { case simplegraph.SimpleGraphObject.Node(node) => node }
      .flatMap: node =>
        (node.width.flatMap(_.toDoubleOption) zip node.height.flatMap(_.toDoubleOption)).map((w, h) => node.name -> (w * 72, h * 72))
      .toMap

  /** Put the center of each label of an arrow on its group in the SVG, in the frame of the SVG (the y axis down):
    * `data-gx-lp`, `data-gx-xlp`, `data-gx-head-lp` and `data-gx-tail-lp`. An arrow with bend points moves each
    * label with the part of the arrow that the label belongs to (see `BendRender`). Only an arrow with an `id` gets
    * them, because the id finds its group in the SVG.
    */
  private[graphviz] def markLabelCenters(svg: dom.svg.SVG, graph: SimpleGraph): Unit =
    val edges = graph.edges.getOrElse(Nil).filter(e => e.lp.isDefined || e.xlp.isDefined || e.head_lp.isDefined || e.tail_lp.isDefined)
    if edges.nonEmpty then
      val byId = svg.querySelectorAllT[dom.Element]("g.edge").map(e => e.id -> e).toMap
      for
        edge <- edges
        id   <- edge.id
        g    <- byId.get(id)
        (name, value) <- Seq("lp" -> edge.lp, "xlp" -> edge.xlp, "head-lp" -> edge.head_lp, "tail-lp" -> edge.tail_lp)
        text <- value
      do
        text.split(',').map(_.trim.toDoubleOption) match
          case Array(Some(x), Some(y)) => g.setAttribute(s"data-gx-$name", s"$x,${-y}")
          case _                       => ()

  /** The selector of the sheet of a Graphviz drawing, from the root group `g.graph`.
    *
    * Graphviz draws the sheet (the polygon of the background) first in the root group. A graph with a `URL`, an
    * `href` or a `tooltip` puts the sheet and the graph label in a link: `<g id="a_graph0"><a …><polygon …/>…</a></g>`
    * (`emit_page` in `lib/common/emit.c`). The link of a group or of a node is one level lower, in its own group.
    */
  val sheetSelector = ":scope > polygon, :scope > g > a > polygon"

  /** The sheet of the drawing with the root group `graph`, if any (see [[sheetSelector]]). */
  def sheetOf(graph: dom.Element): Option[dom.Element] =
    Option(graph.querySelector(sheetSelector))

  /** The child of the root group `graph` that holds the sheet: the sheet, or the group of the link of the graph. */
  def sheetBlockOf(graph: dom.Element): Option[dom.Element] =
    sheetOf(graph).flatMap: sheet =>
      if sheet.parentNode eq graph then Some(sheet)
      else Option(sheet.parentNode).flatMap(a => Option(a.parentNode)).collect { case g: dom.Element => g }

  /** True when `link` is the link of the graph, around the sheet and the graph label (see [[sheetSelector]]). A
    * click there is a click on the background of the drawing.
    */
  def isGraphLink(link: dom.Element): Boolean =
    Option(link.parentNode).flatMap(g => Option(g.parentNode)).exists:
      case root: dom.Element => root.classList.contains("graph") && sheetBlockOf(root).exists(_ eq link.parentNode)
      case _                 => false

  /** The attribute of the root group that keeps the name of the graph (see [[hideGraphName]]). */
  val graphNameAttr = "data-gx-graph-name"

  /** Remove the `<title>` of the root group of the drawing, and keep its text in [[graphNameAttr]].
    *
    * Graphviz writes the name of the graph as a `<title>` in the root group, and the sheet is in that group. A browser
    * shows a `<title>` as a native tooltip for all the elements in its group. Thus the name showed with the pointer on
    * an empty part of the drawing, above all the other elements, also above an open menu. The titles of the nodes, the
    * arrows and the groups stay, because the app reads the ids from them. An export puts the title back (see
    * [[restoreGraphName]]).
    */
  private[graphviz] def hideGraphName(svg: dom.svg.SVG): Unit =
    for
      root  <- Option(svg.querySelector(":scope > g.graph"))
      title <- Option(root.querySelector(":scope > title"))
    do
      root.setAttribute(graphNameAttr, title.textContent)
      // The line break after the title goes too. [[restoreGraphName]] puts it back.
      Option(title.nextSibling).filter(n => n.nodeType == dom.Node.TEXT_NODE && n.textContent.trim.isEmpty).foreach(root.removeChild)
      title.remove()

  /** Put back the `<title>` that [[hideGraphName]] removed, in `svg`: a copy of the drawing for an export. The text
    * of the export then has the title of Graphviz at the same place. A drawing with no [[graphNameAttr]] (a Mermaid
    * drawing) does not change.
    */
  def restoreGraphName(svg: dom.Element): Unit =
    for
      root <- Option(svg.querySelector(":scope > g.graph"))
      name <- Option(root.getAttribute(graphNameAttr))
    do
      root.removeAttribute(graphNameAttr)
      val title = dom.document.createElementNS(svg.namespaceURI, "title")
      title.textContent = name
      val first = Option(root.firstElementChild).orNull
      root.insertBefore(title, first)
      if first != null then root.insertBefore(dom.document.createTextNode("\n"), first)

  /** Graphviz edges are thin splines — a hard click target, same as Mermaid's
    * (see MermaidBackend.addEdgeHitAreas). Clone each edge group's spline as an
    * invisible ~14 screen px path so near-misses still select the edge. Unlike
    * Mermaid, no id plumbing is needed: clicks resolve through
    * `closest("g.edge")`, and the clone lives INSIDE that group. It is appended
    * LAST so `querySelector("path")` — the endpoint-drag preview and the
    * extractArrowId fallback — keeps resolving to the rendered spline. Labels
    * need nothing either: Graphviz emits them as SVG `<text>` inside the group,
    * so they already resolve (no foreignObject namespace trap here).
    */
  private[graphviz] def addEdgeHitAreas(svg: dom.svg.SVG): Unit =
    svg.querySelectorAllT[dom.Element]("g.edge > path").foreach { p =>
      // BEFORE the spline, not after: the halo is invisible while idle, but a
      // selected edge paints it as the casing — a band that has to sit UNDER
      // the spline or its 32% blue would tint the edge's own colour. (Mermaid's
      // halo has always gone in ahead of its link, for the same reason its
      // link must stay on top.) Hit-testing is unaffected: both paths are in
      // the same `g.edge` and resolve to the same id.
      p.parentNode.insertBefore(SelectableElement.hitHaloClone(p), p)
    }

  /** True when the graph uses the `dot` engine — the only one the Scala port
    * implements. `dot`/unset → the port, every other engine → viz-js. The
    * predicate lives in the shared graphviz module ([[EngineRouting]]) so the
    * JVM example gate routes with EXACTLY the code the viewer ships. */
  def usesDotEngine(dot: String): Boolean =
    org.jpablo.graphexplorer.graphviz.EngineRouting.usesDotEngine(dot)

  /** Loads viz-js (needed for the non-`dot` layout engines); the pure-Scala
    * `dot` engine needs no async init but shares this instance's lifecycle. */
  def build(): Future[Graphviz] =
    VizJS.instance()
      .`then`(viz => Graphviz(viz))
      .toFuture
