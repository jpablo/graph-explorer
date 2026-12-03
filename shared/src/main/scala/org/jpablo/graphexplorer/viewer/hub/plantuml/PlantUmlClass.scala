package org.jpablo.graphexplorer.viewer.hub.plantuml

import org.jpablo.graphexplorer.viewer.hub.*
import org.jpablo.graphexplorer.viewer.notation.{UmlMember, Value}

import scala.collection.immutable.VectorMap
import scala.collection.mutable

/** PlantUML class diagrams: a reader with the line range of each statement, a printer of the whole file and of one
  * statement, and the loss report of the printer (law L7).
  *
  * The core subset: classes (`class`, `abstract class`, `interface`, `enum`) with members, generics, stereotypes and
  * labels; the relations with their multiplicities and labels; packages and namespaces; notes; the title and the
  * direction. Each other statement is opaque: the splice keeps it, and the hub does not edit it. A file with a
  * preprocessor line (`!include`, `!define`, ...) is read-only.
  *
  * No PlantUML program was at hand for the spike: these rules come from the PlantUML documentation, and no oracle
  * checks them.
  */
object PlantUmlClass extends LineLanguage:

  val id = "plantuml"

  // ------------------------------------------------------------------ syntax

  /** A name: in quotes, or words with dots between them. */
  private val Name          = """(?:"[^"\n]+"|\w(?:[\w.]*\w)?)"""
  private def rx(s: String) = s.replace("NAME", Name).r
  private val Generic       = """(<(?!<)[^{}]*?>)?"""
  private val Keyword       =
    """(abstract\s+class|abstract|class|interface|enum|entity|annotation|protocol|struct|exception|metaclass|dataclass|record)"""
  private val CoreKeywords  = Set("class", "abstract class", "abstract", "interface", "enum")
  private val StartLine     = """^@startuml\b.*$""".r
  private val EndLine       = """^@enduml\b.*$""".r
  private val DirectionLine = """^(left to right|top to bottom)\s+direction\s*$""".r
  private val TitleLine     = """^title\s+(\S.*)$""".r
  private val TitleBlock    = """^title\s*$""".r
  private val ClassLine     = rx(
    s"""^$Keyword\\s+(NAME)$Generic(?:\\s+as\\s+(NAME)$Generic)?((?:\\s*<<[^>]*>>)*)\\s*(#\\S+)?\\s*((?:extends|implements)\\s+[^{]*?)?\\s*(\\{\\s*\\}?)?\\s*$$"""
  )
  private val MemberLine    = rx("""^(NAME)\s*:\s*(.*)$""")
  private val LeftMark      = """(<\||\^|\*|(?<![\w.])o|<|\+|#|(?<![\w.])x|\})?"""
  private val RightMark     = """(\|>|\^|\*|o(?![\w.])|>|\+|#|x(?![\w.])|\{)?"""
  private val LineChars     = """((?:-+|\.+)(?:(?:up|down|left|right|u|d|l|r|\[[^\]]*\])(?:-+|\.+))?)"""
  private val RelationLine  = rx(
    s"""^(NAME)\\s*(?:"([^"]*)")?\\s*$LeftMark$LineChars$RightMark\\s*(?:"([^"]*)")?\\s*(NAME)\\s*(?::(.*))?$$"""
  )
  private val NoteOfLine     = rx("""^note\s+(top|bottom|left|right)\s+of\s+(NAME)\s*:(.*)$""")
  private val NoteOfBlock    = rx("""^note\s+(top|bottom|left|right)\s+of\s+(NAME)\s*$""")
  private val NoteAsLine     = """^note\s+"([^"]*)"\s+as\s+(\w+)\s*$""".r
  private val NoteAsBlock    = """^note\s+as\s+(\w+)\s*$""".r
  private val NoteOther      = """^note\b.*$""".r
  private val NoteEnd        = """^end\s?note\s*$""".r
  private val GroupLine      =
    rx("""^(package|namespace)\s+(NAME)(?:\s+as\s+(NAME))?((?:\s*<<[^>]*>>)*)\s*(#\S+)?\s*\{\s*(\})?\s*$""")
  private val TogetherLine   = """^together\s*\{\s*$""".r
  private val SkinparamBlock = """^skinparam\b.*\{\s*$""".r
  private val OpaqueWord     =
    """^(skinparam|hide|show|set|scale|remove|restore|allowmixing|allow_mixing|caption|mainframe|newpage)(?:\s.*)?$""".r
  private val Legend         = """^legend\b.*$""".r
  private val HeaderFooter   = """^(header|footer)(?:\s.*)?$""".r
  private val Separator      = """^(--|\.\.|==|__).*$""".r
  private val Stereotype     = """<<([^>]*)>>""".r

  private def unquote(name: String): String =
    if name.length >= 2 && name.startsWith("\"") && name.endsWith("\"") then name.substring(1, name.length - 1) else name

  private def opt(s: String | Null): Option[String] = Option(s).map(_.toString)

  private def stereotypesOf(s: String | Null): Vector[String] =
    Stereotype.findAllMatchIn(opt(s).getOrElse("")).map(_.group(1).trim).toVector

  private enum Ast derives CanEqual:
    case Header
    case Comment
    case Title(value: String)
    case Direction(dir: String)
    case ClassDecl(
        id:          String,
        kind:        String,
        display:     Option[String],
        generic:     Option[String],
        stereotypes: Vector[String],
        body:        Vector[String],
        partial:     Vector[String]
    )
    case Member(id: String, text: String)
    case Relation(
        l:     String,
        lc:    Option[String],
        lm:    Option[String],
        line:  String,
        rm:    Option[String],
        rc:    Option[String],
        r:     String,
        label: Option[String]
    )
    case Note(text: String, id: Option[String], target: Option[String], position: Option[String])
    case GroupOpen(id: String, kind: String, stereotypes: Vector[String], partial: Vector[String])
    case GroupClose(id: String)
    case Opaque(reason: String)

  private final case class Raw(start: Int, end: Int, block: Option[String], ast: Ast)

  /** A block of the source: a group, or an opaque block such as `together`. */
  private enum Block derives CanEqual:
    case OfGroup(id: String)
    case Other

  // ------------------------------------------------------------------ reader

  def parse(text: String): Either[String, Source] =
    scan(text).map((lines, raws, readOnly) => build(lines, raws, readOnly))

  private def scan(text: String): Either[String, (Vector[String], Vector[Raw], Option[String])] =
    val lines    = text.split("\n", -1).toVector
    val n        = lines.size
    val out      = Vector.newBuilder[Raw]
    val stack    = mutable.Stack.empty[Block]
    var started  = false
    var ended    = false
    var readOnly = Option.empty[String]
    var error    = Option.empty[String]
    var i        = 0
    def group = stack.collectFirst { case Block.OfGroup(g) => g }
    def add(start: Int, end: Int, ast: Ast) = out += Raw(start, end, group, ast)
    /** The first line after `i` that `end` accepts. */
    def until(end: String => Boolean): Option[Int] = (i + 1 until n).find(j => end(lines(j).trim))
    /** An opaque block from `i` to the first line that `end` accepts, or the line `i` alone. */
    def opaqueBlock(reason: String)(end: String => Boolean): Unit =
      until(end) match
        case Some(j) => add(i, j, Ast.Opaque(reason)); i = j
        case None    => add(i, i, Ast.Opaque(reason))
    /** The line of the `}` that closes the `{` at the end of the line `i`. */
    def closing: Option[Int] =
      var depth = 1
      (i + 1 until n).find: j =>
        val t = lines(j).trim
        depth += t.count(_ == '{') - t.count(_ == '}')
        depth <= 0
    while i < n && error.isEmpty do
      val t = lines(i).trim
      if t.isEmpty then ()
      else if t.startsWith("/'") then
        val close = if t.drop(2).contains("'/") then Some(i) else until(_.contains("'/"))
        close match
          case Some(j) => add(i, j, Ast.Comment); i = j
          case None    => error = Some(s"the block comment at line ${i + 1} has no end")
      else if t.startsWith("'") then add(i, i, Ast.Comment)
      else if t.startsWith("!") then
        if readOnly.isEmpty then readOnly = Some(s"a preprocessor line at line ${i + 1}: `$t`")
        add(i, i, Ast.Opaque("a preprocessor line"))
      else if !started then
        t match
          case StartLine() => started = true; add(i, i, Ast.Header)
          case _           => add(i, i, Ast.Opaque("a line before `@startuml`"))
      else if ended then add(i, i, Ast.Opaque("a line after `@enduml`: the hub reads the first diagram of a file"))
      else
        t match
          case EndLine()        => ended = true; add(i, i, Ast.Header)
          case DirectionLine(d) => add(i, i, Ast.Direction(if d == "left to right" then "LR" else "TB"))
          case TitleBlock()     => opaqueBlock("a title of more than one line")(_ == "end title")
          case TitleLine(v)     => add(i, i, Ast.Title(v.trim))
          case GroupLine(_, _, _, _, _, close) if close != null =>
            add(i, i, Ast.Opaque("an empty package on one line"))
          case GroupLine(kw, name, alias, stereos, color, _) =>
            val gid     = unquote(Option(alias).getOrElse(name))
            val partial = Vector(
              opt(alias).map(_ => "a package label: the hub does not read it"),
              opt(color).map(_ => "a color: the hub does not read it"),
              Option.when(kw == "namespace")("PlantUML qualifies the names in a namespace: the hub does not")
            ).flatten
            add(i, i, Ast.GroupOpen(gid, kw, stereotypesOf(stereos), partial))
            stack.push(Block.OfGroup(gid))
          case ClassLine(kw, name, gen, alias, aliasGen, stereos, color, ext, brace) =>
            val (cid, display) = Option(alias) match
              case None                                                    => (unquote(name), None)
              case Some(a) if a.startsWith("\"") && !name.startsWith("\"") => (name, Some(unquote(a)))
              case Some(a)                                                 => (unquote(a), Some(unquote(name)))
            val keyword = kw.replaceAll("""\s+""", " ")
            val kind = keyword match
              case "abstract class" | "abstract" => "abstract"
              case "interface"                   => "interface"
              case "enum"                        => "enum"
              case _                             => "class"
            val partial = Vector(
              Option.unless(CoreKeywords(keyword))(s"the keyword `$kw`: a new print writes `class`"),
              opt(color).map(_ => "a color: the hub does not read it"),
              opt(ext).map(_ => "an `extends` or `implements` clause: the hub does not read it"),
              Option.when(cid.contains("."))("a name with dots: PlantUML can read the dots as packages"),
              Option.when(gen != null && aliasGen != null)("two generic types: the class keeps the first")
            ).flatten
            val generic = opt(gen).orElse(opt(aliasGen)).map(g => g.substring(1, g.length - 1))
            if Option(brace).exists(_.trim == "{") then
              until(_ == "}") match
                case None    => error = Some(s"the body of the class `$cid` at line ${i + 1} has no `}`")
                case Some(j) =>
                  val body = (i + 1 until j).map(k => lines(k).trim).filter(_.nonEmpty).toVector
                  add(i, j, Ast.ClassDecl(cid, kind, display, generic, stereotypesOf(stereos), body, partial))
                  i = j
            else add(i, i, Ast.ClassDecl(cid, kind, display, generic, stereotypesOf(stereos), Vector.empty, partial))
          case TogetherLine() =>
            add(i, i, Ast.Opaque("a `together` block"))
            stack.push(Block.Other)
          case "}" if stack.nonEmpty =>
            stack.pop() match
              case Block.OfGroup(g) => out += Raw(i, i, group, Ast.GroupClose(g))
              case Block.Other      => add(i, i, Ast.Opaque("the end of a `together` block"))
          case SkinparamBlock() =>
            closing match
              case Some(j) => add(i, j, Ast.Opaque("a `skinparam` block")); i = j
              case None    => error = Some(s"the `skinparam` block at line ${i + 1} has no end")
          case NoteOfLine(pos, target, note) => add(i, i, Ast.Note(note.trim, None, Some(unquote(target)), Some(pos)))
          case NoteOfBlock(pos, target)      =>
            until(NoteEnd.matches) match
              case Some(j) =>
                add(i, j, Ast.Note(noteBody(lines, i + 1, j), None, Some(unquote(target)), Some(pos)))
                i = j
              case None => error = Some(s"the note at line ${i + 1} has no `end note`")
          case NoteAsLine(note, nid) => add(i, i, Ast.Note(note, Some(nid), None, None))
          case NoteAsBlock(nid)      =>
            until(NoteEnd.matches) match
              case Some(j) => add(i, j, Ast.Note(noteBody(lines, i + 1, j), Some(nid), None, None)); i = j
              case None    => error = Some(s"the note at line ${i + 1} has no `end note`")
          case NoteOther() =>
            if t.contains(":") then add(i, i, Ast.Opaque("a note outside the core subset"))
            else opaqueBlock("a note outside the core subset")(NoteEnd.matches)
          case Legend()        => opaqueBlock("a `legend` block")(l => l == "endlegend" || l == "end legend")
          case HeaderFooter(w) =>
            if t == w then opaqueBlock(s"a `$w` block")(l => l == s"end$w" || l == s"end $w")
            else add(i, i, Ast.Opaque(s"a `$w` statement"))
          case OpaqueWord(w) => add(i, i, Ast.Opaque(s"a `$w` statement"))
          case RelationLine(l, lc, lm, line, rm, rc, r, label) =>
            add(i, i, Ast.Relation(unquote(l), opt(lc), opt(lm), line, opt(rm), opt(rc), unquote(r), opt(label).map(_.trim)))
          case MemberLine(name, m) => add(i, i, Ast.Member(unquote(name), m.trim))
          case _ if t.endsWith("{") =>
            closing match
              case Some(j) => add(i, j, Ast.Opaque("a block outside the core subset")); i = j
              case None    => add(i, i, Ast.Opaque("a statement outside the core subset"))
          case _ => add(i, i, Ast.Opaque("a statement outside the core subset"))
      i += 1
    if error.isEmpty && !started then error = Some("not a PlantUML diagram: no `@startuml`")
    if error.isEmpty && stack.nonEmpty then error = Some("a block has no `}`")
    error.toLeft((lines, out.result(), readOnly))

  private def noteBody(lines: Vector[String], from: Int, until: Int): String =
    (from until until).map(lines(_).trim).mkString("\n")

  /** The member of the text `m`, with the rules of PlantUML: the modifiers `{static}`, `{classifier}`, `{abstract}`,
    * `{field}` and `{method}` go first, then the visibility character. A member with `(` is a method.
    */
  def parseMember(m: String): Part =
    val mods       = """(?i)\{(static|classifier|abstract|field|method)\}\s*""".r
    val found      = mods.findAllMatchIn(m).map(_.group(1).toLowerCase).toSet
    val clean      = mods.replaceAllIn(m, "").trim
    val classifier =
      if found("static") || found("classifier") then Some("static")
      else if found("abstract") then Some("abstract")
      else None
    val vis      = clean.headOption.filter(c => "+-#~".contains(c)).map(_.toString).getOrElse("")
    val rest     = clean.drop(vis.length).trim
    val method   = found("method") || (!found("field") && rest.contains("("))
    val MethodRx = """^(.*?)\((.*)\)\s*(.*)$""".r
    if method then
      rest match
        case MethodRx(name, params, after) =>
          val p   = ClassText.part("method", vis, classifier, "name" -> name.trim, "params" -> params.trim)
          val ret = UmlMember.returnTypeOf(after)
          if ret.isEmpty then p else p.copy(attrs = p.attrs.updated("returnType", Value.Text(ret)))
        case _ => ClassText.part("method", vis, classifier, "name" -> rest, "params" -> "")
    else ClassText.part("attribute", vis, classifier, "text" -> rest)

  private val markers: Map[String, String] = Map(
    "<|" -> "inheritance",
    "|>" -> "inheritance",
    "^"  -> "inheritance",
    "*"  -> "composition",
    "o"  -> "aggregation",
    "<"  -> "arrow",
    ">"  -> "arrow"
  )

  private def build(lines: Vector[String], raws: Vector[Raw], readOnly: Option[String]): Source =
    val b             = ClassBuilder()
    val explicitNotes = raws.collect { case Raw(_, _, _, Ast.Note(_, Some(nid), _, _)) => nid }.toSet
    val groupIds      = raws.collect { case Raw(_, _, _, Ast.GroupOpen(gid, _, _, _)) => gid }.toSet
    val declaredIn    = raws
      .collect { case r @ Raw(_, _, _, Ast.ClassDecl(cid, _, _, _, _, _, _)) => cid -> r.block }
      .groupMapReduce(_._1)(_._2)((a, _) => a)
    def isGroupEnd(id: String) = groupIds(id) && !declaredIn.contains(id)
    def classesOf(r: Raw): Seq[String] = r.ast match
      case Ast.ClassDecl(cid, _, _, _, _, _, _)  => Seq(cid)
      case Ast.Member(cid, _)                    => Seq(cid)
      case Ast.Relation(l, _, _, _, _, _, rr, _) => Seq(l, rr).filterNot(id => explicitNotes(id) || isGroupEnd(id))
      case _                                     => Seq.empty
    val classIds = raws.flatMap(classesOf).toSet
    // An unnamed note gets the id `note<k>`, where k is the place of the note among all the notes of the file. Thus a
    // note that a new print gives an id keeps the id that the reader gave it, and the other notes keep their ids.
    val noteIds =
      val used = mutable.Set.from(classIds ++ explicitNotes)
      raws
        .collect { case r @ Raw(_, _, _, _: Ast.Note) => r }
        .zipWithIndex
        .collect:
          case (r @ Raw(_, _, _, Ast.Note(_, None, _, _)), k) =>
            val nid = Iterator.iterate(s"note$k")(_ + "_").find(!used(_)).get
            used += nid
            r.start -> nid
        .toMap
    def member(cid: String, text: String): Option[String] =
      if Separator.matches(text) then Some("a separator line: a new print drops it")
      else if text.startsWith("'") then Some("a comment in the class body: a new print drops it")
      else
        b.update(cid)(t => t.copy(parts = t.parts :+ parseMember(text)))
        None
    def mentionPartial(r: Raw, ids: Seq[String]): Vector[String] =
      ids
        .filter(id => r.block.isDefined && !declaredIn.contains(id) && !explicitNotes(id))
        .map(id => s"`$id` has no declaration, and a statement in a package names it: PlantUML puts it in the package")
        .toVector
    val stmts = raws.map: r =>
      def stmt(
          role:     Role,
          owns:     Set[Key] = Set.empty,
          mentions: Set[String] = Set.empty,
          form:     Map[String, String] = Map.empty,
          partial:  Vector[String] = Vector.empty
      ) = Stmt(r.start, r.end, role, owns, mentions, r.block, form, partial)
      r.ast match
        case Ast.Header         => stmt(Role.Header)
        case Ast.Comment        => stmt(Role.Comment)
        case Ast.Opaque(reason) => stmt(Role.Opaque(reason))
        case Ast.Title(v)       =>
          b.attrs = b.attrs.removed("title") ++ ClassText.text("title", v)
          stmt(Role.Element, Set(Key.DiagramKey("title")))
        case Ast.Direction(d) =>
          b.attrs = b.attrs.updated("direction", Value.Text(d))
          stmt(Role.Element, Set(Key.DiagramKey("direction")))
        case Ast.ClassDecl(cid, kind, display, generic, stereotypes, body, partial) =>
          b.update(cid): t =>
            t.copy(
              kind = if kind == "class" then t.kind else kind,
              attrs = t.attrs ++ display.flatMap(ClassText.text("displayName", _)) ++
                generic.flatMap(ClassText.text("generic", _)) ++
                stereotypes.headOption.flatMap(ClassText.text("stereotype", _)),
              group = declaredIn.getOrElse(cid, None)
            )
          val more = stereotypes.drop(1).map(s => s"a second stereotype `<<$s>>`: the class keeps one stereotype")
          stmt(Role.Element, Set(Key.ThingKey(cid)), Set(cid), partial = partial ++ more ++ body.flatMap(member(cid, _)))
        case Ast.Member(cid, text) =>
          stmt(Role.Element, Set(Key.ThingKey(cid)), Set(cid), partial = member(cid, text).toVector)
        case Ast.Relation(l, _, _, _, _, _, rr, _) if isGroupEnd(l) || isGroupEnd(rr) =>
          stmt(Role.Opaque("a relation of a package: the hub does not read it"))
        case Ast.Relation(l, lc, lm, line, rm, rc, rr, label) if explicitNotes(l) || explicitNotes(rr) =>
          val (note, target) = if explicitNotes(l) then (l, rr) else (rr, l)
          if !explicitNotes(target) then b.ensure(target)
          val key  = b.addLink(Link("anchor", note, target))
          val more = Vector(
            Option.when(lm.isDefined || rm.isDefined)("a marker on the line of a note: a new print drops it"),
            Option.when(label.exists(_.nonEmpty) || lc.isDefined || rc.isDefined)(
              "a label on the line of a note: the hub does not read it"
            )
          ).flatten
          stmt(Role.Element, Set(Key.LinkKey(key)), Set(note, target), Map("line" -> line),
            more ++ mentionPartial(r, Seq(target)))
        case Ast.Relation(l, lc, lm, line, rm, rc, rr, label) =>
          b.ensure(l)
          b.ensure(rr)
          val lmK    = lm.flatMap(markers.get)
          val rmK    = rm.flatMap(markers.get)
          val other  = Seq(lm, rm).flatten.filterNot(markers.contains)
          val dashed = line.replaceAll("""\[[^\]]*\]""", "").contains(".")
          val hint   = Option.when(line.contains("["))("a style or a hint in `[...]`: the hub keeps it, and does not read it")
          val (from, to, head, tail, fc, tc, orientation) =
            if rmK.isDefined then (l, rr, rmK, lmK, lc, rc, "right")
            else if lmK.isDefined then (rr, l, lmK, None, rc, lc, "left")
            else (l, rr, None, None, lc, rc, "right")
          if other.nonEmpty then
            stmt(Role.Element, mentions = Set(l, rr),
              partial = Vector(s"the marker `${other.mkString}`: the hub does not read the relation"))
          else
            ClassText.relationKind(head, dashed) match
              case None =>
                stmt(Role.Element, mentions = Set(l, rr), partial = Vector("a dashed composition or aggregation"))
              case Some(kind) =>
                val attrs = VectorMap.from(
                  label.flatMap(ClassText.text("label", _)) ++
                    fc.flatMap(ClassText.text("fromMultiplicity", _)) ++
                    tc.flatMap(ClassText.text("toMultiplicity", _)) ++
                    tail.map("tailMarker" -> Value.Text(_))
                )
                val key = b.addLink(Link(kind, from, to, attrs))
                stmt(Role.Element, Set(Key.LinkKey(key)), Set(l, rr), Map("orientation" -> orientation, "line" -> line),
                  partial = hint.toVector ++ mentionPartial(r, Seq(l, rr)))
        case Ast.Note(text, nid, target, position) =>
          val noteId = nid.getOrElse(noteIds(r.start))
          b.put(Thing(noteId, "note", VectorMap.from(ClassText.text("text", text)), group = r.block))
          val known   = target.filter(classIds)
          val anchor  = known.map(t => b.addLink(Link("anchor", noteId, t)))
          val partial = target.filterNot(classIds).map(t => s"a note of `$t`, which is not a class of the diagram").toVector
          stmt(Role.Element, Set(Key.ThingKey(noteId)) ++ anchor.map(Key.LinkKey(_)), Set(noteId) ++ known,
            form = position.map("position" -> _).toMap, partial = partial)
        case Ast.GroupOpen(gid, kind, stereotypes, partial) =>
          val keep = if kind == "package" then 1 else 0
          b.addGroup(
            Group(gid, kind, VectorMap.from(stereotypes.take(keep).flatMap(ClassText.text("stereotype", _))), parent = r.block)
          )
          val more = stereotypes.drop(keep).map(s => s"the stereotype `<<$s>>` of a group: the hub does not read it")
          stmt(Role.BlockOpen(gid), Set(Key.GroupKey(gid)), partial = partial ++ more)
        case Ast.GroupClose(gid) => stmt(Role.BlockClose(gid))
    Source(lines, stmts, b.result, readOnly)

  // ------------------------------------------------------------------ printer

  private val Indent = "  "

  /** The PlantUML name of `id`: bare, or in quotes. */
  def name(id: String): String = if id.matches("""\w+""") then id else s""""$id""""

  private def printableId(id: String): Boolean  = id.nonEmpty && !id.exists("\"\n".contains(_))
  private def printableClass(t: Thing): Boolean = ClassText.isClass(t) && printableId(t.id)
  private def printableNote(t: Thing): Boolean  = t.kind == "note" && t.id.matches("""\w+""") && !noteBad(t)
  private def printableGroup(g: Group): Boolean = printableId(g.id)
  private def printableThing(t: Thing): Boolean = printableClass(t) || printableNote(t)

  /** The nearest group from `g` up that PlantUML prints: the group of an element in a print. */
  private def shownGroup(g: Option[String], m: SGraph): Option[String] =
    g.flatMap(m.groups.get).flatMap(gr => if printableGroup(gr) then Some(gr.id) else shownGroup(gr.parent, m))

  private def noteBad(t: Thing): Boolean = noteText(t).split("\n", -1).exists(l => NoteEnd.matches(l.trim))

  /** A text that a PlantUML line holds as it is: one line, with no space at its ends. */
  private def lineText(s: String)     = s.nonEmpty && !s.contains("\n") && s.trim == s
  private def quotedText(s: String)   = !s.exists("\"\n".contains(_))
  private def stereotypeOk(s: String) = lineText(s) && !s.contains(">")

  /** The PlantUML text of a member, or None when PlantUML cannot hold it. */
  def printMember(p: Part): Option[String] =
    def a(n: String) = ClassText.attrText(p.attrs, n)
    val sym   = a("visibility").map(UmlMember.symbolOf).getOrElse("")
    val mods  = a("classifier").map(c => s"{$c} ").getOrElse("")
    val core  = p.kind match
      case "method" =>
        s"$sym${a("name").getOrElse("")}(${a("params").getOrElse("")})" + a("returnType").map(" : " + _).getOrElse("")
      case _ => sym + a("text").getOrElse("")
    val field = if p.kind != "method" && core.contains("(") then "{field} " else ""
    val t     = core.trim
    val bad   = core.exists("{}\n".contains(_)) || t.isEmpty || Separator.matches(t) || t.startsWith("'") || t.startsWith("/'")
    Option.unless(bad)(mods + field + core)

  private def genericOk(g: String) = g.nonEmpty && g.matches("""[^<>{}\n]*(?:<[^<>{}\n]*>[^<>{}\n]*)*""")

  private def keyword(kind: String) = kind match
    case "abstract"  => "abstract class"
    case "interface" => "interface"
    case "enum"      => "enum"
    case _           => "class"

  private def classLines(t: Thing, indent: String): Vector[String] =
    val display = ClassText.attrText(t.attrs, "displayName").filter(printableId)
    val gen     = ClassText.attrText(t.attrs, "generic").filter(genericOk).map(g => s"<$g>").getOrElse("")
    val named   = display.fold(s"${name(t.id)}$gen")(d => s""""$d" as ${name(t.id)}$gen""")
    val stereo  = ClassText.attrText(t.attrs, "stereotype").filter(stereotypeOk).map(s => s" <<$s>>").getOrElse("")
    val head    = s"$indent${keyword(t.kind)} $named$stereo"
    val body    = t.parts.flatMap(printMember)
    if body.isEmpty then Vector(head)
    else Vector(head + " {") ++ body.map(indent + Indent + _) :+ s"$indent}"

  private def noteText(t: Thing): String = ClassText.attrText(t.attrs, "text").getOrElse("")

  /** The text that a read of the print of the note gives. */
  private def readText(text: String): String =
    if quotedText(text) then text else text.split("\n", -1).map(_.trim).mkString("\n")

  private def anchors(t: Thing, m: SGraph): Vector[Link] =
    m.linksFrom(t.id).map(_._2).filter(l => l.kind == "anchor" && m.things.get(l.to).exists(printableThing))

  private def noteLines(t: Thing, m: SGraph, indent: String, old: Option[Stmt]): Vector[String] =
    val text = noteText(t)
    val as   = anchors(t, m)
    old.flatMap(_.form.get("position")) match
      case Some(pos) if as.size == 1 && m.things.get(as.head.to).exists(printableClass) && lineText(text) =>
        Vector(s"${indent}note $pos of ${name(as.head.to)} : $text")
      case _ =>
        val decl =
          if quotedText(text) then Vector(s"""${indent}note "$text" as ${t.id}""")
          else Vector(s"${indent}note as ${t.id}") ++ text.split("\n", -1).map(indent + Indent + _) :+ s"${indent}end note"
        decl ++ as.map(l => s"$indent${t.id} .. ${name(l.to)}")

  private val leftForm  = Map("inheritance" -> "<|", "composition" -> "*", "aggregation" -> "o", "arrow" -> "<")
  private val rightForm = Map("inheritance" -> "|>", "composition" -> "*", "aggregation" -> "o", "arrow" -> ">")

  private def printableLink(l: Link, m: SGraph): Boolean =
    l.kind != "anchor" && Seq(l.from, l.to).forall(id => m.things.get(id).exists(printableClass))

  private def defaultOrientation(kind: String) =
    if Set("inheritance", "realization", "composition", "aggregation")(kind) then "left" else "right"

  private def relationLine(l: Link, indent: String, form: Map[String, String]): String =
    val (head, dashed)  = ClassText.markerOf(l.kind)
    val tail            = ClassText.attrText(l.attrs, "tailMarker").filter(_ => head.isDefined)
    val oldLine         = form.get("line").filter(x => x.replaceAll("""\[[^\]]*\]""", "").contains(".") == dashed)
    val line            = oldLine.getOrElse(if dashed then ".." else "--")
    val label           = ClassText.attrText(l.attrs, "label").filter(lineText).map(" : " + _).getOrElse("")
    def card(n: String) = ClassText.attrText(l.attrs, n).filter(quotedText).map(c => s" \"$c\"").getOrElse("")
    val orientation     = form.getOrElse("orientation", defaultOrientation(l.kind))
    if orientation == "left" && head.isDefined && tail.isEmpty then
      s"$indent${name(l.to)}${card("toMultiplicity")} ${leftForm(head.get)}$line${card("fromMultiplicity")} ${name(l.from)}$label"
    else
      val tailMark = tail.map(leftForm).getOrElse("")
      val headMark = head.map(rightForm).getOrElse("")
      s"$indent${name(l.from)}${card("fromMultiplicity")} $tailMark$line$headMark${card("toMultiplicity")} ${name(l.to)}$label"

  private def directionLine(d: String): Option[String] = d match
    case "LR" => Some("left to right direction")
    case "TB" => Some("top to bottom direction")
    case _    => None

  private def groupOpen(g: Group, indent: String): String =
    val stereo = ClassText
      .attrText(g.attrs, "stereotype")
      .filter(s => g.kind == "package" && stereotypeOk(s))
      .map(s => s" <<$s>>")
      .getOrElse("")
    val kw = if g.kind == "namespace" then "namespace" else "package"
    s"$indent$kw ${name(g.id)}$stereo {"

  /** The whole text of `m` in PlantUML. [[losses]] names what it cannot hold. */
  def print(m: SGraph): String =
    val out = Vector.newBuilder[String]
    out += "@startuml"
    for title <- ClassText.attrText(m.attrs, "title") if lineText(title) do out += s"title $title"
    for d <- ClassText.attrText(m.attrs, "direction"); line <- directionLine(d) do out += line
    def things(group: Option[String], indent: String): Unit =
      for g <- m.groups.values if printableGroup(g) && shownGroup(g.parent, m) == group do
        out += groupOpen(g, indent)
        things(Some(g.id), indent + Indent)
        out += s"$indent}"
      for t <- m.things.values if printableClass(t) && shownGroup(t.group, m) == group do out ++= classLines(t, indent)
      for t <- m.things.values if printableNote(t) && shownGroup(t.group, m) == group do
        out ++= noteLines(t, m, indent, None)
    things(None, "")
    for l <- m.links.values if printableLink(l, m) do out += relationLine(l, "", Map.empty)
    out += "@enduml"
    out.result().mkString("", "\n", "\n")

  // ------------------------------------------------------------------ splice

  val printer: StatementPrinter = new StatementPrinter:
    def unitOf(key: Key, m: SGraph): Key = key match
      case Key.LinkKey(k) => m.links.get(k).filter(_.kind == "anchor").fold(key)(l => Key.ThingKey(l.from))
      case _              => key

    def keysOf(unit: Key, m: SGraph): Set[Key] = unit match
      case Key.ThingKey(nid) if m.things.get(nid).exists(_.kind == "note") =>
        Set(unit) ++ m.linksFrom(nid).filter(_._2.kind == "anchor").map(p => Key.LinkKey(p._1))
      case _ => Set(unit)

    def printUnit(unit: Key, m: SGraph, indent: String, old: Option[Stmt]): Vector[String] = unit match
      case Key.ThingKey(tid) =>
        m.things.get(tid).toVector.flatMap: t =>
          if printableNote(t) then noteLines(t, m, indent, old)
          else if printableClass(t) then classLines(t, indent)
          else Vector.empty
      case Key.LinkKey(k) =>
        m.links.get(k).filter(printableLink(_, m)).toVector.map(relationLine(_, indent, old.fold(Map.empty)(_.form)))
      case Key.GroupKey(g) => m.groups.get(g).filter(printableGroup).toVector.map(groupOpen(_, indent))
      case Key.DiagramKey("direction") =>
        ClassText.attrText(m.attrs, "direction").flatMap(directionLine).toVector.map(indent + _)
      case Key.DiagramKey("title") =>
        ClassText.attrText(m.attrs, "title").filter(lineText).toVector.map(t => s"${indent}title $t")
      case Key.DiagramKey(_) => Vector.empty

    def placement(unit: Key, m: SGraph): Option[String] = unit match
      case Key.ThingKey(tid) => shownGroup(m.things.get(tid).flatMap(_.group), m)
      case _                 => None

    override def blockParent(group: String, m: SGraph): Option[String] =
      shownGroup(m.groups.get(group).flatMap(_.parent), m)

    /** A class in a package needs a declaration in the block of the package: else PlantUML, and the reader, put it at
      * the top.
      */
    override def needsDeclaration(thing: String, m: SGraph): Boolean =
      shownGroup(m.things.get(thing).flatMap(_.group), m).isDefined

    def openBlock(group: String, m: SGraph, indent: String): String = groupOpen(m.groups(group), indent)
    def closeBlock(indent: String): String                         = s"$indent}"
    def indentUnit: String                                         = Indent
    def rootIndent: String                                         = ""
    def rootEnd(src: Source): Int =
      val end = src.stmts.find(s => s.role == Role.Header && src.lines(s.start).trim.startsWith("@enduml"))
      end.fold(src.lines.lastIndexWhere(_.trim.nonEmpty) + 1)(_.start)

    override def fixedPlace(unit: Key, lines: Vector[String], src: Source): Option[(Int, Vector[String])] =
      unit match
        case Key.DiagramKey("title" | "direction") =>
          src.stmts
            .find(s => s.role == Role.Header && src.lines(s.start).trim.startsWith("@startuml"))
            .map(s => (s.end + 1, lines))
        case _ => None

  def write(src: Source, after: SGraph): String = Splice.write(src, after, printer)

  // ------------------------------------------------------------------ loss report

  def losses(m: SGraph): Vector[Loss] =
    val out = Vector.newBuilder[Loss]
    def looks(ref: Ref, look: LookAttrs) =
      for key <- look.keys do out += Loss.Look(ref, key, "PlantUML has no syntax for this look in the hub")
    looks(Ref.Diagram, m.look)
    for title <- ClassText.attrText(m.attrs, "title") if !lineText(title) do
      out += Loss.Attr(Ref.Diagram, "title", "a PlantUML title of one line has no line break and no space at its ends")
    for d <- ClassText.attrText(m.attrs, "direction") if directionLine(d).isEmpty do
      out += Loss.Attr(Ref.Diagram, "direction", "PlantUML has only `top to bottom` and `left to right`")
    for g <- m.groups.values do
      val ref = Ref.GroupRef(g.id)
      if !printableGroup(g) then out += Loss.Element(ref, "a PlantUML name has no `\"` and no line break")
      else
        for s <- ClassText.attrText(g.attrs, "stereotype") if g.kind == "package" && !stereotypeOk(s) do
          out += Loss.Attr(ref, "stereotype", "a PlantUML stereotype has no `>` and no space at its ends")
        for a <- g.attrs.keys if a != "stereotype" || g.kind != "package" do
          out += Loss.Attr(ref, a, "a PlantUML group has no such attribute")
        looks(ref, g.look)
    for t <- m.things.values do
      val ref = Ref.ThingRef(t.id)
      if ClassText.isClass(t) then
        if !printableId(t.id) then out += Loss.Element(ref, "a PlantUML name has no `\"` and no line break")
        else
          looks(ref, t.look)
          for d <- ClassText.attrText(t.attrs, "displayName") if !printableId(d) do
            out += Loss.Attr(ref, "displayName", "a PlantUML label has no `\"` and no line break")
          for g <- ClassText.attrText(t.attrs, "generic") if !genericOk(g) do
            out += Loss.Attr(ref, "generic", "a PlantUML generic type has `<` and `>` in pairs, one level deep")
          for s <- ClassText.attrText(t.attrs, "stereotype") if !stereotypeOk(s) do
            out += Loss.Attr(ref, "stereotype", "a PlantUML stereotype has no `>` and no space at its ends")
          for (p, i) <- t.parts.zipWithIndex do
            printMember(p) match
              case None       => out += Loss.Element(Ref.PartRef(t.id, i), "PlantUML cannot hold this member")
              case Some(text) =>
                val back = parseMember(text.trim)
                if back != p.copy(look = VectorMap.empty) then
                  out += Loss.PartChanged(t.id, i, back.copy(look = p.look), "PlantUML reads the text of the member in another way")
                looks(Ref.PartRef(t.id, i), p.look)
      else if !printableNote(t) then
        out += Loss.Element(ref, "a PlantUML note needs an id of word characters, and no `end note` line")
      else
        looks(ref, t.look)
        val text = noteText(t)
        if readText(text) != text then
          out += Loss.Changed(
            ref,
            "text",
            ClassText.text("text", readText(text)).map(_._2),
            "a PlantUML note of more than one line has no space at the ends of a line"
          )
    for (key, l) <- m.links do
      val ref  = Ref.LinkRef(key)
      val from = m.things.get(l.from)
      if l.kind == "anchor" then
        if from.exists(printableNote) && m.things.get(l.to).exists(printableThing) then
          looks(ref, l.look)
          for a <- l.attrs.keys do out += Loss.Attr(ref, a, "the line of a PlantUML note has no attributes")
        else if !from.exists(_.kind == "note") then out += Loss.Element(ref, "an anchor starts at a note")
        // Else the loss of an end drops the anchor.
      else if !printableLink(l, m) then out += Loss.Element(ref, "PlantUML has relations only between classes")
      else
        looks(ref, l.look)
        for v <- ClassText.attrText(l.attrs, "label") if !lineText(v) do
          out += Loss.Attr(ref, "label", "a PlantUML label has no line break and no space at its ends")
        for n <- Seq("fromMultiplicity", "toMultiplicity"); v <- ClassText.attrText(l.attrs, n) if !quotedText(v) do
          out += Loss.Attr(ref, n, "a PlantUML multiplicity has no `\"` and no line break")
        if l.attrs.contains("tailMarker") && ClassText.markerOf(l.kind)._1.isEmpty then
          out += Loss.Attr(ref, "tailMarker", "a relation has a marker at its tail only with a marker at its head")
    out.result()
