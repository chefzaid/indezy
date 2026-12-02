import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthService } from '../auth/auth.service';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ContactService } from './contact.service';

describe('ContactService', () => {
  it('asks for each contact\'s closest CV profile at once', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);
    let targets: unknown = null;
    service.targetCvProfiles([1, 2]).subscribe(found => targets = found);
    const request = http.expectOne(call => call.url.endsWith('/contacts/emails/cv-profiles'));
    expect(request.request.params.getAll('contactIds')).toEqual(['1', '2']);
    request.flush([{ contactId: 1, id: 4, name: 'Backend' }]);
    expect(targets).toEqual([{ contactId: 1, id: 4, name: 'Backend' }]);
    http.verify();
  });

  it('reads the email status and recipients, starts campaigns and plans, lists and cancels emails to send later', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);
    service.emailStatus().subscribe();
    const status = http.expectOne(call => call.url.endsWith('/contacts/emails/status'));
    expect(status.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    status.flush({});
    service.availabilityRecipients().subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/emails/availability-recipients')).flush([]);

    service.startCampaign('Disponible en janvier').subscribe();
    const started = http.expectOne(call => call.url.endsWith('/contacts/emails/campaigns') && call.method === 'POST');
    expect(started.request.body).toEqual({ name: 'Disponible en janvier' });
    service.campaigns().subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/emails/campaigns') && call.method === 'GET').flush([]);

    service.scheduleEmails({ emails: [] } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled') && call.method === 'POST').request.body).toEqual({ emails: [] });
    const reminder = { contactId: 2, subject: 'Relance', body: 'Bonjour' };
    service.scheduleReminders(5, [reminder], 'FR').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/emails/reminders')).request.body)
      .toEqual({ campaignId: 5, emails: [reminder], language: 'FR' });
    service.scheduledEmails().subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled') && call.method === 'GET').flush([]);
    service.cancelScheduledEmail(6).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled/6')).request.method).toBe('DELETE');
    http.verify();
  });

  it('emails a contact through Indezy', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);
    service.sendEmail(5, { subject: 'Point', body: 'Bonjour' } as never).subscribe();
    const sent = http.expectOne(call => call.url.endsWith('/contacts/5/emails') && call.method === 'POST');
    expect(sent.request.body).toEqual({ subject: 'Point', body: 'Bonjour' });
    sent.flush({});
    http.verify();
  });
});
