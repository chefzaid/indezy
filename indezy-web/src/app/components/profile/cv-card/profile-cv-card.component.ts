import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription, filter } from 'rxjs';
import { DocumentLanguage, ProfileCv } from '../../../models';
import { AiService, keptCvErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { KeptCvReviewData, KeptCvReviewDialogComponent } from '../../../shared/components/kept-cv-review-dialog/kept-cv-review-dialog.component';

/**
 * The CV kept in the profile (see docs/features.md#profile-import): download it, replace it or remove it; a Word CV can be
 * translated by AI into English or French in its own layout (see docs/features.md#ai-features).
 */
@Component({
  selector: 'app-profile-cv-card',
  imports: [DatePipe, MatButtonModule, MatCardModule, MatIconModule, MatMenuModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="form-section cv" aria-labelledby="profile-cv-title" data-profile-cv>
      <mat-card-header>
        <mat-card-title id="profile-cv-title">{{ 'profileCv.title' | translate }}</mat-card-title>
      </mat-card-header>
      <mat-card-content>
        <input #file type="file" accept=".pdf,.docx,.doc,.odt" hidden (change)="keep($event)" data-profile-cv-file
          [attr.aria-label]="'profileCv.keep' | translate">
        @if (cv) {
          <p class="kept" data-profile-cv-kept>
            <mat-icon aria-hidden="true">description</mat-icon>
            <span>{{ cv.fileName }} · {{ 'profileCv.keptOn' | translate:{ date: (cv.keptAt | date:'mediumDate') } }}</span>
          </p>
          <div class="actions">
            <button mat-stroked-button type="button" [disabled]="busy" (click)="download()" data-profile-cv-download>
              <mat-icon>download</mat-icon>{{ 'profileCv.download' | translate }}
            </button>
            @if (word) {
              <button mat-stroked-button type="button" [matMenuTriggerFor]="translateMenu" [disabled]="busy" data-profile-cv-translate>
                <mat-icon>translate</mat-icon>{{ 'ai.keptCv.translate' | translate }}
              </button>
              <mat-menu #translateMenu="matMenu">
                @for (language of languages; track language) {
                  <button mat-menu-item type="button" [disabled]="busy" (click)="translateInto(language)" [attr.data-profile-cv-translate-into]="language">
                    {{ 'ai.keptCv.into.' + language | translate }}
                  </button>
                }
              </mat-menu>
            }
            <button mat-button type="button" (click)="file.click()" [disabled]="busy" data-profile-cv-replace>
              <mat-icon>upload_file</mat-icon>{{ 'profileCv.replace' | translate }}
            </button>
            <button mat-button type="button" (click)="remove()" [disabled]="busy" data-profile-cv-remove>
              <mat-icon>delete</mat-icon>{{ 'common.delete' | translate }}
            </button>
          </div>
        } @else {
          <p class="hint">{{ 'profileCv.none' | translate }}</p>
          <button mat-stroked-button type="button" (click)="file.click()" [disabled]="busy" data-profile-cv-add>
            <mat-icon>upload_file</mat-icon>{{ 'profileCv.keep' | translate }}
          </button>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: [`
    .hint { color: var(--app-text-muted); font-size: 0.9rem; margin: 0 0 8px; }
    .kept { display: flex; align-items: center; gap: 8px; margin: 0 0 8px; overflow-wrap: anywhere; }
    .kept mat-icon { flex: none; color: var(--app-link); }
    .actions { display: flex; flex-wrap: wrap; gap: 8px; }
  `]
})
export class ProfileCvCardComponent implements OnInit {
  private readonly cvs = inject(ProfileCvService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly ai = inject(AiService);
  private readonly dialog = inject(MatDialog);

  cv: ProfileCv | null = null;
  busy = false;
  readonly languages: DocumentLanguage[] = ['EN', 'FR'];
  private reloadSub?: Subscription;

  /** Whether the kept CV is a Word document, which the AI can translate in its own layout. */
  get word(): boolean {
    return !!this.cv && /\.docx$/i.test(this.cv.fileName);
  }

  /** Asks the AI to translate the kept Word CV, then opens it to review before writing the file. */
  translateInto(language: DocumentLanguage): void {
    if (this.busy) {
      return;
    }
    this.busy = true;
    this.changes.markForCheck();
    this.ai.translateKeptCv(language).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: review => {
        this.busy = false;
        this.changes.markForCheck();
        const data: KeptCvReviewData = { review, language };
        this.dialog.open(KeptCvReviewDialogComponent, { data, width: '760px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
      },
      error: (error: HttpErrorResponse) => {
        this.busy = false;
        this.notifications.error(keptCvErrorKey(error));
        this.changes.markForCheck();
      }
    });
  }

  ngOnInit(): void {
    this.reload();
    this.cvs.changed.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.reload());
  }

  reload(): void {
    this.reloadSub?.unsubscribe();
    this.reloadSub = this.cvs.info().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: cv => this.show(cv),
      error: () => this.show(null)
    });
  }

  keep(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.busy) {
      return;
    }
    this.busy = true;
    this.changes.markForCheck();
    const version = this.cv?.version;
    const keep$ = version !== undefined ? this.cvs.keep(file, version) : this.cvs.keep(file);
    keep$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: cv => {
        this.busy = false;
        this.notifications.success('profileCv.kept');
        this.show(cv);
      },
      error: (error: HttpErrorResponse) => {
        this.busy = false;
        if (error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.changes.markForCheck();
          this.reload();
          return;
        }
        this.notifications.error(error.status === 400 ? 'profileCv.refused' : 'profileCv.keepError');
        this.changes.markForCheck();
      }
    });
  }

  download(): void {
    const name = this.cv?.fileName ?? 'cv.pdf';
    this.cvs.download().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, name),
      error: () => this.notifications.error('profileCv.downloadError')
    });
  }

  remove(): void {
    if (this.busy) {
      return;
    }
    this.confirm.confirm({ titleKey: 'profileCv.removeTitle', messageKey: 'profileCv.removeMessage', confirmKey: 'common.delete', danger: true })
      .pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() => {
        if (this.busy) {
          return;
        }
        this.busy = true;
        this.changes.markForCheck();
        const version = this.cv?.version;
        const remove$ = version !== undefined ? this.cvs.remove(version) : this.cvs.remove();
        remove$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.busy = false;
            this.show(null);
          },
          error: (error: unknown) => {
            this.busy = false;
            if (error instanceof HttpErrorResponse && error.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.changes.markForCheck();
              this.reload();
              return;
            }
            this.notifications.error('profileCv.removeError');
            this.changes.markForCheck();
          }
        });
      });
  }

  private show(cv: ProfileCv | null): void {
    this.cv = cv;
    this.changes.markForCheck();
  }
}
