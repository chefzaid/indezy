import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { AiChatTurn, ProjectNote } from '../../../../models';
import { AiService } from '../../../../services/ai/ai.service';
import { NotificationService } from '../../../../services/notification/notification.service';
import { ProjectService } from '../../../../services/project/project.service';
import { ConfirmDialogService } from '../../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../../shared/services/copy.service';
import { AiChatComponent } from './ai-chat.component';

describe('AiChatComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let copy: jasmine.SpyObj<CopyService>;
  let projects: jasmine.SpyObj<ProjectService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const turns: AiChatTurn[] = [{ id: 1, fromMember: true, text: 'How to prepare?', createdAt: '2026-11-22T10:00:00' },
    { id: 2, fromMember: false, text: '**Bring** three examples.', createdAt: '2026-11-22T10:00:05' }];

  function create(history: AiChatTurn[] = [], withProjectServices = false): ComponentFixture<AiChatComponent> {
    ai = jasmine.createSpyObj('AiService', ['chatHistory', 'ask', 'clearChat']);
    ai.chatHistory.and.returnValue(of(history));
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    copy = jasmine.createSpyObj('CopyService', ['copy']);
    projects = jasmine.createSpyObj('ProjectService', ['addProjectNote']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    const providers: unknown[] = [
      { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
      { provide: AiService, useValue: ai },
      { provide: ConfirmDialogService, useValue: confirm },
      { provide: CopyService, useValue: copy }
    ];
    if (withProjectServices) {
      providers.push({ provide: ProjectService, useValue: projects }, { provide: NotificationService, useValue: notifications });
    }
    TestBed.configureTestingModule({
      imports: [AiChatComponent, TranslateModule.forRoot()],
      providers
    });
    const fixture = TestBed.createComponent(AiChatComponent);
    fixture.componentInstance.projectId = 42;
    fixture.componentInstance.ngOnChanges();
    fixture.detectChanges();
    return fixture;
  }

  it('opens on a conversation already started and asks the next question', () => {
    const fixture = create(turns);
    const component = fixture.componentInstance;
    expect(component.open).toBeTrue();
    expect(fixture.nativeElement.querySelectorAll('[data-ai-chat-turn]').length).toBe(2);
    ai.ask.and.returnValue(of([...turns, { id: 3, fromMember: true, text: 'And the rate?', createdAt: '' }]));
    component.question.setValue(' And the rate? ');
    component.ask();
    expect(ai.ask).toHaveBeenCalledWith(42, 'And the rate?');
    expect(component.turns.length).toBe(3);
    expect(component.question.value).toBe('');
  });

  it('starts afresh for another opportunity shown in its place, the question typed left out', () => {
    const fixture = create(turns);
    const component = fixture.componentInstance;
    component.question.setValue('And the rate?');
    component.ngOnChanges();
    expect(component.question.value).toBe('And the rate?');

    ai.chatHistory.and.returnValue(of([]));
    component.projectId = 43;
    component.ngOnChanges();
    expect(component.question.value).toBe('');
    expect(component.turns).toEqual([]);
    expect(component.open).toBeFalse();
    expect(ai.chatHistory).toHaveBeenCalledWith(43);
  });

  it('starts closed, suggests questions, says why one failed and clears once confirmed', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    expect(component.open).toBeFalse();
    component.open = true;
    component.suggest('interview');
    ai.ask.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'AI is not available yet' } })));
    component.ask();
    expect(component.errorKey).toBe('ai.errors.unavailable');
    expect(component.question.value).toBe('ai.chat.suggestions.interview');
    component.turns = turns;
    confirm.confirm.and.returnValue(of(true));
    ai.clearChat.and.returnValue(of(undefined));
    component.clear();
    expect(ai.clearChat).toHaveBeenCalledWith(42);
    expect(component.turns).toEqual([]);
    // Not cleared: the conversation stays, and it is said.
    component.turns = turns;
    ai.clearChat.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.clear();
    expect(component.turns).toEqual(turns);
    expect(component.errorKey).toBe('ai.chat.clearError');
  });

  it('renders assistant replies as markdown, copies them, and submits on Ctrl+Enter', () => {
    const fixture = create(turns);
    const component = fixture.componentInstance;
    const strong = fixture.nativeElement.querySelector('[data-ai-chat-turn="ai"] strong');
    expect(strong?.textContent).toBe('Bring');

    const copyBtn = fixture.nativeElement.querySelector('[data-ai-chat-copy]') as HTMLButtonElement;
    copyBtn.click();
    expect(copy.copy).toHaveBeenCalledWith('**Bring** three examples.', 'ai.chat.copied');

    ai.ask.and.returnValue(of(turns));
    component.question.setValue('Next question');
    const event = new KeyboardEvent('keydown', { key: 'Enter', ctrlKey: true });
    component.onShortcut(event);
    expect(ai.ask).toHaveBeenCalledWith(42, 'Next question');
  });

  it('starts chat, guards empty/busy asks, handles chatHistory error, clear cancel, and keepReplyAsNote success/error/guards', () => {
    const fixture = create([], true);
    const component = fixture.componentInstance;
    component.start();
    expect(component.open).toBeTrue();

    // Empty / invalid / busy ask guards
    component.question.setValue('   ');
    component.ask();
    expect(ai.ask).not.toHaveBeenCalled();

    component.question.setValue('Valid?');
    component.asking = true;
    component.ask();
    expect(ai.ask).not.toHaveBeenCalled();
    component.asking = false;

    // Cancelled clear does not call clearChat
    confirm.confirm.and.returnValue(of(false));
    component.clear();
    expect(ai.clearChat).not.toHaveBeenCalled();

    // chatHistory error is swallowed
    ai.chatHistory.and.returnValue(throwError(() => new Error('down')));
    component.ngOnChanges();

    // keepReplyAsNote success + duplicate guard
    projects.addProjectNote.and.returnValue(of({ id: 9, content: turns[1].text } as ProjectNote));
    component.keepReplyAsNote(turns[1]);
    expect(projects.addProjectNote).toHaveBeenCalledWith(42, turns[1].text);
    expect(notifications.success).toHaveBeenCalledWith('ai.chat.kept');
    expect(component.keepingIds.has(turns[1].id)).toBeFalse();

    // Already keeping: no-op
    component.keepingIds.add(turns[1].id);
    projects.addProjectNote.calls.reset();
    component.keepReplyAsNote(turns[1]);
    expect(projects.addProjectNote).not.toHaveBeenCalled();
    component.keepingIds.delete(turns[1].id);

    // keepReplyAsNote error
    projects.addProjectNote.and.returnValue(throwError(() => new Error('fail')));
    component.keepReplyAsNote(turns[1]);
    expect(notifications.error).toHaveBeenCalledWith('ai.chat.keepError');
    expect(component.keepingIds.has(turns[1].id)).toBeFalse();
  });

  it('ignores keepReplyAsNote when ProjectService cannot be resolved', () => {
    const fixture = create(turns, false);
    const injector = (fixture.componentInstance as unknown as { injector: { get: () => unknown } }).injector;
    spyOn(injector, 'get').and.throwError('NullInjectorError');
    expect(() => fixture.componentInstance.keepReplyAsNote(turns[1])).not.toThrow();
    expect(fixture.componentInstance.keepingIds.size).toBe(0);
  });
});
