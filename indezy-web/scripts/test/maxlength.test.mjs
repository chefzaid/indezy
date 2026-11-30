import { strict as assert } from 'node:assert';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';

// A field the form caps with `Validators.maxLength` caps typing too (`maxlength`): otherwise one types past the limit
// and the form only stays invalid, its button disabled, with nothing to say why.
const root = new URL('../../src/app/', import.meta.url);
const components = readdirSync(root, { recursive: true }).filter(path => path.endsWith('.component.ts'));

test('every field capped by the form caps what is typed in it', () => {
  const missing = [];
  let capped = 0;
  for (const path of components) {
    const template = path.replace(/\.ts$/, '.html');
    if (!existsSync(new URL(template, root))) {
      continue;
    }
    const code = readFileSync(new URL(path, root), 'utf8');
    const html = readFileSync(new URL(template, root), 'utf8');
    for (const match of code.matchAll(/(\w+)\s*:\s*(?:\[|new FormControl)[^\n]*?Validators\.maxLength\(/g)) {
      const field = new RegExp(`<(?:input|textarea)\\b[^>]*formControlName="${match[1]}"[^>]*>`).exec(html);
      if (field) {
        capped++;
        if (!/maxlength/i.test(field[0])) {
          missing.push(`${template}: ${match[1]}`);
        }
      }
    }
  }
  assert.ok(capped > 5, 'the capped fields are found');
  assert.deepEqual(missing, []);
});
