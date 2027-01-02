package org.jpablo.graphexplorer.viewer.components.codeMirror

import org.jpablo.graphexplorer.viewer.state.ViewerState

import scala.scalajs.js
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods

/** One edit on its way out of the editor. `fromHistory` distinguishes a
  * keystroke from an undo/redo: the latter restores a WHOLE document, so the
  * language selector has to follow it back (see ImportOps.restoreSource).
  */
private case class EditorEdit(text: String, fromHistory: Boolean)

def CodeMirror(state: ViewerState, mods: Mods*) =
  // Create a local EventBus for debouncing text updates
  val textUpdates = new EventBus[EditorEdit]

  // Line wrapping lives in a compartment so it can be swapped by a transaction. Rebuilding
  // the EditorView instead would discard the doc's history, selection and scroll position
  // every time the toggle is pressed.
  val wrapping = new Compartment()

  // An empty array is CodeMirror's canonical "no extension".
  def wrapExtension(enabled: Boolean): Extension =
    if enabled then EditorView.lineWrapping else js.Array[Any]()

  // A locked diagram has a read-only editor. The person can still select, copy
  // and search, and the editor still shows a new text of the file.
  val readOnly = new Compartment()

  def historyKey(key0: String, action: () => Unit): KeyBinding =
    new KeyBindingSpec:
      key = key0
      run = (_: EditorView) => { action(); true }

  lazy val baseExtensions =
    js.Array[Any](
      codemirror.basicSetup,
      keymap.of(js.Array(commands.indentWithTab)),
      vizJsLangDot.dot(),
      EditorTheme.extension,
      wrapping.of(wrapExtension(state.wrapSourceLines.now())),
      readOnly.of(EditorState.readOnly.of(state.metadata.now().locked)),
      EditorView.updateListener.of(updateSource(_)),
      // Undo and redo use the history of the view (UndoOps), not the history of
      // the editor. Thus ⌘Z in the source also undoes a hide or an edit on the
      // canvas, in the order of the steps.
      Prec.highest(keymap.of(js.Array[KeyBinding](
        historyKey("Mod-z", () => state.history.undo()),
        historyKey("Mod-Shift-z", () => state.history.redo()),
        historyKey("Mod-y", () => state.history.redo())
      )))
    )

  def updateSource(update: ViewUpdate): Unit =
    if update.docChanged then
      val newText = update.state.doc.toString
      if state.sourceText.now() != newText then
        // Read off the transactions rather than tracked around the undo/redo
        // calls below, so in-editor ⌘Z (basicSetup's own history keymap, which
        // never touches undoEvent) is recognized just the same.
        val fromHistory =
          update.transactions.exists(tr => tr.isUserEvent("undo") || tr.isUserEvent("redo"))
        textUpdates.emit(EditorEdit(newText, fromHistory))

  /** Make the EditorView in the element, and connect it to the state. The
    * subscriptions use the owner of this mount, so the unmount stops them.
    */
  def mountEditor(ctx: MountContext[Div]): EditorView =
    import ctx.owner

    // Set up debounced stream that updates the state
    textUpdates.events
//      .debounce(100) // TODO: Make this configurable or dynamic.
      .foreach { edit =>
        if edit.fromHistory then state.restoreSource(edit.text)
        else state.sourceText.set(edit.text)
      }

    // Editor -> source
    val editorView = new EditorView(new EditorViewConfig {
      doc        = state.sourceText.now()
      parent     = ctx.thisNode.ref
      extensions = baseExtensions
    })

    for wrap <- state.wrapSourceLines.signal.changes do
      editorView.dispatch(new TransactionSpec {
        effects = wrapping.reconfigure(wrapExtension(wrap))
      })

    // Deferred a tick: when the panel opens with the same action, the text is still hidden here, and a hidden element
    // refuses the focus.
    for _ <- state.sourceTextFocus.events do js.timers.setTimeout(0)(editorView.focus())

    // Deferred a tick, as above. The text can also change in the same action, so the positions stay in the document.
    for span <- state.sourceTextSelection.events do
      js.timers.setTimeout(0):
        val end = editorView.state.doc.toString.length
        editorView.dispatch(new TransactionSpec {
          selection = new SelectionSpec {
            var anchor = math.min(span.start, end)
            head = math.min(span.end, end)
          }
          effects = EditorView.scrollIntoView(math.min(span.start, end), new ScrollOptions { y = "center" })
        })
        editorView.focus()

    for locked <- state.sourceLocked.changes do
      editorView.dispatch(new TransactionSpec {
        effects = readOnly.reconfigure(EditorState.readOnly.of(locked))
      })


    // Source -> editor. A small change, not a replace of the whole document: thus the cursor, the selection and the
    // scroll position stay outside the changed text. An attribute edit gives its text patch (design D2).
    for newSource <- state.sourceText.signal.distinct do
      val existingSource = editorView.state.doc.toString
      if newSource != existingSource then
        val edits = SourceChanges.between(existingSource, newSource, state.phases.textPatch(existingSource, newSource))
        editorView.dispatch(new TransactionSpec {
          changes = js.Array(edits.map(e =>
            new ChangeSpec {
              from   = e.span.start
              to     = e.span.end
              insert = e.replacement
            }
          )*)
        })

    editorView

  div(
    mods,
    // The unmount destroys the EditorView. Without `destroy`, the view keeps
    // its listeners on the window, the document and the ancestors of the
    // editor, and these keep the view and its whole document alive. Each
    // view of a diagram mounts a new editor.
    //
    // Laminar makes the subscription of the unmount callback after the mount
    // callback. The owner kills its subscriptions in the order of creation.
    // Thus the subscriptions above stop first, and no edit, undo, redo or
    // wrap change gets to a destroyed view. A later mount makes a new view.
    onMountUnmountCallbackWithState[Div, EditorView](
      mount = mountEditor,
      unmount = (_, editorView) => editorView.foreach(_.destroy())
    )
  )
