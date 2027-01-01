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

  it('covers CRUD, match 200/204, silent freelance lookup, tags, mission lifecycle, kanban, notes, stats and CSV export', () => {
    service.getById(3).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3') && call.method === 'GET').request.method).toBe('GET');

    let matchResult: unknown = 'unset';
    service.getMatch(3).subscribe(r => matchResult = r);
    const match204 = http.expectOne(call => call.url.endsWith('/projects/3/match'));
    expect(match204.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    match204.flush(null, { status: 204, statusText: 'No Content' });
    expect(matchResult).toBeNull();

    service.getMatch(4).subscribe(r => matchResult = r);
    http.expectOne(call => call.url.endsWith('/projects/4/match')).flush({ score: 88 });
    expect(matchResult).toEqual({ score: 88 });

    service.getByFreelanceId(1).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/by-freelance/1')).request.context.get(SILENT_HTTP_ERRORS)).toBeFalse();
    service.getByFreelanceId(1, true).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/by-freelance/1')).request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.renameTag(1, 'Spring', 'Spring Boot').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/by-freelance/1/tags/rename')).request.body).toEqual({ from: 'Spring', to: 'Spring Boot' });

    service.getByClientId(9).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/by-client/9') && call.method === 'GET');

    service.create({ role: 'Architect' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects') && call.method === 'POST').request.body).toEqual({ role: 'Architect' });

    service.update(3, { role: 'Lead' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3') && call.method === 'PUT').request.body).toEqual({ role: 'Lead' });

    service.delete(3).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/3') && call.method === 'DELETE');

    service.toggleFavorite(3).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/3/favorite') && call.method === 'PATCH');

    service.endMission(3, '2026-10-31', 'Done').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/end') && call.method === 'PATCH').request.body)
      .toEqual({ endedOn: '2026-10-31', reason: 'Done' });

    service.resumeMission(3).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/3/resume') && call.method === 'PATCH');

    service.getKanbanBoard(1).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/kanban/1')).request.params.has('seasonId')).toBeFalse();
    service.getKanbanBoard(1, 7).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/kanban/1')).request.params.get('seasonId')).toBe('7');

    service.reorderKanbanColumn(1, [4, 2, 9]).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/kanban/1/reorder') && call.method === 'PUT').request.body).toEqual([4, 2, 9]);

    service.downloadYearlySummary(1, null).subscribe();
    const csvAll = http.expectOne(call => call.url.endsWith('/projects/export/csv/1'));
    expect(csvAll.request.params.get('language')).toBe('FR');
    expect(csvAll.request.params.has('year')).toBeFalse();
    expect(csvAll.request.responseType).toBe('blob');

    service.downloadYearlySummary(1, 2026, 'EN').subscribe();
    const csvYear = http.expectOne(call => call.url.endsWith('/projects/export/csv/1'));
    expect(csvYear.request.params.get('language')).toBe('EN');
    expect(csvYear.request.params.get('year')).toBe('2026');

    service.getProjectNotes(3).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/3/notes') && call.method === 'GET');
    service.addProjectNote(3, 'Hello').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/notes') && call.method === 'POST').request.body).toEqual({ content: 'Hello' });
    service.updateProjectNote(3, 8, 'Updated').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/notes/8') && call.method === 'PUT').request.body).toEqual({ content: 'Updated' });
    service.deleteProjectNote(3, 8).subscribe();
    http.expectOne(call => call.url.endsWith('/projects/3/notes/8') && call.method === 'DELETE');

    service.getDashboardStats(1, null).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/stats/dashboard/1')).request.params.has('seasonId')).toBeFalse();
    service.getDashboardStats(1, 5).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/stats/dashboard/1')).request.params.get('seasonId')).toBe('5');
  });

  it('forwards optional optimistic-lock versions on lifecycle, favorite, archive and checklist mutations', () => {
    service.updateStatus(3, 'WON' as never, undefined, 2).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/status')).request.params.get('version')).toBe('2');

    service.toggleFavorite(3, 4).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/favorite')).request.params.get('version')).toBe('4');

    service.endMission(3, '2026-10-31', 'Done', 5).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/end')).request.body)
      .toEqual({ endedOn: '2026-10-31', reason: 'Done', version: 5 });

    service.resumeMission(3, 6).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/resume')).request.params.get('version')).toBe('6');

    service.archive(3, 7).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/archive')).request.params.get('version')).toBe('7');

    service.restore(3, 8).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/restore')).request.params.get('version')).toBe('8');

    service.replaceContractChecks(3, [{ label: 'Kbis', done: true }] as never, 9).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/contract-checks')).request.body)
      .toEqual({ checks: [{ label: 'Kbis', done: true }], version: 9 });

    service.updateProjectNote(3, 8, 'Updated', 10).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/projects/3/notes/8')).request.body)
      .toEqual({ content: 'Updated', version: 10 });
  });
});
