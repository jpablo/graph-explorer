---
name: gx
description: Read and change DOT and Mermaid diagram files from the command line with `gx`, the Graph Explorer CLI — list the nodes, arrows and groups of a file, set attributes, group nodes, hide and tag elements, keep a library of diagrams, and show a file in the Graph Explorer desktop app. Use whenever a task involves .dot/.gv/.mmd diagram files, asks what a diagram contains, asks to restyle or restructure one, asks to make a new diagram (a flowchart, a sequence diagram) and show it, or asks to open/visualize a graph.
license: Apache-2.0
compatibility: Requires the `gx` binary on PATH (Graph Explorer; download from https://github.com/jpablo/graph-explorer/releases). Only `gx open`, `gx select`, `gx selection` and `gx fit` need the desktop app; every other command runs headless, with no display.
---

# Driving Graph Explorer with `gx`

`gx` is one native binary. It edits a diagram file **structurally**: it parses the DOT or
Mermaid text into a graph, makes the change, and writes the file. Thus you can say
"set `fillcolor` on these three nodes" and you do not write a regex over the DOT text.

**A diagram is a file.** Each command takes the file first. The file is the only copy of
the source. There is nothing to bind or sync. When a person says "import a diagram", they
mean `gx add`: it puts the file in the library.

**The element commands read DOT and Mermaid flowcharts only.** A Mermaid file with a
`flowchart` or `graph` header is a flowchart. For a different Mermaid type (for example
`sequenceDiagram` or `classDiagram`), the element commands (`nodes`, `arrows`, `groups`,
`attrs` and each change command) stop with exit 4 and `could not parse the Mermaid
flowchart`. The library commands and the desktop commands accept the file: `add`, `tag`,
`note`, `info` and `open` work. So the exit 4 is not a problem when the task is to keep or
show the diagram. To change such a diagram, edit its text.

**Only the desktop commands need the desktop app** (`open`, `select`, `selection`, `fit`).
Do not start the desktop app to read or change a diagram.

## Before anything else

```bash
gx --version
```

If that fails, `gx` is not installed. Say so, and point at
<https://github.com/jpablo/graph-explorer/releases> (the `gx-vX.Y.Z-<platform>` asset).
Do not build it from source unless the user asks. It is a GraalVM native image, and the
build is slow.

Then, one time for each task:

```bash
gx status
```

It prints the library folder, the number of diagrams in it, and the state of the desktop.
It exits 0 also when no desktop runs.

## Make a new diagram and show it

gx makes no new file. Write the text yourself, then give the file to gx:

1. Write the file in the folder for new diagrams: `~/Documents/Graph Explorer/`, or
   `$GX_DIAGRAMS_DIR` when it is set. Use `.dot` for DOT and `.mmd` for Mermaid.
2. Put it in the library: `gx add <file>`. For a file that is already in the library, it
   prints `already in the library` and exits 0.
3. Show it: `gx open <file>`.

Do not run a read command only to check the file. For a Mermaid type that is not a
flowchart, that check stops with exit 4, and the exit 4 does not mean that the file has an
error (see above).

## Five kinds of command

| Kind | Commands | Writes | Needs a desktop |
|---|---|---|---|
| Read | `nodes`, `arrows`, `groups`, `attrs`, `export` | nothing | no |
| Change | `set`, `reset`, `group`, `ungroup`, `combine-record`, `split-record`, `transpose-record` | the **file** | no |
| Metadata | `hide`, `unhide`, `collapse`, `expand`, `tag`, `untag`, `note`, `lock`, `unlock`, `info`, `ls`, `add`, `remove` | the **library**, never the file | no |
| Extract | `extract` | a **new file** or a file that `gx extract` made, and the lock in the library | no |
| Desktop | `open`, `select`, `selection`, `fit` | nothing | **yes** |

Add `--json` to each command that prints a result. Parse the JSON, not the columns. The
columns are for people, and they can change.

## Element names

Each command names elements the way that `gx nodes`, `gx arrows` and `gx groups` print
them. **Read the names from those commands, and copy them.**

| Name | Means |
|---|---|
| `api` | the node `api` |
| `api..db` | each arrow from `api` to `db` (also in an undirected graph) |
| `api..db#2` | the second arrow from `api` to `db`, in the order that `gx arrows` prints |
| `r:f0..x`, `a..b:s` | the arrow from the cell `f0` of `r`, or the arrow that ends at the `s` side of `b` |
| `cluster_svc` | the group that the source calls `cluster_svc` (a DOT cluster, or a Mermaid subgraph id) |
| `node:x`, `group:x`, `arrow:…` | the same with a prefix. Use a prefix only when a node and a group have the same name |

An end of an arrow name can give a port, as in DOT: a cell, a compass point (`n`, `ne`,
`e`, `se`, `s`, `sw`, `w`, `nw`, `c`, `_`), or `cell:compass`. The port is the port that
Graphviz draws, thus a `tailport` or `headport` attribute counts. A cell matches each
compass point of that cell. When the ports tell apart several arrows between two nodes,
`gx arrows` prints the port form (`r:f0..x`, `r:f1..x`), not `#1` and `#2`.

Write an arrow as `api..db`, **never as `api->db`**. A shell reads `>` as a redirect, and
`gx set f.dot api->db color=red` writes a file named `db`.

A name that names nothing is exit **4**. A malformed name (for example `node:`) is exit
**1**. The message names each bad name at once:

```
gx: 'nope' names no node, arrow or group; 'api->db' names no node, arrow or group. Write an arrow as api..db. 'gx nodes', 'gx arrows' and 'gx groups' print the names.
```

## Read a diagram

```bash
gx nodes  arch.dot
gx arrows arch.dot
gx groups arch.dot
gx attrs  arch.dot api api..db cluster_svc
gx attrs  arch.dot --diagram                  # the diagram attributes: rankdir, nodesep, label
```

Real output, for a file with a cluster `cluster_svc` and two arrows:

```
$ gx arrows arch.dot
api..db   api -> db  "reads"
web..api  web -> api

$ gx arrows arch.dot --json
[
  {
    "name": "api..db",
    "ref": "arrow:api->db/0",
    "source": "api",
    "target": "db",
    "sourcePort": null,
    "targetPort": null,
    "label": "reads"
  },
  ...
]
```

`attrs` prints the attributes as the DOT writer of gx prints them. It leaves out the
internal ones (`_gvid`) and the empty ones. `attrs --diagram` takes no element. Its text
output starts with the line `(diagram)`, and its `--json` item has `"name": null`.

`gx export <file>` prints the DOT text that plain Graphviz draws as the app does: the looks
of the notation of the diagram, with no hidden element, and with each collapsed group as one
node. `--all` keeps each element. A diagram with a free layout (a `<file>.layout.json` side
file) keeps the places of its nodes. The export does not have the bend points of the arrows
or the nested group boxes, because only the app draws them. Use it to make an image with
Graphviz:

```bash
gx export types.dot | dot -Tsvg > types.svg
```

## Change a diagram

```bash
gx set   arch.dot api db fillcolor=lightblue style=filled
gx set   arch.dot api..db color=red label=          # label= removes the label
gx set   arch.dot --diagram rankdir=LR nodesep=1   # the diagram attributes; no element
gx reset arch.dot api                               # remove each attribute except the label; node [...] / edge [...] then give the values
gx group arch.dot web db --label "edge tier"        # the output names the new group
gx ungroup arch.dot cluster_svc                     # the members stay, the group goes
```

In `gx set`, an argument of the form `<name>=<value>` is an attribute. Each other argument
is an element. An empty value removes the attribute. One call can set some attributes and
remove others. With `--diagram`, `gx set` writes the diagram attributes and takes no
element. On a Mermaid flowchart, `rankdir=LR` writes `flowchart LR`. A flowchart keeps only
the direction and the title, so gx warns for each other diagram attribute.

On success, a change prints one line with the path and the new content hash. `--json`
gives `{"path": …, "hash": …, "changed": …}`. `gx group` also gives `"group"`, the name
of the new group (for example `cluster_g1`).

`gx set` (and `gx group --label`) writes each value, also a value that has no effect in the
app. For such a value, gx prints one warning on stderr, and the exit code stays 0:

```
warning: sides has no effect on a: the ellipse shape does not read the sides
warning: constraint has no effect on a..b: the Manual mode places the nodes (Arrange in Graph Explorer makes it active)
```

The app hides the row of such a value. Read the warning before you report the change as
done: change the shape or the engine, or remove the value (`sides=`). With `--json`, the
warnings are in the `warnings` list, and stderr has none. See
[commands.md](commands.md#change-a-diagram).

### ⚠️ A change is a small patch or a rewrite

| File | `set`, `reset` | `group`, `ungroup`, `combine-record`, `split-record`, `transpose-record` |
|---|---|---|
| DOT | a patch, with the exceptions below | a rewrite |
| Mermaid flowchart | a rewrite | a rewrite |

**A patch** changes only the text of the edit. All the other text stays: the comments,
`strict` and the format. For example, `gx set arch.dot a color=blue` changes only this line:

```
before:  a [color=red, label="A"];   // the a node
after:   a [color=blue, label="A"];   // the a node
```

**A rewrite** prints the whole graph again in the form of gx. In DOT, it quotes each id,
makes the indent the same, and moves each arrow into the group that owns it. In Mermaid, it
puts the groups before the nodes and the arrows, and it keeps the `%%` comments.

On a DOT file, `set` and `reset` also do a rewrite when there is no patch for the edit.
Examples:

- A node list sets the value that goes: `gx reset f.dot b` with `b, c [penwidth=2];`. This is
  also true when you name all the nodes of the list.
- An arrow statement with a subgraph or a node list makes more arrows than you name:
  `gx set f.dot a..b color=red` with `a -> {b c};`. Name all its arrows (`a..b a..c`) to get a
  patch.
- A comment is inside the text that changes: `gx reset f.dot a` with
  `a [color=red /* why */];`.

**gx refuses a rewrite that removes content**: the comments or `strict` of a DOT file, or,
for example, a `click` line with a callback in a Mermaid file ([the full
list](commands.md#change-a-diagram)). That is exit **4**, and gx writes nothing. The message
names what the rewrite removes:

```
gx: gx writes the whole file again, and that removes the comments from /path/arch.dot. Add --reformat to accept the rewrite, or change the text yourself.
```

For `set` and `reset` on a DOT file, the message also gives the reason, for example `(gx has
no small change for this edit: a node list sets penwidth of the node b)`.

**gx does each other rewrite with no refusal**, and the output does not say that it was a
rewrite. Thus:

- For a small edit to a hand-written DOT file, use `gx set` or `gx reset`. Then look at the
  diff, because an edit with no patch rewrites the file.
- **Ask the user before you add `--reformat` to a hand-written file.** Say what the message
  names. As an alternative, make the change in the text yourself. `--reformat` has no effect
  on an edit that has a patch.
- Before `group`, `ungroup` or a record command on a hand-written file, tell the user that the
  format of the whole file changes. Do the same before each change to a hand-written Mermaid
  file. When the format must stay, edit the text yourself, and use gx only to read.
- **On a file under version control, show the diff before a commit.** After a rewrite, the
  diff is mostly the new format.

A patch and a rewrite keep the line endings and the end of the file (a final newline, or
none). They keep the name and the kind of the graph: `graph MyNet { a -- b }` stays
undirected and stays `MyNet`. Each group keeps its source name: `subgraph clusterB` stays
`clusterB`. Each `id` attribute stays.

A rewrite of a DOT file also makes these changes, with no refusal and no message. Check the
diff:

- `subgraph x { cluster=true }` becomes `subgraph "cluster_x"`. The element name changes from
  `x` to `cluster_x`.
- A subgraph with no name gets a name with a number: `{b c}` becomes, for example,
  `subgraph "%1"`.

### Conflicts

gx reads the file and its hash, makes the change, and writes the file only if it still has
that hash. If a different writer changed the file in between, gx does not write it, and
the exit code is **5**:

```
gx: /path/arch.dot changed after gx read it, so gx did not write it (expected 3f2a…, found 9c1b…). Run the command again.
```

Run the command again. It reads the new file.

### A locked file

A person can lock a diagram (`gx lock <file>`). The lock tells Graph Explorer not to
write the file. An example is a file that a tool makes again.

Each change command refuses a locked file. That is exit **4**, and gx writes nothing:

```
gx: /path/arch.dot is locked, so gx did not write it. To remove the lock, run: gx unlock /path/arch.dot
```

**The lock is a decision of the user. Report the refusal, and ask before you run
`gx unlock`.** Ask also before you change the text of the file yourself. The read commands
and the metadata commands work on a locked file. `gx info <file> --json` gives `"locked"`.

## Make a diagram from code (extracted diagrams)

`gx extract` writes a diagram from the compiler data of a code base. The first notation is
the type hierarchy of a Scala project, from its SemanticDB:

```bash
# The project must write SemanticDB. For sbt, one time:
sbt --client "set ThisBuild / semanticdbEnabled := true; compile"

gx extract types.dot --notation type-hierarchy \
  --semanticdb target/out/jvm/scala-3.7.1/shared/meta --package org.example.model
gx extract types.dot                    # later: run again, with the parameters in the file
gx extract types.dot --focus Shape      # a flag replaces the parameter in the file
gx extract types.dot --focus ""         # an empty value removes the parameter from the file
```

- `--semanticdb` is the folder that holds `META-INF/semanticdb`. sbt 2 writes it next to the
  classes of each module (`.../<module>/meta`).
- `--package P` keeps the types of the package `P`. `--focus T` keeps the type `T`, its
  ancestors and its descendants (a full name, or a simple name that one type has).
- gx looks up a simple focus name in the package of the view first, and then in all the
  types. A class and its companion object have one name: the name gives the class, and
  `<name>.type` gives the object.
- An empty `--focus ""` or `--package ""` removes the parameter from the file. The view then
  has no focus, or all the packages.
- The file keeps the parameters in graph attributes (`gx_extract`, `gx_semanticdb`,
  `gx_package`, `gx_focus`), so a run needs only the file.
- The library locks the file, so each change command refuses it. `gx extract` writes it again,
  because the lock says that a person must not edit it. **gx extract writes only a new file
  or a file that it made.** Do not edit an extracted file: hide, tag, or note it instead (the
  metadata stays after each run).
- The view does not draw a type with no arrow. The output counts it (`isolated`).

The second notation is the call graph of a Scala 3 project, from its TASTy files. The extract
starts a TASTy inspector with `scala-cli`, so `scala-cli` must be on the PATH:

```bash
# The class path of the project, one time after a change of the dependencies. With sbt 1:
sbt -batch "export core/Compile/fullClasspath" | tail -1 > classpath.txt

gx extract calls.dot --notation call-graph \
  --tasty core/target/scala-3.7.1/classes --classpath classpath.txt --focus SessionState.evolve
gx extract calls.dot                    # later, after a compile: run again
gx extract calls.dot --callers 2 --callees 0
gx extract calls.dot --focus evolve,decide   # two foci in one view
```

- `--tasty` takes one or more class folders, with the path separator between them (`a:b`).
- The default view is the focus, all its callers, and its direct callees. `--callers N` and
  `--callees N` change the depths (`all` for no limit). A member at the end of a depth with
  more callers or callees has the mark `⋯` after its name.
- The app draws the callers of the focus in blue and the callees in amber. The color gets lighter
  with the distance. Each node shows its type above its name.
- More than four overrides of one method draw as one node, "N overrides". The person opens it in
  the app. `gx export` draws the stacks as the app does, and `gx export --all` draws each override.
- The person can turn on "Columns" in the app. Then each member is in the column of its distance from
  the focus, and the drawing leaves out the calls on no shortest way. `gx export` also leaves them out,
  and a note tells how many. `gx arrows` and the other commands still see each arrow, and so does `--all`.
- The focus is an id or the end of a name (`evolve`, `SessionState.evolve`). When two members
  have the name, the error lists them: give more of the name.
- `--focus` takes more members, with a comma between them (`--focus evolve,decide`). The view
  has each focus with its callers and its callees, and each arrow between these members. Use
  it to see the callers that two members share.
- See `commands.md` for the ids, the class path of an sbt 2 build, and the errors.

## Remember about a diagram (metadata)

The library keeps metadata about diagram files: tags, notes, hidden elements, collapsed
groups and the lock. **A metadata command never changes the file.** Thus a file that a
tool generates again keeps its hidden elements and its collapsed groups.

```bash
gx hide     arch.dot web web..api
gx unhide   arch.dot web               # or --all
gx collapse arch.dot cluster_svc
gx expand   arch.dot --all
gx tag      arch.dot infra draft
gx untag    arch.dot draft
gx note     arch.dot "owned by the platform team"     # or --stdin, or --clear
gx lock     arch.dot                   # each change command now refuses the file
gx unlock   arch.dot
gx info     arch.dot --json
gx ls --tag infra --json
gx add      arch.dot other.mmd         # put files in the library
gx remove   arch.dot                   # take it out; the file stays
```

- A command that adds metadata (`hide`, `collapse`, `tag`, `note <text>`, `lock`, `add`)
  puts the file in the library when it is not there yet. The file must exist.
- A command that removes metadata (`unhide`, `expand`, `untag`, `note --clear`, `unlock`)
  on a file that is not in the library does nothing, and exits 0.
- `info` prints `path`, `inLibrary`, `tags`, `notes`, `hidden`, `collapsed`,
  `autoDetectFormat`, `location`, `extractor`, `renderer` and `locked`. It prints the
  hidden elements and the collapsed groups with their names. When the file does not parse,
  it prints them as refs (`node:api`).
- `location` is the canonical `file:` URI of the file. `extractor` (`dot` or `mermaid`) and
  `renderer` (`graphviz` or `mermaid`) are the parts that the user selected for the
  diagram. They are `null` when the user selected none. `locked` is `true` after `gx lock`.
- `ls` marks an entry whose file is missing with `missing` (`"missing": true` in JSON). The
  entry stays until a person removes it.
- The library finds a file by its canonical path. **A rename or a move of the file loses
  its metadata.**
- To unhide an element that the file no longer has, give its ref, for example
  `gx unhide arch.dot node:old`, or use `--all`.

## Show it to the user (the desktop app)

```bash
gx open      arch.dot
gx select    arch.dot api api..db
gx selection --json
gx fit       arch.dot
```

These are the only commands that need the desktop app. With no desktop, they exit **2**
and say so. That is not a failure of the task: report it, and continue with the headless
work. A desktop with no diagram on the screen also gives exit 2.

gx does not tell you if the desktop drew the diagram. `gx open` prints only `showing
<file>` (with `--json`: `{path, focused}`), and exit 0 means that the desktop got the file. A syntax error of the diagram
shows in the app, not in gx. Tell the user what you opened, and ask them to say if the app
shows an error. Do not take control of the screen to look at it.

`gx select` and `gx fit` name their file. When the window shows a different diagram, the
desktop refuses the command (exit **4**), and the message names the diagram on the screen.
Run `gx open <file>` first, then run the command again. `gx selection` prints the path of
the diagram on the screen with the names of the selected elements.

## Boards

A board file (`.gxboard`) shows many diagrams on one canvas. It is JSON, and each item
names the file of a diagram, relative to the board file. A board has no elements.

- `gx open plan.gxboard` shows the board, and `gx fit plan.gxboard` fits it to the window.
- The library commands (`add`, `remove`, `tag`, `untag`, `note`, `info`) take a board.
  `gx ls` marks it with `board` (`"kind": "board"` in JSON).
- Each command that reads elements (`nodes`, `set`, `hide`, `select`, …) refuses a board
  with exit 4. Give it the file of a diagram on the board.
- `gx lock` refuses a board with exit 4, because the desktop does not read a lock for a
  board.
- With a board on the screen, `gx select <file>` is refused (exit 4), and the message names
  the board. Run `gx open <file>` for that diagram, then run the command again.

## Gotchas

- `gx watch <file>... --json` prints one JSON line for each change of a file, and it does
  not stop. Run it in the background and read its output.
- The library is in `~/.graph-explorer/library/metadata/`. `$GX_HOME` moves it. The
  folder for new diagrams is `~/Documents/Graph Explorer/`, and `$GX_DIAGRAMS_DIR` moves it.
  `$GX_HOME` does **not** move that folder: set both for a test.
- The first library command after an upgrade moves the old library to the new store, one
  time, and reports to stderr. It never writes over a file. The old records stay.
- A path can be refused by the policy (exit 4). **Do not work around a refusal**: do not
  copy the file to a different place, and do not change the environment. Report it.
- An old command (`import`, `get`, `bind`, `sync`, `run`, `view`, …) exits 1 with one line
  that names its replacement.
- `gx skill` prints where this skill is, pinned to the binary that runs. Read it again
  after an upgrade of gx: the commands are versioned API.

## More

- Each command, its flags, its output, and the exit codes: [commands.md](commands.md).
  Load it before a command whose flags or output you do not know.
