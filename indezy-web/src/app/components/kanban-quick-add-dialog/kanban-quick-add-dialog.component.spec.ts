import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ReactiveFormsModule, FormBuilder } from '@angular/forms';
import { MatDialogRef, MAT_DIALOG_DATA } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import {
  KanbanQuickAddDialogComponent,
  KanbanQuickAddDialogData
} from './kanban-quick-add-dialog.component';
import { ProjectService } from '../../services/project/project.service';
import { ClientService } from '../../services/client/client.service';
import { NotificationService } from '../../services/notification/notification.service';
import { DAILY_RATE_MAX, ProjectStatus, ProjectDto } from '../../models/project.models';
import { ClientDto } from '../../models/client.models';

describe('KanbanQuickAddDialogComponent', () => {
  let component: KanbanQuickAddDialogComponent;
  let fixture: ComponentFixture<KanbanQuickAddDialogComponent>;
  let mockDialogRef: jasmine.SpyObj<MatDialogRef<KanbanQuickAddDialogComponent>>;
  let mockProjectService: jasmine.SpyObj<ProjectService>;
  let mockClientService: jasmine.SpyObj<ClientService>;
  let mockNotificationService: jasmine.SpyObj<NotificationService>;

  const mockClients: ClientDto[] = [
    { id: 1, companyName: 'Zenith', isFinal: true } as ClientDto,
    { id: 2, companyName: 'Some ESN', isFinal: false } as ClientDto,
    { id: 3, companyName: 'Acme', isFinal: true } as ClientDto
  ];

  const mockData: KanbanQuickAddDialogData = {
    status: ProjectStatus.CONTACT,
    statusLabel: 'Contact',
    freelanceId: 7
  };

  beforeEach(async () => {
    mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    mockProjectService = jasmine.createSpyObj('ProjectService', ['create']);
    mockClientService = jasmine.createSpyObj('ClientService', ['getForCurrentFreelance', 'create']);
    mockNotificationService = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    mockClientService.getForCurrentFreelance.and.returnValue(of(mockClients));

    await TestBed.configureTestingModule({
      imports: [
        KanbanQuickAddDialogComponent,
        ReactiveFormsModule,
        TranslateModule.forRoot()
      ],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        FormBuilder,
        { provide: MatDialogRef, useValue: mockDialogRef },
        { provide: MAT_DIALOG_DATA, useValue: mockData },
        { provide: ProjectService, useValue: mockProjectService },
        { provide: ClientService, useValue: mockClientService },
        { provide: NotificationService, useValue: mockNotificationService }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(KanbanQuickAddDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create and offer the freelance\'s final clients sorted by name', () => {
    expect(component).toBeTruthy();
    expect(mockClientService.getForCurrentFreelance).toHaveBeenCalled();
    expect(component.clients.map(client => client.companyName)).toEqual(['Acme', 'Zenith']);
  });

  it('takes a role as long as the server does', () => {
    component.quickAddForm.patchValue({ role: 'R'.repeat(256), clientId: 1, dailyRate: 550 });
    expect(component.quickAddForm.valid).toBeFalse();
    component.quickAddForm.patchValue({ role: 'R'.repeat(255) });
    expect(component.quickAddForm.valid).toBeTrue();
  });

  it('takes a daily rate between 0 and what the server takes, and says which bound a typing slip crosses', () => {
    const rate = component.quickAddForm.get('dailyRate')!;
    const shown = (selector: string) => (fixture.nativeElement as HTMLElement).querySelector(selector);
    rate.setValue(0);
    rate.markAsTouched();
    fixture.detectChanges();
    expect(rate.valid).toBeTrue();
    rate.setValue(-1);
    fixture.detectChanges();
    expect(shown('[data-quick-add-rate-min]')).not.toBeNull();
    rate.setValue(DAILY_RATE_MAX + 1);
    fixture.detectChanges();
    expect(shown('[data-quick-add-rate-max]')).not.toBeNull();
    rate.setValue(DAILY_RATE_MAX);
    fixture.detectChanges();
    expect(rate.valid).toBeTrue();
    expect(shown('[data-quick-add-rate-max]')).toBeNull();
  });

  it('creates an inline client and submits optional work mode and link', () => {
    mockClientService.create.and.returnValue(of({ id: 12, companyName: 'Direct Corp', isFinal: true, freelanceId: 7 } as ClientDto));
    mockProjectService.create.and.returnValue(of({ id: 101 } as ProjectDto));
    component.toggleInlineClient();
    component.inlineClientName = 'Direct Corp';
    component.saveInlineClient();

    expect(component.quickAddForm.value.clientId).toBe(12);
    component.quickAddForm.patchValue({ role: 'Tech Lead', dailyRate: 0, workMode: 'REMOTE', link: 'https://example.org/job/1' });
    component.onSubmit();

    expect(mockProjectService.create).toHaveBeenCalledWith(jasmine.objectContaining({
      role: 'Tech Lead',
      dailyRate: 0,
      clientId: 12,
      workMode: 'REMOTE',
      link: 'https://example.org/job/1'
    }));
  });

  it('should not submit while the form is invalid', () => {
    component.onSubmit();
    expect(mockProjectService.create).not.toHaveBeenCalled();
  });

  it('should create a project with the column status and close on success', () => {
    mockProjectService.create.and.returnValue(of({ id: 99 } as ProjectDto));
    component.quickAddForm.patchValue({ role: 'Backend Dev', clientId: 1, dailyRate: 550 });

    component.onSubmit();

    expect(mockProjectService.create).toHaveBeenCalledWith({
      role: 'Backend Dev',
      pricingKind: 'REGIE',
      dailyRate: 550,
      fixedBudget: undefined,
      clientId: 1,
      status: ProjectStatus.CONTACT,
      freelanceId: 7
    });
    expect(mockNotificationService.success).toHaveBeenCalledWith('kanban.quickAddSuccess');
    expect(mockDialogRef.close).toHaveBeenCalledWith(true);
  });

  it('supports creating a fixed-price FORFAIT project', () => {
    mockProjectService.create.and.returnValue(of({ id: 100 } as ProjectDto));
    component.quickAddForm.patchValue({ role: 'Audit Architecture', clientId: 1, pricingKind: 'FORFAIT', fixedBudget: 12000 });

    component.onSubmit();

    expect(mockProjectService.create).toHaveBeenCalledWith({
      role: 'Audit Architecture',
      pricingKind: 'FORFAIT',
      dailyRate: 0,
      fixedBudget: 12000,
      clientId: 1,
      status: ProjectStatus.CONTACT,
      freelanceId: 7
    });
  });

  it('should notify and stay open on create error', () => {
    mockProjectService.create.and.returnValue(throwError(() => new Error('boom')));
    component.quickAddForm.patchValue({ role: 'Backend Dev', clientId: 1, dailyRate: 550 });

    component.onSubmit();

    expect(mockNotificationService.error).toHaveBeenCalledWith('kanban.quickAddError');
    expect(component.isSubmitting).toBeFalse();
    expect(mockDialogRef.close).not.toHaveBeenCalled();
  });

  it('should close without creating on cancel', () => {
    component.onCancel();
    expect(mockDialogRef.close).toHaveBeenCalledWith();
    expect(mockProjectService.create).not.toHaveBeenCalled();
  });

  it('handles inline ESN creation, errors, pricing kind switch back to REGIE, middleman, and seasonId', () => {
    // Loading clients error
    mockClientService.getForCurrentFreelance.and.returnValue(throwError(() => new Error('down')));
    component.ngOnInit();
    expect(mockNotificationService.error).toHaveBeenCalledWith('errors.loadingClients');

    // Blank inline client name or in-flight save is ignored
    component.toggleInlineClient();
    component.inlineClientName = '   ';
    component.saveInlineClient();
    expect(mockClientService.create).not.toHaveBeenCalled();

    // Creating an intermediary (isFinal = false) inserts sorted into intermediaries
    mockClientService.create.and.returnValue(of({ id: 15, companyName: 'Alpha ESN', isFinal: false, freelanceId: 7 } as ClientDto));
    component.inlineClientName = ' Alpha ESN ';
    component.inlineClientCity = ' Lyon ';
    component.inlineClientIsFinal = false;
    component.saveInlineClient();
    expect(component.intermediaries.map(i => i.companyName)).toEqual(['Alpha ESN', 'Some ESN']);
    expect(component.addingClient).toBeFalse();

    // Error creating inline client resets inlineClientSaving
    component.toggleInlineClient();
    component.inlineClientName = 'Broken ESN';
    mockClientService.create.and.returnValue(throwError(() => new Error('500')));
    component.saveInlineClient();
    expect(mockNotificationService.error).toHaveBeenCalledWith('errors.creatingClient');
    expect(component.inlineClientSaving).toBeFalse();

    // Switching FORFAIT -> REGIE clears fixedBudget
    component.quickAddForm.patchValue({ pricingKind: 'FORFAIT', fixedBudget: 10000 });
    expect(component.isForfait).toBeTrue();
    component.quickAddForm.patchValue({ pricingKind: 'REGIE' });
    expect(component.isForfait).toBeFalse();
    expect(component.quickAddForm.get('fixedBudget')?.value).toBe('');

    // Submitting with middlemanId, null link, and seasonId includes middleman and seasonId; link trims cleanly
    component.data = { ...mockData, seasonId: 42 };
    mockProjectService.create.and.returnValue(of({ id: 105 } as ProjectDto));
    component.quickAddForm.patchValue({ role: '  Architect  ', clientId: 1, middlemanId: 15, dailyRate: 700, link: null });
    component.onSubmit();
    expect(mockProjectService.create).toHaveBeenCalledWith(jasmine.objectContaining({
      role: 'Architect',
      middlemanId: 15,
      seasonId: 42
    }));
  });
});
