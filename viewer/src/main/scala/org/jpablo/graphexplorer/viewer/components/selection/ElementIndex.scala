package org.jpablo.graphexplorer.viewer.components.selection

import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds}

/** The selectable elements of one svg, by id.
  *
  * No code adds, removes or replaces an element of an svg after its render. The exit ghosts of a layout transition come
  * from the old svg, and they are not elements of the new one. Thus one scan of the svg is sufficient for its life, and
  * a search does not examine the drawing again.
  *
  * @param all
  *   the elements of the svg in the order of the render (see `SelectableElement.findAll`). The paint order of the
  *   selected arrows moves elements in the document later, and this order stays.
  */
final class ElementIndex(val all: Seq[SelectableElement]):

  /** An id can have more than one element: Mermaid draws a self-loop as three paths. */
  private lazy val byId: Map[ElementId, Seq[(SelectableElement, Int)]] =
    all.zipWithIndex.groupBy((element, _) => element.elementId)

  /** The elements with an id in `ids`, in the order of [[all]]. */
  def find(ids: ElementIds): Seq[SelectableElement] =
    ids.ids.toVector.flatMap(byId.getOrElse(_, Nil)).sortBy((_, at) => at).map((element, _) => element)

end ElementIndex
