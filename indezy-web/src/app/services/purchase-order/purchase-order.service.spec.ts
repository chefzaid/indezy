import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PurchaseOrderWrite } from '../../models';
import { PurchaseOrderService } from './purchase-order.service';

describe('PurchaseOrderService', () => {
  it('lists, writes and deletes a mission\'s purchase orders, each failure told by their card', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(PurchaseOrderService);
    const http = TestBed.inject(HttpTestingController);
    const write: PurchaseOrderWrite = { amendsId: null, number: 'BC-2026-14', periodStart: '2026-01-01', periodEnd: '2026-06-30',
      dayCeiling: 120, amountCeiling: null, notes: null };

    service.list(7).subscribe();
    const listed = http.expectOne(call => call.method === 'GET' && call.url.endsWith('/projects/7/purchase-orders'));
    service.create(7, write).subscribe();
    const created = http.expectOne(call => call.method === 'POST' && call.url.endsWith('/projects/7/purchase-orders'));
    expect(created.request.body).toEqual(write);
    service.update(3, { ...write, dayCeiling: 140 }).subscribe();
    const updated = http.expectOne(call => call.method === 'PUT' && call.url.endsWith('/purchase-orders/3'));
    expect(updated.request.body.dayCeiling).toBe(140);
    service.delete(3).subscribe();
    const deleted = http.expectOne(call => call.method === 'DELETE' && call.url.endsWith('/purchase-orders/3'));
    expect([listed, created, updated, deleted].map(request => request.request.context.get(SILENT_HTTP_ERRORS))).toEqual([true, true, true, true]);
    http.verify();
  });
});
