import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { MissionLogService } from './mission-log.service';
import { MissionLogEntry, MissionLogSynthesis, MissionLogWrite } from '../../models';

describe('MissionLogService', () => {
  let service: MissionLogService;
  let http: HttpTestingController;
  const api = environment.apiUrl;

  const entry: MissionLogEntry = {
    id: 3,
    projectId: 12,
    weekStart: '2026-04-06',
    summary: 'Migrated authentication service to OIDC',
    impactTags: ['security', 'delivery'],
    includeInCra: true,
    version: 1
  };

  const payload: MissionLogWrite = {
    weekStart: '2026-04-06',
    summary: 'Migrated authentication service to OIDC',
    impactTags: ['security', 'delivery'],
    includeInCra: true
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), MissionLogService]
    });
    service = TestBed.inject(MissionLogService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists, creates, updates, deletes, and synthesizes mission log entries', () => {
    let entries: MissionLogEntry[] = [];
    service.list(12).subscribe(res => (entries = res));
    const listReq = http.expectOne(`${api}/projects/12/mission-log`);
    expect(listReq.request.method).toBe('GET');
    listReq.flush([entry]);
    expect(entries).toEqual([entry]);

    let created: MissionLogEntry | undefined;
    service.create(12, payload).subscribe(res => (created = res));
    const createReq = http.expectOne(`${api}/projects/12/mission-log`);
    expect(createReq.request.method).toBe('POST');
    expect(createReq.request.body).toEqual(payload);
    createReq.flush(entry);
    expect(created?.id).toBe(3);

    let updated: MissionLogEntry | undefined;
    service.update(12, 3, { ...payload, summary: 'Updated summary', version: 1 }).subscribe(res => (updated = res));
    const updateReq = http.expectOne(`${api}/projects/12/mission-log/3`);
    expect(updateReq.request.method).toBe('PUT');
    expect(updateReq.request.body.summary).toBe('Updated summary');
    updateReq.flush({ ...entry, summary: 'Updated summary', version: 2 });
    expect(updated?.version).toBe(2);

    let deleted = false;
    service.delete(12, 3).subscribe(() => (deleted = true));
    const deleteReq = http.expectOne(`${api}/projects/12/mission-log/3`);
    expect(deleteReq.request.method).toBe('DELETE');
    deleteReq.flush(null);
    expect(deleted).toBeTrue();

    let synthesis: MissionLogSynthesis | undefined;
    service.synthesize(12).subscribe(res => (synthesis = res));
    const synthReq = http.expectOne(`${api}/projects/12/mission-log/synthesize`);
    expect(synthReq.request.method).toBe('POST');
    expect(synthReq.request.body).toEqual({});
    synthReq.flush({
      usedAi: true,
      entriesCount: 1,
      bullets: ['Delivered OIDC migration ahead of schedule'],
      renewalPitch: 'Ready to lead phase 2.'
    });
    expect(synthesis?.usedAi).toBeTrue();
    expect(synthesis?.bullets.length).toBe(1);
  });
});
