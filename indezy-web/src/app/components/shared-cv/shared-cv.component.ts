import { ChangeDetectionStrategy, ChangeDetectorRef, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { ActivatedRoute } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage, getAppLocale } from '../../shared/locale/app-locale';
import { Subject, Subscription, takeUntil } from 'rxjs';
import { PublicCvShare } from '../../models';
import { CvShareService } from '../../services/cv-profile/cv-share.service';
import { NotificationService } from '../../services/notification/notification.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { saveBlob } from '../../shared/utils/download-file';
import { dashedWords } from '../../shared/utils/dashed-words';

/**
 * The page an ESN opens from a shared CV link, without an account: whose CV, until when, to download as a PDF or an
 * editable Word document. The token comes after the # of the link, so it never reaches a server log.
 */
@Component({
  selector: 'app-shared-cv',
  imports: [DatePipe, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent,
    LoadFailedComponent],
  template: `
    <div class="shared-page">
      <app-public-page-header></app-public-page-header>
      <mat-card class="shared-card">
        <mat-card-content>
          @if (loading) {
            <div class="state"><mat-spinner diameter="40" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
          } @else if (failed) {
            <app-load-failed data-shared-cv-failed (retry)="load()"></app-load-failed>
          } @else if (!shared) {
            <div class="state" data-shared-cv-invalid>
              <mat-icon class="state-icon" aria-hidden="true">link_off</mat-icon>
              <h1>{{ 'cvShares.page.invalidTitle' | translate }}</h1>
              <p>{{ 'cvShares.page.invalidMessage' | translate }}</p>
            </div>
          } @else {
            <h1 data-shared-cv-name>{{ shared.name }}</h1>
            @if (shared.headline) {
              <p class="headline">{{ shared.headline }}</p>
            }
            <div class="meta-badges" data-shared-cv-meta>
              <span class="meta-badge">{{ ('cvShares.' + (shared.layout === 'NAMED' ? 'named' : 'anonymous')) | translate }}</span>
              <span class="meta-badge">{{ ('clients.form.activityReport.languages.' + shared.language) | translate }}</span>
            </div>
            <p class="until">{{ 'cvShares.page.until' | translate:{ date: (shared.expiresAt | date:'medium':undefined:activeLocale) } }}</p>
            <div class="actions">
              <button mat-flat-button color="primary" type="button" (click)="download('PDF')" [disabled]="downloading !== null" data-shared-cv-pdf>
                @if (downloading === 'PDF') {
                  <mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
                } @else {
                  <mat-icon>picture_as_pdf</mat-icon>
                }
                {{ 'cvShares.page.pdf' | translate }}
              </button>
              <button mat-stroked-button type="button" (click)="download('DOCX')" [disabled]="downloading !== null" data-shared-cv-docx>
                @if (downloading === 'DOCX') {
                  <mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
                } @else {
                  <mat-icon>description</mat-icon>
                }
                {{ 'cvShares.page.word' | translate }}
              </button>
              <button mat-stroked-button type="button" (click)="togglePreview()" [disabled]="previewLoading" [attr.aria-expanded]="!!previewUrl" data-shared-cv-preview>
                @if (previewLoading) {
                  <mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
                } @else {
                  <mat-icon>{{ previewUrl ? 'visibility_off' : 'visibility' }}</mat-icon>
                }
                {{ (previewUrl ? 'cvShares.page.hidePreview' : 'cvShares.page.preview') | translate }}
              </button>
            </div>
            @if (previewUrl) {
              <iframe class="pdf-preview" [src]="previewUrl" [title]="shared.name" data-shared-cv-iframe></iframe>
            }
          }
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styles: [`
    :host { display: flex; flex-direction: column; flex: 1 0 auto; }
    .shared-page { flex: 1 0 auto; background: var(--app-bg); }
    .shared-card { max-width: 760px; margin: 24px auto; }
    .shared-card h1 { margin: 0 0 4px; font-size: 1.4rem; }
    @media (max-width: 768px) { .shared-card { margin: 16px; } }
    .headline { margin: 0 0 8px; font-size: 1.05rem; }
    .meta-badges { display: flex; flex-wrap: wrap; gap: 6px; margin: 0 0 8px; }
    .meta-badge { display: inline-flex; align-items: center; padding: 2px 10px; border-radius: 999px; font-size: .8rem; font-weight: 500; background: var(--app-subtle); color: var(--app-text-muted); }
    .until { margin: 0 0 16px; color: var(--app-text-muted); }
    .actions { display: flex; flex-wrap: wrap; gap: 8px; }
    .pdf-preview { width: 100%; height: 72vh; min-height: 480px; margin-top: 16px; border: 1px solid var(--app-border); border-radius: 8px; background: #fff; }
    .state { display: flex; flex-direction: column; align-items: center; gap: 8px; text-align: center; padding: 24px 0; }
    .state-icon { width: 48px; height: 48px; font-size: 48px; color: var(--app-text-muted); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SharedCvComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly service = inject(CvShareService);
  private readonly notifications = inject(NotificationService);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);

  get activeLocale(): string {
    return getAppLocale(currentLanguage(this.translate));
  }
  private readonly destroy$ = new Subject<void>();
  private loadSub?: Subscription;
  private previewSub?: Subscription;

  shared: PublicCvShare | null = null;
  loading = true;
  /** The link could not be read (offline, a server error), not that it leads nowhere: worth trying again. */
  failed = false;
  downloading: 'PDF' | 'DOCX' | null = null;
  previewLoading = false;
  previewUrl: SafeResourceUrl | null = null;
  private previewObjectUrl: string | null = null;
  private token = '';

  ngOnInit(): void {
    const applyFragment = (fragment: string | null): void => {
      const next = (fragment ?? '').trim();
      if (next === this.token && (this.shared || !this.loading)) {
        return;
      }
      this.clearPreview();
      this.token = next;
      this.shared = null;
      this.failed = false;
      if (!this.token) {
        this.loading = false;
        this.changes.markForCheck();
        return;
      }
      this.load();
    };
    if (this.route.fragment) {
      this.route.fragment.pipe(takeUntil(this.destroy$)).subscribe(applyFragment);
    } else {
      applyFragment(this.route.snapshot.fragment);
    }
    this.translate.onLangChange?.pipe(takeUntil(this.destroy$)).subscribe(() => this.changes.markForCheck());
  }

  ngOnDestroy(): void {
    this.clearPreview();
    this.destroy$.next();
    this.destroy$.complete();
  }

  load(): void {
    this.loading = true;
    this.failed = false;
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.open(this.token).pipe(takeUntil(this.destroy$)).subscribe({
      next: shared => {
        this.shared = shared;
        this.loading = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.failed = error.status !== 404;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }

  download(format: 'PDF' | 'DOCX'): void {
    const shared = this.shared;
    if (!shared || this.downloading !== null) {
      return;
    }
    this.downloading = format;
    this.changes.markForCheck();
    const word = dashedWords(shared.name) || 'cv';
    this.service.dossier(this.token, format).pipe(takeUntil(this.destroy$)).subscribe({
      next: file => {
        this.downloading = null;
        saveBlob(file, `cv-${word}.${format === 'DOCX' ? 'docx' : 'pdf'}`);
        this.changes.markForCheck();
      },
      error: () => {
        this.downloading = null;
        this.notifications.error('cvShares.page.downloadError');
        this.changes.markForCheck();
      }
    });
  }

  togglePreview(): void {
    if (this.previewUrl) {
      this.clearPreview();
      this.changes.markForCheck();
      return;
    }
    if (!this.shared || this.previewLoading) {
      return;
    }
    this.previewLoading = true;
    this.changes.markForCheck();
    this.previewSub?.unsubscribe();
    this.previewSub = this.service.dossier(this.token, 'PDF', true).pipe(takeUntil(this.destroy$)).subscribe({
      next: file => {
        this.previewLoading = false;
        this.clearPreview();
        const blob = file.type === 'application/pdf' ? file : new Blob([file], { type: 'application/pdf' });
        this.previewObjectUrl = URL.createObjectURL(blob);
        this.previewUrl = this.sanitizer.bypassSecurityTrustResourceUrl(this.previewObjectUrl);
        this.changes.markForCheck();
      },
      error: () => {
        this.previewLoading = false;
        this.notifications.error('cvShares.page.downloadError');
        this.changes.markForCheck();
      }
    });
  }

  private clearPreview(): void {
    if (this.previewObjectUrl) {
      URL.revokeObjectURL(this.previewObjectUrl);
      this.previewObjectUrl = null;
    }
    this.previewUrl = null;
  }
}
