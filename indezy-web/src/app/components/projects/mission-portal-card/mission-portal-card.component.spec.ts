import { HttpErrorResponse } from '@angular/common/http';
import { SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { MissionPortalLink, ProjectDto } from '../../../models';
import { MissionPortalService } from '../../../services/mission-portal/mission-portal.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MissionPortalCardComponent } from './mission-portal-card.component';

describe('MissionPortalCardComponent', () => {
  let api: jasmine.SpyObj<MissionPortalService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  const baseProject: ProjectDto = {
    id: 15,
    role: 'Principal Engineer',
    status: 'WON',
    middlemanId: undefined
  } as ProjectDto;

  const sampleLink: MissionPortalLink = {
    id: 101,
    projectId: 15,
    label: 'Client sponsor',
    recipientEmail: 'sponsor@client.fr',
    expiresAt: null,
    revokedAt: null,
    active: true,
    showCras: true,
    showInvoices: true,
    showCompliancePack: true,
    showPurchaseOrders: true,
    allowTestimonial: true,
    openCount: 2,
    lastOpenedAt: '2026-04-12T09:00:00Z',
    createdAt: '2026-04-01T09:00:00Z',
    version: 1
  };

  function create(project: ProjectDto = baseProject) {
    api = jasmine.createSpyObj('MissionPortalService', ['list', 'create', 'patch', 'rotate', 'revoke']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    api.list.and.returnValue(of([sampleLink]));

    TestBed.configureTestingModule({
      imports: [MissionPortalCardComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MissionPortalService, useValue: api },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });

    const fixture = TestBed.createComponent(MissionPortalCardComponent);
    fixture.componentInstance.project = project;
    fixture.componentInstance.ngOnChanges({
      project: new SimpleChange(undefined, project, true)
    });
    fixture.detectChanges();
    return fixture;
  }

  it('defaults showInvoices based on middleman presence and loads links', () => {
    const directFixture = create(baseProject);
    expect(directFixture.componentInstance.showInvoices).toBeTrue();
    expect(directFixture.componentInstance.links.length).toBe(1);
    expect(api.list).toHaveBeenCalledWith(15);

    TestBed.resetTestingModule();
    const esnFixture = create({ ...baseProject, middlemanId: 8 });
    expect(esnFixture.componentInstance.showInvoices).toBeFalse();
  });

  it('creates a portal link, reveals its URL once, copies it, and handles creation errors', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    // Ignored when label is blank
    comp.newLabel = '   ';
    comp.createLink();
    expect(api.create).not.toHaveBeenCalled();

    comp.newLabel = '  ESN Manager  ';
    comp.recipientEmail = '  esn@corp.fr  ';
    comp.sendEmail = true;
    api.create.and.returnValue(of({ link: sampleLink, token: 'secret-token-1' }));

    comp.createLink();
    expect(api.create).toHaveBeenCalledWith(15, {
      label: 'ESN Manager',
      recipientEmail: 'esn@corp.fr',
      showCras: true,
      showInvoices: true,
      showPurchaseOrders: true,
      showCompliancePack: true,
      allowTestimonial: true,
      sendEmail: true
    });
    expect(comp.creating).toBeFalse();
    expect(comp.newLabel).toBe('');
    expect(comp.recipientEmail).toBe('');
    expect(comp.sendEmail).toBeFalse();
    expect(comp.revealedUrl).toContain('/mission-portal/secret-token-1');
    expect(notifications.success).toHaveBeenCalledWith('missionPortal.card.created');

    const writeText = spyOn(navigator.clipboard, 'writeText').and.resolveTo();
    comp.copyUrl(comp.revealedUrl!);
    expect(writeText).toHaveBeenCalledWith(comp.revealedUrl!);
    expect(notifications.success).toHaveBeenCalledWith('common.copied');

    // Error branch resets creating flag and notifies
    comp.newLabel = 'Broken';
    api.create.and.returnValue(throwError(() => new Error('boom')));
    comp.createLink();
    expect(comp.creating).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('missionPortal.card.createError');
  });

  it('toggles modules, rotates tokens, and revokes links with error handling', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    api.patch.and.returnValue(of({ ...sampleLink, showInvoices: false }));
    comp.toggle(sampleLink, 'showInvoices', false);
    expect(api.patch).toHaveBeenCalledWith(15, 101, { showInvoices: false, version: 1 });

    api.patch.and.returnValue(throwError(() => new Error('fail')));
    comp.toggle(sampleLink, 'showCras', false);
    expect(notifications.error).toHaveBeenCalledWith('missionPortal.card.updateError');

    api.rotate.and.returnValue(of({ link: sampleLink, token: 'rotated-tok' }));
    comp.rotateLink(sampleLink);
    expect(api.rotate).toHaveBeenCalledWith(15, 101, 1);
    expect(comp.revealedUrl).toContain('/mission-portal/rotated-tok');
    expect(notifications.success).toHaveBeenCalledWith('missionPortal.card.rotated');

    api.rotate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    const listBeforeRotate = api.list.calls.count();
    comp.rotateLink(sampleLink);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(api.list.calls.count()).toBeGreaterThan(listBeforeRotate);

    api.rotate.and.returnValue(throwError(() => new Error('fail')));
    comp.rotateLink(sampleLink);
    expect(notifications.error).toHaveBeenCalledWith('missionPortal.card.updateError');

    api.revoke.and.returnValue(of(undefined));
    comp.revokeLink(sampleLink);
    expect(api.revoke).toHaveBeenCalledWith(15, 101, 1);
    expect(notifications.success).toHaveBeenCalledWith('missionPortal.card.revokedSuccess');

    api.revoke.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    const listBeforeRevoke = api.list.calls.count();
    comp.revokeLink(sampleLink);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(api.list.calls.count()).toBeGreaterThan(listBeforeRevoke);

    api.revoke.and.returnValue(throwError(() => new Error('fail')));
    comp.revokeLink(sampleLink);
    expect(notifications.error).toHaveBeenCalledWith('missionPortal.card.updateError');
  });

  it('safely ignores actions when project has no id and swallows list errors', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    api.list.and.returnValue(throwError(() => new Error('offline')));
    comp.load();
    expect(notifications.error).not.toHaveBeenCalled();

    comp.project = { role: 'No id' } as ProjectDto;
    api.list.calls.reset();
    comp.load();
    comp.createLink();
    comp.toggle(sampleLink, 'showCras', false);
    comp.rotateLink(sampleLink);
    comp.revokeLink(sampleLink);
    expect(api.list).not.toHaveBeenCalled();
    expect(api.patch).not.toHaveBeenCalled();
    expect(api.rotate).not.toHaveBeenCalled();
    expect(api.revoke).not.toHaveBeenCalled();
  });
});
