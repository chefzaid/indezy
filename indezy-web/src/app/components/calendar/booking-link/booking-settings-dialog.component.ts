import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormArray, FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

import { BookingSettings, BookingWindow, WEEKDAYS, Weekday } from '../../../models';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

/** The booking link's settings: on or off, its title, optional meeting location, duration/buffer/notice, and weekly hours (supporting split ranges per day). */
@Component({
  selector: 'app-booking-settings-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule, MatSelectModule,
    MatSlideToggleModule, MatTooltipModule, TranslateModule],
  templateUrl: './booking-settings-dialog.component.html',
  styleUrls: ['./booking-settings-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class BookingSettingsDialogComponent {
  private readonly settings = inject<BookingSettings>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<BookingSettingsDialogComponent, BookingSettings>);

  constructor() {
    // A click beside the window or Escape asks before losing what was typed.
    askBeforeClosing(this.dialogRef, () => this.form.dirty);
  }

  private readonly fb = inject(FormBuilder);
  readonly durations = [15, 30, 45, 60];
  readonly buffers = [0, 10, 15, 30];
  readonly notices = [0, 4, 12, 24, 48];
  readonly horizons = [7, 14, 21, 30, 60];
  readonly maxRangesPerDay = 4;

  readonly form = this.fb.nonNullable.group({
    enabled: [this.settings.enabled],
    title: [this.settings.title || '', [Validators.required, Validators.maxLength(100)]],
    location: [this.settings.location ?? '', [Validators.maxLength(255)]],
    durationMinutes: [this.settings.durationMinutes],
    bufferMinutes: [this.settings.bufferMinutes],
    minNoticeHours: [this.settings.minNoticeHours],
    maxDaysAhead: [this.settings.maxDaysAhead],
    days: this.fb.array(WEEKDAYS.map(day => {
      const existing = this.settings.windows
        .filter(item => item.dayOfWeek === day)
        .sort((a, b) => a.start.localeCompare(b.start));
      const ranges = existing.length
        ? existing.map(w => this.rangeGroup(w.start.substring(0, 5), w.end.substring(0, 5)))
        : [this.rangeGroup('09:00', '18:00')];
      return this.fb.nonNullable.group({
        day: [day as Weekday],
        open: [existing.length > 0],
        ranges: this.fb.array(ranges)
      });
    }))
  });
  /** Which rule the hours break, if any. */
  hoursError: 'order' | 'overlap' | 'none' | null = null;

  get days(): FormArray<FormGroup> {
    return this.form.controls.days as unknown as FormArray<FormGroup>;
  }

  rangesOf(dayIndex: number): FormArray<FormGroup> {
    return this.days.at(dayIndex).get('ranges') as FormArray<FormGroup>;
  }

  addRange(dayIndex: number): void {
    const ranges = this.rangesOf(dayIndex);
    if (ranges.length >= this.maxRangesPerDay) {
      return;
    }
    const lastEnd = String(ranges.at(ranges.length - 1)?.get('end')?.value ?? '12:00');
    const nextStart = lastEnd <= '13:00' ? '14:00' : '18:00';
    const nextEnd = lastEnd <= '13:00' ? '18:00' : '20:00';
    ranges.push(this.rangeGroup(nextStart, nextEnd));
    this.form.markAsDirty();
  }

  removeRange(dayIndex: number, rangeIndex: number): void {
    const ranges = this.rangesOf(dayIndex);
    if (ranges.length <= 1) {
      return;
    }
    ranges.removeAt(rangeIndex);
    this.form.markAsDirty();
  }

  private rangeGroup(start: string, end: string): FormGroup {
    return this.fb.nonNullable.group({ start: [start], end: [end] });
  }

  save(): void {
    const value = this.form.getRawValue();
    const windows: BookingWindow[] = [];
    let hasOrderError = false;
    let hasOverlapError = false;
    for (const day of value.days) {
      if (!day.open) {
        continue;
      }
      const dayRanges = (day.ranges as { start: string; end: string }[]);
      for (const range of dayRanges) {
        if (!range.start || !range.end || range.start >= range.end) {
          hasOrderError = true;
        }
      }
      const sorted = [...dayRanges].sort((a, b) => a.start.localeCompare(b.start));
      for (let i = 1; i < sorted.length; i++) {
        if (sorted[i - 1].end > sorted[i].start) {
          hasOverlapError = true;
        }
      }
      for (const range of sorted) {
        windows.push({ dayOfWeek: day.day, start: range.start, end: range.end });
      }
    }
    this.hoursError = hasOrderError ? 'order' :
      hasOverlapError ? 'overlap' :
        value.enabled && windows.length === 0 ? 'none' : null;
    if (this.form.invalid || this.hoursError) {
      this.form.markAllAsTouched();
      return;
    }
    const location = value.location.trim();
    const result: BookingSettings = {
      enabled: value.enabled,
      title: value.title.trim(),
      durationMinutes: value.durationMinutes,
      bufferMinutes: value.bufferMinutes,
      minNoticeHours: value.minNoticeHours,
      maxDaysAhead: value.maxDaysAhead,
      windows,
      ...(location ? { location } : { location: null })
    };
    this.dialogRef.close(result);
  }
}
