package org.jpablo.graphexplorer.viewer.components.inspector

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.patch.DefaultPlace
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.{KindRows, VerticalAttributesView}
import org.jpablo.graphexplorer.viewer.graph.{DefaultTarget, RowSources}
import org.jpablo.graphexplorer.viewer.inspector.Focus
import org.jpablo.graphexplorer.viewer.models.GroupId
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.state.{DefaultsForm, InspectorPart, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{IconButtonTitled, Segment}

/** The values that each new node or arrow of a scope starts with: one `node [...]` or `edge [...]` statement of the DOT
  * source (ADR 0007). The rows are the rows of a node or of an arrow.
  *
  * A scope can have more than one such statement. Each one applies to the elements after it. The view shows one of them,
  * and the person selects it by its line.
  *
  * @param focus the focus whose tab shows the view
  * @param scope the group, or None for the diagram
  * @param index the statement in the scope
  */
private[inspector] def DefaultsView(
    state:  ViewerState,
    focus:  Focus,
    scope:  Option[GroupId],
    target: DefaultTarget,
    index:  Int
): HtmlElement =
  val form = DefaultsForm(state, scope, target)
  val (kind, noun, keyword) = target match
    case DefaultTarget.Node => (Kind.Node, "node", "node")
    case DefaultTarget.Edge => (Kind.Arrow, "arrow", "edge")
  val entry   = form.entry(index)
  val written = entry.map(_.exists(_.span.isDefined)).distinct
  val builder = RowBuilder(
    updates = form.updates(index),
    contexts = form.contexts(index),
    kind = kind,
    sources = entry.map(_.fold(RowSources.none)(_.sources)).distinct,
    ofStatement = true
  )

  div(
    cls := "gx-defaults",
    // An edit of the text can remove the statement that the view shows.
    form.entries --> (_.foreach(found =>
      if index >= found.size && found.nonEmpty then state.inspector.open(focus, InspectorPart.Defaults(target, found.size - 1))
    )),
    div(
      cls := "gx-defaults-head",
      p(
        cls   := "gx-defaults-note",
        title := s"A $noun with its own value keeps it.",
        text <-- form.entries.combineWithFn(written, form.reached(index)):
          case (Left(why), _, _)          => s"The source gives no place for these defaults: $why."
          case (Right(_), false, _)       => s"No $noun defaults here yet. The first value adds $keyword [...] to the source."
          case (Right(_), true, 0)        => s"No $noun uses these values now."
          case (Right(_), true, 1)        => s"1 $noun starts with these values."
          case (Right(_), true, elements) => s"$elements ${noun}s start with these values."
      ),
      div(
        cls := "gx-identity-actions",
        children <-- written.map: isWritten =>
          if !isWritten then Seq.empty
          else
            Seq(
              IconButtonTitled("bi-eraser", s"Remove these $noun defaults", cls := "gx-inspector-action")(form.reset(index)),
              sourceButton(form.entryNow(index).flatMap(_.span).foreach(state.showInSource))
            )
      )
    ),
    child.maybe <-- form.lines.map: lines =>
      Option.when(lines.size > 1):
        Segment[Int](
          name = "Statements",
          options = lines.zipWithIndex.map((line, i) => i -> s"Line $line"),
          selected = Signal.fromValue(index),
          onSelect = Observer(i => state.inspector.open(focus, InspectorPart.Defaults(target, i)))
        ).amend(cls := "gx-default-lines"),
    VerticalAttributesView(
      id = "inspector-rows",
      rows = KindRows.defaults(state, builder, target),
      // A click on "from ..." opens the earlier statement that gives the value.
      openDefault = Some: (row, statement) =>
        val place = form.entryNow(index).flatMap(_.places.get(row))
        state.inspector.openDefault(place.getOrElse(DefaultPlace(statement.scope, statement.target)))
    )
  )
