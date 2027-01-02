package org.jpablo.graphexplorer.viewer.formats.dot.attributes

import org.jpablo.graphexplorer.viewer.models.AttributeId
import org.jpablo.graphexplorer.viewer.settings.{Kind, Rule}
//import scala.deriving.Mirror

import scala.reflect.ClassTag

sealed trait DotAttribute[A]:
  def attrId: AttributeId = AttributeId(this.getClass.getSimpleName.toLowerCase.replace("$", ""))
  def label: String
  def default: A
  def placeholderText = ""
  def values: Array[A]
  def valuesWithLabel: Array[(String, A)] = values.map(v => (v.toString, v))

  /** When the setting has an effect, as a fact of Graphviz (ADR 0005). The registry of the settings
    * (`settings.Settings`) adds the rules of the renderers: the Manual mode, Mermaid and the 3D view.
    */
  def appliesWhen: Rule = Rule.always

  /** When one option of a choice row has an effect, for example `rounded` of the Corner row. */
  def optionAppliesWhen(option: String): Rule = appliesWhen

  /** When the setting has an effect on an element of the kind `kind`, as a fact of Graphviz. The default is
    * [[appliesWhen]]. An attribute that some kinds share (for example the label of a node, an arrow and a group)
    * overrides it for a kind with other facts.
    */
  def appliesWhenOn(kind: Kind): Rule = appliesWhen

  /** When one option of a choice row has an effect on an element of the kind `kind`. The option needs the facts of
    * the row on that kind. The facts of the option come first, so that a failure of both gives the reason of the
    * option.
    */
  def optionAppliesWhenOn(kind: Kind, option: String): Rule = optionAppliesWhen(option) && appliesWhenOn(kind)

  /** The value that the source text `s` means. None when `values` has no value with this meaning. An attribute with more
    * than one spelling for a value overrides it: the default compares only the text.
    */
  def fromString(s: String): Option[A] = values.find(_.toString == s)

trait DotAttributeEnum[A] extends DotAttribute[A]

trait DotAttributeSimple[A: ClassTag] extends DotAttribute[A]:
  def values: Array[A] = Array.empty
