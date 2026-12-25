import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { debounceTime, distinctUntilChanged, map, of, switchMap, tap } from 'rxjs';
import { MarkdownViewComponent, articleLanguage } from '../../shared/components/markdown/markdown-view.component';
import { HELP_ARTICLES, HelpArticle } from './help-articles';
import { HelpHit, HelpSearchService, highlightTerms } from './help-search.service';
import type { HelpPanelData } from './help-panel.service';
import { countKey } from '../../shared/utils/count-key';

/** The help article of each page of the app, by the first segments of its address; the getting started one elsewhere. */
const ARTICLE_BY_PATH: readonly [RegExp, string][] = [
  [/^\/(dashboard|review)/, 'dashboard'],
  [/^\/(projects|kanban|archive|timeline)/, 'pipeline'],
  [/^\/(offers|market-report)/, 'offers'],
  [/^\/(clients|contacts|sources)/, 'clients-contacts'],
  [/^\/calendar/, 'calendar'],
  [/^\/activity-reports/, 'activity-reports'],
  [/^\/(invoices|quotes|expenses)/, 'invoices-quotes'],
  [/^\/cashflow/, 'cashflow'],
  [/^\/simulators/, 'simulators'],
  [/^\/documents/, 'documents'],
  [/^\/(network|m\/)/, 'network'],
  [/^\/(profile|welcome)/, 'account'],
  [/^\/support/, 'faq']
];

/** The help article that explains the page at {@code url}. */
export function helpArticleFor(url: string): HelpArticle {
  const path = url.split(/[?#]/)[0];
  const helpSlug = /^\/(?:aide|en\/help|help)\/([a-z0-9-]+)$/.exec(path)?.[1];
  const slug = helpSlug ?? ARTICLE_BY_PATH.find(([pattern]) => pattern.test(path))?.[1] ?? 'getting-started';
  return HELP_ARTICLES.find(article => article.slug === slug) ?? HELP_ARTICLES[0];
}

/**
 * The help of the page in use, in a panel beside it (see docs/features.md#help-center-and-legal-pages): its article, a
 * search over all the help whose results open in the panel, links to the full article and the whole help center, and
 * the ways to support: report a problem, suggest a feature, and the requests already sent.
 */
@Component({
  selector: 'app-help-panel',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule,
    TranslateModule, MarkdownViewComponent],
  template: `
    <div class="head">
      <h2 mat-dialog-title tabindex="-1" data-help-panel-title><mat-icon aria-hidden="true">{{ article.icon }}</mat-icon>{{ 'help.articles.' + article.slug + '.title' | translate }}</h2>
      <button mat-icon-button type="button" mat-dialog-close [aria-label]="'common.close' | translate"><mat-icon>close</mat-icon></button>
    </div>
    <mat-dialog-content class="content" data-help-panel>
      <mat-form-field appearance="outline" class="search" subscriptSizing="dynamic">
        <mat-icon matPrefix aria-hidden="true">search</mat-icon>
        <mat-label>{{ 'help.panel.search' | translate }}</mat-label>
        <input matInput type="search" [formControl]="query" maxlength="80" (keydown.escape)="clearSearch($event)" data-help-panel-search>
        @if (searching) {
          <mat-spinner matSuffix diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
        } @else if (query.value) {
          <button mat-icon-button matSuffix type="button" (click)="clearSearch()" [attr.aria-label]="'common.clear' | translate">
            <mat-icon>close</mat-icon>
          </button>
        }
      </mat-form-field>
      <p class="cdk-visually-hidden" role="status" data-help-panel-status>
        @if (hits !== null) {
          {{ hits.length ? (countKey('help.found', hits.length) | translate: { count: hits.length }) : ('help.noResult' | translate) }}
        }
      </p>
      @if (hits !== null) {
        <ul class="hits" data-help-panel-hits>
          @for (hit of hits; track hit.article.slug) {
            <li>
              <button type="button" class="hit" (click)="show(hit.article)" [attr.data-help-panel-hit]="hit.article.slug">
                <strong>{{ 'help.articles.' + hit.article.slug + '.title' | translate }}</strong>
                @if (hit.excerpt) {
                  <span>@for (part of highlightTerms(hit.excerpt, query.value); track $index) {@if (part.hit) {<mark>{{ part.text }}</mark>} @else {{{ part.text }}}}</span>
                }
              </button>
            </li>
          } @empty {
            <li data-help-panel-no-hit>{{ 'help.noResult' | translate }}</li>
          }
        </ul>
      } @else {
        <app-markdown-view folder="help" [name]="article.slug" [linkHandler]="handleLink" (headings)="reveal()"></app-markdown-view>
      }
    </mat-dialog-content>
    <mat-dialog-actions class="actions">
      <a mat-stroked-button [routerLink]="['/help', article.slug]" (click)="close()" data-help-panel-full>
        <mat-icon>open_in_full</mat-icon>{{ 'help.panel.full' | translate }}
      </a>
      <a mat-button routerLink="/help" (click)="close()">{{ 'help.panel.all' | translate }}</a>
      <a mat-button routerLink="/support" [queryParams]="{ kind: 'PROBLEM', page: page }" (click)="close()" data-help-panel-problem>
        <mat-icon>report_problem</mat-icon>{{ 'help.panel.problem' | translate }}
      </a>
      <a mat-button routerLink="/support" [queryParams]="{ kind: 'FEATURE', page: page }" (click)="close()" data-help-panel-feature>
        <mat-icon>lightbulb</mat-icon>{{ 'help.panel.feature' | translate }}
      </a>
      <a mat-button routerLink="/support" fragment="mine" (click)="close()" data-help-panel-requests>
        <mat-icon>forum</mat-icon>{{ 'help.panel.requests' | translate }}
      </a>
    </mat-dialog-actions>
  `,
  styles: [`
    :host { display: flex; flex-direction: column; height: 100%; }
    .head { display: flex; align-items: center; justify-content: space-between; padding-right: 12px; }
    h2 { display: flex; align-items: center; gap: 8px; min-width: 0; overflow-wrap: anywhere; }
    .content { flex: 1; max-height: none; }
    .actions { justify-content: flex-start; flex-wrap: wrap; gap: 8px; }
    .search { width: 100%; margin-top: 4px; }
    .hits { display: grid; gap: 4px; list-style: none; margin: 0; padding: 0; }
    .hit { width: 100%; display: flex; flex-direction: column; gap: 2px; text-align: left; padding: 8px; border: 0; border-radius: 8px;
      background: none; color: inherit; font: inherit; cursor: pointer; }
    .hit:hover { background: var(--app-hover); }
    .hit:focus-visible { background: var(--app-hover); outline: 2px solid var(--app-link); outline-offset: -2px; }
    .hit span { color: var(--app-text-muted); font-size: 0.9em; }
    .hit mark { padding: 0 2px; border-radius: 3px; background: var(--app-mark-bg); color: var(--app-text); }
    @media (max-width: 599.98px) {
      .actions { gap: 4px; padding: 8px 12px; }
      .actions a { font-size: 0.8125rem; padding: 0 8px; min-height: 36px; }
    }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class HelpPanelComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;
  readonly highlightTerms = highlightTerms;

  private readonly data = inject<HelpPanelData>(MAT_DIALOG_DATA);
  /** The article shown: the one opened on at first, then one found by the search. */
  article: HelpArticle = HELP_ARTICLES.find(article => article.slug === this.data.slug) ?? HELP_ARTICLES[0];
  /** The section to scroll to once the first article shows, none after. */
  private section = this.data.section;
  /** The page the help was opened from, sent with a request to support. */
  readonly page = globalThis.location?.pathname ?? '';
  readonly query = new FormControl('', { nonNullable: true });
  /** The articles found while a search is typed (two characters or more); null otherwise, showing the article. */
  hits: HelpHit[] | null = null;
  searching = false;
  private readonly dialogRef = inject(MatDialogRef<HelpPanelComponent>);
  private readonly searcher = inject(HelpSearchService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);

  /** Keeps /help/:slug links inside the side panel; closes the panel for other internal routes. */
  readonly handleLink = (href: string): boolean => {
    const match = /^\/help\/([a-z0-9-]+)(?:#(.+))?$/.exec(href);
    if (match) {
      const target = HELP_ARTICLES.find(item => item.slug === match[1]);
      if (target) {
        this.show(target);
        return true;
      }
    }
    if (href.startsWith('/') && !href.startsWith('//')) {
      this.close();
      void this.router.navigateByUrl(href);
      return true;
    }
    return false;
  };

  ngOnInit(): void {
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

  clearSearch(event?: Event): void {
    if (!this.query.value) {
      return;
    }
    event?.stopPropagation();
    this.query.setValue('');
    this.hits = null;
    this.searching = false;
    this.changes.markForCheck();
  }

  /** Once the article shows, scrolls to the section it was opened on, in the reading language. */
  reveal(): void {
    const id = this.section?.[articleLanguage(this.translate)];
    this.section = undefined;
    if (id) {
      const escaped = typeof CSS !== 'undefined' && typeof CSS.escape === 'function' ? CSS.escape(id) : id.replace(/["\\]/g, '\\$&');
      setTimeout(() => this.host.nativeElement.querySelector(`[data-help-panel] [id="${escaped}"]`)?.scrollIntoView({ block: 'start' }));
    }
  }

  /** Opens a found article in the panel, the search cleared, and moves focus to the article title. */
  show(article: HelpArticle): void {
    this.article = article;
    this.section = undefined;
    this.query.setValue('');
    this.hits = null;
    this.searching = false;
    this.changes.markForCheck();
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>('[data-help-panel-title]')?.focus());
  }

  close(): void {
    this.dialogRef.close();
  }
}
