import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslateModule } from '@ngx-translate/core';
import { of, Subject, throwError } from 'rxjs';
import { EmailTemplate } from '../../../models';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { EmailTemplatesSettingsComponent } from './email-templates-settings.component';

describe('EmailTemplatesSettingsComponent', () => {
  let templates: jasmine.SpyObj<EmailTemplateService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  const relaunch: EmailTemplate = { id: 1, name: 'Relance', subject: 'Suivi', body: 'Bonjour {{firstName}}' };
  const announce: EmailTemplate = { id: 2, name: 'Annonce', subject: 'Dispo', body: 'Bonjour' };

  function create(list = of([relaunch, announce])): ComponentFixture<EmailTemplatesSettingsComponent> {
    templates = jasmine.createSpyObj('EmailTemplateService', ['list', 'create', 'update', 'delete']);
    templates.list.and.returnValue(list);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    notifications.errorWithAction.and.returnValue(of(undefined));
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({
      imports: [EmailTemplatesSettingsComponent, TranslateModule.forRoot()],
      providers: [
        { provide: EmailTemplateService, useValue: templates },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }
      ]
    });
    const fixture = TestBed.createComponent(EmailTemplatesSettingsComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<EmailTemplatesSettingsComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  it('lists the templates by name and says when there are none or they cannot be loaded', () => {
    const fixture = create();
    expect(fixture.componentInstance.templates.map(t => t.name)).toEqual(['Annonce', 'Relance']);
    expect(text(fixture)).toContain('RelanceSuivi');

    TestBed.resetTestingModule();
    expect(text(create(of([])))).toContain('emails.settings.none');
    TestBed.resetTestingModule();
    create(throwError(() => new Error('down')));
    expect(notifications.error).toHaveBeenCalledWith('emails.settings.loadError');
  });

  it('writes a new template with variables and saves it', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    templates.create.and.returnValue(of({ id: 3, name: 'Proposition', subject: 'TJM', body: 'Mon TJM : {{rate}}' }));

    component.add();
    fixture.detectChanges();
    expect(component.hasUnsavedChanges()).toBeFalse();
    component.form.patchValue({ name: 'Proposition', subject: 'TJM', body: 'Mon TJM : ' });
    component.form.markAsDirty();
    // Written and not saved, leaving the profile asks first.
    expect(component.hasUnsavedChanges()).toBeTrue();
    (fixture.nativeElement.querySelectorAll('button.variable')[4] as HTMLElement).click();
    expect(component.form.value.body).toBe('Mon TJM : {{rate}}');
    component.save();
    expect(component.hasUnsavedChanges()).toBeFalse();

    expect(templates.create).toHaveBeenCalledWith({ name: 'Proposition', subject: 'TJM', body: 'Mon TJM : {{rate}}' });
    expect(component.editing).toBeNull();
    expect(component.templates.map(t => t.name)).toEqual(['Annonce', 'Proposition', 'Relance']);
    expect(notifications.success).toHaveBeenCalledWith('emails.settings.saved');
  });

  it('changes a template, or cancels', () => {
    const component = create().componentInstance;
    templates.update.and.returnValue(of({ ...relaunch, subject: 'Relance mission' }));

    component.edit(relaunch);
    expect(component.form.value).toEqual({ name: 'Relance', subject: 'Suivi', body: 'Bonjour {{firstName}}' });
    component.form.patchValue({ subject: 'Relance mission' });
    component.save();
    expect(templates.update).toHaveBeenCalledWith(1, { name: 'Relance', subject: 'Relance mission', body: 'Bonjour {{firstName}}' });
    expect(component.templates.find(t => t.id === 1)!.subject).toBe('Relance mission');

    component.edit(announce);
    component.cancel();
    expect(component.editing).toBeNull();
  });

  it('marks a taken name, reports other refusals and saves once at a time', () => {
    const component = create().componentInstance;
    component.add();
    component.form.patchValue({ name: 'Relance', subject: 'x', body: 'y' });
    templates.create.and.returnValues(
      throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'An email template is already named "Relance"' } })),
      throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'A workspace keeps at most 50 email templates' } })),
      throwError(() => new HttpErrorResponse({ status: 500 })),
      new Subject<EmailTemplate>());

    component.save();
    expect(component.form.get('name')!.hasError('taken')).toBeTrue();
    component.form.get('name')!.setValue('Autre');
    component.save();
    component.save();
    expect(notifications.error.calls.allArgs()).toEqual([['emails.settings.limit'], ['emails.settings.saveError']]);
    component.save();
    component.save();
    expect(templates.create).toHaveBeenCalledTimes(4);

    component.cancel();
    component.save();
    expect(templates.create).toHaveBeenCalledTimes(4);
  });

  it('deletes a template once confirmed', () => {
    const component = create().componentInstance;
    confirm.confirm.and.returnValues(of(false), of(true), of(true));
    templates.delete.and.returnValues(of(undefined), throwError(() => new Error('down')));

    component.remove(relaunch);
    component.remove(relaunch);
    component.remove(announce);

    expect(templates.delete.calls.allArgs()).toEqual([[1], [2]]);
    expect(component.templates.map(t => t.id)).toEqual([2]);
    expect(notifications.error).toHaveBeenCalledWith('emails.settings.deleteError');
  });

  it('clones built-ins, inserts variables into subject/body with live preview, and handles optimistic-lock conflicts', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.cloneBuiltIn(component.builtInKeys[0]);
    fixture.detectChanges();
    expect(component.editing).toBe('new');
    expect(component.form.dirty).toBeTrue();

    component.activeField = 'subject';
    component.form.patchValue({ subject: 'Hello ', body: 'Hi {{firstName}} at {{company}}' });
    component.insert('firstName');
    expect(component.form.value.subject).toContain('{{firstName}}');
    expect(component.previewSubject).toContain('Camille');
    expect(component.previewBody).toContain('Alten');

    // Invalid form marks controls touched without calling service
    component.add();
    component.save();
    expect(component.form.get('name')!.touched).toBeTrue();
    expect(templates.create).not.toHaveBeenCalled();

    // Optimistic-lock 409 on update triggers errorWithAction and reloads templates
    const versioned: EmailTemplate = { ...relaunch, version: 3 };
    component.edit(versioned);
    templates.update.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409, error: { message: 'This record changed meanwhile' }
    })));
    const reload$ = new Subject<void>();
    notifications.errorWithAction.and.returnValue(reload$);
    component.save();
    expect(templates.update).toHaveBeenCalledWith(1, jasmine.objectContaining({ version: 3 }));
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    templates.list.calls.reset();
    reload$.next();
    expect(component.editing).toBeNull();
    expect(templates.list).toHaveBeenCalledTimes(1);

    // Null control values & detached/throwing focus element in insert() handled cleanly
    component.add();
    component.form.patchValue({ name: 'N', subject: null, body: null });
    expect(component.previewSubject).toBe('');
    expect(component.previewBody).toBe('');
    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement | null;
    if (textarea) {
      spyOn(textarea, 'focus').and.throwError('detached');
    }
    component.activeField = 'body';
    expect(() => component.insert('rate')).not.toThrow();
    expect(component.form.value.body).toBe('{{rate}}');

    // insert() when input ref is not mounted falls back to appending at current.length
    (component as unknown as { subjectInput?: unknown }).subjectInput = undefined;
    component.activeField = 'subject';
    component.insert('firstName');
    expect(component.form.value.subject).toBe('{{firstName}}');
  });
});
