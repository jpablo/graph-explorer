.PHONY: setup dev-compile dev-serve test build \
        desktop-build desktop-run desktop-dev gx-build gx-status gx-watch

DESKTOP_BIN  := desktop/src-tauri/target/release/graph-explorer-desktop
GX           := gx-cli/target/gx
CONTROL_FILE := $(HOME)/.graph-explorer/runtime/control.json

setup:
	npm install

# The page and the layout worker are two programs (see `layoutWorker` in
# build.sbt). A watch of the viewer alone leaves an old worker after a change in
# graphviz/. A change in viewer/ still compiles only the viewer.
dev-compile:
	sbt "~all viewer/fastLinkJS layoutWorker/fastLinkJS"

dev-serve:
	npm run dev

test:
	sbt testFull

build:
	sbt "viewer/fullLinkJS"
	npm run build

# --- desktop app (graph-explorer-desktop + gx) ---------------------------
#
# These shell out to the script rather than inlining the steps: the build
# cannot run from inside sbt (vite resolves scalajs: imports by shelling back
# into sbt, which deadlocks against the task waiting for it), and the script is
# also what keeps the local build in step with release-binaries.yml.

desktop-build:
	./scripts/build-local-capabilities-release.sh

# Build, then run it in the foreground so stderr is visible and Ctrl-C quits.
# Any already-running instance is stopped first: two desktops both write
# ~/.graph-explorer/runtime/control.json, so the second silently steals `gx`
# from the first and you end up driving a window you are not looking at.
#
# The pid comes from the control file, not from `pkill -f`: this runs inside a
# shell whose own command line contains the pattern, so a -f match can kill the
# recipe's shell instead of the app.
desktop-run: desktop-build
	@pid=$$(sed -n 's/.*"pid"[^0-9]*\([0-9][0-9]*\).*/\1/p' "$(CONTROL_FILE)" 2>/dev/null); \
	if [ -n "$$pid" ] && kill -0 "$$pid" 2>/dev/null; then \
		echo "stopping the running desktop instance (pid $$pid)"; \
		kill "$$pid"; \
	fi
	$(DESKTOP_BIN)

# Live-reload desktop window: Tauri dev mode against the vite dev server.
# Run dev-compile and dev-serve first. The script finds the vite port, because
# other projects often hold 5173. Override with DEV_URL=http://localhost:NNNN.
# Set GX_HOME to keep `gx` away from a release desktop that runs at the same time.
desktop-dev:
	./scripts/desktop-dev.sh

# --- gx ------------------------------------------------------------------
#
# gx is Scala compiled by GraalVM native-image (D2), not cargo. It no longer
# needs a running desktop for anything except `gx open`, so these targets do not
# depend on desktop-build.

gx-build:
	./scripts/build-gx.sh

gx-status:
	@test -x $(GX) || { echo "gx is not built yet — run: make gx-build" >&2; exit 2; }
	@$(GX) status

# make gx-watch FILE=path/to/diagram.dot
#
# Streams changes to stdout. Under v1 this registered a watch with the desktop
# so the UI followed the file; pushing into a running UI comes back with the
# control channel in P5.
gx-watch:
	@test -n "$(FILE)" || { echo "usage: make gx-watch FILE=path/to/diagram.dot" >&2; exit 2; }
	@test -x $(GX) || { echo "gx is not built yet — run: make gx-build" >&2; exit 2; }
	@$(GX) watch "$(FILE)" --json
