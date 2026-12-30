import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { UnavailabilityPanelComponent } from './unavailability-panel.component';
import { UnavailabilityService } from '../../../services/unavailability/unavailability.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { UnavailabilityPeriod } from '../../../models/unavailability.models';

describe('UnavailabilityPanelComponent', () => {
  let fixture: ComponentFixture<UnavailabilityPanelComponent>;
  let service: jasmine.SpyObj<UnavailabilityService>;

  const sample: UnavailabilityPeriod = {
    id: 1,
    startDate: '2027-08-02',
    endDate: '2027-08-13',
    kind: 'VACATION',
    label: 'August break',
    blockBooking: true,
    prefillCraAbsence: true,
    workingDays: 10,
    version: 0
  };

  beforeEach(async () => {
    service = jasmine.createSpyObj('UnavailabilityService', ['list', 'create', 'delete']);
    service.list.and.returnValue(of([sample]));
    service.create.and.returnValue(of({ ...sample, id: 2, label: 'Conference' }));
    service.delete.and.returnValue(of(undefined));

    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));

    await TestBed.configureTestingModule({
      imports: [UnavailabilityPanelComponent, TranslateModule.forRoot()],
      providers: [
        { provide: UnavailabilityService, useValue: service },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(UnavailabilityPanelComponent);
    fixture.detectChanges();
  });

  it('lists, adds, and removes unavailability periods and handles guards and errors', () => {
    const comp = fixture.componentInstance;
    expect(comp.periods().length).toBe(1);

    // Missing dates guard
    comp.add();
    expect(service.create).not.toHaveBeenCalled();

    comp.startDate = '2027-09-01';
    comp.endDate = '2027-09-02';
    comp.label = 'Conference';
    comp.add();
    expect(service.create).toHaveBeenCalled();
    expect(comp.periods().length).toBe(2);

    // Blank label sends null; create error resets saving
    service.create.and.returnValue(throwError(() => new Error('500')));
    comp.startDate = '2027-10-01';
    comp.endDate = '2027-10-02';
    comp.label = '   ';
    comp.add();
    expect(service.create).toHaveBeenCalledWith(jasmine.objectContaining({ label: null }));
    expect(comp.saving()).toBeFalse();

    comp.remove(1);
    expect(service.delete).toHaveBeenCalledWith(1);
    expect(comp.periods().length).toBe(1);

    // Non-array list & list error handled gracefully
    service.list.and.returnValue(of(null as unknown as UnavailabilityPeriod[]));
    comp.ngOnInit();
    expect(comp.periods()).toEqual([]);
    service.list.and.returnValue(throwError(() => new Error('down')));
    comp.ngOnInit();
  });
});
