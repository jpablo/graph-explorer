package org.jpablo.graphexplorer.library

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Var, div, idAttr, render, styleAttr}
import munit.FunSuite
import org.jpablo.graphexplorer.board.BoardFileView
import org.jpablo.graphexplorer.gxcore.model.{Board, DiagramMetadata, LibraryEntry}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{Commands, DiagramChoices, Place, RouterCommands, Toolbar}
import org.jpablo.graphexplorer.viewer.desktop.{DesktopClose, DesktopDocumentRegistry, DesktopViewWiring}
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerSettings, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, CommandWindows, DiagramLists, KeyEvents, Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The file of a diagram on the screen. Requested on 2027-01-01: "I don't know how to see the file name. I only see the
  * diagram title."
  *
  * The rules:
  *   - On the desktop, a card, a row, a card of the grid and the title of the editor show the file. The full path is
  *     under the pointer.
  *   - The text of the file does not repeat a name that is the name of the file.
  *   - In the web app, a diagram has no file, and the page has no element for it.
  *
  * `ShownFileSpec` has the rules of the text.
  */
class FileOnScreenSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "FileOnScreenSpec"

  override def munitFixtures = List(mockStorageFixture())

  override def beforeEach(context: BeforeEach): Unit = DesktopDocumentRegistry.reset()

  private val docs = "/home/me/Documents/Graph Explorer"

  private def titled(title: String) = s"digraph G {\n  label=\"$title\"\n  a -> b\n}"
  private val noTitle               = "digraph G {\n  a -> b\n}"

  private val (flowOne, flowTwo, plain, plainInFolder, lost, board) = (
    s"$docs/demo/orders.dot",
    "/home/me/work/demo/orders-v2.dot",
    s"$docs/stock.dot",
    s"$docs/demo/returns.dot",
    s"$docs/demo/lost.dot",
    s"$docs/demo/Plan.gxboard"
  )

  /** The desktop library with two diagrams of one title, two diagrams with no title, a file that is missing, and a
    * board.
    */
  private def withDesktop(body: FakeDesktopShell => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    val shell     = FakeDesktopShell()
    shell.folder = docs
    shell.home = Some("/home/me")
    shell.install()
    shell.files(flowOne) = titled("Order flow")
    shell.files(flowTwo) = titled("Order flow")
    shell.files(plain) = noTitle
    shell.files(plainInFolder) = noTitle
    shell.files(board) = Board.render(Board.empty)
    for (path, i) <- Seq(flowOne, flowTwo, plain, plainInFolder, lost, board).zipWithIndex do
      shell.putEntry(LibraryEntry(path, DiagramMetadata(), createdAt = i + 1, updatedAt = i + 1))
    DesktopLibrary
      .load()
      .flatMap: library =>
        Library.install(library)
        body(shell)
      .transform: outcome =>
        Library.restoreDefault()
        DesktopClose.reset()
        DesktopDocumentRegistry.reset()
        shell.uninstall()
        dom.window.history.replaceState(null, "", startHref)
        outcome

  private def withBox(id: String, width: Int)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.id = id
    box.setAttribute("style", s"position: fixed; left: 0; top: 0; width: ${width}px; height: 900px; overflow: auto; z-index: 9999")
    dom.document.body.appendChild(box)
    Future.unit.flatMap(_ => body(box)).transform: outcome =>
      box.remove()
      outcome

  /** The library page, with the styles of the app. */
  private def withLibrary(list: Boolean, width: Int = 1100)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some("islands")):
      withBox("projects-view", width): box =>
        withGraphvizAsync: graphviz =>
          val router = Router()
          val root = render(box, libraryBody(graphviz, router, RouterCommands(router), Var(ViewerSettings(libraryListMode = list))))
          Waits.settle(box.querySelector(".library-detail") != null).flatMap(_ => body(box)).transform: outcome =>
            root.unmount()
            outcome

  private def objects(box: dom.Element): Seq[dom.Element] = box.querySelectorAll(".library-card, .library-row").toSeq
  private def nameOf(item: dom.Element): String           = item.querySelector(".library-name").textContent
  private def lineOf(item: dom.Element): Option[String]   = Option(item.querySelector(".library-file")).map(_.textContent)
  private def tipOf(e: dom.Element, selector: String): Option[String] =
    Option(e.querySelector(selector)).map(_.getAttribute("title"))

  // ------------------------------------------------------------ the library page

  for (look, list) <- Seq("card" -> false, "row" -> true) do
    test(s"each $look of the desktop library shows its file, and no file name shows two times"):
      withDesktop: _ =>
        withLibrary(list): box =>
          val shown = objects(box).map(item => (nameOf(item), lineOf(item)))
          same(
            shown.toSet,
            Set(
              ("Order flow", Some("demo/orders.dot")),
              ("Order flow", Some("~/work/demo/orders-v2.dot")),
              ("stock.dot", None),
              ("returns.dot", Some("demo/")),
              ("lost.dot", Some("demo/")),
              ("Plan.gxboard", Some("demo/"))
            )
          )
          same(shown.distinct.size, shown.size, "two objects look the same")
          Future.unit

    test(s"the full path is under the pointer, on the line of a $look and on a name that is the file name"):
      withDesktop: _ =>
        withLibrary(list): box =>
          def item(name: String) = objects(box).find(nameOf(_) == name).getOrElse(fail(s"no object has the name $name"))
          same(tipOf(item("returns.dot"), ".library-file"), Some(plainInFolder))
          same(tipOf(item("stock.dot"), ".library-name"), Some(plain))
          same(tipOf(item("Order flow"), ".library-name"), Some("Order flow"), "the tip of a title")
          same(
            objects(box).filter(nameOf(_) == "Order flow").flatMap(tipOf(_, ".library-file")).toSet,
            Set(flowOne, flowTwo)
          )
          Future.unit

    test(s"a $look of the web library has no line for a file, and no empty space"):
      LibraryFixture.clear()
      Library.createDiagram("Order flow", noTitle)
      withLibrary(list): box =>
        same(objects(box).map(nameOf), Seq("Order flow"))
        same(box.querySelectorAll(".library-file, .gx-path, .gx-path-extension").length, 0, "the parts of a file")
        val item = objects(box).head
        val name = item.querySelector(".library-name").getBoundingClientRect()
        if list then
          val row = item.getBoundingClientRect()
          check(((name.top + name.bottom) - (row.top + row.bottom)).abs < 3, "the name is not in the middle of the row")
        else
          val gap = item.querySelector(".library-detail").getBoundingClientRect().top - name.bottom
          check(gap < 8, s"the space between the name and the date is $gap px")
        Future.unit

  test("the search finds a diagram by its folder and the name of its file"):
    withDesktop: _ =>
      withLibrary(list = false): box =>
        val field = box.querySelector(".library-search input").asInstanceOf[dom.html.Input]
        field.value = "demo/orders"
        field.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))
        Waits.settle(objects(box).size == 2).map: _ =>
          same(objects(box).flatMap(lineOf).toSet, Set("demo/orders.dot", "~/work/demo/orders-v2.dot"))

  // A title and a path can be long. The folder gives its space first, and the cut is at its start.
  test("a long path keeps the file name and the folder next to it, in a card and in a row"):
    val long = s"/home/me/${(1 to 12).map(i => s"a-long-folder-$i").mkString("/")}/demo/orders-of-the-shop.dot"
    withDesktop: shell =>
      shell.files(long) = titled("Long")
      shell.putEntry(LibraryEntry(long, DiagramMetadata(), createdAt = 9, updatedAt = 9))
      Library.desktop.get.refresh().flatMap: _ =>
        def checkIn(box: dom.Element): Future[Unit] =
          val item = objects(box).find(nameOf(_) == "Long").getOrElse(fail("the diagram is not on the page"))
          val line = item.querySelector(".library-file").getBoundingClientRect()
          val file = item.querySelector(".gx-path-file")
          val root = item.querySelector(".gx-path-folder").asInstanceOf[dom.html.Element]
          check(file.scrollWidth <= file.clientWidth, s"the file name is cut: ${file.scrollWidth} in ${file.clientWidth} px")
          check(root.scrollWidth > root.clientWidth, "precondition: the folder is not cut")
          check(file.getBoundingClientRect().right <= line.right + 0.5, "the file name goes out of its line")
          check(line.right <= item.getBoundingClientRect().right + 0.5, "the line goes out of its object")
          // The end of the text of the folder touches the file name, so the cut is at the start.
          val text = dom.document.createRange()
          text.selectNodeContents(root)
          val end = text.getBoundingClientRect().right
          check((end - file.getBoundingClientRect().left).abs < 1.5, s"the folder ends at $end, and the file name starts at ${file.getBoundingClientRect().left}")
          Future.unit
        withLibrary(list = false)(checkIn).flatMap(_ => withLibrary(list = true, width = 760)(checkIn))

  // ------------------------------------------------------------ the open diagram

  /** The title bar of the open file `path`, with the styles of the app. */
  private def withTitleBar(path: String, width: Int = 1100)(body: (ViewerState, dom.html.Element) => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    Library.desktop.get.openPath(path).flatMap: _ =>
      val session = DesktopDocumentRegistry.find(path).getOrElse(fail("precondition: the file is not open"))
      AppStyles.withTheme(Some("islands")):
        withBox("title-bar-box", width): box =>
          withGraphvizAsync: graphviz =>
            val state  = ViewerState(ViewTarget.File(session.id), graphviz)(using owner)
            val detach = DesktopViewWiring.attach(state)
            val bar    = Toolbar(state.displayTitle, Commands(state, RouterCommands(Router())), state)
            val root   = render(box, div(idAttr := "top-level", styleAttr := "height: 600px", bar))
            Waits.settle(state.loadStatus.now() != DiagramLoadStatus.Loading).flatMap(_ => body(state, box)).transform: outcome =>
              root.unmount()
              detach()
              outcome
    .transform: outcome =>
      owner.killSubscriptions()
      outcome

  private def titleText(box: dom.Element): String = DiagramLists.button(box).textContent

  test("the title of the editor shows the file, and the full path is under the pointer"):
    withDesktop: _ =>
      for
        _ <- withTitleBar(flowOne): (_, box) =>
          same(box.querySelector(".gx-title-text").textContent, "Order flow")
          same(titleText(box), "Order flowdemo/orders.dot")
          check(DiagramLists.button(box).getAttribute("title").endsWith(s"\n$flowOne"), "the tip has no full path")
          Future.unit
        _ <- withTitleBar(plainInFolder): (_, box) =>
          same(titleText(box), "demo/returns.dot", "the title of a file with no title")
          Future.unit
        _ <- withTitleBar(plain)((_, box) => Future.successful(same(titleText(box), "stock.dot")))
      yield ()

  test("the file in the title follows an edit of the title and a rename of the file"):
    withDesktop: _ =>
      withTitleBar(plain): (state, box) =>
        state.sourceText.set(titled("Stock of the shop"))
        for
          _ <- Waits.settle(titleText(box).startsWith("Stock of"))
          _ = same(titleText(box), "Stock of the shopstock.dot")
          _ <- Library.desktop.get.renameFile(state.documentSessionNow.get.id, "goods.dot")
          _ <- Waits.settle(titleText(box).endsWith("goods.dot"))
        yield same(titleText(box), "Stock of the shopgoods.dot")

  test("in a narrow window, the folder gives its space before the title and the file name"):
    withDesktop: _ =>
      withTitleBar(flowTwo, width = 700): (_, box) =>
        def cut(selector: String) =
          val e = box.querySelector(selector)
          e.scrollWidth > e.clientWidth
        check(cut(".gx-path-folder"), "precondition: the folder is not cut")
        check(!cut(".gx-title-text"), "the title is cut")
        check(!cut(".gx-path-file"), "the file name is cut")
        Future.unit

  test("the grid of the title shows the file of each diagram, and its search reads the path"):
    withDesktop: _ =>
      withTitleBar(flowOne): (_, box) =>
        def lines = DiagramLists.rows.map(card => (Menus.labelOf(card), Option(card.querySelector(".gx-card-file")).map(_.textContent)))
        DiagramLists.button(box).click()
        same(
          lines.toSet,
          Set(
            ("Order flow", Some("demo/orders.dot")),
            ("Order flow", Some("~/work/demo/orders-v2.dot")),
            ("stock", None),
            ("returns", Some("demo/")),
            ("lost", Some("demo/"))
          )
        )
        same(DiagramLists.rows.flatMap(row => Option(row.querySelector(".gx-path-extension"))).map(_.textContent), Seq.fill(3)(".dot"))
        check(DiagramLists.examples.forall(_.querySelector(".gx-path, .gx-path-extension") == null), "an example has a file")
        DiagramLists.field.value = "orders-v2"
        DiagramLists.field.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))
        Waits.settle(DiagramLists.rows.size == 1).map: _ =>
          same(lines, Seq(("Order flow", Some("~/work/demo/orders-v2.dot"))))
          DiagramLists.button(box).click()

  test("an open file that is not in the library shows its file, in the grid and in the quick switch"):
    withDesktop: shell =>
      withTitleBar(flowOne): (state, _) =>
        DesktopDocumentRegistry.record("/srv/demo/orders.dot", "base", titled("Order flow"))
        val places = DesktopDocumentRegistry.all.flatMap(Place.ofFile).toVector
        val files  = DiagramChoices.forPlaces(places, state.languages, open = None).flatMap(_.file).map(_.text)
        same(files.toSet, Set("demo/orders.dot", "/srv/demo/orders.dot"))
        Future.unit

  // ------------------------------------------------------------ the command window

  /** Open the command window of the title bar in `box`, search `term`, and give the rows of the diagrams to `read`. */
  private def withSearch[A](box: dom.Element, term: String)(read: Seq[dom.html.Element] => A): A =
    box.querySelector("#command-search").asInstanceOf[dom.html.Button].click()
    val field = CommandWindows.field.getOrElse(fail("the command window is not open"))
    try
      field.value = term
      field.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))
      read(CommandWindows.rows.filter(_.querySelector(".bi-file-earmark") != null))
    finally field.dispatchEvent(KeyEvents.keyDown("Escape"))

  private def partsOf(row: dom.Element): (String, Option[String], Option[String]) =
    def text(selector: String) = Option(row.querySelector(selector)).map(_.textContent)
    (Menus.labelOf(row), text(".gx-path-extension"), text(".gx-path"))

  test("the command window shows the file of each diagram, and its search reads the path"):
    withDesktop: _ =>
      withTitleBar(plain): (_, box) =>
        withSearch(box, "order"): rows =>
          same(
            rows.map(partsOf).toSet,
            Set(("Order flow", None, Some("demo/orders.dot")), ("Order flow", None, Some("~/work/demo/orders-v2.dot")))
          )
          same(rows.map(_.getAttribute("title")).toSet, Set(s"Open the diagram\n$flowOne", s"Open the diagram\n$flowTwo"))
        withSearch(box, "demo/returns")(rows => same(rows.map(partsOf), Seq(("returns", Some(".dot"), Some("demo/")))))
        Future.unit

  // Two diagrams can have one title and one file name. Then only the folder separates them.
  test("a long title in the command window leaves the space for the folder and the file name"):
    val long = Seq(s"$docs/demo/orders-of-the-shop.dot", s"$docs/draft/orders-of-the-shop.dot")
    withDesktop: shell =>
      for path <- long do
        shell.files(path) = titled("All the orders of the shop, " * 6)
        shell.putEntry(LibraryEntry(path, DiagramMetadata(), createdAt = 9, updatedAt = 9))
      Library.desktop.get.refresh().flatMap: _ =>
        withTitleBar(plain): (_, box) =>
          withSearch(box, "orders-of-the-shop"): rows =>
            same(rows.flatMap(partsOf(_)._3).toSet, Set("demo/orders-of-the-shop.dot", "draft/orders-of-the-shop.dot"))
            for row <- rows do
              def isCut(selector: String) =
                val part = row.querySelector(selector)
                part.scrollWidth > part.clientWidth
              check(isCut(".gx-menu-text"), s"precondition: the title is not cut: ${row.textContent}")
              check(!isCut(".gx-path-folder"), "the folder is cut")
              check(!isCut(".gx-path-file"), "the file name is cut")
              check(
                row.querySelector(".gx-path-file").getBoundingClientRect().right <= row.getBoundingClientRect().right,
                "the file name goes out of its row"
              )
          Future.unit

  // ------------------------------------------------------------ the page of a board

  test("the page of a board file shows its file"):
    withDesktop: _ =>
      Library.desktop.get.open(DiagramId(Library.desktop.get.boardsNow().head.id)).flatMap: _ =>
        val session = DesktopDocumentRegistry.find(board).getOrElse(fail("precondition: the board is not open"))
        withBox("board-box", 1000): box =>
          withGraphvizAsync: graphviz =>
            val root = render(box, BoardFileView(session.id, graphviz, Router(), com.raquo.laminar.api.L.EventBus[String](), Library.loadViewerSettings().signal))
            Waits.settle(box.querySelector("#board-name") != null).map: _ =>
              try same(box.querySelector("#board-name").textContent, "demo/Plan.gxboard")
              finally root.unmount()

  test("the menu Add diagram of a board shows the file of each diagram"):
    withDesktop: _ =>
      Library.desktop.get.open(DiagramId(Library.desktop.get.boardsNow().head.id)).flatMap: _ =>
        val session = DesktopDocumentRegistry.find(board).getOrElse(fail("precondition: the board is not open"))
        withBox("board-box", 1000): box =>
          withGraphvizAsync: graphviz =>
            val root = render(box, BoardFileView(session.id, graphviz, Router(), com.raquo.laminar.api.L.EventBus[String](), Library.loadViewerSettings().signal))
            def button = box.querySelector("#board-add > button").asInstanceOf[dom.html.Button]
            def rows   = Menus.opened.toSeq.flatMap(Menus.rowsOf)
            Waits
              .settle(button != null)
              .flatMap: _ =>
                button.click()
                Waits.settle(rows.size == 5)
              .map: _ =>
                same(
                  rows.map(partsOf).toSet,
                  Set(
                    ("Order flow", None, Some("demo/orders.dot")),
                    ("Order flow", None, Some("~/work/demo/orders-v2.dot")),
                    ("stock", Some(".dot"), None),
                    ("returns", Some(".dot"), Some("demo/")),
                    ("lost", Some(".dot"), Some("demo/"))
                  )
                )
                check(rows.exists(_.getAttribute("title") == s"Order flow\n$flowTwo"), "no row has the full path under the pointer")
                // A typed letter finds a row by its name, also when the row has two lines.
                Menus.opened.foreach(_.dispatchEvent(KeyEvents.keyDown("r")))
                same(rows.filter(_.classList.contains("gx-menu-row-active")).map(Menus.labelOf), Seq("returns"), "the row of the letter r")
              .transform: outcome =>
                Menus.opened.foreach(_ => button.click())
                root.unmount()
                outcome

  // The shell of an older build sends no home folder, and a shell can refuse the command.
  test("with no folders from the shell, the app shows the full path"):
    withDesktop: shell =>
      shell.refusals("diagrams_folder") = ("DIAGRAMS_FOLDER_INVALID", "GX_DIAGRAMS_DIR must be an absolute path")
      DesktopLibrary.load().map: library =>
        same(library.folders, KnownFolders.none)
        same(library.fileOf(shell.keyOf(flowOne)).map(_.text), Some(flowOne))
        library.close()
