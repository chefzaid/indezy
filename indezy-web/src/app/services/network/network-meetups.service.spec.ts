import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { NetworkMeetupsService } from './network-meetups.service';

describe('NetworkMeetupsService', () => {
  const url = `${environment.apiUrl}/network/events`;
  let service: NetworkMeetupsService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(NetworkMeetupsService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists, manages, exports, and comments on network events', () => {
    service.list('PAST', 'java', 'lyon', 2).subscribe();
    const listed = http.expectOne(req => req.url === url);
    expect(listed.request.params.get('scope')).toBe('PAST');
    expect(listed.request.params.get('tag')).toBe('java');
    expect(listed.request.params.get('q')).toBe('lyon');
    expect(listed.request.params.get('page')).toBe('2');
    listed.flush({ meetups: [], page: 2, more: false });

    service.list().subscribe();
    const defaultList = http.expectOne(req => req.url === url);
    expect(defaultList.request.params.has('tag')).toBeFalse();
    defaultList.flush({ meetups: [], page: 0, more: false });

    service.get(3).subscribe();
    expect(http.expectOne(`${url}/3`).request.method).toBe('GET');

    const payload = { title: 'Java Meetup', description: null, startsAt: '2026-11-20T18:00:00Z', endsAt: null,
      online: true, place: null, link: 'https://example.test', tags: ['java'] };
    service.create(payload).subscribe();
    expect(http.expectOne(url).request.method).toBe('POST');

    service.update(3, payload).subscribe();
    expect(http.expectOne(`${url}/3`).request.method).toBe('PUT');

    service.cancel(3).subscribe();
    expect(http.expectOne(`${url}/3`).request.method).toBe('DELETE');

    service.attend(3, 'GOING').subscribe();
    const going = http.expectOne(req => req.url === `${url}/3/attendance`);
    expect(going.request.method).toBe('PUT');
    expect(going.request.params.get('status')).toBe('GOING');
    going.flush({});

    service.attend(3, null).subscribe();
    expect(http.expectOne(`${url}/3/attendance`).request.method).toBe('DELETE');

    service.attendees(3).subscribe();
    expect(http.expectOne(`${url}/3/attendees`).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.ics(3).subscribe();
    expect(http.expectOne(`${url}/3/ics`).request.responseType).toBe('blob');

    service.comments(3).subscribe();
    expect(http.expectOne(`${url}/3/comments`).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.addComment(3, 'See you there!').subscribe();
    const added = http.expectOne(`${url}/3/comments`);
    expect(added.request.method).toBe('POST');
    expect(added.request.body).toEqual({ text: 'See you there!' });
    added.flush({});

    service.deleteComment(3, 9).subscribe();
    expect(http.expectOne(`${url}/3/comments/9`).request.method).toBe('DELETE');
  });
});
