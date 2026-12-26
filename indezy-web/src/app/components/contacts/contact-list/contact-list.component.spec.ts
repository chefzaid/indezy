import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, of, throwError } from 'rxjs';
import { ClientDto, ContactDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ClientService } from '../../../services/client/client.service';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ContactListComponent } from './contact-list.component';

describe('ContactListComponent', () => {
  let contacts: jasmine.SpyObj<ContactService>;
  let clients: jasmine.SpyObj<ClientService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let user: { id: number } | null = { id: 7 };
  let navigate: jasmine.Spy;

  const zoe: ContactDto = { id: 1, firstName: 'Zoé', lastName: 'Leroy', jobTitle: 'Engineering Manager', clientId: 2, clientName: 'Zenika',
    email: 'zoe@zenika.fr', phone: '0601', doNotContact: true, notes: '=SUM(A1)\nLine2', lastContactedOn: '2026-10-01' };
  const alice: ContactDto = { id: 2, firstName: 'Alice', lastName: 'Martin', clientId: 1, clientName: 'Acme' };
  const bob: ContactDto = { id: 3, firstName: 'Bob', clientId: 1, clientName: 'Acme', anonymizedAt: '2026-09-01T10:00:00' };

  function create(contactList: Observable<ContactDto[]> = of([zoe, alice, bob]),
                  clientList: Observable<ClientDto[]> = of([
                    { id: 2, companyName: 'Zenika', city: 'Paris', isFinal: false },
                    { id: 1, companyName: 'Acme', city: 'Lyon', isFinal: true }
                  ]),
                  initialParams: Record<string, string> = {}): ComponentFixture<ContactListComponent> {
    contacts = jasmine.createSpyObj('ContactService', ['getForCurrentFreelance', 'delete', 'deleteAll', 'importForFreelance']);
    clients = jasmine.createSpyObj('ClientService', ['getForCurrentFreelance']);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    contacts.getForCurrentFreelance.and.returnValue(contactList);
    clients.getForCurrentFreelance.and.returnValue(clientList);
    TestBed.configureTestingModule({
      imports: [ContactListComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ContactService, useValue: contacts },
        { provide: ClientService, useValue: clients },
        { provide: AuthService, useValue: { getUser: () => user } },
        { provide: MatDialog, useValue: dialog },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(initialParams) } } },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    const fixture = TestBed.createComponent(ContactListComponent);
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => {
    user = { id: 7 };
  });

  function text(fixture: ComponentFixture<ContactListComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  function names(component: ContactListComponent): string[] {
    return component.filteredContacts.map(contact => component.getFullName(contact));
  }

  it('names an anonymized contact as such', () => {
    const component = create().componentInstance;
    expect(component.getFullName({ ...alice, firstName: 'Anonymized', lastName: null, anonymizedAt: '2026-10-27T03:45:00' }))
      .toBe('contacts.privacy.anonymized');
  });

  it('says how long ago each contact was last contacted', () => {
    const day = new Date();
    day.setDate(day.getDate() - 14);
    const twoWeeksAgo = `${day.getFullYear()}-${String(day.getMonth() + 1).padStart(2, '0')}-${String(day.getDate()).padStart(2, '0')}`;
    const fixture = create(of([{ ...zoe, lastContactedOn: twoWeeksAgo }, alice]));

    const cells = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('td.mat-column-lastContact'))
      .map(cell => cell.textContent!.trim());
    expect(cells).toEqual(['—', '2 weeks ago']);
    expect(fixture.componentInstance.lastContact(alice)).toBe('');
  });

  it('lists the contacts by name with their links and client', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    expect(names(component)).toEqual(['Alice Martin', 'contacts.privacy.anonymized', 'Zoé Leroy']);
    expect(component.clients.map(c => c.companyName)).toEqual(['Acme', 'Zenika']);
    expect(component.isLoading).toBeFalse();
    const page = text(fixture);
    expect(page).toContain('Zoé Leroy');
    expect(page).toContain('Engineering Manager');
    expect(page).toContain('Zenika');
    expect(component.displayedColumns).toContain('jobTitle');
    expect(fixture.nativeElement.querySelector('a.email-link').getAttribute('href')).toBe('mailto:zoe@zenika.fr');
    expect(fixture.nativeElement.querySelector('a.phone-link').getAttribute('href')).toBe('tel:0601');
    expect(fixture.nativeElement.querySelector('a.row-link[href="/contacts/1"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('a.row-link[href="/clients/2"]')).not.toBeNull();
    // The count a screen reader hears as the filters narrow the list.
    expect(fixture.nativeElement.querySelector('[role="status"]').textContent).toContain('contacts.resultsCount');
  });

  it('reports contacts that cannot be loaded', () => {
    spyOn(console, 'error');
    const component = create(throwError(() => new Error('down'))).componentInstance;

    expect(notifications.error).toHaveBeenCalledWith('errors.loadingContacts');
    expect(component.isLoading).toBeFalse();
  });

  it('keeps working without the client filter when clients cannot be loaded', () => {
    const consoleError = spyOn(console, 'error');
    const component = create(undefined, throwError(() => new Error('down'))).componentInstance;

    expect(component.clients).toEqual([]);
    expect(consoleError).toHaveBeenCalled();
    expect(notifications.error).not.toHaveBeenCalled();
  });

  it('invites to add a first contact when there is none', () => {
    const fixture = create(of([]));

    expect(text(fixture)).toContain('contacts.addFirstContact');
    (fixture.nativeElement.querySelector('.no-data button') as HTMLButtonElement).click();
    expect(navigate).toHaveBeenCalledWith(['/contacts/new'], {});
  });

  it('searches names, emails and clients after a short pause', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onSearchChange(' ZENIKA ');
    expect(names(component).length).toBe(3);
    tick(200);
    expect(names(component)).toEqual(['Zoé Leroy']);
    expect(component.hasActiveFilters()).toBeTrue();

    component.onSearchChange('engineering');
    tick(200);
    expect(names(component)).toEqual(['Zoé Leroy']);

    component.onSearchChange('nobody');
    tick(200);
    expect(text(fixture)).toContain('contacts.noMatchingContacts');

    component.clearFilters();
    expect(names(component).length).toBe(3);
    expect(component.hasActiveFilters()).toBeFalse();
  }));

  it('filters by client and creates a contact for it', () => {
    const component = create().componentInstance;

    component.selectedClient = 1;
    component.onClientFilterChange();

    expect(names(component)).toEqual(['Alice Martin', 'contacts.privacy.anonymized']);
    expect(component.hasActiveFilters()).toBeTrue();
    component.onCreate();
    expect(navigate).toHaveBeenCalledWith(['/contacts/new'], { queryParams: { clientId: 1 } });
  });

  it('opens or edits a contact', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    (fixture.nativeElement.querySelector('tr.contact-row') as HTMLElement).click();
    expect(navigate).toHaveBeenCalledWith(['/contacts', 2]);
    component.onEdit(zoe);
    expect(navigate).toHaveBeenCalledWith(['/contacts', 1, 'edit']);
  });

  describe('deleting a contact', () => {
    it('refuses a contact without id', () => {
      const component = create().componentInstance;

      component.onDelete({ ...alice, id: undefined });

      expect(notifications.error).toHaveBeenCalledWith('errors.missingContactId');
      expect(confirm.confirm).not.toHaveBeenCalled();
    });

    it('keeps the contact when the deletion is not confirmed', () => {
      const component = create().componentInstance;
      confirm.confirm.and.returnValue(of(false));

      component.onDelete(alice);

      expect(confirm.confirm).toHaveBeenCalledWith({
        messageKey: 'contacts.confirmDelete', messageParams: { name: 'Alice Martin' }, danger: true
      });
      expect(contacts.delete).not.toHaveBeenCalled();
    });

    it('deletes the contact and reloads the list', () => {
      const component = create().componentInstance;
      confirm.confirm.and.returnValue(of(true));
      contacts.delete.and.returnValue(of(undefined));
      contacts.getForCurrentFreelance.and.returnValue(of([bob]));

      component.onDelete(alice);

      expect(contacts.delete).toHaveBeenCalledWith(2);
      expect(notifications.success).toHaveBeenCalledWith('contacts.deleteSuccess');
      expect(names(component)).toEqual(['contacts.privacy.anonymized']);
    });

    it('reports a failed deletion', () => {
      spyOn(console, 'error');
      const component = create().componentInstance;
      confirm.confirm.and.returnValue(of(true));
      contacts.delete.and.returnValue(throwError(() => new Error('down')));

      component.onDelete(alice);

      expect(notifications.error).toHaveBeenCalledWith('errors.deletingContact');
    });
  });

  it('deletes the picked contacts once confirmed', () => {
    const fixture = create();
    const element = fixture.nativeElement as HTMLElement;
    contacts.deleteAll.and.returnValue(of({ deleted: 1, kept: 0 }));
    confirm.confirm.and.returnValue(of(true));

    element.querySelector<HTMLInputElement>('td.select-cell input')!.click();
    fixture.detectChanges();
    (element.querySelector('app-list-selection-bar .delete-selection') as HTMLButtonElement).click();

    expect(contacts.deleteAll).toHaveBeenCalledWith([2]);
    expect(notifications.success).toHaveBeenCalledWith('contacts.bulkDeletedOne', 5000, { deleted: 1, kept: 0 });
    expect(navigate).not.toHaveBeenCalled();
  });

  it('restores URL state, filters by status, sorts, paginates, and exports CSV & vCard', () => {
    const component = create(undefined, undefined, {
      q: 'zoe', client: '2', status: 'doNotContact', sort: 'lastContact', page: '2', size: '10'
    }).componentInstance;

    expect(component.searchQuery).toBe('zoe');
    expect(component.selectedClient).toBe(2);
    expect(component.statusFilter).toBe('doNotContact');
    expect(component.sortBy).toBe('lastContact');
    expect(component.pageSize).toBe(10);
    expect(component.pageIndex).toBe(0);

    component.clearFilters();
    component.statusFilter = 'doNotContact';
    component.onStatusFilterChange();
    expect(component.filteredContacts.map(c => c.id)).toEqual([1]);

    component.statusFilter = 'anonymized';
    component.onStatusFilterChange();
    expect(component.filteredContacts.map(c => c.id)).toEqual([3]);

    component.statusFilter = 'neverContacted';
    component.onStatusFilterChange();
    expect(component.filteredContacts.map(c => c.id)).toEqual([2, 3]);

    component.clearFilters();
    component.sortBy = 'client';
    component.onSortChange();
    expect(component.filteredContacts.map(c => c.id)).toEqual([2, 3, 1]);

    component.sortBy = 'lastContact';
    component.onSortChange();
    expect(component.filteredContacts[0].id).toBe(1);

    component.onPageChange({ pageIndex: 1, pageSize: 2, length: 3 });
    expect(component.pagedContacts.length).toBe(1);

    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    component.exportCsv();
    expect(link.download).toBe('contacts.csv');
    component.exportVcard();
    expect(link.download).toBe('contacts.vcf');
  });

  it('imports contacts via dialog (string & options payloads) and handles errors and bulk delete outcomes', () => {
    const component = create().componentInstance;
    user = null;
    component.onImport();
    expect(dialog.open).not.toHaveBeenCalled();

    user = { id: 7 };
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);
    component.onImport();
    expect(contacts.importForFreelance).not.toHaveBeenCalled();

    dialog.open.and.returnValue({ afterClosed: () => of('firstName,email\nA,a@b.c') } as MatDialogRef<unknown>);
    contacts.importForFreelance.and.returnValue(of({ total: 1, imported: 1, skipped: 0 }));
    component.onImport();
    expect(contacts.importForFreelance).toHaveBeenCalledWith(7, 'firstName,email\nA,a@b.c', null, undefined, undefined);
    expect(notifications.success).toHaveBeenCalledWith('contacts.import.result', 4500, { imported: 1, skipped: 0 });

    component.selectedClient = 2;
    dialog.open.and.returnValue({ afterClosed: () => of({ content: 'csv', newClientsFinal: false, defaultCity: 'Lyon' }) } as MatDialogRef<unknown>);
    contacts.importForFreelance.and.returnValue(throwError(() => ({ status: 400 })));
    component.onImport();
    expect(contacts.importForFreelance).toHaveBeenCalledWith(7, 'csv', 2, false, 'Lyon');
    expect(notifications.error).toHaveBeenCalledWith('contacts.import.tooMany');

    contacts.importForFreelance.and.returnValue(throwError(() => ({ status: 500 })));
    component.onImport();
    expect(notifications.error).toHaveBeenCalledWith('contacts.import.error');

    // Bulk delete cancel, partial kept, and error
    component.selection.toggle(1);
    confirm.confirm.and.returnValue(of(false));
    component.deleteSelected();
    expect(contacts.deleteAll).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    contacts.deleteAll.and.returnValue(of({ deleted: 1, kept: 2 }));
    component.deleteSelected();
    expect(notifications.success).toHaveBeenCalledWith('contacts.bulkDeletedSomeKept', 5000, { deleted: 1, kept: 2 });

    component.selection.toggle(1);
    contacts.deleteAll.and.returnValue(throwError(() => new Error('down')));
    component.deleteSelected();
    expect(notifications.error).toHaveBeenCalledWith('contacts.bulkDeleteError');
    expect(component.deletingSelection).toBeFalse();

    // Empty selection or in-flight deleteSelected() is a safe no-op
    contacts.deleteAll.calls.reset();
    component.selection.clear();
    component.deleteSelected();
    component.selection.toggle(1);
    component.deletingSelection = true;
    component.deleteSelected();
    expect(contacts.deleteAll).not.toHaveBeenCalled();
  });

  it('handles missing route, invalid query params, tie-break sorting, and minimal CSV/vCard export', () => {
    const bare: ContactDto = { id: 10, firstName: 'Clara', lastName: null, clientId: 1, clientName: undefined, lastContactedOn: undefined };
    const twin: ContactDto = { id: 11, firstName: 'Benoît', lastName: null, clientId: 1, clientName: undefined, lastContactedOn: undefined };
    const nameless: ContactDto = {
      id: 12, firstName: undefined as unknown as string, lastName: null, clientId: 1, clientName: undefined,
      lastContactedOn: undefined, doNotContact: true
    };
    const component = create(of([bare, twin]), undefined, {
      client: 'not-a-number', status: 'bogus', sort: 'client', page: '-1', size: '999'
    }).componentInstance;

    expect(component.selectedClient).toBe('');
    expect(component.statusFilter).toBe('all');
    expect(component.sortBy).toBe('client');
    expect(component.pageIndex).toBe(0);
    expect(component.pageSize).toBe(20);
    // Equal missing clientName tie-breaks by full name
    expect(component.filteredContacts.map(c => c.id)).toEqual([11, 10]);

    // Equal missing lastContactedOn tie-breaks by full name
    component.sortBy = 'lastContact';
    component.onSortChange();
    expect(component.filteredContacts.map(c => c.id)).toEqual([11, 10]);

    component.filteredContacts = [bare, twin, nameless];

    const link = document.createElement('a');
    const createEl = spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    component.exportCsv();
    component.exportVcard();
    expect(link.click).toHaveBeenCalledTimes(2);
    createEl.and.callThrough();

    // Optional ActivatedRoute absent
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [ContactListComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ContactService, useValue: contacts },
        { provide: ClientService, useValue: clients },
        { provide: AuthService, useValue: { getUser: () => user } },
        { provide: MatDialog, useValue: dialog },
        { provide: ActivatedRoute, useValue: null },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });
    const noRoute = TestBed.createComponent(ContactListComponent);
    noRoute.detectChanges();
    noRoute.componentInstance.onSortChange();
    expect(noRoute.componentInstance.sortBy).toBe('name');
  });
});
