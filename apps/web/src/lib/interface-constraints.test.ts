import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import ts from "typescript";
import { expect, it } from "vitest";

function sources(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap(entry => {
    const file = path.join(dir, entry.name);
    return entry.isDirectory() ? sources(file) : /\.tsx$/.test(file) && !/\.test\./.test(file) ? [file] : [];
  });
}
it("gives every native button an explicit type and keeps implementation jargon out of the interface", () => {
  const violations: string[] = [];
  for (const file of sources(path.resolve("src"))) {
    const source = readFileSync(file, "utf8"), tree = ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
    function visit(node: ts.Node) {
      if ((ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) && node.tagName.getText(tree) === "button"
        && !node.attributes.properties.some(attribute => ts.isJsxAttribute(attribute) && attribute.name.getText(tree) === "type")) {
        violations.push(`${path.relative(process.cwd(), file)}:${tree.getLineAndCharacterOfPosition(node.getStart()).line + 1} button type`);
      }
      ts.forEachChild(node, visit);
    }
    visit(tree);
    for (const jargon of ["PRD 5.3 Workzone", "GHOST TIMELINE STAGING", "Raw Payload", "Hex Dispatch", "Local-First Architecture", "Argon2id", "SHA-256"]) {
      if (source.includes(jargon)) violations.push(`${path.relative(process.cwd(), file)}: ${jargon}`);
    }
  }
  expect(violations).toEqual([]);
});
