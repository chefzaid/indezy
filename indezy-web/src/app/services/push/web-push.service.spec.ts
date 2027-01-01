import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SwPush } from '@angular/service-worker';
import { firstValueFrom, of } from 'rxjs';

import { environment } from '../../../environments/environment';
import { UserManagementService } from '../user-management/user-management.service';
import { WebPushService } from './web-push.service';

describe('WebPushService', () => {
  const url = `${environment.apiUrl}/push`;

  it('subscribes with the server\'s key and keeps the subscription, then forgets it', async () => {
    const subscription = { endpoint: 'https://fcm.googleapis.com/fcm/send/x', toJSON: () => ({ endpoint: 'https://fcm.googleapis.com/fcm/send/x',
      keys: { p256dh: 'p', auth: 'a' } }) } as unknown as PushSubscription;
    const swPush = jasmine.createSpyObj('SwPush', ['requestSubscription', 'unsubscribe'], { isEnabled: true, subscription: of(subscription) });
    swPush.requestSubscription.and.resolveTo(subscription);
    swPush.unsubscribe.and.resolveTo();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: SwPush, useValue: swPush }] });
    const service = TestBed.inject(WebPushService);
    const http = TestBed.inject(HttpTestingController);
    expect(service.supported).toBeTrue();
    expect(await firstValueFrom(service.subscribed$)).toBeTrue();

    service.key().subscribe(key => expect(key).toBe('BKey'));
    http.expectOne(`${url}/key`).flush({ publicKey: 'BKey' });

    const enabling = service.enable('BKey');
    await Promise.resolve();
    await Promise.resolve();
    const kept = http.expectOne(`${url}/subscriptions`);
    expect(kept.request.body).toEqual({ endpoint: 'https://fcm.googleapis.com/fcm/send/x', keys: { p256dh: 'p', auth: 'a' } });
    kept.flush(null);
    await enabling;
    expect(swPush.requestSubscription).toHaveBeenCalledWith({ serverPublicKey: 'BKey' });
    expect(swPush.unsubscribe).not.toHaveBeenCalled();

    const disabling = service.disable();
    await Promise.resolve();
    http.expectOne(`${url}/subscriptions/remove`).flush(null);
    await disabling;
    expect(swPush.unsubscribe).toHaveBeenCalled();
  });

  it('turns the browser\'s subscription back off when the server refuses it', async () => {
    const subscription = { endpoint: 'https://fcm.googleapis.com/fcm/send/y', toJSON: () => ({ endpoint: 'https://fcm.googleapis.com/fcm/send/y' }) } as
      unknown as PushSubscription;
    const swPush = jasmine.createSpyObj('SwPush', ['requestSubscription', 'unsubscribe'], { isEnabled: true, subscription: of(subscription) });
    swPush.requestSubscription.and.resolveTo(subscription);
    swPush.unsubscribe.and.rejectWith(new Error('already off'));
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), { provide: SwPush, useValue: swPush }] });
    const service = TestBed.inject(WebPushService);
    const http = TestBed.inject(HttpTestingController);

    const enabling = service.enable('BKey');
    const refused = expectAsync(enabling).toBeRejectedWith(jasmine.objectContaining({ status: 409 }));
    await Promise.resolve();
    await Promise.resolve();
    http.expectOne(`${url}/subscriptions`).flush({ message: 'Push is on in 10 browsers already' }, { status: 409, statusText: 'Conflict' });
    await refused;
    expect(swPush.unsubscribe).toHaveBeenCalled();
  });

  it('does nothing without the service worker', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(WebPushService);
    expect(service.supported).toBeFalse();
    expect(await firstValueFrom(service.subscribed$)).toBeFalse();
    await expectAsync(service.enable('BKey')).toBeRejected();
    await service.disable();
  });

  it('turns pushed events on or off, those not named left as they were, and invalidates cached User @Version', () => {
    const users = jasmine.createSpyObj<UserManagementService>('UserManagementService', ['syncUserVersion']);
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: UserManagementService, useValue: users }]
    });
    const service = TestBed.inject(WebPushService);
    const http = TestBed.inject(HttpTestingController);
    service.setEvents({ INTERVIEWS: false } as never).subscribe();
    const changed = http.expectOne(call => call.url.endsWith('/push/events') && call.method === 'PUT');
    expect(changed.request.body).toEqual({ INTERVIEWS: false });
    changed.flush({});
    expect(users.syncUserVersion).toHaveBeenCalledWith(null);

    service.events().subscribe();
    http.expectOne(call => call.url.endsWith('/push/events') && call.method === 'GET').flush({});
    service.subscriptions().subscribe();
    http.expectOne(call => call.url.endsWith('/users/push/subscriptions') && call.method === 'GET').flush([]);
    service.removeSubscription(4).subscribe();
    http.expectOne(call => call.url.endsWith('/users/push/subscriptions/4') && call.method === 'DELETE').flush(null);
    service.sendTest().subscribe();
    http.expectOne(call => call.url.endsWith('/users/push/test') && call.method === 'POST').flush(null);
    http.verify();
  });
});
