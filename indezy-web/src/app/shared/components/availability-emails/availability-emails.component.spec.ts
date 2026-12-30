import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectorRef } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, of, throwError } from 'rxjs';
import { AvailabilityRecipient, BookingPage, ContactEmailStatus, ContactInteraction, CvProfile, EmailTemplate, NetworkPost, NetworkPosts, ProspectionCampaign, ScheduledEmail } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { AiService } from '../../../services/ai/ai.service';
import { BookingService } from '../../../services/booking/booking.service';
import { ContactService } from '../../../services/contact/contact.service';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { provideRouter } from '@angular/router';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { ProspectionSequenceService } from '../../../services/prospection-sequence/prospection-sequence.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { AvailabilityEmailsComponent } from './availability-emails.component';

describe('AvailabilityEmailsComponent', () => {
  const lea: AvailabilityRecipient = { id: 1, firstName: 'Léa', name: 'Léa Martin', company: 'Conseil', email: 'lea@conseil.example', answers: 3,
    lastContactedOn: '2026-08-01', postings: 0, mission: null, silentCampaigns: 0, campaignOpportunities: 1, ratePaid: null };
  const marc: AvailabilityRecipient = { id: 2, firstName: null, name: 'Marc Durand', company: 'Autre', email: 'marc@autre.example', answers: 0,
    lastContactedOn: null, postings: 2, mission: 'Lead Java', silentCampaigns: 0, campaignOpportunities: 0 };

  function create(recipients = of([lea, marc]), missions: Observable<NetworkPosts> = of({ posts: [], page: 0, more: false }),
                  profiles: CvProfile[] = []) {
    const contacts = jasmine.createSpyObj('ContactService', ['availabilityRecipients', 'sendEmail', 'scheduledEmails', 'scheduleEmails',
      'cancelScheduledEmail', 'retryScheduledEmail', 'cancelScheduledEmailsBulk', 'cancelCampaignScheduledEmails', 'emailStatus',
      'startCampaign', 'campaigns', 'scheduleReminders', 'targetCvProfiles']);
    contacts.targetCvProfiles.and.returnValue(of([]));
    contacts.emailStatus.and.returnValue(of({ available: true, sentToday: 10, dailyMax: 50, waiting: 0 }));
    contacts.startCampaign.and.returnValue(of({ id: 3, name: 'x', startedAt: '2026-11-23T08:00:00', sent: 0, waiting: 0, answered: 0,
      opportunities: 0, won: 0, contactIds: [] }));
    contacts.campaigns.and.returnValue(of([]));
    contacts.availabilityRecipients.and.returnValue(recipients);
    contacts.scheduledEmails.and.returnValue(of([]));
    const notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'info']);
    const ai = jasmine.createSpyObj('AiService', ['prospectionMessages']);
    const network = jasmine.createSpyObj('NetworkService', ['missions']);
    network.missions.and.returnValue(missions);
    TestBed.configureTestingModule({
      imports: [AvailabilityEmailsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } },
        { provide: AiService, useValue: ai },
        { provide: NetworkService, useValue: network }, { provide: CvProfileService, useValue: { list: () => of(profiles) } },
        { provide: ProspectionSequenceService, useValue: { list: () => of([]) } }]
    });
    const fixture = TestBed.createComponent(AvailabilityEmailsComponent);
    fixture.componentRef.setInput('availableFrom', '2027-02-01');
    fixture.componentRef.setInput('text', 'Dispo en février pour du Java.');
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, contacts, notifications, ai };
  }

  it('lists the likeliest 20 contacts first, the others on asking, with the rate each company paid', () => {
    const many = Array.from({ length: 23 }, (_, index) => ({ ...marc, id: 100 + index, name: 'Contact ' + index, ratePaid: index ? null : 650,
      missionEndsOn: index ? null : '2027-01-15', related: index !== 1 }));
    const { fixture, component } = create(of(many));
    const element = fixture.nativeElement as HTMLElement;
    const details = element.querySelector('details')!;
    details.open = true;
    component.opened({ target: details } as unknown as Event);
    fixture.detectChanges();
    expect(element.querySelectorAll('[data-availability-recipient]').length).toBe(20);
    expect(element.querySelector('[data-availability-recipient="100"] [data-recipient-rate-paid]')!.textContent).toContain('availabilityEmails.ratePaid');
    expect(element.querySelector('[data-availability-recipient="100"] [data-recipient-mission-ends]')).not.toBeNull();
    expect(element.querySelector('[data-availability-recipient="101"] [data-recipient-mission-ends]')).toBeNull();
    expect(element.querySelector('[data-availability-recipient="101"] [data-recipient-new]')).not.toBeNull();
    expect(element.querySelector('[data-availability-recipient="100"] [data-recipient-new]')).toBeNull();
    (element.querySelector('[data-availability-emails-show-all]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelectorAll('[data-availability-recipient]').length).toBe(23);
    expect(element.querySelector('[data-availability-emails-show-all]')).toBeNull();
  });

  it('opens at once with its email written when asked to, as Prospect does', () => {
    TestBed.resetTestingModule();
    const { fixture } = (() => {
      const contacts = jasmine.createSpyObj('ContactService', ['availabilityRecipients', 'scheduledEmails', 'campaigns']);
      contacts.availabilityRecipients.and.returnValue(of([lea]));
      contacts.scheduledEmails.and.returnValue(of([]));
      contacts.campaigns.and.returnValue(of([]));
      TestBed.configureTestingModule({
        imports: [AvailabilityEmailsComponent, TranslateModule.forRoot()],
        providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: ContactService, useValue: contacts },
          { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error', 'info']) },
          { provide: AiService, useValue: jasmine.createSpyObj('AiService', ['prospectionMessages']) },
          { provide: NetworkService, useValue: { missions: () => of({ posts: [], page: 0, more: false }) } },
          { provide: CvProfileService, useValue: { list: () => of([]) } }]
      });
      const created = TestBed.createComponent(AvailabilityEmailsComponent);
      created.componentRef.setInput('availableFrom', '2027-02-01');
      created.componentRef.setInput('open', true);
      created.detectChanges();
      return { fixture: created };
    })();
    expect((fixture.nativeElement as HTMLElement).querySelector('details')!.open).toBeTrue();
    expect(fixture.componentInstance.subject).toBe('Disponible à partir du 1 février 2027');
    expect(fixture.componentInstance.reminderBody).toBe('availabilityEmails.reminderText');
  });

  it('lists the network members passing on missions that fit, to answer on the network', () => {
    const post = { id: 41, author: { handle: 'sam', firstName: 'Sam', lastName: 'Dev' }, text: 'Mission Java à Lyon',
      details: { role: 'Lead Java' } } as unknown as NetworkPost;
    const { fixture } = create(of([lea]), of({ posts: [post], page: 0, more: false }));
    fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-member-mission="41"]')!.textContent).toContain('Sam Dev · Lead Java');
    expect(element.querySelector('[data-member-mission="41"] a')!.getAttribute('href')).toBe('/network/posts/41');
    TestBed.resetTestingModule();
    expect(create(of([lea]), throwError(() => new Error('403'))).fixture.componentInstance.memberMissions).toEqual([]);
  });

  it('copies a contact\'s message as it would go, to send it on LinkedIn', () => {
    const { fixture, component, notifications } = create();
    const clipboard = TestBed.inject(Clipboard);
    const copy = spyOn(clipboard, 'copy').and.returnValue(true);
    component.body = 'Bonjour {{firstName}},';
    component.recipients = [lea, marc];
    component.toggle(1);
    fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    ((fixture.nativeElement as HTMLElement).querySelector('[data-recipient-copy="1"]') as HTMLButtonElement).click();
    expect(copy).toHaveBeenCalledWith('Bonjour Léa,');
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.copied');
  });

  it('plans one reminder for each contact the emails went to, when asked', () => {
    const { component, contacts, notifications } = create();
    component.subject = 'Disponible';
    component.body = 'Bonjour {{firstName}},';
    component.remind = true;
    component.reminderBody = 'Bonjour {{firstName}}, je reviens vers vous.';
    component.recipients = [lea, marc];
    component.toggle(1);
    component.toggle(2);
    contacts.sendEmail.and.callFake((id: number) => id === 1 ? of({} as ContactInteraction) : throwError(() => new Error('503')));
    contacts.scheduleReminders.and.returnValue(of([{ id: 9, contactId: 1, name: 'Léa Martin', company: 'Conseil', subject: 'Re : Disponible',
      sendAt: '2026-12-01T09:00:00Z', reminder: true }]));
    component.send();
    // Only Léa's email went: only she is reminded, her name in place.
    expect(contacts.scheduleReminders).toHaveBeenCalledWith(3, [{ contactId: 1, subject: 'Re : Disponible',
      body: 'Bonjour Léa, je reviens vers vous.' }], 'FR');
    expect(notifications.info).toHaveBeenCalledWith('availabilityEmails.remindersPlannedOne', 6000, { count: 1 });

    contacts.scheduleReminders.calls.reset();
    component.remind = false;
    component.toggle(1);
    component.send();
    expect(contacts.scheduleReminders).not.toHaveBeenCalled();
  });

  it('writes each ticked contact\'s own message with AI, kept to read with Edit', () => {
    const { fixture, component, notifications, ai } = create();
    component.subject = 'Disponible';
    component.body = 'Bonjour {{firstName}},';
    component.toggle(1);
    component.toggle(2);
    ai.prospectionMessages.and.returnValue(of([{ contactId: 1, body: 'Bonjour Léa, ravi de vous recroiser.' }]));
    component.writeEach();
    expect(ai.prospectionMessages).toHaveBeenCalledWith('Disponible', 'Bonjour {{firstName}},', [1, 2], 'FR');
    expect(component.own.get(1)).toBe('Bonjour Léa, ravi de vous recroiser.');
    expect(component.own.has(2)).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.writtenEach', 6000, { count: 1 });
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-recipient-edit="1"]')!.textContent).toContain('availabilityEmails.edited');

    ai.prospectionMessages.and.returnValue(throwError(() => new Error('503')));
    component.writeEach();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.writeEachError');
    expect(component.writing).toBeFalse();
  });

  it('writes the email as it opens and sends one to each contact ticked, with the dossier', () => {
    const { fixture, component, contacts, notifications } = create();
    const details = (fixture.nativeElement as HTMLElement).querySelector('details')!;
    details.open = true;
    component.opened({ target: details } as unknown as Event);
    expect(component.subject).toBe('Disponible à partir du 1 février 2027');
    expect(component.body).toContain('Bonjour {{firstName}},\n\nDispo en février pour du Java.');
    expect(component.body).toContain('availabilityEmails.attached');
    // Opened again, what was written stays.
    component.body = 'Mon texte {{firstName}} chez {{company}}';
    component.opened({ target: details } as unknown as Event);
    expect(component.body).toBe('Mon texte {{firstName}} chez {{company}}');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-availability-recipient="1"]')!.textContent)
      .toContain('availabilityEmails.answers');
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-availability-recipient="2"] [data-recipient-postings]')!.textContent)
      .toContain('availabilityEmails.postings');
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-availability-recipient="1"] [data-recipient-postings]')).toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-availability-recipient="1"] [data-recipient-campaign-opportunities]')!
      .textContent).toContain('availabilityEmails.campaignOpportunities');
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-recipient-silent]')).toBeNull();

    component.send();
    expect(contacts.sendEmail).not.toHaveBeenCalled();
    component.toggle(1);
    component.toggle(2);
    contacts.sendEmail.and.callFake((id: number) => id === 2 ? throwError(() => new Error('down')) : of({} as ContactInteraction));
    component.send();
    expect(contacts.sendEmail.calls.allArgs()).toEqual([
      [1, { subject: 'Disponible à partir du 1 février 2027', body: 'Mon texte Léa chez Conseil', track: false, copy: false, language: 'FR', dossier: true,
        campaignId: 3, cvProfileId: null }],
      [2, jasmine.objectContaining({ body: 'Mon texte Marc Durand chez Autre' })]]);
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.sentOne', 4000, { count: 1 });
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.failed', 8000, { names: 'Marc Durand' });
    expect([...component.chosen]).toEqual([2]);
    component.toggle(2);
    expect(component.chosen.size).toBe(0);
  });

  it('writes the mission each contact posted and sends a message edited for one of them', () => {
    const { fixture, component, contacts } = create();
    component.subject = 'Disponible';
    component.body = 'Bonjour {{firstName}},\nJ\'ai vu votre mission {{mission}}.\nÀ bientôt';
    component.toggle(1);
    component.toggle(2);
    fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    host.querySelector<HTMLButtonElement>('[data-recipient-edit="1"]')!.click();
    fixture.detectChanges();
    expect(component.ownBody(lea)).toBe('Bonjour Léa,\nÀ bientôt');
    expect(host.querySelector('[data-recipient-own="1"]')).not.toBeNull();
    component.setOwn(lea, 'Bonjour Léa, un mot pour vous.');
    component.edit(lea);
    expect(component.editing).toBeNull();
    contacts.sendEmail.and.returnValue(of({} as ContactInteraction));
    component.send();
    expect(contacts.sendEmail.calls.allArgs().map((args: unknown[]) => (args[1] as { body: string }).body)).toEqual(['Bonjour Léa, un mot pour vous.',
      'Bonjour Marc Durand,\nJ\'ai vu votre mission Lead Java.\nÀ bientôt']);
    expect(component.own.size).toBe(0);

    component.setOwn(marc, 'x');
    component.resetOwn(marc);
    expect(component.ownBody(marc)).toContain('Lead Java');
  });

  it('plans the emails over working days, lists those waiting and cancels one', () => {
    const { fixture, component, contacts, notifications } = create();
    component.subject = 'Disponible chez {{company}}';
    component.body = 'Bonjour {{firstName}}';
    component.toggle(1);
    component.toggle(2);
    component.days = 3;
    component.dailyMax = 80;
    const waiting = [{ id: 9, contactId: 1, name: 'Léa Martin', company: 'Conseil', subject: 'Disponible chez Conseil', sendAt: '2026-11-24T08:00:00Z' },
      { id: 10, contactId: 2, name: 'Marc Durand', company: null, subject: 'Disponible chez Autre', sendAt: '2026-11-24T12:00:00Z' }];
    contacts.scheduleEmails.and.returnValue(of(waiting));
    contacts.scheduledEmails.and.returnValue(of(waiting));
    fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-availability-emails-send]')!.textContent).toContain('availabilityEmails.schedule');
    component.send();
    expect(contacts.sendEmail).not.toHaveBeenCalled();
    expect(contacts.scheduleEmails).toHaveBeenCalledWith({
      emails: [{ contactId: 1, subject: 'Disponible chez Conseil', body: 'Bonjour Léa' }, { contactId: 2, subject: 'Disponible chez Autre', body: 'Bonjour Marc Durand' }],
      dossier: true, language: 'FR', days: 3, dailyMax: 50, campaignId: 3, cvProfileId: null
    });
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.scheduled', 6000, { count: 2 });
    expect(component.chosen.size).toBe(0);
    fixture.detectChanges();
    const list = (fixture.nativeElement as HTMLElement).querySelector('[data-availability-emails-waiting]')!;
    expect(list.querySelectorAll('li').length).toBe(2);
    expect(list.textContent).toContain('Léa Martin · Conseil');

    contacts.cancelScheduledEmail.and.returnValue(of(undefined));
    component.cancel(component.waiting[0]);
    expect(contacts.cancelScheduledEmail).toHaveBeenCalledWith(9);
    expect(component.waiting.map(email => email.id)).toEqual([10]);
    contacts.cancelScheduledEmail.and.returnValue(throwError(() => new Error('down')));
    component.cancel(component.waiting[0]);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');

    contacts.scheduleEmails.and.returnValue(throwError(() => new Error('down')));
    component.toggle(1);
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.scheduleFailed');
    expect(component.sending).toBeFalse();
    expect([...component.chosen]).toEqual([1]);
    contacts.scheduleEmails.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.waitingLimit');
    expect([...component.chosen]).toEqual([1]);
  });

  it('starts a campaign for each sending and lists what came of the latest, an email still going when none starts', () => {
    const { fixture, component, contacts, notifications } = create();
    contacts.campaigns.and.returnValue(of([{ id: 3, name: 'Disponible', startedAt: '2026-11-02T08:00:00', sent: 4, waiting: 2, answered: 1,
      interested: 1, opportunities: 1, won: 0, contactIds: [1] }]));
    component.subject = 'Disponible';
    component.body = 'Bonjour';
    component.toggle(1);
    contacts.startCampaign.and.returnValue(throwError(() => new Error('down')));
    contacts.sendEmail.and.returnValue(of({} as ContactInteraction));
    component.send();
    expect(contacts.sendEmail).toHaveBeenCalledWith(1, jasmine.objectContaining({ campaignId: null }));
    expect(contacts.startCampaign).toHaveBeenCalledWith('Disponible');
    fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    const campaign = (fixture.nativeElement as HTMLElement).querySelector('[data-campaign="3"]')!;
    expect(campaign.textContent).toContain('Disponible');
    expect(campaign.textContent).toContain('availabilityEmails.results');
    expect(campaign.textContent).toContain('availabilityEmails.stillWaiting');
    expect(campaign.querySelector('[data-campaign-interested]')!.textContent).toContain('availabilityEmails.interested');

    // Prospect again: the contacts it did not reach ticked, its subject back.
    expect(component.newTargets(component.campaigns[0]).map(recipient => recipient.id)).toEqual([2]);
    component.subject = 'Autre';
    (campaign.querySelector('[data-campaign-again="3"]') as HTMLButtonElement).click();
    expect([...component.chosen]).toEqual([2]);
    expect(component.subject).toBe('Disponible');
    expect(notifications.info).toHaveBeenCalledWith('availabilityEmails.againReady', 6000, { count: 1 });

    // Who did not answer two campaigns stays unticked, and is said.
    component.recipients = [lea, { ...marc, silentCampaigns: 2 }];
    component.prospectAgain(component.campaigns[0]);
    expect([...component.chosen]).toEqual([]);
    expect(notifications.info).toHaveBeenCalledWith('availabilityEmails.againReadyLeftOut', 6000, { count: 0, left: 1 });
  });

  it('says when no ESN contact can be written to, or the list cannot be read', () => {
    const { fixture } = create(of([]));
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-availability-emails-none]')).not.toBeNull();
    TestBed.resetTestingModule();
    const failing = create(throwError(() => new Error('down')));
    expect(failing.component.recipients).toEqual([]);
    failing.fixture.componentRef.setInput('availableFrom', null);
    failing.fixture.componentRef.setInput('language', 'EN');
    const details = document.createElement('details');
    details.open = true;
    failing.component.opened({ target: details } as unknown as Event);
    expect(failing.component.subject).toBe('My availability');
    expect(failing.component.body).toContain('Hello {{firstName}}');
  });

  it('attaches the CV profile chosen, or for each the closest one when none is', () => {
    const backend = { id: 4, name: 'Backend', archived: false } as CvProfile;
    const { fixture, component, contacts } = create(of([lea]), of({ posts: [], page: 0, more: false }),
      [backend, { id: 5, name: 'Old', archived: true } as CvProfile]);
    expect(component.cvProfiles).toEqual([backend]);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-availability-emails-cv-profile]')).not.toBeNull();
    contacts.sendEmail.and.returnValue(of({ id: 9 } as ContactInteraction));
    contacts.scheduleReminders.and.returnValue(of([]));
    component.chosen.add(1);
    component.subject = 'Dispo';
    component.body = 'Bonjour {{firstName}}';
    component.cvProfileId = 4;
    component.send();
    expect(contacts.sendEmail).toHaveBeenCalledWith(1, jasmine.objectContaining({ dossier: true, cvProfileId: 4 }));
  });

  it('shows each target\'s CV, the closest to its company\'s asks, and sends the one changed for it', () => {
    const backend = { id: 4, name: 'Backend', archived: false } as CvProfile;
    const front = { id: 6, name: 'Front', archived: false } as CvProfile;
    TestBed.resetTestingModule();
    const { fixture, component, contacts } = create(of([lea, marc]), of({ posts: [], page: 0, more: false }), [backend, front]);
    expect(contacts.targetCvProfiles).toHaveBeenCalledWith([1, 2]);
    component.closestCv.set(1, 6);
    component.chosen.add(1);
    component.chosen.add(2);
    fixture.componentRef.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-recipient-cv="1"]')).not.toBeNull();
    expect(component.targetCv(lea)).toBe(6);
    expect(component.targetCv(marc)).toBeNull();
    component.cvProfileId = 4;
    expect(component.targetCv(lea)).toBe(4);
    component.setTargetCv(marc, 6);
    expect(component.targetCv(marc)).toBe(6);

    contacts.sendEmail.and.returnValue(of({ id: 9 } as ContactInteraction));
    contacts.scheduleReminders.and.returnValue(of([]));
    component.subject = 'Dispo';
    component.body = 'Bonjour {{firstName}}';
    component.send();
    expect(contacts.sendEmail).toHaveBeenCalledWith(1, jasmine.objectContaining({ cvProfileId: 4 }));
    expect(contacts.sendEmail).toHaveBeenCalledWith(2, jasmine.objectContaining({ cvProfileId: 6 }));

    // Planned over working days, the email changed for one contact carries its own.
    contacts.scheduleEmails.and.returnValue(of([]));
    component.chosen.add(1);
    component.chosen.add(2);
    component.days = 2;
    component.send();
    const plan = contacts.scheduleEmails.calls.mostRecent().args[0];
    expect(plan.cvProfileId).toBe(4);
    expect(plan.emails.map((email: { contactId: number; cvProfileId?: number }) => [email.contactId, email.cvProfileId])).toEqual([[1, undefined], [2, 6]]);
  });

  it('filters recipients, selects visible/none, tracks remaining quota, retries failed emails and bulk-cancels waiting queues', () => {
    const { component, contacts, notifications } = create();
    expect(component.remainingQuota).toBe(40);
    component.emailStatus = { available: true, sentToday: 60, dailyMax: 50, waiting: 0 } as never;
    expect(component.remainingQuota).toBe(0);
    component.emailStatus = null;
    expect(component.remainingQuota).toBe(50);

    component.recipientQuery = 'autre';
    expect(component.filteredRecipients().map(r => r.id)).toEqual([2]);
    expect(component.shownRecipients().map(r => r.id)).toEqual([2]);
    component.selectAllVisible();
    expect(component.chosenIds).toEqual([2]);
    component.selectNone();
    expect(component.chosenIds).toEqual([]);

    const failedEmail = { id: 9, contactId: 1, name: 'Léa Martin', company: 'Conseil', subject: 'Dispo', sendAt: '2026-12-01T09:00:00Z', failedAt: '2026-12-01T09:01:00Z', lastError: 'SMTP 550' };
    const retriedEmail = { ...failedEmail, failedAt: null, lastError: null };
    component.waiting = [failedEmail];
    contacts.retryScheduledEmail.and.returnValue(of(retriedEmail));
    component.retryScheduled(failedEmail);
    expect(component.waiting[0].failedAt).toBeNull();
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.retried');

    contacts.retryScheduledEmail.and.returnValue(throwError(() => new Error('down')));
    component.retryScheduled(failedEmail);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.retryFailed');

    contacts.cancelScheduledEmailsBulk.and.returnValue(of(undefined));
    component.cancelAllWaiting();
    expect(component.waiting).toEqual([]);
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.cancelledAll');

    contacts.cancelScheduledEmailsBulk.and.returnValue(throwError(() => new Error('down')));
    component.cancelAllWaiting();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');

    const camp = { id: 7, name: 'Q1', startedAt: '2026-11-01', sent: 1, waiting: 2, answered: 0, opportunities: 0, won: 0, contactIds: [1] };
    contacts.cancelCampaignScheduledEmails.and.returnValue(of(undefined));
    component.cancelCampaignWaiting(camp);
    expect(contacts.cancelCampaignScheduledEmails).toHaveBeenCalledWith(7);

    contacts.cancelCampaignScheduledEmails.and.returnValue(throwError(() => new Error('down')));
    component.cancelCampaignWaiting(camp);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');

    // Reminder scheduling errors (409 & generic)
    component.remind = true;
    component.subject = 'Dispo';
    component.body = 'Bonjour';
    component.reminderBody = 'Relance {{firstName}}';
    component.toggle(1);
    contacts.sendEmail.and.returnValue(of({} as ContactInteraction));
    contacts.scheduleReminders.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.waitingLimit');

    component.toggle(1);
    contacts.scheduleReminders.and.returnValue(throwError(() => new Error('500')));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.remindersFailed');
  });

  it('applies custom email templates and fills user profile and booking link variables', () => {
    const templates: EmailTemplate[] = [
      { id: 2, name: 'Zulu', subject: 'Hello {{firstName}}', body: '{{myName}} - {{rate}} - {{publicProfile}} - {{bookingLink}}' },
      { id: 1, name: 'Alpha', subject: 'Hi', body: 'Body' }
    ] as EmailTemplate[];
    const profile: Partial<UserProfile> = {
      firstName: 'Zaid', lastName: 'Chef', email: 'zaid@swirlit.dev', phone: '+336',
      position: 'Staff Java', targetDailyRate: 750, publicProfileSlug: 'zaid-chef'
    };
    const booking: Partial<BookingPage> = { slug: 'zaid', settings: { enabled: true } as BookingPage['settings'] };
    const contacts = jasmine.createSpyObj('ContactService', ['availabilityRecipients', 'scheduledEmails', 'campaigns', 'targetCvProfiles', 'emailStatus']);
    contacts.availabilityRecipients.and.returnValue(of([lea]));
    contacts.scheduledEmails.and.returnValue(of([]));
    contacts.campaigns.and.returnValue(of([]));
    contacts.targetCvProfiles.and.returnValue(of([]));
    contacts.emailStatus.and.returnValue(of(null));

    TestBed.configureTestingModule({
      imports: [AvailabilityEmailsComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error', 'info']) },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } },
        { provide: AiService, useValue: jasmine.createSpyObj('AiService', ['prospectionMessages']) },
        { provide: NetworkService, useValue: { missions: () => of({ posts: [], page: 0, more: false }) } },
        { provide: CvProfileService, useValue: { list: () => of([]) } },
        { provide: ProspectionSequenceService, useValue: { list: () => of([]) } },
        { provide: EmailTemplateService, useValue: { list: () => of(templates) } },
        { provide: UserManagementService, useValue: { getUserProfile: () => of(profile) } },
        { provide: BookingService, useValue: { page: () => of(booking) } }
      ]
    });
    const fixture = TestBed.createComponent(AvailabilityEmailsComponent);
    fixture.componentRef.setInput('availableFrom', '2027-02-01');
    fixture.componentRef.setInput('language', 'EN');
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(component.emailTemplates.map(t => t.name)).toEqual(['Alpha', 'Zulu']);
    component.applyEmailTemplate(2);
    expect(component.subject).toBe('Hello {{firstName}}');
    const rendered = component.ownBody(lea);
    expect(rendered).toContain('Zaid Chef');
    expect(rendered).toContain('750 €');
    expect(rendered).toContain('/p/zaid-chef');
    expect(rendered).toContain('/book/zaid');

    // Unknown template id leaves current fields intact; null restores default wording
    component.applyEmailTemplate(999);
    expect(component.subject).toBe('Hello {{firstName}}');
    component.applyEmailTemplate(null);
    expect(component.subject).toBe('Available from 1 February 2027');
  });

  it('handles service errors on init, closed details toggle, dossier=false send, and personalisation edge cases', () => {
    const contacts = jasmine.createSpyObj('ContactService', ['availabilityRecipients', 'sendEmail', 'scheduledEmails', 'scheduleEmails',
      'startCampaign', 'campaigns', 'targetCvProfiles', 'emailStatus']);
    const solo: AvailabilityRecipient = { id: 5, firstName: ' ', name: 'Madonna', company: 'Solo', email: 'm@solo.example', answers: 0,
      lastContactedOn: null, postings: 0, mission: null, silentCampaigns: 0, campaignOpportunities: 0 };
    contacts.availabilityRecipients.and.returnValue(of([solo]));
    contacts.targetCvProfiles.and.returnValue(throwError(() => new Error('down')));
    contacts.campaigns.and.returnValue(throwError(() => new Error('down')));
    contacts.scheduledEmails.and.returnValue(throwError(() => new Error('down')));
    contacts.emailStatus.and.returnValue(throwError(() => new Error('down')));
    contacts.startCampaign.and.returnValue(of({ id: 4, name: 'x', startedAt: '2026-11-23T08:00:00', sent: 0, waiting: 0, answered: 0,
      opportunities: 0, won: 0, contactIds: [] }));
    contacts.sendEmail.and.returnValue(of({} as ContactInteraction));
    contacts.scheduleEmails.and.returnValue(of([]));

    TestBed.configureTestingModule({
      imports: [AvailabilityEmailsComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error', 'info']) },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } },
        { provide: AiService, useValue: jasmine.createSpyObj('AiService', ['prospectionMessages']) },
        { provide: NetworkService, useValue: { missions: () => of({ posts: [], page: 0, more: false }) } },
        { provide: CvProfileService, useValue: { list: () => throwError(() => new Error('down')) } },
        { provide: ProspectionSequenceService, useValue: { list: () => of([]) } },
        { provide: EmailTemplateService, useValue: { list: () => throwError(() => new Error('down')) } },
        { provide: UserManagementService, useValue: { getUserProfile: () => throwError(() => new Error('down')) } },
        { provide: BookingService, useValue: { page: () => throwError(() => new Error('down')) } }
      ]
    });
    const fixture = TestBed.createComponent(AvailabilityEmailsComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(component.cvProfiles).toEqual([]);
    expect(component.emailTemplates).toEqual([]);
    expect(component.emailStatus).toBeNull();

    // closed <details> does not write
    const closed = document.createElement('details');
    closed.open = false;
    component.opened({ target: closed } as unknown as Event);
    expect(component.body).toBe('');

    // dossier=false skips attached hint & sends cvProfileId: null; single-word name + whitespace own falls back to personalise
    component.dossier = false;
    closed.open = true;
    component.opened({ target: closed } as unknown as Event);
    expect(component.body).not.toContain('availabilityEmails.attached');
    component.toggle(5);
    component.setOwn(solo, '   ');
    component.send();
    expect(contacts.sendEmail).toHaveBeenCalledWith(5, jasmine.objectContaining({ dossier: false, cvProfileId: null }));

    // schedule with NaN dailyMax clamps to 1
    component.toggle(5);
    component.days = 2;
    component.dailyMax = Number.NaN;
    component.send();
    expect(contacts.scheduleEmails).toHaveBeenCalledWith(jasmine.objectContaining({ dailyMax: 1, cvProfileId: null }));

    // applyEmailTemplate with unknown id is a no-op; applyEmailTemplate(null) resets wording
    component.subject = 'Keep Me';
    component.applyEmailTemplate(9999);
    expect(component.subject).toBe('Keep Me');

    // Empty send guard (no chosen recipients)
    component.selectNone();
    contacts.sendEmail.calls.reset();
    component.send();
    expect(contacts.sendEmail).not.toHaveBeenCalled();

    // Non-array responses & silentCampaigns left out in prospectAgain + English reminder prefix
    contacts.campaigns.and.returnValue(of(null as never));
    contacts.scheduledEmails.and.returnValue(of(null as never));
    component['loadCampaigns']();
    component['loadWaiting']();
    expect(component.campaigns).toEqual([]);
    expect(component.waiting).toEqual([]);

    const silentRecipient: AvailabilityRecipient = { ...solo, id: 6, silentCampaigns: 5 };
    component.recipients = [solo, silentRecipient];
    component.prospectAgain({ id: 9, name: 'Q2', startedAt: '2026-12-01', sent: 0, waiting: 0, answered: 0,
      opportunities: 0, won: 0, contactIds: [] });
    expect(component.chosenIds).toEqual([5]);

    // Personalise with profile missing names / rate / slug and booking disabled
    component['userProfile'] = { firstName: '', lastName: '', email: 'a@b.fr' } as UserProfile;
    component['bookingPage'] = { slug: 'x', settings: { enabled: false } as BookingPage['settings'] } as BookingPage;
    expect(component.ownBody(solo)).toBeTruthy();
  });

  it('personalises reminder subjects per recipient in FR and EN and handles blank/null reminder & filter edges', () => {
    const { component, contacts } = create();
    component.subject = 'Disponible chez {{company}}';
    component.body = 'Bonjour {{firstName}}';
    component.remind = true;
    component.reminderBody = 'Relance {{firstName}}';
    component.language = 'EN';
    component.toggle(1);
    component.toggle(2);
    contacts.sendEmail.and.returnValue(of({} as ContactInteraction));
    contacts.scheduleReminders.and.returnValue(of([]));

    component.send();

    expect(contacts.scheduleReminders).toHaveBeenCalledWith(3, [
      { contactId: 1, subject: 'Re: Disponible chez Conseil', body: 'Relance Léa' },
      { contactId: 2, subject: 'Re: Disponible chez Autre', body: 'Relance Marc Durand' }
    ], 'EN');

    // Blank reminderBody skips scheduleReminders; filter matches by email and handles null fields
    contacts.scheduleReminders.calls.reset();
    component.reminderBody = '   ';
    component.toggle(1);
    component.send();
    expect(contacts.scheduleReminders).not.toHaveBeenCalled();

    component.recipientQuery = 'lea@conseil';
    expect(component.filteredRecipients().map(r => r.id)).toEqual([1]);
    component.recipients = null;
    expect(component.filteredRecipients()).toEqual([]);
    expect(component.newTargets({ id: 1, name: 'X', startedAt: '', sent: 0, waiting: 0, answered: 0, opportunities: 0, won: 0, contactIds: undefined as never })).toEqual([]);
  });

  it('guards blank send and concurrent writeEach, and covers bulk cancel, retry, quota, and target CV helpers', () => {
    const { component, contacts, notifications, ai } = create();
    component.toggle(1);
    component.subject = '   ';
    component.body = 'Body';
    component.send();
    expect(contacts.sendEmail).not.toHaveBeenCalled();

    component.subject = 'Subj';
    component.body = '   ';
    component.writeEach();
    expect(ai.prospectionMessages).not.toHaveBeenCalled();

    component.body = 'Body';
    component.writing = true;
    component.writeEach();
    expect(ai.prospectionMessages).not.toHaveBeenCalled();
    component.writing = false;

    // remainingQuota with & without emailStatus
    component.emailStatus = null;
    expect(component.remainingQuota).toBe(50);
    component.emailStatus = { available: true, dailyMax: 50, sentToday: 60 } as ContactEmailStatus;
    expect(component.remainingQuota).toBe(0);

    // selectAllVisible & targetCv precedence
    component.selectNone();
    component.selectAllVisible();
    expect(component.chosenIds).toEqual([1, 2]);
    component.cvProfileId = 10;
    expect(component.targetCv(lea)).toBe(10);
    component.setTargetCv(lea, 22);
    expect(component.targetCv(lea)).toBe(22);

    // cancelAllWaiting, cancelCampaignWaiting, retryScheduled (success & error)
    const scheduled: ScheduledEmail = { id: 77, contactId: 1, name: 'Léa', company: 'Conseil', subject: 'Hi', sendAt: '2026-12-01T09:00:00', reminder: false, failedAt: '2026-12-01T09:05:00' };
    component.waiting = [scheduled];
    contacts.retryScheduledEmail = jasmine.createSpy('retryScheduledEmail').and.returnValue(of({ ...scheduled, failedAt: null }));
    component.retryScheduled(scheduled);
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.retried');
    contacts.retryScheduledEmail.and.returnValue(throwError(() => new Error('500')));
    component.retryScheduled(scheduled);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.retryFailed');

    contacts.cancelScheduledEmailsBulk = jasmine.createSpy('cancelScheduledEmailsBulk').and.returnValue(of(undefined));
    component.cancelAllWaiting();
    expect(component.waiting).toEqual([]);
    contacts.cancelScheduledEmailsBulk.and.returnValue(throwError(() => new Error('500')));
    component.cancelAllWaiting();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');

    const camp: ProspectionCampaign = { id: 9, name: 'Q1', startedAt: '2026-12-01', sent: 1, waiting: 1, answered: 0, opportunities: 0, won: 0, contactIds: [1] };
    contacts.cancelCampaignScheduledEmails = jasmine.createSpy('cancelCampaignScheduledEmails').and.returnValue(of(undefined));
    component.cancelCampaignWaiting(camp);
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.cancelledAll');
    contacts.cancelCampaignScheduledEmails.and.returnValue(throwError(() => new Error('500')));
    component.cancelCampaignWaiting(camp);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');
  });

  it('covers retryScheduled multi-item map, writeEach max/empty guards, null fields in filter, non-array responses, and all-fail send', () => {
    const backend = { id: 4, name: 'Backend', archived: false } as CvProfile;
    const { component, contacts, notifications, ai } = create(
      of([lea, marc, { id: 3, firstName: null, name: null as unknown as string, company: null as unknown as string, email: null as unknown as string,
        answers: 0, lastContactedOn: null, postings: 0, mission: null, silentCampaigns: undefined as unknown as number, campaignOpportunities: 0 }]),
      of({ posts: undefined as unknown as NetworkPost[], page: 0, more: false }),
      [backend]
    );
    expect(component.memberMissions).toEqual([]);

    // Non-array targetCvProfiles response safely ignored
    contacts.targetCvProfiles.and.returnValue(of(null as never));
    component.closestCv.clear();
    component['loadClosestCvs']();

    // Null fields in filteredRecipients don't throw
    component.recipientQuery = 'conseil';
    expect(component.filteredRecipients().map(r => r.id)).toEqual([1]);
    component.recipientQuery = '';

    // retryScheduled preserves other items in waiting array
    const w1: ScheduledEmail = { id: 10, contactId: 1, name: 'Léa', company: 'Conseil', subject: 'A', sendAt: '2026-12-01T09:00:00Z', failedAt: '2026-12-01T09:05:00Z' };
    const w2: ScheduledEmail = { id: 11, contactId: 2, name: 'Marc', company: 'Autre', subject: 'B', sendAt: '2026-12-01T10:00:00Z' };
    component.waiting = [w1, w2];
    contacts.retryScheduledEmail.and.returnValue(of({ ...w1, failedAt: null }));
    component.retryScheduled(w1);
    expect(component.waiting.map(w => w.id)).toEqual([10, 11]);
    expect(component.waiting[0].failedAt).toBeNull();

    // writeEach guards: empty chosen, > maxWritten chosen, sending in progress
    component.selectNone();
    component.body = 'Bonjour {{firstName}}';
    component.writeEach();
    expect(ai.prospectionMessages).not.toHaveBeenCalled();

    for (let i = 1; i <= 21; i++) {
      component.chosen.add(i);
    }
    component.writeEach();
    expect(ai.prospectionMessages).not.toHaveBeenCalled();

    component.selectNone();
    component.toggle(1);
    component.sending = true;
    component.writeEach();
    component.send();
    expect(ai.prospectionMessages).not.toHaveBeenCalled();
    expect(contacts.sendEmail).not.toHaveBeenCalled();
    component.sending = false;

    // send() when all recipients fail (sent.length === 0, failed.length > 0)
    component.subject = 'Dispo';
    component.body = 'Bonjour';
    contacts.sendEmail.and.returnValue(throwError(() => new Error('smtp')));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.failed', 8000, { names: 'Léa Martin' });

    // prospectAgain handles undefined silentCampaigns
    component.prospectAgain({ id: 5, name: 'Wave', startedAt: '2026-12-01', sent: 0, waiting: 0, answered: 0, opportunities: 0, won: 0, contactIds: [1] });
    expect(component.chosen.has(3)).toBeTrue();

    // send() with null recipients returns early
    component.recipients = null;
    contacts.sendEmail.calls.reset();
    component.send();
    expect(contacts.sendEmail).not.toHaveBeenCalled();
  });

  it('covers optionalService fallback, non-array templates, null recipients in loadClosestCvs, closestCv fallback, and undefined profile names', () => {
    const { component } = create();

    // optionalService returns null when token is not provided
    expect(component['optionalService'](class MissingProvider {})).toBeNull();

    // loadClosestCvs with null recipients returns cleanly
    component.recipients = null;
    component['loadClosestCvs']();

    // targetCv falls back to closestCv when neither per-contact nor global cvProfileId is set
    component.cvProfileId = null;
    component.closestCv.set(lea.id, 88);
    expect(component.targetCv(lea)).toBe(88);

    // Non-array email templates list falls back to []
    TestBed.resetTestingModule();
    const contacts = jasmine.createSpyObj('ContactService', ['availabilityRecipients', 'scheduledEmails', 'campaigns', 'targetCvProfiles', 'emailStatus']);
    contacts.availabilityRecipients.and.returnValue(of([lea]));
    contacts.scheduledEmails.and.returnValue(of([]));
    contacts.campaigns.and.returnValue(of([]));
    contacts.targetCvProfiles.and.returnValue(of([]));
    contacts.emailStatus.and.returnValue(of(null));
    TestBed.configureTestingModule({
      imports: [AvailabilityEmailsComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error', 'info']) },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } },
        { provide: AiService, useValue: jasmine.createSpyObj('AiService', ['prospectionMessages']) },
        { provide: NetworkService, useValue: { missions: () => of({ posts: [], page: 0, more: false }) } },
        { provide: CvProfileService, useValue: { list: () => of([]) } },
        { provide: ProspectionSequenceService, useValue: { list: () => of([]) } },
        { provide: EmailTemplateService, useValue: { list: () => of(null as never) } },
        { provide: UserManagementService, useValue: { getUserProfile: () => of({ firstName: undefined, lastName: undefined } as unknown as UserProfile) } },
        { provide: BookingService, useValue: { page: () => of({ slug: '', settings: { enabled: true } } as unknown as BookingPage) } }
      ]
    });
    const fixture = TestBed.createComponent(AvailabilityEmailsComponent);
    fixture.detectChanges();
    const comp2 = fixture.componentInstance;
    expect(comp2.emailTemplates).toEqual([]);
    comp2.body = 'Hi {{firstName}} {{myName}} {{privacyNotice}}';
    expect(comp2.ownBody(lea)).toContain('Léa');
  });
});
