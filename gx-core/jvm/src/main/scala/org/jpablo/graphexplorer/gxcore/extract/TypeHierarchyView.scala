package org.jpablo.graphexplorer.gxcore.extract

/** The parameters of an extracted type hierarchy. The DOT file keeps them in graph attributes, so `gx extract
  * <file>` can make the file again with no other argument.
  *
  * @param semanticdb    the folder that holds `META-INF/semanticdb`. In the file it is relative to the folder of the
  *   file, with `/`.
  * @param packagePrefix the package of the view. A type is in it when its name starts with the package.
  * @param focus         the type that the view starts from: the view has it, its ancestors and its descendants.
  */
final case class TypeHierarchyParams(
    semanticdb:    String,
    packagePrefix: Option[String] = None,
    focus:         Option[String] = None
) derives CanEqual:

  def attributes: Vector[(String, String)] =
    Vector(TypeHierarchyParams.ExtractAttr -> TypeHierarchyParams.Notation, TypeHierarchyParams.SemanticdbAttr -> semanticdb) ++
      packagePrefix.map(TypeHierarchyParams.PackageAttr -> _) ++
      focus.map(TypeHierarchyParams.FocusAttr -> _)

object TypeHierarchyParams:
  val Notation       = "type-hierarchy"
  val ExtractAttr    = "gx_extract"
  val SemanticdbAttr = "gx_semanticdb"
  val PackageAttr    = "gx_package"
  val FocusAttr      = "gx_focus"

  /** The parameters in the graph attributes of a file. A file with no `gx_extract` is not an extracted diagram. The
    * view writes each value as an id ([[DotString.id]]), so the read gives the value back with [[DotString.textOfId]].
    */
  def fromAttributes(attrs: Map[String, String]): Either[String, TypeHierarchyParams] =
    def value(key: String): Option[String] = attrs.get(key).map(DotString.textOfId)
    value(ExtractAttr) match
      case None => Left(s"it has no $ExtractAttr attribute, so gx extract did not make it")
      case Some(Notation) =>
        value(SemanticdbAttr) match
          case None             => Left(s"it has no $SemanticdbAttr attribute")
          case Some(semanticdb) => Right(TypeHierarchyParams(semanticdb, value(PackageAttr), value(FocusAttr)))
      case Some(other) => Left(s"its notation '$other' is not one that gx extract knows ($Notation)")

/** The DOT strings of the type hierarchy view.
  *
  * DOT reads `\"` in a string as a quote, and it has no way to end a string with a backslash. A Scala name can end
  * with a backslash: `/\` is a legal operator name. Thus a string that ends with a backslash gets a space at the end.
  * Each other text keeps its characters.
  */
private[extract] object DotString:

  /** A backslash, and then zero or more spaces, at the end of the text. */
  private val BackslashEnd = """(?s).*\\ *""".r

  /** A backslash, and then one or more spaces, at the end of the text. */
  private val BackslashSpaceEnd = """(?s).*\\ +""".r

  /** The DOT string of an id, or of a value that gx reads again. A text that ends with a backslash and zero or more
    * spaces gets one more space. Thus two texts never give one id, and [[textOfId]] gives the text back.
    */
  def id(text: String): String = quote(if BackslashEnd.matches(text) then text + " " else text)

  /** The text of an id that DOT gave: the inverse of [[id]]. */
  def textOfId(value: String): String = if BackslashSpaceEnd.matches(value) then value.dropRight(1) else value

  /** The DOT string of a label. Graphviz reads `\\` in a label as one backslash, so each backslash of the text gets a
    * second backslash. A text that then ends with a backslash gets a space.
    */
  def label(text: String): String =
    val doubled = text.replace("\\", "\\\\")
    quote(if doubled.endsWith("\\") then doubled + " " else doubled)

  private def quote(s: String): String = "\"" + s.replace("\"", "\\\"") + "\""

/** A DOT view of an extracted type hierarchy, in the type hierarchy notation (ADR 0006).
  *
  *   - The scope is the package of the view, or all the types. A focus keeps the focus, its ancestors and its
  *     descendants in the scope.
  *   - A parent outside the scope is a node with `external="true"`. It keeps its kind when the project defines it.
  *   - The view drops each parent that every type has or that says nothing about the design ([[Noise]]), and then
  *     each type with no arrow. It counts the types that it drops.
  *   - A view of more than one package puts each package in a group. The types of the default package stay outside
  *     the groups, because a group with an empty id is not a group that a person can select, hide or collapse.
  *   - The ids are the full names, so the hidden elements and the layout of the file stay valid after a new run. The
  *     order of the text is the order of the ids, so the same data gives the same text. A name that ends with a
  *     backslash gets a space at the end of its id ([[DotString]]).
  */
object TypeHierarchyView:

  val ArrowKinds: Set[String] = Set("extends", "self-type", "alias-of", "instance")
  val GroupKind               = "package"

  /** The parents and the type classes that say nothing about the design of a program. */
  val Noise: Set[String] = Set(
    "java.lang.Object",
    "java.lang.Enum",
    "java.lang.Record",
    "java.io.Serializable",
    "scala.Any",
    "scala.AnyRef",
    "scala.Matchable",
    "scala.Product",
    "scala.Equals",
    "scala.Serializable",
    "scala.reflect.Enum",
    "scala.CanEqual"
  )

  def isNoise(name: String): Boolean = Noise(name) || name.startsWith("scala.deriving.Mirror")

  /** The text of the view, and its counts. `isolated` is the number of types in the scope that have no arrow, and
    * that the view does not draw.
    */
  final case class View(text: String, types: Int, arrows: Int, isolated: Int) derives CanEqual

  private final case class Arrow(tail: String, head: String, kind: String) derives CanEqual

  def render(extracted: Extracted, params: TypeHierarchyParams): Either[String, View] =
    // A parent, an alias target and a type class are never an object, so their names are the ids of classes.
    val classes = extracted.types.filterNot(_.kind == TypeEntry.ObjectKind).map(t => t.name -> t).toMap
    val inScope = params.packagePrefix.fold(extracted.types): p =>
      extracted.types.filter(t => t.name.startsWith(p + ".") || t.name == p)
    for
      _     <- Either.cond(inScope.nonEmpty, (), params.packagePrefix.fold("the SemanticDB data has no type")(p => s"no type is in the package $p"))
      focus <- params.focus.fold(Right(None))(f => findFocus(extracted.types, inScope, f).map(Some(_)))
    yield
      val selected = focus.fold(inScope)(f => withRelatives(f, inScope, classes))
      val selectedNames = selected.map(_.name).toSet
      val arrows = (selected.flatMap(arrowsOf) ++ extracted.instances.collect {
        case i if selectedNames(i.of) && classes.contains(i.of) && !isNoise(i.typeClass) => Arrow(i.of, i.typeClass, "instance")
      }).distinct.sortBy(a => (a.tail, a.kind, a.head))
      val connected = arrows.flatMap(a => Vector(a.tail, a.head)).toSet
      val drawn     = selected.filter(t => connected(t.id) || focus.contains(t)).sortBy(_.id)
      val drawnIds  = drawn.map(_.id).toSet
      val external  = arrows.map(_.head).filterNot(drawnIds).distinct.sorted
      View(text(params, focus, drawn, external, arrows, classes), drawn.size + external.size, arrows.size, selected.size - drawn.size)

  /** The type that the focus `name` gives: the type with the id `name`, else the type with the full name `name`, else
    * the one type with the simple name `name`.
    *
    *   - A class and its companion object have one name. A name gives the class, and the id `<name>.type` gives the
    *     object. An object with no companion class is the type of its name.
    *   - A simple name is looked up in the scope first, and then in all the types.
    */
  private def findFocus(types: Vector[TypeEntry], scope: Vector[TypeEntry], name: String): Either[String, TypeEntry] =
    // One type for each name: the type that is not an object, if there is one.
    def preferred(matches: Vector[TypeEntry]): Vector[TypeEntry] =
      matches
        .groupBy(_.name)
        .values
        .toVector
        .map(same => same.find(_.kind != TypeEntry.ObjectKind).getOrElse(same.head))
        .sortBy(_.id)
    def simpleId(t: TypeEntry): String = t.id.substring(t.name.lastIndexOf('.') + 1)
    def bySimpleName(in: Vector[TypeEntry]): Vector[TypeEntry] =
      preferred(in.filter(t => t.simpleName == name || simpleId(t) == name))
    def moreThanOne(many: Vector[TypeEntry]): Left[String, TypeEntry] =
      Left(s"more than one type is named $name: ${many.map(_.name).mkString(", ")}. Give the full name.")

    types.find(_.id == name).orElse(preferred(types.filter(_.name == name)).headOption) match
      case Some(t) => Right(t)
      case None =>
        bySimpleName(scope) match
          case Vector(one) => Right(one)
          case Vector() =>
            bySimpleName(types) match
              case Vector(one) => Right(one)
              case Vector()    => Left(s"no type is named $name")
              case many        => moreThanOne(many)
          case many => moreThanOne(many)

  /** The focus, its ancestors and its descendants. The ancestors come from all the types, and the descendants from
    * the scope.
    */
  private def withRelatives(focus: TypeEntry, scope: Vector[TypeEntry], classes: Map[String, TypeEntry]): Vector[TypeEntry] =
    def ancestors(t: TypeEntry, seen: Set[String]): Set[String] =
      t.parents.filterNot(seen).foldLeft(seen): (acc, p) =>
        classes.get(p).fold(acc + p)(parent => ancestors(parent, acc + p))
    val above      = ancestors(focus, Set.empty)
    val below      = scope.filter(t => t != focus && ancestors(t, Set.empty).contains(focus.name))
    val aboveTypes = above.toVector.flatMap(classes.get)
    (Vector(focus) ++ aboveTypes ++ below).distinctBy(_.id)

  private def arrowsOf(t: TypeEntry): Vector[Arrow] =
    t.parents.filterNot(isNoise).map(Arrow(t.id, _, "extends")) ++
      t.selfTypes.filterNot(isNoise).map(Arrow(t.id, _, "self-type")) ++
      t.aliasOf.filterNot(isNoise).map(Arrow(t.id, _, "alias-of"))

  // ------------------------------------------------------------ text

  /** The DOT string of an id or of a value. The text of a label uses [[DotString.label]]. */
  private def q(s: String): String = DotString.id(s)

  private def label(s: String): String = DotString.label(s)

  private def text(
      params:   TypeHierarchyParams,
      focus:    Option[TypeEntry],
      drawn:    Vector[TypeEntry],
      external: Vector[String],
      arrows:   Vector[Arrow],
      classes:  Map[String, TypeEntry]
  ): String =
    val title = focus.map(_.name).orElse(params.packagePrefix).fold("Type hierarchy")(s => s"Type hierarchy of $s")
    val b     = StringBuilder()
    b ++= s"digraph ${q("type-hierarchy")} {\n"
    b ++= s"  notation=${q(TypeHierarchyParams.Notation)}\n"
    b ++= s"  label=${label(title)}\n"
    b ++= "  labelloc=\"t\"\n"
    for (k, v) <- params.attributes do b ++= s"  $k=${q(v)}\n"

    def node(t: TypeEntry, indent: String): Unit =
      val sealedAttr = if t.isSealed then " sealed=\"true\"" else ""
      val focusAttr  = if focus.contains(t) then " focus=\"true\"" else ""
      b ++= s"$indent${q(t.id)} [label=${label(t.simpleName)} kind=${q(t.kind)}$sealedAttr$focusAttr]\n"

    // The default package has no name, so its types stay outside the groups.
    val packages = drawn.groupBy(_.packageName)
    if packages.sizeIs > 1 then
      for (pkg, types) <- packages.toVector.sortBy(_._1) do
        if pkg.isEmpty then types.foreach(node(_, "  "))
        else
          b ++= s"  subgraph ${q(s"cluster_$pkg")} {\n    kind=${q(GroupKind)}\n    label=${label(pkg)}\n"
          types.foreach(node(_, "    "))
          b ++= "  }\n"
    else drawn.foreach(node(_, "  "))

    for e <- external do
      val kind = classes.get(e).fold("")(t => s" kind=${q(t.kind)}")
      b ++= s"  ${q(e)} [label=${label(e.substring(e.lastIndexOf('.') + 1))}$kind external=\"true\"]\n"
    for a <- arrows do b ++= s"  ${q(a.tail)} -> ${q(a.head)} [kind=${q(a.kind)}]\n"
    b ++= "}\n"
    b.toString
