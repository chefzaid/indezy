import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, Subscription } from 'rxjs';
import { AiCvReviewed, AiCvRewrite, CvProfile, DocumentLanguage, KeptCvReview } from '../../../models';
import { AiService, aiErrorKey, keptCvErrorKey } from '../../../services/ai/ai.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { DossierFormat, UserManagementService } from '../../../services/user-management/user-management.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { AiCvRewriteDialogComponent, CvReviewData } from '../../../shared/components/ai-cv-rewrite-dialog/ai-cv-rewrite-dialog.component';
import { KeptCvReviewDialogComponent, KeptCvReviewData } from '../../../shared/components/kept-cv-review-dialog/kept-cv-review-dialog.component';
import { PostingDossierDialogComponent, PostingKeptReview, PostingReview } from './posting-dossier-dialog.component';

type Layout = 'NAMED' | 'ANONYMOUS';

/** The wording a tailored dossier was downloaded with, in its language. */
export interface TailoredWording {
  wording: AiCvReviewed;
  language: DocumentLanguage;
}

/**
 * Downloads the dossier de compétences (see docs/features.md#dossier-de-compétences): named or anonymized, in French
 * or English, built from the profile, the certifications and the won missions. Given an opportunity or a feed offer, the
 * AI tailors it to that one (see docs/features.md#ai-features), reviewed block by block before it is downloaded; on the
 * profile, to a job posting pasted or read from a PDF.
 */
@Component({
  selector: 'app-dossier-button',
  imports: [MatButtonModule, MatDialogModule, MatDividerModule, MatIconModule, MatMenuModule, MatProgressSpinnerModule, TranslateModule],
  template: `
    <button mat-stroked-button type="button" [matMenuTriggerFor]="dossierMenu" [disabled]="busy" (menuOpened)="loadKeptFile()"
      [attr.data-dossier]="projectId ? 'tailored' : offerId ? 'offer' : 'profile'">
      @if (busy) {
        <mat-progress-spinner mode="indeterminate" diameter="18" [attr.aria-label]="'ai.dossier.busy' | translate"></mat-progress-spinner>
      } @else {
        <mat-icon>{{ tailored ? 'auto_awesome' : 'badge' }}</mat-icon>
      }
      {{ (tailored ? 'ai.dossier.open' : 'profile.dossier.download') | translate }}
    </button>
    <mat-menu #dossierMenu="matMenu">
      @if (tailored) {
        @for (language of languages; track language) {
          <button mat-menu-item type="button" (click)="tailor(language)" [attr.data-dossier-choice]="language">
            <mat-icon>auto_awesome</mat-icon>
            <span>{{ 'ai.dossier.in.' + language | translate }}</span>
          </button>
        }
        @if (keptFile) {
          <mat-divider></mat-divider>
          @for (language of languages; track language) {
            <button mat-menu-item type="button" (click)="tailor(language, true)" [attr.data-dossier-from-file]="language">
              <mat-icon>description</mat-icon>
              <span>{{ 'ai.dossier.fromFile.' + language | translate:{ name: keptFile } }}</span>
            </button>
          }
          @if (keptWord) {
            <button mat-menu-item type="button" (click)="rewordKeptCv()" data-dossier-kept-word>
              <mat-icon>edit_document</mat-icon>
              <span>{{ 'ai.keptCv.open' | translate:{ name: keptFile } }}</span>
            </button>
          }
        }
      } @else {
        @for (choice of choices; track choice.layout + choice.language) {
          <button mat-menu-item type="button" (click)="download(choice.layout, choice.language)"
            [attr.data-dossier-choice]="choice.layout + '-' + choice.language">
            <mat-icon>{{ choice.layout === 'NAMED' ? 'person' : 'visibility_off' }}</mat-icon>
            <span>{{ 'profile.dossier.' + choice.layout + '.' + choice.language | translate }}</span>
          </button>
        }
        <button mat-menu-item type="button" [matMenuTriggerFor]="wordMenu" data-dossier-word>
          <mat-icon>description</mat-icon>
          <span>{{ 'profile.dossier.word' | translate }}</span>
        </button>
        @if (activeProfiles.length > 1) {
          <mat-divider></mat-divider>
          @for (cv of activeProfiles; track cv.id) {
            <button mat-menu-item type="button" (click)="downloadProfile(cv)" [attr.data-dossier-profile]="cv.id">
              <mat-icon>{{ cv.isDefault ? 'star' : 'badge' }}</mat-icon>
              <span>{{ cv.name }} ({{ cv.language }})</span>
            </button>
          }
        }
        <mat-divider></mat-divider>
        <button mat-menu-item type="button" (click)="tailorToPosting()" data-dossier-posting>
          <mat-icon>auto_awesome</mat-icon>
          <span>{{ 'ai.dossier.posting.open' | translate }}</span>
        </button>
      }
    </mat-menu>
    <mat-menu #wordMenu="matMenu">
      @for (choice of choices; track choice.layout + choice.language) {
        <button mat-menu-item type="button" (click)="download(choice.layout, choice.language, 'DOCX')"
          [attr.data-dossier-word-choice]="choice.layout + '-' + choice.language">
          <mat-icon>{{ choice.layout === 'NAMED' ? 'person' : 'visibility_off' }}</mat-icon>
          <span>{{ 'profile.dossier.' + choice.layout + '.' + choice.language | translate }}</span>
        </button>
      }
    </mat-menu>
  `,
  changeDetection: ChangeDetectionStrategy.Eager
})
export class DossierButtonComponent {
  /** The opportunity to tailor the dossier to with AI; the profile's own dossier without one. */
  @Input() projectId: number | null = null;
  /** The feed offer to tailor the dossier to with AI, without adding it to the pipeline. */
  @Input() offerId: number | null = null;
  /** Each dossier the AI tailored, as the file downloaded, e.g. to attach it to the opportunity the offer becomes. */
  @Output() readonly made = new EventEmitter<File>();
  /** The wording of each dossier the AI tailored, as downloaded, e.g. to keep it as a CV version of the opportunity the offer becomes. */
  @Output() readonly reviewed = new EventEmitter<TailoredWording>();

  private readonly users = inject(UserManagementService);
  private readonly ai = inject(AiService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly dialog = inject(MatDialog);
  private readonly cvFiles = inject(ProfileCvService);
  private readonly cvProfiles = inject(CvProfileService, { optional: true });

  busy = false;
  activeProfiles: CvProfile[] = [];

  readonly languages: DocumentLanguage[] = ['FR', 'EN'];
  readonly choices: { layout: Layout; language: DocumentLanguage }[] = [
    { layout: 'NAMED', language: 'FR' }, { layout: 'ANONYMOUS', language: 'FR' },
    { layout: 'NAMED', language: 'EN' }, { layout: 'ANONYMOUS', language: 'EN' }
  ];

  /** Tailored with AI, to an opportunity or a feed offer. */
  get tailored(): boolean {
    return !!this.projectId || !!this.offerId;
  }

  /** The profile's own dossier, as it is, a PDF or an editable Word document: nothing is written by AI. */
  private readonly destroyRef = inject(DestroyRef);

  download(layout: Layout, language: DocumentLanguage, format: DossierFormat = 'PDF'): void {
    if (this.busy) {
      return;
    }
    this.busy = true;
    this.users.downloadDossier(layout, language, format).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: file => {
        this.done();
        saveBlob(file, `${language === 'EN' ? 'skills-profile' : 'dossier-competences'}${layout === 'ANONYMOUS' ? '-anonymous' : ''}` +
          (format === 'DOCX' ? '.docx' : '.pdf'));
      },
      error: () => {
        this.done();
        this.notifications.error('profile.dossier.error');
      }
    });
  }

  /** The CV file kept in the profile, read once the menu first opens, to tailor from it too; none kept, none offered. */
  keptFile: string | null = null;
  private keptFileRead = false;
  private profilesSub?: Subscription;
  private keptFileSub?: Subscription;

  loadKeptFile(): void {
    if (!this.tailored) {
      this.profilesSub?.unsubscribe();
      this.profilesSub = this.cvProfiles?.list?.(true)?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: list => {
          this.activeProfiles = list.filter(p => !p.archived);
          this.changes.markForCheck();
        },
        error: () => { /* optional convenience list */ }
      });
      return;
    }
    if (this.keptFileRead) {
      return;
    }
    this.keptFileRead = true;
    this.keptFileSub?.unsubscribe();
    this.keptFileSub = this.cvFiles.info().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: cv => {
        this.keptFile = cv?.fileName ?? null;
        this.changes.markForCheck();
      },
      error: () => this.keptFileRead = false
    });
  }

  downloadProfile(profile: CvProfile): void {
    if (!this.cvProfiles || this.busy) {
      return;
    }
    this.busy = true;
    this.cvProfiles.dossier(profile.id, 'NAMED', 'PDF').pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: file => {
        this.done();
        const slug = profile.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'cv';
        saveBlob(file, `cv-${slug}.pdf`);
      },
      error: () => {
        this.done();
        this.notifications.error('profile.dossier.error');
      }
    });
  }

  /**
   * Asks the AI to tailor the dossier to the opportunity or offer, the kept CV file's details brought in when
   * {@code fromFile}, then opens it to review before downloading it.
   */
  tailor(language: DocumentLanguage, fromFile = false): void {
    if (this.busy) {
      return;
    }
    const { projectId, offerId } = this;
    const review: Observable<AiCvRewrite> | null = projectId ? this.ai.reviewDossier(projectId, language, fromFile) :
      offerId ? this.ai.reviewOfferDossier(offerId, language, fromFile) : null;
    if (!review) {
      return;
    }
    this.busy = true;
    review.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: rewrite => {
        this.done();
        this.review({ rewrite, language });
      },
      error: (error: HttpErrorResponse) => {
        this.done();
        this.notifications.error(aiErrorKey(error));
      }
    });
  }

  /** Whether the kept CV file is a Word document, which the AI can reword in place. */
  get keptWord(): boolean {
    return !!this.keptFile && /\.docx$/i.test(this.keptFile);
  }

  /** Asks the AI to reword the kept Word CV for the opportunity or offer, then opens it to review before writing the file. */
  rewordKeptCv(): void {
    if (this.busy) {
      return;
    }
    const { projectId, offerId } = this;
    if (!projectId && !offerId) {
      return;
    }
    const target = projectId ? { projectId } : { offerId: offerId! };
    this.busy = true;
    this.ai.reviewKeptCv(target).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: review => {
        this.done();
        this.reviewKept(review);
      },
      error: (error: HttpErrorResponse) => {
        this.done();
        this.notifications.error(keptCvErrorKey(error));
      }
    });
  }

  tailorToPosting(): void {
    this.dialog.open<PostingDossierDialogComponent, unknown, PostingReview | PostingKeptReview>(PostingDossierDialogComponent,
      { width: '640px', maxWidth: '95vw' }).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(tailored => {
      if (tailored && 'kept' in tailored) {
        this.reviewKept(tailored.kept);
      } else if (tailored) {
        this.review(tailored);
      }
    });
  }

  private reviewKept(review: KeptCvReview): void {
    const data: KeptCvReviewData = { review, made: file => this.made.emit(file) };
    this.dialog.open(KeptCvReviewDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  private review(tailored: CvReviewData['tailored']): void {
    const data: CvReviewData = { tailored, made: (file, wording, language) => {
      this.made.emit(file);
      this.reviewed.emit({ wording, language });
    }, ...(this.projectId ? { projectId: this.projectId } : {}) };
    this.dialog.open(AiCvRewriteDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  private done(): void {
    this.busy = false;
    this.changes.markForCheck();
  }
}
