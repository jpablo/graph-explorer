package org.jpablo.graphexplorer.gxcore.extract

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.command.DiagramText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeId, NodeId}
import org.jpablo.graphexplorer.viewer.notation.TypeHierarchy

/** The type hierarchy extractor (step 6 of `docs/plan-notations.md`): SemanticDB in, a DOT file in the type hierarchy
  * notation out.
  */
class TypeHierarchyExtractorSpec extends FunSuite:

  private lazy val extracted = TypeHierarchyExtractor.extract(SemanticDb.read(SemanticDbFixture.metaDir).documents)

  private def entry(name: String): TypeEntry =
    extracted.types.find(_.name == name).getOrElse(fail(s"no type $name in ${extracted.types.map(_.name)}"))

  private val S = "fixture.shapes"

  // ------------------------------------------------------------ extraction

  test("each type of the source gets the kind of the notation"):
    // The id: an object and its companion class have one name.
    val kinds = extracted.types.map(t => t.id -> t.kind).toMap
    assertEquals(
      kinds,
      Map(
        s"$S.Shape"         -> "trait",
        s"$S.Circle"        -> "class",
        s"$S.Empty.type"    -> "object",
        s"$S.Polygon"       -> "abstract",
        s"$S.Square"        -> "class",
        s"$S.Named"         -> "trait",
        s"$S.Drawing"       -> "trait",
        s"$S.Origin.type"   -> "object",
        s"$S.Registry.type" -> "object",
        s"$S.Task"          -> "class",
        s"$S.Answer"        -> "enum",
        s"$S.Answer.true"   -> "enum-value",
        s"$S.Answer.false"  -> "enum-value",
        s"$S.Answer.Unknown" -> "enum-value",
        s"$S.Answer.Partial" -> "enum-case",
        s"$S.Show"          -> "trait",
        s"$S.Area"          -> "alias",
        s"$S.Id"            -> "alias",
        "fixture.solids.Cube"        -> "class",
        "fixture.solids.Cube.type"   -> "object",
        "fixture.solids.Circle"      -> "class",
        "fixture.solids.Sphere"      -> "class",
        "fixture.solids.Sphere.Pole" -> "class",
        "fixture.solids.Volume"      -> "alias"
      )
    )

  test("the companion objects that the compiler makes, the givens and the package objects are not types"):
    val objects = extracted.types.filter(_.kind == "object").map(_.name).toSet
    assertEquals(objects, Set(s"$S.Empty", s"$S.Origin", s"$S.Registry", "fixture.solids.Cube"))

  test("sealed comes from the source"):
    assertEquals(extracted.types.filter(_.isSealed).map(_.name).toSet, Set(s"$S.Shape", s"$S.Answer"))

  test("the parents keep the order of the source"):
    assertEquals(entry(s"$S.Square").parents, Vector(s"$S.Polygon", s"$S.Named"))
    assertEquals(entry(s"$S.Answer.Partial").parents, Vector(s"$S.Answer"))
    assertEquals(entry("fixture.solids.Cube").parents, Vector(s"$S.Square"))

  test("an enum value with a backtick name is a value of its enum"):
    assertEquals(entry(s"$S.Answer.true").parents, Vector(s"$S.Answer"))

  test("a self type names the other types, and not the type itself"):
    assertEquals(entry(s"$S.Drawing").selfTypes, Vector(s"$S.Named"))
    assertEquals(entry(s"$S.Square").selfTypes, Vector.empty)
    assertEquals(entry(s"$S.Show").selfTypes, Vector.empty)

  test("an alias names its type; an opaque type hides its type, so it names none"):
    assertEquals(entry(s"$S.Area").aliasOf, Some("scala.Double"))
    assertEquals(entry("fixture.solids.Volume").aliasOf, Some("scala.Double"))
    assertEquals(entry(s"$S.Id").aliasOf, None)

  test("a given gives an instance of its type class for each type argument"):
    assertEquals(
      extracted.instances.toSet,
      Set(
        Instance(s"$S.Circle", s"$S.Show"),
        Instance(s"$S.Square", s"$S.Show"),
        Instance(s"$S.Answer", "scala.CanEqual")
      )
    )

  test("each kind that the extractor writes is a kind of the notation"):
    val nodeKinds = TypeHierarchy.nodes.kinds.map(_.name).toSet
    assert(extracted.types.map(_.kind).toSet.subsetOf(nodeKinds), extracted.types.map(_.kind).toSet.diff(nodeKinds))
    val arrowKinds = TypeHierarchy.arrows.kinds.map(_.name).toSet
    assert(TypeHierarchyView.ArrowKinds.subsetOf(arrowKinds), TypeHierarchyView.ArrowKinds.diff(arrowKinds))
    assert(TypeHierarchy.groups.kind(TypeHierarchyView.GroupKind).isDefined)

  // ------------------------------------------------------------ the view

  private def view(pkg: Option[String] = None, focus: Option[String] = None): TypeHierarchyView.View =
    TypeHierarchyView.render(extracted, TypeHierarchyParams("meta", pkg, focus)).fold(e => fail(e), identity)

  private def graph(v: TypeHierarchyView.View): ViewerGraph =
    DiagramText.parse(v.text).fold(e => fail(s"$e\n${v.text}"), identity)

  private def node(g: ViewerGraph, id: String): Map[String, String] =
    g.nodes.get(NodeId(id)).map(_.attributes.values.map((k, v) => k.value -> v.toString).toMap)
      .getOrElse(fail(s"no node $id in ${g.nodeIds}"))

  /** Each arrow as (tail, head, kind). */
  private def arrows(g: ViewerGraph): Set[(String, String, String)] =
    g.arrows.values.map(a => (a.source.value, a.target.value, a.attributes.get(AttributeId("kind")).fold("")(_.toString))).toSet

  test("a package view has the types of the package, and each parent outside it is external"):
    val g = graph(view(pkg = Some("fixture.solids")))
    assertEquals(
      g.nodeIds.map(_.value).toSet,
      Set("fixture.solids.Cube", "fixture.solids.Circle", "fixture.solids.Sphere", "fixture.solids.Sphere.Pole",
        "fixture.solids.Volume", s"$S.Square", s"$S.Named", "scala.Double")
    )
    assertEquals(node(g, s"$S.Square").get("external"), Some("true"))
    // A parent from the project keeps its kind, and a parent from outside the project has none.
    assertEquals(node(g, s"$S.Named").get("kind"), Some("trait"))
    assertEquals(node(g, "scala.Double").get("kind"), None)
    assertEquals(node(g, "fixture.solids.Sphere.Pole").get("label"), Some("Pole"))
    assertEquals(
      arrows(g),
      Set(
        ("fixture.solids.Cube", s"$S.Square", "extends"),
        ("fixture.solids.Circle", s"$S.Named", "extends"),
        ("fixture.solids.Sphere", s"$S.Named", "extends"),
        ("fixture.solids.Sphere.Pole", s"$S.Named", "extends"),
        ("fixture.solids.Volume", "scala.Double", "alias-of")
      )
    )

  test("a view draws no noise parent, and no type with no arrow; it counts the types that it does not draw"):
    val v   = view(pkg = Some(S))
    val ids = graph(v).nodeIds.map(_.value).toSet
    assert(!ids.contains("java.lang.Object"), ids)
    assert(!ids.contains("scala.Product"), ids)
    // Registry has only noise parents, and the alias Id names no type.
    assert(!ids.contains(s"$S.Registry.type"), ids)
    assert(!ids.contains(s"$S.Id"), ids)
    assertEquals(v.isolated, 2)
    assert(ids.contains(s"$S.Origin.type"), ids)

  test("an object has its own id, so it never shares a node with its companion class"):
    val g = graph(view(pkg = Some(S)))
    assertEquals(node(g, s"$S.Origin.type").get("kind"), Some("object"))
    assertEquals(node(g, s"$S.Origin.type").get("label"), Some("Origin"))

  test("a view draws sealed, the self types, the instances and the external parents of the source"):
    val g = graph(view(pkg = Some(S)))
    assertEquals(node(g, s"$S.Shape").get("sealed"), Some("true"))
    assertEquals(node(g, "java.lang.Runnable").get("external"), Some("true"))
    val a = arrows(g)
    assert(a.contains((s"$S.Drawing", s"$S.Named", "self-type")), a)
    assert(a.contains((s"$S.Circle", s"$S.Show", "instance")), a)
    assert(a.contains((s"$S.Square", s"$S.Show", "instance")), a)
    // CanEqual says nothing about the design.
    assert(!a.exists(_._2 == "scala.CanEqual"), a)

  test("a view of one package has no group, and a view of more packages has one group for each"):
    assertEquals(graph(view(pkg = Some(S))).groups.size, 0)
    val all    = view()
    val groups = graph(all).groups.values.map(_.attributes.get(AttributeId("label")).fold("")(_.toString)).toSet
    assertEquals(groups, Set(S, "fixture.solids"))
    assert(all.text.contains("kind=\"package\""), all.text)

  test("a focus view has the focus, its ancestors and its descendants, and it marks the focus"):
    val g = graph(view(focus = Some(s"$S.Square")))
    // Show is the type class of an instance for Square. It is not a relative, so it is external.
    assertEquals(
      g.nodeIds.map(_.value).toSet,
      Set(s"$S.Square", s"$S.Polygon", s"$S.Shape", s"$S.Named", "fixture.solids.Cube", s"$S.Show")
    )
    assertEquals(node(g, s"$S.Square").get("focus"), Some("true"))
    assertEquals(node(g, s"$S.Polygon").get("focus"), None)
    assertEquals(node(g, s"$S.Show").get("external"), Some("true"))

  test("a focus can be a simple name when one type has it"):
    assertEquals(view(focus = Some("Square")).text, view(focus = Some(s"$S.Square")).text.replace(s"gx_focus=\"$S.Square\"", "gx_focus=\"Square\""))
    val unknown = TypeHierarchyView.render(extracted, TypeHierarchyParams("meta", None, Some("NoSuchType")))
    assert(unknown.left.exists(_.contains("NoSuchType")), unknown)

  test("a focus can name a type that has a companion object, by its full name or by its simple name"):
    for f <- Seq("fixture.solids.Cube", "Cube") do
      val g = graph(view(focus = Some(f)))
      assertEquals(node(g, "fixture.solids.Cube").get("focus"), Some("true"), f)

  test("a simple focus name is looked up in the package of the view first"):
    val g = graph(view(pkg = Some("fixture.solids"), focus = Some("Circle")))
    assertEquals(node(g, "fixture.solids.Circle").get("focus"), Some("true"))
    val both = TypeHierarchyView.render(extracted, TypeHierarchyParams("meta", None, Some("Circle")))
    assert(both.left.exists(_.contains("more than one type")), both)

  test("a scope with no type is an error"):
    val empty = TypeHierarchyView.render(extracted, TypeHierarchyParams("meta", Some("no.such.package"), None))
    assert(empty.left.exists(_.contains("no.such.package")), empty)

  test("a view keeps its parameters in graph attributes, so a later run can make it again"):
    val params = TypeHierarchyParams("../meta", Some(S), Some(s"$S.Square"))
    val text   = TypeHierarchyView.render(extracted, params).fold(e => fail(e), _.text)
    val attrs  = graph(TypeHierarchyView.View(text, 0, 0, 0)).elements.graphAttributes.values.map((k, v) => k.value -> v.toString).toMap
    assertEquals(attrs.get("notation"), Some("type-hierarchy"))
    assertEquals(TypeHierarchyParams.fromAttributes(attrs), Right(params))

  test("the graph attributes of a file that gx extract did not make give no parameters"):
    assert(TypeHierarchyParams.fromAttributes(Map("label" -> "x")).isLeft)
    assert(TypeHierarchyParams.fromAttributes(Map("gx_extract" -> "call-graph", "gx_semanticdb" -> "m")).isLeft)

  test("the same data gives the same text, in any order of the files"):
    val docs     = SemanticDb.read(SemanticDbFixture.metaDir).documents
    val reversed = TypeHierarchyExtractor.extract(docs.reverse)
    val params   = TypeHierarchyParams("meta", None, None)
    assertEquals(TypeHierarchyView.render(reversed, params), TypeHierarchyView.render(extracted, params))

  test("a type name that ends with a backslash gives a text that parses, and its label shows the name"):
    // An operator name such as `/\` is a legal Scala type name, and DOT reads a backslash before a quote as an
    // escaped quote.
    val op = TypeEntry("p./\\", "p", "trait", false, Vector.empty)
    val c  = TypeEntry("p.C", "p", "class", false, Vector("p./\\"))
    val v  = TypeHierarchyView.render(Extracted(Vector(op, c), Vector.empty), TypeHierarchyParams("meta")).fold(e => fail(e), identity)
    val g  = DiagramText.parse(v.text).fold(e => fail(s"$e\n${v.text}"), identity)
    assertEquals(g.nodes.size, 2, v.text)
    assertEquals(g.arrows.size, 1, v.text)
    val result = ScalaGraphviz.renderFormats(v.text, Seq("svg"))
    assertEquals(result.errors.map(_.message), Vector.empty, v.text)
    assert(result.output.getOrElse("svg", "").contains(">/\\"), s"the label does not show the name:\n${v.text}")

  test("a type in the default package is drawn outside the package groups"):
    val top    = TypeEntry("Top", "", "class", false, Vector("a.B"))
    val b      = TypeEntry("a.B", "a", "trait", false, Vector.empty)
    val d      = TypeEntry("c.D", "c", "class", false, Vector("a.B"))
    val v      = TypeHierarchyView.render(Extracted(Vector(top, b, d), Vector.empty), TypeHierarchyParams("meta")).fold(e => fail(e), identity)
    val g      = graph(v)
    val labels = g.groups.values.map(_.attributes.get(AttributeId("label")).fold("")(_.toString)).toSet
    assertEquals(labels, Set("a", "c"), v.text)
    assert(g.nodeIds.contains(NodeId("Top")), v.text)

  test("Graphviz draws the view with no error"):
    val text   = view().text
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    assertEquals(result.errors.map(_.message), Vector.empty, text)
