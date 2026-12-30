import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { SkillRoiCardComponent } from './skill-roi-card.component';
import { SkillRoiService } from '../../../services/skill-roi/skill-roi.service';
import { SkillRoiReport } from '../../../models/skill-roi.models';

describe('SkillRoiCardComponent', () => {
  let fixture: ComponentFixture<SkillRoiCardComponent>;

  const sample: SkillRoiReport = {
    profileSkills: ['Java'],
    baselineOffers: 60,
    baselineMedianTjm: 650,
    minSampleThreshold: 15,
    topAdjacentSkills: [
      { skill: 'Kubernetes', sampleCount: 25, incrementalOffers: 42, medianTjm: 750, medianDeltaEur: 100, recent30dCount: 15, prior60dCount: 10 }
    ]
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SkillRoiCardComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: SkillRoiService, useValue: { analyze: () => of(sample) } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(SkillRoiCardComponent);
    fixture.detectChanges();
  });

  it('renders top adjacent skills with median TJM delta', () => {
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('[data-skill-roi-card]')).toBeTruthy();
    expect(el.textContent).toContain('Kubernetes');
    expect(el.textContent).toContain('+100 common.eurPerDay');
  });

  it('stays hidden when the skill ROI request fails', () => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [SkillRoiCardComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: SkillRoiService, useValue: { analyze: () => throwError(() => new Error('down')) } }
      ]
    });
    const failed = TestBed.createComponent(SkillRoiCardComponent);
    failed.detectChanges();
    expect(failed.componentInstance.report()).toBeNull();
  });
});
