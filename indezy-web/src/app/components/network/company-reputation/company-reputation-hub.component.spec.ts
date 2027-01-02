import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';
import en from '../../../../assets/i18n/en.json';
import { NetworkNavComponent } from '../nav/network-nav.component';
import { NetworkNavStubComponent } from '../nav/network-nav.stub';
import {
  CompanyReputationLeaderboards,
  CompanyReputationProfile,
  CompanyReputationService,
  CompanyReputationSummary
} from '../../../services/company-reputation/company-reputation.service';
import { NetworkReviewService } from '../../../services/network-review/network-review.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CompanyReputationHubComponent } from './company-reputation-hub.component';

describe('CompanyReputationHubComponent', () => {
  let reputation: jasmine.SpyObj<CompanyReputationService>;
  let reviewService: jasmine.SpyObj<NetworkReviewService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let paramMap$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;

  const summary: CompanyReputationSummary = {
    companyKey: 'siren:552100554',
    companyName: 'Acme Corp',
    siren: '552100554',
    kind: 'CLIENT',
    reviewCount: 2,
    missionCount: 1,
    interviewCount: 1,
    missionOverall: 4.5,
    paymentAverage: 4.5,
    rateAverage: 4.5,
    interviewOverall: 4.0,
    wouldWorkAgainPercent: 100,
    verifiedBillingCount: 1,
    paymentDays: 32,
    marginLow: null,
    marginHigh: null,
    offerRate: null,
    negativeSignalCount: 1,
    topRedFlags: ['GHOSTING'],
    inMyCrm: false,
    myClientId: null
  };

  const profile: CompanyReputationProfile = {
    summary: { ...summary },
    missionAverages: {
      payment: 4.5, process: 4.5, rate: 4.5, overall: 4.5, wouldWorkAgainPercent: 100,
      engineeringCulture: null, techStackAutonomy: null, remoteReality: null, renewalFriendliness: null,
      marginTransparency: null, adminSmoothness: null, accountManager: null, contractFairness: null
    },
    interviewAverages: {
      processSpeed: 4.0, communication: 4.0, rateTransparency: 4.0, technicalRelevance: 4.0, overall: 4.0,
      tagCounts: { GHOSTING: 1 }
    },
    trend: null,
    tjmBrackets: [],
    reviews: [{
      id: 9, kind: 'CLIENT', track: 'MISSION', paymentRating: 5, processRating: 4, rateRating: 4,
      text: 'Reliable payment.', pros: 'Good team', cons: 'Slow VPN', advice: 'Ask early',
      verifiedBilling: true, helpfulCount: 1, helpfulVotedByMe: false, updatedAt: '2026-12-20T10:00:00', mine: false
    }],
    esnScorecard: {
      company: 'Acme Corp', freelancers: 6, threshold: 5, offerRate: 40, processDays: 12,
      marginLow: 14, marginHigh: 18, answerDays: 2, paymentDays: 32, sharing: true
    },
    openData: {
      siren: '552100554', companyName: 'ACME CORP', headcountCode: '32', headcountLabel: '250–499 salariés',
      creationDate: '2012-01-01', nafCode: '62.01Z', legalForm: 'SAS', idccCodes: ['1486'],
      conventionLabel: 'Syntec', ess: false, societeMission: false, egaproScore: 92, egaproYear: 2025
    },
    externalLinks: [{ code: 'GLASSDOOR', label: 'Glassdoor', url: 'https://www.glassdoor.fr/Avis/Acme' }]
  };

  const lb: CompanyReputationLeaderboards = {
    fastestPaying: [summary],
    topRatedClients: [summary],
    mostTransparentEsns: [],
    redFlagWatchlist: [summary]
  };

  function create(companyKey?: string): ComponentFixture<CompanyReputationHubComponent> {
    reputation = jasmine.createSpyObj('CompanyReputationService', ['search', 'leaderboards', 'profile', 'addToCrm', 'watchlist', 'watch', 'unwatch', 'aiSummary']);
    reputation.search.and.returnValue(of([{ ...summary }]));
    reputation.leaderboards.and.returnValue(of(lb));
    reputation.profile.and.returnValue(of(profile));
    reputation.watchlist.and.returnValue(of([]));
    reviewService = jasmine.createSpyObj('NetworkReviewService', ['toggleHelpful']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    paramMap$ = new BehaviorSubject(convertToParamMap(companyKey ? { companyKey } : {}));

    TestBed.configureTestingModule({
      imports: [CompanyReputationHubComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ActivatedRoute, useValue: { paramMap: paramMap$.asObservable() } },
        { provide: CompanyReputationService, useValue: reputation },
        { provide: NetworkReviewService, useValue: reviewService },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } }
      ]
    });
    TestBed.overrideComponent(CompanyReputationHubComponent, {
      remove: { imports: [NetworkNavComponent] },
      add: { imports: [NetworkNavStubComponent] }
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(CompanyReputationHubComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('loads directory search, leaderboards, navigates, and adds company to CRM', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    expect(component.results.length).toBe(1);
    expect(component.leaderboards?.fastestPaying.length).toBe(1);

    const navSpy = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    component.openCompany('siren:552100554');
    expect(navSpy).toHaveBeenCalledWith(['/network/companies', 'siren:552100554']);

    reputation.addToCrm.and.returnValue(of({ clientId: 42, companyName: 'Acme Corp', created: true }));
    component.addToCrm(component.results[0]);
    expect(component.results[0].inMyCrm).toBeTrue();
    expect(component.results[0].myClientId).toBe(42);
    expect(notifications.success).toHaveBeenCalledWith('network.companies.addedToCrm');

    reputation.addToCrm.and.returnValue(of({ clientId: 42, companyName: 'Acme Corp', created: false }));
    component.addToCrm(component.results[0]);
    expect(notifications.success).toHaveBeenCalledWith('network.companies.alreadyInCrm');

    reputation.addToCrm.and.returnValue(throwError(() => new Error('down')));
    component.addToCrm(component.results[0]);
    expect(notifications.error).toHaveBeenCalledWith('network.companies.addError');
  });

  it('loads 360 profile view, toggles helpful votes, and handles 409 non-member errors', () => {
    const fixture = create('siren:552100554');
    const component = fixture.componentInstance;
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('[data-company-profile]')).not.toBeNull();
    expect(el.querySelector('[data-indezy-lens]')).not.toBeNull();
    expect(el.querySelector('[data-external-lens]')).not.toBeNull();

    const rev = component.selectedProfile!.reviews[0];
    reviewService.toggleHelpful.and.returnValue(of({ reviewId: 9, helpfulCount: 2, votedByMe: true }));
    component.toggleHelpful(rev);
    expect(rev.helpfulCount).toBe(2);
    reviewService.toggleHelpful.and.returnValue(throwError(() => new Error('fail')));
    component.toggleHelpful(rev);
    expect(notifications.error).toHaveBeenCalledWith('clients.reviews.voteError');

    reputation.profile.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.loadProfile('siren:000000000');
    expect(component.notMember).toBeTrue();

    reputation.search.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    reputation.leaderboards.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.runSearch();
    component.loadLeaderboards();
    expect(component.notMember).toBeTrue();
    expect(component.leaderboards).toBeNull();
  });

  it('toggles watchlist and generates AI consensus brief', () => {
    const fixture = create('siren:552100554');
    const component = fixture.componentInstance;

    reputation.watch.and.returnValue(of({
      companyKey: 'siren:552100554', companyName: 'Acme Corp', siren: '552100554',
      kind: 'CLIENT', watchedAt: '2026-12-26T10:00:00', summary
    }));
    component.toggleWatch(summary);
    expect(component.isWatched('siren:552100554')).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('network.companies.watched');

    reputation.unwatch.and.returnValue(of(undefined));
    component.toggleWatch(summary);
    expect(component.isWatched('siren:552100554')).toBeFalse();

    component.watchedKeys.add('siren:552100554');
    component.removeWatched('siren:552100554');
    expect(component.isWatched('siren:552100554')).toBeFalse();

    reputation.aiSummary.and.returnValue(of({
      eligible: true, aiGenerated: false, reviewCount: 4,
      strengths: ['Fast payment'], watchOuts: ['Long process'],
      cdiVsFreelanceTakeaway: 'Consistent feedback.', interviewQuestions: ['Q1', 'Q2', 'Q3']
    }));
    component.generateBrief('siren:552100554');
    expect(component.selectedBrief?.strengths).toEqual(['Fast payment']);

    reputation.aiSummary.and.returnValue(throwError(() => new Error('down')));
    component.generateBrief('siren:552100554');
    expect(notifications.error).toHaveBeenCalledWith('network.companies.briefError');

    // Cover watchlist load error, watch/unwatch/removeWatched errors, and busy guards
    reputation.watchlist.and.returnValue(throwError(() => new Error('down')));
    component.loadWatchlist();
    expect(component.watchlist).toEqual([]);

    reputation.watch.and.returnValue(throwError(() => new Error('down')));
    component.toggleWatch(summary);
    expect(notifications.error).toHaveBeenCalledWith('network.companies.watchError');

    component.watchedKeys.add('siren:552100554');
    reputation.unwatch.and.returnValue(throwError(() => new Error('down')));
    component.toggleWatch(summary);
    component.removeWatched('siren:552100554');
    expect(notifications.error).toHaveBeenCalledWith('network.companies.watchError');

    component.watchBusyKey = 'siren:552100554';
    component.toggleWatch(summary);
    component.removeWatched('siren:552100554');
    component.watchBusyKey = null;

    component.loadingBrief = true;
    component.generateBrief('siren:552100554');
    component.loadingBrief = false;

    component.addingKey = 'siren:552100554';
    component.addToCrm(summary);
    component.addingKey = null;

    component.votingReviewId = 9;
    component.toggleHelpful(component.selectedProfile!.reviews[0]);
    component.votingReviewId = null;
  });
});
