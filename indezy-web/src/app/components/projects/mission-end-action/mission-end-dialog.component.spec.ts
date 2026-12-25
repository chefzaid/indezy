import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNativeDateAdapter, MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { of, Subject } from 'rxjs';

import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MissionEndDialogComponent } from './mission-end-dialog.component';

describe('MissionEndDialogComponent', () => {
  function create(startDate?: string, written?: { endedOn: string; reason: string }) {
    const backdrop$ = new Subject<MouseEvent>();
    const keydown$ = new Subject<KeyboardEvent>();
    const afterClosed$ = new Subject<unknown>();
    const dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      close: jasmine.createSpy('close'),
      backdropClick: () => backdrop$.asObservable(),
      keydownEvents: () => keydown$.asObservable(),
      afterClosed: () => afterClosed$.asObservable(),
      disableClose: false
    }) as MatDialogRef<MissionEndDialogComponent>;
    const confirmDialog = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [MissionEndDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        provideNativeDateAdapter(),
        { provide: MatDialogRef, useValue: dialogRef },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: MAT_DIALOG_DATA, useValue: { role: 'Développeur Java', startDate, written } }
      ]
    });
    const fixture = TestBed.createComponent(MissionEndDialogComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, close: dialogRef.close as jasmine.Spy, backdrop$, confirmDialog };
  }

  it('ends today by default and needs a reason that says something', () => {
    const { component, close } = create('2026-01-05');

    expect((component.form.value.endedOn as Date).toDateString()).toBe(new Date().toDateString());
    component.form.patchValue({ reason: '   ' });
    component.confirm();
    expect(close).not.toHaveBeenCalled();

    component.form.patchValue({ endedOn: new Date(2026, 9, 31), reason: '  The client cut the budget ' });
    component.confirm();
    expect(close).toHaveBeenCalledWith({ endedOn: '2026-10-31', reason: 'The client cut the budget' });
  });

  it('shows again what was written before a save that failed', () => {
    const { component, close } = create('2026-01-05', { endedOn: '2026-10-31', reason: 'The client cut the budget' });

    expect(component.form.value.endedOn).toEqual(new Date(2026, 9, 31));
    expect(component.form.value.reason).toBe('The client cut the budget');
    component.confirm();
    expect(close).toHaveBeenCalledWith({ endedOn: '2026-10-31', reason: 'The client cut the budget' });
  });

  it('does not end a mission before it starts', () => {
    const { component, close } = create('2026-01-05');

    expect(component.minDate).toEqual(new Date(2026, 0, 5));
    component.form.patchValue({ endedOn: new Date(2025, 11, 31), reason: 'Too early' });
    expect(component.form.get('endedOn')!.hasError('matDatepickerMin')).toBeTrue();
    component.confirm();
    expect(close).not.toHaveBeenCalled();
  });

  it('closes immediately on backdrop when pristine, and asks when dirty or prefilled with written data', () => {
    const clean = create('2026-01-05');
    clean.backdrop$.next(new MouseEvent('click'));
    expect(clean.confirmDialog.confirm).not.toHaveBeenCalled();
    expect(clean.close).toHaveBeenCalledTimes(1);

    clean.component.form.markAsDirty();
    clean.backdrop$.next(new MouseEvent('click'));
    expect(clean.confirmDialog.confirm).toHaveBeenCalledTimes(1);

    TestBed.resetTestingModule();
    const retry = create('2026-01-05', { endedOn: '2026-10-31', reason: 'Done' });
    retry.backdrop$.next(new MouseEvent('click'));
    expect(retry.confirmDialog.confirm).toHaveBeenCalledTimes(1);
  });
});
