import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, Input, OnChanges, ViewChild, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { A11yModule } from '@angular/cdk/a11y';
import { OverlayModule, ConnectedPosition } from '@angular/cdk/overlay';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { ActivityDay, ActivityItem } from '../../../models';
import { Season } from '../../../models/season.models';
import { currentLanguage, fromIsoDate, getAppLocale, getSavedLanguage, toIsoDate } from '../../locale/app-locale';

/** A day of the heatmap: its date, how much happened and what. */
export interface HeatmapCell {
  date: string;
  parsedDate: Date;
  count: number;
  intensity: number;
  ariaLabel: string;
  opportunities: number;
  interviews: number;
  interactions: number;
  notes: number;
  items: ActivityItem[];
  /** Its column (week) and row (0 for Monday). */
  week: number;
  weekday: number;
}

/** A month's name above the week it starts in. */
export interface MonthLabel {
  week: number;
  name: string;
}

export type HeatmapRange = 'rolling' | 'season' | number;

/**
 * GitHub-style activity heatmap: a column per week (Monday to Sunday) over the last year (or a chosen calendar year
 * or season), each day shaded by how many opportunities, interview steps, contact exchanges, and notes happened.
 */
@Component({
  selector: 'app-activity-heatmap',
  imports: [TranslateModule, DatePipe, FormsModule, RouterLink, OverlayModule, A11yModule, MatIconModule],
  templateUrl: './activity-heatmap.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['./activity-heatmap.component.scss']
})
export class ActivityHeatmapComponent implements OnChanges {
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    this.translate.onLangChange.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (this.cells.length > 0) {
        this.rebuild();
        this.changes.markForCheck();
      }
    });
  }

  @Input() activity: ActivityDay[] = [];
  /** The last day shown; today by default. */
  @Input() today: Date | null = null;
  /** Optional currently selected season, enabling a "Current season" range option. */
  @Input() season: Season | null = null;
  @ViewChild('scroller') scroller?: ElementRef<HTMLElement>;

  selectedRange: HeatmapRange = 'rolling';
  availableYears: number[] = [];

  weeks: HeatmapCell[][] = [];
  cells: HeatmapCell[] = [];
  months: MonthLabel[] = [];
  weekdays: string[] = [];
  total = 0;
  activeDays = 0;
  longestStreak = 0;
  busiest: HeatmapCell | null = null;
  /** The day whose card shows, and whether it stays open. */
  shown: HeatmapCell | null = null;
  shownOrigin: HTMLElement | null = null;
  pinned = false;
  /** The day that takes the focus when tabbing into the grid. */
  focusDate = '';

  readonly positions: ConnectedPosition[] = [
    { originX: 'center', originY: 'top', overlayX: 'center', overlayY: 'bottom', offsetY: -10 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -10 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -10 },
    { originX: 'center', originY: 'bottom', overlayX: 'center', overlayY: 'top', offsetY: 10 },
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 10 },
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 10 },
    { originX: 'end', originY: 'center', overlayX: 'start', overlayY: 'center', offsetX: 10 },
    { originX: 'start', originY: 'center', overlayX: 'end', overlayY: 'center', offsetX: -10 }
  ];

  ngOnChanges(): void {
    this.updateAvailableYears();
    if (this.selectedRange === 'season' && !this.season) {
      this.selectedRange = 'rolling';
    }
    this.rebuild();
    this.focusDate = this.cells.at(-1)!.date;
    this.close();
    // The latest weeks show first on a narrow screen.
    setTimeout(() => {
      const scroller = this.scroller?.nativeElement;
      if (scroller) {
        scroller.scrollLeft = scroller.scrollWidth;
      }
    });
  }

  setRange(range: HeatmapRange): void {
    this.selectedRange = range;
    this.rebuild();
    this.focusDate = this.cells.at(-1)!.date;
    this.close();
  }

  private updateAvailableYears(): void {
    const refYear = (this.today ?? new Date()).getFullYear();
    const years = new Set<number>([refYear]);
    for (const day of this.activity ?? []) {
      const year = Number(day.date?.slice(0, 4));
      if (Number.isInteger(year) && year >= 2000 && year <= refYear) {
        years.add(year);
      }
    }
    this.availableYears = Array.from(years).sort((a, b) => b - a);
  }

  private rebuild(): void {
    const ref = this.today ?? new Date();
    const { start, end } = this.rangeBounds(ref);
    this.weeks = this.buildWeeksInRange(this.activity ?? [], start, end);
    this.cells = this.weeks.flat();
    this.months = this.monthLabels(this.weeks);
    this.weekdays = this.weekdayNames();
    this.summarize();
  }

  private rangeBounds(today: Date): { start: Date; end: Date } {
    const refEnd = this.atMidnight(today);
    if (this.selectedRange === 'season' && this.season) {
      const seasonStart = fromIsoDate(this.season.startDate) ?? this.addDays(refEnd, -364);
      const seasonEnd = this.season.endDate ? (fromIsoDate(this.season.endDate) ?? refEnd) : refEnd;
      const cappedEnd = seasonEnd.getTime() < refEnd.getTime() ? seasonEnd : refEnd;
      const safeStart = seasonStart.getTime() <= cappedEnd.getTime() ? seasonStart : cappedEnd;
      return { start: this.startOfWeek(safeStart), end: cappedEnd };
    }
    if (typeof this.selectedRange === 'number') {
      const yearStart = new Date(this.selectedRange, 0, 1);
      const yearEnd = this.selectedRange === refEnd.getFullYear() ? refEnd : new Date(this.selectedRange, 11, 31);
      return { start: this.startOfWeek(yearStart), end: yearEnd };
    }
    return { start: this.startOfWeek(this.addDays(refEnd, -364)), end: refEnd };
  }

  /** Builds ~53 week-columns of daily cells ending at {@code today} (exact 365-day rolling window aligned to Monday). */
  buildWeeks(activity: ActivityDay[], today: Date): HeatmapCell[][] {
    const end = this.atMidnight(today);
    const start = this.startOfWeek(this.addDays(end, -364));
    return this.buildWeeksInRange(activity, start, end);
  }

  private buildWeeksInRange(activity: ActivityDay[], start: Date, end: Date): HeatmapCell[][] {
    const byDate = new Map(activity.map(day => [day.date, day]));
    const dateFormat = new Intl.DateTimeFormat(this.locale(), { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });

    const weeks: HeatmapCell[][] = [];
    let week: HeatmapCell[] = [];
    for (let day = start; day <= end; day = this.addDays(day, 1)) {
      const iso = toIsoDate(day);
      const parsedDate = new Date(day.getFullYear(), day.getMonth(), day.getDate());
      const found = byDate.get(iso);
      const count = found?.count ?? 0;
      week.push({
        date: iso,
        parsedDate,
        count,
        intensity: this.intensity(count),
        ariaLabel: `${dateFormat.format(parsedDate)}: ${this.activities(count)}`,
        opportunities: found?.opportunities ?? 0,
        interviews: found?.interviews ?? 0,
        interactions: found?.interactions ?? 0,
        notes: found?.notes ?? 0,
        items: found?.items ?? [],
        week: weeks.length,
        weekday: (day.getDay() + 6) % 7
      });
      if (day.getDay() === 0) {
        weeks.push(week);
        week = [];
      }
    }
    if (week.length > 0) {
      weeks.push(week);
    }
    return weeks;
  }

  /** Maps a count to a 0–4 shading level. */
  intensity(count: number): number {
    if (count <= 0) { return 0; }
    if (count <= 2) { return 1; }
    if (count <= 4) { return 2; }
    if (count <= 6) { return 3; }
    return 4;
  }

  /** The month names, each over the first week that holds its first day, two weeks apart at least. */
  monthLabels(weeks: HeatmapCell[][]): MonthLabel[] {
    const format = new Intl.DateTimeFormat(this.locale(), { month: 'short' });
    const labels: MonthLabel[] = [];
    weeks.forEach((week, index) => {
      const first = week.find(cell => cell.date.endsWith('-01'));
      if (first && (labels.length === 0 || index - labels.at(-1)!.week >= 2)) {
        labels.push({ week: index, name: format.format(this.parse(first.date)) });
      }
    });
    return labels;
  }

  /** Monday, Wednesday and Friday by their short names; the other rows unlabelled, as on GitHub. */
  weekdayNames(): string[] {
    const format = new Intl.DateTimeFormat(this.locale(), { weekday: 'short' });
    const monday = new Date(2024, 0, 1);
    return [0, 1, 2, 3, 4, 5, 6].map(offset => offset % 2 === 0 && offset < 6 ? format.format(this.addDays(monday, offset)) : '');
  }

  /** What a screen reader reads for the day. */
  label(cell: HeatmapCell): string {
    return cell.ariaLabel;
  }

  /** "No activity", "1 activity", "3 activities". */
  activities(count: number): string {
    return count === 0 ? this.translate.instant('dashboard.heatmap.noActivity') : this.counted(count, 'activity', 'activities');
  }

  /** "2 opportunities · 1 interview · 1 exchange · 1 note", leaving out what did not happen. */
  split(cell: HeatmapCell): string {
    return [
      cell.opportunities ? this.counted(cell.opportunities, 'opportunity', 'opportunities') : '',
      cell.interviews ? this.counted(cell.interviews, 'interview', 'interviews') : '',
      cell.interactions ? this.counted(cell.interactions, 'interaction', 'interactions') : '',
      cell.notes ? this.counted(cell.notes, 'note', 'notes') : ''
    ].filter(Boolean).join(' · ');
  }

  /** A count with its noun, singular or plural. */
  counted(count: number, one: string, many: string): string {
    return this.translate.instant(`dashboard.heatmap.${count === 1 ? one : many}`, { count });
  }

  /** Shows the day's card on hover or focus, unless another one is kept open. */
  preview(cell: HeatmapCell, element: HTMLElement): void {
    if (!this.pinned) {
      this.shown = cell;
      this.shownOrigin = element;
    }
  }

  /** Hides a previewed card when the pointer or the focus leaves its day. */
  leave(cell: HeatmapCell): void {
    if (!this.pinned && this.shown === cell) {
      this.shown = null;
      this.shownOrigin = null;
    }
  }

  /** Keeps the day's card open, or closes it when it was. */
  toggle(cell: HeatmapCell, element: HTMLElement): void {
    if (this.pinned && this.shown === cell) {
      this.close();
      return;
    }
    this.shown = cell;
    this.shownOrigin = element;
    this.pinned = true;
    this.focusDate = cell.date;
  }

  close(): void {
    this.shown = null;
    this.shownOrigin = null;
    this.pinned = false;
    this.changes.markForCheck();
  }

  /** Escape closes the card and gives the focus back to its day. */
  closeAndFocus(): void {
    const date = this.shown?.date;
    this.close();
    this.changes.markForCheck();
    if (date) {
      this.focus(date);
    }
  }

  /** The arrows move a day up or down, a week left or right; Home and End go to the first and last day. */
  onKeydown(event: KeyboardEvent, cell: HeatmapCell): void {
    const index = this.cells.indexOf(cell);
    const moves: Record<string, number> = { ArrowUp: -1, ArrowDown: 1, ArrowLeft: -7, ArrowRight: 7 };
    let target: number | null = null;
    if (event.key in moves) {
      target = index + moves[event.key];
    } else if (event.key === 'Home') {
      target = 0;
    } else if (event.key === 'End') {
      target = this.cells.length - 1;
    } else if (event.key === 'Escape' && this.shown) {
      event.preventDefault();
      this.closeAndFocus();
      return;
    }
    if (target === null) {
      return;
    }
    event.preventDefault();
    const next = this.cells[Math.min(this.cells.length - 1, Math.max(0, target))];
    this.close();
    this.focusDate = next.date;
    this.focus(next.date);
  }

  /** A day of the card's list, by its kind. */
  icon(item: ActivityItem): string {
    switch (item.kind) {
      case 'OPPORTUNITY': return 'work_outline';
      case 'INTERACTION': return 'forum';
      case 'NOTE': return 'sticky_note_2';
      default: return 'event';
    }
  }

  private focus(date: string): void {
    this.host.nativeElement.querySelector<HTMLElement>(`[data-heatmap-day="${date}"]`)?.focus();
  }

  /** The total, the days with activity, the longest run of active days, and the busiest day. */
  private summarize(): void {
    this.total = this.cells.reduce((sum, cell) => sum + cell.count, 0);
    this.activeDays = this.cells.filter(cell => cell.count > 0).length;
    let run = 0;
    this.longestStreak = 0;
    this.busiest = null;
    for (const cell of this.cells) {
      run = cell.count > 0 ? run + 1 : 0;
      this.longestStreak = Math.max(this.longestStreak, run);
      if (cell.count > 0 && (!this.busiest || cell.count > this.busiest.count)) {
        this.busiest = cell;
      }
    }
  }

  private locale(): string {
    return getAppLocale(currentLanguage(this.translate, getSavedLanguage()));
  }

  /** A local date from its ISO day, without the time zone shifting it. */
  parse(iso: string): Date {
    const [year, month, day] = iso.split('-').map(Number);
    return new Date(year, month - 1, day);
  }

  private atMidnight(date: Date): Date {
    return new Date(date.getFullYear(), date.getMonth(), date.getDate());
  }

  private addDays(date: Date, days: number): Date {
    const result = new Date(date);
    result.setDate(result.getDate() + days);
    return result;
  }

  /** Backs up to the Monday on or before the given date. */
  private startOfWeek(date: Date): Date {
    const result = this.atMidnight(date);
    const offset = (result.getDay() + 6) % 7; // days since Monday
    return this.addDays(result, -offset);
  }
}
