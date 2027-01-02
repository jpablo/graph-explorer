package org.jpablo.graphexplorer.viewer.backends.mermaid

import com.raquo.laminar.api.L.EventBus
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.{literal, withWarnings}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.URL
import org.jpablo.graphexplorer.viewer.models.{ElementId, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, TimerHelpers}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** A canvas edit does not remove the link of a Mermaid subgraph (`click S href "url"`) with no message.
  *
  * Mermaid 11.12.0 draws no link on a subgraph. `FlowDB.setLink` keeps the URL only on a vertex, and a subgraph has a
  * vertex only when an arrow, a `style` line or a `:::` names it. But the line is text of the user. `setLink` also gives
  * the class `clickable` to the subgraph. The source does not have that class, thus an edit must not write it.
  */
class MermaidSubgraphLinkSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "MermaidSubgraphLinkSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def source(statements: String*): String = ("flowchart LR" +: statements).mkString("\n")

  /** The text after each of two canvas edits: the color of the node A is red, and then it is blue. */
  private def afterTwoEdits(name: String, text: String): Future[Vector[String]] =
    var texts = Vector.empty[String]
    withGraphvizAsync: graphviz =>
      val state =
        ViewerState(ViewTarget.diagram(s"subgraph-link-$name"), graphviz, errorBus = EventBus[String](), initialSource = Some(text))

      def edit(color: String): Future[Unit] =
        for
          _ <- waitFor("the Mermaid parse")(state.loadStatus.now() == DiagramLoadStatus.Ready)
          _ = check(state.phases.fullGraphV.now().nodeIds.contains(NodeId("A")), "setup: the graph has the node A")
          _ <- afterMicrotasks(state.runSourceCommand(SourceCommand.SetAttribute(Set[ElementId](NodeId("A")), "color", color)))
          _ <- afterMicrotasks:
            same(state.reformatOffer.now().fold("")(_.message), "", "the viewer refused the edit")
            check(state.sourceText.now().contains(s"stroke:$color"), s"the edit did not apply: ${literal(state.sourceText.now())}")
            texts = texts :+ state.sourceText.now()
        yield ()

      same(state.sourceText.now(), text, "setup: the viewer shows the text")
      edit("red").flatMap(_ => edit("blue"))
    .map(_ => texts)

  /** After each canvas edit, the text has each of `clickLines` one time, and no class `clickable`. */
  private def keepsLink(name: String, text: String, clickLines: String*)(using munit.Location): Unit =
    test(s"a canvas edit keeps the link of a subgraph: $name"):
      afterTwoEdits(name.replaceAll("[^a-z]+", "-"), text).map: texts =>
        same(texts.size, 2, "setup: the count of the edits")
        texts.foreach: after =>
          val lines = after.linesIterator.map(_.trim).toVector
          same(lines.filter(_.startsWith("click ")), clickLines.toVector, s"the `click` lines after the edit: ${literal(after)}")
          check(!lines.exists(_.matches("class .*clickable.*")), s"the edit wrote the class of Mermaid: ${literal(after)}")

  private val subgraph = "subgraph S\nA\nend"
  private val link     = "click S href \"https://x.y\""
  private val fullLink = "click S href \"https://x.y/a?b=1&c=2\" \"Open S\" _blank"

  // ------------------------------------------------------------------ the subgraph has no vertex in Mermaid

  keepsLink("no vertex", source(subgraph, link), link)
  keepsLink("no vertex, with a tooltip and a target", source(subgraph, fullLink), fullLink)

  // ------------------------------------------------------------------ the subgraph has a vertex in Mermaid

  keepsLink("an arrow before the subgraph", source("B --> S", link, subgraph), link)
  keepsLink("an arrow before the link", source(subgraph, "B --> S", link), link)
  keepsLink("an arrow after the link", source(subgraph, link, "B --> S"), link)
  keepsLink("a style line before the link", source(subgraph, "style S fill:#f00", link), link)
  keepsLink("an arrow, with a tooltip and a target", source("B --> S", fullLink, subgraph), fullLink)

  // Mermaid changes `#part;` into an internal code before it parses. The vertex of a node has the same fault.
  keepsLink(
    "an arrow, with entity codes in the link",
    source("B --> S", subgraph, "click A href \"https://x.y/#part;1\" \"C #amp; D\"", "click S href \"https://x.y/#part;2\" \"E #amp; F\""),
    "click A href \"https://x.y/#part;1\" \"C #amp; D\"", "click S href \"https://x.y/#part;2\" \"E #amp; F\""
  )

  // ------------------------------------------------------------------ a tooltip that Mermaid cleans

  // `FlowDB` cleans the tooltip: `List<T>` becomes `List`, and `a < b` becomes `a &lt; b`. The tooltip `<T>` becomes empty.
  for (kind, tooltip) <- List("a tag" -> "Open List<T>", "a less-than sign" -> "a < b", "only a tag" -> "<T>") do
    val line = s"click S href \"https://x.y\" \"$tooltip\""
    keepsLink(s"no vertex, and the tooltip has $kind", source(subgraph, line), line)
    keepsLink(s"an arrow, and the tooltip has $kind", source("B --> S", line, subgraph), line)

  // A label with `<` starts the parse of `MermaidSecondRead`, and the link starts the parse of `MermaidSubgraphLinks`.
  test("a canvas edit keeps the link of a subgraph and a label that Mermaid cleans"):
    afterTwoEdits("a-label-that-mermaid-cleans", source("B[\"List<T>\"]", subgraph, link)).map: texts =>
      texts.foreach: after =>
        check(after.contains("List<T>"), s"the edit changed the label: ${literal(after)}")
        check(after.linesIterator.exists(_.trim == link), s"the edit removed the link: ${literal(after)}")

  // ------------------------------------------------------------------ more than one subgraph, and other content

  keepsLink(
    "two subgraphs and a node",
    source(subgraph, "subgraph T\nC\nend", "subgraph U\nD\nend", "click A href \"a\"", "click U href \"u\" \"Open U\"", link),
    "click A href \"a\"", link, "click U href \"u\" \"Open U\""
  )
  keepsLink("a subgraph in a subgraph", source("subgraph W", subgraph, link, "end"), link)
  keepsLink("the last of two links", source(subgraph, "click S href \"first\"", link), link)
  keepsLink("the short form of the line", source(subgraph, "click S \"https://x.y\""), link)

  test("the link of a subgraph does not remove the title of the diagram"):
    val text = "---\ntitle: Services\n---\n" + source(subgraph, link)
    afterTwoEdits("with-a-title", text).map: texts =>
      texts.foreach(after => check(after.startsWith("---\ntitle: Services\n---\n"), s"the edit removed the title: ${literal(after)}"))

  test("a subgraph with the class `clickable` and no link keeps its class"):
    val text = source(subgraph, "class S clickable")
    afterTwoEdits("the-class-of-the-user", text).map: texts =>
      texts.foreach: after =>
        check(after.linesIterator.exists(_.trim == "class S clickable"), s"the edit removed the class: ${literal(after)}")
        check(!after.contains("click S"), s"the edit wrote a link: ${literal(after)}")

  // ------------------------------------------------------------------ the second parse

  /** The `URL` of the group `S` in the graph that the app reads from `text`. */
  private def urlOfS(text: String): Future[Option[String]] =
    RealMermaid.readWithMermaid(text).map(_.get.groups.get(GroupId("S")).flatMap(_.attributes.get(URL.attrId)).map(_.toString))

  test("the link of a subgraph keeps a text that Mermaid reads as an entity code"):
    urlOfS(source(subgraph, "click S href \"https://x.y/#part;1\"")).map: url =>
      same(url, Some("https://x.y/#part;1"), "the URL of the subgraph")

  // Mermaid ignores this line, as it ignores a `class` line before its subgraph. The app reads what Mermaid draws.
  test("a `click` line before its subgraph gives no link"):
    urlOfS(source(link, subgraph)).map: url =>
      same(url, None, "the URL of the subgraph")

  test("a failure of the second parse gives a warning and no link, and the parser gets its database back"):
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(source(subgraph, link)).toFuture.map: diagram =>
        val db = diagram.db.get
        def urls(text: String): List[Option[String]] =
          val copy = js.Dynamic.literal(text = text, parser = diagram.parser).asInstanceOf[Diagram]
          MermaidSubgraphLinks
            .withLinks(copy, db, Map.empty, List(MermaidSubgraph("S", classes = List("clickable"))), Map.empty)
            .map(_.link.map(_.url))
        same(urls(diagram.text), List(Some("https://x.y")), "setup: the link of a correct text")
        val (afterFailure, warnings) = withWarnings(urls("flowchart LR\nA["))
        same(afterFailure, List(None), "the link after the failure")
        check(warnings.exists(_.contains("the link of these subgraphs: S.")), s"the warnings: $warnings")
        check(diagram.parser.get.parser.get.yy eq db, "the parser does not have its database")
