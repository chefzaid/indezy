import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ProjectService } from './project.service';

describe('ProjectService', () => {
  let service: ProjectService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ProjectService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('moves an opportunity to another stage, saying why only when given', () => {
    service.updateStatus(3, 'ABANDONED' as never, { lostReason: 'RATE' } as never).subscribe();
    const refused = http.expectOne(call => call.url.endsWith('/projects/3/status'));
    expect(refused.request.method).toBe('PATCH');
    expect(refused.request.params.get('status')).toBe('ABANDONED');
    expect(refused.request.params.get('lostReason')).toBe('RATE');
    service.updateStatus(3, 'OFFER' as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/status')).request.params.has('lostReason')).toBeFalse();
  });

  it('archives, restores and changes several opportunities at once', () => {
    service.archive(3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/archive')).request.method).toBe('PATCH');
    service.restore(3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/restore')).request.method).toBe('PATCH');
    let updated = 0;
    service.bulkUpdate({ ids: [3, 4], archive: true } as never).subscribe(answer => updated = answer.updated);
    const bulk = http.expectOne(call => call.url.endsWith('/projects/bulk'));
    expect(bulk.request.body).toEqual({ ids: [3, 4], archive: true });
    bulk.flush({ updated: 2 });
    expect(updated).toBe(2);
  });

  it('replaces a mission\'s contract checklist and reads the clauses still running', () => {
    service.replaceContractChecks(3, [{ label: 'Kbis', done: true }] as never).subscribe();
    const checks = http.expectOne(call => call.url.endsWith('/projects/3/contract-checks'));
    expect(checks.request.method).toBe('PUT');
    expect(checks.request.body).toEqual({ checks: [{ label: 'Kbis', done: true }] });
    service.getNonSolicitations(1).subscribe();
    // Read beside a page or the board: a failure leaves them unmarked, untold.
    const clauses = http.expectOne(call => call.url.endsWith('/projects/non-solicitation/1'));
    expect(clauses.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    clauses.flush([]);
  });
});
