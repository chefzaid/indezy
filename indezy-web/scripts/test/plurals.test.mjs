import { strict as assert } from 'node:assert';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

// A count reads "1 project" or "3 projects", never "3 project(s)": a text with one count has its singular as `<key>One`
// (chosen with `countKey`), a text with several says each as "label: value". A form's own label ("Interviewer(s):") may.
const KEPT = new Set(['projects.notes.templates.interviewDebrief.body']);
const MARKED = /\w\((?:s|es|ies|e|x)\)/;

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

for (const language of ['en', 'fr']) {
  test(`no ${language} text marks a plural with "(s)"`, () => {
    const marked = [...texts(language)].filter(([key, value]) => MARKED.test(value) && !KEPT.has(key)).map(([key]) => key);
    assert.deepEqual(marked, []);
  });
}

test('every singular is in both languages', () => {
  const en = texts('en');
  const fr = texts('fr');
  assert.deepEqual([...en.keys()].filter(key => key.endsWith('One') && !fr.has(key)), []);
  assert.deepEqual([...fr.keys()].filter(key => key.endsWith('One') && !en.has(key)), []);
});
