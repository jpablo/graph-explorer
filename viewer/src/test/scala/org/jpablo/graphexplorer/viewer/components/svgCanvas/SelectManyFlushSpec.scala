package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.FreeLayout
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{ForcedReads, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The selection of many elements does not make the browser compute the layout of the drawing for each element.
  *
  * Bug: the canvas measured one element, added its selection marks to the svg, and then measured the next element. Each
  * measure after a change makes the browser compute the layout of the whole drawing. Thus the time was the number of
  * the selected elements multiplied by the size of the drawing. "Select all" of a diagram of 300 nodes with groups took
  * about 15 s, in `getBBox` (the box of the marks) and in `getScreenCTM` (the width of the marks).
  *
  * The canvas must read all the measures first, and then write all the marks. The number of the forced reads is then a
  * small constant, which the size of the selection does not change.
  */
class SelectManyFlushSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SelectManyFlushSpec"
  def canvasDiagramId = "select-many-flush"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** Groups of five nodes, and one arrow from each node. */
  private def dot(groups: Int): String =
    val n = groups * 5
    val clusters = (0 until groups).map: g =>
      val nodes = (0 until 5).map(i => s"""n${g * 5 + i} [label="method ${g * 5 + i}"];""").mkString(" ")
      s"""  subgraph cluster_$g { label="Type $g"; $nodes }"""
    val arrows = (0 until n).map(i => s"  n$i -> n${(i * 7 + 3) % n};")
    s"digraph G {\n  rankdir=LR;\n${clusters.mkString("\n")}\n${arrows.mkString("\n")}\n}"

  private val mermaid: String =
    """flowchart LR
      |  subgraph one [Group one]
      |    a[Alpha] -->|first| b(Beta)
      |  end
      |  subgraph two [Group two]
      |    c((Gamma)) --> d{Delta}
      |  end
      |  b -->|second| c
      |  d --> a""".stripMargin

  /** The maximum of the forced reads of one change of the selection: one for the boxes of the elements, and one for
    * the sizes of the marks. */
  private val maxForced = 2

  private def selected(canvas: TestCanvas): Seq[dom.Element] =
    canvas.svg.querySelectorAll(".selected").toSeq

  /** What `run` costs, on a canvas that has no pending change of the layout. */
  private def report(canvas: TestCanvas)(run: => Unit): ForcedReads.Report =
    canvas.svg.getBoundingClientRect()
    ForcedReads.count(run)

  private def selectAllCosts(groups: Int): Future[Unit] =
    val n = groups * 5
    withCanvas(dot(groups), NodeId("n0")): canvas =>
      Waits.after(50).map: _ =>
        val r = report(canvas)(canvas.state.selection.selectAll())
        // Each node, each arrow, and each group.
        check(selected(canvas).size == n + n + groups, s"precondition: ${selected(canvas).size} elements are selected")
        check(r.forced <= maxForced, s"$n nodes: ${r.forced} forced reads: ${r.forcedBy}; calls: ${r.calls}")

  test("Select all of 10 nodes with groups and arrows forces at most two layouts"):
    selectAllCosts(groups = 2)

  test("Select all of 60 nodes with groups and arrows forces at most two layouts"):
    selectAllCosts(groups = 12)

  test("a change from one large selection to a different one forces at most two layouts"):
    withCanvas(dot(6), NodeId("n0")): canvas =>
      def nodes(r: Range) = ElementIds(r.map(i => NodeId(s"n$i")).toSet)
      canvas.state.selection.set(nodes(0 until 15))
      Waits.after(50).map: _ =>
        check(selected(canvas).size == 15, s"precondition: ${selected(canvas).size} nodes are selected")
        val r = report(canvas)(canvas.state.selection.set(nodes(10 until 30)))
        check(selected(canvas).size == 20, s"${selected(canvas).size} nodes are selected after the change")
        check(r.forced <= maxForced, s"${r.forced} forced reads: ${r.forcedBy}; calls: ${r.calls}")

  // --- The commands: a change of the selection asks which commands apply to it ---

  /** The shortest time of five runs of `run`, in ms. */
  private def shortest(run: => Unit): Double =
    (1 to 5).map { _ =>
      val start = dom.window.performance.now()
      run
      dom.window.performance.now() - start
    }.min

  /** Each change of the selection asks if a selected arrow has bends ("Reset arrow route"). The bends have the keys of
    * the full graph. The keys of all the arrows were computed again for each selected arrow: 0.6 s for 600 arrows.
    */
  test("the question if a selected arrow has bends computes the keys of the arrows one time"):
    withCanvas(dot(40), NodeId("n0")): canvas =>
      val state      = canvas.state
      val keys       = FreeLayout.arrowKeys(state.fullGraphNow())
      val (bent, at) = keys.head
      state.layout.set(state.layout.now().withBends(at, Vector(LayoutPoint(10, 20))))
      // No selected arrow has bends, so the answer needs a look at each of them.
      state.selection.set(ElementIds((keys.keySet - bent).toSet))
      check(!state.hasBentArrowSelectedNow, "no selected arrow has bends, but the answer is true")
      val question    = shortest(state.hasBentArrowSelectedNow)
      val twentyTimes = shortest((1 to 20).foreach(_ => FreeLayout.arrowKeys(state.fullGraphNow())))
      check(question < twentyTimes, s"${keys.size - 1} arrows: $question ms, but the keys of all the arrows 20 times take $twentyTimes ms")
      state.selection.set(ElementIds(keys.keySet.toSet))
      check(state.hasBentArrowSelectedNow, "a selected arrow has bends, but the answer is false")
      Future.unit

  // --- The look: the marks of an element are the same in a large selection and alone ---

  /** The marks of a selected element as the selection code writes them: the classes, the styles and the boxes of the
    * element, of its halo, and of its selection rects, in the order of the document.
    */
  private def marksOf(el: dom.Element): String =
    def attrs(e: dom.Element): String =
      Seq("class", "style", "x", "y", "width", "height", "data-bx", "data-by", "data-bw", "data-bh", "marker-end")
        .flatMap(a => Option(e.getAttribute(a)).map(v => s"$a=$v"))
        .mkString(" ")
    val children = el.children.toSeq.map(c => s"  ${c.tagName} ${attrs(c)}")
    val halo = Option(el.previousElementSibling)
      .filter(_.classList.contains(SelectableElement.hitAreaClass))
      .map(h => s"  halo ${attrs(h)}")
    (s"${el.tagName} ${attrs(el)}" +: (children ++ halo)).mkString("\n")

  private def sameMarks(canvas: TestCanvas): Future[Unit] =
    val selection = canvas.state.selection
    selection.selectAll()
    Waits.after(50).map: _ =>
      val all       = selection.now().ids.toSeq
      val elements  = selected(canvas)
      val together  = elements.map(e => e -> marksOf(e))
      // The precondition has no exact number: a Mermaid arrow has a path, a halo, and a label.
      check(all.nonEmpty && elements.size >= all.size, s"precondition: ${elements.size} elements for ${all.size} ids")
      val alone = all.flatMap: id =>
        selection.set(ElementIds(Set(id)))
        selected(canvas).map(e => e -> marksOf(e))
      together.foreach: (e, marks) =>
        val single = alone.collectFirst { case (el, m) if el eq e => m }
        // The paint order of the arrows follows the selection (see `SelectionZOrder`): the mark of a raised arrow is
        // the same for one arrow and for many.
        check(single.contains(marks), s"the marks are different.\nIn the large selection:\n$marks\nAlone:\n${single.orNull}")

  test("DOT: the marks of an element are the same in a large selection and alone"):
    withCanvas(dot(2), NodeId("n0"))(sameMarks)

  test("Mermaid: the marks of an element are the same in a large selection and alone"):
    withCanvasWhen(mermaid, "the canvas shows four nodes")(_.box.querySelectorAll("svg g.node").length == 4)(sameMarks)

end SelectManyFlushSpec
