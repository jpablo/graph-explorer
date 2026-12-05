package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.domUtils.open
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.{Button, TextAreaField, TextAreaVariant, ghost, primary, tiny}
import org.scalajs.dom

import scala.collection.mutable

private val onDetailsToggle = eventProp[dom.Event]("toggle")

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
    document: DotSourceTree.Document,
    expanded: mutable.Map[Vector[Int], Boolean]
): HtmlElement =
  val editing = Var(Option.empty[Vector[Int]])
  val matches = state.inspector.focus.combineWithFn(state.fullGraph): (focus, graph) =>
    document.matches(focus.elementIds, graph)

  def rowView(row: DotSourceTree.Row, path: Vector[Int]): HtmlElement =
    val label    = span(cls := "gx-source-tree-label", row.label)
    val contents = row.children.zipWithIndex.map((child, i) => rowView(child, path :+ i))
    val key      = dataAttr("source-key") := row.key

    row.value match
      case Some(valueSpan) =>
        val token = valueSpan.text(document.source)
        val editor = editing.signal.map: current =>
          Option.when(current.contains(path)):
            valueEditor(state, document.source, row, token, () => editing.set(None))
        div(
          div(
            key,
            cls := "gx-source-tree-row",
            label.amend(cls := "gx-source-tree-attribute"),
            span(cls        := "gx-source-tree-equals", "="),
            button(
              typ        := "button",
              cls        := "gx-source-tree-value",
              title      := token,
              aria.label := s"Edit ${row.label}",
              disabled <-- state.sourceLocked,
              onClick --> (_ => editing.set(Some(path))),
              token
            )
          ),
          child.maybe <-- editor,
          Option.when(contents.nonEmpty)(div(cls := "gx-source-tree-children", contents))
        )
      case None if contents.nonEmpty =>
        detailsTag(
          open := expanded.getOrElse(path, row.initiallyOpen),
          onDetailsToggle --> { event =>
            val detail = event.target.asInstanceOf[dom.Element]
            expanded(path) = detail.hasAttribute("open")
          },
          summaryTag(key, cls := "gx-source-tree-row", label),
          div(cls             := "gx-source-tree-children", contents)
        )
      case None => div(key, cls := "gx-source-tree-row", label)

  div(
    div(cls := "gx-source-tree-heading", document.heading),
    document.rows.zipWithIndex.map((row, i) => rowView(row, Vector(i))),
    onMountBind: ctx =>
      matches.distinct --> { keys =>
        val root  = ctx.thisNode.ref
        val rows  = root.querySelectorAll("[data-source-key]")
        var first = Option.empty[dom.Element]
        for i <- 0 until rows.length do
          val row     = rows(i)
          val matched = keys.contains(row.getAttribute("data-source-key"))
          row.classList.toggle("gx-source-tree-match", matched)
          if matched then
            if first.isEmpty then first = Some(row)
            var branch = row.closest("details")
            while branch != null do
              branch.setAttribute("open", "")
              branch = branch.parentNode.asInstanceOf[dom.Element].closest("details")

        first.foreach: row =>
          val viewport = root.parentNode.asInstanceOf[dom.Element]
          val visible  = viewport.getBoundingClientRect()
          val bounds   = row.getBoundingClientRect()
          if bounds.top < visible.top then viewport.scrollTop += bounds.top - visible.top
          else if bounds.bottom > visible.bottom then viewport.scrollTop += bounds.bottom - visible.bottom
      }
  )

private def valueEditor(
    state:  ViewerState,
    source: String,
    row:    DotSourceTree.Row,
    token:  String,
    close:  () => Unit
): HtmlElement =
  val draft = Var(token)
  val error = Var(Option.empty[String])
  val field = TextAreaField(
    TextAreaVariant.xs,
    rows       := 2,
    aria.label := s"DOT value for ${row.label}",
    disabled <-- state.sourceLocked,
    controlled(value <-- draft.signal, onInput.mapToValue --> draft.writer),
    onMountCallback(ctx => ctx.thisNode.ref.focus())
  )

  form(
    cls := "gx-source-tree-edit",
    field,
    div(
      cls := "flex gap-1",
      Button(typ := "submit", disabled <-- state.sourceLocked, "Save").tiny.primary,
      Button(typ := "button", onClick --> (_ => close()), "Cancel").tiny.ghost
    ),
    child.maybe <-- error.signal.map(_.map(message => p(role := "alert", message))),
    onSubmit.preventDefault --> { _ =>
      if !state.metadata.now().locked && state.sourceText.now() == source then
        row.value.foreach: span =>
          DotSourceTree.replaceValue(source, span, draft.now()) match
            case Left(message) => error.set(Some(message))
            case Right(next) =>
              if next != source then
                state.history.markGesture()
                state.sourceText.set(next)
              close()
    },
    onKeyDown.filter(_.key == "Escape").preventDefault.stopPropagation --> (_ => close())
  )
