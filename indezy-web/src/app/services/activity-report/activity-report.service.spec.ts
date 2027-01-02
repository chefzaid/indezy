import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';

import { ActivityReportService, REPORT_TOKEN_HEADER } from './activity-report.service';
import { ActivityReportDecision, ActivityReportUpdate } from '../../models/activity-report.models';

describe('ActivityReportService', () => {
  let service: ActivityReportService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()]
    });
    service = TestBed.inject(ActivityReportService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('fetches, saves, submits, updates validators, renews, reopens, and downloads PDFs', () => {
    service.getReports(7).subscribe();
    const r1 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports') && req.method === 'GET');
    r1.flush([]);

    service.getReport(7, 2026, 5).subscribe();
    http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5') && req.method === 'GET').flush({});

    const update: ActivityReportUpdate = { comment: 'OK', days: [] };
    service.save(7, 2026, 5, update).subscribe();
    const rSave = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5') && req.method === 'PUT');
    expect(rSave.request.body).toEqual(update);
    rSave.flush({});

    // submit with 0, 1, and 2 validators
    service.submit(7, 2026, 5).subscribe();
    const rSub0 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/submit'));
    expect(rSub0.request.body).toBeNull();
    rSub0.flush({});

    service.submit(7, 2026, 5, 11).subscribe();
    const rSub1 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/submit'));
    expect(rSub1.request.body).toEqual({ validatorContactId: 11 });
    rSub1.flush({});

    service.submit(7, 2026, 5, 11, 12).subscribe();
    const rSub2 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/submit'));
    expect(rSub2.request.body).toEqual({ validatorContactId: 11, secondaryValidatorContactId: 12 });
    rSub2.flush({});

    // setValidator with 1 or 2 args
    service.setValidator(7, 2026, 5, 11).subscribe();
    const rVal1 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/validator'));
    expect(rVal1.request.body).toEqual({ contactId: 11 });
    rVal1.flush({});

    service.setValidator(7, 2026, 5, 11, null).subscribe();
    const rVal2 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/validator'));
    expect(rVal2.request.body).toEqual({ contactId: 11, secondaryContactId: null });
    rVal2.flush({});

    service.setValidator(7, 2026, 5, 11, 12, 3).subscribe();
    const rVal3 = http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/validator') && req.method === 'PUT');
    expect(rVal3.request.body).toEqual({ contactId: 11, secondaryContactId: 12, version: 3 });
    rVal3.flush({});

    service.renewLink(7, 2026, 5).subscribe();
    http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/link') && req.method === 'POST').flush({});

    service.reopen(7, 2026, 5).subscribe();
    http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/reopen') && req.method === 'POST').flush({});

    // downloadPdf with & without mission log
    service.downloadPdf(7, 2026, 5).subscribe();
    http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/pdf')).flush(new Blob());

    service.downloadPdf(7, 2026, 5, true).subscribe();
    http.expectOne(req => req.url.endsWith('/projects/7/activity-reports/2026/5/pdf?includeMissionLog=true')).flush(new Blob());
  });

  it('sends the validation token in X-Report-Token header for public endpoints', () => {
    service.getPublicReport('tok-123').subscribe();
    const rPub = http.expectOne(req => req.url.endsWith('/public/activity-reports'));
    expect(rPub.request.headers.get(REPORT_TOKEN_HEADER)).toBe('tok-123');
    rPub.flush({});

    service.downloadPublicPdf('tok-123').subscribe();
    const rPdf = http.expectOne(req => req.url.endsWith('/public/activity-reports/pdf'));
    expect(rPdf.request.headers.get(REPORT_TOKEN_HEADER)).toBe('tok-123');
    rPdf.flush(new Blob());

    const decision: ActivityReportDecision = { approved: true, validatorName: 'Claire', comment: 'Good' };
    service.decide('tok-123', decision).subscribe();
    const rDec = http.expectOne(req => req.url.endsWith('/public/activity-reports/decision') && req.method === 'POST');
    expect(rDec.request.headers.get(REPORT_TOKEN_HEADER)).toBe('tok-123');
    expect(rDec.request.body).toEqual(decision);
    rDec.flush({});
  });
});
