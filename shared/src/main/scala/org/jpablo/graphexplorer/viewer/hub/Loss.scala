package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.Value

/** One item of a loss report (law L7): a value of the model that a target language cannot hold, and what a read of the
  * printed text gives in its place. Each loss names its element and its reason.
  */
enum Loss derives CanEqual:
  /** The target drops the attribute. */
  case Attr(ref: Ref, name: String, reason: String)

  /** The target reads the attribute back with the value `to`. */
  case Changed(ref: Ref, name: String, to: Option[Value], reason: String)

  /** The target drops the look value. */
  case Look(ref: Ref, key: String, reason: String)

  /** The target reads the element back with the kind `to`. */
  case Kind(ref: Ref, to: String, reason: String)

  /** The target reads the part back as `to`. */
  case PartChanged(thing: String, index: Int, to: Part, reason: String)

  /** The target drops the element, and the links that touch a dropped thing. */
  case Element(ref: Ref, reason: String)

  /** The target puts the group at the top of the diagram. */
  case Parent(group: String, reason: String)

  /** The target puts the thing at the top of the diagram. */
  case ThingGroup(thing: String, reason: String)

  /** The target reads the thing back with the id `to`. */
  case Renamed(thing: String, to: String, reason: String)

  def reason: String

  /** One line for a person: the element, the value and the reason. */
  def describe: String =
    def r(ref: Ref) = ref match
      case Ref.Diagram       => "the diagram"
      case Ref.ThingRef(id)  => s"`$id`"
      case Ref.LinkRef(k)    => s"the relation `$k`"
      case Ref.GroupRef(id)  => s"the group `$id`"
      case Ref.PartRef(t, i) => s"part ${i + 1} of `$t`"
    this match
      case Attr(ref, name, why)           => s"${r(ref)}: the attribute `$name` is lost ($why)"
      case Changed(ref, name, to, why)    => s"${r(ref)}: `$name` reads back as `${to.map(_.text).getOrElse("")}` ($why)"
      case Look(ref, key, why)            => s"${r(ref)}: the look `$key` is lost ($why)"
      case Kind(ref, to, why)             => s"${r(ref)}: the kind reads back as `$to` ($why)"
      case PartChanged(t, i, _, why)      => s"part ${i + 1} of `$t` reads back differently ($why)"
      case Element(ref, why)              => s"${r(ref)} is lost ($why)"
      case Parent(g, why)                 => s"the group `$g` moves to the top ($why)"
      case ThingGroup(t, why)             => s"`$t` moves to the top ($why)"
      case Renamed(t, to, why)            => s"`$t` reads back as `$to` ($why)"

object Loss:

  /** Where each element of `m` goes in [[strip]] of `m`: its new id, key or index. An element that the losses drop
    * has no entry.
    */
  final case class Trace(
      things: Map[String, String],
      links:  Map[String, String],
      parts:  Map[(String, Int), Int],
      groups: Set[String]
  )

  /** `m` with the effect of each loss: the model that a read of the printed text gives (law L7). */
  def strip(m: SGraph, losses: Seq[Loss]): SGraph = traced(m, losses)._1

  /** [[strip]], and the trace of each element of `m` into the result. */
  def traced(m: SGraph, losses: Seq[Loss]): (SGraph, Trace) =
    val values = losses.foldLeft(m)(valueEffect)
    // Groups: the members of a dropped group go to its parent.
    val grouped = losses.foldLeft(values): (g, loss) =>
      loss match
        case Element(Ref.GroupRef(id), _) =>
          val parent = g.groups.get(id).flatMap(_.parent)
          g.copy(
            groups = g.groups.removed(id).map((k, v) => k -> (if v.parent.contains(id) then v.copy(parent = parent) else v)),
            things = g.things.map((k, t) => k -> (if t.group.contains(id) then t.copy(group = parent) else t))
          )
        case _ => g
    val goneThings = losses.collect { case Element(Ref.ThingRef(id), _) => id }.toSet
    val goneParts  = losses.collect { case Element(Ref.PartRef(t, i), _) => (t, i) }.toSet
    val goneLinks  = losses.collect { case Element(Ref.LinkRef(k), _) => k }.toSet
    val renames    = losses.collect { case Renamed(t, to, _) => t -> to }.toMap
    def rn(id: String) = renames.getOrElse(id, id)
    val keptThings = grouped.things.filterNot((k, _) => goneThings(k))
    val partMap = for
      (k, t)       <- keptThings.toVector
      (orig, next) <- t.parts.indices.filterNot(i => goneParts((k, i))).zipWithIndex
    yield (k, orig) -> next
    val things = keptThings.map: (k, t) =>
      rn(k) -> t.copy(id = rn(k), parts = t.parts.zipWithIndex.filterNot((_, i) => goneParts((k, i))).map(_._1))
    val linksLeft = grouped.links.filter((k, l) => !goneLinks(k) && keptThings.contains(l.from) && keptThings.contains(l.to))
    val result    = grouped.copy(things = things).withLinks(linksLeft.values.map(l => l.copy(from = rn(l.from), to = rn(l.to))))
    val trace     = Trace(
      keptThings.keys.map(k => k -> rn(k)).toMap,
      linksLeft.keys.zip(result.links.keys).toMap,
      partMap.toMap,
      result.groups.keySet
    )
    (result, trace)

  private def put(map: SAttrs, key: String, value: Option[Value]): SAttrs =
    value.fold(map.removed(key))(v => map.updated(key, v))

  private def onAttrs(m: SGraph, ref: Ref)(f: SAttrs => SAttrs): SGraph =
    ref match
      case Ref.Diagram       => m.copy(attrs = f(m.attrs))
      case Ref.ThingRef(id)  => m.updateThing(id)(t => t.copy(attrs = f(t.attrs)))
      case Ref.LinkRef(k)    => m.copy(links = m.links.updatedWith(k)(_.map(l => l.copy(attrs = f(l.attrs)))))
      case Ref.GroupRef(id)  => m.updateGroup(id)(g => g.copy(attrs = f(g.attrs)))
      case Ref.PartRef(t, i) =>
        m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, th.parts(i).copy(attrs = f(th.parts(i).attrs)))))

  private def onLook(m: SGraph, ref: Ref)(f: LookAttrs => LookAttrs): SGraph =
    ref match
      case Ref.Diagram       => m.copy(look = f(m.look))
      case Ref.ThingRef(id)  => m.updateThing(id)(t => t.copy(look = f(t.look)))
      case Ref.LinkRef(k)    => m.copy(links = m.links.updatedWith(k)(_.map(l => l.copy(look = f(l.look)))))
      case Ref.GroupRef(id)  => m.updateGroup(id)(g => g.copy(look = f(g.look)))
      case Ref.PartRef(t, i) =>
        m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, th.parts(i).copy(look = f(th.parts(i).look)))))

  private def valueEffect(m: SGraph, loss: Loss): SGraph =
    loss match
      case Attr(ref, name, _)        => onAttrs(m, ref)(_.removed(name))
      case Changed(ref, name, to, _) => onAttrs(m, ref)(put(_, name, to))
      case Look(ref, key, _)         => onLook(m, ref)(_.removed(key))
      case Kind(ref, to, _)          =>
        ref match
          case Ref.ThingRef(id)  => m.updateThing(id)(_.copy(kind = to))
          case Ref.LinkRef(k)    => m.copy(links = m.links.updatedWith(k)(_.map(_.copy(kind = to))))
          case Ref.GroupRef(id)  => m.updateGroup(id)(_.copy(kind = to))
          case Ref.PartRef(t, i) => m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, th.parts(i).copy(kind = to))))
          case Ref.Diagram       => m
      case PartChanged(t, i, to, _)  => m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, to)))
      case Parent(g, _)              => m.updateGroup(g)(_.copy(parent = None))
      case ThingGroup(t, _)          => m.updateThing(t)(_.copy(group = None))
      case _: Element | _: Renamed   => m
