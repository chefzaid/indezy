import { TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subject, isObservable, of, throwError } from 'rxjs';

import { ContactDto, ContactInteraction, Invoice } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import { ClientEmailDialogComponent, ClientEmailDialogData } from './client-email-dialog.component';
import { reminderText } from '../../../components/invoices/payment-reminder/payment-reminder';

describe('ClientEmailDialogComponent', () => {
  const invoice = {
    id: 9, kind: 'INVOICE', number: 'F2026-0007', status: 'ISSUED', overdue: true, clientId: 3, clientName: 'Acme', projectId: 42,
    issueDate: '2026-10-01', dueDate: '2026-10-31', language: 'FR', total: 7800, currency: 'EUR',
    lateFees: { daysLate: 25, amountDue: 7800, rate: 10.5, interest: 56.1, indemnity: 40 }
  } as unknown as Invoice;
  const lea = { id: 11, firstName: 'Léa', lastName: 'Martin', email: 'lea@acme.fr' } as ContactDto;
  let contacts: jasmine.SpyObj<ContactService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ClientEmailDialogComponent>>;
  let clipboard: jasmine.SpyObj<Clipboard>;
  let sent: jasmine.Spy;

  function create(data: Invoice = invoice, found: ContactDto[] | Observable<ContactDto[]> = [lea, { id: 12, firstName: 'Sans', email: null } as ContactDto], available = true,
                  prefer?: RegExp) {
    contacts = jasmine.createSpyObj('ContactService', ['getByClientId', 'emailStatus', 'sendEmail']);
    contacts.getByClientId.and.returnValue(isObservable(found) ? found : of(found));
    contacts.emailStatus.and.returnValue(of({ available, sentToday: 0, dailyMax: 50 }));
    const users = jasmine.createSpyObj('UserManagementService', ['getUserProfile']);
    users.getUserProfile.and.returnValue(of({ firstName: 'Ada', lastName: 'Lovelace' } as UserProfile));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    sent = jasmine.createSpy('sent').and.returnValue(of({ ...data, remindedOn: '2026-11-25' } as Invoice));
    const dialogData: ClientEmailDialogData = { title: 'Relance de paiement de F2026-0007', clientId: data.clientId, projectId: data.projectId,
      language: data.language, write: (firstName, signature) => reminderText(data, firstName, signature), sent, prefer };
    TestBed.configureTestingModule({
      imports: [ClientEmailDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: MAT_DIALOG_DATA, useValue: dialogData },
        { provide: ContactService, useValue: contacts }, { provide: UserManagementService, useValue: users },
        { provide: NotificationService, useValue: notifications }, { provide: MatDialogRef, useValue: dialogRef },
        { provide: Clipboard, useValue: clipboard }]
    });
    const fixture = TestBed.createComponent(ClientEmailDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('writes to the client\'s first contact with an email, and sends it from Indezy with a copy', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    expect(component.contacts.map(contact => contact.id)).toEqual([11]);
    expect(component.form.getRawValue().recipient).toBe(11);
    expect(component.form.getRawValue().body).toContain('Bonjour Léa,');
    expect(component.mailto).toMatch(/^mailto:lea@acme\.fr\?subject=Facture%20F2026-0007/);

    contacts.sendEmail.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Up to 50 emails a day' } })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('emails.send.dailyLimit');
    contacts.sendEmail.and.returnValue(of({} as ContactInteraction));
    component.send();
    expect(contacts.sendEmail).toHaveBeenCalledWith(11, jasmine.objectContaining({ projectId: 42, track: false, copy: true, language: 'FR',
      subject: 'Facture F2026-0007 : paiement en attente' }));
    // Sent: what the caller records, and the dialog closes with its answer.
    expect(sent).toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledWith(jasmine.objectContaining({ id: 9, remindedOn: '2026-11-25' }));
    sent.and.returnValue(of(undefined));
    component.send();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
    dialogRef.close.calls.reset();
    sent.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.send();
    expect(dialogRef.close).toHaveBeenCalledWith('conflict');
    dialogRef.close.calls.reset();
    sent.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.send();
    expect(dialogRef.close).toHaveBeenCalledWith(true);

    clipboard.copy.and.returnValue(true);
    component.copy();
    expect(notifications.success).toHaveBeenCalledWith('emails.copied');
    clipboard.copy.and.returnValue(false);
    component.copy();
    expect(notifications.error).toHaveBeenCalledWith('emails.copyError');
  });

  it('picks first a contact the caller prefers, else the first with an email', () => {
    const compta = { id: 14, firstName: 'Service', lastName: 'Comptabilité', email: 'compta@acme.fr' } as ContactDto;
    const fixture = create(invoice, [lea, compta], true, /compta/i);
    expect(fixture.componentInstance.form.getRawValue().recipient).toBe(14);
  });

  it('says when the client\'s contacts could not be read, rather than that it has none, still letting the email be copied', () => {
    const fixture = create(invoice, throwError(() => new HttpErrorResponse({ status: 500 })));
    const element = fixture.nativeElement as HTMLElement;
    // Read silently: the window says it, not a notice besides.
    expect(contacts.getByClientId).toHaveBeenCalledWith(invoice.clientId, true);
    expect(element.querySelector('[data-client-email-contacts-failed]')).not.toBeNull();
    expect(element.querySelector('[data-client-email-no-contact]')).toBeNull();
    expect(element.querySelector('[data-client-email-copy]')).not.toBeNull();
    expect(fixture.componentInstance.canSend).toBeFalse();
  });

  it('says when the client has no contact to write to, and sends nothing without a recipient or with email off', () => {
    let fixture = create(invoice, []);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-client-email-no-contact]')).not.toBeNull();
    expect(fixture.componentInstance.canSend).toBeFalse();
    fixture.componentInstance.send();
    expect(contacts.sendEmail).not.toHaveBeenCalled();

    TestBed.resetTestingModule();
    fixture = create(invoice, [lea], false);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-client-email-send]')).toBeNull();
    expect(fixture.componentInstance.canSend).toBeFalse();
  });

  it('supports direct contactId loading, custom deliver callback, EN language, dirty draft preservation, and generic errors', () => {
    const contactSvc = jasmine.createSpyObj<ContactService>('ContactService', ['getById', 'getByClientId', 'emailStatus', 'sendEmail']);
    contactSvc.getById.and.returnValue(of(lea));
    contactSvc.emailStatus.and.returnValue(of({ available: true, sentToday: 0, dailyMax: 50 }));
    const users = jasmine.createSpyObj<UserManagementService>('UserManagementService', ['getUserProfile']);
    users.getUserProfile.and.returnValue(throwError(() => new Error('no profile')));
    const notifs = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const ref = jasmine.createSpyObj<MatDialogRef<ClientEmailDialogComponent>>('MatDialogRef', ['close']);
    const deliver = jasmine.createSpy('deliver').and.returnValues(
      throwError(() => new HttpErrorResponse({ status: 500, error: { message: 'boom' } })),
      of(undefined)
    );
    const data: ClientEmailDialogData = {
      title: 'Send Invoice', contactId: 11, projectId: null, language: 'EN',
      write: firstName => ({ subject: `Hi ${firstName ?? ''}`, body: 'Body' }),
      deliver, attachmentHintKey: 'invoices.pdfAttached'
    };
    TestBed.configureTestingModule({
      imports: [ClientEmailDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: ContactService, useValue: contactSvc },
        { provide: UserManagementService, useValue: users },
        { provide: NotificationService, useValue: notifs },
        { provide: MatDialogRef, useValue: ref }
      ]
    });
    const fixture = TestBed.createComponent(ClientEmailDialogComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;
    expect(contactSvc.getById).toHaveBeenCalledWith(11);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-client-email-attachment]')).not.toBeNull();

    // Generic 500 error triggers emails.send.error
    comp.send();
    expect(notifs.error).toHaveBeenCalledWith('emails.send.error');

    // Second attempt succeeds with deliver() and closes with true when data.sent is omitted
    comp.send();
    expect(deliver).toHaveBeenCalledWith(11, { subject: 'Hi Léa', body: 'Body', language: 'EN' });
    expect(ref.close).toHaveBeenCalledWith(true);

    // Direct contactId load failure sets contactsFailed and status fallback handles error
    TestBed.resetTestingModule();
    contactSvc.getById.and.returnValue(throwError(() => new Error('down')));
    contactSvc.emailStatus.and.returnValue(throwError(() => new Error('down')));
    TestBed.configureTestingModule({
      imports: [ClientEmailDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: ContactService, useValue: contactSvc },
        { provide: UserManagementService, useValue: users },
        { provide: NotificationService, useValue: notifs },
        { provide: MatDialogRef, useValue: ref }
      ]
    });
    const failFix = TestBed.createComponent(ClientEmailDialogComponent);
    failFix.detectChanges();
    expect(failFix.componentInstance.contactsFailed).toBeTrue();
    expect(failFix.componentInstance.status).toBeNull();
  });

  it('asks before closing when dirty, preserves edited subject on load, and handles nameless recipient & null error body', () => {
    const backdrop = new Subject<MouseEvent>();
    const closed = new Subject<unknown>();
    const pendingContact = new Subject<ContactDto>();
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(false));
    const contactSvc = jasmine.createSpyObj<ContactService>('ContactService', ['getById', 'emailStatus', 'sendEmail']);
    contactSvc.getById.and.returnValue(pendingContact.asObservable());
    contactSvc.emailStatus.and.returnValue(of({ available: true, sentToday: 0, dailyMax: 50 }));
    const users = jasmine.createSpyObj<UserManagementService>('UserManagementService', ['getUserProfile']);
    users.getUserProfile.and.returnValue(of({ firstName: 'Ada', lastName: 'Lovelace' } as UserProfile));
    const notifs = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const ref = Object.assign(Object.create(MatDialogRef.prototype), {
      close: jasmine.createSpy('close'),
      disableClose: false,
      backdropClick: () => backdrop.asObservable(),
      keydownEvents: () => new Subject<KeyboardEvent>().asObservable(),
      afterClosed: () => closed.asObservable()
    });
    const data: ClientEmailDialogData = {
      title: 'Send', contactId: 22, projectId: null, language: 'FR',
      write: firstName => ({ subject: `Auto ${firstName ?? ''}`, body: 'Body' })
    };
    TestBed.configureTestingModule({
      imports: [ClientEmailDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: ContactService, useValue: contactSvc },
        { provide: UserManagementService, useValue: users },
        { provide: NotificationService, useValue: notifs },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: MatDialogRef, useValue: ref }
      ]
    });
    const fixture = TestBed.createComponent(ClientEmailDialogComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;

    // User edits subject before contacts resolve -> load must not overwrite it
    comp.form.controls.subject.setValue('Custom subject');
    comp.form.controls.subject.markAsDirty();
    pendingContact.next({ id: 22, firstName: undefined, lastName: undefined, email: 'x@y.fr' } as unknown as ContactDto);
    pendingContact.complete();
    expect(comp.form.controls.subject.value).toBe('Custom subject');

    // Dirty backdrop triggers confirm dialog
    backdrop.next(new MouseEvent('click'));
    expect(confirm.confirm).toHaveBeenCalledTimes(1);

    // Null error payload falls back to generic error, and nameless recipient succeeds cleanly
    contactSvc.sendEmail.and.returnValues(
      throwError(() => new HttpErrorResponse({ status: 500, error: null })),
      of({} as ContactInteraction)
    );
    comp.send();
    expect(notifs.error).toHaveBeenCalledWith('emails.send.error');
    comp.send();
    expect(notifs.success).toHaveBeenCalledWith('emails.send.sent', undefined, { name: '' });
    closed.complete();
  });
});
