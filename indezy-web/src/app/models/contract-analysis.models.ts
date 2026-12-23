import { ContractPoint, ProjectDto } from './project.models';

export type ContractFindingSeverity = 'OK' | 'WATCH' | 'RISK';

export interface ExtractedPo {
  number?: string | null;
  periodStart?: string | null;
  periodEnd?: string | null;
  dayCeiling?: number | null;
  amountCeiling?: number | null;
  dailyRate?: number | null;
  paymentTermDays?: number | null;
}

export interface ContractFinding {
  point: ContractPoint;
  severity: ContractFindingSeverity;
  title: string;
  explanation: string;
  quote?: string | null;
}

export interface ContractAnalysisResult {
  fileName: string;
  aiPowered: boolean;
  purchaseOrder?: ExtractedPo | null;
  nonSolicitationMonths?: number | null;
  missionEndDate?: string | null;
  findings: ContractFinding[];
  summary: string;
}

export interface ContractCheckUpdate {
  point: ContractPoint;
  checked: boolean;
  note?: string | null;
}

export interface ContractAnalysisApplyRequest {
  applyPurchaseOrder: boolean;
  purchaseOrder?: ExtractedPo | null;
  applyNonSolicitation: boolean;
  nonSolicitationMonths?: number | null;
  applyEndDate: boolean;
  missionEndDate?: string | null;
  checks: ContractCheckUpdate[];
  version?: number;
}

export interface ContractAnalysisApplyResponse {
  project: ProjectDto;
  createdPurchaseOrder?: unknown;
}
