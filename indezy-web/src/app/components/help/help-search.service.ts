import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { TranslateService } from '@ngx-translate/core';
import { Observable, catchError, forkJoin, map, of, shareReplay } from 'rxjs';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { plainText } from '../../shared/components/markdown/markdown';
import { articleLanguage } from '../../shared/components/markdown/markdown-view.component';
import { HELP_ARTICLES, HelpArticle } from './help-articles';

/** An article found by a search, with the words around the first match. */
export interface HelpHit {
  article: HelpArticle;
  excerpt: string | null;
}

export interface HighlightSegment {
  text: string;
  hit: boolean;
}

function fold(value: string): string {
  return value.replace(/œ/gi, 'oe').replace(/æ/gi, 'ae')
    .normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
}

function queryTerms(query: string): string[] {
  return fold(query).split(/\s+/).filter(term => term.length > 0);
}

/** The words around the first place the text holds all query terms, accents and case aside; none when any term is missing. */
export function excerptAround(text: string, query: string, room = 90): string | null {
  const terms = queryTerms(query);
  if (!terms.length) {
    return null;
  }
  const folded = fold(text);
  let earliest = -1;
  let earliestLen = 0;
  for (const term of terms) {
    const at = folded.indexOf(term);
    if (at < 0) {
      return null;
    }
    if (earliest < 0 || at < earliest) {
      earliest = at;
      earliestLen = term.length;
    }
  }
  let start = Math.max(0, earliest - room);
  let end = Math.min(text.length, earliest + earliestLen + room);
  // Snap to word boundaries when cutting mid-word, unless snapping would drop the match.
  if (start > 0 && !/\s/.test(text[start - 1]) && !/\s/.test(text[start])) {
    const space = text.indexOf(' ', start);
    if (space > 0 && space < earliest) {
      start = space + 1;
    }
  }
  if (end < text.length && !/\s/.test(text[end]) && !/\s/.test(text[end - 1])) {
    const space = text.lastIndexOf(' ', end);
    if (space > earliest + earliestLen) {
      end = space;
    }
  }
  return (start > 0 ? '…' : '') + text.slice(start, end).trim() + (end < text.length ? '…' : '');
}

/** Splits text into plain and matched segments for safe `<mark>` rendering (no innerHTML). */
export function highlightTerms(text: string, query: string): HighlightSegment[] {
  const terms = [...new Set(queryTerms(query))].sort((a, b) => b.length - a.length);
  if (!terms.length || !text) {
    return text ? [{ text, hit: false }] : [];
  }
  const folded = fold(text);
  const ranges: [number, number][] = [];
  for (const term of terms) {
    let from = 0;
    while (from < folded.length) {
      const idx = folded.indexOf(term, from);
      if (idx < 0) {
        break;
      }
      ranges.push([idx, Math.min(text.length, idx + term.length)]);
      from = idx + term.length;
    }
  }
  if (!ranges.length) {
    return [{ text, hit: false }];
  }
  ranges.sort((a, b) => a[0] - b[0]);
  const merged: [number, number][] = [];
  for (const [s, e] of ranges) {
    const last = merged[merged.length - 1];
    if (last && s <= last[1]) {
      last[1] = Math.max(last[1], e);
    } else {
      merged.push([s, e]);
    }
  }
  const segments: HighlightSegment[] = [];
  let cursor = 0;
  for (const [s, e] of merged) {
    if (s > cursor) {
      segments.push({ text: text.slice(cursor, s), hit: false });
    }
    segments.push({ text: text.slice(s, e), hit: true });
    cursor = e;
  }
  if (cursor < text.length) {
    segments.push({ text: text.slice(cursor), hit: false });
  }
  return segments;
}

/** The search over the help articles, in the help center and the help panel: their titles, summaries and text. */
@Injectable({ providedIn: 'root' })
export class HelpSearchService {
  private readonly http = inject(HttpClient);
  private readonly translate = inject(TranslateService);
  private readonly texts: Record<string, Record<string, string>> = {};
  private readonly inflight: Record<string, Observable<Record<string, string>>> = {};

  /** The articles whose title, summary or text holds all query terms, those matching by title first. */
  search(typed: string): Observable<HelpHit[]> {
    return this.load().pipe(map(texts => {
      const byTitle: HelpHit[] = [];
      const byText: HelpHit[] = [];
      for (const article of HELP_ARTICLES) {
        const title = this.translate.instant(`help.articles.${article.slug}.title`) + ' ' +
          this.translate.instant(`help.articles.${article.slug}.summary`);
        const body = texts[article.slug] ?? '';
        const excerpt = excerptAround(body, typed);
        if (excerptAround(title, typed) !== null) {
          byTitle.push({ article, excerpt });
        } else if (excerpt !== null) {
          byText.push({ article, excerpt });
        } else if (excerptAround(`${title} ${body}`, typed) !== null) {
          byText.push({ article, excerpt: excerptAround(body, queryTerms(typed)[0] ?? typed) });
        }
      }
      return [...byTitle, ...byText];
    }));
  }

  /** Every article's text in the reading language, deduplicated in flight and never caching failed loads. */
  private load(): Observable<Record<string, string>> {
    const language = articleLanguage(this.translate);
    if (this.texts[language]) {
      return of(this.texts[language]);
    }
    if (this.inflight[language]) {
      return this.inflight[language];
    }
    const context = new HttpContext().set(SILENT_HTTP_ERRORS, true);
    const request$ = forkJoin(HELP_ARTICLES.map(article =>
      this.http.get(`assets/help/${language}/${article.slug}.md`, { responseType: 'text', context }).pipe(
        map(source => ({ slug: article.slug, text: plainText(source), ok: true })),
        catchError(() => of({ slug: article.slug, text: '', ok: false }))
      )
    )).pipe(
      map(entries => {
        const mapBySlug = Object.fromEntries(entries.map(entry => [entry.slug, entry.text]));
        if (entries.every(entry => entry.ok)) {
          this.texts[language] = mapBySlug;
        }
        delete this.inflight[language];
        return mapBySlug;
      }),
      shareReplay(1)
    );
    this.inflight[language] = request$;
    return request$;
  }
}
