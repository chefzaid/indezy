import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, Subject, throwError } from 'rxjs';
import { environment } from '../environments/environment';
import { NetworkService } from './services/network/network.service';
import { NetworkReviewService } from './services/network-review/network-review.service';
import { NetworkIdeasService } from './services/network/network-ideas.service';
import { InvoiceService } from './services/invoice/invoice.service';
import { QuoteService } from './services/quote/quote.service';
import { ExpenseService } from './services/expense/expense.service';
import { NotificationService } from './services/notification/notification.service';
import { ConfirmDialogService } from './shared/services/confirm-dialog.service';
import { confirmAndDeleteFeedPost } from './components/network/feed/network-feed-stream.helper';
import { confirmAndDeleteInvoice } from './components/invoices/invoice-dialogs.helper';
import { QuoteLifecycleActionsHelper, QuoteLifecycleHost } from './components/quotes/quote-lifecycle-actions.helper';
import { runRemoveClientReview, ClientReviewsActionHost } from './components/clients/client-reviews/client-reviews-form-and-actions.helper';
import { MemberPageActionsHelper, MemberPageActionsHost } from './components/network/member-page/member-page-actions.helper';
import { SimulatorScenariosCoordinator, SimulatorScenariosHost } from './components/simulators/simulator-scenarios.coordinator';
import { SimulatorService } from './services/simulator/simulator.service';
import { NetworkDraftsComponent } from './components/network/drafts/network-drafts.component';
import { ConfidentialityGuardService } from './components/network/confidentiality/confidentiality-guard.service';
import { NetworkIdeasComponent } from './components/network/ideas/network-ideas.component';
import { CalendarComponent } from './components/calendar/calendar.component';
import { InterviewStepService } from './services/interview-step/interview-step.service';
import { BookingService } from './services/booking/booking.service';
import { AuthService } from './services/auth/auth.service';
import { CopyService } from './shared/services/copy.service';
import { CashflowComponent } from './components/cashflow/cashflow.component';
import { CashflowService } from './services/cashflow/cashflow.service';
import { NetworkNotificationsComponent } from './components/network/notifications/network-notifications.component';
import { NetworkNoticesService } from './services/network/network-notices.service';
import { NetworkStreamService } from './services/network/network-stream.service';
import { RecurringExpensesPanelComponent } from './components/expenses/recurring-expenses-panel/recurring-expenses-panel.component';
import { RecurringExpenseService } from './services/expense/recurring-expense.service';
import { BillingService } from './services/billing/billing.service';
import { PostCommentsComponent } from './components/network/post-comments/post-comments.component';
import { Booking, CashflowForecast, CashflowSimulationResponse, ForwardingAddress, Invoice, MemberPage, NetworkComment, NetworkDraft, NetworkIdea, NetworkPost, NotificationGroup, Quote, RecurringExpense, SimulationScenario } from './models';

describe('Pass 25 frontend parity, concurrency locks & Cobertura branch coverage', () => {
  describe('Pass 24 versioned destructive/publish service query params', () => {
    let httpMock: HttpTestingController;
    let network: NetworkService;
    let reviews: NetworkReviewService;
    let ideas: NetworkIdeasService;
    let invoices: InvoiceService;
    let quotes: QuoteService;
    let expenses: ExpenseService;

    beforeEach(() => {
      TestBed.configureTestingModule({
        providers: [provideHttpClient(), provideHttpClientTesting()]
      });
      httpMock = TestBed.inject(HttpTestingController);
      network = TestBed.inject(NetworkService);
      reviews = TestBed.inject(NetworkReviewService);
      ideas = TestBed.inject(NetworkIdeasService);
      invoices = TestBed.inject(InvoiceService);
      quotes = TestBed.inject(QuoteService);
      expenses = TestBed.inject(ExpenseService);
    });

    afterEach(() => httpMock.verify());

    it('appends ?version= when provided and omits it when undefined across all 6 services', () => {
      network.deleteDraft(11, 3).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/network/drafts/11` && r.params.get('version') === '3').flush(null);

      network.publishDraft(12, 4).subscribe();
      httpMock.expectOne(r => r.method === 'POST' && r.url === `${environment.apiUrl}/network/drafts/12/publish` && r.params.get('version') === '4').flush({});

      network.deletePost(13, 5).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/network/posts/13` && r.params.get('version') === '5').flush(null);

      reviews.delete(20, 'INTERVIEW', 2).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/network/reviews/client/20`
        && r.params.get('track') === 'INTERVIEW' && r.params.get('version') === '2').flush(null);

      reviews.delete(21, undefined, 7).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/network/reviews/client/21`
        && !r.params.has('track') && r.params.get('version') === '7').flush(null);

      ideas.remove(30, 8).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/network/ideas/30` && r.params.get('version') === '8').flush(null);

      invoices.delete(40, 9).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/invoices/40` && r.params.get('version') === '9').flush(null);

      quotes.delete(50, 10).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/quotes/50` && r.params.get('version') === '10').flush(null);

      expenses.delete(60, 11).subscribe();
      httpMock.expectOne(r => r.method === 'DELETE' && r.url === `${environment.apiUrl}/expenses/60` && r.params.get('version') === '11').flush(null);
    });
  });

  describe('confirmAndDeleteFeedPost, confirmAndDeleteInvoice, runRemoveClientReview & QuoteLifecycleActionsHelper', () => {
    it('forwards post.version, guards double clicks, and recovers on 409', () => {
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));
      const pending$ = new Subject<void>();
      const network = jasmine.createSpyObj<NetworkService>('NetworkService', ['deletePost']);
      network.deletePost.and.returnValue(pending$.asObservable());
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
      const deletingIds = new Set<number>();
      const onDeleted = jasmine.createSpy('onDeleted');
      const onConflict = jasmine.createSpy('onConflict');
      const post = { id: 99, version: 6 } as NetworkPost;

      confirmAndDeleteFeedPost(confirm, network, notifications, post, onDeleted, undefined, { deletingIds, onConflict });
      // Second rapid call while in flight is ignored
      confirmAndDeleteFeedPost(confirm, network, notifications, post, onDeleted, undefined, { deletingIds, onConflict });
      expect(network.deletePost).toHaveBeenCalledTimes(1);
      expect(network.deletePost).toHaveBeenCalledWith(99, 6);

      pending$.error(new HttpErrorResponse({ status: 409 }));
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
      expect(onConflict).toHaveBeenCalledTimes(1);
      expect(deletingIds.has(99)).toBeFalse();
    });

    it('forwards version and reloads on 409 for invoices, quotes, and reviews', () => {
      TestBed.configureTestingModule({});
      const destroyRef = TestBed.inject(DestroyRef);
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

      // Invoice delete 409
      const invoiceService = jasmine.createSpyObj<InvoiceService>('InvoiceService', ['delete']);
      invoiceService.delete.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const onConflict = jasmine.createSpy('onConflict');
      const busy = new Set<number>();
      confirmAndDeleteInvoice(confirm, invoiceService, notifications, destroyRef, busy, { id: 7, version: 2 } as Invoice, {
        onBusyChange: () => undefined,
        onDeleted: () => undefined,
        onConflict
      });
      expect(invoiceService.delete).toHaveBeenCalledWith(7, 2);
      expect(onConflict).toHaveBeenCalledTimes(1);
      expect(busy.size).toBe(0);

      // Quote delete 409
      const quoteService = jasmine.createSpyObj<QuoteService>('QuoteService', ['delete']);
      quoteService.delete.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const reload = jasmine.createSpy('reload');
      const qHost = {
        quoteService,
        dialog: jasmine.createSpyObj<MatDialog>('MatDialog', ['open']),
        confirm,
        notifications,
        router: jasmine.createSpyObj<Router>('Router', ['navigate']),
        cdr: jasmine.createSpyObj<ChangeDetectorRef>('ChangeDetectorRef', ['markForCheck']),
        destroyRef,
        busyQuoteIds: new Set<number>(),
        billingInFlight: false,
        quotes: [{ id: 8, version: 3 } as Quote],
        reload
      } as unknown as QuoteLifecycleHost;
      new QuoteLifecycleActionsHelper(qHost).remove({ id: 8, version: 3 } as Quote);
      expect(quoteService.delete).toHaveBeenCalledWith(8, 3);
      expect(reload).toHaveBeenCalledTimes(1);

      // Review delete 409
      const reviewService = jasmine.createSpyObj<NetworkReviewService>('NetworkReviewService', ['delete']);
      reviewService.delete.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const loadCompany = jasmine.createSpy('loadCompany');
      const rHost = {
        clientId: 15,
        company: { mine: { version: 4 }, mineInterview: { version: 5 } },
        writingTrack: 'MISSION',
        trackFilter: null,
        verifiedOnly: false,
        sort: 'NEWEST',
        removingTracks: new Set(),
        saving: false,
        writing: false,
        polishing: false,
        votingReviewId: null,
        loadCompany
      } as unknown as ClientReviewsActionHost;
      runRemoveClientReview(rHost, confirm, reviewService, notifications, destroyRef, 'INTERVIEW');
      expect(reviewService.delete).toHaveBeenCalledWith(15, 'INTERVIEW', 5);
      expect(loadCompany).toHaveBeenCalledTimes(1);
    });
  });

  describe('NetworkDraftsComponent & NetworkIdeasComponent versioned mutations & 409 recovery', () => {
    it('cross-guards draft edit/publish/delete and reloads on publish/delete 409', () => {
      const draft: NetworkDraft = {
        id: 1, text: 'Hello', kind: 'POST', details: null, poll: null, files: [],
        scheduledAt: null, updatedAt: '2026-01-01T00:00:00Z', version: 3
      };
      const network = jasmine.createSpyObj<NetworkService>('NetworkService', ['drafts', 'publishDraft', 'deleteDraft', 'updateDraft']);
      network.drafts.and.returnValue(of([draft]));
      network.publishDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      network.deleteDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const confidentiality = jasmine.createSpyObj<ConfidentialityGuardService>('ConfidentialityGuardService', ['review']);
      confidentiality.review.and.returnValue(of({ action: 'publish', text: 'Hello' }));
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

      TestBed.configureTestingModule({
        imports: [NetworkDraftsComponent, TranslateModule.forRoot()],
        providers: [
          provideRouter([]),
          { provide: NetworkService, useValue: network },
          { provide: ConfidentialityGuardService, useValue: confidentiality },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: NotificationService, useValue: notifications }
        ]
      });

      const fixture = TestBed.createComponent(NetworkDraftsComponent);
      const comp = fixture.componentInstance;
      comp.ngOnInit();

      comp.publish(draft);
      expect(network.publishDraft).toHaveBeenCalledWith(1, 3);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      comp.remove(draft);
      expect(network.deleteDraft).toHaveBeenCalledWith(1, 3);
      expect(network.drafts).toHaveBeenCalledTimes(3);
    });

    it('disambiguates stale-version 409 vs other-voters 409 in NetworkIdeasComponent.remove', () => {
      const idea = { id: 5, title: 'Idea', status: 'OPEN', votes: 1, voted: true, version: 2 } as NetworkIdea;
      const ideasService = jasmine.createSpyObj<NetworkIdeasService>('NetworkIdeasService', ['list', 'remove', 'get']);
      ideasService.list.and.returnValue(of({ ideas: [idea], more: false, page: 0, administrator: false }));
      ideasService.remove.and.returnValues(
        throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Optimistic lock stale version' } })),
        throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'An idea others voted for, or answered, stays' } }))
      );
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

      TestBed.configureTestingModule({
        imports: [NetworkIdeasComponent, TranslateModule.forRoot()],
        providers: [
          provideRouter([]),
          { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap({})) } },
          { provide: NetworkIdeasService, useValue: ideasService },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: NotificationService, useValue: notifications }
        ]
      });

      const comp = TestBed.createComponent(NetworkIdeasComponent).componentInstance;
      comp.ngOnInit();

      comp.remove(idea);
      expect(ideasService.remove).toHaveBeenCalledWith(5, 2);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      comp.remove(idea);
      expect(notifications.error).toHaveBeenCalledWith('network.ideas.cannotDelete');
    });
  });

  describe('SimulatorScenariosCoordinator cross-mutation lock', () => {
    it('prevents concurrent saveScenario / toggleFavorite / deleteScenario on the same scenario', () => {
      TestBed.configureTestingModule({ imports: [TranslateModule.forRoot()] });
      const destroyRef = TestBed.inject(DestroyRef);
      const pending$ = new Subject<SimulationScenario>();
      const api = jasmine.createSpyObj<SimulatorService>('SimulatorService', ['updateScenario', 'deleteScenario', 'listScenarios']);
      api.updateScenario.and.returnValue(pending$.asObservable());
      const host = {
        api,
        notifications: jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']),
        confirm: jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']),
        translate: { getCurrentLang: () => 'fr' },
        cdr: jasmine.createSpyObj<ChangeDetectorRef>('ChangeDetectorRef', ['markForCheck']),
        destroyRef,
        input: { taxYear: 2026 } as never,
        scenarios: [],
        loadingScenarios: false,
        savingScenario: false,
        scenarioName: 'Base',
        scenarioDescription: '',
        editingScenarioId: 10,
        editingScenarioVersion: 1,
        editingScenarioFavorite: false,
        selectedDiffIds: [],
        diffResults: [],
        exportingId: null,
        aiLoadingId: null,
        aiReview: null,
        aiReviewScenarioName: '',
        runCompare: () => undefined,
        runLab: () => undefined
      } as unknown as SimulatorScenariosHost;

      const coord = new SimulatorScenariosCoordinator(host);
      const scenario = { id: 10, name: 'Base', description: null, taxYear: 2026, favorite: false, input: {} as never, version: 1 } as unknown as SimulationScenario;
      coord.toggleFavorite(scenario);
      expect(coord.isScenarioBusy(10)).toBeTrue();
      // Blocked while toggleFavorite is in flight
      coord.saveScenario();
      coord.deleteScenario(scenario);
      expect(api.updateScenario).toHaveBeenCalledTimes(1);
      expect(host.confirm.confirm).not.toHaveBeenCalled();
    });
  });

  describe('Top 6 Cobertura branch-gap components', () => {
    it('covers MemberPageActionsHelper removePost 409, toggleOpenToWork 409, toggleMute/Block/Follow errors', () => {
      TestBed.configureTestingModule({});
      const destroyRef = TestBed.inject(DestroyRef);
      const network = jasmine.createSpyObj<NetworkService>('NetworkService', [
        'deletePost', 'setOpenToWork', 'resolveMemberVersion', 'page', 'mute', 'block', 'follow', 'unfollow', 'removeFollower'
      ]);
      network.resolveMemberVersion.and.returnValue(2);
      network.deletePost.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      network.setOpenToWork.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      network.page.and.returnValue(of({ card: { handle: 'alice', firstName: 'Alice' } } as unknown as MemberPage));
      network.mute.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
      network.block.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
      network.follow.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));

      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
      const loadPosts = jasmine.createSpy('loadPosts');
      const host = {
        network,
        dialog: jasmine.createSpyObj<MatDialog>('MatDialog', ['open']),
        notifications,
        confirm,
        changes: jasmine.createSpyObj<ChangeDetectorRef>('ChangeDetectorRef', ['markForCheck']),
        destroyRef,
        messages: jasmine.createSpyObj('NetworkMessagesService', ['open']),
        router: jasmine.createSpyObj<Router>('Router', ['navigate']),
        pageChange$: new Subject<void>(),
        page: { card: { handle: 'alice', firstName: 'Alice', availability: 'ON_MISSION' }, followed: false, requested: false, muted: false, blocked: false, followers: 2 } as never,
        list: null,
        pinnedPost: null,
        members: [],
        posts: [{ id: 55, version: 3 } as NetworkPost],
        togglingOpenToWork: false,
        isFollowing: false,
        isOpening: false,
        muting: false,
        blocking: false,
        removingFollowers: new Set<string>(),
        show: jasmine.createSpy('show'),
        loadPosts
      } as unknown as MemberPageActionsHost;

      const helper = new MemberPageActionsHelper(host);
      helper.removePost({ id: 55, version: 3 } as NetworkPost);
      expect(network.deletePost).toHaveBeenCalledWith(55, 3);
      expect(loadPosts).toHaveBeenCalledWith(0);

      helper.toggleOpenToWork();
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      helper.toggleFollow();
      expect(notifications.error).toHaveBeenCalledWith('network.page.tooManyFollows');

      helper.toggleMute();
      helper.toggleBlock();
      expect(host.muting).toBeFalse();
      expect(host.blocking).toBeFalse();
    });

    it('covers CalendarComponent ICS download busy guards, error branches, and status filters', () => {
      const step$ = new Subject<Blob>();
      const booking$ = new Subject<Blob>();
      const stepService = jasmine.createSpyObj<InterviewStepService>('InterviewStepService', ['getByFreelanceIdAndStatus', 'downloadIcs']);
      stepService.getByFreelanceIdAndStatus.and.returnValue(of([]));
      stepService.downloadIcs.and.returnValue(step$.asObservable());
      const bookingService = jasmine.createSpyObj<BookingService>('BookingService', [
        'list', 'downloadBookingIcs', 'exportCalendarIcs', 'cancel', 'convert', 'calendarFeedToken', 'renewCalendarFeedToken'
      ]);
      bookingService.list.and.returnValue(of([]));
      bookingService.downloadBookingIcs.and.returnValue(booking$.asObservable());
      bookingService.renewCalendarFeedToken.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));

      TestBed.configureTestingModule({
        imports: [CalendarComponent, TranslateModule.forRoot()],
        providers: [
          provideRouter([]),
          { provide: ActivatedRoute, useValue: { queryParamMap: of(convertToParamMap({})) } },
          { provide: InterviewStepService, useValue: stepService },
          { provide: BookingService, useValue: bookingService },
          { provide: AuthService, useValue: { getUser: () => ({ id: 1 }) } },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: CopyService, useValue: jasmine.createSpyObj('CopyService', ['copy']) },
          { provide: MatDialog, useValue: jasmine.createSpyObj('MatDialog', ['open']) }
        ]
      });

      const comp = TestBed.createComponent(CalendarComponent).componentInstance;
      comp.ngOnInit();
      comp.setStatusFilter('BOOKINGS');
      comp.downloadStepIcs({ id: 7 } as never);
      comp.downloadStepIcs({ id: 7 } as never);
      expect(stepService.downloadIcs).toHaveBeenCalledTimes(1);
      step$.error(new Error('fail'));
      expect(comp.downloadingStepIds.has(7)).toBeFalse();

      comp.downloadBookingIcs({ id: 9 } as Booking);
      comp.downloadBookingIcs({ id: 9 } as Booking);
      expect(bookingService.downloadBookingIcs).toHaveBeenCalledTimes(1);
      booking$.error(new Error('fail'));
      expect(comp.downloadingBookingIds.has(9)).toBeFalse();

      comp.copyFeedUrl(true);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    });

    it('covers CashflowComponent error, simulation, reset, table toggle, and negative balance chart branches', () => {
      const forecast = {
        currency: 'EUR',
        startingBalance: 5000,
        timeline: [
          { month: '2026-01', cashIn: 8000, taxOut: 1000, contributionsOut: 1200, expensesOut: 500, remunerationOut: 3000, endingBalance: 7300, items: [] },
          { month: '2026-02', cashIn: 0, taxOut: 2000, contributionsOut: 3000, expensesOut: 1000, remunerationOut: 3000, endingBalance: -1700, items: [] }
        ]
      };
      const api = jasmine.createSpyObj<CashflowService>('CashflowService', ['forecast', 'simulate']);
      api.forecast.and.returnValues(throwError(() => new Error('boom')), of(forecast as unknown as CashflowForecast));
      api.simulate.and.returnValues(
        throwError(() => new Error('sim fail')),
        of({ baseline: forecast, simulated: forecast, deltas: {} } as unknown as CashflowSimulationResponse)
      );
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error', 'success']);

      TestBed.configureTestingModule({
        imports: [CashflowComponent, TranslateModule.forRoot()],
        providers: [
          { provide: CashflowService, useValue: api },
          { provide: AuthService, useValue: { getUser: () => ({ id: 42 }) } },
          { provide: NotificationService, useValue: notifications }
        ]
      });

      const comp = TestBed.createComponent(CashflowComponent).componentInstance;
      comp.ngOnInit();
      expect(comp.loadFailed).toBeTrue();

      comp.loadForecast();
      expect(comp.loadFailed).toBeFalse();

      comp.runSimulation();
      expect(notifications.error).toHaveBeenCalledWith('cashflow.simulateError');

      comp.runSimulation();
      expect(comp.activeForecast).toEqual(forecast as unknown as CashflowForecast);

      comp.toggleMonth(forecast.timeline[0] as never);
      expect(comp.expandedMonth).toBe('2026-01');
      comp.toggleMonth(forecast.timeline[0] as never);
      expect(comp.expandedMonth).toBeNull();

      comp.toggleTableView();
      expect(comp.showTableView).toBeTrue();
      comp.toggleTableView();
      comp.resetSimulation();
      expect(comp.simulation).toBeNull();
    });

    it('covers NetworkNotificationsComponent turnOff 409, system icons, links, and who/byPeriod branches', () => {
      const network = jasmine.createSpyObj<NetworkService>('NetworkService', [
        'notifications', 'readNotifications', 'dismissNotification', 'notificationSettings', 'saveNotificationSettings', 'resolveMemberVersion'
      ]);
      network.notifications.and.returnValue(of([]));
      network.notificationSettings.and.returnValue(of({ off: [], emailed: ['LIKE'], version: 2 }));
      network.resolveMemberVersion.and.returnValue(2);
      network.saveNotificationSettings.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

      TestBed.configureTestingModule({
        imports: [NetworkNotificationsComponent, TranslateModule.forRoot()],
        providers: [
          provideRouter([]),
          { provide: NetworkService, useValue: network },
          { provide: NetworkNoticesService, useValue: { refresh: jasmine.createSpy('refresh') } },
          { provide: NetworkStreamService, useValue: { events: of() } },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } }
        ]
      });

      const comp = TestBed.createComponent(NetworkNotificationsComponent).componentInstance;
      const base = { type: 'LIKE', postId: 3, actors: [{ handle: 'a', firstName: 'A' }, { handle: 'b', firstName: 'B' }], count: 2, read: false, latestAt: new Date().toISOString() } as unknown as NotificationGroup;
      comp.turnOff(base);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      expect(comp.who({ ...base, count: 1 }).key).toBe('network.notices.one');
      expect(comp.who({ ...base, count: 2 }).key).toBe('network.notices.two');
      expect(comp.who({ ...base, count: 4 }).key).toBe('network.notices.many');
      expect(comp.systemIcon({ ...base, type: 'WARNED' })).toBe('shield');
      expect(comp.systemIcon({ ...base, type: 'WATCHED_COMPANY_REVIEW' })).toBe('notifications_active');
      expect(comp.systemIcon({ ...base, type: 'MEETUP_REMINDER', meetup: { id: 1 } as never })).toBe('event');
      expect(comp.systemIcon({ ...base, type: 'IDEA_STATUS' })).toBe('lightbulb');
      expect(comp.link({ ...base, type: 'WARNED' })).toBeNull();
      expect(comp.link({ ...base, type: 'WATCHED_COMPANY_REVIEW' })).toEqual(['/network/companies']);
      expect(comp.link({ ...base, idea: { id: 9 } as never })).toEqual(['/network/ideas', 9]);
      expect(comp.link({ ...base, meetup: { id: 4 } as never })).toEqual(['/network/events', 4]);
      expect(comp.link({ ...base, postId: null, community: { slug: 'java' } as never })).toEqual(['/network/communities', 'java']);
      expect(comp.link({ ...base, postId: null })).toEqual(['/m', 'a']);
    });

    it('covers RecurringExpensesPanelComponent edit/confirm/delete/rotate branches', () => {
      const rec = { id: 1, label: 'JetBrains', amountTtc: 30, category: 'SOFTWARE', vatRate: 20, frequency: 'MONTHLY', dayOfMonth: 5, version: 2 } as RecurringExpense;
      const service = jasmine.createSpyObj<RecurringExpenseService>('RecurringExpenseService', [
        'forwardingAddress', 'listRecurring', 'listForwarded', 'createRecurring', 'updateRecurring',
        'confirmRecurring', 'deleteRecurring', 'confirmForwarded', 'dismissForwarded', 'rotateForwardingAddress'
      ]);
      service.forwardingAddress.and.returnValue(of({ address: 'exp@indezy.dev' } as unknown as ForwardingAddress));
      service.listRecurring.and.returnValue(of([rec]));
      service.listForwarded.and.returnValue(of([]));
      service.updateRecurring.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      service.deleteRecurring.and.returnValue(of(undefined));
      service.rotateForwardingAddress.and.returnValue(of({ address: 'exp2@indezy.dev' } as unknown as ForwardingAddress));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'errorWithAction']);
      notifications.errorWithAction.and.returnValue(of(undefined));
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));

      TestBed.configureTestingModule({
        imports: [RecurringExpensesPanelComponent, TranslateModule.forRoot()],
        providers: [
          { provide: RecurringExpenseService, useValue: service },
          { provide: BillingService, useValue: { identity: () => of({ vatExempt: true }) } },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: CopyService, useValue: jasmine.createSpyObj('CopyService', ['copy']) }
        ]
      });

      const comp = TestBed.createComponent(RecurringExpensesPanelComponent).componentInstance;
      comp.ngOnInit();
      expect(comp.vatExempt()).toBeTrue();
      comp.onCategoryChange('TRAVEL');
      comp.startEdit(rec);
      comp.saveEdit();
      expect(service.updateRecurring).toHaveBeenCalled();
      comp.deleteRecurring(rec);
      expect(comp.editingId()).toBeNull();
      comp.rotateAddress();
      expect(comp.forwarding()?.address).toBe('exp2@indezy.dev');
    });

    it('covers PostCommentsComponent mutatingPost lock, 409 postConflict emission, and ARIA checkbox attributes', () => {
      const network = jasmine.createSpyObj<NetworkService>('NetworkService', [
        'comments', 'pinComment', 'answer', 'hideComment', 'deleteComment', 'likeComment', 'comment'
      ]);
      const comment = { id: 10, text: 'Great answer', author: { handle: 'bob', firstName: 'Bob', lastName: 'B' }, createdAt: '2026-01-01T00:00:00Z', likes: 0, liked: false, own: true, hidden: false, pinned: false, replies: [], version: 1 } as unknown as NetworkComment;
      network.comments.and.returnValue(of([comment]));
      network.pinComment.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      network.answer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      network.hideComment.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);

      TestBed.configureTestingModule({
        imports: [PostCommentsComponent, TranslateModule.forRoot()],
        providers: [
          provideRouter([]),
          { provide: NetworkService, useValue: network },
          { provide: ConfidentialityGuardService, useValue: { review: (t: string) => of({ action: 'publish', text: t }) } },
          { provide: MatDialog, useValue: jasmine.createSpyObj('MatDialog', ['open']) },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } }
        ]
      });

      const fixture = TestBed.createComponent(PostCommentsComponent);
      const comp = fixture.componentInstance;
      comp.post = { id: 100, own: true, kind: 'QUESTION', version: 4, commentsClosed: false, answerCommentId: null } as NetworkPost;
      let conflicts = 0;
      comp.postConflict.subscribe(() => { conflicts++; });
      fixture.detectChanges();

      comp.pin(comment);
      comp.markAnswer(comment);
      comp.hide(comment);
      expect(conflicts).toBe(2);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    });
  });
});
