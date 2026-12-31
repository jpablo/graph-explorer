package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidShapeAttr
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*

/** The source commands of a write of attribute rows (D1).
  *
  * A form of rows reads one `AttributeUpdates` map: the selection toolbar, the Diagram panel, and the rows of a table
  * cell. A row write gives a new map, with the changed rows. These functions give the commands that make the same
  * change as the write of the new map through the lens of the form. The viewer runs these commands in one edit
  * (`SourceCommandRunner.commandForm`). `AttributeFormsSpec` compares the two writes.
  */
object AttributeForms:

  /** The commands of a write of the selection toolbar: `next` is the new map of the rows of `targets`.
    *
    * The map of the toolbar also has the values that the CSS of a Mermaid text gives to an element
    * (`AttributesOps.getAttributesUpdatesById`). Thus the change is the difference from the values that the rows of each
    * target read ([[ViewerGraph.rowValues]]). A value that the rows only carry over is not a change, so the element does
    * not get it as its own value. The reset of a value of the style line is a change: the write removes the declaration
    * (`AttributesOps.updateAttributes`).
    *
    * A `Multiple` value keeps the value of each element, so it is not a change. The shape and the kept Mermaid name
    * of the shape go together: a new shape with no kept name removes the kept name (`MermaidShapes.forWrite`).
    */
  def elements(graph: ViewerGraph, targets: Set[ElementId], next: AttributeUpdates): Vector[SourceCommand] =
    val before = graph.rowValues(ElementIds(targets))
    def changes(key: AttributeId, status: AttrValueWithStatus): Boolean = status match
      case AttrStatus.Single(v) => before.exists(a => !a.get(key).contains(v))
      case AttrStatus.Missing   => before.exists(_.values.contains(key))
      case AttrStatus.Multiple  => false
    val changed = next.statuses.collect { case (key, status) if changes(key, status) => key }.toSet
    val keys =
      if changed.exists(ShapeKeys.contains) then changed ++ ShapeKeys.filter(next.statuses.contains) else changed
    val list = changeList(next, keys)
    if targets.isEmpty || list.isEmpty then Vector.empty else Vector(SourceCommand.ChangeAttributes(targets, list))

  /** The commands of a write of the Diagram panel: `next` is the new map of the graph attributes. */
  def diagram(graph: ViewerGraph, next: AttributeUpdates): Vector[SourceCommand] =
    changesFrom(AttributesOps.diagramAttributesUpdates.get(graph), next).map:
      case AttributeChange.Put(attribute, value, html) => SourceCommand.SetDiagramAttribute(attribute, value, html)
      case AttributeChange.Remove(attribute)           => SourceCommand.RemoveDiagramAttribute(attribute)

  /** The commands of a write of the rows of the cell at `path` of the table of `node`: `next` is the new map of the
    * attributes of the cell. A cell attribute is a string, so a change keeps only the text of a value.
    */
  def cell(graph: ViewerGraph, node: NodeId, path: List[Int], next: AttributeUpdates): Vector[SourceCommand] =
    val before = graph.cellAttributesUpdates(node, path).getOrElse(AttributeUpdates())
    changesFrom(before, next).map:
      case AttributeChange.Put(attribute, value, _) => SourceCommand.SetCellAttribute(node, path, attribute, value)
      case AttributeChange.Remove(attribute)        => SourceCommand.RemoveCellAttribute(node, path, attribute)

  /** The keys of the shape of a Mermaid node: the DOT shape and the kept Mermaid name. */
  private val ShapeKeys: Set[AttributeId] = Set(Shape.attrId, MermaidShapeAttr)

  /** The rows of `next` that differ from `before`. A `Multiple` value is not a change. */
  private def changesFrom(before: AttributeUpdates, next: AttributeUpdates): Vector[AttributeChange] =
    def changes(key: AttributeId, status: AttrValueWithStatus): Boolean = status match
      case AttrStatus.Single(_) => !before.statuses.get(key).contains(status)
      case AttrStatus.Missing   => before.statuses.get(key).exists(_ != AttrStatus.Missing)
      case AttrStatus.Multiple  => false
    changeList(next, next.statuses.collect { case (key, status) if changes(key, status) => key }.toSet)

  /** The changes of `next` for the attributes `keys`, in the order of `next`. */
  private def changeList(next: AttributeUpdates, keys: Set[AttributeId]): Vector[AttributeChange] =
    next.statuses.iterator.collect {
      case (key, AttrStatus.Single(v)) if keys(key) => AttributeChange.put(key.value, v)
      case (key, AttrStatus.Missing) if keys(key)   => AttributeChange.Remove(key.value)
    }.toVector
