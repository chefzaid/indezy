import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { UnavailabilityPeriod, UnavailabilityPeriodWrite } from '../../models/unavailability.models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

@Injectable({ providedIn: 'root' })
export class UnavailabilityService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiUrl}/calendar/unavailability`;

  list(): Observable<UnavailabilityPeriod[]> {
    return this.http.get<UnavailabilityPeriod[]>(this.base, {
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  create(body: UnavailabilityPeriodWrite): Observable<UnavailabilityPeriod> {
    return this.http.post<UnavailabilityPeriod>(this.base, body);
  }

  update(id: number, body: UnavailabilityPeriodWrite): Observable<UnavailabilityPeriod> {
    return this.http.put<UnavailabilityPeriod>(`${this.base}/${id}`, body);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.base}/${id}`);
  }
}
