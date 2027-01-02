import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule, MatDialogRef, MAT_DIALOG_DATA } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AiPosting } from '../../../../models';
import { AiService, aiErrorKey, postingPdfErrorKey } from '../../../../services/ai/ai.service';
import { askBeforeClosing } from '../../../../shared/guards/ask-before-closing';

/** Optional prefilled text passed into the posting reader (e.g. captured by the browser extension). */
export interface AiPostingDialogData {
  initialText?: string;
}

/** What the dialog gives back: the posting read (or null when using raw text without AI), and its text to keep as the description. */
export interface AiPostingResult {
  posting: AiPosting | null;
  text: string;
}

export const TEXT_MAX = 20_000;
export const PDF_MAX_BYTES = 5 * 1024 * 1024;

/** Reads a job posting pasted as text into the new opportunity's fields, with AI. */
@Component({
  selector: 'app-ai-posting-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, TranslateModule],
  templateUrl: './ai-posting-dialog.component.html',
  styleUrls: ['./ai-posting-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiPostingDialogComponent {
  private readonly ai = inject(AiService);
  private readonly dialogRef = inject(MatDialogRef<AiPostingDialogComponent, AiPostingResult>);
  private readonly data = inject<AiPostingDialogData | null>(MAT_DIALOG_DATA, { optional: true });
  private readonly changes = inject(ChangeDetectorRef);

  readonly max = TEXT_MAX;
  readonly text = new FormControl(this.data?.initialText?.slice(0, TEXT_MAX) ?? '', { nonNullable: true, validators: [Validators.required, Validators.maxLength(TEXT_MAX)] });
  reading = false;
  loadingPdf = false;
  /** The PDF's text was cut to fit. */
  pdfCut = false;
  private readonly destroyRef = inject(DestroyRef);
  private pdfSub?: Subscription;
  errorKey: string | null = null;

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.reading && this.text.value.trim().length > 0);
  }

  /** Puts the text of the PDF chosen in the box, to check before reading it. */
  fromPdf(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.loadingPdf) {
      return;
    }
    if (file.size > PDF_MAX_BYTES) {
      this.errorKey = 'ai.posting.pdfTooLarge';
      return;
    }
    this.loadingPdf = true;
    this.errorKey = null;
    this.pdfSub?.unsubscribe();
    this.pdfSub = this.ai.postingPdfText(file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ({ text, cut }) => {
        this.loadingPdf = false;
        this.pdfCut = cut;
        this.text.setValue(text);
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.loadingPdf = false;
        this.errorKey = postingPdfErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  /** Closes with the raw/extracted text directly as the description, without calling AI. */
  useRawText(): void {
    const text = this.text.value.trim();
    if (!text || this.text.invalid || this.reading) {
      this.text.markAsTouched();
      return;
    }
    this.dialogRef.close({ posting: null, text });
  }

  read(): void {
    const text = this.text.value.trim();
    if (!text || this.text.invalid || this.reading) {
      this.text.markAsTouched();
      return;
    }
    this.reading = true;
    this.errorKey = null;
    this.ai.readPosting(text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: posting => this.dialogRef.close({ posting, text }),
      error: (error: HttpErrorResponse) => {
        this.reading = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }
}
