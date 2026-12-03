// Writes the model that Mermaid makes from each `.mmd` file of a folder, as `<name>.oracle.json`.
// The hub spike tests compare the hub reader with these files.
//
//   node scripts/hub-mermaid-oracle.mjs shared/.jvm/src/test/resources/hub/corpus/mermaid
//
// The script reads each folder that it gets, and the `printed/` folder of each.
import { JSDOM } from 'jsdom';
import { readdirSync, readFileSync, writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { parse as parseYaml } from 'yaml';

const dom = new JSDOM('<!doctype html><html><body></body></html>');
globalThis.window = dom.window;
globalThis.document = dom.window.document;
const { default: mermaid } = await import('mermaid');
mermaid.initialize({ startOnLoad: false });

const member = (m) => ({
  memberType: m.memberType,
  visibility: m.visibility ?? '',
  id: m.id,
  parameters: m.parameters ?? '',
  returnType: m.returnType ?? '',
  classifier: m.classifier ?? '',
  text: m.text,
});

// The title of the front matter. `render` of Mermaid gives it to the diagram; `getDiagramFromText` does not.
const frontMatterRegex = /^-{3}\s*[\n\r](.*?)[\n\r]-{3}\s*[\n\r]+/s;
function titleOf(text) {
  const m = text.replace(/\r\n?/g, '\n').match(frontMatterRegex);
  const title = m ? parseYaml(m[1])?.title : undefined;
  return title === undefined || title === null ? undefined : String(title);
}

async function oracle(text) {
  try {
    const d = await mermaid.mermaidAPI.getDiagramFromText(text, { title: titleOf(text) });
    if (d.type !== 'class' && d.type !== 'classDiagram') return { error: `not a class diagram: ${d.type}` };
    const db = d.db;
    const classes = [...db.getClasses().values()].map((c) => ({
      id: c.id,
      label: c.label,
      type: c.type ?? '',
      annotations: c.annotations,
      cssClasses: c.cssClasses ?? '',
      styles: c.styles ?? [],
      members: c.members.map(member),
      methods: c.methods.map(member),
      parent: c.parent ?? null,
    }));
    const relations = db.getRelations().map((r) => ({
      id1: r.id1,
      id2: r.id2,
      type1: r.relation.type1,
      type2: r.relation.type2,
      lineType: r.relation.lineType,
      title1: r.relationTitle1 ?? 'none',
      title2: r.relationTitle2 ?? 'none',
      title: r.title ?? '',
    }));
    const notes = db.getNotes().map((n) => ({ id: n.id, class: n.class ?? null, text: n.text }));
    const namespaces = [...db.getNamespaces().entries()].map(([id, ns]) => ({
      id,
      classes: [...(ns.classes?.keys?.() ?? [])],
    }));
    return { direction: db.getDirection?.() ?? null, title: d.db.getDiagramTitle?.() ?? '', classes, relations, notes, namespaces };
  } catch (e) {
    return { error: String(e?.message ?? e).split('\n')[0] };
  }
}

for (const dir of process.argv.slice(2)) {
  for (const d of [dir, join(dir, 'printed')]) {
    if (!existsSync(d)) continue;
    for (const f of readdirSync(d).filter((f) => f.endsWith('.mmd')).sort()) {
      const result = await oracle(readFileSync(join(d, f), 'utf8'));
      writeFileSync(join(d, f.replace(/\.mmd$/, '.oracle.json')), JSON.stringify(result, null, 2) + '\n');
      console.log(`${join(d, f)}: ${result.error ?? `${result.classes.length} classes, ${result.relations.length} relations`}`);
    }
  }
  mermaid.mermaidAPI.reset?.();
}
