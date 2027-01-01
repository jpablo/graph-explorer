package org.jpablo.graphexplorer.viewer.backends.mermaid

object MermaidVertexLabelFallback:
  import MermaidSourceScan.normalizeLabel

  private val NodeLabelPatterns = List(
    raw"""([A-Za-z0-9_][A-Za-z0-9_-]*)\s*\[\(([^\]]+?)\)\]""".r,      // cylinder: A[(DB)]
    raw"""([A-Za-z0-9_][A-Za-z0-9_-]*)\s*\(\[([^\]]+?)\]\)""".r,      // stadium: A([Text])
    raw"""([A-Za-z0-9_][A-Za-z0-9_-]*)\s*\(\(([^\)]+?)\)\)""".r,      // circle: A((Text))
    raw"""([A-Za-z0-9_][A-Za-z0-9_-]*)\s*\{\{([^\}]+?)\}\}""".r,      // hexagon: A{{Text}}
    raw"""([A-Za-z0-9_][A-Za-z0-9_-]*)\s*\{([^\}]+?)\}""".r,            // diamond: A{Text}
    raw"""([A-Za-z0-9_][A-Za-z0-9_-]*)\s*\[([^\]]+?)\]""".r             // rectangle: A[Text]
  )

  /** An HTML comment or a tag. The comment is first, because it can contain a `>`. */
  private val Markup = "<!--.*?-->|<[^>]*>".r

  /** Puts back the source text of a label that contains only markup and that Mermaid gives as blank.
    *
    * The label of Mermaid is authoritative. In Mermaid 11.12.0 the last label of an id wins, and that label can be blank
    * or equal to the id. Thus a label that is blank or equal to the id does not mean that Mermaid dropped a label.
    *
    * But Mermaid removes the markup that it does not permit, and `A["<T>"]` gives a blank label. Without the source text,
    * a canvas edit then removes the text of the user. Thus a node with a blank label gets its source label when that
    * label has no text outside its tags and its comments. For each other source label, the label of Mermaid stays. The
    * source label can be an old one, because [[extractVertexLabelsFromText]] reads only the start of each line.
    *
    * This rule does not know which tags Mermaid permits, and it has two limits:
    *   - Mermaid also removes the text inside some tags. Thus `<script>x</script>` gives a blank label, and it stays
    *     blank.
    *   - An old label with only a permitted tag comes back: `A["<img src='x.png'>"]`, and then `B --> A[" "]`.
    */
  def withSourceVertexLabels(
      sourceText: String,
      vertices:   Map[String, MermaidVertex]
  ): Map[String, MermaidVertex] =
    val labels = extractVertexLabelsFromText(sourceText)
    vertices.transform: (rawKey, vertex) =>
      if vertex.text.trim.nonEmpty then vertex
      else
        labels
          .get(rawKey)
          .orElse(labels.get(vertex.id))
          .filter(label => Markup.replaceAllIn(label, "").trim.isEmpty)
          .fold(vertex)(label => vertex.copy(text = label))

  /** Parses node labels from Mermaid source text.
    *
    * Supports common flowchart node syntaxes like `A[Label]`, `A((Label))`, `A{Label}` and variants.
    */
  def extractVertexLabelsFromText(sourceText: String): Map[String, String] =
    sourceText.linesIterator
      .map(_.trim)
      .filter(line => line.nonEmpty)
      .filterNot(line => MermaidSourceScan.isIgnoredLine(line))
      .foldLeft(Map.empty[String, String]) { (acc, line) =>
        val fromLine = extractVertexLabelsFromLine(line)
        acc ++ fromLine
      }

  /** Match only at the start of the line to avoid spurious matches inside
    * quoted node labels or edge label content (between `|...|`).
    *
    * For example, `STATE["Var[GraphState]\n{ text }"]` previously caused
    * the diamond pattern to match `n{ text }` mid-label, creating a phantom
    * vertex `n`. Anchoring to the line prefix prevents this.
    */
  private def extractVertexLabelsFromLine(line: String): Map[String, String] =
    // First matching pattern wins: NodeLabelPatterns are ordered most-specific first
    // (cylinder `[(..)]`, hexagon `{{..}}` before the general `[..]`/`{..}`), so a
    // general pattern can no longer override the specific shape nested inside it
    // (e.g. `A{{Hello}}` -> `Hello`, not `{Hello`).
    NodeLabelPatterns.iterator
      .flatMap(_.findPrefixMatchOf(line))
      .map(m => m.group(1) -> normalizeLabel(m.group(2)))
      .collectFirst { case kv @ (_, label) if label.nonEmpty => kv }
      .toMap
