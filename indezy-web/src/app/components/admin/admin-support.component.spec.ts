import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subject, of, throwError } from 'rxjs';
import { ReceivedSupportRequest } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { SupportService } from '../../services/support/support.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { AdminSupportComponent } from './admin-support.component';

describe('AdminSupportComponent', () => {
  const open = { request: { id: 3, kind: 'PROBLEM' as const, subject: 'PDF empty', description: 'Blank.', context: 'Page: /invoices',
    status: 'OPEN' as const, answer: null, createdAt: '2026-11-22T10:00:00', answeredAt: null,
    attachments: [{ id: 9, requestId: 3, fileName: 'capture.jpg', contentType: 'image/jpeg', sizeBytes: 1200 }] }, userId: 7,
    email: 'alice@example.com' };

  function create(loaded: Observable<ReceivedSupportRequest[]> = of([open])) {
    const support = jasmine.createSpyObj('SupportService', ['received', 'answer', 'close', 'reopen', 'file']);
    support.received.and.returnValue(loaded);
    const notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    const confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [AdminSupportComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: SupportService, useValue: support },
        { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirm }]
    });
    const fixture = TestBed.createComponent(AdminSupportComponent);
    fixture.detectChanges();
    return { fixture, support, notifications, confirm };
  }

  it('lists the requests and answers one, closing it', () => {
    const { fixture, support, notifications } = create();
    expect(fixture.nativeElement.textContent).toContain('alice@example.com');
    const component = fixture.componentInstance;
    component.answer(component.requests[0], true);
    expect(support.answer).not.toHaveBeenCalled();
    support.answer.and.returnValue(of({ ...open.request, status: 'CLOSED', answer: 'Fixed.' }));
    component.drafts[3] = ' Fixed. ';
    component.answer(component.requests[0], true);
    expect(support.answer).toHaveBeenCalledWith(3, 'Fixed.', true);
    expect(component.requests[0].request.status).toBe('CLOSED');
    expect(notifications.success).toHaveBeenCalledWith('admin.support.answered');
  });

  it('marks a visitor\'s request from the Contact page, which has no account', () => {
    const visitor = { ...open, request: { ...open.request, id: 4, attachments: [] }, userId: null, email: 'lea@example.org' };
    const { fixture } = create(of([open, visitor]));
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-admin-support="4"] [data-admin-support-visitor]')).not.toBeNull();
    expect(element.querySelector('[data-admin-support="4"]')?.textContent).toContain('lea@example.org');
    expect(element.querySelector('[data-admin-support="3"] [data-admin-support-visitor]')).toBeNull();
  });

  it('says when the requests cannot be loaded or answered', () => {
    const { fixture, support, notifications } = create(throwError(() => new Error('down')));
    expect(notifications.error).toHaveBeenCalledWith('admin.support.loadError');
    support.answer.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.drafts[3] = 'x';
    fixture.componentInstance.answer(open, false);
    expect(notifications.error).toHaveBeenCalledWith('admin.support.answerError');
  });

  it('downloads a request\'s file, saying when it cannot', () => {
    const { fixture, support, notifications } = create();
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    support.file.and.returnValue(of(new Blob(['x'])));
    fixture.nativeElement.querySelector('[data-admin-support-file="capture.jpg"]').click();
    expect(support.file).toHaveBeenCalledWith(open.request.attachments[0]);
    expect(click).toHaveBeenCalled();
    support.file.and.returnValue(throwError(() => new Error('gone')));
    fixture.componentInstance.download(open.request.attachments[0]);
    expect(notifications.error).toHaveBeenCalledWith('support.downloadError');
  });

  it('filters requests by status, kind and text search across subject, description and email', () => {
    const question: ReceivedSupportRequest = {
      request: {
        id: 5, kind: 'QUESTION', subject: 'Billing VAT', description: 'Export FEC detail', context: null,
        status: 'ANSWERED', answer: 'Done', createdAt: '2026-11-23T10:00:00', answeredAt: '2026-11-23T11:00:00',
        attachments: [{ id: 10, requestId: 5, fileName: 'invoice.pdf', contentType: 'application/pdf', sizeBytes: 500 }],
        messages: [
          { authorRole: 'MEMBER', body: 'Question', sentAt: '2026-11-23T10:05:00' },
          { authorRole: 'ADMIN', body: 'Reply', sentAt: '2026-11-23T11:00:00' }
        ]
      },
      userId: 8,
      email: 'bob@example.com'
    };
    const closedNoEmail: ReceivedSupportRequest = {
      request: {
        id: 6, kind: 'FEATURE', subject: 'Dark mode', description: 'Nice to have', context: null,
        status: 'CLOSED', answer: null, createdAt: '2026-11-24T10:00:00', answeredAt: null, attachments: []
      },
      userId: null,
      email: null
    };
    const { fixture } = create(of([open, question, closedNoEmail]));
    const component = fixture.componentInstance;

    expect(component.filteredRequests.length).toBe(3);

    component.statusFilter = 'ANSWERED';
    expect(component.filteredRequests.map(r => r.request.id)).toEqual([5]);

    component.statusFilter = 'ALL';
    component.kindFilter = 'FEATURE';
    expect(component.filteredRequests.map(r => r.request.id)).toEqual([6]);

    component.kindFilter = 'ALL';
    component.searchQuery = '  fec  ';
    expect(component.filteredRequests.map(r => r.request.id)).toEqual([5]);

    component.searchQuery = 'alice@example.com';
    expect(component.filteredRequests.map(r => r.request.id)).toEqual([3]);

    component.searchQuery = 'dark mode';
    expect(component.filteredRequests.map(r => r.request.id)).toEqual([6]);

    component.searchQuery = 'unmatched-token';
    expect(component.filteredRequests).toEqual([]);
  });

  it('answers a visitor request with visitor toast and ignores duplicate sends while in flight', () => {
    const visitor: ReceivedSupportRequest = {
      request: { ...open.request, id: 4, attachments: [] },
      userId: null,
      email: 'lea@example.org'
    };
    const { fixture, support, notifications } = create(of([visitor]));
    const component = fixture.componentInstance;
    const pending = new Subject<ReceivedSupportRequest['request']>();
    support.answer.and.returnValue(pending);

    component.drafts[4] = 'Hello visitor';
    component.answer(component.requests[0], false);
    component.answer(component.requests[0], false);
    expect(support.answer).toHaveBeenCalledTimes(1);

    pending.next({ ...visitor.request, status: 'ANSWERED', answer: 'Hello visitor' });
    pending.complete();
    expect(notifications.success).toHaveBeenCalledWith('admin.support.answeredVisitor');
    expect(component.drafts[4]).toBeUndefined();
    expect(component.sending.has(4)).toBeFalse();
  });

  it('closes without reply and reopens requests with busy guards and error handling', () => {
    const item: ReceivedSupportRequest = { request: { ...open.request }, userId: 7, email: 'alice@example.com' };
    const { fixture, support, notifications, confirm } = create(of([item]));
    const component = fixture.componentInstance;

    confirm.confirm.and.returnValue(of(false));
    component.closeOnly(component.requests[0]);
    expect(support.close).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));

    const closePending = new Subject<ReceivedSupportRequest['request']>();
    support.close.and.returnValue(closePending);
    component.closeOnly(component.requests[0]);
    component.closeOnly(component.requests[0]);
    expect(support.close).toHaveBeenCalledTimes(1);
    closePending.next({ ...item.request, status: 'CLOSED' });
    closePending.complete();
    expect(component.requests[0].request.status).toBe('CLOSED');
    expect(notifications.success).toHaveBeenCalledWith('admin.support.closed');

    support.close.and.returnValue(throwError(() => new Error('fail')));
    component.closeOnly(component.requests[0]);
    expect(notifications.error).toHaveBeenCalledWith('admin.support.answerError');

    const reopenPending = new Subject<ReceivedSupportRequest['request']>();
    support.reopen.and.returnValue(reopenPending);
    component.reopen(component.requests[0]);
    component.reopen(component.requests[0]);
    expect(support.reopen).toHaveBeenCalledTimes(1);
    reopenPending.next({ ...item.request, status: 'OPEN' });
    reopenPending.complete();
    expect(component.requests[0].request.status).toBe('OPEN');
    expect(notifications.success).toHaveBeenCalledWith('admin.support.reopened');

    support.reopen.and.returnValue(throwError(() => new Error('fail')));
    component.reopen(component.requests[0]);
    expect(notifications.error).toHaveBeenCalledTimes(2);
    expect(component.sending.has(3)).toBeFalse();
  });
});
