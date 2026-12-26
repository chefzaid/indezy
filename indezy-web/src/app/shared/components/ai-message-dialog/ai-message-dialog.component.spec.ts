import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Clipboard } from '@angular/cdk/clipboard';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialog } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';

import { AiMessageDraft, ProjectDto } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { AiMessageDialogComponent, AiMessageDialogData } from './ai-message-dialog.component';

describe('AiMessageDialogComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let clipboard: jasmine.SpyObj<Clipboard>;
  let notifications: jasmine.SpyObj<NotificationService>;

  function create(): AiMessageDialogComponent {
    ai = jasmine.createSpyObj('AiService', ['draftMessage']);
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    clipboard.copy.and.returnValue(true);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [AiMessageDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: AiService, useValue: ai },
        { provide: MAT_DIALOG_DATA, useValue: { projectId: 42, kind: 'APPLICATION' } }, { provide: Clipboard, useValue: clipboard },
        { provide: NotificationService, useValue: notifications }]
    });
    const fixture = TestBed.createComponent(AiMessageDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('drafts the message asked, editable, then copies it with its subject', () => {
    const component = create();
    expect(component.form.value.kind).toBe('APPLICATION');
    ai.draftMessage.and.returnValue(of({ subject: 'Mission Java', body: 'Bonjour,\n\nAlice' }));
    component.form.patchValue({ language: 'FR', notes: ' dispo en janvier ' });
    component.write();
    expect(ai.draftMessage).toHaveBeenCalledWith(42, 'APPLICATION', 'FR', 'dispo en janvier');
    expect(component.drafted).toBeTrue();
    component.draft.patchValue({ body: 'Bonjour,\n\nAlice M.' });
    component.copy();
    expect(clipboard.copy).toHaveBeenCalledWith('Mission Java\n\nBonjour,\n\nAlice M.');
    expect(notifications.success).toHaveBeenCalledWith('ai.message.copied');

    // Without a subject, the message alone; refused by the browser, said so, to copy it by hand.
    component.draft.patchValue({ subject: '' });
    clipboard.copy.and.returnValue(false);
    component.copy();
    expect(clipboard.copy).toHaveBeenCalledWith('Bonjour,\n\nAlice M.');
    expect(notifications.error).toHaveBeenCalledWith('common.copyError');
  });

  it('writes once at a time, without notes when none are given', () => {
    const component = create();
    ai.draftMessage.and.returnValue(new Subject<AiMessageDraft>());
    component.form.patchValue({ notes: '   ' });
    component.write();
    component.write();
    expect(ai.draftMessage).toHaveBeenCalledOnceWith(42, 'APPLICATION', jasmine.any(String), null);
    expect(component.writing).toBeTrue();
  });

  it('says why no message could be drafted', () => {
    const component = create();
    ai.draftMessage.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'The AI declined this request' } })));
    component.write();
    expect(component.errorKey).toBe('ai.errors.declined');
    expect(component.drafted).toBeFalse();
    expect(component.writing).toBeFalse();
  });

  it('defaults kind/EN language and opens email composer via snapshot, ProjectService, error fallback, or minimal id', () => {
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    const projects = jasmine.createSpyObj<ProjectService>('ProjectService', ['getById']);

    const build = (data: AiMessageDialogData, withProjects: boolean, withDialog: boolean, lang = 'en'): AiMessageDialogComponent => {
      TestBed.resetTestingModule();
      ai = jasmine.createSpyObj('AiService', ['draftMessage']);
      clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
      notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
      TestBed.configureTestingModule({
        imports: [AiMessageDialogComponent, TranslateModule.forRoot()],
        providers: [
          { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
          { provide: AiService, useValue: ai },
          { provide: MAT_DIALOG_DATA, useValue: data },
          { provide: Clipboard, useValue: clipboard },
          { provide: NotificationService, useValue: notifications },
          { provide: ProjectService, useValue: withProjects ? projects : null }
        ]
      });
      if (withDialog) {
        TestBed.overrideProvider(MatDialog, { useValue: dialog });
      }
      TestBed.inject(TranslateService).use(lang);
      const fixture = TestBed.createComponent(AiMessageDialogComponent);
      fixture.detectChanges();
      return fixture.componentInstance;
    };

    // Without MatDialog, writeFromIndezy is a safe no-op
    const noDialog = build({ projectId: 42 }, false, true, 'fr');
    spyOn(noDialog as unknown as { optionalService(): unknown }, 'optionalService').and.returnValue(null);
    expect(() => noDialog.writeFromIndezy()).not.toThrow();

    // Default FOLLOW_UP + EN language + direct project snapshot
    const snapshot = { id: 42, role: 'Staff Java' } as ProjectDto;
    const withSnap = build({ projectId: 42, project: snapshot }, true, true, 'en');
    expect(withSnap.form.value.kind).toBe('FOLLOW_UP');
    expect(withSnap.form.value.language).toBe('EN');
    withSnap.draft.setValue({ subject: 'Sub', body: 'Body' });
    withSnap.writeFromIndezy();
    expect(dialog.open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: jasmine.objectContaining({ id: 42, role: 'Staff Java', draft: { subject: 'Sub', body: 'Body' } })
    }));

    // Fetches via ProjectService (success & error fallback)
    dialog.open.calls.reset();
    projects.getById.and.returnValue(of({ id: 42, role: 'Fetched' } as ProjectDto));
    const viaService = build({ projectId: 42 }, true, true, 'fr');
    viaService.writeFromIndezy();
    expect(dialog.open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: jasmine.objectContaining({ role: 'Fetched' })
    }));

    dialog.open.calls.reset();
    projects.getById.and.returnValue(throwError(() => new Error('404')));
    viaService.writeFromIndezy();
    expect(dialog.open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: jasmine.objectContaining({ id: 42 })
    }));

    // Without ProjectService falls back to { id }
    dialog.open.calls.reset();
    const noProj = build({ projectId: 42 }, false, true, 'fr');
    noProj.writeFromIndezy();
    expect(dialog.open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: jasmine.objectContaining({ id: 42 })
    }));
  });
});
