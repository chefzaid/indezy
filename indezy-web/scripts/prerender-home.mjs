// Writes the presentation page as static HTML after the build (see docs/features.md#presentation-page), so that search
// engines and link previews read it without running the app: home-fr.html for / and home-en.html for /en, served by
// nginx. Each is the built index.html with the page's title, description, card, languages and data in its head, and
// the page's text in <app-root>, which the app replaces once it starts.
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const SITE = (process.env.INDEZY_PUBLIC_URL ?? 'https://indezy.swirlit.dev').replace(/\/$/, '');
const PATHS = { fr: '/', en: '/en' };

export function escape(text) {
  return String(text).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

const FEATURES = ['feed', 'pipeline', 'simulators', 'billing', 'ai', 'documents', 'cashflow', 'community', 'extension'];
const SCREENS = ['kanban', 'offers', 'report', 'dashboard'];
const QUESTIONS = ['price', 'who', 'sites', 'simulators', 'ai', 'security', 'data', 'languages'];
const TRUST_KEYS = ['yours', 'hosted', 'security', 'export', 'links', 'sovereign'];

/** The head tags of the page in {@code language}, each marked so the app can replace them. */
export function head(home, language, site = SITE) {
  const url = site + PATHS[language];
  const isEn = language === 'en';
  const image = `${site}/assets/brand/${isEn ? 'og-image-en.png' : 'og-image.png'}`;
  const data = {
    '@context': 'https://schema.org',
    '@type': 'SoftwareApplication',
    name: 'Indezy',
    url,
    description: home.meta.description,
    applicationCategory: 'BusinessApplication',
    operatingSystem: 'Web',
    inLanguage: ['fr', 'en'],
    image,
    screenshot: SCREENS.map(screen => `${site}/assets/screens/${screen}-${language}-light.jpg`),
    offers: { '@type': 'Offer', price: '0', priceCurrency: 'EUR' },
    publisher: { '@type': 'Organization', name: 'Swirlit', url: 'https://swirlit.dev' }
  };
  const faqEntries = QUESTIONS
    .filter(key => home.faq?.[key]?.q && home.faq?.[key]?.a)
    .map(key => ({
      '@type': 'Question',
      name: home.faq[key].q,
      acceptedAnswer: { '@type': 'Answer', text: home.faq[key].a }
    }));
  const faqData = faqEntries.length ? { '@context': 'https://schema.org', '@type': 'FAQPage', mainEntity: faqEntries } : null;
  const meta = (attribute, name, content) => `<meta ${attribute}="${name}" content="${escape(content)}" data-prerendered>`;
  return [
    meta('name', 'description', home.meta.description),
    meta('property', 'og:site_name', 'Indezy'),
    meta('property', 'og:type', 'website'),
    meta('property', 'og:title', home.meta.title),
    meta('property', 'og:description', home.meta.description),
    meta('property', 'og:url', url),
    meta('property', 'og:image', image),
    meta('property', 'og:image:width', '1200'),
    meta('property', 'og:image:height', '630'),
    meta('property', 'og:image:alt', home.meta.title),
    meta('property', 'og:locale', isEn ? 'en_US' : 'fr_FR'),
    meta('property', 'og:locale:alternate', isEn ? 'fr_FR' : 'en_US'),
    meta('name', 'twitter:card', 'summary_large_image'),
    meta('name', 'twitter:title', home.meta.title),
    meta('name', 'twitter:description', home.meta.description),
    meta('name', 'twitter:image', image),
    `<link rel="canonical" href="${url}" data-prerendered>`,
    `<link rel="alternate" hreflang="fr" href="${site}/" data-prerendered>`,
    `<link rel="alternate" hreflang="en" href="${site}/en" data-prerendered>`,
    `<link rel="alternate" hreflang="x-default" href="${site}/" data-prerendered>`,
    `<script type="application/ld+json" data-prerendered>${JSON.stringify(data).replace(/</g, '\\u003c')}</script>`,
    ...(faqData ? [`<script type="application/ld+json" data-prerendered>${JSON.stringify(faqData).replace(/</g, '\\u003c')}</script>`] : [])
  ].join('\n  ');
}

/** The page's text, in the order the app shows it, with header and footer outside main (WCAG 2.4.1). */
export function body(home, language = 'fr') {
  const isEn = language === 'en';
  const homePath = PATHS[language];
  const helpPath = isEn ? '/en/help' : '/aide';
  const faqPath = `${helpPath}/faq`;
  const section = (title, items) => `<section><h2>${escape(title)}</h2>${items}</section>`;
  const features = FEATURES
    .filter(key => home.features[key])
    .map(key => `<article><h3>${escape(home.features[key].title)}</h3><p>${escape(home.features[key].text)}</p></article>`).join('');
  const tools = home.tools
    ? section(home.tools.title, ['tjm', 'facturx', 'barometer']
        .filter(key => home.tools[key])
        .map(key => `<article><h3>${escape(home.tools[key].title)}</h3><p>${escape(home.tools[key].text)}</p></article>`).join(''))
    : '';
  const screens = SCREENS
    .filter(key => home.screens?.[key])
    .map(key => `<figure><img src="assets/screens/${key}-${language}-light.jpg" width="1280" height="800" loading="lazy" alt="${escape(home.screens[key].alt)}"><figcaption>${escape(home.screens[key].caption)}</figcaption></figure>`)
    .join('');
  const steps = ['profile', 'network', 'opportunities', 'pipeline', 'reports']
    .map(key => `<li><h3>${escape(home.steps[key].title)}</h3><p>${escape(home.steps[key].text)}</p></li>`).join('');
  const trust = TRUST_KEYS
    .filter(key => home.trust?.[key])
    .map(key => `<li><h3>${escape(home.trust[key].title)}</h3><p>${escape(home.trust[key].text)}</p></li>`).join('');
  const faq = QUESTIONS
    .filter(key => home.faq?.[key])
    .map(key => `<details open><summary>${escape(home.faq[key].q)}</summary>${home.faq[key].a ? `<p>${escape(home.faq[key].a)}</p>` : ''}</details>`)
    .join('') + `<p><a href="${faqPath}">${escape(home.faq.more)}</a></p>`;
  const closing = home.closing
    ? section(home.closing.title, `<p>${escape(home.closing.text)}</p><p><a href="/register">${escape(home.signUp)}</a> <a href="/login">${escape(home.signIn)}</a> <a href="/market-report">${escape(home.closing.marketReport)}</a></p>`)
    : '';
  const header = `<header class="prerendered-header"><a href="${homePath}"><strong>Indezy</strong></a>` +
    `<nav><a href="/">FR</a> <a href="/en">EN</a> <a href="/register">${escape(home.signUp)}</a> <a href="/login">${escape(home.signIn)}</a></nav></header>`;
  const main = `<main class="prerendered-home"><p>${escape(home.hero.eyebrow)}</p><h1>${escape(home.hero.title)}</h1>` +
    `<p>${escape(home.hero.lead)}</p>` +
    section(home.features.title, features) +
    tools +
    (screens ? section(home.screens.title, screens) : '') +
    section(home.steps.title, `<ol>${steps}</ol>`) +
    section(home.trust.title, `<ul>${trust}</ul>`) +
    section(home.faq.title, faq) + closing + `</main>`;
  const footer = `<footer class="prerendered-footer"><p>${escape(home.footer)}</p>` +
    `<nav><a href="${helpPath}">${isEn ? 'Help' : 'Aide'}</a> <a href="/contact">${escape(home.contact)}</a> ` +
    `<a href="/legal/notice">${isEn ? 'Legal notice' : 'Mentions légales'}</a> ` +
    `<a href="/legal/privacy">${isEn ? 'Privacy' : 'Confidentialité'}</a> ` +
    `<a href="/legal/terms">${isEn ? 'Terms' : 'CGU'}</a></nav></footer>`;
  return `${header}${main}${footer}`;
}

/** The built index.html made into the page in {@code language}. */
export function page(index, home, language, site = SITE) {
  return index
    .replace(/<html lang="[^"]*">/, `<html lang="${language}">`)
    .replace(/<title>[^<]*<\/title>/, `<title>${escape(home.meta.title)}</title>`)
    .replace(/\s*<meta name="description"[^>]*>/, '')
    .replace('</head>', `  ${head(home, language, site)}\n</head>`)
    .replace(/<app-root>\s*<\/app-root>/, `<app-root>${body(home, language)}</app-root>`);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const dist = process.argv[2] ?? 'dist/indezy-web/browser';
  const index = readFileSync(join(dist, 'index.html'), 'utf8');
  for (const language of ['fr', 'en']) {
    const home = JSON.parse(readFileSync(join(dist, 'assets', 'i18n', `${language}.json`), 'utf8')).home;
    writeFileSync(join(dist, `home-${language}.html`), page(index, home, language));
  }
  console.log(`Presentation page written to ${dist}/home-fr.html and home-en.html`);
}
