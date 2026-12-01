import { strict as assert } from 'node:assert';
import { readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';

// A link without an address is not in the keyboard's tab order: one that acts on a click is a button, or has the address
// it goes to (`href`, `routerLink`).
const root = new URL('../../src/app/', import.meta.url);
const templates = readdirSync(root, { recursive: true }).filter(path => path.endsWith('.html'));

test('every link acting on a click is one the keyboard reaches', () => {
  const missing = [];
  for (const path of templates) {
    const html = readFileSync(new URL(path, root), 'utf8');
    for (const match of html.matchAll(/<a\b([\s\S]*?)>/g)) {
      const tag = match[1];
      if (/\(click\)/.test(tag) && !/\bhref=|\[href\]|\[attr\.href\]|routerLink|tabindex|mat-(?:stroked-|flat-|raised-|icon-)?button/.test(tag)) {
        missing.push(`${path}: ${tag.replace(/\s+/g, ' ').trim().slice(0, 80)}`);
      }
    }
  }
  assert.ok(templates.length > 100, 'the templates are read');
  assert.deepEqual(missing, []);
});
