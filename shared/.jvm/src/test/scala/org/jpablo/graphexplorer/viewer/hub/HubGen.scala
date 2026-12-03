package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.notation.{ClassDiagram, Value}
import org.scalacheck.Gen

import scala.collection.immutable.VectorMap

/** Generators of edits and models of the class diagram, for the laws of the hub. */
object HubGen:

  /** A class id that is not a keyword of Mermaid or PlantUML. */
  val classId: Gen[String] =
    for
      head <- Gen.oneOf("K", "Q", "W", "Z")
      tail <- Gen.listOfN(5, Gen.alphaNumChar).map(_.mkString)
    yield head + tail

  val word: Gen[String] = Gen.oneOf("uses", "owns", "has many", "creates", "reads from", "x", "data store", "1 to n")

  /** Texts with the characters that some languages cannot hold. The law tests drop the edits with a loss. */
  val anyText: Gen[String] = Gen.frequency(
    8 -> word,
    1 -> Gen.oneOf("a: b", "a;b", "say \"hi\"", "two\nlines", "x ~ y", "a >> b", "<<odd>>", "")
  )

  val multiplicity: Gen[String] = Gen.oneOf("1", "*", "0..1", "1..*", "many", "n")

  val visibility: Gen[String] = Gen.oneOf("", "+", "-", "#", "~")

  private val typeName = Gen.oneOf("int", "String", "bool", "List~int~", "Map~K, V~", "Foo")
  private val name     = Gen.oneOf("id", "name", "items", "run", "getX", "size", "value_1")

  /** The text of a member, as a class diagram writes it. */
  val memberText: Gen[String] =
    val attribute = for
      v <- visibility
      t <- typeName
      n <- name
      c <- Gen.oneOf("", "", "$")
    yield s"$v$t $n$c"
    val method = for
      v  <- visibility
      n  <- name
      ps <- Gen.oneOf("", "x", "int a, int b", "List~int~ xs")
      r  <- Gen.oneOf("", " int", " List~String~", " void")
      c  <- Gen.oneOf("", "", "$", "*")
    yield s"$v$n($ps)$c$r"
    Gen.oneOf(attribute, method)

  val part: Gen[Part] = memberText.map(MermaidClass.parseMember)

  val relationKind: Gen[String] =
    Gen.oneOf("inheritance", "realization", "composition", "aggregation", "association", "dependency", "link", "dashed-link")

  private def classes(m: SGraph) = m.things.values.filter(ClassText.isClass).map(_.id).toVector
  private def relations(m: SGraph) = m.links.toVector.filter(_._2.kind != "anchor").map(_._1)

  private def text(n: String, v: String): Option[Value] = Option.when(v.nonEmpty)(Value.Text(v))

  /** One edit of `m` that a class diagram language may hold. The laws drop the edits that give a loss. */
  def edit(m: SGraph): Gen[Edit] =
    val cs     = classes(m)
    val rs     = relations(m)
    val groups = m.groups.keys.toVector
    val group  = if groups.isEmpty then Gen.const(None) else Gen.option(Gen.oneOf(groups))
    val newClass = for
      id    <- classId
      kind  <- Gen.oneOf(ClassDiagram.classKinds.toSeq.sorted)
      parts <- Gen.listOfN(2, part)
      g     <- group
    yield Edit.AddThing(Thing(id, kind, parts = parts.toVector, group = g))
    val onClass = Option.when(cs.nonEmpty):
      Gen.oneOf(cs).flatMap: c =>
        Gen.oneOf(
          anyText.map(v => Edit.SetAttr(Ref.ThingRef(c), "displayName", text("displayName", v))),
          Gen.oneOf("T", "K, V", "List~T~").map(v => Edit.SetAttr(Ref.ThingRef(c), "generic", Some(Value.Text(v)))),
          Gen.oneOf("service", "entity", "trait").map(v => Edit.SetAttr(Ref.ThingRef(c), "stereotype", Some(Value.Text(v)))),
          Gen.const(Edit.SetAttr(Ref.ThingRef(c), "stereotype", None)),
          Gen.oneOf(ClassDiagram.classKinds.toSeq.sorted).map(k => Edit.SetKind(Ref.ThingRef(c), k)),
          part.map(p => Edit.AddPart(c, p)),
          Gen.choose(0, 3).map(i => Edit.RemovePart(c, i)),
          Gen.const(Edit.RemoveThing(c)),
          group.map(g => Edit.MoveThing(c, g)),
          Gen.oneOf("hot", "cold").map(v => Edit.SetLook(Ref.ThingRef(c), "class", Some(v)))
        )
    val newLink = Option.when(cs.nonEmpty):
      for
        a     <- Gen.oneOf(cs)
        b     <- Gen.oneOf(cs)
        kind  <- relationKind
        label <- Gen.option(word)
        fm    <- Gen.option(multiplicity)
        tm    <- Gen.option(multiplicity)
      yield Edit.AddLink(
        Link(
          kind,
          a,
          b,
          VectorMap.from(label.map("label" -> Value.Text(_)) ++ fm.map("fromMultiplicity" -> Value.Text(_)) ++
            tm.map("toMultiplicity" -> Value.Text(_)))
        )
      )
    val onLink = Option.when(rs.nonEmpty):
      Gen.oneOf(rs).flatMap: k =>
        Gen.oneOf(
          anyText.map(v => Edit.SetAttr(Ref.LinkRef(k), "label", text("label", v))),
          multiplicity.map(v => Edit.SetAttr(Ref.LinkRef(k), "toMultiplicity", Some(Value.Text(v)))),
          Gen.const(Edit.SetAttr(Ref.LinkRef(k), "fromMultiplicity", None)),
          relationKind.map(kind => Edit.SetKind(Ref.LinkRef(k), kind)),
          Gen.const(Edit.RemoveLink(k))
        )
    val onDiagram = Gen.oneOf(
      Gen.oneOf("TB", "BT", "LR", "RL").map(d => Edit.SetAttr(Ref.Diagram, "direction", Some(Value.Text(d)))),
      Gen.const(Edit.SetAttr(Ref.Diagram, "direction", None)),
      anyText.map(v => Edit.SetAttr(Ref.Diagram, "title", text("title", v)))
    )
    val all = Vector(Some(newClass), onClass, newLink, onLink, Some(onDiagram)).flatten
    Gen.oneOf(all).flatMap(identity)

  /** A Graphviz look on an element: a value that no class diagram language holds. */
  def lookEdit(m: SGraph): Gen[Edit] =
    val refs = Vector(Ref.Diagram) ++ m.things.keys.map(Ref.ThingRef(_)) ++ m.links.keys.map(Ref.LinkRef(_)) ++
      m.groups.keys.map(Ref.GroupRef(_)) ++
      m.things.values.flatMap(t => t.parts.indices.map(Ref.PartRef(t.id, _)))
    for
      ref   <- Gen.oneOf(refs)
      key   <- Gen.oneOf("fillcolor", "color", "penwidth", "fontname", "tooltip")
      value <- Gen.oneOf("red", "#AABBCC", "2", "Helvetica", "a tip")
    yield Edit.SetLook(ref, key, Some(value))

  /** A list of edits, each one on the model after the edits before it. */
  def edits(m: SGraph, max: Int, looks: Boolean = false): Gen[Vector[Edit]] =
    def one(cur: SGraph) = if looks then Gen.frequency(2 -> edit(cur), 1 -> lookEdit(cur)) else edit(cur)
    Gen.choose(1, max).flatMap: n =>
      (1 to n).foldLeft(Gen.const((m, Vector.empty[Edit]))): (acc, _) =>
        acc.flatMap((cur, es) => one(cur).map(e => (Edit.applyTo(cur, e), es :+ e)))
      .map(_._2)

  /** A model of the corpus after a list of edits, with Graphviz looks when `looks` is true. */
  def model(sources: Vector[Source], looks: Boolean): Gen[(Source, SGraph)] =
    for
      src <- Gen.oneOf(sources)
      es  <- edits(src.model, 6, looks)
    yield (src, es.foldLeft(src.model)(Edit.applyTo))
