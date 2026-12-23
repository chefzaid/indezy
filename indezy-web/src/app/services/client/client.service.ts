import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, of } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ClientDto, CompanyHealth, CompanyScorecard, CreateClientDto, UpdateClientDto } from '../../models/client.models';
import { AuthService } from '../auth/auth.service';
import { BulkDeleteResult } from '../../models/bulk.models';

@Injectable({
  providedIn: 'root'
})
export class ClientService {
  private readonly API_URL = `${environment.apiUrl}/clients`;
  private readonly authService = inject(AuthService);

  constructor(private readonly http: HttpClient) {}

  /** Clients of the signed-in freelance; screens must never list other accounts' clients. */
  getForCurrentFreelance(): Observable<ClientDto[]> {
    const freelanceId = this.authService.getUser()?.id;
    return freelanceId ? this.getByFreelanceId(freelanceId) : of([]);
  }

  getById(id: number): Observable<ClientDto> {
    return this.http.get<ClientDto>(`${this.API_URL}/${id}`);
  }

  /** Whether the client is still in business, from its SIREN. */
  getHealth(id: number, refresh = false): Observable<CompanyHealth> {
    const query = refresh ? '?refresh=true' : '';
    return this.http.get<CompanyHealth>(`${this.API_URL}/${id}/health${query}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** How the company dealt with the workspace, from its own opportunities and exchanges. */
  getScorecard(id: number): Observable<CompanyScorecard> {
    return this.http.get<CompanyScorecard>(`${this.API_URL}/${id}/scorecard`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  getByFreelanceId(freelanceId: number): Observable<ClientDto[]> {
    return this.http.get<ClientDto[]>(`${this.API_URL}/by-freelance/${freelanceId}`);
  }

  create(client: CreateClientDto): Observable<ClientDto> {
    return this.http.post<ClientDto>(this.API_URL, client);
  }

  update(id: number, client: UpdateClientDto): Observable<ClientDto> {
    return this.http.put<ClientDto>(`${this.API_URL}/${id}`, client);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}`);
  }

  /** Deletes the picked clients, keeping those still linked to missions. */
  deleteAll(ids: number[]): Observable<BulkDeleteResult> {
    return this.http.post<BulkDeleteResult>(`${this.API_URL}/bulk-delete`, { ids });
  }
}
