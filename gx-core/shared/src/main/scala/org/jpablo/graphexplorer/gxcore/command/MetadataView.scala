package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.notation.Notation

/** The parts of the metadata that change the drawing of a diagram: the hidden elements, the collapsed groups, and the
  * open stacks. The app, its thumbnails and `gx export` use this one rule, so they draw the same graph.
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

  /** The bases of the open stacks that this build can parse ([[org.jpablo.graphexplorer.viewer.graph.NodeStack.base]]). */
  def openStacksIn(metadata: DiagramMetadata): Set[NodeId] =
    known(metadata.openStacks).collect { case n: NodeId => n }

  /** The metadata of a view that shows each element of `graph`: nothing hidden, nothing collapsed, each stack open. */
  def showingAll(graph: ViewerGraph): DiagramMetadata =
    DiagramMetadata(openStacks = Notation.stacksOf(graph).map(s => ElementRef.render(s.base)).toSet)

  /** The graph that a renderer draws: the visible graph, with the looks of its notation (ADR 0006,
    * [[Notation.drawnView]]).
    *
    * @param freeLayout
    *   true when the layout of the diagram is manual (ADR 0004)
    */
  def drawn(graph: ViewerGraph, metadata: DiagramMetadata, freeLayout: Boolean = false): ViewerGraph =
    Notation.drawnView(Notation.drawn(graph), hiddenIn(metadata), collapsedIn(metadata), openStacksIn(metadata), freeLayout)

  private def known(refs: Set[String]): Set[ElementId] =
    refs.flatMap(ElementRef.parse(_).toOption)
