import { ActivityReport, ActivityReportDay, ActivityReportUpdate } from '../../../models/activity-report.models';
import { buildActivityRoleSlug } from './activity-report-validator.helper';

/** Whether the report can currently be edited (not invoiced, and in DRAFT or REJECTED status). */
export function isActivityReportEditable(report?: ActivityReport): boolean {
  return !report?.invoiceId && (report?.status === 'DRAFT' || report?.status === 'REJECTED');
}

/** Formats the comma-separated list of designated validator names for the card summary. */
export function formatActivityValidatorNames(report?: ActivityReport): string {
  return [report?.validatorContactName, report?.secondaryValidatorContactName].filter(Boolean).join(', ');
}

/** Merges updated validator contact metadata onto the currently edited report without clobbering unsaved days. */
export function mergeActivityReportValidator(current: ActivityReport, updated: ActivityReport): ActivityReport {
  return {
    ...current,
    validatorContactId: updated.validatorContactId,
    validatorContactName: updated.validatorContactName,
    secondaryValidatorContactId: updated.secondaryValidatorContactId,
    secondaryValidatorContactName: updated.secondaryValidatorContactName
  };
}

/** Builds the PUT payload for saving activity report days, comment, and optimistic-lock version. */
export function buildActivityReportUpdate(comment: string, days: ActivityReportDay[], version?: number): ActivityReportUpdate {
  return {
    comment: comment.trim() || undefined,
    days,
    ...(version !== undefined ? { version } : {})
  };
}

/** Builds the deterministic PDF download filename for an activity report month. */
export function buildActivityReportPdfFilename(year: number, month: number, role?: string | null): string {
  const paddedMonth = String(month).padStart(2, '0');
  const slug = buildActivityRoleSlug(role);
  return `CRA-${year}-${paddedMonth}${slug ? `-${slug}` : ''}.pdf`;
}
