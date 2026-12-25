import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Observable, Subject, of, throwError } from 'rxjs';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

import en from '../../../../assets/i18n/en.json';
import { AiStatus, UserPreferences } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { AiSettingsComponent } from './ai-settings.component';

describe('AiSettingsComponent', () => {
  // Each removal is confirmed; a test answers no where it says so.
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let ai: jasmine.SpyObj<AiService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let users: jasmine.SpyObj<UserManagementService>;
  const indezy: AiStatus = { available: true, reason: null, ownKey: false, model: null, spentUsd: 0.5, limitUsd: 2,
    models: { POSTING: 'claude-haiku-5-5', FIT: 'claude-opus-5-5' } };

  function create(status: AiStatus = indezy,
                  preferences: Observable<UserPreferences> = of({ theme: 'auto', language: 'en', inactivityDays: 14 })): ComponentFixture<AiSettingsComponent> {
    ai = jasmine.createSpyObj('AiService', ['status', 'setKey', 'removeKey', 'setTaskModels']);
    ai.status.and.returnValue(of(status));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    users = jasmine.createSpyObj('UserManagementService', ['getUserPreferences', 'updateUserPreferences']);
    users.getUserPreferences.and.returnValue(preferences);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [AiSettingsComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications }, { provide: UserManagementService, useValue: users }, { provide: ConfirmDialogService, useValue: confirmDialog }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(AiSettingsComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('shows the allowance used on Indezy\'s key, and sets the member\'s own key', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-ai-allowance]')?.textContent).toContain('This month: $0.50 of $2.00');
    expect(fixture.componentInstance.used).toBe(25);
    const component = fixture.componentInstance;
    expect(component.hasUnsavedChanges()).toBeFalse();
    component.form.patchValue({ apiKey: 'not-a-key' });
    // A key typed and not saved: leaving the profile asks first.
    expect(component.hasUnsavedChanges()).toBeTrue();
    component.saveKey();
    expect(ai.setKey).not.toHaveBeenCalled();
    ai.setKey.and.returnValue(of({ ...indezy, ownKey: true, model: 'claude-haiku-5-5' }));
    component.form.patchValue({ apiKey: ' sk-ant-abc ', model: 'claude-haiku-5-5' });
    component.form.controls.apiKey.setValue('sk-ant-abc');
    component.saveKey();
    expect(ai.setKey).toHaveBeenCalledWith('sk-ant-abc', 'claude-haiku-5-5');
    expect(notifications.success).toHaveBeenCalledWith('ai.settings.keySaved');
    fixture.detectChanges();
    expect(element.querySelector('[data-ai-state="available"]')?.textContent).toContain('your own Anthropic key, with Claude Haiku 5.5');
    expect(component.form.value.apiKey).toBe('');
    expect(component.hasUnsavedChanges()).toBeFalse();
  });

  it('removes the own key, and says why AI is not available', () => {
    const fixture = create({ ...indezy, available: false, reason: 'NO_KEY', spentUsd: 0 });
    expect(fixture.nativeElement.querySelector('[data-ai-state="NO_KEY"]')?.textContent).toContain('not available on this server yet');
    expect(fixture.nativeElement.querySelector('[data-ai-allowance]')).toBeNull();
    const component = fixture.componentInstance;
    ai.removeKey.and.returnValue(of(indezy));
    component.removeKey();
    expect(notifications.success).toHaveBeenCalledWith('ai.settings.keyRemoved');
    ai.setKey.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    component.form.setValue({ apiKey: 'sk-ant-x', model: 'claude-opus-5-5' });
    component.saveKey();
    expect(notifications.error).toHaveBeenCalledWith('ai.settings.keyInvalid');
    expect(component.saving).toBeFalse();
  });

  it('lists the model of each task, and runs each on its own with the member\'s key unless one is chosen', () => {
    const fixture = create();
    const element: HTMLElement = fixture.nativeElement;
    const list = element.querySelector('[data-ai-models]')?.textContent ?? '';
    expect(list).toContain('Reading a posting');
    expect(list).toContain('Claude Haiku 5.5');
    expect(list).not.toContain('Drafting a message');
    expect(fixture.componentInstance.form.value.model).toBeNull();
    ai.setKey.and.returnValue(of({ ...indezy, ownKey: true }));
    fixture.componentInstance.form.controls.apiKey.setValue('sk-ant-abc');
    fixture.componentInstance.saveKey();
    expect(ai.setKey).toHaveBeenCalledWith('sk-ant-abc', null);
    fixture.detectChanges();
    expect(element.querySelector('[data-ai-state]')?.textContent).toContain('each task on its own model');
  });

  it('chooses a model per task with the member\'s own key, and brings the default back', () => {
    const own: AiStatus = { ...indezy, ownKey: true, chosen: { FIT: 'claude-sonnet-5-5' } };
    const fixture = create(own);
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-ai-task-model="POSTING"]')).not.toBeNull();
    ai.setTaskModels.and.returnValue(of({ ...own, chosen: { FIT: 'claude-sonnet-5-5', POSTING: 'claude-opus-5-5' } }));
    fixture.componentInstance.chooseModel('POSTING', 'claude-opus-5-5');
    expect(ai.setTaskModels).toHaveBeenCalledWith({ FIT: 'claude-sonnet-5-5', POSTING: 'claude-opus-5-5' });
    expect(notifications.success).toHaveBeenCalledWith('ai.settings.taskModelSaved');
    fixture.componentInstance.chooseModel('FIT', null);
    expect(ai.setTaskModels).toHaveBeenCalledWith({ POSTING: 'claude-opus-5-5' });

    ai.setTaskModels.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'AI is not available yet' } })));
    fixture.componentInstance.chooseModel('FIT', 'claude-haiku-5-5');
    expect(notifications.error).toHaveBeenCalledWith('ai.errors.unavailable');
    expect(fixture.componentInstance.saving).toBeFalse();
  });

  it('holds the autopilot\'s switch while its change is saved', () => {
    const fixture = create();
    const toggle = () => fixture.nativeElement.querySelector('[data-ai-autopilot-toggle] button') as HTMLButtonElement;
    const answer = new Subject<{ theme: 'auto'; language: 'en'; inactivityDays: number; autopilot: boolean }>();
    users.updateUserPreferences.and.returnValue(answer);

    toggle().click();
    fixture.detectChanges();
    expect(toggle().disabled).toBeTrue();

    answer.next({ theme: 'auto', language: 'en', inactivityDays: 14, autopilot: true });
    answer.complete();
    fixture.detectChanges();
    expect(toggle().disabled).toBeFalse();
    expect(users.updateUserPreferences).toHaveBeenCalledTimes(1);
  });

  it('turns the overnight triage on, off by default, and puts the switch back when it fails', () => {
    const fixture = create();
    const element = fixture.nativeElement as HTMLElement;
    const toggle = () => element.querySelector('[data-ai-autopilot-toggle] button') as HTMLButtonElement;
    expect(toggle().getAttribute('aria-checked')).toBe('false');
    users.updateUserPreferences.and.returnValue(of({ theme: 'auto', language: 'en', inactivityDays: 14, autopilot: true }));
    toggle().click();
    expect(users.updateUserPreferences).toHaveBeenCalledWith({ autopilot: true });
    expect(notifications.success).toHaveBeenCalledWith('ai.settings.autopilotOn');
    users.updateUserPreferences.and.returnValue(throwError(() => new Error('down')));
    toggle().click();
    expect(notifications.error).toHaveBeenCalledWith('ai.settings.autopilotError');
  });

  it('turns the overnight triage off, and leaves the switch unread when the preferences cannot be read', () => {
    let fixture = create(indezy, of({ theme: 'auto', language: 'en', inactivityDays: 14, autopilot: true }));
    expect(fixture.componentInstance.autopilot).toBeTrue();
    users.updateUserPreferences.and.returnValue(of({ theme: 'auto', language: 'en', inactivityDays: 14, autopilot: false }));
    (fixture.nativeElement.querySelector('[data-ai-autopilot-toggle] button') as HTMLButtonElement).click();
    expect(users.updateUserPreferences).toHaveBeenCalledWith({ autopilot: false });
    expect(notifications.success).toHaveBeenCalledWith('ai.settings.autopilotOff');
    expect(fixture.componentInstance.autopilot).toBeFalse();

    TestBed.resetTestingModule();
    fixture = create(indezy, throwError(() => new Error('down')));
    expect(fixture.componentInstance.autopilot).toBeNull();
    expect(notifications.error).not.toHaveBeenCalled();
  });

  it('says why the own key could not be removed, and keeps the form usable', () => {
    const fixture = create({ ...indezy, ownKey: true });
    const component = fixture.componentInstance;
    ai.removeKey.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.removeKey();
    expect(notifications.error).toHaveBeenCalled();
    expect(notifications.success).not.toHaveBeenCalled();
    expect(component.saving).toBeFalse();
  });

  it('handles zero limitUsd, non-400 saveKey errors, cancelled removeKey, and status load error', () => {
    const fixture = create({ ...indezy, limitUsd: 0 });
    const component = fixture.componentInstance;
    expect(component.used).toBe(0);

    // Non-400 saveKey error maps through aiErrorKey
    ai.setKey.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.form.setValue({ apiKey: 'sk-ant-valid', model: null });
    component.saveKey();
    expect(notifications.error).toHaveBeenCalled();

    // Cancelled removeKey does not call ai.removeKey
    confirmDialog.confirm.and.returnValue(of(false));
    component.removeKey();
    expect(ai.removeKey).not.toHaveBeenCalled();

    // Status load error leaves status null silently
    TestBed.resetTestingModule();
    ai = jasmine.createSpyObj('AiService', ['status', 'setKey', 'removeKey', 'setTaskModels']);
    ai.status.and.returnValue(throwError(() => new Error('down')));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    users = jasmine.createSpyObj('UserManagementService', ['getUserPreferences', 'updateUserPreferences']);
    users.getUserPreferences.and.returnValue(of({ theme: 'auto', language: 'en', inactivityDays: 14 }));
    TestBed.configureTestingModule({
      imports: [AiSettingsComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications },
        { provide: UserManagementService, useValue: users },
        { provide: ConfirmDialogService, useValue: confirmDialog }
      ]
    });
    const f2 = TestBed.createComponent(AiSettingsComponent);
    f2.detectChanges();
    expect(f2.componentInstance.status).toBeNull();
    expect(f2.componentInstance.used).toBe(0);

    // chooseModel when status is null falls back to empty chosen map; saveKey without keyForm directive resets form directly
    ai.setTaskModels.and.returnValue(of(indezy));
    f2.componentInstance.chooseModel('POSTING', 'claude-sonnet-5-5');
    expect(ai.setTaskModels).toHaveBeenCalledWith({ POSTING: 'claude-sonnet-5-5' });
    (f2.componentInstance as unknown as { keyForm: undefined }).keyForm = undefined;
    ai.setKey.and.returnValue(of({ ...indezy, ownKey: true }));
    f2.componentInstance.form.setValue({ apiKey: 'sk-ant-valid-direct', model: null });
    f2.componentInstance.saveKey();
    expect(f2.componentInstance.form.controls.apiKey.value).toBe('');
  });
});
