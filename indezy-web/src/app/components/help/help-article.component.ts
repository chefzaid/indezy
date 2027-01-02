import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink, RouterLinkActive } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { useAddressLanguage } from './help-language';
import { HttpClient, HttpContext } from '@angular/common/http';
import { environment } from '../../../environments/environment';

import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { AuthService } from '../../services/auth/auth.service';
import { MarkdownHeading } from '../../shared/components/markdown/markdown';
import { MarkdownViewComponent } from '../../shared/components/markdown/markdown-view.component';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { PublicSeoService } from '../../shared/services/public-seo.service';
import { currentLanguage } from '../../shared/locale/app-locale';
import { HELP_ARTICLES, HelpArticle, helpArticle } from './help-articles';
import { TranslatedTitleStrategy } from '../../shared/services/translated-title.strategy';

/**
 * A help article (`/help/<slug>`): the articles listed on the left, the one read in the middle with its sections listed
 * beside it on a wide screen, the previous and next article at its foot.
 */
@Component({
  selector: 'app-help-article',
  imports: [RouterLink, RouterLinkActive, MatIconModule, TranslateModule, MarkdownViewComponent, PublicPageHeaderComponent],
  templateUrl: './help-article.component.html',
  styleUrls: ['./help-article.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class HelpArticleComponent implements OnInit {
  /** Names the browser tab after what the page shows. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly route = inject(ActivatedRoute);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  readonly auth = inject(AuthService);
  private readonly http = inject(HttpClient);
  private readonly translate = inject(TranslateService);
  private readonly seo = inject(PublicSeoService);

  /** The articles answered on this device, so Was this helpful? is asked once each. */
  private static readonly ANSWERED_KEY = 'indezy.help.answered';
  /** Whether the article read was answered: true or false once it was, null before. */
  answered: boolean | null = null;

  readonly articles = HELP_ARTICLES;
  /** Preserves the localized help URL prefix (/aide, /en/help, or /help) across article links. */
  basePath = '/help';
  article: HelpArticle | undefined;
  previous: HelpArticle | undefined;
  next: HelpArticle | undefined;
  headings: MarkdownHeading[] = [];
  private pendingFragment: string | null = null;

  ngOnInit(): void {
    useAddressLanguage(this.route, this.auth, this.translate);
    const language = this.route.snapshot?.data?.['language'];
    this.basePath = language === 'fr' ? '/aide' : language === 'en' ? '/en/help' : '/help';
    this.route.fragment?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(fragment => {
      this.pendingFragment = fragment;
      if (fragment && this.headings.length) {
        this.scrollToHeading(fragment, false);
      }
    });
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.article = helpArticle(params.get('slug'));
      if (this.article) {
        this.pageTitle.nameCurrentPageAfter(`help.articles.${this.article.slug}.title`);
        if (!this.auth.isAuthenticated()) {
          const lang: 'fr' | 'en' = language === 'en' ? 'en' : language === 'fr' ? 'fr' : currentLanguage(this.translate);
          const articleTitle = this.translate.instant(`help.articles.${this.article.slug}.title`);
          const helpTitle = this.translate.instant('help.title');
          this.seo.apply({
            title: `${articleTitle} – ${helpTitle} – Indezy`,
            description: this.translate.instant(`help.articles.${this.article.slug}.summary`),
            canonicalPath: `${lang === 'en' ? '/en/help' : '/aide'}/${this.article.slug}`,
            alternates: { fr: `/aide/${this.article.slug}`, en: `/en/help/${this.article.slug}` },
            language: lang,
            ogType: 'article'
          });
        }
      } else {
        this.pageTitle.nameCurrentPageAfter('help.notFound');
      }
      const at = this.article ? HELP_ARTICLES.indexOf(this.article) : -1;
      this.previous = at > 0 ? HELP_ARTICLES[at - 1] : undefined;
      this.next = at >= 0 && at < HELP_ARTICLES.length - 1 ? HELP_ARTICLES[at + 1] : undefined;
      this.headings = [];
      const saved = this.article ? answeredOnThisDevice()[this.article.slug] : undefined;
      this.answered = saved !== undefined ? saved : null;
      this.changes.markForCheck();
      if (!this.pendingFragment) {
        window.scrollTo?.({ top: 0 });
        document.querySelector('.app-main-content')?.scrollTo?.({ top: 0 });
      }
    });
  }

  showHeadings(headings: MarkdownHeading[]): void {
    this.headings = headings;
    this.changes.markForCheck();
    const fragment = this.pendingFragment ?? this.route.snapshot?.fragment ?? null;
    if (fragment) {
      this.pendingFragment = null;
      setTimeout(() => this.scrollToHeading(fragment, false));
    }
  }

  submittingFeedback = false;

  /** Counts whether the article helped (nothing about who said it), once on this device. */
  answer(helpful: boolean): void {
    const slug = this.article?.slug;
    if (!slug || this.answered !== null || this.submittingFeedback) {
      return;
    }
    this.submittingFeedback = true;
    this.answered = helpful;
    try {
      const updated = { ...answeredOnThisDevice(), [slug]: helpful };
      const entries = Object.entries(updated).slice(-100);
      localStorage.setItem(HelpArticleComponent.ANSWERED_KEY, JSON.stringify(Object.fromEntries(entries)));
    } catch {
      // Storage refused (private browsing): the question may come back.
    }
    this.http.post(`${environment.apiUrl}/public/help/${slug}/feedback`, { helpful },
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => { this.submittingFeedback = false; this.changes.markForCheck(); },
        error: () => { this.submittingFeedback = false; this.changes.markForCheck(); }
      });
  }

  /** Scrolls to a section of the article, updates URL fragment, and moves focus for keyboard readers. */
  jump(event: Event, id: string): void {
    event.preventDefault();
    try {
      history.replaceState(null, '', `#${id}`);
    } catch {
      // History update optional in sandboxed frames.
    }
    this.scrollToHeading(id, true);
  }

  private scrollToHeading(id: string, focusHeading: boolean): void {
    const target = document.getElementById(id);
    if (!target) {
      return;
    }
    const reduced = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    target.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'start' });
    if (focusHeading) {
      target.setAttribute('tabindex', '-1');
      target.focus({ preventScroll: true });
    }
  }
}

function answeredOnThisDevice(): Record<string, boolean> {
  try {
    const stored = JSON.parse(localStorage.getItem('indezy.help.answered') ?? '{}');
    if (Array.isArray(stored)) {
      return Object.fromEntries(stored.filter((slug): slug is string => typeof slug === 'string').map(slug => [slug, true]));
    }
    if (stored && typeof stored === 'object') {
      const result: Record<string, boolean> = {};
      for (const [slug, val] of Object.entries(stored)) {
        if (typeof val === 'boolean') {
          result[slug] = val;
        }
      }
      return result;
    }
    return {};
  } catch {
    return {};
  }
}
