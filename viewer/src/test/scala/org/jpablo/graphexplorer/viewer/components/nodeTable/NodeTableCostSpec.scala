package org.jpablo.graphexplorer.viewer.components.nodeTable

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{NodeTablePanel, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.concurrent.duration.*
import scala.scalajs.js

/** The work that a selection of one element makes in the table of the nodes must not grow with the number of its rows.
  *
  * Measured on 2027-01-01, for 600 nodes, as the time from the click on the canvas to the picture: 90 ms with the open
  * table and 56 ms with the closed table in WebKit, and 69 ms and 42 ms in Chromium. Each row had a part in it:
  *
  *   - WebKit gives the `position: sticky` box of each row a layer of its own. It looks at all these layers again after
  *     each change of a class and after each scroll of the table. This is about 21 ms of the 34 ms.
  *   - A row had 11 boxes that need a layer (`overflow: hidden`, an opacity, a relative position).
  *   - A change of the selection reached four subscriptions in each row.
  *
  * All the rows stay in the page. With only the rows near the view, the page makes new rows when the table goes to a row
  * far away. WebKit needed 47 ms for 36 rows, so a click was as slow as before.
  */
class NodeTableCostSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "NodeTableCostSpec"

  override def munitTimeout: Duration = 60.seconds

  override def munitFixtures = List(mockStorageFixture())

  private val large = 240

  /** A panel that is wider than the table, and one that is narrower. The smallest width of the table is 38rem. */
  private val wide   = 900
  private val narrow = 500

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def one(selector: String): dom.html.Element =
      Option(box.querySelector(selector)).fold(throw AssertionError(s"[$checkPrefix] no $selector"))(_.asInstanceOf[dom.html.Element])
    def all(selector: String): List[dom.Element] =
      val found = box.querySelectorAll(selector)
      (0 until found.length).map(found(_)).toList
    def list: dom.html.Element                = one(".nt-scroll")
    def name(row: dom.Element): String        = row.querySelector(".nt-label").textContent
    def select(id: String): Unit              = state.selection.set(ElementIds(Set[ElementId](NodeId(id))))
    def selectedRows: List[String]            = all(".nt-row.nt-selected").map(name)

    /** The edges of the rows that the person sees: below the titles, and above the end of the list. */
    def edges: (Double, Double) =
      val top = list.getBoundingClientRect().top
      (top + one("thead").getBoundingClientRect().height, top + list.clientHeight)

    def isInView(id: String): Boolean =
      val (top, bottom) = edges
      all(".nt-row").find(name(_) == id).exists: row =>
        val at = row.getBoundingClientRect()
        at.top >= top - 1 && at.bottom <= bottom + 1

  /** The open table for the nodes n0, n1, and so on, with the styles of the app. About eight rows show. */
  private def withTable(theme: String, nodes: Int, width: Int = wide)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.cssText = s"position: fixed; left: 0; top: 0; width: ${width}px; height: 700px"
    dom.document.body.appendChild(box)
    val source = (0 until nodes).map(i => s"n$i").mkString("digraph G { ", "; ", "; n1 -> n2 }")
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        AppStyles.withTheme(Some(theme)):
          val state = ViewerState(ViewTarget.diagram("table-cost"), graphviz, initialSource = Some(source))(using owner)
          state.nodeTable.set(NodeTablePanel(isOpen = true, NodeTablePanel.defaultHeight))
          val root = render(box, div(idAttr := "top-level", NodeTablePane(state)))
          Waits
            .settle(box.querySelector(".nt-row") != null && state.fullGraphNow().nodeIds.size == nodes, timeoutMs = 20000)
            .flatMap(_ => frames(3))
            .flatMap: _ =>
              val view = View(state, box)
              check(view.list.scrollHeight > 3 * view.list.clientHeight, "the table does not scroll, so the test shows nothing")
              check((view.list.scrollWidth <= view.list.clientWidth) == (width == wide), s"the table is ${view.list.scrollWidth} px wide")
              body(view)
            .transform: outcome =>
              // The stored settings outlive the mock storage of a test.
              state.nodeTable.set(NodeTablePanel(isOpen = false, NodeTablePanel.defaultHeight))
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

  /** A selection on the canvas. The table scrolls to its row. */
  private def selectAndFollow(view: View, id: String): Future[Unit] =
    view.select(id)
    Waits
      .settle(view.isInView(id))
      .flatMap(_ => frames(3))
      .map: _ =>
        check(view.selectedRows == List(id), s"the selected rows are ${view.selectedRows}, and not $id")
        check(view.isInView(id), s"the row $id is not in the view")

  // ------------------------------------------------------------------ the cost

  /** The reasons for a layer of `style`, without the clip of a text. The browser examines each layer of the page after a
    * change of one of them.
    */
  private def layerReasons(style: dom.CSSStyleDeclaration): List[String] =
    def value(name: String) = style.getPropertyValue(name)
    List(
      Option.when(value("position") != "static")(s"position: ${value("position")}"),
      Option.when(value("opacity") != "1")(s"opacity: ${value("opacity")}"),
      Option.when(value("will-change") != "auto")(s"will-change: ${value("will-change")}"),
      Option.when(!Set("auto", "visible")(value("content-visibility")))(s"content-visibility: ${value("content-visibility")}")
    ).flatten ++
      List("mask-image", "transform", "filter", "backdrop-filter").filter(name => !Set("none", "")(value(name)))

  private def styleOf(element: dom.Element, pseudo: String = null): dom.CSSStyleDeclaration =
    dom.window.getComputedStyle(element, pseudo)

  /** The HTML boxes of the rows. A browser can give the picture of a mark `overflow: hidden`, and that is its own style. */
  private def boxes(view: View): List[dom.Element] =
    view.all(".nt-row, .nt-row *").filter(_.namespaceURI != "http://www.w3.org/2000/svg")

  /** The boxes of the rows that need a layer: the class of the box, and the reasons. */
  private def layers(view: View): List[String] =
    for
      element        <- boxes(view)
      (part, pseudo) <- List("" -> null, "::before" -> "::before", "::after" -> "::after")
      style           = styleOf(element, pseudo)
      if pseudo == null || !Set("none", "normal")(style.getPropertyValue("content"))
      reasons         = layerReasons(style)
      if reasons.nonEmpty
    yield s"${element.tagName.toLowerCase}.${element.getAttribute("class")}$part { ${reasons.mkString("; ")} }"

  private def examples(found: List[String]): String =
    found.groupBy(identity).view.mapValues(_.size).toList.sortBy(-_._2).take(8).mkString("\n  ", "\n  ", "")

  for
    theme <- Seq("islands", "drafting", "light")
    width <- Seq(wide, narrow)
  do
    test(s"$theme: in a panel of $width px, the number of the layers does not grow with the rows"):
      def count(nodes: Int): Future[List[String]] =
        var found = List.empty[String]
        withTable(theme, nodes, width): view =>
          selectAndFollow(view, s"n${nodes / 2}").map: _ =>
            check(view.all(".nt-row").size == nodes, s"the page has ${view.all(".nt-row").size} rows")
            // In a wide panel, the end of each row is always in the view.
            val sticky = view.all(".nt-controls").count(styleOf(_).getPropertyValue("position") == "sticky")
            check(sticky == (if width == wide then 0 else 1), s"$sticky rows have a sticky box, and one row is selected")
            found = layers(view)
        .map(_ => found)
      for
        few  <- count(large / 3)
        many <- count(large)
      yield check(many.size <= few.size, s"$theme: ${few.size} layers for ${large / 3} nodes, and ${many.size} for $large nodes:${examples(many)}")

    test(s"$theme: in a panel of $width px, only a text clips its box, and not a cell or a dash"):
      withTable(theme, large, width): view =>
        Future:
          val clips = boxes(view).filter(styleOf(_).getPropertyValue("overflow-x") != "visible")
          val wrong = clips.filter(e => e.tagName != "SPAN" || e.children.length > 0 || e.textContent == "—" || e.textContent.isEmpty)
          val names = wrong.map(e => s"${e.tagName.toLowerCase}.${e.getAttribute("class")} '${e.textContent}'")
          check(wrong.isEmpty, s"$theme: ${wrong.size} boxes clip and have no long text:${examples(names)}")
          // A long name gets its three points from the clip.
          check(view.all(".nt-label").forall(styleOf(_).getPropertyValue("text-overflow") == "ellipsis"), "a name does not clip")
          check(view.all("td.nt-shape > span").forall(styleOf(_).getPropertyValue("text-overflow") == "ellipsis"), "a shape does not clip")

  test("a selection near the last one writes only in the two rows"):
    withTable("islands", large): view =>
      selectAndFollow(view, "n120").flatMap: _ =>
        var written  = Set.empty[String]
        val observer = new dom.MutationObserver((records, _) =>
          written ++= records.iterator
            .map(r => Option(r.target.asInstanceOf[dom.Element].closest(".nt-row")).fold("the rows")(view.name))
        )
        observer.observe(
          view.one("tbody"),
          new dom.MutationObserverInit { attributes = true; childList = true; characterData = true; subtree = true }
        )
        selectAndFollow(view, "n122").map: _ =>
          observer.disconnect()
          check(written == Set("n120", "n122"), s"the selection wrote in $written")

  // ------------------------------------------------------------------ the rows that show

  test("a selection far away on the canvas shows its row"):
    withTable("islands", large): view =>
      List("n200", "n3", "n239", "n120", "n0").foldLeft(Future.unit): (before, id) =>
        before.flatMap(_ => selectAndFollow(view, id))

  test("the keys go to the rows far away, and Shift selects all the rows between"):
    withTable("islands", large): view =>
      def press(name: String, shift: Boolean = false): Future[Unit] =
        dom.document.activeElement.dispatchEvent(
          new dom.KeyboardEvent(
            "keydown",
            new dom.KeyboardEventInit:
              key = name
              shiftKey = shift
              bubbles = true
              cancelable = true
          )
        )
        frames(4)
      def selected = view.state.selection.now().ids.size
      view.one(".nt-table").focus()
      for
        _ <- press("End")
        _  = check(view.selectedRows == List("n239") && view.isInView("n239"), s"End: ${view.selectedRows}")
        _ <- press("ArrowUp")
        _  = check(view.selectedRows == List("n238") && view.isInView("n238"), s"the arrow up: ${view.selectedRows}")
        _ <- press("Home", shift = true)
        _  = check(selected == 239 && view.isInView("n0"), s"Shift and Home: $selected nodes")
        _ <- press("ArrowDown")
        _  = check(view.selectedRows == List("n1") && view.isInView("n1"), s"the arrow down: ${view.selectedRows}")
      yield ()

  // ------------------------------------------------------------------ the controls of a row

  test("the table is in no container of a style query"):
    // WebKit does the layout of such a container before the rows that moved have boxes again. Then the table has no length,
    // and a sort moves its scroll to the top. Chromium does not do this, so this test reads the style.
    withTable("islands", large): view =>
      Future:
        val around = List.unfold(Option(view.one(".nt-table")))(_.map(e => (e, Option(e.parentNode).collect { case p: dom.html.Element => p })))
        val wrong  = around.filter(e => !Set("normal", "")(styleOf(e).getPropertyValue("container-type")))
        check(around.size > 4, s"only ${around.size} boxes")
        check(wrong.isEmpty, s"a container of a query: ${wrong.map(e => s"${e.tagName.toLowerCase}.${e.getAttribute("class")}")}")

  test("the sticky box follows the width of the panel"):
    withTable("islands", large): view =>
      def sticky = view.all(".nt-controls").count(styleOf(_).getPropertyValue("position") == "sticky")
      for
        _ <- selectAndFollow(view, "n120")
        _  = check(sticky == 0, s"$sticky rows have a sticky box in a wide panel")
        _  = view.box.style.width = s"${narrow}px"
        _ <- frames(2)
        _  = check(sticky == 1, s"$sticky rows have a sticky box in a narrow panel")
        _  = view.box.style.width = s"${wide}px"
        _ <- frames(2)
      yield check(sticky == 0, s"$sticky rows have a sticky box in the wide panel again")

  /** The distance from the end of the controls of `id` to the visible edge of the table. */
  private def gapOfControls(view: View, id: String): Double =
    val row  = view.all(".nt-row").find(view.name(_) == id).get
    val list = view.list.getBoundingClientRect()
    val end  = list.left + view.list.clientLeft + view.list.clientWidth
    end - row.querySelector(".nt-eye").getBoundingClientRect().right

  for theme <- Seq("islands", "light") do
    test(s"$theme: in a narrow panel, the controls of a selected row and of a hidden row are at the visible edge"):
      withTable(theme, large, narrow): view =>
        view.state.hideNodes(Set(NodeId("n121")))
        val room = view.list.scrollWidth - view.list.clientWidth
        for
          _ <- selectAndFollow(view, "n120")
          _ <- Waits.settle(view.all(".nt-row.nt-hidden").nonEmpty)
          _  = check(room > 60, s"the table has only $room px to the side")
          _ <- List(0, 40, room).foldLeft(Future.unit): (before, left) =>
            before.flatMap: _ =>
              view.list.scrollLeft = left
              frames(2).map: _ =>
                for id <- List("n120", "n121") do
                  val gap = gapOfControls(view, id)
                  check(gap >= 0 && gap < 24, s"$left px to the side: the controls of $id are $gap px from the edge")
          // The other rows show no controls, so they need no sticky box.
          sticky = view.all(".nt-controls").filter(styleOf(_).getPropertyValue("position") == "sticky").map(e => view.name(e.parentNode.asInstanceOf[dom.Element]))
        yield check(sticky == List("n120", "n121"), s"the rows with a sticky box are $sticky")

  /** A test has no pointer. This gives each rule for the row under the pointer a second form, for the class `gx-pointer`.
    * The styles of a test go away at its end, and the new rules with them.
    */
  private def addPointerClass(): Unit =
    def walk(group: js.Dynamic): Unit =
      for i <- (0 until group.cssRules.length.asInstanceOf[Int]).reverse do
        val rule = group.cssRules.item(i)
        val text = rule.selectorText.asInstanceOf[js.UndefOr[String]].getOrElse("")
        val next = text.replace("nt-row:hover", "nt-row.gx-pointer").replace("nt-row:is(:hover", "nt-row:is(.gx-pointer")
        if next != text then group.insertRule(rule.cssText.asInstanceOf[String].replace(text, next), i + 1)
        else if !js.isUndefined(rule.cssRules) then walk(rule)
    val sheets = dom.document.styleSheets
    for i <- 0 until sheets.length do walk(sheets(i).asInstanceOf[js.Dynamic])

  /** The colors that a box paints behind its text, from the lowest one to the highest one. */
  private def paintsOf(element: dom.Element): List[String] =
    val style = styleOf(element)
    val image = style.getPropertyValue("background-image")
    val picture =
      if image == "none" then None
      else
        check(image.startsWith("linear-gradient("), s"an unknown background: $image")
        // The first color of the picture, with the spaces inside its parentheses.
        val inside = image.stripPrefix("linear-gradient(")
        val depths = inside.scanLeft(0)((depth, c) => if c == '(' then depth + 1 else if c == ')' then depth - 1 else depth)
        Some(inside.zip(depths).takeWhile((c, depth) => depth > 0 || (c != ' ' && c != ',')).map(_._1).mkString)
    style.getPropertyValue("background-color") :: picture.toList

  /** The red, green, blue and opaque parts (0 to 255) of these colors, each one painted over the one before. */
  private def painted(colors: List[String]): List[Int] =
    val canvas = dom.document.createElement("canvas").asInstanceOf[dom.HTMLCanvasElement]
    canvas.width = 1
    canvas.height = 1
    val context = canvas.getContext("2d").asInstanceOf[dom.CanvasRenderingContext2D]
    for color <- colors do
      context.fillStyle = "#010203"
      context.fillStyle = color
      check(context.fillStyle.toString != "#010203", s"the canvas cannot read the color '$color'")
      context.fillRect(0, 0, 1, 1)
    context.getImageData(0, 0, 1, 1).data.toList.map(_.toInt)

  for theme <- Seq("islands", "islands-dark", "light", "dark", "drafting") do
    test(s"$theme: in a narrow panel, the number under the controls of a row does not show"):
      withTable(theme, large, narrow): view =>
        def row(id: String)      = view.all(".nt-row").find(view.name(_) == id).get
        def controls(id: String) = row(id).querySelector(".nt-controls")
        addPointerClass()
        view.state.hideNodes(Set(NodeId("n121"), NodeId("n123")))
        for
          _ <- selectAndFollow(view, "n120")
          _ <- Waits.settle(view.all(".nt-row.nt-hidden").size == 2)
          _  = List("n122", "n123").foreach(row(_).classList.add("gx-pointer"))
          _ <- frames(2)
        yield
          val panel = paintsOf(view.one(".nt-box"))
          check(painted(panel)(3) == 255, s"the panel is transparent: $panel")
          // The rule of the pointer applies, or the test shows nothing.
          check(painted(panel ++ paintsOf(row("n122").querySelector("td"))) != painted(panel), "no color for the row under the pointer")
          val cases = List("n120" -> "selected", "n121" -> "hidden", "n122" -> "under the pointer", "n123" -> "hidden and under the pointer")
          val wrong = cases.flatMap: (id, name) =>
            val end    = controls(id)
            val number = row(id).querySelector("td.nt-number:nth-last-child(2)")
            check(styleOf(end).getPropertyValue("position") == "sticky", s"$name: the controls do not stick")
            check(number.getBoundingClientRect().right > end.getBoundingClientRect().left + 8, s"$name: no number is under the controls")
            val own  = painted(paintsOf(end))
            val seen = painted(panel ++ paintsOf(row(id)) ++ paintsOf(row(id).querySelector("td")))
            List(
              Option.when(own(3) != 255)(s"$name: the controls are ${own(3) * 100 / 255} % opaque"),
              Option.when(painted(panel ++ paintsOf(end)).zip(seen).exists((a, b) => (a - b).abs > 2))(s"$name: the color of the controls is not the color of the row")
            ).flatten
          check(wrong.isEmpty, s"$theme:${wrong.mkString("\n  ", "\n  ", "")}")
