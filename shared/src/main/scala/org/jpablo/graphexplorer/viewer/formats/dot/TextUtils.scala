package org.jpablo.graphexplorer.viewer.formats.dot

import scala.util.matching.Regex

object TextUtils:
  def escape(userText: String): String =
    userText
      // escape single slashes first; this will ignore newlines
      .replaceAll("""\\""", """\\\\""")
      // replace '\n' (single character) with two characters: ['\\', 'n']
      .replaceAll("\n", """\\n""")

  // Single left-to-right scan: sequential replaceAll calls corrupt text where the two
  // escapes interact (e.g. the literal text `\n`, stored as `\\n`, first collapsed to
  // `\n` and then wrongly turned into a line break — so unescape(escape(x)) != x).
  def unescape(dotText: String): String =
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

  private val EscapePair = """\\.""".r

  /** The node label `label` with `name` in place of each escape `\N`, as Graphviz reads it.
    *
    * The scan goes from left to right and reads each escape as one pair. Thus `\\N` stays as it is: it is the text
    * `\N`. Each other escape also stays, and so does a backslash at the end.
    */
  def withNodeName(label: String, name: String): String =
    EscapePair.replaceAllIn(label, m => Regex.quoteReplacement(if m.matched == "\\N" then name else m.matched))
