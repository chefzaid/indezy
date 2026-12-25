import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import {
  AiReviewResponse,
  AreArceComparison,
  ComparisonResponse,
  CrossoverResponse,
  ExpensesBreakdown,
  HoldingProjection,
  LegalStatus,
  LeversAnalysis,
  MultiYearProjection,
  MultiYearStep,
  OptimizationObjective,
  OptimizeResponse,
  PrefillResponse,
  ReverseTjmResult,
  ScenarioRequest,
  SimulationInput,
  SimulationResult,
  SimulationScenario,
  StaffRoiResult,
  SweepResponse,
  VehicleComparison
} from '../../models';

@Injectable({ providedIn: 'root' })
export class SimulatorService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiUrl}/simulators`;

  compare(input: SimulationInput, statuses?: readonly LegalStatus[]): Observable<ComparisonResponse> {
    return this.http.post<ComparisonResponse>(`${this.base}/compare`, { input, statuses: statuses ?? null });
  }

  simulate(input: SimulationInput): Observable<SimulationResult> {
    return this.http.post<SimulationResult>(`${this.base}/simulate`, input);
  }

  expenses(input: SimulationInput): Observable<ExpensesBreakdown> {
    return this.http.post<ExpensesBreakdown>(`${this.base}/expenses`, input);
  }

  vehicle(input: SimulationInput): Observable<VehicleComparison> {
    return this.http.post<VehicleComparison>(`${this.base}/vehicle`, input);
  }

  levers(input: SimulationInput): Observable<LeversAnalysis> {
    return this.http.post<LeversAnalysis>(`${this.base}/levers`, input);
  }

  sweep(input: SimulationInput): Observable<SweepResponse> {
    return this.http.post<SweepResponse>(`${this.base}/sweep`, input);
  }

  crossover(input: SimulationInput, statuses?: readonly LegalStatus[]): Observable<CrossoverResponse> {
    return this.http.post<CrossoverResponse>(`${this.base}/crossover`, { input, statuses: statuses ?? null });
  }

  optimize(input: SimulationInput, objective: OptimizationObjective): Observable<OptimizeResponse> {
    return this.http.post<OptimizeResponse>(`${this.base}/optimize`, { input, objective });
  }

  reverse(input: SimulationInput, targetNetMonthly: number): Observable<ReverseTjmResult> {
    return this.http.post<ReverseTjmResult>(`${this.base}/reverse`, { input, targetNetMonthly });
  }

  areArce(input: SimulationInput, horizonMonths: number): Observable<AreArceComparison> {
    return this.http.post<AreArceComparison>(`${this.base}/are-arce`, { input, horizonMonths });
  }

  staffRoi(input: SimulationInput): Observable<StaffRoiResult> {
    return this.http.post<StaffRoiResult>(`${this.base}/staff-roi`, input);
  }

  holding(input: SimulationInput): Observable<HoldingProjection> {
    return this.http.post<HoldingProjection>(`${this.base}/holding`, input);
  }

  project(baseInput: SimulationInput, steps: MultiYearStep[]): Observable<MultiYearProjection> {
    return this.http.post<MultiYearProjection>(`${this.base}/project`, { baseInput, steps });
  }

  prefill(): Observable<PrefillResponse> {
    return this.http.get<PrefillResponse>(`${this.base}/prefill`);
  }

  parameters(year = 2026): Observable<Record<string, unknown>> {
    return this.http.get<Record<string, unknown>>(`${this.base}/parameters/${year}`);
  }

  listScenarios(): Observable<SimulationScenario[]> {
    return this.http.get<SimulationScenario[]>(`${this.base}/scenarios`);
  }

  createScenario(request: ScenarioRequest): Observable<SimulationScenario> {
    return this.http.post<SimulationScenario>(`${this.base}/scenarios`, request);
  }

  updateScenario(id: number, request: ScenarioRequest): Observable<SimulationScenario> {
    return this.http.put<SimulationScenario>(`${this.base}/scenarios/${id}`, request);
  }

  deleteScenario(id: number): Observable<void> {
    return this.http.delete<void>(`${this.base}/scenarios/${id}`);
  }

  exportPdf(id: number, language: 'FR' | 'EN' = 'FR'): Observable<Blob> {
    return this.http.post(`${this.base}/scenarios/${id}/export/pdf`, null, {
      params: new HttpParams().set('language', language),
      responseType: 'blob'
    });
  }

  exportCsv(id: number): Observable<Blob> {
    return this.http.post(`${this.base}/scenarios/${id}/export/csv`, null, {
      responseType: 'blob'
    });
  }

  aiReview(id: number): Observable<AiReviewResponse> {
    return this.http.post<AiReviewResponse>(`${this.base}/scenarios/${id}/ai-review`, null);
  }
}
