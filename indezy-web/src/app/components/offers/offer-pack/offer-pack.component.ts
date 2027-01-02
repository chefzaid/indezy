import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, OnChanges, OnInit, Output, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../../shared/locale/app-locale';
import { Observable, Subscription, catchError, map, of, switchMap } from 'rxjs';
import { AiApplicationPack, AiPackChannel, CvProfile } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';
import { DossierButtonComponent, TailoredWording } from '../../profile/dossier-button/dossier-button.component';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { CopyService } from '../../../shared/services/copy.service';
import { dashedWords } from '../../../shared/utils/dashed-words';

/**
 * Prepares the application to a feed offer with AI (see docs/features.md#ai-features): the message for the channel
 * chosen, editable and copied, the screening answers and a rate to propose; **Add to pipeline with this pack** adds the
 * offer as an opportunity, the pack kept in its journal; the dossier tailored to the offer beside it is attached to the
 * opportunity once downloaded, its wording kept as the opportunity's first CV version.
 */
@Component({
  selector: 'app-offer-pack',
  imports: [DossierButtonComponent, ReactiveFormsModule, MatButtonModule, MatButtonToggleModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule],
  template: `
    <section class="pack" data-offer-pack aria-labelledby="offer-pack-title">
      <h2 id="offer-pack-title">{{ 'ai.pack.title' | translate }}</h2>
      <div class="row">
        <mat-button-toggle-group class="channel-toggle" hideSingleSelectionIndicator [formControl]="channel" [attr.aria-label]="'ai.pack.channel' | translate">
          @for (option of channels; track option) {
            <mat-button-toggle [value]="option">{{ 'ai.pack.channels.' + option | translate }}</mat-button-toggle>
          }
        </mat-button-toggle-group>
        <button mat-flat-button color="primary" type="button" (click)="prepare()" [disabled]="preparing" data-offer-pack-write>
          @if (preparing) {
            <mat-spinner diameter="18" [attr.aria-label]="'ai.pack.busy' | translate"></mat-spinner>
          } @else {
            <mat-icon>auto_awesome</mat-icon>
          }
          {{ (pack ? 'ai.pack.again' : 'ai.pack.write') | translate }}
        </button>
        <app-dossier-button [offerId]="offerId ?? null" [projectId]="projectId ?? null" (made)="dossier = $event" (reviewed)="tailoring = $event"></app-dossier-button>
      </div>
      @if (closest && !dossier) {
        <p class="disclaimer" data-offer-pack-cv>
          {{ 'ai.pack.closestCv' | translate:{ name: closest.name } }}
          <button mat-button type="button" [disabled]="downloadingClosest" (click)="downloadClosest()" data-offer-pack-cv-download>
            <mat-icon>download</mat-icon>{{ 'ai.pack.downloadCv' | translate }}
          </button>
        </p>
      }
      @if (dossier && pack) {
        <p class="disclaimer" data-offer-pack-dossier>{{ 'ai.pack.dossierKept' | translate:{ name: dossier.name } }}</p>
      }
      @if (pack; as pack) {
        @if (pack.subject || subject.value) {
          <mat-form-field appearance="outline" class="full">
            <mat-label>{{ 'ai.pack.subject' | translate }}</mat-label>
            <input matInput [formControl]="subject" maxlength="200" data-offer-pack-subject>
          </mat-form-field>
        }
        <mat-form-field appearance="outline" class="full">
          <mat-label>{{ 'ai.pack.message' | translate }}</mat-label>
          <textarea matInput [formControl]="message" rows="7" maxlength="5000" data-offer-pack-message></textarea>
          @if (channel.value === 'LINKEDIN') {
            <mat-hint align="end">{{ message.value.length }}/300</mat-hint>
          }
        </mat-form-field>
        <button mat-stroked-button type="button" (click)="copy()"><mat-icon>content_copy</mat-icon>{{ 'ai.pack.copy' | translate }}</button>
        @if (pack.screening.length) {
          <h3>{{ 'ai.pack.screening' | translate }}</h3>
          <dl class="screening">
            @for (item of pack.screening; track $index) {
              <div><dt>{{ item.question }}</dt><dd>{{ item.answer }}</dd></div>
            }
          </dl>
        }
        @if (pack.rate) {
          <h3>{{ 'ai.pack.rate' | translate:{ rate: pack.rate } }}</h3>
          <ul>
            @for (reason of pack.rateReasons; track $index) {
              <li>{{ reason }}</li>
            }
          </ul>
        }
        <p class="disclaimer">{{ 'ai.disclaimer' | translate }}</p>
        <button mat-stroked-button type="button" (click)="addToPipeline()" [disabled]="adding" data-offer-pack-add>
          <mat-icon>{{ (projectId || importedProjectId) ? 'note_add' : 'playlist_add' }}</mat-icon>
          {{ ((projectId || importedProjectId) ? 'ai.pack.saveToProject' : 'ai.pack.add') | translate }}
        </button>
      }
    </section>
  `,
  styles: [`
    .pack { margin: 16px 0; padding: 16px; border: 1px solid var(--app-border); border-radius: var(--app-radius); background: var(--app-surface); box-shadow: var(--app-card-shadow); }
    h2 { margin: 0 0 12px; font-size: 1rem; font-weight: 600; }
    h3 { margin: 16px 0 4px; font-size: 0.9375rem; font-weight: 600; }
    .row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin-bottom: 12px; }
    .channel-toggle { max-width: 100%; overflow-x: auto; }
    .full { width: 100%; }
    .subject { margin: 0 0 8px; overflow-wrap: anywhere; }
    .screening { margin: 0; display: grid; gap: 6px; }
    dt { font-weight: 500; }
    dd { margin: 0; color: var(--app-text-muted); }
    ul { margin: 0; padding-left: 20px; }
    .disclaimer { margin: 12px 0; color: var(--app-text-muted); font-size: .8125rem; }
    @media (max-width: 599.98px) {
      .channel-toggle { width: 100%; flex-wrap: wrap; }
      .channel-toggle mat-button-toggle { flex: 1 1 auto; }
    }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class OfferPackComponent implements OnInit, OnChanges {
  /** Feed offer id when used from the offer feed. */
  @Input() offerId?: number;
  /** Pipeline opportunity id when used directly on an external/manual project detail page. */
  @Input() projectId?: number;
  /** Set when the offer is already in the pipeline: keeps the pack usable and saves it to the existing opportunity. */
  @Input() importedProjectId?: number | null;
  @Output() readonly saved = new EventEmitter<void>();

  private readonly ai = inject(AiService);
  private readonly offers = inject(OfferService);
  private readonly projects = inject(ProjectService);
  private readonly attachments = inject(ProjectAttachmentService);
  private readonly cvProfiles = inject(CvProfileService);
  private readonly cvVersions = inject(CvVersionService);
  private readonly notifications = inject(NotificationService);
  private readonly copier = inject(CopyService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private closestSub?: Subscription;
  private autopilotSub?: Subscription;
  private prepareSub?: Subscription;

  readonly channels: AiPackChannel[] = ['ESN_EMAIL', 'MALT', 'LINKEDIN'];
  readonly channel = new FormControl<AiPackChannel>('ESN_EMAIL', { nonNullable: true });
  readonly subject = new FormControl('', { nonNullable: true });
  readonly message = new FormControl('', { nonNullable: true });
  pack: AiApplicationPack | null = null;
  /** The latest dossier tailored to the offer, attached to the opportunity it becomes. */
  dossier: File | null = null;
  /** The wording that dossier was drawn with, kept as a CV version of the opportunity. */
  tailoring: TailoredWording | null = null;
  /** The CV profile closest to the offer, attached when no dossier was tailored to it. */
  closest: CvProfile | null = null;
  private loadedKey: string | null = null;

  ngOnInit(): void {
    this.loadForTarget();
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['offerId'] || changes['projectId']) {
      this.loadForTarget();
    }
  }

  private loadForTarget(): void {
    const key = `${this.projectId ?? ''}:${this.offerId ?? ''}`;
    if (key === this.loadedKey) {
      return;
    }
    this.loadedKey = key;
    this.closestSub?.unsubscribe();
    this.autopilotSub?.unsubscribe();
    this.prepareSub?.unsubscribe();
    this.pack = null;
    this.subject.setValue('');
    this.message.setValue('');
    this.dossier = null;
    this.tailoring = null;
    this.closest = null;
    this.preparing = false;
    this.adding = false;

    const closest$ = this.projectId
      ? this.cvProfiles.closestToProject?.(this.projectId)
      : this.offerId ? this.cvProfiles.closestToOffer(this.offerId) : undefined;
    this.closestSub = closest$?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: profile => {
        this.closest = profile;
        this.changes.markForCheck();
      },
      error: () => {
        this.closest = null;
        this.changes.markForCheck();
      }
    });
    if (this.offerId) {
      this.autopilotSub = this.ai.autopilotPackForOffer?.(this.offerId)
        ?.pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef))
        .subscribe(existing => {
          if (existing && !this.pack) {
            this.pack = {
              subject: existing.subject ?? '',
              message: existing.message,
              screening: (existing.screening ?? []).map(line => {
                const sep = line.indexOf(' — ');
                return sep > 0 ? { question: line.slice(0, sep), answer: line.slice(sep + 3) } : { question: line, answer: '' };
              }),
              rate: existing.rate ?? 0,
              rateReasons: []
            };
            this.subject.setValue(this.pack.subject);
            this.message.setValue(this.pack.message);
            this.changes.markForCheck();
          }
        });
    }
    this.changes.markForCheck();
  }

  downloadingClosest = false;

  downloadClosest(): void {
    const closest = this.closest;
    if (!closest || this.downloadingClosest) {
      return;
    }
    this.downloadingClosest = true;
    this.changes.markForCheck();
    this.cvProfiles.dossier(closest.id, 'NAMED', 'PDF').pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: file => {
        this.downloadingClosest = false;
        saveBlob(file, cvFileName(closest));
        this.changes.markForCheck();
      },
      error: () => {
        this.downloadingClosest = false;
        this.notifications.error('profile.dossier.error');
        this.changes.markForCheck();
      }
    });
  }

  /**
   * What the opportunity keeps of the CV: the dossier tailored to the offer, else the closest CV profile's (with its id,
   * so that the application counts for it), else nothing.
   */
  private attachment(): Observable<{ file: File; profileId?: number } | null> {
    if (this.dossier) {
      return of({ file: this.dossier });
    }
    const closest = this.closest;
    return !closest ? of(null) : this.cvProfiles.dossier(closest.id, 'NAMED', 'PDF').pipe(
      map(blob => ({ file: new File([blob], cvFileName(closest), { type: 'application/pdf' }), profileId: closest.id })), catchError(() => of(null)));
  }
  preparing = false;
  adding = false;

  prepare(): void {
    const language = documentLanguage(this.translate);
    const request$ = this.projectId
      ? this.ai.projectApplicationPack(this.projectId, this.channel.value, language)
      : this.offerId ? this.ai.applicationPack(this.offerId, this.channel.value, language) : null;
    if (!request$) {
      return;
    }
    this.preparing = true;
    this.prepareSub?.unsubscribe();
    this.prepareSub = request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: pack => {
        this.preparing = false;
        this.pack = pack;
        this.subject.setValue(pack.subject ?? '');
        this.message.setValue(pack.message);
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.preparing = false;
        this.notifications.error(aiErrorKey(error));
        this.changes.markForCheck();
      }
    });
  }

  copy(): void {
    const editedSubject = this.subject.value.trim();
    const text = editedSubject ? `${editedSubject}\n\n${this.message.value}` : this.message.value;
    this.copier.copy(text, 'ai.pack.copied');
  }

  /** The tailored dossier's wording kept with the new opportunity as a CV version, labelled with the pack's channel. */
  private version(projectId: number, label: string): Observable<boolean> {
    const tailoring = this.tailoring;
    return !tailoring ? of(true) : this.cvVersions.create(projectId, tailoring.wording, tailoring.language, label.slice(0, 80))
      .pipe(map(() => true), catchError(() => of(false)));
  }

  /**
   * Adds the offer to the pipeline, keeps the pack in the new opportunity's journal, the tailored dossier in its files
   * and its wording as a CV version, then opens it.
   */
  addToPipeline(): void {
    const pack = this.pack;
    if (!pack || this.adding) {
      return;
    }
    const editedSubject = this.subject.value.trim();
    const t = (key: string, params?: object): string => this.translate.instant(`ai.pack.${key}`, params);
    const note = [`## ${t('title')} (${t('channels.' + this.channel.value)})`, ...(editedSubject ? [`**${t('subject')}** ${editedSubject}`] : []),
      this.message.value, ...(pack.screening.length ? [`### ${t('screening')}`,
        pack.screening.map(item => `- **${item.question}** ${item.answer}`).join('\n')] : []),
      ...(pack.rate ? [`### ${t('rate', { rate: pack.rate })}`, pack.rateReasons.map(reason => `- ${reason}`).join('\n')] : [])].join('\n\n');
    this.adding = true;
    const targetProjectId = this.projectId ?? this.importedProjectId;
    const project$: Observable<{ id?: number }> = targetProjectId
      ? of({ id: targetProjectId })
      : this.offers.importOffer(this.offerId!, pack.rate ? { askedDailyRate: pack.rate } : undefined);
    project$.pipe(
      switchMap(project => this.projects.addProjectNote(project.id!, note).pipe(switchMap(() => [project]))),
      // The opportunity is there either way: a dossier that could not be attached is said so, to attach by hand.
      switchMap(project => this.attachment().pipe(switchMap(kept => !kept ? of({ project, attached: true }) :
        this.attachments.upload(project.id!, kept.file, kept.profileId).pipe(map(() => ({ project, attached: true })),
          catchError(() => of({ project, attached: false })))))),
      switchMap(({ project, attached }) => this.version(project.id!, t('channels.' + this.channel.value)).pipe(map(versioned => ({ project, attached, versioned })))),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: ({ project, attached, versioned }) => {
        this.adding = false;
        if (!attached) {
          this.notifications.error('ai.pack.attachError');
        } else if (!versioned) {
          this.notifications.error('ai.pack.versionError');
        } else {
          this.notifications.success(targetProjectId ? 'ai.pack.savedToProject' : 'ai.pack.added');
        }
        if (this.projectId) {
          this.saved.emit();
          this.changes.markForCheck();
        } else {
          void this.router.navigate(['/projects', project.id]);
        }
      },
      error: () => {
        this.adding = false;
        this.notifications.error('ai.pack.addError');
        this.changes.markForCheck();
      }
    });
  }
}

/** A CV profile's file name: "cv-backend-kafka.pdf". */
function cvFileName(profile: CvProfile): string {
  return `cv-${dashedWords(profile.name) || 'profile'}.pdf`;
}
