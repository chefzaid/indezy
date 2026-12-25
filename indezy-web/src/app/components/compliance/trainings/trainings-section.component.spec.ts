import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { Training } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { TrainingService } from '../../../services/training/training.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { TrainingDialogComponent } from '../training-dialog/training-dialog.component';
import { TrainingsSectionComponent } from './trainings-section.component';

describe('TrainingsSectionComponent', () => {
  const cka: Training = { id: 1, title: 'CKA', provider: 'Linux Foundation', startsOn: '2026-11-16', endsOn: '2026-11-18', hours: 21,
    cost: 1800, certification: 'CKA', certificationExpiresOn: '2028-11-18', certificationValidity: 'VALID', fund: 'FIF_PL',
    fundingStatus: 'TO_REQUEST', fundingDeadline: '2026-11-20', fundingDue: true, fundedAmount: 900 };
  let fixture: ComponentFixture<TrainingsSectionComponent>;
  let trainings: jasmine.SpyObj<TrainingService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;

  function create(list: Training[] | Error = [cka]): HTMLElement {
    trainings = jasmine.createSpyObj('TrainingService', ['list', 'create', 'update', 'delete']);
    trainings.list.and.returnValue(list instanceof Error ? throwError(() => list) : of(list));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'errorWithAction']);
    notifications.errorWithAction.and.returnValue(of(undefined));
    TestBed.configureTestingModule({
      imports: [TrainingsSectionComponent, TranslateModule.forRoot()],
      providers: [{ provide: TrainingService, useValue: trainings }, { provide: ConfirmDialogService, useValue: confirm },
        { provide: NotificationService, useValue: notifications }]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    fixture = TestBed.createComponent(TrainingsSectionComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  const answer = (details: unknown) => dialog.open.and.returnValue({ afterClosed: () => of(details) } as never);

  it('lists each training with its certification, its funding due soon and its validity', () => {
    const element = create();
    expect(element.querySelector('[data-training="1"] h3')?.textContent).toContain('CKA · Linux Foundation');
    expect(element.querySelector('[data-training-funding]')?.classList).toContain('due');
    expect(element.querySelector('[data-training-validity]')?.classList).toContain('validity-VALID');
  });

  it('records, changes and deletes a training once confirmed', () => {
    create([]);
    const component = fixture.componentInstance;
    answer({ title: 'Scrum' });
    trainings.create.and.returnValue(of({ id: 2, title: 'Scrum', fundingDue: false }));
    component.add();
    expect(dialog.open).toHaveBeenCalledWith(TrainingDialogComponent, jasmine.objectContaining({ data: null }));
    expect(component.trainings.map(training => training.id)).toEqual([2]);

    answer({ title: 'Scrum Master' });
    trainings.update.and.returnValue(of({ id: 2, title: 'Scrum Master', fundingDue: false }));
    component.edit(component.trainings[0]);
    expect(trainings.update).toHaveBeenCalledWith(2, { title: 'Scrum Master' });
    expect(component.trainings[0].title).toBe('Scrum Master');

    confirm.confirm.and.returnValue(of(false));
    component.remove(component.trainings[0]);
    expect(trainings.delete).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    trainings.delete.and.returnValue(of(undefined));
    component.remove(component.trainings[0]);
    expect(component.trainings).toEqual([]);
  });

  it('keeps the list when the dialog is cancelled, and says when a call fails', () => {
    create(new Error('down'));
    expect(notifications.error).toHaveBeenCalledWith('trainings.loadError');
    const component = fixture.componentInstance;
    answer(undefined);
    component.add();
    expect(trainings.create).not.toHaveBeenCalled();
    // Not saved, the dialog opens again with what was written (closed the second time), on the training changed.
    let opened = 0;
    const once = (details: unknown) => {
      opened = 0;
      dialog.open.and.callFake(() => ({ afterClosed: () => of(++opened === 1 ? details : undefined) }) as never);
    };
    once({ title: 'X' });
    trainings.create.and.returnValue(throwError(() => new Error('down')));
    component.add();
    expect(opened).toBe(2);
    expect(dialog.open.calls.mostRecent().args[1]!.data).toEqual(jasmine.objectContaining({ title: 'X' }));
    once({ title: 'Y2', provider: null });
    trainings.update.and.returnValue(throwError(() => new Error('down')));
    component.edit({ id: 9, title: 'Y', provider: 'Orsys', fundingDue: false });
    expect(notifications.error).toHaveBeenCalledWith('trainings.saveError');
    expect(dialog.open.calls.mostRecent().args[1]!.data).toEqual(jasmine.objectContaining({ id: 9, title: 'Y2', provider: null }));
    expect(trainings.update).toHaveBeenCalledTimes(1);
    confirm.confirm.and.returnValue(of(true));
    trainings.delete.and.returnValue(throwError(() => new Error('down')));
    component.remove({ id: 9, title: 'Y', fundingDue: false });
    expect(notifications.error).toHaveBeenCalledWith('trainings.deleteError');
  });

  it('forwards optimistic-lock version, preserves sibling rows on update, and reloads on 409 conflict', () => {
    const second: Training = { id: 2, title: 'AWS', fundingDue: false, version: 3 };
    create([cka, second]);
    const component = fixture.componentInstance;

    answer({ title: 'AWS Pro' });
    trainings.update.and.returnValue(of({ ...second, title: 'AWS Pro', version: 4 }));
    component.edit(second);
    expect(trainings.update).toHaveBeenCalledWith(2, { title: 'AWS Pro', version: 3 });
    expect(component.trainings.map(t => t.title)).toEqual(['CKA', 'AWS Pro']);

    answer({ title: 'AWS Stale' });
    trainings.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    trainings.list.calls.reset();
    component.edit(second);
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    expect(trainings.list).toHaveBeenCalledTimes(1);
  });
});
