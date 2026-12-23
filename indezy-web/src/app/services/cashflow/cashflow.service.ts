import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { CashflowForecast, CashflowSimulationRequest, CashflowSimulationResponse } from '../../models';

@Injectable({ providedIn: 'root' })
export class CashflowService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiUrl}/finance/cashflow`;

  forecast(months = 12, startingBalance = 0): Observable<CashflowForecast> {
    const params = new HttpParams()
      .set('months', String(months))
      .set('startingBalance', String(startingBalance));
    return this.http.get<CashflowForecast>(this.base, { params });
  }

  simulate(request: CashflowSimulationRequest): Observable<CashflowSimulationResponse> {
    return this.http.post<CashflowSimulationResponse>(`${this.base}/simulate`, request);
  }
}
