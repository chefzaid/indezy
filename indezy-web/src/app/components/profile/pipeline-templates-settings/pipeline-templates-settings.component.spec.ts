import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { PipelineTemplate } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { PipelineTemplateService } from '../../../services/pipeline-template/pipeline-template.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { PipelineTemplatesSettingsComponent } from './pipeline-templates-settings.component';

describe('PipelineTemplatesSettingsComponent', () => {
  let templateService: jasmine.SpyObj<PipelineTemplateService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<PipelineTemplatesSettingsComponent>>;

  const sampleTemplate: PipelineTemplate = {
    id: 1,
    name: 'Standard Tech',
    steps: [
      { title: 'Intro call', checklist: ['Prepare rate', 'Check remote policy'] },
      { title: 'Technical interview', checklist: [] }
    ]
  };

  function create(withDialog = true) {
    templateService = jasmine.createSpyObj('PipelineTemplateService', ['list', 'createFromSteps', 'update', 'delete']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);

    templateService.list.and.returnValue(of([sampleTemplate]));

    TestBed.configureTestingModule({
      imports: [PipelineTemplatesSettingsComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: PipelineTemplateService, useValue: templateService },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        ...(withDialog ? [{ provide: MatDialogRef, useValue: dialogRef }] : [])
      ]
    });

    const fixture = TestBed.createComponent(PipelineTemplatesSettingsComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('loads templates on init and notifies on load failure', () => {
    const fixture = create();
    const comp = fixture.componentInstance;
    expect(comp.templates.length).toBe(1);
    expect(comp.loading).toBeFalse();

    templateService.list.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    comp.load();
    expect(comp.loading).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('steps.templates.loadError');
  });

  it('manages step rows (add, move, remove) and validates canSave', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    comp.startNew();
    expect(comp.editingId).toBe('new');
    expect(comp.formSteps.length).toBe(1);
    expect(comp.canSave()).toBeFalse();

    // Removing the only remaining row is a no-op
    comp.removeStepRow(0);
    expect(comp.formSteps.length).toBe(1);

    comp.formName = 'ESN Fast Track';
    comp.formSteps[0] = { title: 'Screening', checklistText: 'Ask TJM\nCheck client' };
    comp.addStepRow();
    comp.formSteps[1] = { title: 'Client call', checklistText: '  ' };
    expect(comp.canSave()).toBeTrue();

    // Out-of-bounds moves are ignored
    comp.moveStepRow(0, -1);
    comp.moveStepRow(1, 1);
    expect(comp.formSteps.map(s => s.title)).toEqual(['Screening', 'Client call']);

    // Valid move swaps order
    comp.moveStepRow(0, 1);
    expect(comp.formSteps.map(s => s.title)).toEqual(['Client call', 'Screening']);

    comp.removeStepRow(0);
    expect(comp.formSteps.map(s => s.title)).toEqual(['Screening']);
  });

  it('creates a new template and updates an existing one (including empty steps fallback)', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    // Save ignored when not editing or invalid
    comp.save();
    expect(templateService.createFromSteps).not.toHaveBeenCalled();

    comp.startNew();
    comp.formName = '  Quick Hire  ';
    comp.formSteps = [
      { title: '  Call  ', checklistText: 'Item 1\n\n Item 2 ' },
      { title: '   ', checklistText: 'Ignored empty step' }
    ];
    templateService.createFromSteps.and.returnValue(of(sampleTemplate));

    comp.save();
    expect(templateService.createFromSteps).toHaveBeenCalledWith('Quick Hire', [
      { title: 'Call', checklist: ['Item 1', 'Item 2'] }
    ]);
    expect(notifications.success).toHaveBeenCalledWith('steps.templates.saved');
    expect(comp.editingId).toBeNull();

    // Edit template with no steps falls back to one empty row
    comp.startEdit({ id: 2, name: 'Empty', steps: [] });
    expect(comp.formSteps).toEqual([{ title: '', checklistText: '' }]);

    // Edit existing template with steps and save update
    comp.startEdit(sampleTemplate);
    expect(comp.formSteps[0].checklistText).toBe('Prepare rate\nCheck remote policy');
    templateService.update.and.returnValue(of(sampleTemplate));
    comp.save();
    expect(templateService.update).toHaveBeenCalledWith(1, 'Standard Tech', [
      { title: 'Intro call', checklist: ['Prepare rate', 'Check remote policy'] },
      { title: 'Technical interview', checklist: [] }
    ]);
  });

  it('maps 409 limit, 409 nameTaken, and generic save errors', () => {
    const fixture = create();
    const comp = fixture.componentInstance;
    comp.startNew();
    comp.formName = 'Dup';
    comp.formSteps = [{ title: 'Step 1', checklistText: '' }];

    templateService.createFromSteps.and.returnValue(
      throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Maximum of 50 templates reached' } }))
    );
    comp.save();
    expect(notifications.error).toHaveBeenCalledWith('steps.templates.limit');

    templateService.createFromSteps.and.returnValue(
      throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Duplicate name' } }))
    );
    comp.save();
    expect(notifications.error).toHaveBeenCalledWith('steps.templates.nameTaken');

    templateService.createFromSteps.and.returnValue(
      throwError(() => new HttpErrorResponse({ status: 500 }))
    );
    comp.save();
    expect(notifications.error).toHaveBeenCalledWith('steps.templates.saveError');
  });

  it('deletes a template only when confirmed, cancels active edit, and closes dialog', () => {
    const fixture = create(true);
    const comp = fixture.componentInstance;

    // Cancelled confirmation does nothing
    confirmDialog.confirm.and.returnValue(of(false));
    comp.remove(sampleTemplate);
    expect(templateService.delete).not.toHaveBeenCalled();

    // Confirmed deletion error notifies
    confirmDialog.confirm.and.returnValue(of(true));
    templateService.delete.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    comp.remove(sampleTemplate);
    expect(notifications.error).toHaveBeenCalledWith('steps.templates.deleteError');

    // Confirmed deletion while editing that template removes it and clears edit state
    comp.startEdit(sampleTemplate);
    templateService.delete.and.returnValue(of(undefined));
    comp.remove(sampleTemplate);
    expect(comp.templates.length).toBe(0);
    expect(comp.editingId).toBeNull();
    expect(notifications.success).toHaveBeenCalledWith('steps.templates.deleted');

    comp.close();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('handles missing step checklists, empty 409 error payloads, deleting non-edited templates, and embedded mode close', () => {
    const fixture = create(false);
    const comp = fixture.componentInstance;

    comp.startEdit({ id: 9, name: 'NoChecklist', steps: [{ title: 'Call', checklist: undefined as unknown as string[] }] });
    expect(comp.formSteps).toEqual([{ title: 'Call', checklistText: '' }]);

    templateService.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: null })));
    comp.save();
    expect(notifications.error).toHaveBeenCalledWith('steps.templates.nameTaken');

    // Deleting a different template keeps the current edit open
    confirmDialog.confirm.and.returnValue(of(true));
    templateService.delete.and.returnValue(of(undefined));
    comp.remove(sampleTemplate);
    expect(comp.editingId).toBe(9);

    // Embedded mode has no dialogRef
    expect(() => comp.close()).not.toThrow();
  });
});
