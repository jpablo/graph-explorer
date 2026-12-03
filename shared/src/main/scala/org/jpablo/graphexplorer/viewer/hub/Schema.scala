package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.{AttrSpec, AttrType, Kind, Notation, Value}

/** The checks and the forms that come from the schema of a notation alone (H2, M.12): no code for one notation. */
object Schema:

  final case class Problem(ref: Ref, message: String) derives CanEqual

  /** One field of the inspector form of an element: an attribute of the schema, with its value or none. */
  final case class Field(name: String, meaning: String, tpe: AttrType, value: Option[Value]) derives CanEqual

  /** The inspector form of an element: its kind, its fields, and one list of fields for each part. */
  final case class Form(kind: String, meaning: String, fields: Vector[Field], parts: Vector[(String, Vector[Field])])
      derives CanEqual

  /** The level D attributes that "lower" writes on an element of `kind`, and that its look must not have. */
  def reserved(kind: Kind): Set[String] =
    Set(Notation.KindAttribute.value) ++ kind.attrs.map(_.dot) ++ Option.when(makesLabel(kind))("label")

  /** True when "lower" makes the label of an element of `kind` from the element: a table of its parts, or its id. */
  def makesLabel(kind: Kind): Boolean = !kind.attrs.exists(_.dot == "label")

  /** The problems of `m` under the schema `n`. An empty result means that `m` agrees with the schema. */
  def check(n: Notation, m: SGraph): Vector[Problem] =
    val p = Vector.newBuilder[Problem]
    def attrs(ref: Ref, specs: Seq[AttrSpec], values: SAttrs): Unit =
      for (name, v) <- values do
        specs.find(_.name == name) match
          case None                         => p += Problem(ref, s"the schema has no attribute `$name`")
          case Some(s) if !s.tpe.accepts(v) => p += Problem(ref, s"`$name` has the value `${v.text}`, not a ${s.tpe}")
          case _                            => ()
    def look(ref: Ref, kind: Kind, values: LookAttrs): Unit =
      for key <- values.keys if reserved(kind)(key) do p += Problem(ref, s"the look has the key `$key`, which lower writes")
    if m.notation != n.id then p += Problem(Ref.Diagram, s"the notation is `${m.notation}`, not `${n.id}`")
    attrs(Ref.Diagram, n.diagramAttrs, m.attrs)
    for g <- m.groups.values do
      val ref = Ref.GroupRef(g.id)
      n.groups.kind(g.kind) match
        case None    => p += Problem(ref, s"the schema has no group kind `${g.kind}`")
        case Some(k) => attrs(ref, k.attrs, g.attrs); look(ref, k, g.look)
      for parent <- g.parent if !m.groups.contains(parent) do p += Problem(ref, s"the parent `$parent` is not a group")
      if ancestors(m, g.id).contains(g.id) then p += Problem(ref, "the group is inside itself")
    for t <- m.things.values do
      val ref = Ref.ThingRef(t.id)
      for g <- t.group if !m.groups.contains(g) do p += Problem(ref, s"the group `$g` does not exist")
      n.nodes.kind(t.kind) match
        case None    => p += Problem(ref, s"the schema has no node kind `${t.kind}`")
        case Some(k) =>
          attrs(ref, k.attrs, t.attrs)
          look(ref, k, t.look)
          for (part, i) <- t.parts.zipWithIndex do
            k.part(part.kind) match
              case None     => p += Problem(Ref.PartRef(t.id, i), s"`${t.kind}` has no part kind `${part.kind}`")
              case Some(ps) => attrs(Ref.PartRef(t.id, i), ps.attrs, part.attrs)
    for (key, l) <- m.links do
      val ref = Ref.LinkRef(key)
      for end <- Seq(l.from, l.to) if !m.things.contains(end) do p += Problem(ref, s"the end `$end` does not exist")
      n.arrows.kind(l.kind) match
        case None    => p += Problem(ref, s"the schema has no relation kind `${l.kind}`")
        case Some(k) =>
          attrs(ref, k.attrs, l.attrs)
          look(ref, k, l.look)
          for
            ends <- k.ends.toSeq
            (end, allowed, side) <- Seq((l.from, ends.tail, "tail"), (l.to, ends.head, "head"))
            t <- m.things.get(end) if !allowed(t.kind)
          do p += Problem(ref, s"a `${l.kind}` cannot have a `${t.kind}` at its $side")
    p.result()

  private def ancestors(m: SGraph, id: String): Vector[String] =
    Iterator
      .iterate(m.groups.get(id).flatMap(_.parent))(_.flatMap(g => m.groups.get(g).flatMap(_.parent)))
      .take(m.groups.size + 1)
      .takeWhile(_.isDefined)
      .flatten
      .toVector

  /** The inspector form of `ref`: the fields of its kind, from the schema alone. */
  def form(n: Notation, m: SGraph, ref: Ref): Option[Form] =
    def fields(specs: Seq[AttrSpec], values: SAttrs) =
      specs.toVector.map(s => Field(s.name, s.meaning, s.tpe, values.get(s.name)))
    ref match
      case Ref.Diagram =>
        Some(Form(n.id, n.title, fields(n.diagramAttrs, m.attrs), Vector.empty))
      case Ref.ThingRef(id) =>
        for t <- m.things.get(id); k <- n.nodes.kind(t.kind)
        yield
          val parts = t.parts.flatMap(p => k.part(p.kind).map(ps => p.kind -> fields(ps.attrs, p.attrs)))
          Form(k.name, k.meaning, fields(k.attrs, t.attrs), parts)
      case Ref.LinkRef(key) =>
        for l <- m.links.get(key); k <- n.arrows.kind(l.kind)
        yield Form(k.name, k.meaning, fields(k.attrs, l.attrs), Vector.empty)
      case Ref.GroupRef(id) =>
        for g <- m.groups.get(id); k <- n.groups.kind(g.kind)
        yield Form(k.name, k.meaning, fields(k.attrs, g.attrs), Vector.empty)
      case Ref.PartRef(id, i) =>
        for
          t  <- m.things.get(id)
          p  <- t.parts.lift(i)
          k  <- n.nodes.kind(t.kind)
          ps <- k.part(p.kind)
        yield Form(ps.kind, ps.meaning, fields(ps.attrs, p.attrs), Vector.empty)
