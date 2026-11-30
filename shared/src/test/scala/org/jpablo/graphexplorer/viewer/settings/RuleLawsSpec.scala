package org.jpablo.graphexplorer.viewer.settings

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, Shape}
import org.jpablo.graphexplorer.viewer.models.AttributeId
import org.scalacheck.{Gen, Prop}
import org.scalacheck.Prop.forAll

/** The laws of the rules (ADR 0005, "Rules are data"), as properties.
  *
  * The generator builds each rule with the public combinators, never with the cases of [[Rule]]. It uses blank reasons
  * too, for law 1.
  */
class RuleLawsSpec extends ScalaCheckSuite:
  import RuleLawsSpec.*

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(400)

  property("law 1: an inactive effect has a reason that is not empty"):
    forAll(genRule, genContext): (rule, c) =>
      rule.effect(c) match
        case Effect.Inactive(reason, _) => reason.text.trim.nonEmpty
        case Effect.Applies             => true

  property("law 2: a && b applies if and only if a and b apply"):
    forAll(genRule, genRule, genContext): (a, b, c) =>
      (a && b).effect(c).applies == (a.effect(c).applies && b.effect(c).applies)

  property("law 2: the failure of a && b is the first failure in the order of the dimensions, and else the failure of a"):
    forAll(genRule, genRule, genContext): (a, b, c) =>
      val expected = List(a.check(c), b.check(c)).flatten.minByOption(_.dim.ordinal)
      (a && b).check(c) == expected

  property("a || b applies if and only if a or b applies"):
    forAll(genRule, genRule, genContext): (a, b, c) =>
      (a || b).effect(c).applies == (a.effect(c).applies || b.effect(c).applies)

  property("the failure of a || b is the failure of a"):
    forAll(genRule, genRule, genContext): (a, b, c) =>
      (a || b).check(c) == (if a.check(c).isEmpty || b.check(c).isEmpty then None else a.check(c))

  property("always is the identity of &&"):
    forAll(genRule, genContext): (a, c) =>
      (Rule.always && a).check(c) == a.check(c) && (a && Rule.always).check(c) == a.check(c)

  property("&& is associative"):
    forAll(genRule, genRule, genRule, genContext): (a, b, d, c) =>
      ((a && b) && d).check(c) == (a && (b && d)).check(c)

  property("|| is associative"):
    forAll(genRule, genRule, genRule, genContext): (a, b, d, c) =>
      ((a || b) || d).check(c) == (a || (b || d)).check(c)

  property("&& is idempotent"):
    forAll(genRule, genContext): (a, c) =>
      (a && a).check(c) == a.check(c)

  property("law 3: a change of a dimension that the rule does not name does not change the effect"):
    forAll(genRule, genContext, genContext): (rule, c, other) =>
      val changes = Dim.values.toList.filterNot(rule.dims.contains).map(d => with_(c, other, d))
      Prop.all(changes.map(changed => Prop(rule.effect(changed) == rule.effect(c)))*)

  property("law 3: a change of a value that the rule does not read does not change the effect"):
    forAll(genRule, genContext, Gen.oneOf(valueIds), genValue): (rule, c, id, value) =>
      rule.valueIds.contains(id) || {
        val changed = c.copy(values = value.fold(c.values - id)(v => c.values.updated(id, v)))
        rule.effect(changed) == rule.effect(c)
      }

  property("law 4: a setting applies to a selection if it applies to at least one element"):
    forAll(genRule, Gen.nonEmptyListOf(genContext)): (rule, contexts) =>
      val effects = contexts.map(rule.effect)
      val s       = SelectionEffect.of(effects)
      s.effect.applies == effects.exists(_.applies) &&
      s.noEffectOn == effects.count(!_.applies) &&
      s.of == effects.size

  property("law 4: the note names the elements with no effect, only when the row applies"):
    forAll(genRule, Gen.nonEmptyListOf(genContext)): (rule, contexts) =>
      val effects = contexts.map(rule.effect)
      val s       = SelectionEffect.of(effects)
      val k       = effects.count(!_.applies)
      s.note == Option.when(s.effect.applies && k > 0)(s"No effect on $k of ${effects.size}.")

  property("law 4: the effect on a selection of one element is the effect on the element"):
    forAll(genRule, genContext): (rule, c) =>
      SelectionEffect.of(List(rule.effect(c))).effect == rule.effect(c)

  property("law 4: a selection with no element that applies gets a non-structural effect, if one exists"):
    forAll(Gen.nonEmptyListOf(genEffect)): effects =>
      val s = SelectionEffect.of(effects)
      effects.exists(_.applies) || {
        val expected = effects.find(!_.structural).getOrElse(effects.head)
        s.effect == expected
      }

  property("a rule names only the dimensions of its conditions"):
    forAll(genContext): c =>
      Rule.always.dims.isEmpty && Rule.always.effect(c) == Effect.Applies

  test("a condition with a blank reason gets the reason of its dimension"):
    val c = Context(Kind.Node, Language.Dot, Mode.Manual, Drawer.GraphvizPort)
    Rule.notManual("  ").effect(c) match
      case Effect.Inactive(reason, Fix.Arrange) => assert(reason.text.nonEmpty)
      case other                                => fail(s"unexpected $other")

  test("the Manual reason wins over the reason of the drawer"):
    val c    = Context(Kind.Diagram, Language.Dot, Mode.Manual, Drawer.GraphvizViz(Layout.neato))
    val rule = Rule.engines(_ == Layout.dot, "the direction") && Rule.notManual("The Manual mode places the nodes.")
    assertEquals(rule.effect(c), Effect.Inactive(Reason("The Manual mode places the nodes.", Dim.Mode), Fix.Arrange))

  test("a structural failure wins over the other failures"):
    val c    = Context(Kind.Arrow, Language.Dot, Mode.Manual, Drawer.GraphvizViz(Layout.neato))
    val rule = Rule.notManual("x") && Rule.kinds(Kind.Node)
    assert(rule.effect(c).structural, rule.effect(c).toString)

object RuleLawsSpec:
  val valueIds: List[AttributeId] = List(AttributeId("label"), AttributeId("x"), AttributeId("y"))

  val genValue: Gen[Option[String]] = Gen.oneOf(None, Some(""), Some("a"), Some("b"))

  val genDrawer: Gen[Drawer] = Gen.oneOf(Drawer.all :+ Drawer.GraphvizViz(Layout.dot))

  val genContext: Gen[Context] =
    for
      kind     <- Gen.oneOf(Kind.values.toList)
      language <- Gen.oneOf(Language.values.toList)
      mode     <- Gen.oneOf(Mode.values.toList)
      drawer   <- genDrawer
      struct   <- Gen.oneOf(Structure.all)
      shape    <- Gen.option(Gen.oneOf(Shape.values.toList))
      values   <- Gen.sequence[List[Option[(AttributeId, String)]], Option[(AttributeId, String)]](
                    valueIds.map(id => genValue.map(_.map(id -> _)))
                  )
    yield Context(kind, language, mode, drawer, struct, shape, values.flatten.toMap)

  /** The context `c` with the dimension `d` of `other`. */
  def with_(c: Context, other: Context, d: Dim): Context = d match
    case Dim.Kind      => c.copy(kind = other.kind)
    case Dim.Language  => c.copy(language = other.language)
    case Dim.Mode      => c.copy(mode = other.mode)
    case Dim.Drawer    => c.copy(drawer = other.drawer)
    case Dim.Structure => c.copy(structure = other.structure)
    case Dim.Shape     => c.copy(shape = other.shape)
    case Dim.Value     => c.copy(values = other.values)

  private val genWhy: Gen[String] = Gen.oneOf("", "  ", "a reason", "another reason")

  private def subset[A](as: List[A]): Gen[List[A]] = Gen.someOf(as).map(_.toList)

  /** A condition, built with the public combinators. */
  val genLeaf: Gen[Rule] = Gen.oneOf(
    Gen.const(Rule.always),
    subset(Kind.values.toList).map(ks => Rule.kinds(ks*)),
    subset(Language.values.toList).map(ls => Rule.languages(ls*)),
    genWhy.map(Rule.notManual),
    for ds <- subset(Drawer.all); w <- genWhy yield Rule.drawers(ds.contains, w),
    for es <- subset(Layout.values.toList); w <- genWhy yield Rule.engines(es.contains, w),
    for
      p <- Gen.oneOf[Structure => Boolean](_.loops, _.parallelArrows, _.any, s => !s.any)
      w <- genWhy
    yield Rule.structure(p, w),
    for fs <- subset(ShapeFamily.values.toList); w <- genWhy yield Rule.shapes(w, fs*),
    for ss <- subset(Shape.values.toList); w <- genWhy yield Rule.exceptShapes(w, ss*),
    for ss <- subset(Shape.values.toList); w <- genWhy yield Rule.onlyShapes(w, ss*),
    for
      id <- Gen.oneOf(valueIds)
      p  <- Gen.oneOf[String => Boolean](_.nonEmpty, _ == "a")
      w  <- genWhy
    yield Rule.whenValue(id, p, w),
    for
      id <- Gen.oneOf(valueIds)
      p  <- Gen.oneOf[Option[String] => Boolean](_.isEmpty, _.contains(""), _.contains("a"))
      w  <- genWhy
    yield Rule.whenValueOption(id, p, w)
  )

  def genRuleOf(depth: Int): Gen[Rule] =
    if depth <= 0 then genLeaf
    else
      Gen.frequency(
        3 -> genLeaf,
        2 -> (for a <- genRuleOf(depth - 1); b <- genRuleOf(depth - 1) yield a && b),
        2 -> (for a <- genRuleOf(depth - 1); b <- genRuleOf(depth - 1) yield a || b)
      )

  val genRule: Gen[Rule] = Gen.sized(n => genRuleOf(math.min(3, n / 10 + 1)))

  val genEffect: Gen[Effect] = for r <- genRule; c <- genContext yield r.effect(c)
