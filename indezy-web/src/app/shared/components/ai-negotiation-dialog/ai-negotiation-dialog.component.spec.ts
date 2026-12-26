import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { ProjectDto, ProjectNote } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { CopyService } from '../../services/copy.service';
import { AiNegotiationDialogComponent } from './ai-negotiation-dialog.component';

describe('AiNegotiationDialogComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let copyService: jasmine.SpyObj<CopyService>;
  let projectService: jasmine.SpyObj<ProjectService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<AiNegotiationDialogComponent, boolean>>;

  const samplePrep = {
    counterOffer: 680,
    walkAway: 620,
    strategy: 'Ancrer haut.',
    arguments: ['Kafka rare', '10 ans Java'],
    marginEuros: 150,
    marginPercent: 20,
    marketMedian: 640
  };

  function create(setup: () => void, includeOptionals = true) {
    ai = jasmine.createSpyObj('AiService', ['negotiation']);
    copyService = jasmine.createSpyObj('CopyService', ['copy']);
    projectService = jasmine.createSpyObj('ProjectService', ['addProjectNote', 'getById', 'update']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    setup();
    TestBed.configureTestingModule({
      imports: [AiNegotiationDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: ai },
        { provide: MAT_DIALOG_DATA, useValue: { projectId: 9 } },
        ...(includeOptionals ? [
          { provide: CopyService, useValue: copyService },
          { provide: ProjectService, useValue: projectService },
          { provide: NotificationService, useValue: notifications },
          { provide: MatDialogRef, useValue: dialogRef }
        ] : [])
      ]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    const fixture = TestBed.createComponent(AiNegotiationDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('prepares the negotiation as it opens', () => {
    const fixture = create(() => ai.negotiation.and.returnValue(of(samplePrep)));
    const element: HTMLElement = fixture.nativeElement;
    expect(ai.negotiation).toHaveBeenCalledWith(9, 'FR');
    expect(element.querySelector('[data-ai-negotiation-counter]')?.textContent).toContain('680');
    expect(element.textContent).toContain('150');
    expect(element.textContent).toContain('Kafka rare');
  });

  it('says why it could not, and leaves out the margin without a client rate', () => {
    const fixture = create(() => ai.negotiation.and.returnValue(throwError(() =>
      new HttpErrorResponse({ status: 409, error: { message: 'AI is not available yet' } }))));
    expect(fixture.componentInstance.errorKey).toBe('ai.errors.unavailable');
    ai.negotiation.and.returnValue(of({ counterOffer: 600, walkAway: 550, strategy: '', arguments: [], marginEuros: null,
      marginPercent: null, marketMedian: 0 }));
    fixture.componentInstance.prepare();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('ai.negotiation.margin');
    expect(fixture.nativeElement.textContent).not.toContain('ai.negotiation.market');
  });

  it('copies formatted negotiation and saves it as a project note (success & error)', () => {
    const fixture = create(() => ai.negotiation.and.returnValue(of(samplePrep)));
    const comp = fixture.componentInstance;

    comp.copy();
    expect(copyService.copy).toHaveBeenCalled();
    const copiedText = copyService.copy.calls.mostRecent().args[0];
    expect(copiedText).toContain('680 €');
    expect(copiedText).toContain('- Kafka rare');

    projectService.addProjectNote.and.returnValue(of({ id: 1, projectId: 9, content: copiedText, createdAt: '2026-04-01' } as ProjectNote));
    comp.keepAsNote();
    expect(projectService.addProjectNote).toHaveBeenCalledWith(9, copiedText);
    expect(notifications.success).toHaveBeenCalledWith('ai.negotiation.kept');
    expect(comp.keeping).toBeFalse();

    projectService.addProjectNote.and.returnValue(throwError(() => new Error('fail')));
    comp.keepAsNote();
    expect(notifications.error).toHaveBeenCalledWith('ai.negotiation.keepError');
    expect(comp.keeping).toBeFalse();
  });

  it('applies counter-offer as askedDailyRate, guards repeat clicks, and passes rateApplied on close', () => {
    const fixture = create(() => ai.negotiation.and.returnValue(of(samplePrep)));
    const comp = fixture.componentInstance;
    const loadedProject = { id: 9, role: 'Architect', askedDailyRate: 600 } as ProjectDto;

    projectService.getById.and.returnValue(throwError(() => new Error('boom')));
    comp.applyCounterOffer();
    expect(notifications.error).toHaveBeenCalledWith('ai.negotiation.rateApplyError');
    expect(comp.rateApplied).toBeFalse();

    projectService.getById.and.returnValue(of(loadedProject));
    projectService.update.and.returnValue(of({ ...loadedProject, askedDailyRate: 680 }));
    comp.applyCounterOffer();
    expect(projectService.update).toHaveBeenCalledWith(9, jasmine.objectContaining({ askedDailyRate: 680 }));
    expect(comp.rateApplied).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('ai.negotiation.rateApplied', undefined, { rate: 680 });

    // Second click is ignored once applied
    projectService.update.calls.reset();
    comp.applyCounterOffer();
    expect(projectService.update).not.toHaveBeenCalled();

    comp.close();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('drafts a counter-offer email using fetched project or falling back on error', () => {
    const fixture = create(() => ai.negotiation.and.returnValue(of(samplePrep)));
    const comp = fixture.componentInstance;

    projectService.getById.and.returnValue(of({ id: 9, role: 'Tech Lead' } as ProjectDto));
    comp.draftCounterOffer();
    expect(dialog.open).toHaveBeenCalled();
    const firstConfig = dialog.open.calls.mostRecent().args[1] as { data: Record<string, unknown> };
    expect(firstConfig.data['role']).toBe('Tech Lead');
    expect(firstConfig.data['draft']).toBeDefined();

    dialog.open.calls.reset();
    projectService.getById.and.returnValue(throwError(() => new Error('404')));
    comp.draftCounterOffer();
    expect(dialog.open).toHaveBeenCalled();
    const fallbackConfig = dialog.open.calls.mostRecent().args[1] as { data: Record<string, unknown> };
    expect(fallbackConfig.data['id']).toBe(9);
  });

  it('handles missing optional services without throwing', () => {
    const fixture = create(() => ai.negotiation.and.returnValue(of(samplePrep)), false);
    const comp = fixture.componentInstance;
    expect(() => comp.copy()).not.toThrow();
    expect(() => comp.keepAsNote()).not.toThrow();
    expect(() => comp.applyCounterOffer()).not.toThrow();
    expect(() => comp.draftCounterOffer()).not.toThrow();
    expect(() => comp.close()).not.toThrow();

    // Without ProjectService, draftCounterOffer opens email composer directly with minimal project id
    TestBed.resetTestingModule();
    ai = jasmine.createSpyObj('AiService', ['negotiation']);
    ai.negotiation.and.returnValue(of(samplePrep));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    TestBed.configureTestingModule({
      imports: [AiNegotiationDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: ai },
        { provide: MAT_DIALOG_DATA, useValue: { projectId: 9 } },
        { provide: ProjectService, useValue: null }
      ]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    const noProjFix = TestBed.createComponent(AiNegotiationDialogComponent);
    noProjFix.detectChanges();
    noProjFix.componentInstance.draftCounterOffer();
    expect(dialog.open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: jasmine.objectContaining({ id: 9 })
    }));
  });

  it('uses EN language, guards concurrent prepare/keep/apply, and formats minimal preparations', () => {
    const pending = new Subject<typeof samplePrep>();
    const fixture = create(() => ai.negotiation.and.returnValue(pending.asObservable()));
    const comp = fixture.componentInstance;
    const translate = TestBed.inject(TranslateService);
    translate.use('en');

    // Concurrent prepare is ignored while in flight
    expect(comp.preparing).toBeTrue();
    comp.prepare();
    expect(ai.negotiation).toHaveBeenCalledTimes(1);

    // Early returns when preparation is null
    comp.keepAsNote();
    comp.applyCounterOffer();
    comp.draftCounterOffer();
    expect(projectService.addProjectNote).not.toHaveBeenCalled();
    expect(dialog.open).not.toHaveBeenCalled();

    // Complete pending request with empty strategy/arguments and zero counterOffer
    pending.next({ ...samplePrep, counterOffer: 0, strategy: '', arguments: [] });
    pending.complete();
    comp.copy();
    const text = copyService.copy.calls.mostRecent().args[0];
    expect(text).toContain('0 €');
    expect(text).not.toContain('ai.negotiation.arguments');
    comp.applyCounterOffer();
    expect(projectService.getById).not.toHaveBeenCalled();

    // Next prepare uses EN
    ai.negotiation.and.returnValue(of(samplePrep));
    comp.prepare();
    expect(ai.negotiation).toHaveBeenCalledWith(9, 'EN');
  });
});
