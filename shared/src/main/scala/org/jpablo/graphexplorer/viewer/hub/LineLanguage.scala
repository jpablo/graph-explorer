package org.jpablo.graphexplorer.viewer.hub

/** A foreign line language of one notation, for example Mermaid `classDiagram` or PlantUML class diagrams. */
trait LineLanguage:

  /** The name of the language in an overlay file, for example `mermaid`. */
  def id: String

  /** The source of `text`, or the reason why the language does not read `text`. */
  def parse(text: String): Either[String, Source]

  /** The whole text of `m`. [[losses]] names what it cannot hold. */
  def print(m: SGraph): String

  /** The text of `src` after its model becomes `after`: the statement splice. */
  def write(src: Source, after: SGraph): String

  /** What the language cannot hold of `m`, and what a read of the printed text gives in its place (law L7). */
  def losses(m: SGraph): Vector[Loss]
