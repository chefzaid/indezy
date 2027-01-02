import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { AiCvRewrite, DocumentLanguage, KeptCvReview } from '../../../models';
import { AiService, aiErrorKey, keptCvErrorKey, postingPdfErrorKey } from '../../../services/ai/ai.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { PDF_MAX_BYTES, TEXT_MAX } from '../../projects/project-form/ai-posting-dialog/ai-posting-dialog.component';

/** The posting's tailoring, to review, in the language asked. */
export interface PostingReview {
  rewrite: AiCvRewrite;
  language: DocumentLanguage;
}

/** The kept Word CV reworded for the posting, to review before writing the file. */
export interface PostingKeptReview {
  kept: KeptCvReview;
}

/**
 * The dossier de compétences tailored with AI to a job posting pasted as text or read from its PDF, without adding it
 * to the pipeline (see docs/features.md#ai-features): closes with the tailoring, reviewed before it is downloaded; nothing is kept.
 * With a Word CV kept in the profile, that file can be reworded for the posting instead, its layout kept.
 */
@Component({
  selector: 'app-posting-dossier-dialog',
  imports: [FormsModule, ReactiveFormsModule, MatButtonModule, MatButtonToggleModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatProgressSpinnerModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'ai.dossier.posting.title' | translate }}</h2>
    <mat-dialog-content>
      <p class="hint">{{ 'ai.dossier.posting.hint' | translate }}</p>
      <div class="row">
        <input #pdfInput type="file" accept="application/pdf,.pdf" hidden (change)="fromPdf($event)" data-posting-dossier-pdf-input>
        <button mat-stroked-button type="button" (click)="pdfInput.click()" [disabled]="loadingPdf || making" data-posting-dossier-pdf>
          @if (loadingPdf) {
            <mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
          } @else {
            <mat-icon>picture_as_pdf</mat-icon>
          }
          {{ 'ai.posting.pdf' | translate }}
        </button>
        @if (pdfCut) {
          <span class="muted" role="status">{{ 'ai.posting.pdfCut' | translate }}</span>
        }
      </div>
      <mat-form-field appearance="outline" class="full">
        <mat-label>{{ 'ai.posting.text' | translate }}</mat-label>
        <textarea matInput [formControl]="text" rows="10" [attr.maxlength]="max" data-posting-dossier-text></textarea>
        <mat-error>{{ 'ai.posting.textError' | translate }}</mat-error>
      </mat-form-field>
      <div class="row">
        <mat-button-toggle-group [(ngModel)]="language" [attr.aria-label]="'ai.cv.language' | translate" data-posting-dossier-language>
          <mat-button-toggle value="FR" lang="fr">Français</mat-button-toggle>
          <mat-button-toggle value="EN" lang="en">English</mat-button-toggle>
        </mat-button-toggle-group>
      </div>
      @if (keptFile) {
        <p class="row">
          <mat-checkbox [(ngModel)]="fromFile" data-posting-dossier-from-file>{{ 'ai.cv.fromFile' | translate:{ name: keptFile } }}</mat-checkbox>
        </p>
      }
      @if (errorKey) {
        <p class="error" role="alert" data-ai-error>{{ errorKey | translate }}</p>
      }
      <p class="muted">{{ 'ai.disclaimer' | translate }}</p>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
      @if (keptWord) {
        <button mat-stroked-button type="button" (click)="rewordKept()" [disabled]="making" data-posting-dossier-kept-word>
          <mat-icon>edit_document</mat-icon>{{ 'ai.keptCv.open' | translate:{ name: keptFile } }}
        </button>
      }
      <button mat-flat-button color="primary" type="button" (click)="make()" [disabled]="making" data-posting-dossier-make>
        @if (making) {
          <mat-spinner diameter="18" [attr.aria-label]="'ai.dossier.busy' | translate"></mat-spinner>
        } @else {
          <mat-icon>auto_awesome</mat-icon>
        }
        {{ 'ai.dossier.posting.make' | translate }}
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .hint, .muted { margin: 0 0 12px; color: var(--app-text-muted); }
    .muted { font-size: .8125rem; }
    .row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin-bottom: 12px; }
    .full { width: 100%; }
    .error { color: var(--app-danger); }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PostingDossierDialogComponent {
  private readonly ai = inject(AiService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly dialogRef = inject<MatDialogRef<PostingDossierDialogComponent, PostingReview | PostingKeptReview>>(MatDialogRef);
  private readonly cvFiles = inject(ProfileCvService);
  private readonly destroyRef = inject(DestroyRef);
  /** The CV file kept in the profile, to draw details from; none kept, none offered. */
  keptFile: string | null = null;
  fromFile = false;

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.making && this.text.value.trim().length > 0);
    this.cvFiles.info().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: cv => {
        this.keptFile = cv?.fileName ?? null;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  readonly max = TEXT_MAX;
  readonly text = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(TEXT_MAX)] });
  language: DocumentLanguage = 'FR';
  making = false;
  loadingPdf = false;
  pdfCut = false;
  errorKey: string | null = null;
  private pdfSub?: Subscription;

  /** Puts the text of the PDF chosen in the box, to check before tailoring the dossier to it. */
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

  /** Whether the kept CV file is a Word document, which the AI can reword in place for the posting. */
  get keptWord(): boolean {
    return !!this.keptFile && /\.docx$/i.test(this.keptFile);
  }

  /** The posting's text once it can be sent; none (the box marked) otherwise or while a request runs. */
  private posting(): string | null {
    const text = this.text.value.trim();
    if (!text || this.text.invalid || this.making) {
      this.text.markAsTouched();
      return null;
    }
    return text;
  }

  /** Asks the AI to reword the kept Word CV for the posting, then closes with it to review. */
  rewordKept(): void {
    const text = this.posting();
    if (!text) {
      return;
    }
    this.making = true;
    this.errorKey = null;
    this.ai.reviewKeptCv({ posting: text }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: kept => this.dialogRef.close({ kept }),
      error: (error: HttpErrorResponse) => {
        this.making = false;
        this.errorKey = keptCvErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  make(): void {
    const text = this.posting();
    if (!text) {
      return;
    }
    this.making = true;
    this.errorKey = null;
    const language = this.language;
    this.ai.reviewPostingDossier(text, language, this.fromFile && !!this.keptFile).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: rewrite => this.dialogRef.close({ rewrite, language }),
      error: (error: HttpErrorResponse) => {
        this.making = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }
}
