package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.rightPanel.DotSourceTree.{Document, Field, FieldKind, Row}
import org.jpablo.graphexplorer.viewer.inspector.Focus
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.{Button, TextAreaField, TextAreaVariant, ghost, primary, tiny}
import org.scalajs.dom

import scala.collection.mutable

private[rightPanel] def SourceTreeView(state: ViewerState): HtmlElement =
  val expanded = mutable.Map.empty[Vector[Int], Boolean]

  sectionTag(
    idAttr     := "source-tree",
    aria.label := "DOT source tree",
    child <-- state.sourceText.signal.map: source =>
      DotSourceTree.parse(source) match
        case Right(document) => documentView(state, document, expanded)
        case Left(_) =>
          p(cls := "gx-source-tree-message", role := "status", "The DOT source has a syntax error. Use the text editor to fix it.")
  )

private def documentView(
    state:    ViewerState,
    document: Document,
    expanded: mutable.Map[Vector[Int], Boolean]
): HtmlElement =
  val editing = Var(Option.empty[Vector[Int]])
  val matches = state.inspector.focus.combineWithFn(state.fullGraph): (focus, graph) =>
    document.matches(focus.elementIds, graph)
  val branches    = mutable.Map.empty[Vector[Int], Var[Boolean]]
  val paths       = mutable.Map.empty[String, Vector[Int]]
  var clicked     = Option.empty[String]
  var scrollFrame = Option.empty[Int]

  def rowView(row: Row, path: Vector[Int]): HtmlElement =
    val branch = row.children.nonEmpty
    val open   = Var(expanded.getOrElse(path, row.initiallyOpen))
    if branch then branches(path) = open
    paths(row.key) = path

    val contents  = row.children.zipWithIndex.map((child, i) => rowView(child, path :+ i))
    val isValue   = row.field.exists(_.kind == FieldKind.Value)
    val isElement = row.field.isDefined && !isValue

    val disclosure =
      if branch then
        button(
          typ := "button",
          cls := "gx-source-tree-disclosure",
          aria.expanded <-- open.signal,
          aria.label := s"Toggle children of ${row.label}",
          i(cls <-- open.signal.map(shown => if shown then "bi-caret-down-fill" else "bi-caret-right-fill")),
          onClick --> { _ =>
            val next = !open.now()
            expanded(path) = next
            open.set(next)
          }
        )
      else span(cls := "gx-source-tree-disclosure", aria.hidden := true)

    val label =
      if isElement then
        button(
          typ := "button",
          cls := "gx-source-tree-label gx-source-tree-select",
          onClick --> { _ =>
            val ids = document.elements(row, state.fullGraphNow())
            if ids.nonEmpty then
              clicked = Some(row.key)
              state.inspector.moveTo(Focus.of(ids))
          },
          row.label
        )
      else
        span(cls := "gx-source-tree-label", cls("gx-source-tree-attribute") := isValue, row.label)

    val action = row.field.map: field =>
      val edit = s"Edit ${if isValue then row.label else field.kind.label.toLowerCase}"
      button(
        typ        := "button",
        cls        := (if isValue then "gx-source-tree-value" else "gx-source-tree-action"),
        title      := (if isValue then field.span.text(document.source) else edit),
        aria.label := edit,
        disabled <-- state.sourceLocked,
        onClick --> (_ => editing.set(Some(path))),
        if isValue then span(field.span.text(document.source)) else i(cls := "bi-pencil", aria.hidden := true)
      )
    val editor = editing.signal.map: current =>
      row.field.filter(_ => current.contains(path)).map: field =>
        fieldEditor(state, document, row, field, () => editing.set(None))

    div(
      div(
        cls := "gx-source-tree-row",
        cls("gx-source-tree-match") <-- matches.map(_.contains(row.key)).distinct,
        dataAttr("source-key") := row.key,
        disclosure,
        label,
        Option.when(isValue)(span(cls := "gx-source-tree-equals", "=")),
        action
      ),
      child.maybe <-- editor,
      Option.when(branch):
        div(cls := "gx-source-tree-children", cls("hidden") <-- open.signal.not, contents)
    )

  div(
    button(
      typ   := "button",
      cls   := "gx-source-tree-heading",
      title := "Select the diagram",
      onClick --> (_ => state.inspector.moveTo(Focus.Diagram)),
      document.heading
    ),
    document.rows.zipWithIndex.map((row, i) => rowView(row, Vector(i))),
    onUnmountCallback(_ => scrollFrame.foreach(dom.window.cancelAnimationFrame)),
    onMountBind: ctx =>
      matches.distinct --> { keys =>
        keys.iterator.flatMap(paths.get).flatMap(_.inits).foreach: path =>
          branches.get(path).foreach: open =>
            expanded(path) = true
            open.set(true)

        val preferred = clicked.filter(keys.contains)
        clicked = None
        scrollFrame.foreach(dom.window.cancelAnimationFrame)
        if keys.nonEmpty then
          scrollFrame = Some(dom.window.requestAnimationFrame: _ =>
            val root  = ctx.thisNode.ref
            val items = root.querySelectorAll(".gx-source-tree-match")
            val rows  = (0 until items.length).iterator.map(items(_)).toVector
            val first = preferred.flatMap(key => rows.find(_.getAttribute("data-source-key") == key)).orElse(rows.headOption)
            first.foreach: row =>
              val viewport = root.parentNode.asInstanceOf[dom.Element]
              val visible  = viewport.getBoundingClientRect()
              val bounds   = row.getBoundingClientRect()
              if bounds.top < visible.top then viewport.scrollTop += bounds.top - visible.top
              else if bounds.bottom > visible.bottom then viewport.scrollTop += bounds.bottom - visible.bottom)
      }
  )

private def fieldEditor(
    state:    ViewerState,
    document: Document,
    row:      Row,
    field:    Field,
    close:    () => Unit
): HtmlElement =
  val draft = Var(field.span.text(document.source))
  val error = Var(Option.empty[String])
  val label = if field.kind == FieldKind.Value then s"DOT value for ${row.label}" else field.kind.label
  val input = TextAreaField(
    TextAreaVariant.xs,
    rows       := 2,
    aria.label := label,
    disabled <-- state.sourceLocked,
    controlled(value <-- draft.signal, onInput.mapToValue --> draft.writer),
    onMountCallback(ctx => ctx.thisNode.ref.focus())
  )

  form(
    cls := "gx-source-tree-edit",
    input,
    div(
      cls := "flex gap-1",
      Button(typ := "submit", disabled <-- state.sourceLocked, "Save").tiny.primary,
      Button(typ := "button", onClick --> (_ => close()), "Cancel").tiny.ghost
    ),
    child.maybe <-- error.signal.map(_.map(message => p(role := "alert", message))),
    onSubmit.preventDefault --> { _ =>
      if !state.metadata.now().locked && state.sourceText.now() == document.source then
        document.replace(row, field, draft.now()) match
          case Left(message) => error.set(Some(message))
          case Right(next) =>
            if next != document.source then
              state.history.markGesture()
              state.sourceText.set(next)
            close()
    },
    onKeyDown.filter(_.key == "Escape").preventDefault.stopPropagation --> (_ => close())
  )
