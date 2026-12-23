import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import {
  ContractAnalysisApplyRequest,
  ContractAnalysisApplyResponse,
  ContractAnalysisResult
} from '../../models';

@Injectable({ providedIn: 'root' })
export class ContractAnalysisService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiUrl;

  analyze(projectId: number, file: File): Observable<ContractAnalysisResult> {
    const form = new FormData();
    form.append('file', file, file.name);
    return this.http.post<ContractAnalysisResult>(`${this.api}/projects/${projectId}/contract-analysis`, form);
  }

  apply(projectId: number, request: ContractAnalysisApplyRequest): Observable<ContractAnalysisApplyResponse> {
    return this.http.post<ContractAnalysisApplyResponse>(`${this.api}/projects/${projectId}/contract-analysis/apply`, request);
  }
}
