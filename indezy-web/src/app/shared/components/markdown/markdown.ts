import { Marked, Tokens } from 'marked';

/** A heading of a rendered article, for its table of contents. */
export interface MarkdownHeading {
  id: string;
  text: string;
}

export interface RenderMarkdownOptions {
  /** Swaps bundled `/assets/screens/*-light.jpg` screenshots to their `-dark.jpg` variants. */
  dark?: boolean;
}

/** An id for a heading: lower-case words joined by dashes, ligatures expanded and accents dropped. */
export function headingId(text: string): string {
  return text.replace(/œ/gi, 'oe').replace(/æ/gi, 'ae')
    .normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
}

function escapeHtml(text: string): string {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

function isSafeUrl(href: string): boolean {
  const trimmed = href.trim();
  return (trimmed.startsWith('/') && !trimmed.startsWith('//')) || trimmed.startsWith('#') || /^https?:\/\//i.test(trimmed) || /^mailto:/i.test(trimmed);
}

/** The text of rendered HTML as read: its entities (apostrophes, ampersands, quotes) turned back into characters. */
function decodeEntities(text: string): string {
  return text.replace(/&#39;/g, '\'').replace(/&quot;/g, '"').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
}

/** Markdown as HTML, its second-level headings given unique ids (and listed), its images loaded lazily. */
export function renderMarkdown(source: string, options: RenderMarkdownOptions = {}): { html: string; headings: MarkdownHeading[] } {
  const headings: MarkdownHeading[] = [];
  const usedIds = new Map<string, number>();
  const marked = new Marked({
    gfm: true,
    renderer: {
      heading({ tokens, depth }: Tokens.Heading): string {
        const text = this.parser.parseInline(tokens);
        const plain = decodeEntities(text.replace(/<[^<>]+>/g, ''));
        if (depth !== 2) {
          return `<h${depth}>${text}</h${depth}>`;
        }
        const base = headingId(plain) || `section-${headings.length + 1}`;
        const count = usedIds.get(base) ?? 0;
        usedIds.set(base, count + 1);
        const id = count === 0 ? base : `${base}-${count + 1}`;
        headings.push({ id, text: plain });
        return `<h2 id="${id}">${text}</h2>`;
      },
      image({ href, text }: Tokens.Image): string {
        if (!isSafeUrl(href)) {
          return escapeHtml(text);
        }
        const resolved = options.dark ? href.replace(/^(\/assets\/screens\/[^"']+)-light\.jpg$/, '$1-dark.jpg') : href;
        const safeText = escapeHtml(text);
        return `<figure><img src="${escapeHtml(resolved)}" alt="${safeText}" loading="lazy"><figcaption>${safeText}</figcaption></figure>`;
      },
      link({ href, title, tokens }: Tokens.Link): string {
        const label = this.parser.parseInline(tokens);
        if (!href || !isSafeUrl(href)) {
          return label;
        }
        const titleAttr = title ? ` title="${escapeHtml(title)}"` : '';
        const external = /^https?:\/\//i.test(href.trim()) ? ' target="_blank" rel="noopener noreferrer"' : '';
        return `<a href="${escapeHtml(href)}"${titleAttr}${external}>${label}</a>`;
      },
      html({ text }: Tokens.HTML | Tokens.Tag): string {
        return escapeHtml(text);
      }
    }
  });
  const html = marked.parse(source, { async: false })
    .replace(/<table>/g, '<div class="table-scroll" tabindex="0"><table>')
    .replace(/<\/table>/g, '</table></div>')
    .replace(/<pre>/g, '<pre tabindex="0">');
  return { html, headings };
}

/** The text of an article without its Markdown, for searching it. */
export function plainText(source: string): string {
  return source.replace(/!\[[^[\]]*\]\([^()]*\)/g, ' ').replace(/\[([^[\]]*)\]\([^()]*\)/g, '$1').replace(/[#>*_`|-]+/g, ' ')
    .replace(/\s+/g, ' ').trim();
}
