package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.*

/** The button of the title bar that opens and closes the right panel. It is the mirror of the button of the left panel.
  *
  * The panel itself has the words that select its section ([[RightPanelSegment]]). This button opens the last section
  * that the panel showed. The last section is a value of this button, because the state of a closed panel does not have
  * it.
  *
  * The title bar of the diagram workspace mounts the button one time, and gives it the views one after the other in
  * `views`. The values come from the current view through one `flatMapSwitch`. A click reads the view at the time of
  * the click.
  */
def RightPanelToggle(views: Signal[ViewerState]): Div =
  val lastOpen = Var(RightPanelSection.inspector)
  // The active section, and true when the source has an error.
  val panel: Signal[(RightPanelSection, Boolean)] =
    views.flatMapSwitch: state =>
      state.rightPanelActiveSection.signal.combineWith(state.editorNotice.signal.map(_.exists(_.isError)))
  val isOpen = panel.map(_._1.isVisible).distinct
  Tooltip(
    text = "Toggle the right panel",
    // The button is at the right edge of the window. An end-aligned bubble stays on the screen.
    cls := TooltipPos.bottomEnd,
    panel.map(_._1).distinct --> (section => if section.isVisible then lastOpen.set(section)),
    button(
      idAttr     := "toggle-right-panel",
      cls        := "gx-icon-btn",
      typ        := "button",
      aria.label := "Toggle the right panel",
      cls("active") <-- isOpen,
      i(
        cls := "bi-layout-sidebar-reverse",
        // An error of the source shows here while the panel does not show the source.
        cls("text-error") <-- panel.map((section, isError) => isError && section != RightPanelSection.sources)
      ),
      onClick(_.sample(views)) --> (state =>
        state.rightPanelActiveSection.update: current =>
          if current.isVisible then RightPanelSection.none else lastOpen.now()
      )
    )
  )

/** The words at the top of the right panel: Inspector and Source. */
def RightPanelSegment(state: ViewerState): Div =
  Segment(
    name = "Section of the right panel",
    options = Seq(
      RightPanelSection.inspector -> "Inspector",
      RightPanelSection.sources ->
        span("Source", cls("text-error") <-- state.editorNotice.signal.map(_.exists(_.isError)))
    ),
    selected = state.rightPanelActiveSection.signal,
    onSelect = state.rightPanelActiveSection.writer
  )
