import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { useAddressLanguage } from './help-language';
import { debounceTime, distinctUntilChanged, map, of, switchMap, tap } from 'rxjs';

import { AuthService } from '../../services/auth/auth.service';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { PublicSeoService } from '../../shared/services/public-seo.service';
import { currentLanguage } from '../../shared/locale/app-locale';
import { HELP_ARTICLES, HELP_SECTIONS, HelpArticle, HelpSection } from './help-articles';
import { HelpHit, HelpSearchService, highlightTerms } from './help-search.service';
import { countKey } from '../../shared/utils/count-key';

/**
 * The help center (`/help`, open without an account): how Indezy works, area by area, each article with screenshots; a
 * search over their titles, summaries and text; and the legal pages.
 */
@Component({
  selector: 'app-help-center',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, TranslateModule,
    PageHeaderComponent, PublicPageHeaderComponent],
  templateUrl: './help-center.component.html',
  styleUrls: ['./help-center.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class HelpCenterComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;
  readonly highlightTerms = highlightTerms;

  private readonly searcher = inject(HelpSearchService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);
  private readonly translate = inject(TranslateService);
  private readonly seo = inject(PublicSeoService);

  /** Preserves the localized help URL prefix (/aide, /en/help, or /help) across article links. */
  basePath = '/help';
  readonly sections = HELP_SECTIONS;
  readonly query = new FormControl('', { nonNullable: true });
  /** The articles found while a search is typed (two characters or more); none otherwise. */
  hits: HelpHit[] | null = null;
  searching = false;

  clearSearch(): void {
    this.query.setValue('');
    this.hits = null;
    this.searching = false;
    this.changes.markForCheck();
  }

  articles(section: HelpSection): HelpArticle[] {
    return HELP_ARTICLES.filter(article => article.section === section);
  }

  ngOnInit(): void {
    useAddressLanguage(this.route, this.auth, this.translate);
    const language = this.route.snapshot?.data?.['language'];
    this.basePath = language === 'fr' ? '/aide' : language === 'en' ? '/en/help' : '/help';
    if (!this.auth.isAuthenticated()) {
      const lang: 'fr' | 'en' = language === 'en' ? 'en' : language === 'fr' ? 'fr' : currentLanguage(this.translate);
      this.seo.apply({
        title: `${this.translate.instant('help.title')} – Indezy`,
        description: this.translate.instant('help.subtitle'),
        canonicalPath: lang === 'en' ? '/en/help' : '/aide',
        alternates: { fr: '/aide', en: '/en/help' },
        language: lang
      });
    }
    this.query.valueChanges.pipe(
      debounceTime(200),
      map(typed => typed.trim()),
      distinctUntilChanged(),
      tap(typed => {
        this.searching = typed.length >= 2;
        this.changes.markForCheck();
      }),
      switchMap(typed => typed.length < 2 ? of(null) : this.searcher.search(typed)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(hits => {
      this.hits = hits;
      this.searching = false;
      this.changes.markForCheck();
    });
  }
}
