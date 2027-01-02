package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.concurrent.duration.*
import scala.scalajs.js

/** The work that a selection of one element makes in the Elements list must not grow with the number of its rows.
  *
  * Measured on 2027-01-01 in headless WebKit, for 600 nodes and 60 groups: the list took more than half of the time from
  * the click to the picture. There were two causes, and the DOM had only 6 writes:
  *
  *   - The end of each row was a `position: sticky` box. WebKit gives each such box a layer of its own, and it looks at
  *     all the layers again after each change of the list and after each scroll. The other boxes of a row that need a
  *     layer (`position: relative`, a mask, an opacity) cost less, but they also grow with the rows.
  *   - Each selection calculated all the rows again, and it compared them with the rows of the page.
  */
class ElementsListCostSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "ElementsListCostSpec"

  override def munitTimeout: Duration = 60.seconds

  override def munitFixtures = List(mockStorageFixture())

  private val longName = "a_name_that_is_much_wider_than_the_panel_at_the_left_of_the_canvas"

  /** A diagram with a group for each ten nodes. `n3` has a long name when `isWide`. */
  private def diagram(nodes: Int, isWide: Boolean = false): String =
    val groups = (0 until nodes).grouped(10).zipWithIndex.map: (ids, group) =>
      val members = ids.map(i => if isWide && i == 3 then s"""n$i [label="$longName"]""" else s"n$i").mkString("; ")
      s"subgraph cluster_$group { label=\"Type $group\"; $members }"
    val arrows = (1 until nodes).map(i => s"n${i - 1} -> n$i")
    (groups ++ arrows).mkString("digraph G {\n", "\n", "\n}")

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def one(selector: String): dom.html.Element = box.querySelector(selector).asInstanceOf[dom.html.Element]
    def all(selector: String): List[dom.Element] =
      val found = box.querySelectorAll(selector)
      (0 until found.length).map(found(_)).toList
    def list: dom.html.Element         = one("#elements-list .el-contents")
    def select(id: String): Unit       = state.selection.set(ElementIds(Set[ElementId](NodeId(id))))
    def selectedRows: List[String]     = all(".el-row.el-selected .el-label").map(_.textContent)
    def isSelected(name: String)       = selectedRows == List(name)

  /** The list in the left panel, with the styles of the app. The panel has room for about ten rows. */
  private def withList(theme: String, source: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.cssText = "position: fixed; left: 0; top: 0; width: 600px; height: 400px"
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        AppStyles.withTheme(Some(theme)):
          val state = ViewerState(ViewTarget.diagram("elements-cost"), graphviz, initialSource = Some(source))(using owner)
          state.leftPanelVisible.set(true)
          val root = render(box, div(idAttr := "top-level", styleAttr := "height: 400px", div(idAttr := "left-panel", ElementsList(state))))
          Waits
            .settle(box.querySelector(".el-row") != null && state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 20000)
            .flatMap(_ => frames(3))
            .flatMap(_ => body(View(state, box)))
            .transform: outcome =>
              // The stored settings outlive the mock storage of a test.
              state.leftPanelVisible.set(false)
              root.unmount()
              outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  /** The browser makes `n` pictures. */
  private def frames(n: Int): Future[Unit] =
    val done = Promise[Unit]()
    def next(left: Int): Unit =
      if left == 0 then done.success(()) else dom.window.requestAnimationFrame(_ => next(left - 1))
    next(n)
    done.future

  // ------------------------------------------------------------------ the layers

  /** The reasons for a layer of `style`. The browser examines each layer of the page after a change of one of them. */
  private def layerReasons(style: dom.CSSStyleDeclaration): List[String] =
    def value(name: String) = style.getPropertyValue(name)
    List(
      Option.when(value("position") != "static")(s"position: ${value("position")}"),
      Option.when(value("opacity") != "1")(s"opacity: ${value("opacity")}"),
      Option.when(value("will-change") != "auto")(s"will-change: ${value("will-change")}"),
      Option.when(!Set("auto", "visible")(value("content-visibility")))(s"content-visibility: ${value("content-visibility")}"),
      Option.when(value("overflow-x") != "visible")(s"overflow-x: ${value("overflow-x")}")
    ).flatten ++
      List("mask-image", "transform", "filter", "backdrop-filter").filter(name => !Set("none", "")(value(name)))

  /** The boxes of the rows that need a layer: the class of the box, and the reasons. A box that does not show has none. */
  private def layers(view: View): List[String] =
    for
      element <- view.all(".el-rows .el-row, .el-rows .el-row *")
      if element.getClientRects().length > 0
      // A browser can give the picture of a mark `overflow: hidden`. That is its own style, and not one of the list.
      if element.namespaceURI != "http://www.w3.org/2000/svg"
      (part, pseudo) <- List("" -> null, "::before" -> "::before", "::after" -> "::after")
      style           = dom.window.getComputedStyle(element, pseudo)
      if pseudo == null || !Set("none", "normal")(style.getPropertyValue("content"))
      reasons         = layerReasons(style)
      if reasons.nonEmpty
    yield s".${element.getAttribute("class")}$part { ${reasons.mkString("; ")} }"

  for theme <- Seq("islands", "drafting", "light") do
    test(s"$theme: the number of the layers in the list does not grow with the rows"):
      def count(nodes: Int): Future[List[String]] =
        var found = List.empty[String]
        withList(theme, diagram(nodes)): view =>
          view.select("n1")
          Waits
            .settle(view.isSelected("n1"))
            .flatMap(_ => frames(3))
            .map: _ =>
              check(view.isSelected("n1"), s"the selected rows are ${view.selectedRows}")
              check(view.all(".el-row").size == nodes + nodes / 10, s"the list has ${view.all(".el-row").size} rows")
              check(view.list.scrollHeight > view.list.clientHeight, "the list does not scroll, so it shows nothing about its layers")
              check(view.list.scrollWidth <= view.list.clientWidth, "a name is wider than the list")
              found = layers(view)
        .map(_ => found)
      for
        small <- count(20)
        large <- count(120)
      yield
        val example = large.groupBy(identity).view.mapValues(_.size).toList.sortBy(-_._2).take(6).mkString("\n  ", "\n  ", "")
        check(large.size <= small.size, s"$theme: ${small.size} layers for 20 nodes, and ${large.size} for 120 nodes:$example")

  // ------------------------------------------------------------------ the ends of the rows

  private def sticky(view: View): Int =
    view.all(".el-rows .el-end").count(e => dom.window.getComputedStyle(e).getPropertyValue("position") == "sticky")

  /** The distances from the visible edge of the list to the end of each row that shows. */
  private def gaps(view: View): List[Double] =
    val list = view.list.getBoundingClientRect()
    val edge = list.left + view.list.clientWidth
    view
      .all(".el-rows .el-row")
      .filter: row =>
        val at = row.getBoundingClientRect()
        at.bottom > list.top && at.top < list.bottom
      .map(row => edge - row.querySelector(".el-end").getBoundingClientRect().right)

  private def checkEnds(view: View, when: String): Unit =
    val found = gaps(view)
    check(found.size > 5, s"$when: only ${found.size} rows show")
    check(found.forall(_.abs <= 1), s"$when: the ends of the rows are ${found.distinct} px from the edge of the list")

  for theme <- Seq("islands", "light") do
    test(s"$theme: with a name wider than the list, the ends of the rows are at its edge, and a list at rest has no sticky box"):
      withList(theme, diagram(120, isWide = true)): view =>
        def rest(when: String): Future[Unit] =
          Waits
            .settle(sticky(view) == 0, timeoutMs = 2000)
            .flatMap(_ => frames(2))
            .map: _ =>
              check(sticky(view) == 0, s"$when: ${sticky(view)} rows have a sticky box")
              checkEnds(view, s"$when, at rest")
        def move(left: Double): Future[Unit] =
          view.list.scrollLeft = left
          // The first picture after the scroll already has the ends at the edge.
          frames(1).map: _ =>
            checkEnds(view, s"$left px to the side")
            // WebKit scrolls apart from the page, so the ends that show must stick. Each of them gets a layer. For 660 rows,
            // the start of a move took 130 ms with all the rows, and 17 ms with the rows near the view.
            val (stuck, rows) = (sticky(view), view.all(".el-row").size)
            check(stuck >= gaps(view).size, s"$left px to the side: $stuck ends stick, and ${gaps(view).size} rows show")
            check(stuck < rows / 2, s"$left px to the side: $stuck ends stick in a list of $rows rows")
        val room = view.list.scrollWidth - view.list.clientWidth
        check(room > 60, s"the list has only $room px to the side")
        for
          _ <- rest("at the start")
          // The controls of the selected row make the widest row wider.
          _  = view.select("n3")
          _ <- Waits.settle(view.isSelected(longName))
          _ <- rest("with the long name selected")
          _ <- move(40)
          _ <- rest("40 px to the side")
          _  = view.select("n12")
          _ <- Waits.settle(view.isSelected("n12"))
          _ <- rest("40 px to the side, with a different selection")
          _ <- move(10000)
          _ <- rest("at the far side")
          _ <- move(0)
          _ <- rest("back at the start")
          // A list with no wide name has no room to the side.
          filter = view.one("input[type=search]").asInstanceOf[dom.html.Input]
          _      = filter.value = "n1"
          _      = filter.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))
          _ <- rest("with a filter that leaves the long name out")
        yield check(view.list.scrollWidth <= view.list.clientWidth, "the list has room to the side with no wide name")

  // ------------------------------------------------------------------ the rows

  /** The number of times that `change` asks a row of the list for the next one. Laminar asks each child for it, when it
    * compares the children of the page with the new children.
    */
  private def rowsComparedBy(change: => Unit): Int =
    val node     = js.Dynamic.global.Node.prototype.asInstanceOf[js.Object]
    val property = js.Object.getOwnPropertyDescriptor(node, "nextSibling")
    val original = property.asInstanceOf[js.Dynamic].get
    var asked    = 0
    val counted: js.ThisFunction0[dom.Node, js.Any] = self =>
      self match
        case e: dom.Element if e.classList.contains("el-row") => asked += 1
        case _                                                => ()
      original.call(self)
    js.Object.defineProperty(
      node,
      "nextSibling",
      js.Dynamic.literal(configurable = true, enumerable = true, get = counted).asInstanceOf[js.PropertyDescriptor]
    )
    try change
    finally js.Object.defineProperty(node, "nextSibling", property)
    asked

  test("a selection does not compare the rows of the list again"):
    withList("islands", diagram(60)): view =>
      Future:
        val reads = List("n1", "n2", "n25", "n58").map(id => id -> rowsComparedBy(view.select(id)))
        check(view.isSelected("n58"), s"the selected rows are ${view.selectedRows}")
        // The count works: a closed group takes its rows out of the list.
        val closed = rowsComparedBy(view.one(".el-row .el-chevron").click())
        check(closed > 10, s"the count does not work: a change of the rows asked $closed rows")
        check(reads.forall(_._2 == 0), s"the list has 66 rows, and the selections asked this number of rows: $reads")

  for (name, isWide) <- List("that fits" -> false, "with a name wider than the list" -> true) do
    test(s"in a list $name, a selection writes only in its row and in the row that was selected before"):
      withList("islands", diagram(60, isWide)): view =>
        view.select("n12")
        frames(3).flatMap: _ =>
          var written  = Set.empty[String]
          val observer = new dom.MutationObserver((records, _) =>
            written ++= records.iterator.map(_.target.asInstanceOf[dom.Element]).map: e =>
              Option(e.closest(".el-row")).fold("the list")(_.querySelector(".el-label").textContent)
          )
          observer.observe(
            view.one(".el-rows"),
            new dom.MutationObserverInit { attributes = true; childList = true; characterData = true; subtree = true }
          )
          view.select("n47")
          frames(3).map: _ =>
            observer.disconnect()
            check(view.isSelected("n47"), s"the selected rows are ${view.selectedRows}")
            // The list itself has the id of the row of the keys.
            check(written == Set("the list", "n12", "n47"), s"the selection wrote in $written")

  test("a selection opens the closed group of its row, and only then the rows change"):
    withList("islands", diagram(60)): view =>
      Future:
        def names = view.all(".el-row .el-label").map(_.textContent)
        view.one(".el-row .el-chevron").click()
        check(!names.contains("n4"), "the group did not close")
        view.select("n25")
        check(!names.contains("n4"), "the selection of a different group opened this group")
        check(rowsComparedBy(view.select("n4")) > 0, "the count does not work")
        check(names.contains("n4") && view.isSelected("n4"), s"the group of the selection is closed: $names")
