export interface MissionTransitionPlanView {
  projectId: number;
  projectRole: string;
  triggered: boolean;
  triggerReason: string | null;
  targetEndDate: string | null;
  daysRemaining: number | null;
  poConsumptionPct: number | null;
  dismissed: boolean;
  dismissedAt: string | null;
  scheduledAvailabilityFlipDate: string | null;
  stepRenewalDone: boolean;
  stepMissionLogDone: boolean;
  stepOutreachDone: boolean;
  stepAvailabilityDone: boolean;
  stepAlertsDone: boolean;
  version: number | null;
}

export interface MissionTransitionPlanUpdate {
  scheduledAvailabilityFlipDate?: string | null;
  dismissed?: boolean | null;
  stepRenewalDone?: boolean | null;
  stepMissionLogDone?: boolean | null;
  stepOutreachDone?: boolean | null;
  stepAvailabilityDone?: boolean | null;
  stepAlertsDone?: boolean | null;
  version?: number | null;
}
