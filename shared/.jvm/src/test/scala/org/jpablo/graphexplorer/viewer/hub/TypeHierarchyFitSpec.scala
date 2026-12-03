package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.hub.plantuml.PlantUmlClass
import org.jpablo.graphexplorer.viewer.notation.{ClassDiagram, TypeHierarchy, Value}
import org.scalacheck.Gen
import org.scalacheck.Prop.{forAll, propBoolean}
import upickle.default.read

import java.nio.file.{Files, Path, Paths}
import scala.collection.immutable.VectorMap
import scala.jdk.CollectionConverters.*

/** The check of M.14, point 5: the type hierarchy in the class schema, on the three type hierarchy examples of the
  * app and on generated models.
  */
class TypeHierarchyFitSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private val n = TypeHierarchyFit.notation

  private val examples: Vector[Path] =
    Files.list(Paths.get("viewer/src/main/resources/examples/notations")).iterator.asScala
      .filter(_.getFileName.toString.startsWith("type-hierarchy-")).toVector.sortBy(_.toString)

  /** The graph of a DOT text, on the path that the app uses for a DOT file. */
  private def dot(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", throw AssertionError(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def lifted(p: Path): SGraph =
    Lowering.lift(n, dot(HubCorpus.read(p))).fold(e => fail(s"$p: ${e.mkString("; ")}"), identity)

  // ------------------------------------------------------------------ generated type hierarchies

  private val genModel: Gen[SGraph] =
    val ids = Gen.oneOf("A", "B", "C", "D", "E", "F", "G")
    val thing = for
      id       <- ids
      kind     <- Gen.oneOf(TypeHierarchy.nodes.kinds.map(_.name))
      label    <- Gen.option(Gen.oneOf("Circle(r: Double)", "java.util.List", "F[_]"))
      isSealed <- Gen.frequency(3 -> false, 1 -> true)
      external <- Gen.frequency(4 -> None, 1 -> Some(true))
      focus    <- Gen.frequency(6 -> None, 1 -> Some(true))
      group    <- Gen.option(Gen.const("pkg"))
    yield Thing(
      id,
      kind,
      VectorMap.from(
        label.map("label" -> Value.Text(_)) ++ Option.when(isSealed)("sealed" -> Value.Flag(true)) ++
          external.map("external" -> Value.Flag(_)) ++ focus.map("focus" -> Value.Flag(_))
      ),
      group = group
    )
    for
      things <- Gen.listOfN(5, thing).map(ts => VectorMap.from(ts.map(t => t.id -> t)))
      links <- Gen.listOfN(
        6,
        for
          a     <- Gen.oneOf(things.keys.toSeq)
          b     <- Gen.oneOf(things.keys.toSeq)
          kind  <- Gen.oneOf(TypeHierarchy.arrows.kinds.map(_.name))
          label <- Gen.option(Gen.oneOf("given", "Functor[List]"))
          guess <- Gen.frequency(4 -> false, 1 -> true)
        yield Link(kind, a, b, VectorMap.from(label.map("label" -> Value.Text(_)) ++ Option.when(guess)("resolved" -> Value.Text("guess"))))
      )
      title <- Gen.option(Gen.const("Types"))
    yield
      val groups = if things.values.exists(_.group.isDefined) then VectorMap("pkg" -> Group("pkg", "package")) else VectorMap.empty
      SGraph(TypeHierarchy.notation.id, VectorMap.from(title.map("title" -> Value.Text(_))), VectorMap.empty, groups, things)
        .withLinks(links)

  test("the examples are there"):
    assertEquals(examples.size, 3)

  for p <- examples do
    val name = HubCorpus.name(p)

    test(s"$name: the schema with typed attributes reads the example, and L6 holds, directly and through DOT"):
      val m = lifted(p)
      assertEquals(Schema.check(n, m), Vector.empty)
      assertEquals(Lowering.lift(n, Lowering.lower(n, m)), Right(m))
      val again = Lowering.lift(n, dot(viewerGraphToText(Lowering.lower(n, m), omitInternal = true)))
      assert(again == Right(m), again.fold(_.mkString("; "), HubDiff(_, m)))

    test(s"$name: the class diagram of the example agrees with the class schema, and goes back with the losses"):
      val m   = lifted(p)
      val fit = TypeHierarchyFit.toClass(m)
      assertEquals(Schema.check(ClassDiagram.notation, fit.model), Vector.empty)
      val back = TypeHierarchyFit.fromClass(fit.model)
      val expected = Loss.strip(m, fit.losses)
      assert(back == expected, HubDiff(back, expected))

    test(s"$name: the class diagram of the example goes to Mermaid and to PlantUML (L7)"):
      val c = TypeHierarchyFit.toClass(lifted(p)).model.copy(look = VectorMap.empty)
      for lang <- Seq(MermaidClass, PlantUmlClass) do
        val text = lang.print(c)
        HubCorpus.write(HubCorpus.actual(s"type-hierarchy/$name.${lang.id}"), text)
        assertEquals(lang.parse(text).map(_.model), Right(Loss.strip(c, lang.losses(c))), lang.id)

  test("the report of the fit: the losses of each example"):
    val report = examples.map: p =>
      val fit = TypeHierarchyFit.toClass(lifted(p))
      (Vector(s"${HubCorpus.name(p)}: ${fit.losses.size} losses") ++ fit.losses.map(l => s"  ${l.describe}")).mkString("\n")
    HubCorpus.write(HubCorpus.actual("type-hierarchy-fit.txt"), report.mkString("", "\n", "\n"))
    val kinds = examples.flatMap(p => TypeHierarchyFit.toClass(lifted(p)).losses).map:
      case Loss.Element(Ref.LinkRef(_), why) => why
      case Loss.Attr(_, name, _)             => s"the attribute `$name`"
      case other                             => other.describe
    assertEquals(
      kinds.toSet,
      Set(
        "the class schema has no relation for a type class instance",
        "the class schema has no relation for a self type",
        "the class schema has no relation for a type alias",
        "the class schema has no relation for an opaque type",
        "the attribute `external`",
        "the attribute `focus`",
        "the attribute `label`"
      )
    )

  test("the type hierarchy schema of today has no typed attributes: lift loses the label of a node"):
    val p     = examples.find(_.toString.contains("scala-adts")).get
    val today = Lowering.lift(TypeHierarchy.notation, dot(HubCorpus.read(p))).fold(e => fail(e.mkString("; ")), identity)
    val c     = today.things("Circle")
    assertEquals(c.attrs, VectorMap.empty[String, Value])
    assert(!c.look.contains("label"), c.look.toString)
    assertEquals(lifted(p).things("Circle").attrs.get("label"), Some(Value.Text("Circle(r: Double)")))

  test("each node kind of the type hierarchy has a class kind, and each arrow kind has a relation kind or a reason"):
    assertEquals(TypeHierarchyFit.nodeMap.keySet, TypeHierarchy.nodes.kinds.map(_.name).toSet)
    assertEquals(TypeHierarchyFit.arrowMap.keySet, TypeHierarchy.arrows.kinds.map(_.name).toSet)
    for (_, (kind, _)) <- TypeHierarchyFit.nodeMap do assert(ClassDiagram.classKinds(kind), kind)
    for case (_, Right(kind)) <- TypeHierarchyFit.arrowMap do assert(ClassDiagram.arrows.kind(kind).isDefined, kind)

  property("a type hierarchy goes to the class schema and back, with the losses that the fit names (L7)"):
    forAll(genModel): m =>
      val fit      = TypeHierarchyFit.toClass(m)
      val back     = TypeHierarchyFit.fromClass(fit.model)
      val expected = Loss.strip(m, fit.losses)
      (Schema.check(n, m).isEmpty :| s"the generator: ${Schema.check(n, m)}") &&
      (Schema.check(ClassDiagram.notation, fit.model).isEmpty :| s"the class schema: ${Schema.check(ClassDiagram.notation, fit.model)}") &&
      ((back == expected) :| HubDiff(back, expected))
