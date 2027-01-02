import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';
import { DocumentLanguage, KeptCvChange, KeptCvReview } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { saveBlob } from '../../utils/download-file';
import { DiffSegment, wordDiff } from '../../utils/word-diff';
import { askBeforeClosing } from '../../guards/ask-before-closing';

/**
 * The kept Word CV reworded for a mission, or translated into {@code language}, and what to do with the file written from
 * it (e.g. attach it to the opportunity).
 */
export interface KeptCvReviewData {
  review: KeptCvReview;
  language?: DocumentLanguage;
  made?: (file: File) => void;
}

/** A paragraph as reviewed: kept or not, its text as edited. */
interface Reviewed {
  change: KeptCvChange;
  keep: boolean;
  text: string;
}

/** The longest a paragraph written back may be, as the server takes it. */
const PARAGRAPH_MAX = 2000;

/**
 * The freelancer's own Word CV reworded by the AI for an opportunity or a feed offer (see docs/features.md#ai-features):
 * each paragraph changed before and after, kept or not and editable, then written into the same file, its layout kept.
 */
@Component({
  selector: 'app-kept-cv-review-dialog',
  imports: [FormsModule, MatButtonModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ (data.language ? 'ai.keptCv.translated.' + data.language : 'ai.keptCv.title') | translate:{ name: data.review.fileName } }}</h2>
    <mat-dialog-content>
      <p class="hint">{{ (data.language ? 'ai.keptCv.translatedHint' : 'ai.keptCv.hint') | translate }}</p>
      @if (data.review.cut) {
        <p class="hint" data-kept-cv-cut>{{ 'ai.keptCv.cut' | translate }}</p>
      }
      @for (paragraph of paragraphs; track paragraph.change.number) {
        <section class="paragraph" [attr.data-kept-cv-paragraph]="paragraph.change.number">
          <mat-checkbox [(ngModel)]="paragraph.keep" [attr.data-kept-cv-keep]="paragraph.change.number">
            {{ 'ai.keptCv.keep' | translate:{ number: $index + 1 } }}
          </mat-checkbox>
          @if (paragraph.keep) {
            <p class="diff" data-kept-cv-diff>
              <span class="cdk-visually-hidden">{{ 'ai.cv.changes' | translate }}</span>
              @for (segment of segments(paragraph); track $index) {
                @switch (segment.kind) {
                  @case ('removed') { <del>{{ segment.text }}</del> }
                  @case ('added') { <ins>{{ segment.text }}</ins> }
                  @default { <span>{{ segment.text }}</span> }
                }
              }
            </p>
            <mat-form-field appearance="outline" class="full" subscriptSizing="dynamic">
              <mat-label>{{ 'ai.keptCv.text' | translate }}</mat-label>
              <textarea matInput rows="4" [(ngModel)]="paragraph.text" [maxlength]="paragraphMax" [attr.data-kept-cv-text]="paragraph.change.number"></textarea>
            </mat-form-field>
          } @else {
            <p class="before">{{ paragraph.change.before }}</p>
          }
        </section>
      } @empty {
        <p class="empty" data-kept-cv-none>{{ (data.language ? 'ai.keptCv.translatedNone' : 'ai.keptCv.none') | translate }}</p>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
      @if (paragraphs.length) {
        <button mat-flat-button color="primary" type="button" (click)="download()" [disabled]="busy || !kept.length" data-kept-cv-download>
          <mat-icon>download</mat-icon>{{ 'ai.keptCv.download' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: [`
    .hint, .before, .empty { color: var(--app-text-muted); font-size: .875rem; }
    .paragraph { padding: 8px 0; border-bottom: 1px solid var(--app-border); }
    .before { margin: 4px 0 0; white-space: pre-line; overflow-wrap: anywhere; }
    .diff { margin: 4px 0 8px; font-size: .875rem; white-space: pre-line; overflow-wrap: anywhere; }
    .diff del { color: var(--app-danger); text-decoration: line-through; }
    .diff ins { text-decoration: none; background: color-mix(in srgb, var(--mat-sys-primary) 16%, transparent); border-radius: 2px; }
    .full { width: 100%; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class KeptCvReviewDialogComponent {
  readonly data = inject<KeptCvReviewData>(MAT_DIALOG_DATA);
  private readonly ai = inject(AiService);
  private readonly notifications = inject(NotificationService);
  private readonly dialogRef = inject(MatDialogRef<KeptCvReviewDialogComponent>);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly paragraphMax = PARAGRAPH_MAX;
  readonly paragraphs: Reviewed[] = this.data.review.changes.map(change => ({ change, keep: true, text: change.after }));
  busy = false;

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.busy && this.paragraphs.some(p => !p.keep || p.text !== p.change.after));
  }

  /** The paragraphs kept with some text. */
  get kept(): Reviewed[] {
    return this.paragraphs.filter(paragraph => paragraph.keep && paragraph.text.trim());
  }

  segments(paragraph: Reviewed): DiffSegment[] {
    return wordDiff(paragraph.change.before, paragraph.text);
  }

  /** Writes the paragraphs kept into the Word CV and downloads it. */
  download(): void {
    const kept = this.kept;
    if (!kept.length || this.busy) {
      return;
    }
    this.busy = true;
    this.ai.keptCvDocx(kept.map(paragraph => ({ number: paragraph.change.number, before: paragraph.change.before, text: paragraph.text.trim() })))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: blob => {
          const suffix = this.data.language ? this.data.language.toLowerCase() : 'tailored';
          const name = `${this.data.review.fileName.replace(/\.docx$/i, '')}-${suffix}.docx`;
          saveBlob(blob, name);
          this.data.made?.(new File([blob], name, { type: blob.type }));
          this.dialogRef.close(true);
        },
        error: (error: HttpErrorResponse) => {
          this.busy = false;
          this.notifications.error(error.status === 409 ? 'ai.keptCv.changed' : 'ai.keptCv.downloadError');
          this.changes.markForCheck();
        }
      });
  }
}
