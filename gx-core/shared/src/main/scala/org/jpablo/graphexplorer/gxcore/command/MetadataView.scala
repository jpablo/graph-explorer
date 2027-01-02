package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.settings.{Drawer, Drawing}

/** The parts of the metadata that change the drawing of a diagram: the hidden elements, the collapsed groups, the open
  * stacks, and the columns. The app, its thumbnails and `gx export` use this one rule, so they draw the same graph.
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
    Notation.drawnView(
      Notation.drawn(graph),
      hiddenIn(metadata),
      collapsedIn(metadata),
      openStacksIn(metadata),
      freeLayout,
      columns = drawsColumns(metadata, drawingOf(graph, metadata, freeLayout))
    )

  /** What draws the DOT diagram `graph`, outside of the 3D view. */
  private def drawingOf(graph: ViewerGraph, metadata: DiagramMetadata, freeLayout: Boolean): Drawing =
    val layout = graph.elements.graphAttributes.get(Layout).map(_.toString)
    Drawing.of(DiagramFormat.DOT, metadata.renderer, noGraph = false, manual = freeLayout, threeD = false, layout)

  /** The number of arrows that [[drawn]] of the same arguments leaves out because of the columns. */
  def detourCount(graph: ViewerGraph, metadata: DiagramMetadata, freeLayout: Boolean = false): Int =
    if !drawsColumns(metadata, drawingOf(graph, metadata, freeLayout)) then 0
    else
      val view = Notation.view(graph, hiddenIn(metadata), collapsedIn(metadata), openStacksIn(metadata))
      Notation.columnsOf(graph, view).fold(0)(_.hidden.size)

  /** True when the drawing `drawing` shows the columns that the person selected. Only the `dot` engine makes columns:
    * Mermaid, the 3D view, the Manual mode and each other engine draw each arrow.
    */
  def drawsColumns(metadata: DiagramMetadata, drawing: Drawing): Boolean =
    metadata.columns && drawing.drawer == Drawer.GraphvizPort

  private def known(refs: Set[String]): Set[ElementId] =
    refs.flatMap(ElementRef.parse(_).toOption)
