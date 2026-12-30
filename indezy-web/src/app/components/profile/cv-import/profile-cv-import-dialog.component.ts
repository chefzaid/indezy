import { ChangeDetectionStrategy, ChangeDetectorRef, Component, Injector, ProviderToken, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, catchError, first, forkJoin, of, tap, throwError } from 'rxjs';
import { AiImportedCertification, AiImportedPosition, AiImportedRecommendation, AiImportedSchool, AiProfileImport, Education, Experience, SkillDetail, SkillLevel,
  Training, UserProfile } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { CareerService } from '../../../services/career/career.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { SkillNamesService } from '../../../services/skill/skill-names.service';
import { SkillNames, skillKey } from '../../../shared/utils/skill-names';
import { TestimonialService } from '../../../services/testimonial/testimonial.service';
import { TrainingService } from '../../../services/training/training.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { BIO_MAX } from '../../../shared/utils/text-limits';
import { toIsoDate } from '../../../shared/locale/app-locale';
import { countKey } from '../../../shared/utils/count-key';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

/** At most this many skills on a profile, as the skills editor keeps. */
export const CV_IMPORT_SKILLS_MAX = 50;

/** What the dialog is opened with: the profile as the form holds it, and the languages the profile offers. */
export interface CvImportData {
  current: Partial<UserProfile>;
  languages: string[];
}

type TextField = 'firstName' | 'lastName' | 'phone' | 'address' | 'city' | 'birthDate' | 'position' | 'company' | 'bio' | 'website' | 'linkedin' | 'github';

/** A field the CV gives a value for that differs from the profile's, ticked to be taken. */
export interface CvImportRow {
  field: TextField;
  label: string;
  found: string;
  current: string | null;
  chosen: boolean;
}

/** A certification found, ticked to be added to the training record, or already there. */
export interface CvImportCertification extends AiImportedCertification {
  chosen: boolean;
  here: boolean;
}

/** A position found, ticked to be added to the profile's past positions, or already there. */
export interface CvImportPosition extends AiImportedPosition {
  chosen: boolean;
  here: boolean;
}

/** A school found, ticked to be added to the profile's education, or already there. */
export interface CvImportSchool extends AiImportedSchool {
  chosen: boolean;
  here: boolean;
}

/** A LinkedIn recommendation found, ticked to be imported as a pending testimonial. */
export interface CvImportRecommendation extends AiImportedRecommendation {
  chosen: boolean;
  here: boolean;
}

/** An existing skill whose missing years or level can be backfilled from the import. */
export interface CvImportSkillBackfill {
  name: string;
  years?: number;
  level?: SkillLevel | null;
  chosen: boolean;
}

const same = (one: string | null | undefined, other: string): boolean =>
  (one ?? '').trim().toLowerCase() === other.trim().toLowerCase();

const FIELDS: { field: TextField; label: string }[] = [
  { field: 'firstName', label: 'contacts.firstName' }, { field: 'lastName', label: 'common.name' },
  { field: 'phone', label: 'contacts.phone' }, { field: 'address', label: 'profile.address' },
  { field: 'city', label: 'clients.city' }, { field: 'birthDate', label: 'profile.birthDate' },
  { field: 'position', label: 'contacts.position' }, { field: 'company', label: 'profile.company' },
  { field: 'bio', label: 'profile.bio' }, { field: 'website', label: 'common.website' },
  { field: 'linkedin', label: 'LinkedIn' }, { field: 'github', label: 'GitHub' }
];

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
  template: `
    <h2 mat-dialog-title>{{ 'profile.cvImport.title' | translate }}</h2>
    <mat-dialog-content>
      @if (!reading) {
        <p class="hint">{{ 'profile.cvImport.hint' | translate }}</p>
        <input #file type="file" accept=".pdf,.docx,.doc,.odt" hidden (change)="read($event)" data-cv-import-file
          [attr.aria-label]="'profile.cvImport.pick' | translate">
        <input #archive type="file" accept=".zip,application/zip,.pdf,application/pdf" hidden (change)="read($event, true)" data-cv-import-linkedin-file
          [attr.aria-label]="'profile.cvImport.pickLinkedIn' | translate">
        <div class="picks">
          <button mat-stroked-button type="button" (click)="file.click()" [disabled]="loading" data-cv-import-pick>
            <mat-icon>upload_file</mat-icon>{{ 'profile.cvImport.pick' | translate }}
          </button>
          <button mat-stroked-button type="button" (click)="archive.click()" [disabled]="loading" data-cv-import-linkedin>
            <mat-icon>folder_zip</mat-icon>{{ 'profile.cvImport.pickLinkedIn' | translate }}
          </button>
          @if (keptName) {
            <button mat-stroked-button type="button" (click)="readKept()" [disabled]="loading" data-cv-import-kept>
              <mat-icon>description</mat-icon>{{ 'profile.cvImport.readKept' | translate:{ name: keptName } }}
            </button>
          }
        </div>
        <p class="hint">{{ 'profile.cvImport.linkedInHint' | translate }}</p>
        @if (loading) {
          <p class="loading"><mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
            {{ 'profile.cvImport.reading' | translate }}</p>
        }
      } @else {
        @if (!rows.length && !skills.length && !skillsBackfill.length && !languages.length && !newCertifications && !newPositions && !newSchools && !newRecommendations) {
          <p data-cv-import-nothing>{{ 'profile.cvImport.nothing' | translate }}</p>
          @if (skillsHere.length) {
            <p class="current" data-cv-import-skills-here>{{ 'profile.cvImport.skillsHere' | translate:{ skills: skillsHere.join(', ') } }}</p>
          }
        } @else {
          <p class="hint">{{ 'profile.cvImport.review' | translate }}</p>
          <ul class="rows">
            @for (row of rows; track row.field) {
              <li>
                <mat-checkbox [(ngModel)]="row.chosen" [attr.data-cv-import-row]="row.field">
                  <strong>{{ row.label | translate }}</strong> {{ row.found }}
                </mat-checkbox>
                @if (row.current) {
                  <span class="current">{{ 'profile.cvImport.current' | translate:{ value: row.current } }}</span>
                }
              </li>
            }
            @if (skills.length && !overLimit) {
              <li>
                <mat-checkbox [ngModel]="takeSkills" (ngModelChange)="toggleAllSkills($event)" data-cv-import-skills>
                  <strong>{{ countKey('profile.cvImport.skills', skills.length) | translate:{ count: skills.length } }}</strong>
                  {{ skillNames }}
                </mat-checkbox>
                <span class="choices indent">
                  @for (skill of skills; track skill.name) {
                    <mat-checkbox [(ngModel)]="skill.chosen" (ngModelChange)="syncTakeSkills()" [attr.data-cv-import-skill]="skill.name">
                      {{ skill.name }}
                      @if (skill.level) {
                        <span class="meta">({{ 'profile.skillLevels.' + skill.level | translate }}{{ skill.years ? ' · ' + skill.years + 'a' : '' }})</span>
                      } @else if (skill.years) {
                        <span class="meta">({{ skill.years }}a)</span>
                      }
                    </mat-checkbox>
                  }
                </span>
              </li>
            }
            @if (overLimit) {
              <li data-cv-import-skills-over>
                <strong>{{ 'profile.cvImport.skillsOver' | translate:{ room: room, count: skills.length, max: maxSkills } }}</strong>
                <span class="choices">
                  @for (skill of skills; track skill.name) {
                    <mat-checkbox [(ngModel)]="skill.chosen" [disabled]="!skill.chosen && chosenSkills >= room"
                      [attr.data-cv-import-skill]="skill.name">
                      {{ skill.name }}
                      @if (skill.level) {
                        <span class="meta">({{ 'profile.skillLevels.' + skill.level | translate }}{{ skill.years ? ' · ' + skill.years + 'a' : '' }})</span>
                      } @else if (skill.years) {
                        <span class="meta">({{ skill.years }}a)</span>
                      }
                    </mat-checkbox>
                  }
                </span>
              </li>
            }
            @if (skillsBackfill.length) {
              <li data-cv-import-skills-backfill>
                <strong>{{ 'profile.cvImport.skillsBackfill' | translate }}</strong>
                <span class="choices indent">
                  @for (skill of skillsBackfill; track skill.name) {
                    <mat-checkbox [(ngModel)]="skill.chosen" [attr.data-cv-import-backfill]="skill.name">
                      {{ skill.name }}
                      @if (skill.level) {
                        <span class="meta">· {{ 'profile.skillLevels.' + skill.level | translate }}</span>
                      }
                      @if (skill.years) {
                        <span class="meta">· {{ skill.years }}a</span>
                      }
                    </mat-checkbox>
                  }
                </span>
              </li>
            }
            @if (skillsHere.length) {
              <li class="current" data-cv-import-skills-here>{{ 'profile.cvImport.skillsHere' | translate:{ skills: skillsHere.join(', ') } }}</li>
            }
            @if (languages.length) {
              <li>
                <mat-checkbox [(ngModel)]="takeLanguages" data-cv-import-languages>
                  <strong>{{ 'profile.cvImport.languages' | translate }}</strong> {{ languages.join(', ') }}
                </mat-checkbox>
              </li>
            }
            @if (languagesLeftOut.length) {
              <li class="current" data-cv-import-left-out>
                {{ 'profile.cvImport.languagesLeftOut' | translate:{ languages: languagesLeftOut.join(', ') } }}
              </li>
            }
          </ul>
          @if (certifications.length) {
            <h3 class="section">{{ 'profile.cvImport.certifications' | translate }}</h3>
            <p class="hint">{{ 'profile.cvImport.certificationsHint' | translate }}</p>
            <ul class="rows">
              @for (certification of certifications; track certification.name) {
                <li>
                  @if (certification.here) {
                    <span data-cv-import-certification-here>
                      <strong>{{ certification.name }}</strong>{{ certification.authority ? ' · ' + certification.authority : '' }}
                      <span class="current">{{ 'profile.cvImport.alreadyHere' | translate }}</span>
                    </span>
                  } @else {
                    <mat-checkbox [(ngModel)]="certification.chosen" [attr.data-cv-import-certification]="certification.name">
                      <strong>{{ certification.name }}</strong>{{ certification.authority ? ' · ' + certification.authority : '' }}
                      @if (certification.obtainedOn) {
                        {{ 'profile.cvImport.obtained' | translate:{ date: (certification.obtainedOn | date:'MMMM y') } }}
                      }
                      @if (certification.expiresOn) {
                        · {{ 'profile.cvImport.expires' | translate:{ date: (certification.expiresOn | date:'MMMM y') } }}
                      }
                    </mat-checkbox>
                  }
                </li>
              }
            </ul>
          }
          @if (positions.length) {
            <h3 class="section">{{ 'career.positions' | translate }}</h3>
            <ul class="rows">
              @for (position of positions; track $index) {
                <li>
                  @if (position.here) {
                    <span data-cv-import-position-here>
                      <strong>{{ position.title }}</strong> · {{ position.employer }}
                      <span class="current">{{ 'profile.cvImport.alreadyInProfile' | translate }}</span>
                    </span>
                  } @else {
                    <mat-checkbox [(ngModel)]="position.chosen" [attr.data-cv-import-position]="position.title + ' · ' + position.employer">
                      <strong>{{ position.title }}</strong> · {{ position.employer }}
                      @if (position.startsOn) {
                        ({{ position.startsOn | date:'MMM y' }} – {{ position.endsOn ? (position.endsOn | date:'MMM y') : ('career.now' | translate) }})
                      }
                    </mat-checkbox>
                    @if (position.stack) {
                      <span class="current">{{ position.stack }}</span>
                    }
                    @if (position.description) {
                      <span class="current excerpt">{{ position.description }}</span>
                    }
                  }
                </li>
              }
            </ul>
          }
          @if (schools.length) {
            <h3 class="section">{{ 'career.schools' | translate }}</h3>
            <ul class="rows">
              @for (school of schools; track $index) {
                <li>
                  @if (school.here) {
                    <span data-cv-import-school-here>
                      <strong>{{ school.school }}</strong>{{ school.degree ? ' · ' + school.degree : '' }}
                      <span class="current">{{ 'profile.cvImport.alreadyInProfile' | translate }}</span>
                    </span>
                  } @else {
                    <mat-checkbox [(ngModel)]="school.chosen" [attr.data-cv-import-school]="school.school">
                      <strong>{{ school.school }}</strong>{{ school.degree ? ' · ' + school.degree : '' }}
                      {{ school.endYear ? '(' + (school.startYear ? school.startYear + ' – ' : '') + school.endYear + ')' : '' }}
                    </mat-checkbox>
                  }
                </li>
              }
            </ul>
          }
          @if (recommendations.length) {
            <h3 class="section">{{ 'profile.cvImport.recommendations' | translate }}</h3>
            <p class="hint">{{ 'profile.cvImport.recommendationsHint' | translate }}</p>
            <ul class="rows">
              @for (rec of recommendations; track $index) {
                <li>
                  <mat-checkbox [(ngModel)]="rec.chosen" [attr.data-cv-import-recommendation]="rec.authorName">
                    <strong>{{ rec.authorName }}</strong>{{ rec.authorTitle ? ' · ' + rec.authorTitle : '' }}
                  </mat-checkbox>
                  <span class="current excerpt">{{ rec.text }}</span>
                </li>
              }
            </ul>
          }
        }
      }
      @if (reading && cvFile) {
        <mat-checkbox class="keep" [(ngModel)]="keepCv" data-cv-import-keep>{{ 'profile.cvImport.keepCv' | translate:{ name: cvFile.name } }}</mat-checkbox>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.cancel' | translate }}</button>
      @if (reading) {
        <button mat-flat-button color="primary" type="button" (click)="apply()" [disabled]="!anyChosen || saving" data-cv-import-apply>
          {{ 'profile.cvImport.apply' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: [`
    .hint { color: var(--app-text-muted); }
    .picks { display: flex; flex-wrap: wrap; gap: 8px; }
    .loading { display: flex; align-items: center; gap: 8px; }
    .rows { list-style: none; padding: 0; margin: 0; display: grid; gap: 8px; }
    .rows li { display: flex; flex-direction: column; }
    .section { margin: 16px 0 0; font-size: 1em; }
    .keep { display: block; margin-top: 12px; }
    .choices { display: flex; flex-wrap: wrap; gap: 0 8px; }
    .choices.indent { margin-left: 28px; }
    .meta { font-size: 0.85em; color: var(--app-text-muted); margin-left: 4px; }
    .current { margin-left: 40px; font-size: 0.85em; color: var(--app-text-muted); }
    .excerpt { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
    mat-spinner { display: inline-block; margin-right: 8px; }
  `]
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
  skills: { name: string; years: number; level?: SkillLevel | null; chosen: boolean }[] = [];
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

  constructor() {
    askBeforeClosing(this.dialogRef, () => !!this.reading && !this.saving && this.anyChosen);
    this.cvs.info().subscribe({
      next: cv => {
        this.keptName = cv?.fileName ?? null;
        this.changes.markForCheck();
      },
      error: () => this.keptName = null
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
    this.cvs.download().subscribe({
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
    this.cvFile = linkedIn || kept ? null : file;
    const known: Observable<Training[]> = this.trainings.list(true).pipe(catchError(() => of([])));
    const names = this.skillNamesService.names$.pipe(first(), catchError(() => of(SkillNames.NONE)));
    const experiences: Observable<Experience[]> = this.career.experiences(true).pipe(catchError(() => of([])));
    const educations: Observable<Education[]> = this.career.educations(true).pipe(catchError(() => of([])));
    let withoutAi = false;
    // Without AI (none set up, the allowance spent, the provider down), the CV is read by its headings instead.
    const source = linkedIn ? this.users.linkedInImport(file) : this.ai.profileImport(file).pipe(catchError((error: HttpErrorResponse) =>
      error.status === 400 ? throwError(() => error) : this.users.cvImport(file).pipe(tap(() => withoutAi = true))));
    forkJoin([source, known, names, experiences, educations]).subscribe({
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
    const current = this.data.current;
    this.rows = FIELDS.flatMap(({ field, label }) => {
      let found = reading[field]?.trim() ?? '';
      if (field === 'bio') {
        found = found.slice(0, BIO_MAX);
      }
      const raw: unknown = current[field];
      const now = raw instanceof Date ? (toIsoDate(raw) ?? null) : ((raw as string | null | undefined)?.trim() || null);
      return found && found !== now ? [{ field, label, found, current: now, chosen: !now }] : [];
    });
    const key = (skill: string): string => skillKey(names.canonical(skill));
    const listed = new Map((current.skills ?? []).map(skill => [key(skill), skill]));
    const seen = new Set<string>();
    const found = (reading.skills ?? []).filter(skill => skill.name?.trim()).map(skill => ({ name: names.canonical(skill.name), years: skill.years, level: skill.level ?? null }))
      .filter(skill => !seen.has(key(skill.name)) && !!seen.add(key(skill.name)));
    this.skillsHere = found.filter(skill => listed.has(key(skill.name))).map(skill => listed.get(key(skill.name)) as string);
    const currentDetails = current.skillDetails ?? {};
    this.skillsBackfill = found
      .filter(skill => listed.has(key(skill.name)))
      .flatMap(skill => {
        const existingName = listed.get(key(skill.name)) as string;
        const existing = currentDetails[existingName] ?? {};
        const addYears = !existing.years && skill.years > 0 ? skill.years : undefined;
        const addLevel = !existing.level && skill.level ? skill.level : undefined;
        return addYears !== undefined || addLevel !== undefined
          ? [{ name: existingName, years: addYears, level: addLevel, chosen: false }]
          : [];
      });
    this.room = Math.max(0, CV_IMPORT_SKILLS_MAX - listed.size);
    this.skills = found.filter(skill => !listed.has(key(skill.name))).map((skill, index) => ({ ...skill, chosen: index < this.room }));
    if (!this.room) {
      this.skills = [];
    }
    const spoken = new Set(current.languages ?? []);
    const languages = [...new Set((reading.languages ?? []).map(language => language.trim()).filter(Boolean))];
    this.languages = languages.filter(language => this.data.languages.includes(language) && !spoken.has(language));
    this.languagesLeftOut = languages.filter(language => !this.data.languages.includes(language));
    const named = new Set(trainings.flatMap(training => [training.certification, training.title])
      .filter((name): name is string => !!name).map(name => name.trim().toLowerCase()));
    this.certifications = (reading.certifications ?? []).filter(certification => certification.name?.trim())
      .map(certification => {
        const here = named.has(certification.name.trim().toLowerCase());
        return { ...certification, name: certification.name.trim(), here, chosen: !here };
      });
    this.positions = (reading.positions ?? []).filter(position => position.employer?.trim() && position.title?.trim()).map(position => {
      const here = experiences.some(held => same(held.employer, position.employer) && same(held.title, position.title));
      return { ...position, here, chosen: !here };
    });
    this.schools = (reading.education ?? []).filter(school => school.school?.trim()).map(school => {
      const here = educations.some(studied => same(studied.school, school.school) && (!studied.degree || !school.degree ||
        same(studied.degree, school.degree)));
      return { ...school, here, chosen: !here };
    });
    this.recommendations = (reading.recommendations ?? [])
      .filter(rec => rec.authorName?.trim() && rec.text?.trim() && rec.text.trim().length >= 20)
      .map(rec => ({ ...rec, chosen: true, here: false }));
    this.reading = reading;
  }

  /** Closes with what is ticked, as the profile form's values. */
  apply(): void {
    if (this.saving) {
      return;
    }
    const patch: Partial<UserProfile> = {};
    for (const row of this.rows.filter(chosen => chosen.chosen)) {
      patch[row.field] = row.found;
    }
    const skills = this.skillsTaken;
    const backfill = this.skillsBackfill.filter(skill => skill.chosen);
    if (skills.length || backfill.length) {
      const details: Record<string, SkillDetail> = { ...this.data.current.skillDetails };
      skills.filter(skill => skill.years > 0 || skill.level).forEach(skill => details[skill.name] = {
        ...(skill.years > 0 ? { years: skill.years } : {}), ...(skill.level ? { level: skill.level } : {}) });
      backfill.forEach(skill => {
        details[skill.name] = {
          ...(details[skill.name] ?? {}),
          ...(skill.years !== undefined ? { years: skill.years } : {}),
          ...(skill.level ? { level: skill.level } : {})
        };
      });
      if (skills.length) {
        patch.skills = [...(this.data.current.skills ?? []), ...skills.map(skill => skill.name)];
      }
      patch.skillDetails = details;
    }
    if (this.takeLanguages && this.languages.length) {
      patch.languages = [...(this.data.current.languages ?? []), ...this.languages];
    }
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
    forkJoin(safeAdditions).subscribe(results => {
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
