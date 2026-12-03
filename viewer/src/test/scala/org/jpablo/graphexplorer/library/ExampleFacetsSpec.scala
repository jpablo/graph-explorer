package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples.{ExampleEngine, ExampleSource}
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom
import upickle.default.{read, write}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The Examples tab groups and filters the examples by two facets. Requested on 2026-12-02: "add section headings to
  * the examples: filter and group by engine, layout type".
  *
  * The facets of an example:
  *   - `engine`: Graphviz for a DOT example, Mermaid for a Mermaid example, PlantUML for a PlantUML example.
  *   - `layoutType`: for Graphviz, the label of its layout in the Engine row (`Layout.valuesWithLabel`: "Hierarchical",
  *     "Spring model", "Radial", ...). A source with no `layout` attribute is "Hierarchical", because dot is the
  *     default. An example with a layout file is "Manual". For Mermaid and PlantUML, the kind of the diagram:
  *     "Flowchart", "Sequence", "Gantt", ... A kind of both engines is one group.
  *
  * The page:
  *   - The grid `#examples-grid` has one `section` for each group, with `data-example-section` = the name of the group
  *     and an `h2` heading. Each card (`.example-card`) has `data-example-name` = the name of the example.
  *   - `select[aria-label='Group examples by']` chooses the facet of the groups: "LayoutType" (the default) or "Engine".
  *     The groups by layout type come in this order: Manual, then the order of the Engine row, then the Mermaid and
  *     PlantUML kinds.
  *   - The Engine chips (`input[name='examples-engine-filter']`, one for each engine) keep only the examples of one
  *     engine.
  *   - `select[aria-label='Layout type']` keeps only the examples of one layout type. Its first option has the value ""
  *     ("All layout types"). Its other options are the layout types of the examples that the Engine chip keeps.
  *   - The settings keep the three choices (`examplesGroupBy`, `examplesEngine`, `examplesLayoutType`).
  */
class ExampleFacetsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ExampleFacetsSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def after(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    js.timers.setTimeout(ms.toDouble)(p.success(()))
    p.future

  /** The examples that the tab shows: all but the two empty graphs. */
  private val shown: Seq[(String, ExampleSource)] =
    DotExamples.examples.toSeq.filter: (_, e) =>
      e.path != DotExamples.emptyGraph.path && e.path != DotExamples.emptyMermaidGraph.path

  private def example(name: String): ExampleSource =
    DotExamples.examples.getOrElse(name, throw AssertionError(s"[$checkPrefix] no example '$name'"))

  // ------------------------------------------------------------ the facets of an example

  test("each example has the engine of its format"):
    shown.foreach: (name, e) =>
      val expected = e.format match
        case DiagramFormat.DOT      => ExampleEngine.Graphviz
        case DiagramFormat.Mermaid  => ExampleEngine.Mermaid
        case DiagramFormat.PlantUML => ExampleEngine.PlantUML
      check(e.engine == expected, s"$name has the engine ${e.engine}, not $expected")

  test("the layout type of a Graphviz example is a label of the Engine row, or Manual"):
    val labels = Layout.valuesWithLabel.map(_._1).toSet + "Manual"
    shown.filter(_._2.engine == ExampleEngine.Graphviz).foreach: (name, e) =>
      check(labels.contains(e.layoutType), s"$name has the layout type '${e.layoutType}', which is not in $labels")
    val expected = Seq(
      "Manual: Cellular respiration"               -> "Manual",
      "Hierarchical: CI/CD pipeline"               -> "Hierarchical",
      "Spring model: Rail travel times"            -> "Spring model",
      "Force-directed placement: Services by team" -> "Force-directed placement",
      "Radial: Blast radius of a change"           -> "Radial",
      "Circular: Hash ring"                        -> "Circular",
      "Clustered: Cloud deployment"                -> "Clustered",
      "Squarified treemap: Cloud bill"             -> "Squarified treemap",
      // No layout attribute: dot, the default.
      "Finite State Machine"                       -> "Hierarchical",
      "Type hierarchy: Scala ADTs"                 -> "Hierarchical",
      // layout="neato" in the source.
      "Colors"                                     -> "Spring model",
      "Twelve Colors"                              -> "Spring model"
    )
    expected.foreach: (name, t) =>
      check(example(name).layoutType == t, s"$name has the layout type '${example(name).layoutType}', not '$t'")

  test("the layout type of a Mermaid example is the kind of the diagram"):
    shown.filter(_._2.engine == ExampleEngine.Mermaid).foreach: (name, e) =>
      check(e.layoutType.nonEmpty, s"$name has no layout type")
    val expected = Seq(
      "Mermaid: Microservices" -> "Flowchart",
      "Sequence Diagram"       -> "Sequence",
      "Gantt Chart"            -> "Gantt",
      "Class Diagram"          -> "Class"
    )
    expected.foreach: (name, t) =>
      check(example(name).layoutType == t, s"$name has the layout type '${example(name).layoutType}', not '$t'")

  test("the layout type of a PlantUML example is the kind of the diagram, with the label of the same Mermaid kind"):
    val plantUml = shown.filter(_._2.engine == ExampleEngine.PlantUML)
    check(plantUml.nonEmpty, "the tab shows no PlantUML example")
    plantUml.foreach: (name, e) =>
      check(e.format == DiagramFormat.PlantUML && e.path.endsWith(".puml"), s"$name is not a .puml file: ${e.path}")
    val expected = Seq(
      "PlantUML: Checkout sequence"      -> "Sequence",
      "PlantUML: Online shop classes"    -> "Class",
      "PlantUML: Release plan"           -> "Gantt",
      "PlantUML: Website work breakdown" -> "Work breakdown"
    )
    expected.foreach: (name, t) =>
      check(example(name).layoutType == t, s"$name has the layout type '${example(name).layoutType}', not '$t'")

  // ------------------------------------------------------------ the page

  private def withExamples(settings: Var[ViewerSettings])(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    settings.update(_.copy(libraryTab = Some("Examples")))
    withGraphvizAsync: graphviz =>
      val router = Router()
      val root   = render(box, libraryBody(graphviz, router, RouterCommands(router), settings))
      after(100)
        .flatMap(_ => body(box))
        .transform: outcome =>
          root.unmount()
          box.remove()
          outcome

  private def sections(box: dom.Element): Seq[dom.Element] =
    box.querySelectorAll("#examples-grid section[data-example-section]").toSeq

  private def sectionNames(box: dom.Element): Seq[String] =
    sections(box).map(_.getAttribute("data-example-section"))

  private def cardNames(e: dom.Element): Seq[String] =
    e.querySelectorAll(".example-card[data-example-name]").toSeq.map(_.getAttribute("data-example-name"))

  private def select(box: dom.Element, label: String): dom.html.Select =
    Option(box.querySelector(s"select[aria-label='$label']"))
      .collect { case s: dom.html.Select => s }
      .getOrElse(throw AssertionError(s"[$checkPrefix] no select '$label'"))

  private def choose(s: dom.html.Select, value: String): Unit =
    s.value = value
    s.dispatchEvent(new dom.Event("change", new dom.EventInit { bubbles = true }))

  private def engineChip(box: dom.Element, engine: String): dom.html.Input =
    Option(box.querySelector(s"input[name='examples-engine-filter'][aria-label='$engine']"))
      .collect { case i: dom.html.Input => i }
      .getOrElse(throw AssertionError(s"[$checkPrefix] no Engine chip '$engine'"))

  /** The layout types of `examples` in the order of the groups. */
  private def layoutTypeOrder(examples: Seq[(String, ExampleSource)]): Seq[String] =
    val graphviz = "Manual" +: Layout.valuesWithLabel.map(_._1).toSeq
    val present  = examples.map(_._2.layoutType).distinct
    graphviz.filter(present.contains) ++ examples.filter(_._2.engine != ExampleEngine.Graphviz).map(_._2.layoutType).distinct

  test("by default, the tab groups the examples by layout type, with a heading for each group"):
    withExamples(Var(ViewerSettings())): box =>
      check(select(box, "Group examples by").value == "LayoutType", s"the group-by select starts at ${select(box, "Group examples by").value}")
      val names = sectionNames(box)
      check(names == layoutTypeOrder(shown), s"the groups are $names, not ${layoutTypeOrder(shown)}")
      sections(box).foreach: s =>
        val group = s.getAttribute("data-example-section")
        check(s.querySelector("h2") != null && s.querySelector("h2").textContent.contains(group), s"the group $group has no heading with its name")
        cardNames(s).foreach: n =>
          check(example(n).layoutType == group, s"the card $n is in the group $group, but its layout type is ${example(n).layoutType}")
      val all = cardNames(box)
      check(all.sorted == shown.map(_._1).sorted, s"the tab shows ${all.size} cards, not the ${shown.size} examples")
      Future.unit

  test("Group by Engine gives a Graphviz group, a Mermaid group and a PlantUML group"):
    withExamples(Var(ViewerSettings())): box =>
      choose(select(box, "Group examples by"), "Engine")
      after(50).map: _ =>
        check(sectionNames(box) == Seq("Graphviz", "Mermaid", "PlantUML"), s"the groups are ${sectionNames(box)}")
        sections(box).foreach: s =>
          val group = s.getAttribute("data-example-section")
          cardNames(s).foreach: n =>
            check(example(n).engine.toString == group, s"the card $n is in the group $group, but its engine is ${example(n).engine}")

  test("the Mermaid chip keeps only the Mermaid examples, and the Layout type select offers only their layout types"):
    withExamples(Var(ViewerSettings())): box =>
      engineChip(box, "Mermaid").click()
      after(50).map: _ =>
        val names   = cardNames(box)
        val mermaid = shown.filter(_._2.engine == ExampleEngine.Mermaid)
        check(names.sorted == mermaid.map(_._1).sorted, s"the Mermaid chip shows $names")
        val options = select(box, "Layout type").options.toSeq.map(_.value)
        check(options.headOption.contains(""), s"the first layout type option is not 'All layout types': $options")
        check(options.tail.toSet == mermaid.map(_._2.layoutType).toSet, s"the layout type options are ${options.tail}")
        check(!options.contains("Hierarchical"), "the layout type select offers Hierarchical with the Mermaid chip")

  test("the PlantUML chip keeps only the PlantUML examples, and the Layout type select offers only their layout types"):
    withExamples(Var(ViewerSettings())): box =>
      engineChip(box, "PlantUML").click()
      after(50).map: _ =>
        val names    = cardNames(box)
        val plantUml = shown.filter(_._2.engine == ExampleEngine.PlantUML)
        check(names.sorted == plantUml.map(_._1).sorted, s"the PlantUML chip shows $names")
        val options = select(box, "Layout type").options.toSeq.map(_.value)
        check(options.tail.toSet == plantUml.map(_._2.layoutType).toSet, s"the layout type options are ${options.tail}")

  test("a kind of both Mermaid and PlantUML is one group with the examples of both engines"):
    withExamples(Var(ViewerSettings())): box =>
      val sequence = sections(box).find(_.getAttribute("data-example-section") == "Sequence")
        .getOrElse(throw AssertionError(s"[$checkPrefix] no Sequence group: ${sectionNames(box)}"))
      val engines = cardNames(sequence).map(n => example(n).engine).toSet
      check(engines == Set(ExampleEngine.Mermaid, ExampleEngine.PlantUML), s"the Sequence group has the engines $engines")
      check(sectionNames(box).count(_ == "Sequence") == 1, s"the groups are ${sectionNames(box)}")
      Future.unit

  test("the Layout type select keeps only the examples of one layout type"):
    withExamples(Var(ViewerSettings())): box =>
      choose(select(box, "Layout type"), "Spring model")
      after(50).map: _ =>
        val names    = cardNames(box)
        val expected = shown.filter(_._2.layoutType == "Spring model").map(_._1)
        check(names.sorted == expected.sorted, s"the Spring model filter shows $names, not $expected")
        check(sectionNames(box) == Seq("Spring model"), s"the groups are ${sectionNames(box)}")

  test("the settings keep the group-by choice and the two filters"):
    val settings = Var(ViewerSettings())
    withExamples(settings): box =>
      choose(select(box, "Group examples by"), "Engine")
      engineChip(box, "Graphviz").click()
      after(50).flatMap: _ =>
        choose(select(box, "Layout type"), "Radial")
        after(50).map: _ =>
          val s = settings.now()
          check(s.examplesGroupBy.contains("Engine"), s"the settings keep the group-by ${s.examplesGroupBy}")
          check(s.examplesEngine.contains("Graphviz"), s"the settings keep the engine ${s.examplesEngine}")
          check(s.examplesLayoutType.contains("Radial"), s"the settings keep the layout type ${s.examplesLayoutType}")
    .flatMap: _ =>
      withExamples(Var(read[ViewerSettings](write(settings.now())))): box =>
        check(select(box, "Group examples by").value == "Engine", "the page does not open with the group-by of the settings")
        check(engineChip(box, "Graphviz").checked, "the page does not open with the Graphviz chip checked")
        check(select(box, "Layout type").value == "Radial", "the page does not open with the layout type of the settings")
        check(cardNames(box).forall(n => example(n).layoutType == "Radial"), s"the page shows ${cardNames(box)}")
        Future.unit

  test("settings from before the facets read as no filter and the groups by layout type"):
    val old = read[ViewerSettings]("""{"libraryTab":"Examples"}""")
    check(old.examplesGroupBy.isEmpty && old.examplesEngine.isEmpty && old.examplesLayoutType.isEmpty, s"the old settings read as $old")
