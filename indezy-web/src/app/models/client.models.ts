// Client related interfaces and types

import { ActivityReportLayout, DocumentLanguage } from './activity-report.models';

/** How the client wants activity reports printed; unset fields use the defaults. */
export interface ActivityReportTemplateFields {
  activityReportTitle?: string;
  activityReportLayout?: ActivityReportLayout;
  activityReportShowsLocation?: boolean;
  activityReportLanguage?: DocumentLanguage;
  activityReportFooter?: string;
}

/** What the client's invoices state of it. */
export interface ClientBillingFields {
  /** 9 digits. */
  siren?: string;
  /** 14 digits (optional; SIREN is derived from its first 9 digits when blank). */
  siret?: string;
  /** Intra-community VAT number, starting with the country code. */
  vatNumber?: string;
}

export type ClientStatus = 'ACTIVE' | 'INACTIVE' | 'ESN';

export interface ClientDto extends ActivityReportTemplateFields, ClientBillingFields {
  /** The version read: sent back with a change, which the server refuses when the record changed meanwhile. */
  version?: number;
  id: number;
  companyName: string;
  address?: string;
  city: string;
  domain?: string;
  isFinal: boolean;
  notes?: string;
  rating?: number;
  isBlacklisted?: boolean;
  blacklistReason?: string;
  freelanceId?: number;
  totalProjects?: number;
  totalContacts?: number;
  averageDailyRate?: number;
  // Legacy properties for compatibility
  name?: string;
  industry?: string;
  website?: string;
  status?: ClientStatus;
  createdAt?: Date;
  updatedAt?: Date;
}

export interface CreateClientDto extends ActivityReportTemplateFields, ClientBillingFields {
  companyName: string;
  address?: string;
  city: string;
  domain?: string;
  isFinal: boolean;
  notes?: string;
  rating?: number;
  isBlacklisted?: boolean;
  blacklistReason?: string;
  freelanceId?: number;
  // Legacy properties for compatibility
  name?: string;
  industry?: string;
  website?: string;
  status?: ClientStatus;
}

export interface UpdateClientDto extends Partial<CreateClientDto> {
  /** The version read: sent back with a change, which the server refuses when the record changed meanwhile. */
  version?: number;
  id: number;
}

/** Whether a company is still in business: closed in the public directory, or under insolvency proceedings in the BODACC. */
export interface CompanyHealth {
  /** False without a SIREN, or when neither source answered. */
  checked: boolean;
  closed: boolean;
  procedure?: 'SAUVEGARDE' | 'REDRESSEMENT' | 'LIQUIDATION' | 'OTHER' | null;
  procedureOn?: string | null;
}

/**
 * How a company (an ESN or a client) dealt with the workspace, from its own records: the opportunities, the share past
 * the interviews that reached an offer, the median days to an outcome, the ESN's margin on the client's rate, and how
 * soon its contacts answer; a figure is null until something backs it.
 */
export interface CompanyScorecard {
  opportunities: number;
  open: number;
  won: number;
  offerRate: number | null;
  processDays: number | null;
  processes: number;
  marginMin: number | null;
  marginMax: number | null;
  margins: number;
  answerDays: number | null;
  paymentDays?: number | null;
  paidInvoices?: number;
}
