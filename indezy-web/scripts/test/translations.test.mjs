import { strict as assert } from 'node:assert';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

// The app speaks English and French alike: each text exists in both, and asks for the same values, so that a page never
// shows a key or an unfilled {{placeholder}} in one language only.
function texts(language) {
  const json = JSON.parse(readFileSync(new URL(`../../src/assets/i18n/${language}.json`, import.meta.url), 'utf8'));
  const found = new Map();
  const walk = (node, path) => {
    for (const [key, value] of Object.entries(node)) {
      if (typeof value === 'string') {
        found.set(path + key, value);
      } else {
        walk(value, `${path}${key}.`);
      }
    }
  };
  walk(json, '');
  return found;
}

const placeholders = text => new Set([...text.matchAll(/\{\{\s*(\w+)\s*\}\}/g)].map(match => match[1]));
const en = texts('en');
const fr = texts('fr');

test('every text is in both languages', () => {
  assert.deepEqual([...en.keys()].filter(key => !fr.has(key)), []);
  assert.deepEqual([...fr.keys()].filter(key => !en.has(key)), []);
});

test('a text asks for the same values in both languages', () => {
  const differing = [...en].filter(([key]) => fr.has(key)).filter(([key, value]) => {
    const english = placeholders(value);
    const french = placeholders(fr.get(key));
    // A singular may say its count in words in one language ("opened once"), never ask for another value.
    const allowed = key.endsWith('One') ? [...english].every(name => french.has(name)) && [...french].every(name => english.has(name) || name === 'count')
      || [...french].every(name => english.has(name)) && [...english].every(name => french.has(name) || name === 'count') : false;
    return !allowed && (english.size !== french.size || [...english].some(name => !french.has(name)));
  }).map(([key]) => key);
  assert.deepEqual(differing, []);
});

test('every static translation key used in a template exists in both languages', () => {
  const root = fileURLToPath(new URL('../../src/app', import.meta.url));
  const files = [];
  const walk = dir => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
      } else if (full.endsWith('.html') || (full.endsWith('.ts') && !full.endsWith('.spec.ts'))) {
        files.push(full);
      }
    }
  };
  walk(root);

  const patterns = [
    /'([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)'\s*\|\s*translate/g,
    /messageKey="([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)"/g,
    /notifications?(?:Service)?\.(?:success|error|info|warning|warn|successWithAction|errorWithAction)\(\s*'([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)'/g,
    /(?:titleKey|messageKey|confirmKey|cancelKey|labelKey|amountLabelKey|amountHintKey|attachmentHintKey):\s*'([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)'/g,
    /countKey\(\s*'([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)'/g,
    /\.copy\([^,]+,\s*'([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)'/g,
    /(?:translate|i18n)\.(?:instant|get)\(\s*'([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)'\s*[,)]/g
  ];

  const missing = [];
  for (const file of files) {
    const content = readFileSync(file, 'utf8');
    for (const pattern of patterns) {
      for (const match of content.matchAll(pattern)) {
        const key = match[1];
        if (key.endsWith('.')) {
          continue;
        }
        if (!en.has(key) || !fr.has(key)) {
          missing.push(`${file.slice(root.length + 1)}: ${key}`);
        }
      }
    }
  }
  assert.deepEqual(missing, []);
});
