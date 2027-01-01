package org.jpablo.graphexplorer.graphviz.layout

/** The search tree `in_id` of cgraph: the in-edges of one node, in the splay
  * tree of cdt (dttree.c). `agfindedge(g, t, h)` gives one edge from `t` to
  * `h`. When several edges go from `t` to `h`, gv takes the one that it comes
  * to first on the way down from the root. Thus the answer depends on each
  * earlier insertion and each earlier search, and a list cannot give it.
  *
  * The sort key of an edge is the id of its tail node, and then its own id.
  * The id of a node is the address of its name, and an address is not
  * available here. In a new gv instance the names get their addresses in the
  * order of the nodes, so `tailSeq` takes that order.
  *
  * The tree is mutable, and it has one owner: the function that makes it.
  *
  * @param tailSeq the position of the tail node of each edge, by edge index */
private[layout] final class InEdgeTree(tailSeq: Int => Int):
  import InEdgeTree.Nil
  // `link` of dttree.c: its right side is the LEFT tree and its left side is
  // the RIGHT tree. It has the index -2, and an edge has its own index.
  private val Link  = -2
  private val left  = collection.mutable.HashMap.empty[Int, Int].withDefaultValue(Nil)
  private val right = collection.mutable.HashMap.empty[Int, Int].withDefaultValue(Nil)
  private var here  = Nil

  /** Puts the edge `k` at the root. */
  def insert(k: Int): Unit =
    val (_, l, r) = descend(compareTo(k))
    left(r)  = Nil
    right(l) = Nil
    left(k)  = right(Link)
    right(k) = left(Link)
    here = k

  /** The search for the edge `k` itself (`agfindedge_by_id`). */
  def touch(k: Int): Unit = search(compareTo(k)): Unit

  /** `agfindedge`: one edge with the tail `seq`, if there is one. */
  def find(seq: Int): Option[Int] = search(x => Integer.compare(seq, tailSeq(x)))

  private def compareTo(k: Int)(x: Int): Int =
    val c = Integer.compare(tailSeq(k), tailSeq(x))
    if c != 0 then c else Integer.compare(k, x)

  private def search(cmp: Int => Int): Option[Int] =
    val (root, l, r) = descend(cmp)
    if root != Nil then
      right(l)    = left(root)
      left(r)     = right(root)
      left(root)  = right(Link)
      right(root) = left(Link)
      here = root
      Some(root)
    else
      left(r)  = Nil
      right(l) = Nil
      var last = r
      while left(last) != Nil do last = left(last)
      left(last) = right(Link)
      here = left(Link)
      None

  /** The loop `do_search` of dttree.c. It gives the node that is equal, or
    * Nil, and the ends of the LEFT tree and of the RIGHT tree. */
  private def descend(cmp: Int => Int): (Int, Int, Int) =
    left(Link)  = Nil
    right(Link) = Nil
    var root = here
    var l    = Link
    var r    = Link
    var go   = root != Nil
    def rlink(x: Int): Unit = { left(r) = x; r = x }
    def llink(x: Int): Unit = { right(l) = x; l = x }
    while go do
      val c = cmp(root)
      if c == 0 then go = false
      else
        val t = if c < 0 then left(root) else right(root)
        if t == Nil then
          if c < 0 then rlink(root) else llink(root)
          root = Nil
          go = false
        else
          val ct = cmp(t)
          if ct == 0 then
            if c < 0 then rlink(root) else llink(root)
            root = t
            go = false
          else if c < 0 && ct < 0 then
            left(root) = right(t); right(t) = root
            rlink(t); root = left(t)
          else if c < 0 then
            llink(t); rlink(root); root = right(t)
          else if ct > 0 then
            right(root) = left(t); left(t) = root
            llink(t); root = right(t)
          else
            rlink(t); llink(root); root = left(t)
          if root == Nil then go = false
    (root, l, r)

private[layout] object InEdgeTree:
  /** No edge. */
  private val Nil = -1
