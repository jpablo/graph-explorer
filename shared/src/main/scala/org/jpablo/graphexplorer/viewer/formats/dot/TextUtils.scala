package org.jpablo.graphexplorer.viewer.formats.dot

object TextUtils:

  /** A text in which each backslash is a character → the DOT form of a label. [[unescape]] gives the text back.
    *
    * The title of a Mermaid diagram and a pasted text use this rule. A Mermaid label uses it for each of its lines (see
    * `MermaidLabelText.toStored`). For the text of a Graphviz label, see [[storeEscapes]].
    */
  def escape(userText: String): String =
    userText
      // escape single slashes first; this will ignore newlines
      .replaceAll("""\\""", """\\\\""")
      // replace '\n' (single character) with two characters: ['\\', 'n']
      .replaceAll("\n", """\\n""")

  /** The inverse of [[escape]]. An escape that [[escape]] does not write, for example `\l`, stays as it is. Thus `\l`
    * and `\\l` give one text, and [[escape]] gives `\\l` for it. For the text of a Graphviz label, see [[showEscapes]].
    */
  def unescape(dotText: String): String =
    // Single left-to-right scan: sequential replaceAll calls corrupt text where the two
    // escapes interact (e.g. the literal text `\n`, stored as `\\n`, first collapsed to
    // `\n` and then wrongly turned into a line break — so unescape(escape(x)) != x).
    val sb = StringBuilder()
    var i  = 0
    while i < dotText.length do
      val c = dotText.charAt(i)
      if c == '\\' && i + 1 < dotText.length then
        dotText.charAt(i + 1) match
          case '\\'  => sb.append('\\')
          case 'n'   => sb.append('\n')
          case other => sb.append('\\').append(other)
        i += 2
      else
        sb.append(c)
        i += 1
    sb.toString

  /** A stored Graphviz label → the text of a label dialog. Each escape shows as it is in the source.
    *
    * The scan reads a backslash and its next character as one pair:
    *   - `\n` becomes a real line break;
    *   - each other pair (`\\`, `\l`, `\N`, `\<`, …) stays.
    *
    * @param keepsControls true for a plain label: a real line break and a tab stay, because Graphviz draws them. False
    *                      for a record: each control character drops, with the backslash that escapes it, because the
    *                      record parser ignores it.
    */
  def showEscapes(stored: String, keepsControls: Boolean): String =
    val label = withLineFeeds(stored)
    val sb    = StringBuilder()
    var i     = 0
    while i < label.length do
      val c = label.charAt(i)
      if c == '\\' && i + 1 < label.length then
        val n = label.charAt(i + 1)
        if n == 'n' then sb += '\n'
        else if keepsControls || !isControl(n) then { sb += c; sb += n }
        i += 2
      else
        if keepsControls || !isControl(c) then sb += c
        i += 1
    sb.result()

  /** The text of a label dialog → the stored Graphviz label. [[showEscapes]] gives the text back, and a second save
    * gives the same label.
    *
    *   - A real line break (also `\r\n` and `\r`) becomes `\n`.
    *   - `\"` becomes `"`. The DOT printer escapes only the quote, so a stored `\"` becomes `\\"` in the source, and
    *     that quote closes the DOT string too early. Graphviz draws `\"` as `"`.
    *   - A backslash with no character to escape becomes `\\`. Such a backslash is at the end of the text, or before a
    *     line break or another character that does not stay. Thus it stays visible, and it does not escape the closing
    *     quote.
    *   - Each other pair and each other character stays.
    *
    * @param keepsControls true for a plain label: a tab stays. False for a record: each control character drops.
    */
  def storeEscapes(text: String, keepsControls: Boolean): String =
    def stays(c: Char) = c != '\n' && (keepsControls || !isControl(c))
    val typed = withLineFeeds(text)
    val sb    = StringBuilder()
    var i     = 0
    while i < typed.length do
      val c = typed.charAt(i)
      if c == '\\' then
        if i + 1 < typed.length && stays(typed.charAt(i + 1)) then
          val n = typed.charAt(i + 1)
          if n != '"' then sb += c
          sb += n
          i += 2
        else
          sb ++= "\\\\"
          i += 1
      else
        if c == '\n' then sb ++= "\\n"
        else if stays(c) then sb += c
        i += 1
    sb.result()

  /** A stored value → the text of a one-line text box. Each escape shows as it is in the source. A real line break also
    * shows as `\n`, because a one-line box cannot show it.
    *
    * The text is also the stored form of the value: [[storeEscapes]] does not change it.
    */
  def oneLineEscapes(stored: String): String =
    storeEscapes(showEscapes(stored, keepsControls = true), keepsControls = true)

  private def isControl(c: Char): Boolean = c < ' '

  /** `text` with one form of a line break: `\n`. */
  private def withLineFeeds(text: String): String =
    text.replace("\r\n", "\n").replace('\r', '\n')
