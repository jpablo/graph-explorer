package fixture.shapes

// The source of the SemanticDB test fixture (see ../../../README.md). sbt does
// not compile this file: it is a test resource.

/** A sealed trait, with a case class, a case object, and an abstract class. */
sealed trait Shape
final case class Circle(r: Double) extends Shape
case object Empty extends Shape
abstract class Polygon(val sides: Int) extends Shape
class Square extends Polygon(4) with Named

trait Named:
  def name: String = toString

/** A trait with a self type. */
trait Drawing:
  self: Named =>

/** An object with a real parent, and an object with no parent. */
object Origin extends Named
object Registry

/** A class with a parent outside the project. */
class Task extends Runnable:
  def run(): Unit = ()

/** An enum: value cases, backtick names, and a case with fields. */
enum Answer derives CanEqual:
  case `true`, `false`, Unknown
  case Partial(weight: Double)

/** A top-level alias, and an opaque type. */
type Area = Double
opaque type Id = String

/** A type class, with a given object and an alias given. A `using` parameter is not an instance. */
trait Show[A]
given Show[Circle] with {}
given squareShow: Show[Square] = new Show[Square] {}
def drawPolygon(p: Polygon)(using Show[Polygon]): Unit = ()
