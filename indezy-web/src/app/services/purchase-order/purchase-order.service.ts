import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { PurchaseOrder, PurchaseOrderWrite } from '../../models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

/**
 * A mission's purchase orders and amendments; each write answers with the order as it now stands. Their card says itself
 * what failed (the list, the save, the deletion): no request is reported by the error interceptor too.
 */
@Injectable({
  providedIn: 'root'
})
export class PurchaseOrderService {
  private readonly API_URL = environment.apiUrl;

  constructor(private readonly http: HttpClient) {}

  list(projectId: number): Observable<PurchaseOrder[]> {
    return this.http.get<PurchaseOrder[]>(`${this.API_URL}/projects/${projectId}/purchase-orders`, { context: silent() });
  }

  create(projectId: number, write: PurchaseOrderWrite): Observable<PurchaseOrder> {
    return this.http.post<PurchaseOrder>(`${this.API_URL}/projects/${projectId}/purchase-orders`, write, { context: silent() });
  }

  update(id: number, write: PurchaseOrderWrite): Observable<PurchaseOrder> {
    return this.http.put<PurchaseOrder>(`${this.API_URL}/purchase-orders/${id}`, write, { context: silent() });
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/purchase-orders/${id}`, { context: silent() });
  }
}

function silent(): HttpContext {
  return new HttpContext().set(SILENT_HTTP_ERRORS, true);
}
