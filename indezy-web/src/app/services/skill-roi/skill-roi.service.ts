import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SkillRoiReport } from '../../models/skill-roi.models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

@Injectable({ providedIn: 'root' })
export class SkillRoiService {
  private readonly http = inject(HttpClient);

  analyze(regionCode?: string, remoteOnly?: boolean): Observable<SkillRoiReport> {
    const params: Record<string, string> = {};
    if (regionCode) { params['regionCode'] = regionCode; }
    if (remoteOnly) { params['remoteOnly'] = 'true'; }
    return this.http.get<SkillRoiReport>(`${environment.apiUrl}/analytics/skill-roi`, {
      params,
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    });
  }
}
