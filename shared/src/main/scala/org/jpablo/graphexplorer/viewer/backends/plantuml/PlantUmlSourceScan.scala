package org.jpablo.graphexplorer.viewer.backends.plantuml

/** An include of a PlantUML source that names a URL. The renderer blocks it (M.17).
  *
  * @param line      the number of the line in the source, from 1
  * @param directive the line, with no space at its start and at its end
  */
final case class RemoteInclude(line: Int, directive: String) derives CanEqual

/** Scans of a PlantUML source text, line by line, with no parser.
  *
  * The app does not read a PlantUML source into a graph (M.17). Thus these scans are the only reads of the text:
  * the detection of the language, the title, the kind, and the includes that the renderer blocks. They must be fast,
  * because the app calls them on each keystroke and for each library card.
  *
  * `private[backends]`, as `MermaidSourceScan`: `DiagramFormat` and `SourceTitle` use it through the `backends`
  * package.
  */
private[backends] object PlantUmlSourceScan:

  /** A `@start` line: `@startuml`, `@startmindmap`, `@startgantt`. The word after `@start` is the kind. */
  private val StartLine = """(?i)@start([a-z]+)(?:\s.*|\(.*)?""".r

  /** A line of the preprocessor that reads a file: each kind of include, and `!import`. */
  private val IncludeLine = """(?i)!(include|include_many|include_once|includeurl|includesub|includedef|import)\s+(.*)""".r

  /** A `!theme` line that reads the theme from a folder or from a URL. */
  private val ThemeFromLine = """(?i)!theme\s+\S+\s+from\s+(.*)""".r

  /** A URL: a scheme with `//`, or `//` alone (a URL with no scheme). */
  private val Url = """(?i)([a-z][a-z0-9+.-]*:)?//.*""".r

  /** A `title` line with its text. */
  private val TitleLine = """(?i)title\s+(.+)""".r

  /** An icon `<&cart>`, a sprite `<$database>` or an emoji `<:1f600:>` of a creole text. A color can come first
    * (`<#green:sunny:>`), and options can come last (`<&cart{scale=2}>`).
    */
  private val CreoleImage = """<(?:#\w+)?(?:&[-\w]+|\$[-\w/]+|:[0-9a-z][0-9_a-z]*:)[^<>]*>""".r

  /** A style tag of a creole text, open or closed: `<b>`, `</b>`, `<color:red>`, `<font color="red">`. Only the
    * names that PlantUML knows are tags, with the same letter case. Thus `Map<String, Int>` has no tag. The tags
    * `<img:...>`, `<qrcode:...>` and `<space:...>` have no text.
    */
  private val CreoleTag =
    """</?(?:[bBiIuUsSwW]|strike|STRIKE|del|DEL|[pP][lL][aA][iI][nN]|[bB][aA][cC][kK]|color|size|font|text|sub|sup|img|qrcode|space)(?:[\s:][^<>]*)?>""".r

  /** A pair of style marks of a creole text, with its text: `**bold**`, `""mono""`, `__under__`, `--strike--`,
    * `~~wave~~`.
    */
  private val CreoleMarks = List("""\*\*""", "\"\"", "__", "--", "~~").map(mark => s"$mark(.+?)$mark".r)

  /** A pair of italic marks `//italic//`, with the character before it. A `//` after a `:` is a part of a URL
    * (`https://`), so it does not start or end the pair.
    */
  private val CreoleItalic = """(^|[^:])//(.*?[^:])//""".r

  /** The kind of the diagram: the word of its `@start` line, in lower case. `None` when the text has no `@start`
    * line in front of its content.
    *
    * Blank lines and comments can come before the `@start` line: a line comment starts with `'`, and a block comment
    * goes from `/'` to `'/`. PlantUML ignores each other line before `@start`, but here such a line is evidence of
    * nothing. Thus a text with prose before its `@start` line declares no language. The extension of its file can
    * still tell the language (`DiagramFormat.ofFile`).
    */
  def startKind(text: String): Option[String] =
    contentLines(text).nextOption().collect { case (_, StartLine(kind)) => kind.toLowerCase }

  /** True when the text declares a PlantUML diagram (see [[startKind]]). */
  def looksLikePlantUml(text: String): Boolean = startKind(text).isDefined

  /** The kind of the diagram, for the badge of a library card: the word of the `@start` line, for example `mindmap`.
    * `None` for `@startuml`, because one `@startuml` holds many kinds of diagram (sequence, class, use case...), and
    * only the engine knows which.
    */
  def diagramKind(text: String): Option[String] =
    startKind(text).filter(_ != "uml")

  /** The title of the diagram: the text of the first `title` line outside each `{ }` block, as plain text. A class
    * body can have a member with the name `title`, so a line in a block is not a title. A `title` block over many
    * lines (`title` ... `end title`) gives no title.
    *
    * PlantUML reads the `title` line as creole text. The app shows the title as plain text (a library card, the
    * breadcrumb). Thus the title has no icons (`<&cart>`), emoji (`<:1f600:>`), sprites (`<$database>`), style tags
    * (`<b>`, `<color:red>`) and style marks (`**bold**`). The text in a tag or between two marks stays. A `\n` in
    * the line becomes a space. When a `title` line has only markup, the next `title` line gives the title.
    */
  def diagramTitle(text: String): Option[String] =
    var depth = 0
    contentLines(text)
      .map: (_, line) =>
        val title = if depth == 0 then Some(line).collect { case TitleLine(t) => plainTitle(t) } else None
        depth = math.max(0, depth + line.count(_ == '{') - line.count(_ == '}'))
        title
      .collectFirst { case Some(t) if t.nonEmpty => t }

  /** The plain text of the text of a `title` line (see [[diagramTitle]]).
    *
    * A `\n` (a backslash and an `n`) is a line break. PlantUML finds a pair of marks in one line only, so the function
    * cleans each line alone, and then puts a space between the lines. Each sequence of spaces becomes one space.
    */
  private def plainTitle(text: String): String =
    text
      .split("""\\n""")
      .map: line =>
        val noTags = CreoleTag.replaceAllIn(CreoleImage.replaceAllIn(line, ""), "")
        CreoleMarks.foldLeft(CreoleItalic.replaceAllIn(noTags, "$1$2"))((s, mark) => mark.replaceAllIn(s, "$1"))
      .mkString(" ")
      .replaceAll("""\s+""", " ")
      .trim

  /** Each include of the text that names a URL, in the order of the text.
    *
    * An include names a URL when its argument starts with a scheme and `//` (`https://`, `ftp://`, `file://`), or
    * with `//`. `!includeurl` always names a URL. `!theme ... from <url>` reads the theme from a URL. A library
    * include (`<C4/C4_Context>`) and a local file are not remote. The scan sees the text only: an include that takes
    * its URL from a variable (`!include $base`) is not in the result. The engine refuses such an include itself,
    * because it has no route to the network (see `PlantUmlRendererSpec`).
    */
  def remoteIncludes(text: String): List[RemoteInclude] =
    val remote = contentLines(text).collect:
      case (n, line @ IncludeLine(kind, argument)) if kind.equalsIgnoreCase("includeurl") || isUrl(argument) =>
        RemoteInclude(n, line)
      case (n, line @ ThemeFromLine(place)) if isUrl(place) =>
        RemoteInclude(n, line)
    remote.toList

  private def isUrl(argument: String): Boolean =
    Url.matches(argument.trim.stripPrefix("\"").stripPrefix("<"))

  /** Each line that is not blank and not a comment, with its number from 1, with no space at its start and at its
    * end. An iterator, so that a scan that needs the first line only does not read the whole text.
    */
  private def contentLines(text: String): Iterator[(Int, String)] =
    var inBlockComment = false
    text.linesIterator.zipWithIndex
      .flatMap: (raw, index) =>
        val line = raw.trim
        if inBlockComment then
          if line.contains("'/") then inBlockComment = false
          None
        else if line.startsWith("/'") then
          inBlockComment = !line.drop(2).contains("'/")
          None
        else if line.isEmpty || line.startsWith("'") then None
        else Some(index + 1 -> line)
