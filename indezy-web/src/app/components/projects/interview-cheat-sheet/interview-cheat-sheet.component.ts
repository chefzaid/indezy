import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatChipsModule } from '@angular/material/chips';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, Subscription, debounceTime, of, takeUntil } from 'rxjs';
import { InterviewBriefService } from '../../../services/interview-brief/interview-brief.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CvBrief, InterviewBrief } from '../../../models/interview-brief.models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { LeavesUnsaved } from '../../../shared/guards/unsaved-changes.guard';

@Component({
  selector: 'app-interview-cheat-sheet',
  standalone: true,
  imports: [
    CommonModule, FormsModule, RouterModule, MatCardModule, MatButtonModule, MatIconModule,
    MatFormFieldModule, MatInputModule, MatChipsModule, MatProgressSpinnerModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="cheat-sheet-page" data-interview-cheat-sheet>
      @if (loading()) {
        <div class="center-state"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (brief(); as b) {
        <header class="sheet-header">
          <a mat-button [routerLink]="['/projects', b.projectId]">
            <mat-icon>arrow_back</mat-icon>
            {{ 'interviewBrief.backToProject' | translate }}
          </a>
          <div class="sheet-title">
            <h1>{{ b.projectRole }} — {{ b.step.title }}</h1>
            @if (b.step.date) {
              <p class="subtitle">{{ b.step.date | date:'EEEE d MMMM y, HH:mm' }}</p>
            }
          </div>
        </header>

        <div class="sheet-grid">
          <section class="reference-col">
            <mat-card class="info-card">
              <mat-card-header>
                <mat-card-title>{{ 'interviewBrief.opportunity' | translate }}</mat-card-title>
              </mat-card-header>
              <mat-card-content>
                <div class="meta-row">
                  @if (b.dailyRate) { <span><strong>{{ 'common.dailyRateShort' | translate }}:</strong> {{ b.dailyRate }} {{ 'common.eurPerDay' | translate }}</span> }
                  @if (b.askedDailyRate) { <span><strong>{{ 'projects.form.askedDailyRate' | translate }}:</strong> {{ b.askedDailyRate }} €</span> }
                  @if (b.workMode) { <span><strong>{{ 'projects.workMode' | translate }}:</strong> {{ 'projects.workModes.' + b.workMode | translate }}</span> }
                  @if (b.place) { <span><strong>{{ 'projects.detail.place' | translate }}:</strong> {{ b.place }}</span> }
                </div>
                @if (b.techStack) {
                  <p class="stack-line"><strong>{{ 'projects.form.techStack' | translate }}:</strong> {{ b.techStack }}</p>
                }
                @if (b.description) {
                  <p class="pre-wrap">{{ b.description }}</p>
                }
                @if (b.advantages) {
                  <p class="pre-wrap"><strong>{{ 'projects.form.advantages' | translate }}:</strong> {{ b.advantages }}</p>
                }
              </mat-card-content>
            </mat-card>

            @if (b.client || b.middleman) {
              <mat-card class="info-card">
                <mat-card-header>
                  <mat-card-title>{{ 'interviewBrief.companies' | translate }}</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  @if (b.client) {
                    <div class="company-block">
                      <strong>{{ b.client.name }}</strong>
                      @if (b.client.city) { <span> · {{ b.client.city }}</span> }
                      @if (b.client.domain) { <span> · {{ b.client.domain }}</span> }
                      @if (b.client.notes) { <p class="pre-wrap">{{ b.client.notes }}</p> }
                    </div>
                  }
                  @if (b.middleman) {
                    <div class="company-block">
                      <strong>{{ 'projects.form.middleman' | translate }}: {{ b.middleman.name }}</strong>
                      @if (b.middleman.city) { <span> · {{ b.middleman.city }}</span> }
                      @if (b.middleman.notes) { <p class="pre-wrap">{{ b.middleman.notes }}</p> }
                    </div>
                  }
                </mat-card-content>
              </mat-card>
            }

            @if (b.cvs?.length) {
              <mat-card class="info-card" data-brief-cvs>
                <mat-card-header>
                  <mat-card-title>{{ 'interviewBrief.sentCvs' | translate }}</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  <ul class="plain-list">
                    @for (cv of b.cvs; track cv.kind + '-' + cv.id) {
                      <li>
                        <strong>{{ cv.name }}</strong>
                        <span class="muted"> · {{ 'interviewBrief.cvKind.' + cv.kind | translate }}@if (cv.language) { ({{ cv.language }}) }</span>
                        <button mat-icon-button type="button" (click)="downloadCv(b.projectId, cv)"
                          [attr.aria-label]="'common.download' | translate" [attr.data-brief-cv-download]="cv.kind + '-' + cv.id">
                          <mat-icon>download</mat-icon>
                        </button>
                      </li>
                    }
                  </ul>
                </mat-card-content>
              </mat-card>
            }

            @if (b.peerInsights?.length) {
              <mat-card class="info-card" data-brief-peer-insights>
                <mat-card-header>
                  <mat-card-title>{{ 'interviewBrief.peerInsights' | translate }}</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  @for (pi of b.peerInsights!; track pi.companyName) {
                    <div class="peer-insight-block">
                      <div class="peer-head">
                        <strong>{{ pi.companyName }}</strong>
                        @if (pi.interviewOverall !== null) {
                          <span class="peer-score">{{ pi.interviewOverall | number:'1.1-1' }} / 5 ({{ pi.reviewCount }})</span>
                        }
                      </div>
                      @for (snip of pi.snippets; track $index) {
                        <div class="peer-snippet">
                          @if (snip.processTags.length) {
                            <div class="peer-tags">
                              @for (tag of snip.processTags; track tag) {
                                <span class="peer-tag">{{ 'clients.reviews.tags.' + tag | translate }}</span>
                              }
                            </div>
                          }
                          <p class="pre-wrap">{{ snip.text }}</p>
                          @if (snip.advice) {
                            <p class="muted"><strong>{{ 'clients.reviews.advice' | translate }} :</strong> {{ snip.advice }}</p>
                          }
                        </div>
                      }
                    </div>
                  }
                </mat-card-content>
              </mat-card>
            }

            @if (b.contacts.length > 0) {
              <mat-card class="info-card">
                <mat-card-header>
                  <mat-card-title>{{ 'interviewBrief.contacts' | translate }}</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  <ul class="plain-list">
                    @for (c of b.contacts; track c.id) {
                      <li>
                        <strong>{{ c.firstName }} {{ c.lastName }}</strong>
                        @if (c.jobTitle) { <span> — {{ c.jobTitle }}</span> }
                        @if (c.companyName) { <span> ({{ c.companyName }})</span> }
                        @if (c.phone) { <span> · {{ c.phone }}</span> }
                      </li>
                    }
                  </ul>
                </mat-card-content>
              </mat-card>
            }

            @if (b.recentInteractions.length > 0) {
              <mat-card class="info-card">
                <mat-card-header>
                  <mat-card-title>{{ 'interviewBrief.recentExchanges' | translate }}</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  <ul class="plain-list">
                    @for (ex of b.recentInteractions; track ex.id) {
                      <li>
                        <span class="muted">{{ ex.occurredOn }} · {{ 'contacts.interactions.channels.' + ex.channel | translate }}</span>
                        @if (ex.contactName) { <strong> {{ ex.contactName }}:</strong> }
                        {{ ex.summary }}
                      </li>
                    }
                  </ul>
                </mat-card-content>
              </mat-card>
            }
          </section>

          <section class="live-col">
            @if (b.step.checklist.length > 0) {
              <mat-card class="info-card">
                <mat-card-header>
                  <mat-card-title>{{ 'interviewBrief.checklist' | translate }}</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  <ul class="plain-list">
                    @for (item of b.step.checklist; track $index) {
                      <li [class.done-item]="item.done">
                        <mat-icon>{{ item.done ? 'check_circle' : 'radio_button_unchecked' }}</mat-icon>
                        <span>{{ item.text }}</span>
                      </li>
                    }
                  </ul>
                </mat-card-content>
              </mat-card>
            }

            <mat-card class="info-card notes-pad-card">
              <mat-card-header>
                <mat-card-title>{{ 'interviewBrief.liveNotes' | translate }}</mat-card-title>
                <mat-card-subtitle>
                  @if (saving()) {
                    {{ 'interviewBrief.saving' | translate }}
                  } @else if (dirty()) {
                    {{ 'interviewBrief.unsaved' | translate }}
                  } @else {
                    {{ 'interviewBrief.saved' | translate }}
                  }
                </mat-card-subtitle>
              </mat-card-header>
              <mat-card-content>
                <mat-form-field appearance="outline" class="full-width">
                  <mat-label>{{ 'interviewBrief.notesLabel' | translate }}</mat-label>
                  <textarea matInput rows="14" maxlength="20000" [ngModel]="notes()" (ngModelChange)="onNotesChange($event)" name="liveNotes"></textarea>
                </mat-form-field>
                <div class="actions-row">
                  <button mat-flat-button color="primary" type="button" (click)="saveNow()" [disabled]="saving() || !dirty()">
                    <mat-icon>save</mat-icon>
                    {{ 'common.save' | translate }}
                  </button>
                </div>
              </mat-card-content>
            </mat-card>
          </section>
        </div>
      }
    </div>
  `,
  styles: [`
    .cheat-sheet-page { max-width: 1280px; margin: 0 auto; padding: 16px; display: flex; flex-direction: column; gap: 16px; }
    .center-state { display: flex; justify-content: center; padding: 48px; }
    .sheet-header { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
    .sheet-title h1 { margin: 0; font-size: 1.4rem; }
    .subtitle { margin: 2px 0 0; opacity: 0.75; }
    .sheet-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; align-items: start; }
    @media (max-width: 900px) { .sheet-grid { grid-template-columns: 1fr; } }
    .reference-col, .live-col { display: flex; flex-direction: column; gap: 16px; }
    .meta-row { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 8px; }
    .pre-wrap { white-space: pre-wrap; margin: 8px 0; }
    .company-block { margin-bottom: 8px; }
    .plain-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
    .plain-list li { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
    .done-item { text-decoration: line-through; opacity: 0.65; }
    .muted { opacity: 0.7; font-size: 0.85rem; }
    .full-width { width: 100%; }
    .actions-row { display: flex; justify-content: flex-end; }
  `]
})
export class InterviewCheatSheetComponent implements OnInit, OnDestroy, LeavesUnsaved {
  private readonly route = inject(ActivatedRoute);
  private readonly service = inject(InterviewBriefService);
  private readonly notifications = inject(NotificationService, { optional: true });
  private readonly cvProfiles = inject(CvProfileService, { optional: true });
  private readonly cvVersions = inject(CvVersionService, { optional: true });
  private readonly attachments = inject(ProjectAttachmentService, { optional: true });
  private readonly destroy$ = new Subject<void>();
  private readonly notesInput$ = new Subject<string>();
  private briefSub: Subscription | null = null;
  private pendingResave = false;

  readonly loading = signal(true);
  readonly brief = signal<InterviewBrief | null>(null);
  readonly notes = signal('');
  readonly saving = signal(false);
  readonly dirty = signal(false);

  private projectId = 0;
  private stepId = 0;
  private version: number | null = null;

  ngOnInit(): void {
    this.notesInput$.pipe(debounceTime(900), takeUntil(this.destroy$)).subscribe(() => this.saveNow());

    const params$ = this.route.paramMap ?? of(this.route.snapshot.paramMap);
    params$.pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.projectId = Number(params.get('id'));
      this.stepId = Number(params.get('stepId'));
      this.loadBrief();
    });
  }

  private loadBrief(): void {
    this.briefSub?.unsubscribe();
    this.loading.set(true);
    this.brief.set(null);
    this.dirty.set(false);
    this.briefSub = this.service.getBrief(this.projectId, this.stepId).pipe(takeUntil(this.destroy$)).subscribe({
      next: (data) => {
        this.brief.set(data);
        this.notes.set(data.step.notes ?? '');
        this.version = data.step.version;
        this.loading.set(false);
      },
      error: () => this.loading.set(false)
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  hasUnsavedChanges(): boolean {
    return this.dirty();
  }

  onNotesChange(value: string): void {
    this.notes.set(value);
    this.dirty.set(true);
    this.notesInput$.next(value);
  }

  saveNow(): void {
    if (!this.dirty() || !this.stepId) { return; }
    if (this.saving()) {
      this.pendingResave = true;
      return;
    }
    const snapshot = this.notes();
    this.saving.set(true);
    this.service.patchNotes(this.stepId, snapshot, this.version).pipe(takeUntil(this.destroy$)).subscribe({
      next: (updated) => {
        this.version = updated.version;
        this.saving.set(false);
        const changedDuringSave = this.notes() !== snapshot;
        this.dirty.set(changedDuringSave);
        if (changedDuringSave || this.pendingResave) {
          this.pendingResave = false;
          if (this.dirty()) {
            this.saveNow();
          }
        }
      },
      error: (err: { status?: number }) => {
        this.saving.set(false);
        this.pendingResave = false;
        if (err?.status === 409) {
          this.notifications?.error('errors.recordChangedMeanwhile');
          this.loadBrief();
        } else {
          this.notifications?.error('steps.saveError');
        }
      }
    });
  }

  downloadCv(projectId: number, cv: CvBrief): void {
    const safeName = cv.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'cv';
    const onError = (): void => this.notifications?.error('common.downloadError');
    if (cv.kind === 'VERSION' && this.cvVersions) {
      this.cvVersions.dossier(projectId, cv.id, 'NAMED', 'PDF').pipe(takeUntil(this.destroy$))
        .subscribe({ next: blob => saveBlob(blob, `${safeName}.pdf`), error: onError });
    } else if (cv.kind === 'PROFILE' && this.cvProfiles) {
      this.cvProfiles.dossier(cv.id, 'NAMED', 'PDF').pipe(takeUntil(this.destroy$))
        .subscribe({ next: blob => saveBlob(blob, `${safeName}.pdf`), error: onError });
    } else if (cv.kind === 'ATTACHMENT' && this.attachments) {
      this.attachments.content(cv.id).pipe(takeUntil(this.destroy$))
        .subscribe({ next: blob => saveBlob(blob, cv.name), error: onError });
    }
  }
}
