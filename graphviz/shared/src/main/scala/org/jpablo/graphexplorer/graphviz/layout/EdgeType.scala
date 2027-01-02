package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.RGraph

/** The edge type of a graph (const.h `EDGETYPE_*`): the meaning of the root
  * attribute `splines`. Code must read the attribute through [[EdgeType.of]]. */
enum EdgeType derives CanEqual:
  case None, Line, Curved, Polyline, Ortho, Spline, Compound

object EdgeType:

  def of(g: RGraph): EdgeType = parse(g.rootAttrs.get("splines"))

  /** setEdgeType and edgeType (utils.c:1370), with the default of dot. The
    * comparison ignores the case, and it keeps the spaces: `" line"` is an
    * unknown value. An unknown value gives the default, EDGETYPE_SPLINE. */
  def parse(splines: Option[String]): EdgeType =
    splines.map(_.toLowerCase) match
      case Some("" | "none")                 => None
      case Some("false" | "line" | "no")     => Line
      case Some(s) if s.startsWith("0")      => Line
      case Some("curved")                    => Curved
      case Some("polyline")                  => Polyline
      case Some("ortho")                     => Ortho
      case Some("compound")                  => Compound
      case _                                 => Spline

end EdgeType
