import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { OfferClusterSibling } from '../../../models/offer.models';
import { OfferClusterDialogComponent } from './offer-cluster-dialog.component';
import { OfferService } from '../../../services/offer/offer.service';

describe('OfferClusterDialogComponent', () => {
  let fixture: ComponentFixture<OfferClusterDialogComponent>;
  let offers: jasmine.SpyObj<OfferService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<OfferClusterDialogComponent>>;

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

    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    await TestBed.configureTestingModule({
      imports: [OfferClusterDialogComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: OfferService, useValue: offers },
        { provide: MAT_DIALOG_DATA, useValue: { offerId: 11, title: 'Lead Java' } },
        { provide: MatDialogRef, useValue: dialogRef }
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
    expect(el.textContent).toContain('650–670 common.eurPerDay');
  });

  it('formats all rate/budget variants, closes the dialog, and handles load errors', () => {
    const component = fixture.componentInstance;
    const base = { id: 1, title: 'x', site: 'FREE_WORK', siteName: 'FW', url: 'https://x', publishedAt: '', current: false } as OfferClusterSibling;
    expect(component.rateLabel({ ...base, rateMin: 600, rateMax: 700 })).toBe('600–700 common.eurPerDay');
    expect(component.rateLabel({ ...base, rateMin: 650, rateMax: 650 })).toBe('650 common.eurPerDay');
    expect(component.rateLabel({ ...base, rateMin: 620, rateMax: undefined })).toBe('620 common.eurPerDay');
    expect(component.rateLabel({ ...base, rateMin: undefined, rateMax: 680 })).toBe('680 common.eurPerDay');
    expect(component.rateLabel({ ...base, budgetMin: 10000, budgetMax: 15000 })).toBe('15000 €');
    expect(component.rateLabel({ ...base, budgetMin: 12000, budgetMax: undefined })).toBe('12000 €');
    expect(component.rateLabel(base)).toBe('—');

    component.close();
    expect(dialogRef.close).toHaveBeenCalled();

    offers.cluster.and.returnValue(throwError(() => new Error('down')));
    const errFixture = TestBed.createComponent(OfferClusterDialogComponent);
    errFixture.detectChanges();
    expect(errFixture.componentInstance.loading).toBeFalse();
    expect(errFixture.componentInstance.failed).toBeTrue();
    expect(errFixture.nativeElement.textContent).toContain('offers.cluster.loadError');
  });
});
