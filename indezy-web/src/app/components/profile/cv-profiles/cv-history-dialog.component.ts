import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { filter, forkJoin, of, catchError, switchMap } from 'rxjs';
import { CvProfile, CvProfileDetails, CvProfileItem, CvProfileRevision, CvProfileSources } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { DiffSegment, wordDiff } from '../../../shared/utils/word-diff';

/** A setting of the profile that differs between a revision and now, with the words changed. */
export interface HistoryRow {
  key: string;
  label: string;
  params?: Record<string, string>;
  segments: DiffSegment[];
}

interface Block {
  key: string;
  label: string;
  params?: Record<string, string>;
  text: string;
}

/**
 * The settings of a profile as text, block by block: its name, headline, summary, skills, layout and colour, and each
 * mission's and position's wording, by id ({@code all} said for a list left to show all of the profile's).
 */
export function historyBlocks(details: CvProfileDetails, sources: CvProfileSources | null, all: string,
                              labels?: { on: string; off: string; summary?: string; education: string; certifications: string; languages: string }): Block[] {
  const title = (kind: 'missions' | 'positions', id: number): string =>
    sources?.[kind].find(source => source.id === id)?.title ?? `#${id}`;
  const items = (kind: 'missions' | 'positions', list: CvProfileItem[] | null): Block[] =>
    (list ?? []).map(item => ({ key: `${kind}-${item.id}`, label: `cvHistory.${kind}`, params: { title: title(kind, item.id) }, text: item.text ?? '' }));
  const on = labels?.on ?? 'Yes';
  const off = labels?.off ?? 'No';
  const sectionText = [
    `${labels?.summary ?? 'Summary'}: ${details.showSummary === false ? off : on}`,
    `${labels?.education ?? 'Education'}: ${details.showEducation === false ? off : on}`,
    `${labels?.certifications ?? 'Certifications'}: ${details.showCertifications === false ? off : on}`,
    `${labels?.languages ?? 'Languages'}: ${details.showLanguages === false ? off : on}`
  ].join(', ');
  return [
    { key: 'name', label: 'cvHistory.name', text: details.name ?? '' },
    { key: 'language', label: 'cvHistory.language', text: details.language ?? 'FR' },
    { key: 'headline', label: 'cvHistory.headline', text: details.headline ?? '' },
    { key: 'summary', label: 'cvHistory.summary', text: details.summary ?? '' },
    { key: 'skills', label: 'cvHistory.skills', text: details.skills ? details.skills.join(', ') : all },
    { key: 'look', label: 'cvHistory.look', text: [details.style ?? 'CLASSIC', details.accent ?? ''].join(' ').trim() },
    { key: 'photo', label: 'cvHistory.photo', text: details.photo ? on : off },
    { key: 'availability', label: 'cvHistory.availability', text: details.availability ?? '' },
    { key: 'dailyRate', label: 'cvHistory.dailyRate', text: details.dailyRate !== null && details.dailyRate !== undefined ? `${details.dailyRate} €` : '' },
    { key: 'sections', label: 'cvHistory.sections', text: sectionText },
    ...items('missions', details.missions),
    ...items('positions', details.positions)
  ];
}

/** The blocks a revision and the profile now word differently, the revision's words struck, the new ones marked. */
export function historyRows(before: Block[], now: Block[]): HistoryRow[] {
  const current = new Map(now.map(block => [block.key, block]));
  const rows: HistoryRow[] = [];
  for (const block of before) {
    const other = current.get(block.key);
    current.delete(block.key);
    if ((other?.text ?? '').trim() !== block.text.trim()) {
      rows.push({ key: block.key, label: block.label, params: block.params, segments: wordDiff(block.text, other?.text ?? '') });
    }
  }
  current.forEach(block => {
    if (block.text.trim()) {
      rows.push({ key: block.key, label: block.label, params: block.params, segments: wordDiff('', block.text) });
    }
  });
  return rows;
}

/**
 * A CV profile's history (see docs/features.md#cv-profiles): how it was before each edit, translation written over it
 * or restore, each compared with the profile now, the changes highlighted, and restored once confirmed.
 */
@Component({
  selector: 'app-cv-history-dialog',
  imports: [DatePipe, MatButtonModule, MatDialogModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'cvHistory.title' | translate:{ name: profile.name } }}</h2>
    <mat-dialog-content>
      @if (revisions === null) {
        <mat-spinner diameter="28" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
      } @else if (!revisions.length) {
        <p class="muted" data-cv-history-none>{{ 'cvHistory.none' | translate }}</p>
      } @else {
        <p class="muted">{{ 'cvHistory.hint' | translate }}</p>
        @for (revision of revisions; track revision.id) {
          <section class="revision" [attr.data-cv-revision]="revision.id">
            <div class="head">
              <div class="text">
                <strong>{{ revision.createdAt | date:'medium' }}</strong>
                <span class="muted">{{ 'cvHistory.kinds.' + revision.kind | translate }}</span>
              </div>
              <button mat-button type="button" (click)="toggle(revision)" [attr.aria-expanded]="shown === revision.id"
                [attr.data-cv-revision-compare]="revision.id">
                {{ (shown === revision.id ? 'cvHistory.hide' : 'cvHistory.compare') | translate }}
              </button>
              <button mat-stroked-button type="button" (click)="restore(revision)" [disabled]="restoring"
                [attr.data-cv-revision-restore]="revision.id">
                <mat-icon>restore</mat-icon>{{ 'cvHistory.restore' | translate }}
              </button>
            </div>
            @if (shown === revision.id) {
              @if (!rows.length) {
                <p class="muted" data-cv-revision-same>{{ 'cvHistory.same' | translate }}</p>
              }
              @for (row of rows; track row.key) {
                <div class="row" [attr.data-cv-revision-row]="row.key">
                  <h3>{{ row.label | translate:row.params }}</h3>
                  <div class="sides">
                    <p class="diff">
                      <span class="cdk-visually-hidden">{{ 'cvHistory.then' | translate }}</span>
                      @for (segment of row.segments; track $index) {
                        @switch (segment.kind) {
                          @case ('removed') { <del>{{ segment.text }}</del> }
                          @case ('same') { <span>{{ segment.text }}</span> }
                        }
                      }
                    </p>
                    <p class="diff">
                      <span class="cdk-visually-hidden">{{ 'cvHistory.now' | translate }}</span>
                      @for (segment of row.segments; track $index) {
                        @switch (segment.kind) {
                          @case ('added') { <ins>{{ segment.text }}</ins> }
                          @case ('same') { <span>{{ segment.text }}</span> }
                        }
                      }
                    </p>
                  </div>
                </div>
              }
            }
          </section>
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: [`
    .muted { color: var(--app-text-muted); font-size: .875rem; }
    .revision { border-top: 1px solid var(--app-border); padding: 8px 0; }
    .head { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; }
    .text { flex: 1 1 180px; display: flex; flex-direction: column; }
    .row { padding: 6px 0 0; }
    h3 { margin: 0 0 2px; font-size: .9rem; }
    .sides { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
    .diff { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
    .diff del { color: var(--app-danger); text-decoration: line-through; }
    .diff ins { text-decoration: none; background: color-mix(in srgb, var(--mat-sys-primary) 16%, transparent); border-radius: 2px; }
    @media (max-width: 599.98px) { .sides { grid-template-columns: minmax(0, 1fr); } }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvHistoryDialogComponent implements OnInit {
  readonly profile = inject<{ profile: CvProfile }>(MAT_DIALOG_DATA).profile;
  private readonly service = inject(CvProfileService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly dialogRef = inject<MatDialogRef<CvHistoryDialogComponent, boolean>>(MatDialogRef);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  revisions: CvProfileRevision[] | null = null;
  private sources: CvProfileSources | null = null;
  /** The revision compared with now, and what differs. */
  shown: number | null = null;
  rows: HistoryRow[] = [];
  restoring = false;

  ngOnInit(): void {
    forkJoin([this.service.history(this.profile.id), this.service.sources(true).pipe(catchError(() => of(null)))])
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: ([revisions, sources]) => {
        this.revisions = revisions;
        this.sources = sources;
        this.changes.markForCheck();
      },
      error: () => {
        this.revisions = [];
        this.notifications.error('cvHistory.error');
        this.changes.markForCheck();
      }
    });
  }

  toggle(revision: CvProfileRevision): void {
    if (this.shown === revision.id) {
      this.shown = null;
      return;
    }
    const all = this.translate.instant('cvHistory.all');
    const labels = {
      on: this.translate.instant('cvHistory.on'),
      off: this.translate.instant('cvHistory.off'),
      summary: this.translate.instant('cvProfiles.showSummary'),
      education: this.translate.instant('cvProfiles.showEducation'),
      certifications: this.translate.instant('cvProfiles.showCertifications'),
      languages: this.translate.instant('cvProfiles.showLanguages')
    };
    const now: CvProfileDetails = {
      name: this.profile.name, language: this.profile.language, headline: this.profile.headline,
      summary: this.profile.summary, skills: this.profile.skills, missions: this.profile.missions, positions: this.profile.positions,
      style: this.profile.style, accent: this.profile.accent, photo: this.profile.photo,
      availability: this.profile.availability, dailyRate: this.profile.dailyRate,
      showEducation: this.profile.showEducation, showCertifications: this.profile.showCertifications,
      showLanguages: this.profile.showLanguages, showSummary: this.profile.showSummary
    };
    this.rows = historyRows(historyBlocks(revision.details, this.sources, all, labels), historyBlocks(now, this.sources, all, labels));
    this.shown = revision.id;
  }

  /** Sets the profile back as the revision has it, once confirmed; as it is now, kept in the history. */
  restore(revision: CvProfileRevision): void {
    if (this.restoring) {
      return;
    }
    this.confirm.confirm({ titleKey: 'cvHistory.restoreTitle', messageKey: 'cvHistory.restoreMessage', confirmKey: 'cvHistory.restore' })
      .pipe(filter(Boolean), switchMap(() => {
        this.restoring = true;
        this.changes.markForCheck();
        return this.profile.version !== undefined
          ? this.service.restore(this.profile.id, revision.id, this.profile.version)
          : this.service.restore(this.profile.id, revision.id);
      }), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.restoring = false;
          this.notifications.success('cvHistory.restored');
          this.dialogRef.close(true);
        },
        error: (error: unknown) => {
          this.restoring = false;
          this.notifications.error(error instanceof HttpErrorResponse && error.status === 409
            ? 'errors.recordChangedMeanwhile'
            : 'cvHistory.error');
          this.changes.markForCheck();
        }
      });
  }
}
