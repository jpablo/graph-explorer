package org.jpablo.graphexplorer.viewer.formats.dot.attributes

import org.jpablo.graphexplorer.viewer.models.AttributeId
import org.jpablo.graphexplorer.viewer.settings.Rule
//import scala.deriving.Mirror

import scala.reflect.ClassTag

sealed trait DotAttribute[A]:
  def attrId: AttributeId = AttributeId(this.getClass.getSimpleName.toLowerCase.replace("$", ""))
  def label: String
  def default: A
  def placeholderText = ""
  def values: Array[A]
  def valuesWithLabel: Array[(String, A)] = values.map(v => (v.toString, v))
  def validLayouts: Set[Layout] = Layout.values.toSet

  /** When the setting has an effect, as a fact of Graphviz (ADR 0005). The registry of the settings
    * (`settings.Settings`) adds the rules of the renderers: the Manual mode, Mermaid and the 3D view.
    */
  def appliesWhen: Rule = Rule.always

  /** When one option of a choice row has an effect, for example `rounded` of the Corner row. */
  def optionAppliesWhen(option: String): Rule = appliesWhen
  // poor's man valueOf
  def fromString(s: String): Option[A] = values.find(_.toString == s)

trait DotAttributeEnum[A] extends DotAttribute[A]

trait DotAttributeSimple[A: ClassTag] extends DotAttribute[A]:
  def values: Array[A] = Array.empty
