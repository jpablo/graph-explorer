package org.jpablo.graphexplorer.viewer.formats.dot

import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}

/** The form of a label: a string (`label="..."`) or an HTML-like label (`label=<...>`).
  *
  * The form is a fact of the source, and the DOT lexer knows it. The content cannot give it: `"Map<b> k"` is a string,
  * and `<hello>` is an HTML-like label. Thus the DOT reader keeps the form in the value. The value of a label key
  * ([[labelKeys]]) has this meaning:
  *   - `AttrEq(text, html = true)`: an HTML-like label.
  *   - `AttrEq(text, html = false)`: a string.
  *   - A bare `String` from the DOT reader: a string. The content check also reads it as a string.
  *   - A bare `String` from another source (Mermaid text, `gx set`): the form is not known, and the content check
  *     decides.
  *
  * `isHtml` of a stored value gives the form, and [[labelValue]] makes the value of a known form. Each reader and each
  * writer of a label uses them, so there is only one content check. Before this object, three checks did not agree, and
  * a multi-line `<table>` label got a literal `\n` for each line break.
  *
  * A label dialog keeps the form together with its text ([[LabelText]]), and [[LabelSyntax.typed]] gives the form of a
  * text that a person typed.
  */
object HtmlLabels:

  /** The attributes that accept an HTML-like label, per the Graphviz docs.
    *
    * The DOT printer writes the value of one of these keys, and of [[arrowName]],
    * in the `<...>` form when the value is an HTML-like string. The printer
    * writes the value of each other key as a quoted string.
    */
  val labelKeys: Set[String] = Set("label", "xlabel", "headlabel", "taillabel")

  /** The attribute with the name of an arrow. Graphviz reads `key=<x>` and `key="x"` as two names, and two statements
    * with the same ends and the same name write one arrow. Thus a print that changes the form can join two arrows.
    */
  val arrowName: String = "key"

  /** True when the form of the attribute `key` has a meaning: a label, or the name of an arrow. */
  def acceptsHtml(key: String): Boolean = labelKeys.contains(key) || key == arrowName

  /** True when the printer writes `value` of the attribute `key` in the `<...>` form. */
  def isHtmlFor(key: String, value: AttrValue): Boolean = acceptsHtml(key) && isHtml(value)

  /** The form of the stored label `value`: true for an HTML-like label. Only a bare `String` uses the content check. */
  def isHtml(value: AttrValue): Boolean = value.value match
    case eq: AttrEq   => eq.html
    case text: String => isHtml(text)

  /** The value of a label with the text `text` and a known form.
    *
    * A string that the content check also reads as a string stays a bare `String`. Thus it is equal to the value that
    * each other source gives for the same text.
    */
  def labelValue(text: String, html: Boolean): AttrValue =
    if html || isHtml(text) then AttrValue(AttrEq(text, html)) else AttrValue(text)

  /** The content check: true when `value` looks like markup. It is a guess, for a text with no known form. It finds a
    * tag in each letter case, and in a text with line breaks.
    *
    * `<br/>` is also a tag here. In a Mermaid text it is only a line break, thus the Mermaid reader and the label dialogs
    * use `MermaidLabelText.isMarkup`. That function calls this check for the text with no `<br/>`.
    */
  def isHtml(value: String): Boolean =
    val v = value.toLowerCase
    v.contains("<") && v.contains(">") &&
      (v.contains("<table") || v.contains("<b>") || v.contains("<i>") ||
        v.contains("<font") || v.contains("<br") || v.contains("<hr") ||
        v.contains("<td") || v.contains("<tr") || v.contains("</"))
