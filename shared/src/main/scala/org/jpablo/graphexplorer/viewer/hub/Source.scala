package org.jpablo.graphexplorer.viewer.hub

/** The key of an element of level S, for the statements of a source. */
enum Key derives CanEqual:
  case ThingKey(id: String)
  case LinkKey(key: String)
  case GroupKey(id: String)
  case DiagramKey(attr: String)

/** What a statement is in its source. */
enum Role derives CanEqual:
  /** A statement that states elements: a class, a member, a relation, a note, a direction. */
  case Element

  /** The first line of the block of a group, for example `namespace N {`. */
  case BlockOpen(group: String)

  /** The last line of the block of a group, for example `}`. */
  case BlockClose(group: String)

  /** The line that names the language, for example `classDiagram` or `@startuml`. */
  case Header

  /** A comment. The splice keeps it. */
  case Comment

  /** A statement outside the core subset. The splice keeps it, and the hub cannot edit it. */
  case Opaque(reason: String)

/** One statement of a source.
  *
  * @param start    the first line, from 0
  * @param end      the last line
  * @param owns     the elements whose values the statement holds. The end of a relation does not own its thing.
  * @param mentions the things that the statement names. A thing exists in a source when a statement names it.
  * @param block    the group of the innermost block that holds the statement
  * @param form     the text form of the statement, for a new print of it, for example `orientation -> left`
  * @param partial  what the parser does not read in the statement. A new print of the statement drops it.
  */
final case class Stmt(
    start:    Int,
    end:      Int,
    role:     Role,
    owns:     Set[Key] = Set.empty,
    mentions: Set[String] = Set.empty,
    block:    Option[String] = None,
    form:     Map[String, String] = Map.empty,
    partial:  Vector[String] = Vector.empty
) derives CanEqual:
  def lines: Range = start to end

/** A source in a line language, read: its lines, its statements and its model of level S.
  *
  * @param readOnly the reason why the hub must not write the source, for example a PlantUML preprocessor line
  */
final case class Source(lines: Vector[String], stmts: Vector[Stmt], model: SGraph, readOnly: Option[String] = None):

  /** The statements outside the core subset, with their reasons. */
  def opaque: Vector[(Stmt, String)] = stmts.collect { case s @ Stmt(_, _, Role.Opaque(r), _, _, _, _, _) => s -> r }

  /** The statements that the parser reads only in part. */
  def partial: Vector[Stmt] = stmts.filter(_.partial.nonEmpty)

  def text: String = lines.mkString("\n")

/** The printer of one line language, as the statement splice needs it (M.7, writer 2). */
trait StatementPrinter:

  /** The unit of `key`: the key of the statement that prints the element. A note and its anchors are one unit. */
  def unitOf(key: Key, m: SGraph): Key

  /** The keys that the statement of `unit` states. */
  def keysOf(unit: Key, m: SGraph): Set[Key]

  /** The lines of the statement of `unit`, or empty when the language prints no statement for it.
    *
    * @param old the statement that the new statement replaces, for its text form
    */
  def printUnit(unit: Key, m: SGraph, indent: String, old: Option[Stmt]): Vector[String]

  /** The group of the block that holds the statement of `unit`, or None for the top of the diagram. */
  def placement(unit: Key, m: SGraph): Option[String]

  /** The unit that states the existence of `thing`: for a class, its declaration. */
  def declarationOf(thing: String, m: SGraph): Key = Key.ThingKey(thing)

  /** True when `thing` needs a statement that owns it, and a statement that only names it is not enough. Example: in
    * PlantUML the declaration of a class puts it in its package.
    */
  def needsDeclaration(thing: String, m: SGraph): Boolean = false

  /** The group of the block that holds the block of `group`: its parent, or None in a language with no nested blocks.
    */
  def blockParent(group: String, m: SGraph): Option[String] = m.groups.get(group).flatMap(_.parent)

  /** The first line of a new block of `group`. */
  def openBlock(group: String, m: SGraph, indent: String): String

  /** The last line of a block. */
  def closeBlock(indent: String): String

  /** One level of indent. */
  def indentUnit: String

  /** The indent of a statement at the top of the diagram, when the source has none. */
  def rootIndent: String

  /** The line before which a new statement at the top of the diagram goes. */
  def rootEnd(src: Source): Int

  /** For a unit with a fixed place, for example the title in the front matter: the line before which the new lines
    * go, and the lines. None: the unit goes at the end of its block.
    */
  def fixedPlace(unit: Key, lines: Vector[String], src: Source): Option[(Int, Vector[String])] = None

/** The statement splice (M.7, writer 2): it prints only the statements of the elements that changed, and keeps each
  * other line byte for byte (laws L2 and L3).
  */
object Splice:

  private def units(p: StatementPrinter, m: SGraph): Vector[Key] =
    (m.attrs.keys.map(Key.DiagramKey(_)) ++ m.groups.keys.map(Key.GroupKey(_)) ++
      m.things.keys.map(Key.ThingKey(_)) ++ m.links.keys.map(Key.LinkKey(_))).toVector.map(p.unitOf(_, m)).distinct

  private def exists(m: SGraph, k: Key): Boolean = k match
    case Key.ThingKey(id)    => m.things.contains(id)
    case Key.LinkKey(key)    => m.links.contains(key)
    case Key.GroupKey(id)    => m.groups.contains(id)
    case Key.DiagramKey(a)   => m.attrs.contains(a)

  /** The text of `src` with the model `after`. */
  def write(src: Source, after: SGraph, p: StatementPrinter): String =
    val before = src.model
    def sig(m: SGraph, u: Key) =
      Option.when(exists(m, u))((p.printUnit(u, m, "", None), p.placement(u, m), groupParent(m, u)))
    val all = (units(p, after) ++ units(p, before)).distinct
    var dirty = all.filter(u => sig(before, u) != sig(after, u)).toSet

    // The statements to remove: each statement that owns a key of a dirty unit, and each statement that names a thing
    // that is gone. The other keys of these statements get dirty too.
    var removed = Set.empty[Stmt]
    var changed = true
    while changed do
      val keys = dirty.flatMap(u => p.keysOf(u, before) ++ p.keysOf(u, after) + u)
      val more = src.stmts.filter: s =>
        s.role == Role.Element && (s.owns.exists(keys) || s.mentions.exists(id => !after.things.contains(id)))
      .toSet -- removed
      removed ++= more
      val newDirty = more.flatMap(_.owns).map(k => p.unitOf(k, if exists(after, k) then after else before)) -- dirty
      dirty ++= newDirty
      changed = more.nonEmpty || newDirty.nonEmpty

    // A thing that no kept statement names gets its declaration, and so does a thing that needs one and has none.
    val kept      = src.stmts.filterNot(removed)
    val mentioned = kept.flatMap(_.mentions).toSet
    val declared  = kept.flatMap(_.owns).collect { case Key.ThingKey(id) => id }.toSet
    val emitted   = dirty.filter(u => exists(after, u) && p.printUnit(u, after, "", None).nonEmpty)
    val covered   = emitted.flatMap(u => p.keysOf(u, after)).flatMap:
      case Key.ThingKey(id) => Set(id)
      case Key.LinkKey(k)   => after.links.get(k).toSet.flatMap(l => Set(l.from, l.to))
      case _                => Set.empty
    val owned     = emitted.flatMap(u => p.keysOf(u, after)).collect { case Key.ThingKey(id) => id }
    val bare      = after.things.keys.filter: id =>
      !(mentioned(id) || covered(id)) || (p.needsDeclaration(id, after) && !declared(id) && !owned(id))
    .map(p.declarationOf(_, after))
    dirty ++= bare

    // Groups: a dirty group that the model still has gets a new first line. A gone group loses its block, and so
    // does a group that the language cannot print, for example a Mermaid namespace with no class.
    val openOf  = src.stmts.collect { case s @ Stmt(_, _, Role.BlockOpen(g), _, _, _, _, _) => g -> s }.toMap
    val closeOf = src.stmts.collect { case s @ Stmt(_, _, Role.BlockClose(g), _, _, _, _, _) => g -> s }.toMap
    val goneGroups = dirty.collect:
      case Key.GroupKey(g) if !after.groups.contains(g) || p.printUnit(Key.GroupKey(g), after, "", None).isEmpty => g

    val order: Vector[Key] = units(p, after).filter(dirty)
    def firstOwner(u: Key): Option[Stmt] =
      val keys = p.keysOf(u, before) ++ p.keysOf(u, after) + u
      removed.filter(_.owns.exists(keys)).toVector.sortBy(_.start).headOption
    def indentOf(s: Stmt) = src.lines(s.start).takeWhile(_.isWhitespace)

    val replaceAt = scala.collection.mutable.Map.empty[Int, Vector[String]].withDefaultValue(Vector.empty)
    val appendTo  = scala.collection.mutable.LinkedHashMap.empty[Option[String], Vector[Key]]
    val fixed     = scala.collection.mutable.Map.empty[Int, Vector[String]].withDefaultValue(Vector.empty)
    val newOpen   = scala.collection.mutable.Map.empty[Int, String]
    for u <- order do
      u match
        case Key.GroupKey(g) if goneGroups(g) => ()
        case Key.GroupKey(g) if openOf.contains(g) =>
          val s = openOf(g)
          newOpen(s.start) = p.openBlock(g, after, indentOf(s))
        case Key.GroupKey(g) =>
          val parent = p.blockParent(g, after)
          appendTo(parent) = appendTo.getOrElse(parent, Vector.empty) :+ u
        case _ =>
          val place = p.placement(u, after)
          firstOwner(u).filter(_.block == place) match
            case Some(s) => replaceAt(s.start) = replaceAt(s.start) ++ p.printUnit(u, after, indentOf(s), Some(s))
            case None    =>
              p.fixedPlace(u, p.printUnit(u, after, p.rootIndent, None), src) match
                case Some((line, ls)) => fixed(line) = fixed(line) ++ ls
                case None             => appendTo(place) = appendTo.getOrElse(place, Vector.empty) :+ u

    // The lines of the new units at the end of a block, and of new blocks.
    def blockLines(group: Option[String], indent: String): Vector[String] =
      appendTo.getOrElse(group, Vector.empty).flatMap:
        case Key.GroupKey(g) =>
          Vector(p.openBlock(g, after, indent)) ++ blockLines(Some(g), indent + p.indentUnit) :+ p.closeBlock(indent)
        case u => p.printUnit(u, after, indent, None)

    val rootIndent = kept.find(s => s.role == Role.Element && s.block.isEmpty).map(indentOf).getOrElse(p.rootIndent)
    val atEnd = scala.collection.mutable.Map.empty[Int, Vector[String]].withDefaultValue(Vector.empty)
    for (g, close) <- closeOf if !goneGroups(g) && appendTo.contains(Some(g)) do
      val indent = indentOf(openOf.getOrElse(g, close)) + p.indentUnit
      atEnd(close.start) = blockLines(Some(g), indent)
    // A block of a group with no block in the source goes in the block of its parent, or at the top.
    val rootEnd = p.rootEnd(src)
    atEnd(rootEnd) = atEnd(rootEnd) ++ blockLines(None, rootIndent)

    val removedLines = removed.flatMap(_.lines) ++
      goneGroups.flatMap(g => openOf.get(g).map(_.start) ++ closeOf.get(g).map(_.start))
    val out = Vector.newBuilder[String]
    for i <- src.lines.indices do
      out ++= fixed(i)
      out ++= atEnd(i)
      out ++= replaceAt(i)
      if newOpen.contains(i) then out += newOpen(i)
      else if !removedLines(i) then out += src.lines(i)
    out ++= fixed(src.lines.size)
    out ++= atEnd(src.lines.size)
    out.result().mkString("\n")

  private def groupParent(m: SGraph, u: Key): Option[String] = u match
    case Key.GroupKey(g) => m.groups.get(g).flatMap(_.parent)
    case _               => None
