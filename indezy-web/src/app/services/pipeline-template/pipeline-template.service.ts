import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { InterviewStepDto, PipelineTemplate, PipelineTemplateStep } from '../../models';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';

/**
 * Recruitment processes saved from an opportunity's steps and applied to another one. Each caller says itself what failed
 * (a name taken, the limit reached, the list, applying, deleting): no request is reported by the error interceptor too.
 */
@Injectable({
  providedIn: 'root'
})
export class PipelineTemplateService {
  private readonly API_URL = `${environment.apiUrl}/pipeline-templates`;

  constructor(private readonly http: HttpClient) {}

  /** The workspace's templates, by name. */
  list(): Observable<PipelineTemplate[]> {
    return this.http.get<PipelineTemplate[]>(this.API_URL, { context: silent() });
  }

  /** Saves the opportunity's steps under {@code name}, for a client or ESN or, without one, for anyone. */
  create(name: string, projectId: number, clientId?: number): Observable<PipelineTemplate> {
    return this.http.post<PipelineTemplate>(this.API_URL, { name, projectId, clientId }, { context: silent() });
  }

  /** Saves steps written out one by one, for anyone, such as a starter process. */
  createFromSteps(name: string, steps: PipelineTemplateStep[]): Observable<PipelineTemplate> {
    return this.http.post<PipelineTemplate>(`${this.API_URL}/steps`, { name, steps }, { context: silent() });
  }

  /** Updates a template's name and steps. */
  update(id: number, name: string, steps: PipelineTemplateStep[], version?: number): Observable<PipelineTemplate> {
    return this.http.put<PipelineTemplate>(`${this.API_URL}/${id}`,
      version !== undefined ? { name, steps, version } : { name, steps }, { context: silent() });
  }

  /** Adds (or replaces, when {@code replace} is true) the template's steps on the opportunity; answers the steps added. */
  apply(id: number, projectId: number, replace = false): Observable<InterviewStepDto[]> {
    const params = replace ? { replace: 'true' } : undefined;
    return this.http.post<InterviewStepDto[]>(`${this.API_URL}/${id}/apply/${projectId}`, null, { params, context: silent() });
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}`, { context: silent() });
  }
}

function silent(): HttpContext {
  return new HttpContext().set(SILENT_HTTP_ERRORS, true);
}
