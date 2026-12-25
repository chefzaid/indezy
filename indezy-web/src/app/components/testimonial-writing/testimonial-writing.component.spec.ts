import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { BehaviorSubject, Subject, of, throwError } from 'rxjs';
import { PublicTestimonialRequest } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { TestimonialService } from '../../services/testimonial/testimonial.service';
import { TestimonialWritingComponent } from './testimonial-writing.component';

describe('TestimonialWritingComponent', () => {
  let fixture: ComponentFixture<TestimonialWritingComponent>;
  let testimonials: jasmine.SpyObj<TestimonialService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const open: PublicTestimonialRequest = { freelancerName: 'Alice Martin', recipientName: 'Léa Martin', answered: false };

  function create(fragment: string | null, answer: PublicTestimonialRequest | HttpErrorResponse = open): HTMLElement {
    testimonials = jasmine.createSpyObj('TestimonialService', ['open', 'answer']);
    testimonials.open.and.returnValue(answer instanceof HttpErrorResponse ? throwError(() => answer) : of(answer));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [TestimonialWritingComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: TestimonialService, useValue: testimonials },
        { provide: NotificationService, useValue: notifications }, { provide: ActivatedRoute, useValue: { snapshot: { fragment } } }]
    });
    fixture = TestBed.createComponent(TestimonialWritingComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('says a link without a token or an unknown one is not valid', () => {
    expect(create(null).querySelector('[data-testimonial-invalid]')).not.toBeNull();
    expect(testimonials.open).not.toHaveBeenCalled();
    TestBed.resetTestingModule();
    expect(create('bad', new HttpErrorResponse({ status: 404 })).querySelector('[data-testimonial-invalid]')).not.toBeNull();
  });

  it('says a link that could not be read failed, not that it is invalid, and reads it again on Retry', () => {
    const element = create('token', new HttpErrorResponse({ status: 0 }));
    expect(element.querySelector('[data-testimonial-failed]')).not.toBeNull();
    expect(element.querySelector('[data-testimonial-invalid]')).toBeNull();

    testimonials.open.and.returnValue(of(open));
    element.querySelector<HTMLButtonElement>('[data-testimonial-failed] button')?.click();
    fixture.detectChanges();
    expect(testimonials.open).toHaveBeenCalledTimes(2);
    expect(element.querySelector('[data-testimonial-failed]')).toBeNull();
    expect(element.querySelector('[data-testimonial-invalid]')).toBeNull();
  });

  it('writes the testimonial once its author agrees to be named, then thanks them', () => {
    create(' token ');
    const component = fixture.componentInstance;
    expect(testimonials.open).toHaveBeenCalledWith('token');
    expect(component.form.value.authorName).toBe('Léa Martin');
    component.form.patchValue({ text: 'Un consultant rigoureux et très fiable.' });
    component.send();
    expect(testimonials.answer).not.toHaveBeenCalled();

    testimonials.answer.and.returnValue(of({ ...open, answered: true }));
    component.form.patchValue({ consent: true, authorTitle: ' ' });
    component.send();
    expect(testimonials.answer).toHaveBeenCalledWith('token', { authorName: 'Léa Martin', authorTitle: null,
      text: 'Un consultant rigoureux et très fiable.', consent: true });
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-testimonial-thanks]')).not.toBeNull();
  });

  it('says when the testimonial was already written or could not be sent', () => {
    create('token');
    const component = fixture.componentInstance;
    component.form.patchValue({ text: 'Un consultant rigoureux et très fiable.', consent: true });
    testimonials.answer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('testimonialWriting.alreadyWritten', 5000);
    testimonials.answer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.send();
    expect(notifications.error).toHaveBeenCalledWith('testimonialWriting.sendError', 5000);
    expect(component.isSending).toBeFalse();
  });

  it('tracks fragment changes, guards unsaved changes, and prevents duplicate submission while sending', () => {
    const fragment$ = new BehaviorSubject<string | null>('tok-1');
    testimonials = jasmine.createSpyObj('TestimonialService', ['open', 'answer']);
    testimonials.open.and.returnValue(of({ ...open, authorTitle: 'CTO' }));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [TestimonialWritingComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: TestimonialService, useValue: testimonials },
        { provide: NotificationService, useValue: notifications },
        { provide: ActivatedRoute, useValue: { fragment: fragment$.asObservable(), snapshot: { fragment: 'tok-1' } } }]
    });
    fixture = TestBed.createComponent(TestimonialWritingComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(component.form.value.authorTitle).toBe('CTO');
    // Same fragment re-emitted does not reload
    fragment$.next(' tok-1 ');
    expect(testimonials.open).toHaveBeenCalledTimes(1);

    // Unsaved changes guard & beforeunload hook
    expect(component.hasUnsavedChanges()).toBeFalse();
    component.form.patchValue({ text: 'Un consultant rigoureux et très fiable.', consent: true });
    component.form.markAsDirty();
    expect(component.hasUnsavedChanges()).toBeTrue();
    const unload = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    component.warnBeforeUnload(unload);
    expect(unload.defaultPrevented).toBeTrue();

    // Double-send blocked while request is in flight
    const pending = new Subject<PublicTestimonialRequest>();
    testimonials.answer.and.returnValue(pending.asObservable());
    component.send();
    expect(component.hasUnsavedChanges()).toBeFalse();
    component.send();
    expect(testimonials.answer).toHaveBeenCalledTimes(1);
    pending.next({ ...open, answered: true });
    pending.complete();
    expect(component.hasUnsavedChanges()).toBeFalse();

    // Switching fragment to a new token resets form and reloads; null marks invalid
    testimonials.open.and.returnValue(of({ ...open, recipientName: null as unknown as string, authorTitle: null }));
    fragment$.next('tok-2');
    expect(testimonials.open).toHaveBeenCalledWith('tok-2');
    expect(component.form.value.authorName).toBe('');
    fragment$.next(null);
    expect(component.invalidLink).toBeTrue();
  });
});
