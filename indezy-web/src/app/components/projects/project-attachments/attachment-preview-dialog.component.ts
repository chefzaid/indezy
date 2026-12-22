import { ChangeDetectionStrategy, Component, Inject, OnDestroy } from '@angular/core';
import { DomSanitizer, SafeResourceUrl, SafeUrl } from '@angular/platform-browser';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';
import { saveBlob } from '../../../shared/utils/download-file';

export interface AttachmentPreviewData {
  fileName: string;
  contentType: string;
  /** The file's content, read with the session's credentials. */
  blob: Blob;
}

/** Shows a PDF or an image kept with an opportunity in the page, from its content already read. */
@Component({
  selector: 'app-attachment-preview-dialog',
  imports: [MatDialogModule, MatButtonModule, MatIconModule, TranslateModule],
  template: `
    <h2 mat-dialog-title class="preview-title">{{ data.fileName }}</h2>
    <mat-dialog-content class="preview-content">
      @if (isImage) {
        <img [src]="safeImageUrl" [alt]="data.fileName">
      } @else {
        <iframe [src]="url" [title]="data.fileName"></iframe>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'projects.attachments.close' | translate }}</button>
      <a mat-stroked-button [href]="safeImageUrl" target="_blank" rel="noopener noreferrer">
        <mat-icon>open_in_new</mat-icon>{{ 'common.openInNewTab' | translate }}
      </a>
      <button mat-flat-button color="primary" type="button" (click)="download()">
        <mat-icon>download</mat-icon>{{ 'compliance.download' | translate }}
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    .preview-title { overflow-wrap: anywhere; }
    .preview-content { display: flex; justify-content: center; max-height: 80vh; }
    img { max-width: 100%; max-height: 75vh; object-fit: contain; border-radius: 8px; border: 1px solid var(--app-border); }
    iframe { width: min(900px, 85vw); height: 75vh; border: 1px solid var(--app-border); border-radius: 8px; }
  `,
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AttachmentPreviewDialogComponent implements OnDestroy {
  readonly isImage: boolean;
  readonly url: SafeResourceUrl;
  readonly safeImageUrl: SafeUrl;
  private readonly objectUrl: string;

  constructor(@Inject(MAT_DIALOG_DATA) readonly data: AttachmentPreviewData, sanitizer: DomSanitizer) {
    this.isImage = data.contentType.startsWith('image/');
    // A blob URL of the file the server typed from its content: PDF or image, never HTML or script.
    this.objectUrl = globalThis.URL.createObjectURL(new Blob([data.blob], { type: data.contentType }));
    this.url = sanitizer.bypassSecurityTrustResourceUrl(this.objectUrl);
    this.safeImageUrl = sanitizer.bypassSecurityTrustUrl(this.objectUrl);
  }

  download(): void {
    saveBlob(this.data.blob, this.data.fileName);
  }

  ngOnDestroy(): void {
    globalThis.URL.revokeObjectURL(this.objectUrl);
  }
}
