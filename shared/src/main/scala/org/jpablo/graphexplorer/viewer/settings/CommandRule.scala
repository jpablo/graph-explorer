package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId}
import org.jpablo.graphexplorer.viewer.notation.Notation

/** The facts of the graph of a view that a command reads (ADR 0005, "Commands").
  *
  * @param nodes           the canvas draws a node (a box of a collapsed group counts)
  * @param arrows          the canvas draws an arrow
  * @param groups          the canvas draws a group, or the box of a collapsed group
  * @param shownNodes      a node of the graph is not hidden
  * @param shownNonRoots   a node of the graph that is not a root is not hidden. A root has no arrow to it.
  * @param hidden          the view hides an element of the graph
  * @param expandedGroups  a group of the graph is not collapsed
  * @param collapsedGroups a group of the graph is collapsed
  * @param columns         the view has a focus, so the notation can draw columns ([[Notation.columnsOf]])
  */
final case class GraphFacts(
    nodes:           Boolean = false,
    arrows:          Boolean = false,
    groups:          Boolean = false,
    shownNodes:      Boolean = false,
    shownNonRoots:   Boolean = false,
    hidden:          Boolean = false,
    expandedGroups:  Boolean = false,
    collapsedGroups: Boolean = false,
    columns:         Boolean = false
) derives CanEqual

object GraphFacts:
  /** The facts of an empty graph. */
  val empty: GraphFacts = GraphFacts()

  /** The facts of a view.
    *
    * @param full      the graph of the source
    * @param visible   the graph that the canvas draws: with the hidden elements removed and the groups collapsed
    * @param hidden    the hidden elements of the view
    * @param collapsed the collapsed groups of the view
    */
  def of(full: ViewerGraph, visible: ViewerGraph, hidden: ElementIds, collapsed: Set[GroupId]): GraphFacts =
    val groups                  = full.groupIds.filterNot(full.isLayoutOnlyAlignment)
    val elements: Set[ElementId] = full.nodeIds ++ full.arrowIds ++ groups
    def shown(ids: Iterable[ElementId]): Boolean = ids.exists(id => !hidden.contains(id))
    GraphFacts(
      nodes = visible.nodeIds.nonEmpty,
      arrows = visible.arrowIds.nonEmpty,
      groups = visible.groupIds.exists(g => !visible.isLayoutOnlyAlignment(g)) || visible.proxyIds.nonEmpty,
      shownNodes = shown(full.nodeIds),
      shownNonRoots = shown(full.nodeIds -- full.roots),
      hidden = hidden.ids.exists(id => elements.contains(id)),
      expandedGroups = groups.exists(g => !collapsed.contains(g)),
      collapsedGroups = groups.exists(collapsed.contains),
      columns = Notation.columnsOf(full, visible).isDefined
    )

/** What decides when a command has an effect (ADR 0005, "Commands"). The selection is not here: the `isVisible`
  * function of a command keeps the rules of the selection.
  *
  * @param language     the language of the source
  * @param drawing      the drawer and the mode, from [[Drawing.of]] (law 5)
  * @param manualLayout the stored layout is manual (ADR 0004). It can be manual when the mode is `Auto`: Mermaid or the
  *                     3D view then draws the diagram.
  * @param graph        the facts of the graph of the view
  * @param canUndo      the history has a step to undo
  * @param canRedo      the history has a step to redo
  * @param sourceParses the last parse of the source did not fail. After a failed parse, the app keeps a placeholder
  *                     graph that is out of sync with the source, and it refuses each edit of the graph until a parse
  *                     succeeds. While a parse runs, the value of the last parse stays.
  */
final case class CommandContext(
    language:     Language,
    drawing:      Drawing,
    manualLayout: Boolean = false,
    graph:        GraphFacts = GraphFacts.empty,
    canUndo:      Boolean = false,
    canRedo:      Boolean = false,
    sourceParses: Boolean = true
) derives CanEqual

/** When a command has an effect (ADR 0005, "Commands").
  *
  * A rule has the shape of a [[Rule]]: a list of conditions, and each condition reads one dimension of the context
  * ([[CommandRule.On]]). The effect is the failure of the first dimension, in the order of the dimensions. A command
  * with no effect hides from the palette and the menus, and its key does nothing.
  *
  * Laws (tested in `CommandEffectsSpec`):
  *   1. An `Inactive` effect has a reason that is not empty.
  *   1. `(a && b)` applies if and only if `a` and `b` apply.
  *   1. If a rule does not name a dimension, a change of that dimension alone does not change the effect.
  *   1. `always` is the identity of `&&`.
  */
final case class CommandRule private (conditions: List[CommandRule.Condition]):
  def &&(that: CommandRule): CommandRule = CommandRule(conditions ++ that.conditions)

  /** The effect of the command in the context `c`. */
  def effect(c: CommandContext): Effect =
    // minByOption keeps the first of two failures on one dimension.
    conditions
      .filterNot(_.holds(c))
      .minByOption(_.on.ordinal)
      .fold(Effect.Applies)(f => Effect.Inactive(f.reason, f.fix))

  def applies(c: CommandContext): Boolean = effect(c).applies

  /** The dimensions that the rule names. */
  def dims: Set[CommandRule.On] = conditions.map(_.on).toSet

object CommandRule:
  given CanEqual[CommandRule, CommandRule] = CanEqual.derived

  /** A dimension of a [[CommandContext]]. The order of the cases is the order of the reasons: the most general reason
    * comes first.
    */
  enum On derives CanEqual:
    case Language, Source, Drawer, Mode, Layout, Graph, History

    /** The dimension of a setting that gives the general reason (see [[Reason]]). */
    def setting: Dim = this match
      case Language => Dim.Language
      case Source   => Dim.Language
      case Drawer   => Dim.Drawer
      case Mode     => Dim.Mode
      case Layout   => Dim.Mode
      case Graph    => Dim.Structure
      case History  => Dim.Value

  /** One condition: the context passes `holds`. Else the command has no effect, with `reason` and `fix`. */
  final case class Condition(on: On, holds: CommandContext => Boolean, reason: Reason, fix: Fix)

  /** The rule of a command that has an effect in each context. */
  val always: CommandRule = CommandRule(Nil)

  private def when(on: On, holds: CommandContext => Boolean, why: String, fix: Fix = Fix.Hide): CommandRule =
    CommandRule(List(Condition(on, holds, Reason(why, on.setting), fix)))

  /** The diagram has a graph. A render-only kind of diagram (a Mermaid sequence diagram) has none: the app keeps a
    * placeholder graph, and it refuses each edit of the graph.
    */
  val hasGraph: CommandRule =
    when(On.Language, _.language != Language.RenderOnly, "This kind of diagram has no graph.") && sourceParses

  /** The last parse of the source did not fail. After a failed parse, the app keeps a placeholder graph, and it
    * refuses each edit of the graph until the source parses again.
    */
  lazy val sourceParses: CommandRule =
    when(On.Source, _.sourceParses, "The source does not parse, so the diagram has no graph now. Fix the source.")

  /** The source is in one of the languages `ls`. */
  def inLanguages(why: String, ls: Language*): CommandRule =
    val allowed = ls.toSet
    when(On.Language, c => allowed.contains(c.language), why)

  /** The 3D view does not show. The 3D view places the nodes with its own layout. */
  def not3D(why: String): CommandRule =
    when(On.Drawer, _.drawing.drawer != Drawer.ThreeD, why, Fix.Leave3D)

  /** The `dot` engine draws the diagram. */
  def drawnByDot(why: String): CommandRule =
    when(On.Drawer, _.drawing.drawer == Drawer.GraphvizPort, why)

  /** The Manual mode does not draw the diagram. */
  def notManualMode(why: String): CommandRule =
    when(On.Mode, _.drawing.mode != Mode.Manual, why)

  /** The stored layout is manual. */
  def manualLayout(why: String): CommandRule =
    when(On.Layout, _.manualLayout, why)

  /** The facts of the graph pass `p`. */
  def graphHas(p: GraphFacts => Boolean, why: String): CommandRule =
    when(On.Graph, c => p(c.graph), why)

  /** The history has a step to undo. */
  val canUndo: CommandRule = when(On.History, _.canUndo, "Nothing to undo.")

  /** The history has a step to redo. */
  val canRedo: CommandRule = when(On.History, _.canRedo, "Nothing to redo.")
