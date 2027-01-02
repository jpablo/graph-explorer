package org.jpablo.graphexplorer.viewer.desktop

import org.jpablo.graphexplorer.gxcore.model.DiagramLayout

/** The unsaved work of a file that no view shows now: an edit of the source, a change of the layout, or both.
  *
  * A person can go from a file to a different diagram with no question. The view gives its unsaved work to the session
  * of the file ([[DesktopDocumentRegistry]]), and the next view of the file starts with it. The app asks about it only
  * when the window closes ([[DesktopClose]]).
  *
  * It always holds work: [[Draft.of]] gives no draft with two empty parts.
  */
final case class Draft private (source: Option[Draft.Source], layout: Option[Draft.Layout]) derives CanEqual:

  /** The draft with no source that the file `has` already. None when no work stays. */
  def without(has: String => Boolean): Option[Draft] = Draft.of(source.filterNot(edit => has(edit.text)), layout)

object Draft:

  def of(source: Option[Source], layout: Option[Layout]): Option[Draft] =
    Option.when(source.isDefined || layout.isDefined)(Draft(source, layout))

  /** An edit of the source. `format` is the name of its `DiagramFormat`. */
  final case class Source(text: String, format: String) derives CanEqual

  /** A change of the layout (ADR 0004).
    *
    * @param disk     the side file that the change started from. It is the base of the next write of the side file.
    * @param conflict the side file that a save found in place of `disk`, while the person did not choose
    */
  final case class Layout(layout: DiagramLayout, disk: DiskLayout, conflict: Option[DiskLayout]) derives CanEqual

/** The side file of a layout as the page knows it: the path of its diagram, the layout, the revision of its bytes
  * (`None`: no side file), and the reason when this build cannot read it.
  */
final case class DiskLayout(
    path:       String,
    layout:     DiagramLayout,
    revision:   Option[String],
    unreadable: Option[String] = None
) derives CanEqual
