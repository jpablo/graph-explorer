package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.Point
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.graph.RankAlignment
import org.jpablo.graphexplorer.viewer.models.GroupId
import org.scalajs.dom

object RankGuides:
  val layerClass           = "gx-rank-guides"
  private val svgNamespace = "http://www.w3.org/2000/svg"

  final case class Guide(line: String, ticks: String, active: Boolean) derives CanEqual

  /** The drawing gives node centers in Graphviz coordinates (positive y up). */
  def plan(
      alignments: Map[GroupId, RankAlignment],
      positions:  Map[String, Point],
      sizes:      Map[String, (Double, Double)],
      direction:  Rankdir,
      active:     Option[GroupId]
  ): Vector[Guide] =
    val vertical = direction == Rankdir.LR || direction == Rankdir.RL
    def xy(along: Double, across: Double): String =
      if vertical then s"$across $along" else s"$along $across"
    def segment(a: Double, b: Double, c: Double, d: Double): String =
      s"M ${xy(a, b)} L ${xy(c, d)}"

    alignments.toVector.sortBy((id, _) => (active.contains(id), id.value)).flatMap: (id, alignment) =>
      val points = alignment.members.toVector.sortBy(_.value).flatMap: node =>
        positions.get(node.value).map: center =>
          val (w, h) = sizes.getOrElse(node.value, (0.0, 0.0))
          if vertical then (-center.y, center.x + w / 2, h / 2) else (center.x, -center.y + h / 2, w / 2)
      Option.when(points.size >= alignment.placement.minimumMembers):
        val track = points.map(_._2).max + 8
        val along = points.map(_._1)
        val extra = if points.size == 1 then points.head._3 + 4 else 0.0
        Guide(
          segment(along.min - extra, track, along.max + extra, track),
          points.map((p, edge, _) => segment(p, edge + 2, p, track)).mkString(" "),
          active.contains(id)
        )

  def paint(mainGroup: dom.svg.G, guides: Vector[Guide]): Unit =
    Option(mainGroup.querySelector(s":scope > .$layerClass")).foreach(_.remove())
    if guides.nonEmpty then
      def svgElement(name: String, attrs: (String, String)*): dom.Element =
        val element = mainGroup.ownerDocument.createElementNS(svgNamespace, name)
        attrs.foreach((key, value) => element.setAttribute(key, value))
        element

      val layer = svgElement("g", "class" -> layerClass, "aria-hidden" -> "true", "pointer-events" -> "none")
      for guide <- guides do
        val mark = svgElement("g", "class" -> (if guide.active then "gx-rank-guide active" else "gx-rank-guide"))
        mark.appendChild(svgElement("path", "class" -> "gx-rank-guide-line", "d" -> guide.line))
        mark.appendChild(svgElement("path", "d" -> guide.ticks))
        layer.appendChild(mark)
      mainGroup.appendChild(layer)
