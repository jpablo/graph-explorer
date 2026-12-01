// The entry of the layout worker. Vite bundles it apart from the page (see
// layout-worker-client.js). The Scala.js program (sbt project `layoutWorker`,
// LayoutWorkerMain) answers the layout requests of the page.
import 'scalajs-layout:main.js'
