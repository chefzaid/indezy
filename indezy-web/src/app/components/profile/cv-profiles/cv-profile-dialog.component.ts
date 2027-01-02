import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnDestroy, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatTooltipModule } from '@angular/material/tooltip';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { CvProfile, CvProfileDetails, CvProfileItem, CvProfileSource, CvProfileSources, CvStyle, DocumentLanguage } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { PreviewPage } from '../../../services/billing/billing.service';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { Subscription, forkJoin, map, of, switchMap } from 'rxjs';

/** A skill, mission or position a profile shows or not, in its place, with its own wording for a mission or position. */
export interface PickRow {
  key: string;
  label: string;
  shown: boolean;
  /** A mission's or position's id; none for a skill. */
  id?: number;
  /** The profile's own description, as a placeholder. */
  source?: string | null;
  text?: string;
}

/**
 * Writes a CV profile (see docs/features.md#cv-profiles): its name and language, its headline and summary (the
 * profile's when left empty), which skills, won missions and past positions it shows, in what order, and their wording.
 */
/** The pages of a dossier the editor previews at most. */
export const PREVIEW_MAX_PAGES = 6;

@Component({
  selector: 'app-cv-profile-dialog',
  imports: [FormsModule, MatButtonModule, MatButtonToggleModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatProgressSpinnerModule, MatTooltipModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ (profile ? 'cvProfiles.editTitle' : 'cvProfiles.newTitle') | translate }}</h2>
    <mat-dialog-content>
      @if (!sources) {
        <div class="busy"><mat-spinner diameter="28" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else {
        <p class="hint">{{ 'cvProfiles.hint' | translate }}</p>
        <mat-form-field appearance="outline" class="wide">
          <mat-label>{{ 'cvProfiles.name' | translate }}</mat-label>
          <input matInput [(ngModel)]="name" maxlength="80" required [placeholder]="'cvProfiles.nameHint' | translate" data-cv-profile-name>
        </mat-form-field>
        <mat-button-toggle-group [(ngModel)]="language" [attr.aria-label]="'ai.cv.language' | translate" data-cv-profile-language>
          <mat-button-toggle value="FR" lang="fr">Français</mat-button-toggle>
          <mat-button-toggle value="EN" lang="en">English</mat-button-toggle>
        </mat-button-toggle-group>
        <div class="look">
          <mat-button-toggle-group [(ngModel)]="style" [attr.aria-label]="'cvProfiles.layout' | translate" data-cv-profile-style>
            <mat-button-toggle value="CLASSIC">{{ 'cvProfiles.styles.CLASSIC' | translate }}</mat-button-toggle>
            <mat-button-toggle value="COMPACT">{{ 'cvProfiles.styles.COMPACT' | translate }}</mat-button-toggle>
            <mat-button-toggle value="MODERN" data-cv-profile-style-modern>{{ 'cvProfiles.styles.MODERN' | translate }}</mat-button-toggle>
          </mat-button-toggle-group>
          <mat-button-toggle-group [(ngModel)]="accent" [attr.aria-label]="'cvProfiles.accent' | translate" data-cv-profile-accent>
            @for (colour of accents; track colour.name) {
              <mat-button-toggle [value]="colour.value" [aria-label]="'cvProfiles.colours.' + colour.name | translate"
                [matTooltip]="'cvProfiles.colours.' + colour.name | translate">
                <span class="swatch" [style.background]="colour.value ?? 'transparent'" [class.none]="!colour.value" aria-hidden="true"></span>
              </mat-button-toggle>
            }
          </mat-button-toggle-group>
          <mat-checkbox [(ngModel)]="photo" [matTooltip]="'cvProfiles.photoHint' | translate" data-cv-profile-photo>
            {{ 'cvProfiles.photo' | translate }}
          </mat-checkbox>
          <mat-button-toggle-group [(ngModel)]="previewLayout" [attr.aria-label]="'cvProfiles.previewLayout' | translate" data-cv-profile-preview-layout>
            <mat-button-toggle value="NAMED">{{ 'profile.dossier.named' | translate }}</mat-button-toggle>
            <mat-button-toggle value="ANONYMOUS">{{ 'profile.dossier.anonymous' | translate }}</mat-button-toggle>
          </mat-button-toggle-group>
          <button mat-stroked-button type="button" (click)="preview()" [disabled]="previewing" data-cv-profile-preview>
            <mat-icon>visibility</mat-icon>{{ 'cvProfiles.preview' | translate }}
          </button>
        </div>
        <div class="sections-toggles" data-cv-profile-sections>
          <mat-checkbox [(ngModel)]="showSummary" data-cv-profile-show-summary>{{ 'cvProfiles.showSummary' | translate }}</mat-checkbox>
          <mat-checkbox [(ngModel)]="showEducation" data-cv-profile-show-education>{{ 'cvProfiles.showEducation' | translate }}</mat-checkbox>
          <mat-checkbox [(ngModel)]="showCertifications" data-cv-profile-show-certifications>{{ 'cvProfiles.showCertifications' | translate }}</mat-checkbox>
          <mat-checkbox [(ngModel)]="showLanguages" data-cv-profile-show-languages>{{ 'cvProfiles.showLanguages' | translate }}</mat-checkbox>
        </div>
        @for (url of previewUrls; track $index; let index = $index) {
          <img class="preview" [src]="url" [alt]="'cvProfiles.previewPageAlt' | translate:{ name: name || '', page: index + 1, pages: previewPages }"
            [attr.data-cv-profile-preview-page]="index + 1" data-cv-profile-preview-image>
        }
        @if (previewPages > previewUrls.length && previewUrls.length) {
          <p class="muted" data-cv-profile-preview-more>{{ 'cvProfiles.previewMore' | translate:{ shown: previewUrls.length, pages: previewPages } }}</p>
        }
        <mat-form-field appearance="outline" class="wide gap">
          <mat-label>{{ 'ai.cv.headline' | translate }}</mat-label>
          <input matInput [(ngModel)]="headline" maxlength="120" [placeholder]="sources.headline ?? ''" data-cv-profile-headline>
        </mat-form-field>
        <div class="terms">
          <mat-form-field appearance="outline" class="grow">
            <mat-label>{{ 'cvProfiles.availability' | translate }}</mat-label>
            <input matInput [(ngModel)]="availability" maxlength="120" [placeholder]="'cvProfiles.availabilityPlaceholder' | translate"
              data-cv-profile-availability>
            <mat-hint>{{ 'cvProfiles.termsHint' | translate }}</mat-hint>
          </mat-form-field>
          <mat-form-field appearance="outline" class="rate">
            <mat-label>{{ 'cvProfiles.dailyRate' | translate }}</mat-label>
            <input matInput type="number" [(ngModel)]="dailyRate" min="1" max="10000" step="1" inputmode="numeric" data-cv-profile-rate>
            <span matTextSuffix>€</span>
            @if (rateInvalid) {
              <mat-error>{{ 'cvProfiles.dailyRateRange' | translate }}</mat-error>
            }
          </mat-form-field>
        </div>
        <mat-form-field appearance="outline" class="wide">
          <mat-label>{{ 'ai.cv.summary' | translate }}</mat-label>
          <textarea matInput rows="4" [(ngModel)]="summary" maxlength="900" [placeholder]="sources.summary ?? ''" data-cv-profile-summary></textarea>
        </mat-form-field>
        @for (group of groups; track group.key) {
          @if (group.rows.length) {
            <section class="group" [attr.aria-labelledby]="'cv-profile-' + group.key" [attr.data-cv-profile-group]="group.key">
              <h3 [id]="'cv-profile-' + group.key">{{ group.title | translate }}</h3>
              @for (row of group.rows; track row.key; let index = $index, last = $last) {
                <div class="row" [attr.data-cv-profile-row]="row.key">
                  <mat-checkbox [(ngModel)]="row.shown">{{ row.label }}</mat-checkbox>
                  <span class="spacer"></span>
                  <button mat-icon-button type="button" (click)="move(group.rows, index, -1)" [disabled]="index === 0"
                    [attr.aria-label]="'cvProfiles.up' | translate:{ name: row.label }"><mat-icon>arrow_upward</mat-icon></button>
                  <button mat-icon-button type="button" (click)="move(group.rows, index, 1)" [disabled]="last"
                    [attr.aria-label]="'cvProfiles.down' | translate:{ name: row.label }"><mat-icon>arrow_downward</mat-icon></button>
                </div>
                @if (row.id !== undefined && row.shown) {
                  <mat-form-field appearance="outline" class="wide wording" subscriptSizing="dynamic">
                    <mat-label>{{ 'cvProfiles.wording' | translate }}</mat-label>
                    <textarea matInput rows="2" [(ngModel)]="row.text" maxlength="2000" [placeholder]="row.source ?? ''"
                      [attr.data-cv-profile-text]="row.key"></textarea>
                  </mat-form-field>
                }
              }
            </section>
          }
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.cancel' | translate }}</button>
      <button mat-flat-button color="primary" type="button" (click)="save()" [disabled]="!sources || !name.trim() || saving || rateInvalid" data-cv-profile-save>
        {{ 'common.save' | translate }}
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .busy { display: flex; justify-content: center; padding: 24px; }
    .hint { margin: 0 0 12px; color: var(--app-text-muted); }
    .wide { width: 100%; }
    .gap { margin-top: 12px; }
    .terms { display: flex; flex-wrap: wrap; gap: 12px; }
    .terms .grow { flex: 1 1 260px; }
    .terms .rate { flex: 0 1 180px; }
    .group { border-top: 1px solid var(--app-border); padding-top: 8px; margin-top: 8px; }
    .group h3 { margin: 0 0 4px; font-size: 1rem; }
    .row { display: flex; align-items: center; }
    .spacer { flex: 1; }
    .wording { margin: 0 0 8px 40px; width: calc(100% - 40px); }
    .look { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin-top: 12px; }
    .sections-toggles { display: flex; flex-wrap: wrap; gap: 4px 16px; margin-top: 8px; }
    .swatch { display: inline-block; width: 16px; height: 16px; border-radius: 50%; vertical-align: middle;
      border: 1px solid var(--mat-sys-outline); }
    .swatch.none { background: linear-gradient(135deg, transparent 45%, var(--mat-sys-outline) 45% 55%, transparent 55%) !important; }
    .muted { color: var(--app-text-muted); font-size: .875rem; text-align: center; }
    .preview { display: block; width: 100%; max-width: 420px; margin: 12px auto 0; border: 1px solid var(--app-border);
      box-shadow: var(--mat-sys-level1); background: #fff; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvProfileDialogComponent implements OnDestroy {
  private readonly profiles = inject(CvProfileService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly dialogRef = inject<MatDialogRef<CvProfileDialogComponent, boolean>>(MatDialogRef);
  readonly profile = inject<{ profile?: CvProfile } | null>(MAT_DIALOG_DATA, { optional: true })?.profile ?? null;
  private initialSnapshot = '';

  sources: CvProfileSources | null = null;
  name = this.profile?.name ?? '';
  language: DocumentLanguage = this.profile?.language ?? 'FR';
  headline = this.profile?.headline ?? '';
  summary = this.profile?.summary ?? '';
  groups: { key: 'skills' | 'missions' | 'positions'; title: string; rows: PickRow[] }[] = [];
  saving = false;
  style: CvStyle = this.profile?.style ?? 'CLASSIC';
  accent: string | null = this.profile?.accent ?? null;
  /** Whether the named dossier shows the profile's photo. */
  photo = this.profile?.photo ?? false;
  /** Whether the dossier includes summary, education, certifications, and spoken languages. */
  showSummary = this.profile?.showSummary !== false;
  showEducation = this.profile?.showEducation !== false;
  showCertifications = this.profile?.showCertifications !== false;
  showLanguages = this.profile?.showLanguages !== false;
  /** Layout used for live preview (named or anonymized). */
  previewLayout: 'NAMED' | 'ANONYMOUS' = 'NAMED';
  /** The availability and daily rate the dossier states under the headline. */
  availability = this.profile?.availability ?? '';
  dailyRate: number | null = this.profile?.dailyRate ?? null;
  readonly accents: { name: string; value: string | null }[] = [{ name: 'none', value: null }, { name: 'blue', value: '#1A73E8' },
    { name: 'teal', value: '#00796B' }, { name: 'violet', value: '#6A1B9A' }, { name: 'red', value: '#C62828' }, { name: 'slate', value: '#455A64' }];
  previewing = false;
  /** The dossier's pages as the profile is set now, unsaved: the first ones, and how many it has. */
  /** The pages' blob addresses, which Angular lets through as they are. */
  previewUrls: string[] = [];
  previewPages = 0;
  private objectUrls: string[] = [];
  private readonly destroyRef = inject(DestroyRef);
  private previewSub?: Subscription;
  private sourcesSub?: Subscription;
  private destroyed = false;

  /** Its dossier's pages as the profile is set now, before saving it: the first page, then the others up to {@link PREVIEW_MAX_PAGES}. */
  preview(): void {
    if (!this.sources || this.previewing) {
      return;
    }
    this.previewing = true;
    const details = { ...this.details(), name: this.name.trim() || '—' };
    const layout = this.previewLayout;
    this.previewSub?.unsubscribe();
    this.previewSub = this.profiles.preview(details, layout).pipe(switchMap(first => {
      const more = Array.from({ length: Math.min(first.pages, PREVIEW_MAX_PAGES) - 1 }, (_, index) => index + 2);
      return more.length ? forkJoin(more.map(page => this.profiles.preview(details, layout, page))).pipe(map(rest => [first, ...rest])) :
        of([first]);
    }), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (pages: PreviewPage[]) => {
        this.previewing = false;
        if (this.destroyed) {
          return;
        }
        this.release();
        this.previewPages = pages[0].pages;
        this.objectUrls = pages.map(page => URL.createObjectURL(page.image));
        this.previewUrls = [...this.objectUrls];
        this.changes.markForCheck();
      },
      error: () => {
        this.previewing = false;
        if (this.destroyed) {
          return;
        }
        this.notifications.error('cvProfiles.previewError');
        this.changes.markForCheck();
      }
    });
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.previewSub?.unsubscribe();
    this.sourcesSub?.unsubscribe();
    this.release();
  }

  private release(): void {
    this.objectUrls.forEach(url => URL.revokeObjectURL(url));
    this.objectUrls = [];
    this.previewUrls = [];
  }

  private snapshot(): string {
    return JSON.stringify({
      name: this.name,
      language: this.language,
      headline: this.headline,
      summary: this.summary,
      style: this.style,
      accent: this.accent,
      photo: this.photo,
      showSummary: this.showSummary,
      showEducation: this.showEducation,
      showCertifications: this.showCertifications,
      showLanguages: this.showLanguages,
      availability: this.availability,
      dailyRate: this.dailyRate,
      groups: this.groups.map(g => g.rows.map(r => [r.key, r.shown, r.text ?? '']))
    });
  }

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.saving && !!this.sources && this.snapshot() !== this.initialSnapshot);
    this.sourcesSub = this.profiles.sources().subscribe({
      next: sources => {
        this.show(sources);
        this.initialSnapshot = this.snapshot();
        this.changes.markForCheck();
      },
      error: () => {
        this.notifications.error('cvProfiles.loadError');
        this.dialogRef.close(false);
      }
    });
  }

  /** The profile's choices first, in its order, then what it leaves out, unticked; a profile without choices shows all. */
  private show(sources: CvProfileSources): void {
    this.sources = sources;
    const skills = ordered(sources.skills.map(skill => ({ key: 'skill-' + skill, label: skill, shown: true })),
      this.profile?.skills?.map(skill => 'skill-' + skill));
    const items = (kind: string, list: CvProfileSource[], chosen: CvProfileItem[] | null | undefined): PickRow[] => {
      const texts = new Map((chosen ?? []).map(item => [item.id, item.text ?? '']));
      return ordered(list.map(source => ({ key: `${kind}-${source.id}`, label: source.title ?? '—', shown: true, id: source.id,
        source: source.description, text: texts.get(source.id) ?? '' })), chosen?.map(item => `${kind}-${item.id}`));
    };
    this.groups = [
      { key: 'skills', title: 'cvProfiles.skills', rows: skills },
      { key: 'missions', title: 'cvProfiles.missions', rows: items('mission', sources.missions, this.profile?.missions) },
      { key: 'positions', title: 'cvProfiles.positions', rows: items('position', sources.positions, this.profile?.positions) }
    ];
  }

  move(rows: PickRow[], index: number, by: -1 | 1): void {
    const target = index + by;
    if (target < 0 || target >= rows.length) {
      return;
    }
    [rows[index], rows[target]] = [rows[target], rows[index]];
  }

  /** What the profile is set to: a list as the profile has it (all shown, in its order, unworded) is left null. */
  details(): CvProfileDetails {
    const rows = (key: string): PickRow[] => this.groups.find(group => group.key === key)?.rows ?? [];
    const asIs = (list: PickRow[], order: string[]): boolean => list.every(row => row.shown && !(row.text ?? '').trim()) &&
      list.map(row => row.key).join() === order.join();
    const sources = this.sources!;
    const items = (kind: string, list: CvProfileSource[]): CvProfileItem[] | null => {
      const shown = rows(kind + 's');
      return asIs(shown, list.map(source => `${kind}-${source.id}`)) ? null :
        shown.filter(row => row.shown).map(row => ({ id: row.id!, text: (row.text ?? '').trim() || null }));
    };
    const skills = rows('skills');
    return {
      name: this.name.trim(),
      language: this.language,
      headline: this.headline.trim() || null,
      summary: this.summary.trim() || null,
      skills: asIs(skills, sources.skills.map(skill => 'skill-' + skill)) ? null : skills.filter(row => row.shown).map(row => row.label),
      missions: items('mission', sources.missions),
      positions: items('position', sources.positions),
      style: this.style,
      accent: this.accent,
      photo: this.photo,
      availability: this.availability.trim() || null,
      dailyRate: this.dailyRate,
      ...(!this.showSummary || this.profile?.showSummary === false ? { showSummary: this.showSummary } : {}),
      ...(!this.showEducation || this.profile?.showEducation === false ? { showEducation: this.showEducation } : {}),
      ...(!this.showCertifications || this.profile?.showCertifications === false ? { showCertifications: this.showCertifications } : {}),
      ...(!this.showLanguages || this.profile?.showLanguages === false ? { showLanguages: this.showLanguages } : {}),
      ...(this.profile?.version !== undefined ? { version: this.profile.version } : {})
    };
  }

  /** A daily rate stated is a whole number of euros from 1 to 10,000. */
  get rateInvalid(): boolean {
    return this.dailyRate !== null && (!Number.isInteger(this.dailyRate) || this.dailyRate < 1 || this.dailyRate > 10000);
  }

  save(): void {
    if (!this.sources || !this.name.trim() || this.saving || this.rateInvalid) {
      return;
    }
    this.saving = true;
    const details = this.details();
    (this.profile ? this.profiles.update(this.profile.id, details) : this.profiles.create(details))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: () => {
        this.notifications.success('cvProfiles.saved');
        this.dialogRef.close(true);
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (error.status === 409 && String(error.error?.message ?? '').startsWith('This record changed meanwhile')) {
          this.notifications.error('errors.recordChangedMeanwhile', 8000);
        } else {
          this.notifications.error(error.status === 409 ? 'cvProfiles.limit' : 'cvProfiles.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }
}

/** The rows in the chosen keys' order, ticked, then the others unticked; without a choice, all as they are. */
function ordered(rows: PickRow[], chosen: string[] | undefined): PickRow[] {
  if (!chosen) {
    return rows;
  }
  const byKey = new Map(rows.map(row => [row.key, row]));
  const picked = chosen.map(key => byKey.get(key)).filter((row): row is PickRow => !!row);
  return [...picked, ...rows.filter(row => !chosen.includes(row.key)).map(row => ({ ...row, shown: false }))];
}
