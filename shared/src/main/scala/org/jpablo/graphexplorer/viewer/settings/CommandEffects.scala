package org.jpablo.graphexplorer.viewer.settings

/** When each command of the app has an effect (ADR 0005, "Commands"). The commands (`Commands` in the viewer) take
  * their rules from here, so that a test on the JVM can check them (`CommandEffectsSpec`). The `isVisible` function of
  * a command keeps the rules of the selection.
  */
object CommandEffects:
  import CommandRule.*

  /** A command that reads or changes the graph. A render-only diagram has no graph. */
  val graph: CommandRule = hasGraph

  private val positions = not3D("The 3D view places the nodes with its own layout.")

  /** Freeze stores the places and sets the Manual mode. In the Manual mode it changes nothing. With Mermaid as the
    * selected renderer of a manual layout, the mode is `Auto`, and Freeze removes the selection of the renderer.
    */
  val freeze: CommandRule =
    hasGraph && positions && notManualMode("The diagram is already in the Manual mode.")

  /** Arrange removes the stored layout. It has an effect only when the stored layout is manual. */
  val arrange: CommandRule =
    hasGraph && positions && manualLayout("The diagram is not in the Manual mode.")

  /** The columns of a call graph put each function in the column of its distance from the focus. The switch of the Diagram
    * panel has the same rule.
    */
  val columns: CommandRule =
    hasGraph && drawnByDot("Only the Hierarchical engine makes columns.") && graphHas(_.columns, "The diagram shows no focus of a call graph.")

  /** A nudge moves the selected nodes of a manual layout. With a renderer that does not use the positions, it shows
    * why (as a drag does).
    */
  val nudge: CommandRule =
    hasGraph && positions && manualLayout("Only the Manual mode moves a node by a step.")

  /** Match width writes `width`. A Mermaid flowchart does not keep it. */
  val matchWidth: CommandRule =
    hasGraph && inLanguages("A Mermaid flowchart does not keep the width of a node.", Language.Dot)

  val selectAll: CommandRule =
    hasGraph && graphHas(f => f.nodes || f.arrows || f.groups, "The diagram shows no element.")

  val selectAllNodes: CommandRule  = hasGraph && graphHas(_.nodes, "The diagram shows no node.")
  val selectAllArrows: CommandRule = hasGraph && graphHas(_.arrows, "The diagram shows no arrow.")
  val selectAllGroups: CommandRule = hasGraph && graphHas(_.groups, "The diagram shows no group.")

  val collapseAllGroups: CommandRule = hasGraph && graphHas(_.expandedGroups, "No group is expanded.")
  val expandAllGroups: CommandRule   = hasGraph && graphHas(_.collapsedGroups, "No group is collapsed.")

  /** Show roots only hides each node that is not a root. */
  val rootsOnly: CommandRule = hasGraph && graphHas(_.shownNonRoots, "Each shown node is a root.")

  val showAll: CommandRule      = hasGraph && graphHas(_.hidden, "No element is hidden.")
  val hideAllNodes: CommandRule = hasGraph && graphHas(_.shownNodes, "No node is shown.")
  val deleteHidden: CommandRule = hasGraph && graphHas(_.hidden, "No element is hidden.")

  /** Copy as DOT and as JSON write the visible graph. A render-only diagram has only a placeholder graph. */
  val exportGraph: CommandRule = hasGraph

  val undo: CommandRule = canUndo
  val redo: CommandRule = canRedo
