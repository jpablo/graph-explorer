package org.jpablo.graphexplorer.layoutworker

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.viewer.utils.Waits

import scala.collection.mutable.ListBuffer
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The layout worker uses each viz-js instance for one layout at most (see `LayoutWorkerMain.serve`).
  *
  * The instances are fake, and the worker writes each load and each answer in a log. Each test compares the full log,
  * because the order of the events is a part of the behavior. `RepeatedLayoutSpec` shows the effect with the real viz-js.
  *
  * The checks throw AssertionError: see `LayoutExamplesSpec`.
  */
class VizInstanceUseSpec extends FunSuite:

  private val vizEngines = List("neato", "fdp", "sfdp", "twopi", "circo", "osage", "patchwork")

  private def text(engine: String): String = s"digraph { layout=$engine; a -> b }"

  /** A text that makes [[fakeViz]] throw an exception. */
  private val throwing = "digraph { layout=neato; boom }"

  /** A viz-js instance that draws its number and its text. */
  private def fakeViz(number: Int): js.Dynamic =
    val renderFormats: js.Function3[String, js.Any, js.Any, js.Dynamic] = (dot, _, _) =>
      if dot == throwing then throw js.JavaScriptException(js.Error("unreachable"))
      js.Dynamic.literal(status = "success", output = js.Dictionary("svg" -> s"instance $number, $dot"), errors = js.Array[js.Any]())
    js.Dynamic.literal(renderFormats = renderFormats)

  private def loaded(number: Int): js.Promise[js.Dynamic] = js.Promise.resolve[js.Dynamic](fakeViz(number))

  /** A worker that writes each event in `log`. `load` gets the number of the load: 1, 2, and so on. */
  private final class LoggedWorker(load: Int => js.Promise[js.Dynamic]):
    val log           = ListBuffer.empty[String]
    private var loads = 0
    private val post: js.Function1[js.Any, Unit] = message =>
      val (id, result) = LayoutProtocol.decodeResponse(message).get
      val shown = result.fold(
        failure => s"failure, $failure",
        outputs => if outputs.output("svg").contains("</svg>") then "the dot engine" else outputs.output("svg")
      )
      log += s"answer $id: $shown"
    private val scope = js.Dynamic.literal(postMessage = post)
    LayoutWorkerMain.serve(
      scope,
      () =>
        loads += 1
        log += s"load $loads"
        load(loads)
    )

    def send(id: Int, dot: String): Unit =
      scope.onmessage(js.Dynamic.literal(data = LayoutProtocol.encodeRequest(id, LayoutRequest.of(dot, Seq("svg"), ImageDim.empty))))

    /** Compare the log with `expected`, now. */
    def checkLog(expected: String*): Unit =
      if log.toList != expected.toList then
        throw AssertionError(s"the log is:\n${log.mkString("\n")}\nand not:\n${expected.mkString("\n")}")

    /** Wait until the worker has no more work, then compare the log with `expected`. */
    def settledLog(expected: String*): Future[Unit] =
      Waits.settle(log.size >= expected.size, timeoutMs = 1000).flatMap(_ => Waits.after(20)).map(_ => checkLog(expected*))

  /** A load that waits for `finish`. */
  private final class SlowLoad(number: Int):
    private var resolve: js.Function1[js.Dynamic | js.Thenable[js.Dynamic], ?] = scala.compiletime.uninitialized
    val promise: js.Promise[js.Dynamic] = js.Promise[js.Dynamic]((resolve, _) => this.resolve = resolve)
    def finish(): Unit                  = resolve(fakeViz(number))

  test("each viz-js layout gets an instance of its own, also when the requests come before the first load ends"):
    val first  = SlowLoad(1)
    val worker = LoggedWorker(number => if number == 1 then first.promise else loaded(number))
    val ids    = vizEngines.indices.map(_ + 1)
    for (id, engine) <- ids.zip(vizEngines) do worker.send(id, text(engine))
    for
      _ <- worker.settledLog("load 1")
      _ = first.finish()
      // The load of the next instance comes after the answer.
      _ <- worker.settledLog(
        "load 1" +: ids.zip(vizEngines).flatMap((id, engine) => Seq(s"answer $id: instance $id, ${text(engine)}", s"load ${id + 1}"))*
      )
    yield ()

  test("a dot request takes no instance, and its answer comes at once, also while viz-js loads"):
    val first  = SlowLoad(1)
    val worker = LoggedWorker(number => if number == 1 then first.promise else loaded(number))
    worker.send(1, text("neato"))
    worker.send(2, text("dot"))
    worker.checkLog("load 1", "answer 2: the dot engine")
    first.finish()
    for
      _ <- worker.settledLog("load 1", "answer 2: the dot engine", s"answer 1: instance 1, ${text("neato")}", "load 2")
      _ = worker.send(3, text("dot"))
      _ <- worker.settledLog(
        "load 1",
        "answer 2: the dot engine",
        s"answer 1: instance 1, ${text("neato")}",
        "load 2",
        "answer 3: the dot engine"
      )
    yield ()

  private val noMemory = js.Error("no memory")

  for (name, failedLoad) <- List[(String, () => js.Promise[js.Dynamic])](
      "a rejected promise" -> (() => js.Promise.reject(noMemory)),
      "an exception"       -> (() => throw js.JavaScriptException(noMemory))
    )
  do
    test(s"a failed load ($name) fails only its request, and the next request gets a new load"):
      val worker = LoggedWorker(number => if number == 1 then failedLoad() else loaded(number))
      worker.send(1, text("fdp"))
      worker.send(2, text("fdp"))
      worker.settledLog(
        "load 1",
        "answer 1: failure, viz-js did not load: Error: no memory",
        "load 2",
        s"answer 2: instance 2, ${text("fdp")}",
        "load 3"
      )

  test("an exception in a layout fails only its request"):
    val worker = LoggedWorker(loaded)
    worker.send(1, throwing)
    worker.send(2, text("fdp"))
    worker.settledLog("load 1", "answer 1: failure, Error: unreachable", "load 2", s"answer 2: instance 2, ${text("fdp")}", "load 3")
