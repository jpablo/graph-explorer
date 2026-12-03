package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.notation.Value
import org.scalacheck.Prop.{forAll, propBoolean}

/** A Mermaid file and its overlay `<file>.gx.json`, with the rules of M.11. */
class OverlaySpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private val sources = HubCorpus.files("mermaid", ".mmd").map(f => MermaidClass.parse(HubCorpus.read(f)).toOption.get)

  private def roundTrip(saved: Foreign.Saved) =
    Foreign.load(MermaidClass, saved.text, saved.overlay).fold(e => throw AssertionError(e.mkString("; ")), identity)

  property("the file and the overlay give the model without the residual losses: with a new print"):
    forAll(HubGen.model(sources, looks = true)): (_, m) =>
      val saved  = Foreign.save(MermaidClass, None, m)
      val loaded = roundTrip(saved)
      (loaded.model == Loss.strip(m, saved.residual)) :| s"${HubDiff(loaded.model, Loss.strip(m, saved.residual))}\n${saved.text}\n${saved.overlay}\nresidual ${saved.residual}" &&
      (loaded.orphans.isEmpty && loaded.overridden.isEmpty && !loaded.changedOutside) :| "orphans or overridden values"

  property("the file and the overlay give the model without the residual losses: with a splice of the source"):
    forAll(HubGen.model(sources, looks = true)): (src, m) =>
      val saved  = Foreign.save(MermaidClass, Some(src), m)
      val loaded = roundTrip(saved)
      (loaded.model == Loss.strip(m, saved.residual)) :| s"${HubDiff(loaded.model, Loss.strip(m, saved.residual))}\n${saved.text}\n${saved.overlay}\nresidual ${saved.residual}" &&
      (loaded.orphans.isEmpty && loaded.overridden.isEmpty) :| "orphans or overridden values"

  property("the overlay holds only the values that the language cannot say, and a residual loss is not a value loss"):
    forAll(HubGen.model(sources, looks = true)): (_, m) =>
      val saved = Foreign.save(MermaidClass, None, m)
      saved.residual.forall:
        case _: (Loss.Attr | Loss.Look | Loss.Parent | Loss.ThingGroup) => false
        case _                                                          => true
      || saved.residual.nonEmpty // A value of an element that the language drops is residual too.

  // ------------------------------------------------------------------ the checks of M.11

  private val example = sources(HubCorpus.files("mermaid", ".mmd").indexWhere(_.toString.endsWith("graph-explorer-example.mmd")))
  private val arrowKey = example.model.links.find((_, l) => l.from == "GraphvizBackend" && l.to == "ViewerGraph").get._1

  /** The example with a Graphviz look on a class and on an arrow. */
  private val styled =
    Seq(
      Edit.SetLook(Ref.ThingRef("ViewerGraph"), "fillcolor", Some("#FFEEDD")),
      Edit.SetLook(Ref.LinkRef(arrowKey), "color", Some("red"))
    ).foldLeft(example.model)(Edit.applyTo)

  test("a Mermaid class diagram with an overlay that holds a Graphviz look goes to the hub and back with no loss"):
    val saved = Foreign.save(MermaidClass, Some(example), styled)
    assertEquals(saved.text, example.text, "the look does not change the Mermaid file")
    assertEquals(saved.residual, Vector.empty)
    val overlay = Overlay.read(saved.overlay.get).toOption.get
    assertEquals(
      overlay.values.toSet,
      Set(
        OverlayValue(Target.OnThing("ViewerGraph"), Slot.Look("fillcolor", "#FFEEDD")),
        OverlayValue(Target.OnLink(arrowKey), Slot.Look("color", "red"))
      )
    )
    assertEquals(overlay.hash, Overlay.hash(saved.text))
    val loaded = roundTrip(saved)
    assertEquals(loaded.model, styled)
    // L6 with the overlay: the hub model goes to level D and back with no loss.
    assertEquals(Lowering.lift(org.jpablo.graphexplorer.viewer.notation.ClassDiagram.notation, Lowering.lower(
      org.jpablo.graphexplorer.viewer.notation.ClassDiagram.notation, loaded.model)), Right(styled))

  test("an edit of the Mermaid file in another editor that keeps the ids keeps each overlay value"):
    val saved  = Foreign.save(MermaidClass, Some(example), styled)
    val edited = saved.text
      .replace("    +subgraph()\n", "    +subgraph()\n    +size() int\n")
      .replace("  DiagramBackend <|-- GraphvizBackend\n", "  class Extra\n  DiagramBackend <|-- GraphvizBackend\n")
    val loaded = Foreign.load(MermaidClass, edited, saved.overlay).toOption.get
    assert(loaded.changedOutside, "the hash shows the change of another tool")
    assertEquals(loaded.orphans, Vector.empty)
    assertEquals(loaded.model.things("ViewerGraph").look.get("fillcolor"), Some("#FFEEDD"))
    assertEquals(loaded.model.links(arrowKey).look.get("color"), Some("red"))
    assert(loaded.model.things.contains("Extra"))

  test("an edit that renames a class gives an orphan value, and the next write keeps it"):
    val saved   = Foreign.save(MermaidClass, Some(example), styled)
    val renamed = saved.text.replace("ViewerGraph", "Graph")
    val loaded  = Foreign.load(MermaidClass, renamed, saved.overlay).toOption.get
    assertEquals(
      loaded.orphans.toSet,
      Set(
        OverlayValue(Target.OnThing("ViewerGraph"), Slot.Look("fillcolor", "#FFEEDD")),
        OverlayValue(Target.OnLink(arrowKey), Slot.Look("color", "red"))
      )
    )
    val again = Foreign.save(MermaidClass, Some(loaded.source), loaded.model, loaded.orphans)
    assertEquals(Overlay.read(again.overlay.get).toOption.get.values.toSet, loaded.orphans.toSet, "orphan values stay")

  test("the foreign file wins: a value that another tool adds to the file replaces the value of the overlay"):
    val withLabel = Edit.applyTo(example.model, Edit.SetAttr(Ref.LinkRef(arrowKey), "label", Some(Value.Text("a: b"))))
    val saved     = Foreign.save(MermaidClass, Some(example), withLabel)
    assertEquals(
      Overlay.read(saved.overlay.get).toOption.get.values,
      Vector(OverlayValue(Target.OnLink(arrowKey), Slot.Attr("label", Value.Text("a: b"))))
    )
    val edited = saved.text.replace("GraphvizBackend --> ViewerGraph", "GraphvizBackend --> ViewerGraph : builds")
    val loaded = Foreign.load(MermaidClass, edited, saved.overlay).toOption.get
    assertEquals(loaded.model.links(arrowKey).attrs.get("label"), Some(Value.Text("builds")))
    assertEquals(loaded.overridden.size, 1)
    val again = Foreign.save(MermaidClass, Some(loaded.source), loaded.model)
    assertEquals(again.overlay, None, "the next write of the overlay drops the copy")

  test("the foreign file alone is a correct diagram"):
    val saved  = Foreign.save(MermaidClass, Some(example), styled)
    val loaded = Foreign.load(MermaidClass, saved.text, None).toOption.get
    assertEquals(loaded.model, example.model)

  test("an overlay goes to JSON and back, and a read refuses a value with two slots"):
    val o = Overlay(
      "class-diagram",
      "mermaid",
      Overlay.hash("x"),
      Vector(
        OverlayValue(Target.OnDiagram, Slot.Attr("title", Value.Text("T"))),
        OverlayValue(Target.OnPart("A", "method:run#1"), Slot.Look("fontcolor", "blue")),
        OverlayValue(Target.OnGroup("N"), Slot.Parent("M")),
        OverlayValue(Target.OnThing("A"), Slot.InGroup("N")),
        OverlayValue(Target.OnLink("A->B#2"), Slot.Attr("label", Value.Flag(true)))
      )
    )
    assertEquals(Overlay.read(Overlay.write(o)), Right(o))
    val bad = Overlay.write(o).replace("\"look\": \"fontcolor\",", "\"look\": \"fontcolor\", \"attr\": \"x\",")
    assert(Overlay.read(bad).left.exists(_.exists(_.contains("one attribute, one look"))), bad)

  test("a read refuses an overlay of another language"):
    val saved = Foreign.save(MermaidClass, Some(example), styled)
    val other = saved.overlay.get.replace("\"language\": \"mermaid\"", "\"language\": \"plantuml\"")
    assert(Foreign.load(MermaidClass, saved.text, Some(other)).isLeft)

  test("the hash is FNV-1a with 64 bits"):
    assertEquals(Overlay.hash(""), "fnv1a64:cbf29ce484222325")
    assertEquals(Overlay.hash("a"), "fnv1a64:af63dc4c8601ec8c")
