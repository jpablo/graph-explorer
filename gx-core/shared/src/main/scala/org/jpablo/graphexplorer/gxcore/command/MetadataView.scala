package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId}
import org.jpablo.graphexplorer.viewer.notation.Notation

/** The parts of the metadata that change the drawing of a diagram: the hidden elements and the collapsed groups. The
  * app, its thumbnails and `gx export` use this one rule, so they draw the same graph.
  */
object MetadataView:

  /** The hidden elements that this build can parse. */
  def hiddenIn(metadata: DiagramMetadata): ElementIds =
    ElementIds(known(metadata.hiddenElements))

  /** The collapsed groups that this build can parse. A ref of a different kind comes from a writer that disagrees.
    * This rule does not change it into a group.
    */
  def collapsedIn(metadata: DiagramMetadata): Set[GroupId] =
    known(metadata.collapsedGroups).collect { case g: GroupId => g }

  /** `graph` with no hidden element, and with each collapsed group as one node. */
  def visible(graph: ViewerGraph, metadata: DiagramMetadata): ViewerGraph =
    graph.toVisibleGraph(hiddenIn(metadata), collapsedIn(metadata))

  /** The graph that a renderer draws: the visible graph, with the looks of its notation (ADR 0006).
    *
    * The notation applies first, to the full graph, and then the hide and the collapse apply. Thus the box of a
    * collapsed group gets the drawn attributes of its group (its label, color and fill), as the panel shows them. The
    * box has no kind, so a notation that applies after the collapse gives the box no look.
    */
  def drawn(graph: ViewerGraph, metadata: DiagramMetadata): ViewerGraph =
    visible(Notation.drawn(graph), metadata)

  private def known(refs: Set[String]): Set[ElementId] =
    refs.flatMap(ElementRef.parse(_).toOption)
