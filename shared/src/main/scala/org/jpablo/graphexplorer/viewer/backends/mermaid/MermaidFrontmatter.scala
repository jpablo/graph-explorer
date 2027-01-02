package org.jpablo.graphexplorer.viewer.backends.mermaid

import scala.annotation.tailrec

/** The YAML front matter at the top of a Mermaid source:
  *
  * {{{
  * ---
  * title: Deployment
  * config:
  *   theme: dark
  * ---
  * flowchart LR
  * }}}
  *
  * @param bodyStart
  *   the index of the first line after the front matter, in `text.linesIterator`. It is 0 when there is no front matter.
  * @param title
  *   the value of the top-level key `title`.
  * @param hasOtherKeys
  *   true when the front matter has a line with text that is not a comment and not a part of a title.
  * @param hasComments
  *   true when the front matter has a comment. A `#` in the text of a title is not a comment.
  */
private[backends] final case class MermaidFrontmatter(
    bodyStart:    Int,
    title:        MermaidFrontmatter.Title,
    hasOtherKeys: Boolean,
    hasComments:  Boolean
)

/** The reader of the front matter for flowcharts, for state diagrams, and for the scans of the source. Thus each of
  * them gets the same title and the same first line of the body. The structure editor of class diagrams has its own
  * reader (`hub.mermaid.MermaidClass`).
  *
  * Mermaid 11.12 cuts the front matter from the source and gives it to js-yaml (`extractFrontMatter`). This reader is not
  * a YAML parser. It finds the top-level keys, and it reads the value of `title` only when the value is one YAML text: a
  * plain, single-quoted or double-quoted text, or a block (`|` and `>`), on one or more lines. It follows the code of
  * js-yaml for these forms, so the value is the value that Mermaid uses. For each other form, the title is
  * [[Title.Unreadable]].
  *
  * One difference is on purpose: YAML reads a plain `title: 2026` or `title: true` as a number or a boolean, and this
  * reader gives the text.
  */
private[backends] object MermaidFrontmatter:

  enum Title derives CanEqual:
    /** The front matter has no title, or its title is empty. Mermaid draws no title. */
    case Absent

    /** The title as YAML gives it, with its line breaks. It is not empty. */
    case Text(value: String)

    /** The front matter has a title, or can have one, and this reader cannot read it. */
    case Unreadable

    /** The title, when the reader can read it. Code that must not lose a title examines [[Unreadable]] too. */
    def text: Option[String] = this match
      case Text(value)         => Some(value)
      case Absent | Unreadable => None

  private val Marker        = "---"
  private val NoFrontmatter = MermaidFrontmatter(bodyStart = 0, Title.Absent, hasOtherKeys = false, hasComments = false)

  /** Reads the front matter of a Mermaid source. */
  def of(text: String): MermaidFrontmatter =
    // This test comes first, because the title scans run on each keystroke, and most sources have no front matter.
    if !text.startsWith(Marker) then NoFrontmatter
    else
      split(text.linesIterator.to(LazyList)).fold(NoFrontmatter): (yaml, bodyStart) =>
        val parts = partsOf(yaml)
        MermaidFrontmatter(
          bodyStart = bodyStart,
          title = titleOf(parts, yaml),
          hasOtherKeys = parts.exists(part => part == Part.OtherKey || part == Part.Unclear),
          hasComments = parts.contains(Part.Comment)
        )

  /** The source with no front matter. A reader of the statements uses it, because a line of a title can look like a
    * statement.
    */
  def bodyOf(text: String): String =
    of(text).bodyStart match
      case 0     => text
      case start => text.linesIterator.drop(start).mkString("\n")

  // ------------------------------------------------- the lines of the front matter

  /** The lines of the YAML text, and the index of the first line of the body. `None` when there is no front matter.
    *
    * Mermaid uses the regex `/^-{3}\s*[\n\r](.*?)[\n\r]-{3}\s*[\n\r]+/s`. Both `---` lines start at the left edge. Thus an
    * indented `---` in a block text is not the end. The first `\s*` takes the empty lines, so the closing `---` comes
    * after the first line with text. A front matter with no text is the one case where the closing `---` is that line.
    * Mermaid refuses a `---` directly after the first `---`, and this reader accepts it.
    */
  private def split(lines: LazyList[String]): Option[(Vector[String], Int)] =
    val first = if lines.headOption.exists(isMarker) then lines.indexWhere(!_.forall(isSpaceOfMermaid), 1) else -1
    if first < 0 then None
    else
      val closing = lines.indexWhere(isMarker, first + 1)
      if closing >= 0 then
        // js-yaml adds a line break at the end only when the text has none. Thus one empty line at the end is no line.
        val yaml = lines.slice(first, closing).toVector
        Some((if yaml.last.isEmpty then yaml.init else yaml, closing + 1))
      else Option.when(isMarker(lines(first)))((Vector.empty, first + 1))

  private def isMarker(line: String): Boolean =
    line.startsWith(Marker) && line.drop(Marker.length).forall(isSpaceOfMermaid)

  /** True for the characters of `\s` in a JavaScript regex. */
  private def isSpaceOfMermaid(c: Char): Boolean = c.isSpaceChar || "\t\n\r\f\u000b\ufeff".contains(c)

  /** True for a space or a tab, the only two that YAML takes as space in a line. */
  private def isSpace(c: Char): Boolean = c == ' ' || c == '\t'

  private def isBlank(line: String): Boolean   = line.forall(isSpace)
  private def isComment(line: String): Boolean = line.dropWhile(isSpace).startsWith("#")
  private def isContent(line: String): Boolean = !isBlank(line) && !isComment(line)

  /** The number of spaces at the start of `line`. In YAML, a tab is not indentation. */
  private def indentOf(line: String): Int = line.length - line.dropWhile(_ == ' ').length

  // ------------------------------------------------- the keys

  /** One part of the YAML text. Each line with text is in one part. */
  private enum Part derives CanEqual:
    case Comment
    case TitleKey(value: Title)
    case OtherKey

    /** A line that this reader cannot place: it can be a key that the reader does not know, or a part of a value. */
    case Unclear

  /** The key can have quotes, and spaces before the `:`. A space, a tab or the end of the line comes after the `:`. */
  private val TitleLine = """ *(?:title|"title"|'title')[ \t]*:((?:[ \t][^\n]*)?)""".r
  private val OtherLine =
    """ *(?:"[^"\\]*"|'[^']*'|[^\s"'#&*!|>%@`,\[\]{}?:-][^\n]*?)[ \t]*:(?:[ \t][^\n]*)?""".r

  /** The title of the front matter. Two `title:` keys give no title that the app can use, because js-yaml refuses them. */
  private def titleOf(parts: Vector[Part], yaml: Vector[String]): Title =
    val titles = parts.collect { case Part.TitleKey(value) => value }
    if parts.contains(Part.Unclear) && yaml.exists(canNameTitle) then Title.Unreadable
    else if titles.size > 1 then Title.Unreadable
    else titles.headOption.getOrElse(Title.Absent)

  /** False when no key in `line` can be `title`. A key in double quotes can have an escape (`"t\x69tle"`). */
  private def canNameTitle(line: String): Boolean = line.contains("title") || line.contains("\\")

  private def partsOf(lines: Vector[String]): Vector[Part] =
    // The first key gives the indentation of the top level.
    val level = lines.find(isContent).fold(0)(indentOf)

    // Each step goes to a later line, because the value of a key ends after the line of the key.
    @tailrec def loop(row: Int, parts: Vector[Part]): Vector[Part] =
      if row >= lines.length then parts
      else
        val line = lines(row)
        if isBlank(line) then loop(row + 1, parts)
        else if isComment(line) then loop(row + 1, parts :+ Part.Comment)
        else if indentOf(line) != level then loop(row + 1, parts :+ Part.Unclear)
        else
          line match
            case TitleLine(rest) =>
              titleValue(lines, row, rest, level) match
                case Some(read) =>
                  val title = if read.text.isEmpty then Title.Absent else Title.Text(read.text)
                  loop(read.next, parts :+ Part.TitleKey(title) :++ Option.when(read.hasComment)(Part.Comment))
                case None =>
                  val next = valueEnd(lines, row, level)
                  loop(next, parts :+ Part.TitleKey(Title.Unreadable) :++ commentsIn(lines.slice(row + 1, next)))
            case OtherLine() =>
              val end = valueEnd(lines, row, level)
              closedValueEnd(lines, row, end, level) match
                case Some(next) => loop(next, parts :+ Part.OtherKey :++ commentsIn(lines.slice(row + 1, next)))
                case None =>
                  // Each line from `end` can be a key or a part of this value, so a title in them is not clear.
                  val unclear = Option.when(lines.drop(end).exists(canNameTitle))(Part.Unclear)
                  parts :+ Part.OtherKey :++ commentsIn(lines.drop(row + 1)) :++ unclear
            case _ => loop(row + 1, parts :+ Part.Unclear)
    loop(0, Vector.empty)

  /** The `#` lines in a value that this reader does not read. */
  private def commentsIn(lines: Vector[String]): Option[Part] = Option.when(lines.exists(isComment))(Part.Comment)

  /** The index after the value of the key in the line `row`, by the indentation only. The items of a list can have the
    * indentation of their key.
    */
  private def valueEnd(lines: Vector[String], row: Int, level: Int): Int =
    val next = lines.indexWhere(l => isContent(l) && indentOf(l) <= level && !isListItem(l, level), row + 1)
    if next < 0 then lines.length else next

  private def isListItem(line: String, level: Int): Boolean =
    val text = line.drop(level)
    indentOf(line) == level && text.startsWith("-") && text.drop(1).headOption.forall(isSpace)

  /** The index after the value of the key in the line `row`, when the indentation ends it at `end`. A list or a map in
    * brackets, and a text in quotes, can continue at the left edge. The function takes only the lines that are not a
    * key, for example the `}` of `config: {`. `None` when the value can be open and the next line can be a key.
    */
  @tailrec private def closedValueEnd(lines: Vector[String], row: Int, end: Int, level: Int): Option[Int] =
    if end >= lines.length || !canBeOpen(lines.slice(row, end).mkString("\n")) then Some(end)
    else if isContent(lines(end)) && indentOf(lines(end)) <= level && !isClosing(lines(end)) then None
    else closedValueEnd(lines, row, end + 1, level)

  /** True when `line` has only closing brackets, and possibly a comment. */
  private def isClosing(line: String): Boolean =
    line.take(commentStart(line)).forall(c => isSpace(c) || "]},".contains(c))

  /** True when brackets or a quoted text can be open at the end of `text`. The answer can also be true when nothing is
    * open, because a bracket or a quote can be a part of a plain text.
    */
  private def canBeOpen(text: String): Boolean =
    def startsText(at: Int): Boolean =
      val before = text.lastIndexWhere(!isSpace(_), at - 1)
      before < 0 || "\n:,-?[{".contains(text.charAt(before))

    @tailrec def loop(at: Int, depth: Int): Boolean =
      if at >= text.length then depth > 0
      else
        text.charAt(at) match
          case '"' | '\'' if startsText(at) =>
            quotedText(text, at) match
              case Some((_, next)) => loop(next, depth)
              case None            => true
          case '#' if at > 0 && " \t\n".contains(text.charAt(at - 1)) =>
            loop(endOfRun(text, at)(_ != '\n'), depth)
          case '[' | '{' => loop(at + 1, depth + 1)
          case ']' | '}' => loop(at + 1, 0 max (depth - 1))
          case _         => loop(at + 1, depth)
    loop(0, 0)

  // ------------------------------------------------- the value of `title`

  /** A YAML text that the reader read.
    *
    * @param next
    *   the index of the line after the text.
    * @param hasComment
    *   true when a comment comes before the text, or after it on its last line.
    */
  private final case class Scalar(text: String, next: Int, hasComment: Boolean)

  /** The value of the `title:` key in the line `row`. `rest` is the text after the `:`. `None` when the reader cannot
    * read the value. A key with no value has the empty text.
    */
  private def titleValue(lines: Vector[String], row: Int, rest: String, level: Int): Option[Scalar] =
    if isContent(rest) then scalar(lines, row, rest, level)
    else
      lines.indexWhere(isContent, row + 1) match
        case start if start >= 0 && indentOf(lines(start)) > level =>
          val hasComment = isComment(rest) || lines.slice(row + 1, start).exists(isComment)
          scalar(lines, start, lines(start), level).map(read => read.copy(hasComment = read.hasComment || hasComment))
        case start if start >= 0 && isListItem(lines(start), level) => None
        case _                                                      => Some(Scalar("", row + 1, isComment(rest)))

  /** The YAML text that starts with `start`, the end of the line `row`. */
  private def scalar(lines: Vector[String], row: Int, start: String, level: Int): Option[Scalar] =
    val value = start.dropWhile(isSpace)
    value.headOption match
      case Some('"' | '\'')                  => quotedScalar(lines, row, value)
      case Some('|' | '>')                   => blockScalar(lines, row, value, level)
      case Some(_) if startsPlainText(value) => plainScalar(lines, row, value, level)
      case _                                 => None

  /** The start of a list, a map, a tag, an anchor or an alias is not the start of a plain text. */
  private def startsPlainText(value: String): Boolean =
    value.headOption.exists:
      case '-' | '?' => value.drop(1).headOption.exists(!isSpace(_))
      case c         => !",[]{}#&*!|>'\"%@`".contains(c)

  /** A text with no quotes (`readPlainScalar` of js-yaml). It continues on the lines with more indentation than the key. */
  private def plainScalar(lines: Vector[String], row: Int, start: String, level: Int): Option[Scalar] =
    val below = lines.drop(row + 1).takeWhile(line => isBlank(line) || (isContent(line) && indentOf(line) > level))
    val all   = start +: below
    // A comment ends the text.
    val last    = all.indexWhere(line => commentStart(line) < line.length)
    val written = (if last < 0 then all else all.take(last + 1)).reverse.dropWhile(isBlank).reverse
    val texts   = written.map(line => trimSpaces(line.take(commentStart(line))))
    Option.when(texts.forall(text => !hasKeyMark(text) && text.forall(isPrintable))):
      Scalar(folded(texts), row + written.length, hasComment = last >= 0)

  /** The index of the comment after a plain text, or the length of the line. */
  private def commentStart(line: String): Int =
    line.indices.find(i => line.charAt(i) == '#' && i > 0 && isSpace(line.charAt(i - 1))).getOrElse(line.length)

  /** True when a plain text has the `:` of a key. */
  private def hasKeyMark(text: String): Boolean = text.endsWith(":") || text.contains(": ") || text.contains(":\t")

  private def trimSpaces(line: String): String = line.dropWhile(isSpace).reverse.dropWhile(isSpace).reverse

  // The style, and then a `+` or a `-` and the indentation, in each order. A comment can follow.
  private val BlockHeader = """([|>])([+-]?)([1-9]?)([+-]?)(?:[ \t]+(#[^\n]*)?)?""".r

  /** A block text, `|` or `>` (`readBlockScalar` of js-yaml). `header` is the text from the `|` or the `>`. */
  private def blockScalar(lines: Vector[String], row: Int, header: String, level: Int): Option[Scalar] =
    header match
      case BlockHeader(style, before, digit, after, comment) if before.isEmpty || after.isEmpty =>
        val (content, next) = blockLines(lines, row + 1, level, digit.toIntOption)
        val texts           = content.reverse.dropWhile(_.isEmpty).reverse
        val lastBreak       = if texts.isEmpty then 0 else 1
        val end = before + after match
          case "-" => ""
          case "+" => "\n" * (lastBreak + content.length - texts.length)
          case _   => "\n" * lastBreak
        Option.when(texts.forall(_.forall(isPrintable))):
          Scalar((if style == ">" then folded(texts) else texts.mkString("\n")) + end, next, hasComment = Option(comment).isDefined)
      case _ => None

  /** The lines of a block text with no indentation, and the index after them. `digit` is the indentation in the header.
    * With no digit, the first line with text gives the indentation.
    */
  private def blockLines(lines: Vector[String], from: Int, level: Int, digit: Option[Int]): (Vector[String], Int) =
    @tailrec def loop(at: Int, indent: Int, isKnown: Boolean, content: Vector[String]): (Vector[String], Int) =
      if at >= lines.length then (content, at)
      else
        val line   = lines(at)
        val spaces = if isKnown then indentOf(line) min indent else indentOf(line)
        val width  = spaces max indent
        if spaces == line.length then loop(at + 1, width, isKnown, content :+ "")
        else if spaces < width then (content, at)
        else loop(at + 1, width, isKnown = true, content :+ line.drop(width))
    loop(from, level + digit.getOrElse(1), digit.isDefined, Vector.empty)

  /** The lines of a folded text as one text. One line break is a space, and each empty line is a line break. A line that
    * starts with a space keeps the line breaks around it. The last line of `lines` is not empty.
    */
  private def folded(lines: Vector[String]): String =
    val out      = StringBuilder()
    var previous = ""
    var empty    = 0
    lines.foreach: line =>
      if line.isEmpty then empty += 1
      else
        out ++= (
          if previous.isEmpty then "\n" * empty
          else if line.headOption.exists(isSpace) || previous.headOption.exists(isSpace) then "\n" * (empty + 1)
          else foldedBreak(empty)
        )
        out ++= line
        previous = line
        empty = 0
    out.result()

  /** The text for the line break between two lines of a folded text, with `empty` empty lines between them. */
  private def foldedBreak(empty: Int): String = if empty == 0 then " " else "\n" * empty

  /** A text in quotes. Only a comment can follow the closing quote on its line. */
  private def quotedScalar(lines: Vector[String], row: Int, value: String): Option[Scalar] =
    val text = (value +: lines.drop(row + 1)).mkString("\n")
    quotedText(text, 0).flatMap: (content, end) =>
      val after = text.substring(end, endOfRun(text, end)(_ != '\n'))
      Option.when(!isContent(after))(Scalar(content, row + text.take(end).count(_ == '\n') + 1, isComment(after)))

  /** The quoted text that starts at `from`, the index of its quote, and the index after its closing quote
    * (`readSingleQuotedScalar` and `readDoubleQuotedScalar` of js-yaml). `None` when the quote does not close, or when
    * the text has an escape or a character that YAML does not permit.
    *
    * The lines after the first one can start at the left edge. As js-yaml, the function keeps the spaces at the end of a
    * line.
    */
  private def quotedText(text: String, from: Int): Option[(String, Int)] =
    val quote = text.charAt(from)
    val out   = StringBuilder()

    @tailrec def loop(at: Int): Option[Int] =
      if at >= text.length || isDocumentMark(text, at) then None
      else
        text.charAt(at) match
          case `quote` if quote == '\'' && text.startsWith("'", at + 1) =>
            out += quote
            loop(at + 2)
          case `quote` => Some(at + 1)
          case '\n' =>
            val next = afterBreaks(text, at)
            out ++= foldedBreak(text.substring(at, next).count(_ == '\n') - 1)
            loop(next)
          // A `\` at the end of a line joins the line to the next line with text.
          case '\\' if quote == '"' && text.startsWith("\n", at + 1) => loop(afterBreaks(text, at + 1))
          case '\\' if quote == '"' =>
            escapeAt(text, at + 1) match
              case Some((decoded, next)) =>
                out ++= decoded
                loop(next)
              case None => None
          case c if c < ' ' && c != '\t' => None
          case c =>
            out += c
            loop(at + 1)
    loop(from + 1).map(end => (out.result(), end))

  /** The index after the line breaks, the spaces and the tabs at `at`. */
  private def afterBreaks(text: String, at: Int): Int = endOfRun(text, at)(c => isSpace(c) || c == '\n')

  /** The index of the first character from `at` that is not in the run, or the length of `text`. */
  private def endOfRun(text: String, at: Int)(inRun: Char => Boolean): Int =
    text.indexWhere(!inRun(_), at) match
      case -1  => text.length
      case end => end

  /** True when a line that starts at `at` starts or ends a YAML document (`testDocumentSeparator` of js-yaml). */
  private def isDocumentMark(text: String, at: Int): Boolean =
    at > 0 && text.charAt(at - 1) == '\n' &&
      (text.startsWith("---", at) || text.startsWith("...", at)) &&
      (at + 3 >= text.length || " \t\n".contains(text.charAt(at + 3)))

  // ------------------------------------------------- the characters

  /** True for a character that js-yaml permits in a plain text and in a block. */
  private def isPrintable(c: Char): Boolean =
    c == '\t' || (c >= ' ' && c < '\u007f') || c == '\u0085' || (c >= '\u00a0' && c < '\ufffe')

  private val SimpleEscapes: Map[Char, String] = Map(
    '0'  -> "\u0000",
    'a'  -> "\u0007",
    'b'  -> "\b",
    't'  -> "\t",
    '\t' -> "\t",
    'n'  -> "\n",
    'v'  -> "\u000b",
    'f'  -> "\f",
    'r'  -> "\r",
    'e'  -> "\u001b",
    ' '  -> " ",
    '"'  -> "\"",
    '/'  -> "/",
    '\\' -> "\\",
    'N'  -> "\u0085",
    '_'  -> "\u00a0",
    'L'  -> "\u2028",
    'P'  -> "\u2029"
  )

  /** The number of digits after `\x`, `\u` and `\U`. */
  private val HexLengths: Map[Char, Int] = Map('x' -> 2, 'u' -> 4, 'U' -> 8)

  /** The text of the YAML escape at `at`, the index after the `\`, and the index after the escape. `None` for an escape
    * that YAML does not have.
    */
  private def escapeAt(text: String, at: Int): Option[(String, Int)] =
    text.lift(at).flatMap: code =>
      SimpleEscapes.get(code).map(_ -> (at + 1)).orElse:
        for
          length <- HexLengths.get(code)
          end     = at + 1 + length
          digits  = text.slice(at + 1, end)
          if digits.length == length && digits.forall("0123456789abcdefABCDEF".contains(_))
          // Eight digits can be more than an `Int`.
          codePoint = java.lang.Long.parseLong(digits, 16)
          if codePoint <= Character.MAX_CODE_POINT
        yield (String(Character.toChars(codePoint.toInt)), end)
