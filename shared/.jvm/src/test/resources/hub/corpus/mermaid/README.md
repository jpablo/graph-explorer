# Corpus of Mermaid class diagrams

The hub spike tests (`org.jpablo.graphexplorer.viewer.hub`) read each `.mmd` file of this folder.
Each `<name>.oracle.json` file is the model that Mermaid 11.12 makes from `<name>.mmd`.
`scripts/hub-mermaid-oracle.mjs` writes these files. Run it again after a change to a `.mmd` file.
The `printed/` folder holds the print of the hub for each file, and the oracle files of these prints.

| File | Source | License |
|------|--------|---------|
| `graph-explorer-example.mmd` | graph-explorer, `viewer/src/main/resources/examples/mermaid-class.mmd` | this repository |
| `graph-explorer-browser-use.mmd` | graph-explorer, `ClassDiagramSelectSpec` (the diagram of a bug report) | this repository |
| `quint-cosmos-bank.mmd` | quint-llm-kit, `mcp-servers/kb/kb/examples/cosmos/bank/cosmos-bank.md` | Apache 2.0 |
| `agents-c4-code-diagram.mmd` | agents, `plugins/c4-architecture/agents/c4-code.md`, diagram 1 | MIT |
| `agents-c4-module-structure.mmd` | agents, `plugins/c4-architecture/agents/c4-code.md`, diagram 2 | MIT |
| `agents-singleton.mmd` | agents, `plugins/code-documentation/commands/code-explain.md`, Singleton | MIT |
| `agents-observer.mmd` | agents, `plugins/code-documentation/commands/code-explain.md`, Observer | MIT |
| `dspy4s-module.mmd` | dspy4s, `modules/programs/.../contracts/Module.md`, diagram 1 | MIT |
| `docs-*.mmd` | written after the examples of the Mermaid class diagram documentation | MIT (Mermaid) |
