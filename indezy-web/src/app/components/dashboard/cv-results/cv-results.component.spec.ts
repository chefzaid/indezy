import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { CvResult } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { CvResultsComponent } from './cv-results.component';

const result = (profileId: number, enough: boolean): CvResult => ({ profileId, name: 'Profile ' + profileId, sent: enough ? 8 : 2, contacts: enough ? 8 : 2,
  answered: enough ? 3 : 1, opportunities: 2, interviews: 1, won: 1, wonRate: enough ? 650 : null, enough });

describe('CvResultsComponent', () => {
  function create(results: (months: number) => CvResult[] | null) {
    const service = jasmine.createSpyObj<CvProfileService>('CvProfileService', ['results']);
    service.results.and.callFake(months => {
      const found = results(months);
      return found === null ? throwError(() => new Error('down')) : of(found);
    });
    TestBed.configureTestingModule({
      imports: [CvResultsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: CvProfileService, useValue: service },
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }]
    });
    const fixture = TestBed.createComponent(CvResultsComponent);
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, service, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  it('lists an opportunity\'s CV version on its own line, linking to the opportunity', () => {
    const { element } = create(() => [result(1, true), { ...result(0, false), profileId: null, name: 'For Acme', sent: 1, versionId: 5, projectId: 70 }]);
    expect(element().querySelector('[data-cv-result="1"] .version')).toBeNull();
    const version = element().querySelector('[data-cv-result-version="5"]');
    expect(version?.textContent).toContain('For Acme');
    expect(version?.textContent).toContain('cvResults.few');
    expect(version?.querySelector('a.version')?.getAttribute('href')).toBe('/projects/70');
  });

  it('ranks the profiles sent often enough, the others said too few, and keeps the card to switch the months', () => {
    const { component, element, service } = create(months => months === 6 ? [result(1, true), result(2, false)] : []);
    expect(element().querySelectorAll('[data-cv-result]').length).toBe(2);
    expect(element().querySelector('[data-cv-result="1"]')?.textContent).toContain('cvResults.row');
    expect(element().querySelector('[data-cv-result="2"]')?.textContent).toContain('cvResults.few');
    // Applications only: what they came to; with emails too, their count beside.
    component.results = [{ ...result(3, false), sent: 0, contacts: 0, answered: 0, applications: 2 }, { ...result(1, true), applications: 1 }];
    expect(element().querySelector('[data-cv-result="3"]')?.textContent).toContain('cvResults.applied');
    expect(element().querySelector('[data-cv-result="3"]')?.textContent).not.toContain('cvResults.few');
    expect(element().querySelector('[data-cv-result="1"] [data-cv-result-applications]')).not.toBeNull();
    component.results = [result(1, true), result(2, false)];
    // The rate the missions were won at, when there is one.
    expect(element().querySelector('[data-cv-result="1"] [data-cv-result-rate]')?.textContent).toContain('cvResults.wonRate');
    expect(component.rate(result(1, true))).toBe(38);
    expect(component.rate({ ...result(1, true), contacts: 0 })).toBe(0);
    component.months = 12;
    component.load();
    expect(service.results).toHaveBeenCalledWith(12);
    expect(element().querySelector('[data-cv-results-none]')).not.toBeNull();
  });

  it('looks over 12 months when nothing went out in the last 6, and shows nothing without any', () => {
    const widened = create(months => months === 12 ? [result(1, true)] : []);
    expect(widened.component.months).toBe(12);
    expect(widened.element().querySelector('[data-cv-results]')).not.toBeNull();
    TestBed.resetTestingModule();
    expect(create(() => []).element().querySelector('[data-cv-results]')).toBeNull();
    TestBed.resetTestingModule();
    expect(create(() => null).component.results).toEqual([]);
    TestBed.resetTestingModule();
    expect(create(() => undefined as unknown as CvResult[]).component.results).toEqual([]);
  });
});
