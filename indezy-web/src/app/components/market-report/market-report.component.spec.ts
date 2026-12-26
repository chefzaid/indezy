import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { AuthService } from '../../services/auth/auth.service';
import { MarketReport, MarketReportComponent } from './market-report.component';

describe('MarketReportComponent', () => {
  const report: MarketReport = {
    quarter: '2026-Q3', from: '2026-07-01', to: '2026-09-30', offers: 120, threshold: 10, overall: { offers: 120, median: 600, low: 520, high: 680 },
    skills: [{ skill: 'Java', figure: { offers: 40, median: 620, low: 560, high: 700 }, previousMedian: 600, bySeniority: { SENIOR: 650 },
      byRegion: {} }],
    regions: [{ regionCode: '11', name: 'Île-de-France', figure: { offers: 60, median: 640, low: 580, high: 700 } }],
    quarters: ['2026-Q3', '2026-Q2']
  };

  function create(authenticated = false, initialQuarter: string | null = null) {
    TestBed.configureTestingModule({
      imports: [MarketReportComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(initialQuarter ? { quarter: initialQuarter } : {}) } } },
        { provide: AuthService, useValue: { isAuthenticated: () => authenticated } }]
    });
    const fixture = TestBed.createComponent(MarketReportComponent);
    fixture.detectChanges();
    return { fixture, http: TestBed.inject(HttpTestingController) };
  }

  it('shows the last quarter by skill, seniority and region, and another quarter on request', () => {
    const { fixture, http } = create();
    http.expectOne(`${environment.apiUrl}/public/market-report`).flush(report);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-market-report-skill="Java"]')?.textContent).toContain('+3 %');
    expect(element.querySelector('[data-market-report-regions]')?.textContent).toContain('Île-de-France');
    expect(element.querySelector('app-public-page-header')).not.toBeNull();
    fixture.componentInstance.load('2026-Q2');
    http.expectOne(request => request.params.get('quarter') === '2026-Q2').flush({ ...report, quarter: '2026-Q2', overall: null, skills: [],
      regions: [] });
    fixture.detectChanges();
    expect(element.querySelector('[data-market-report-empty]')).not.toBeNull();
    expect(fixture.componentInstance.change(500, null)).toBe('—');
  });

  it('says when the report cannot be loaded, once, and reads the quarter asked again on Retry', () => {
    const { fixture, http } = create();
    http.expectOne(`${environment.apiUrl}/public/market-report`).flush(report);
    fixture.componentInstance.load('2026-Q2');
    const failed = http.expectOne(request => request.params.get('quarter') === '2026-Q2');
    // The page says it: no error message on top.
    expect(failed.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    failed.flush('down', { status: 500, statusText: 'Error' });
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-market-report-failed]')?.textContent).toContain('marketReport.loadError');

    element.querySelector<HTMLButtonElement>('[data-market-report-failed] button')?.click();
    http.expectOne(request => request.params.get('quarter') === '2026-Q2').flush({ ...report, quarter: '2026-Q2' });
    fixture.detectChanges();
    expect(element.querySelector('[data-market-report-failed]')).toBeNull();
    http.verify();
  });

  it('filters by skill and region, updates quarter in URL, exports CSV safely, and shows drilldowns when signed in', () => {
    const rich: MarketReport = {
      ...report,
      skills: [
        { skill: 'Java', figure: { offers: 40, median: 620, low: 560, high: 700 }, previousMedian: 600,
          bySeniority: { SENIOR: 650 }, byRegion: { '11': 660 } },
        { skill: '=Python', figure: { offers: 20, median: 540, low: 500, high: 600 }, previousMedian: 600,
          bySeniority: {}, byRegion: {} },
        { skill: 'Go', figure: { offers: 15, median: 600, low: 550, high: 650 }, previousMedian: null,
          bySeniority: {}, byRegion: {} }
      ]
    };
    const { fixture, http } = create(true, '2026-Q3');
    const component = fixture.componentInstance;
    const navSpy = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);

    // No-op CSV before load
    component.exportCsv();

    http.expectOne(req => req.params.get('quarter') === '2026-Q3').flush(rich);
    fixture.detectChanges();

    expect(component.change(540, 600)).toBe('-10 %');
    expect(component.change(600, 600)).toBe('0 %');
    expect(component.selectedRegionName()).toBe('');

    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    // Export without a selected region first, then with a selected region
    component.exportCsv();
    expect(link.download).toBe('indezy-market-report-2026-Q3.csv');

    component.toggleRegion('11');
    expect(component.selectedRegion).toBe('11');
    expect(component.selectedRegionName()).toBe('Île-de-France');

    component.exportCsv();
    expect(link.click).toHaveBeenCalledTimes(2);

    component.skillFilter = 'java';
    expect(component.filteredSkills().map(s => s.skill)).toEqual(['Java']);
    component.skillFilter = '';

    // Switching to a quarter without region '11' clears selectedRegion
    component.selectQuarter('2026-Q2');
    expect(navSpy).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { quarter: '2026-Q2' } }));
    http.expectOne(req => req.params.get('quarter') === '2026-Q2').flush({ ...rich, quarter: '2026-Q2', regions: [] });
    expect(component.selectedRegion).toBeNull();

    component.toggleRegion('11');
    component.toggleRegion('11');
    expect(component.selectedRegion).toBeNull();

    // Unknown selected region falls back to code; null report returns empty skills; English SEO language path
    component.selectedRegion = '99';
    expect(component.selectedRegionName()).toBe('99');
    component.report = null;
    expect(component.filteredSkills()).toEqual([]);
    TestBed.inject(TranslateService).use('en');
    component.load('2026-Q3');
    http.expectOne(req => req.params.get('quarter') === '2026-Q3').flush({ ...rich, quarter: '2026-Q3' });
    expect((component.report as { quarter?: string } | null)?.quarter).toBe('2026-Q3');
    http.verify();
  });
});
