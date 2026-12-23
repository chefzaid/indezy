export interface SubcontractorEntry {
  id: number;
  subcontractorId: number;
  month: string;
  days: number | null;
  costHt: number;
  supplierInvoiceRef: string | null;
  paidOn: string | null;
  expenseId: number | null;
}

export interface ProjectSubcontractor {
  id: number;
  projectId: number;
  contactId: number | null;
  networkMemberId: number | null;
  partnerName: string;
  dailyCostHt: number | null;
  fixedCostHt: number | null;
  role: string | null;
  notes: string | null;
  totalDays: number;
  totalCostHt: number;
  entries: SubcontractorEntry[];
  version?: number;
}

export interface SubcontractingSummary {
  grossRevenueHt: number;
  totalSubcontractedCostHt: number;
  netMarginHt: number;
  netMarginPct: number;
  subcontractors: ProjectSubcontractor[];
}
