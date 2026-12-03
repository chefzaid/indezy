import { strict as assert } from 'node:assert';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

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
