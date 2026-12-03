package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.Value

import scala.collection.immutable.VectorMap

/** The typed attributes of an element of level S, by name. */
type SAttrs = VectorMap[String, Value]

/** Level D attributes (Graphviz names) that an element holds beyond its notation: its look. */
type LookAttrs = VectorMap[String, String]

/** A part of a thing, for example one member of a class. */
final case class Part(kind: String, attrs: SAttrs = VectorMap.empty, look: LookAttrs = VectorMap.empty) derives CanEqual

/** A thing of level S (a node): a class or a note.
  *
  * @param group the group that holds the thing, or None for the top of the diagram
  */
final case class Thing(
    id:    String,
    kind:  String,
    attrs: SAttrs = VectorMap.empty,
    parts: Vector[Part] = Vector.empty,
    group: Option[String] = None,
    look:  LookAttrs = VectorMap.empty
) derives CanEqual

/** A connection of level S (an arrow), from its tail `from` to its head `to`. A link has no id of its own: its key in
  * [[SGraph.links]] comes from its ends and its place among the links with the same ends (see [[SGraph.linkKey]]).
  */
final case class Link(
    kind:  String,
    from:  String,
    to:    String,
    attrs: SAttrs = VectorMap.empty,
    look:  LookAttrs = VectorMap.empty
) derives CanEqual

/** A group of level S: a namespace or a package. */
final case class Group(
    id:     String,
    kind:   String,
    attrs:  SAttrs = VectorMap.empty,
    parent: Option[String] = None,
    look:   LookAttrs = VectorMap.empty
) derives CanEqual

/** A diagram of level S: one typed graph that the schema of its notation reads (H2).
  *
  * Equality does not depend on the order of the things, the links and the groups. It depends on the order of the
  * parts of a thing, and on the order of the links with the same ends, because the key of a link counts them.
  *
  * @param links the links by key. Use [[SGraph.withLinks]] to make the keys.
  */
final case class SGraph(
    notation: String,
    attrs:    SAttrs = VectorMap.empty,
    look:     LookAttrs = VectorMap.empty,
    groups:   VectorMap[String, Group] = VectorMap.empty,
    things:   VectorMap[String, Thing] = VectorMap.empty,
    links:    VectorMap[String, Link] = VectorMap.empty
) derives CanEqual:

  /** This graph with `links`, in this order, under new keys. */
  def withLinks(links: Iterable[Link]): SGraph = copy(links = SGraph.keyed(links))

  def addThing(t: Thing): SGraph = copy(things = things.updated(t.id, t))

  def addLink(l: Link): SGraph = withLinks(links.values.toVector :+ l)

  def removeLink(key: String): SGraph = withLinks(links.removed(key).values)

  def updateThing(id: String)(f: Thing => Thing): SGraph =
    things.get(id).fold(this)(t => copy(things = things.updated(id, f(t))))

  def updateLink(key: String)(f: Link => Link): SGraph =
    links.get(key).fold(this)(l => withLinks(links.updated(key, f(l)).values))

  def updateGroup(id: String)(f: Group => Group): SGraph =
    groups.get(id).fold(this)(g => copy(groups = groups.updated(id, f(g))))

  /** The things of `kind`. */
  def thingsOf(kinds: Set[String]): Vector[Thing] = things.values.filter(t => kinds(t.kind)).toVector

  /** The links that start at `thing`. */
  def linksFrom(thing: String): Vector[(String, Link)] = links.toVector.filter(_._2.from == thing)

  /** The groups inside `parent` (None: the top of the diagram), in order. */
  def childGroups(parent: Option[String]): Vector[Group] = groups.values.filter(_.parent == parent).toVector

object SGraph:

  /** The key of the link number `n` (from 1) with the ends `from` and `to`: `from->to#n`. This is the key of an arrow
    * in ADR 0004 (`FreeLayout.arrowKeys`), with the same escapes.
    */
  def linkKey(from: String, to: String, n: Int): String = s"${keyPart(from)}->${keyPart(to)}#$n"

  /** `id` with a `\` before each `\`, `:`, `->` and `#`. */
  def keyPart(id: String): String =
    id.replace("\\", "\\\\").replace(":", "\\:").replace("->", "\\->").replace("#", "\\#")

  /** The links by key. The keys count the links with the same ends in the order of `links`. */
  def keyed(links: Iterable[Link]): VectorMap[String, Link] =
    val counts = scala.collection.mutable.Map.empty[(String, String), Int]
    VectorMap.from(links.map: l =>
      val n = counts.getOrElse((l.from, l.to), 0) + 1
      counts((l.from, l.to)) = n
      linkKey(l.from, l.to, n) -> l)

  /** The key of a part of a thing: the kind of the part, the text that names it, and its place among the parts with the
    * same kind and name, for example `method:deposit#1`. The overlay uses it (M.11, "the key of a label part").
    */
  def partKey(thing: Thing, index: Int): String =
    def name(p: Part) = p.attrs.get("name").orElse(p.attrs.get("text")).map(_.text).getOrElse("")
    val p = thing.parts(index)
    val n = thing.parts.take(index + 1).count(q => q.kind == p.kind && name(q) == name(p))
    s"${p.kind}:${name(p)}#$n"
