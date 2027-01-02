package org.jpablo.graphexplorer.library

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{render, Signal, Val, Var}
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat}
import org.jpablo.graphexplorer.viewer.components.{Commands, DiagramView, RouterCommands, Toolbar}
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, DiagramSnapshot, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{DiagramLists, TestHelpers}
import org.scalajs.dom
import upickle.default.read

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The title of a browser diagram follows the source when the source changes to a different language.
  *
  * Found on 2026-12-03. The person clicks "Create Diagram" and gets a DOT diagram with the name "Untitled". Then the
  * person pastes a Mermaid flowchart (or a PlantUML text) that declares a title over the source. Auto draws the new
  * language, and the drawing shows the title. But the breadcrumb and the library card still show "Untitled", and the
  * stored payload keeps the tag "DOT". A next keystroke corrects the two.
  *
  * The cause: Auto changes the language in a second transaction, a child of the transaction of the edit. In the first
  * transaction, two observers queue a child transaction with the values of the old language: the sync to the store
  * (`persistence.update`) and the `flatMapSwitch` of the toolbar title. Airstream runs the children depth-first, so the
  * children of the language change run first, and the old values come last and stay.
  *
  * The rules:
  *   - While the person did not rename the diagram, the title is the title that the source declares, in the language
  *     that Auto draws. The breadcrumb shows it at once. The breadcrumb reads `displayTitle` through `flatMapSwitch`
  *     (`AppRoutes.diagramWorkspace`), so this spec reads it the same way.
  *   - The stored payload has the tag of the language that Auto draws, and the library card shows the title.
  *   - The list of the diagrams shows the new title also after the person opens a different diagram. The list reads
  *     the names of the closed diagrams from the library, and the open row reads `displayTitle` live. Before, the list
  *     read the names again only when the set of diagrams changed, so the row of the closed diagram kept its old name.
  *   - A payload that an older build stored with the wrong tag shows the correct card, while Auto is on.
  *   - A language that the person selected by hand stays: Auto does not change it, and the stored tag keeps it.
  */
class TitleFollowsLanguageSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "TitleFollowsLanguageSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val mermaidText  = "---\ntitle: Hello Mermaid\n---\nflowchart LR\na --> b"
  private val plantUmlText = "@startuml\ntitle Hello PlantUML\nAlice -> Bob\n@enduml"

  private def payloadKey(id: DiagramId): String = s"[StoredString]graph-explorer.project.${id.value}"

  private def payloadOf(id: DiagramId): Option[DiagramSnapshot] =
    Option(dom.window.localStorage.getItem(payloadKey(id))).map(read[DiagramSnapshot](_))

  private def after(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    js.timers.setTimeout(ms.toDouble)(p.success(()))
    p.future

  /** Wait until `condition` is true, or until the time ends. The future does not fail at the end of the time: the
    * checks that come after it tell what is wrong.
    */
  private def settle(condition: => Boolean, timeoutMs: Int = 3000): Future[Unit] =
    val p     = Promise[Unit]()
    val start = js.Date.now()
    def loop(): Unit =
      if condition || js.Date.now() - start >= timeoutMs then p.trySuccess(())
      else js.timers.setTimeout(20)(loop())
    loop()
    p.future

  private def clearLibrary(): Unit =
    BrowserLibrary.indexNow().diagrams.foreach(d => BrowserLibrary.deleteDiagram(d.id))

  /** A new diagram as "Create Diagram" makes it in the web app: an index entry with the default name, no payload, and
    * the minimal DOT text from the route. `body` gets the view, the id and the breadcrumb title now.
    */
  private def withNewDiagram(body: (ViewerState, DiagramId, () => String) => Future[Unit]): Future[Unit] =
    clearLibrary()
    val id    = Library.createEmptyDiagram(DiagramSnapshot.defaultDiagramName)
    val owner = ManualOwner()
    withGraphvizAsync: graphviz =>
      val state = ViewerState(ViewTarget.Diagram(id), graphviz, initialSource = Some(DiagramSnapshot.minimalGraphText))(
        using owner
      )
      // As the toolbar of the diagram workspace: `views.flatMapSwitch(_.state.displayTitle)`.
      val views: Signal[ViewerState] = Val(state)
      val crumb                      = views.flatMapSwitch(_.displayTitle).observe(using owner)
      settle(state.loadStatus.now() == DiagramLoadStatus.Ready)
        .flatMap: _ =>
          same(crumb.now(), DiagramSnapshot.defaultDiagramName, "precondition: the new diagram has the default name")
          same(state.currentFormatNow(), DiagramFormat.DOT, "precondition: the new diagram is DOT")
          body(state, id, () => crumb.now())
        .transform: result =>
          owner.killSubscriptions()
          result

  /** Type `text` into the editor, one character at a time, after "select all". */
  private def typeText(state: ViewerState, text: String): Unit =
    (1 to text.length).foreach(n => state.sourceText.set(text.take(n)))

  private def checkTitleFollows(
      put: ViewerState => Unit,
      expectedFormat: DiagramFormat,
      expectedTitle: String
  ): Future[Unit] =
    withNewDiagram: (state, id, crumb) =>
      put(state)
      settle(crumb() == expectedTitle && state.loadStatus.now() != DiagramLoadStatus.Loading)
        .flatMap(_ => after(100))
        .flatMap: _ =>
          same(state.currentFormatNow(), expectedFormat, "precondition: Auto draws the language of the new source")
          same(crumb(), expectedTitle, "the breadcrumb does not show the title of the new source")
          same(
            payloadOf(id).flatMap(_.format),
            Some(expectedFormat.toString),
            "the stored tag is not the language that Auto draws"
          )
          withGraphvizAsync: graphviz =>
            val info = Library.diagramCardInfo(id, DefaultDiagramLanguages(graphviz))
            same(info.map(_.displayName), Some(expectedTitle), "the library card does not show the title")
            same(info.map(_.format), Some(expectedFormat), "the library card does not show the drawn language")
            Future.unit

  // ------------------------------------------------------------ the open diagram

  test("a Mermaid text with a title, pasted over a new DOT diagram, gives its title to the breadcrumb and the card"):
    checkTitleFollows(_.sourceText.set(mermaidText), DiagramFormat.Mermaid, "Hello Mermaid")

  test("a PlantUML text with a title, pasted over a new DOT diagram, gives its title to the breadcrumb and the card"):
    checkTitleFollows(_.sourceText.set(plantUmlText), DiagramFormat.PlantUML, "Hello PlantUML")

  test("a Mermaid text with a title, typed into a new DOT diagram, gives its title to the breadcrumb and the card"):
    checkTitleFollows(typeText(_, mermaidText), DiagramFormat.Mermaid, "Hello Mermaid")

  test("a language that the person selected by hand stays, in the view and in the stored tag"):
    withNewDiagram: (state, id, crumb) =>
      state.setDiagramFormat(DiagramFormat.DOT)
      state.sourceText.set(mermaidText)
      settle(state.loadStatus.now() != DiagramLoadStatus.Loading)
        .flatMap(_ => after(100))
        .map: _ =>
          same(state.currentFormatNow(), DiagramFormat.DOT, "Auto changed the language that the person selected")
          same(state.formatSelection.now(), DiagramFormat.DOT, "the selection is not the language of the person")
          same(payloadOf(id).flatMap(_.format), Some("DOT"), "the stored tag is not the language of the person")
          same(crumb(), DiagramSnapshot.defaultDiagramName, "a DOT text with no label has no title")

  // ------------------------------------------------------------ the list of the diagrams

  test("the list of the diagrams keeps the new title of a diagram after the person opens a different diagram"):
    clearLibrary()
    val alpha = Library.createEmptyDiagram(DiagramSnapshot.defaultDiagramName)
    val bravo = BrowserLibrary.createDiagram("Bravo", "digraph G {\n  b\n}")
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      val alphaState =
        ViewerState(ViewTarget.Diagram(alpha), graphviz, initialSource = Some(DiagramSnapshot.minimalGraphText))(
          using owner
        )
      // As the diagram workspace: one title bar, and the views one after the other. The list stays open.
      val routerCmds                = RouterCommands(Router())
      def viewOf(state: ViewerState) = DiagramView(state, Commands(state, routerCmds))
      val views                     = Var(viewOf(alphaState))
      val root = render(
        box,
        Toolbar(views.signal, views.signal.flatMapSwitch(_.state.displayTitle), alphaState.leftPanelVisible, isMac = true)
      )
      DiagramLists.button(box).click()
      def titles = DiagramLists.names.sorted
      settle(alphaState.loadStatus.now() == DiagramLoadStatus.Ready)
        .flatMap: _ =>
          same(titles, Seq("Bravo", DiagramSnapshot.defaultDiagramName), "precondition: the list of the two diagrams")
          alphaState.sourceText.set(mermaidText)
          settle(titles.contains("Hello Mermaid") && alphaState.loadStatus.now() != DiagramLoadStatus.Loading)
        .flatMap: _ =>
          same(titles, Seq("Bravo", "Hello Mermaid"), "the open row does not show the title of the new source")
          views.set(viewOf(ViewerState(ViewTarget.Diagram(bravo), graphviz)(using owner)))
          after(200)
        .map: _ =>
          same(titles, Seq("Bravo", "Hello Mermaid"), "after a switch, the row of the closed diagram lost its new title")
          same(DiagramLists.marked, Seq("Bravo"), "after a switch, the mark is not on the open diagram")
        .transform: result =>
          root.unmount()
          owner.killSubscriptions()
          result
    .transform: result =>
      if box.parentNode != null then box.parentNode.removeChild(box)
      result

  // ------------------------------------------------------------ a payload of an older build

  /** Store a payload with the tag `DOT` over a Mermaid source, as the fault stored it. */
  private def storeStalePayload(autoDetect: Boolean): DiagramId =
    val id = Library.createEmptyDiagram(DiagramSnapshot.defaultDiagramName)
    val json = ujson.Obj(
      "projectName"      -> DiagramSnapshot.defaultDiagramName,
      "source"           -> mermaidText,
      "format"           -> "DOT",
      "autoDetectFormat" -> autoDetect
    )
    dom.window.localStorage.setItem(payloadKey(id), json.render())
    id

  test("with Auto on, the card of a payload with a stale DOT tag shows the language and the title of the source"):
    clearLibrary()
    val id = storeStalePayload(autoDetect = true)
    withGraphvizAsync: graphviz =>
      val info = Library.diagramCardInfo(id, DefaultDiagramLanguages(graphviz))
      same(info.map(_.format), Some(DiagramFormat.Mermaid), "the card does not show the language that Auto draws")
      same(info.map(_.displayName), Some("Hello Mermaid"), "the card does not show the title of the source")
      Future.unit

  test("with Auto off, the card keeps the stored tag that the person selected"):
    clearLibrary()
    val id = storeStalePayload(autoDetect = false)
    withGraphvizAsync: graphviz =>
      val info = Library.diagramCardInfo(id, DefaultDiagramLanguages(graphviz))
      same(info.map(_.format), Some(DiagramFormat.DOT), "the card does not keep the language of the person")
      same(info.map(_.displayName), Some(DiagramSnapshot.defaultDiagramName), "a DOT reading has no title here")
      Future.unit
