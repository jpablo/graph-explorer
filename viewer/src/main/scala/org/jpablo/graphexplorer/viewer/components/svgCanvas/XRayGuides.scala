package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.backends.graphviz.SvgWithPositions
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{ArrowPositionParser, Point}
import org.jpablo.graphexplorer.viewer.utils.BBox
import org.scalajs.dom

object XRayGuides:
  val layerClass = "gx-xray-guides"

  enum Guide:
    case Node(box: BBox)
    case Cluster(box: BBox)
    case Arrow(path: String)

  private def xy(point: Point): String = s"${point.x} ${-point.y}"

  def plan(drawing: SvgWithPositions): Vector[Guide] =
    val invisible = drawing.invisibleElements
    val clusters = invisible.clusters.flatMap: name =>
      drawing.groupLabels.get(name).filter(_.cluster).flatMap(_.bounds).collect {
        case (x0, y0, x1, y1) if x0 < x1 && y0 < y1 => Guide.Cluster(BBox(x0, -y1, x1 - x0, y1 - y0))
      }
    val nodes = invisible.nodes.flatMap: name =>
      for
        p      <- drawing.nodePositions.get(name)
        (w, h) <- drawing.nodeSizes.get(name)
      yield Guide.Node(BBox(p.x - w / 2, -p.y - h / 2, w, h))
    val arrows = invisible.arrows.flatMap: arrow =>
      val splines = arrow.route.toVector.flatMap(ArrowPositionParser.splines)
      if splines.nonEmpty then
        val path = splines.map: points =>
          val curves = points.tail.grouped(3).map(control => s"C ${control.map(xy).mkString(" ")}").mkString(" ")
          s"M ${xy(points.head)} $curves"
        Some(Guide.Arrow(path.mkString(" ")))
      else
        for
          tail <- drawing.nodePositions.get(arrow.tail)
          head <- drawing.nodePositions.get(arrow.head)
        yield Guide.Arrow(s"M ${xy(tail)} L ${xy(head)}")
    clusters ++ arrows ++ nodes

  def paint(mainGroup: dom.svg.G, guides: Vector[Guide]): Unit =
    Option(mainGroup.querySelector(s":scope > .$layerClass")).foreach(_.remove())
    if guides.nonEmpty then
      def svgElement(name: String, attrs: (String, String)*): dom.Element =
        val element = mainGroup.ownerDocument.createElementNS(mainGroup.namespaceURI, name)
        attrs.foreach((key, value) => element.setAttribute(key, value))
        element

      def outline(kind: String, box: BBox): dom.Element =
        svgElement(
          "rect",
          "class"  -> kind,
          "x"      -> box.x.toString,
          "y"      -> box.y.toString,
          "width"  -> box.width.toString,
          "height" -> box.height.toString
        )

      val layer = svgElement("g", "class" -> layerClass, "aria-hidden" -> "true", "pointer-events" -> "none")
      guides.foreach:
        case Guide.Node(box)    => layer.appendChild(outline("gx-xray-node", box))
        case Guide.Cluster(box) => layer.appendChild(outline("gx-xray-cluster", box))
        case Guide.Arrow(path)  => layer.appendChild(svgElement("path", "class" -> "gx-xray-arrow", "d" -> path))
      mainGroup.appendChild(layer)
