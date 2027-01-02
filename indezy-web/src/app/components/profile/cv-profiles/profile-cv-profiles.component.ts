import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, filter } from 'rxjs';
import { CvProfile } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CvProfileDialogComponent } from './cv-profile-dialog.component';
import { CvShareData, CvShareDialogComponent } from './cv-share-dialog.component';
import { CvAuditDialogComponent } from './cv-audit-dialog.component';
import { CvHistoryDialogComponent } from './cv-history-dialog.component';
import * as cvActions from './cv-profile-actions.helper';

/**
 * The CV profiles (see docs/features.md#cv-profiles): named positionings of the profile ("Java / Cloud backend", "Tech
 * Lead"), each downloaded as its own dossier, one the default the dossier download draws.
 */
@Component({
  selector: 'app-profile-cv-profiles',
  imports: [MatButtonModule, MatCardModule, MatDialogModule, MatDividerModule, MatIconModule, MatMenuModule, TranslateModule],
  templateUrl: './profile-cv-profiles.component.html',
  styleUrls: ['./profile-cv-profiles.component.scss'],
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
  readonly busyProfileIds = new Set<number>();
  profiles: CvProfile[] = [];
  translating = false;
  reordering = false;
  showArchived = false;
  private loadSub?: Subscription;

  private actionsHost(): cvActions.CvProfileActionsHost {
    const self = this;
    const host: cvActions.CvProfileActionsHost = {
      get profiles(): CvProfile[] { return self.profiles; },
      set profiles(v: CvProfile[]) { self.profiles = v; },
      get active(): CvProfile[] { return self.active; },
      get archived(): CvProfile[] { return self.archived; },
      get busyProfileIds(): Set<number> { return self.busyProfileIds; },
      get translating(): boolean { return self.translating; },
      set translating(v: boolean) { self.translating = v; },
      get reordering(): boolean { return self.reordering; },
      set reordering(v: boolean) { self.reordering = v; },
      load: silent => self.load(silent),
      markForCheck: () => self.changes.markForCheck()
    };
    return host;
  }

  /** The profiles in use, each twin right after its profile. */
  get active(): CvProfile[] {
    return this.ordered.filter(profile => !profile.archived);
  }

  get archived(): CvProfile[] {
    return this.profiles.filter(profile => profile.archived);
  }

  /** The profiles in their order, each twin right after the profile it was written from. */
  get ordered(): CvProfile[] {
    return cvActions.orderCvProfiles(this.profiles);
  }

  /** Checks the profile's dossier before it goes out. */
  check(profile: CvProfile): void {
    this.dialog.open(CvAuditDialogComponent, { data: { profile }, width: '600px', maxWidth: '95vw' });
  }

  /** The profile's history, to compare a revision with it now and restore one. */
  history(profile: CvProfile): void {
    this.dialog.open(CvHistoryDialogComponent, { data: { profile }, width: '760px', maxWidth: '95vw' }).afterClosed()
      .pipe(filter(restored => restored === true), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load());
  }

  /** Shares the profile through a link of its own, or revokes one of its links. */
  share(profile: CvProfile): void {
    const data: CvShareData = { name: profile.name, cv: { profileId: profile.id } };
    this.dialog.open(CvShareDialogComponent, { data, width: '600px', maxWidth: '95vw' });
  }

  duplicate(profile: CvProfile): void {
    cvActions.runDuplicateCvProfile(this.actionsHost(), this.service, this.notifications, this.destroyRef, profile);
  }

  /** Archives the profile (kept, out of the default and of the limit) or brings it back. */
  archive(profile: CvProfile, archived: boolean): void {
    cvActions.runArchiveCvProfile(this.actionsHost(), this.service, this.notifications, this.destroyRef, profile, archived);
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
    cvActions.runMarkCvProfileReviewed(this.actionsHost(), this.service, this.notifications, this.destroyRef, profile);
  }

  /** The language a profile's twin is written in. */
  other(profile: CvProfile): 'FR' | 'EN' {
    return profile.language === 'EN' ? 'FR' : 'EN';
  }

  /** Moves an active CV profile up or down in the list and persists the new order. */
  moveProfile(index: number, delta: -1 | 1): void {
    cvActions.runMoveCvProfile(this.actionsHost(), this.service, this.notifications, this.destroyRef, index, delta);
  }

  /** Writes or rewrites the profile's twin in the other language with AI. */
  translate(profile: CvProfile): void {
    cvActions.runTranslateCvProfile(this.actionsHost(), this.service, this.notifications, this.destroyRef, profile);
  }

  ngOnInit(): void {
    this.load();
    this.service.changed.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load(true));
  }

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
      .pipe(filter(saved => saved === true), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load());
  }

  download(profile: CvProfile, layout: 'NAMED' | 'ANONYMOUS', format: 'PDF' | 'DOCX', language?: 'FR' | 'EN'): void {
    cvActions.downloadCvProfileDossier(this.service, this.notifications, profile, layout, format, language, this.destroyRef);
  }

  makeDefault(profile: CvProfile): void {
    cvActions.runMakeCvProfileDefault(this.actionsHost(), this.service, this.notifications, this.destroyRef, profile);
  }

  remove(profile: CvProfile): void {
    cvActions.runRemoveCvProfile(this.actionsHost(), this.confirm, this.service, this.notifications, this.destroyRef, profile);
  }
}
