export interface MissionLogEntry {
  id: number;
  projectId: number;
  weekStart: string;
  summary: string;
  impactTags: string[];
  includeInCra: boolean;
  version?: number;
  updatedAt?: string;
}

export interface MissionLogWrite {
  weekStart: string;
  summary: string;
  impactTags: string[];
  includeInCra: boolean;
  version?: number;
}

export interface MissionLogSynthesis {
  usedAi: boolean;
  entriesCount: number;
  bullets: string[];
  renewalPitch: string;
}
