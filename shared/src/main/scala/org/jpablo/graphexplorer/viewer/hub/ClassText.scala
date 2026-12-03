package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.{ClassDiagram, Value}

import scala.collection.immutable.VectorMap
import scala.collection.mutable

/** Rules of the class diagram that the Mermaid and PlantUML readers share. */
object ClassText:

  /** The kind that a stereotype or a Mermaid annotation names, for example `<<interface>>`. */
  def kindOfAnnotation(a: String): Option[String] =
    a.trim.toLowerCase match
      case "interface"                 => Some("interface")
      case "abstract"                  => Some("abstract")
      case "enumeration" | "enum"      => Some("enum")
      case _                           => None

  /** The annotation that names `kind` in Mermaid. */
  def annotationOfKind(kind: String): Option[String] =
    kind match
      case "interface" => Some("interface")
      case "abstract"  => Some("abstract")
      case "enum"      => Some("enumeration")
      case _           => None

  /** `t` with the annotation `a`: a kind for the first kind word of a class, else the stereotype. The second
    * stereotype is not read: the result has a reason for the partial read.
    */
  def annotate(t: Thing, a: String): (Thing, Option[String]) =
    kindOfAnnotation(a) match
      case Some(k) if t.kind == "class" => (t.copy(kind = k), None)
      case _ if a.trim.isEmpty           => (t, Some("an empty annotation"))
      case _ if t.attrs.contains("stereotype") =>
        (t, Some(s"a second annotation `<<$a>>`: the class keeps one stereotype"))
      case _ => (t.copy(attrs = t.attrs.updated("stereotype", Value.Text(a.trim))), None)

  /** The relation kind of the symbol `marker` at the head, on a solid or a dashed line. None: the schema has no such
    * kind.
    */
  def relationKind(marker: Option[String], dashed: Boolean): Option[String] =
    (marker, dashed) match
      case (Some("inheritance"), false) => Some("inheritance")
      case (Some("inheritance"), true)  => Some("realization")
      case (Some("composition"), false) => Some("composition")
      case (Some("aggregation"), false) => Some("aggregation")
      case (Some("arrow"), false)       => Some("association")
      case (Some("arrow"), true)        => Some("dependency")
      case (None, false)                => Some("link")
      case (None, true)                 => Some("dashed-link")
      case _                            => None

  /** The symbol at the head and the line of `kind`: the inverse of [[relationKind]]. */
  def markerOf(kind: String): (Option[String], Boolean) =
    kind match
      case "inheritance" => (Some("inheritance"), false)
      case "realization" => (Some("inheritance"), true)
      case "composition" => (Some("composition"), false)
      case "aggregation" => (Some("aggregation"), false)
      case "association" => (Some("arrow"), false)
      case "dependency"  => (Some("arrow"), true)
      case "dashed-link" => (None, true)
      case _             => (None, false)

  /** The ids of the notes of a source with no note ids: `note0`, `note1`, ... in order. An id that a class has gets a
    * `_` at its end until it is free.
    */
  def noteIds(count: Int, taken: Set[String]): Vector[String] =
    val used = mutable.Set.from(taken)
    Vector.tabulate(count): j =>
      val id = Iterator.iterate(s"note$j")(_ + "_").find(!used(_)).get
      used += id
      id

  /** A text attribute, or none for an empty text: the canonical form of an attribute of an element. */
  def text(name: String, value: String): Option[(String, Value)] =
    Option.when(value.nonEmpty)(name -> Value.Text(value))

  /** The parts of a member, from its visibility symbol, its classifier symbol and its texts. */
  def part(kind: String, visibility: String, classifier: Option[String], fields: (String, String)*): Part =
    val vis = visibility.headOption.flatMap(org.jpablo.graphexplorer.viewer.notation.UmlMember.visibilityOf)
    Part(
      kind,
      VectorMap.from(
        vis.map("visibility" -> Value.Text(_)) ++
          fields.map((k, v) => k -> Value.Text(v)) ++
          classifier.map("classifier" -> Value.Text(_))
      )
    )

  def isClass(t: Thing): Boolean = ClassDiagram.classKinds(t.kind)

  def attrText(attrs: SAttrs, name: String): Option[String] = attrs.get(name).map(_.text)

/** A builder of a class diagram of level S, for a reader that goes through the statements in order. */
final class ClassBuilder:
  private val things = mutable.LinkedHashMap.empty[String, Thing]
  private val links  = mutable.ArrayBuffer.empty[Link]
  private val groups = mutable.LinkedHashMap.empty[String, Group]
  private val counts = mutable.Map.empty[(String, String), Int]
  var attrs: SAttrs  = VectorMap.empty

  def has(id: String): Boolean = things.contains(id)

  /** Adds a class with the id `id`, when the diagram has no thing with this id. */
  def ensure(id: String): Unit =
    if !things.contains(id) then things(id) = Thing(id, "class")

  def put(t: Thing): Unit = things(t.id) = t

  def update(id: String)(f: Thing => Thing): Unit =
    ensure(id)
    things(id) = f(things(id))

  def get(id: String): Option[Thing] = things.get(id)

  /** Adds `l`, and gives its key. */
  def addLink(l: Link): String =
    val n = counts.getOrElse((l.from, l.to), 0) + 1
    counts((l.from, l.to)) = n
    links += l
    SGraph.linkKey(l.from, l.to, n)

  def addGroup(g: Group): Unit =
    if !groups.contains(g.id) then groups(g.id) = g

  def result: SGraph =
    SGraph(
      org.jpablo.graphexplorer.viewer.notation.ClassDiagram.Id,
      attrs,
      VectorMap.empty,
      VectorMap.from(groups),
      VectorMap.from(things)
    ).withLinks(links)
