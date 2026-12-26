import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { environment } from '../../../environments/environment';
import { AiService, aiBlobErrorKey, aiErrorKey, keptCvErrorKey, postingPdfErrorKey } from './ai.service';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

describe('AiService', () => {
  it('reads the status, sets and removes the own key, reads a posting and drafts a message', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(AiService);
    const http = TestBed.inject(HttpTestingController);
    const url = `${environment.apiUrl}/ai`;
    service.status().subscribe();
    const status = http.expectOne(`${url}/status`);
    expect(status.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    status.flush({});
    service.setKey('sk-ant-x', 'claude-haiku-5-5').subscribe();
    const key = http.expectOne(`${url}/key`);
    expect(key.request.method).toBe('PUT');
    expect(key.request.body).toEqual({ apiKey: 'sk-ant-x', model: 'claude-haiku-5-5' });
    key.flush({});
    service.removeKey().subscribe();
    expect(http.expectOne(`${url}/key`).request.method).toBe('DELETE');
    service.readPosting('Mission Java').subscribe();
    expect(http.expectOne(`${url}/posting`).request.body).toEqual({ text: 'Mission Java' });
    service.weigh(4, 'EN', 'Remote first').subscribe();
    expect(http.expectOne(`${url}/fit`).request.body).toEqual({ projectId: 4, language: 'EN', priorities: 'Remote first' });
    service.chatHistory(4).subscribe();
    http.expectOne(`${url}/chat/4`).flush([]);
    service.ask(4, 'Comment préparer ?').subscribe();
    expect(http.expectOne(`${url}/chat/4`).request.body).toEqual({ text: 'Comment préparer ?' });
    service.clearChat(4).subscribe();
    expect(http.expectOne(`${url}/chat/4`).request.method).toBe('DELETE');
    service.offerVerdict(9).subscribe(verdict => expect(verdict).toBeNull());
    http.expectOne(`${url}/offers/9/verdict`).flush(null, { status: 204, statusText: 'No Content' });
    service.triageOffer(9, 'FR').subscribe();
    expect(http.expectOne(`${url}/offers/9/verdict?language=FR`).request.method).toBe('POST');
    service.draftMessage(4, 'FOLLOW_UP', 'FR', null).subscribe();
    expect(http.expectOne(`${url}/message`).request.body).toEqual({ projectId: 4, kind: 'FOLLOW_UP', language: 'FR', notes: null });
    service.postingPdfText(new File(['%PDF'], 'a.pdf')).subscribe();
    const pdf = http.expectOne(`${url}/posting/pdf`);
    expect(pdf.request.body instanceof FormData).toBeTrue();
    pdf.flush({ text: 'x', cut: false });
    service.profileImport(new File(['%PDF'], 'cv.pdf')).subscribe();
    const cv = http.expectOne(`${url}/profile-import`);
    expect(cv.request.body instanceof FormData).toBeTrue();
    cv.flush({ languages: [], skills: [] });
    service.suggestRate({ role: 'Lead', techStack: null, workMode: null, remoteDaysPerMonth: null, place: null, durationInMonths: null,
      description: null, language: 'FR' }).subscribe();
    expect(http.expectOne(`${url}/rate`).request.body.role).toBe('Lead');
    service.availability('EN').subscribe();
    expect(http.expectOne(`${url}/availability?language=EN`).request.method).toBe('POST');
    service.polish('point', 'bonjour', 'FORMAL').subscribe();
    expect(http.expectOne(`${url}/polish`).request.body).toEqual({ subject: 'point', body: 'bonjour', tone: 'FORMAL' });
    service.reviewDossier(4, 'EN').subscribe();
    expect(http.expectOne(`${url}/dossier/4/review?language=EN`).request.method).toBe('POST');
    service.reviewOfferDossier(5, 'FR').subscribe();
    expect(http.expectOne(`${url}/offers/5/dossier/review?language=FR`).request.method).toBe('POST');
    service.reviewDossier(4, 'EN', true).subscribe();
    http.expectOne(`${url}/dossier/4/review?language=EN&fromFile=true`);
    service.reviewOfferDossier(5, 'FR', true).subscribe();
    http.expectOne(`${url}/offers/5/dossier/review?language=FR&fromFile=true`);
    service.reviewKeptCv({ projectId: 4 }).subscribe();
    expect(http.expectOne(`${url}/kept-cv/projects/4/review`).request.method).toBe('POST');
    service.reviewKeptCv({ offerId: 5 }).subscribe();
    http.expectOne(`${url}/kept-cv/offers/5/review`);
    service.reviewKeptCv({ posting: 'Mission Kafka' }).subscribe();
    expect(http.expectOne(`${url}/kept-cv/posting/review`).request.body).toEqual({ text: 'Mission Kafka' });
    service.reviewKeptCv({ positioning: 'Tech lead Kafka' }).subscribe();
    expect(http.expectOne(`${url}/kept-cv/positioning/review`).request.body).toEqual({ positioning: 'Tech lead Kafka' });
    service.translateKeptCv('EN').subscribe();
    expect(http.expectOne(`${url}/kept-cv/translate?language=EN`).request.method).toBe('POST');
    service.keptCvDocx([{ number: 2, before: 'Paie.', text: 'Paie Kafka.' }]).subscribe();
    const written = http.expectOne(`${url}/kept-cv/docx`);
    expect(written.request.body).toEqual({ paragraphs: [{ number: 2, before: 'Paie.', text: 'Paie Kafka.' }] });
    expect(written.request.responseType).toBe('blob');
    service.reviewPostingDossier('Mission Kafka', 'FR').subscribe();
    expect(http.expectOne(`${url}/dossier/posting/review?language=FR`).request.body).toEqual({ text: 'Mission Kafka' });
    service.refineCv({ text: 'Paie.', refinement: 'SHORTER', focus: null, locked: ['Paie'], language: 'FR' }).subscribe();
    expect(http.expectOne(`${url}/cv/refine`).request.body.locked).toEqual(['Paie']);
    service.cvQuestions([{ key: 'mission-1', text: 'Paie.' }], 'EN').subscribe();
    expect(http.expectOne(`${url}/cv/questions`).request.body).toEqual({ blocks: [{ key: 'mission-1', text: 'Paie.' }], language: 'EN' });
    http.verify();
  });

  it('tells why a request failed from the server\'s message', () => {
    const failed = (message?: string) => new HttpErrorResponse({ status: 409, error: message ? { message } : null });
    expect(aiErrorKey(failed('AI is not available yet'))).toBe('ai.errors.unavailable');
    expect(aiErrorKey(failed('Your AI allowance for this month is used up: add your own key to go on'))).toBe('ai.errors.accountLimit');
    expect(aiErrorKey(failed("Indezy's AI allowance for this month is used up: add your own key to go on"))).toBe('ai.errors.monthlyLimit');
    expect(aiErrorKey(failed('The AI declined this request'))).toBe('ai.errors.declined');
    expect(aiErrorKey(failed('The AI key was refused: check it'))).toBe('ai.errors.keyRefused');
    expect(aiErrorKey(failed('The AI answer was cut short: shorten the text'))).toBe('ai.errors.tooLong');
    expect(aiErrorKey(failed("The AI changed the message's variables: polish it again"))).toBe('ai.errors.variables');
    expect(aiErrorKey(failed('The AI changed a locked phrase: refine the block again or edit it by hand'))).toBe('ai.errors.locked');
    expect(aiErrorKey(failed())).toBe('ai.errors.failed');
  });

  it('tells why a file request failed from the message in its blob body', async () => {
    const blob = (text: string) => new HttpErrorResponse({ status: 409, error: new Blob([text], { type: 'application/json' }) });
    expect(await aiBlobErrorKey(blob('{"message":"Your AI allowance for this month is used up"}'))).toBe('ai.errors.accountLimit');
    expect(await aiBlobErrorKey(blob('{}'))).toBe('ai.errors.failed');
    expect(await aiBlobErrorKey(blob('not json'))).toBe('ai.errors.failed');
    expect(await aiBlobErrorKey(new HttpErrorResponse({ status: 409, error: { message: 'The AI declined this request' } })))
      .toBe('ai.errors.declined');
    expect(await aiBlobErrorKey(new Error('down'))).toBe('ai.errors.failed');
    expect(await aiBlobErrorKey(null)).toBe('ai.errors.failed');
  });

  it('sends each AI request to its endpoint, with its parameters', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(AiService);
    const http = TestBed.inject(HttpTestingController);
    const url = `${environment.apiUrl}/ai`;
    const expect1 = (method: string, path: string) => http.expectOne(call => call.method === method && call.url === `${url}${path}`);
    service.dismissPack(3).subscribe();
    expect1('DELETE', '/autopilot/packs/3');
    service.dismissDraft(4).subscribe();
    expect1('DELETE', '/autopilot/drafts/4');
    service.renewInboxAddress().subscribe();
    expect1('POST', '/inbox-watcher/address');
    service.setTaskModels({ CHAT: 'claude-haiku-5-5' }).subscribe();
    expect(expect1('PUT', '/key/models').request.body).toEqual({ models: { CHAT: 'claude-haiku-5-5' } });
    service.search('kafka').subscribe();
    expect(expect1('POST', '/search').request.body).toEqual({ q: 'kafka' });
    service.offerBrief('Kafka, 650').subscribe();
    expect(expect1('POST', '/offer-brief').request.body).toEqual({ text: 'Kafka, 650' });
    service.applicationPack(5, 'MALT', 'EN').subscribe();
    const pack = expect1('POST', '/offers/5/pack');
    expect([pack.request.params.get('channel'), pack.request.params.get('language')]).toEqual(['MALT', 'EN']);
    service.debrief(6, 'Went well', 'FR').subscribe();
    expect(expect1('POST', '/interview/6/debrief').request.body).toEqual({ notes: 'Went well' });
    service.interview(6, 'EN').subscribe();
    expect(expect1('POST', '/interview/6').request.params.get('language')).toBe('EN');
    service.negotiation(6, 'FR').subscribe();
    expect(expect1('POST', '/negotiation/6').request.params.get('language')).toBe('FR');
    service.prospectionMessages('Dispo', 'Bonjour', [1, 2], 'FR').subscribe();
    expect(expect1('POST', '/prospection/messages').request.body).toEqual({ subject: 'Dispo', body: 'Bonjour', contactIds: [1, 2], language: 'FR' });
    service.rewriteCv('Lead Kafka', 'IMPACT', 'EN', true).subscribe();
    expect(expect1('POST', '/cv/rewrite').request.body).toEqual(jasmine.objectContaining({ positioning: 'Lead Kafka', fromFile: true }));
    const reviewed = { headline: null, summary: null, skills: [], missions: [], positions: [] };
    service.rewrittenCv(reviewed, 'ANONYMOUS', 'EN', 'DOCX').subscribe();
    const word = expect1('POST', '/cv/pdf');
    expect([word.request.params.get('layout'), word.request.params.get('format'), word.request.responseType]).toEqual(['ANONYMOUS', 'DOCX', 'blob']);
    service.approveCv({ headline: 'Lead', summary: null, positions: [] }).subscribe();
    expect1('PUT', '/cv/profile');
    http.verify();
  });

  it('covers autopilot packs, drafts, inbox watcher, project pack, PDF/DOCX defaults, and error-key helpers', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(AiService);
    const http = TestBed.inject(HttpTestingController);
    const url = `${environment.apiUrl}/ai`;

    service.autopilot().subscribe();
    http.expectOne(`${url}/autopilot`).flush({});

    service.autopilotPackForOffer(10).subscribe(res => expect(res).toBeNull());
    http.expectOne(`${url}/autopilot/packs/by-offer/10`).flush(null, { status: 204, statusText: 'No Content' });
    service.autopilotPackForOffer(11).subscribe(res => expect(res).toEqual({ id: 1 } as never));
    http.expectOne(`${url}/autopilot/packs/by-offer/11`).flush({ id: 1 });

    service.sendDraft(7, { subject: 'Hi', body: 'Hello' }).subscribe();
    expect(http.expectOne(`${url}/autopilot/drafts/7/send`).request.method).toBe('POST');

    service.inboxWatcher().subscribe();
    http.expectOne(`${url}/inbox-watcher`).flush({});
    service.disableInboxAddress().subscribe();
    expect(http.expectOne(`${url}/inbox-watcher/address`).request.method).toBe('DELETE');

    service.projectApplicationPack(8, 'MALT', 'FR').subscribe();
    const projPack = http.expectOne(`${url}/projects/8/pack?channel=MALT&language=FR`);
    expect(projPack.request.method).toBe('POST');
    projPack.flush({});

    // Default parameters (fromFile=false, format='PDF')
    service.rewriteCv('Arch', 'CONCISE', 'FR').subscribe();
    expect(http.expectOne(`${url}/cv/rewrite`).request.body).toEqual({ positioning: 'Arch', style: 'CONCISE', language: 'FR' });
    service.rewrittenCv({ headline: null, summary: null, skills: [], missions: [], positions: [] }, 'NAMED', 'FR').subscribe();
    const pdfReq = http.expectOne(`${url}/cv/pdf?layout=NAMED&language=FR`);
    expect(pdfReq.request.responseType).toBe('blob');
    pdfReq.flush(new Blob());

    service.reviewPostingDossier('Mission', 'EN', true).subscribe();
    http.expectOne(`${url}/dossier/posting/review?language=EN&fromFile=true`).flush({});

    // postingPdfErrorKey & keptCvErrorKey branches
    const err = (body: unknown) => new HttpErrorResponse({ status: 400, error: body });
    expect(postingPdfErrorKey(err({ validationErrors: { file: 'PDF is password-protected' } }))).toBe('ai.posting.pdfProtected');
    expect(postingPdfErrorKey(err({ message: 'Contains no text' }))).toBe('ai.posting.pdfNoText');
    expect(postingPdfErrorKey(err(null))).toBe('ai.posting.pdfUnreadable');

    expect(keptCvErrorKey(err({ message: 'This file has no text to translate' }))).toBe('ai.keptCv.noText');
    expect(keptCvErrorKey(err({ message: 'No paragraph long enough' }))).toBe('ai.keptCv.noProse');
    expect(keptCvErrorKey(err({ message: 'Must be a .docx file' }))).toBe('ai.keptCv.notWord');
    expect(keptCvErrorKey(err(null))).toBe('ai.errors.failed');
    http.verify();
  });
});
