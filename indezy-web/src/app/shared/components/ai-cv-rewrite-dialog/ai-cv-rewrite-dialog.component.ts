import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { COMMA, ENTER } from '@angular/cdk/keycodes';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatChipInputEvent, MatChipsModule } from '@angular/material/chips';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatDividerModule } from '@angular/material/divider';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';
import { AiCvItem, AiCvRefinement, AiCvReviewed, AiCvRewrite, AiCvStyle, DocumentLanguage, ProjectDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ProjectService } from '../../../services/project/project.service';
import { AiService, aiBlobErrorKey, aiErrorKey, keptCvErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { saveBlob } from '../../utils/download-file';
import { DiffSegment } from '../../utils/word-diff';
import { askBeforeClosing } from '../../guards/ask-before-closing';
import { KeptCvReviewDialogComponent } from '../kept-cv-review-dialog/kept-cv-review-dialog.component';
import {
  ReviewBlock,
  askReviewBlockQuestions,
  buildReviewBlocks,
  buildReviewedWording,
  computeBlockFacts,
  computeBlockSegments,
  keptBlockItems,
  keptBlockText,
  refineReviewBlock
} from './ai-cv-rewrite-blocks.helper';

export type { ReviewBlock } from './ai-cv-rewrite-blocks.helper';

/** The longest positioning asked for, as the server reads it. */
export const POSITIONING_MAX = 120;
const FOCUS_MAX = 80;
const LOCKED_MAX = 10;
const LOCKED_LENGTH = 200;
const ANSWER_MAX = 500;
const DOCX_TYPE = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';

/** What opens the review: nothing for the whole-CV rewrite, or a dossier tailored to an opportunity, an offer or a posting. */
export interface CvReviewData {
  /** The tailoring the AI made, in the language it was asked in. */
  tailored?: { rewrite: AiCvRewrite; language: DocumentLanguage };
  /** The opportunity it is tailored to, to keep it with as a dated version. */
  projectId?: number;
  /** The label of the version the review was opened from, to keep the new one under. */
  versionLabel?: string;
  /** Each dossier downloaded from the review, as the file saved, with the wording and language it was drawn with. */
  made?: (file: File, wording: AiCvReviewed, language: DocumentLanguage) => void;
}

/**
 * Reviews the CV the AI rewrote (see docs/features.md#ai-features), for a positioning and a style or tailored to an
 * opportunity, an offer or a posting: each block before and after with the words changed marked, kept or not, edited,
 * locked, or refined in one click (shorter, more technical, plainer, translated, bringing something out) with phrases
 * the AI must keep; then the dossier de compétences downloaded as reviewed and, for the whole-CV rewrite, the headline,
 * summary and past positions kept written back to the profile.
 */
@Component({
  selector: 'app-ai-cv-rewrite-dialog',
  imports: [FormsModule, MatButtonModule, MatButtonToggleModule, MatCheckboxModule, MatChipsModule, MatDialogModule, MatDividerModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatMenuModule, MatProgressSpinnerModule, MatSelectModule, MatTooltipModule, TranslateModule],
  templateUrl: './ai-cv-rewrite-dialog.component.html',
  styleUrls: ['./ai-cv-rewrite-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiCvRewriteDialogComponent {
  private readonly ai = inject(AiService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly dialogRef = inject<MatDialogRef<AiCvRewriteDialogComponent, boolean>>(MatDialogRef);
  private readonly data = inject<CvReviewData | null>(MAT_DIALOG_DATA, { optional: true }) ?? {};
  private readonly cvFiles = inject(ProfileCvService);
  private readonly cvProfiles = inject(CvProfileService);
  private readonly versions = inject(CvVersionService);
  private readonly auth = inject(AuthService);
  private readonly projects = inject(ProjectService);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);
  /** The name to save the review under as a CV profile. */
  profileName = '';
  savingProfile = false;

  readonly max = POSITIONING_MAX;
  readonly focusMax = FOCUS_MAX;
  readonly phraseKeys = [ENTER, COMMA] as const;
  readonly styles: AiCvStyle[] = ['IMPACT', 'CONCISE', 'TECHNICAL', 'EXECUTIVE'];
  readonly refinements: AiCvRefinement[] = ['SHORTER', 'TECHNICAL', 'PLAIN', 'TRANSLATE', 'HIGHLIGHT'];
  /** Tailored to an opportunity, an offer or a posting: reviewed and downloaded, never written to the profile. */
  readonly tailored = !!this.data.tailored;
  positioning = '';
  style: AiCvStyle = 'IMPACT';
  language: DocumentLanguage = this.data.tailored?.language ?? 'FR';
  rewrite: AiCvRewrite | null = null;
  rewriting = false;
  downloading = false;
  approving = false;
  errorKey: string | null = null;
  blocks: ReviewBlock[] = [];
  keepSkills = true;
  /** What the HIGHLIGHT refinement brings out. */
  focus = '';
  /** Phrases every refinement keeps exactly as written. */
  lockedPhrases: string[] = [];
  readonly answerMax = ANSWER_MAX;
  asking = false;
  /** Everything the profile states, that the rewording is checked against. */
  private source = '';

  /** The CV file kept in the profile, to draw details from; none kept, none offered. */
  keptFile: string | null = null;
  fromFile = false;

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.approving && !this.savingProfile && !this.downloading && !this.rewriting
      && (this.blocks.some(b => b.text !== (b.before ?? '') || !b.keep) || (!this.rewrite && this.positioning.trim().length > 0)));
    if (this.data.tailored) {
      this.show(this.data.tailored.rewrite);
      this.loadOpportunities();
    } else {
      this.cvFiles.info().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: cv => {
          this.keptFile = cv?.fileName ?? null;
          this.changes.markForCheck();
        },
        error: () => undefined
      });
    }
  }

  start(): void {
    this.rewriting = true;
    this.errorKey = null;
    this.ai.rewriteCv(this.positioning.trim(), this.style, this.language, this.fromFile && !!this.keptFile).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: rewrite => {
        this.rewriting = false;
        this.profileName = this.profileName || this.positioning.trim().slice(0, 80);
        this.show(rewrite);
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.rewriting = false;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  /** Whether the kept CV file is a Word document, which the AI can reword in place for the positioning. */
  get keptWord(): boolean {
    return !!this.keptFile && /\.docx$/i.test(this.keptFile);
  }

  /** Asks the AI to reword the kept Word CV for the positioning, then reviews it in place of this dialog. */
  rewordKept(): void {
    this.rewriting = true;
    this.errorKey = null;
    this.ai.reviewKeptCv({ positioning: this.positioning.trim() }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: review => {
        this.dialogRef.close();
        this.dialog.open(KeptCvReviewDialogComponent, { data: { review }, width: '760px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
      },
      error: (error: HttpErrorResponse) => {
        this.rewriting = false;
        this.errorKey = keptCvErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  /** Each block the AI changed, kept, its wording ready to edit; the ones it left as they were are not shown. */
  private show(rewrite: AiCvRewrite): void {
    this.rewrite = rewrite;
    const built = buildReviewBlocks(rewrite);
    this.blocks = built.blocks;
    this.keepSkills = built.keepSkills;
    this.source = built.source;
  }

  /** The numbers and names the block now states that the profile does not. */
  facts(block: ReviewBlock): string[] {
    return computeBlockFacts(block, this.source);
  }

  /** The kept blocks stating something the profile does not, to check before downloading. */
  get unchecked(): ReviewBlock[] {
    return this.blocks.filter(block => block.keep && this.facts(block).length > 0);
  }

  /** Asks the AI what the vague kept blocks leave out, one question each, for the freelancer to answer. */
  askQuestions(): void {
    askReviewBlockQuestions(this as never);
  }

  /** The freelancer's answer woven into the block; the question is then done. */
  weave(block: ReviewBlock): void {
    const answer = (block.answer ?? '').trim();
    if (answer) {
      this.refine(block, 'WEAVE', answer);
    }
  }

  /** The words changed between the block as it was and as it reads now. */
  segments(block: ReviewBlock): DiffSegment[] {
    return computeBlockSegments(block);
  }

  addPhrase(event: MatChipInputEvent): void {
    const phrase = event.value.trim().slice(0, LOCKED_LENGTH);
    if (phrase && !this.lockedPhrases.includes(phrase) && this.lockedPhrases.length < LOCKED_MAX) {
      this.lockedPhrases = [...this.lockedPhrases, phrase];
    }
    event.chipInput.clear();
  }

  removePhrase(phrase: string): void {
    this.lockedPhrases = this.lockedPhrases.filter(kept => kept !== phrase);
  }

  /** One block refined as asked, the locked phrases kept; a block locked is never sent. */
  refine(block: ReviewBlock, refinement: AiCvRefinement, answer: string | null = null): void {
    refineReviewBlock(this as never, block, refinement, answer);
  }

  private kept(key: string): string | null {
    return keptBlockText(this.blocks, key);
  }

  private keptItems(kind: 'mission' | 'position'): { block: ReviewBlock; item: AiCvItem; description: string }[] {
    return keptBlockItems(this.blocks, kind);
  }

  /** The dossier as reviewed, the blocks left out as the profile says. */
  download(layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX' = 'PDF'): void {
    if (this.downloading) {
      return;
    }
    this.downloading = true;
    const wording = this.reviewed();
    this.ai.rewrittenCv(wording, layout, this.language, format).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: file => {
        this.downloading = false;
        const name = `${this.language === 'EN' ? 'skills-profile' : 'dossier-competences'}${layout === 'ANONYMOUS' ? '-anonymous' : ''}` +
          `${this.tailored ? '-tailored' : ''}${format === 'DOCX' ? '.docx' : '.pdf'}`;
        saveBlob(file, name);
        this.data.made?.(new File([file], name, { type: format === 'DOCX' ? DOCX_TYPE : 'application/pdf' }), wording, this.language);
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.downloading = false;
        void aiBlobErrorKey(error).then(key => this.notifications.error(key));
        this.changes.markForCheck();
      }
    });
  }

  /** Writes the kept headline, summary and past positions to the profile; won missions stay their opportunities'. */
  approve(): void {
    if (this.approving) {
      return;
    }
    this.approving = true;
    this.ai.approveCv({
      headline: this.kept('headline'),
      summary: this.kept('summary'),
      positions: this.keptItems('position').filter(({ item }) => item.id !== null).map(({ item, description }) => ({ id: item.id!, description }))
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.approving = false;
        this.notifications.success('ai.cv.approved');
        this.dialogRef.close(true);
      },
      error: (error: unknown) => {
        this.approving = false;
        const status = (error as { status?: number } | null)?.status;
        this.notifications.error(status === 409 ? 'errors.recordChangedMeanwhile' : 'ai.cv.approveError');
        this.changes.markForCheck();
      }
    });
  }

  /**
   * The review kept as a CV profile, named as asked: the headline, summary and skills order kept, every mission and
   * position shown in the profile's order, with the rewritten wording where it was kept.
   */
  saveProfile(): void {
    const name = this.profileName.trim();
    const rewrite = this.rewrite;
    if (!name || !rewrite || this.savingProfile) {
      return;
    }
    const items = (kind: 'mission' | 'position', list: AiCvItem[]): { id: number; text: string | null }[] | null => {
      const kept = new Map(this.keptItems(kind).map(({ item, description }) => [item.number, description]));
      return kept.size ? list.filter(item => item.id !== null).map(item => ({ id: item.id!, text: kept.get(item.number) ?? null })) : null;
    };
    this.savingProfile = true;
    this.cvProfiles.create({ name, language: this.language, headline: this.kept('headline'), summary: this.kept('summary'),
      skills: this.keepSkills ? rewrite.skills : null, missions: items('mission', rewrite.missions), positions: items('position', rewrite.positions)
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.savingProfile = false;
        this.notifications.success('ai.cv.profileSaved', undefined, { name });
        this.cvProfiles.changed.next();
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        this.savingProfile = false;
        const status = (error as { status?: number } | null)?.status;
        this.notifications.error(status === 409 ? 'cvProfiles.limit' : 'cvProfiles.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** The opportunity the review can be kept with as a version; none outside one. */
  readonly projectId = this.data.projectId ?? null;
  versionLabel = this.data.versionLabel ?? '';
  savingVersion = false;
  /** Tailored outside an opportunity (a pasted posting, a feed offer): the pipeline's opportunities, one to keep it with. */
  opportunities: ProjectDto[] = [];
  keptWith: number | null = null;

  private opportunitiesSub?: import('rxjs').Subscription;

  /** The pipeline's opportunities, read in the background: none read, none offered. */
  private loadOpportunities(): void {
    const freelanceId = this.auth.getUser()?.id;
    if (this.projectId !== null || !freelanceId) {
      return;
    }
    this.opportunitiesSub?.unsubscribe();
    this.opportunitiesSub = this.projects.getByFreelanceId(freelanceId, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: projects => {
        this.opportunities = projects.filter(project => !project.archivedAt && project.id !== undefined);
        this.changes.markForCheck();
      },
      error: () => this.opportunities = []
    });
  }

  /** The wording kept, as the dossier is drawn from it. */
  private reviewed(): AiCvReviewed {
    return buildReviewedWording(this.blocks, this.keepSkills, this.rewrite);
  }

  /** Keeps the wording as reviewed with the opportunity, dated, to download again later. */
  saveVersion(): void {
    const projectId = this.projectId ?? this.keptWith;
    if (projectId === null || this.savingVersion) {
      return;
    }
    this.savingVersion = true;
    this.versions.create(projectId, this.reviewed(), this.language, this.versionLabel.trim() || null).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.savingVersion = false;
        this.notifications.success(this.projectId === null ? 'cvVersions.savedWith' : 'cvVersions.saved');
        this.versions.changed.next(projectId);
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.savingVersion = false;
        this.notifications.error(error.status === 409 ? 'cvVersions.limit' : 'cvVersions.error');
        this.changes.markForCheck();
      }
    });
  }

  /** Back to the positioning and style, the review dropped. */
  again(): void {
    this.rewrite = null;
    this.blocks = [];
  }
}
