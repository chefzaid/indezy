import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';

import { BookingSettings } from '../../../models';
import { BookingSettingsDialogComponent } from './booking-settings-dialog.component';

describe('BookingSettingsDialogComponent', () => {
  let close: jasmine.Spy;

  function create(settings: BookingSettings): BookingSettingsDialogComponent {
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [BookingSettingsDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: MAT_DIALOG_DATA, useValue: settings }, { provide: MatDialogRef, useValue: { close } }]
    });
    const fixture = TestBed.createComponent(BookingSettingsDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  const settings: BookingSettings = { enabled: true, title: 'Call', durationMinutes: 30, bufferMinutes: 15, minNoticeHours: 24,
    maxDaysAhead: 21, windows: [{ dayOfWeek: 'TUESDAY', start: '09:30:00', end: '12:00:00' }] };

  it('opens with the saved hours and gives back the open days, split ranges and location', () => {
    const dialog = create(settings);
    expect(dialog.days.length).toBe(7);
    expect(dialog.days.at(1).getRawValue()).toEqual({ day: 'TUESDAY', open: true, ranges: [{ start: '09:30', end: '12:00' }] });
    expect(dialog.days.at(0).getRawValue()).toEqual({ day: 'MONDAY', open: false, ranges: [{ start: '09:00', end: '18:00' }] });

    dialog.days.at(0).patchValue({ open: true });
    dialog.rangesOf(0).at(0).patchValue({ start: '14:00', end: '18:00' });
    dialog.addRange(1);
    dialog.form.patchValue({ title: '  Intro call ', location: ' https://meet.example/abc ', durationMinutes: 45 });
    dialog.save();
    expect(close).toHaveBeenCalledWith({
      enabled: true, title: 'Intro call', location: 'https://meet.example/abc', durationMinutes: 45, bufferMinutes: 15, minNoticeHours: 24,
      maxDaysAhead: 21, windows: [
        { dayOfWeek: 'MONDAY', start: '14:00', end: '18:00' },
        { dayOfWeek: 'TUESDAY', start: '09:30', end: '12:00' },
        { dayOfWeek: 'TUESDAY', start: '14:00', end: '18:00' }
      ]
    });
  });

  it('refuses hours ending before they start, overlapping ranges, no open day while on, and no title', () => {
    const dialog = create(settings);
    dialog.rangesOf(1).at(0).patchValue({ end: '09:00' });
    dialog.save();
    expect(dialog.hoursError).toBe('order');
    dialog.rangesOf(1).at(0).patchValue({ start: '09:00', end: '12:00' });
    dialog.addRange(1);
    dialog.rangesOf(1).at(1).patchValue({ start: '11:00', end: '15:00' });
    dialog.save();
    expect(dialog.hoursError).toBe('overlap');
    dialog.removeRange(1, 1);
    dialog.days.at(1).patchValue({ open: false });
    dialog.save();
    expect(dialog.hoursError).toBe('none');
    dialog.form.patchValue({ enabled: false, title: ' ' });
    dialog.form.controls.title.setValue('');
    dialog.save();
    expect(dialog.hoursError).toBeNull();
    expect(close).not.toHaveBeenCalled();
    dialog.form.controls.title.setValue('Off for now');
    dialog.save();
    expect(close).toHaveBeenCalledWith(jasmine.objectContaining({ enabled: false, windows: [] }));
  });

  it('starts from an empty title', () => {
    expect(create({ ...settings, title: '' }).form.controls.title.value).toBe('');
  });

  it('sorts existing windows, caps split ranges at maxRangesPerDay, picks evening slot after 13:00, and keeps at least one range', () => {
    const multi: BookingSettings = {
      ...settings,
      windows: [
        { dayOfWeek: 'TUESDAY', start: '14:00:00', end: '16:00:00' },
        { dayOfWeek: 'TUESDAY', start: '09:00:00', end: '11:00:00' }
      ]
    };
    const dialog = create(multi);
    expect(dialog.rangesOf(1).length).toBe(2);
    expect(dialog.rangesOf(1).at(0).get('start')?.value).toBe('09:00');

    // Adding a range after 16:00 (> 13:00) defaults to 18:00–20:00, capped at maxRangesPerDay (4)
    dialog.addRange(1);
    expect(dialog.rangesOf(1).at(2).value).toEqual({ start: '18:00', end: '20:00' });
    dialog.addRange(1);
    dialog.addRange(1); // capped at 4
    expect(dialog.rangesOf(1).length).toBe(4);

    // Removing down to 1 range leaves the last range intact
    dialog.removeRange(0, 0);
    expect(dialog.rangesOf(0).length).toBe(1);
  });
});
