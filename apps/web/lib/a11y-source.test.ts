import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import ts from "typescript";
import { describe, expect, it } from "vitest";

/**
 * A source scan for the accessibility mistakes that are cheap to find and never right (M14b). It reads every `.tsx`
 * under `components/` and `app/` (tests excluded) and fails with `file:line` for:
 *  - an `<img>` without `alt`;
 *  - `onClick` on an element that is not interactive (div, span, li, ...) without a `role` and a key handler;
 *  - a button or link whose only content is an icon and that has no accessible name (`aria-label`, `aria-labelledby`,
 *    `title`, screen-reader text);
 *  - a text field with no label: no `id`, no `aria-label(ledby)`, and not inside a `<label>`.
 * What it cannot see (contrast, focus order, heading order, live regions) is covered by the token contrast test and by
 * the checklist in `docs/Implementation_Plan.md` (M14b).
 */

const root = join(fileURLToPath(new URL(".", import.meta.url)), "..");

function sourceFiles(dir: string, out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    if (name === "node_modules" || name === ".next") continue;
    const path = join(dir, name);
    if (statSync(path).isDirectory()) sourceFiles(path, out);
    else if (name.endsWith(".tsx") && !name.includes(".test.")) out.push(path);
  }
  return out;
}

type Finding = { rule: "img-alt" | "click-on-static" | "icon-only-name" | "field-label"; where: string };

const BUTTONS = new Set(["Button", "button", "a", "Link", "SaverLink", "DropdownMenuTrigger", "TabsTrigger"]);
const FIELDS = new Set(["Input", "input", "Textarea", "textarea", "select"]);
const STATIC = new Set(["div", "span", "li", "ul", "ol", "p", "td", "tr", "th", "section", "article", "header", "footer", "main", "aside", "img", "svg", "h1", "h2", "h3", "h4", "h5", "h6"]);
const NAMING = ["aria-label", "aria-labelledby", "title"];
/** Types of `<input>` that need no label of their own. */
const NO_LABEL_TYPES = /hidden|submit|button|reset|image/;

function scan(file: string): Finding[] {
  return scanSource(file, readFileSync(file, "utf8"));
}

function scanSource(file: string, source: string): Finding[] {
  const sf = ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const findings: Finding[] = [];
  const at = (node: ts.Node) => `${relative(root, file)}:${sf.getLineAndCharacterOfPosition(node.getStart()).line + 1}`;

  const attributes = (el: ts.JsxOpeningLikeElement) => {
    const map = new Map<string, ts.JsxAttribute["initializer"] | true>();
    let spread = false;
    for (const attribute of el.attributes.properties) {
      if (ts.isJsxAttribute(attribute)) map.set(attribute.name.getText(), attribute.initializer ?? true);
      else spread = true;
    }
    return { map, spread };
  };

  /** Icon components of this app end in "Icon" (lucide); `svg` counts too. */
  const isIcon = (name: string) => /Icon$/.test(name) || name === "svg";

  /** What a button's children say: text (or an expression that may be text), icons only, or something else. */
  const content = (children: readonly ts.JsxChild[]): "text" | "icons" | "empty" | "other" => {
    let icons = 0;
    for (const child of children) {
      if (ts.isJsxText(child)) {
        if (child.getText().trim()) return "text";
      } else if (ts.isJsxExpression(child)) {
        if (child.expression) return "text";
      } else if (ts.isJsxSelfClosingElement(child)) {
        if (isIcon(child.tagName.getText())) icons++;
        else return "other";
      } else if (ts.isJsxElement(child)) {
        const name = child.openingElement.tagName.getText();
        const className = attributes(child.openingElement).map.get("className");
        if (className && className !== true && /sr-only/.test(className.getText())) return "text";
        if (isIcon(name)) icons++;
        else if (content(child.children) === "icons") icons++;
        else return "other";
      } else if (ts.isJsxFragment(child)) {
        const inner = content(child.children);
        if (inner === "icons") icons++;
        else if (inner !== "empty") return inner;
      }
    }
    return icons > 0 ? "icons" : "empty";
  };

  const visit = (node: ts.Node, labelled: boolean) => {
    let insideLabel = labelled;
    if (ts.isJsxElement(node) || ts.isJsxSelfClosingElement(node)) {
      const el = ts.isJsxElement(node) ? node.openingElement : node;
      const name = el.tagName.getText();
      const { map, spread } = attributes(el);
      const named = spread || NAMING.some((key) => map.has(key));
      const children = ts.isJsxElement(node) ? node.children : [];

      if (name === "img" && !map.has("alt") && !spread) findings.push({ rule: "img-alt", where: at(node) });

      if (map.has("onClick") && STATIC.has(name) && !(map.has("role") && ["onKeyDown", "onKeyUp", "onKeyPress"].some((k) => map.has(k)))) {
        findings.push({ rule: "click-on-static", where: `${at(node)} <${name}>` });
      }

      if (BUTTONS.has(name) && !named && !map.has("asChild") && content(children) === "icons") {
        findings.push({ rule: "icon-only-name", where: `${at(node)} <${name}>` });
      }

      if (FIELDS.has(name) && !named && !map.has("id") && !insideLabel) {
        const type = map.get("type");
        const typeText = type && type !== true ? type.getText() : "";
        if (!NO_LABEL_TYPES.test(typeText)) findings.push({ rule: "field-label", where: `${at(node)} <${name}>` });
      }

      if (name === "label" || name === "Label") insideLabel = true;
    }
    ts.forEachChild(node, (child) => visit(child, insideLabel));
  };
  visit(sf, false);
  return findings;
}

const all = [...sourceFiles(join(root, "components")), ...sourceFiles(join(root, "app"))].flatMap(scan);

describe("the scanner itself", () => {
  const rules = (code: string) => scanSource("x.tsx", code).map((f) => f.rule);

  it("finds each mistake", () => {
    expect(rules("const a = <img src={x} />;")).toEqual(["img-alt"]);
    expect(rules("const a = <div onClick={go}>x</div>;")).toEqual(["click-on-static"]);
    expect(rules("const a = <Button onClick={go}><XIcon /></Button>;")).toEqual(["icon-only-name"]);
    expect(rules("const a = <a href={x}><svg /></a>;")).toEqual(["icon-only-name"]);
    expect(rules("const a = <Input value={v} onChange={c} />;")).toEqual(["field-label"]);
    expect(rules("const a = <textarea />;")).toEqual(["field-label"]);
  });

  it("accepts the right way to write each", () => {
    expect(rules('const a = <img src={x} alt="" />;')).toEqual([]);
    expect(rules('const a = <div role="button" tabIndex={0} onClick={go} onKeyDown={key} />;')).toEqual([]);
    expect(rules("const a = <button onClick={go}>x</button>;")).toEqual([]);
    expect(rules('const a = <Button aria-label={t("close")}><XIcon /></Button>;')).toEqual([]);
    expect(rules('const a = <Button><XIcon /><span className="sr-only">{t("close")}</span></Button>;')).toEqual([]);
    expect(rules("const a = <Button><XIcon /> {label}</Button>;")).toEqual([]);
    expect(rules('const a = <Input id="n" />;')).toEqual([]);
    expect(rules("const a = <label>Name <Input /></label>;")).toEqual([]);
    expect(rules('const a = <Input aria-label="Name" />;')).toEqual([]);
    expect(rules('const a = <input type="hidden" value={v} />;')).toEqual([]);
  });
});

describe("accessibility source scan", () => {
  it("scans a meaningful number of files", () => {
    expect(sourceFiles(join(root, "components")).length).toBeGreaterThan(100);
  });

  it.each([
    { rule: "img-alt", description: "every <img> has an alt (an empty one for a decorative picture)" },
    { rule: "click-on-static", description: "onClick sits on buttons and links, or on an element with a role and a key handler" },
    { rule: "icon-only-name", description: "every icon-only button or link has an accessible name" },
    { rule: "field-label", description: "every text field has a label (for/id, aria-label, aria-labelledby or a wrapping label)" },
  ] as const)("$rule: $description", ({ rule }) => {
    expect(all.filter((f) => f.rule === rule).map((f) => f.where)).toEqual([]);
  });
});
