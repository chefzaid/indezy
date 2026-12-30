import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ContractAnalysisDialogComponent } from './contract-analysis-dialog.component';
import { ContractAnalysisService } from '../../../../services/contract-analysis/contract-analysis.service';
import { NotificationService } from '../../../../services/notification/notification.service';
import { ProjectDto } from '../../../../models';

describe('ContractAnalysisDialogComponent', () => {
  let fixture: ComponentFixture<ContractAnalysisDialogComponent>;
  let component: ContractAnalysisDialogComponent;
  let api: jasmine.SpyObj<ContractAnalysisService>;
  let ref: jasmine.SpyObj<MatDialogRef<ContractAnalysisDialogComponent>>;

  const project = { id: 5, role: 'Architect', version: 2 } as ProjectDto;

  beforeEach(async () => {
    api = jasmine.createSpyObj<ContractAnalysisService>('ContractAnalysisService', ['analyze', 'apply']);
    api.analyze.and.returnValue(of({
      fileName: 'po.pdf',
      aiPowered: false,
      purchaseOrder: { number: 'BC-100', dayCeiling: 60, amountCeiling: 42000, paymentTermDays: 75 },
      nonSolicitationMonths: 18,
      missionEndDate: '2026-12-31',
      findings: [{ point: 'PAYMENT_TERMS', severity: 'RISK', title: '75j LME', explanation: 'Max 60j', quote: '75 jours' }],
      summary: '1 risk found.'
    }));
    api.apply.and.returnValue(of({ project: { ...project, nonSolicitationMonths: 18 } }));
    ref = jasmine.createSpyObj('MatDialogRef', ['close']);

    await TestBed.configureTestingModule({
      imports: [ContractAnalysisDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: ContractAnalysisService, useValue: api },
        { provide: NotificationService, useValue: jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error', 'info']) },
        { provide: MAT_DIALOG_DATA, useValue: { project } },
        { provide: MatDialogRef, useValue: ref }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(ContractAnalysisDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('uploads contract file, shows findings, and applies selected items', () => {
    const file = new File(['%PDF'], 'po.pdf', { type: 'application/pdf' });
    component.onFileSelected({ target: { files: [file] } } as unknown as Event);
    fixture.detectChanges();
    expect(api.analyze).toHaveBeenCalledWith(5, file);
    expect(component.result?.findings.length).toBe(1);

    component.applySelected();
    expect(api.apply).toHaveBeenCalled();
    expect(ref.close).toHaveBeenCalled();
  });

  it('guards empty/concurrent uploads and applies, toggles findings, and reports analyze/apply errors', () => {
    const notifications = TestBed.inject(NotificationService) as jasmine.SpyObj<NotificationService>;

    // Early returns when no file or no result
    component.onFileSelected({ target: { files: [], value: '' } } as unknown as Event);
    component.applySelected();
    expect(api.analyze).not.toHaveBeenCalled();
    expect(api.apply).not.toHaveBeenCalled();

    // Analyze error with custom message and with default fallback
    const file = new File(['%PDF'], 'bad.pdf', { type: 'application/pdf' });
    api.analyze.and.returnValue(throwError(() => ({ error: { message: 'Corrupt PDF' } })));
    component.onFileSelected({ target: { files: [file], value: 'x' } } as unknown as Event);
    expect(component.errorMessage).toBe('Corrupt PDF');
    expect(component.analyzing).toBeFalse();

    api.analyze.and.returnValue(throwError(() => new Error('500')));
    component.onFileSelected({ target: { files: [file], value: 'x' } } as unknown as Event);
    expect(component.errorMessage).toBe('contractAnalysis.analyzeError');

    // Toggle findings off/on & handle apply error
    api.analyze.and.returnValue(of({
      fileName: 'ok.pdf',
      aiPowered: true,
      purchaseOrder: null,
      nonSolicitationMonths: null,
      missionEndDate: null,
      findings: [{ point: 'INTELLECTUAL_PROPERTY', severity: 'OK', title: 'Standard IP', explanation: 'Fine', quote: null }],
      summary: 'All good.'
    }));
    component.onFileSelected({ target: { files: [file], value: 'x' } } as unknown as Event);
    component.toggleFinding(0, false);
    expect(component.selectedFindingIndexes.has(0)).toBeFalse();
    component.toggleFinding(0, true);
    expect(component.selectedFindingIndexes.has(0)).toBeTrue();

    api.apply.and.returnValue(throwError(() => new Error('500')));
    component.applySelected();
    expect(component.applying).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('contractAnalysis.applyError');
  });
});
