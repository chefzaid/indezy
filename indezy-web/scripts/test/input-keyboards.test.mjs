import { strict as assert } from 'node:assert';
import { readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';

// A field named for an email, a phone or a link brings up the keyboard made for it on a phone: `type="email"`,
// `type="tel"`, and `type="url"` or `inputmode="url"`.
const root = new URL('../../src/app/', import.meta.url);
const templates = readdirSync(root, { recursive: true }).filter(path => path.endsWith('.html'));
const KINDS = [
  { name: /(^email|mail$)/i, keyboard: /type="email"/ },
  { name: /(phone|tel$|mobile)/i, keyboard: /type="tel"/ },
  { name: /(website|url|link)$/i, keyboard: /type="url"|inputmode="url"/ }
];

test('every email, phone or link field brings up its keyboard', () => {
  const missing = [];
  let checked = 0;
  for (const path of templates) {
    const html = readFileSync(new URL(path, root), 'utf8');
    for (const match of html.matchAll(/<input\b[\s\S]*?>/g)) {
      const tag = match[0];
      if (/tabindex="-1"/.test(tag)) {
        continue;
      }
      const control = /formControlName="([^"]+)"|\[formControl\]="([^"]+)"|\[\(ngModel\)\]="([^"]+)"/.exec(tag);
      const name = control && (control[1] ?? control[2] ?? control[3]);
      const kind = name && KINDS.find(candidate => candidate.name.test(name));
      if (kind) {
        checked++;
        if (!kind.keyboard.test(tag)) {
          missing.push(`${path}: ${name}`);
        }
      }
    }
  }
  assert.ok(checked > 10, 'the fields are found');
  assert.deepEqual(missing, []);
});
