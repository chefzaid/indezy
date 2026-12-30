import { Location, formatNumber } from '@angular/common';
import { TranslateService } from '@ngx-translate/core';
import { ActivityReport, ProjectDto } from '../../../models';
import { missionLastDay } from '../../../services/project/project-filter.util';
import { ClientEmailDialogData } from '../../../shared/components/client-email-dialog/client-email-dialog.component';
import { documentLanguage } from '../../../shared/locale/app-locale';
import { countKey } from '../../../shared/utils/count-key';
import { ActivityValidatorDialogData, ValidatorCompany } from './activity-validator-dialog.component';

/** Builds the email subject & body for sending an activity-report validation link. */
export function buildActivityLinkEmail(
  translate: TranslateService,
  locale: string,
  monthLabel: string,
  role: string | undefined,
  workedDays: number,
  link: string | undefined
): { subject: string; body: string } {
  const params = {
    month: monthLabel,
    role,
    days: formatNumber(workedDays, locale, '1.0-1'),
    link
  };
  return {
    subject: translate.instant('activityReports.link.emailSubject', params),
    body: translate.instant(countKey('activityReports.link.emailBody', workedDays), params)
  };
}

/** Builds the `mailto:` href for sending an activity-report validation link. */
export function buildActivityLinkMailto(subject: string, body: string): string {
  return `mailto:?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`;
}

/** Builds dialog configuration for emailing the validation link to an approver contact. */
export function buildActivityClientEmailData(
  translate: TranslateService,
  approverId: number,
  projectId: number | null,
  email: { subject: string; body: string }
): ClientEmailDialogData {
  return {
    title: translate.instant('activityReports.link.email'),
    clientId: approverId,
    projectId,
    language: documentLanguage(translate),
    write: (firstName, signature) => ({
      subject: email.subject,
      body: (firstName ? email.body.replace(/^([^,\n]+),/, `$1 ${firstName},`) : email.body)
        + (signature ? `\n${signature}` : '')
    })
  };
}

/** Builds dialog configuration for picking 1 or 2 mission report validators (ESN first, then final client). */
export function buildActivityValidatorDialogData(
  project: ProjectDto,
  report: ActivityReport | undefined,
  sending: boolean
): ActivityValidatorDialogData {
  const companies: ValidatorCompany[] = [];
  if (project.middlemanId) {
    companies.push({ id: project.middlemanId, name: project.middlemanName ?? '' });
  }
  if (project.clientId) {
    companies.push({ id: project.clientId, name: project.clientName ?? '' });
  }
  return {
    companies,
    contactId: report?.validatorContactId,
    ...(report?.secondaryValidatorContactId ? { secondaryContactId: report.secondaryValidatorContactId } : {}),
    sending
  };
}

/** Builds the absolute hash URL for a newly issued activity-report validation token. */
export function buildActivityValidationUrl(location: Location, baseURI: string, token: string): string {
  const path = location.prepareExternalUrl('/activity-report');
  return `${new URL(path, baseURI).href}#${token}`;
}

/** Produces a filesystem-safe slug (<= 40 chars) from a mission role for the CRA PDF filename. */
export function buildActivityRoleSlug(role?: string | null): string {
  const clean = (role ?? '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
    .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
  if (clean.length <= 40) {
    return clean;
  }
  const cut = clean.lastIndexOf('-', 40);
  return cut > 0 ? clean.slice(0, cut) : clean.slice(0, 40);
}

/** Computes the initial month to open for a mission, clamped within its start and end dates when known. */
export function computeActivityInitialMonth(project: ProjectDto, today: Date = new Date()): { year: number; month: number } {
  let current = today.getFullYear() * 12 + today.getMonth();
  const start = monthIndex(project.startDate);
  if (start !== undefined && current < start) {
    current = start;
  }
  const end = monthIndex(missionLastDay(project));
  if (end !== undefined && current > end) {
    current = end;
  }
  return { year: Math.floor(current / 12), month: (current % 12) + 1 };
}

function monthIndex(isoDate?: string): number | undefined {
  if (!isoDate) {
    return undefined;
  }
  const [year, month] = isoDate.split('-').map(Number);
  return year * 12 + month - 1;
}
