package org.jpablo.graphexplorer.gxcore.model

import scala.collection.immutable.VectorMap
import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal

import upickle.core.BufferedValue

/** One point of a layout, in Graphviz points (1/72 inch).
  *
  * The frame is the frame of Graphviz: the y axis goes up. A node position is
  * the center of the node.
  */
final case class LayoutPoint(x: Double, y: Double) derives CanEqual:

  /** The point with two decimals. A position from a render has many digits,
    * and two decimals are much less than one screen pixel.
    */
  def rounded: LayoutPoint = LayoutPoint(LayoutPoint.round2(x), LayoutPoint.round2(y))

  /** The point with each value in the range of a layout: from `-DiagramLayout.MaxCoordinate` to
    * `DiagramLayout.MaxCoordinate`. A value that is not a number becomes 0.
    */
  def clamped: LayoutPoint =
    if math.abs(x) <= DiagramLayout.MaxCoordinate && math.abs(y) <= DiagramLayout.MaxCoordinate then this
    else LayoutPoint(LayoutPoint.clamp(x), LayoutPoint.clamp(y))

object LayoutPoint:
  /** The value with two decimals. A value with no decimals in a Double (above 1e13) stays: else `math.round` gives
    * `Long.MaxValue` for a very large value.
    */
  private def round2(v: Double): Double =
    if !(math.abs(v) < 1e13) then v else math.round(v * 100).toDouble / 100

  private def clamp(v: Double): Double =
    if v.isNaN then 0.0 else v.max(-DiagramLayout.MaxCoordinate).min(DiagramLayout.MaxCoordinate)

/** The stored position of one node: the center of the node.
  *
  * `other` holds each key of the node that this build does not know, with its
  * JSON text. A write gives it back.
  */
final case class NodePlace(x: Double, y: Double, other: Vector[(String, String)] = Vector.empty) derives CanEqual:
  def point: LayoutPoint = LayoutPoint(x, y)

/** The bend points of one arrow, from its start to its end (part 4 of the
  * feature). The key of an arrow is `FreeLayout.arrowKeys`.
  */
final case class ArrowBends(points: Vector[LayoutPoint], other: Vector[(String, String)] = Vector.empty)
    derives CanEqual

/** The hand positions of the nodes of one diagram (ADR 0004).
  *
  * The layout is not in the source of the diagram. A diagram with a file keeps
  * it in a side file next to the file (`<file name>.layout.json`). A diagram of
  * the browser library keeps the text of that file in its entry.
  *
  * A node with a stored position stays there. A node with no stored position
  * gets an automatic place. A layout with no position changes nothing.
  *
  * The keys of `nodes` are node ids. The layout keeps an id that the graph does
  * not have: an edit of the source can bring the node back, for example an
  * undo of a rename. The render ignores such an id ([[restrictedTo]]).
  *
  * The manual mode is a stored fact ([[isManual]]). Manual (Freeze) sets it,
  * also on an empty diagram, and Arrange ([[arranged]]) removes it. The file
  * keeps it in the key `"manual"`.
  *
  * @param manual the stored flag of the manual mode. A stored position also
  *   gives the manual mode (see [[isManual]]).
  */
final case class DiagramLayout(
    nodes:  Map[String, NodePlace] = Map.empty,
    arrows: Map[String, ArrowBends] = Map.empty,
    other:  Vector[(String, String)] = Vector.empty,
    manual: Boolean = false
) derives CanEqual:

  /** True when at least one node has a stored position. */
  def hasPositions: Boolean = nodes.nonEmpty

  /** True when the diagram is in the manual mode: the free layout draws it, a drag moves a node, and a new node goes
    * to the point of the person.
    *
    * The flag [[manual]] gives the mode. A stored position also gives it, because a layout file of an older build has
    * positions and no flag. Only the manual mode stores a position, so a position with no flag is a manual layout.
    */
  def isManual: Boolean = manual || hasPositions

  /** The layout in the manual mode, with the same positions. */
  def asManual: DiagramLayout = if manual then this else copy(manual = true)

  def point(id: String): Option[LayoutPoint] = nodes.get(id).map(_.point)

  /** Set the position of each node of `points`. Each other node keeps its position. A value beyond the range of a
    * layout stops at the edge of the range ([[DiagramLayout.MaxCoordinate]]).
    */
  def placed(points: Map[String, LayoutPoint]): DiagramLayout =
    copy(nodes = points.foldLeft(nodes):
      case (done, (id, point)) =>
        val p = point.clamped
        done.updated(id, done.get(id).fold(NodePlace(p.x, p.y))(_.copy(x = p.x, y = p.y))))

  /** Move each stored node of `ids` by `dx` and `dy`. A node with no stored position does not move. The bends of
    * each arrow of `arrows` (by its key) move by the same amount: the caller gives the arrows with both ends in `ids`.
    * Each moved point has two decimals, so the file gets no noise of the arithmetic (`0.30000000000000004`), and it
    * stays in the range of a layout.
    */
  def movedBy(ids: Set[String], dx: Double, dy: Double, arrows: Set[String] = Set.empty): DiagramLayout =
    def move(x: Double, y: Double): LayoutPoint = LayoutPoint(x + dx, y + dy).clamped.rounded
    copy(
      nodes = nodes.map: (id, place) =>
        if ids.contains(id) then
          val p = move(place.x, place.y)
          id -> place.copy(x = p.x, y = p.y)
        else id -> place,
      arrows = this.arrows.map: (key, bends) =>
        if arrows.contains(key) then key -> bends.copy(points = bends.points.map(p => move(p.x, p.y)))
        else key -> bends
    )

  /** The bend points of the arrow with the key `key`, from its start to its end. No entry gives no point. */
  def bends(key: String): Vector[LayoutPoint] = arrows.get(key).fold(Vector.empty)(_.points)

  /** Set the bend points of the arrow with the key `key`. No point removes the entry, but an entry with keys that this
    * build does not know stays, with no point. A value beyond the range of a layout stops at the edge of the range.
    */
  def withBends(key: String, bends: Vector[LayoutPoint]): DiagramLayout =
    val points = bends.map(_.clamped)
    arrows.get(key) match
      case Some(entry) if points.isEmpty && entry.other.nonEmpty => copy(arrows = arrows.updated(key, entry.copy(points = Vector.empty)))
      case _ if points.isEmpty                                 => copy(arrows = arrows - key)
      case Some(entry)                                         => copy(arrows = arrows.updated(key, entry.copy(points = points)))
      case None                                                => copy(arrows = arrows.updated(key, ArrowBends(points)))

  /** Remove the bend points of each arrow of `keys`. Graphviz then routes these arrows again. */
  def withoutBends(keys: Set[String]): DiagramLayout =
    keys.foldLeft(this)((done, key) => done.withBends(key, Vector.empty))

  /** The layout with no position and no bend point. The mode and the keys that this build does not know stay. */
  def withoutPositions: DiagramLayout = copy(nodes = Map.empty, arrows = Map.empty)

  /** Arrange: the automatic layout, with no position and no bend point. The keys that this build does not know stay. */
  def arranged: DiagramLayout = copy(nodes = Map.empty, arrows = Map.empty, manual = false)

  /** The positions of the nodes of `ids` only. The render uses this, so that it ignores an id that the graph does
    * not have. The mode does not change: a manual layout with only ids that the graph does not have stays manual.
    */
  def restrictedTo(ids: Set[String]): DiagramLayout =
    if nodes.keysIterator.forall(ids.contains) then this
    else copy(nodes = nodes.filter((id, _) => ids.contains(id)), manual = isManual)

object DiagramLayout:

  /** The version of the layout file that this build reads and writes. */
  val Version = 1

  /** The end of the name of a layout file: `arch.dot` has `arch.dot.layout.json`. An older build wrote
    * `arch.layout.json`, and that name has the same end.
    */
  val Suffix = ".layout.json"

  val empty: DiagramLayout = DiagramLayout()

  /** The largest value of a coordinate, in points: about 3.5 km. A drawing of Graphviz is much smaller. A reader
    * refuses a larger value, and a place or a move stops at it. Thus a rounding to two decimals does not overflow, and
    * a `pos` for Graphviz has no number with hundreds of digits.
    */
  val MaxCoordinate = 1e7

  /** True for the path of a layout file. Such a file is not a diagram. */
  def isLayoutPath(path: String): Boolean = path.toLowerCase.endsWith(Suffix)

  // ------------------------------------------------------------ the file

  private final case class BadLayout(message: String) extends Exception(message)

  /** Read the text of a layout file.
    *
    * The reader refuses a version that is newer than [[Version]], because a
    * write of this build could then remove content. A file with no version is
    * version 1.
    *
    * A file with no `"manual"` key has the flag off. A file of an older build
    * with positions is still manual, because a position gives the manual mode
    * ([[DiagramLayout.isManual]]).
    */
  def parse(text: String): Either[String, DiagramLayout] =
    try
      val root = objectOf(JsonText.parse(text), "the layout file")
      val version = root.get("version") match
        case None => Version
        case Some(value) =>
          JsonText.toValue(value) match
            case ujson.Num(n) => n.toInt
            case _            => throw BadLayout(s"the version is not a number: ${JsonText.render(value)}")
      if version > Version then
        throw BadLayout(s"the layout file has version $version, and this build reads version $Version. Use a newer Graph Explorer.")
      val nodes = root.get("nodes").fold(Map.empty[String, NodePlace]): value =>
        objectOf(value, "the nodes").map((id, place) => id -> parseNode(id, place)).toMap
      val arrows = root.get("arrows").fold(Map.empty[String, ArrowBends]): value =>
        objectOf(value, "the arrows").map((key, bends) => key -> parseArrow(key, bends)).toMap
      val manual = root.get("manual") match
        case None => false
        case Some(value) =>
          JsonText.toValue(value) match
            case ujson.Bool(b) => b
            case _             => throw BadLayout(s"manual is not true or false: ${JsonText.render(value)}")
      Right(DiagramLayout(nodes, arrows, unknown(root, Set("version", "manual", "nodes", "arrows")), manual))
    catch
      case BadLayout(message) => Left(message)
      case NonFatal(e)        => Left(s"the layout file is not valid JSON: ${e.getMessage}")

  private def objectOf(value: BufferedValue, what: String): VectorMap[String, BufferedValue] =
    value match
      case obj: BufferedValue.Obj => JsonText.fields(obj)
      case other                  => throw BadLayout(s"$what is not a JSON object: ${JsonText.render(other)}")

  // A write gives each number as a Double. ujson writes a Double that is not
  // finite as a text, and the reader refuses a text. Thus the reader also
  // refuses such a number here, as the board file does. The reader also
  // refuses a number out of the range of a layout (`MaxCoordinate`), and the
  // file stays as it is.
  private val MaxRange = "10000000"
  private def number(obj: VectorMap[String, BufferedValue], key: String, where: String): Double =
    obj.get(key) match
      case None => throw BadLayout(s"$where has no $key")
      case Some(value) =>
        JsonText.toValue(value) match
          case ujson.Num(n) if n.isFinite && math.abs(n) <= MaxCoordinate => n
          case ujson.Num(n) if n.isFinite =>
            throw BadLayout(s"the $key of $where is out of the range of a layout (-$MaxRange to $MaxRange): ${JsonText.render(value)}")
          case _ => throw BadLayout(s"the $key of $where is not a finite number: ${JsonText.render(value)}")

  private def parseNode(id: String, value: BufferedValue): NodePlace =
    val where = s"the node \"$id\""
    val obj   = objectOf(value, where)
    NodePlace(number(obj, "x", where), number(obj, "y", where), unknown(obj, Set("x", "y")))

  private def parseArrow(key: String, value: BufferedValue): ArrowBends =
    val where = s"the arrow \"$key\""
    val obj   = objectOf(value, where)
    val points = obj.get("points") match
      case None                             => Vector.empty
      case Some(BufferedValue.Arr(items, _)) =>
        items.toVector.map: item =>
          val p = objectOf(item, s"a point of $where")
          LayoutPoint(number(p, "x", s"a point of $where"), number(p, "y", s"a point of $where"))
      case Some(other) => throw BadLayout(s"the points of $where are not a list: ${JsonText.render(other)}")
    ArrowBends(points, unknown(obj, Set("points")))

  /** Each key that is not in `known`, with its JSON text. */
  private def unknown(obj: VectorMap[String, BufferedValue], known: Set[String]): Vector[(String, String)] =
    obj.iterator.collect { case (key, value) if !known.contains(key) => key -> JsonText.render(value) }.toVector

  /** The text of a layout file. One layout always gives the same bytes: the
    * nodes and the arrows are in the order of their keys, and each key that
    * this build does not know comes after the known keys, in the order of the
    * read.
    *
    * The key `"manual": true` comes after the version when the flag is on. A
    * layout with the flag off has no such key, as a file of an older build.
    */
  def render(layout: DiagramLayout): String =
    def num(v: Double): BufferedValue = JsonText.of(ujson.Num(v))
    def pointValue(p: LayoutPoint): BufferedValue = JsonText.obj(Vector("x" -> num(p.x), "y" -> num(p.y)), Vector.empty)
    val nodes = JsonText.obj(
      layout.nodes.toVector.sortBy(_._1).map((id, place) =>
        id -> JsonText.obj(Vector("x" -> num(place.x), "y" -> num(place.y)), place.other)),
      Vector.empty
    )
    val known = Vector("version" -> num(Version.toDouble)) ++
      Option.when(layout.manual)("manual" -> JsonText.of(ujson.True)) ++
      Vector("nodes" -> nodes) ++
      Option.when(layout.arrows.nonEmpty)(
        "arrows" -> JsonText.obj(
          layout.arrows.toVector.sortBy(_._1).map((key, bends) =>
            key -> JsonText.obj(
              Vector("points" -> BufferedValue.Arr(ArrayBuffer.from(bends.points.map(pointValue)), -1)),
              bends.other
            )),
          Vector.empty
        )
      )
    JsonText.render(JsonText.obj(known, layout.other), indent = 2) + "\n"
