export type MilestoneStatus = 'PLANNED' | 'READY' | 'INVOICED' | 'PAID';

export interface ProjectMilestone {
  id: number;
  projectId: number;
  title: string;
  percentage: number | null;
  amountHt: number;
  dueDate: string | null;
  status: MilestoneStatus;
  invoiceId: number | null;
  sortOrder: number;
  version?: number;
}

export interface MilestoneWrite {
  title: string;
  percentage?: number | null;
  amountHt?: number | null;
  dueDate?: string | null;
  status?: MilestoneStatus;
  allowOver100Pct?: boolean;
}

export interface MilestoneSummary {
  fixedBudget: number;
  totalAllocatedHt: number;
  totalAllocatedPct: number;
  invoicedHt: number;
  paidHt: number;
  exceedsBudget: boolean;
  milestones: ProjectMilestone[];
}

export interface ProjectTimeEntry {
  id: number;
  projectId: number;
  workedOn: string;
  days: number;
  note: string | null;
}

export interface TimeTrackingSummary {
  fixedBudget: number;
  totalLoggedDays: number;
  effectiveDailyRate: number | null;
  targetDailyRate: number | null;
  targetGapPct: number | null;
  health: 'HEALTHY' | 'WATCH' | 'DANGER' | 'NEUTRAL';
  entries: ProjectTimeEntry[];
}
