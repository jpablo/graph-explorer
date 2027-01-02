package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, NodePlace}
import org.jpablo.graphexplorer.library.{DesktopLibrary, FakeDesktopShell, Library, LoggedChecks}
import org.jpablo.graphexplorer.viewer.desktop.DesktopDocumentRegistry
import org.jpablo.graphexplorer.viewer.models.{DiagramId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{SvgPoint, TestHelpers}
import org.jpablo.graphexplorer.viewer.utils.Waits.settle

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A person comes back to a diagram, and finds their place: the zoom, the position, and the undo steps. */
class VisitMemorySpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "VisitMemorySpec"

  // Through the test bridge, a munit failure arrives with no message. An AssertionError keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val dot = "digraph G { a -> b -> c }"
  private val (a, b) = (NodeId("a"), NodeId("b"))

  private def place(zoom: Double) =
    LeftVisit(CanvasPlace(CanvasTransform(zoom, SvgPoint.origin), autoFit = false), noSteps, example = None)

  private lazy val noSteps =
    UndoOps.Saved(UndoHistory[UndoOps.Snapshot]()(using CanEqual.derived).steps, emptyContent, Set.empty)

  private lazy val emptyContent =
    UndoOps.Content("", ElementIds(), Set.empty, Set.empty, DiagramLayout.empty, None)

  private def target(name: String) = ViewTarget.Diagram(DiagramId(name))

  test("the memory gives the last visit of each diagram, and it keeps the last ones only"):
    val memory = VisitMemory(limit = 3)
    for (name, i) <- Seq("a", "b", "a", "c", "d").zipWithIndex do memory.remember(target(name), place(i + 1))
    def zoomOf(name: String) = memory.recall(target(name)).map(_.canvas.transform.zoom)
    same(Seq("a", "b", "c", "d").map(zoomOf), Seq(Some(3.0), None, Some(4.0), Some(5.0)))

  /** Load a view of `target`, run `body`, and give what the view leaves. */
  private def visit(target: ViewTarget, source: Option[String], left: Option[LeftVisit])(
      body: ViewerState => Future[Unit]
  ): Future[LeftVisit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(target, graphviz, initialSource = source, left = left)(using owner)
        settle(state.loadStatus.now() == DiagramLoadStatus.Ready)
          .flatMap(_ => body(state))
          .map: _ =>
            val leaves = state.leave()
            state.closePersistence()
            leaves
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def hidden(state: ViewerState): Set[String] =
    state.metadata.hiddenElements.now().ids.map(_.toString).toSet

  /** Hide the node a, delete the node b, and undo the delete. Thus the history has an undo step and a redo step. */
  private def work(state: ViewerState): Future[Unit] =
    state.history.markGesture()
    state.metadata.hiddenElements.set(ElementIds(Set(a)))
    state.history.markGesture()
    state.sourceText.set("digraph G { a -> c }")
    settle(!state.fullGraphNow().nodeIds.contains(b)).flatMap: _ =>
      state.history.undo()
      settle(state.fullGraphNow().nodeIds.contains(b))

  private def checkSteps(state: ViewerState): Future[Unit] =
    check(state.history.canUndoNow && state.history.canRedoNow, "the second view has no steps")
    state.history.redo()
    settle(!state.fullGraphNow().nodeIds.contains(b))
      .flatMap: _ =>
        check(!state.fullGraphNow().nodeIds.contains(b), "redo did not delete the node again")
        state.history.undo()
        state.history.undo()
        settle(state.metadata.hiddenElements.now().isEmpty && state.fullGraphNow().nodeIds.contains(b))
      .map: _ =>
        same(hidden(state), Set.empty[String], "undo did not show the node a")
        check(state.fullGraphNow().nodeIds.contains(b), "undo did not give back the node b")
        check(!state.history.canUndoNow, "the second view has a step that the first view did not have")

  test("a second view of a diagram of the library has the zoom, the position, and the undo steps"):
    val id     = Library.createDiagram("One", dot)
    val target = ViewTarget.Diagram(id)
    visit(target, None, None): first =>
      first.fitAxis(CanvasTransform(2.5, SvgPoint(30, -40)))
      work(first)
    .flatMap: left =>
      same(left.canvas, CanvasPlace(CanvasTransform(2.5, SvgPoint(30, -40)), autoFit = false), "what the first view leaves")
      visit(target, None, Some(left)): second =>
        same(second.canvasPlace, left.canvas, "the canvas of the second view")
        same(hidden(second), Set("a"), "the hidden elements")
        checkSteps(second)
    .map(_ => ())

  test("a second view of an example has the edits and the undo steps"):
    val target = ViewTarget.Example("an-example", "An example")
    visit(target, Some(dot), None)(work).flatMap: left =>
      visit(target, Some(dot), Some(left)): second =>
        same(hidden(second), Set("a"), "the hidden elements of the example")
        checkSteps(second)
    .map(_ => ())

  // The view of a file reads its side file after the open, and it computes the place of a node that the side file does
  // not have. The steps of the first view end at that layout, so the second view must wait for it.
  for (change, unsaved) <- Seq("an unsaved change" -> true, "no unsaved change" -> false) do
    test(s"a second view of a file with $change has the undo steps"):
      val path  = "/w/steps.dot"
      val shell = FakeDesktopShell()
      shell.files(path) = dot
      shell.layouts(path) = DiagramLayout.render(DiagramLayout(nodes = Map("a" -> NodePlace(0, 0), "c" -> NodePlace(100, 50))))
      shell.install()
      DesktopDocumentRegistry.reset()
      val open   = DesktopDocumentRegistry.record(path, shell.hash(dot), dot)
      val target = ViewTarget.File(open.id)
      def drawn(state: ViewerState)(body: => Future[Unit]): Future[Unit] =
        state.drawing.foreach(_ => ())(using state.owner)
        settle(state.layout.now().point("b").isDefined).flatMap: _ =>
          check(state.layout.now().point("b").isDefined, "precondition: the view did not compute the place of b")
          body
      // The library keeps the hidden elements of a file.
      DesktopLibrary.load().flatMap: library =>
        Library.install(library)
        visit(target, None, None): first =>
          drawn(first):
            work(first).map: _ =>
              if unsaved then
                first.history.markGesture()
                first.sourceText.set("digraph G { a -> b -> c -> d }")
              check(first.documentIsDirty == unsaved, s"precondition: the view of the file is dirty: ${first.documentIsDirty}")
      .flatMap: left =>
        visit(target, None, Some(left)): second =>
          drawn(second):
            same(second.documentIsDirty, unsaved, "the unsaved change")
            check(second.history.canUndoNow, "the second view has no steps")
            if unsaved then second.history.undo()
            settle(second.sourceText.now() == dot).flatMap: _ =>
              same(second.sourceText.now(), dot, "the source after the undo of the unsaved change")
              if unsaved then Future.unit else checkSteps(second)
      .transform: outcome =>
        Library.restoreDefault()
        DesktopDocumentRegistry.reset()
        shell.uninstall()
        outcome.map(_ => ())

  // An undo in this case puts back the text from before the change of the other tool.
  test("when a different tool changed the diagram, the second view keeps the zoom and drops the undo steps"):
    val id     = Library.createDiagram("Two", dot)
    val target = ViewTarget.Diagram(id)
    visit(target, None, None): first =>
      first.fitAxis(CanvasTransform(2.5, SvgPoint(30, -40)))
      work(first)
    .flatMap: left =>
      Library.storeDiagram(id, DiagramSnapshot.minimal(Some("digraph G { x -> y }")))
      visit(target, None, Some(left)): second =>
        same(second.canvasPlace, left.canvas, "the canvas of the second view")
        check(!second.history.canUndoNow && !second.history.canRedoNow, "the second view has the old steps")
        second.history.markGesture()
        second.metadata.hiddenElements.set(ElementIds(Set(NodeId("x"))))
        check(second.history.canUndoNow, "a new change is not a step")
        second.history.undo()
        check(!second.history.canUndoNow, "the second view has an old step behind the new one")
        Future.unit
    .map(_ => ())
