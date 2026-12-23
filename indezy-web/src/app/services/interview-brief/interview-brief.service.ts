import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { InterviewBrief, StepBrief } from '../../models/interview-brief.models';

@Injectable({ providedIn: 'root' })
export class InterviewBriefService {
  private readonly http = inject(HttpClient);

  getBrief(projectId: number, stepId: number): Observable<InterviewBrief> {
    return this.http.get<InterviewBrief>(`${environment.apiUrl}/projects/${projectId}/interview-brief/${stepId}`);
  }

  patchNotes(stepId: number, notes: string, version: number | null): Observable<StepBrief> {
    return this.http.patch<StepBrief>(`${environment.apiUrl}/interview-steps/${stepId}/notes`, { notes, version });
  }
}
