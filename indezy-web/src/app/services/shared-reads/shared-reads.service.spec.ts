import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Observable, throwError } from 'rxjs';

import { SharedReads } from './shared-reads.service';
import { sharedReadsInterceptor } from './shared-reads.interceptor';

describe('SharedReads', () => {
  let reads: SharedReads;
  let http: HttpClient;
  let server: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([sharedReadsInterceptor])), provideHttpClientTesting()] });
    reads = TestBed.inject(SharedReads);
    http = TestBed.inject(HttpClient);
    server = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    server.verify();
    localStorage.removeItem('indezy_token');
  });

  const membership = (): Observable<unknown> => reads.share('membership', () => http.get('/api/network/membership'));
  const pending = () => server.match(call => call.url === '/api/network/membership');

  it('shares the reads made at once, for a few seconds', () => {
    jasmine.clock().install();
    jasmine.clock().mockDate(new Date(2026, 10, 30, 9, 0, 0));
    try {
      const seen: unknown[] = [];
      membership().subscribe(value => seen.push(value));
      membership().subscribe(value => seen.push(value));
      const first = pending();
      expect(first.length).toBe(1);
      first[0].flush({ joined: true });
      expect(seen).toEqual([{ joined: true }, { joined: true }]);

      jasmine.clock().tick(5001);
      membership().subscribe();
      const later = pending();
      expect(later.length).toBe(1);
      later[0].flush({ joined: true });
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('reads again after any write, and after a failure', () => {
    membership().subscribe();
    pending()[0].flush({ joined: false });

    http.put('/api/network/membership', {}).subscribe();
    server.expectOne(call => call.method === 'PUT').flush({ joined: true });
    membership().subscribe({ error: () => undefined });
    pending()[0].flush('down', { status: 500, statusText: 'Server Error' });

    let failed = false;
    reads.share('other', () => throwError(() => new Error('down'))).subscribe({ error: () => failed = true });
    expect(failed).toBeTrue();
    membership().subscribe();
    const again = pending();
    expect(again.length).toBe(1);
    again[0].flush({ joined: true });
  });

  it('keeps a read for the session that made it', () => {
    localStorage.setItem('indezy_token', 'alice');
    membership().subscribe();
    pending()[0].flush({ handle: 'alice' });
    localStorage.setItem('indezy_token', 'bob');
    membership().subscribe();
    const bobs = pending();
    expect(bobs.length).toBe(1);
    bobs[0].flush({ handle: 'bob' });
  });
});
