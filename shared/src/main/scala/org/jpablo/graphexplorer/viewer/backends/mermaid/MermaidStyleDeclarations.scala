package org.jpablo.graphexplorer.viewer.backends.mermaid

import scala.collection.immutable.VectorMap

object MermaidStyleDeclarations:

  /** `style` with the escape `\,` in place of each comma. In a `classDef` line, each comma with no escape ends a style. */
  def escapeCommas(style: String): String = style.replace(",", "\\,")

  /** `style` with a comma in place of each escape `\,`. This is the inverse of [[escapeCommas]]. */
  def unescapeCommas(style: String): String = style.replace("\\,", ",")

  /** The styles of `styleText`. A comma ends a style only when no `\` is directly before it. Each style keeps its escapes. */
  def split(styleText: String): Vector[String] =
    val isEnd  = (i: Int) => styleText(i) == ',' && (i == 0 || styleText(i - 1) != '\\')
    val ends   = styleText.indices.toVector.filter(isEnd) :+ styleText.length
    val starts = 0 +: ends.map(_ + 1)
    starts.zip(ends).map((start, end) => styleText.substring(start, end))

  /** Parses Mermaid CSS-like declarations into a normalized map.
    *
    * Input declarations use Mermaid's comma-separated `key:value` format.
    *
    * Normalization:
    *   - trim whitespace around key/value
    *   - lowercase keys
    *   - keep value casing
    *   - keep the escape `\,` in a value, so that [[print]] gives the same text
    *   - split only on first `:`
    *   - ignore fragments without `:`
    *   - last key occurrence wins
    */
  def parse(styleText: String): VectorMap[String, String] =
    parse(split(styleText))

  /** Parses declarations when already split into Mermaid style fragments. */
  def parse(fragments: Seq[String]): VectorMap[String, String] =
    fragments.foldLeft(VectorMap.empty[String, String]) { (acc, rawFragment) =>
      val fragment = rawFragment.trim
      val separatorIdx = fragment.indexOf(':')
      if separatorIdx < 0 then acc
      else
        val key = fragment.substring(0, separatorIdx).trim.toLowerCase
        if key.isEmpty then acc
        else
          val value = fragment.substring(separatorIdx + 1).trim
          acc + (key -> value)
    }

  /** The text of `declarations`, in their order. [[parse]] gives the same declarations back. */
  def print(declarations: VectorMap[String, String]): String =
    declarations.map((key, value) => s"$key:$value").mkString(",")
