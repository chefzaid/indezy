import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { UnavailabilityPanelComponent } from './unavailability-panel.component';
import { UnavailabilityService } from '../../../services/unavailability/unavailability.service';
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

    await TestBed.configureTestingModule({
      imports: [UnavailabilityPanelComponent, TranslateModule.forRoot()],
      providers: [{ provide: UnavailabilityService, useValue: service }]
    }).compileComponents();

    fixture = TestBed.createComponent(UnavailabilityPanelComponent);
    fixture.detectChanges();
  });

  it('lists, adds, and removes unavailability periods', () => {
    expect(fixture.componentInstance.periods().length).toBe(1);
    fixture.componentInstance.startDate = '2027-09-01';
    fixture.componentInstance.endDate = '2027-09-02';
    fixture.componentInstance.label = 'Conference';
    fixture.componentInstance.add();
    expect(service.create).toHaveBeenCalled();
    expect(fixture.componentInstance.periods().length).toBe(2);

    fixture.componentInstance.remove(1);
    expect(service.delete).toHaveBeenCalledWith(1);
    expect(fixture.componentInstance.periods().length).toBe(1);
  });
});
