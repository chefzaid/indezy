import { TestBed } from '@angular/core/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ProjectStatus, VoiceCommitResponse, VoiceParseResponse } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { VoiceCaptureService } from '../../services/voice-capture/voice-capture.service';
import { VoiceCaptureDialogComponent } from './voice-capture-dialog.component';

describe('VoiceCaptureDialogComponent', () => {
  function setup() {
    const service = jasmine.createSpyObj<VoiceCaptureService>('VoiceCaptureService', ['parseNote', 'commit']);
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
    return { fixture, comp: fixture.componentInstance, service, notifications, dialogRef };
  }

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
    const { fixture, comp, service, notifications, dialogRef } = setup();
    service.parseNote.and.returnValue(of(parsed));
    service.commit.and.returnValue(of(committed));

    comp.transcript.set('Appel avec Claire Dupont de chez Octo 700 EUR');
    comp.parse();
    fixture.detectChanges();

    expect(comp.existingClientId()).toBe(2);
    expect(comp.dailyRate()).toBe(700);

    comp.commit();
    expect(service.commit).toHaveBeenCalled();
    expect(notifications.success).toHaveBeenCalledWith('voiceCapture.saved');
    expect(dialogRef.close).toHaveBeenCalledWith(committed);
  });

  it('ignores blank transcripts, handles parse/commit errors, and falls back to project city when company city is empty', () => {
    const { comp, service, notifications, dialogRef } = setup();
    comp.transcript.set('   ');
    comp.parse();
    expect(service.parseNote).not.toHaveBeenCalled();

    service.parseNote.and.returnValue(throwError(() => new Error('ai down')));
    comp.transcript.set('New lead');
    comp.parse();
    expect(comp.parsing()).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('voiceCapture.parseError');

    const parsedNew: VoiceParseResponse = {
      usedAi: true,
      client: { matchedClientId: null, companyName: 'Nova', city: null, isFinal: true, candidates: [] },
      contact: { matchedContactId: null, firstName: 'Sam', lastName: null, jobTitle: 'CTO', email: 'sam@nova.fr', phone: '0600', candidates: [] },
      project: { enabled: true, matchedProjectId: null, role: 'Staff Eng', dailyRate: 800, remoteDaysPerMonth: 10, city: 'Lyon', startDate: '2027-01-15', status: ProjectStatus.INTERVIEW },
      interaction: { channel: 'MEETING', direction: 'OUTGOING', summary: null, nextActionOn: null, nextActionLabel: null }
    };
    service.parseNote.and.returnValue(of(parsedNew));
    comp.parse();
    expect(comp.summary()).toBe('New lead');
    expect(comp.status()).toBe(ProjectStatus.INTERVIEW);

    service.commit.and.returnValue(throwError(() => new Error('save failed')));
    comp.commit();
    expect(comp.saving()).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('voiceCapture.saveError');
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(service.commit).toHaveBeenCalledWith(jasmine.objectContaining({
      includeClient: true,
      includeContact: true,
      companyIsFinal: true,
      workCity: 'Lyon',
      startDate: '2027-01-15',
      status: ProjectStatus.INTERVIEW
    }));
  });

  it('starts, receives speech results, handles errors, and stops dictation via SpeechRecognition', () => {
    const win = window as unknown as { SpeechRecognition?: unknown; webkitSpeechRecognition?: unknown };
    const origStd = win.SpeechRecognition;
    const origWebkit = win.webkitSpeechRecognition;
    let instance: {
      lang: string; continuous: boolean; interimResults: boolean;
      onresult: ((ev: { resultIndex?: number; results: ArrayLike<{ 0: { transcript: string } }> }) => void) | null;
      onerror: (() => void) | null; onend: (() => void) | null;
      start: jasmine.Spy; stop: jasmine.Spy;
    } | null = null;

    class FakeRecognition {
      lang = '';
      continuous = false;
      interimResults = true;
      onresult: ((ev: { resultIndex?: number; results: ArrayLike<{ 0: { transcript: string } }> }) => void) | null = null;
      onerror: (() => void) | null = null;
      onend: (() => void) | null = null;
      start = jasmine.createSpy('start');
      stop = jasmine.createSpy('stop');
      constructor() { instance = this; }
    }
    delete win.SpeechRecognition;
    win.webkitSpeechRecognition = FakeRecognition;
    try {
      const { comp } = setup();
      expect(comp.speechSupported).toBeTrue();
      TestBed.inject(TranslateService).use('fr');
      comp.toggleDictation();
      expect(instance!.lang).toBe('fr-FR');
      comp.toggleDictation();
      TestBed.inject(TranslateService).use('en');
      comp.toggleDictation();
      expect(comp.listening()).toBeTrue();
      expect(instance!.lang).toBe('en-US');
      expect(instance!.start).toHaveBeenCalled();

      instance!.onresult!({ resultIndex: 0, results: [{ 0: { transcript: 'Hello' } }, { 0: { transcript: 'world' } }] });
      expect(comp.transcript()).toBe('Hello world');

      // Continuous SpeechRecognition delivers cumulative results with resultIndex pointing to the new segment
      instance!.onresult!({
        resultIndex: 2,
        results: [{ 0: { transcript: 'Hello' } }, { 0: { transcript: 'world' } }, { 0: { transcript: 'again' } }]
      });
      expect(comp.transcript()).toBe('Hello world again');

      // Blank segment ignored without altering transcript
      instance!.onresult!({ resultIndex: 0, results: [{ 0: { transcript: '   ' } }] });
      expect(comp.transcript()).toBe('Hello world again');

      // Toggling while listening stops recognition
      comp.toggleDictation();
      expect(instance!.stop).toHaveBeenCalled();
      expect(comp.listening()).toBeFalse();

      // Restarting and firing onerror / onend resets listening
      comp.toggleDictation();
      instance!.onerror!();
      expect(comp.listening()).toBeFalse();
      comp.toggleDictation();
      instance!.onend!();
      expect(comp.listening()).toBeFalse();
      comp.ngOnDestroy();
    } finally {
      win.SpeechRecognition = origStd;
      win.webkitSpeechRecognition = origWebkit;
    }
  });

  it('handles missing SpeechRecognition, French dictation, null proposal fields, and empty commit fields', () => {
    const win = window as unknown as { SpeechRecognition?: unknown; webkitSpeechRecognition?: unknown };
    const origStd = win.SpeechRecognition;
    const origWebkit = win.webkitSpeechRecognition;
    win.SpeechRecognition = undefined;
    win.webkitSpeechRecognition = undefined;
    try {
      const { comp, service } = setup();
      comp.toggleDictation();
      expect(comp.listening()).toBeFalse();

      // Parse response with all nullable fields null
      const sparse: VoiceParseResponse = {
        usedAi: false,
        client: { matchedClientId: null, companyName: null, city: null, isFinal: null as unknown as boolean, candidates: [] },
        contact: { matchedContactId: null, firstName: null, lastName: null, jobTitle: null, email: null, phone: null, candidates: [] },
        project: { enabled: false, matchedProjectId: null, role: null, dailyRate: null, remoteDaysPerMonth: null, city: null, startDate: null, status: null as unknown as ProjectStatus },
        interaction: { channel: null as unknown as 'PHONE', direction: null as unknown as 'INCOMING', summary: null, nextActionOn: null, nextActionLabel: null }
      };
      service.parseNote.and.returnValue(of(sparse));
      comp.transcript.set('Quick note');
      comp.parse();
      expect(comp.status()).toBe(ProjectStatus.CONTACT);
      expect(comp.channel()).toBe('PHONE');
      expect(comp.direction()).toBe('INCOMING');

      // Commit with null proposal and blank fields sends null values and false flags
      comp.proposal.set(null);
      comp.companyName.set('   ');
      comp.firstName.set('   ');
      comp.summary.set('   ');
      comp.nextActionOn.set('   ');
      comp.nextActionLabel.set('   ');
      service.commit.and.returnValue(of({
        clientId: null, clientName: null, contactId: null, contactName: null,
        projectId: null, projectRole: null, interactionId: null, nextActionStepId: null
      }));
      comp.commit();
      expect(service.commit).toHaveBeenCalledWith(jasmine.objectContaining({
        includeClient: false, includeContact: false, existingProjectId: null,
        workCity: null, startDate: null, summary: null, nextActionOn: null, nextActionLabel: null
      }));
    } finally {
      win.SpeechRecognition = origStd;
      win.webkitSpeechRecognition = origWebkit;
    }
  });
});
