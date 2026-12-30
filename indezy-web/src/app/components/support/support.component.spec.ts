import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { BehaviorSubject, of, throwError } from 'rxjs';
import { SupportRequest } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { SupportService } from '../../services/support/support.service';
import { SupportComponent } from './support.component';
import { version as APP_VERSION } from '../../../../package.json';

describe('SupportComponent', () => {
  let support: jasmine.SpyObj<SupportService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  const answered: SupportRequest = { id: 1, kind: 'PROBLEM', subject: 'PDF empty', description: 'Blank.', context: null, status: 'CLOSED',
    answer: 'Fixed.', createdAt: '2026-11-22T10:00:00', answeredAt: '2026-11-22T11:00:00Z',
    attachments: [{ id: 5, requestId: 1, fileName: 'capture.jpg', contentType: 'image/jpeg', sizeBytes: 900 }] };

  function create(params: Record<string, string> = {}, fragment: string | null = null) {
    support = jasmine.createSpyObj('SupportService', ['send', 'mine', 'attach', 'file', 'reply', 'resolve']);
    support.mine.and.returnValue(of([answered]));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    const queryParamMap$ = new BehaviorSubject(convertToParamMap(params));
    const fragment$ = new BehaviorSubject<string | null>(fragment);
    TestBed.configureTestingModule({
      imports: [SupportComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: SupportService, useValue: support }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ActivatedRoute, useValue: {
          snapshot: { queryParamMap: convertToParamMap(params), fragment },
          queryParamMap: queryParamMap$.asObservable(),
          fragment: fragment$.asObservable()
        } }]
    });
    const fixture = TestBed.createComponent(SupportComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('lists the requests with their answers and sends a new one with its context', () => {
    const fixture = create({ kind: 'QUESTION', page: '/invoices', error: 'Server error' });
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-support-answer]')?.textContent).toContain('Fixed.');
    const component = fixture.componentInstance;
    expect(component.form.value.kind).toBe('QUESTION');
    expect(component.context).toContain('/invoices');
    expect(component.context).toContain('Server error');
    expect(component.context).toContain(`support.context.version: ${APP_VERSION}`);
    component.send();
    expect(support.send).not.toHaveBeenCalled();

    support.send.and.returnValue(of({ ...answered, id: 2, status: 'OPEN', answer: null }));
    component.form.patchValue({ subject: ' Une question ', description: ' Comment ? ' });
    component.send();
    const sent = support.send.calls.mostRecent().args[0];
    expect(sent.subject).toBe('Une question');
    expect(sent.context).toContain('/invoices');
    expect(component.requests.length).toBe(2);
    expect(notifications.success).toHaveBeenCalledWith('support.sent');

    component.form.patchValue({ subject: 'Sans contexte', description: 'x', sendContext: false });
    component.send();
    expect(support.send.calls.mostRecent().args[0].context).toBeNull();
  });

  it('says why a request was not sent or the requests not loaded', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.form.patchValue({ subject: 'S', description: 'D' });
    support.send.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('support.dailyLimit');
    support.send.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('support.sendError');
    TestBed.resetTestingModule();
    support = jasmine.createSpyObj('SupportService', ['send', 'mine']);
    support.mine.and.returnValue(throwError(() => new Error('down')));
    TestBed.configureTestingModule({
      imports: [SupportComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: SupportService, useValue: support }, { provide: NotificationService, useValue: notifications }]
    });
    TestBed.createComponent(SupportComponent).detectChanges();
    expect(notifications.error).toHaveBeenCalledWith('support.loadError');
  });

  it('sends up to three screenshots or PDFs after the request, keeping it when one is refused', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const input = document.createElement('input');
    input.type = 'file';
    const chosen = new DataTransfer();
    const png = new File(['png'], 'capture.png', { type: 'image/png' });
    const pdf = new File(['%PDF'], 'trace.pdf', { type: 'application/pdf' });
    chosen.items.add(png);
    chosen.items.add(new File(['x'], 'notes.txt', { type: 'text/plain' }));
    chosen.items.add(pdf);
    input.files = chosen.files;
    component.choose({ target: input } as unknown as Event);
    expect(component.files).toEqual([png, pdf]);
    expect(notifications.error).toHaveBeenCalledWith('support.fileRefused', 6000, { name: 'notes.txt' });
    const more = new DataTransfer();
    ['a.png', 'b.png'].forEach(name => more.items.add(new File(['png'], name, { type: 'image/png' })));
    input.files = more.files;
    component.choose({ target: input } as unknown as Event);
    expect(component.files.map(file => file.name)).toEqual(['capture.png', 'trace.pdf', 'a.png']);
    expect(notifications.error).toHaveBeenCalledWith('support.filesMax', 6000, { max: 3 });
    component.remove(component.files[2]);

    support.send.and.returnValue(of({ ...answered, id: 2, status: 'OPEN', answer: null, attachments: [] }));
    support.attach.and.callFake((_: number, file: File) => file === pdf ? throwError(() => new Error('refused')) :
      of({ id: 6, requestId: 2, fileName: 'capture.jpg', contentType: 'image/jpeg', sizeBytes: 3 }));
    component.form.patchValue({ subject: 'S', description: 'D' });
    component.send();
    expect(support.attach.calls.allArgs()).toEqual([[2, png], [2, pdf]]);
    expect(notifications.error).toHaveBeenCalledWith('support.fileError', 6000, { name: 'trace.pdf' });
    expect(component.requests[0].attachments.map(file => file.fileName)).toEqual(['capture.jpg']);
    expect(component.files).toEqual([]);

    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    support.file.and.returnValue(of(new Blob(['x'])));
    fixture.detectChanges();
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('[data-support-attachment="capture.jpg"]')!.click();
    expect(click).toHaveBeenCalled();
    support.file.and.returnValue(throwError(() => new Error('gone')));
    component.download(answered.attachments[0]);
    expect(notifications.error).toHaveBeenCalledWith('support.downloadError');
  });

  it('tracks unsaved changes, sends follow-up replies, marks requests resolved, and scrolls to fragments', fakeAsync(() => {
    const openReq: SupportRequest = { ...answered, id: 10, status: 'OPEN', answer: null };
    const anchor = document.createElement('div');
    anchor.id = 'mine';
    const scrollSpy = spyOn(anchor, 'scrollIntoView');
    document.body.appendChild(anchor);
    try {
      const fixture = create({}, 'mine');
      const component = fixture.componentInstance;
      component.requests = [openReq, answered];
      tick();
      expect(scrollSpy).toHaveBeenCalled();

      // Unsaved changes + beforeunload warning
      expect(component.hasUnsavedChanges()).toBeFalse();
      component.form.patchValue({ subject: 'Draft' });
      expect(component.hasUnsavedChanges()).toBeTrue();
      const evt = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
      component.warnBeforeUnload(evt);
      expect(evt.defaultPrevented).toBeTrue();

      // Language change refreshes context
      TestBed.inject(TranslateService).use('en');
      expect(component.context).toContain('en');

      // sendReply blank guard, success, and error
      component.sendReply(openReq);
      expect(support.reply).not.toHaveBeenCalled();

      component.replyDrafts[10] = '  Thanks, still reproducing  ';
      support.reply.and.returnValue(of({ ...openReq, answer: 'Thanks, still reproducing' }));
      component.sendReply(openReq);
      expect(support.reply).toHaveBeenCalledWith(10, 'Thanks, still reproducing');
      expect(component.replyDrafts[10]).toBe('');
      expect(notifications.success).toHaveBeenCalledWith('support.replySent');

      component.replyDrafts[10] = 'Retry';
      support.reply.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      component.sendReply({ ...openReq, version: 2 });
      expect(support.reply).toHaveBeenCalledWith(10, 'Retry', 2);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      component.replyDrafts[10] = 'Retry2';
      support.reply.and.returnValue(throwError(() => new Error('down')));
      component.sendReply(openReq);
      expect(notifications.error).toHaveBeenCalledWith('support.replyError');

      // markResolved closed guard, confirm decline, success, 409 reload, and generic error
      component.markResolved(answered);
      expect(support.resolve).not.toHaveBeenCalled();

      confirm.confirm.and.returnValue(of(false));
      component.markResolved(openReq);
      expect(support.resolve).not.toHaveBeenCalled();
      confirm.confirm.and.returnValue(of(true));

      support.resolve.and.returnValue(of({ ...openReq, status: 'CLOSED' }));
      component.markResolved({ ...openReq, version: 3 });
      expect(support.resolve).toHaveBeenCalledWith(10, 3);
      expect(notifications.success).toHaveBeenCalledWith('support.resolvedSuccess');

      support.resolve.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      component.markResolved(openReq);
      expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

      support.resolve.and.returnValue(throwError(() => new Error('down')));
      component.markResolved(openReq);
      expect(notifications.error).toHaveBeenCalledWith('support.resolveError');

      // Guard concurrent send, description/file unsaved checks, empty file rejection, and reduced-motion scroll
      component.form.patchValue({ subject: '', description: 'Only desc' });
      expect(component.hasUnsavedChanges()).toBeTrue();
      component.form.patchValue({ description: '' });
      component.files = [new File(['a'], 'a.png', { type: 'image/png' })];
      expect(component.hasUnsavedChanges()).toBeTrue();
      component.sending = true;
      expect(component.hasUnsavedChanges()).toBeFalse();
      component.send();
      expect(support.send).not.toHaveBeenCalled();
      component.sending = false;
      component.files = [];

      const emptyInput = document.createElement('input');
      emptyInput.type = 'file';
      const dt = new DataTransfer();
      dt.items.add(new File([], 'empty.png', { type: 'image/png' }));
      emptyInput.files = dt.files;
      component.choose({ target: emptyInput } as unknown as Event);
      expect(notifications.error).toHaveBeenCalledWith('support.fileRefused', 6000, { name: 'empty.png' });

      const matchSpy = spyOn(window, 'matchMedia').and.returnValue({ matches: true } as MediaQueryList);
      try {
        (component as unknown as { scrollToFragment(id: string): void }).scrollToFragment('mine');
        tick();
        expect(scrollSpy).toHaveBeenCalledWith({ behavior: 'auto', block: 'start' });
      } finally {
        matchSpy.and.callThrough();
      }

      // Edge guards: undefined query params (empty pageParam falls back to /support), null files list, and resetAfterSubmit without FormGroupDirective
      const priv = component as unknown as {
        pageParam: string | null;
        applyQueryParams(p: unknown): void;
        resetAfterSubmit(d: unknown, v?: unknown): void;
      };
      priv.pageParam = '';
      priv.applyQueryParams(undefined);
      expect(component.context).toContain('/support');
      priv.pageParam = '/offers';
      priv.applyQueryParams(undefined);
      expect(component.context).toContain('/offers');
      component.choose({ target: { files: null, value: '' } } as unknown as Event);
      component.form.patchValue({ subject: 'Temp', description: 'Temp' });
      priv.resetAfterSubmit(undefined, { kind: 'PROBLEM', subject: '', description: '', sendContext: true });
      expect(component.form.value.subject).toBe('');
    } finally {
      anchor.remove();
    }
  }));
});
