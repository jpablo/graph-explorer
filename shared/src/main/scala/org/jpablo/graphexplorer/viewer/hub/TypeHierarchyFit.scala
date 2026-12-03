package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.*

import scala.collection.immutable.VectorMap

/** The check of M.14, point 5: does the type hierarchy fit in the class schema?
  *
  * The type hierarchy notation of today ([[TypeHierarchy.notation]]) has kinds and modifiers, but no typed attributes.
  * [[notation]] is the same notation as a schema of H2: the label and each modifier become a typed attribute. Then
  * [[toClass]] maps a type hierarchy of level S to a class diagram, and [[fromClass]] maps it back. The losses of
  * [[toClass]] name what does not fit (law L7): `fromClass(toClass(m).model) == Loss.strip(m, toClass(m).losses)`.
  */
object TypeHierarchyFit:

  // ------------------------------------------------------------------ the type hierarchy as a schema of H2

  private val nodeAttrs = Seq(
    AttrSpec("label", AttrType.Text, "The text of the box, when it is not the id.", "label", AttrShow.Name),
    AttrSpec("sealed", AttrType.Flag, "The type fixes the set of its direct subtypes.", "sealed", AttrShow.Hidden),
    AttrSpec("external", AttrType.Flag, "The type is outside the scope of the view.", "external", AttrShow.Hidden),
    AttrSpec("focus", AttrType.Flag, "The type that the view starts from.", "focus", AttrShow.Hidden)
  )

  private val arrowAttrs = Seq(
    AttrSpec("label", AttrType.Text, "The text on the arrow, for example the name of an instance.", "label", AttrShow.Hidden),
    AttrSpec("resolved", AttrType.OneOf(Seq("guess")), "A syntax-only extractor found the head by its name only.", "resolved", AttrShow.Hidden)
  )

  private val groupAttrs = Seq(AttrSpec("label", AttrType.Text, "The name of the package.", "label", AttrShow.Hidden))

  /** [[TypeHierarchy.notation]] with typed attributes: the label, and one attribute for each modifier. */
  val notation: Notation = TypeHierarchy.notation.copy(
    nodes = TypeHierarchy.nodes.copy(kinds = TypeHierarchy.nodes.kinds.map(_.copy(attrs = nodeAttrs))),
    arrows = TypeHierarchy.arrows.copy(kinds = TypeHierarchy.arrows.kinds.map(_.copy(attrs = arrowAttrs))),
    groups = TypeHierarchy.groups.copy(kinds = TypeHierarchy.groups.kinds.map(_.copy(attrs = groupAttrs))),
    diagramAttrs = Seq(AttrSpec("title", AttrType.Text, "The title of the diagram.", "label", AttrShow.Hidden))
  )

  // ------------------------------------------------------------------ the map

  /** The class kind and the stereotype of each node kind of the type hierarchy. */
  val nodeMap: VectorMap[String, (String, Option[String])] = VectorMap(
    "class"      -> ("class", None),
    "abstract"   -> ("abstract", None),
    "trait"      -> ("interface", None),
    "enum"       -> ("enum", None),
    "object"     -> ("class", Some("object")),
    "enum-case"  -> ("class", Some("case")),
    "enum-value" -> ("class", Some("value")),
    "alias"      -> ("class", Some("alias"))
  )

  /** The relation kind of each arrow kind of the type hierarchy, or the reason why the class schema has none. */
  val arrowMap: VectorMap[String, Either[String, String]] = VectorMap(
    "extends"    -> Right("inheritance"),
    "implements" -> Right("realization"),
    "instance"   -> Left("the class schema has no relation for a type class instance"),
    "self-type"  -> Left("the class schema has no relation for a self type"),
    "alias-of"   -> Left("the class schema has no relation for a type alias"),
    "opaque-of"  -> Left("the class schema has no relation for an opaque type")
  )

  /** The stereotype that keeps `sealed`, when the kind does not take the stereotype of the class. */
  val Sealed = "sealed"

  /** A class diagram, and what the type hierarchy loses in it. */
  final case class Fit(model: SGraph, losses: Vector[Loss])

  private def flag(attrs: SAttrs, name: String): Option[Boolean] = attrs.get(name).collect { case Value.Flag(b) => b }

  /** The class diagram of the type hierarchy `m`, and the losses: what the class schema cannot hold. */
  def toClass(m: SGraph): Fit =
    val losses = Vector.newBuilder[Loss]
    for k <- m.attrs.keys if k != "title" do losses += Loss.Attr(Ref.Diagram, k, "the class schema has no such attribute")
    val groups = m.groups.map: (id, g) =>
      for (k, _) <- g.attrs if k != "label" do losses += Loss.Attr(Ref.GroupRef(id), k, "the class schema has no such attribute")
      if g.attrs.contains("label") then
        losses += Loss.Attr(Ref.GroupRef(id), "label", "a package of the class schema shows its id")
      id -> g.copy(kind = "package", attrs = VectorMap.empty)
    val things = m.things.map: (id, t) =>
      val ref               = Ref.ThingRef(t.id)
      val (kind, stereo)    = nodeMap.getOrElse(t.kind, ("class", None))
      val sealedStereotype  = Option.when(flag(t.attrs, "sealed").contains(true) && stereo.isEmpty)(Sealed)
      if flag(t.attrs, "sealed").contains(true) && stereo.isDefined then
        losses += Loss.Attr(ref, "sealed", s"the stereotype of the class holds the kind `${t.kind}`")
      if flag(t.attrs, "sealed").contains(false) then losses += Loss.Attr(ref, "sealed", "`false` is the default")
      for name <- Seq("external", "focus") if t.attrs.contains(name) do
        losses += Loss.Attr(ref, name, "the class schema has no such attribute: it is a fact of the view, not of the type")
      val attrs = VectorMap.from(
        t.attrs.get("label").map("displayName" -> _) ++ stereo.orElse(sealedStereotype).map("stereotype" -> Value.Text(_))
      )
      id -> t.copy(kind = kind, attrs = attrs)
    val links = m.links.toVector.flatMap: (key, l) =>
      val ref = Ref.LinkRef(key)
      arrowMap.get(l.kind).getOrElse(Left(s"the type hierarchy has no arrow kind `${l.kind}`")) match
        case Left(reason) =>
          losses += Loss.Element(ref, reason)
          None
        case Right(kind) =>
          if l.attrs.contains("resolved") then
            losses += Loss.Attr(ref, "resolved", "the class schema has no such attribute: it is a fact of the extractor")
          Some(l.copy(kind = kind, attrs = VectorMap.from(l.attrs.get("label").map("label" -> _))))
    val model = SGraph(ClassDiagram.Id, m.attrs.filter(_._1 == "title"), m.look, groups, things).withLinks(links)
    Fit(model, losses.result())

  /** The type hierarchy of a class diagram that [[toClass]] gives. */
  def fromClass(m: SGraph): SGraph =
    val kinds = nodeMap.map((th, cs) => cs -> th)
    val things = m.things.map: (id, t) =>
      val stereo = t.attrs.get("stereotype").map(_.text)
      val (kind, sealedFlag) = kinds.get((t.kind, stereo)) match
        case Some(k) => (k, false)
        case None    => (kinds.getOrElse((t.kind, None), "class"), stereo.contains(Sealed))
      val attrs = VectorMap.from(
        t.attrs.get("displayName").map("label" -> _) ++ Option.when(sealedFlag)("sealed" -> Value.Flag(true))
      )
      id -> t.copy(kind = kind, attrs = attrs)
    val back = arrowMap.collect { case (th, Right(cs)) => cs -> th }
    val links = m.links.values.toVector.map(l => l.copy(kind = back.getOrElse(l.kind, l.kind)))
    SGraph(TypeHierarchy.notation.id, m.attrs, m.look, m.groups, things).withLinks(links)
