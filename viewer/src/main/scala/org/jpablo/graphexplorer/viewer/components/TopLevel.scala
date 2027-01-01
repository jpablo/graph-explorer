package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.leftPanel.{ElementsList, LeftPanel}
import org.jpablo.graphexplorer.viewer.components.nodeTable.NodeTablePane
import org.jpablo.graphexplorer.viewer.components.rightPanel.RightPanel
import org.jpablo.graphexplorer.viewer.components.svgCanvas.CanvasContainer
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.ConfirmDialog

/** The page of one diagram, with its own Library panel.
  *
  * An example uses this page. The diagram workspace (`AppRoutes`) uses the
  * same parts, but it keeps one Library panel for all its diagrams.
  */
def TopLevel(
    state:    ViewerState,
    router:   Router,
    commands: Commands,
    // Under the toolbar and above everything else: an ephemeral visit has to
    // announce itself before the reader invests edits in it.
    banner:   Option[Div] = None
): Div =
  val parts = DiagramParts(state, router, commands)
  TopLevelFrame(
    header = DiagramHeader(state, commands, banner),
    leftPanel = LeftPanel(state, router, commands, parts.elements),
    canvas = Seq(
      parts.canvas,
      CanvasBars(Val(DiagramView(state, commands)), state.settings3D, state.rendererOption.available)
    ),
    below = parts.nodeTable,
    rest = parts.rest
  )

/** The layout of the diagram page. The header is above. Under it, the left
  * panel, the canvas with its bars, and the right panel are in one row. The
  * part `below` is under the canvas, between the two side panels.
  *
  * The parts are modifiers, so the workspace can give `children <-- ...` for
  * the parts that change with the diagram.
  */
def TopLevelFrame(
    header:    Modifier[HtmlElement],
    leftPanel: HtmlElement,
    canvas:    Modifier[HtmlElement],
    below:     Modifier[HtmlElement],
    rest:      Modifier[HtmlElement]
): Div =
  div(
    idAttr := "top-level",
    header,
    div(
      // `gx-panes` names the row of the panes for a theme (theme-islands.scss).
      cls := "gx-panes flex flex-1 overflow-y-auto relative",
      leftPanel,
      // The bars are over the canvas. They are in this box and not in the
      // canvas area, because the canvas area belongs to one diagram.
      div(
        cls := "gx-center flex flex-col flex-1 min-w-0",
        div(cls := s"${CanvasBarsPlacement.stageClass} relative flex flex-1 min-w-0 min-h-0", canvas),
        below
      ),
      rest
    )
  )

/** One view of a diagram: its state and its commands.
  *
  * The diagram workspace gives the parts that it mounts one time (the toolbar,
  * the left panel, the bars of the canvas) a signal of this value. A part reads the current view
  * from that signal.
  */
final case class DiagramView(state: ViewerState, commands: Commands)

/** The parts above the canvas row that belong to one diagram: the toolbar and
  * the banners.
  */
def DiagramHeader(state: ViewerState, commands: Commands, banner: Option[Div]): Seq[HtmlElement] =
  Toolbar(state.displayTitle, commands, state) +: DiagramBanners(state, banner)

/** The banners of one diagram, under the toolbar. The diagram workspace mounts
  * one toolbar for all its diagrams, and these banners for each diagram.
  */
def DiagramBanners(state: ViewerState, banner: Option[Div]): Seq[HtmlElement] =
  banner.toSeq ++
    // Under any banner, and above the canvas: §7.3 requires an answer before
    // the edit or the file is lost, so it must not be somewhere to scroll to.
    Seq(DocumentConflictBanner(state))

/** The parts of the page that belong to one diagram. The diagram workspace
  * mounts the other parts one time for all its diagrams: the title bar, the
  * left panel, and the bars of the canvas.
  *
  * @param canvas   the canvas area.
  * @param elements the Elements list. It is a section of the left panel.
  * @param nodeTable the table of the nodes, below the canvas.
  * @param rest     the right panel and the dialogs.
  */
final case class DiagramParts(canvas: HtmlElement, elements: HtmlElement, nodeTable: HtmlElement, rest: Seq[HtmlElement])

object DiagramParts:
  /** `canvasArea` goes on the canvas area. The workspace puts the unmount
    * callback of the view there, because the canvas area stays per diagram.
    */
  def apply(
      state:      ViewerState,
      router:     Router,
      commands:   Commands,
      canvasArea: Modifier[HtmlElement] = emptyMod
  ): DiagramParts =
    DiagramParts(
      // The context strip OVERLAYS the canvas (absolute, inside this wrapper)
      // instead of occupying a layout row: appearing must not shift the canvas —
      // the push-down/snap-back on every selection was genuinely annoying. Scoped
      // to the canvas area, so it never covers the library panel.
      canvas = div(
        cls := "gx-canvas-pane relative flex flex-1 min-w-0",
        canvasArea,
        AttributesToolbar(state.displayTitle, commands, state),
        CanvasContainer(state, commands),
        NotationLegend(state.legend, state.legendOpen, state.diagramDarkColors.signal, () => state.fitSpaceChanged())
      ),
      elements = ElementsList(state),
      nodeTable = NodeTablePane(state),
      rest = Seq(
        RightPanel(state),
        HelpDialog(state.helpDialogOpen, commands),
        AboutDialog(state.aboutDialogOpen),
        PreferencesDialog(state),
        RenameDiagramDialog(state),
        InfoAlert(state.infoBus),
        EditLabelDialog(state),
        EditTitleDialog(state),
        EditXLabelDialog(state),
        EditCellDialog(state),
        NewNodeLabelDialog(state),
        NewGroupLabelDialog(state),
        UnsavedChangesDialog(state, router),
        // The question before "Delete hidden elements".
        ConfirmDialog(),
        ErrorAlert(state.errorBus, ReformatChoice(state))
      )
    )
