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

  it('loads contacts for the current freelance or returns empty when signed out', () => {
    const auth = { getUser: jasmine.createSpy('getUser').and.returnValues({ id: 9 }, null) };
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: auth }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);

    let signedIn: unknown;
    service.getForCurrentFreelance().subscribe(res => signedIn = res);
    http.expectOne(call => call.url.endsWith('/contacts/by-freelance/9') && call.method === 'GET').flush([{ id: 1 }]);
    expect(signedIn).toEqual([{ id: 1 }]);

    let signedOut: unknown;
    service.getForCurrentFreelance().subscribe(res => signedOut = res);
    expect(signedOut).toEqual([]);
    http.verify();
  });

  it('supports CRUD, GDPR export/erasure, bulk delete, client lookup and CSV/vCard imports', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);

    service.getById(4).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/4') && call.method === 'GET').flush({ id: 4 });

    service.getByClientId(12).subscribe();
    const loud = http.expectOne(call => call.url.endsWith('/contacts/by-client/12') && call.method === 'GET');
    expect(loud.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    loud.flush([]);

    service.getByClientId(12, true).subscribe();
    const silent = http.expectOne(call => call.url.endsWith('/contacts/by-client/12') && call.method === 'GET');
    expect(silent.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    silent.flush([]);

    service.create({ firstName: 'Alice' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts') && call.method === 'POST').request.body).toEqual({ firstName: 'Alice' });
    service.update(4, { firstName: 'Alicia' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/4') && call.method === 'PUT').request.body).toEqual({ firstName: 'Alicia' });
    service.delete(4).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/4') && call.method === 'DELETE').flush(null);

    service.personalData(4).subscribe();
    const blobReq = http.expectOne(call => call.url.endsWith('/contacts/4/personal-data') && call.method === 'GET');
    expect(blobReq.request.responseType).toBe('blob');
    blobReq.flush(new Blob(['{}']));

    service.erase(4).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/4/erase') && call.method === 'POST').flush(null);

    service.deleteAll([4, 5]).subscribe();
    const bulk = http.expectOne(call => call.url.endsWith('/contacts/bulk-delete') && call.method === 'POST');
    expect(bulk.request.body).toEqual({ ids: [4, 5] });
    bulk.flush({ deleted: 2 });

    service.importForClient(12, 'FN:Alice').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/import/by-client/12') && call.method === 'POST').request.body)
      .toEqual({ content: 'FN:Alice' });

    service.importForFreelance(9, 'csv').subscribe();
    const minimal = http.expectOne(call => call.url.endsWith('/contacts/import/by-freelance/9') && call.method === 'POST');
    expect(minimal.request.body).toEqual({ content: 'csv', defaultClientId: null });
    minimal.flush({ imported: 1, skipped: 0, total: 1 });

    service.importForFreelance(9, 'csv2', 12, true, 'Paris').subscribe();
    const full = http.expectOne(call => call.url.endsWith('/contacts/import/by-freelance/9') && call.method === 'POST');
    expect(full.request.body).toEqual({ content: 'csv2', defaultClientId: 12, newClientsFinal: true, defaultCity: 'Paris' });
    full.flush({ imported: 2, skipped: 0, total: 2 });

    service.importForFreelance(9, 'csv3', undefined, false, null).subscribe();
    const partial = http.expectOne(call => call.url.endsWith('/contacts/import/by-freelance/9') && call.method === 'POST');
    expect(partial.request.body).toEqual({ content: 'csv3', defaultClientId: null, newClientsFinal: false });
    partial.flush({ imported: 1, skipped: 0, total: 1 });
    http.verify();
  });

  it('cancels/retries scheduled emails and manages interactions and relations', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: {} }] });
    const service = TestBed.inject(ContactService);
    const http = TestBed.inject(HttpTestingController);

    service.cancelScheduledEmailsBulk().subscribe();
    const cancelAll = http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled') && call.method === 'DELETE');
    expect(cancelAll.request.params.keys()).toEqual([]);
    cancelAll.flush({ cancelled: 3 });

    service.cancelScheduledEmailsBulk([1, 2]).subscribe();
    const cancelSome = http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled') && call.method === 'DELETE');
    expect(cancelSome.request.params.getAll('ids')).toEqual(['1', '2']);
    cancelSome.flush({ cancelled: 2 });

    service.cancelCampaignScheduledEmails(7).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled/campaign/7') && call.method === 'DELETE').flush({ cancelled: 1 });

    service.retryScheduledEmail(8).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled/8/retry') && call.method === 'POST').flush({ id: 8 });

    service.getInteractions(5).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/5/interactions') && call.method === 'GET').flush({ interactions: [] });
    service.getProjectInteractions(15).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/15/interactions') && call.method === 'GET').flush([]);
    service.addInteraction(5, { summary: 'Call' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/5/interactions') && call.method === 'POST').request.body).toEqual({ summary: 'Call' });
    service.sortAnswer(5, 10, 'NOT_NOW', '2026-09-01').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/5/interactions/10/answer') && call.method === 'PUT').request.body)
      .toEqual({ replyKind: 'NOT_NOW', writeBackOn: '2026-09-01' });
    service.updateInteraction(5, 10, { summary: 'Updated' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/5/interactions/10') && call.method === 'PUT').request.body).toEqual({ summary: 'Updated' });
    service.deleteInteraction(5, 10).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/5/interactions/10') && call.method === 'DELETE').flush(null);

    service.getRelations(5).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/5/relations') && call.method === 'GET').flush([]);
    service.getClientRelations(12).subscribe();
    const clientRel = http.expectOne(call => call.url.endsWith('/clients/12/contact-relations') && call.method === 'GET');
    expect(clientRel.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    clientRel.flush([]);
    service.link(5, 6, 'Manager').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/5/relations') && call.method === 'PUT').request.body)
      .toEqual({ otherId: 6, note: 'Manager' });
    service.unlink(5, 6).subscribe();
    http.expectOne(call => call.url.endsWith('/contacts/5/relations/6') && call.method === 'DELETE').flush(null);

    service.sortAnswer(5, 10, 'INTERESTED', null, 4).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/5/interactions/10/answer') && call.method === 'PUT').request.body)
      .toEqual({ replyKind: 'INTERESTED', writeBackOn: null, version: 4 });
    service.retryScheduledEmail(9, 2).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/contacts/emails/scheduled/9/retry') && call.params.get('version') === '2').request.method)
      .toBe('POST');
    http.verify();
  });
});
