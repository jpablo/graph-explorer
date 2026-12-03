# Corpus of PlantUML class diagrams

The hub spike tests (`org.jpablo.graphexplorer.viewer.hub`) read each `.puml` file of this folder.
No PlantUML program was on the computer of the spike, so no oracle file checks these reads.
Thus each file is hand-written:

- Some files are translations of a file of the Mermaid corpus (`../mermaid`), with the same name.
  The tests check that the hub reads the two files as one model.
  This check uses the Mermaid oracle as an oracle for these PlantUML files too.
- The `docs-*.puml` files are written after the PlantUML class diagram documentation.
  They use the syntax that the Mermaid corpus does not have: packages, notes with ids, modifiers, and
  statements outside the core subset.

The `printed/` folder holds the print of the hub for each file.

| File | Source | License |
|------|--------|---------|
| `graph-explorer-example.puml` | translation of `../mermaid/graph-explorer-example.mmd` | this repository |
| `agents-observer.puml` | translation of `../mermaid/agents-observer.mmd` | MIT |
| `agents-c4-code-diagram.puml` | translation of `../mermaid/agents-c4-code-diagram.mmd` | MIT |
| `quint-cosmos-bank.puml` | translation of `../mermaid/quint-cosmos-bank.mmd` | Apache 2.0 |
| `dspy4s-module.puml` | translation of `../mermaid/dspy4s-module.mmd` | MIT |
| `docs-namespace.puml` | translation of `../mermaid/docs-namespace.mmd` | MIT (Mermaid) |
| `docs-features.puml` | classes, members, packages and notes | this repository |
| `docs-relation-syntax.puml` | the relation syntax | this repository |
| `docs-preprocessor.puml` | preprocessor lines: the file is read-only | this repository |
| `docs-outside.puml` | statements outside the core subset | this repository |
