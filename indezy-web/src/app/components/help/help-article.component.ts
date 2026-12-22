import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink, RouterLinkActive } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { useAddressLanguage } from './help-language';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../environments/environment';

import { AuthService } from '../../services/auth/auth.service';
import { MarkdownHeading } from '../../shared/components/markdown/markdown';
import { MarkdownViewComponent } from '../../shared/components/markdown/markdown-view.component';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { PublicSeoService } from '../../shared/services/public-seo.service';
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

  ngOnInit(): void {
    useAddressLanguage(this.route, this.auth, this.translate);
    const language = this.route.snapshot?.data?.['language'];
    this.basePath = language === 'fr' ? '/aide' : language === 'en' ? '/en/help' : '/help';
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.article = helpArticle(params.get('slug'));
      if (this.article) {
        this.pageTitle.nameCurrentPageAfter(`help.articles.${this.article.slug}.title`);
        if (!this.auth.isAuthenticated()) {
          const lang: 'fr' | 'en' = language === 'en' ? 'en' : language === 'fr' ? 'fr'
            : (this.translate.getCurrentLang?.() || this.translate.currentLang) === 'en' ? 'en' : 'fr';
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
      }
      const at = this.article ? HELP_ARTICLES.indexOf(this.article) : -1;
      this.previous = at > 0 ? HELP_ARTICLES[at - 1] : undefined;
      this.next = at >= 0 && at < HELP_ARTICLES.length - 1 ? HELP_ARTICLES[at + 1] : undefined;
      this.headings = [];
      this.answered = this.article && answeredOnThisDevice().includes(this.article.slug) ? true : null;
      this.changes.markForCheck();
      window.scrollTo?.({ top: 0 });
      document.querySelector('.app-main-content')?.scrollTo?.({ top: 0 });
    });
  }

  showHeadings(headings: MarkdownHeading[]): void {
    this.headings = headings;
    this.changes.markForCheck();
  }

  /** Counts whether the article helped (nothing about who said it), once on this device. */
  answer(helpful: boolean): void {
    const slug = this.article?.slug;
    if (!slug || this.answered !== null) {
      return;
    }
    this.answered = helpful;
    try {
      localStorage.setItem(HelpArticleComponent.ANSWERED_KEY, JSON.stringify([...answeredOnThisDevice(), slug].slice(-100)));
    } catch {
      // Storage refused (private browsing): the question may come back.
    }
    this.http.post(`${environment.apiUrl}/public/help/${slug}/feedback`, { helpful }).subscribe({ error: () => undefined });
  }

  /** Scrolls to a section of the article. */
  jump(event: Event, id: string): void {
    event.preventDefault();
    const reduced = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    document.getElementById(id)?.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'start' });
  }
}

function answeredOnThisDevice(): string[] {
  try {
    const stored = JSON.parse(localStorage.getItem('indezy.help.answered') ?? '[]');
    return Array.isArray(stored) ? stored.filter((slug): slug is string => typeof slug === 'string') : [];
  } catch {
    return [];
  }
}
