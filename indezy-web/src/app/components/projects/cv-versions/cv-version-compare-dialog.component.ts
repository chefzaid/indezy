import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subscription, forkJoin, of, tap } from 'rxjs';
import { AiCvItem, AiCvRewrite, CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { DiffSegment, wordDiff } from '../../../shared/utils/word-diff';

/** What opens the comparison: the opportunity, its versions, and the two to compare first. */
export interface CvVersionCompareData {
  projectId: number;
  versions: CvVersion[];
  left: number;
  right: number;
}

/** A block whose wording differs between the two versions, with the words changed. */
export interface CompareRow {
  key: string;
  label: string;
  params?: Record<string, string>;
  segments: DiffSegment[];
}

/** The wording of a block in a version as the dossier reads it: the version's where it kept one, the profile's otherwise. */
interface Block {
  key: string;
  label: string;
  params?: Record<string, string>;
  text: string;
}

function blocks(rewrite: AiCvRewrite): Block[] {
  const items = (list: AiCvItem[], kind: 'mission' | 'position'): Block[] => list.map(item => ({
    key: `${kind}-${item.number}`, label: `cvVersions.${kind}`, params: { title: item.title ?? '' }, text: item.after ?? '' }));
  return [
    { key: 'headline', label: 'cvVersions.headline', text: rewrite.headline.after ?? '' },
    { key: 'summary', label: 'cvVersions.summary', text: rewrite.summary.after ?? '' },
    { key: 'skills', label: 'cvVersions.skills', text: rewrite.skills.join(', ') },
    ...items(rewrite.missions, 'mission'),
    ...items(rewrite.positions, 'position')
  ];
}

const normalized = (text: string): string => text.replace(/\s+/g, ' ').trim();

/**
 * The blocks two versions word differently, side by side: the first version with the words only it has struck
 * through, the second with the words only it has marked; a block the same in both is only counted.
 */
export function compareRows(left: AiCvRewrite, right: AiCvRewrite): { rows: CompareRow[]; same: number } {
  const others = new Map(blocks(right).map(block => [block.key, block]));
  const rows: CompareRow[] = [];
  let same = 0;
  for (const block of blocks(left)) {
    const other = others.get(block.key);
    others.delete(block.key);
    if (other && normalized(block.text) === normalized(other.text)) {
      same++;
    } else {
      rows.push({ key: block.key, label: block.label, params: block.params, segments: wordDiff(block.text, other?.text ?? '') });
    }
  }
  for (const block of others.values()) {
    rows.push({ key: block.key, label: block.label, params: block.params, segments: wordDiff('', block.text) });
  }
  return { rows, same };
}

/** Two CV versions of an opportunity side by side (see docs/features.md#cv-profiles), the changes highlighted. */
@Component({
  selector: 'app-cv-version-compare-dialog',
  imports: [DatePipe, FormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'cvVersions.compareTitle' | translate }}</h2>
    <mat-dialog-content>
      <div class="pickers">
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>{{ 'cvVersions.compareLeft' | translate }}</mat-label>
          <mat-select [(ngModel)]="left" (ngModelChange)="load()" data-cv-compare-left>
            @for (version of data.versions; track version.id) {
              <mat-option [value]="version.id">{{ name(version) || ('cvVersions.untitled' | translate) }} · {{ version.createdAt | date:'short' }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>{{ 'cvVersions.compareRight' | translate }}</mat-label>
          <mat-select [(ngModel)]="right" (ngModelChange)="load()" data-cv-compare-right>
            @for (version of data.versions; track version.id) {
              <mat-option [value]="version.id">{{ name(version) || ('cvVersions.untitled' | translate) }} · {{ version.createdAt | date:'short' }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
      </div>
      @if (loading) {
        <mat-spinner diameter="32" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
      } @else if (errorKey) {
        <p class="error" role="alert">{{ errorKey | translate }}</p>
      } @else if (!rows.length) {
        <p data-cv-compare-same>{{ 'cvVersions.compareSame' | translate }}</p>
      } @else {
        @for (row of rows; track row.key) {
          <section class="row" [attr.data-cv-compare-row]="row.key">
            <h3>{{ row.label | translate:row.params }}</h3>
            <div class="sides">
              <p class="diff">
                <span class="cdk-visually-hidden">{{ 'cvVersions.removed' | translate }}</span>
                @for (segment of row.segments; track $index) {
                  @switch (segment.kind) {
                    @case ('removed') { <del>{{ segment.text }}</del> }
                    @case ('same') { <span>{{ segment.text }}</span> }
                  }
                }
              </p>
              <p class="diff">
                <span class="cdk-visually-hidden">{{ 'cvVersions.added' | translate }}</span>
                @for (segment of row.segments; track $index) {
                  @switch (segment.kind) {
                    @case ('added') { <ins>{{ segment.text }}</ins> }
                    @case ('same') { <span>{{ segment.text }}</span> }
                  }
                }
              </p>
            </div>
          </section>
        }
        @if (same) {
          <p class="muted" data-cv-compare-unchanged>{{ 'cvVersions.compareUnchanged' | translate:{ count: same } }}</p>
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: [`
    .pickers { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin: 4px 0 12px; }
    .row { border-top: 1px solid var(--app-border); padding: 8px 0; }
    h3 { margin: 0 0 4px; font-size: .95rem; }
    .sides { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
    .diff { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
    .diff del { color: var(--app-danger); text-decoration: line-through; }
    .diff ins { text-decoration: none; background: color-mix(in srgb, var(--mat-sys-primary) 16%, transparent); border-radius: 2px; }
    .muted { color: var(--app-text-muted); }
    .error { color: var(--app-danger); }
    @media (max-width: 599.98px) { .pickers, .sides { grid-template-columns: minmax(0, 1fr); } }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvVersionCompareDialogComponent implements OnInit {
  readonly data = inject<CvVersionCompareData>(MAT_DIALOG_DATA);
  private readonly service = inject(CvVersionService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  /** Each version's review, once loaded. */
  private readonly reviews = new Map<number, AiCvRewrite>();

  left = this.data.left;
  right = this.data.right;
  loading = false;
  errorKey: string | null = null;
  rows: CompareRow[] = [];
  same = 0;

  ngOnInit(): void {
    this.load();
  }

  name(version: CvVersion): string {
    return version.label || version.wording.headline || '';
  }

  load(): void {
    const review = (id: number): Observable<AiCvRewrite> => {
      const known = this.reviews.get(id);
      return known ? of(known) : this.service.review(this.data.projectId, id).pipe(tap(rewrite => this.reviews.set(id, rewrite)));
    };
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.errorKey = null;
    this.loadSub = forkJoin([review(this.left), review(this.right)]).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ([left, right]) => {
        ({ rows: this.rows, same: this.same } = compareRows(left, right));
        this.loading = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.loading = false;
        this.errorKey = 'cvVersions.loadError';
        this.changes.markForCheck();
      }
    });
  }
}
