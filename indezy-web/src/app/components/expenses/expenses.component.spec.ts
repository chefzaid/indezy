import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';

import en from '../../../assets/i18n/en.json';
import { Expense, ExpenseSummary, ProjectDto, ProjectStatus, UserPreferences } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { ExpenseService } from '../../services/expense/expense.service';
import { RecurringExpenseService } from '../../services/expense/recurring-expense.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { ExpensesComponent } from './expenses.component';
import { ExpenseDialogData } from './expense-dialog/expense-dialog.component';

describe('ExpensesComponent', () => {
  let expenses: jasmine.SpyObj<ExpenseService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let userManagement: jasmine.SpyObj<UserManagementService>;
  const today = new Date();
  const year = today.getFullYear();
  const month = today.getMonth();
  const day = (dayOfMonth: number, monthIndex = month) => `${year}-${String(monthIndex + 1).padStart(2, '0')}-${String(dayOfMonth).padStart(2, '0')}`;
  const train: Expense = { id: 1, spentOn: day(1), label: null, category: 'TRAVEL', amount: 120, vat: 20, vatRate: 20, projectId: 8,
    projectRole: 'Java lead', notes: 'Client meeting', receipt: { id: 5, fileName: 'billet.pdf', contentType: 'application/pdf', sizeBytes: 900 },
    rebillable: true, invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false };
  const laptop: Expense = { id: 2, spentOn: day(1), label: 'Laptop', category: 'EQUIPMENT', amount: 1200, vat: 200, vatRate: 20,
    projectId: null, projectRole: null, notes: null, receipt: null,
    rebillable: false, invoiceId: null, distanceKm: null, vehicleHorsepower: null, vehicleElectric: false };
  const trip: Expense = { id: 4, spentOn: day(1), label: null, category: 'MILEAGE', amount: 254.4, vat: 0, vatRate: 0, projectId: null,
    projectRole: null, notes: null, receipt: null, rebillable: false, invoiceId: null, distanceKm: 400, vehicleHorsepower: 5, vehicleElectric: false };
  const months = Array.from({ length: 12 }, (_, index) => index === month ? 1320 : 0);
  const summary: ExpenseSummary = { year, legalForm: 'SASU', treatment: 'DEDUCTIBLE', total: 1320, vat: 220, deductible: 1100, netCost: 660,
    reversionRate: 60, months, byCategory: { TRAVEL: 120, EQUIPMENT: 1200 }, rebilled: 120 };

  function create(list: Expense[] = [train, laptop], initialMonthParam: string | null = null): ComponentFixture<ExpensesComponent> {
    expenses = jasmine.createSpyObj('ExpenseService', ['list', 'summary', 'create', 'update', 'delete', 'receiptContent', 'report', 'exportCsv']);
    expenses.list.and.returnValue(of(list));
    expenses.summary.and.returnValue(of(summary));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    userManagement = jasmine.createSpyObj('UserManagementService', ['getUserPreferences']);
    userManagement.getUserPreferences.and.returnValue(of({ vehicleHorsepower: 5, vehicleElectric: true } as UserPreferences));
    const queryParamMap$ = new BehaviorSubject(convertToParamMap(initialMonthParam ? { month: initialMonthParam } : {}));
    TestBed.configureTestingModule({
      imports: [ExpensesComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: queryParamMap$.value }, queryParamMap: queryParamMap$.asObservable() } },
        { provide: ExpenseService, useValue: expenses },
        { provide: RecurringExpenseService, useValue: { listRecurring: () => of([]), listForwarded: () => of([]), forwardingAddress: () => of({ enabled: false, address: '' }) } },
        { provide: ProjectService, useValue: { getByFreelanceId: () => of([{ id: 8, role: 'Java lead', status: ProjectStatus.WON },
          { id: 9, role: 'Lead', status: ProjectStatus.CONTACT }] as ProjectDto[]) } },
        { provide: AuthService, useValue: { getUser: () => ({ id: 7 }) } },
        { provide: MatDialog, useValue: dialog },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: NotificationService, useValue: notifications },
        { provide: UserManagementService, useValue: userManagement }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ExpensesComponent);
    fixture.detectChanges();
    (fixture as unknown as { queryParamMap$: BehaviorSubject<ReturnType<typeof convertToParamMap>> }).queryParamMap$ = queryParamMap$;
    return fixture;
  }

  it('shows the month\'s expenses, the year\'s totals by month and category, and what the status changes', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    expect(expenses.list).toHaveBeenCalledWith(year);
    expect(element.querySelector('[data-expense-total]')?.textContent).toContain('1,320.00 €');
    expect(element.querySelector('[data-expense-net-cost]')?.textContent).toContain('660.00 €');
    expect(element.querySelector('[data-expense-treatment="DEDUCTIBLE"]')?.textContent?.replace(/\s+/g, ' '))
      .toContain('lower your taxable profit by 1,100.00 €. Since you keep 60 % of what you earn, they cost you 660.00 € net.');
    // The train rebilled to the client is paid back.
    expect(element.querySelector('[data-expense-rebilled-total]')?.textContent)
      .toContain('120.00 € of them are rebilled to your clients: paid back, they are left out of what they cost you.');
    expect(fixture.componentInstance.categories.map(entry => entry.category)).toEqual(['EQUIPMENT', 'TRAVEL']);
    expect(fixture.componentInstance.barWidth(1320)).toBe(100);
    expect(fixture.componentInstance.barWidth(0)).toBe(0);
    expect(element.querySelectorAll('[data-expense-months] li').length).toBe(12);
    // Without a label, an expense reads as its category; with one, the category follows it.
    const written = element.querySelector('[data-expense="1"]')?.textContent?.replace(/\s+/g, ' ');
    expect(written).toContain('Other travel Java lead');
    expect(written).toContain('of which VAT 20.00 € · Client meeting');
    expect(element.querySelector('[data-expense="2"] .number')?.textContent).toContain('Laptop');
    expect(element.querySelector('[data-expense="2"] .client')?.textContent).toContain('IT hardware');
    expect(element.querySelector('[data-expense="1"] button')?.getAttribute('aria-label')).toContain('Actions for Other travel, ');
    expect(element.querySelector('[data-expense-month-heading]')?.textContent).toContain('€1,320.00 incl. VAT');
    expect(element.querySelector(`[data-expense-show-month="${month}"]`)?.getAttribute('aria-current')).toBe('date');
  });

  it('moves month by month, never past this one, reading another year when it gets there', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    expect(component.isThisMonth).toBeTrue();
    component.changeMonth(1);
    expect(component.month).toBe(month);
    const previousMonthOf = new Date(year, month - 1, 1);
    expenses.list.calls.reset();
    component.changeMonth(-1);
    fixture.detectChanges();
    expect(component.month).toBe(previousMonthOf.getMonth());
    expect(component.year).toBe(previousMonthOf.getFullYear());
    expect(expenses.list.calls.count()).toBe(previousMonthOf.getFullYear() === year ? 0 : 1);
    expect(fixture.nativeElement.querySelector('[data-expense]')).toBeNull();
    const shown = fixture.nativeElement.querySelector('[data-expense-month-value]') as HTMLElement;
    expect(shown.getAttribute('aria-live')).toBe('polite');
    expect(fixture.nativeElement.querySelector('.empty')?.textContent).toContain('No expense report in');

    // A whole year back: the year's expenses and totals are read again.
    expenses.list.and.returnValue(of([]));
    component.changeMonth(-12);
    expect(expenses.list).toHaveBeenCalledWith(previousMonthOf.getFullYear() - 1);
    expect(expenses.summary).toHaveBeenCalledWith(previousMonthOf.getFullYear() - 1);

    // A month of the totals shows it; none after this one.
    component.showMonth(year, month);
    expect(component.isThisMonth).toBeTrue();
    component.showMonth(year + 1, 0);
    expect(component.year).toBe(year);
  });

  it('starts a new expense today in this month, on the first of an earlier one', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const now = new Date();
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);
    component.write();
    expect((dialog.open.calls.mostRecent().args[1] as { data: { spentOn: string } }).data.spentOn).toBe(now.toLocaleDateString('sv'));
    const earlier = new Date(now.getFullYear(), now.getMonth() - 1, 1);
    component.changeMonth(-1);
    component.write();
    expect((dialog.open.calls.mostRecent().args[1] as { data: { spentOn: string } }).data.spentOn).toBe(earlier.toLocaleDateString('sv'));
    component.write(train);
    expect((dialog.open.calls.mostRecent().args[1] as { data: { spentOn?: string } }).data.spentOn).toBeUndefined();
  });

  it('gives the dialog the profile\'s car and the year\'s expenses, for the mileage allowances, and shows their distance', () => {
    const fixture = create([train, laptop, trip]);
    const component = fixture.componentInstance;
    expect(fixture.nativeElement.querySelector('[data-expense="4"] [data-expense-distance-tag]')?.textContent).toContain('400 km');
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as MatDialogRef<unknown>);
    component.write();
    const data = (dialog.open.calls.mostRecent().args[1] as { data: ExpenseDialogData }).data;
    expect(data.car).toEqual({ type: 'CAR', horsepower: 5, electric: true });
    expect(data.yearExpenses?.map(expense => expense.id)).toEqual([1, 2, 4]);
    // Without a car, or when the preferences cannot be read, none: the dialog says to set it.
    userManagement.getUserPreferences.and.returnValue(of({ vehicleHorsepower: null } as UserPreferences));
    component.write();
    expect((dialog.open.calls.mostRecent().args[1] as { data: ExpenseDialogData }).data.car).toBeNull();
    userManagement.getUserPreferences.and.returnValue(throwError(() => new Error('down')));
    component.write();
    expect((dialog.open.calls.mostRecent().args[1] as { data: ExpenseDialogData }).data.car).toBeNull();
  });

  it('adds an expense among the won missions, changes and deletes one', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const earlier = new Date(year, month - 1, 1);
    const draft = { spentOn: earlier.toLocaleDateString('sv'), label: null, category: 'TRAINING', amount: 40, vat: null, vatRate: 20,
      projectId: null, notes: null, receiptId: 6, rebillable: false };
    dialog.open.and.returnValue({ afterClosed: () => of(draft) } as MatDialogRef<unknown>);
    expenses.create.and.returnValue(of({ ...train, id: 3 }));
    component.write();
    expect((dialog.open.calls.mostRecent().args[1] as { data: { projects: ProjectDto[] } }).data.projects.map(project => project.id)).toEqual([8]);
    expect(expenses.create).toHaveBeenCalledWith(draft as never);
    expect(notifications.success).toHaveBeenCalledWith('expenses.created');
    // The month it was written for is shown.
    expect([component.year, component.month]).toEqual([earlier.getFullYear(), earlier.getMonth()]);

    expenses.update.and.returnValue(of(train));
    component.write(train);
    expect(expenses.update).toHaveBeenCalledWith(1, draft as never);

    confirm.confirm.and.returnValue(of(false));
    component.remove(laptop);
    expect(expenses.delete).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    expenses.delete.and.returnValue(of(undefined));
    component.remove(laptop);
    expect(expenses.delete).toHaveBeenCalledWith(2);
    expect(notifications.success).toHaveBeenCalledWith('expenses.deleted');
  });

  it('tells a failure to load or to save', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    expenses.list.and.returnValue(throwError(() => new Error('down')));
    component.changeMonth(-12);
    expect(notifications.error).toHaveBeenCalledWith('expenses.loadError');
    expect(component.loading).toBeFalse();
    // The dialog opens again with what was written and its receipt, closed the second time.
    let opened = 0;
    const receipt = { id: 6, fileName: 'ticket.jpg', contentType: 'image/jpeg', sizeBytes: 300 };
    dialog.open.and.callFake(() => ({ afterClosed: () => of(++opened === 1 ? { label: 'x' } : undefined), componentInstance: { receipt } }) as never);
    expenses.create.and.returnValue(throwError(() => new Error('down')));
    component.write();
    expect(notifications.error).toHaveBeenCalledWith('expenses.saveError');
    expect(dialog.open).toHaveBeenCalledTimes(2);
    expect((dialog.open.calls.mostRecent().args[1] as { data: { draft: unknown } }).data.draft).toEqual({ label: 'x' });
    expect((dialog.open.calls.mostRecent().args[1] as { data: { receipt: unknown } }).data.receipt).toEqual(receipt);
    expect(expenses.create).toHaveBeenCalledTimes(1);
  });

  it('asks for the legal status while none is set', () => {
    const fixture = create();
    fixture.componentInstance.summary = { ...summary, legalForm: null, treatment: 'RECORDED', deductible: 0, netCost: 1320 };
    fixture.detectChanges();
    const effect: HTMLElement = fixture.nativeElement.querySelector('[data-expense-treatment="RECORDED"]');
    expect(effect.textContent).toContain('No legal status set');
    expect(effect.querySelector('a')?.getAttribute('href')).toBe('/profile?tab=billing');
  });

  it('shows the receipt of an expense, and says which hold none', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    // The laptop, written before receipts were asked, holds none; a mileage allowance needs none.
    expect(element.querySelector('[data-expense="2"] [data-expense-no-receipt]')?.textContent).toContain('no receipt');
    expect(element.querySelector('[data-expense="1"] [data-expense-no-receipt]')).toBeNull();
    expect(component.lacksReceipt({ ...laptop, category: 'MILEAGE' })).toBeFalse();

    expenses.receiptContent.and.returnValue(of(new Blob(['%PDF'])));
    component.viewReceipt(train);
    expect(expenses.receiptContent).toHaveBeenCalledWith(5);
    expect((dialog.open.calls.mostRecent().args[1] as { data: { fileName: string; contentType: string } }).data)
      .toEqual(jasmine.objectContaining({ fileName: 'billet.pdf', contentType: 'application/pdf' }));
    component.viewReceipt(laptop);
    expect(expenses.receiptContent).toHaveBeenCalledTimes(1);
    expenses.receiptContent.and.returnValue(throwError(() => new Error('down')));
    component.viewReceipt(train);
    expect(notifications.error).toHaveBeenCalledWith('expenses.receiptLoadError');
  });

  it('downloads the month\'s expense report in the page\'s language, once at a time, and tells a failure', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    const link = document.createElement('a');
    spyOn(link, 'click');
    const created = spyOn(document, 'createElement').and.callThrough();
    created.withArgs('a').and.returnValue(link);
    expenses.report.and.returnValue(of(new Blob(['%PDF'])));
    // The train went to a mission: the report is the month's, or that mission's alone, named after it.
    expect(element.querySelector('[data-expense-report]')).not.toBeNull();
    expect(component.reportMissions).toEqual([{ id: 8, role: 'Java lead' }]);
    component.downloadReport();
    const label = `${year}-${String(month + 1).padStart(2, '0')}`;
    expect(expenses.report).toHaveBeenCalledWith(year, month + 1, 'EN', undefined);
    expect(link.download).toBe(`expense-report-${label}.pdf`);
    expect(component.isDownloadingReport).toBeFalse();
    component.downloadReport({ id: 8, role: 'Java lead' });
    expect(expenses.report).toHaveBeenCalledWith(year, month + 1, 'EN', 8);
    expect(link.download).toBe(`expense-report-${label}-java-lead.pdf`);
    expenses.report.calls.reset();

    TestBed.inject(TranslateService).use('fr');
    component.downloadReport();
    expect(expenses.report).toHaveBeenCalledWith(year, month + 1, 'FR', undefined);
    expect(link.download).toBe(`note-de-frais-${label}.pdf`);
    component.isDownloadingReport = true;
    component.downloadReport();
    expect(expenses.report).toHaveBeenCalledTimes(1);
    component.isDownloadingReport = false;
    expenses.report.and.returnValue(throwError(() => new Error('down')));
    component.downloadReport();
    expect(notifications.error).toHaveBeenCalledWith('expenses.reportError');
    expect(component.isDownloadingReport).toBeFalse();
  });

  it('offers no expense report for a month without expenses, and the month\'s alone when none went to a mission', () => {
    expect(create([]).nativeElement.querySelector('[data-expense-report]')).toBeNull();
    TestBed.resetTestingModule();
    const fixture = create([laptop]);
    expect(fixture.componentInstance.reportMissions).toEqual([]);
    const link = document.createElement('a');
    spyOn(link, 'click');
    spyOn(document, 'createElement').and.callThrough().withArgs('a').and.returnValue(link);
    expenses.report.and.returnValue(of(new Blob(['%PDF'])));
    (fixture.nativeElement.querySelector('[data-expense-report]') as HTMLButtonElement).click();
    expect(expenses.report).toHaveBeenCalledWith(year, month + 1, 'EN', undefined);
  });

  it('says which expenses are to rebill or rebilled, the rebilled ones locked as invoiced', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-expense="1"] [data-expense-rebillable]')?.textContent).toContain('to rebill');
    expect(element.querySelector('[data-expense="2"] [data-expense-rebillable]')).toBeNull();
    fixture.componentInstance.expenses = [{ ...train, invoiceId: 31 }, laptop];
    fixture.detectChanges();
    expect(element.querySelector('[data-expense="1"] [data-expense-rebilled]')?.textContent).toContain('rebilled');
    (element.querySelector('[data-expense="1"] button[mat-icon-button]') as HTMLButtonElement).click();
    fixture.detectChanges();
    const menu = document.querySelector('.mat-mdc-menu-panel') as HTMLElement;
    expect(menu.querySelector('[data-expense-locked]')?.textContent).toContain('delete its draft');
    expect(menu.textContent).not.toContain('Edit');
  });

  it('honors valid ?month= query parameters on init and updates, ignoring malformed or future values', () => {
    const prevYear = year - 1;
    const fixture = create([], `${prevYear}-06`);
    const component = fixture.componentInstance;
    expect([component.year, component.month]).toEqual([prevYear, 5]);
    expect(expenses.list).toHaveBeenCalledWith(prevYear);

    const qp$ = (fixture as unknown as { queryParamMap$: BehaviorSubject<ReturnType<typeof convertToParamMap>> }).queryParamMap$;
    qp$.next(convertToParamMap({ month: 'bad-value' }));
    expect([component.year, component.month]).toEqual([prevYear, 5]);
    qp$.next(convertToParamMap({ month: `${year + 1}-01` }));
    expect([component.year, component.month]).toEqual([prevYear, 5]);
    qp$.next(convertToParamMap({ month: `${prevYear}-03` }));
    expect([component.year, component.month]).toEqual([prevYear, 2]);
  });

  it('downloads monthly and yearly CSV exports in EN/FR, guards re-entry, and handles errors', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const link = document.createElement('a');
    spyOn(link, 'click');
    spyOn(document, 'createElement').and.callThrough().withArgs('a').and.returnValue(link);
    expenses.exportCsv.and.returnValue(of(new Blob(['date;amount'])));

    component.downloadCsv(false);
    const label = `${year}-${String(month + 1).padStart(2, '0')}`;
    expect(expenses.exportCsv).toHaveBeenCalledWith(year, month + 1, 'EN');
    expect(link.download).toBe(`expenses-${label}.csv`);

    TestBed.inject(TranslateService).use('fr');
    component.downloadCsv(true);
    expect(expenses.exportCsv).toHaveBeenCalledWith(year, null, 'FR');
    expect(link.download).toBe(`depenses-${year}.csv`);

    component.isDownloadingReport = true;
    component.downloadCsv(true);
    expect(expenses.exportCsv).toHaveBeenCalledTimes(2);
    component.isDownloadingReport = false;

    expenses.exportCsv.and.returnValue(throwError(() => new Error('down')));
    component.downloadCsv(false);
    expect(notifications.error).toHaveBeenCalledWith('expenses.reportError');
    expect(component.isDownloadingReport).toBeFalse();
  });

  it('handles 409 optimistic-lock conflict on update with reload action and handles empty barWidth', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.summary = { ...summary, months: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0] };
    expect(component.barWidth(50)).toBe(0);

    const versioned = { ...train, version: 3 };
    const draft = { spentOn: day(1), label: 'Updated', category: 'TRAVEL', amount: 130, vat: 20, vatRate: 20, projectId: 8, notes: null, receiptId: null, rebillable: true };
    dialog.open.and.returnValue({ afterClosed: () => of(draft) } as MatDialogRef<unknown>);
    expenses.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    notifications.errorWithAction.and.returnValue(of(undefined));
    expenses.list.calls.reset();

    component.write(versioned);
    expect(expenses.update).toHaveBeenCalledWith(1, jasmine.objectContaining({ version: 3 }));
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    expect(expenses.list).toHaveBeenCalledTimes(1);
  });

  it('covers null summary/projectRole, invalid/future month params, fallback report filename, and write() guards/errors', () => {
    const component = create().componentInstance;
    const auth = TestBed.inject(AuthService);
    const projects = TestBed.inject(ProjectService);

    // recompute with null summary and expense without projectRole
    component.summary = null;
    component.expenses = [{ ...train, projectId: 12, projectRole: null }];
    component['recompute']();
    expect(component.categories).toEqual([]);
    expect(component.reportMissions).toEqual([{ id: 12, role: '' }]);

    // parseMonthParam rejects out-of-range month and future year/month
    expect(component['parseMonthParam']('2025-00')).toBeNull();
    expect(component['parseMonthParam']('2025-13')).toBeNull();
    expect(component['parseMonthParam'](`${component.thisYear + 1}-01`)).toBeNull();
    const origMonth = component.thisMonth;
    (component as unknown as { thisMonth: number }).thisMonth = 5;
    expect(component['parseMonthParam'](`${component.thisYear}-08`)).toBeNull();
    (component as unknown as { thisMonth: number }).thisMonth = origMonth;

    // downloadReport with non-word mission role falls back to mission.id
    expenses.report.and.returnValue(of(new Blob(['%PDF'])));
    component.downloadReport({ id: 77, role: '!!!' });
    expect(expenses.report).toHaveBeenCalledWith(component.year, component.month + 1, 'EN', 77);

    // write() returns early when no authenticated user or already opening
    const userSpy = spyOn(auth, 'getUser').and.returnValue(null);
    const projectSpy = spyOn(projects, 'getByFreelanceId').and.returnValue(throwError(() => new Error('down')));
    component.write();
    expect(projectSpy).not.toHaveBeenCalled();

    userSpy.and.returnValue({ id: 5 } as ReturnType<AuthService['getUser']>);
    component['openingDialog'] = true;
    component.write();
    expect(projectSpy).not.toHaveBeenCalled();
    component['openingDialog'] = false;

    // write() handles forkJoin load error cleanly
    component.write();
    expect(component['openingDialog']).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('expenses.loadError');
  });
});
