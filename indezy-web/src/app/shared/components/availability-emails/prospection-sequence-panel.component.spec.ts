import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { ProspectionSequenceService } from '../../../services/prospection-sequence/prospection-sequence.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProspectionSequencePanelComponent } from './prospection-sequence-panel.component';

describe('ProspectionSequencePanelComponent', () => {
  it('adds up to 3 steps, creates a sequence, and pauses a recipient', () => {
    const service = jasmine.createSpyObj<ProspectionSequenceService>('ProspectionSequenceService', ['list', 'create', 'pause', 'resume']);
    service.list.and.returnValue(of([]));
    service.create.and.returnValue(of({
      campaignId: 7, campaignName: 'Q1 Drip',
      steps: [{ id: 1, stepOrder: 1, delayBusinessDays: 0, subjectTemplate: 'Hi', bodyTemplate: 'Body', includeBookingLink: false }],
      recipients: [{ id: 11, contactId: 3, contactName: 'Nadia', companyName: 'Octo', currentStep: 1, nextSendAt: null, status: 'ACTIVE' }]
    }));
    service.pause.and.returnValue(of({
      id: 11, contactId: 3, contactName: 'Nadia', companyName: 'Octo', currentStep: 1, nextSendAt: null, status: 'PAUSED'
    }));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

    TestBed.configureTestingModule({
      imports: [ProspectionSequencePanelComponent, TranslateModule.forRoot()],
      providers: [
        { provide: ProspectionSequenceService, useValue: service },
        { provide: NotificationService, useValue: notifications }
      ]
    });

    const fixture = TestBed.createComponent(ProspectionSequencePanelComponent);
    const comp = fixture.componentInstance;
    comp.selectedContactIds = [3];
    fixture.detectChanges();

    comp.addStep();
    expect(comp.steps().length).toBe(2);
    comp.name.set('Q1 Drip');
    comp.launch();
    expect(service.create).toHaveBeenCalled();

    comp.pause(7, comp.sequences()[0].recipients[0]);
    expect(service.pause).toHaveBeenCalledWith(7, 11);
  });
});
