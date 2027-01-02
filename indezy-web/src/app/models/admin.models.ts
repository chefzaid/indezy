/** Features an administrator can turn off without redeploying. */
export type FeatureFlag = 'OFFER_FEED' | 'PUBLIC_PROFILES' | 'DATA_IMPORT' | 'YEARLY_REVIEW' | 'SOCIAL_NETWORK' | 'AI' | 'WEBHOOKS' | 'BOOKINGS';

/** What the signed-in account may open. */
export interface Capabilities {
  admin: boolean;
  features: Record<FeatureFlag, boolean>;
}

/** A help article's answers to Was this helpful? over the last 90 days. */
export interface HelpFeedbackTotals {
  slug: string;
  helpful: number;
  unhelpful: number;
}

export interface AdminOverview {
  accounts: number;
  disabledAccounts: number;
  signupsLast30Days: number;
  /** Workspaces using each feature, or accounts with each setting on. */
  featureWorkspaces: Record<string, number>;
}

export type AdminAccountStatus = 'all' | 'active' | 'disabled' | 'deleted' | 'unverified';

export interface AdminAccount {
  id: number;
  email: string;
  firstName: string;
  lastName: string;
  createdAt: string;
  disabledAt?: string | null;
  deleted: boolean;
  admin: boolean;
  emailVerified?: boolean;
  twoFactorEnabled?: boolean;
  lastLoginAt?: string | null;
  version?: number;
}

export interface AdminAccountPage {
  accounts: AdminAccount[];
  total: number;
  page: number;
  size: number;
}

export interface FeatureState {
  flag: FeatureFlag;
  enabled: boolean;
  version?: number;
}

export interface SanctionedMember {
  accountId: number;
  handle: string | null;
  name: string | null;
  banned: boolean;
  bannedAt: string | null;
  suspendedUntil: string | null;
  version?: number;
}

export interface AiFeatureSpend {
  feature: string;
  requests: number;
  inputTokens: number;
  outputTokens: number;
  costMicros: number;
}

export interface AiAccountSpend {
  accountId: number;
  email: string;
  requests: number;
  costMicros: number;
  ownKey: boolean;
}

export interface AiSpendSummary {
  month: string;
  totalRequests: number;
  totalCostMicros: number;
  indezyKeyCostMicros: number;
  ownKeyCostMicros: number;
  byFeature: AiFeatureSpend[];
  topAccounts: AiAccountSpend[];
}
