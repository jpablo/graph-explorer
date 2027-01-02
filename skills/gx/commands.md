# `gx` command reference

Each command, what it takes, and what it gives. The command names and the JSON keys are
API. A change to them is a change of version.

Each command takes the diagram FILE first. gx resolves the path against the working
directory, checks it with the policy (see "The sandbox" below), and makes it canonical
(symlinks resolved, one spelling for each file). Each path in an output is canonical.

Element names (`api`, `api..db`, `api..db#2`, `cluster_svc`, `node:x`) come from
`gx nodes`, `gx arrows` and `gx groups`. See the "Element names" section of
[SKILL.md](SKILL.md).

`--` ends the flags. Each word after it is an argument, also when it starts with `--`:
`gx note f.dot -- --draft`.

## Read a diagram

These parse the file and write nothing.

| Command | Text output | `--json` |
|---|---|---|
| `gx nodes <file>` | `name  "label"` | `[{name, ref, label}]` |
| `gx arrows <file>` | `name  source -> target  "label"` | `[{name, ref, source, target, sourcePort, targetPort, label}]` |
| `gx groups <file>` | `name  "label"  (in parent)` | `[{name, ref, label, parent}]` |
| `gx attrs <file> <element>...` | the name, then `  key=value` lines | `[{name, ref, attributes: {key: value}, inherited: {key: {statement, group}}}]` |
| `gx attrs <file> --diagram` | `(diagram)`, then `  key=value` lines | `[{name: null, ref: null, attributes: {key: value}}]` |
| `gx export <file> [--all]` | the DOT text that plain Graphviz draws as the app does | (none) |

- The order is the order of the source. Arrows come in the order that Graphviz numbers
  them (by their tail node).
- `gx arrows` shows each end with the port that Graphviz draws: `r:f1:s -> y`. The JSON
  gives the port in `sourcePort` and `targetPort` (`"f1:s"`), or `null` when the end has
  no port.
- `label` and `parent` are `null` when there is none. `source`, `target` and `parent` are
  element names.
- `ref` is the element in the ref spelling (`node:api`, `arrow:api->db/0`, `group:svc`).
- `attrs` gives the attributes as the DOT writer prints them. It leaves out `_gvid` and the
  other internal attributes, empty values, and group attributes that have their default.
- `inherited` names each attribute of `attributes` whose value comes from a `node [...]` or an
  `edge [...]` statement of a DOT file. `statement` is `node` or `edge`. `group` is the name of
  the group with the statement, or `null` for the diagram. `gx set f a color=` changes nothing
  for such an attribute.
- `attrs --diagram` gives the diagram (graph) attributes: `rankdir`, `nodesep`, `label`.
  It takes no element: `--diagram` with an element is exit 1.
- `export` prints the diagram with the looks of its notation (ADR 0006), so plain Graphviz
  draws what the app draws: `gx export types.dot | dot -Tsvg > types.svg`. It leaves out the
  hidden elements and draws each collapsed group as one node, as the app does. `--all` keeps
  each element of the file. An attribute in the source wins over a look. A Mermaid file is
  exit 4, because the export is DOT. It works on a locked file.
- When the person turned on "Columns" for a call graph, the export leaves out the calls on no
  shortest way to or from the focus. A note on stderr tells how many. `--all` keeps them.
- A diagram with a free layout (ADR 0004) keeps the places of its nodes in the export: each
  node with a place gets `pos="x,y!"`, and the graph gets `layout=neato`. gx reads the side
  file `<file name>.layout.json` (`arch.dot.layout.json`). An older build wrote
  `<base name>.layout.json` (`arch.layout.json`). gx reads that file only when the new file
  does not exist and no other diagram file of the folder has the same base name. A side file
  that gx cannot read is a warning on stderr, and the export then has no layout. The export
  does not have the bend points of the arrows or the nested group boxes, because only the
  app draws them.

## Change a diagram

These write the file. Each one takes `--json` and `--reformat`.

| Command | Takes |
|---|---|
| `gx set <file> <element>... <name>=<value>...` | each kind of element. `<name>=` (empty value) removes the attribute |
| `gx set <file> --diagram <name>=<value>...` | no element. It writes the diagram attributes (`rankdir`, `nodesep`, `label`). `crossings=gap` is an attribute of Graph Explorer: where two arrows cross, the lower arrow gets a gap. Its options are `gapwidth` (1 to 10 points, the default is 3), `gapopacity` (0 is an empty gap, 1 is no gap) and `gapgroups=true` (the border of a group gets a gap below an arrow). `fan=true` gives new paths to the arrows of a node that cross each other (only with the layout `dot`) |
| `gx reset <file> <element>...` | each kind. It removes each attribute except the label and the `key` of an arrow. In a DOT file, the element then has the values of the `node [...]` and `edge [...]` statements |
| `gx group <file> <element>... [--label L]` | nodes and groups. It makes a new group around them |
| `gx ungroup <file> <group>...` | groups. The members move to the parent of the group, and the group goes |
| `gx combine-record <file> <node>...` | two or more nodes in the same group. It makes one record node |
| `gx split-record <file> <node>` | one record node (shape `record` or `Mrecord`) |
| `gx transpose-record <file> <node>` | one record node |

- In `set`, an argument that matches `^[A-Za-z_][A-Za-z0-9_]*=` is an attribute, and each
  other argument is an element. A value can contain `=`. Give each attribute one time. A
  `set` with no element or with no attribute is exit 1. gx refuses an attribute whose name
  starts with `_` (exit 1). The reader uses these names for its own data, for example `_gvid`.
- `set --diagram` with an element, or with no attribute, is exit 1. On a Mermaid flowchart,
  `rankdir` writes the direction (`flowchart LR`). The flowchart keeps only the direction
  and the title: gx writes the file, the value goes, and gx warns with the reason
  "A Mermaid flowchart does not keep this setting."
- An element of the wrong kind is exit 4: `gx: ungroup takes groups; 'api' is a node`.
- **Patch or rewrite:** `set` and `reset` on a DOT file write a small patch, and all the other
  text stays. Each other change, and each change to a Mermaid flowchart, prints the whole file
  again. See "A change is a small patch or a rewrite" in [SKILL.md](SKILL.md) for the
  exceptions and for when to ask the user.
  - A patch writes a new value in the statement of the element: `a;` becomes `a [color=red];`.
    A node with no statement of its own gets one at the end of the graph, for example when the
    file has only `a -> b;` or `a, b [color=red];`.
  - A patch for one arrow of a chain splits the chain: with `color=blue` on `a..b`,
    `a -> b -> c;` becomes `a -> b [color=blue]; b -> c;`.
- **Output:** one line, `<path>  <hash>`. When the change gives the same text, gx writes
  nothing and adds `unchanged`. `gx group` adds `group <name>`. The output does not say if gx
  wrote a patch or the whole file. When a Mermaid file is not in the form of gx, a `set` of the
  value that the element has already also rewrites the file.
  `--json`: `{"path": …, "hash": …, "changed": true|false}`, and `"group": …` for `gx group`.
  `gx set` and `gx group` also give `"warnings": […]` (see below).
- **Warnings (ADR 0005):** after `gx set`, gx finds each written value that has no effect in
  the app, and prints one line on stderr for it. The exit code stays 0, and the file keeps
  the value. `gx group --label` does the same for the label of the new group.
  `warning: <attribute> has no effect on <element>: <reason> (<hint>)`. Examples:
  `warning: sides has no effect on a: the ellipse shape does not read the sides`,
  `warning: constraint has no effect on a..b: the Spring model engine does not read the constraint (it applies with layout=dot)`.
  - The context is the context of the app: the language of the file, the engine
    (`layout`), the Manual mode (the layout side file `<file>.layout.json`), the renderer
    that the library entry selects (`gx info`), the kind of the element, its shape, and its
    other values. The rules are the rules of the panels of the app: a value with a warning
    is a value whose row the app hides.
  - A value with no rule in the app gives no warning (for example `tooltip`). An empty value
    (a removal) gives no warning. Each part of `style` (`rounded`, `dashed`, `invis`) has
    its own warning.
  - The hint: `Arrange in Graph Explorer makes it active` (the Manual mode suspends the
    value), `it applies with layout=dot or …` (another engine reads it), `it applies with
    Graphviz` (Mermaid does not draw it). A value that the element does not read has no
    hint: remove it, or change the shape.
  - A diagram attribute (`set --diagram`) has no element. Its line has no `on <element>`:
    `warning: rankdir has no effect: the Manual mode places the nodes (Arrange in Graph Explorer makes it active)`.
    In `--json`, its `element` and `ref` are `null`.
  - `--json`: no warning on stderr. Each warning is an object in `warnings`:
    `{"attribute", "value", "element", "ref", "reason", "fix", "hint"}`. `value` is the
    value that the rule reads (one part of `style`). `reason` is a sentence. `fix` is one of
    `remove-value`, `arrange`, `change-engine`, `leave-3d`, `hide`. `hint` is `null` when
    there is none. The list is empty when each value has an effect.
- **Refusal:** a rewrite that removes content that the graph does not keep is exit 4, and gx
  writes nothing. The message names the content. `--reformat` accepts the rewrite. Ask the user
  before you add it to a hand-written file. A patch removes no such content, so it needs no
  `--reformat`, and the flag does not change it.
  - DOT: the comments and the `strict` keyword.
  - A rewrite of a DOT file keeps the `node [...]` and the `edge [...]` statements.
  - Mermaid: the `%%{…}%%` directives, the `#` comments and the keys of the front matter, the
    `click` lines with a callback, `accTitle`/`accDescr`, and the icon of a node (`icon:` in
    `@{ … }`). The next item gives the exceptions.
  - A rewrite of a Mermaid file keeps the `%%` comments, an `init` directive with a JSON
    object, the `title` of the front matter, a `click` line with a link, and the `direction`
    lines in subgraphs. Thus gx does not refuse a file that has only these.
- **Conflict:** gx writes the file only if it has the hash that gx read. Else it writes
  nothing, and the exit code is 5. Run the command again.
- **Lock:** a change to a locked file (`gx lock`) is exit 4, and gx writes nothing. This
  check comes after the read of the file and before the check of the element names. Thus it
  applies also to a change that gives the same text. The message is one line:
  `gx: <path> is locked, so gx did not write it. To remove the lock, run: gx unlock <path>`.
  A file with no library entry is not locked. When gx cannot read the entry of the file, it
  writes nothing, and the exit code is 6.
- A write keeps the line endings of the file (LF or CRLF) and its end (a final newline, or
  none). A rewrite leaves out an empty label on an arrow or on the graph, because that is the
  default of Graphviz.
- A new group gets the name `cluster_<id>` in DOT (for example `cluster_g1`). A group from
  the source keeps its source name (`clusterB`, `cluster01`, `cluster_svc`), with one
  exception: in a rewrite, `subgraph x { cluster=true }` becomes `cluster_x`.
- Each subgraph is a different group. When the names of two subgraphs give one id
  (`clusterB` and `cluster_B` both give `B`), the second group gets the id `B_2`
  (`group:B_2`). Two subgraphs with the same name in the same parent are one group, as in
  Graphviz, and a rewrite prints one subgraph with the members of both.

## Metadata

These write the library entry of the file, and never the file. The library is in
`$GX_HOME/library/metadata/` (default `~/.graph-explorer/library/metadata/`): one JSON
file for each diagram, found by the canonical path of the diagram.

| Command | Notes |
|---|---|
| `gx hide <file> <element>...` | each kind of element. The file must parse |
| `gx unhide <file> (<element>... \| --all)` | not both, not neither |
| `gx collapse <file> <group>...` | groups only |
| `gx expand <file> (<group>... \| --all)` | not both, not neither |
| `gx tag <file> <tag>...` | the tags keep their order, with no duplicates |
| `gx untag <file> <tag>...` | |
| `gx note <file> (<text> \| --stdin \| --clear)` | exactly one. One `<text>`: put it in quotes. `--stdin` removes the last line endings |
| `gx lock <file>` | exactly one file. After it, each change command refuses the file |
| `gx unlock <file>` | exactly one file. It removes the lock |
| `gx info <file>` | the metadata of one file |
| `gx ls [--tag T]` | each entry, or each entry with the tag `T` |
| `gx add <file>...` | put files in the library. A file that does not exist is exit 4, and gx adds none of the files |
| `gx remove <file>...` | take files out of the library. The files stay. It works on a missing file too |

- A command that adds metadata (`hide`, `collapse`, `tag`, `note <text>`, `lock`, `add`)
  makes the entry when there is none. The file must exist (else exit 4).
- A command that removes metadata (`unhide`, `expand`, `untag`, `note --clear`, `unlock`)
  on a file with no entry does nothing and exits 0. It prints
  `not in the library; nothing to change`.
- The lock stops only the change commands. The read commands and the metadata commands
  work on a locked file. The lock is in the library entry, so the desktop app reads the
  same lock.
- gx stores the elements in the ref spelling (`node:api`, `group:svc`). `info` prints them
  as names when the file parses, else as refs. `unhide` and `expand` take a ref of an
  element that the file no longer has.
- **Output** of `hide`, `unhide`, `collapse`, `expand`, `tag`, `untag`, `note`, `lock`,
  `unlock`: one line, `<path>  <field>: <value>` (for example `<path>  locked: true`).
  `--json`: the same object as `gx info --json`.
- `gx info --json`: `{"path", "inLibrary", "tags", "notes", "hidden", "collapsed",
  "autoDetectFormat", "location", "extractor", "renderer", "locked"}`, in this order.
  - `autoDetectFormat` is `null` when it is not set.
  - `location` is always a string: the canonical `file:` URI of the file, for example
    `file:///w/arch.dot`.
  - `extractor` is the extractor that the user selected (`dot` or `mermaid`), or `null`.
    `renderer` is the renderer that the user selected (`graphviz` or `mermaid`), or `null`.
    With no extractor, the app finds it from the content of the file, or else from the
    name of the file. With no renderer, the app uses the renderer of the language of the
    source. A newer app can store an id that is not in this list.
  - `locked` is a boolean.
  - On a file that is not in the library, `inLibrary` is `false`, `path` and `location` are
    set, `locked` is `false`, and the other fields are empty or `null`.
  - In the text output, an empty value is `(none)` and a `null` is `(not set)`.
  - On a file that does not exist and has no entry, `info` is exit 4.
- `gx ls`: one line for each entry, `<path>  board  tags: a, b  missing`. `board` marks a
  board file (`.gxboard`). `--json`: `[{"path", "kind", "tags", "missing"}]`, where `kind`
  is `diagram` or `board`. An empty library prints `(no diagrams)`, or `[]`.
- A board file has no elements. Each command that reads elements (the read, change,
  `hide`, `unhide`, `collapse`, `expand` and `select` commands) refuses it with exit 4, and
  so does `gx lock`. The other library commands, `gx open` and `gx fit` take it.
- `gx add --json`: `[{"path", "added"}]`. `gx remove --json`: `[{"path", "removed"}]`.

### The one-time migration

The first command that reads or writes the library (`status`, `ls`, `info`, `add`,
`remove`, and the metadata commands) moves an old library (`library/diagrams/`) to the
metadata store, when `metadata/` does not exist. It reports each step to stderr. It never
writes over a file, and the old records stay unchanged. A record with no file gets a new
file in `$GX_DIAGRAMS_DIR` (default `~/Documents/Graph Explorer/`). A read or change
command does not run it.

## Extract

`gx extract` writes an extracted diagram: a DOT file in a notation, from the compiler data of
a code base. The library locks the file. Each run writes the whole file again.

| Command | Notes |
|---|---|
| `gx extract <file> --notation type-hierarchy --semanticdb <dir> [--package P] [--focus T]` | a new file. `<dir>` holds `META-INF/semanticdb` |
| `gx extract <file> [--semanticdb <dir>] [--package P] [--focus T]` | a file that gx extract made. Each flag replaces the parameter in the file. An empty `--package ""` or `--focus ""` removes the parameter |

- **Parameters:** the graph attributes `gx_extract` (the notation), `gx_semanticdb` (the
  folder, relative to the folder of the file when the two share a folder below the root),
  `gx_package` and `gx_focus`. A file with no `gx_package` shows all the packages, and a file
  with no `gx_focus` has no focus.
- **The focus:** a full name, or a simple name. gx looks up a simple name in the package of the
  view first, and then in all the types. When two types in that place have the name, it is
  an error. A class and its companion object have one name: the name gives the class, and
  the id `<name>.type` gives the object.
- **A file that gx extract did not make** (it has no `gx_extract`) is exit 4, and gx writes
  nothing.
- **The view:** the ids are the full names of the types (an object adds `.type`). A parent
  outside the scope has `external="true"`. The view drops the parents that say nothing about
  the design (`java.lang.Object`, `scala.Product`, `java.io.Serializable`, `scala.CanEqual`,
  ...), and then each type with no arrow. A view of more than one package has one group for
  each package.
- **Errors:** a new file with no `--notation` or `--semanticdb`, an unknown notation, a focus
  that no type has, or a package with no type is exit 1. A folder with no `.semanticdb` file is
  exit 4, and the message tells how to make the files. A `.semanticdb` file that gx cannot
  read is a warning, and gx uses the other files.
- **Output:** `<path>  <hash>  [unchanged]  types N  arrows N  isolated N`. `--json`:
  `{"path", "hash", "changed", "types", "arrows", "isolated"}`.

### Call graph

| Command | Notes |
|---|---|
| `gx extract <file> --notation call-graph --tasty <dirs> --classpath <file> [--package P] [--focus M,...] [--callers N\|all] [--callees N\|all]` | a new file. `<dirs>` are class folders, with the path separator between them |
| `gx extract <file> [--tasty <dirs>] [--classpath <file>] [--package P] [--focus M,...] [--callers N\|all] [--callees N\|all]` | a file that gx extract made. Each flag replaces the parameter in the file. An empty `--callers ""` or `--callees ""` gives the default |

- **Data:** gx finds the `.tasty` files under the folders and reads the Scala version in their
  headers. Then it runs a TASTy inspector with `scala-cli`, with the `scala3-tasty-inspector` of
  the newest version, because an inspector reads only the TASTy of its own version or of an
  older one. The first run downloads the inspector. gx keeps its source and the scala-cli
  workspace in `$GX_HOME/cache/call-graph`.
- **The class path file:** the class path of the project, one entry on each line or with the
  path separator between them. The inspector needs the dependencies to read the TASTy files.
  With sbt 1: `sbt -batch "export <project>/Compile/fullClasspath" | tail -1 > classpath.txt`.
  sbt 2 prints file references (`${OUT}`, `${CSR_CACHE}`) in place of paths: write the paths
  with a task that uses `fileConverter`, as `nativeImageClasspath` in `build.sbt` does.
- **Parameters:** the graph attributes `gx_extract`, `gx_tasty`, `gx_classpath` (relative to
  the folder of the file when they share a folder below the root), `gx_package`, `gx_focus`,
  `gx_callers` and `gx_callees`.
- **The facts:** a member is a def, a val, a lazy val or a var of a class, a trait, an object or
  a file. A reference from a lambda or a local def counts for the member that holds it. A
  reference is a call, a use as a function value, or a read of a val. The members that the
  compiler makes (a name with `$`) and the constructor parameters are not members. The
  overloads of a member are one member.
- **The view:** the focus, all its callers, and the members that it refers to directly
  (`--callers all --callees 1`). The walk to the callers goes back through the overrides: a
  caller of a base can run each override. A member at the end of a depth with more callers or
  callees has `truncated="true"`. With no focus, the view has each member of the scope that has
  an arrow. Each member is in a group of its class, trait, object (`kind="type"`) or file
  (`kind="file"`), and a view of more packages has a group for each package. The arrows are
  `kind="call"` (with the number of references in the tooltip) and `kind="dispatch"` (from a
  base to an override).
- **The ids:** the names that a person writes: `p.Api.handle` for a member of `object Api`, and
  `p.helper` for a top-level definition. Two members with one such name keep the full names of
  the compiler, for example `p.Box.size` and `p.Box$.size`.
- **The focus:** an id, a full name, or the end of a name (`Service.run`, `run`). gx looks up
  the end of a name in the package of the view first. When two members have it, the error
  lists them.
- **More foci:** `--focus` takes more names, with a comma between them (`--focus evolve,decide`).
  `gx_focus` keeps them in the same form. The walks start from all the foci at one time, so the
  depth of a member counts from the nearest focus. The view draws each arrow between two of its
  members, also an arrow from a caller of one focus to a callee of an other focus. The title
  names each focus. The error names each name that gives no member.
- **Errors:** a new file with no `--tasty` or `--classpath`, a flag of the other notation
  (`--semanticdb` with `call-graph`), a depth that is not a number or `all`, or a focus that no
  member has is exit 1. A folder with no `.tasty` file, or a class path file that does not exist,
  is exit 4. A failure of scala-cli or of the inspector is exit 6, and gx writes nothing. A file
  that is not TASTy, or a file that the inspector skips, is a warning.
- **Output:** `<path>  <hash>  [unchanged]  members N  arrows N  isolated N`. `--json`:
  `{"path", "hash", "changed", "members", "arrows", "isolated"}`.

## The desktop app

| Command | Sends | `--json` |
|---|---|---|
| `gx open <file>` | `show` with `{"target": {"kind": "file", "path"}}` | `{path, focused}` |
| `gx select <file> <element>...` | the live view command `select` with the refs and the path | `{path, selected: [refs], names}` |
| `gx selection` | the live view command `what-is-selected` | `{path, selection: [names], board}` |
| `gx fit <file>` | the live view command `reset-view` with the path | `{path}` |

- With no desktop, each of these is exit 2. A desktop with no window, or with no diagram on
  the screen, is exit 2 too. Your next step is the same: show the diagram.
- Each other refusal of the desktop is exit 4, and the message has its code. A desktop
  that is still starting gives `STARTING`: wait a few seconds, and run the command again.
- `gx select` resolves the names against the file before it sends them. A bad name is
  exit 4, and nothing goes to the desktop.
- `gx select` and `gx fit` name their file. When the desktop shows a different diagram,
  the desktop refuses the command: exit 4, and the message names the diagram on the
  screen (`the desktop shows /w/b.dot, not /w/a.dot`). Show the file first with
  `gx open <file>`.
- `selection` prints `<path>  selected: api, api..db` (or `<path>  nothing selected`).
  The names are element names of that file, so the next command can take them.
  `path` is `null` when the desktop shows no file (an example, or a browser diagram). Then
  stderr says so, the line has no `<path>`, the selection is in the ref spelling, and the
  exit code is still 0.
- With a board on the screen, `board` is the path of the board file, `path` is `null`, and
  the selection is empty. `gx fit <board file>` fits the board. Each other live command is
  refused with exit 4, and the message names the board (`the desktop shows the board
  /w/plan.gxboard, not /w/a.dot`). `board` is `null` for each other screen.

## Other

| Command | Notes |
|---|---|
| `gx status [--json]` | the library folder, the number of diagrams (and of missing files), the number of boards (`boards`), and the desktop: running, starting, or not running. Exit 0 also with no desktop |
| `gx watch <file>... [--json] [--interval MS]` | one line for each change of a file: `changed`, `restored` or `deleted`. `--json`: `{"event", "origin", "hash"}` on each line. It does not stop: run it in the background. `--interval` sets the poll and the debounce, 1 or more (default 50) |
| `gx skill [<version>] [--latest] [--json]` | where this skill is, pinned to the running binary |
| `gx --version` | the version of the binary |
| `gx help` | the command list |

## The sandbox

`GX_ALLOWED_ROOTS` and `GX_DENY_ROOTS` (separated like `PATH`) set which files gx touches.
`GRAPH_EXPLORER_ALLOWED_ROOTS` and `GRAPH_EXPLORER_DENY_ROOTS` are aliases. With no allowed
roots, each path outside the denied roots is allowed. Some roots are always denied, for
example `~/.ssh` and `~/.aws`.

A refusal is exit 4 with the reason. The audit log
`$GX_HOME/runtime/audit.log.jsonl` records it, and each write and each conflict.

**When gx refuses a path, do not work around it.** Do not copy the file to a different
place, and do not change the environment. Report the refusal, and let the user decide.

## Exit codes

| Code | Meaning | What to do |
|---|---|---|
| 0 | ok | |
| 1 | usage: a bad command line, a **malformed** element name, an unknown or removed flag or command | correct the command line; the message says how |
| 2 | needs a desktop: only `open`, `select`, `selection` and `fit`. Also a desktop with no window, or with no diagram on the screen | start the desktop, or continue without it |
| 4 | a path, an element or a file is not usable: the file does not exist or does not parse, the policy refuses the path, a name names nothing or the wrong kind, a rewrite would remove content (for example comments or `strict`), or the file is locked. Also each other refusal of the desktop, for example `VIEW_REJECTED` | read the message; use `gx nodes`/`arrows`/`groups` for names; for a refused rewrite, ask the user before `--reformat`; `gx open <file>` for `VIEW_REJECTED`; for a locked file, ask the user before `gx unlock <file>` |
| 5 | conflict: the file changed after gx read it, and gx wrote nothing | run the command again |
| 6 | unexpected, or gx cannot read or write the library (for example, the one-time migration failed) | read the message, and report it |

Exit 3 does not exist. It meant an auth failure in v1.

## Removed commands

Each old command exits 1 with one line that names its replacement.

| Old | Instead |
|---|---|
| `import`, `bind` | `gx add <file>` |
| `unbind` | `gx remove <file>` |
| `get` | read the file, or `gx nodes` and `gx attrs` |
| `sync` | nothing: the file is the only copy |
| `run <cmd>` | the verbs: `gx nodes`, `gx set`, `gx hide`, … |
| `view`, `session` | `gx select`, `gx selection`, `gx fit` |
| `set --stdin` / `--text` | write the file yourself, or `gx set <file> <element>... <name>=<value>...` |
| `unset` | `gx set <file> <element>... <name>=` |
| `rename-diagram`, `move-to-folder`, `--folder` | rename or move the file; use tags |
| `--mode`, `--params`, `--base`, `--loose` | not necessary any more |
