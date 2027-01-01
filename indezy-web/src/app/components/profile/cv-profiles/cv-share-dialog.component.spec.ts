import { TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, of, throwError } from 'rxjs';
import { CvProfile, CvShare } from '../../../models';
import { CvShareService } from '../../../services/cv-profile/cv-share.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CvShareData, CvShareDialogComponent } from './cv-share-dialog.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

const PROFILE = { id: 3, name: 'Backend' } as CvProfile;
const SHARE: CvShare = { id: 5, profileId: 3, profileName: 'Backend', recipient: 'ESN Alpha', layout: 'NAMED', createdAt: '2026-11-28T08:00:00',
  expiresAt: '2026-12-05T08:00:00Z', revokedAt: null, active: true, openCount: 2, downloadCount: 1, lastOpenedAt: null };

describe('CvShareDialogComponent', () => {
  let service: jasmine.SpyObj<CvShareService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let clipboard: jasmine.SpyObj<Clipboard>;
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;

  function create(data: CvShareData = { name: PROFILE.name, cv: { profileId: PROFILE.id } }): { component: CvShareDialogComponent; element: HTMLElement; detect: () => void } {
    service = jasmine.createSpyObj('CvShareService', ['list', 'create', 'revoke', 'delete']);
    service.list.and.returnValue(of([SHARE, { ...SHARE, id: 6, profileId: 4 }, { ...SHARE, id: 8, profileId: null, versionId: 9, projectId: 42 }]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    clipboard.copy.and.returnValue(true);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [CvShareDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: CvShareService, useValue: service }, { provide: NotificationService, useValue: notifications },
        { provide: Clipboard, useValue: clipboard }, { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: ConfirmDialogService, useValue: confirmDialog }]
    });
    const fixture = TestBed.createComponent(CvShareDialogComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, detect: () => fixture.detectChanges() };
  }

  it('lists only this profile\'s links with their openings', () => {
    const { component, element } = create();
    expect(component.shares.map(share => share.id)).toEqual([5]);
    expect(element.querySelector('[data-cv-share="5"]')?.textContent).toContain('ESN Alpha');
  });

  it('shares a CV version kept with an opportunity, listing only its own links', () => {
    const { component, element } = create({ name: 'ESN Alpha', cv: { versionId: 9 } });
    expect(element.querySelector('h2')?.textContent).toContain('cvShares.title');
    expect(component.shares.map(share => share.id)).toEqual([8]);
    service.create.and.returnValue(of({ share: { ...SHARE, id: 7, profileId: null, versionId: 9, projectId: 42 }, token: 'version-token' }));
    component.recipient = 'Recruiter';
    component.share();
    expect(service.create).toHaveBeenCalledWith({ versionId: 9 }, 'Recruiter', 'NAMED', 7);
    expect(component.link?.url).toBe(`${location.origin}/shared-cv#version-token`);
  });

  it('makes a link for the recipient chosen and shows it once, to copy', () => {
    const { component, element, detect } = create();
    service.create.and.returnValue(of({ share: SHARE, token: 'secret-token' }));
    component.recipient = ' ESN Alpha ';
    component.layout = 'ANONYMOUS';
    component.days = 14;
    component.share();
    expect(service.create).toHaveBeenCalledWith({ profileId: 3 }, 'ESN Alpha', 'ANONYMOUS', 14);
    expect(component.link).toEqual({ recipient: 'ESN Alpha', url: `${location.origin}/shared-cv#secret-token` });
    detect();
    expect((element.querySelector('[data-cv-share-url]') as HTMLInputElement).value).toContain('#secret-token');
    component.copy();
    expect(clipboard.copy).toHaveBeenCalledWith(`${location.origin}/shared-cv#secret-token`);
    expect(notifications.success).toHaveBeenCalledWith('cvShares.copied');
  });

  it('revokes a link once confirmed, and says when one cannot be made or revoked', () => {
    const { component } = create();
    service.revoke.and.returnValue(of({ ...SHARE, active: false }));
    // Answered no, the link keeps working.
    confirmDialog.confirm.and.returnValue(of(false));
    component.revoke(SHARE);
    expect(service.revoke).not.toHaveBeenCalled();
    expect(confirmDialog.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ messageKey: 'cvShares.revokeConfirm',
      messageParams: { recipient: SHARE.recipient }, danger: true }));
    confirmDialog.confirm.and.returnValue(of(true));
    component.revoke(SHARE);
    expect(service.revoke).toHaveBeenCalledWith(5);
    service.revoke.and.returnValue(throwError(() => new Error('down')));
    component.revoke(SHARE);
    expect(notifications.error).toHaveBeenCalledWith('cvShares.revokeError');
    service.create.and.returnValue(throwError(() => new Error('full')));
    component.recipient = 'ESN';
    component.share();
    expect(notifications.error).toHaveBeenCalledWith('cvShares.createError');
    expect(component.sharing).toBeFalse();
    service.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Up to 20 links can be open at once' } })));
    component.share();
    expect(notifications.error).toHaveBeenCalledWith('cvShares.limit');
  });

  it('says which names keep an anonymized CV from being shared', () => {
    const { component, element, detect } = create();
    service.create.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'The anonymized CV still names Alice Corp, Julie Durand: change its wording before sharing it' } })));
    component.recipient = 'ESN';
    component.layout = 'ANONYMOUS';
    component.share();
    expect(component.leak).toBe('Alice Corp, Julie Durand');
    expect(notifications.error).not.toHaveBeenCalled();
    detect();
    expect(element.querySelector('[data-cv-share-leak]')).not.toBeNull();

    // Successful retry clears prior leak; createAnother resets form; mailto & copy null guard & remove flows
    service.create.and.returnValue(of({ share: SHARE, token: 'clean-tok' }));
    component.share();
    expect(component.leak).toBeNull();
    expect(component.mailto(component.link!)).toContain('mailto:');

    component.createAnother();
    expect(component.link).toBeNull();
    expect(component.recipient).toBe('');
    clipboard.copy.calls.reset();
    component.copy();
    expect(clipboard.copy).not.toHaveBeenCalled();

    // Empty recipient guard
    service.create.calls.reset();
    component.share();
    expect(service.create).not.toHaveBeenCalled();

    // Remove revoked/expired share (cancelled, succeeded, failed) + list load error
    const expired: CvShare = { ...SHARE, id: 12, active: false, revokedAt: '2026-12-01T10:00:00Z' };
    confirmDialog.confirm.and.returnValue(of(false));
    component.remove(expired);
    expect(service.delete).not.toHaveBeenCalled();

    confirmDialog.confirm.and.returnValue(of(true));
    service.delete.and.returnValue(of(undefined));
    component.remove(expired);
    expect(service.delete).toHaveBeenCalledWith(12);

    service.delete.and.returnValue(throwError(() => new Error('500')));
    component.remove(expired);
    expect(notifications.error).toHaveBeenCalledWith('cvShares.deleteError');

    service.list.and.returnValue(throwError(() => new Error('down')));
    component['load']();
    expect(notifications.error).toHaveBeenCalledWith('cvShares.loadError');

    // Versioned share revoke passes version and reloads on 409 conflict
    const versionedShare: CvShare = { ...SHARE, id: 15, version: 6 };
    service.list.and.returnValue(of([versionedShare]));
    confirmDialog.confirm.and.returnValue(of(true));
    service.revoke.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.revoke(versionedShare);
    expect(service.revoke).toHaveBeenCalledWith(15, 6);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
  });

  it('wires askBeforeClosing when MatDialogRef is provided and ignores concurrent share clicks', () => {
    TestBed.resetTestingModule();
    service = jasmine.createSpyObj('CvShareService', ['list', 'create', 'revoke', 'delete']);
    service.list.and.returnValue(of([]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(false));
    const backdrop = new Subject<MouseEvent>();
    const closed = new Subject<unknown>();
    const dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      disableClose: false,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => new Subject<KeyboardEvent>().asObservable(),
      afterClosed: () => closed.asObservable(),
      close: jasmine.createSpy('close')
    });
    TestBed.configureTestingModule({
      imports: [CvShareDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: CvShareService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: Clipboard, useValue: clipboard },
        { provide: MAT_DIALOG_DATA, useValue: { name: PROFILE.name, cv: { profileId: PROFILE.id } } },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: MatDialogRef, useValue: dialogRef }
      ]
    });
    const fixture = TestBed.createComponent(CvShareDialogComponent);
    const component = fixture.componentInstance;

    // Clean closes without prompting
    backdrop.next(new MouseEvent('click'));
    expect(confirmDialog.confirm).not.toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledTimes(1);

    // Typed recipient prompts before closing
    component.recipient = 'Acme';
    backdrop.next(new MouseEvent('click'));
    expect(confirmDialog.confirm).toHaveBeenCalledTimes(1);

    // Concurrent share ignored while sharing; backdrop closes without prompt while sharing
    component.sharing = true;
    component.share();
    expect(service.create).not.toHaveBeenCalled();
    backdrop.next(new MouseEvent('click'));
    expect(dialogRef.close).toHaveBeenCalledTimes(2);
    closed.complete();
  });
});
