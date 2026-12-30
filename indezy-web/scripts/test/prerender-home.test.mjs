import { strict as assert } from 'node:assert';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { page } from '../prerender-home.mjs';

const index = readFileSync(new URL('../../src/index.html', import.meta.url), 'utf8');
const nginx = readFileSync(new URL('../../nginx.conf', import.meta.url), 'utf8');
const homeOf = language => JSON.parse(readFileSync(new URL(`../../src/assets/i18n/${language}.json`, import.meta.url), 'utf8')).home;

test('nginx serves /index.html directly for both SPA fallbacks and Angular Service Worker prefetching', () => {
  const block = nginx.match(/location\s*=\s*\/index\.html\s*\{[\s\S]*?\n\s{8}\}/);
  assert.ok(block, 'Expected location = /index.html block in nginx.conf');
  assert.doesNotMatch(block[0], /return\s+30[1278]/, 'Redirecting /index.html breaks ngsw-worker.js SHA-1 verification against home-fr.html');
  assert.match(block[0], /try_files\s+\/index\.html\s+=404;/, 'location = /index.html must serve /index.html directly');
});

test('writes the French page with its text, title, description, card and languages', () => {
  const html = page(index, homeOf('fr'), 'fr', 'https://indezy.example');
  assert.match(html, /<html lang="fr">/);
  assert.match(html, /<title>Indezy · Trouvez la mission/);
  assert.equal(html.match(/<meta name="description"/g).length, 1);
  assert.match(html, /<header class="prerendered-header">.*<\/header><main class="prerendered-home">/);
  assert.match(html, /<\/main><footer class="prerendered-footer">/);
  assert.match(html, /<h1>Trouvez la mission, décrochez-la au bon TJM, puis menez-la.<\/h1>/);
  assert.match(html, /assets\/screens\/kanban-fr-light\.jpg/);
  assert.match(html, /<summary>À qui s'adresse Indezy \?<\/summary>/);
  assert.match(html, /<a href="\/aide\/faq">Lire toute la FAQ<\/a>/);
  assert.match(html, /<link rel="canonical" href="https:\/\/indezy.example\/" data-prerendered>/);
  assert.match(html, /hreflang="en" href="https:\/\/indezy.example\/en"/);
  assert.match(html, /property="og:image" content="https:\/\/indezy.example\/assets\/brand\/og-image.png"/);
  assert.match(html, /property="og:site_name" content="Indezy"/);
  const scripts = [...html.matchAll(/<script type="application\/ld\+json" data-prerendered>(.*?)<\/script>/g)]
    .map(match => JSON.parse(match[1]));
  const appData = scripts.find(entry => entry['@type'] === 'SoftwareApplication');
  const faqData = scripts.find(entry => entry['@type'] === 'FAQPage');
  assert.equal(appData.url, 'https://indezy.example/');
  assert.equal(appData.offers.price, '0');
  assert.equal(appData.publisher.name, 'Swirlit');
  assert.equal(faqData.mainEntity.length, 8);
});

test('writes the English page at /en, escaping what it writes', () => {
  const home = { ...homeOf('en'), hero: { ...homeOf('en').hero, title: 'Rates <script>alert(1)</script> & "quotes"' } };
  const html = page(index, home, 'en', 'https://indezy.example');
  assert.match(html, /<html lang="en">/);
  assert.match(html, /<link rel="canonical" href="https:\/\/indezy.example\/en"/);
  assert.match(html, /<h1>Rates &lt;script&gt;alert\(1\)&lt;\/script&gt; &amp; &quot;quotes&quot;<\/h1>/);
  assert.match(html, /og:locale" content="en_US"/);
  assert.match(html, /property="og:image" content="https:\/\/indezy.example\/assets\/brand\/og-image-en.png"/);
});
