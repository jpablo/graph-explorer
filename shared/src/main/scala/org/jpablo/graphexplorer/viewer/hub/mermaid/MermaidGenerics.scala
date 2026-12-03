package org.jpablo.graphexplorer.viewer.hub.mermaid

import scala.collection.mutable.ArrayBuffer

/** The generic types of Mermaid: `List~int~` shows as `List<int>`. This is a port of `parseGenericTypes` of Mermaid
  * 11.12 (`common.ts`), so the hub reads a member as Mermaid shows it.
  */
object MermaidGenerics:

  private def count(s: String, c: Char): Int = s.count(_ == c)

  /** The text that Mermaid shows for `input`: each pair of `~` becomes `<` and `>`. */
  def parse(input: String): String =
    val sets   = splitKeepingCommas(input)
    val output = ArrayBuffer.empty[String]
    var i      = 0
    while i < sets.length do
      var thisSet = sets(i)
      if thisSet == "," && i > 0 && i + 1 < sets.length then
        val previous = sets(i - 1)
        val next     = sets(i + 1)
        if count(previous, '~') == 1 && count(next, '~') == 1 then
          thisSet = previous + "," + next
          i += 1
          output.remove(output.length - 1)
      output += processSet(thisSet)
      i += 1
    output.mkString

  /** The Mermaid text for `text`: `<` and `>` become `~`, when Mermaid shows the result as `text`. Else `text`. */
  def print(text: String): String =
    val tildes = text.map(c => if c == '<' || c == '>' then '~' else c)
    if parse(tildes) == text then tildes else text

  /** True when Mermaid shows [[print]] of `text` as `text`. */
  def roundTrips(text: String): Boolean = parse(print(text)) == text

  // JavaScript `input.split(/(,)/)`: the parts and each comma.
  private def splitKeepingCommas(input: String): Vector[String] =
    val out = Vector.newBuilder[String]
    val cur = new StringBuilder
    for c <- input do
      if c == ',' then
        out += cur.toString
        out += ","
        cur.clear()
      else cur += c
    out += cur.toString
    out.result()

  private def processSet(input0: String): String =
    val tildeCount = count(input0, '~')
    if tildeCount <= 1 then input0
    else
      val starting = tildeCount % 2 != 0 && input0.startsWith("~")
      val chars    = (if starting then input0.substring(1) else input0).toCharArray
      var first    = chars.indexOf('~')
      var last     = chars.lastIndexOf('~')
      while first != -1 && last != -1 && first != last do
        chars(first) = '<'
        chars(last) = '>'
        first = chars.indexOf('~')
        last = chars.lastIndexOf('~')
      (if starting then "~" else "") + String(chars)
