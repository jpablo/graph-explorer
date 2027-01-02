package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputElement
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ArrowPort, NodeId}
import org.jpablo.graphexplorer.viewer.settings.SelectionEffect
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint
import org.jpablo.graphexplorer.viewer.state.{CellChoice, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{Dropdown, MenuChoice, MenuEntry, MenuPlace}

/** The cells that one end of the selected arrows can attach to, and the cell where the end is now.
  *
  * @param cells   the cells of the end node, in the order of the label
  * @param current the value of the current option: the key of a cell ([[CellChoice.key]]), [[ArrowEndCells.wholeNode]],
  *                or the port name when no cell has it. It is `None` when the selected arrows attach at different cells.
  */
final case class ArrowEndCells(cells: Vector[CellChoice], current: Option[String]) derives CanEqual:

  /** The options of the row: the whole node, then one option for each cell. Each option is a value and a text. */
  def options: Vector[(String, String)] =
    (ArrowEndCells.wholeNode -> ArrowEndCells.wholeNodeText) +: cells.map(c => c.key -> ArrowEndCells.textOf(c))

  /** The text of the current option. */
  def currentText: String =
    current.fold("Multiple"): value =>
      options.collectFirst { case (`value`, text) => text }.getOrElse(value)

object ArrowEndCells:

  /** The value of the option that attaches the end to the whole node. */
  val wholeNode = "node"

  val wholeNodeText = "Whole node"

  /** The text of the option of a cell: the text of the cell, or its path when the cell has no text. */
  def textOf(c: CellChoice): String = if c.text.nonEmpty then c.text else s"Cell ${c.key}"

  /** The path of the cell of the option `value`, or `None` for the whole node. */
  def pathOf(value: String): Option[List[Int]] =
    if value == wholeNode then None
    else
      val parts = value.split('.').toList.map(_.toIntOption)
      Option.when(parts.nonEmpty && parts.forall(_.isDefined))(parts.flatten)

  /** The cells of the end `end` of the arrows `arrowIds` in `g`. The result is `None` when the diagram does not have
    * each arrow, when the arrows have different end nodes, or when the end node has no cells.
    */
  def of(
      g:        ViewerGraph,
      arrowIds: Set[ArrowId],
      end:      ArrowEndpoint,
      cellsOf:  (ViewerGraph, NodeId) => Vector[CellChoice]
  ): Option[ArrowEndCells] =
    val arrows = arrowIds.toSeq.flatMap(g.arrows.get)
    val nodes  = arrows.map(a => if end.isSource then a.source else a.target).distinct
    if arrows.isEmpty || arrows.size != arrowIds.size || nodes.size != 1 then None
    else
      val cells = cellsOf(g, nodes.head)
      Option.when(cells.nonEmpty):
        val values = arrows.map(a => valueOf(cells, drawnPort(a, end))).distinct
        ArrowEndCells(cells, Option.when(values.size == 1)(values.head))

  private def drawnPort(a: Arrow, end: ArrowEndpoint): ArrowPort =
    if end.isSource then a.drawnSourceArrowPort else a.drawnTargetArrowPort

  private def valueOf(cells: Vector[CellChoice], port: ArrowPort): String =
    port.cell.fold(wholeNode)(name => cells.find(_.port.contains(name)).fold(name)(_.key))

/** The Tail cell row (`end` is the source) or the Head cell row (`end` is the target) of the Arrow ends card.
  *
  * The row is not a DOT attribute: the cell is a part of the `tailport` or the `headport` attribute. A choice changes
  * that part, and keeps the compass point (`ViewerState.setArrowEndCell`). The row hides when the end node has no
  * cells, when the selected arrows have different end nodes, and when the side rows have no effect (`effect`, ADR
  * 0005), for example when Mermaid draws the diagram.
  */
def arrowEndCellRow(
    state:    ViewerState,
    arrowIds: Set[ArrowId],
    end:      ArrowEndpoint,
    effect:   Signal[SelectionEffect]
): InputElement =
  val (attr, name) = if end.isSource then ("tailcell", "Tail cell") else ("headcell", "Head cell")
  val cells =
    state.fullGraph.map(g => ArrowEndCells.of(g, arrowIds, end, state.recordCells.cellChoicesIn)).distinct
  val hidden = cells.combineWithFn(effect)((c, e) => c.isEmpty || !e.effect.applies).distinct
  InputElement(
    div(
      cls                 := "attr-row",
      dataAttr("gx-attr") := attr,
      div(cls := "flex items-center justify-start text-nowrap", div(title := name, name)),
      span(
        cls := "attr-value",
        Dropdown[String](
          title = emptyMod,
          options = cells.map: c =>
            c.fold(Vector.empty)(_.options).map((value, text) => MenuEntry.MenuOption(text, value, Some(text))),
          onPick = _ --> (value => state.setArrowEndCell(arrowIds, end, ArrowEndCells.pathOf(value))),
          icon = child <-- cells.map(c => span(c.fold("")(_.currentText))),
          optionKey = Some(identity),
          place = MenuPlace.belowFit,
          choice = Some(
            MenuChoice(
              name = name,
              valueName = cells.map(_.fold("")(_.currentText)),
              isCurrent = cells.map(c => (value: String) => c.exists(_.current.contains(value)))
            )
          )
        )
      )
    ),
    hidden = hidden
  )
