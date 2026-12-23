// Monthly activity reports (CRA) of accepted missions

export type ActivityReportStatus = 'DRAFT' | 'SUBMITTED' | 'VALIDATED' | 'REJECTED';

/** A day worked without saying where (the default), on site, remote, or an absence. */
export type ActivityDayType = 'WORKED' | 'ONSITE' | 'REMOTE' | 'ABSENCE';

export type ActivityReportLayout = 'DAILY_TABLE' | 'CALENDAR_GRID';

export type DocumentLanguage = 'FR' | 'EN';

export type PublicHolidayName =
  | 'NEW_YEAR' | 'EASTER_MONDAY' | 'LABOUR_DAY' | 'VICTORY_DAY' | 'ASCENSION' | 'WHIT_MONDAY'
  | 'BASTILLE_DAY' | 'ASSUMPTION' | 'ALL_SAINTS' | 'ARMISTICE' | 'CHRISTMAS';

/** Status pill colors, dark enough to carry white text (4.5:1 contrast at least). */
export const ACTIVITY_REPORT_STATUS_COLORS: Record<ActivityReportStatus, string> = {
  DRAFT: '#64748b',
  SUBMITTED: '#b45309',
  VALIDATED: '#15803d',
  REJECTED: '#b91c1c'
};

/** The half of a day a half-day entry covers. */
export type ActivityDayPeriod = 'MORNING' | 'AFTERNOON';

/**
 * One recorded entry of a day: the full day, or its morning or afternoon, a day holding at most one of each; days
 * without an entry were not worked. Dates are ISO `yyyy-MM-dd`.
 */
export interface ActivityReportDay {
  date: string;
  type: ActivityDayType;
  halfDay: boolean;
  /** The half a half day covers; the server tells it of every half day. */
  period?: ActivityDayPeriod | null;
}

export interface PublicHoliday {
  date: string;
  holiday: PublicHolidayName;
}

export interface ActivityReport {
  /** Absent until the month is saved for the first time. */
  id?: number;
  projectId?: number;
  year: number;
  month: number;
  status: ActivityReportStatus;
  comment?: string;
  days: ActivityReportDay[];
  publicHolidays: PublicHoliday[];
  businessDays: number;
  workedDays: number;
  onsiteDays: number;
  remoteDays: number;
  absenceDays: number;
  dailyRate?: number;
  /** Worked days × daily rate, excluding VAT. */
  amount?: number;
  missionStart?: string;
  missionEnd?: string;
  /** The mission's primary and optional secondary validators, emailed the validation link when the report is sent. */
  validatorContactId?: number;
  validatorContactName?: string;
  secondaryValidatorContactId?: number;
  secondaryValidatorContactName?: string;
  submittedAt?: string;
  linkExpiresAt?: string;
  validatorName?: string;
  decidedAt?: string;
  decisionComment?: string;
  invoiceId?: number | null;
  invoiceNumber?: string | null;
  version?: number;
}

export interface ActivityReportUpdate {
  comment?: string;
  days: ActivityReportDay[];
  version?: number;
}

/** A new validation link: the token is shown once, the server keeps only its hash. */
export interface ActivityReportLink {
  token: string;
  expiresAt: string;
  report: ActivityReport;
  /** The validator the link was emailed to; absent when it was not sent, for the freelancer to pass on. */
  emailedTo?: string;
}

/** What the client or ESN sees through the validation link. */
export interface PublicActivityReport {
  consultantName: string;
  clientName: string;
  middlemanName?: string;
  missionRole: string;
  showsLocation: boolean;
  /** Designated validator contact full names for quick prefill/selection. */
  validatorNames?: string[];
  report: ActivityReport;
}

export interface ActivityReportDecision {
  approved: boolean;
  validatorName: string;
  comment?: string;
}
