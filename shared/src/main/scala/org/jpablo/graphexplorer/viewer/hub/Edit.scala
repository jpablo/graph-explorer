package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.Value

/** A reference to an element of a diagram of level S. */
enum Ref derives CanEqual:
  case Diagram
  case ThingRef(id: String)
  case LinkRef(key: String)
  case GroupRef(id: String)
  case PartRef(thing: String, index: Int)

/** One edit of level S. The spike uses these edits to test the law L1 (agreement of the text and the model). They are
  * a small part of the edit vocabulary of step 1 of M.10.
  */
enum Edit derives CanEqual:
  case SetAttr(ref: Ref, name: String, value: Option[Value])
  case SetLook(ref: Ref, key: String, value: Option[String])
  case SetKind(ref: Ref, kind: String)
  case AddPart(thing: String, part: Part)
  case RemovePart(thing: String, index: Int)
  case AddThing(thing: Thing)
  case RemoveThing(id: String)
  case AddLink(link: Link)
  case RemoveLink(key: String)
  case MoveThing(id: String, group: Option[String])

object Edit:

  /** The model after the edit `e`. An edit of an element that `m` does not have changes nothing. */
  def applyTo(m: SGraph, e: Edit): SGraph =
    e match
      case SetAttr(ref, name, value) => setAttr(m, ref, name, value)
      case SetLook(ref, key, value)  => setLook(m, ref, key, value)
      case SetKind(ref, kind)        =>
        ref match
          case Ref.ThingRef(id)     => m.updateThing(id)(_.copy(kind = kind))
          case Ref.LinkRef(key)     => m.updateLink(key)(_.copy(kind = kind))
          case Ref.GroupRef(id)     => m.updateGroup(id)(_.copy(kind = kind))
          case Ref.PartRef(t, i)    => m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, th.parts(i).copy(kind = kind))))
          case Ref.Diagram          => m
      case AddPart(thing, part)     => m.updateThing(thing)(t => t.copy(parts = t.parts :+ part))
      case RemovePart(thing, index) => m.updateThing(thing)(t => t.copy(parts = t.parts.patch(index, Nil, 1)))
      case AddThing(thing)          => if m.things.contains(thing.id) then m else m.addThing(thing)
      case RemoveThing(id)          =>
        m.copy(things = m.things.removed(id))
          .withLinks(m.links.values.filterNot(l => l.from == id || l.to == id))
      case AddLink(link)            =>
        if m.things.contains(link.from) && m.things.contains(link.to) then m.addLink(link) else m
      case RemoveLink(key)          => m.removeLink(key)
      case MoveThing(id, group)     =>
        if group.forall(m.groups.contains) then m.updateThing(id)(_.copy(group = group)) else m

  private def put[V](map: scala.collection.immutable.VectorMap[String, V], key: String, value: Option[V]) =
    value.fold(map.removed(key))(v => map.updated(key, v))

  private def setAttr(m: SGraph, ref: Ref, name: String, value: Option[Value]): SGraph =
    ref match
      case Ref.Diagram       => m.copy(attrs = put(m.attrs, name, value))
      case Ref.ThingRef(id)  => m.updateThing(id)(t => t.copy(attrs = put(t.attrs, name, value)))
      case Ref.LinkRef(key)  => m.updateLink(key)(l => l.copy(attrs = put(l.attrs, name, value)))
      case Ref.GroupRef(id)  => m.updateGroup(id)(g => g.copy(attrs = put(g.attrs, name, value)))
      case Ref.PartRef(t, i) =>
        m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, th.parts(i).copy(attrs = put(th.parts(i).attrs, name, value)))))

  private def setLook(m: SGraph, ref: Ref, key: String, value: Option[String]): SGraph =
    ref match
      case Ref.Diagram       => m.copy(look = put(m.look, key, value))
      case Ref.ThingRef(id)  => m.updateThing(id)(t => t.copy(look = put(t.look, key, value)))
      case Ref.LinkRef(k)    => m.updateLink(k)(l => l.copy(look = put(l.look, key, value)))
      case Ref.GroupRef(id)  => m.updateGroup(id)(g => g.copy(look = put(g.look, key, value)))
      case Ref.PartRef(t, i) =>
        m.updateThing(t)(th => th.copy(parts = th.parts.updated(i, th.parts(i).copy(look = put(th.parts(i).look, key, value)))))
