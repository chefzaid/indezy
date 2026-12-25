import { ChangeDetectionStrategy, ChangeDetectorRef, Component, ViewEncapsulation, DestroyRef, ElementRef, EventEmitter, HostListener, Input, OnChanges, OnInit,
  Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpClient, HttpContext } from '@angular/common/http';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, catchError, of, switchMap } from 'rxjs';

import { SILENT_HTTP_ERRORS } from '../../../interceptors/error.interceptor';
import { ThemeService } from '../../theme/theme.service';
import { currentLanguage } from '../../locale/app-locale';
import { LoadFailedComponent } from '../load-failed/load-failed.component';
import { MarkdownHeading, renderMarkdown } from './markdown';

/** Which language an article is read in: the interface's, French by default. */
export function articleLanguage(translate: TranslateService): 'fr' | 'en' {
  return currentLanguage(translate);
}

/**
 * An article written in Markdown (`assets/<folder>/<language>/<name>.md`, the app's own files, never members' text), in
 * the interface's language and again when it changes; its links within the app followed without reloading the page.
 */
@Component({
  selector: 'app-markdown-view',
  imports: [MatProgressSpinnerModule, TranslateModule, LoadFailedComponent],
  template: `
    @if (loading) {
      <div class="markdown-loading" role="status">
        <mat-spinner [attr.aria-label]="'common.loading' | translate" diameter="32"></mat-spinner>
      </div>
    } @else if (failed) {
      <div class="missing" data-markdown-missing>
        <app-load-failed messageKey="help.loadError" (retry)="retry()"></app-load-failed>
      </div>
    } @else {
      <div class="markdown" [innerHTML]="html" data-markdown></div>
    }
  `,
  styleUrls: ['./markdown-view.component.scss'],
  // The article's HTML is not part of the template: its styles reach it unscoped, under .markdown alone.
  encapsulation: ViewEncapsulation.None,
  changeDetection: ChangeDetectionStrategy.Eager
})
export class MarkdownViewComponent implements OnInit, OnChanges {
  private readonly http = inject(HttpClient);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly destroyRef = inject(DestroyRef);
  private readonly theme = inject(ThemeService, { optional: true });

  /** The folder under assets: `help` or `legal`. */
  @Input({ required: true }) folder!: string;
  @Input({ required: true }) name!: string;
  /** Rewrites internal `/help` links to the active localized prefix (`/aide` or `/en/help`) when set. */
  @Input() helpBasePath = '/help';
  /** Optional interceptor for internal link clicks (used by the Help Panel to navigate in-place). */
  @Input() linkHandler?: (href: string, event: MouseEvent) => boolean;
  @Output() readonly headings = new EventEmitter<MarkdownHeading[]>();
  html: SafeHtml = '';
  loading = false;
  failed = false;

  private readonly load$ = new Subject<void>();
  private sourceText: string | null = null;
  private isDark = false;
  private initialized = false;

  ngOnInit(): void {
    this.initialized = true;
    this.load$.pipe(
      switchMap(() => {
        const path = `assets/${this.folder}/${articleLanguage(this.translate)}/${this.name}.md`;
        this.loading = true;
        this.failed = false;
        this.changes.markForCheck();
        return this.http.get(path, {
          responseType: 'text',
          context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
        }).pipe(catchError(() => of(null)));
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(source => {
      this.loading = false;
      if (source === null) {
        this.sourceText = null;
        this.failed = true;
        this.headings.emit([]);
      } else {
        this.sourceText = source;
        this.failed = false;
        this.renderCurrent();
      }
      this.changes.markForCheck();
    });

    this.theme?.isDark$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(dark => {
      if (this.isDark !== dark) {
        this.isDark = dark;
        if (this.sourceText !== null) {
          this.renderCurrent();
          this.changes.markForCheck();
        }
      }
    });

    this.translate.onLangChange.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load$.next());
    this.load$.next();
  }

  ngOnChanges(): void {
    if (this.initialized) {
      this.load$.next();
    }
  }

  retry(): void {
    this.load$.next();
  }

  private renderCurrent(): void {
    if (this.sourceText === null) {
      return;
    }
    const rendered = renderMarkdown(this.sourceText, { dark: this.isDark });
    // The articles are the app's own files (assets/), never a member's text: their headings keep their ids.
    this.html = this.sanitizer.bypassSecurityTrustHtml(rendered.html);
    this.headings.emit(rendered.headings);
  }

  /** A link to a page of the app opens it in place; one to another site opens in a new tab. */
  @HostListener('click', ['$event'])
  follow(event: MouseEvent): void {
    const link = (event.target as HTMLElement).closest('a');
    if (!link || !this.host.nativeElement.contains(link) || event.ctrlKey || event.metaKey || event.shiftKey) {
      return;
    }
    const href = link.getAttribute('href') ?? '';
    if (href.startsWith('/') && !href.startsWith('//')) {
      event.preventDefault();
      if (this.linkHandler?.(href, event)) {
        return;
      }
      void this.router.navigateByUrl(this.rewriteHelpHref(href));
    } else if (/^https?:/.test(href)) {
      link.setAttribute('target', '_blank');
      link.setAttribute('rel', 'noopener noreferrer');
    }
  }

  private rewriteHelpHref(href: string): string {
    if (this.helpBasePath === '/help') {
      return href;
    }
    if (href === '/help') {
      return this.helpBasePath;
    }
    if (href.startsWith('/help/')) {
      return `${this.helpBasePath}${href.slice('/help'.length)}`;
    }
    return href;
  }
}
