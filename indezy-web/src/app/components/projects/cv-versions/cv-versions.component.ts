import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnInit, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule } from '@ngx-translate/core';
import { filter, switchMap } from 'rxjs';
import { CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';

/**
 * The CV versions kept with an opportunity (see docs/features.md#cv-profiles): the dossier tailored to it as it was
 * worded, dated, to download again or delete; shown once there is one.
 */
@Component({
  selector: 'app-cv-versions',
  imports: [DatePipe, MatButtonModule, MatDividerModule, MatIconModule, MatMenuModule, TranslateModule],
  template: `
    @if (versions.length) {
      <section class="versions" aria-labelledby="cv-versions-title" data-cv-versions>
        <h2 id="cv-versions-title">{{ 'cvVersions.title' | translate }}</h2>
        @for (version of versions; track version.id) {
          <div class="entry" [attr.data-cv-version]="version.id">
            <mat-icon aria-hidden="true">history_edu</mat-icon>
            <div class="text">
              <strong>{{ version.label || (version.wording.headline ?? ('cvVersions.untitled' | translate)) }}</strong>
              <span class="muted">{{ version.createdAt | date:'medium' }} · {{ version.language }}</span>
            </div>
            <button mat-icon-button type="button" [matMenuTriggerFor]="menu" [attr.aria-label]="'cvVersions.actions' | translate:{ date: (version.createdAt | date:'medium') }"
              [attr.data-cv-version-menu]="version.id">
              <mat-icon>more_vert</mat-icon>
            </button>
            <mat-menu #menu="matMenu">
              @for (choice of downloads; track choice.layout + choice.format) {
                <button mat-menu-item type="button" (click)="download(version, choice.layout, choice.format)"
                  [attr.data-cv-version-download]="choice.layout + '-' + choice.format">
                  <mat-icon>{{ choice.format === 'DOCX' ? 'description' : 'picture_as_pdf' }}</mat-icon>
                  <span>{{ 'cvProfiles.download.' + choice.layout + '_' + choice.format | translate }}</span>
                </button>
              }
              <mat-divider></mat-divider>
              <button mat-menu-item type="button" (click)="remove(version)" data-cv-version-delete><mat-icon>delete</mat-icon><span>{{ 'common.delete' | translate }}</span></button>
            </mat-menu>
          </div>
        }
      </section>
    }
  `,
  styles: [`
    .versions { margin: 16px 0; }
    h2 { margin: 0 0 4px; font-size: 1.05rem; }
    .entry { display: flex; align-items: center; gap: 10px; padding: 6px 0; border-top: 1px solid var(--mat-sys-outline-variant); }
    .text { flex: 1; display: flex; flex-direction: column; min-width: 0; }
    .muted { color: var(--mat-sys-on-surface-variant); font-size: .875rem; }
    mat-icon { color: var(--mat-sys-primary); }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvVersionsComponent implements OnInit {
  @Input({ required: true }) projectId!: number;

  private readonly service = inject(CvVersionService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly downloads: { layout: 'NAMED' | 'ANONYMOUS'; format: 'PDF' | 'DOCX' }[] = [
    { layout: 'NAMED', format: 'PDF' }, { layout: 'ANONYMOUS', format: 'PDF' }, { layout: 'NAMED', format: 'DOCX' }, { layout: 'ANONYMOUS', format: 'DOCX' }
  ];
  versions: CvVersion[] = [];

  ngOnInit(): void {
    this.load();
    this.service.changed.pipe(filter(projectId => projectId === this.projectId), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load());
  }

  private load(): void {
    this.service.list(this.projectId).subscribe({
      next: versions => {
        this.versions = versions;
        this.changes.markForCheck();
      },
      error: () => this.versions = []
    });
  }

  download(version: CvVersion, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX'): void {
    this.service.dossier(this.projectId, version.id, layout, format).subscribe({
      next: file => saveBlob(file, `cv-version-${version.createdAt.slice(0, 10)}${layout === 'ANONYMOUS' ? '-anonymous' : ''}.${format === 'DOCX' ? 'docx' : 'pdf'}`),
      error: () => this.notifications.error('profile.dossier.error')
    });
  }

  remove(version: CvVersion): void {
    this.confirm.confirm({ titleKey: 'cvVersions.removeTitle', messageKey: 'cvVersions.removeMessage', confirmKey: 'common.delete', danger: true })
      .pipe(filter(Boolean), switchMap(() => this.service.remove(this.projectId, version.id))).subscribe({
        next: () => this.load(),
        error: () => this.notifications.error('cvVersions.error')
      });
  }
}
