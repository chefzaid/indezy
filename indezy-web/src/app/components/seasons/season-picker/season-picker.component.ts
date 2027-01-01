import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, EventEmitter, Input, OnChanges, OnInit, Output, SimpleChanges, ChangeDetectionStrategy, LOCALE_ID, inject } from '@angular/core';
import { formatDate } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { MatSelectModule } from '@angular/material/select';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ALL_SEASONS, SeasonSelection, SeasonService } from '../../../services/season/season.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { Season } from '../../../models/season.models';
import { SeasonDialogComponent, SeasonDialogData } from '../season-dialog/season-dialog.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { resolvedLocale, toIsoDate } from '../../../shared/locale/app-locale';
import { countKey } from '../../../shared/utils/count-key';

/**
 * Chooses which job-hunting season the dashboard shows ("all seasons" included) and manages
 * seasons: start a new one, edit, close or delete the selected one. The choice is remembered.
 */
@Component({
  selector: 'app-season-picker',
  imports: [
    MatSelectModule,
    MatFormFieldModule,
    MatButtonModule,
    MatIconModule,
    MatMenuModule,
    MatTooltipModule,
    TranslateModule
  ],
  templateUrl: './season-picker.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./season-picker.component.scss']
})
export class SeasonPickerComponent implements OnInit, OnChanges {
  @Input({ required: true }) freelanceId!: number;
  @Input() defaultTargetDailyRate: number | null = null;
  /** The selected season, or null for every season. Emitted once seasons are loaded, then on change. */
  @Output() readonly selectionChange = new EventEmitter<Season | null>();

  readonly ALL = ALL_SEASONS;
  readonly countKey = countKey;
  seasons: Season[] = [];
  selection: SeasonSelection = ALL_SEASONS;
  loaded = false;

  private readonly locale = inject(LOCALE_ID);
  private readonly translate = inject(TranslateService, { optional: true });
  private readonly destroyRef = inject(DestroyRef);
  private reloadSub?: Subscription;
  saving = false;

  constructor(
    private readonly seasonService: SeasonService,
    private readonly notificationService: NotificationService,
    private readonly dialog: MatDialog,
    private readonly confirmDialog: ConfirmDialogService
  ) {}

  ngOnInit(): void {
    this.reload(SeasonService.readSavedSelection());
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['freelanceId'] && !changes['freelanceId'].firstChange) {
      this.reload(SeasonService.readSavedSelection());
    }
  }

  get selectedSeason(): Season | null {
    return this.seasons.find(season => season.id === this.selection) ?? null;
  }

  select(selection: SeasonSelection): void {
    this.selection = selection;
    SeasonService.saveSelection(selection);
    this.selectionChange.emit(this.selectedSeason);
  }

  openNewSeason(): void {
    this.openDialog({ freelanceId: this.freelanceId, defaultTargetDailyRate: this.defaultTargetDailyRate });
  }

  editSelected(): void {
    const season = this.selectedSeason;
    if (season) {
      this.openDialog({ freelanceId: this.freelanceId, season });
    }
  }

  /** Whether the selected season can be closed (running now, with or without a future end date). */
  canClose(season: Season): boolean {
    return !!season.active;
  }

  /** Whether the selected season is closed and can be reopened as an ongoing season. */
  canReopen(season: Season): boolean {
    const today = toIsoDate(new Date())!;
    return !season.active && (!!season.closed || (!!season.endDate && season.startDate <= today));
  }

  /**
   * Ends the running season: it stops yesterday, so opportunities created from today on no longer
   * join it (a season that started today ends today and is marked closed). Its dashboard stays available.
   */
  closeSelected(): void {
    const season = this.selectedSeason;
    if (!season?.id || this.saving) {
      return;
    }
    this.confirmDialog.confirm({
      titleKey: 'seasons.closeTitle',
      messageKey: 'seasons.closeConfirm',
      messageParams: { name: season.name },
      confirmKey: 'seasons.close'
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.saving) {
        return;
      }
      this.saving = true;
      const yesterday = new Date();
      yesterday.setDate(yesterday.getDate() - 1);
      const lastDay = toIsoDate(yesterday)!;
      const endDate = lastDay < season.startDate ? season.startDate : lastDay;
      this.seasonService.update(season.id!, { ...season, endDate, closed: true }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.saving = false;
          this.notificationService.success('seasons.closedSuccess');
          this.reload(String(season.id));
        },
        error: (error: HttpErrorResponse) => {
          this.saving = false;
          // Changed meanwhile elsewhere: said so, and the seasons read again as saved.
          if (error.status === 409) {
            this.notificationService.error('errors.recordChangedMeanwhile', 8000);
            this.reload(String(season.id));
          } else {
            this.notificationService.error('seasons.saveError');
          }
        }
      });
    });
  }

  /** Reopens a closed season by clearing its end date and closed flag. */
  reopenSelected(): void {
    const season = this.selectedSeason;
    if (!season?.id || this.saving) {
      return;
    }
    this.saving = true;
    this.seasonService.update(season.id, { ...season, endDate: null, closed: false }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.saving = false;
        this.notificationService.success('seasons.reopenedSuccess');
        this.reload(String(season.id));
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (error.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile', 8000);
          this.reload(String(season.id));
        } else {
          this.notificationService.error('seasons.saveError');
        }
      }
    });
  }

  deleteSelected(): void {
    const season = this.selectedSeason;
    if (!season?.id || this.saving) {
      return;
    }
    const count = season.projectCount ?? 0;
    this.confirmDialog.confirm({
      titleKey: 'seasons.deleteTitle',
      messageKey: count > 0 ? countKey('seasons.deleteConfirmWithCount', count) : 'seasons.deleteConfirm',
      messageParams: count > 0 ? { name: season.name, count } : { name: season.name },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.saving = true;
      this.seasonService.delete(season.id!).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.saving = false;
          this.notificationService.success('seasons.deletedSuccess');
          this.reload(ALL_SEASONS);
        },
        error: () => {
          this.saving = false;
          this.notificationService.error('seasons.deleteError');
        }
      });
    });
  }

  /** "12 Sep 2026 – now" style range for a season. */
  formatRange(season: Season): string {
    const locale = resolvedLocale(this.translate, this.locale);
    const start = formatDate(season.startDate, 'mediumDate', locale);
    return season.endDate ? `${start} – ${formatDate(season.endDate, 'mediumDate', locale)}` : start;
  }

  private openDialog(data: SeasonDialogData): void {
    this.dialog.open(SeasonDialogComponent, { data, width: '520px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((saved?: Season) => {
        if (saved?.id) {
          this.reload(String(saved.id));
        }
      });
  }

  private reload(preferred: string | null): void {
    this.reloadSub?.unsubscribe();
    this.reloadSub = this.seasonService.getByFreelanceId(this.freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: seasons => {
        this.seasons = seasons;
        this.loaded = true;
        this.select(SeasonService.pickInitialSelection(seasons, preferred));
      },
      error: () => {
        this.seasons = [];
        this.loaded = true;
        this.notificationService.error('seasons.loadError');
        this.select(ALL_SEASONS);
      }
    });
  }
}
