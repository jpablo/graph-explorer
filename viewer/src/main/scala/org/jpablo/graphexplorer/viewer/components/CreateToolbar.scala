package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidShapes
import org.jpablo.graphexplorer.viewer.components.attributes.previews.{MermaidShapePreview, ShapePreview}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.minimal.defaultNodeTheme
import org.jpablo.graphexplorer.viewer.settings.{Drawer, NewNodeShapes}
import org.jpablo.graphexplorer.viewer.widgets.*
import org.jpablo.graphexplorer.viewer.widgets.Icons.*
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.MenuOption
import org.scalajs.dom.svg.SVG

/** The bar of the actions on the drawing, at the bottom center of the canvas: New node, Add, Select and Actions. Its
  * menus open above it.
  *
  * The diagram workspace mounts this bar one time, and gives it the views one after the other in `views`, as for the
  * title bar ([[Toolbar]]).
  */
def CreateToolbar(views: Signal[DiagramView]): Div =
  import ViewMenu.ViewAction

  /** A tooltip that reads its text from the current view. The text is the
    * same for each view, so `distinct` keeps the DOM as it is.
    */
  def viewTip(tip: DiagramView => String): Signal[String] = views.map(tip).distinct

  def shapePreview(shape: Shape): ReactiveSvgElement[SVG] | String =
    ShapePreview(shape, 16).map(_()).getOrElse(shape.toString)

  val defaultShapePreview: ReactiveSvgElement[SVG] | String =
    shapePreview((defaultNodeTheme.getAs(Shape): Shape))

  /** The preview of a shape of the menu of a new node: the Graphviz preview, or the Mermaid preview of a figure. When
    * Mermaid draws a DOT source (`mermaid`), a Graphviz shape shows the figure that Mermaid draws for it.
    */
  def entryPreview(e: NewNodeShapes.Entry, mermaid: Boolean): ReactiveSvgElement[SVG] | String = e match
    case NewNodeShapes.Entry.Graphviz(shape) =>
      val figure = Option.when(mermaid)(MermaidShapes.shownShape(Some(shape.toString), rounded = false, None)).flatten
      figure.flatMap(f => MermaidShapePreview(f.name, 16)).map(_()).getOrElse(shapePreview(shape))
    case NewNodeShapes.Entry.Mermaid(figure) => MermaidShapePreview(figure, 16).map(_()).getOrElse(figure)

  def entryName(e: NewNodeShapes.Entry): String = e match
    case NewNodeShapes.Entry.Graphviz(shape) => shape.toString
    case NewNodeShapes.Entry.Mermaid(figure) => figure

  // The shapes that the shape palette of the current view offers (ADR 0005): Graphviz shapes for a DOT source, Mermaid
  // figures for a Mermaid flowchart that Mermaid draws. A click reads the view.
  val shapePreviews: Signal[Seq[MenuEntry[ViewAction]]] =
    views.flatMapSwitch: view =>
      view.state.settingsDrawing.combineWithFn(view.state.settingsLanguage)((d, l) => (d, NewNodeShapes.offered(d, l))).distinct.map:
        (d, entries) =>
          entries.map: e =>
            MenuOption(
              elem = entryPreview(e, d.drawer == Drawer.Mermaid),
              value = (view: DiagramView) => view.state.createNodeMaybePrompt(e.attributes),
              description = Some(entryName(e))
            )

  div(
    idAttr := "create-toolbar",
    cls    := "floating-toolbar",
    div(
      cls := "gx-new-node flex flex-none items-center",
      // A command with no effect hides (ADR 0005, "Commands"). Examples: a render-only diagram has no graph, and a
      // source that does not parse has only a placeholder graph. The menu of shapes adds a node too, so it hides
      // with the button.
      display <-- views
        .flatMapSwitch(v => v.commands.offerInputs.map((s, c) => v.commands.all.newNode.offered(s, c)))
        .distinct
        .map(if _ then "" else "none"),
      Tooltip(
        viewTip(_.commands.all.newNode.labelWithShortcut),
        cls := TooltipPos.top,
        Button(
          cls := "gap-1 pl-1",
          i(cls := "bi bi-plus"),
          defaultShapePreview match
            case svg: ReactiveSvgElement[SVG] => span(svg)
            case str: String                  => span(str)
          ,
          onClick(_.sample(views)) --> (_.commands.all.newNode.execute())
        ).tiny.ghost
      ),
      // --- extra options ---
      Dropdown(
        title = aria.label := "New node with a shape",
        options = shapePreviews,
        onPick = ViewMenu.onCurrentView(views),
        icon = i().threeDotsVertical,
        join = true,
        place = MenuPlace.aboveCenter,
        layout = MenuLayout.Pictures(5)
      ).amend(cls := "ml-[-1px]")
    ),
    Dropdown(
      title = span("Add"),
      options = ViewMenu.offered(views)(_.sections.add),
      onPick = ViewMenu.onCurrentView(views),
      place = MenuPlace.above
    ),
    Dropdown(
      title = span("Select"),
      options = ViewMenu.offered(views)(_.sections.select),
      onPick = ViewMenu.onCurrentView(views),
      place = MenuPlace.above
    ),
    Dropdown(
      title = span("Actions"),
      options = ViewMenu.offered(views)(_.sections.actions),
      onPick = ViewMenu.onCurrentView(views),
      place = MenuPlace.above
    )
  )
