import ts from 'typescript';

/**
 * A small static check of the screens' JSX (used only by tests; it reads source text, it never runs in the app). It finds the
 * accessibility mistakes that are cheap to detect: a `Pressable` without a role, an icon-only `Pressable` without a label,
 * a picture or an input nobody can name. Anything it cannot see (a prop spread, a wrapper component) it gives the benefit of the
 * doubt, so a finding is always a real omission.
 */

export interface Finding {
  rule: 'pressable-role' | 'pressable-label' | 'image-label' | 'input-label' | 'switch-label';
  line: number;
  tag: string;
}

type Element = ts.JsxElement | ts.JsxSelfClosingElement;

function opening(node: Element): ts.JsxOpeningLikeElement {
  return ts.isJsxElement(node) ? node.openingElement : node;
}

function attributeNames(node: Element): { names: Set<string>; spread: boolean } {
  const names = new Set<string>();
  let spread = false;
  for (const attribute of opening(node).attributes.properties) {
    if (ts.isJsxSpreadAttribute(attribute)) spread = true;
    else names.add(attribute.name.getText());
  }
  return { names, spread };
}

function attributeIsFalse(node: Element, name: string): boolean {
  for (const attribute of opening(node).attributes.properties) {
    if (ts.isJsxAttribute(attribute) && attribute.name.getText() === name) {
      const init = attribute.initializer;
      return !!init && ts.isJsxExpression(init) && init.expression?.kind === ts.SyntaxKind.FalseKeyword;
    }
  }
  return false;
}

const TEXT_TAG = /(^|\.)(Text|RNText|LinkedText|PlainText)$/;

/** Whether something inside the element (not its own props) will be read out: a Text, a string, or a value like `{label}`. */
function hasReadableChild(node: Element): boolean {
  if (!ts.isJsxElement(node)) return false;
  let found = false;
  const visit = (child: ts.Node) => {
    if (found) return;
    if (ts.isJsxText(child) && child.text.trim() !== '') found = true;
    else if (ts.isJsxExpression(child) && child.expression && !ts.isJsxElement(child.expression) && !ts.isJsxSelfClosingElement(child.expression)) {
      // `{children}`, `{label}`, `{t('x')}`: text unless it is a render of icons (a conditional of elements is looked into).
      if (!ts.isConditionalExpression(child.expression) && !ts.isBinaryExpression(child.expression) && !ts.isArrowFunction(child.expression)) found = true;
    } else if (ts.isJsxElement(child) || ts.isJsxSelfClosingElement(child)) {
      const tag = opening(child).tagName.getText();
      if (TEXT_TAG.test(tag) || tag === 'Button') found = true;
    }
    if (!found) ts.forEachChild(child, visit);
  };
  for (const child of node.children) visit(child);
  return found;
}

export function scanSource(fileName: string, text: string): Finding[] {
  const source = ts.createSourceFile(fileName, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const findings: Finding[] = [];
  const add = (rule: Finding['rule'], node: ts.Node, tag: string) =>
    findings.push({ rule, tag, line: source.getLineAndCharacterOfPosition(node.getStart()).line + 1 });

  const visit = (node: ts.Node) => {
    if (ts.isJsxElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = opening(node).tagName.getText();
      const { names, spread } = attributeNames(node);
      const labelled = names.has('accessibilityLabel') || names.has('aria-label') || names.has('accessibilityLabelledBy') || spread;

      if (tag === 'Pressable') {
        const hidden = attributeIsFalse(node, 'accessible');
        if (!hidden && !names.has('accessibilityRole') && !names.has('role') && !spread) add('pressable-role', node, tag);
        if (!hidden && !labelled && !hasReadableChild(node)) add('pressable-label', node, tag);
      } else if (tag === 'Image' || tag === 'ExpoImage') {
        if (!labelled && !names.has('alt') && !attributeIsFalse(node, 'accessible')) add('image-label', node, tag);
      } else if (tag === 'TextInput') {
        if (!labelled) add('input-label', node, tag);
      } else if (tag === 'Switch') {
        if (!labelled) add('switch-label', node, tag);
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(source);
  return findings;
}
