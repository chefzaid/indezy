import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, OnDestroy, OnInit, SimpleChanges, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, filter, switchMap } from 'rxjs';
import { CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { CvShareService } from '../../../services/cv-profile/cv-share.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { AiCvRewriteDialogComponent, CvReviewData } from '../../../shared/components/ai-cv-rewrite-dialog/ai-cv-rewrite-dialog.component';
import { CvVersionCompareData, CvVersionCompareDialogComponent } from './cv-version-compare-dialog.component';
import { CvShareData, CvShareDialogComponent } from '../../profile/cv-profiles/cv-share-dialog.component';

/**
 * The CV versions kept with an opportunity (see docs/features.md#cv-profiles): the dossier tailored to it as it was
 * worded, dated, to download again, open in a review again, compare with another or delete; shown once there is one.
 */
@Component({
  selector: 'app-cv-versions',
  imports: [DatePipe, FormsModule, MatButtonModule, MatDividerModule, MatFormFieldModule, MatIconModule, MatInputModule, MatMenuModule,
    TranslateModule],
  template: `
    @if (versions.length) {
      <section class="versions" aria-labelledby="cv-versions-title" data-cv-versions>
        <h2 id="cv-versions-title">{{ 'cvVersions.title' | translate }}</h2>
        @for (version of versions; track version.id) {
          <div class="entry" [attr.data-cv-version]="version.id">
            <mat-icon aria-hidden="true">history_edu</mat-icon>
            <div class="text">
              @if (renaming === version.id) {
                <form class="rename" (ngSubmit)="saveLabel(version)" [attr.data-cv-version-rename-form]="version.id">
                  <mat-form-field appearance="outline" subscriptSizing="dynamic">
                    <mat-label>{{ 'cvVersions.renameLabel' | translate }}</mat-label>
                    <input matInput name="label" [(ngModel)]="labelDraft" maxlength="80" (keydown.escape)="cancelRename()"
                      [placeholder]="'cvVersions.labelHint' | translate" data-cv-version-label-input>
                    <mat-hint>{{ 'cvVersions.renameHint' | translate }}</mat-hint>
                  </mat-form-field>
                  <div class="rename-actions">
                    <button mat-button type="button" (click)="cancelRename()">{{ 'common.cancel' | translate }}</button>
                    <button mat-flat-button color="primary" type="submit" [disabled]="isRenaming" data-cv-version-label-save>{{ 'common.save' | translate }}</button>
                  </div>
                </form>
              } @else {
                <strong>{{ version.label || (version.wording.headline ?? ('cvVersions.untitled' | translate)) }}</strong>
              }
              <span class="muted">{{ version.createdAt | date:'medium' }} · {{ version.language }}</span>
              @if (shared[version.id]; as links) {
                <span class="muted shared" [attr.data-cv-version-shared]="version.id">
                  <mat-icon aria-hidden="true">link</mat-icon>
                  {{ 'cvVersions.sharedWith' | translate:{ recipients: links.recipients } }} ·
                  {{ 'cvShares.seen' | translate:{ opens: links.opens, downloads: links.downloads } }}
                </span>
              }
              @if (version.changes?.length) {
                <div class="review" role="status" [attr.data-cv-version-review]="version.id">
                  <p><mat-icon aria-hidden="true">update</mat-icon><strong>{{ 'cvVersions.toReview' | translate }}</strong></p>
                  <ul>
                    @for (change of version.changes; track $index) {
                      <li>{{ 'cvVersions.changes.' + change.kind | translate:{ label: change.label ?? '', fields: fields(change.fields) } }}</li>
                    }
                  </ul>
                  <button mat-button type="button" (click)="restore(version)" [disabled]="busyVersionIds.has(version.id)">{{ 'cvVersions.restore' | translate }}</button>
                  <button mat-button type="button" (click)="markReviewed(version)" [disabled]="busyVersionIds.has(version.id)" [attr.data-cv-version-reviewed]="version.id">
                    {{ 'cvProfiles.markReviewed' | translate }}
                  </button>
                </div>
              }
            </div>
            <button mat-icon-button type="button" [matMenuTriggerFor]="menu" [attr.aria-label]="'cvVersions.actions' | translate:{ date: (version.createdAt | date:'medium') }"
              [attr.data-cv-version-menu]="version.id">
              <mat-icon>more_vert</mat-icon>
            </button>
            <mat-menu #menu="matMenu">
              <button mat-menu-item type="button" (click)="restore(version)" [disabled]="busyVersionIds.has(version.id)" data-cv-version-restore><mat-icon>edit_note</mat-icon><span>{{ 'cvVersions.restore' | translate }}</span></button>
              <button mat-menu-item type="button" (click)="startRename(version)" data-cv-version-rename>
                <mat-icon>drive_file_rename_outline</mat-icon><span>{{ 'cvVersions.rename' | translate }}</span>
              </button>
              @if (versions.length > 1) {
                <button mat-menu-item type="button" (click)="compare(version)" data-cv-version-compare><mat-icon>compare</mat-icon><span>{{ 'cvVersions.compare' | translate }}</span></button>
              }
              <mat-divider></mat-divider>
              @for (choice of downloads; track choice.layout + choice.format) {
                <button mat-menu-item type="button" (click)="download(version, choice.layout, choice.format)"
                  [attr.data-cv-version-download]="choice.layout + '-' + choice.format">
                  <mat-icon>{{ choice.format === 'DOCX' ? 'description' : 'picture_as_pdf' }}</mat-icon>
                  <span>{{ 'cvProfiles.download.' + choice.layout + '_' + choice.format | translate }}</span>
                </button>
              }
              <button mat-menu-item type="button" (click)="share(version)" data-cv-version-share>
                <mat-icon>link</mat-icon><span>{{ 'cvShares.open' | translate }}</span>
              </button>
              <mat-divider></mat-divider>
              <button mat-menu-item type="button" (click)="remove(version)" [disabled]="busyVersionIds.has(version.id)" data-cv-version-delete><mat-icon>delete</mat-icon><span>{{ 'common.delete' | translate }}</span></button>
            </mat-menu>
          </div>
        }
      </section>
    }
  `,
  styles: [`
    .versions { margin: 16px 0; padding: 16px; border: 1px solid var(--app-border); border-radius: var(--app-radius); background: var(--app-surface); box-shadow: var(--app-card-shadow); }
    h2 { margin: 0 0 8px; font-size: 1.05rem; }
    .entry { display: flex; align-items: flex-start; gap: 10px; padding: 6px 0; border-top: 1px solid var(--app-border); }
    .text { flex: 1; display: flex; flex-direction: column; min-width: 0; overflow-wrap: anywhere; }
    .muted { color: var(--app-text-muted); font-size: .875rem; }
    mat-icon { color: var(--mat-sys-primary); }
    .entry > mat-icon, .entry > button { margin-top: 4px; }
    .shared { display: flex; align-items: center; gap: 4px; }
    .shared mat-icon { width: 18px; height: 18px; font-size: 18px; }
    .review { margin-top: 6px; padding: 6px 10px; border-radius: 8px; background: color-mix(in srgb, var(--mat-sys-tertiary) 10%, transparent); }
    .review p { display: flex; align-items: center; gap: 6px; margin: 0; }
    .review mat-icon { width: 18px; height: 18px; font-size: 18px; color: var(--mat-sys-tertiary); }
    .review ul { margin: 4px 0; padding-left: 24px; font-size: .875rem; }
    .rename { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 2px 0 6px; }
    .rename mat-form-field { flex: 1 1 220px; min-width: 0; }
    .rename-actions { display: flex; gap: 4px; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvVersionsComponent implements OnInit, OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: number;

  private readonly service = inject(CvVersionService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialog = inject(MatDialog);
  private readonly i18n = inject(TranslateService);
  private readonly shares = inject(CvShareService);

  readonly downloads: { layout: 'NAMED' | 'ANONYMOUS'; format: 'PDF' | 'DOCX' }[] = [
    { layout: 'NAMED', format: 'PDF' }, { layout: 'ANONYMOUS', format: 'PDF' }, { layout: 'NAMED', format: 'DOCX' }, { layout: 'ANONYMOUS', format: 'DOCX' }
  ];
  versions: CvVersion[] = [];
  /** The version whose label is being edited, and the label typed. */
  renaming: number | null = null;
  labelDraft = '';
  isRenaming = false;
  /** Who each version was shared with by link, and how often those links were opened and downloaded. */
  shared: Record<number, { recipients: string; opens: number; downloads: number }> = {};
  private listSub?: Subscription;
  private sharedSub?: Subscription;
  private initialized = false;

  ngOnInit(): void {
    this.initialized = true;
    this.load();
    this.service.changed.pipe(filter(projectId => projectId === this.projectId), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load());
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (this.initialized && changes['projectId'] && !changes['projectId'].firstChange) {
      this.renaming = null;
      this.load();
    }
  }

  ngOnDestroy(): void {
    this.listSub?.unsubscribe();
    this.sharedSub?.unsubscribe();
  }

  private load(): void {
    this.listSub?.unsubscribe();
    this.sharedSub?.unsubscribe();
    this.versions = [];
    this.shared = {};
    this.listSub = this.service.list(this.projectId).subscribe({
      next: versions => {
        this.versions = versions;
        this.changes.markForCheck();
        if (versions.length) {
          this.loadShared();
        }
      },
      error: () => this.versions = []
    });
  }

  /** The links sharing the versions, read in the background: without them, the versions are listed as they are. */
  private loadShared(): void {
    this.sharedSub?.unsubscribe();
    this.sharedSub = this.shares.list(true).subscribe({
      next: links => {
        const ids = new Set(this.versions.map(version => version.id));
        const shared: typeof this.shared = {};
        for (const link of links) {
          if (!link.versionId || !ids.has(link.versionId)) {
            continue;
          }
          const entry = shared[link.versionId] ??= { recipients: '', opens: 0, downloads: 0 };
          const recipients = entry.recipients ? entry.recipients.split(', ') : [];
          entry.recipients = recipients.includes(link.recipient) ? entry.recipients : [...recipients, link.recipient].join(', ');
          entry.opens += link.openCount;
          entry.downloads += link.downloadCount;
        }
        this.shared = shared;
        this.changes.markForCheck();
      },
      error: () => this.shared = {}
    });
  }

  download(version: CvVersion, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX'): void {
    this.service.dossier(this.projectId, version.id, layout, format).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: file => saveBlob(file, `cv-version-${version.createdAt.slice(0, 10)}${layout === 'ANONYMOUS' ? '-anonymous' : ''}.${format === 'DOCX' ? 'docx' : 'pdf'}`),
      error: () => this.notifications.error('profile.dossier.error')
    });
  }

  readonly busyVersionIds = new Set<number>();

  /** The version's wording opened in the review again, against the profile as it is now, to edit and keep anew. */
  restore(version: CvVersion): void {
    if (this.busyVersionIds.has(version.id)) {
      return;
    }
    this.busyVersionIds.add(version.id);
    this.service.review(this.projectId, version.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: rewrite => {
        this.busyVersionIds.delete(version.id);
        const data: CvReviewData = { tailored: { rewrite, language: version.language }, projectId: this.projectId, versionLabel: version.label ?? '' };
        this.dialog.open(AiCvRewriteDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
      },
      error: () => {
        this.busyVersionIds.delete(version.id);
        this.notifications.error('cvVersions.loadError');
      }
    });
  }

  /** The version's label turned into a field to rename it, filled with its label now. */
  startRename(version: CvVersion): void {
    this.renaming = version.id;
    this.labelDraft = version.label ?? '';
    this.changes.markForCheck();
  }

  cancelRename(): void {
    this.renaming = null;
    this.changes.markForCheck();
  }

  /** Saves the label typed; an empty one names the version by its date. Its wording and review flag stay as they are. */
  saveLabel(version: CvVersion): void {
    if (this.isRenaming) {
      return;
    }
    this.isRenaming = true;
    const label = this.labelDraft.trim() || null;
    const request = version.version !== undefined
      ? this.service.rename(this.projectId, version.id, label, version.version)
      : this.service.rename(this.projectId, version.id, label);
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: renamed => {
        this.versions = this.versions.map(kept => kept.id === renamed.id
          ? { ...kept, label: renamed.label, ...(renamed.version !== undefined ? { version: renamed.version } : {}) }
          : kept);
        this.renaming = null;
        this.isRenaming = false;
        this.notifications.success('cvVersions.renamed');
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.isRenaming = false;
        if (error.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => {
              this.renaming = null;
              this.load();
            });
        } else {
          this.notifications.error('cvVersions.renameError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** The facts of an item that changed, as words: "dates, stack". */
  fields(fields: string[]): string {
    return fields.map(field => this.i18n.instant('cvProfiles.fields.' + field)).join(', ');
  }

  /** The version's wording looked over: in step with the profile's facts again. */
  markReviewed(version: CvVersion): void {
    if (this.busyVersionIds.has(version.id)) {
      return;
    }
    this.busyVersionIds.add(version.id);
    const review$ = version.version !== undefined
      ? this.service.reviewed(this.projectId, version.id, version.version)
      : this.service.reviewed(this.projectId, version.id);
    review$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyVersionIds.delete(version.id);
        this.load();
      },
      error: (error: { status?: number }) => {
        this.busyVersionIds.delete(version.id);
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('cvVersions.reviewError');
      }
    });
  }

  /** The version side by side with the one kept just before it, or after it when it is the first. */
  compare(version: CvVersion): void {
    const index = this.versions.indexOf(version);
    const other = this.versions[index + 1] ?? this.versions[index - 1];
    if (!other) {
      return;
    }
    const data: CvVersionCompareData = { projectId: this.projectId, versions: this.versions, left: other.id, right: version.id };
    this.dialog.open(CvVersionCompareDialogComponent, { data, width: '960px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  /** Shares the version through a link of its own, so an ESN gets that exact CV; or revokes one of its links. */
  share(version: CvVersion): void {
    const data: CvShareData = { name: version.label || version.wording.headline || this.i18n.instant('cvVersions.untitled'), cv: { versionId: version.id } };
    this.dialog.open(CvShareDialogComponent, { data, width: '600px', maxWidth: '95vw' }).afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.loadShared());
  }

  remove(version: CvVersion): void {
    if (this.busyVersionIds.has(version.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'cvVersions.removeTitle', messageKey: 'cvVersions.removeMessage', confirmKey: 'common.delete', danger: true })
      .pipe(filter(Boolean), switchMap(() => {
        this.busyVersionIds.add(version.id);
        return this.service.remove(this.projectId, version.id);
      }), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyVersionIds.delete(version.id);
          this.load();
        },
        error: () => {
          this.busyVersionIds.delete(version.id);
          this.notifications.error('cvVersions.error');
        }
      });
  }
}
