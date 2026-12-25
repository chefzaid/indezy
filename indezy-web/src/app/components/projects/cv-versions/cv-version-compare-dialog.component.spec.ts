import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { AiCvRewrite, CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { CvVersionCompareDialogComponent, compareRows } from './cv-version-compare-dialog.component';

function rewrite(headline: string, mission: string, skills = ['Java', 'Kafka']): AiCvRewrite {
  return {
    headline: { before: 'Développeuse', after: headline }, summary: { before: 'Dix ans.', after: 'Dix ans.' }, skillsBefore: ['Java', 'Kafka'], skills,
    missions: [{ number: 1, id: 42, title: 'Lead Kafka', before: 'Flux.', after: mission }], positions: []
  };
}

const version = (id: number, label: string | null): CvVersion => ({ id, projectId: 42, label, language: 'FR', createdAt: '2026-11-28T10:00:00',
  wording: { headline: null, summary: null, skills: [], missions: [], positions: [] } });

describe('compareRows', () => {
  it('keeps the blocks worded differently, with the words changed, and counts the others', () => {
    const { rows, same } = compareRows(rewrite('Lead Kafka', 'Flux temps réel.'), rewrite('Lead  Kafka', 'Flux temps réel critiques.', ['Kafka', 'Java']));
    expect(rows.map(row => row.key)).toEqual(['skills', 'mission-1']);
    expect(rows[1].params).toEqual({ title: 'Lead Kafka' });
    expect(rows[1].segments.filter(segment => segment.kind === 'added').map(segment => segment.text.trim())).toEqual(['réel critiques.']);
    expect(rows[1].segments.filter(segment => segment.kind === 'removed').map(segment => segment.text.trim())).toEqual(['réel.']);
    expect(same).toBe(2);
  });

  it('shows a block only one of them has as added', () => {
    const right = rewrite('Lead Kafka', 'Flux.');
    right.positions = [{ number: 1, id: 7, title: 'Développeuse', before: null, after: 'Paiements.' }];
    const { rows } = compareRows(rewrite('Lead Kafka', 'Flux.'), right);
    expect(rows.map(row => [row.key, row.segments.map(segment => segment.kind)])).toEqual([['position-1', ['added']]]);
  });
});

describe('CvVersionCompareDialogComponent', () => {
  let service: jasmine.SpyObj<CvVersionService>;

  function create(): { component: CvVersionCompareDialogComponent; element: () => HTMLElement } {
    service = jasmine.createSpyObj<CvVersionService>('CvVersionService', ['review']);
    service.review.and.callFake((_project, id) => of(id === 1 ? rewrite('Lead Kafka', 'Flux.') : rewrite('Kafka lead', 'Flux.')));
    TestBed.configureTestingModule({
      imports: [CvVersionCompareDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: CvVersionService, useValue: service },
        { provide: MAT_DIALOG_DATA, useValue: { projectId: 42, versions: [version(2, 'ESN Alpha'), version(1, null)], left: 1, right: 2 } }]
    });
    const fixture = TestBed.createComponent(CvVersionCompareDialogComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  it('loads both versions once each and shows what differs side by side', () => {
    const { component, element } = create();
    const row = element().querySelector('[data-cv-compare-row="headline"]');
    expect(row?.querySelector('del')?.textContent).toContain('Lead');
    expect(row?.querySelectorAll('ins').length).toBeGreaterThan(0);
    expect(element().querySelector('[data-cv-compare-unchanged]')).not.toBeNull();
    component.left = 2;
    component.load();
    expect(service.review).toHaveBeenCalledTimes(2);
    expect(element().querySelector('[data-cv-compare-same]')).not.toBeNull();
    expect(component.name(version(1, null))).toBe('');
  });

  it('says when a version could not be loaded', () => {
    const { component, element } = create();
    service.review.and.returnValue(throwError(() => new Error('down')));
    (component as unknown as { reviews: Map<number, AiCvRewrite> }).reviews.clear();
    component.load();
    expect(element().querySelector('[role="alert"]')).not.toBeNull();
  });

  it('handles null titles/wordings, left-only removed blocks, and headline fallback in name()', () => {
    const left: AiCvRewrite = {
      headline: { before: null, after: null },
      summary: { before: null, after: null },
      skillsBefore: [],
      skills: ['Java'],
      missions: [{ number: 1, id: 10, title: null as unknown as string, before: null, after: null }],
      positions: [{ number: 2, id: 20, title: 'Engineer', before: null, after: 'Old text' }]
    };
    const right: AiCvRewrite = {
      headline: { before: null, after: 'New Headline' },
      summary: { before: null, after: null },
      skillsBefore: [],
      skills: ['Java'],
      missions: [],
      positions: []
    };
    const { rows, same } = compareRows(left, right);
    expect(same).toBe(2); // summary & skills
    expect(rows.map(r => r.key)).toEqual(['headline', 'mission-1', 'position-2']);
    expect(rows[2].segments.some(s => s.kind === 'removed')).toBeTrue();

    const { component } = create();
    const withHeadline: CvVersion = { ...version(3, null), wording: { headline: 'Java Architect', summary: null, skills: [], missions: [], positions: [] } };
    expect(component.name(withHeadline)).toBe('Java Architect');
    expect(component.name(version(2, 'ESN Alpha'))).toBe('ESN Alpha');
  });
});
