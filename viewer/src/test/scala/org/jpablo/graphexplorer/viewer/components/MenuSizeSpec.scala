package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Val, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*

/** The size of the menus of the toolbar.
  *
  * The Actions menu has more than 30 rows. With no maximum height, it went past the bottom of a small window and broke
  * the layout of the app. It was also narrow (`w-48`), so many rows used two lines. The ⌘K palette has a maximum
  * height and scrolls, but it was short (`max-h-80`) and narrow too.
  *
  * Now the menus Add, Select and Actions are wider, and have a maximum height, and scroll. The palette is taller than
  * before, and as wide as the menus. The menu of the diagram has the size of the palette. The menus Add, Select and
  * Actions open above the bar of the canvas, so in a small window they leave more space than the palette.
  *
  * The test page has no stylesheet of the app, so these tests read the size classes. A real check in a small window
  * is in the browser.
  */
class MenuSizeSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "MenuSizeSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitTimeout: Duration = 120.seconds

  override def munitFixtures = List(mockStorageFixture())

  private def withToolbar(body: dom.Element => Unit): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state    = ViewerState(ViewTarget.diagram("menu-size-spec"), graphviz, initialSource = Some("digraph { a -> b }"))(using owner)
        val commands = Commands(state, RouterCommands(Router()))
        val root     = render(box, div(Toolbar(Val("Diagram"), commands, state), CreateToolbar(Val(DiagramView(state, commands)))))
        def loaded = state.loadStatus.now() == DiagramLoadStatus.Ready && state.fullGraphNow().nodeIds.contains(NodeId("a"))
        Waits
          .settle(loaded, timeoutMs = 20000)
          .map: _ =>
            check(loaded, "precondition: the diagram did not load")
            body(box)
          .transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  /** The size classes of the panel of a dropdown: its width (`w-…`), its maximum height (`max-h-…`), and the scroll. */
  private final case class Size(width: Option[String], maxHeight: Option[String], scrolls: Boolean) derives CanEqual

  private def sizeOf(panel: dom.Element): Size =
    val classes = panel.classList.toSeq
    Size(classes.find(_.startsWith("w-")), classes.find(_.startsWith("max-h-")), classes.contains("overflow-y-auto"))

  /** The panel of the toolbar menu whose button says `title`. */
  private def menuPanel(box: dom.Element, title: String): dom.Element =
    val found = box.querySelectorAll(".dropdown").toSeq.find: d =>
      Option(d.querySelector("[role=button]")).exists(_.textContent.trim == title)
    check(found.isDefined, s"the toolbar has no menu $title")
    found.get.querySelector(".dropdown-content")

  /** The panel of the ⌘K palette. */
  private def palettePanel(box: dom.Element): dom.Element =
    val input = box.querySelector("input[type=search]")
    check(input != null, "the toolbar has no palette")
    input.closest(".dropdown").querySelector(".dropdown-content")

  private val menus = Seq("Add", "Select", "Actions")

  test("Add, Select, Actions and the menu of the diagram have a maximum height, and scroll"):
    withToolbar: box =>
      val palette = sizeOf(palettePanel(box))
      check(palette.maxHeight.isDefined, s"the palette has no maximum height: $palette")
      menus.foreach: m =>
        val size = sizeOf(menuPanel(box, m))
        check(size.maxHeight.exists(_.startsWith("max-h-[min(28rem,")), s"$m: the maximum height is ${size.maxHeight}")
        check(size.scrolls, s"$m does not scroll: $size")
      val diagram = sizeOf(box.querySelector("#diagram-menu .dropdown-content"))
      check(diagram == palette, s"the menu of the diagram has the size $diagram, and the palette has $palette")

  test("Add, Select, Actions and the palette are wider than before, and have the same width"):
    withToolbar: box =>
      val palette = sizeOf(palettePanel(box))
      check(!Set(Some("w-48"), Some("w-52")).contains(palette.width), s"the palette is as narrow as before: $palette")
      menus.foreach: m =>
        val size = sizeOf(menuPanel(box, m))
        check(!size.width.contains("w-48"), s"$m is as narrow as before: $size")
        check(size.width == palette.width, s"$m: the width is ${size.width}, the palette has ${palette.width}")

  test("the palette is taller than before"):
    withToolbar: box =>
      val palette = sizeOf(palettePanel(box))
      check(palette.maxHeight.isDefined && !palette.maxHeight.contains("max-h-80"), s"the palette is as short as before: $palette")
