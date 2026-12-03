package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.notation.{Notation, Value}

import scala.collection.immutable.VectorMap
import scala.util.Try

/** The native JSON format of a diagram of level S (M.11). The format has two forms with one schema and one version:
  * `native` holds the full model, and `overlay` holds the complement of one foreign file (see [[Overlay]]).
  *
  * A read checks the shape of the file and the schema of the notation, and gives each problem. A field that the
  * format does not have is a problem: a program can check each file.
  */
object NativeFormat:
  val Format  = "gx"
  val Version = 1

  // ------------------------------------------------------------------ write

  def write(m: SGraph): String = ujson.write(toJson(m), indent = 2) + "\n"

  def toJson(m: SGraph): ujson.Obj =
    val o = header("native", m.notation)
    putMap(o, "attrs", attrsJson(m.attrs))
    putMap(o, "look", lookJson(m.look))
    putArr(o, "groups", m.groups.values.map(groupJson))
    putArr(o, "things", m.things.values.map(thingJson))
    putArr(o, "links", m.links.values.map(linkJson))
    o

  private[hub] def header(form: String, notation: String): ujson.Obj =
    ujson.Obj("format" -> Format, "form" -> form, "version" -> Version, "notation" -> notation)

  private[hub] def valueJson(v: Value): ujson.Value = v match
    case Value.Text(s) => ujson.Str(s)
    case Value.Flag(b) => ujson.Bool(b)

  private def attrsJson(a: SAttrs): ujson.Obj   = ujson.Obj.from(a.map((k, v) => k -> valueJson(v)))
  private def lookJson(a: LookAttrs): ujson.Obj = ujson.Obj.from(a.map((k, v) => k -> ujson.Str(v)))

  private def putMap(o: ujson.Obj, key: String, v: ujson.Obj): Unit = if v.value.nonEmpty then o(key) = v
  private def putArr(o: ujson.Obj, key: String, vs: Iterable[ujson.Value]): Unit =
    if vs.nonEmpty then o(key) = ujson.Arr.from(vs)

  private def groupJson(g: Group): ujson.Value =
    val o = ujson.Obj("id" -> g.id, "kind" -> g.kind)
    putMap(o, "attrs", attrsJson(g.attrs))
    g.parent.foreach(p => o("parent") = p)
    putMap(o, "look", lookJson(g.look))
    o

  private def partJson(p: Part): ujson.Value =
    val o = ujson.Obj("kind" -> p.kind)
    putMap(o, "attrs", attrsJson(p.attrs))
    putMap(o, "look", lookJson(p.look))
    o

  private def thingJson(t: Thing): ujson.Value =
    val o = ujson.Obj("id" -> t.id, "kind" -> t.kind)
    putMap(o, "attrs", attrsJson(t.attrs))
    putArr(o, "parts", t.parts.map(partJson))
    t.group.foreach(g => o("group") = g)
    putMap(o, "look", lookJson(t.look))
    o

  private def linkJson(l: Link): ujson.Value =
    val o = ujson.Obj("kind" -> l.kind, "from" -> l.from, "to" -> l.to)
    putMap(o, "attrs", attrsJson(l.attrs))
    putMap(o, "look", lookJson(l.look))
    o

  // ------------------------------------------------------------------ read

  /** The model of the native file `text`, or each problem of the file. */
  def read(text: String): Either[Vector[String], SGraph] =
    for
      json  <- parseJson(text)
      n     <- checkHeader(json, "native", Set("attrs", "look", "groups", "things", "links"))
      model <- readModel(json, n.id)
      _     <- Schema.check(n, model) match
        case Vector() => Right(())
        case ps       => Left(ps.map(p => s"${p.ref}: ${p.message}"))
    yield model

  private[hub] def parseJson(text: String): Either[Vector[String], ujson.Obj] =
    Try(ujson.read(text)).toEither.left.map(e => Vector(s"the file is not JSON: ${e.getMessage}")).flatMap:
      case o: ujson.Obj => Right(o)
      case _            => Left(Vector("the file is not a JSON object"))

  /** The notation of a file of the form `form`, after a check of its header and of its fields. */
  private[hub] def checkHeader(o: ujson.Obj, form: String, body: Set[String]): Either[Vector[String], Notation] =
    val p = Vector.newBuilder[String]
    def field(k: String) = o.value.get(k)
    if !field("format").contains(ujson.Str(Format)) then p += s"the field `format` is not `$Format`"
    if !field("form").contains(ujson.Str(form)) then p += s"the field `form` is not `$form`"
    field("version") match
      case Some(ujson.Num(v)) if v == Version => ()
      case Some(ujson.Num(v))                 => p += s"the version ${v.toInt} is not the version $Version of this program"
      case _                                  => p += "the field `version` is not a number"
    for k <- o.value.keys if !Set("format", "form", "version", "notation")(k) && !body(k) do
      p += s"the format has no field `$k`"
    val notation = field("notation") match
      case Some(ujson.Str(id)) =>
        val n = Notation.all.find(_.id == id)
        if n.isEmpty then p += s"the notation `$id` is not known"
        n
      case _ => p += "the field `notation` is not a text"; None
    val problems = p.result()
    if problems.nonEmpty then Left(problems) else Right(notation.get)

  /** A reader of JSON values that collects its problems. */
  private[hub] final class Reader:
    private val problems = Vector.newBuilder[String]
    def problem(s: String): Unit = problems += s
    def result: Vector[String]   = problems.result()

    def obj(v: ujson.Value, where: String, allowed: Set[String]): Map[String, ujson.Value] = v match
      case o: ujson.Obj =>
        for k <- o.value.keys if !allowed(k) do problem(s"$where: the format has no field `$k`")
        o.value.toMap
      case _ => problem(s"$where: not a JSON object"); Map.empty

    def str(o: Map[String, ujson.Value], k: String, where: String): String = o.get(k) match
      case Some(ujson.Str(s)) => s
      case _                  => problem(s"$where: the field `$k` is not a text"); ""

    def optStr(o: Map[String, ujson.Value], k: String, where: String): Option[String] = o.get(k) match
      case None               => None
      case Some(ujson.Str(s)) => Some(s)
      case _                  => problem(s"$where: the field `$k` is not a text"); None

    def value(v: ujson.Value, where: String): Option[Value] = v match
      case ujson.Str(s)  => Some(Value.Text(s))
      case ujson.Bool(b) => Some(Value.Flag(b))
      case _             => problem(s"$where: a value is not a text or a flag"); None

    def attrs(o: Map[String, ujson.Value], where: String): SAttrs = o.get("attrs") match
      case None                => VectorMap.empty
      case Some(a: ujson.Obj) => VectorMap.from(a.value.flatMap((k, v) => value(v, s"$where.attrs.$k").map(k -> _)))
      case _                   => problem(s"$where: `attrs` is not a JSON object"); VectorMap.empty

    def look(o: Map[String, ujson.Value], where: String): LookAttrs = o.get("look") match
      case None                => VectorMap.empty
      case Some(a: ujson.Obj) =>
        VectorMap.from(a.value.flatMap:
          case (k, ujson.Str(s)) => Some(k -> s)
          case (k, _)            => problem(s"$where.look.$k: not a text"); None)
      case _ => problem(s"$where: `look` is not a JSON object"); VectorMap.empty

    def arr(o: Map[String, ujson.Value], k: String, where: String): Vector[ujson.Value] = o.get(k) match
      case None                => Vector.empty
      case Some(a: ujson.Arr) => a.value.toVector
      case _                   => problem(s"$where: `$k` is not a JSON array"); Vector.empty

  private def readModel(o: ujson.Obj, notation: String): Either[Vector[String], SGraph] =
    val r      = Reader()
    val top    = o.value.toMap
    val groups = r.arr(top, "groups", "the file").zipWithIndex.map: (g, i) =>
      val w = s"group $i"
      val f = r.obj(g, w, Set("id", "kind", "attrs", "parent", "look"))
      Group(r.str(f, "id", w), r.str(f, "kind", w), r.attrs(f, w), r.optStr(f, "parent", w), r.look(f, w))
    val things = r.arr(top, "things", "the file").zipWithIndex.map: (t, i) =>
      val w     = s"thing $i"
      val f     = r.obj(t, w, Set("id", "kind", "attrs", "parts", "group", "look"))
      val parts = r.arr(f, "parts", w).zipWithIndex.map: (p, j) =>
        val pw = s"$w, part $j"
        val pf = r.obj(p, pw, Set("kind", "attrs", "look"))
        Part(r.str(pf, "kind", pw), r.attrs(pf, pw), r.look(pf, pw))
      Thing(r.str(f, "id", w), r.str(f, "kind", w), r.attrs(f, w), parts, r.optStr(f, "group", w), r.look(f, w))
    val links = r.arr(top, "links", "the file").zipWithIndex.map: (l, i) =>
      val w = s"link $i"
      val f = r.obj(l, w, Set("kind", "from", "to", "attrs", "look"))
      Link(r.str(f, "kind", w), r.str(f, "from", w), r.str(f, "to", w), r.attrs(f, w), r.look(f, w))
    for (id, n) <- things.groupBy(_.id) if n.size > 1 do r.problem(s"two things have the id `$id`")
    for (id, n) <- groups.groupBy(_.id) if n.size > 1 do r.problem(s"two groups have the id `$id`")
    val m = SGraph(
      notation,
      r.attrs(top, "the file"),
      r.look(top, "the file"),
      VectorMap.from(groups.map(g => g.id -> g)),
      VectorMap.from(things.map(t => t.id -> t))
    ).withLinks(links)
    val problems = r.result
    if problems.nonEmpty then Left(problems) else Right(m)
