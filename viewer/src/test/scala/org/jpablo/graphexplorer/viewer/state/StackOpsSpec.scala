package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.EventBus
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The stacks of a call graph on the canvas: more than four overrides of one method draw as one node (ADR 0006).
  *
  * The node of a stack is not in the source. Thus each action on it must go to its members, or do nothing.
  */
class StackOpsSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private def dot: String =
    (1 to 5)
      .map(i => s"""subgraph cluster_T$i { kind="type"; label="class T$i"; o$i [kind="function"]; } base -> o$i [kind="dispatch"]; o$i -> f [kind="call"];""")
      .mkString("""digraph G { notation="call-graph"; f [kind="function" focus="true"]; base [kind="function"]; """, "\n", "\n}")

  private val base    = NodeId("base")
  private val members = (1 to 5).map(i => NodeId(s"o$i")).toSet

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[StackOpsSpec] $clue")

  private final class Run(val state: ViewerState, val messages: () => List[String]):
    def nodes: Set[NodeId] = state.visibleGraphNow().nodeIds
    def stack: NodeId      = state.visibleGraphNow().stacks.keySet.headOption.getOrElse(throw AssertionError(s"no stack in $nodes"))
    def selected           = state.selection.now().ids.toSet
    def full               = state.fullGraphNow()

  private var owners = List.empty[ManualOwner]

  override def afterEach(context: AfterEach): Unit =
    owners.foreach(_.killSubscriptions())
    owners = Nil

  /** Open the diagram, wait for the parse, and run `act`. */
  private def onDiagram(act: Run => Unit): Future[Unit] =
    val owner = ManualOwner()
    owners = owner :: owners
    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val errors   = EventBus[String]()
      var messages = List.empty[String]
      errors.events.foreach(m => messages = m :: messages)(using owner)
      val state = ViewerState(ViewTarget.diagram("stack-ops"), graphviz, errorBus = errors, initialSource = Some(dot))(using owner)
      val run   = Run(state, () => messages)
      afterMicrotasks(act(run))

  test("five overrides are one node, and the canvas has no group for a type"):
    onDiagram: run =>
      check(run.nodes == Set(NodeId("f"), base, run.stack), s"nodes: ${run.nodes}")
      check(run.state.visibleGraphNow().groupIds.isEmpty, s"groups: ${run.state.visibleGraphNow().groupIds}")
      check(run.full.groupIds.size == 5, "the source lost its groups")

  test("the badge opens the stack and closes it again, and the selection stays on a node of the canvas"):
    onDiagram: run =>
      val stack = run.stack
      check(run.state.selection.toggleStackAt(stack), "the badge of the stack did nothing")
      check(members.subsetOf(run.nodes) && !run.nodes.contains(stack), s"open: ${run.nodes}")
      check(run.selected == Set(base), s"the selection after the open: ${run.selected}")
      check(run.state.selection.toggleStackAt(base), "the badge of the base did nothing")
      check(run.stack == stack && !run.nodes.exists(members), s"closed: ${run.nodes}")
      check(run.state.metadata.now().openStacks.isEmpty, s"refs: ${run.state.metadata.now().openStacks}")

  test("the Collapse command closes the stack of a selected override, and the selection goes to the stack"):
    onDiagram: run =>
      run.state.selection.set2(run.stack)
      check(run.state.selection.hasStack(run.state.selection.now()), "the command does not see the stack")
      run.state.selection.toggleCollapse()
      check(members.subsetOf(run.nodes), s"open: ${run.nodes}")
      run.state.selection.set2(NodeId("o3"))
      run.state.selection.toggleCollapse()
      check(run.selected == Set(run.stack), s"the selection after the close: ${run.selected}")
      run.state.selection.set2(NodeId("f"))
      check(!run.state.selection.hasStack(run.state.selection.now()), "a node with no stack has the command")

  test("to open a stack is one step of the history"):
    onDiagram: run =>
      run.state.history.markGesture()
      run.state.selection.toggleStackAt(run.stack)
      check(run.state.history.canUndoNow, "no step")
      run.state.history.undo()
      check(run.nodes.size == 3, s"after the undo: ${run.nodes}")
      run.state.history.redo()
      check(members.subsetOf(run.nodes), s"after the redo: ${run.nodes}")

  test("an edit of an attribute on the stack goes to each member, and the source gets no new node"):
    onDiagram: run =>
      val before = run.full.nodeIds
      run.state
        .elementAttributesUpdates(ElementIds.from(run.stack))
        .set(AttributeUpdates(Map(AttributeId("color") -> AttrStatus.Single(AttrValue("#112233")))))
      check(run.full.nodeIds == before, s"new nodes: ${run.full.nodeIds -- before}")
      val colored = run.full.nodes.collect { case (id, n) if n.attributes.get(AttributeId("color")).exists(_.toString == "#112233") => id }.toSet
      check(colored == members, s"the edit changed $colored")

  test("to hide the stack hides its members, and the base shows them again"):
    onDiagram: run =>
      run.state.selection.set2(run.stack)
      run.state.selection.hide()
      check(run.state.hiddenElements.now().nodeIds == members, s"hidden: ${run.state.hiddenElements.now()}")
      check(run.nodes == Set(NodeId("f"), base), s"nodes: ${run.nodes}")
      check(run.state.concealedCountsNow().get(base).contains((5, 0)), s"badges: ${run.state.concealedCountsNow()}")
      run.state.toggleSuccessors(Set(base))
      check(run.state.visibleGraphNow().stackMemberCounts == Map(run.stack -> 5), s"stacks: ${run.state.visibleGraphNow().stackMemberCounts}")

  test("an arrow cannot end on a stack, and the message names the reason"):
    onDiagram: run =>
      val before = run.full.arrows.size
      run.state.addArrow(NodeId("f"), run.stack)
      check(run.full.arrows.size == before, "the edit added an arrow")
      check(run.messages().exists(_.contains("stack")), s"messages: ${run.messages()}")
      val toStack = run.state.visibleGraphNow().arrows.values.find(_.target == run.stack).get
      run.state.moveArrowEndpoint(toStack.id, ArrowEndpointId.TargetId(NodeId("f")))
      check(run.messages().head.contains("stack"), s"messages: ${run.messages()}")

  test("a new node does not connect to a member of a selected stack"):
    onDiagram: run =>
      val before = run.full.arrows.size
      run.state.selection.set2(run.stack)
      run.state.addNodeWithSmartConnection()
      check(run.full.nodeIds.size == 8 && run.full.arrows.size == before, s"${run.full.nodeIds} ${run.full.arrows.size} arrows")

  test("a label edit of a stack opens the stack, and it does not name all the members the same"):
    onDiagram: run =>
      run.state.selection.set2(run.stack)
      run.state.selection.editSelectedLabel()
      check(run.state.editingElementV.now().isEmpty, "the label editor is open for a stack")
      check(members.subsetOf(run.nodes), s"nodes: ${run.nodes}")

  test("Copy as JSON keeps the groups that the drawing shows in the labels, and each member of a stack"):
    onDiagram: run =>
      val json = run.state.jsonExportText()
      check(json.contains("class T3") && json.contains("\"o3\"") && !json.contains("overrides of"), json.take(400))

  test("in a free layout, a stack sits at the center of its members, and a drag of the stack moves them"):
    onDiagram: run =>
      val places  = members.toSeq.sortBy(_.value).zipWithIndex.map((id, i) => id.value -> LayoutPoint(100, i * 40)).toMap
      val stored  = DiagramLayout.empty.copy(manual = true).placed(places)
      val visible = run.state.visibleGraphNow()
      val drawn   = ManualLayoutOps.withCollapsedBoxes(stored, stored, run.full, visible)
      check(drawn.point(run.stack.value).contains(LayoutPoint(100, 80)), s"place: ${drawn.point(run.stack.value)}")
      run.state.layout.set(stored)
      check(run.state.isPressableNodeNow(run.stack), "a press on the stack starts no drag")
      check(run.state.nodesToDrag(run.stack).intersect(members) == members, s"the drag moves ${run.state.nodesToDrag(run.stack)}")
      run.state.selection.set2(run.stack)
      check(run.state.inDragSelection(run.stack), "the selected stack is not in the drag selection")
