import { strict as assert } from 'node:assert';
import { readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';

// A field whose name looks like a person's details (a name, an email, a phone, an address, a city, a company) says what
// the browser may fill in: the member's own details where they are, `off` where they are someone else's or a thing's
// name, so that a contact, a season or a mission never gets the member's own name or address by autofill.
const root = new URL('../../src/app/', import.meta.url);
const templates = readdirSync(root, { recursive: true }).filter(path => path.endsWith('.html'));
const PERSONAL = /(name|email|phone|tel|address|city|company|recipient|street|zip|postal)/i;

test('every field that looks like personal details says what the browser may fill in', () => {
  const missing = [];
  for (const path of templates) {
    const html = readFileSync(new URL(path, root), 'utf8');
    for (const match of html.matchAll(/<(?:input|textarea)\b([\s\S]*?)\/?>/g)) {
      const tag = match[1];
      const control = /formControlName="([^"]+)"|\[formControl\]="([^"]+)"|\[\(ngModel\)\]="([^"]+)"/.exec(tag);
      const name = control && (control[1] ?? control[2] ?? control[3]);
      if (name && PERSONAL.test(name) && !/autocomplete|matAutocomplete|type="search"/.test(tag)) {
        missing.push(`${path}: ${name}`);
      }
    }
  }
  assert.ok(templates.length > 100, 'the templates are read');
  assert.deepEqual(missing, []);
});
