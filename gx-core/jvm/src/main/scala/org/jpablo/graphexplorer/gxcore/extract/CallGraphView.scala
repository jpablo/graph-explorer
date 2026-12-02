package org.jpablo.graphexplorer.gxcore.extract

import java.io.File
import scala.collection.immutable.Queue

/** How far a call graph view goes from its focus: a number of steps, or all the steps. */
enum Depth derives CanEqual:
  case Steps(n: Int)
  case All

  def text: String = this match
    case Steps(n) => n.toString
    case All      => "all"

  /** True when a member at `steps` from the focus is at the end of this depth. */
  def endsAt(steps: Int): Boolean = this match
    case Steps(n) => steps >= n
    case All      => false

object Depth:

  /** `all`, or a number that is 0 or more. */
  def parse(text: String): Option[Depth] =
    if text == "all" then Some(All) else text.toIntOption.filter(_ >= 0).map(Steps(_))

/** The parameters of an extracted call graph. The DOT file keeps them in graph attributes, so `gx extract <file>` can
  * make the file again with no other argument.
  *
  * @param tasty     the class folders that hold the `.tasty` files. In the file they are relative to the folder of the
  *   file, with `/`.
  * @param classpath the file that holds the class path of the project, relative to the folder of the file. The
  *   inspector needs the dependencies to read the TASTy files.
  * @param packagePrefix the package of the view. A member is in it when its package starts with the package.
  * @param focus     the members that the view starts from: the view has each of them, its callers and its callees. The
  *   file keeps them with a comma between them. With no member, the view has no focus.
  * @param callers   how far the view goes from a focus to its callers.
  * @param callees   how far the view goes from a focus to its callees.
  */
final case class CallGraphParams(
    tasty:         Vector[String],
    classpath:     String,
    packagePrefix: Option[String] = None,
    focus:         Vector[String] = Vector.empty,
    callers:       Depth = CallGraphParams.DefaultCallers,
    callees:       Depth = CallGraphParams.DefaultCallees
) derives CanEqual:

  def attributes: Vector[(String, String)] =
    Vector(
      CallGraphParams.ExtractAttr   -> CallGraphParams.Notation,
      CallGraphParams.TastyAttr     -> tasty.mkString(File.pathSeparator),
      CallGraphParams.ClasspathAttr -> classpath
    ) ++
      packagePrefix.map(CallGraphParams.PackageAttr -> _) ++
      Option.when(focus.nonEmpty)(CallGraphParams.FocusAttr -> focus.mkString(",")) ++
      Vector(CallGraphParams.CallersAttr -> callers.text, CallGraphParams.CalleesAttr -> callees.text)

object CallGraphParams:
  val Notation      = "call-graph"
  val ExtractAttr   = TypeHierarchyParams.ExtractAttr
  val TastyAttr     = "gx_tasty"
  val ClasspathAttr = "gx_classpath"
  val PackageAttr   = "gx_package"
  val FocusAttr     = "gx_focus"
  val CallersAttr   = "gx_callers"
  val CalleesAttr   = "gx_callees"

  /** The default view of a focus: all its callers, and the members that it refers to directly. */
  val DefaultCallers: Depth = Depth.All
  val DefaultCallees: Depth = Depth.Steps(1)

  /** The folders of a `--tasty` value or of the `gx_tasty` attribute: paths with the path separator between them. */
  def folders(text: String): Vector[String] = text.split(File.pathSeparator).map(_.trim).filter(_.nonEmpty).toVector

  /** The foci of a `--focus` value or of the `gx_focus` attribute: names with a comma between them. A Scala name has
    * no comma, apart from a name in backticks.
    */
  def foci(text: String): Vector[String] = text.split(',').map(_.trim).filter(_.nonEmpty).distinct.toVector

  /** The parameters in the graph attributes of a file that `gx extract --notation call-graph` made. */
  def fromAttributes(attrs: Map[String, String]): Either[String, CallGraphParams] =
    def value(key: String): Option[String] = attrs.get(key).map(DotString.textOfId)
    def depth(key: String, default: Depth): Either[String, Depth] =
      value(key).fold(Right(default))(t => Depth.parse(t).toRight(s"its $key '$t' is not a number or all"))
    for
      tasty     <- value(TastyAttr).map(folders).filter(_.nonEmpty).toRight(s"it has no $TastyAttr attribute")
      classpath <- value(ClasspathAttr).filter(_.nonEmpty).toRight(s"it has no $ClasspathAttr attribute")
      callers   <- depth(CallersAttr, DefaultCallers)
      callees   <- depth(CalleesAttr, DefaultCallees)
    yield CallGraphParams(tasty, classpath, value(PackageAttr), value(FocusAttr).fold(Vector.empty)(foci), callers, callees)

/** The parameters of an extracted diagram, for each notation that `gx extract` knows. */
type ExtractParams = TypeHierarchyParams | CallGraphParams

object ExtractParams:

  /** The notations that `gx extract` knows. */
  val Notations: Vector[String] = Vector(TypeHierarchyParams.Notation, CallGraphParams.Notation)

  def notationOf(params: ExtractParams): String = params match
    case _: TypeHierarchyParams => TypeHierarchyParams.Notation
    case _: CallGraphParams     => CallGraphParams.Notation

  /** The parameters in the graph attributes of a file. A file with no `gx_extract` is not an extracted diagram. */
  def fromAttributes(attrs: Map[String, String]): Either[String, ExtractParams] =
    attrs.get(TypeHierarchyParams.ExtractAttr).map(DotString.textOfId) match
      case None                               => Left(s"it has no ${TypeHierarchyParams.ExtractAttr} attribute, so gx extract did not make it")
      case Some(TypeHierarchyParams.Notation) => TypeHierarchyParams.fromAttributes(attrs)
      case Some(CallGraphParams.Notation)     => CallGraphParams.fromAttributes(attrs)
      case Some(other) => Left(s"its notation '$other' is not one that gx extract knows (${Notations.mkString(", ")})")

/** A DOT view of an extracted call graph, in the call graph notation (ADR 0006).
  *
  *   - The scope is the package of the view, or all the members. A focus keeps the focus, its callers and its callees
  *     in the scope, to the depths of the parameters. The walk to the callers goes back along the references and the
  *     overrides: a caller of a base can run each override of it. The walk to the callees goes forward along them.
  *   - A view can have more foci. The walks start from all of them at one time, so the steps of a member are the
  *     steps from the nearest focus.
  *   - A member at the end of a depth gets `truncated="true"` when it has a caller (or a callee) that the view does
  *     not show.
  *   - The view draws each reference and each override between two members that it shows. With no focus, it draws
  *     each member of the scope that has an arrow, and it counts the members that it drops.
  *   - Each member is in the group of its class, trait, object or file. A view of more than one package also puts
  *     each package in a group.
  *   - The ids are the names that a person writes (with no `$`, and with no file name for a top-level definition),
  *     so the hidden elements and the layout of the file stay valid after a new run. Two members with one such name
  *     keep the full names of the compiler. The order of the text is the order of the ids.
  */
object CallGraphView:

  /** The text of the view, and its counts. `isolated` is the number of members in the scope that have no arrow, and
    * that the view does not draw.
    */
  final case class View(text: String, members: Int, arrows: Int, isolated: Int) derives CanEqual

  private final case class Arrow(tail: String, head: String, kind: String, count: Int, site: String) derives CanEqual

  /** The name that a person writes: the full name with no `$`, and with no file name for a top-level definition. */
  def plainName(name: String): String =
    name.split('.').filterNot(s => s.endsWith("$package$") || s.endsWith("$package")).mkString(".").replace("$", "")

  /** A unique id for each name: its plain name, or the name itself when two names have one plain name. */
  private def uniqueIds(names: Iterable[String], plain: String => String): Map[String, String] =
    names.toVector.distinct.groupBy(plain).toVector.flatMap: (p, same) =>
      if same.sizeIs == 1 then Vector(same.head -> p) else same.map(n => n -> n)
    .toMap

  def render(facts: CallGraphFacts, params: CallGraphParams): Either[String, View] =
    val members  = facts.members
    val byName   = members.map(m => m.name -> m).toMap
    val ids      = uniqueIds(members.map(_.name), plainName)
    val inScope  = params.packagePrefix.fold(members)(p => members.filter(m => m.packageName == p || m.packageName.startsWith(p + ".")))
    for
      _ <- Either.cond(inScope.nonEmpty, (), params.packagePrefix.fold("the TASTy files define no member")(p => s"no member is in the package $p"))
      foci <- findFoci(members, inScope, ids, params.focus)
    yield
      val allowed = inScope.map(_.name).toSet ++ foci.map(_.name)
      val links   = facts.references.map(r => (r.caller, r.callee)) ++ facts.overrides.map(o => (o.base, o.impl))
      val inside  = links.filter((a, b) => allowed(a) && allowed(b))
      val forward = inside.groupMap(_._1)(_._2)
      val back    = inside.groupMap(_._2)(_._1)

      val (selected, truncated) =
        if foci.isEmpty then (inside.flatMap((a, b) => Vector(a, b)).toSet, Set.empty[String])
        else
          val starts   = foci.map(_.name)
          val callers  = reach(starts, back, params.callers)
          val callees  = reach(starts, forward, params.callees)
          val selected = callers.keySet ++ callees.keySet
          def cut(steps: Map[String, Int], next: Map[String, Vector[String]], depth: Depth)(n: String): Boolean =
            steps.get(n).exists(depth.endsAt) && next.getOrElse(n, Vector.empty).exists(!selected(_))
          (selected, selected.filter(n => cut(callers, back, params.callers)(n) || cut(callees, forward, params.callees)(n)))

      val drawn = selected.toVector.flatMap(byName.get)
      val arrows =
        (facts.references.collect { case r if selected(r.caller) && selected(r.callee) => Arrow(ids(r.caller), ids(r.callee), "call", r.count, r.site) } ++
          facts.overrides.collect { case o if selected(o.base) && selected(o.impl) => Arrow(ids(o.base), ids(o.impl), "dispatch", 1, o.site) })
          .sortBy(a => (a.tail, a.kind, a.head))
      View(text(params, foci, drawn, truncated, arrows, ids), drawn.size, arrows.size, if foci.nonEmpty then 0 else inScope.size - drawn.size)

  /** The members that a walk from `starts` along `next` reaches, with the number of steps of each from the nearest
    * start. A walk stops at the end of `depth`.
    */
  private def reach(starts: Vector[String], next: Map[String, Vector[String]], depth: Depth): Map[String, Int] =
    @annotation.tailrec
    def loop(todo: Queue[String], steps: Map[String, Int]): Map[String, Int] =
      todo.dequeueOption match
        case None => steps
        case Some((n, rest)) =>
          val here = steps(n)
          if depth.endsAt(here) then loop(rest, steps)
          else
            val fresh = next.getOrElse(n, Vector.empty).filterNot(steps.contains).distinct
            loop(rest.enqueueAll(fresh), steps ++ fresh.map(_ -> (here + 1)))
    loop(Queue.from(starts), starts.map(_ -> 0).toMap)

  /** The member of each focus name, in the order of the names, with no member twice. The error names each focus that
    * gives no member.
    */
  private def findFoci(
      members: Vector[MemberFact],
      scope:   Vector[MemberFact],
      ids:     Map[String, String],
      names:   Vector[String]
  ): Either[String, Vector[MemberFact]] =
    val found = names.map(findFocus(members, scope, ids, _))
    found.collect { case Left(why) => why } match
      case Vector() => Right(found.collect { case Right(m) => m }.distinct)
      case whys     => Left(whys.mkString("; "))

  /** The member that the focus `name` gives: the member with the id or the full name `name`, else the one member with
    * the plain name `name`, else the one member whose plain name ends with `.name`. A name that ends a plain name is
    * looked up in the scope first, and then in all the members.
    */
  private def findFocus(
      members: Vector[MemberFact],
      scope:   Vector[MemberFact],
      ids:     Map[String, String],
      name:    String
  ): Either[String, MemberFact] =
    def moreThanOne(many: Vector[MemberFact]): Left[String, MemberFact] =
      val names = many.map(m => ids(m.name)).sorted
      val shown = names.take(10).mkString(", ") + (if names.sizeIs > 10 then s", and ${names.size - 10} more" else "")
      Left(s"more than one member is named $name: $shown. Give more of the name.")
    def endsWith(in: Vector[MemberFact]): Vector[MemberFact] = in.filter(m => plainName(m.name).endsWith("." + name))
    members.find(m => ids(m.name) == name || m.name == name) match
      case Some(m) => Right(m)
      case None =>
        members.filter(m => plainName(m.name) == name) match
          case Vector(one) => Right(one)
          case Vector() =>
            endsWith(scope) match
              case Vector(one) => Right(one)
              case Vector() =>
                endsWith(members) match
                  case Vector(one) => Right(one)
                  case Vector()    => Left(s"no member is named $name")
                  case many        => moreThanOne(many)
              case many => moreThanOne(many)
          case many => moreThanOne(many)

  // ------------------------------------------------------------ text

  private def q(s: String): String = DotString.id(s)

  private def label(s: String): String = DotString.label(s)

  /** The key of the group of an owner: the owner with no `$`. A file is the package and the name of the file. */
  private def ownerKey(m: MemberFact): String =
    if m.ownerKind == "file" then
      val file = m.owner.split('.').lastOption.getOrElse("").stripSuffix("$package$").stripSuffix("$package")
      Vector(m.packageName, s"$file.scala").filter(_.nonEmpty).mkString(".")
    else plainName(m.owner)

  /** The label of the group of an owner: the keyword of the owner and its name in its package. */
  private def ownerLabel(m: MemberFact, key: String): String =
    val path = if m.packageName.nonEmpty && key.startsWith(m.packageName + ".") then key.drop(m.packageName.length + 1) else key
    m.ownerKind match
      case "file"      => path
      case "anonymous" => path.split('.').dropRight(1).mkString(".") match
          case ""     => "anonymous class"
          case parent => s"anonymous class in $parent"
      case keyword => s"$keyword $path"

  private def text(
      params:    CallGraphParams,
      foci:      Vector[MemberFact],
      drawn:     Vector[MemberFact],
      truncated: Set[String],
      arrows:    Vector[Arrow],
      ids:       Map[String, String]
  ): String =
    val title = foci.map(f => plainName(f.name)) match
      case Vector()    => params.packagePrefix.fold("Call graph")(p => s"Call graph of $p")
      case Vector(one) => s"Calls of $one"
      case names       => s"Calls of ${names.init.mkString(", ")} and ${names.last}"
    val b = StringBuilder()
    b ++= s"digraph ${q(CallGraphParams.Notation)} {\n"
    b ++= s"  notation=${q(CallGraphParams.Notation)}\n"
    b ++= s"  label=${label(title)}\n"
    b ++= "  labelloc=\"t\"\n"
    for (k, v) <- params.attributes do b ++= s"  $k=${q(v)}\n"

    def node(m: MemberFact, indent: String): Unit =
      val id      = ids(m.name)
      val name    = plainName(m.name).split('.').lastOption.filter(_.nonEmpty).getOrElse(id)
      val kind    = if m.isFunction then "function" else "value"
      val marks   = (if foci.contains(m) then " focus=\"true\"" else "") + (if truncated(m.name) then " truncated=\"true\"" else "")
      val tooltip = if m.site.isEmpty then plainName(m.name) else s"${plainName(m.name)} at ${m.site}"
      b ++= s"$indent${q(id)} [label=${label(name)} kind=${q(kind)}$marks tooltip=${label(tooltip)}]\n"

    // The owner keys are unique ids of groups, except for a class and its companion object, which have one key.
    val ownerIds = uniqueIds(drawn.map(_.owner), owner => drawn.find(_.owner == owner).fold(owner)(ownerKey))
    def owners(members: Vector[MemberFact], indent: String): Unit =
      for (owner, inOwner) <- members.groupBy(_.owner).toVector.sortBy((o, _) => ownerIds(o)) do
        val first = inOwner.head
        val key   = ownerIds(owner)
        val kind  = if first.ownerKind == "file" then "file" else "type"
        b ++= s"${indent}subgraph ${q("cluster_" + key)} {\n"
        b ++= s"$indent  kind=${q(kind)}\n"
        b ++= s"$indent  label=${label(ownerLabel(first, ownerKey(first)))}\n"
        inOwner.sortBy(m => ids(m.name)).foreach(node(_, indent + "  "))
        b ++= s"$indent}\n"

    // The default package has no name, so its owners stay outside the package groups.
    val packages = drawn.groupBy(_.packageName)
    if packages.sizeIs > 1 then
      for (pkg, inPackage) <- packages.toVector.sortBy(_._1) do
        if pkg.isEmpty then owners(inPackage, "  ")
        else
          b ++= s"  subgraph ${q(s"cluster_$pkg")} {\n    kind=${q("package")}\n    label=${label(pkg)}\n"
          owners(inPackage, "    ")
          b ++= "  }\n"
    else owners(drawn, "  ")

    for a <- arrows do
      val tooltip =
        if a.site.isEmpty then ""
        else if a.count == 1 then s" tooltip=${label(a.site)}"
        else s" tooltip=${label(s"${a.count} references. The first is at ${a.site}")}"
      b ++= s"  ${q(a.tail)} -> ${q(a.head)} [kind=${q(a.kind)}$tooltip]\n"
    b ++= "}\n"
    b.toString
