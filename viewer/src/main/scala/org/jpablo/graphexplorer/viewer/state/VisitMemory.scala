package org.jpablo.graphexplorer.viewer.state

/** The place of the canvas: what it shows, and the Auto setting of the zoom bar. With Auto on, the next layout fits the
  * diagram again, so the transform has an effect only with Auto off.
  */
final case class CanvasPlace(transform: CanvasTransform, autoFit: Boolean) derives CanEqual

/** What a view leaves for the next view of the same diagram. It is a plain value: it holds no view and no subscription.
  *
  * @param example the state of an example. An example has no store, so its edits are only here. None for a diagram of the
  *                library and for a file: the library keeps the one, and `DesktopDocumentRegistry` keeps the unsaved work
  *                of the other.
  */
final case class LeftVisit(canvas: CanvasPlace, steps: UndoOps.Saved, example: Option[DiagramSnapshot])

/** The places that a person left in this window.
  *
  * Before this, each open of a diagram started with a fit and with no undo steps. Thus a person who went back and forth
  * between two diagrams lost their place each time.
  *
  * The window has one value (`AppRoutes`). It is in memory only, and it keeps the last `limit` diagrams, because the undo
  * steps hold many copies of a source.
  */
final class VisitMemory(limit: Int = 10):

  /** The last visit is the first one. */
  private var visits = Vector.empty[(ViewTarget, LeftVisit)]

  def remember(target: ViewTarget, left: LeftVisit): Unit =
    visits = ((target -> left) +: visits.filterNot(_._1 == target)).take(limit)

  def recall(target: ViewTarget): Option[LeftVisit] =
    visits.collectFirst { case (`target`, left) => left }
