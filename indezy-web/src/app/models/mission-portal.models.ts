export interface MissionPortalLink {
  id: number;
  projectId: number;
  label: string;
  recipientEmail?: string | null;
  expiresAt?: string | null;
  revokedAt?: string | null;
  active: boolean;
  showCras: boolean;
  showInvoices: boolean;
  showCompliancePack: boolean;
  showPurchaseOrders: boolean;
  allowTestimonial: boolean;
  openCount: number;
  lastOpenedAt?: string | null;
  createdAt: string;
  version: number;
}

export interface CreatedMissionPortalLink {
  link: MissionPortalLink;
  token: string;
}

export interface CreateMissionPortalRequest {
  label: string;
  recipientEmail?: string | null;
  expiresAt?: string | null;
  showCras?: boolean;
  showInvoices?: boolean;
  showCompliancePack?: boolean;
  showPurchaseOrders?: boolean;
  allowTestimonial?: boolean;
  sendEmail?: boolean;
}

export interface PatchMissionPortalRequest {
  label?: string;
  recipientEmail?: string | null;
  expiresAt?: string | null;
  clearExpiry?: boolean;
  showCras?: boolean;
  showInvoices?: boolean;
  showCompliancePack?: boolean;
  showPurchaseOrders?: boolean;
  allowTestimonial?: boolean;
  version?: number;
}

export interface PublicMissionPortal {
  label: string;
  seller: { name: string; accentColor?: string | null; siret?: string | null; email?: string | null };
  missionRole: string;
  clientName?: string | null;
  startDate?: string | null;
  endDate?: string | null;
  showCras: boolean;
  showInvoices: boolean;
  showCompliancePack: boolean;
  showPurchaseOrders: boolean;
  allowTestimonial: boolean;
  cras: {
    id: number;
    year: number;
    month: number;
    status: string;
    workedDays: number;
    validatorName?: string | null;
    decidedAt?: string | null;
    decisionComment?: string | null;
  }[];
  invoices: {
    id: number;
    number: string;
    status: string;
    issueDate?: string | null;
    dueDate?: string | null;
    totalTtc: number;
    currency: string;
  }[];
  purchaseOrders: {
    id: number;
    number: string;
    periodStart?: string | null;
    periodEnd?: string | null;
    dayCeiling?: number | null;
    workedDays: number;
    amountCeiling?: number | null;
    consumedAmount: number;
    level: string;
  }[];
  complianceDocuments: {
    id: number;
    type: string;
    label: string;
    fileName: string;
    issuedOn?: string | null;
    expiresOn?: string | null;
    sizeBytes: number;
  }[];
}
