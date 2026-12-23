/** A job-hunting season: a bounded prospection period with its own pipeline and dashboard. */
export interface Season {
  id?: number;
  /** The version read, refused on save when another tab saved the season meanwhile. */
  version?: number;
  name: string;
  /** ISO date (yyyy-MM-dd). */
  startDate: string;
  /** ISO date (yyyy-MM-dd); absent while the season is still running. */
  endDate?: string | null;
  /** Set when the season was explicitly closed (including when closed on its start day). */
  closed?: boolean | null;
  objective?: string | null;
  targetDailyRate?: number | null;
  freelanceId?: number;
  /** Whether the season covers today (computed by the backend). */
  active?: boolean;
  projectCount?: number;
}
