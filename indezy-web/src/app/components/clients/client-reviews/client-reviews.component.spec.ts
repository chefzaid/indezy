import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import en from '../../../../assets/i18n/en.json';
import { CompanyReviews } from '../../../models';
import { CapabilitiesService } from '../../../services/admin/capabilities.service';
import { NetworkReviewService } from '../../../services/network-review/network-review.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ClientReviewsComponent } from './client-reviews.component';

describe('ClientReviewsComponent', () => {
  let reviews: jasmine.SpyObj<NetworkReviewService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let network = true;
  const company: CompanyReviews = { companyName: 'Capgemini', kind: 'ESN', count: 1, paymentAverage: 2, processAverage: 4, rateAverage: 3,
    reviews: [{ id: 5, kind: 'ESN', paymentRating: 2, processRating: 4, rateRating: 3, text: 'Paid late, but a quick process.',
      updatedAt: '2026-11-20T10:00:00', mine: false }], mine: null, canReview: true };

  function create(answer = of(company)): ComponentFixture<ClientReviewsComponent> {
    reviews = jasmine.createSpyObj('NetworkReviewService', ['company', 'write', 'delete', 'toggleHelpful', 'nudges', 'polish']);
    reviews.company.and.returnValue(answer);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    TestBed.configureTestingModule({
      imports: [ClientReviewsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkReviewService, useValue: reviews }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: MatDialog, useValue: dialog },
        { provide: CapabilitiesService, useValue: { snapshot: () => ({ features: { SOCIAL_NETWORK: network } }) } }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ClientReviewsComponent);
    fixture.componentInstance.clientId = 3;
    fixture.componentInstance.ngOnChanges();
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => network = true);

  it('closes the review being written when the page shows another client', () => {
    const component = create().componentInstance;
    component.write();
    component.ngOnChanges();
    expect(component.writing).toBeTrue();
    component.clientId = 4;
    component.ngOnChanges();
    expect(component.writing).toBeFalse();
  });

  it('shows the averages and the reviews without their authors, each reportable', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    expect(reviews.company).toHaveBeenCalledWith(3);
    expect(element.querySelector('[data-reviews-averages]')?.textContent).toContain('2.0 / 5');
    expect(element.querySelector('[data-review="5"]')?.textContent).toContain('A member');
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    (element.querySelector('[data-report-review]') as HTMLButtonElement).click();
    expect(dialog.open).toHaveBeenCalled();
  });

  it('writes a review with its three ratings, and says when the moderators hold it', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.write();
    component.save();
    expect(reviews.write).not.toHaveBeenCalled();
    component.setRating('paymentRating', 2);
    component.setRating('processRating', 4);
    component.setRating('rateRating', 3);
    component.form.controls.text.setValue(' Paid late, but a quick process and honest rates. ');
    reviews.write.and.returnValue(of({ ...company, mine: { id: 6, status: 'HELD', paymentRating: 2, processRating: 4, rateRating: 3,
      text: 'x', heldReasons: ['PHONE', 'CONTACT_NAME'], updatedAt: '2026-11-21T10:00:00' } }));
    component.save();
    expect(reviews.write).toHaveBeenCalledWith(3, { paymentRating: 2, processRating: 4, rateRating: 3,
      text: 'Paid late, but a quick process and honest rates.' });
    expect(notifications.success).toHaveBeenCalledWith('clients.reviews.held');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-my-review-status="HELD"]')).not.toBeNull();
    // Why it is held, so that the author can write it again without.
    expect(fixture.nativeElement.querySelector('[data-my-review-reasons]')?.textContent?.trim())
      .toBe('It holds a phone number, the name of one of your contacts there: rewritten without, it is shown once sent.');
    expect(component.writing).toBeFalse();

    // Rewritten from the one held, then deleted.
    component.write();
    expect(component.form.value.paymentRating).toBe(2);
    confirm.confirm.and.returnValue(of(true));
    reviews.delete.and.returnValue(of(undefined));
    component.remove();
    expect(reviews.delete).toHaveBeenCalledWith(3);
    expect(notifications.success).toHaveBeenCalledWith('clients.reviews.deleted');
  });

  it('asks a non-member to join, and shows nothing without the network', () => {
    const fixture = create(throwError(() => new HttpErrorResponse({ status: 409 })));
    expect(fixture.componentInstance.notMember).toBeTrue();
    expect(fixture.nativeElement.querySelector('[data-reviews-join]')).not.toBeNull();
    TestBed.resetTestingModule();
    network = false;
    const off = create();
    expect(reviews.company).not.toHaveBeenCalled();
    expect(off.nativeElement.querySelector('[data-client-reviews]')).toBeNull();
  });

  it('tells a failed save, published review, null average, and delete cancel/error', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.company = null;
    expect(component.average('paymentAverage')).toBeNull();
    component.form.patchValue({ paymentRating: 4, processRating: 4, rateRating: 5, text: 'Long enough text for a review here.' });
    reviews.write.and.returnValue(of({ ...company, mine: { id: 7, status: 'PUBLISHED', paymentRating: 4, processRating: 4, rateRating: 5,
      text: 'Long enough text for a review here.', heldReasons: [], updatedAt: '2026-11-22T10:00:00' } }));
    component.save();
    expect(notifications.success).toHaveBeenCalledWith('clients.reviews.published');

    reviews.write.and.returnValue(throwError(() => new Error('down')));
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('clients.reviews.saveError');
    expect(component.saving).toBeFalse();

    confirm.confirm.and.returnValue(of(false));
    component.remove();
    expect(reviews.delete).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    reviews.delete.and.returnValue(throwError(() => new Error('down')));
    component.remove();
    expect(notifications.error).toHaveBeenCalledWith('common.deleteError');
  });

  it('supports dual mission/interview tracks, filters, helpful votes, trend, TJM brackets, and nudges', () => {
    const richCompany: CompanyReviews = {
      ...company,
      kind: 'CLIENT',
      count: 2,
      missionCount: 1,
      interviewCount: 1,
      verifiedBillingCount: 1,
      canReview: true,
      canReviewInterview: true,
      missionAverages: {
        payment: 4.5, process: 4.0, rate: 4.5, overall: 4.3, wouldWorkAgainPercent: 100,
        engineeringCulture: 5.0, techStackAutonomy: 4.5, remoteReality: 4.0, renewalFriendliness: 4.0,
        marginTransparency: null, adminSmoothness: null, accountManager: null, contractFairness: null
      },
      interviewAverages: {
        processSpeed: 5.0, communication: 5.0, rateTransparency: 4.0, technicalRelevance: 5.0, overall: 4.8,
        tagCounts: { FAST_AND_RESPECTFUL: 2, GHOSTING: 1 }
      },
      trend: { direction: 'IMPROVING', recentAverage: 4.6, olderAverage: 3.2, recentCount: 3, olderCount: 2 },
      tjmBrackets: [{ bracket: '650-750', count: 5 }],
      reviews: [
        {
          id: 5, kind: 'CLIENT', track: 'MISSION', paymentRating: 5, processRating: 4, rateRating: 4,
          wouldWorkAgain: true, text: 'Strong engineering culture and reliable 30-day payments.',
          pros: 'Great codebase', cons: 'Long onboarding', advice: 'Ask for VPN early',
          missionYear: 2026, missionQuarter: 1, verifiedBilling: true, verifiedSiret: true,
          helpfulCount: 3, helpfulVotedByMe: false, updatedAt: '2026-11-20T10:00:00', mine: false
        },
        {
          id: 6, kind: 'CLIENT', track: 'INTERVIEW', paymentRating: null, processRating: 5, rateRating: 4,
          communicationRating: 5, technicalRelevanceRating: 5,
          processTags: ['FAST_AND_RESPECTFUL'], text: 'Fast and respectful two-stage interview loop.',
          helpfulCount: 1, helpfulVotedByMe: false, updatedAt: '2026-11-21T10:00:00', mine: true
        }
      ],
      mine: null,
      mineInterview: null
    };
    localStorage.removeItem('indezy.reviewNudge.dismissed.3.MISSION');
    localStorage.removeItem('indezy.reviewNudge.dismissed.3.INTERVIEW');

    const fixture = create(of(richCompany));
    const component = fixture.componentInstance;
    const el: HTMLElement = fixture.nativeElement;

    expect(el.querySelector('[data-reviews-trend]')).not.toBeNull();
    expect(el.querySelector('[data-tjm-brackets]')?.textContent).toContain('650-750');
    expect(el.querySelector('[data-verified-billing]')).not.toBeNull();
    expect(el.querySelector('[data-interview-summary]')).not.toBeNull();
    expect(component.extraMissionRatings).toEqual(component.clientExtraRatings);
    expect(component.interviewTagEntries.length).toBe(2);
    expect(component.isTagNegative('GHOSTING')).toBeTrue();
    expect(component.isTagNegative('FAST_AND_RESPECTFUL')).toBeFalse();

    // Nudge active -> dismiss Mission -> falls through to Interview -> dismiss Interview -> null
    expect(component.activeNudgeTrack).toBe('MISSION');
    component.dismissNudge('MISSION');
    expect(component.activeNudgeTrack).toBe('INTERVIEW');
    component.dismissNudge('INTERVIEW');
    expect(component.activeNudgeTrack).toBeNull();

    // Filter & sort trigger parameterized company() queries
    reviews.company.calls.reset();
    component.setTrackFilter('INTERVIEW');
    component.toggleVerifiedOnly(true);
    component.setSort('HELPFUL');
    expect(reviews.company).toHaveBeenCalledWith(3, { track: 'INTERVIEW', verifiedOnly: true, sort: 'HELPFUL' });

    // Helpful vote toggle (success, error, and own-review guard)
    const otherReview = richCompany.reviews[0];
    reviews.toggleHelpful.and.returnValue(of({ reviewId: 5, helpfulCount: 4, votedByMe: true }));
    component.toggleHelpful(otherReview);
    expect(otherReview.helpfulCount).toBe(4);
    expect(otherReview.helpfulVotedByMe).toBeTrue();
    reviews.toggleHelpful.and.returnValue(throwError(() => new Error('err')));
    component.toggleHelpful(otherReview);
    expect(notifications.error).toHaveBeenCalledWith('clients.reviews.voteError');
    reviews.toggleHelpful.calls.reset();
    component.toggleHelpful(richCompany.reviews[1]); // mine === true -> no-op
    expect(reviews.toggleHelpful).not.toHaveBeenCalled();

    // Write & save rich INTERVIEW review with tags, pros/cons/advice, then delete INTERVIEW track
    component.write('INTERVIEW');
    component.toggleTag('FAST_AND_RESPECTFUL');
    component.toggleTag('GHOSTING');
    component.toggleTag('GHOSTING');
    component.setRating('processRating', 5);
    component.setRating('rateRating', 4);
    component.setRating('communicationRating', 5);
    component.setRating('technicalRelevanceRating', 5);
    component.form.patchValue({
      text: 'Super clear two-round interview process with helpful team.',
      pros: 'Fast turnaround',
      cons: 'None',
      advice: 'Prepare architecture questions',
      missionYear: 2026,
      missionQuarter: 2
    });
    reviews.write.and.returnValue(of({
      ...richCompany,
      mineInterview: {
        id: 22, track: 'INTERVIEW', status: 'PUBLISHED', paymentRating: null, processRating: 5, rateRating: 4,
        communicationRating: 5, technicalRelevanceRating: 5, processTags: ['FAST_AND_RESPECTFUL'],
        text: 'Super clear two-round interview process with helpful team.', heldReasons: [], updatedAt: '2026-11-22T10:00:00'
      }
    }));
    component.save();
    expect(reviews.write).toHaveBeenCalledWith(3, jasmine.objectContaining({
      track: 'INTERVIEW',
      communicationRating: 5,
      technicalRelevanceRating: 5,
      processTags: ['FAST_AND_RESPECTFUL'],
      pros: 'Fast turnaround'
    }));

    // Write rich MISSION review with wouldWorkAgain & extra axes
    component.write('MISSION');
    component.setRating('paymentRating', 5);
    component.setRating('processRating', 5);
    component.setRating('rateRating', 5);
    component.setRating('engineeringCultureRating', 5);
    component.form.patchValue({
      wouldWorkAgain: true,
      tjmBracket: '650-750',
      text: 'Excellent long-term mission with prompt 30-day payments.'
    });
    component.form.controls.pros.setValue(null as unknown as string);
    reviews.write.and.returnValue(of(richCompany));
    component.save();
    expect(reviews.write).toHaveBeenCalledWith(3, jasmine.objectContaining({
      track: 'MISSION',
      wouldWorkAgain: true,
      engineeringCultureRating: 5,
      tjmBracket: '650-750'
    }));

    confirm.confirm.and.returnValue(of(true));
    reviews.delete.and.returnValue(of(undefined));
    component.remove('INTERVIEW');
    expect(reviews.delete).toHaveBeenCalledWith(3, 'INTERVIEW');

    // Cover ESN extra axes, empty tagCounts, null company nudge, and localStorage catch fallbacks
    component.company = { ...company, kind: 'ESN', interviewAverages: null };
    expect(component.extraMissionRatings).toEqual(component.esnExtraRatings);
    expect(component.interviewTagEntries).toEqual([]);
    const getSpy = spyOn(Storage.prototype, 'getItem').and.throwError('private');
    const setSpy = spyOn(Storage.prototype, 'setItem').and.throwError('private');
    expect(component.activeNudgeTrack).toBe('MISSION');
    expect(() => component.dismissNudge('MISSION')).not.toThrow();
    getSpy.and.callThrough();
    setSpy.and.callThrough();
    component.company = null;
    expect(component.activeNudgeTrack).toBeNull();

    localStorage.removeItem('indezy.reviewNudge.dismissed.3.MISSION');
    localStorage.removeItem('indezy.reviewNudge.dismissed.3.INTERVIEW');
  });

  it('polishes review draft factually and handles polish errors', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.write('MISSION');
    // Null and blank text guards
    component.form.controls.text.setValue(null as unknown as string);
    component.polishDraft();
    component.form.patchValue({ text: '   ' });
    component.polishDraft();
    expect(reviews.polish).not.toHaveBeenCalled();

    component.form.patchValue({ text: 'Jean Dupont est un escroc sur les délais.', pros: 'Bonne ambiance', cons: 'Retard', advice: 'Demander' });

    reviews.polish.and.returnValue(of({
      aiGenerated: false,
      detectedReasons: ['CONTACT_NAME', 'ACCUSATION'],
      text: 'Des retards de règlement ont été constatés.',
      pros: 'Bonne ambiance',
      cons: 'Retard',
      advice: 'Demander'
    }));
    component.polishDraft();
    expect(component.form.controls.text.value).toBe('Des retards de règlement ont été constatés.');
    expect(notifications.success).toHaveBeenCalledWith('clients.reviews.polishedWithReasons', undefined, {
      reasons: jasmine.any(String)
    });

    // Blank optional fields in request + null optional fields in polish response
    component.form.patchValue({ text: 'Texte à réécrire proprement.', pros: '  ', cons: '  ', advice: '  ' });
    reviews.polish.and.returnValue(of({
      aiGenerated: false,
      detectedReasons: [],
      text: 'Texte factuel.',
      pros: null,
      cons: null,
      advice: null
    }));
    component.polishDraft();
    expect(notifications.success).toHaveBeenCalledWith('clients.reviews.polished');
    expect(component.form.controls.pros.value).toBe('');
    expect(component.form.controls.cons.value).toBe('');
    expect(component.form.controls.advice.value).toBe('');

    reviews.polish.and.returnValue(throwError(() => new Error('down')));
    component.polishDraft();
    expect(notifications.error).toHaveBeenCalledWith('clients.reviews.polishError');
  });

  it('forwards review @Version and reloads company on stale-version 409 conflict', () => {
    const versionedCompany: CompanyReviews = {
      ...company,
      mine: {
        id: 7, status: 'PUBLISHED', paymentRating: 5, processRating: 4, rateRating: 4,
        text: 'Solid client with clear feedback and fast payments.', heldReasons: [], updatedAt: '2026-11-20T10:00:00', version: 4
      }
    };
    const fixture = create(of(versionedCompany));
    const component = fixture.componentInstance;
    component.write('MISSION');
    component.form.patchValue({ text: 'Updated review with current version check and details.' });
    reviews.company.calls.reset();
    reviews.write.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.save();
    expect(reviews.write).toHaveBeenCalledWith(3, jasmine.objectContaining({ version: 4 }));
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(component.writing).toBeFalse();
    expect(reviews.company).toHaveBeenCalled();
  });
});
