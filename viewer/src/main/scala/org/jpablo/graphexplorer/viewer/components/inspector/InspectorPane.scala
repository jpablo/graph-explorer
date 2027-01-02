package org.jpablo.graphexplorer.viewer.components.inspector

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.patch.DefaultPlace
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidLabelText
import org.jpablo.graphexplorer.viewer.components.attributes.views.{DiagramAboutView, KindRows, VerticalAttributesView}
import org.jpablo.graphexplorer.viewer.formats.dot.{LabelSummary, LabelSyntax}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.{DefaultTarget, ViewerGraph}
import org.jpablo.graphexplorer.viewer.inspector.{Focus, FocusPath}
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId}
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.state.{InspectorPart, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{IconButtonTitled, Segment}

/** The inspector of the focus (design D5 in `docs/structure-editor/analysis.md`): a section of the right panel, with
  * the full height of the panel. The Elements list is in the left panel (design M.20).
  *
  *   - The path at the top shows the focus: `Diagram › group › node`, or `Diagram › arrow`. A click on a step above
  *     the focus moves the focus up. The steps below the focus stay, and a click on one moves the focus down again.
  *   - Under the path: the identity of the focus (its kind, its id and its label).
  *   - Then the attribute rows of the kind of the focus ([[KindRows]]), with the rules of ADR 0005. A row with no
  *     effect hides. Each write sends a source command (D1), and on a DOT source it changes only the text of the
  *     statements that it touches (D2).
  *
  * The pane shows the model, not the syntax. Thus it is the same for a DOT source and for a Mermaid flowchart.
  *
  * With no selection, the focus is the diagram: the rows of the diagram (the rows of the old Diagram panel) and the
  * section "About".
  *
  * Each row says where its value comes from: an own value has a dot, and a value of a default statement or of the notation
  * has a line of text, for example "from Front". A click on the line opens the defaults there (ADR 0007). The diagram and a
  * group of a DOT source have tabs for these defaults ([[DefaultsView]]).
  *
  * A selection of several elements of one kind shows the rows of the kind, and a write goes to each element, as in
  * the selection toolbar. A selection of elements of different kinds shows no rows: it lists the elements, and a click
  * on one selects it.
  *
  * The part below the path is the body. A selection makes a new body only while the pane shows ([[bodyFocus]]). The path
  * is always in the page, because it keeps the steps of the earlier selections only while a view observes it.
  *
  * @param shown true while the section of the pane shows
  */
def InspectorPane(state: ViewerState, shown: Signal[Boolean] = Val(true)): HtmlElement =
  div(
    idAttr     := "inspector",
    cls        := "gx-inspector",
    role       := "region",
    aria.label := "Inspector",
    navTag(
      cls        := "gx-focus-path",
      aria.label := "Focus path",
      children <-- state.inspector.crumbs.map(crumbs => crumbViews(state, crumbs))
    ),
    // Keyed on the FOCUS alone, not on the graph. A row write changes the graph, and a rebuild at each write destroys
    // the control that the person uses (see `AttributesToolbar`). The rows read the live graph on their own.
    child.maybe <-- state.inspector.focus
      .combineWith(shown)
      .scanLeft((focus, isShown) => bodyFocus(None, focus, isShown)):
        case (body, (focus, isShown)) => bodyFocus(body, focus, isShown)
      .distinct
      .map(_.map(focusView(state, _)))
  )

/** The focus of the next body of the pane, or None for no body.
  *
  * A pane that shows has the body of the current focus. A hidden pane keeps its body only while the focus of the body is
  * the current focus. Thus a hidden body is never for an element that is gone, and it keeps its scroll.
  *
  * @param body the focus of the body that the pane has now
  */
private[inspector] def bodyFocus(body: Option[Focus], current: Focus, shown: Boolean): Option[Focus] =
  if shown then Some(current) else body.filter(_ == current)

/** The steps of the path, with a separator between two steps. */
private def crumbViews(state: ViewerState, crumbs: Vector[FocusPath.Crumb]): Seq[HtmlElement] =
  crumbs.zipWithIndex.flatMap: (crumb, i) =>
    val separator = Option.when(i > 0)(span(cls := "gx-crumb-sep", aria.hidden := true, "›"))
    separator.toSeq :+ crumbView(state, crumb)

private def crumbView(state: ViewerState, crumb: FocusPath.Crumb): HtmlElement =
  crumb.place match
    case FocusPath.Place.Focus =>
      span(cls := "gx-crumb gx-crumb-focus", aria.current := "location", title := crumb.name, crumb.name)
    case place =>
      val (move, below) = if place == FocusPath.Place.Above then ("up", false) else ("down", true)
      button(
        typ := "button",
        cls := "gx-crumb",
        cls("gx-crumb-below") := below,
        title := s"Move the focus $move to ${crumb.name}",
        onClick --> (_ => state.inspector.moveTo(crumb.step)),
        crumb.name
      )

private def focusView(state: ViewerState, focus: Focus): HtmlElement =
  focus match
    case Focus.Diagram =>
      partsView(state, focus, Kind.Diagram, child <-- state.fullGraph.combineWithFn(state.currentFormat)(diagramIdentity)): () =>
        Seq(
          VerticalAttributesView(id = "inspector-rows", rows = KindRows.diagram(state), openDefault = Some((_, _) => ())),
          // The tags and the notes of the diagram.
          DiagramAboutView(state)
        )

    case Focus.Element(id) =>
      val kind = Focus.kindOf(id)
      partsView(state, focus, kind, child <-- state.fullGraph.map(g => elementIdentity(g, id))): () =>
        Seq(elementRows(state, kind, Set(id)))

    case Focus.Several(ids) =>
      div(
        cls := "gx-inspector-body",
        focus.kind match
          case Some(kind) =>
            Seq(
              identityView(kind, span(cls := "gx-identity-id", FocusPath.countText(ids)), resetButton(state, focus)),
              memberList(state, ids),
              elementRows(state, kind, ids)
            )
          case None =>
            Seq(
              div(cls := "gx-identity", span(cls := "gx-identity-id", FocusPath.countText(ids))),
              memberList(state, ids),
              p(
                cls := "gx-inspector-note",
                "The elements are of different kinds. Select elements of one kind to change their values."
              )
            )
      )

/** The view of one focus: its identity, the tabs of its parts, and the part that is open.
  *
  * The identity and the tabs stay when the part changes. Thus the tab that the person clicked keeps the keyboard focus.
  */
private def partsView(state: ViewerState, focus: Focus, kind: Kind, identity: Modifier[HtmlElement])(
    values: () => Seq[HtmlElement]
): HtmlElement =
  val part = state.inspector.part(focus)
  val scope = focus match
    case Focus.Diagram                => Some(None)
    case Focus.Element(id: GroupId)   => Some(Some(id))
    case Focus.Element(_) | Focus.Several(_) => None
  val isDot = state.currentFormat.map(_ == DiagramFormat.DOT).distinct
  val ownActions = Seq(
    Option.when(focus.elementIds.nonEmpty)(
      IconButtonTitled("bi-pencil", "Edit the label", cls := "gx-inspector-action")(state.editingElementV.set(focus.elementIds.headOption))
    ),
    Option.when(focus.elementIds.nonEmpty)(resetButton(state, focus))
  ).flatten
  val showSource = sourceButton(state.inspector.showInSource(focus))
  div(
    cls := "gx-inspector-body",
    identityView(
      kind,
      identity,
      // A default has its own actions, beside its text.
      children <-- part.combineWithFn(isDot): (shown, dot) =>
        if shown == InspectorPart.Values then ownActions ++ Option.when(dot)(showSource) else Seq.empty
    ),
    scope.map(_ => child.maybe <-- isDot.map(Option.when(_)(partTabs(state, focus, part)))),
    children <-- part.map:
      case InspectorPart.Values                  => values()
      case InspectorPart.Defaults(target, index) => scope.toSeq.map(DefaultsView(state, focus, _, target, index))
  )

/** The tabs of a focus with defaults: its own values, the defaults of its nodes and the defaults of its arrows. */
private def partTabs(state: ViewerState, focus: Focus, part: Signal[InspectorPart]): HtmlElement =
  Segment[Option[DefaultTarget]](
    name = "Parts",
    options = Seq(
      None                     -> "Values",
      Some(DefaultTarget.Node) -> "Node defaults",
      Some(DefaultTarget.Edge) -> "Arrow defaults"
    ),
    selected = part.map:
      case InspectorPart.Values              => None
      case InspectorPart.Defaults(target, _) => Some(target)
    ,
    onSelect = Observer(tab => state.inspector.open(focus, tab.fold(InspectorPart.Values)(InspectorPart.Defaults(_))))
  ).amend(cls := "gx-part-tabs")

/** The rows of the elements `ids` of one kind. */
private def elementRows(state: ViewerState, kind: Kind, ids: Set[ElementId]): HtmlElement =
  VerticalAttributesView(
    id = "inspector-rows",
    rows = KindRows.of(state, kind, ElementIds(ids)),
    openDefault = Some: (row, statement) =>
      val graph = state.fullGraphNow()
      val index = ids.iterator.flatMap(graph.defaultIndexOf(_, row)).nextOption().getOrElse(0)
      state.inspector.openDefault(DefaultPlace(statement.scope, statement.target, index))
  )

/** The line of the identity: a chip with the kind, the identity, and the actions of the focus. */
private def identityView(kind: Kind, identity: Modifier[HtmlElement], actions: Modifier[HtmlElement]*) =
  div(
    cls := "gx-identity",
    dataAttr("gx-kind") := kind.noun,
    span(cls := "badge badge-xs badge-soft badge-primary gx-kind-chip", kind.noun),
    div(cls := "gx-identity-text", identity),
    div(cls := "gx-identity-actions", actions)
  )

/** The button that shows the statement of a focus in the source. */
private[inspector] def sourceButton(show: => Unit): HtmlElement =
  IconButtonTitled("bi-code-slash", "Show in source", cls := "gx-inspector-action")(show)

/** The id of an element, and its label when the label is not the id. */
private def elementIdentity(graph: ViewerGraph, id: ElementId): HtmlElement =
  val idText = FocusPath.idText(graph, id)
  val name   = FocusPath.elementName(graph, id)
  div(
    span(cls := "gx-identity-id", title := idText, idText),
    Option.when(name != idText)(div(cls := "gx-identity-label", title := name, name))
  )

/** The name of the diagram in the source (`digraph payments`), and its title. A diagram with neither shows
  * "Untitled".
  *
  * Only a DOT source gives a name. The graph of a Mermaid flowchart has an id that the app gives, not the person.
  *
  * The title is one line of the text that the canvas draws. Mermaid draws a title as plain text, thus `&amp;` stays.
  */
private def diagramIdentity(graph: ViewerGraph, format: DiagramFormat): HtmlElement =
  val name = Some(graph.id).filter: id =>
    format == DiagramFormat.DOT && id.nonEmpty && id != ViewerGraph.defaultName
  val stored = graph.elements.graphAttributes.get(Label).getOrElse(AttrValue.empty)
  val heading = LabelSyntax.title(format) match
    case LabelSyntax.MermaidTitle =>
      LabelSummary.shortText(MermaidLabelText.titleFromStored(stored.toString))
    case LabelSyntax.Plain | LabelSyntax.Record | LabelSyntax.Mermaid =>
      LabelSummary.short(stored)
  div(
    span(cls := "gx-identity-id", name.orElse(Option.when(heading.nonEmpty)(heading)).getOrElse("Untitled")),
    Option.when(name.isDefined && heading.nonEmpty)(div(cls := "gx-identity-label", title := heading, heading))
  )

/** The elements of a selection of several elements. A click on one selects only it. */
private def memberList(state: ViewerState, ids: Set[ElementId]): HtmlElement =
  div(
    cls := "gx-member-list",
    children <-- state.fullGraph.map: graph =>
      ids.toSeq.sortBy(id => FocusPath.idText(graph, id)).map: id =>
        val name = FocusPath.elementName(graph, id)
        button(
          typ   := "button",
          cls   := "badge badge-sm badge-soft gx-member",
          title := s"Select only ${name}",
          onClick --> (_ => state.inspector.moveTo(Focus.Element(id))),
          name
        )
  )

/** The button that removes each value of the focus except the label (`ResetAttributes`). */
private def resetButton(state: ViewerState, focus: Focus): HtmlElement =
  IconButtonTitled("bi-eraser", "Reset all attributes", cls := "gx-inspector-action")(state.inspector.reset(focus))
