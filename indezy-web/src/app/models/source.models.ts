// Source related interfaces and types

export type SourceType = 'JOB_BOARD' | 'SOCIAL_MEDIA' | 'EMAIL' | 'CALL' | 'SMS' | 'REFERRAL' | 'NETWORK';

export interface SourceDto {
  /** The version read: sent back with a change, which the server refuses when the record changed meanwhile. */
  version?: number;
  id?: number;
  name: string;
  type: SourceType;
  link?: string;
  isListing?: boolean;
  popularityRating?: number;
  usefulnessRating?: number;
  notes?: string;
  freelanceId: number;
  totalProjects?: number;
  wonProjects?: number;
  conversionRate?: number;
  averageDailyRate?: number;
  createdAt?: Date;
  updatedAt?: Date;
}

