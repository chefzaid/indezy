import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { BehaviorSubject, Observable, Subject, of, throwError } from 'rxjs';
import { ContactDto } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { ProjectService } from '../../../services/project/project.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { ProjectEmailDialogComponent } from '../../projects/project-email/project-email-dialog.component';
import { ContactDetailComponent } from './contact-detail.component';

describe('ContactDetailComponent', () => {
  let contacts: jasmine.SpyObj<ContactService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let navigate: jasmine.Spy;
  let params: BehaviorSubject<Record<string, unknown>>;

  const alice: ContactDto = { id: 3, firstName: 'Alice', lastName: 'Martin', jobTitle: 'Delivery Manager', email: 'alice@acme.fr', phone: '0601',
    clientId: 1, clientName: 'Acme', notes: 'Prefers calls' };

  function create(contact: Observable<ContactDto | null> = of(alice), id = 3): ComponentFixture<ContactDetailComponent> {
    contacts = jasmine.createSpyObj('ContactService', ['getById', 'delete', 'getInteractions', 'getForCurrentFreelance', 'getRelations',
      'personalData', 'erase']);
    contacts.getForCurrentFreelance.and.returnValue(of([]));
    contacts.getRelations.and.returnValue(of([]));
    contacts.getInteractions.and.returnValue(of({ interactions: [], asked: 0, answered: 0 }));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    contacts.getById.and.returnValue(contact as Observable<ContactDto>);
    TestBed.configureTestingModule({
      imports: [ContactDetailComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { params: params = new BehaviorSubject<Record<string, unknown>>(id ? { id } : {}) } },
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ProjectService, useValue: { getByFreelanceId: () => of([]) } }
      ]
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    const fixture = TestBed.createComponent(ContactDetailComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<ContactDetailComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  it('shows the contact asked last when the one before answers after it', () => {
    const fixture = create();
    const before = new Subject<ContactDto>();
    const now = new Subject<ContactDto>();
    contacts.getById.and.returnValues(before, now);

    params.next({ id: 4 });
    params.next({ id: 5 });
    now.next({ ...alice, id: 5, firstName: 'Bea' });
    before.next({ ...alice, id: 4, firstName: 'Chloé' });

    expect(fixture.componentInstance.contact?.firstName).toBe('Bea');
  });

  it('shows the contact with its links, client and notes', () => {
    const fixture = create();

    expect(contacts.getById).toHaveBeenCalledWith(3);
    const page = text(fixture);
    expect(page).toContain('Alice Martin');
    expect(page).toContain('Delivery Manager');
    expect(page).toContain('Acme');
    expect(page).toContain('Prefers calls');
    expect(fixture.nativeElement.querySelector('a[href="mailto:alice@acme.fr"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('a[href="tel:0601"]')).not.toBeNull();
    expect(fixture.componentInstance.isLoading).toBeFalse();
  });

  it('says when the email and phone are unknown', () => {
    const fixture = create(of({ id: 4, firstName: 'Bob', clientId: 1 }));

    expect(text(fixture)).toContain('common.notSpecified');
    expect(fixture.componentInstance.getFullName()).toBe('Bob');
    expect(fixture.nativeElement.querySelector('a[href^="mailto:"]')).toBeNull();
  });

  it('loads nothing without an id', () => {
    const component = create(of(alice), 0).componentInstance;

    expect(contacts.getById).not.toHaveBeenCalled();
    expect(component.getFullName()).toBe('');
    component.onEdit();
    expect(navigate).not.toHaveBeenCalled();
    component.onDelete();
    expect(notifications.error).toHaveBeenCalledWith('errors.missingContactId');
  });

  it('returns to the list when the contact is missing', () => {
    create(of(null));

    expect(notifications.error).toHaveBeenCalledWith('errors.contactNotFound');
    expect(navigate).toHaveBeenCalledWith(['/contacts']);
  });

  it('returns to the list when the contact cannot be loaded', () => {
    spyOn(console, 'error');
    create(throwError(() => ({ status: 404 })));
    expect(notifications.error).toHaveBeenCalledWith('errors.contactNotFound');
    expect(navigate).toHaveBeenCalledWith(['/contacts']);

    TestBed.resetTestingModule();
    const component = create(throwError(() => ({ status: 500 }))).componentInstance;
    expect(notifications.error).toHaveBeenCalledWith('errors.loadingContact');
    expect(component.isLoading).toBeFalse();
  });

  it('goes back through back navigation or edits the contact from the header buttons', () => {
    const fixture = create();
    const back = spyOn(TestBed.inject(BackNavigationService), 'back').and.callThrough();
    const buttons: NodeListOf<HTMLButtonElement> = fixture.nativeElement.querySelectorAll('button');
    const byLabel = (label: string): HTMLButtonElement =>
      Array.from(buttons).find(button => button.textContent!.includes(label))!;
    byLabel('common.back').click();
    expect(back).toHaveBeenCalledWith(['/contacts']);
    expect(navigate).toHaveBeenCalledWith(['/contacts']);
    byLabel('common.edit').click();
    expect(navigate).toHaveBeenCalledWith(['/contacts', 3, 'edit']);
  });

  describe('deleting the contact', () => {
    it('keeps the contact when the deletion is not confirmed', () => {
      const component = create().componentInstance;
      confirm.confirm.and.returnValue(of(false));

      component.onDelete();

      expect(confirm.confirm).toHaveBeenCalledWith({
        messageKey: 'contacts.confirmDelete', messageParams: { name: 'Alice Martin' }, danger: true
      });
      expect(contacts.delete).not.toHaveBeenCalled();
    });

    it('deletes the contact and returns to the list', () => {
      const component = create().componentInstance;
      confirm.confirm.and.returnValue(of(true));
      contacts.delete.and.returnValue(of(undefined));

      component.onDelete();

      expect(contacts.delete).toHaveBeenCalledWith(3);
      expect(notifications.success).toHaveBeenCalledWith('contacts.deleteSuccess');
      expect(navigate).toHaveBeenCalledWith(['/contacts']);
    });

    it('reports a failed deletion', () => {
      spyOn(console, 'error');
      const component = create().componentInstance;
      confirm.confirm.and.returnValue(of(true));
      contacts.delete.and.returnValue(throwError(() => new Error('down')));

      component.onDelete();

      expect(notifications.error).toHaveBeenCalledWith('errors.deletingContact');
      expect(navigate).not.toHaveBeenCalled();
    });
  });

  describe('their data', () => {
    it('shows why their data is kept and downloads it', () => {
      const fixture = create(of({ ...alice, legalBasis: 'CONSENT' }));
      expect(fixture.nativeElement.querySelector('[data-legal-basis]').textContent).toContain('contacts.privacy.bases.CONSENT');
      expect(fixture.nativeElement.querySelector('[data-do-not-contact]')).toBeNull();
      const link = document.createElement('a');
      spyOn(document, 'createElement').and.returnValue(link);
      spyOn(link, 'click');
      contacts.personalData.and.returnValue(of(new Blob(['{}'])));

      (fixture.nativeElement.querySelector('[data-personal-data]') as HTMLButtonElement).click();

      expect(contacts.personalData).toHaveBeenCalledWith(3);
      expect(link.download).toBe('contact-3.json');
      contacts.personalData.and.returnValue(throwError(() => new Error('500')));
      fixture.componentInstance.onPersonalData();
      expect(notifications.error).toHaveBeenCalledWith('contacts.privacy.dataError');
    });

    it('says when the contact was anonymized, under a neutral name', () => {
      const fixture = create(of({ ...alice, firstName: 'Anonymized', lastName: null, anonymizedAt: '2026-10-27T03:45:00' }));
      expect(fixture.componentInstance.getFullName()).toBe('contacts.privacy.anonymized');
      expect(fixture.nativeElement.querySelector('[data-anonymized]').textContent).toContain('contacts.privacy.anonymizedOn');
    });

    it('reads legitimate interest when no basis is given', () => {
      expect(create().nativeElement.querySelector('[data-legal-basis]').textContent).toContain('contacts.privacy.bases.LEGITIMATE_INTEREST');
    });

    it('says when the contact asked not to be contacted', () => {
      expect(create(of({ ...alice, doNotContact: true })).nativeElement.querySelector('[data-do-not-contact]').textContent)
        .toContain('contacts.privacy.doNotContactShown');
    });

    it('erases the contact once confirmed, and says when it cannot', () => {
      const fixture = create();
      confirm.confirm.and.returnValue(of(false));
      (fixture.nativeElement.querySelector('[data-erase-contact]') as HTMLButtonElement).click();
      expect(contacts.erase).not.toHaveBeenCalled();
      expect(confirm.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ messageParams: { name: 'Alice Martin' }, danger: true }));

      confirm.confirm.and.returnValue(of(true));
      contacts.erase.and.returnValue(throwError(() => new Error('500')));
      fixture.componentInstance.onErase();
      expect(notifications.error).toHaveBeenCalledWith('contacts.privacy.eraseError');
      contacts.erase.and.returnValue(of(undefined));
      fixture.componentInstance.onErase();
      expect(contacts.erase).toHaveBeenCalledWith(3);
      expect(notifications.success).toHaveBeenCalledWith('contacts.privacy.erased');
      expect(navigate).toHaveBeenCalledWith(['/contacts']);
    });

    it('opens the email dialog only for active contacts with email, handles 401 silently, and guards missing contact', () => {
      const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
      const fixture = create();
      const component = fixture.componentInstance;
      spyOn(TestBed.inject(MatDialog), 'open').and.callFake(dialog.open);

      component.onSendEmail();
      expect(dialog.open).toHaveBeenCalledWith(ProjectEmailDialogComponent, jasmine.objectContaining({
        data: jasmine.objectContaining({ defaultContactId: 3 })
      }));

      dialog.open.calls.reset();
      component.contact = { ...alice, email: undefined };
      component.onSendEmail();
      component.contact = { ...alice, anonymizedAt: '2026-10-27T03:45:00' };
      component.onSendEmail();
      expect(dialog.open).not.toHaveBeenCalled();

      component.contact = undefined;
      component.onPersonalData();
      component.onErase();
      expect(contacts.personalData).not.toHaveBeenCalled();
      expect(contacts.erase).not.toHaveBeenCalled();

      // 401 leaves the page without navigating away or notifying; loadContact without id is a no-op
      TestBed.resetTestingModule();
      const unauth = create(throwError(() => ({ status: 401 }))).componentInstance;
      expect(unauth.isLoading).toBeFalse();
      expect(notifications.error).not.toHaveBeenCalled();
      expect(navigate).not.toHaveBeenCalled();
      unauth.contactId = undefined;
      (unauth as unknown as { loadContact(): void }).loadContact();
    });
  });
});
