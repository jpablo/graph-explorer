package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.layout.{Concentrate, GraphMemo, LayoutNode, Order, SamePort, XCoord}
import org.jpablo.graphexplorer.graphviz.model.RGraph
import org.jpablo.graphexplorer.graphviz.units.Length.Pt

import java.lang.management.ManagementFactory
import java.util.concurrent.{Callable, CyclicBarrier, Executors, TimeUnit}

/** Law: the picture of a graph does not depend on the drawings of other threads.
  *
  * The layout stages keep their last result in module-level memos ([[GraphMemo]]). All threads use the same memos, and
  * each drawing clears them when it ends. Thus a stage can find a result at one read and not at the next read.
  */
class ConcurrentRenderSpec extends FunSuite:

  private val Threads = 4
  private val Rounds  = 3

  private val files: Vector[String] =
    OracleHarness.corpusNames.toVector.filter(n => OracleHarness.corpusSource(n).length < 4000)

  /** The files that gave a wrong picture with four threads, when a stage compared two memo results by reference. The
    * stage was XCoord for the first four files, and Spline with SamePort for the last one.
    */
  private val sensitive: Vector[String] =
    Vector(
      "419-cluster-out-order",
      "422-cluster-two-cycle",
      "423-cluster-flat-two-cycle",
      "443-cross-cluster-role-ports",
      "469-samehead-concentrate"
    )

  /** A deadlock must not keep the JVM of the tests alive. */
  private def daemon(r: Runnable): Thread =
    val t = Thread(r)
    t.setDaemon(true)
    t

  private def isBlocked(t: Thread): Boolean = t.getState.name == "BLOCKED"

  // This test needs no threads. It makes the order of reads that two threads make by chance: the memo of
  // `Concentrate.result` has the graph, and the memo of `Order.order` has a different graph.
  test("the x-coordinates do not change when a different graph is in the memo of Order"):
    val other = OracleHarness.corpusGraph("01-minimal")
    def xs(n: String, before: RGraph => Unit): Map[LayoutNode, Pt] =
      val g = OracleHarness.corpusGraph(n)
      GraphMemo.clearAll()
      before(g)
      XCoord.xAll(g)
    val changed = files.filter: n =>
      val alone = xs(n, _ => ())
      val mixed = xs(n, g => { Concentrate.result(g); Order.order(other): Unit })
      alone != mixed
    assertEquals(changed, Vector.empty[String])

  // Spline finds the port of a fast edge by reference. Thus the groups must hold the fast edges that Spline has.
  test("SamePort gives the fast edges of its caller, also after a clear of the memos"):
    val g    = OracleHarness.corpusGraph("469-samehead-concentrate")
    val fast = Concentrate.fast(g)
    def merged: Vector[Concentrate.FE] = SamePort.groups(g, fast).flatMap(_.merged)
    val before = merged
    GraphMemo.clearAll()
    assert(before.nonEmpty)
    assertEquals(merged, before)

  // The first use of a layout object registers its memos, and it can occur while the thread computes a different memo.
  // If `clearAll` holds the lock of the list while it waits for that memo, the two threads wait for each other.
  // The test looks at the locks and does not make that deadlock, because a deadlock also stops all later tests.
  test("clearAll holds no lock while it waits for a memo"):
    val memo    = GraphMemo[Vector[String]]()
    val cleaner = daemon(() => GraphMemo.clearAll())
    cleaner.setName("ConcurrentRenderSpec-cleaner")
    // The name finds the thread. CI has Java 17, which has no `Thread.threadId`, and `Thread.getId` is deprecated later.
    def info = ManagementFactory.getThreadMXBean
      .dumpAllThreads(true, false)
      .find(_.getThreadName == cleaner.getName)
      .getOrElse(fail("the thread of clearAll does not run"))
    val held = memo(OracleHarness.corpusGraph("01-minimal")):
      cleaner.start()
      val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
      while !isBlocked(cleaner) && System.nanoTime() < end do Thread.sleep(1)
      assert(isBlocked(cleaner), "clearAll does not wait for the memo: this test examines nothing")
      info.getLockedMonitors.toVector.map(_.getClassName)
    cleaner.join(10000)
    assertEquals(held, Vector.empty[String])

  test("several threads give the same SVG as one thread"):
    // A sample of the files keeps this test at some seconds. Runs of all the files found no other sensitive file.
    val sample  = (sensitive ++ files.indices.by(10).map(files)).distinct.sorted
    val sources = sample.map(n => (n, OracleHarness.corpusSource(n), OracleHarness.corpusImages(n)))
    def svg(text: String, images: html.ImageDim.Table): String =
      val r = Graphviz.renderFormats(text, Seq("svg"), images)
      r.output.getOrElse("svg", fail(s"no SVG: ${r.errors}"))
    val alone = sources.map((n, text, images) => n -> svg(text, images)).toMap

    val pool  = Executors.newFixedThreadPool(Threads, daemon(_))
    val start = CyclicBarrier(Threads)
    try
      val runs = Vector.tabulate(Threads): t =>
        // Each thread starts at a different file. Thus the threads draw different graphs at the same time.
        val (before, from) = sources.splitAt(t * sources.size / Threads)
        pool.submit(new Callable[Vector[String]]:
          def call(): Vector[String] =
            start.await(10, TimeUnit.SECONDS)
            Vector.fill(Rounds)(from ++ before).flatten
              .collect { case (n, text, images) if svg(text, images) != alone(n) => n })
      val wrong = runs.flatMap(_.get(20, TimeUnit.SECONDS))
      assertEquals(wrong.distinct.sorted, Vector.empty[String], s"${wrong.size} wrong drawings")
    finally pool.shutdownNow(): Unit

end ConcurrentRenderSpec
