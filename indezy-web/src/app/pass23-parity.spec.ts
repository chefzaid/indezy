import { ChangeDetectorRef, DestroyRef, EventEmitter } from '@angular/core';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MatSlideToggleChange } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';
import { NEVER, Subject, of, throwError } from 'rxjs';
import { environment } from '../environments/environment';
import { AiSettingsComponent } from './components/profile/ai-settings/ai-settings.component';
import { BillingAssetsSectionComponent } from './components/profile/billing/billing-assets-section.component';
import { CommunityModerationHelper, CommunityModerationHost } from './components/network/communities/community-moderation.helper';
import { MessageComposerHelper, MessageComposerHost } from './components/network/messages/message-composer.helper';
import { MessageGroupActionsHelper, MessageGroupActionsHost } from './components/network/messages/message-group-actions.helper';
import { GroupDialogComponent } from './components/network/messages/group-dialog.component';
import { CommunityMember, Conversation, MemberCard, Message, NetworkPost } from './models';
import { AiService } from './services/ai/ai.service';
import { AuthService } from './services/auth/auth.service';
import { BillingService } from './services/billing/billing.service';
import { NetworkService } from './services/network/network.service';
import { NotificationService } from './services/notification/notification.service';
import { ProfileCvService } from './services/profile-cv/profile-cv.service';
import { UserManagementService } from './services/user-management/user-management.service';
import { ConfirmDialogService } from './shared/services/confirm-dialog.service';

describe('Pass 23 Frontend Parity, Rapid-Click Guards & Cobertura Branch Coverage', () => {
  describe('Pass 23 @Version service contracts & NetworkService branch gaps', () => {
    let httpMock: HttpTestingController;
    let auth: AuthService;
    let users: UserManagementService;
    let billing: BillingService;
    let profileCv: ProfileCvService;
    let network: NetworkService;

    beforeEach(() => {
      TestBed.configureTestingModule({
        providers: [provideHttpClient(), provideHttpClientTesting()]
      });
      httpMock = TestBed.inject(HttpTestingController);
      auth = TestBed.inject(AuthService);
      users = TestBed.inject(UserManagementService);
      billing = TestBed.inject(BillingService);
      profileCv = TestBed.inject(ProfileCvService);
      network = TestBed.inject(NetworkService);
    });

    afterEach(() => {
      httpMock.verify();
    });

    it('wires completeOnboarding, unsubscribeAllEmails, DocumentTemplate and ProfileCv @Version params and 409 invalidation', () => {
      users.syncUserVersion(4);
      auth.completeOnboarding().subscribe({ error: () => undefined });
      const obReq = httpMock.expectOne(`${environment.apiUrl}/users/onboarding/complete?version=4`);
      expect(obReq.request.method).toBe('POST');
      obReq.flush({ message: 'conflict' }, { status: 409, statusText: 'Conflict' });
      expect(users.resolveUserVersion(4)).toBeUndefined();

      auth.completeOnboarding().subscribe();
      const obReqNoVer = httpMock.expectOne(`${environment.apiUrl}/users/onboarding/complete`);
      obReqNoVer.flush(null);

      users.syncUserVersion(8);
      users.unsubscribeAllEmails().subscribe({ error: () => undefined });
      const unsubReq = httpMock.expectOne(`${environment.apiUrl}/users/notifications/unsubscribe-all?version=8`);
      expect(unsubReq.request.method).toBe('POST');
      unsubReq.flush({ message: 'conflict' }, { status: 409, statusText: 'Conflict' });
      expect(users.resolveUserVersion(8)).toBeUndefined();

      users.unsubscribeAllEmails().subscribe();
      const unsubOk = httpMock.expectOne(`${environment.apiUrl}/users/notifications/unsubscribe-all`);
      unsubOk.flush({ version: 9 });
      expect(users.currentUserVersion()).toBe(9);

      const docx = new File(['doc'], 'tpl.docx', { type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' });
      billing.uploadTemplate('INVOICE', docx, 3).subscribe();
      const upTpl = httpMock.expectOne(`${environment.apiUrl}/users/billing/templates/INVOICE?version=3`);
      expect(upTpl.request.method).toBe('POST');
      upTpl.flush({ kind: 'INVOICE', fileName: 'tpl.docx', uploadedAt: '2027-01-02', found: [], unknown: [], missing: [], version: 4 });

      billing.removeTemplate('INVOICE', 4).subscribe();
      const rmTpl = httpMock.expectOne(`${environment.apiUrl}/users/billing/templates/INVOICE?version=4`);
      expect(rmTpl.request.method).toBe('DELETE');
      rmTpl.flush(null);

      const pdf = new File(['pdf'], 'cv.pdf', { type: 'application/pdf' });
      profileCv.keep(pdf, 2).subscribe();
      const keepCv = httpMock.expectOne(`${environment.apiUrl}/users/cv?version=2`);
      expect(keepCv.request.method).toBe('POST');
      keepCv.flush({ fileName: 'cv.pdf', contentType: 'application/pdf', sizeBytes: 3, keptAt: '2027-01-02', version: 3 });

      profileCv.remove(3).subscribe();
      const rmCv = httpMock.expectOne(`${environment.apiUrl}/users/cv?version=3`);
      expect(rmCv.request.method).toBe('DELETE');
      rmCv.flush(null);
    });

    it('covers NetworkService unversioned fallbacks and 409 member-version invalidation across mutations', () => {
      const fields = { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: false };
      const avail = { mode: 'AUTO' as const, date: null };

      network.join('alice', fields, avail).subscribe({ error: () => undefined });
      const joinReq = httpMock.expectOne(`${environment.apiUrl}/network/membership`);
      expect(joinReq.request.body.version).toBeUndefined();
      joinReq.flush({}, { status: 409, statusText: 'Conflict' });

      network.syncMemberVersion(5);
      network.verify().subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership/verification?version=5`).flush({}, { status: 409, statusText: 'Conflict' });
      expect(network.resolveMemberVersion(5)).toBeUndefined();
      network.verify().subscribe();
      httpMock.expectOne(`${environment.apiUrl}/network/membership/verification`).flush({ version: 6 });

      network.leave().subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership?version=6`).flush({}, { status: 409, statusText: 'Conflict' });
      network.leave().subscribe();
      httpMock.expectOne(`${environment.apiUrl}/network/membership`).flush(null);

      network.syncMemberVersion(2);
      network.pinPost(10, true).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/posts/10/pin?version=2`).flush({}, { status: 409, statusText: 'Conflict' });
      network.pinPost(10, false).subscribe();
      httpMock.expectOne(`${environment.apiUrl}/network/posts/10/pin`).flush(null);

      network.saveAbout({ about: 'hi', showMissions: true }).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership/about`).flush({}, { status: 409, statusText: 'Conflict' });

      network.syncMemberVersion(3);
      network.setOpenToWork(true).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership/open-to-work?on=true&version=3`).flush({}, { status: 409, statusText: 'Conflict' });
      network.setOpenToWork(false).subscribe();
      httpMock.expectOne(`${environment.apiUrl}/network/membership/open-to-work?on=false`).flush({ version: 4 });

      network.setPrivateViewing(true).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/page-views/private?on=true&version=4`).flush({}, { status: 409, statusText: 'Conflict' });
      network.setPrivateViewing(false).subscribe();
      httpMock.expectOne(`${environment.apiUrl}/network/page-views/private?on=false`).flush({ version: 5 });

      network.saveNotificationSettings(['LIKE'], []).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/notifications/settings`).flush({}, { status: 409, statusText: 'Conflict' });

      network.syncMemberVersion(7);
      network.setEsnSuggestions(true).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership/esn-suggestions?on=true&version=7`).flush({}, { status: 409, statusText: 'Conflict' });

      network.syncMemberVersion(8);
      network.setContactSuggestions(true).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership/contact-suggestions?on=true&version=8`).flush({}, { status: 409, statusText: 'Conflict' });

      network.syncMemberVersion(9);
      network.setPrivate(true).subscribe({ error: () => undefined });
      httpMock.expectOne(`${environment.apiUrl}/network/membership/private?private=true&version=9`).flush({}, { status: 409, statusText: 'Conflict' });
    });
  });

  describe('MessageComposerHelper & MessageGroupActionsHelper rapid-click guards and branches', () => {
    it('prevents concurrent react/remove/setSettings requests to avoid self-409s', () => {
      const react$ = new Subject<Message>();
      const remove$ = new Subject<Message>();
      const settings$ = new Subject<Conversation>();
      const api = jasmine.createSpyObj('NetworkMessagesService', ['react', 'remove', 'settings', 'addMembers', 'renameGroup', 'removeMember', 'answer']);
      api.react.and.returnValue(react$);
      api.remove.and.returnValue(remove$);
      api.settings.and.returnValue(settings$);

      const host: MessageComposerHost = {
        api,
        notices: jasmine.createSpyObj('NetworkNoticesService', ['refreshMessages']),
        notifications: jasmine.createSpyObj('NotificationService', ['error', 'success']),
        confirm: { confirm: () => of(true) } as unknown as ConfirmDialogService,
        changes: { markForCheck: jasmine.createSpy('markForCheck') } as unknown as ChangeDetectorRef,
        destroyRef: TestBed.inject(DestroyRef),
        translate: { getCurrentLang: () => 'en' } as never,
        confidentiality: {} as never,
        draft: {} as never,
        changed: { emit: jasmine.createSpy('emit') },
        conversationId: 10,
        conversation: { id: 10, memberVersion: 2 } as Conversation,
        messages: [{ id: 1, version: 3, myReaction: null, reactions: [] } as unknown as Message],
        sending: false,
        replyTo: null,
        editing: null,
        load: jasmine.createSpy('load'),
        recordSentMessage: jasmine.createSpy('recordSentMessage'),
        mergeMessage: jasmine.createSpy('mergeMessage')
      };

      const helper = new MessageComposerHelper(host);
      helper.react(host.messages[0], 'LIKE');
      helper.react(host.messages[0], 'LIKE');
      expect(api.react).toHaveBeenCalledTimes(1);
      expect(helper.reactingMessageIds.has(1)).toBeTrue();
      react$.next({ ...host.messages[0], version: 4, myReaction: 'LIKE' });
      expect(helper.reactingMessageIds.has(1)).toBeFalse();

      helper.remove(host.messages[0]);
      helper.remove(host.messages[0]);
      expect(api.remove).toHaveBeenCalledTimes(1);
      remove$.error(new HttpErrorResponse({ status: 409, error: { message: 'changed meanwhile' } }));
      expect(helper.deletingMessageIds.has(1)).toBeFalse();
      expect(host.load).toHaveBeenCalledWith(false);

      helper.setSettings({ muted: true });
      helper.setSettings({ archived: true });
      expect(api.settings).toHaveBeenCalledTimes(1);
      settings$.error(new HttpErrorResponse({ status: 409 }));
      expect(helper.savingSettings).toBeFalse();
    });

    it('covers MessageGroupActionsHelper conflict, busy-guard, timer and conversation-switch branches', () => {
      const api = jasmine.createSpyObj('NetworkMessagesService', ['addMembers', 'renameGroup', 'removeMember', 'answerRequest']);
      const notifications = jasmine.createSpyObj('NotificationService', ['error', 'success']);
      const host: MessageGroupActionsHost = {
        api,
        notices: jasmine.createSpyObj('NetworkNoticesService', ['refreshMessages']),
        notifications,
        confirm: { confirm: () => of(true) } as unknown as ConfirmDialogService,
        changes: { markForCheck: jasmine.createSpy('markForCheck') } as unknown as ChangeDetectorRef,
        destroyRef: TestBed.inject(DestroyRef),
        dialog: {} as never,
        changed: new EventEmitter<Conversation>(),
        left: new EventEmitter<number>(),
        conversationId: 10,
        conversation: { id: 10, version: 2, group: { title: 'Team', size: 2, admin: true, members: [{ handle: 'bob', firstName: 'Bob' }] } } as unknown as Conversation,
        renaming: null,
        answering: false,
        load: jasmine.createSpy('load')
      };

      const helper = new MessageGroupActionsHelper(host);
      helper.rename();
      helper.clearTimers();

      spyOn(GroupDialogComponent, 'open').and.returnValue(of({ title: 'Team', handles: ['carol'] }));
      api.addMembers.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'changed meanwhile' } })));
      helper.addMembers();
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
      expect(host.load).toHaveBeenCalledWith(false);

      api.addMembers.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'full' } })));
      helper.addMembers();
      expect(notifications.error).toHaveBeenCalledWith('network.groups.refused');

      const rename$ = new Subject<Conversation>();
      api.renameGroup.and.returnValue(rename$);
      helper.rename();
      host.renaming!.setValue('New Team');
      helper.saveTitle();
      expect(helper.savingTitle).toBeTrue();
      host.conversationId = 99;
      rename$.next({ id: 10 } as Conversation);
      expect(helper.savingTitle).toBeFalse();

      host.conversationId = 10;
      const remove$ = new Subject<Conversation>();
      api.removeMember.and.returnValue(remove$);
      const bob = { handle: 'bob', firstName: 'Bob' } as MemberCard;
      helper.removeGroupMember(bob);
      helper.removeGroupMember(bob);
      expect(api.removeMember).toHaveBeenCalledTimes(1);
      remove$.error(new HttpErrorResponse({ status: 409 }));
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      const ans$ = new Subject<Conversation>();
      api.answerRequest.and.returnValue(ans$);
      helper.answerRequest(true);
      helper.answerRequest(true);
      expect(api.answerRequest).toHaveBeenCalledTimes(1);
      host.conversationId = 77;
      ans$.next({ id: 10 } as Conversation);
      expect(host.answering).toBeFalse();
    });
  });

  describe('AiSettingsComponent, BillingAssetsSectionComponent & CommunityModerationHelper branch coverage', () => {
    it('propagates userMutated and reloads status/preferences on all four AiSettingsComponent 409 paths', () => {
      const ai = jasmine.createSpyObj('AiService', ['status', 'setKey', 'setTaskModels', 'removeKey']);
      const users = jasmine.createSpyObj('UserManagementService', ['getUserPreferences', 'updateUserPreferences', 'resolveUserVersion']);
      const notifications = jasmine.createSpyObj('NotificationService', ['error', 'success']);
      const confirm = { confirm: () => of(true) };
      ai.status.and.returnValue(of({ available: true, reason: null, ownKey: true, model: 'claude-sonnet-5-5', models: {}, chosen: {}, spentUsd: 0, limitUsd: 10, userVersion: 4 }));
      users.getUserPreferences.and.returnValue(of({ autopilot: false, version: 4 }));
      users.resolveUserVersion.and.returnValue(4);

      TestBed.configureTestingModule({
        imports: [AiSettingsComponent, TranslateModule.forRoot()],
        providers: [
          { provide: AiService, useValue: ai },
          { provide: UserManagementService, useValue: users },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm }
        ]
      });

      const fixture = TestBed.createComponent(AiSettingsComponent);
      const cmp = fixture.componentInstance;
      const mutated = jasmine.createSpy('userMutated');
      cmp.userMutated.subscribe(mutated);
      fixture.detectChanges();

      const stale409 = new HttpErrorResponse({ status: 409, error: { message: 'Record changed meanwhile' } });
      users.updateUserPreferences.and.returnValue(throwError(() => stale409));
      const toggle = { checked: true, source: { checked: true } } as unknown as MatSlideToggleChange;
      cmp.setAutopilot(toggle);
      expect(mutated).toHaveBeenCalledTimes(1);
      expect(ai.status).toHaveBeenCalledTimes(2);

      ai.setKey.and.returnValue(throwError(() => stale409));
      cmp.form.setValue({ apiKey: 'sk-ant-api03-testkey1234567890', model: 'claude-sonnet-5-5' });
      cmp.saveKey();
      expect(mutated).toHaveBeenCalledTimes(2);

      ai.setTaskModels.and.returnValue(throwError(() => stale409));
      cmp.chooseModel('FIT', 'claude-haiku-5-5');
      expect(mutated).toHaveBeenCalledTimes(3);

      ai.removeKey.and.returnValue(throwError(() => stale409));
      cmp.removeKey();
      expect(mutated).toHaveBeenCalledTimes(4);
    });

    it('covers BillingAssetsSectionComponent versioned/unversioned upload, remove and 409 reloadRequested branches', () => {
      const billing = jasmine.createSpyObj('BillingService', [
        'uploadLogo', 'removeLogo', 'logo', 'uploadTermsFile', 'removeTermsFile', 'termsFile',
        'uploadLetterhead', 'removeLetterhead', 'letterhead', 'uploadFont', 'removeFont'
      ]);
      const notifications = jasmine.createSpyObj('NotificationService', ['error', 'success']);
      const confirm = { confirm: () => of(true) };

      TestBed.configureTestingModule({
        imports: [BillingAssetsSectionComponent, TranslateModule.forRoot()],
        providers: [
          { provide: BillingService, useValue: billing },
          { provide: NotificationService, useValue: notifications },
          { provide: ConfirmDialogService, useValue: confirm }
        ]
      });

      const fixture = TestBed.createComponent(BillingAssetsSectionComponent);
      const cmp = fixture.componentInstance;
      const reloaded = jasmine.createSpy('reloadRequested');
      cmp.reloadRequested.subscribe(reloaded);
      cmp.version = 3;

      const conflict = new HttpErrorResponse({ status: 409 });
      billing.uploadLogo.and.returnValue(throwError(() => conflict));
      billing.removeLogo.and.returnValue(throwError(() => conflict));
      billing.uploadTermsFile.and.returnValue(throwError(() => conflict));
      billing.removeTermsFile.and.returnValue(throwError(() => conflict));
      billing.uploadLetterhead.and.returnValue(throwError(() => conflict));
      billing.removeLetterhead.and.returnValue(throwError(() => conflict));
      billing.uploadFont.and.returnValue(throwError(() => conflict));
      billing.removeFont.and.returnValue(throwError(() => conflict));

      const png = new File(['x'], 'logo.png', { type: 'image/png' });
      const pdf = new File(['x'], 'doc.pdf', { type: 'application/pdf' });
      const ttf = new File(['x'], 'font.ttf', { type: 'font/ttf' });

      cmp.uploadLogo({ target: { files: [png], value: 'a' } } as unknown as Event);
      cmp.removeLogo();
      cmp.uploadTermsFile({ target: { files: [pdf], value: 'a' } } as unknown as Event);
      cmp.removeTermsFile();
      cmp.uploadLetterhead({ target: { files: [pdf], value: 'a' } } as unknown as Event);
      cmp.removeLetterhead();
      cmp.uploadFont({ target: { files: [ttf], value: 'a' } } as unknown as Event);
      cmp.removeFont();

      expect(reloaded).toHaveBeenCalledTimes(8);
      expect(billing.uploadLogo).toHaveBeenCalledWith(png, 3);
      expect(billing.removeFont).toHaveBeenCalledWith(3);

      cmp.removingFile = true;
      cmp.removeLogo();
      cmp.removeTermsFile();
      cmp.removeLetterhead();
      cmp.removeFont();
      expect(billing.removeLogo).toHaveBeenCalledTimes(1);
    });

    it('covers CommunityModerationHelper busyKeys guards and 409 reload branches', () => {
      const communities = jasmine.createSpyObj('NetworkCommunitiesService', [
        'members', 'banned', 'requests', 'unban', 'answer', 'pinPost', 'removePost', 'removeMember', 'setModerator', 'page'
      ]);
      communities.members.and.returnValue(of([]));
      communities.requests.and.returnValue(of([]));
      const notifications = jasmine.createSpyObj('NotificationService', ['error', 'success']);
      const host: CommunityModerationHost = {
        communities,
        notifications,
        confirm: { confirm: () => of(true) } as unknown as ConfirmDialogService,
        changes: { markForCheck: jasmine.createSpy('markForCheck') } as unknown as ChangeDetectorRef,
        destroyRef: TestBed.inject(DestroyRef),
        slug: 'java',
        tab: 'posts',
        page: { community: { slug: 'java', members: 5, version: 2 }, pinnedPostId: null } as never,
        posts: [],
        members: [],
        membersFailed: false,
        banned: [],
        bannedFailed: false,
        requests: [],
        requestsFailed: false,
        busyKeys: new Set<string>(),
        reload: jasmine.createSpy('reload')
      };

      const helper = new CommunityModerationHelper(host);
      const bobCard = { handle: 'bob', firstName: 'Bob' } as MemberCard;
      const bobMember = { card: bobCard, moderator: false, version: 3 } as CommunityMember;
      const post = { id: 77 } as NetworkPost;

      communities.answer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      helper.answer(bobCard, true);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
      expect(communities.requests).toHaveBeenCalled();

      communities.removeMember.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      helper.removeMember(bobMember);
      expect(communities.removeMember).toHaveBeenCalledWith('java', 'bob', 3);
      expect(host.reload).toHaveBeenCalled();

      communities.setModerator.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      helper.toggleModerator(bobMember);
      expect(communities.setModerator).toHaveBeenCalledWith('java', 'bob', true, 3);

      communities.pinPost.and.returnValue(NEVER);
      helper.togglePin(post);
      helper.togglePin(post);
      expect(communities.pinPost).toHaveBeenCalledTimes(1);

      communities.removePost.and.returnValue(NEVER);
      helper.removePost(post);
      helper.removePost(post);
      expect(communities.removePost).toHaveBeenCalledTimes(1);

      communities.unban.and.returnValue(NEVER);
      helper.unban(bobCard);
      helper.unban(bobCard);
      expect(communities.unban).toHaveBeenCalledTimes(1);
    });
  });
});
