package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, Shape}
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** A dimension of a [[Context]] (ADR 0005).
  *
  * The order of the cases is the order of the reasons. When two conditions fail, the reason of the dimension that
  * comes first wins (law 2). Thus the most general reason wins:
  *
  *   - `Kind` and `Language` come first. A failure there is structural, and the row hides.
  *   - `Mode` comes before `Drawer`. The Manual mode always draws with `neato`, so a setting that `neato` does not
  *     read fails on the two dimensions. The reason "The Manual mode places the nodes" (with the fix `Arrange`) is
  *     the useful one.
  *   - `Structure` comes after `Drawer`. It is a fact of the graph, for example a loop: "This engine uses the node
  *     gap only for a loop" is more general than a fact of one value.
  *   - `Shape` and `Value` come last. They are facts of one element.
  */
enum Dim derives CanEqual:
  case Kind, Language, Mode, Drawer, Structure, Shape, Value

/** How a condition reads its dimension from a context. A condition reads only its own dimension. This gives law 3.
  */
sealed trait Dimension[A]:
  def dim: Dim
  def read(c: Context): A

object Dimension:
  given CanEqual[Dimension[?], Dimension[?]] = CanEqual.derived

  case object OfKind extends Dimension[Kind]:
    val dim                     = Dim.Kind
    def read(c: Context): Kind = c.kind

  case object OfLanguage extends Dimension[Language]:
    val dim                         = Dim.Language
    def read(c: Context): Language = c.language

  case object OfMode extends Dimension[Mode]:
    val dim                     = Dim.Mode
    def read(c: Context): Mode = c.mode

  case object OfDrawer extends Dimension[Drawer]:
    val dim                       = Dim.Drawer
    def read(c: Context): Drawer = c.drawer

  /** The loops and the parallel arrows of the drawn graph. */
  case object OfStructure extends Dimension[Structure]:
    val dim                          = Dim.Structure
    def read(c: Context): Structure = c.structure

  /** The effective shape of a node. Another kind of element has no shape. */
  case object OfShape extends Dimension[Option[Shape]]:
    val dim                              = Dim.Shape
    def read(c: Context): Option[Shape] = c.shape

  /** The effective value of one attribute of the element. */
  final case class OfValue(id: AttributeId) extends Dimension[Option[String]]:
    val dim                               = Dim.Value
    def read(c: Context): Option[String] = c.values.get(id)

/** The reason of an inactive setting: a short sentence for the person. It is never empty (law 1). */
final case class Reason private (text: String) derives CanEqual:
  override def toString: String = text

object Reason:
  /** The reason with the text `text`, or a general reason for the dimension when `text` is blank. */
  def apply(text: String, dim: Dim): Reason =
    if text.trim.nonEmpty then new Reason(text.trim) else new Reason(fallback(dim))

  private def fallback(dim: Dim): String = dim match
    case Dim.Kind      => "This kind of element does not have this setting."
    case Dim.Language  => "This kind of diagram does not have this setting."
    case Dim.Mode      => "The Manual mode does not use this setting."
    case Dim.Drawer    => "This engine does not read this setting."
    case Dim.Structure => "The diagram does not have the parts that this setting changes."
    case Dim.Shape     => "This shape does not read this setting."
    case Dim.Value     => "The other values of the element turn this setting off."

/** What the UI offers for an inactive setting (ADR 0005, "What the UI does"). */
enum Fix derives CanEqual:
  /** The value has no effect on this element. The row offers a button that removes it. */
  case RemoveValue

  /** The Manual mode suspends the value. Arrange (leave the Manual mode) makes it active again. The row offers no
    * removal.
    */
  case Arrange

  /** The 3D view suspends the value. The 2D view draws it. The row offers no removal. */
  case Leave3D

  /** Another engine or renderer reads the setting: one of `to`. The row offers no removal: the value is correct for
    * those drawers. (The engine menu can use `to` in a later batch.)
    */
  case ChangeEngine(to: List[Drawer])

  /** The setting does not exist for this element (its kind), or for this kind of diagram (a render-only diagram). The
    * row hides.
    */
  case Hide

/** The effect of a setting in a context. */
enum Effect derives CanEqual:
  case Applies
  case Inactive(reason: Reason, fix: Fix)

  def applies: Boolean = this match
    case Applies => true
    case _       => false

  /** True when the reason is structural: the row hides, and the UI does not show it as disabled. */
  def structural: Boolean = this match
    case Inactive(_, Fix.Hide) => true
    case _                     => false

  /** The reason of an inactive effect. */
  def why: Option[Reason] = this match
    case Inactive(r, _) => Some(r)
    case Applies        => None

/** The effect of a setting on a selection of elements (law 4).
  *
  * @param effect     `Applies` when the setting applies to at least one element. Else the effect on the first element
  *                   (a non-structural one, if one exists).
  * @param noEffectOn the number of elements where the setting has no effect
  * @param of         the number of elements
  */
final case class SelectionEffect(effect: Effect, noEffectOn: Int, of: Int) derives CanEqual:
  /** A note for a row that applies to some elements only, for example "No effect on 2 of 5." */
  def note: Option[String] =
    Option.when(effect.applies && noEffectOn > 0)(s"No effect on $noEffectOn of $of.")


object SelectionEffect:
  /** The effect of a setting with no rule, or of an empty selection. */
  val applies: SelectionEffect = SelectionEffect(Effect.Applies, 0, 0)

  def of(effects: Seq[Effect]): SelectionEffect =
    if effects.isEmpty then applies
    else
      val effect =
        if effects.exists(_.applies) then Effect.Applies
        else effects.find(!_.structural).getOrElse(effects.head)
      SelectionEffect(effect, effects.count(!_.applies), effects.size)

/** A rule: when a setting has an effect (ADR 0005, "Rules are data").
  *
  * A rule is a value, not a function: a tree of conditions, and each condition reads one dimension of the context.
  * The observation is [[effect]]. The constructors are [[Rule.always]], the conditions (`kinds`, `languages`,
  * `inLanguages`, `notManual`, `drawers`, `drawersWhy`, `engines`, `enginesDraw`, `structure`, `shapes`, `exceptShapes`, `onlyShapes`, `whenValue`,
  * `whenValueOption`) and the combinators `&&` and `||`.
  *
  * Laws (tested in `RuleLawsSpec`):
  *   1. An `Inactive` effect has a reason that is not empty.
  *   1. `(a && b)` applies if and only if `a` and `b` apply. The reason is the first failure in the order of the
  *      dimensions ([[Dim]]); for two failures on one dimension, the failure of `a`.
  *   1. If a rule does not name a dimension, a change of that dimension alone does not change the effect.
  *   1. `always` is the identity of `&&`. `&&` and `||` are associative, and `&&` is idempotent.
  *   1. `(a || b)` applies if and only if `a` or `b` applies. Its failure is the failure of `a`.
  */
sealed trait Rule:
  def &&(that: Rule): Rule = Rule.all(this, that)
  def ||(that: Rule): Rule = Rule.anyOf(this, that)

  /** The first failure of the rule in the context `c`, or None when the rule applies. */
  def check(c: Context): Option[Rule.Failure] = this match
    case Rule.Always => None
    case w: Rule.When[a] =>
      val value = w.on.read(c)
      Option.when(!w.allowed(value))(Rule.Failure(w.on.dim, Reason(w.why(value), w.on.dim), w.fix(value)))
    case Rule.All(rules) =>
      // minByOption keeps the first of two failures on one dimension.
      rules.flatMap(_.check(c)).minByOption(_.dim.ordinal)
    case Rule.AnyOf(rules) =>
      // A disjunction fails with the failure of its first alternative: the main condition comes first, and the other
      // alternatives are exceptions to it.
      val failures = rules.map(_.check(c))
      if failures.exists(_.isEmpty) then None else failures.headOption.flatten

  /** The effect of the rule in the context `c`. */
  def effect(c: Context): Effect = check(c).fold(Effect.Applies)(f => Effect.Inactive(f.reason, f.fix))

  /** The dimensions that the rule names. */
  def dims: Set[Dim] = leaves.map(_.on.dim).toSet

  /** The attributes whose values the rule reads. */
  def valueIds: Set[AttributeId] =
    leaves.map(_.on).collect { case Dimension.OfValue(id) => id }.toSet

  /** The values of the dimension `d` that the rule names one by one (for example the shapes of `exceptShapes`). A test
    * picks its contexts from them, and from one representative of each family (law 3).
    */
  def mentioned[A](d: Dimension[A]): Set[A] =
    leaves.filter(_.on == d).flatMap(_.mentions.asInstanceOf[Set[A]]).toSet

  /** The conditions of the rule. */
  private def leaves: List[Rule.When[?]] = this match
    case Rule.Always       => Nil
    case w: Rule.When[?]   => List(w)
    case Rule.All(rules)   => rules.flatMap(_.leaves)
    case Rule.AnyOf(rules) => rules.flatMap(_.leaves)

object Rule:
  /** A condition that fails: its dimension, the reason and the fix. */
  final case class Failure(dim: Dim, reason: Reason, fix: Fix) derives CanEqual

  /** One condition: the value of the dimension `on` passes the test `allowed`.
    *
    * @param why      the reason, from the value that fails
    * @param fix      the fix, from the value that fails
    * @param mentions the values that the condition names one by one
    */
  final case class When[A] private[settings] (
      on:       Dimension[A],
      allowed:  A => Boolean,
      why:      A => String,
      fix:      A => Fix,
      mentions: Set[A]
  ) extends Rule

  case object Always                                           extends Rule
  final case class All private[settings] (rules: List[Rule])   extends Rule
  final case class AnyOf private[settings] (rules: List[Rule]) extends Rule

  given CanEqual[Rule, Rule] = CanEqual.derived

  /** The rule that always applies. */
  val always: Rule = Always

  /** `a && b`. It drops `always` and flattens the nested conjunctions, so the identity and the associativity also hold
    * for the structure.
    */
  def all(a: Rule, b: Rule): Rule =
    def parts(r: Rule): List[Rule] = r match
      case Always     => Nil
      case All(rules) => rules
      case other      => List(other)
    parts(a) ++ parts(b) match
      case Nil        => Always
      case one :: Nil => one
      case many       => All(many)

  /** `a || b`. `always` absorbs the disjunction. */
  def anyOf(a: Rule, b: Rule): Rule =
    def parts(r: Rule): List[Rule] = r match
      case AnyOf(rules) => rules
      case other        => List(other)
    if a == Always || b == Always then Always else AnyOf(parts(a) ++ parts(b))

  private def when[A](on: Dimension[A], allowed: A => Boolean, why: A => String, fix: A => Fix, mentions: Set[A]): Rule =
    When(on, allowed, why, fix, mentions)

  private def article(noun: String): String =
    if noun.headOption.exists(c => "aeiou".contains(c.toLower)) then s"An $noun" else s"A $noun"

  /** The reason "`subject` does not read `what`.", or the empty text (then the reason of the dimension) for a blank
    * `what`.
    */
  private def notRead(subject: String, what: String): String =
    if what.trim.isEmpty then "" else s"$subject does not read ${what.trim}."

  /** The element is of one of the kinds `ks`. Else the row hides. */
  def kinds(ks: Kind*): Rule =
    val allowed = ks.toSet
    when(Dimension.OfKind, allowed.contains, k => s"${article(k.noun)} does not have this setting.", _ => Fix.Hide, allowed)

  /** The diagram is in one of the languages `ls`. A render-only diagram hides the row. */
  def languages(ls: Language*): Rule =
    val allowed = ls.toSet
    def why(l: Language): String = l match
      case Language.RenderOnly => "This kind of diagram has no graph."
      case _                   => "The language of the source does not have this setting."
    def fix(l: Language): Fix = l match
      case Language.RenderOnly => Fix.Hide
      case _                   => Fix.RemoveValue
    when(Dimension.OfLanguage, allowed.contains, why, fix, allowed)

  /** The diagram is in one of the languages `ls`, with the reason `why` for another language. The fix is
    * `RemoveValue`, and a render-only diagram hides the row, as for [[languages]].
    */
  def inLanguages(why: String, ls: Language*): Rule =
    val allowed = ls.toSet
    def reason(l: Language): String = l match
      case Language.RenderOnly => "This kind of diagram has no graph."
      case _                   => why
    def fix(l: Language): Fix = l match
      case Language.RenderOnly => Fix.Hide
      case _                   => Fix.RemoveValue
    when(Dimension.OfLanguage, allowed.contains, reason, fix, allowed)

  /** The Manual mode does not draw the diagram. Else the fix is `Arrange`. */
  def notManual(why: String): Rule =
    when(Dimension.OfMode, _ == Mode.Auto, _ => why, _ => Fix.Arrange, Set(Mode.Manual))

  /** The drawer passes `allowed`. `what` names the setting in the reason: "Mermaid does not read the rank gap." The fix
    * in the 3D view is `Leave3D`, and else a change to one of the drawers that read the setting.
    */
  def drawers(allowed: Drawer => Boolean, what: String): Rule = drawersWhy(allowed, d => notRead(d.name, what))

  /** The drawer passes `allowed`, with the reason `why` for a drawer that does not. The fix is as for [[drawers]]. */
  def drawersWhy(allowed: Drawer => Boolean, why: Drawer => String): Rule =
    val inside = Drawer.all.filter(allowed)
    def fix(d: Drawer): Fix = d match
      case Drawer.ThreeD => Fix.Leave3D
      case _             => Fix.ChangeEngine(inside.filter(_ != Drawer.ThreeD))
    when(Dimension.OfDrawer, allowed, why, fix, inside.toSet)

  /** A fact of Graphviz: the engines that read a setting. Mermaid, PlantUML and the 3D view pass (other rules decide
    * for them).
    * The fix is a change to one of the engines that read the setting.
    */
  def engines(allowed: Layout => Boolean, what: String): Rule =
    engineRule(allowed, d => notRead(d.name, what))

  /** A fact of Graphviz about a part of the diagram: the engines that draw `part`, for example the arrows. The reason
    * is "`engine` draws no `part`." Mermaid and the 3D view pass, as for [[engines]].
    */
  def enginesDraw(allowed: Layout => Boolean, part: String): Rule =
    engineRule(allowed, d => s"${d.name} draws no ${part.trim}.")

  private def engineRule(allowed: Layout => Boolean, why: Drawer => String): Rule =
    def reads(d: Drawer): Boolean = d match
      case Drawer.GraphvizPort        => allowed(Layout.dot)
      case Drawer.GraphvizViz(engine) => allowed(engine)
      case Drawer.Mermaid             => true
      case Drawer.ThreeD              => true
      case Drawer.PlantUML            => true
    def graphviz(d: Drawer): Boolean = d match
      case Drawer.GraphvizPort | Drawer.GraphvizViz(_) => true
      case _                                           => false
    val inside = Drawer.all.filter(d => graphviz(d) && reads(d))
    when(Dimension.OfDrawer, reads, why, _ => Fix.ChangeEngine(inside), inside.toSet)

  private def shapeRule(what: String, allowed: Shape => Boolean, mentions: Set[Shape]): Rule =
    when[Option[Shape]](
      Dimension.OfShape,
      _.forall(allowed),
      s => notRead(s"The ${s.fold("")(_.toString)} shape", what),
      _ => Fix.RemoveValue,
      mentions.map(Some(_))
    )

  /** The effective shape is in one of the families `fs`. An element with no shape passes. */
  def shapes(what: String, fs: ShapeFamily*): Rule =
    val allowed = fs.toSet
    shapeRule(what, s => allowed.contains(ShapeFamily.of(s)), Set.empty)

  /** The effective shape is not one of `ss`. An element with no shape passes. */
  def exceptShapes(what: String, ss: Shape*): Rule =
    val named = ss.toSet
    shapeRule(what, s => !named.contains(s), named)

  /** The effective shape is one of `ss`. An element with no shape passes. */
  def onlyShapes(what: String, ss: Shape*): Rule =
    val named = ss.toSet
    shapeRule(what, named.contains, named)

  /** The structure of the drawn graph passes `allowed`: for example, the graph has a loop. The fix is `RemoveValue`.
    */
  def structure(allowed: Structure => Boolean, why: String): Rule =
    when(Dimension.OfStructure, allowed, _ => why, _ => Fix.RemoveValue, Set.empty)

  /** The effective value of `id` passes `p`. None is a missing value. The fix is `RemoveValue`. Use this condition
    * when a missing value and the empty text have different effects.
    */
  def whenValueOption(id: AttributeId, p: Option[String] => Boolean, why: String): Rule =
    when[Option[String]](Dimension.OfValue(id), p, _ => why, _ => Fix.RemoveValue, Set.empty)

  /** The effective value of `id` passes `p`. A missing value is the empty text. The fix is `RemoveValue`. */
  def whenValue(id: AttributeId, p: String => Boolean, why: String): Rule =
    when[Option[String]](Dimension.OfValue(id), v => p(v.getOrElse("")), _ => why, _ => Fix.RemoveValue, Set.empty)
