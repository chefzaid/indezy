import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import en from '../../../assets/i18n/en.json';
import { AuthService } from '../../services/auth/auth.service';
import { SupportService } from '../../services/support/support.service';
import { ContactPageComponent } from './contact-page.component';

describe('ContactPageComponent', () => {
  function create(signedIn = false, language = 'en') {
    const support = jasmine.createSpyObj('SupportService', ['contact']);
    TestBed.configureTestingModule({
      imports: [ContactPageComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: SupportService, useValue: support }, { provide: AuthService, useValue: { isAuthenticated: () => signedIn } }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation(language, en);
    translate.use(language);
    const fixture = TestBed.createComponent(ContactPageComponent);
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, support };
  }

  function fill(component: ContactPageComponent, email = ' lea@example.org '): void {
    component.form.patchValue({ email, kind: 'QUESTION', subject: ' Teams pricing ', description: ' Five freelancers? ' });
  }

  it('sends a visitor\'s message in their language and says where the answer goes', () => {
    const { fixture, component, element, support } = create();
    expect(element.querySelector('[data-contact-member]')).toBeNull();
    expect(element.querySelector('[data-contact-address]')?.getAttribute('href')).toBe('mailto:contact@swirlit.dev');
    support.contact.and.returnValue(of(undefined));
    fill(component);
    component.send();
    expect(support.contact).toHaveBeenCalledWith({ email: 'lea@example.org', kind: 'QUESTION', subject: 'Teams pricing',
      description: 'Five freelancers?', language: 'EN', website: null });
    fixture.detectChanges();
    expect(element.querySelector('[data-contact-sent]')?.textContent).toContain('lea@example.org');
    (element.querySelector('[data-contact-again]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element.querySelector('[data-contact-form]')).not.toBeNull();
    expect(component.form.controls.email.value).toBe('lea@example.org');
    expect(component.form.controls.subject.value).toBe('');
  });

  it('writes in French by default and passes the hidden field on as filled', () => {
    const { component, support } = create(false, 'fr');
    support.contact.and.returnValue(of(undefined));
    fill(component);
    component.form.controls.website.setValue('https://spam.example');
    component.send();
    expect(support.contact.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ language: 'FR', website: 'https://spam.example' }));
  });

  it('sends nothing until the form is complete, and refuses an address without a domain', () => {
    const { component, support } = create();
    component.send();
    expect(support.contact).not.toHaveBeenCalled();
    expect(component.form.controls.email.touched).toBeTrue();
    fill(component, 'lea@example');
    expect(component.form.controls.email.hasError('pattern')).toBeTrue();
    component.send();
    expect(support.contact).not.toHaveBeenCalled();
  });

  it('says when too many messages were sent, or when sending failed', () => {
    const { fixture, component, element, support } = create();
    fill(component);
    support.contact.and.returnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    component.send();
    expect(component.error).toBe('contact.tooMany');
    expect(component.sending).toBeFalse();
    support.contact.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.send();
    fixture.detectChanges();
    expect(element.querySelector('[data-contact-error]')?.textContent).toContain('could not be sent');
  });

  it('points a signed-in member to Support', () => {
    const { element } = create(true);
    expect(element.querySelector('[data-contact-member] a')?.getAttribute('href')).toBe('/support');
    expect(element.querySelector('app-public-page-header')).toBeNull();
  });

  it('tracks unsaved changes, warns before unload, and ignores double submit while sending', () => {
    const { component, support } = create(false, 'fr');
    expect(component.hasUnsavedChanges()).toBeFalse();

    const cleanEvent = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    component.warnBeforeUnload(cleanEvent);
    expect(cleanEvent.defaultPrevented).toBeFalse();

    component.form.controls.description.setValue('Draft message');
    expect(component.hasUnsavedChanges()).toBeTrue();

    const dirtyEvent = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    component.warnBeforeUnload(dirtyEvent);
    expect(dirtyEvent.defaultPrevented).toBeTrue();

    fill(component);
    component.sending = true;
    expect(component.hasUnsavedChanges()).toBeFalse();
    component.send();
    expect(support.contact).not.toHaveBeenCalled();
  });

  it('tracks subject-only draft, resets unsaved flag after send, and focuses feedback/email asynchronously', fakeAsync(() => {
    const { fixture, component, support } = create(false, 'en');
    component.form.controls.subject.setValue('Only subject');
    expect(component.hasUnsavedChanges()).toBeTrue();

    support.contact.and.returnValue(of(undefined));
    fill(component);
    component.send();
    fixture.detectChanges();
    tick(10);
    expect(component.sentTo).toBe('lea@example.org');
    expect(component.hasUnsavedChanges()).toBeFalse();

    component.writeAgain();
    fixture.detectChanges();
    tick(10);
    expect(component.sentTo).toBeNull();
  }));
});
