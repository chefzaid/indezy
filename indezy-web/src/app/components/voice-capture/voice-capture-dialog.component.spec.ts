import { TestBed } from '@angular/core/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { ProjectStatus, VoiceCommitResponse, VoiceParseResponse } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { VoiceCaptureService } from '../../services/voice-capture/voice-capture.service';
import { VoiceCaptureDialogComponent } from './voice-capture-dialog.component';

describe('VoiceCaptureDialogComponent', () => {
  it('parses a note and commits selected CRM records', () => {
    const parsed: VoiceParseResponse = {
      usedAi: false,
      client: { matchedClientId: 2, companyName: 'Octo', city: 'Paris', isFinal: false, candidates: [{ id: 2, label: 'Octo', subtitle: 'Paris' }] },
      contact: { matchedContactId: 5, firstName: 'Claire', lastName: 'Dupont', jobTitle: null, email: null, phone: null, candidates: [{ id: 5, label: 'Claire Dupont', subtitle: 'Octo' }] },
      project: { enabled: true, matchedProjectId: null, role: 'Java Architect', dailyRate: 700, remoteDaysPerMonth: 12, city: 'Paris', startDate: null, status: ProjectStatus.CONTACT },
      interaction: { channel: 'PHONE', direction: 'INCOMING', summary: 'Call summary', nextActionOn: '2026-12-30', nextActionLabel: 'Follow-up' }
    };
    const committed: VoiceCommitResponse = {
      clientId: 2, clientName: 'Octo', contactId: 5, contactName: 'Claire Dupont',
      projectId: 9, projectRole: 'Java Architect', interactionId: 14, nextActionStepId: 22
    };
    const service = jasmine.createSpyObj<VoiceCaptureService>('VoiceCaptureService', ['parseNote', 'commit']);
    service.parseNote.and.returnValue(of(parsed));
    service.commit.and.returnValue(of(committed));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const dialogRef = jasmine.createSpyObj<MatDialogRef<VoiceCaptureDialogComponent>>('MatDialogRef', ['close']);

    TestBed.configureTestingModule({
      imports: [VoiceCaptureDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: VoiceCaptureService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: MatDialogRef, useValue: dialogRef }
      ]
    });

    const fixture = TestBed.createComponent(VoiceCaptureDialogComponent);
    const comp = fixture.componentInstance;
    comp.transcript.set('Appel avec Claire Dupont de chez Octo 700 EUR');
    comp.parse();
    fixture.detectChanges();

    expect(comp.existingClientId()).toBe(2);
    expect(comp.dailyRate()).toBe(700);

    comp.commit();
    expect(service.commit).toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledWith(committed);
  });
});
