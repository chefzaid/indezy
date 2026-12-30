// Writes the help center as static HTML after the build (see docs/features.md#help-center-and-legal-pages), so search
// engines read it without running the app: /aide and /aide/<slug> in French, /en/help and /en/help/<slug> in English,
// each the built index.html with the article's title, description, canonical address and languages in its head and its
// text in <app-root>, which the app replaces once it starts; and sitemap.xml with the presentation and help pages.
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { SITE, escape } from './prerender-home.mjs';

/** Where the help is in each language. */
export const HELP_PATHS = { fr: '/aide', en: '/en/help' };

/** The articles' slugs, in reading order, as help-articles.ts lists them. */
export function slugsOf(source) {
  return [...source.matchAll(/slug: '([a-z0-9-]+)'/g)].map(match => match[1]);
}

/** An id for a heading, matching src/app/shared/components/markdown/markdown.ts. */
function headingId(text) {
  return text.replace(/œ/gi, 'oe').replace(/æ/gi, 'ae')
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
}

/** A line's inline Markdown as HTML: links (to other articles in the same language), bold, italic and code. */
function inline(text, language) {
  return escape(text)
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/(^|\W)_([^_]+)_(?=\W|$)/g, '$1<em>$2</em>')
    .replace(/(^|\W)\*([^*]+)\*(?=\W|$)/g, '$1<em>$2</em>')
    .replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (whole, label, href) => {
      const article = /^\/help\/([a-z0-9-]+)$/.exec(href);
      const target = article ? `${HELP_PATHS[language]}/${article[1]}` : href === '/help' ? HELP_PATHS[language] : href;
      return /^(\/|https:\/\/)/.test(target) ? `<a href="${target}">${label}</a>` : label;
    });
}

/** The article's Markdown as plain HTML: headings, paragraphs, lists, quotes, code blocks and semantic tables; images left out. */
export function markdown(source, language) {
  const html = [];
  const usedIds = new Map();
  let list = null;
  let paragraph = [];
  let table = [];
  let codeBlock = null;
  const flush = () => {
    if (paragraph.length) {
      html.push(`<p>${inline(paragraph.join(' '), language)}</p>`);
      paragraph = [];
    }
    if (list) {
      html.push(`<${list.tag}>${list.items.map(item => `<li>${inline(item, language)}</li>`).join('')}</${list.tag}>`);
      list = null;
    }
    if (table.length) {
      const dataRows = table.filter(row => !/^\|?\s*:?-{3,}/.test(row))
        .map(row => row.replace(/^\||\|$/g, '').split('|').map(cell => inline(cell.trim(), language)));
      if (dataRows.length) {
        const [header, ...body] = dataRows;
        const headHtml = `<thead><tr>${header.map(cell => `<th>${cell}</th>`).join('')}</tr></thead>`;
        const bodyHtml = body.length ? `<tbody>${body.map(row => `<tr>${row.map(cell => `<td>${cell}</td>`).join('')}</tr>`).join('')}</tbody>` : '';
        html.push(`<table>${headHtml}${bodyHtml}</table>`);
      }
      table = [];
    }
  };
  for (const raw of source.split(/\r?\n/)) {
    const line = raw.trimEnd();
    if (line.trimStart().startsWith('```')) {
      if (codeBlock !== null) {
        html.push(`<pre><code>${escape(codeBlock.join('\n'))}</code></pre>`);
        codeBlock = null;
      } else {
        flush();
        codeBlock = [];
      }
      continue;
    }
    if (codeBlock !== null) {
      codeBlock.push(raw);
      continue;
    }
    const heading = /^(#{1,4})\s+(.*)$/.exec(line);
    const bullet = /^\s*[-*]\s+(.*)$/.exec(line);
    const numbered = /^\s*\d+\.\s+(.*)$/.exec(line);
    if (!line.trim() || /^!\[/.test(line.trim())) {
      flush();
    } else if (heading) {
      flush();
      const level = Math.min(Math.max(heading[1].length, 2), 4);
      if (level === 2) {
        const base = headingId(heading[2]) || 'section';
        const count = usedIds.get(base) ?? 0;
        usedIds.set(base, count + 1);
        const id = count === 0 ? base : `${base}-${count + 1}`;
        html.push(`<h2 id="${id}">${inline(heading[2], language)}</h2>`);
      } else {
        html.push(`<h${level}>${inline(heading[2], language)}</h${level}>`);
      }
    } else if (line.startsWith('|')) {
      if (paragraph.length || list) {
        flush();
      }
      table.push(line);
    } else if (bullet || numbered) {
      const tag = bullet ? 'ul' : 'ol';
      if (paragraph.length || table.length || (list && list.tag !== tag)) {
        flush();
      }
      list ??= { tag, items: [] };
      list.items.push((bullet ?? numbered)[1]);
    } else if (line.startsWith('>')) {
      flush();
      html.push(`<blockquote><p>${inline(line.replace(/^>\s?/, ''), language)}</p></blockquote>`);
    } else if (list) {
      list.items[list.items.length - 1] += ' ' + line.trim();
    } else {
      paragraph.push(line.trim());
    }
  }
  if (codeBlock !== null) {
    html.push(`<pre><code>${escape(codeBlock.join('\n'))}</code></pre>`);
  }
  flush();
  return html.join('\n');
}

/** The head tags of a help page: description, canonical, hreflang, Open Graph and Twitter Card. */
export function head(title, description, slug, language, site = SITE) {
  const path = suffix => `${site}${HELP_PATHS[suffix]}${slug ? '/' + slug : ''}`;
  const isEn = language === 'en';
  const image = `${site}/assets/brand/${isEn ? 'og-image-en.png' : 'og-image.png'}`;
  return [
    `<meta name="description" content="${escape(description)}" data-prerendered>`,
    `<link rel="canonical" href="${path(language)}" data-prerendered>`,
    `<link rel="alternate" hreflang="fr" href="${path('fr')}" data-prerendered>`,
    `<link rel="alternate" hreflang="en" href="${path('en')}" data-prerendered>`,
    `<link rel="alternate" hreflang="x-default" href="${path('fr')}" data-prerendered>`,
    `<meta property="og:site_name" content="Indezy" data-prerendered>`,
    `<meta property="og:type" content="${slug ? 'article' : 'website'}" data-prerendered>`,
    `<meta property="og:title" content="${escape(title)}" data-prerendered>`,
    `<meta property="og:description" content="${escape(description)}" data-prerendered>`,
    `<meta property="og:url" content="${path(language)}" data-prerendered>`,
    `<meta property="og:locale" content="${isEn ? 'en_US' : 'fr_FR'}" data-prerendered>`,
    `<meta property="og:locale:alternate" content="${isEn ? 'fr_FR' : 'en_US'}" data-prerendered>`,
    `<meta property="og:image" content="${image}" data-prerendered>`,
    `<meta property="og:image:width" content="1200" data-prerendered>`,
    `<meta property="og:image:height" content="630" data-prerendered>`,
    `<meta name="twitter:card" content="summary_large_image" data-prerendered>`,
    `<meta name="twitter:title" content="${escape(title)}" data-prerendered>`,
    `<meta name="twitter:description" content="${escape(description)}" data-prerendered>`,
    `<meta name="twitter:image" content="${image}" data-prerendered>`
  ].join('\n  ');
}

/** The built index.html made into a help page. */
export function page(index, { title, description, body, slug }, language, site = SITE) {
  return index
    .replace(/<html lang="[^"]*">/, `<html lang="${language}">`)
    .replace(/<title>[^<]*<\/title>/, `<title>${escape(title)}</title>`)
    .replace(/\s*<meta name="description"[^>]*>/, '')
    .replace('</head>', `  ${head(title, description, slug, language, site)}\n</head>`)
    .replace(/<app-root>\s*<\/app-root>/, `<app-root><main class="prerendered-help">${body}</main></app-root>`);
}

/** The help center's own page: its title and every article with its summary. */
export function centerBody(help, slugs, language) {
  const items = slugs.map(slug => `<li><a href="${HELP_PATHS[language]}/${slug}">${escape(help.articles[slug].title)}</a>: ` +
    `${escape(help.articles[slug].summary)}</li>`).join('');
  return `<h1>${escape(help.title)}</h1><ul>${items}</ul>`;
}

/** sitemap.xml: the presentation page, the help center and public pages, with lastmod and language alternates. */
export function sitemap(slugs, site = SITE, lastmod = new Date().toISOString().slice(0, 10)) {
  const entry = (fr, en) => [fr, en].map(loc => `  <url>\n    <loc>${site}${loc}</loc>\n    <lastmod>${lastmod}</lastmod>\n` +
    `    <xhtml:link rel="alternate" hreflang="fr" href="${site}${fr}"/>\n` +
    `    <xhtml:link rel="alternate" hreflang="en" href="${site}${en}"/>\n` +
    `    <xhtml:link rel="alternate" hreflang="x-default" href="${site}${fr}"/>\n  </url>`).join('\n');
  const single = path => `  <url>\n    <loc>${site}${path}</loc>\n    <lastmod>${lastmod}</lastmod>\n  </url>`;
  const entries = [entry('/', '/en'), entry(HELP_PATHS.fr, HELP_PATHS.en),
    ...slugs.map(slug => entry(`${HELP_PATHS.fr}/${slug}`, `${HELP_PATHS.en}/${slug}`)),
    entry('/calculateur-tjm', '/en/tjm-calculator'),
    entry('/verificateur-facturx', '/en/facturx-checker'),
    single('/market-report')];
  return '<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" ' +
    `xmlns:xhtml="http://www.w3.org/1999/xhtml">\n${entries.join('\n')}\n</urlset>\n`;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const dist = process.argv[2] ?? 'dist/indezy-web/browser';
  const index = readFileSync(join(dist, 'index.html'), 'utf8');
  const slugs = slugsOf(readFileSync('src/app/components/help/help-articles.ts', 'utf8'));
  for (const language of ['fr', 'en']) {
    const help = JSON.parse(readFileSync(join(dist, 'assets', 'i18n', `${language}.json`), 'utf8')).help;
    writeFileSync(join(dist, `help-${language}.html`), page(index, { title: `${help.title} – Indezy`, description: help.subtitle ?? help.title,
      body: centerBody(help, slugs, language), slug: null }, language));
    for (const slug of slugs) {
      const article = help.articles[slug];
      const text = readFileSync(join(dist, 'assets', 'help', language, `${slug}.md`), 'utf8');
      writeFileSync(join(dist, `help-${language}-${slug}.html`), page(index, { title: `${article.title} – ${help.title} – Indezy`,
        description: article.summary, body: `<h1>${escape(article.title)}</h1>\n${markdown(text, language)}`, slug }, language));
    }
  }
  writeFileSync(join(dist, 'sitemap.xml'), sitemap(slugs));
  console.log(`Help center written to ${dist}/help-<fr|en>[-<slug>].html (${slugs.length} articles) and sitemap.xml`);
}
