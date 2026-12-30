import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, filter, switchMap } from 'rxjs';
import { CvProfile } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { aiErrorKey } from '../../../services/ai/ai.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { CvProfileDialogComponent } from './cv-profile-dialog.component';
import { CvShareData, CvShareDialogComponent } from './cv-share-dialog.component';
import { CvAuditDialogComponent } from './cv-audit-dialog.component';
import { CvHistoryDialogComponent } from './cv-history-dialog.component';
import { dashedWords } from '../../../shared/utils/dashed-words';

/**
 * The CV profiles (see docs/features.md#cv-profiles): named positionings of the profile ("Java / Cloud backend", "Tech
 * Lead"), each downloaded as its own dossier, one the default the dossier download draws.
 */
@Component({
  selector: 'app-profile-cv-profiles',
  imports: [MatButtonModule, MatCardModule, MatDialogModule, MatDividerModule, MatIconModule, MatMenuModule, TranslateModule],
  template: `
    <mat-card class="form-section cv-profiles" aria-labelledby="cv-profiles-title" data-cv-profiles>
      <mat-card-header class="heading">
        <mat-card-title id="cv-profiles-title">{{ 'cvProfiles.title' | translate }}</mat-card-title>
        <button mat-stroked-button type="button" (click)="open()" [disabled]="active.length >= max" data-cv-profile-add>
          <mat-icon>add</mat-icon>{{ 'cvProfiles.add' | translate }}
        </button>
      </mat-card-header>
      <mat-card-content>
        <p class="muted">{{ 'cvProfiles.intro' | translate }}</p>
      @for (profile of active; track profile.id; let index = $index, last = $last) {
        <div class="entry" [class.twin]="isTwinOfPrevious(profile)" [attr.data-cv-profile]="profile.id">
          <mat-icon class="kind" aria-hidden="true">{{ profile.isDefault ? 'star' : 'badge' }}</mat-icon>
          <div class="text">
            <h3>{{ profile.name }}</h3>
            <span class="muted">{{ (profile.isDefault ? 'cvProfiles.default' : 'cvProfiles.other') | translate:{ language: profile.language } }}</span>
            @if (twinOf(profile); as twin) {
              <span class="muted" [attr.data-cv-profile-twin]="profile.id"> · {{ 'cvProfiles.twin' | translate:{ name: twin.name } }}</span>
            }
            @if (profile.changes?.length) {
              <div class="review" role="status" [attr.data-cv-profile-review]="profile.id">
                <p><mat-icon aria-hidden="true">update</mat-icon><strong>{{ 'cvProfiles.toReview' | translate }}</strong></p>
                <ul>
                  @for (change of profile.changes; track $index) {
                    <li>{{ 'cvProfiles.changes.' + change.kind | translate:{ label: change.label ?? '', fields: fields(change.fields) } }}</li>
                  }
                </ul>
                <button mat-button type="button" (click)="open(profile)">{{ 'common.edit' | translate }}</button>
                <button mat-button type="button" (click)="markReviewed(profile)" [disabled]="busyProfileIds.has(profile.id)" [attr.data-cv-profile-reviewed]="profile.id">
                  {{ 'cvProfiles.markReviewed' | translate }}
                </button>
              </div>
            }
          </div>
          @if (active.length > 1) {
            <button mat-icon-button type="button" (click)="moveProfile(index, -1)" [disabled]="index === 0 || reordering"
              [attr.aria-label]="'cvProfiles.up' | translate:{ name: profile.name }" [attr.data-cv-profile-up]="profile.id">
              <mat-icon>arrow_upward</mat-icon>
            </button>
            <button mat-icon-button type="button" (click)="moveProfile(index, 1)" [disabled]="last || reordering"
              [attr.aria-label]="'cvProfiles.down' | translate:{ name: profile.name }" [attr.data-cv-profile-down]="profile.id">
              <mat-icon>arrow_downward</mat-icon>
            </button>
          }
          <button mat-icon-button type="button" [matMenuTriggerFor]="menu" [attr.aria-label]="'cvProfiles.actions' | translate:{ name: profile.name }"
            [attr.data-cv-profile-menu]="profile.id">
            <mat-icon>more_vert</mat-icon>
          </button>
          <mat-menu #menu="matMenu">
            @for (choice of downloads; track choice.layout + choice.format) {
              <button mat-menu-item type="button" (click)="download(profile, choice.layout, choice.format)"
                [attr.data-cv-profile-download]="choice.layout + '-' + choice.format">
                <mat-icon>{{ choice.format === 'DOCX' ? 'description' : 'picture_as_pdf' }}</mat-icon>
                <span>{{ 'cvProfiles.download.' + choice.layout + '_' + choice.format | translate }}</span>
              </button>
            }
            <button mat-menu-item type="button" (click)="download(profile, 'NAMED', 'PDF', other(profile))"
              data-cv-profile-download-other-lang>
              <mat-icon>language</mat-icon>
              <span>{{ 'cvProfiles.downloadOtherLanguage' | translate:{ language: other(profile) } }}</span>
            </button>
            <mat-divider></mat-divider>
            <button mat-menu-item type="button" (click)="check(profile)" data-cv-profile-audit>
              <mat-icon>fact_check</mat-icon><span>{{ 'cvAudit.open' | translate }}</span>
            </button>
            <button mat-menu-item type="button" (click)="share(profile)" data-cv-profile-share>
              <mat-icon>link</mat-icon><span>{{ 'cvShares.open' | translate }}</span>
            </button>
            <button mat-menu-item type="button" (click)="translate(profile)" [disabled]="translating" data-cv-profile-translate>
              <mat-icon>translate</mat-icon>
              <span>{{ (twinOf(profile) ? 'cvProfiles.retranslate' : 'cvProfiles.translate') | translate:{ language: other(profile) } }}</span>
            </button>
            <button mat-menu-item type="button" (click)="open(profile)" data-cv-profile-edit><mat-icon>edit</mat-icon><span>{{ 'common.edit' | translate }}</span></button>
            <button mat-menu-item type="button" (click)="history(profile)" data-cv-profile-history><mat-icon>history</mat-icon><span>{{ 'cvHistory.open' | translate }}</span></button>
            <button mat-menu-item type="button" (click)="duplicate(profile)" [disabled]="active.length >= max || busyProfileIds.has(profile.id)" data-cv-profile-duplicate>
              <mat-icon>content_copy</mat-icon><span>{{ 'cvProfiles.duplicate' | translate }}</span>
            </button>
            <button mat-menu-item type="button" (click)="archive(profile, true)" [disabled]="busyProfileIds.has(profile.id)" data-cv-profile-archive>
              <mat-icon>archive</mat-icon><span>{{ 'cvProfiles.archive' | translate }}</span>
            </button>
            @if (!profile.isDefault) {
              <button mat-menu-item type="button" (click)="makeDefault(profile)" [disabled]="busyProfileIds.has(profile.id)" data-cv-profile-default>
                <mat-icon>star</mat-icon><span>{{ 'cvProfiles.makeDefault' | translate }}</span>
              </button>
            }
            <button mat-menu-item type="button" (click)="remove(profile)" [disabled]="busyProfileIds.has(profile.id)" data-cv-profile-delete><mat-icon>delete</mat-icon><span>{{ 'common.delete' | translate }}</span></button>
          </mat-menu>
        </div>
      } @empty {
        <p class="muted" data-no-cv-profile>{{ 'cvProfiles.none' | translate }}</p>
      }
      @if (archived.length) {
        <button mat-button type="button" (click)="showArchived = !showArchived" [attr.aria-expanded]="showArchived" data-cv-profiles-archived-toggle>
          <mat-icon>{{ showArchived ? 'expand_less' : 'expand_more' }}</mat-icon>{{ 'cvProfiles.archived' | translate:{ count: archived.length } }}
        </button>
        @if (showArchived) {
          @for (profile of archived; track profile.id) {
            <div class="entry archived" [attr.data-cv-profile-archived]="profile.id">
              <mat-icon class="kind" aria-hidden="true">inventory_2</mat-icon>
              <div class="text">
                <h3>{{ profile.name }}</h3>
                <span class="muted">{{ 'cvProfiles.other' | translate:{ language: profile.language } }}</span>
              </div>
              <button mat-button type="button" (click)="archive(profile, false)" [disabled]="active.length >= max || busyProfileIds.has(profile.id)"
                [attr.data-cv-profile-restore]="profile.id">{{ 'cvProfiles.restore' | translate }}</button>
              <button mat-icon-button type="button" [matMenuTriggerFor]="archivedMenu"
                [attr.aria-label]="'cvProfiles.actions' | translate:{ name: profile.name }"
                [attr.data-cv-profile-archived-menu]="profile.id">
                <mat-icon>more_vert</mat-icon>
              </button>
              <mat-menu #archivedMenu="matMenu">
                <button mat-menu-item type="button" (click)="download(profile, 'NAMED', 'PDF')">
                  <mat-icon>picture_as_pdf</mat-icon><span>{{ 'cvProfiles.download.NAMED_PDF' | translate }}</span>
                </button>
                <button mat-menu-item type="button" (click)="history(profile)">
                  <mat-icon>history</mat-icon><span>{{ 'cvHistory.open' | translate }}</span>
                </button>
                <button mat-menu-item type="button" (click)="duplicate(profile)" [disabled]="active.length >= max || busyProfileIds.has(profile.id)">
                  <mat-icon>content_copy</mat-icon><span>{{ 'cvProfiles.duplicate' | translate }}</span>
                </button>
                <button mat-menu-item type="button" (click)="remove(profile)" [disabled]="busyProfileIds.has(profile.id)">
                  <mat-icon>delete</mat-icon><span>{{ 'common.delete' | translate }}</span>
                </button>
              </mat-menu>
            </div>
          }
        }
      }
      </mat-card-content>
    </mat-card>
  `,
  styles: [`
    .heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
    .muted { color: var(--app-text-muted); }
    .entry { display: flex; align-items: center; gap: 12px; padding: 8px 0; border-top: 1px solid var(--app-border); }
    .entry .text { flex: 1; min-width: 0; }
    .entry h3 { margin: 0; font-size: 1rem; overflow-wrap: anywhere; }
    .kind { color: var(--mat-sys-primary); }
    .entry.twin { border-top-style: dashed; padding-left: 24px; }
    .entry.archived .kind { color: var(--app-text-muted); }
    .review { margin-top: 6px; padding: 6px 10px; border-radius: 8px; background: color-mix(in srgb, var(--mat-sys-tertiary) 10%, transparent); }
    .review p { display: flex; align-items: center; gap: 6px; margin: 0; }
    .review mat-icon { width: 18px; height: 18px; font-size: 18px; color: var(--mat-sys-tertiary); }
    .review ul { margin: 4px 0; padding-left: 24px; font-size: .875rem; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileCvProfilesComponent implements OnInit {
  private readonly service = inject(CvProfileService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly i18n = inject(TranslateService);

  readonly max = 20;
  readonly downloads: { layout: 'NAMED' | 'ANONYMOUS'; format: 'PDF' | 'DOCX' }[] = [
    { layout: 'NAMED', format: 'PDF' }, { layout: 'ANONYMOUS', format: 'PDF' }, { layout: 'NAMED', format: 'DOCX' }, { layout: 'ANONYMOUS', format: 'DOCX' }
  ];
  profiles: CvProfile[] = [];
  translating = false;
  reordering = false;
  showArchived = false;

  /** The profiles in use, each twin right after its profile. */
  get active(): CvProfile[] {
    return this.ordered.filter(profile => !profile.archived);
  }

  get archived(): CvProfile[] {
    return this.profiles.filter(profile => profile.archived);
  }

  /** Checks the profile's dossier before it goes out. */
  check(profile: CvProfile): void {
    this.dialog.open(CvAuditDialogComponent, { data: { profile }, width: '600px', maxWidth: '95vw' });
  }

  /** The profile's history, to compare a revision with it now and restore one. */
  history(profile: CvProfile): void {
    this.dialog.open(CvHistoryDialogComponent, { data: { profile }, width: '760px', maxWidth: '95vw' }).afterClosed()
      .pipe(filter(restored => restored === true)).subscribe(() => this.load());
  }

  /** Shares the profile through a link of its own, or revokes one of its links. */
  share(profile: CvProfile): void {
    const data: CvShareData = { name: profile.name, cv: { profileId: profile.id } };
    this.dialog.open(CvShareDialogComponent, { data, width: '600px', maxWidth: '95vw' });
  }

  readonly busyProfileIds = new Set<number>();

  duplicate(profile: CvProfile): void {
    if (this.busyProfileIds.has(profile.id)) {
      return;
    }
    this.busyProfileIds.add(profile.id);
    this.changes.markForCheck();
    this.service.duplicate(profile.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyProfileIds.delete(profile.id);
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.busyProfileIds.delete(profile.id);
        this.notifications.error(error.status === 409 ? 'cvProfiles.limit' : 'cvProfiles.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** Archives the profile (kept, out of the default and of the limit) or brings it back. */
  archive(profile: CvProfile, archived: boolean): void {
    if (this.busyProfileIds.has(profile.id)) {
      return;
    }
    this.busyProfileIds.add(profile.id);
    this.changes.markForCheck();
    const req$ = profile.version !== undefined
      ? this.service.archive(profile.id, archived, profile.version)
      : this.service.archive(profile.id, archived);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyProfileIds.delete(profile.id);
        this.load();
      },
      // Brought back while as many profiles are kept as the limit allows, or stale @Version conflict.
      error: (error: HttpErrorResponse) => {
        this.busyProfileIds.delete(profile.id);
        if (error.status === 409 && !isCvProfileLimit(error)) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error(!archived && error.status === 409 ? 'cvProfiles.limit' : 'cvProfiles.archiveError');
          this.changes.markForCheck();
        }
      }
    });
  }

  /** The profiles in their order, each twin right after the profile it was written from. */
  get ordered(): CvProfile[] {
    const placed: CvProfile[] = [];
    for (const profile of this.profiles) {
      if (!placed.includes(profile)) {
        placed.push(profile);
        const twin = this.twinOf(profile);
        if (twin && !placed.includes(twin)) {
          placed.push(twin);
        }
      }
    }
    return placed;
  }

  twinOf(profile: CvProfile): CvProfile | undefined {
    return profile.twinId ? this.profiles.find(candidate => candidate.id === profile.twinId) : undefined;
  }

  /** Whether the profile is listed right after its twin in the active list. */
  isTwinOfPrevious(profile: CvProfile): boolean {
    const active = this.active;
    const index = active.indexOf(profile);
    return index > 0 && active[index - 1].id === profile.twinId;
  }

  /** The facts of an item that changed, as words: "dates, stack". */
  fields(fields: string[]): string {
    return fields.map(field => this.i18n.instant('cvProfiles.fields.' + field)).join(', ');
  }

  /** The profile's wording reviewed: in step with the facts again. */
  markReviewed(profile: CvProfile): void {
    if (this.busyProfileIds.has(profile.id)) {
      return;
    }
    this.busyProfileIds.add(profile.id);
    this.changes.markForCheck();
    const review$ = profile.version !== undefined
      ? this.service.reviewed(profile.id, profile.version)
      : this.service.reviewed(profile.id);
    review$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyProfileIds.delete(profile.id);
        this.load();
      },
      error: (error: { status?: number }) => {
        this.busyProfileIds.delete(profile.id);
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('cvProfiles.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** The language a profile's twin is written in. */
  other(profile: CvProfile): 'FR' | 'EN' {
    return profile.language === 'EN' ? 'FR' : 'EN';
  }

  /** Moves an active CV profile up or down in the list and persists the new order. */
  moveProfile(index: number, delta: -1 | 1): void {
    const list = [...this.active];
    const target = index + delta;
    if (target < 0 || target >= list.length || this.reordering) {
      return;
    }
    [list[index], list[target]] = [list[target], list[index]];
    const ids = [...list.map(p => p.id), ...this.archived.map(p => p.id)];
    this.reordering = true;
    this.service.reorder(ids).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.reordering = false;
        this.profiles = updated;
        this.service.changed.next();
        this.changes.markForCheck();
      },
      error: () => {
        this.reordering = false;
        this.notifications.error('cvProfiles.saveError');
        this.changes.markForCheck();
      }
    });
  }

  /** Writes or rewrites the profile's twin in the other language with AI. */
  translate(profile: CvProfile): void {
    if (this.translating) {
      return;
    }
    this.translating = true;
    this.changes.markForCheck();
    this.service.translate(profile.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: twin => {
        this.translating = false;
        this.notifications.success('cvProfiles.translated', undefined, { name: twin.name });
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.translating = false;
        // Its translation would be one profile too many, said before the AI is asked; else the AI's own reason.
        this.notifications.error(isCvProfileLimit(error) ? 'cvProfiles.limit' : aiErrorKey(error));
        this.changes.markForCheck();
      }
    });
  }

  ngOnInit(): void {
    this.load();
    this.service.changed.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load(true));
  }

  private loadSub?: Subscription;

  private load(silent = false): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: profiles => {
        this.profiles = profiles;
        this.changes.markForCheck();
      },
      error: () => {
        if (!silent) {
          this.notifications.error('cvProfiles.loadError');
        }
      }
    });
  }

  open(profile?: CvProfile): void {
    this.dialog.open(CvProfileDialogComponent, { data: { profile }, width: '680px', maxWidth: '95vw' }).afterClosed()
      .pipe(filter(saved => saved === true)).subscribe(() => this.load());
  }

  download(profile: CvProfile, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX', language?: 'FR' | 'EN'): void {
    const request$ = language
      ? this.service.dossier(profile.id, layout, format, language)
      : this.service.dossier(profile.id, layout, format);
    request$.subscribe({
      next: file => saveBlob(file, `${fileWord(profile.name)}${language ? '-' + language.toLowerCase() : ''}${layout === 'ANONYMOUS' ? '-anonymous' : ''}.${format === 'DOCX' ? 'docx' : 'pdf'}`),
      error: () => this.notifications.error('profile.dossier.error')
    });
  }

  makeDefault(profile: CvProfile): void {
    if (this.busyProfileIds.has(profile.id)) {
      return;
    }
    this.busyProfileIds.add(profile.id);
    const req$ = profile.version !== undefined
      ? this.service.makeDefault(profile.id, profile.version)
      : this.service.makeDefault(profile.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyProfileIds.delete(profile.id);
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.busyProfileIds.delete(profile.id);
        if (error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('cvProfiles.saveError');
          this.changes.markForCheck();
        }
      }
    });
  }

  remove(profile: CvProfile): void {
    if (this.busyProfileIds.has(profile.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'cvProfiles.removeTitle', messageKey: 'cvProfiles.removeMessage', messageParams: { name: profile.name },
      confirmKey: 'common.delete', danger: true })
      .pipe(filter(Boolean), switchMap(() => {
        this.busyProfileIds.add(profile.id);
        return this.service.remove(profile.id);
      }), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyProfileIds.delete(profile.id);
          this.load();
        },
        // An email went out with it: kept for what it was sent with, to archive instead.
        error: (error: HttpErrorResponse) => {
          this.busyProfileIds.delete(profile.id);
          this.notifications.error(error.status === 409 ? 'cvProfiles.sentKept' : 'cvProfiles.saveError', 8000);
        }
      });
  }
}

/** The profile's name as a file name word: "backend-kafka"; "cv" without one. */
function fileWord(name: string): string {
  return 'cv-' + (dashedWords(name) || 'profile');
}

/** The answer of a request refused because the workspace keeps as many CV profiles as it may. */
function isCvProfileLimit(error: HttpErrorResponse): boolean {
  return error.status === 409 && String(error.error?.message ?? '').startsWith('You already keep');
}
