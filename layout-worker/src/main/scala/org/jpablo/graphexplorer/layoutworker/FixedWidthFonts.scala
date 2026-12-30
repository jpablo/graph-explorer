package org.jpablo.graphexplorer.layoutworker

import scala.util.matching.Regex

/** The fixed-width fonts in a layout of viz-js.
  *
  * viz-js has no access to the fonts of the computer. It has the widths of a few font families, and it measures each
  * other font as Times. A fixed-width text is much wider than Times, so the text goes out of its node. The `dot` port
  * does not have this problem: it measures these fonts as Courier.
  *
  * Each font of the list has the letter width of Courier (0.6 of the size). [[toViz]] gives viz-js an alias of Courier
  * in place of the name, and [[fromViz]] puts the name back in the output. viz-js ignores a `_` in a font name, so each
  * font has an alias of its own, and the way back is exact. An alias is also a DOT id, so it needs no quotes.
  */
object FixedWidthFonts:

  private val aliases: Map[String, String] = Map(
    "Menlo"            -> "C_o_u_r_i_e_r",
    "Monaco"           -> "Co_u_r_i_e_r",
    "SF Mono"          -> "C_ou_r_i_e_r",
    "DejaVu Sans Mono" -> "C_o_ur_i_e_r"
  )

  /** `fontname`, `labelfontname`, or `FACE` with a font of the list as its whole value, with or without quotes. */
  private val Named: Regex = s"""(?i)((?:fontname|face)\\s*=\\s*)(["']?)(${aliases.keys.mkString("|")})\\2(?=[\\s;,\\]>/]|$$)""".r

  /** The DOT text with the alias of each font of the list. */
  def toViz(dot: String): String =
    Named.replaceAllIn(dot, m => Regex.quoteReplacement(aliases.get(m.group(3)).fold(m.matched)(alias => m.group(1) + m.group(2) + alias + m.group(2))))

  /** The output of viz-js with the names of the fonts. An SVG text also gets the generic family, for a computer that
    * does not have the font.
    */
  def fromViz(text: String): String =
    aliases.foldLeft(text): (t, font) =>
      val (name, alias) = font
      t.replace(s"""font-family="$alias"""", s"""font-family="$name,monospace"""").replace(alias, name)
