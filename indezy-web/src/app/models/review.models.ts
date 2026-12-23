import { LostReason } from './project.models';

/** A won mission's share of the year; `reported` when its days come from activity reports, else estimated. */
export interface YearlyReviewMission {
  projectId: number;
  role: string;
  clientName?: string;
  dailyRate?: number;
  start: string;
  end?: string;
  days: number;
  reported: boolean;
  revenue?: number;
}

/** Revenue (€), days worked, the average daily rate they make and the number of missions. */
export interface YearlyReviewTotals {
  revenue: number;
  days: number;
  averageDailyRate?: number;
  missions: number;
}

export interface YearlyReviewPipeline {
  opened: number;
  won: number;
  lost: number;
  conversionRate?: number;
  lostReasons: { reason: LostReason; count: number }[];
}

/** Actual billing, expenses, quotes, trainings and testimonials for the reviewed year. */
export interface YearlyReviewFinancials {
  invoicedHt: number;
  paidTtc: number;
  creditNotesHt: number;
  forfaitInvoicedHt: number;
  expensesHt: number;
  expensesTtc: number;
  netResultHt: number;
  quotesSent: number;
  quotesAccepted: number;
  quoteConversionRate?: number | null;
  trainingsCount: number;
  trainingHours: number;
  certificationsEarned: number;
  testimonialsReceived: number;
  testimonialsApproved: number;
}

/** A freelancer's year: missions, revenue against the year before, opportunities, skills asked for and network. */
export interface YearlyReview {
  year: number;
  name: string;
  missions: YearlyReviewMission[];
  totals: YearlyReviewTotals;
  previousYear: YearlyReviewTotals;
  pipeline: YearlyReviewPipeline;
  topSkills: { skill: string; count: number }[];
  network: { clients: number; esns: number; contacts: number; exchanges: number };
  billedDaysTarget?: number | null;
  financials?: YearlyReviewFinancials | null;
}
