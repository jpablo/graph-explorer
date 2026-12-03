package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.Value

import java.nio.charset.StandardCharsets.UTF_8

/** The element that an overlay value is for. A link has the key `a->b#n`, and a part has the key of
  * [[SGraph.partKey]]: an overlay value stays on its element when the order of the statements changes.
  */
enum Target derives CanEqual:
  case OnDiagram
  case OnThing(id: String)
  case OnLink(key: String)
  case OnGroup(id: String)
  case OnPart(thing: String, key: String)

/** What an overlay value sets on its element. */
enum Slot derives CanEqual:
  case Attr(name: String, value: Value)
  case Look(key: String, value: String)

  /** The parent of a group. */
  case Parent(group: String)

  /** The group of a thing. */
  case InGroup(group: String)

final case class OverlayValue(target: Target, slot: Slot) derives CanEqual

/** The overlay of a foreign file (M.11): the values that the language of the file cannot say.
  *
  * @param hash the hash of the foreign file at the last write of the overlay
  */
final case class Overlay(notation: String, language: String, hash: String, values: Vector[OverlayValue])
    derives CanEqual

object Overlay:

  /** The FNV-1a hash (64 bits) of the UTF-8 bytes of `text`. */
  def hash(text: String): String =
    var h = 0xcbf29ce484222325L
    for b <- text.getBytes(UTF_8) do
      h ^= (b & 0xff).toLong
      h *= 0x100000001b3L
    f"fnv1a64:$h%016x"

  /** The value that the loss `l` drops from `m`, as an overlay value on the element of `stripped` that the trace
    * gives (see [[Loss.traced]]). None: the loss is residual, the overlay does not hold it.
    */
  def valueOf(m: SGraph, stripped: SGraph, trace: Loss.Trace, l: Loss): Option[OverlayValue] =
    def target(ref: Ref): Option[Target] = ref match
      case Ref.Diagram       => Some(Target.OnDiagram)
      case Ref.ThingRef(id)  => trace.things.get(id).map(Target.OnThing(_))
      case Ref.LinkRef(key)  => trace.links.get(key).map(Target.OnLink(_))
      case Ref.GroupRef(id)  => Option.when(trace.groups(id))(Target.OnGroup(id))
      case Ref.PartRef(t, i) =>
        for
          nt <- trace.things.get(t)
          ni <- trace.parts.get((t, i))
          th <- stripped.things.get(nt)
        yield Target.OnPart(nt, SGraph.partKey(th, ni))
    l match
      case Loss.Attr(ref, name, _) =>
        for t <- target(ref); v <- attrsOf(m, ref).flatMap(_.get(name)) yield OverlayValue(t, Slot.Attr(name, v))
      case Loss.Look(ref, key, _) =>
        for t <- target(ref); v <- lookOf(m, ref).flatMap(_.get(key)) yield OverlayValue(t, Slot.Look(key, v))
      case Loss.Parent(group, _) =>
        for
          t <- target(Ref.GroupRef(group))
          p <- m.groups.get(group).flatMap(_.parent) if trace.groups(p)
        yield OverlayValue(t, Slot.Parent(p))
      case Loss.ThingGroup(thing, _) =>
        for
          t <- target(Ref.ThingRef(thing))
          g <- m.things.get(thing).flatMap(_.group) if trace.groups(g)
        yield OverlayValue(t, Slot.InGroup(g))
      case _ => None

  private def attrsOf(m: SGraph, ref: Ref): Option[SAttrs] = ref match
    case Ref.Diagram       => Some(m.attrs)
    case Ref.ThingRef(id)  => m.things.get(id).map(_.attrs)
    case Ref.LinkRef(key)  => m.links.get(key).map(_.attrs)
    case Ref.GroupRef(id)  => m.groups.get(id).map(_.attrs)
    case Ref.PartRef(t, i) => m.things.get(t).flatMap(_.parts.lift(i)).map(_.attrs)

  private def lookOf(m: SGraph, ref: Ref): Option[LookAttrs] = ref match
    case Ref.Diagram       => Some(m.look)
    case Ref.ThingRef(id)  => m.things.get(id).map(_.look)
    case Ref.LinkRef(key)  => m.links.get(key).map(_.look)
    case Ref.GroupRef(id)  => m.groups.get(id).map(_.look)
    case Ref.PartRef(t, i) => m.things.get(t).flatMap(_.parts.lift(i)).map(_.look)

  /** The result of [[apply]]. `orphans`: the values with no element. `overridden`: the values that the foreign file
    * also holds; the foreign file wins, and the next write of the overlay drops them.
    */
  final case class Applied(model: SGraph, orphans: Vector[OverlayValue], overridden: Vector[OverlayValue])

  /** `m` with the overlay values. */
  def apply(m0: SGraph, values: Vector[OverlayValue]): Applied =
    var m          = m0
    val orphans    = Vector.newBuilder[OverlayValue]
    val overridden = Vector.newBuilder[OverlayValue]
    def ref(t: Target): Option[Ref] = t match
      case Target.OnDiagram     => Some(Ref.Diagram)
      case Target.OnThing(id)   => Option.when(m.things.contains(id))(Ref.ThingRef(id))
      case Target.OnLink(key)   => Option.when(m.links.contains(key))(Ref.LinkRef(key))
      case Target.OnGroup(id)   => Option.when(m.groups.contains(id))(Ref.GroupRef(id))
      case Target.OnPart(t, k)  =>
        m.things.get(t).flatMap(th => th.parts.indices.find(i => SGraph.partKey(th, i) == k)).map(Ref.PartRef(t, _))
    for v <- values do
      (ref(v.target), v.slot) match
        case (None, _) => orphans += v
        case (Some(r), Slot.Attr(name, value)) =>
          if attrsOf(m, r).exists(_.contains(name)) then overridden += v
          else m = Edit.applyTo(m, Edit.SetAttr(r, name, Some(value)))
        case (Some(r), Slot.Look(key, value)) =>
          if lookOf(m, r).exists(_.contains(key)) then overridden += v
          else m = Edit.applyTo(m, Edit.SetLook(r, key, Some(value)))
        case (Some(Ref.GroupRef(g)), Slot.Parent(p)) =>
          if !m.groups.contains(p) then orphans += v
          else if m.groups(g).parent.isDefined then overridden += v
          else m = m.updateGroup(g)(_.copy(parent = Some(p)))
        case (Some(Ref.ThingRef(t)), Slot.InGroup(g)) =>
          if !m.groups.contains(g) then orphans += v
          else if m.things(t).group.isDefined then overridden += v
          else m = Edit.applyTo(m, Edit.MoveThing(t, Some(g)))
        case _ => orphans += v
    Applied(m, orphans.result(), overridden.result())

  // ------------------------------------------------------------------ JSON

  def write(o: Overlay): String =
    val json = NativeFormat.header("overlay", o.notation)
    json("language") = o.language
    json("hash") = o.hash
    json("values") = ujson.Arr.from(o.values.map(valueJson))
    ujson.write(json, indent = 2) + "\n"

  private def valueJson(v: OverlayValue): ujson.Value =
    val o = ujson.Obj()
    v.target match
      case Target.OnDiagram    => ()
      case Target.OnThing(id)  => o("thing") = id
      case Target.OnLink(key)  => o("link") = key
      case Target.OnGroup(id)  => o("group") = id
      case Target.OnPart(t, k) => o("thing") = t; o("part") = k
    v.slot match
      case Slot.Attr(name, value) => o("attr") = name; o("value") = NativeFormat.valueJson(value)
      case Slot.Look(key, value)  => o("look") = key; o("value") = value
      case Slot.Parent(g)         => o("parent") = g
      case Slot.InGroup(g)        => o("inGroup") = g
    o

  /** The overlay of the file `text`, or each problem of the file. */
  def read(text: String): Either[Vector[String], Overlay] =
    for
      json <- NativeFormat.parseJson(text)
      n    <- NativeFormat.checkHeader(json, "overlay", Set("language", "hash", "values"))
      o    <- readBody(json, n.id)
    yield o

  private def readBody(json: ujson.Obj, notation: String): Either[Vector[String], Overlay] =
    val r      = NativeFormat.Reader()
    val top    = json.value.toMap
    val keys   = Set("thing", "link", "group", "part", "attr", "look", "value", "parent", "inGroup")
    val values = r.arr(top, "values", "the file").zipWithIndex.flatMap: (v, i) =>
      val w = s"value $i"
      val f = r.obj(v, w, keys)
      def s(k: String) = r.optStr(f, k, w)
      val target = (s("thing"), s("link"), s("group"), s("part")) match
        case (None, None, None, None)       => Some(Target.OnDiagram)
        case (Some(t), None, None, None)    => Some(Target.OnThing(t))
        case (None, Some(k), None, None)    => Some(Target.OnLink(k))
        case (None, None, Some(g), None)    => Some(Target.OnGroup(g))
        case (Some(t), None, None, Some(p)) => Some(Target.OnPart(t, p))
        case _ => r.problem(s"$w: the element is not a thing, a link, a group, a part or the diagram"); None
      val slot = (s("attr"), s("look"), s("parent"), s("inGroup")) match
        case (Some(a), None, None, None) => f.get("value").flatMap(r.value(_, w)).map(Slot.Attr(a, _))
        case (None, Some(k), None, None) => s("value").map(Slot.Look(k, _))
        case (None, None, Some(p), None) => Some(Slot.Parent(p))
        case (None, None, None, Some(g)) => Some(Slot.InGroup(g))
        case _ => r.problem(s"$w: the value is not one attribute, one look, one parent or one group"); None
      for t <- target; sl <- slot yield OverlayValue(t, sl)
    val o = Overlay(notation, r.str(top, "language", "the file"), r.str(top, "hash", "the file"), values)
    val problems = r.result
    if problems.nonEmpty then Left(problems) else Right(o)

/** A foreign file and its overlay, read and written with the rules of M.11. */
object Foreign:

  /** A foreign file after a read with its overlay.
    *
    * @param changedOutside the hash of the file is not the hash in the overlay: another tool changed the file
    */
  final case class Loaded(
      source:         Source,
      model:          SGraph,
      orphans:        Vector[OverlayValue],
      overridden:     Vector[OverlayValue],
      changedOutside: Boolean
  )

  /** The text of a foreign file and of its overlay after a write.
    *
    * @param overlay  None when the language holds the full model and no orphan value stays
    * @param residual what neither the file nor the overlay holds
    */
  final case class Saved(text: String, overlay: Option[String], residual: Vector[Loss])

  /** The model of the foreign file `text` and of its overlay. */
  def load(lang: LineLanguage, text: String, overlay: Option[String]): Either[Vector[String], Loaded] =
    for
      src <- lang.parse(text).left.map(Vector(_))
      o   <- overlay.fold(Right(None))(Overlay.read(_).map(Some(_)))
      _   <- o.filter(_.language != lang.id).map(x => s"the overlay is for `${x.language}`, not `${lang.id}`").toLeft(())
               .left.map(Vector(_))
    yield
      val applied = Overlay.apply(src.model, o.fold(Vector.empty)(_.values))
      Loaded(src, applied.model, applied.orphans, applied.overridden, o.exists(_.hash != Overlay.hash(text)))

  /** The text of the foreign file for `m`, and its overlay. With a source, the text is a splice of the source; else it
    * is a new print. The orphan values stay in the overlay until the person attaches or deletes them.
    *
    * A read-only source keeps its text: the save refuses a model that changes the text, and gives the reason. A value
    * that only the overlay holds, for example a Graphviz look, does not change the text.
    */
  def save(
      lang:    LineLanguage,
      src:     Option[Source],
      m:       SGraph,
      orphans: Vector[OverlayValue] = Vector.empty
  ): Either[String, Saved] =
    val text = src.fold(lang.print(m))(lang.write(_, m))
    src.flatMap(s => s.readOnly.filter(_ => text != s.text)) match
      case Some(reason) => Left(s"the file is read-only ($reason), and the change needs a new text")
      case None         => Right(saveText(lang, text, m, orphans))

  private def saveText(lang: LineLanguage, text: String, m: SGraph, orphans: Vector[OverlayValue]): Saved =
    val losses   = lang.losses(m)
    val (stripped, trace) = Loss.traced(m, losses)
    val values   = losses.flatMap(l => Overlay.valueOf(m, stripped, trace, l).map(l -> _))
    // A value with no place in the model of the text is residual.
    val applied  = Overlay.apply(stripped, values.map(_._2))
    val lost     = (applied.orphans ++ applied.overridden).toSet
    val kept     = values.filterNot((_, v) => lost(v))
    val residual = losses.filterNot(l => kept.exists(_._1 == l))
    val all      = kept.map(_._2) ++ orphans
    val overlay  =
      Option.when(all.nonEmpty)(Overlay.write(Overlay(m.notation, lang.id, Overlay.hash(text), all)))
    Saved(text, overlay, residual)
