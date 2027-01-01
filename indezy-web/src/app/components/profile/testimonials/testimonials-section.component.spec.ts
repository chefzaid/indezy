import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, Subject, throwError } from 'rxjs';
import { ContactDto, Testimonial } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { TestimonialService } from '../../../services/testimonial/testimonial.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { TestimonialsSectionComponent } from './testimonials-section.component';

describe('TestimonialsSectionComponent', () => {
  let fixture: ComponentFixture<TestimonialsSectionComponent>;
  let testimonials: jasmine.SpyObj<TestimonialService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const received: Testimonial = { id: 1, recipientName: 'Léa Martin', status: 'RECEIVED', expiresAt: '2026-12-14T10:00:00Z',
    authorName: 'Léa Martin', authorTitle: 'CTO, Acme', text: 'Un consultant rigoureux.', receivedAt: '2026-11-14T10:00:00Z' };
  const asked: Testimonial = { id: 2, recipientName: 'Paul', status: 'REQUESTED', expiresAt: '2026-12-14T10:00:00Z' };

  function create(list: Testimonial[] | Error = [received, asked], contacts: ContactDto[] | Error = []): HTMLElement {
    testimonials = jasmine.createSpyObj('TestimonialService', ['list', 'request', 'renew', 'setStatus', 'delete']);
    testimonials.list.and.returnValue(list instanceof Error ? throwError(() => list) : of(list));
    const contactService = jasmine.createSpyObj('ContactService', ['getForCurrentFreelance']);
    contactService.getForCurrentFreelance.and.returnValue(contacts instanceof Error ? throwError(() => contacts) : of(contacts));
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [TestimonialsSectionComponent, TranslateModule.forRoot()],
      providers: [{ provide: TestimonialService, useValue: testimonials }, { provide: ContactService, useValue: contactService },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: NotificationService, useValue: notifications }]
    });
    fixture = TestBed.createComponent(TestimonialsSectionComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('lists the testimonials, a written one with its text and a button to show it', () => {
    const element = create();
    expect(element.querySelector('[data-testimonial="1"] blockquote')?.textContent).toContain('Un consultant rigoureux.');
    expect(element.querySelector('[data-testimonial="1"] [data-approve-testimonial]')).not.toBeNull();
    expect(element.querySelector('[data-testimonial="2"] [data-approve-testimonial]')).toBeNull();
  });

  it('asks a contact, or an external person by their names and email, and builds the link from its token', () => {
    create([], [{ id: 7, firstName: 'Léa', lastName: 'Martin', clientId: 3 } as ContactDto]);
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    // An external person is the default: their names and email are asked, each required.
    expect(element.querySelector('[data-testimonial-external]')).not.toBeNull();
    component.ask();
    expect(testimonials.request).not.toHaveBeenCalled();
    component.form.patchValue({ firstName: 'Marie', lastName: 'Durand', email: 'not-an-email' });
    component.ask();
    expect(testimonials.request).not.toHaveBeenCalled();

    testimonials.request.and.returnValue(of({ token: 'abc', emailed: true, testimonial: { ...asked, id: 3, recipientName: 'Marie Durand',
      recipientEmail: 'marie@acme.example' } }));
    component.form.patchValue({ firstName: ' Marie ', lastName: 'Durand', email: ' marie@acme.example ' });
    component.ask();
    expect(testimonials.request).toHaveBeenCalledWith({ recipientFirstName: 'Marie', recipientLastName: 'Durand',
      recipientEmail: 'marie@acme.example' });
    expect(component.asked).toEqual({ recipient: 'Marie Durand', url: `${location.origin}/testimonial#abc`, email: 'marie@acme.example',
      emailed: true });
    fixture.detectChanges();
    expect(element.querySelector('[data-testimonial-emailed]')?.textContent).toContain('profile.testimonials.emailed');
    // To the person asked when their address was given, with a subject and a greeting.
    expect(component.mailto(component.asked!)).toMatch(/^mailto:marie@acme\.example\?subject=profile\.testimonials\.emailSubject/);
    expect(component.mailto({ ...component.asked!, email: null })).toMatch(/^mailto:\?subject=/);

    // A contact: no names asked, and an email that could not go says so.
    testimonials.request.and.returnValue(of({ token: 'def', emailed: false, testimonial: { ...asked, id: 4, recipientName: 'Léa Martin',
      recipientEmail: 'lea@acme.example' } }));
    component.form.patchValue({ contactId: 7 });
    fixture.detectChanges();
    expect(element.querySelector('[data-testimonial-external]')).toBeNull();
    component.ask();
    expect(testimonials.request).toHaveBeenCalledWith({ contactId: 7 });
    fixture.detectChanges();
    expect(element.querySelector('[data-testimonial-not-emailed]')).not.toBeNull();

    testimonials.request.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.form.patchValue({ contactId: 7 });
    component.ask();
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.askLimit');
    testimonials.request.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.ask();
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.askError');
    expect(component.asking).toBeFalse();
  });

  it('shows, hides and deletes a testimonial once confirmed', () => {
    create();
    const component = fixture.componentInstance;
    testimonials.setStatus.and.returnValue(of({ ...received, status: 'APPROVED' }));
    component.setStatus(received, 'APPROVED');
    expect(component.testimonials[0].status).toBe('APPROVED');
    testimonials.setStatus.and.returnValue(throwError(() => new Error('down')));
    component.setStatus(received, 'HIDDEN');
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.saveError');

    confirm.confirm.and.returnValue(of(true));
    testimonials.delete.and.returnValue(of(undefined));
    component.remove(asked);
    expect(component.testimonials.map(each => each.id)).toEqual([1]);
    testimonials.delete.and.returnValue(throwError(() => new Error('down')));
    component.remove(received);
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.deleteError');
  });

  it('copies the link, and says when the list cannot be read', async () => {
    create(new Error('down'), new Error('down'));
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.loadError');
    spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.resolve());
    fixture.componentInstance.copy({ recipient: 'Paul', url: 'https://x/testimonial#t', email: null, emailed: false });
    await Promise.resolve();
    expect(notifications.success).toHaveBeenCalledWith('profile.testimonials.copied');
  });

  it('detects expired requests, renews links with guards/errors, handles 409 conflicts, clipboard errors and cancel delete', async () => {
    const expired: Testimonial = { id: 9, recipientName: 'Old', status: 'REQUESTED', expiresAt: '2020-01-01T00:00:00Z' };
    create([received, expired]);
    const component = fixture.componentInstance;

    expect(component.isExpired(expired)).toBeTrue();
    expect(component.isExpired(received)).toBeFalse();
    expect(component.isExpired({ ...expired, expiresAt: '2099-01-01T00:00:00Z' })).toBeFalse();

    // setStatus 409 conflict reloads list
    testimonials.setStatus.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.setStatus(received, 'APPROVED');
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(testimonials.list).toHaveBeenCalledTimes(2);

    // renew: busy guard, success, 409, and 500
    const pending = new Subject<{ token: string; emailed: boolean; testimonial: Testimonial }>();
    testimonials.renew.and.returnValue(pending);
    component.renew(expired);
    component.renew(expired);
    expect(testimonials.renew).toHaveBeenCalledTimes(1);
    pending.next({ token: 'tok9', emailed: true, testimonial: { ...expired, expiresAt: '2099-01-01T00:00:00Z' } });
    pending.complete();
    expect(component.renewingId).toBeNull();
    expect(component.asked?.url).toContain('/testimonial#tok9');
    expect(notifications.success).toHaveBeenCalledWith('profile.testimonials.renewed');

    testimonials.renew.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.renew(expired);
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.askLimit');

    testimonials.renew.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Record changed meanwhile' } })));
    component.renew({ ...expired, version: 4 });
    expect(testimonials.renew).toHaveBeenCalledWith(expired.id, 4);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    testimonials.renew.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.renew(expired);
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.renewError');

    // clipboard write failure
    spyOn(navigator.clipboard, 'writeText').and.returnValue(Promise.reject(new Error('denied')));
    component.copy({ recipient: 'Paul', url: 'https://x/testimonial#t', email: null, emailed: false });
    await Promise.resolve();
    await Promise.resolve();
    expect(notifications.error).toHaveBeenCalledWith('profile.testimonials.copyError');

    // cancel delete does not call service
    confirm.confirm.and.returnValue(of(false));
    component.remove(received);
    expect(testimonials.delete).not.toHaveBeenCalled();

    // Request response with missing recipientEmail defaults asked.email to null; resetAfterSubmit works without directive
    testimonials.request.and.returnValue(of({
      token: 'tok-no-mail',
      emailed: false,
      testimonial: { ...received, recipientEmail: undefined as unknown as string | null }
    }));
    component.form.patchValue({ contactId: 1 });
    component.ask();
    expect(component.asked?.email).toBeNull();
    (component as unknown as { resetAfterSubmit(d: unknown): void }).resetAfterSubmit(undefined);
  });
});
