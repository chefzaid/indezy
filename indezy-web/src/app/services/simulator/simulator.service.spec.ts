import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { ScenarioRequest, SimulationInput } from '../../models';
import { SimulatorService } from './simulator.service';

describe('SimulatorService', () => {
  let service: SimulatorService;
  let http: HttpTestingController;
  const base = `${environment.apiUrl}/simulators`;
  const sampleInput = { taxYear: 2026, tjm: 650, billedDays: 210, status: 'SASU_IS' } as SimulationInput;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(SimulatorService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('calls simulation, comparison, optimization, reverse, ARE/ARCE, staff ROI, holding, and multi-year endpoints', () => {
    service.compare(sampleInput).subscribe();
    let req = http.expectOne(`${base}/compare`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ input: sampleInput, statuses: null });
    req.flush({});

    service.compare(sampleInput, ['SASU_IS', 'EURL_IS']).subscribe();
    req = http.expectOne(`${base}/compare`);
    expect(req.request.body.statuses).toEqual(['SASU_IS', 'EURL_IS']);
    req.flush({});

    service.simulate(sampleInput).subscribe();
    http.expectOne(`${base}/simulate`).flush({});

    service.expenses(sampleInput).subscribe();
    http.expectOne(`${base}/expenses`).flush({});

    service.vehicle(sampleInput).subscribe();
    http.expectOne(`${base}/vehicle`).flush({});

    service.levers(sampleInput).subscribe();
    http.expectOne(`${base}/levers`).flush({});

    service.sweep(sampleInput).subscribe();
    http.expectOne(`${base}/sweep`).flush({});

    service.crossover(sampleInput).subscribe();
    req = http.expectOne(`${base}/crossover`);
    expect(req.request.body).toEqual({ input: sampleInput, statuses: null });
    req.flush({});

    service.crossover(sampleInput, ['SASU_IS', 'EURL_IS']).subscribe();
    req = http.expectOne(`${base}/crossover`);
    expect(req.request.body.statuses).toEqual(['SASU_IS', 'EURL_IS']);
    req.flush({});

    service.optimize(sampleInput, 'MAX_NET_CASH').subscribe();
    req = http.expectOne(`${base}/optimize`);
    expect(req.request.body).toEqual({ input: sampleInput, objective: 'MAX_NET_CASH' });
    req.flush({});

    service.reverse(sampleInput, 5000).subscribe();
    req = http.expectOne(`${base}/reverse`);
    expect(req.request.body).toEqual({ input: sampleInput, targetNetMonthly: 5000 });
    req.flush({});

    service.areArce(sampleInput, 24).subscribe();
    req = http.expectOne(`${base}/are-arce`);
    expect(req.request.body).toEqual({ input: sampleInput, horizonMonths: 24 });
    req.flush({});

    service.staffRoi(sampleInput).subscribe();
    http.expectOne(`${base}/staff-roi`).flush({});

    service.holding(sampleInput).subscribe();
    http.expectOne(`${base}/holding`).flush({});

    service.project(sampleInput, []).subscribe();
    req = http.expectOne(`${base}/project`);
    expect(req.request.body).toEqual({ baseInput: sampleInput, steps: [] });
    req.flush({});
  });

  it('calls prefill, parameters, scenario CRUD, exports, and AI review endpoints', () => {
    service.prefill().subscribe();
    http.expectOne(`${base}/prefill`).flush({});

    service.parameters().subscribe();
    http.expectOne(`${base}/parameters/2026`).flush({});

    service.parameters(2027).subscribe();
    http.expectOne(`${base}/parameters/2027`).flush({});

    service.listScenarios().subscribe();
    http.expectOne(`${base}/scenarios`).flush([]);

    const scenarioReq: ScenarioRequest = {
      name: 'Base',
      description: 'Baseline',
      taxYear: 2026,
      favorite: false,
      input: sampleInput
    };
    service.createScenario(scenarioReq).subscribe();
    const post = http.expectOne(`${base}/scenarios`);
    expect(post.request.method).toBe('POST');
    post.flush({});

    service.updateScenario(7, scenarioReq).subscribe();
    const put = http.expectOne(`${base}/scenarios/7`);
    expect(put.request.method).toBe('PUT');
    put.flush({});

    service.deleteScenario(7).subscribe();
    const del = http.expectOne(`${base}/scenarios/7`);
    expect(del.request.method).toBe('DELETE');
    del.flush(null);

    service.exportPdf(7).subscribe();
    const pdfFr = http.expectOne(`${base}/scenarios/7/export/pdf?language=FR`);
    expect(pdfFr.request.responseType).toBe('blob');
    pdfFr.flush(new Blob(['pdf']));

    service.exportPdf(7, 'EN').subscribe();
    http.expectOne(`${base}/scenarios/7/export/pdf?language=EN`).flush(new Blob(['pdf']));

    service.exportCsv(7).subscribe();
    const csv = http.expectOne(`${base}/scenarios/7/export/csv`);
    expect(csv.request.responseType).toBe('blob');
    csv.flush(new Blob(['csv']));

    service.aiReview(7).subscribe();
    http.expectOne(`${base}/scenarios/7/ai-review`).flush({});
  });
});
