import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable, map, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { OfferMatch } from '../../models/offer.models';
import { ProjectDto, ProjectStatus, KanbanBoardDto, DashboardStatsDto, ProjectNote, Refusal, ProjectBulkUpdate, NonSolicitation, ContractCheck } from '../../models/project.models';
import { UserManagementService } from '../user-management/user-management.service';

@Injectable({
  providedIn: 'root'
})
export class ProjectService {
  private readonly API_URL = `${environment.apiUrl}/projects`;
  private readonly userManagement = inject(UserManagementService, { optional: true });

  constructor(private readonly http: HttpClient) {}

  getById(id: number): Observable<ProjectDto> {
    return this.http.get<ProjectDto>(`${this.API_URL}/${id}`);
  }

  /** Weighted 4-axis profile match (skills, rate, location, availability); null when profile has no skills. */
  getMatch(id: number): Observable<OfferMatch | null> {
    return this.http.get<OfferMatch>(`${this.API_URL}/${id}/match`, {
      observe: 'response',
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true)
    }).pipe(map(response => response.status === 204 ? null : response.body));
  }

  /** The workspace's opportunities; silent where they only fill a picker. */
  getByFreelanceId(freelanceId: number, silent = false): Observable<ProjectDto[]> {
    return this.http.get<ProjectDto[]>(`${this.API_URL}/by-freelance/${freelanceId}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  /** Renames a skill tag across all of the freelance's projects; resolves with the number changed. */
  renameTag(freelanceId: number, from: string, to: string): Observable<number> {
    return this.http.put<number>(`${this.API_URL}/by-freelance/${freelanceId}/tags/rename`, { from, to })
      .pipe(tap(() => this.userManagement?.syncUserVersion(null)));
  }

  getByClientId(clientId: number): Observable<ProjectDto[]> {
    return this.http.get<ProjectDto[]>(`${this.API_URL}/by-client/${clientId}`);
  }

  create(project: ProjectDto): Observable<ProjectDto> {
    return this.http.post<ProjectDto>(this.API_URL, project);
  }

  update(id: number, project: ProjectDto): Observable<ProjectDto> {
    return this.http.put<ProjectDto>(`${this.API_URL}/${id}`, project);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}`);
  }

  /** Moves an opportunity to another stage, saying why when it is refused (abandoned or withdrawn). */
  updateStatus(id: number, status: ProjectStatus, refusal?: Refusal, version?: number): Observable<ProjectDto> {
    let params = new HttpParams().set('status', status);
    if (refusal?.lostReason) {
      params = params.set('lostReason', refusal.lostReason);
    }
    if (version !== undefined) {
      params = params.set('version', version);
    }
    return this.http.patch<ProjectDto>(`${this.API_URL}/${id}/status`, null, { params });
  }

  toggleFavorite(id: number, version?: number): Observable<ProjectDto> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.patch<ProjectDto>(`${this.API_URL}/${id}/favorite`, null, params ? { params } : {});
  }

  /** Ends a won mission on a day (yyyy-MM-dd), saying why. */
  endMission(id: number, endedOn: string, reason: string, version?: number): Observable<ProjectDto> {
    const body = version !== undefined ? { endedOn, reason, version } : { endedOn, reason };
    return this.http.patch<ProjectDto>(`${this.API_URL}/${id}/end`, body);
  }

  /** Puts a mission ended by mistake back in progress. */
  resumeMission(id: number, version?: number): Observable<ProjectDto> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.patch<ProjectDto>(`${this.API_URL}/${id}/resume`, null, params ? { params } : {});
  }

  /** Takes an opportunity out of the pipeline into the archive; it keeps its status. */
  archive(id: number, version?: number): Observable<ProjectDto> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.patch<ProjectDto>(`${this.API_URL}/${id}/archive`, null, params ? { params } : {});
  }

  /** Changes the status or source of several opportunities, or archives them, at once; answers how many changed. */
  bulkUpdate(change: ProjectBulkUpdate): Observable<{ updated: number }> {
    return this.http.patch<{ updated: number }>(`${this.API_URL}/bulk`, change);
  }

  /** Puts an archived opportunity back in its pipeline column. */
  restore(id: number, version?: number): Observable<ProjectDto> {
    const params = version !== undefined ? new HttpParams().set('version', version) : undefined;
    return this.http.patch<ProjectDto>(`${this.API_URL}/${id}/restore`, null, params ? { params } : {});
  }

  /** Replaces a mission's contract checklist, answering the mission. */
  replaceContractChecks(projectId: number, checks: ContractCheck[], version?: number): Observable<ProjectDto> {
    const body = version !== undefined ? { checks, version } : { checks };
    return this.http.put<ProjectDto>(`${this.API_URL}/${projectId}/contract-checks`, body);
  }

  /**
   * The opportunities a non-solicitation clause of a won mission still covers; read beside a page or the board, a failure
   * leaving them unmarked, untold.
   */
  getNonSolicitations(freelanceId: number): Observable<NonSolicitation[]> {
    return this.http.get<NonSolicitation[]>(`${this.API_URL}/non-solicitation/${freelanceId}`,
      { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Kanban board of the workspace, limited to one season when a season id is given. */
  getKanbanBoard(freelanceId: number, seasonId?: number | null): Observable<KanbanBoardDto> {
    return this.http.get<KanbanBoardDto>(`${this.API_URL}/kanban/${freelanceId}`, { params: seasonParams(seasonId) });
  }

  /** Persists the manual order of cards within a column (project ids in their new order). */
  reorderKanbanColumn(freelanceId: number, orderedProjectIds: number[]): Observable<void> {
    return this.http.put<void>(`${this.API_URL}/kanban/${freelanceId}/reorder`, orderedProjectIds);
  }

  /** Downloads an accountant CSV summary of the freelance's projects for the given year (or all years when omitted). */
  downloadYearlySummary(freelanceId: number, year: number | null, language: 'FR' | 'EN' = 'FR'): Observable<Blob> {
    let params = new HttpParams().set('language', language);
    if (year !== null) {
      params = params.set('year', year);
    }
    return this.http.get(`${this.API_URL}/export/csv/${freelanceId}`, { params, responseType: 'blob' });
  }

  /** Project journal notes, newest first. */
  getProjectNotes(projectId: number): Observable<ProjectNote[]> {
    return this.http.get<ProjectNote[]>(`${this.API_URL}/${projectId}/notes`);
  }

  addProjectNote(projectId: number, content: string): Observable<ProjectNote> {
    return this.http.post<ProjectNote>(`${this.API_URL}/${projectId}/notes`, { content });
  }

  updateProjectNote(projectId: number, noteId: number, content: string, version?: number): Observable<ProjectNote> {
    return this.http.put<ProjectNote>(`${this.API_URL}/${projectId}/notes/${noteId}`,
      version !== undefined ? { content, version } : { content });
  }

  deleteProjectNote(projectId: number, noteId: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${projectId}/notes/${noteId}`);
  }

  /** Dashboard statistics for all time, or for one season when a season id is given. */
  getDashboardStats(freelanceId: number, seasonId?: number | null): Observable<DashboardStatsDto> {
    return this.http.get<DashboardStatsDto>(`${this.API_URL}/stats/dashboard/${freelanceId}`,
      { params: seasonParams(seasonId) });
  }
}

function seasonParams(seasonId?: number | null): HttpParams {
  return seasonId === undefined || seasonId === null ? new HttpParams() : new HttpParams().set('seasonId', seasonId);
}
