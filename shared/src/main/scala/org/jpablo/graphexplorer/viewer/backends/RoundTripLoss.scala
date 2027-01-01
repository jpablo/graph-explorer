package org.jpablo.graphexplorer.viewer.backends

import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidFrontmatter, MermaidInitDirective, MermaidLinks, MermaidSourceScan}

/** Content that a document can have and that the graph model does not keep.
  *
  * A canvas edit prints the whole graph again, and the printers write only
  * what the graph models. So the new text does not have this content.
  *
  * @param label
  *   the name of the content in a message to the person.
  */
enum UnmodeledContent(val label: String) derives CanEqual:

  /** DOT line comments, block comments and `#` lines. The `%%` lines of a
    * Mermaid state diagram, and the `#` comments of the front matter. The `%%` lines
    * of a flowchart are not in this set, because the graph keeps them and the
    * printer writes them back (see `MermaidComments`).
    */
  case Comments extends UnmodeledContent("the comments")

  /** The DOT `strict` keyword in front of the graph declaration. */
  case StrictKeyword extends UnmodeledContent("the `strict` keyword")

  /** Mermaid `%%{...}%%` directives, and front-matter keys other than `title`.
    * An init directive (`init` or `initialize`) with a JSON object is not in
    * this set, because the graph keeps it and the printer writes it back.
    */
  case Directives extends UnmodeledContent("the configuration directives (`%%{...}%%` or front matter)")

  /** A `title:` in the front matter that the app cannot read, for example a list or a text with a YAML tag. The graph
    * has no title then. A title that the app can read is not in this set, because the graph keeps it and the printer
    * writes it back (see `MermaidFrontmatter`).
    */
  case UnreadableTitle
      extends UnmodeledContent("the title (Graph Explorer cannot read it, because it is not a simple YAML text)")

  /** Mermaid `click` lines with a callback. A `click` line with a link (`click id href "url"`) is not in this set,
    * because the node or the group keeps the link in `URL` and the printer writes it back.
    */
  case ClickHandlers extends UnmodeledContent("the `click` lines")

  /** The icon of a Mermaid node: `icon:` in the shape data (`a@{ icon: "fa:user", form: "circle" }`). The graph keeps
    * the shape, the label and the image of the shape data, and not the icon.
    */
  case NodeIcons extends UnmodeledContent("the icons of the nodes (`icon:` in `@{ ... }`)")

  /** The id of a Mermaid link (`a e1@--> b`), and the data of the link with that id (`e1@{ animate: true }`). The graph
    * keeps the type, the stroke and the length of a link, and not its id.
    */
  case LinkIds extends UnmodeledContent("the ids of the links (`e1@-->`) and their animations")

  /** Mermaid `accTitle` and `accDescr`. */
  case AccessibilityText extends UnmodeledContent("the accessibility text (`accTitle`, `accDescr`)")

  /** A Mermaid `direction` line inside a composite state. A `direction` line
    * inside a subgraph of a flowchart is not in this set, because the group
    * keeps it and the printer writes it back.
    */
  case SubgraphDirection extends UnmodeledContent("the `direction` lines in composite states")

  /** The notes of a Mermaid state diagram. */
  case StateNotes extends UnmodeledContent("the notes")

  /** The `--` lines of a Mermaid state diagram, which divide a composite state
    * into concurrent regions.
    */
  case ConcurrentRegions extends UnmodeledContent("the concurrent regions (`--`)")

  /** The `hide empty description` and `scale` lines of a Mermaid state diagram. */
  case StateDisplayOptions extends UnmodeledContent("the `hide empty description` and `scale` lines")

object UnmodeledContent:

  /** The labels of `lost` as one phrase, in the order of the enum. Example:
    * "the comments and the `strict` keyword".
    */
  def listed(lost: Set[UnmodeledContent]): String =
    values.toList.filter(lost.contains).map(_.label) match
      case init :+ last if init.nonEmpty => s"${init.mkString(", ")} and $last"
      case names                         => names.mkString

/** Finds the content that a round trip through the graph model drops.
  *
  * The viewer uses it to refuse a canvas edit that would drop content from the
  * source. A false alarm blocks canvas edits on a document that has nothing to
  * lose, so the scan follows the lexical rules of each language: a comment
  * marker inside a quoted string or an HTML label is text, not a comment.
  *
  * The scan reads the text only, and does not parse the diagram. So it stays
  * cheap enough to run on each canvas edit.
  */
object RoundTripLoss:

  def scan(text: String, format: DiagramFormat): Set[UnmodeledContent] =
    format match
      case DiagramFormat.DOT      => DotLoss.scan(text)
      case DiagramFormat.Mermaid  => MermaidLoss.scan(text)
      // The app never prints a PlantUML source from a graph: a PlantUML source has no graph (M.17).
      case DiagramFormat.PlantUML => Set.empty

  /** The DOT lexer rules that matter here, as the parsers apply them:
    *
    *   - `//` starts a line comment, and a slash-star pair starts a block comment.
    *   - `#` starts a comment to the end of the line. Graphviz accepts it only
    *     at the start of a line. The Scala parser accepts it at each token
    *     boundary, and it is not part of a token in either parser.
    *   - A quoted string ends at the next `"` that no `\` escapes.
    *   - An HTML string starts at `<` and ends at the `>` that balances it. It
    *     can contain quotes and comment markers as text.
    */
  private object DotLoss:

    def scan(text: String): Set[UnmodeledContent] =
      val n          = text.length
      var comments   = false
      var firstToken = Option.empty[String]
      var i          = 0

      def at(k: Int): Char = if k < n then text.charAt(k) else '\u0000'
      def lineEnd(from: Int): Int =
        val end = text.indexOf('\n', from)
        if end < 0 then n else end

      while i < n do
        val c = text.charAt(i)
        if c.isWhitespace then i += 1
        else if c == '#' || (c == '/' && at(i + 1) == '/') then
          comments = true
          i = lineEnd(i)
        else if c == '/' && at(i + 1) == '*' then
          comments = true
          val end = text.indexOf("*/", i + 2)
          i = if end < 0 then n else end + 2
        else
          val end =
            if c == '"' then quotedEnd(text, i + 1)
            else if c == '<' then htmlEnd(text, i)
            else if isIdChar(c) then identifierEnd(text, i)
            else i + 1
          if firstToken.isEmpty then firstToken = Some(text.substring(i, end))
          i = end

      // `strict` can only be the first token: a DOT document starts with the
      // graph declaration.
      val strict = firstToken.exists(_.equalsIgnoreCase("strict"))
      Set(
        Option.when(comments)(UnmodeledContent.Comments),
        Option.when(strict)(UnmodeledContent.StrictKeyword)
      ).flatten

    private def isIdChar(c: Char): Boolean = c == '_' || c.isLetterOrDigit || c >= '\u0080'

    private def identifierEnd(text: String, from: Int): Int =
      var i = from
      while i < text.length && isIdChar(text.charAt(i)) do i += 1
      i

    /** The index after the closing quote. `from` is the index after the opening quote. */
    private def quotedEnd(text: String, from: Int): Int =
      var i = from
      var closed = false
      while i < text.length && !closed do
        text.charAt(i) match
          case '\\' => i += 2
          case '"'  => i += 1; closed = true
          case _    => i += 1
      i min text.length

    /** The index after the `>` that balances the `<` at `from`. */
    private def htmlEnd(text: String, from: Int): Int =
      var i     = from
      var depth = 0
      var done  = false
      while i < text.length && !done do
        text.charAt(i) match
          case '<' => depth += 1
          case '>' => depth -= 1; done = depth == 0
          case _   => ()
        i += 1
      i

  /** The Mermaid rules that matter here. Mermaid reads these constructs one
    * line at a time:
    *
    *   - A comment is a line that starts with `%%`. A `%%` in other positions,
    *     for example inside a label, is text. The graph of a flowchart keeps
    *     its comments, so the scan flags a comment only in a state diagram.
    *   - A directive starts with `%%{` and ends with `}%%`, and it can continue
    *     on the lines that follow. The graph keeps an init directive whose
    *     arguments are a JSON object, so the scan does not flag it. The scan
    *     flags a directive of another type, and an init directive that is not
    *     a JSON object, because the printer drops them.
    *   - `click`, `accTitle`, `accDescr` and `direction` are keywords at the
    *     start of a statement. The graph of a flowchart keeps the link of a
    *     `click` line, so the scan flags only a `click` line with a callback. A `;` also separates two statements. The group
    *     of a flowchart subgraph keeps its `direction`, so the scan flags a
    *     `direction` only in a composite state.
    *   - In a state diagram, `state X {` opens a composite state and `}` closes
    *     it. A note starts with `note`. A multi-line note continues to the line
    *     with `end note`, and its lines are text.
    */
  private object MermaidLoss:

    private val Click       = """(?i)click\s+[A-Za-z0-9_].*""".r
    // The link of one node or one subgraph, as `MermaidFlowchartParser` reads it. With case, as Mermaid.
    private val LinkClick   =
      """click\s+[^\s,"]+\s+(?:href\s+)?"[^"]*"(?:\s+"[^"]*")?(?:\s+(?:_self|_blank|_parent|_top))?\s*""".r
    private val Accessible  = """(?i)acc(?:Title|Descr)\s*[:{].*""".r
    private val AccDescrTop = """(?i)accDescr\s*\{.*""".r
    private val Direction   = """(?i)direction\s+(?:TB|TD|BT|LR|RL)\s*;?""".r
    private val StateOpen   = """(?i)state\s.*\{""".r
    private val StateClose  = """\}""".r
    private val Note        = """(?i)note\s.*""".r
    // A note with its text on the next lines: no `:` after the state name.
    private val NoteBlock   = """(?i)note\s+(?:left|right)\s+of\s+[^:]+""".r
    private val Concurrent  = """--""".r
    private val Display     = """(?i)(?:hide\s+empty\s+description|scale\s+\d+\s+width)\b.*""".r
    // The key `icon` of the shape data. The scan removes the quoted strings first, so a label is not a key.
    private val IconKey     = """(?:^|[\s{,])icon\s*:""".r
    // The id of a link: a name and `@` directly before a link token (`LINK_ID` of the lexer of Mermaid).
    private val LinkId      = ("""(?:^|\s)[^\s"]+@(?:""" + MermaidLinks.TokenPattern + ")").r

    def scan(text: String): Set[UnmodeledContent] =
      val found = Set.newBuilder[UnmodeledContent]
      val lines = text.linesIterator.map(_.trim).toVector

      // The graph keeps only the `title` of the front matter, so the printer
      // writes no other key back.
      val frontmatter = MermaidFrontmatter.of(text)
      if frontmatter.hasComments then found += UnmodeledContent.Comments
      if frontmatter.hasOtherKeys then found += UnmodeledContent.Directives
      frontmatter.title match
        case MermaidFrontmatter.Title.Unreadable => found += UnmodeledContent.UnreadableTitle
        case MermaidFrontmatter.Title.Absent | MermaidFrontmatter.Title.Text(_) => ()

      val stateDiagram    = MermaidSourceScan.diagramKind(text).contains("state")
      var depth           = 0
      var inDirective     = false
      val directive       = StringBuilder()

      // Flags the directive in `directive` when the printer drops it.
      def endDirective(): Unit =
        if !MermaidInitDirective.isKept(directive.toString) then found += UnmodeledContent.Directives
        directive.clear()
      var inAccessibility = false
      var inNote          = false
      // The shape data `@{ ... }` can continue on the lines that follow.
      var inShapeData     = false

      // Flags the content of the shape data and the link ids in one statement of a flowchart.
      def flowchartStatement(statement: String): Unit =
        val bare = withoutQuotedStrings(statement)
        val data =
          if inShapeData then bare
          else bare.indexOf("@{") match
            case -1 => ""
            case at => bare.substring(at + 2)
        if IconKey.findFirstIn(data).isDefined then found += UnmodeledContent.NodeIcons
        if LinkId.findFirstIn(bare).isDefined then found += UnmodeledContent.LinkIds
        if inShapeData then inShapeData = !bare.contains("}")
        else if data.nonEmpty || bare.endsWith("@{") then inShapeData = !data.contains("}")

      lines.drop(frontmatter.bodyStart).foreach: line =>
        if inDirective then
          directive ++= "\n" ++= line
          inDirective = !line.contains("}%%")
          if !inDirective then endDirective()
        else if inAccessibility then inAccessibility = !line.contains("}")
        else if inNote then inNote = !line.toLowerCase.contains("end note")
        else if line.startsWith("%%{") then
          directive ++= line
          inDirective = !line.drop(3).contains("}%%")
          if !inDirective then endDirective()
        else if line.startsWith("%%") then
          if stateDiagram then found += UnmodeledContent.Comments
        else
          if stateDiagram then
            val (content, kind) = stateStatement(line, depth)
            found ++= content
            kind match
              case StateLine.Open     => depth += 1
              case StateLine.Close    => depth = 0 max (depth - 1)
              case StateLine.NoteOpen => inNote = true
              case StateLine.Other    => ()
          else
            statements(line).foreach: statement =>
              statement match
                case LinkClick()  => ()
                case Click()      => found += UnmodeledContent.ClickHandlers
                case Accessible() => found += UnmodeledContent.AccessibilityText
                case _            => ()
              flowchartStatement(statement)
          // A multi-line `accDescr { ... }` block continues to the line with `}`.
          inAccessibility = line match
            case AccDescrTop() => !line.drop(line.indexOf('{') + 1).contains("}")
            case _             => false

      // A directive with no `}%%` continues to the end of the text.
      if inDirective then endDirective()
      found.result()

    private enum StateLine derives CanEqual:
      case Open, Close, NoteOpen, Other

    /** Scans one line of a state diagram: the content that the line has and
      * the graph does not keep, and the kind of the line. A state diagram has
      * one statement on a line, because its lexer does not split a line at `;`.
      */
    private def stateStatement(line: String, depth: Int): (Option[UnmodeledContent], StateLine) =
      line match
        case Click()      => (Some(UnmodeledContent.ClickHandlers), StateLine.Other)
        case Accessible() => (Some(UnmodeledContent.AccessibilityText), StateLine.Other)
        case NoteBlock()  => (Some(UnmodeledContent.StateNotes), StateLine.NoteOpen)
        case Note()       => (Some(UnmodeledContent.StateNotes), StateLine.Other)
        case Concurrent() => (Some(UnmodeledContent.ConcurrentRegions), StateLine.Other)
        case Display()    => (Some(UnmodeledContent.StateDisplayOptions), StateLine.Other)
        case Direction()  => (Option.when(depth > 0)(UnmodeledContent.SubgraphDirection), StateLine.Other)
        case StateOpen()  => (None, StateLine.Open)
        case StateClose() => (None, StateLine.Close)
        case _            => (None, StateLine.Other)

    /** The text with each double-quoted string empty (`""`). */
    private def withoutQuotedStrings(text: String): String = text.replaceAll("\"[^\"]*\"", "\"\"")

    /** The statements of a line: its parts between the `;` separators that
      * are not inside a quoted string. Each part is trimmed.
      */
    private def statements(line: String): List[String] =
      val parts   = List.newBuilder[String]
      val current = StringBuilder()
      var quoted  = false
      line.foreach: c =>
        if c == '"' then quoted = !quoted
        if c == ';' && !quoted then
          parts += current.toString.trim
          current.clear()
        else current += c
      parts += current.toString.trim
      parts.result().filter(_.nonEmpty)
