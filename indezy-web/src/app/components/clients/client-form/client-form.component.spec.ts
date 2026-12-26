import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ClientDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ClientService } from '../../../services/client/client.service';
import { Company, CompanyService } from '../../../services/company/company.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ClientFormComponent } from './client-form.component';

describe('ClientFormComponent', () => {
  let clients: jasmine.SpyObj<ClientService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let navigate: jasmine.Spy;
  let directory: jasmine.SpyObj<CompanyService>;

  function create(id?: number, type?: string): ClientFormComponent {
    clients = jasmine.createSpyObj('ClientService', ['getById', 'create', 'update']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    notifications.errorWithAction.and.returnValue(of(undefined));
    directory = jasmine.createSpyObj('CompanyService', ['search']);
    directory.search.and.returnValue(of([]));
    TestBed.configureTestingModule({
      imports: [ClientFormComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: {
          params: of(id ? { id } : {}),
          snapshot: { queryParamMap: convertToParamMap(type ? { type } : {}) }
        } },
        { provide: ClientService, useValue: clients },
        { provide: AuthService, useValue: { getUser: () => ({ id: 7 }) } },
        { provide: NotificationService, useValue: notifications },
        { provide: CompanyService, useValue: directory }
      ]
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate');
    return TestBed.createComponent(ClientFormComponent).componentInstance;
  }

  describe('company lookup', () => {
    const total: Company = { siren: '542051180', name: 'TOTALENERGIES SE', address: '2 PLACE JEAN MILLIER', postalCode: '92400',
      city: 'SAINT-DENIS', nafCode: '70.10Z', legalForm: 'SA', vatNumber: 'FR59542051180', closed: false };

    it('looks the name typed up in the directory, from three characters', fakeAsync(() => {
      const component = create();
      directory.search.and.returnValue(of([total]));
      component.ngOnInit();
      component.clientForm.patchValue({ companyName: 'to' });
      tick(300);
      expect(directory.search).not.toHaveBeenCalled();
      component.clientForm.patchValue({ companyName: ' total ' });
      tick(300);
      expect(directory.search).toHaveBeenCalledWith('total');
      expect(component.companies).toEqual([total]);
    }));

    it('fills the form in from the company picked, without looking it up again', fakeAsync(() => {
      const component = create();
      component.ngOnInit();
      component.pickCompany(total);
      tick(300);
      expect(component.clientForm.value).toEqual(jasmine.objectContaining({ companyName: 'TOTALENERGIES SE', siren: '542051180',
        vatNumber: 'FR59542051180', address: '2 PLACE JEAN MILLIER\n92400 Saint-Denis', city: 'Saint-Denis' }));
      expect(directory.search).not.toHaveBeenCalled();
      expect(component.companies).toEqual([]);

      component.clientForm.patchValue({ address: 'Kept', city: 'Kept', vatNumber: 'FR00000000000' });
      component.pickCompany({ siren: '123456789', name: 'BARE', closed: true });
      expect(component.clientForm.value).toEqual(jasmine.objectContaining({ address: 'Kept', city: 'Kept', vatNumber: 'FR00000000000' }));
    }));

    it('finds nothing when the directory fails', fakeAsync(() => {
      const component = create();
      directory.search.and.returnValue(throwError(() => new Error('down')));
      component.ngOnInit();
      component.clientForm.patchValue({ companyName: 'acme' });
      tick(300);
      expect(component.companies).toEqual([]);
    }));

    it('looks nothing up while editing', fakeAsync(() => {
      const editing = create(9);
      clients.getById.and.returnValue(of({ id: 9, companyName: 'Capgemini', city: 'Paris', isFinal: false, freelanceId: 7 } as ClientDto));
      editing.ngOnInit();
      directory.search.calls.reset();
      editing.clientForm.patchValue({ companyName: 'Capgemini SE' });
      tick(300);
      expect(directory.search).not.toHaveBeenCalled();
    }));
  });

  it('refuses a name or a city longer than the server keeps', () => {
    const component = create(undefined, 'esn');
    component.ngOnInit();
    component.clientForm.patchValue({ companyName: 'A'.repeat(256), city: 'B'.repeat(256) });
    expect(component.clientForm.get('companyName')?.hasError('maxlength')).toBeTrue();
    expect(component.clientForm.get('city')?.hasError('maxlength')).toBeTrue();
    component.onSubmit();
    expect(clients.create).not.toHaveBeenCalled();
  });

  it('creates an ESN with the default activity report template', () => {
    const component = create(undefined, 'esn');
    clients.create.and.returnValue(of({ id: 9 } as ClientDto));
    component.ngOnInit();
    component.clientForm.patchValue({ companyName: ' Capgemini ', city: 'Paris' });

    component.onSubmit();

    expect(clients.create).toHaveBeenCalledWith(jasmine.objectContaining({
      companyName: 'Capgemini', isFinal: false, freelanceId: 7, activityReportTitle: undefined,
      activityReportLayout: 'DAILY_TABLE', activityReportLanguage: 'FR', activityReportShowsLocation: true,
      activityReportFooter: undefined
    }));
    expect(navigate).toHaveBeenCalledWith(['/clients', 9], { replaceUrl: true });
  });

  it('loads and saves the client\'s activity report template', () => {
    const component = create(9);
    clients.getById.and.returnValue(of({
      id: 9, version: 4, companyName: 'Capgemini', city: 'Paris', isFinal: false, freelanceId: 7,
      activityReportTitle: 'Relevé mensuel', activityReportLayout: 'CALENDAR_GRID', activityReportLanguage: 'EN',
      activityReportShowsLocation: false, activityReportFooter: 'Avant le 25'
    } as ClientDto));
    clients.update.and.returnValue(of({ id: 9 } as ClientDto));
    component.ngOnInit();

    expect(component.clientForm.value).toEqual(jasmine.objectContaining({
      activityReportTitle: 'Relevé mensuel', activityReportLayout: 'CALENDAR_GRID', activityReportLanguage: 'EN',
      activityReportShowsLocation: false, activityReportFooter: 'Avant le 25'
    }));
    component.clientForm.patchValue({ activityReportTitle: '  ', activityReportFooter: ' Retour avant le 20 ' });
    component.onSubmit();

    expect(clients.update).toHaveBeenCalledWith(9, jasmine.objectContaining({
      id: 9, version: 4, activityReportTitle: undefined, activityReportLayout: 'CALENDAR_GRID', activityReportShowsLocation: false,
      activityReportFooter: 'Retour avant le 20'
    }));
  });

  it('says the client changed elsewhere since it was opened and offers one-click reload', () => {
    spyOn(console, 'error');
    const component = create(9);
    clients.getById.and.returnValue(of({ id: 9, version: 4, companyName: 'Capgemini', city: 'Paris', isFinal: false, freelanceId: 7 } as ClientDto));
    clients.update.and.returnValue(throwError(() => ({ status: 409 })));
    component.ngOnInit();

    component.onSubmit();

    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    expect(clients.getById).toHaveBeenCalledTimes(2);
  });

  it('defaults the template of a client saved before templates existed', () => {
    const component = create(9);
    clients.getById.and.returnValue(of({ id: 9, companyName: 'Acme', city: 'Lyon', isFinal: true } as ClientDto));
    component.ngOnInit();

    expect(component.clientForm.value).toEqual(jasmine.objectContaining({
      activityReportTitle: '', activityReportLayout: 'DAILY_TABLE', activityReportLanguage: 'FR',
      activityReportShowsLocation: true, activityReportFooter: ''
    }));
  });

  it('refuses a template title or footer over its maximum length', () => {
    const component = create();
    component.clientForm.patchValue({
      companyName: 'Acme', city: 'Lyon', activityReportTitle: 'x'.repeat(121), activityReportFooter: 'x'.repeat(501)
    });
    component.clientForm.markAllAsTouched();

    component.onSubmit();

    expect(clients.create).not.toHaveBeenCalled();
    expect(component.getFieldError('activityReportTitle')).toBe('errors.maxLength');
    expect(component.getFieldError('activityReportFooter')).toBe('errors.maxLength');
  });

  it('saves the client\'s SIREN and VAT number as typed in groups, and refuses malformed ones', () => {
    const component = create(9);
    clients.getById.and.returnValue(of({ id: 9, companyName: 'Acme', city: 'Lyon', isFinal: true, freelanceId: 7,
      siren: '552100554', vatNumber: 'FR40552100554' } as ClientDto));
    clients.update.and.returnValue(of({ id: 9 } as ClientDto));
    component.ngOnInit();
    expect(component.clientForm.value.siren).toBe('552100554');

    component.clientForm.patchValue({ siren: '123 456', vatNumber: '40' });
    component.onSubmit();
    expect(clients.update).not.toHaveBeenCalled();
    expect(component.getFieldError('siren')).toBe('errors.billing.siren');
    expect(component.getFieldError('vatNumber')).toBe('errors.billing.vatNumber');

    component.clientForm.patchValue({ siren: '552 100 554', vatNumber: 'fr 40 552100554' });
    component.onSubmit();
    expect(clients.update).toHaveBeenCalledWith(9, jasmine.objectContaining({ siren: '552100554', vatNumber: 'FR40552100554' }));
  });

  it('reports a failed save', () => {
    const component = create();
    clients.create.and.returnValue(throwError(() => new Error('down')));
    component.clientForm.patchValue({ companyName: 'Acme', city: 'Lyon' });

    component.onSubmit();

    expect(notifications.error).toHaveBeenCalledWith('errors.creatingClient');
    expect(component.isSaving).toBeFalse();
  });

  it('clears the blacklist reason when the client is no longer blacklisted', () => {
    const component = create();
    component.ngOnInit();
    component.clientForm.patchValue({ isBlacklisted: true, blacklistReason: 'Late payments' });

    component.clientForm.patchValue({ isBlacklisted: false });

    expect(component.clientForm.value.blacklistReason).toBe('');
  });

  it('returns to the list when the client cannot be loaded', () => {
    const component = create(9);
    spyOn(console, 'error');
    clients.getById.and.returnValue(throwError(() => ({ status: 404 })));
    component.ngOnInit();

    expect(notifications.error).toHaveBeenCalledWith('errors.clientNotFound');
    expect(navigate).toHaveBeenCalledWith(['/clients']);
    expect(component.isLoading).toBeFalse();
  });

  it('returns to the list when the client asked for is not there', () => {
    const component = create(9);
    clients.getById.and.returnValue(of(null as unknown as ClientDto));
    component.ngOnInit();

    expect(notifications.error).toHaveBeenCalledWith('errors.clientNotFound');
    expect(navigate).toHaveBeenCalledWith(['/clients']);
    expect(component.isLoading).toBeFalse();
  });

  it('saves nothing without a workspace to save the client in', () => {
    const component = create();
    spyOn(TestBed.inject(AuthService), 'getUser').and.returnValue(null);
    component.clientForm.patchValue({ companyName: 'Acme', city: 'Lyon' });

    component.onSubmit();

    expect(clients.create).not.toHaveBeenCalled();
    expect(notifications.error).toHaveBeenCalledWith('errors.creatingClient');
    expect(component.isSaving).toBeFalse();
  });

  it('cancels back to the client being edited, or to the list', () => {
    const editing = create(9);
    clients.getById.and.returnValue(of({ id: 9, companyName: 'Acme', city: 'Lyon', isFinal: true } as ClientDto));
    editing.ngOnInit();
    editing.onCancel();
    expect(navigate).toHaveBeenCalledWith(['/clients', 9], { replaceUrl: true });

    TestBed.resetTestingModule();
    const creating = create();
    creating.onCancel();
    expect(navigate).toHaveBeenCalledWith(['/clients']);
  });

  it('handles unsaved-changes guard, preset name param, 401/500 load errors, edit errors, and full payload fields', fakeAsync(() => {
    // Query param ?name=Acme prefills companyName without triggering company search
    TestBed.resetTestingModule();
    clients = jasmine.createSpyObj('ClientService', ['getById', 'create', 'update']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    directory = jasmine.createSpyObj('CompanyService', ['search']);
    directory.search.and.returnValue(of([]));
    TestBed.configureTestingModule({
      imports: [ClientFormComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: {
          params: of({}),
          snapshot: { queryParamMap: convertToParamMap({ name: '  Acme  ' }) }
        } },
        { provide: ClientService, useValue: clients },
        { provide: AuthService, useValue: { getUser: () => ({ id: 7 }) } },
        { provide: NotificationService, useValue: notifications },
        { provide: CompanyService, useValue: directory }
      ]
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate');
    const preset = TestBed.createComponent(ClientFormComponent).componentInstance;
    preset.ngOnInit();
    expect(preset.clientForm.value.companyName).toBe('Acme');
    preset.clientForm.patchValue({ companyName: null });
    tick(300);
    expect(preset.companies).toEqual([]);

    // Unsaved changes guard & beforeunload
    expect(preset.hasUnsavedChanges()).toBeFalse();
    preset.clientForm.markAsDirty();
    expect(preset.hasUnsavedChanges()).toBeTrue();
    const unload = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    preset.warnBeforeUnload(unload);
    expect(unload.defaultPrevented).toBeTrue();

    // Full payload with address/domain/notes/rating/blacklistReason + saved without id navigates to /clients
    preset.clientForm.patchValue({
      companyName: 'Acme', city: 'Paris', address: ' 1 rue A ', domain: ' Fintech ',
      notes: ' Great ', rating: 5, isBlacklisted: true, blacklistReason: ' Slow pay '
    });
    clients.create.and.returnValue(of({} as ClientDto));
    preset.onSubmit();
    expect(clients.create).toHaveBeenCalledWith(jasmine.objectContaining({
      address: '1 rue A', domain: 'Fintech', notes: 'Great', rating: 5, isBlacklisted: true, blacklistReason: 'Slow pay'
    }));
    expect(navigate).toHaveBeenCalledWith(['/clients'], { replaceUrl: true });
    expect(preset.hasUnsavedChanges()).toBeFalse();

    // Blacklisted client with blank reason sends undefined blacklistReason
    preset.isSaving = false;
    preset.clientForm.patchValue({ isBlacklisted: true, blacklistReason: '   ' });
    preset.onSubmit();
    expect(clients.create).toHaveBeenCalledWith(jasmine.objectContaining({ isBlacklisted: true, blacklistReason: undefined }));

    // 401 load error returns silently; 500 load error notifies loadingClient
    TestBed.resetTestingModule();
    const authErr = create(9);
    clients.getById.and.returnValue(throwError(() => ({ status: 401 })));
    authErr.ngOnInit();
    expect(notifications.error).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();

    spyOn(console, 'error');
    clients.getById.and.returnValue(throwError(() => ({ status: 500 })));
    authErr.ngOnInit();
    expect(notifications.error).toHaveBeenCalledWith('errors.loadingClient');

    // Edit mode non-409 error notifies updatingClient; missing freelanceId in edit mode notifies updatingClient
    clients.getById.and.returnValue(of({ id: 9, companyName: 'Acme', city: 'Lyon', isFinal: true } as ClientDto));
    authErr.ngOnInit();
    clients.update.and.returnValue(throwError(() => ({ status: 500 })));
    authErr.onSubmit();
    expect(notifications.error).toHaveBeenCalledWith('errors.updatingClient');

    spyOn(TestBed.inject(AuthService), 'getUser').and.returnValue(null);
    authErr.onSubmit();
    expect(notifications.error).toHaveBeenCalledWith('errors.updatingClient');
  }));
});
