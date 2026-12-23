import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { OfferClusterDialogComponent } from './offer-cluster-dialog.component';
import { OfferService } from '../../../services/offer/offer.service';

describe('OfferClusterDialogComponent', () => {
  let fixture: ComponentFixture<OfferClusterDialogComponent>;
  let offers: jasmine.SpyObj<OfferService>;

  beforeEach(async () => {
    offers = jasmine.createSpyObj<OfferService>('OfferService', ['cluster']);
    offers.cluster.and.returnValue(of({
      clusterKey: 'abc',
      offerCount: 2,
      publisherCount: 2,
      minDailyRate: 580,
      maxDailyRate: 670,
      rateSpread: 90,
      alreadyInPipelineCompany: 'ESN Alpha',
      alreadyInPipelineOfferId: 10,
      alreadyInPipelineProjectId: 42,
      siblings: [
        {
          id: 11,
          title: 'Lead Java',
          company: 'ESN Beta',
          site: 'COLLECTIVE',
          siteName: 'Collective',
          url: 'https://example.test/11',
          rateMin: 650,
          rateMax: 670,
          workMode: 'HYBRID',
          publishedAt: '2026-11-01T10:00:00Z',
          current: true,
          scorecardOfferRate: 40
        },
        {
          id: 10,
          title: 'Lead Java',
          company: 'ESN Alpha',
          site: 'FREE_WORK',
          siteName: 'Free-Work',
          url: 'https://example.test/10',
          rateMin: 560,
          rateMax: 580,
          workMode: 'HYBRID',
          publishedAt: '2026-10-30T10:00:00Z',
          current: false,
          importedProjectId: 42
        }
      ]
    }));

    await TestBed.configureTestingModule({
      imports: [OfferClusterDialogComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: OfferService, useValue: offers },
        { provide: MAT_DIALOG_DATA, useValue: { offerId: 11, title: 'Lead Java' } },
        { provide: MatDialogRef, useValue: jasmine.createSpyObj('MatDialogRef', ['close']) }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(OfferClusterDialogComponent);
    fixture.detectChanges();
  });

  it('loads cluster comparison and renders doublon warning and siblings', () => {
    expect(offers.cluster).toHaveBeenCalledWith(11);
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[data-cluster-doublon-banner]')).not.toBeNull();
    expect(el.textContent).toContain('ESN Beta');
    expect(el.textContent).toContain('ESN Alpha');
    expect(el.textContent).toContain('650–670 €/j');
  });
});
