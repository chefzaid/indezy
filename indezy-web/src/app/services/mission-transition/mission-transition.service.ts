import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { MissionTransitionPlanUpdate, MissionTransitionPlanView } from '../../models/mission-transition.models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

@Injectable({ providedIn: 'root' })
export class MissionTransitionService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiUrl}/projects`;

  activePlans(): Observable<MissionTransitionPlanView[]> {
    return this.http.get<MissionTransitionPlanView[]>(`${this.base}/transition-plans/active`, {
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  get(projectId: number): Observable<MissionTransitionPlanView> {
    return this.http.get<MissionTransitionPlanView>(`${this.base}/${projectId}/transition-plan`, {
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }

  update(projectId: number, body: MissionTransitionPlanUpdate): Observable<MissionTransitionPlanView> {
    return this.http.put<MissionTransitionPlanView>(`${this.base}/${projectId}/transition-plan`, body);
  }
}
