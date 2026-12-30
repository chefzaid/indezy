import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Clipboard } from '@angular/cdk/clipboard';
import { Observable, of, throwError } from 'rxjs';
import { NotificationService } from '../../../services/notification/notification.service';

import { AiAutopilotQueue, ContactInteraction, ProjectDto, ProjectNote } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { ContactService } from '../../../services/contact/contact.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ClientEmailDialogData } from '../../../shared/components/client-email-dialog/client-email-dialog.component';
import { AutopilotQueueComponent, PREPARED_SHOWN } from './autopilot-queue.component';

describe('AutopilotQueueComponent', () => {
  const offer = (id: number, goodFit: boolean) => ({ offerId: id, title: 'Lead Java ' + id, company: id % 2 ? 'Conseil' : null, goodFit,
    verdict: goodFit ? 'Bonne mission.' : 'Sur site tous les jours.', dealBreakers: goodFit ? [] : ['5 jours sur site'], at: '2026-11-24T04:10:00' });

  let ai: { autopilot: () => Observable<AiAutopilotQueue>; sendDraft: jasmine.Spy; dismissDraft: jasmine.Spy; dismissPack: jasmine.Spy };
  let clipboard: jasmine.SpyObj<Clipboard>;
  let contacts: jasmine.SpyObj<ContactService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;

  function create(queue: AiAutopilotQueue): HTMLElement {
    TestBed.resetTestingModule();
    ai = { autopilot: () => of(queue), sendDraft: jasmine.createSpy('sendDraft').and.returnValue(of({} as ContactInteraction)),
      dismissDraft: jasmine.createSpy('dismissDraft').and.returnValue(of(undefined)),
      dismissPack: jasmine.createSpy('dismissPack').and.returnValue(of(undefined)) };
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    clipboard.copy.and.returnValue(true);
    contacts = jasmine.createSpyObj('ContactService', ['sendEmail']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [AutopilotQueueComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: AiService, useValue: ai }, { provide: Clipboard, useValue: clipboard },
        { provide: NotificationService, useValue: notifications }, { provide: ContactService, useValue: contacts },
        { provide: ConfirmDialogService, useValue: confirm }]
    });
    const fixture = TestBed.createComponent(AutopilotQueueComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('lists what the night triaged, worth applying to first, five at most', () => {
    const element = create({ on: true, offers: [offer(1, true), offer(2, true), offer(3, false), offer(4, false), offer(5, false), offer(6, false)] });
    expect(element.querySelectorAll('[data-autopilot-offer]').length).toBe(PREPARED_SHOWN);
    expect(element.querySelector('[data-autopilot-offer="1"] a')!.getAttribute('href')).toBe('/offers/1');
    expect(element.querySelector('[data-autopilot-offer="3"]')!.textContent).toContain('5 jours sur site');
  });

  it('lists the follow-ups drafted, to copy or set aside', () => {
    TestBed.resetTestingModule();
    const element = create({ on: true, offers: [], drafts: [{ id: 5, contactId: 2, contact: 'Léa Martin', company: 'Conseil', projectId: 41,
      subject: 'Point sur la mission', body: 'Bonjour Léa,', at: '2026-11-24T04:10:00' }] });
    const draft = element.querySelector('[data-autopilot-draft="5"]')!;
    expect(draft.textContent).toContain('Point sur la mission');
    (draft.querySelector('[data-autopilot-copy]') as HTMLButtonElement).click();
    expect(clipboard.copy).toHaveBeenCalledWith('Point sur la mission\n\nBonjour Léa,');
    (draft.querySelector('[data-autopilot-dismiss]') as HTMLButtonElement).click();
    expect(ai.dismissDraft).toHaveBeenCalledWith(5);
  });

  it('lists the applications prepared, with their rate, to copy or set aside', () => {
    const element = create({ on: true, offers: [], packs: [{ id: 8, offerId: 12, title: 'Lead Kotlin', company: 'Conseil', subject: 'Candidature',
      message: 'Bonjour,', screening: ['Disponibilité — Janvier'], rate: 650, at: '2026-11-24T04:10:00' }] });
    const pack = element.querySelector('[data-autopilot-pack="8"]')!;
    expect(pack.querySelector('[data-autopilot-pack-rate]')!.textContent).toContain('dashboard.autopilot.rate');
    expect(pack.textContent).toContain('Disponibilité — Janvier');
    (pack.querySelector('[data-autopilot-pack-copy]') as HTMLButtonElement).click();
    expect(clipboard.copy).toHaveBeenCalledWith('Candidature\n\nBonjour,');
    (pack.querySelector('[data-autopilot-pack-dismiss]') as HTMLButtonElement).click();
    expect(ai.dismissPack).toHaveBeenCalledWith(8);
  });

  it('stays away while off or when the night found nothing', () => {
    expect(create({ on: false, offers: [offer(1, true)] }).querySelector('[data-autopilot-queue]')).toBeNull();
    expect(create({ on: true, offers: [] }).querySelector('[data-autopilot-queue]')).toBeNull();
  });

  it('shows the answers the inbox watcher drafted while the autopilot is off, not its offers', () => {
    const element = create({ on: false, offers: [offer(1, true)], drafts: [{ id: 5, contactId: 3, contact: 'Inès Roy', company: 'Acme',
      projectId: null, subject: 'Re: Dispo ?', body: 'Bonjour,', at: '2026-11-24T10:00:00', answer: true }] });
    expect(element.querySelector('[data-autopilot-queue]')).not.toBeNull();
    expect(element.textContent).toContain('Re: Dispo ?');
    expect(element.querySelector('[data-autopilot-offer]')).toBeNull();
    // Named an answer, the summary counting only what was drafted, no offers triaged with the autopilot off.
    expect(element.textContent).toContain('dashboard.autopilot.answerFor');
    expect(element.querySelector('[data-autopilot-summary]')!.textContent).toContain('dashboard.autopilot.summaryDrafts');
  });

  it('sends a draft via POST /ai/autopilot/drafts/{id}/send once confirmed, and handles errors and 409 already-sent', () => {
    const draft = { id: 5, contactId: 3, contact: 'Inès Roy', company: 'Acme', projectId: 41, subject: 'Re: Dispo ?', body: 'Bonjour,',
      at: '2026-11-24T10:00:00', answer: true };
    let element = create({ on: false, offers: [], drafts: [draft] });
    ai.sendDraft.and.returnValue(throwError(() => new Error('down')));
    (element.querySelector('[data-autopilot-send="5"]') as HTMLButtonElement).click();
    expect(ai.sendDraft).toHaveBeenCalledWith(5, jasmine.objectContaining({ subject: 'Re: Dispo ?', body: 'Bonjour,',
      track: false }));
    expect(notifications.error).toHaveBeenCalledWith('dashboard.autopilot.sendError');

    element = create({ on: false, offers: [], drafts: [draft] });
    ai.sendDraft.and.returnValue(of({} as ContactInteraction));
    (element.querySelector('[data-autopilot-send="5"]') as HTMLButtonElement).click();
    expect(ai.sendDraft).toHaveBeenCalledWith(5, jasmine.objectContaining({ subject: 'Re: Dispo ?', body: 'Bonjour,' }));
    expect(notifications.success).toHaveBeenCalledWith('dashboard.autopilot.sent', undefined, { contact: 'Inès Roy' });

    // Not confirmed: nothing goes.
    element = create({ on: false, offers: [], drafts: [draft] });
    confirm.confirm.and.returnValue(of(false));
    (element.querySelector('[data-autopilot-send="5"]') as HTMLButtonElement).click();
    expect(ai.sendDraft).not.toHaveBeenCalled();
  });

  it('removes a draft from the list when server reports 409 already sent', () => {
    const draft = { id: 5, contactId: 3, contact: 'Inès Roy', company: 'Acme', projectId: null, subject: 'Relance', body: 'Bonjour,',
      at: '2026-11-24T10:00:00', answer: false };
    TestBed.resetTestingModule();
    ai = { autopilot: () => of({ on: true, offers: [], drafts: [draft] }),
      sendDraft: jasmine.createSpy('sendDraft').and.returnValue(throwError(() => ({ status: 409 }))),
      dismissDraft: jasmine.createSpy('dismissDraft').and.returnValue(of(undefined)),
      dismissPack: jasmine.createSpy('dismissPack').and.returnValue(of(undefined)) };
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    contacts = jasmine.createSpyObj('ContactService', ['sendEmail']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [AutopilotQueueComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: AiService, useValue: ai }, { provide: Clipboard, useValue: clipboard },
        { provide: NotificationService, useValue: notifications }, { provide: ContactService, useValue: contacts },
        { provide: ConfirmDialogService, useValue: confirm }]
    });
    const fixture = TestBed.createComponent(AutopilotQueueComponent);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    (element.querySelector('[data-autopilot-send="5"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(notifications.error).toHaveBeenCalledWith('dashboard.autopilot.alreadySent');
    expect(element.querySelector('[data-autopilot-draft="5"]')).toBeNull();
  });

  it('imports a prepared pack into the pipeline, adds its journal note, and handles errors and editAndSend', () => {
    const pack = { id: 8, offerId: 12, title: 'Lead Kotlin', company: 'Conseil', subject: 'Candidature',
      message: 'Bonjour,', screening: ['Disponibilité — Janvier'], rate: 650, at: '2026-11-24T04:10:00' };
    const draft = { id: 5, contactId: 3, contact: 'Inès Roy', company: 'Acme', projectId: 41, subject: null, body: 'Bonjour,',
      at: '2026-11-24T10:00:00', answer: false };
    TestBed.resetTestingModule();
    const offerService = jasmine.createSpyObj<OfferService>('OfferService', ['importOffer']);
    const projectService = jasmine.createSpyObj<ProjectService>('ProjectService', ['addProjectNote']);
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    ai = {
      autopilot: () => of({ on: true, offers: [], packs: [pack], drafts: [draft] }),
      sendDraft: jasmine.createSpy('sendDraft').and.returnValue(of({} as ContactInteraction)),
      dismissDraft: jasmine.createSpy('dismissDraft').and.returnValue(throwError(() => new Error('down'))),
      dismissPack: jasmine.createSpy('dismissPack').and.returnValue(of(undefined))
    };
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    clipboard.copy.and.returnValue(true);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [AutopilotQueueComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: AiService, useValue: ai },
        { provide: OfferService, useValue: offerService },
        { provide: ProjectService, useValue: projectService },
        { provide: MatDialog, useValue: dialog },
        { provide: Clipboard, useValue: clipboard },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });
    const navSpy = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    const fixture = TestBed.createComponent(AutopilotQueueComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    // Copy without subject
    component.copy(draft);
    expect(clipboard.copy).toHaveBeenCalledWith('Bonjour,');
    component.copyPack({ ...pack, subject: null });
    expect(clipboard.copy).toHaveBeenCalledWith('Bonjour,');

    // Dismiss error paths
    confirm.confirm.and.returnValue(of(true));
    component.dismiss(draft);
    expect(notifications.error).toHaveBeenCalledWith('dashboard.autopilot.dismissError');
    ai.dismissPack.and.returnValue(throwError(() => new Error('down')));
    component.dismissPack(pack);
    expect(notifications.error).toHaveBeenCalledWith('dashboard.autopilot.dismissError');

    // editAndSend opens dialog, invokes write & deliver, and removes draft when closed truthy
    dialog.open.and.returnValue({ afterClosed: () => of(true) } as MatDialogRef<unknown>);
    component.editAndSend(draft);
    const emailData = dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData;
    expect(emailData.write('', '')).toEqual({ subject: '', body: 'Bonjour,' });
    emailData.deliver!(3, { subject: 'S', body: 'B', language: 'FR' }).subscribe();
    expect(ai.sendDraft).toHaveBeenCalled();
    expect(component.drafts.length).toBe(0);

    // addPackToPipeline success (even if note/dismiss fail gracefully)
    offerService.importOffer.and.returnValue(of({ id: 99 } as ProjectDto));
    projectService.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));
    component.addPackToPipeline(pack);
    expect(offerService.importOffer).toHaveBeenCalledWith(12, { askedDailyRate: 650 });
    expect(projectService.addProjectNote).toHaveBeenCalled();
    expect(notifications.success).toHaveBeenCalledWith('dashboard.autopilot.packAdded');
    expect(navSpy).toHaveBeenCalledWith(['/projects', 99]);

    // addPackToPipeline error
    offerService.importOffer.and.returnValue(throwError(() => new Error('down')));
    component.addPackToPipeline({ ...pack, id: 9, rate: null, screening: [], subject: null });
    expect(notifications.error).toHaveBeenCalledWith('ai.pack.addError');

    // Guard against duplicate send while sending & duplicate pack import while importingPacks
    confirm.confirm.calls.reset();
    component.sending.add(draft.id);
    component.send(draft);
    expect(confirm.confirm).not.toHaveBeenCalled();
    component.sending.delete(draft.id);

    component.importingPacks.add(pack.id);
    offerService.importOffer.calls.reset();
    component.addPackToPipeline(pack);
    expect(offerService.importOffer).not.toHaveBeenCalled();
    component.importingPacks.delete(pack.id);

    // editAndSend closed falsy leaves draft intact
    component.queue = { on: true, offers: [], drafts: [draft], packs: [pack] };
    dialog.open.and.returnValue({ afterClosed: () => of(false) } as MatDialogRef<unknown>);
    component.editAndSend(draft);
    expect(component.drafts.length).toBe(1);

    // addPackToPipeline tolerates note & dismissPack errors and handles project without id
    offerService.importOffer.and.returnValue(of({ id: 100 } as ProjectDto));
    projectService.addProjectNote.and.returnValue(throwError(() => new Error('note failed')));
    ai.dismissPack.and.returnValue(throwError(() => new Error('dismiss failed')));
    component.addPackToPipeline(pack);
    expect(notifications.success).toHaveBeenCalledWith('dashboard.autopilot.packAdded');
    expect(navSpy).toHaveBeenCalledWith(['/projects', 100]);

    offerService.importOffer.and.returnValue(of({} as ProjectDto));
    component.addPackToPipeline(pack);
    expect(notifications.success).toHaveBeenCalledWith('dashboard.autopilot.packAdded');

    // editAndSend with non-null subject in EN
    TestBed.inject(TranslateService).use('en');
    dialog.open.and.returnValue({ afterClosed: () => of(false) } as MatDialogRef<unknown>);
    component.editAndSend({ ...draft, subject: 'Follow-up' });
    const enData = dialog.open.calls.mostRecent().args[1]!.data as ClientEmailDialogData;
    expect(enData.language).toBe('EN');
    expect(enData.write('', '')).toEqual({ subject: 'Follow-up', body: 'Bonjour,' });
  });

  it('handles autopilot load error and null offers safely', () => {
    TestBed.resetTestingModule();
    ai = {
      autopilot: () => of({ on: true, offers: null } as unknown as AiAutopilotQueue),
      sendDraft: jasmine.createSpy('sendDraft'),
      dismissDraft: jasmine.createSpy('dismissDraft'),
      dismissPack: jasmine.createSpy('dismissPack')
    };
    TestBed.configureTestingModule({
      imports: [AutopilotQueueComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: AiService, useValue: ai },
        { provide: Clipboard, useValue: jasmine.createSpyObj('Clipboard', ['copy']) },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error']) },
        { provide: ConfirmDialogService, useValue: jasmine.createSpyObj('ConfirmDialogService', ['confirm']) }
      ]
    });
    const fixture = TestBed.createComponent(AutopilotQueueComponent);
    fixture.detectChanges();
    expect(fixture.componentInstance.queue).toBeNull();
    expect(fixture.componentInstance.drafts).toEqual([]);
    expect(fixture.componentInstance.packs).toEqual([]);

    // Non-array offers & error fallback on ngOnInit
    ai.autopilot = () => throwError(() => new Error('offline'));
    fixture.componentInstance.ngOnInit();
    expect(fixture.componentInstance.queue).toBeNull();

    // addPackToPipeline no-ops cleanly when OfferService is not provided in injector
    expect(() => fixture.componentInstance.addPackToPipeline({
      id: 99, offerId: 12, title: 'T', company: null, subject: null, message: 'M', screening: [], rate: null, at: ''
    })).not.toThrow();

    // English language branch in send() and editAndSend()
    TestBed.inject(TranslateService).use('en');
    const draft = { id: 7, contactId: 3, contact: 'Bob', company: null, projectId: null, subject: null, body: 'Hi', at: '' };
    fixture.componentInstance.queue = { on: true, offers: [], drafts: [draft] };
    ai.sendDraft.and.returnValue(of({} as ContactInteraction));
    (TestBed.inject(ConfirmDialogService) as jasmine.SpyObj<ConfirmDialogService>).confirm.and.returnValue(of(true));
    fixture.componentInstance.send(draft);
    expect(ai.sendDraft).toHaveBeenCalledWith(7, jasmine.objectContaining({ language: 'EN' }));

    // editAndSend with null draft.subject maps write().subject to ''
    const dialogSpy = spyOn(TestBed.inject(MatDialog), 'open').and.returnValue({
      afterClosed: () => of(false)
    } as MatDialogRef<unknown>);
    fixture.componentInstance.editAndSend(draft);
    const dlgData = dialogSpy.calls.mostRecent().args[1]?.data as { write: () => { subject: string; body: string } };
    expect(dlgData.write()).toEqual({ subject: '', body: 'Hi' });
  });
});
