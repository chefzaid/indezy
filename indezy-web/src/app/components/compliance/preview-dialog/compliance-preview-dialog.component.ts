import { ChangeDetectionStrategy, ChangeDetectorRef, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { DomSanitizer, SafeResourceUrl, SafeUrl } from '@angular/platform-browser';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { ComplianceDocument } from '../../../models';
import { ComplianceService } from '../../../services/compliance/compliance.service';
import { saveBlob } from '../../../shared/utils/download-file';

/** Inline PDF or image preview dialog for a compliance vault document. */
@Component({
  selector: 'app-compliance-preview-dialog',
  imports: [MatButtonModule, MatDialogModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  template: `
    <h2 mat-dialog-title class="preview-title">{{ document.fileName }}</h2>
    <mat-dialog-content class="preview-body">
      @if (loading) {
        <div class="state"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (failed) {
        <p class="state" role="alert">{{ 'compliance.downloadError' | translate }}</p>
      } @else if (isPdf && safeResourceUrl) {
        <iframe class="pdf-frame" [src]="safeResourceUrl" [title]="document.fileName"></iframe>
      } @else if (safeImageUrl) {
        <img class="image-preview" [src]="safeImageUrl" [alt]="document.fileName">
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
      @if (safeOpenUrl) {
        <a mat-stroked-button [href]="safeOpenUrl" target="_blank" rel="noopener noreferrer" data-preview-open-tab>
          <mat-icon>open_in_new</mat-icon>{{ 'common.openInNewTab' | translate }}
        </a>
      }
      @if (blob) {
        <button mat-flat-button color="primary" type="button" (click)="download()">
          <mat-icon>download</mat-icon>{{ 'compliance.download' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: [`
    .preview-title {
      overflow-wrap: anywhere;
    }
    .preview-body {
      width: 100%;
      min-width: 0;
      min-height: 360px;
      display: flex;
      justify-content: center;
      align-items: center;
    }
    .state {
      display: flex;
      justify-content: center;
      padding: 32px;
    }
    .pdf-frame {
      width: 100%;
      height: 70vh;
      border: 1px solid var(--app-border);
      border-radius: 8px;
    }
    .image-preview {
      max-width: 100%;
      max-height: 70vh;
      object-fit: contain;
      border-radius: 8px;
    }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CompliancePreviewDialogComponent implements OnInit, OnDestroy {
  readonly document = inject<ComplianceDocument>(MAT_DIALOG_DATA);
  private readonly compliance = inject(ComplianceService);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly changes = inject(ChangeDetectorRef);

  loading = true;
  failed = false;
  blob: Blob | null = null;
  rawUrl: string | null = null;
  safeResourceUrl: SafeResourceUrl | null = null;
  safeImageUrl: SafeUrl | null = null;
  safeOpenUrl: SafeUrl | null = null;
  private sub?: Subscription;

  get isPdf(): boolean {
    return this.document.contentType === 'application/pdf';
  }

  ngOnInit(): void {
    this.sub = this.compliance.content(this.document.id).subscribe({
      next: blob => {
        this.blob = blob;
        this.rawUrl = URL.createObjectURL(blob);
        this.safeOpenUrl = this.sanitizer.bypassSecurityTrustUrl(this.rawUrl);
        this.safeResourceUrl = this.isPdf ? this.sanitizer.bypassSecurityTrustResourceUrl(this.rawUrl) : null;
        this.safeImageUrl = this.isPdf ? null : this.safeOpenUrl;
        this.loading = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.failed = true;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }

  download(): void {
    if (this.blob) {
      saveBlob(this.blob, this.document.fileName);
    }
  }

  ngOnDestroy(): void {
    this.sub?.unsubscribe();
    if (this.rawUrl) {
      URL.revokeObjectURL(this.rawUrl);
    }
  }
}
