import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { TransitionPlaybookCardComponent } from './transition-playbook-card.component';
import { MissionTransitionService } from '../../../services/mission-transition/mission-transition.service';
import { MissionTransitionPlanView } from '../../../models/mission-transition.models';

describe('TransitionPlaybookCardComponent', () => {
  let fixture: ComponentFixture<TransitionPlaybookCardComponent>;
  let service: jasmine.SpyObj<MissionTransitionService>;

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

    await TestBed.configureTestingModule({
      imports: [TransitionPlaybookCardComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MissionTransitionService, useValue: service }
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
});
