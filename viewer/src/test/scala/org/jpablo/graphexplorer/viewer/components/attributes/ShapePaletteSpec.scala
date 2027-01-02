package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The shape palette of the node toolbar offers the shapes that the drawer draws and that the source language can
  * store (ADR 0005, the batch "the shape palette by renderer").
  *
  *   - A Mermaid flowchart that Mermaid draws shows the Mermaid Shape row: `doc`, `hourglass`, …, and not `star`. A
  *     pick of `doc` writes `@{ shape: doc …}` in the source.
  *   - A DOT source shows the Graphviz Shape row, with `star`.
  *   - The Manual mode of a Mermaid flowchart shows the Graphviz Shape row with only the shapes that Mermaid draws
  *     exactly.
  *   - A shape that is set but not offered stays in the source, and the row shows it.
  */
class ShapePaletteSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ShapePaletteSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** The Graphviz shapes with an exact Mermaid shape, in the order of the palette. */
  private val exact = List(
    "box", "circle", "ellipse", "point", "hexagon", "triangle", "diamond", "invtriangle", "invtrapezium", "trapezium",
    "parallelogram", "doublecircle", "plaintext", "cylinder", "folder"
  )

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def rowOf(attr: String): Option[dom.Element] = Option(box.querySelector(s"[data-gx-attr='$attr']"))

    /** True when the row is in the DOM and no ancestor has the hidden state. */
    def shown(attr: String): Boolean = rowOf(attr).exists(_.closest(".hidden") == null)

    /** The option buttons of the palette of the row `attr`. This opens the palette, because a closed one has no options. */
    private def options(attr: String): List[dom.html.Element] =
      rowOf(attr).toList.flatMap: r =>
        Menus.openCards(r)
        val all = r.querySelectorAll("li > [data-gx-option]")
        (0 until all.length).map(all(_).asInstanceOf[dom.html.Element]).toList

    /** The options that the palette of `attr` shows. */
    def shownOptions(attr: String): List[dom.html.Element] = options(attr).filter(_.closest(".hidden") == null)

    /** The values of the options that the palette of `attr` shows. */
    def offered(attr: String): List[String] = shownOptions(attr).map(_.getAttribute("data-gx-option"))

    /** Pick the option `name` of the palette of `attr`, as a person does. */
    def pick(attr: String, name: String): Unit =
      val option = options(attr).find(_.getAttribute("data-gx-option") == name)
        .getOrElse(throw AssertionError(s"[$checkPrefix] no option $name in $attr: ${offered(attr)}"))
      state.history.markGesture()
      option.click()

    /** The text of the trigger of the row `attr`: the current value. */
    def trigger(attr: String): Option[dom.Element] = rowOf(attr).flatMap(r => Option(r.querySelector("[role='button']")))

    def select(id: String): Unit = state.selection.set(ElementIds.from(NodeId(id)))
    def source: String           = state.sourceText.now()

  private def withToolbar(name: String, source: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(NodeId("a")) && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            val root = render(box, AttributesToolbar(Signal.fromValue("d"), Commands(state, RouterCommands(Router())), state))
            body(View(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def settled(condition: => Boolean): Future[Unit] = Waits.settle(condition, timeoutMs = 10000)

  private val flowchart = "flowchart LR\n  a[A] --> b[B]\n  b --> c\n"

  test("a Mermaid flowchart offers the Mermaid shapes (doc, hourglass, …) and not star"):
    withToolbar("palette-mermaid", flowchart): view =>
      view.select("a")
      settled(view.shown("mermaid_shape")).map: _ =>
        check(view.shown("mermaid_shape"), "the Mermaid Shape row is hidden")
        check(!view.shown("shape"), "the Graphviz Shape row shows for a flowchart that Mermaid draws")
        val offered = view.offered("mermaid_shape")
        List("rect", "rounded", "doc", "hourglass", "lean-l", "bang", "cyl").foreach: n =>
          check(offered.contains(n), s"the Mermaid palette does not offer $n: $offered")
        check(!offered.contains("star"), s"the Mermaid palette offers star: $offered")
        check(offered.distinct.size == offered.size, s"the Mermaid palette has an entry two times: $offered")

  test("a pick of doc writes @{ shape: doc …} in the source, and the row shows doc"):
    withToolbar("palette-mermaid-pick", flowchart): view =>
      view.select("a")
      settled(view.shown("mermaid_shape")).flatMap: _ =>
        view.pick("mermaid_shape", "doc")
        settled(view.source.contains("shape: doc")).flatMap: _ =>
          check(view.source.contains("a@{ shape: doc"), s"the source is ${view.source}")
          settled(view.trigger("mermaid_shape").exists(_.querySelector("svg") != null)).map: _ =>
            // The trigger shows the preview of the current figure.
            val shown = view.trigger("mermaid_shape").map(_.innerHTML).getOrElse("")
            check(shown.contains("mermaid-preview-doc"), s"the trigger shows $shown")

  test("a pick of rect after doc gives the brackets back"):
    withToolbar("palette-mermaid-rect", "flowchart LR\n  a@{ shape: doc, label: \"A\" } --> b[B]\n"): view =>
      view.select("a")
      settled(view.shown("mermaid_shape")).flatMap: _ =>
        view.pick("mermaid_shape", "rect")
        settled(!view.source.contains("shape: doc")).map: _ =>
          check(view.source.contains("a[A]") || view.source.contains("a[\"A\"]"), s"the source is ${view.source}")

  test("a DOT source offers star in the Graphviz Shape row, and no Mermaid row"):
    withToolbar("palette-dot", "digraph G {\n  a -> b\n}"): view =>
      view.select("a")
      settled(view.shown("shape")).map: _ =>
        check(!view.shown("mermaid_shape"), "a DOT source shows the Mermaid Shape row")
        val offered = view.offered("shape")
        List("star", "box", "record", "note", "hexagon").foreach(n => check(offered.contains(n), s"no $n in $offered"))

  test("the Manual mode of a Mermaid flowchart offers only the shapes that both sides draw exactly"):
    withToolbar("palette-mermaid-manual", flowchart): view =>
      view.select("a")
      settled(view.shown("mermaid_shape")).flatMap: _ =>
        view.state.freezeLayout()
        settled(view.shown("shape")).map: _ =>
          check(!view.shown("mermaid_shape"), "the Manual mode shows the Mermaid Shape row")
          check(view.offered("shape") == exact, s"the Manual mode offers ${view.offered("shape")}")

  test("a DOT source drawn by Mermaid offers the exact pairs; a set star stays in the source, and the row shows it"):
    withToolbar("palette-dot-mermaid", "digraph G {\n  a [shape=star]\n  a -> b\n}"): view =>
      view.state.metadata.renderer.set(Some("mermaid"))
      view.select("a")
      settled(view.shown("shape") && !view.offered("shape").contains("star")).map: _ =>
        check(view.offered("shape") == exact, s"a DOT source drawn by Mermaid offers ${view.offered("shape")}")
        check(view.source.contains("shape=star"), s"the source lost the shape: ${view.source}")
        val shown = view.trigger("shape").map(_.innerHTML).getOrElse("")
        check(shown.contains("<svg") || shown.contains("star"), s"the Shape row does not show the star: $shown")

  test("a DOT source drawn by Mermaid shows each offered shape as Mermaid draws it, and a pick writes the DOT shape"):
    withToolbar("palette-dot-mermaid-previews", "digraph G {\n  a -> b\n}"): view =>
      view.state.metadata.renderer.set(Some("mermaid"))
      view.select("a")
      def ellipse = view.shownOptions("shape").find(_.getAttribute("data-gx-option") == "ellipse")
      settled(ellipse.exists(_.querySelector(".mermaid-preview-stadium") != null)).flatMap: _ =>
        val title = ellipse.map(_.getAttribute("title")).getOrElse("")
        check(title.contains("ellipse") && title.contains("stadium"), s"the title of ellipse is '$title'")
        // Each offered shape has the preview of the Mermaid figure, or its name when the figure has no outline.
        val graphviz = view.shownOptions("shape").filter(o => o.querySelector("svg") != null && o.querySelector(".mermaid-preview") == null)
        check(graphviz.isEmpty, s"these options show a Graphviz preview: ${graphviz.map(_.getAttribute("data-gx-option"))}")
        view.pick("shape", "ellipse")
        def written = view.source.contains("shape=ellipse") || view.source.contains("shape=\"ellipse\"")
        settled(written).map: _ =>
          check(written, s"the source is ${view.source}")

  test("a Mermaid flowchart drawn by Graphviz (the Manual mode) shows the Graphviz previews"):
    withToolbar("palette-mermaid-manual-previews", flowchart): view =>
      view.select("a")
      settled(view.shown("mermaid_shape")).flatMap: _ =>
        view.state.freezeLayout()
        settled(view.shown("shape") && view.offered("shape") == exact).map: _ =>
          val mermaid = view.shownOptions("shape").filter(_.querySelector(".mermaid-preview") != null)
          check(mermaid.isEmpty, s"these options show a Mermaid preview: ${mermaid.map(_.getAttribute("data-gx-option"))}")
          val ellipse = view.shownOptions("shape").find(_.getAttribute("data-gx-option") == "ellipse")
          check(ellipse.exists(_.getAttribute("title") == "ellipse"), s"the title of ellipse is ${ellipse.map(_.getAttribute("title"))}")
