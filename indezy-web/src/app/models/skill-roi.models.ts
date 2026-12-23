export interface SkillLift {
  skill: string;
  sampleCount: number;
  incrementalOffers: number;
  medianTjm: number | null;
  medianDeltaEur: number | null;
  recent30dCount: number;
  prior60dCount: number;
}

export interface SkillRoiReport {
  profileSkills: string[];
  baselineOffers: number;
  baselineMedianTjm: number | null;
  minSampleThreshold: number;
  topAdjacentSkills: SkillLift[];
}
