import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { AuthService } from '../../services/auth/auth.service';
import { MarkdownHeading } from '../../shared/components/markdown/markdown';
import { MarkdownViewComponent } from '../../shared/components/markdown/markdown-view.component';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { PublicSeoService } from '../../shared/services/public-seo.service';
import { TranslatedTitleStrategy } from '../../shared/services/translated-title.strategy';

/** The legal texts, each a page open without an account. */
export const LEGAL_DOCUMENTS = ['notice', 'terms', 'privacy'] as const;
export type LegalDocument = typeof LEGAL_DOCUMENTS[number];

/** A legal text (`/legal/notice`, `/legal/terms`, `/legal/privacy`), in the interface's language, French prevailing. */
@Component({
  selector: 'app-legal-page',
  imports: [RouterLink, TranslateModule, MarkdownViewComponent, PublicPageHeaderComponent],
  template: `
    @if (!auth.isAuthenticated()) {
      <app-public-page-header></app-public-page-header>
    }
    <div class="legal-page" [class.public]="!auth.isAuthenticated()">
      <nav class="others" [attr.aria-label]="'legal.documents' | translate">
        @for (other of documents; track other) {
          <a [routerLink]="['/legal', other]" [class.active]="other === currentDoc" [attr.aria-current]="other === currentDoc ? 'page' : null"
            [attr.data-legal-link]="other">{{ 'legal.' + other | translate }}</a>
        }
      </nav>
      <article class="card" [attr.data-legal]="currentDoc">
        <h1>{{ 'legal.' + currentDoc | translate }}</h1>
        @if (headings.length > 2) {
          <details class="legal-toc" data-legal-toc>
            <summary>{{ 'help.onThisPage' | translate }}</summary>
            <nav [attr.aria-label]="'help.onThisPage' | translate">
              @for (heading of headings; track heading.id) {
                <a [href]="'#' + heading.id" (click)="jump($event, heading.id)">{{ heading.text }}</a>
              }
            </nav>
          </details>
        }
        <app-markdown-view folder="legal" [name]="currentDoc" (headings)="showHeadings($event)"></app-markdown-view>
      </article>
    </div>
  `,
  styles: [`
    .legal-page { display: flex; flex-direction: column; gap: 16px; width: 100%; max-width: 860px; margin: 0 auto; box-sizing: border-box; }
    .legal-page.public { padding: 0 16px 24px; }
    .others { display: flex; flex-wrap: wrap; gap: 8px; }
    .others a { display: inline-flex; align-items: center; min-height: 36px; padding: 6px 14px; border: 1px solid var(--app-border); border-radius: 999px; background: var(--app-surface);
      color: var(--app-text); font-size: 0.875rem; text-decoration: none; box-sizing: border-box; }
    .others a:hover { background: var(--app-hover); }
    .others a:focus-visible { outline: 2px solid var(--app-link); outline-offset: 2px; }
    .others a.active { border-color: transparent; background: var(--app-selected-bg); color: var(--app-link); font-weight: 600; }
    .card { padding: 24px 28px; border: 1px solid var(--app-border); border-radius: var(--app-radius); background: var(--app-surface); box-shadow: var(--app-card-shadow); }
    h1 { margin: 0 0 16px; font-size: 1.625rem; }
    .legal-toc { margin-bottom: 18px; padding: 10px 14px; border: 1px solid var(--app-border); border-radius: var(--app-radius-md); background: var(--app-subtle); }
    .legal-toc summary { font-size: 0.875rem; font-weight: 600; cursor: pointer; color: var(--app-text); }
    .legal-toc nav { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(220px, 100%), 1fr)); gap: 4px 12px; margin-top: 8px; }
    .legal-toc a { color: var(--app-link); font-size: 0.8125rem; padding: 3px 0; text-decoration: none; }
    .legal-toc a:hover { text-decoration: underline; }
    @media (max-width: 599.98px) { .card { padding: 18px 16px; } }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class LegalPageComponent implements OnInit {
  readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly seo = inject(PublicSeoService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly documents = LEGAL_DOCUMENTS;
  currentDoc: LegalDocument = 'notice';
  headings: MarkdownHeading[] = [];

  ngOnInit(): void {
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const asked = params.get('document');
      const valid = (LEGAL_DOCUMENTS as readonly string[]).includes(asked ?? '');
      this.currentDoc = valid ? asked as LegalDocument : 'notice';
      if (asked && !valid) {
        void this.router.navigate(['/legal/notice'], { replaceUrl: true });
      }
      this.headings = [];
      this.updateHead();
      this.changes.markForCheck();
      window.scrollTo?.({ top: 0 });
      document.querySelector('.app-main-content')?.scrollTo?.({ top: 0 });
    });
    this.translate.onLangChange.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.updateHead());
  }

  document(): LegalDocument {
    return this.currentDoc;
  }

  showHeadings(headings: MarkdownHeading[]): void {
    this.headings = headings;
    this.changes.markForCheck();
  }

  jump(event: Event, id: string): void {
    event.preventDefault();
    const target = document.getElementById(id);
    if (!target) {
      return;
    }
    const reduced = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    target.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'start' });
    target.setAttribute('tabindex', '-1');
    target.focus({ preventScroll: true });
  }

  private updateHead(): void {
    this.pageTitle.nameCurrentPageAfter(`legal.${this.currentDoc}`);
    if (!this.auth.isAuthenticated()) {
      const lang: 'fr' | 'en' = (this.translate.getCurrentLang?.() || this.translate.currentLang) === 'en' ? 'en' : 'fr';
      const title = `${this.translate.instant(`legal.${this.currentDoc}`)} – Indezy`;
      this.seo.apply({
        title,
        description: title,
        canonicalPath: `/legal/${this.currentDoc}`,
        language: lang
      });
    }
  }
}
