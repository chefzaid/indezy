import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { provideRouter, Router } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, Subject, throwError } from 'rxjs';
import { environment } from '../environments/environment';
import { BillingService } from './services/billing/billing.service';
import { UserManagementService } from './services/user-management/user-management.service';
import { BookingService } from './services/booking/booking.service';
import { FreelanceService } from './services/freelance/freelance.service';
import { AiService } from './services/ai/ai.service';
import { NotificationService } from './services/notification/notification.service';
import { ConfirmDialogService } from './shared/services/confirm-dialog.service';
import { ProjectService } from './services/project/project.service';
import { ContractChecklistComponent } from './components/projects/project-detail/contract-checklist/contract-checklist.component';
import { ProfileNotificationsComponent } from './components/profile/notifications/profile-notifications.component';
import { NetworkService } from './services/network/network.service';
import { CapabilitiesService } from './services/admin/capabilities.service';
import { OfferAlertsService } from './services/offer/offer-alerts.service';
import { AiCvRewriteDialogComponent } from './shared/components/ai-cv-rewrite-dialog/ai-cv-rewrite-dialog.component';
import { ProfileCvService } from './services/profile-cv/profile-cv.service';
import { CvProfileService } from './services/cv-profile/cv-profile.service';
import {
  CvProfileActionsHost,
  runArchiveCvProfile,
  runDuplicateCvProfile,
  runMakeCvProfileDefault,
  runMarkCvProfileReviewed,
  runRemoveCvProfile,
  runTranslateCvProfile
} from './components/profile/cv-profiles/cv-profile-actions.helper';
import { QuoteLifecycleActionsHelper, QuoteLifecycleHost } from './components/quotes/quote-lifecycle-actions.helper';
import { QuoteService } from './services/quote/quote.service';
import { CvProfile, ProjectDto, Quote } from './models';

describe('Pass 24 frontend parity, concurrency locks & branch coverage', () => {
  describe('BillingService shared Freelance @Version cache & cross-surface invalidation', () => {
    let httpMock: HttpTestingController;
    let billing: BillingService;
    let userManagement: UserManagementService;
    let booking: BookingService;
    let freelance: FreelanceService;

    beforeEach(() => {
      TestBed.configureTestingModule({
        providers: [provideHttpClient(), provideHttpClientTesting()]
      });
      httpMock = TestBed.inject(HttpTestingController);
      billing = TestBed.inject(BillingService);
      userManagement = TestBed.inject(UserManagementService);
      booking = TestBed.inject(BookingService);
      freelance = TestBed.inject(FreelanceService);
    });

    afterEach(() => httpMock.verify());

    it('tracks version across identity, saveIdentity, and asset uploads, and clears on 409 or cross-surface writes', () => {
      billing.identity().subscribe();
      httpMock.expectOne(`${environment.apiUrl}/users/billing`).flush({ version: 5, complete: true });
      expect(billing.currentBillingVersion()).toBe(5);
      expect(billing.resolveBillingVersion(2)).toBe(5);

      billing.saveIdentity({ legalName: 'Acme SASU' } as never).subscribe();
      const saveReq = httpMock.expectOne(`${environment.apiUrl}/users/billing`);
      expect(saveReq.request.body.version).toBe(5);
      saveReq.flush({ version: 6, complete: true });
      expect(billing.currentBillingVersion()).toBe(6);

      // Asset upload clears cache on 409
      const file = new File(['abc'], 'logo.png', { type: 'image/png' });
      billing.uploadLogo(file).subscribe({ error: () => undefined });
      const uploadReq = httpMock.expectOne(req => req.url === `${environment.apiUrl}/users/billing/logo` && req.params.get('version') === '6');
      uploadReq.flush({ message: 'conflict' }, { status: 409, statusText: 'Conflict' });
      expect(billing.currentBillingVersion()).toBeUndefined();
      expect(billing.resolveBillingVersion(3)).toBeUndefined();

      // User profile update invalidates billing version
      billing.syncBillingVersion(9);
      userManagement.updateUserProfile({ firstName: 'A', lastName: 'B' } as never).subscribe();
      httpMock.expectOne(`${environment.apiUrl}/users/profile`).flush({ version: 10 });
      expect(billing.currentBillingVersion()).toBeUndefined();

      // Calendar feed token renewal syncs the returned Freelance version into BillingService
      billing.syncBillingVersion(11);
      booking.renewCalendarFeedToken(11).subscribe();
      httpMock.expectOne(req => req.url === `${environment.apiUrl}/calendar/feed-token/renew`).flush({ token: 't', version: 12 });
      expect(billing.currentBillingVersion()).toBe(12);

      // Freelance update invalidates billing version
      billing.syncBillingVersion(13);
      freelance.update(1, { firstName: 'A' } as never).subscribe();
      httpMock.expectOne(`${environment.apiUrl}/freelances/1`).flush({ id: 1 });
      expect(billing.currentBillingVersion()).toBeUndefined();
    });
  });

  describe('ContractChecklistComponent serialized save & 409 conflict output', () => {
    it('queues a second edit while save is in flight and emits conflict on 409', () => {
      const first$ = new Subject<ProjectDto>();
      const second$ = new Subject<ProjectDto>();
      const projectService = jasmine.createSpyObj<ProjectService>('ProjectService', ['replaceContractChecks']);
      projectService.replaceContractChecks.and.returnValues(first$.asObservable(), second$.asObservable());
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error', 'success']);

      TestBed.configureTestingModule({
        imports: [ContractChecklistComponent, TranslateModule.forRoot()],
        providers: [
          { provide: ProjectService, useValue: projectService },
          { provide: NotificationService, useValue: notifications },
          { provide: MatDialog, useValue: jasmine.createSpyObj('MatDialog', ['open']) }
        ]
      });

      const fixture = TestBed.createComponent(ContractChecklistComponent);
      const comp = fixture.componentInstance;
      comp.project = { id: 42, role: 'Java', dailyRate: 600, version: 3, contractChecks: [] } as ProjectDto;
      comp.ngOnChanges();

      comp.toggle(comp.checks[0].point, true);
      comp.toggle(comp.checks[1].point, true);
      expect(projectService.replaceContractChecks.calls.count()).toBe(1);
      expect(projectService.replaceContractChecks.calls.first().args[2]).toBe(3);

      // First request completes with version 4 -> queued second save fires with version 4
      first$.next({ id: 42, role: 'Java', dailyRate: 600, version: 4, contractChecks: [] } as ProjectDto);
      first$.complete();
      expect(projectService.replaceContractChecks.calls.count()).toBe(2);
      expect(projectService.replaceContractChecks.calls.mostRecent().args[2]).toBe(4);

      const conflicts: number[] = [];
      comp.conflict.subscribe(() => conflicts.push(1));
      second$.error(new HttpErrorResponse({ status: 409 }));
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
      expect(conflicts.length).toBe(1);
    });
  });

  describe('ProfileNotificationsComponent single-flight locks & branch coverage', () => {
    it('prevents concurrent network channel / user settings writes and covers 409 + fallback version branches', () => {
      const channel$ = new Subject<{ off: string[]; emailed: string[]; version?: number }>();
      const settings$ = new Subject<Record<string, unknown>>();
      const unsub$ = new Subject<Record<string, unknown>>();
      const network = {
        membership: jasmine.createSpy().and.returnValue(of({ joined: true, version: 2 })),
        notificationSettings: jasmine.createSpy().and.returnValue(of({ off: [], emailed: [], version: 2 })),
        saveNotificationSettings: jasmine.createSpy().and.returnValue(channel$.asObservable())
      };
      const users = {
        getNotificationSettings: jasmine.createSpy().and.returnValue(of({
          interviewReminderDays: 1, staleLeadDays: 7, digestEnabled: true, weeklyDigestSections: ['INTERVIEWS', 'OVERDUE_INVOICES'], version: 4
        })),
        updateNotificationSettings: jasmine.createSpy().and.returnValue(settings$.asObservable()),
        unsubscribeAllEmails: jasmine.createSpy().and.returnValue(unsub$.asObservable())
      };
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error', 'success']);
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(true));

      TestBed.configureTestingModule({
        imports: [ProfileNotificationsComponent, TranslateModule.forRoot()],
        providers: [
          provideRouter([]),
          { provide: NetworkService, useValue: network },
          { provide: UserManagementService, useValue: users },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: CapabilitiesService, useValue: { snapshot: () => ({ features: { SOCIAL_NETWORK: true } }) } },
          { provide: OfferAlertsService, useValue: { start: () => undefined, stop: () => undefined } }
        ]
      });

      const fixture = TestBed.createComponent(ProfileNotificationsComponent);
      const comp = fixture.componentInstance;
      fixture.detectChanges();

      // Concurrent network channel clicks blocked by single savingNetworkChannel lock
      comp.setChannel('COMMENT', 'APP');
      comp.setChannel('MENTION', 'OFF');
      expect(network.saveNotificationSettings.calls.count()).toBe(1);
      channel$.error(new HttpErrorResponse({ status: 409 }));
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      // Non-409 network channel error
      network.saveNotificationSettings.and.returnValue(throwError(() => new Error('boom')));
      comp.setChannel('COMMENT', 'OFF');
      expect(notifications.error).toHaveBeenCalledWith('profile.errors.updatingNotifications');

      // Concurrent user settings writes blocked by single savingSettings lock
      const sourceA = { checked: false };
      const sourceB = { checked: true };
      comp.sectionChanged('INTERVIEWS', { checked: false, source: sourceA } as never);
      comp.sectionChanged('OVERDUE_INVOICES', { checked: true, source: sourceB } as never);
      expect(users.updateNotificationSettings.calls.count()).toBe(1);
      expect(sourceB.checked).toBeFalse();
      settings$.error(new HttpErrorResponse({ status: 409 }));
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      // Unsubscribe all 409 & non-409
      comp.unsubscribeAll();
      unsub$.error(new HttpErrorResponse({ status: 409 }));
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
      users.unsubscribeAllEmails.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
      comp.unsubscribeAll();
      expect(notifications.error).toHaveBeenCalledWith('profile.errors.updatingNotifications');
    });
  });

  describe('AiService fallback version & 409 error sync branches', () => {
    it('falls back to explicit version when UserManagementService is absent and clears version on 409', () => {
      const userMgmtSpy = jasmine.createSpyObj<UserManagementService>('UserManagementService', ['syncUserVersion']);
      TestBed.configureTestingModule({
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          { provide: UserManagementService, useValue: userMgmtSpy }
        ]
      });
      const httpMock = TestBed.inject(HttpTestingController);
      const ai = TestBed.inject(AiService);

      ai.setTaskModels({} as never, 7).subscribe({ error: () => undefined });
      const modelsReq = httpMock.expectOne(`${environment.apiUrl}/ai/key/models`);
      expect(modelsReq.request.body.version).toBe(7);
      modelsReq.flush({}, { status: 409, statusText: 'Conflict' });
      expect(userMgmtSpy.syncUserVersion).toHaveBeenCalledWith(null);

      ai.removeKey(8).subscribe({ error: () => undefined });
      const removeReq = httpMock.expectOne(req => req.url === `${environment.apiUrl}/ai/key` && req.params.get('version') === '8');
      removeReq.flush({}, { status: 409, statusText: 'Conflict' });
      expect(userMgmtSpy.syncUserVersion).toHaveBeenCalledWith(null);

      ai.renewInboxAddress(9).subscribe();
      httpMock.expectOne(req => req.url === `${environment.apiUrl}/ai/inbox-watcher/address` && req.params.get('version') === '9').flush({});

      ai.disableInboxAddress(10).subscribe({ error: () => undefined });
      httpMock.expectOne(req => req.url === `${environment.apiUrl}/ai/inbox-watcher/address` && req.params.get('version') === '10')
        .flush({}, { status: 409, statusText: 'Conflict' });

      httpMock.verify();
    });
  });

  describe('AiCvRewriteDialogComponent close-guard & approve() branches', () => {
    it('evaluates askBeforeClosing predicate and handles approve re-entry + non-409 error', () => {
      const backdrop$ = new Subject<MouseEvent>();
      const keydown$ = new Subject<KeyboardEvent>();
      const afterClosed$ = new Subject<unknown>();
      const dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
        disableClose: false,
        backdropClick: () => backdrop$.asObservable(),
        keydownEvents: () => keydown$.asObservable(),
        afterClosed: () => afterClosed$.asObservable(),
        close: jasmine.createSpy('close')
      });
      const approve$ = new Subject<void>();
      const ai = jasmine.createSpyObj<AiService>('AiService', ['approveCv']);
      ai.approveCv.and.returnValue(approve$.asObservable());
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error', 'success']);
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      confirm.confirm.and.returnValue(of(false));

      TestBed.configureTestingModule({
        imports: [AiCvRewriteDialogComponent, TranslateModule.forRoot()],
        providers: [
          { provide: MatDialogRef, useValue: dialogRef },
          { provide: MAT_DIALOG_DATA, useValue: {} },
          { provide: AiService, useValue: ai },
          { provide: ProfileCvService, useValue: { info: () => of(null) } },
          { provide: CvProfileService, useValue: jasmine.createSpyObj('CvProfileService', ['create']) },
          { provide: ProjectService, useValue: jasmine.createSpyObj('ProjectService', ['getByFreelanceId']) },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm },
          { provide: MatDialog, useValue: jasmine.createSpyObj('MatDialog', ['open']) }
        ]
      });

      const fixture = TestBed.createComponent(AiCvRewriteDialogComponent);
      const comp = fixture.componentInstance;

      // Dirty positioning triggers askBeforeClosing on backdrop click
      comp.positioning = 'Principal Java Architect';
      backdrop$.next(new MouseEvent('click'));
      expect(confirm.confirm).toHaveBeenCalled();

      // Re-entry guard + non-409 error branch in approve()
      comp.approve();
      comp.approve();
      expect(ai.approveCv.calls.count()).toBe(1);
      approve$.error(new HttpErrorResponse({ status: 500 }));
      expect(notifications.error).toHaveBeenCalledWith('ai.cv.approveError');
    });
  });

  describe('cv-profile-actions.helper busy guards, optional version & 409 conflict branches', () => {
    function buildHost(): CvProfileActionsHost {
      return {
        profiles: [],
        active: [],
        archived: [],
        busyProfileIds: new Set<number>(),
        translating: false,
        reordering: false,
        load: jasmine.createSpy('load'),
        markForCheck: jasmine.createSpy('markForCheck')
      };
    }

    it('enforces all 6 busy guards and covers undefined-version & 409 error branches', () => {
      const destroyRef = TestBed.inject(DestroyRef);
      const host = buildHost();
      const service = jasmine.createSpyObj<CvProfileService>('CvProfileService', [
        'duplicate', 'archive', 'reviewed', 'translate', 'makeDefault', 'remove'
      ]);
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error', 'success']);
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      const profile = { id: 1, name: 'Java', language: 'FR', archived: false } as CvProfile;

      // All 6 re-entry guards
      host.busyProfileIds.add(1);
      host.translating = true;
      runDuplicateCvProfile(host, service, notifications, destroyRef, profile);
      runArchiveCvProfile(host, service, notifications, destroyRef, profile, true);
      runMarkCvProfileReviewed(host, service, notifications, destroyRef, profile);
      runTranslateCvProfile(host, service, notifications, destroyRef, profile);
      runMakeCvProfileDefault(host, service, notifications, destroyRef, profile);
      runRemoveCvProfile(host, confirm, service, notifications, destroyRef, profile);
      expect(service.duplicate).not.toHaveBeenCalled();
      expect(service.archive).not.toHaveBeenCalled();
      expect(service.reviewed).not.toHaveBeenCalled();
      expect(service.translate).not.toHaveBeenCalled();
      expect(service.makeDefault).not.toHaveBeenCalled();
      expect(confirm.confirm).not.toHaveBeenCalled();

      // Undefined version + 409 conflict branches
      host.busyProfileIds.clear();
      service.archive.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Concurrent' } })));
      runArchiveCvProfile(host, service, notifications, destroyRef, profile, true);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
      expect(host.load).toHaveBeenCalled();

      service.reviewed.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      runMarkCvProfileReviewed(host, service, notifications, destroyRef, profile);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      service.makeDefault.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      runMakeCvProfileDefault(host, service, notifications, destroyRef, profile);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    });
  });

  describe('QuoteLifecycleActionsHelper busy guards, download lock & conflict reload', () => {
    it('enforces all busy guards, handles undefined version, download lock, and apply prepend + 409', () => {
      const destroyRef = TestBed.inject(DestroyRef);
      const quoteService = jasmine.createSpyObj<QuoteService>('QuoteService', [
        'send', 'decide', 'extend', 'invoice', 'deposit', 'delete', 'downloadPdf', 'downloadDocx'
      ]);
      const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
      const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
      const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error', 'success']);
      const router = jasmine.createSpyObj<Router>('Router', ['navigate']);
      const cdr = jasmine.createSpyObj<ChangeDetectorRef>('ChangeDetectorRef', ['markForCheck']);
      const host: QuoteLifecycleHost = {
        quoteService,
        dialog,
        confirm,
        notifications,
        router,
        cdr,
        destroyRef,
        busyQuoteIds: new Set<number>([10]),
        downloadingQuoteIds: new Set<number>(),
        billingInFlight: true,
        quotes: [{ id: 10, status: 'DRAFT' } as Quote],
        reload: jasmine.createSpy('reload')
      };
      const helper = new QuoteLifecycleActionsHelper(host);
      const q = { id: 10, status: 'DRAFT', expired: false } as Quote;

      // Re-entry guards when busy
      helper.send(q);
      helper.decide(q, true);
      helper.extend(q);
      helper.remove(q);
      helper.invoice(q);
      expect(dialog.open).not.toHaveBeenCalled();
      expect(quoteService.decide).not.toHaveBeenCalled();
      expect(quoteService.extend).not.toHaveBeenCalled();
      expect(confirm.confirm).not.toHaveBeenCalled();
      expect(quoteService.invoice).not.toHaveBeenCalled();

      // Undefined version + 409 conflict reload
      host.busyQuoteIds.clear();
      quoteService.extend.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'This record changed meanwhile' } })));
      helper.extend(q);
      expect(quoteService.extend).toHaveBeenCalledWith(10);
      expect(host.reload).toHaveBeenCalled();

      // Download busy lock
      const pdf$ = new Subject<Blob>();
      quoteService.downloadPdf.and.returnValue(pdf$.asObservable());
      helper.download(q, false);
      helper.download(q, false);
      expect(quoteService.downloadPdf.calls.count()).toBe(1);
      pdf$.error(new Error('fail'));
      expect(host.downloadingQuoteIds!.has(10)).toBeFalse();

      // apply() prepend new quote & replace existing
      helper.apply(of({ id: 99, status: 'DRAFT' } as Quote), 'quotes.created');
      expect(host.quotes.map(item => item.id)).toEqual([99, 10]);
      helper.apply(of({ id: 10, status: 'SENT' } as Quote), 'quotes.saved');
      expect(host.quotes.find(item => item.id === 10)?.status).toBe('SENT');
    });
  });
});
