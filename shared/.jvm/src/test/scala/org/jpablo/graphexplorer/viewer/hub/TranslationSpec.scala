package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.hub.plantuml.PlantUmlClass
import org.scalacheck.Prop.{forAll, propBoolean}

/** Law L7 across the languages: a model that one language reads goes to the other language, and a read of the print
  * gives the model without the losses that the other language names. The models come from both corpora, after a list
  * of edits.
  */
class TranslationSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private val mermaid  = HubCorpus.files("mermaid", ".mmd").map(f => MermaidClass.parse(HubCorpus.read(f)).toOption.get)
  private val plantuml = HubCorpus.files("plantuml", ".puml").map(f => PlantUmlClass.parse(HubCorpus.read(f)).toOption.get)
  private val sources  = mermaid ++ plantuml

  private def l7(lang: LineLanguage, m: SGraph) =
    val back     = lang.parse(lang.print(m)).map(_.model)
    val expected = Loss.strip(m, lang.losses(m))
    (back == Right(expected)) :| back.fold(e => s"the print does not parse: $e\n${lang.print(m)}", HubDiff(_, expected) + "\n" + lang.print(m))

  property("L7 for PlantUML: a model of either corpus goes to PlantUML and back"):
    forAll(HubGen.model(sources, looks = true))((_, m) => l7(PlantUmlClass, m))

  property("L7 for Mermaid: a model of either corpus goes to Mermaid and back"):
    forAll(HubGen.model(sources, looks = true))((_, m) => l7(MermaidClass, m))

  property("Mermaid to PlantUML to Mermaid: the losses of the two prints add up"):
    forAll(HubGen.model(mermaid, looks = false)): (_, m) =>
      val viaP     = PlantUmlClass.parse(PlantUmlClass.print(m)).toOption.get.model
      val back     = MermaidClass.parse(MermaidClass.print(viaP)).toOption.get.model
      val stripped = Loss.strip(m, PlantUmlClass.losses(m))
      (back == Loss.strip(stripped, MermaidClass.losses(stripped))) :| HubDiff(back, stripped)

  property("a PlantUML file and its overlay give the model without the residual losses"):
    forAll(HubGen.model(sources, looks = true)): (_, m) =>
      val saved  = Foreign.save(PlantUmlClass, None, m).toOption.get
      val loaded = Foreign.load(PlantUmlClass, saved.text, saved.overlay).fold(e => throw AssertionError(e.mkString("; ")), identity)
      (loaded.model == Loss.strip(m, saved.residual)) :| s"${HubDiff(loaded.model, Loss.strip(m, saved.residual))}\n${saved.text}" &&
      (loaded.orphans.isEmpty && loaded.overridden.isEmpty) :| "orphans or overridden values"

  test("the Mermaid corpus goes to PlantUML with two losses: a direction and a style class that PlantUML does not have"):
    val report = HubCorpus.files("mermaid", ".mmd").zip(mermaid).flatMap: (f, src) =>
      PlantUmlClass.losses(src.model).map(l => s"${HubCorpus.name(f)}: ${l.describe}")
    HubCorpus.write(HubCorpus.actual("mermaid-to-plantuml-losses.txt"), report.mkString("", "\n", "\n"))
    assertEquals(
      report,
      Vector(
        "docs-direction: the diagram: the attribute `direction` is lost (PlantUML has only `top to bottom` and `left to right`)",
        "docs-styles: `Animal`: the look `class` is lost (PlantUML has no syntax for this look in the hub)"
      )
    )
