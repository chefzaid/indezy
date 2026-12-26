import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import en from '../../../../assets/i18n/en.json';
import { AiFit, ProjectDto, ProjectNote } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { CopyService } from '../../services/copy.service';
import { AiFitDialogComponent } from './ai-fit-dialog.component';

describe('AiFitDialogComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let copyService: jasmine.SpyObj<CopyService>;
  let projectService: jasmine.SpyObj<ProjectService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<AiFitDialogComponent, boolean>>;

  const fit: AiFit = {
    score: 78,
    verdict: 'A good match.',
    pros: ['Java stack'],
    cons: [],
    softCriteria: ['Team size'],
    questions: ['Who leads the team?'],
    rateAdvice: 'Within the market.',
    suggestedRate: 700
  };

  function create(includeOptionals = true): ComponentFixture<AiFitDialogComponent> {
    ai = jasmine.createSpyObj('AiService', ['weigh']);
    copyService = jasmine.createSpyObj('CopyService', ['copy']);
    projectService = jasmine.createSpyObj('ProjectService', ['addProjectNote', 'getById', 'update']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);

    TestBed.configureTestingModule({
      imports: [AiFitDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: ai },
        { provide: MAT_DIALOG_DATA, useValue: { projectId: 42 } },
        ...(includeOptionals ? [
          { provide: CopyService, useValue: copyService },
          { provide: ProjectService, useValue: projectService },
          { provide: NotificationService, useValue: notifications },
          { provide: MatDialogRef, useValue: dialogRef }
        ] : [])
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(AiFitDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('weighs the opportunity with the priorities given and shows each group of points', () => {
    const fixture = create();
    ai.weigh.and.returnValue(of(fit));
    fixture.componentInstance.form.setValue({ priorities: ' Remote first ' });
    fixture.componentInstance.weigh();
    fixture.detectChanges();
    expect(ai.weigh).toHaveBeenCalledWith(42, 'EN', 'Remote first');
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-ai-fit-score]')?.classList).toContain('good');
    expect(element.querySelector('[data-ai-fit-group="pros"]')?.textContent).toContain('Java stack');
    expect(element.querySelector('[data-ai-fit-group="cons"]')).toBeNull();
    expect(element.querySelector('[data-ai-fit-rate]')?.textContent).toContain('Rate to ask: 700 € a day');
    expect(fixture.componentInstance.band(50)).toBe('mixed');
    expect(fixture.componentInstance.band(10)).toBe('poor');
  });

  it('ignores duplicate weigh calls while in flight and handles errors', () => {
    const fixture = create();
    const pending = new Subject<AiFit>();
    ai.weigh.and.returnValue(pending);
    fixture.componentInstance.weigh();
    fixture.componentInstance.weigh();
    expect(ai.weigh).toHaveBeenCalledTimes(1);
    pending.error(new HttpErrorResponse({ status: 503, error: { message: 'The AI service is unavailable for now' } }));
    expect(fixture.componentInstance.errorKey).toBe('ai.errors.failed');
    expect(fixture.componentInstance.weighing).toBeFalse();
  });

  it('copies formatted fit, keeps it as note, applies suggested rate, and closes with rateApplied', () => {
    const fixture = create();
    const comp = fixture.componentInstance;
    ai.weigh.and.returnValue(of(fit));
    comp.weigh();

    comp.copy();
    expect(copyService.copy).toHaveBeenCalled();
    const copiedText = copyService.copy.calls.mostRecent().args[0];
    expect(copiedText).toContain('78/100');
    expect(copiedText).toContain('- Java stack');
    expect(copiedText).toContain('Within the market.');

    projectService.addProjectNote.and.returnValue(of({ id: 1, projectId: 42, content: copiedText, createdAt: '2026-04-01' } as ProjectNote));
    comp.keepAsNote();
    expect(projectService.addProjectNote).toHaveBeenCalledWith(42, copiedText);
    expect(notifications.success).toHaveBeenCalledWith('ai.fit.kept');
    expect(comp.keeping).toBeFalse();

    projectService.addProjectNote.and.returnValue(throwError(() => new Error('fail')));
    comp.keepAsNote();
    expect(notifications.error).toHaveBeenCalledWith('ai.fit.keepError');
    expect(comp.keeping).toBeFalse();

    projectService.getById.and.returnValue(throwError(() => new Error('boom')));
    comp.applySuggestedRate();
    expect(notifications.error).toHaveBeenCalledWith('ai.fit.rateApplyError');
    expect(comp.rateApplied).toBeFalse();

    const loaded = { id: 42, role: 'Lead', askedDailyRate: 620 } as ProjectDto;
    projectService.getById.and.returnValue(of(loaded));
    projectService.update.and.returnValue(of({ ...loaded, askedDailyRate: 700 }));
    comp.applySuggestedRate();
    expect(projectService.update).toHaveBeenCalledWith(42, jasmine.objectContaining({ askedDailyRate: 700 }));
    expect(comp.rateApplied).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('ai.fit.rateApplied', undefined, { rate: 700 });

    // Repeat call guarded once applied
    projectService.update.calls.reset();
    comp.applySuggestedRate();
    expect(projectService.update).not.toHaveBeenCalled();

    // French weigh + empty rateAdvice/suggestedRate formatting + keeping guard
    TestBed.inject(TranslateService).use('fr');
    ai.weigh.and.returnValue(of({ ...fit, rateAdvice: '', suggestedRate: 0 }));
    comp.weigh();
    expect(ai.weigh).toHaveBeenCalledWith(42, 'FR', null);
    comp.copy();
    expect(copyService.copy).toHaveBeenCalledTimes(2);
    comp.keeping = true;
    projectService.addProjectNote.calls.reset();
    comp.keepAsNote();
    expect(projectService.addProjectNote).not.toHaveBeenCalled();

    comp.close();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('handles missing optional services safely', () => {
    const fixture = create(false);
    const comp = fixture.componentInstance;
    expect(() => comp.applySuggestedRate()).not.toThrow();
    ai.weigh.and.returnValue(of({ ...fit, rateAdvice: '', suggestedRate: 0 }));
    comp.weigh();
    expect(() => comp.copy()).not.toThrow();
    expect(() => comp.keepAsNote()).not.toThrow();
    expect(() => comp.applySuggestedRate()).not.toThrow();
    expect(() => comp.close()).not.toThrow();
  });
});
