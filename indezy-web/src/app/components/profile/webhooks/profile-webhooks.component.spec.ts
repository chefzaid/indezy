import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError, Subject } from 'rxjs';

import { Webhook, WebhookDelivery } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { WebhookService } from '../../../services/webhook/webhook.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ProfileWebhooksComponent } from './profile-webhooks.component';
import en from '../../../../assets/i18n/en.json';

describe('ProfileWebhooksComponent', () => {
  let service: jasmine.SpyObj<WebhookService>;
  let clipboard: jasmine.SpyObj<Clipboard>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const webhook = (id: number, changes: Partial<Webhook> = {}): Webhook => ({
    id, url: `https://hooks.example.com/${id}`, events: ['INVOICE_PAID'], active: true, consecutiveFailures: 0,
    lastDeliveryAt: null, lastStatus: null, createdAt: '2026-10-27T10:00:00', ...changes
  });
  const failure = (status: number) => throwError(() => new HttpErrorResponse({ status }));

  function create(list = of([webhook(1, { consecutiveFailures: 2, lastDeliveryAt: '2026-10-27T11:00:00Z', lastStatus: 500 }),
    webhook(2, { active: false })])): ComponentFixture<ProfileWebhooksComponent> {
    service = jasmine.createSpyObj('WebhookService', ['list', 'create', 'update', 'delete', 'ping', 'deliveries', 'retryDelivery', 'rotateSecret']);
    service.list.and.returnValue(list);
    clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({
      imports: [ProfileWebhooksComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: WebhookService, useValue: service }, { provide: Clipboard, useValue: clipboard },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: NotificationService, useValue: notifications }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ProfileWebhooksComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('lists the webhooks with their state and failures', () => {
    const element: HTMLElement = create().nativeElement;
    expect(element.querySelector('[data-webhook="1"]')!.textContent).toContain('2 failures in a row');
    expect(element.querySelector('[data-webhook="1"]')!.textContent).toContain('Invoice paid');
    expect(element.querySelector('[data-webhook="2"]')!.textContent).toContain('Off');
    expect((element.querySelector('[data-webhook="2"] [data-ping]') as HTMLButtonElement).disabled).toBeTrue();
  });

  it('adds a webhook for the chosen events and shows its secret once', () => {
    const fixture = create(of([]));
    const component = fixture.componentInstance;
    component.create();
    expect(service.create).not.toHaveBeenCalled();

    component.form.controls.url.setValue('http://insecure.example.com');
    expect(component.form.invalid).toBeTrue();
    component.form.controls.url.setValue(' https://hooks.example.com/indezy ');
    component.toggle('OPPORTUNITY_STATUS_CHANGED', false);
    component.toggle('INVOICE_PAID', false);
    expect(component.noEvent).toBeTrue();
    component.create();
    expect(service.create).not.toHaveBeenCalled();
    component.toggle('INVOICE_ISSUED', true);
    service.create.and.returnValue(of({ webhook: webhook(3, { events: ['INVOICE_ISSUED'] }), secret: 'a'.repeat(64) }));
    component.create();
    expect(service.create).toHaveBeenCalledWith({ url: 'https://hooks.example.com/indezy', events: ['INVOICE_ISSUED'] });
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-webhook-secret]')!.textContent).toBe('a'.repeat(64));
    clipboard.copy.and.returnValue(true);
    component.copy();
    expect(clipboard.copy).toHaveBeenCalledWith('a'.repeat(64));
    expect(notifications.success).toHaveBeenCalledWith('profile.webhooks.copied');
    component.done();
    expect(component.created).toBeUndefined();

    component.form.controls.url.setValue('https://hooks.example.com/again');
    service.create.and.returnValue(failure(400));
    component.create();
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.refused');
    service.create.and.returnValue(failure(409));
    component.create();
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.saveError');
  });

  it('adds a webhook once when its form is sent twice while it is being added', () => {
    const fixture = create(of([]));
    const component = fixture.componentInstance;
    component.form.controls.url.setValue('https://hooks.example.com/indezy');
    const answer = new Subject<{ webhook: ReturnType<typeof webhook>; secret: string }>();
    service.create.and.returnValue(answer);
    component.create();
    component.create();
    expect(service.create).toHaveBeenCalledTimes(1);
    expect(component.creating).toBeTrue();
    answer.next({ webhook: webhook(4), secret: 'b'.repeat(64) });
    answer.complete();
    expect(component.creating).toBeFalse();
  });

  it('sends one test and one change at a time per webhook, its buttons off until answered', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element = fixture.nativeElement as HTMLElement;
    const pinged = new Subject<WebhookDelivery>();
    service.ping.and.returnValue(pinged);
    component.ping(component.list[0]);
    component.ping(component.list[0]);
    service.update.and.returnValue(of(webhook(1, { active: false })));
    component.setActive(component.list[0], false);
    expect(service.ping).toHaveBeenCalledTimes(1);
    expect(service.update).not.toHaveBeenCalled();
    fixture.detectChanges();
    expect((element.querySelector('[data-webhook="1"] [data-ping]') as HTMLButtonElement).disabled).toBeTrue();
    expect((element.querySelector('[data-webhook="1"] [data-toggle-webhook]') as HTMLButtonElement).disabled).toBeTrue();

    pinged.next({ id: 1 } as WebhookDelivery);
    pinged.complete();
    expect(component.busy.has(1)).toBeFalse();
    const updated = new Subject<Webhook>();
    service.update.and.returnValue(updated);
    component.setActive(component.list[0], false);
    component.setActive(component.list[0], false);
    expect(service.update).toHaveBeenCalledTimes(1);
    updated.error(new HttpErrorResponse({ status: 500 }));
    expect(component.busy.has(1)).toBeFalse();
  });

  it('tests, turns off and on, shows the deliveries and deletes a webhook', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    service.ping.and.returnValue(of({ id: 1 } as WebhookDelivery));
    component.ping(component.list[0]);
    expect(notifications.success).toHaveBeenCalledWith('profile.webhooks.pinged');
    service.ping.and.returnValue(failure(500));
    component.ping(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.pingError');
    service.ping.and.returnValue(failure(429));
    component.ping(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.tooManyTests');

    service.update.and.returnValue(of(webhook(1, { active: false })));
    component.setActive(component.list[0], false);
    expect(service.update).toHaveBeenCalledWith(1, { url: 'https://hooks.example.com/1', events: ['INVOICE_PAID'], active: false });
    expect(component.list[0].active).toBeFalse();
    service.update.and.returnValue(failure(500));
    notifications.error.calls.reset();
    component.setActive(component.list[0], true);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.saveError');

    service.deliveries.and.returnValue(of([{ id: 9, event: 'PING', status: 'FAILED', attempts: 6, nextAttemptAt: '2026-10-27T10:00:00Z',
      lastAttemptAt: '2026-10-27T10:00:00Z', responseStatus: 500, error: 'Answered 500', createdAt: '2026-10-27T09:00:00' }]));
    component.showDeliveries(component.list[0]);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-deliveries]')!.textContent).toContain('Failed (500)');
    component.showDeliveries(component.list[0]);
    expect(component.deliveries.has(1)).toBeFalse();
    service.deliveries.and.returnValue(failure(500));
    component.showDeliveries(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.loadError');

    service.delete.and.returnValue(of(undefined));
    confirm.confirm.and.returnValue(of(false));
    component.remove(component.list[0]);
    expect(service.delete).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    component.remove(component.list[0]);
    expect(component.list.map(item => item.id)).toEqual([2]);
    service.delete.and.returnValue(failure(500));
    component.remove(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.deleteError');
  });

  it('says when the webhooks cannot be loaded, and when there are five', () => {
    create(failure(500));
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.loadError');
    TestBed.resetTestingModule();
    const full = create(of([1, 2, 3, 4, 5].map(id => webhook(id))));
    expect((full.nativeElement as HTMLElement).querySelector('[data-webhooks-full]')).not.toBeNull();
  });

  it('edits a webhook URL and events with validation, busy guard and error handling', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.copy();
    expect(clipboard.copy).not.toHaveBeenCalled();

    component.startEdit(component.list[0]);
    expect(component.editingId).toBe(1);
    expect(component.editUrl).toBe('https://hooks.example.com/1');
    expect(component.editEvents.has('INVOICE_PAID')).toBeTrue();

    // Removing the only event blocks saveEdit
    component.toggleEditEvent('INVOICE_PAID', false);
    expect(component.editNoEvent).toBeTrue();
    component.saveEdit(component.list[0]);
    expect(service.update).not.toHaveBeenCalled();

    // Non-HTTPS URL blocks saveEdit
    component.toggleEditEvent('INVOICE_ISSUED', true);
    expect(component.editNoEvent).toBeFalse();
    component.editUrl = 'http://insecure.example.com/hook';
    component.saveEdit(component.list[0]);
    expect(service.update).not.toHaveBeenCalled();

    // Valid edit saves once while in flight and updates list
    component.editUrl = '  https://hooks.example.com/updated  ';
    const pending = new Subject<Webhook>();
    service.update.and.returnValue(pending);
    component.saveEdit(component.list[0]);
    component.saveEdit(component.list[0]);
    expect(service.update).toHaveBeenCalledTimes(1);
    expect(service.update).toHaveBeenCalledWith(1, { url: 'https://hooks.example.com/updated', events: ['INVOICE_ISSUED'], active: true });
    pending.next(webhook(1, { url: 'https://hooks.example.com/updated', events: ['INVOICE_ISSUED'] }));
    pending.complete();
    expect(component.editingId).toBeNull();
    expect(component.list[0].url).toBe('https://hooks.example.com/updated');
    expect(notifications.success).toHaveBeenCalledWith('profile.webhooks.updated');

    // Error paths: 400 refused and 500 saveError
    component.startEdit(component.list[0]);
    service.update.and.returnValue(failure(400));
    component.saveEdit(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.refused');
    service.update.and.returnValue(failure(500));
    component.saveEdit(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.saveError');
    component.cancelEdit();
    expect(component.editingId).toBeNull();
  });

  it('retries failed deliveries and rotates webhook secrets with confirmation and busy guards', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const failedDelivery: WebhookDelivery = {
      id: 9, event: 'PING', status: 'FAILED', attempts: 6, nextAttemptAt: '2026-10-27T10:00:00Z',
      lastAttemptAt: '2026-10-27T10:00:00Z', responseStatus: 500, error: 'Answered 500', createdAt: '2026-10-27T09:00:00'
    };
    const otherDelivery: WebhookDelivery = { ...failedDelivery, id: 10, status: 'DELIVERED' };
    component.deliveries.set(1, [failedDelivery, otherDelivery]);

    const retried = new Subject<WebhookDelivery>();
    service.retryDelivery.and.returnValue(retried);
    component.retryDelivery(component.list[0], failedDelivery);
    component.retryDelivery(component.list[0], failedDelivery);
    expect(service.retryDelivery).toHaveBeenCalledTimes(1);
    retried.next({ ...failedDelivery, status: 'PENDING', attempts: 0, error: null });
    retried.complete();
    expect(component.deliveries.get(1)?.[0].status).toBe('PENDING');
    expect(component.deliveries.get(1)?.[1].id).toBe(10);
    expect(notifications.success).toHaveBeenCalledWith('profile.webhooks.retried');

    // Retry when deliveries map is closed still succeeds cleanly; error path shows toast
    component.deliveries.delete(1);
    service.retryDelivery.and.returnValue(of({ ...failedDelivery, status: 'PENDING' }));
    component.retryDelivery(component.list[0], failedDelivery);
    service.retryDelivery.and.returnValue(failure(500));
    component.retryDelivery(component.list[0], failedDelivery);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.retryError');

    // Versioned delivery retry passes version and reloads deliveries on 409 conflict
    service.deliveries.and.returnValue(of([failedDelivery]));
    service.retryDelivery.and.returnValue(failure(409));
    component.retryDelivery(component.list[0], { ...failedDelivery, version: 6 });
    expect(service.retryDelivery).toHaveBeenCalledWith(1, failedDelivery.id, 6);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');

    // Rotate secret: cancel, busy guard, success, error
    confirm.confirm.and.returnValue(of(false));
    component.rotateSecret(component.list[0]);
    expect(service.rotateSecret).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    component.busy.add(1);
    component.rotateSecret(component.list[0]);
    expect(service.rotateSecret).not.toHaveBeenCalled();
    component.busy.delete(1);

    const rotatedWebhook = webhook(1, { url: 'https://hooks.example.com/1', version: 4 });
    service.rotateSecret.and.returnValue(of({ webhook: rotatedWebhook, secret: 'c'.repeat(64) }));
    component.rotateSecret({ ...component.list[0], version: 3 });
    expect(service.rotateSecret).toHaveBeenCalledWith(1, 3);
    expect(component.created?.secret).toBe('c'.repeat(64));
    expect(notifications.success).toHaveBeenCalledWith('profile.webhooks.rotated');

    service.rotateSecret.and.returnValue(failure(409));
    const listBefore = service.list.calls.count();
    component.rotateSecret(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile');
    expect(service.list.calls.count()).toBeGreaterThan(listBefore);

    service.rotateSecret.and.returnValue(failure(500));
    component.rotateSecret(component.list[0]);
    expect(notifications.error).toHaveBeenCalledWith('profile.webhooks.rotateError');
  });
});
