import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ProspectionSequenceService } from '../../../services/prospection-sequence/prospection-sequence.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProspectionSequencePanelComponent } from './prospection-sequence-panel.component';

describe('ProspectionSequencePanelComponent', () => {
  it('adds up to 3 steps, edits/removes steps, creates/errors sequences, and pauses/resumes recipients', () => {
    const service = jasmine.createSpyObj<ProspectionSequenceService>('ProspectionSequenceService', ['list', 'create', 'pause', 'resume']);
    const rec = { id: 11, contactId: 3, contactName: 'Nadia', companyName: 'Octo', currentStep: 1, nextSendAt: null, status: 'ACTIVE' as const };
    service.list.and.returnValue(of([]));
    service.create.and.returnValue(of({
      campaignId: 7, campaignName: 'Q1 Drip',
      steps: [{ id: 1, stepOrder: 1, delayBusinessDays: 0, subjectTemplate: 'Hi', bodyTemplate: 'Body', includeBookingLink: false }],
      recipients: [rec]
    }));
    service.pause.and.returnValue(of({ ...rec, status: 'PAUSED' }));
    service.resume.and.returnValue(of({ ...rec, status: 'ACTIVE' }));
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
    fixture.detectChanges();

    // Launch ignored when no contacts or blank name
    comp.launch();
    expect(service.create).not.toHaveBeenCalled();

    comp.selectedContactIds = [3];
    comp.addStep();
    comp.addStep();
    comp.addStep(); // capped at 3
    expect(comp.steps().length).toBe(3);
    comp.updateStep(1, 'subjectTemplate', 'Follow-up');
    expect(comp.steps()[1].subjectTemplate).toBe('Follow-up');
    expect(comp.steps()[0].subjectTemplate).toBe('');
    comp.removeStep(1);
    expect(comp.steps().map(s => s.stepOrder)).toEqual([1, 2]);

    comp.name.set('Q1 Drip');
    // Launch blocked while step templates are empty
    comp.launch();
    expect(service.create).not.toHaveBeenCalled();

    comp.updateStep(0, 'subjectTemplate', 'Intro');
    comp.updateStep(0, 'bodyTemplate', 'Hello {{firstName}}');
    comp.updateStep(1, 'subjectTemplate', 'Follow-up');
    comp.updateStep(1, 'bodyTemplate', 'Checking in');
    comp.launch();
    expect(service.create).toHaveBeenCalled();
    expect(notifications.success).toHaveBeenCalledWith('prospectionSequences.created');

    comp.pause(7, comp.sequences()[0].recipients[0]);
    expect(service.pause).toHaveBeenCalledWith(7, 11);
    comp.resume(7, rec);
    expect(service.resume).toHaveBeenCalledWith(7, 11);

    // Error paths for launch, pause, resume, and load
    service.create.and.returnValue(throwError(() => new Error('500')));
    comp.name.set('Retry');
    comp.launch();
    expect(comp.saving()).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('prospectionSequences.createError');

    service.pause.and.returnValue(throwError(() => new Error('500')));
    service.resume.and.returnValue(throwError(() => new Error('500')));
    service.list.and.returnValue(throwError(() => new Error('500')));
    comp.pause(7, rec);
    comp.resume(7, rec);
    comp.load();

    // Versioned pause & resume pass version and reload on 409 conflict
    const versionedRec = { ...rec, version: 3 };
    service.list.and.returnValue(of([]));
    service.pause.and.returnValue(throwError(() => ({ status: 409 })));
    comp.pause(7, versionedRec);
    expect(service.pause).toHaveBeenCalledWith(7, 11, 3);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    service.resume.and.returnValue(throwError(() => ({ status: 409 })));
    comp.resume(7, versionedRec);
    expect(service.resume).toHaveBeenCalledWith(7, 11, 3);
  });
});
