package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.components.leftPanel.{ElementOutline, ElementQuery, ElementText}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The app shows and edits a group with the id `G` as each other group.
  *
  * The app took a group with the id `G` for the root graph. Thus the Elements view did not show such a group, and
  * "Collapse all groups" did not collapse it. A DOT cluster `cluster_G` also has the group id `G`.
  */
class GroupNamedGSpec extends FunSuite, TestHelpers, LoggedChecks:
  def checkPrefix = "GroupNamedGSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val group = GroupId("G")

  private def withState(source: String)(body: ViewerState => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("group-named-g"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().groups.contains(group), timeoutMs = 20000)
          .flatMap: _ =>
            check(state.fullGraphNow().groups.contains(group), s"setup: the groups are ${state.fullGraphNow().groupIds}")
            body(state)
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private val sources = List(
    "a DOT cluster"      -> "digraph web { subgraph cluster_G { label=Team; a; b } c -> a }",
    "a Mermaid subgraph" -> "flowchart LR\n  subgraph G [Team]\n    a\n    b\n  end\n  c --> a\n"
  )

  for (name, source) <- sources do
    test(s"the Elements view has the group: $name"):
      withState(source): state =>
        val graph   = state.fullGraphNow()
        val outline = ElementOutline(graph, Notation.drawn(graph), isDrawnByMermaid = source.startsWith("flowchart"), _ => Vector.empty)
        val rows    = outline.rows(ElementQuery(None, "", listHidden = true), ElementIds(), Map.empty)
        val shown   = rows.map(row => "  " * row.depth + row.label).filter(label => Set("Team", "a", "b", "c").contains(label.trim))
        same(shown, Vector("Team", "  a", "  b", "c"))
        same(ElementText.realGroupIds(graph), Set(group))
        Future.unit

    test(s"Collapse all groups collapses the group: $name"):
      withState(source): state =>
        state.collapseAllGroups()
        same(state.metadata.collapsedGroups.now(), Set(group))
        Future.unit

  // A diagram with no element gets the empty source of the new language. A diagram with a group is not empty.
  test("a change of the language keeps the text of a diagram that has only the group"):
    val source = "digraph web { subgraph cluster_G { label=Team } }"
    withState(source): state =>
      state.setDiagramFormat(DiagramFormat.Mermaid)
      same(state.sourceText.now(), source)
      Future.unit
