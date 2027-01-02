import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { ScheduledEmail } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import { AvailabilityWaitingQueueComponent } from './availability-waiting-queue.component';

describe('AvailabilityWaitingQueueComponent', () => {
  let contacts: jasmine.SpyObj<ContactService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  const queued: ScheduledEmail = {
    id: 10, contactId: 1, name: 'Alice Martin', company: 'Acme', subject: 'Available',
    sendAt: '2026-06-01T09:00:00Z', failedAt: null
  };
  const failed: ScheduledEmail = {
    id: 11, contactId: 2, name: 'Bob Leroy', company: 'Beta', subject: 'Available',
    sendAt: '2026-06-01T09:05:00Z', failedAt: '2026-06-01T09:06:00Z'
  };

  function create(): AvailabilityWaitingQueueComponent {
    contacts = jasmine.createSpyObj('ContactService', [
      'scheduledEmails', 'cancelScheduledEmail', 'retryScheduledEmail', 'cancelScheduledEmailsBulk'
    ]);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({
      imports: [AvailabilityWaitingQueueComponent, TranslateModule.forRoot()],
      providers: [
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });
    const fixture = TestBed.createComponent(AvailabilityWaitingQueueComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('loads queue items and handles error silently', () => {
    const component = create();
    contacts.scheduledEmails.and.returnValue(of([queued, failed]));
    component.load();
    expect(component.waiting.length).toBe(2);

    contacts.scheduledEmails.and.returnValue(of(null as unknown as ScheduledEmail[]));
    component.load();
    expect(component.waiting).toEqual([]);

    contacts.scheduledEmails.and.returnValue(throwError(() => new Error('down')));
    component.load();
    expect(component.waiting).toEqual([]);
  });

  it('cancels or dismisses a single email, handles errors and guards double clicks', () => {
    const component = create();
    component.waiting = [queued, failed];

    // Declined confirmation does nothing
    confirm.confirm.and.returnValue(of(false));
    component.cancel(queued);
    expect(contacts.cancelScheduledEmail).not.toHaveBeenCalled();

    // Confirmed failure restores busy state and reports error
    confirm.confirm.and.returnValue(of(true));
    contacts.cancelScheduledEmail.and.returnValue(throwError(() => new Error('down')));
    component.cancel(failed);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');
    expect(component.busyEmails.has(failed.id)).toBeFalse();

    // Busy guard blocks concurrent cancel on the same id
    const pending$ = new Subject<void>();
    contacts.cancelScheduledEmail.and.returnValue(pending$);
    component.cancel(queued);
    component.cancel(queued);
    expect(contacts.cancelScheduledEmail).toHaveBeenCalledTimes(2); // 1 failed + 1 queued
    pending$.next();
    pending$.complete();
    expect(component.waiting).toEqual([failed]);
  });

  it('retries a failed email, handles retry errors and guards double clicks', () => {
    const component = create();
    component.waiting = [failed];
    const retried: ScheduledEmail = { ...failed, failedAt: null };

    contacts.retryScheduledEmail.and.returnValue(throwError(() => new Error('down')));
    component.retryScheduled(failed);
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.retryFailed');
    expect(component.busyEmails.has(failed.id)).toBeFalse();

    const pending$ = new Subject<ScheduledEmail>();
    contacts.retryScheduledEmail.and.returnValue(pending$);
    component.retryScheduled(failed);
    component.retryScheduled(failed);
    expect(contacts.retryScheduledEmail).toHaveBeenCalledTimes(2);
    pending$.next(retried);
    pending$.complete();
    expect(component.waiting[0].failedAt).toBeNull();
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.retried');

    // Versioned retry passes version and reloads on 409 conflict
    const versionedFailed: ScheduledEmail = { ...failed, version: 2 };
    contacts.scheduledEmails.and.returnValue(of([]));
    contacts.retryScheduledEmail.and.returnValue(throwError(() => ({ status: 409 })));
    component.retryScheduled(versionedFailed);
    expect(contacts.retryScheduledEmail).toHaveBeenCalledWith(failed.id, 2);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
  });

  it('cancels all waiting emails, emits campaignsChanged, handles errors and guards double clicks', () => {
    const component = create();
    component.waiting = [queued, failed];
    const changedSpy = spyOn(component.campaignsChanged, 'emit');

    confirm.confirm.and.returnValue(of(false));
    component.cancelAllWaiting();
    expect(contacts.cancelScheduledEmailsBulk).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    contacts.cancelScheduledEmailsBulk.and.returnValue(throwError(() => new Error('down')));
    component.cancelAllWaiting();
    expect(notifications.error).toHaveBeenCalledWith('availabilityEmails.cancelFailed');
    expect(component.cancellingAll).toBeFalse();

    const pending$ = new Subject<{ cancelled: number }>();
    contacts.cancelScheduledEmailsBulk.and.returnValue(pending$);
    component.cancelAllWaiting();
    component.cancelAllWaiting();
    expect(contacts.cancelScheduledEmailsBulk).toHaveBeenCalledTimes(2);
    pending$.next({ cancelled: 2 });
    pending$.complete();
    expect(component.waiting).toEqual([]);
    expect(changedSpy).toHaveBeenCalled();
    expect(notifications.success).toHaveBeenCalledWith('availabilityEmails.cancelledAll');
  });
});
