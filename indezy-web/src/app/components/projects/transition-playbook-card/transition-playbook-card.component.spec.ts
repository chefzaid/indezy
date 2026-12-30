import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { TransitionPlaybookCardComponent } from './transition-playbook-card.component';
import { MissionTransitionService } from '../../../services/mission-transition/mission-transition.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MissionTransitionPlanView } from '../../../models/mission-transition.models';

describe('TransitionPlaybookCardComponent', () => {
  let fixture: ComponentFixture<TransitionPlaybookCardComponent>;
  let service: jasmine.SpyObj<MissionTransitionService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  const sample: MissionTransitionPlanView = {
    projectId: 12,
    projectRole: 'Staff Engineer',
    triggered: true,
    triggerReason: 'END_DATE',
    targetEndDate: '2027-02-01',
    daysRemaining: 30,
    poConsumptionPct: null,
    dismissed: false,
    dismissedAt: null,
    scheduledAvailabilityFlipDate: null,
    stepRenewalDone: false,
    stepMissionLogDone: false,
    stepOutreachDone: false,
    stepAvailabilityDone: false,
    stepAlertsDone: false,
    version: 0
  };

  beforeEach(async () => {
    service = jasmine.createSpyObj('MissionTransitionService', ['get', 'update', 'activePlans']);
    service.get.and.returnValue(of(sample));
    service.update.and.returnValue(of({ ...sample, stepRenewalDone: true, version: 1 }));
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));

    await TestBed.configureTestingModule({
      imports: [TransitionPlaybookCardComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MissionTransitionService, useValue: service },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(TransitionPlaybookCardComponent);
    fixture.componentRef.setInput('projectId', 12);
    fixture.detectChanges();
  });

  it('renders triggered playbook and updates step toggles', () => {
    expect(fixture.nativeElement.querySelector('[data-transition-playbook-card]')).toBeTruthy();
    fixture.componentInstance.toggle('stepRenewalDone', true);
    expect(service.update).toHaveBeenCalledWith(12, { stepRenewalDone: true, version: 0 });
    expect(fixture.componentInstance.plan()?.stepRenewalDone).toBeTrue();
  });

  it('saves flip date, dismisses the playbook, and guards when no plan is loaded', () => {
    const comp = fixture.componentInstance;

    // Empty date does not call update
    service.update.calls.reset();
    comp.saveFlipDate('');
    expect(service.update).not.toHaveBeenCalled();

    // Valid flip date updates plan
    service.update.and.returnValue(of({ ...sample, scheduledAvailabilityFlipDate: '2027-01-15', version: 1 }));
    comp.saveFlipDate('2027-01-15');
    expect(service.update).toHaveBeenCalledWith(12, { scheduledAvailabilityFlipDate: '2027-01-15', version: 0 });
    expect(comp.plan()?.scheduledAvailabilityFlipDate).toBe('2027-01-15');

    // Dismiss asks confirmation before updating plan with dismissed: true
    service.update.calls.reset();
    confirm.confirm.and.returnValue(of(false));
    comp.dismiss();
    expect(service.update).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    service.update.and.returnValue(of({ ...sample, dismissed: true, version: 2 }));
    comp.dismiss();
    expect(service.update).toHaveBeenCalledWith(12, { dismissed: true, version: 1 });
    expect(comp.plan()?.dismissed).toBeTrue();

    // Error on update reloads the plan and notifies
    service.update.and.returnValue(throwError(() => new Error('409')));
    service.get.calls.reset();
    comp.toggle('stepRenewalDone', false);
    expect(service.get).toHaveBeenCalledWith(12);

    // Load error clears plan and subsequent mutations are no-ops
    service.get.and.returnValue(throwError(() => new Error('down')));
    fixture.componentRef.setInput('projectId', 99);
    fixture.detectChanges();
    expect(comp.plan()).toBeNull();
    service.update.calls.reset();
    comp.toggle('stepOutreachDone', true);
    comp.saveFlipDate('2027-02-01');
    comp.dismiss();
    expect(service.update).not.toHaveBeenCalled();
  });
});
