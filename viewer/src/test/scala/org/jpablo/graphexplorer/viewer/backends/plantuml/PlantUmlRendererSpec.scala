package org.jpablo.graphexplorer.viewer.backends.plantuml

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat, RenderOnlyDiagram}
import org.jpablo.graphexplorer.viewer.backends.graphviz.{BundledExampleSources, DotExamples}
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.{attempt, firstLine, oneByOne}
import org.jpablo.graphexplorer.viewer.settings.RendererChoice
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js
import scala.util.{Failure, Success}

/** The real PlantUML engine (`@plantuml/core`) draws a PlantUML source, as the canvas does (M.17).
  *
  * The renderer only draws: the extractor has no graph of a PlantUML source. A remote include makes no request: the
  * renderer blocks an include that names a URL, and it draws a message in place of the diagram.
  */
class PlantUmlRendererSpec extends FunSuite with LoggedChecks with TestHelpers:

  def checkPrefix = "PlantUmlRendererSpec"

  // The first load of the engine takes some seconds in a headless browser.
  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private val classDiagram =
    """@startuml
      |class Customer {
      |  name : String
      |}
      |class Order
      |Customer --> Order : places
      |@enduml
      |""".stripMargin

  private val sequenceDiagram =
    """@startuml
      |participant Client
      |participant Server
      |Client -> Server : request
      |Server --> Client : response
      |@enduml
      |""".stripMargin

  private def draw(text: String): Future[dom.svg.SVG] =
    PlantUmlRenderer().textToSvg(text).map(_.svg.ref)

  /** The URLs that the page asked for while `body` ran: each `fetch`, each `XMLHttpRequest`, each new script or
    * image element with a source, and each new entry of the resource timing of the page.
    */
  private def requestsDuring[A](body: => Future[A]): Future[(A, Seq[String])] =
    val g         = dom.window.asInstanceOf[js.Dynamic]
    val asked     = js.Array[String]()
    val fetch     = g.fetch
    val xhrOpen   = g.XMLHttpRequest.prototype.open
    val resources = dom.window.performance.getEntriesByType("resource").length
    g.fetch = ((input: js.Any, init: js.Any) => { asked.push(s"fetch $input"); fetch.call(g, input, init) }): js.Function2[js.Any, js.Any, js.Any]
    g.XMLHttpRequest.prototype.open = ((self: js.Dynamic, method: js.Any, url: js.Any) =>
      asked.push(s"xhr $url")
      xhrOpen.call(self, method, url)
    ): js.ThisFunction2[js.Dynamic, js.Any, js.Any, js.Any]
    val observer = new dom.MutationObserver((records, _) =>
      for
        record <- records
        node   <- record.addedNodes
      do
        node match
          case e: dom.Element if e.hasAttribute("src") => asked.push(s"${e.tagName} ${e.getAttribute("src")}")
          case _                                     => ()
    )
    observer.observe(dom.document, new dom.MutationObserverInit { childList = true; subtree = true })
    def restore(): Unit =
      g.fetch = fetch
      g.XMLHttpRequest.prototype.open = xhrOpen
      observer.disconnect()
    attempt(body).flatMap: result =>
      // A request of a script tag shows in the resource timing a moment after the tag.
      val settled = Promise[Unit]()
      js.timers.setTimeout(300)(settled.success(()))
      settled.future.map: _ =>
        restore()
        val entries = dom.window.performance.getEntriesByType("resource").toSeq.drop(resources)
        val timed   = entries.map(_.name).filterNot(n => n.startsWith("data:") || n.startsWith("blob:"))
        (result.get, asked.toSeq ++ timed.map(n => s"resource $n"))

  test("the real engine draws a class diagram and a sequence diagram, with the names of their elements"):
    val expected = Seq(classDiagram -> Seq("Customer", "Order", "name", "places"), sequenceDiagram -> Seq("Client", "Server", "request", "response"))
    oneByOne(expected)((text, names) => attempt(draw(text)).map(_ -> names)).map: results =>
      results.foreach:
        case (Success(svg), names) =>
          val missing = names.filterNot(svg.textContent.contains)
          check(missing.isEmpty, s"the drawing does not show $missing: ${svg.textContent.take(300)}")
        case (Failure(e), _) =>
          check(false, s"the engine did not draw: ${firstLine(e)}")

  test("each PlantUML example draws with no error"):
    // PlantUML draws an error in place of the diagram: "Syntax Error?", or the text of a refused include or theme.
    val errors   = Seq("Syntax Error", "cannot include", "Cannot load")
    val examples = DotExamples.plantUmlExamples.toSeq
    check(examples.nonEmpty, "there is no PlantUML example")
    oneByOne(examples): (name, example) =>
      BundledExampleSources.byPath.get(example.path) match
        case None       => Future.successful(Seq(s"$name: no bundled source for ${example.path}"))
        case Some(text) =>
          attempt(draw(text)).map:
            case Success(svg) =>
              val shown = svg.textContent
              errors.filter(shown.contains).map(e => s"$name: the drawing shows '$e': ${shown.take(200)}")
            case Failure(e) => Seq(s"$name: the engine did not draw: ${firstLine(e)}")
    .map: problems =>
      same(problems.flatten, Nil, "the PlantUML examples with a problem")

  test("the engine lays out a class diagram with the Viz.js of the app, and the page has no second Viz.js"):
    draw(classDiagram).map: _ =>
      val g = dom.window.asInstanceOf[js.Dynamic]
      check(!js.isUndefined(g.selectDynamic("__plantumlVizInstance")), "the engine did not take the Viz.js of the app")
      check(js.isUndefined(g.selectDynamic("Viz")), "a second Viz.js (viz-global.js) is on the page")

  test("a PlantUML source has no graph: the extractor fails with RenderOnlyDiagram"):
    attempt(PlantUmlExtractor().textToGraph(classDiagram)).map:
      case Failure(RenderOnlyDiagram(kind, details)) =>
        same(kind, "plantuml")
        check(details.contains("PlantUML"), s"the notice does not name PlantUML: $details")
      case other => check(false, s"the extractor did not refuse the graph: $other")

  test("an include with a URL makes no request, and the drawing and the notice say why"):
    val text =
      """@startuml
        |!include https://example.com/styles.puml
        |!includeurl https://example.com/more.puml
        |Alice -> Bob : hello
        |@enduml
        |""".stripMargin
    requestsDuring(draw(text)).flatMap: (svg, requests) =>
      same(requests, Nil, "the page asked for a URL")
      val shown = svg.textContent
      check(shown.contains("remote include"), s"the drawing does not say why: $shown")
      check(shown.contains("line 2") && shown.contains("line 3"), s"the drawing does not give the lines: $shown")
      check(!shown.contains("Alice"), s"the engine drew the diagram: $shown")
      attempt(PlantUmlExtractor().textToGraph(text)).map:
        case Failure(RenderOnlyDiagram(_, details)) =>
          check(details.contains("remote include") && details.contains("line 2"), s"the notice does not say why: $details")
        case other => check(false, s"the extractor did not refuse the graph: $other")

  test("an include with a URL in a variable makes no request: the engine has no route to the network"):
    val text = "@startuml\n!$base = \"https://example.com/lib.puml\"\n!include $base\nAlice -> Bob\n@enduml\n"
    requestsDuring(draw(text)).map: (svg, requests) =>
      same(requests, Nil, "the page asked for a URL")
      check(svg.textContent.contains("cannot include"), s"the engine did not refuse the include: ${svg.textContent}")

  test("a standard library include makes no request, and a theme comes from the bundle of the app"):
    val library = "@startuml\n!include <C4/C4_Context>\nPerson(a, \"A\")\n@enduml\n"
    val themed  = "@startuml\n!theme cerulean\nAlice -> Bob : hello\n@enduml\n"
    requestsDuring(draw(library).zip(draw(themed))).map:
      case ((librarySvg, themedSvg), requests) =>
        same(requests, Nil, "the page asked for a URL")
        check(librarySvg.textContent.contains("cannot include"), s"the library include did not fail: ${librarySvg.textContent}")
        check(themedSvg.textContent.contains("Alice"), s"the themed diagram did not draw: ${themedSvg.textContent}")
        check(!themedSvg.textContent.contains("Cannot load theme"), s"the theme did not load: ${themedSvg.textContent}")

  test("the registry reads and draws PlantUML, and the renderer select does not offer the PlantUML renderer"):
    withGraphviz: graphviz =>
      val languages = DefaultDiagramLanguages(graphviz)
      same(languages.extractor(DiagramFormat.PlantUML).format, DiagramFormat.PlantUML)
      same(languages.renderer(DiagramFormat.PlantUML).id, RendererChoice.PlantUML.id)
      check(languages.extractors.exists(_.format == DiagramFormat.PlantUML), "the format select has no PlantUML")
      check(!languages.renderers.exists(_.id == RendererChoice.PlantUML.id), "the renderer select offers PlantUML")
      // A PlantUML source has no graph, so only its own renderer draws it.
      same(languages.rendererFor(DiagramFormat.PlantUML, Some("graphviz"), noGraph = true, freeLayout = false).id, "plantuml")
