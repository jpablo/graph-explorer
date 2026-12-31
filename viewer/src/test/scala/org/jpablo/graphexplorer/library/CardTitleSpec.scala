package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples.ExampleSource
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The title and the badges of a card on the home page. Requested on 2026-12-02: "fix the long titles that push the
  * badges out of the cards. also let's add a 2nd card next to the engine card with the layout (but single word)".
  *
  * The rules:
  *   - The title of a card (`[data-card-title]`) holds only the name. Its `title` attribute holds the full name, so a
  *     title that the CSS cuts to two lines still shows in full on hover.
  *   - The badges of a card are in their own row (`.card-badges`), not in the title. Thus a long title cannot push them
  *     out of the card.
  *   - The card of an example has two badges: the format ("DOT" or "Mermaid"), then the layout as one word
  *     (`ExampleSource.layoutWord`). For Graphviz, the word is the value of the `layout` attribute (dot, neato, fdp,
  *     sfdp, twopi, circo, osage, patchwork), or "manual" for the example with a layout file. For Mermaid, the word is
  *     the kind of the diagram in lower case (flowchart, sequence, gantt, ...).
  *
  * The unit tests run without the CSS of the app, so they check the structure. The browser check covers the look.
  */
class CardTitleSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "CardTitleSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def after(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    js.timers.setTimeout(ms.toDouble)(p.success(()))
    p.future

  private val longName =
    "The typed SessionState(common: Common, life: Life) (sketch: tmp/typed-session-state/TypedSessionState.scala) " +
      "evolve: (SessionState, Logged) => Either[OutOfOrder, SessionState]. Each arrow is a case of evolve."

  private def example(name: String): ExampleSource =
    DotExamples.examples.getOrElse(name, throw AssertionError(s"[$checkPrefix] no example '$name'"))

  private def shown: Seq[(String, ExampleSource)] =
    DotExamples.examples.toSeq.filter: (_, e) =>
      e.path != DotExamples.emptyGraph.path && e.path != DotExamples.emptyMermaidGraph.path

  // ------------------------------------------------------------ the layout word

  test("the layout word of an example is one word: the layout of Graphviz, or the kind of the Mermaid diagram"):
    shown.foreach: (name, e) =>
      check(e.layoutWord.nonEmpty && !e.layoutWord.exists(_.isWhitespace), s"$name has the layout word '${e.layoutWord}'")
    val expected = Seq(
      "Manual: Cellular respiration"                          -> "manual",
      "Hierarchical: CI/CD pipeline"                          -> "dot",
      "Spring model: Rail travel times"                       -> "neato",
      "Force-directed placement: Services by team"            -> "fdp",
      "Multilevel force-directed placement: npm dependencies" -> "sfdp",
      "Radial: Blast radius of a change"                      -> "twopi",
      "Circular: Hash ring"                                   -> "circo",
      "Clustered: Cloud deployment"                           -> "osage",
      "Squarified treemap: Cloud bill"                        -> "patchwork",
      "Finite State Machine"                                  -> "dot",
      "Colors"                                                -> "neato",
      "Mermaid: Microservices"                                -> "flowchart",
      "Sequence Diagram"                                      -> "sequence",
      "Gantt Chart"                                           -> "gantt"
    )
    expected.foreach: (name, w) =>
      check(example(name).layoutWord == w, s"$name has the layout word '${example(name).layoutWord}', not '$w'")

  // ------------------------------------------------------------ the card of a diagram

  test("the card of a diagram with a long title keeps the badges in their own row, and the title has the full name"):
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      val summary = DiagramSummary(DiagramId("card-title-spec"), "card-title-spec", 1L, 1L)
      val info    = DiagramCardInfo(DiagramFormat.DOT, longName, Some("digraph"))
      val root    = render(box, diagramCard(graphviz, Router(), Val(true), Some(info), summary))
      after(50).map: _ =>
        try
          val title = Option(box.querySelector("[data-card-title]"))
          check(title.isDefined, "the card has no [data-card-title]")
          check(title.get.textContent.trim == longName, s"the title holds more than the name: '${title.get.textContent.trim}'")
          check(title.get.getAttribute("title") == longName, s"the title attribute is '${title.get.getAttribute("title")}'")
          val badges = Option(box.querySelector(".card-badges"))
          check(badges.isDefined, "the card has no .card-badges row")
          check(!title.get.contains(badges.get) && !badges.get.contains(title.get), "the badges and the title are in one element")
          val texts = badges.get.querySelectorAll(".badge").toSeq.map(_.textContent.trim)
          check(texts == Seq("DOT"), s"the badges are $texts, not DOT")
        finally
          root.unmount()
          box.remove()

  // Almost each DOT diagram is a `digraph`, so the word on each card did not help. Requested as a small point of the
  // library page in the UI revamp.
  test("the kind of a diagram shows only when it tells something"):
    def word(format: DiagramFormat, kind: Option[String]) = kindWord(DiagramCardInfo(format, "x", kind))
    check(word(DiagramFormat.DOT, Some("digraph")).isEmpty, "digraph shows on the card")
    check(word(DiagramFormat.DOT, Some("graph")).contains("undirected"), "a graph does not show as undirected")
    check(word(DiagramFormat.Mermaid, Some("sequence")).contains("sequence"), "the kind of a Mermaid diagram does not show")
    check(word(DiagramFormat.PlantUML, None).isEmpty, "a diagram with no kind shows a kind")

  // ------------------------------------------------------------ the card of an example

  test("the card of an example shows the format badge and then the layout word badge, out of the title"):
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val settings = Var(ViewerSettings(libraryTab = Some("Examples")))
    withGraphvizAsync: graphviz =>
      val router = Router()
      val root   = render(box, libraryBody(graphviz, router, RouterCommands(router), settings))
      after(100).map: _ =>
        try
          val cards = box.querySelectorAll(".example-card[data-example-name]").toSeq
          check(cards.size == shown.size, s"the tab shows ${cards.size} cards, not ${shown.size}")
          cards.foreach: card =>
            val name  = card.getAttribute("data-example-name")
            val e     = example(name)
            val title = Option(card.querySelector("[data-card-title]"))
            check(title.exists(_.textContent.trim == name), s"$name: the title is '${title.map(_.textContent.trim)}'")
            check(title.exists(_.getAttribute("title") == name), s"$name: the title attribute is not the name")
            val badges = Option(card.querySelector(".card-badges")).toSeq.flatMap(_.querySelectorAll(".badge").toSeq)
            val texts  = badges.map(_.textContent.trim)
            check(texts == Seq(e.format.toString, e.layoutWord), s"$name: the badges are $texts, not ${e.format} and ${e.layoutWord}")
        finally
          root.unmount()
          box.remove()
