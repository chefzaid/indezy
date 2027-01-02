import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subscription, catchError, first, forkJoin, of, tap, throwError } from 'rxjs';
import { AiProfileImport, Education, Experience, SkillLevel, Training, UserProfile } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { CareerService } from '../../../services/career/career.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { SkillNamesService } from '../../../services/skill/skill-names.service';
import { SkillNames } from '../../../shared/utils/skill-names';
import { TestimonialService } from '../../../services/testimonial/testimonial.service';
import { TrainingService } from '../../../services/training/training.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { countKey } from '../../../shared/utils/count-key';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import {
  CV_IMPORT_SKILLS_MAX,
  CvImportCertification,
  CvImportData,
  CvImportPosition,
  CvImportRecommendation,
  CvImportRow,
  CvImportSchool,
  CvImportSkillBackfill,
  CvImportSkillChoice,
  buildCvImportDiff,
  buildCvImportPatch
} from './cv-import-diff';

export { CV_IMPORT_SKILLS_MAX } from './cv-import-diff';
export type {
  CvImportCertification,
  CvImportData,
  CvImportPosition,
  CvImportRecommendation,
  CvImportRow,
  CvImportSchool,
  CvImportSkillBackfill
} from './cv-import-diff';

/**
 * Fills the profile from a CV with AI (see docs/features.md#ai-features), or from LinkedIn's data archive or profile PDF without AI
 * (docs/features.md#profile-import): the file is read on the server and nothing is kept there; what it says is shown beside what the profile holds, ticked where the profile is empty, and only what is
 * ticked goes into the form, to review and save as usual. Skills and languages the profile lacks are added, never removed.
 * Certifications go to the training record (docs/features.md#training-record) and positions and schools to the profile's
 * past ones (docs/features.md#experience-and-education) when the form is filled, those already there (case aside) marked.
 */
@Component({
  selector: 'app-profile-cv-import-dialog',
  imports: [DatePipe, FormsModule, MatButtonModule, MatCheckboxModule, MatDialogModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './profile-cv-import-dialog.component.html',
  styleUrls: ['./profile-cv-import-dialog.component.scss']
})
export class ProfileCvImportDialogComponent {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly ai = inject(AiService);
  private readonly users = inject(UserManagementService);
  private readonly trainings = inject(TrainingService);
  private readonly career = inject(CareerService);
  private readonly cvs = inject(ProfileCvService);
  private readonly skillNamesService = inject(SkillNamesService);
  private readonly notifications = inject(NotificationService);
  private readonly dialogRef = inject<MatDialogRef<ProfileCvImportDialogComponent, Partial<UserProfile>>>(MatDialogRef);
  private readonly data = inject<CvImportData>(MAT_DIALOG_DATA);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  loading = false;
  reading: AiProfileImport | null = null;
  rows: CvImportRow[] = [];
  readonly maxSkills = CV_IMPORT_SKILLS_MAX;
  /** Skills the profile lacks; past the limit, each is chosen on its own, at most {@link room}. */
  skills: CvImportSkillChoice[] = [];
  /** Skills already on the profile whose missing years or level can be backfilled. */
  skillsBackfill: CvImportSkillBackfill[] = [];
  /** Skills found that the profile already names, under another spelling or alias too, as the profile writes them. */
  skillsHere: string[] = [];
  room = 0;
  languages: string[] = [];
  /** Languages found that the profile does not offer. */
  languagesLeftOut: string[] = [];
  certifications: CvImportCertification[] = [];
  positions: CvImportPosition[] = [];
  recommendations: CvImportRecommendation[] = [];
  /** The CV read, which can be kept in the profile; none for LinkedIn's files. */
  cvFile: File | null = null;
  keepCv = false;
  schools: CvImportSchool[] = [];
  saving = false;
  takeSkills = true;
  takeLanguages = true;

  get skillNames(): string {
    return this.skills.map(skill => skill.name).join(', ');
  }

  toggleAllSkills(checked: boolean): void {
    this.takeSkills = checked;
    this.skills.forEach(skill => skill.chosen = checked);
  }

  syncTakeSkills(): void {
    this.takeSkills = this.skills.some(skill => skill.chosen);
  }

  /** More skills found than the profile has room for. */
  get overLimit(): boolean {
    return this.skills.length > this.room;
  }

  get chosenSkills(): number {
    return this.skills.filter(skill => skill.chosen).length;
  }

  /** The skills to add: those chosen (or all when takeSkills is ticked and none unchecked). */
  get skillsTaken(): { name: string; years: number; level?: SkillLevel | null }[] {
    if (this.overLimit) {
      return this.skills.filter(skill => skill.chosen);
    }
    return this.takeSkills ? this.skills.filter(skill => skill.chosen) : [];
  }

  get newRecommendations(): number {
    return this.recommendations.filter(rec => !rec.here).length;
  }

  get anyChosen(): boolean {
    return this.rows.some(row => row.chosen) || this.skillsTaken.length > 0 ||
      this.skillsBackfill.some(skill => skill.chosen) ||
      (this.takeLanguages && this.languages.length > 0) || (this.keepCv && !!this.cvFile) ||
      [...this.certifications, ...this.positions, ...this.schools, ...this.recommendations].some(entry => entry.chosen);
  }

  get newPositions(): number {
    return this.positions.filter(position => !position.here).length;
  }

  get newSchools(): number {
    return this.schools.filter(school => !school.here).length;
  }

  /** How many certifications the training record does not name yet. */
  get newCertifications(): number {
    return this.certifications.filter(certification => !certification.here).length;
  }

  /** The CV file kept in the profile, to read again for what the profile still lacks; none kept, none offered. */
  keptName: string | null = null;
  private readSub?: Subscription;

  constructor() {
    askBeforeClosing(this.dialogRef, () => !!this.reading && !this.saving && this.anyChosen);
    this.cvs.info().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: cv => {
        this.keptName = cv?.fileName ?? null;
        this.changes.markForCheck();
      },
      error: () => {
        this.keptName = null;
        this.changes.markForCheck();
      }
    });
  }

  /** Reads a CV with AI, or LinkedIn's data archive without it. */
  read(event: Event, linkedIn = false): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (file && !this.loading) {
      this.readFile(file, linkedIn);
    }
  }

  /**
   * Reads the CV file kept in the profile as one chosen: the positions, schools, certifications and skills it states
   * that the profile lacks, to pick; it is kept already, so not offered to keep.
   */
  readKept(): void {
    const name = this.keptName;
    if (!name || this.loading) {
      return;
    }
    this.loading = true;
    this.changes.markForCheck();
    this.readSub?.unsubscribe();
    this.readSub = this.cvs.download().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => this.readFile(new File([blob], name, { type: blob.type }), false, true),
      error: () => {
        this.loading = false;
        this.notifications.error('profile.cvImport.readError');
        this.changes.markForCheck();
      }
    });
  }

  private readFile(file: File, linkedIn: boolean, kept = false): void {
    this.loading = true;
    this.changes.markForCheck();
    this.cvFile = linkedIn || kept ? null : file;
    const known: Observable<Training[]> = this.trainings.list(true).pipe(catchError(() => of([])));
    const names = this.skillNamesService.names$.pipe(first(), catchError(() => of(SkillNames.NONE)));
    const experiences: Observable<Experience[]> = this.career.experiences(true).pipe(catchError(() => of([])));
    const educations: Observable<Education[]> = this.career.educations(true).pipe(catchError(() => of([])));
    let withoutAi = false;
    // Without AI (none set up, the allowance spent, the provider down), the CV is read by its headings instead.
    const source = linkedIn ? this.users.linkedInImport(file) : this.ai.profileImport(file).pipe(catchError((error: HttpErrorResponse) =>
      error.status === 400 ? throwError(() => error) : this.users.cvImport(file).pipe(tap(() => withoutAi = true))));
    this.readSub?.unsubscribe();
    this.readSub = forkJoin([source, known, names, experiences, educations]).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ([reading, trainings, skillNames, held, studied]) => {
        this.loading = false;
        if (withoutAi) {
          this.notifications.info('profile.cvImport.readWithoutAi');
        }
        this.show(reading, trainings, skillNames, held, studied);
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.loading = false;
        this.notifications.error(error.status === 400 ? (linkedIn ? 'profile.cvImport.notLinkedIn' : 'profile.cvImport.unreadable') :
          'profile.cvImport.readError');
        this.changes.markForCheck();
      }
    });
  }

  /** Lays out what the CV says beside what the profile holds. */
  show(reading: AiProfileImport, trainings: Training[] = [], names: SkillNames = SkillNames.NONE, experiences: Experience[] = [],
    educations: Education[] = []): void {
    const diff = buildCvImportDiff(reading, this.data.current, this.data.languages, trainings, names, experiences, educations);
    this.rows = diff.rows;
    this.skills = diff.skills;
    this.skillsBackfill = diff.skillsBackfill;
    this.skillsHere = diff.skillsHere;
    this.room = diff.room;
    this.languages = diff.languages;
    this.languagesLeftOut = diff.languagesLeftOut;
    this.certifications = diff.certifications;
    this.positions = diff.positions;
    this.schools = diff.schools;
    this.recommendations = diff.recommendations;
    this.reading = reading;
  }

  /** Closes with what is ticked, as the profile form's values. */
  apply(): void {
    if (this.saving) {
      return;
    }
    const patch = buildCvImportPatch(
      this.data.current,
      this.rows,
      this.skillsTaken,
      this.skillsBackfill,
      this.takeLanguages,
      this.languages
    );
    // Each record added is there now: should another fail, trying again adds only those still missing, never one twice.
    const added = (row: { here: boolean; chosen: boolean }): void => {
      row.here = true;
      row.chosen = false;
    };
    const testimonials = this.optionalService(TestimonialService);
    const additions: Observable<unknown>[] = [
      ...this.certifications.filter(certification => certification.chosen && !certification.here).map(certification => this.trainings.create({
        title: certification.name, provider: certification.authority, certification: certification.name,
        certifiedOn: certification.obtainedOn, certificationExpiresOn: certification.expiresOn
      }).pipe(tap(() => added(certification)))),
      ...this.positions.filter(position => position.chosen && !position.here).map(position => this.career.createExperience({
        employer: position.employer.trim(), title: position.title.trim(), startsOn: position.startsOn, endsOn: position.endsOn,
        description: position.description?.slice(0, 2000) ?? null, stack: position.stack ?? null, shownPublicly: false
      }).pipe(tap(() => added(position)))),
      ...this.schools.filter(school => school.chosen && !school.here).map(school => this.career.createEducation({
        school: school.school.trim(), degree: school.degree, startYear: school.startYear || null, endYear: school.endYear || null,
        shownPublicly: false
      }).pipe(tap(() => added(school)))),
      ...(testimonials ? this.recommendations.filter(rec => rec.chosen && !rec.here).map(rec => testimonials.importRecommendation({
        authorName: rec.authorName.trim(), authorTitle: rec.authorTitle?.trim() || null, text: rec.text.trim()
      }).pipe(tap(() => added(rec)))) : [])
    ];
    const keeping = this.keepCv && this.cvFile ? this.cvs.keep(this.cvFile).pipe(tap(() => this.keepCv = false)) : null;
    if (!additions.length && !keeping) {
      this.dialogRef.close(patch);
      return;
    }
    if (keeping) {
      additions.push(keeping);
    }
    const safeAdditions = additions.map(obs =>
      obs.pipe(catchError((error: HttpErrorResponse) => of({ __importError: error }))));
    this.saving = true;
    this.changes.markForCheck();
    forkJoin(safeAdditions).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(results => {
      const firstFailure = results.find(
        (r): r is { __importError: HttpErrorResponse } => Boolean(r && typeof r === 'object' && '__importError' in r));
      if (!firstFailure) {
        this.notifications.success(keeping && additions.length === 1 ? 'profile.cvImport.cvKept' :
          countKey('profile.cvImport.recordsAdded', additions.length - (keeping ? 1 : 0)), undefined,
          { count: additions.length - (keeping ? 1 : 0) });
        this.career.changed.next();
        this.cvs.changed.next();
        this.dialogRef.close(patch);
        return;
      }
      this.saving = false;
      const error = firstFailure.__importError;
      // 409: the profile holds as many positions or schools as it keeps.
      this.notifications.error(error.status === 409 ? 'career.limit' : 'profile.cvImport.recordsError');
      this.career.changed.next();
      this.cvs.changed.next();
      this.changes.markForCheck();
    });
  }
}
