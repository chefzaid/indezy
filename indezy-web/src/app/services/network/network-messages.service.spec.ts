import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { NetworkMessagesService } from './network-messages.service';

describe('NetworkMessagesService', () => {
  it('lists, opens, reads and sets conversations, and sends, edits, deletes and reacts to messages', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkMessagesService);
    const http = TestBed.inject(HttpTestingController);
    service.conversations(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations')).request.params.get('archived')).toBe('true');
    service.open('leo_m').subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/conversations')).request.body).toEqual({ handle: 'leo_m' });
    let unread = -1;
    service.unread().subscribe(count => unread = count);
    const counted = http.expectOne(call => call.url.endsWith('/network/conversations/unread'));
    // Counted in the background: a failure is not told.
    expect(counted.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    counted.flush({ conversations: 2 });
    expect(unread).toBe(2);
    service.thread(4).subscribe();
    const opened = http.expectOne(call => call.url.endsWith('/network/conversations/4'));
    expect(opened.request.params.has('before')).toBeFalse();
    expect(opened.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.thread(4, 30).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4')).request.params.get('before')).toBe('30');
    // Read again in the background: a failure is not told.
    service.thread(4, null, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.createGroup('Mission Kafka', ['leo_m']).subscribe();
    expect(http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/groups')).request.body)
      .toEqual({ title: 'Mission Kafka', handles: ['leo_m'] });
    service.addMembers(4, ['ines_b']).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/groups/4/members')).request.body).toEqual({ handles: ['ines_b'] });
    service.renameGroup(4, 'Équipe').subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/groups/4/title')).request.body).toEqual({ title: 'Équipe' });
    service.leaveGroup(4).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/groups/4/members/me'));
    service.search('kafka').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/search')).request.params.get('q')).toBe('kafka');
    service.pdf(4, 'EN').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4/pdf')).request.params.get('language')).toBe('EN');
    service.read(4).subscribe();
    http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/conversations/4/read'));
    service.settings(4, { muted: true }).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4/settings')).request.body).toEqual({ muted: true });
    service.send(4, 'Salut').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4/messages')).request.body)
      .toEqual({ text: 'Salut', replyTo: null, opportunityId: null });
    service.send(4, 'Bonjour', 7).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4/messages')).request.body)
      .toEqual({ text: 'Bonjour', replyTo: 7, opportunityId: null });
    service.send(4, '', null, 12).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4/messages')).request.body)
      .toEqual({ text: '', replyTo: null, opportunityId: 12 });
    service.take(9).subscribe();
    http.expectOne(call => call.method === 'POST' && call.url.endsWith('/network/messages/9/pipeline'));
    service.edit(9, 'Bonsoir').subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/messages/9')).request.body).toEqual({ text: 'Bonsoir' });
    service.remove(9).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/messages/9'));
    service.react(9, 'WOW').subscribe();
    expect(http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/network/messages/9/reaction')).request.params.get('reaction'))
      .toBe('WOW');
    service.react(9, null).subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/messages/9/reaction'));
    http.verify();
  });

  it('answers message requests, searches messages, tells the typing and downloads a conversation', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkMessagesService);
    const http = TestBed.inject(HttpTestingController);
    service.requests().subscribe();
    const requests = http.expectOne(call => call.url.endsWith('/network/conversations/requests'));
    expect(requests.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    requests.flush([]);
    service.requests(true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/requests')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    let accepted: unknown;
    service.answerRequest(4, true).subscribe(conversation => accepted = conversation);
    const accept = http.expectOne(call => call.url.endsWith('/network/conversations/4/request'));
    expect(accept.request.method).toBe('PUT');
    accept.flush({ id: 4 });
    expect(accepted).toEqual({ id: 4 });
    let declined: unknown = 'not yet';
    service.answerRequest(4, false).subscribe(conversation => declined = conversation);
    const decline = http.expectOne(call => call.url.endsWith('/network/conversations/4/request'));
    expect(decline.request.method).toBe('DELETE');
    decline.flush(null);
    expect(declined).toBeNull();
    service.answerRequest(4, true, 7).subscribe();
    const acceptV = http.expectOne(call => call.url.endsWith('/network/conversations/4/request'));
    expect(acceptV.request.params.get('version')).toBe('7');
    acceptV.flush({ id: 4 });
    service.answerRequest(4, false, 8).subscribe();
    const declineV = http.expectOne(call => call.url.endsWith('/network/conversations/4/request'));
    expect(declineV.request.params.get('version')).toBe('8');
    declineV.flush(null);

    service.search('Kafka').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/search')).request.params.get('q')).toBe('Kafka');
    service.typing(4).subscribe();
    const typing = http.expectOne(call => call.url.endsWith('/network/conversations/4/typing'));
    expect(typing.request.method).toBe('POST');
    expect(typing.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    service.pdf(4, 'EN').subscribe();
    const pdf = http.expectOne(call => call.url.endsWith('/network/conversations/4/pdf'));
    expect(pdf.request.params.get('language')).toBe('EN');
    expect(pdf.request.responseType).toBe('blob');
    http.verify();
  });

  it('reads and saves the read receipts and typing settings', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkMessagesService);
    const http = TestBed.inject(HttpTestingController);
    service.messaging().subscribe();
    const read = http.expectOne(call => call.url.endsWith('/network/messages/settings') && call.method === 'GET');
    expect(read.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    read.flush({});
    service.saveMessaging({ readReceipts: false } as never).subscribe();
    const saved = http.expectOne(call => call.url.endsWith('/network/messages/settings') && call.method === 'PUT');
    expect(saved.request.body).toEqual({ readReceipts: false });
    saved.flush({});
    // A conversation noted as read in the background, silently.
    service.read(8).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/8/read')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    http.verify();
  });

  it('covers default conversations params, removeMember, and sending messages with files and offerId', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkMessagesService);
    const http = TestBed.inject(HttpTestingController);

    service.conversations().subscribe();
    const list = http.expectOne(call => call.url.endsWith('/network/conversations'));
    expect(list.request.params.get('archived')).toBe('false');
    expect(list.request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();

    service.removeMember(4, 'alice m').subscribe();
    http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/network/groups/4/members/alice%20m'));

    const files = [{ id: 1, fileName: 'cv.pdf', contentType: 'application/pdf', sizeBytes: 123 }];
    service.send(4, 'Look at this', null, null, files as never, 99).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/conversations/4/messages')).request.body)
      .toEqual({ text: 'Look at this', replyTo: null, opportunityId: null, files, offerId: 99 });
    http.verify();
  });
});
