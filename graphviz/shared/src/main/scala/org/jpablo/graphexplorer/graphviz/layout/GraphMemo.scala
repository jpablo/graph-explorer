package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.RGraph

/** Identity cache of the last two graphs for the pure, expensive per-graph layout stages.
  *
  * `Graphviz.renderFormats` emits dot_json/json0/svg — and each internally
  * calls `Output.bbox` + `Spline` — on the **same** `RGraph` instance, so the
  * NS/mincross/spline stages were recomputed ~7×. Keying a last-result cache
  * by reference (`eq`) collapses that to 1× with no signature changes.
  *
  * The cache holds two graphs, because one drawing can need two: the graph, and
  * the copy that [[FillRanks]] makes of it. With one entry, each of the two
  * pushes out the other, and a stage runs many times.
  *
  * Contract with more than one thread: all threads share the memos. The
  * functions are pure, and the compute is inside `synchronized`, so the value
  * is always right for the graph. But a different thread can replace or clear
  * the memo between two reads. Then two reads for one graph give two different
  * instances with equal content. Thus a caller must not compare results by
  * reference (`eq`).
  *
  * On Scala.js (one thread) `synchronized` is a no-op. The layout of two graphs is
  * retained — and since every `renderFormats` call parses a fresh
  * `RGraph` (no cross-call hit is possible), the facade calls [[GraphMemo.clearAll]]
  * when it finishes so the last graph's layout doesn't stay pinned for the
  * life of a long-lived (browser) session.
  */
private[graphviz] final class GraphMemo[V]:
  private var key:   RGraph = null
  private var value: V      = null.asInstanceOf[V]
  // The entry that was the newest one before (`key`, `value`).
  private var olderKey:   RGraph = null
  private var olderValue: V      = null.asInstanceOf[V]
  // Registered LAST, not first: `register` publishes `this` to a module-level
  // buffer whose only consumer (`clearAll`) writes the fields, so handing it
  // over before they exist is a leak of a half-built object — harmless today
  // (the instances are singletons built at class-init, and Scala.js is
  // single-threaded) but exactly what -Wsafe-init is for.
  def apply(g: RGraph)(compute: => V): V = synchronized {
    if g eq key then value
    else
      // `compute` can use this memo for a different graph. Thus the newest
      // entry becomes the older one only after it.
      val v = if g eq olderKey then olderValue else compute
      olderKey = key; olderValue = value
      key = g; value = v
      v
  }
  private[layout] def clear(): Unit = synchronized {
    key = null; value = null.asInstanceOf[V]
    olderKey = null; olderValue = null.asInstanceOf[V]
  }
  GraphMemo.register(this)

private[graphviz] object GraphMemo:
  // The instances are a fixed set of module-level singletons (one per layout
  // stage), registered once at class-init time.
  private val instances = scala.collection.mutable.ArrayBuffer.empty[GraphMemo[?]]
  private def register(m: GraphMemo[?]): Unit = synchronized { instances += m }
  /** Drop every stage's retained graph + result (see class doc).
    *
    * It copies the list under the object lock, and clears each memo outside
    * that lock. `clear` waits for a thread that computes in the memo. That
    * thread can load a layout object for the first time, and then `register`
    * needs the object lock. A lock held here would thus cause a deadlock. */
  def clearAll(): Unit =
    val all = synchronized(instances.toVector)
    all.foreach(_.clear())
