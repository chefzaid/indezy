import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { CompanyReputationService, CompanyReputationSummary } from '../../../services/company-reputation/company-reputation.service';
import { CompanyReputationBadgeComponent } from './company-reputation-badge.component';

describe('CompanyReputationBadgeComponent', () => {
  const sample: CompanyReputationSummary = {
    companyKey: 'siren:552100554',
    companyName: 'Acme Conseil',
    siren: '552100554',
    kind: 'ESN',
    reviewCount: 6,
    missionCount: 4,
    interviewCount: 2,
    missionOverall: 4.3,
    paymentAverage: 4.5,
    rateAverage: 4.2,
    interviewOverall: 3.8,
    wouldWorkAgainPercent: 85,
    verifiedBillingCount: 3,
    paymentDays: 32,
    marginLow: 16,
    marginHigh: 22,
    offerRate: 45,
    negativeSignalCount: 1,
    topRedFlags: ['GHOSTING'],
    inMyCrm: false,
    myClientId: null
  };

  let reputation: jasmine.SpyObj<CompanyReputationService>;

  function create(
    result: CompanyReputationSummary | null,
    inputs: { name?: string | null; siren?: string | null; compact?: boolean; showMargin?: boolean } = { name: 'Acme Conseil' }
  ): ComponentFixture<CompanyReputationBadgeComponent> {
    TestBed.resetTestingModule();
    reputation = jasmine.createSpyObj<CompanyReputationService>('CompanyReputationService', ['lookupCached']);
    reputation.lookupCached.and.returnValue(of(result));
    TestBed.configureTestingModule({
      imports: [CompanyReputationBadgeComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: CompanyReputationService, useValue: reputation }
      ]
    });
    const fixture = TestBed.createComponent(CompanyReputationBadgeComponent);
    if (inputs.name !== undefined) {
      fixture.componentRef.setInput('name', inputs.name);
    }
    if (inputs.siren !== undefined) {
      fixture.componentRef.setInput('siren', inputs.siren);
    }
    if (inputs.compact !== undefined) {
      fixture.componentRef.setInput('compact', inputs.compact);
    }
    if (inputs.showMargin !== undefined) {
      fixture.componentRef.setInput('showMargin', inputs.showMargin);
    }
    fixture.detectChanges();
    return fixture;
  }

  it('renders rating, payment delay, margin range, red flag, and emits click', () => {
    const fixture = create(sample, { name: 'Acme Conseil', compact: true, showMargin: true });
    const badge = fixture.nativeElement.querySelector('[data-company-reputation-badge]') as HTMLAnchorElement;
    expect(badge).not.toBeNull();
    expect(badge.classList.contains('good')).toBeTrue();
    expect(badge.classList.contains('compact')).toBeTrue();
    expect(badge.textContent).toContain('4.3');
    expect(badge.textContent).toContain('(6)');
    expect(badge.textContent).toContain('32');
    expect(badge.textContent).toContain('16–22%');
    expect(badge.querySelector('.rep-flag')).not.toBeNull();
    expect(fixture.componentInstance.tooltipText).toContain('Acme Conseil');

    let clicked = false;
    fixture.componentInstance.clicked.subscribe(() => {
      clicked = true;
    });
    badge.click();
    expect(clicked).toBeTrue();
  });

  it('hides badge when lookup returns null or no signals and covers mid/low/neutral tones', () => {
    const emptyFixture = create(null, { name: '' });
    expect(emptyFixture.nativeElement.querySelector('[data-company-reputation-badge]')).toBeNull();
    expect(emptyFixture.componentInstance.tooltipText).toBe('');
    expect(emptyFixture.componentInstance.toneClass).toBe('neutral');

    const noSignals: CompanyReputationSummary = {
      ...sample,
      reviewCount: 0,
      missionOverall: null,
      interviewOverall: null,
      paymentDays: null,
      marginLow: null,
      marginHigh: null,
      negativeSignalCount: 0
    };
    const zeroFixture = create(noSignals, { name: 'Empty Co' });
    expect(zeroFixture.nativeElement.querySelector('[data-company-reputation-badge]')).toBeNull();

    const midFixture = create({ ...sample, missionOverall: null, interviewOverall: 3.4, paymentDays: 60 }, { name: 'Mid Co' });
    expect(midFixture.componentInstance.toneClass).toBe('mid');

    const lowFixture = create({ ...sample, missionOverall: 2.3, paymentDays: null, marginLow: null, marginHigh: null, negativeSignalCount: 0, wouldWorkAgainPercent: null }, { name: 'Low Co' });
    expect(lowFixture.componentInstance.toneClass).toBe('low');

    const payOnlyFixture = create({ ...sample, reviewCount: 0, missionOverall: null, interviewOverall: null, paymentDays: 29 }, { name: 'Pay Co' });
    expect(payOnlyFixture.componentInstance.toneClass).toBe('neutral');
    expect(payOnlyFixture.nativeElement.querySelector('[data-company-reputation-badge]')).not.toBeNull();

    const marginOnlyFixture = create(
      { ...sample, reviewCount: 0, missionOverall: null, interviewOverall: null, paymentDays: null, marginLow: 15, marginHigh: 20 },
      { name: 'Margin Co', showMargin: true }
    );
    expect(marginOnlyFixture.componentInstance.hasSignals).toBeTrue();
    expect(marginOnlyFixture.nativeElement.textContent).toContain('15–20%');
  });
});
