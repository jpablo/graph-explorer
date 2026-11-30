package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.{MermaidBackgroundAttr, MermaidFontFamilyAttr, MermaidFontSizeAttr, MermaidThemeAttr}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{DotAttributeEnum, DotAttributeSimple}
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The rows of the Diagram panel that only Mermaid reads: the theme, the font, the font size and the background.
  *
  * The values are graph attributes. The printer of a flowchart writes them in the init directive (`%%{init: {...}}%%`,
  * see [[MermaidInitDirective]]), and Mermaid reads the directive when it draws. A DOT source keeps them as graph
  * attributes, and Graphviz ignores them. The registry of the settings has a rule for each one (ADR 0005).
  */
object MermaidTheme extends DotAttributeEnum[String]:
  override def attrId: AttributeId = MermaidThemeAttr
  val label                        = "Theme"
  val default                      = "default"
  val values: Array[String]        = MermaidInitDirective.Themes.toArray
  override val valuesWithLabel     = values.map(v => (v.capitalize, v))

/** The `themeVariables.background` of the init directive. */
object MermaidBackground extends DotAttributeSimple[String]:
  override def attrId: AttributeId = MermaidBackgroundAttr
  val label                        = "Background"
  // The background of the default Mermaid theme.
  val default                      = "white"
  override val placeholderText     = "Enter background color here"

/** The `themeVariables.fontSize` of the init directive, in px. */
object MermaidFontSize extends DotAttributeSimple[Double]:
  override def attrId: AttributeId = MermaidFontSizeAttr
  val label                        = "Font size"
  // The font size of the Mermaid themes.
  val default                      = 16.0
  override val placeholderText     = "Enter font size here"

/** The `themeVariables.fontFamily` of the init directive. */
object MermaidFontFamily extends DotAttributeSimple[String]:
  override def attrId: AttributeId = MermaidFontFamilyAttr
  val label                        = "Font"
  // The font family of the Mermaid themes.
  val default                      = "\"trebuchet ms\", verdana, arial, sans-serif"
  override val placeholderText     = "Enter font name here"
  override val values: Array[String] =
    Array("trebuchet ms", "Arial", "Courier New", "Georgia", "Helvetica", "Times New Roman", "Verdana", "sans-serif", "serif", "monospace")
