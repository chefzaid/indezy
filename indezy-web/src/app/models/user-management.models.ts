import { VehicleType } from './expense.models';
// User management related interfaces and types

export type SkillLevel = 'BEGINNER' | 'INTERMEDIATE' | 'ADVANCED' | 'EXPERT';

/** What the profile says about one of its skills: a level, years of experience, or both. */
export interface SkillDetail {
  level?: SkillLevel;
  years?: number;
}

export interface UserProfile {
  id: number;
  firstName: string;
  lastName: string;
  email: string;
  phone?: string;
  birthDate?: string;
  address?: string;
  city?: string;
  avatar?: string;
  bio?: string;
  company?: string;
  position?: string;
  website?: string;
  linkedin?: string;
  github?: string;
  skills?: string[];
  /** A level and years of experience for some of the skills, keyed by skill. */
  skillDetails?: Record<string, SkillDetail>;
  languages?: string[];
  targetDailyRate?: number | null;
  /** Days to bill in a year, compared on the dashboard with the validated activity reports. */
  billedDaysTarget?: number | null;
  /** The longest acceptable drive to a mission, one way at rush hour, in minutes. */
  maxDriveMinutes?: number | null;
  /** The longest acceptable public transport trip, one way at rush hour, in minutes. */
  maxTransitMinutes?: number | null;
  /** How much each part of the offers' match score counts: 0 not at all, 1 as usual, 2 double; skills 1 or 2. */
  matchWeightSkills?: number | null;
  matchWeightRate?: number | null;
  matchWeightPlace?: number | null;
  matchWeightStart?: number | null;
  /** What a kilometre driven costs, in euros. */
  kmRate?: number | null;
  /** The monthly public transport pass, in euros. */
  transitPassMonthly?: number | null;
  /** ISO day (yyyy-MM-dd) the workspace is next available from, which offers' start dates are matched against. */
  availabilityDate?: string | null;
  /** Reversion rate (%) synced with the freelance workspace record. */
  reversionRate?: number | null;
  /** Income tax rate (%) synced with the freelance workspace record. */
  incomeTaxRate?: number | null;
  /** Public profile URL slug, present only while the public profile is enabled. */
  publicProfileSlug?: string | null;
  notifications?: UserNotificationSettings;
  preferences?: UserPreferences;
  version?: number;
}

/** A section of the weekly digest, which the account can leave out. */
export type DigestSection = 'PIPELINE' | 'OVERDUE_INVOICES' | 'INTERVIEWS' | 'FOLLOW_UPS' | 'QUIET_OPPORTUNITIES' | 'MISSIONS_ENDING' | 'OFFERS' |
  'NETWORK_TAGS' | 'NETWORK_FOLLOWED' | 'NETWORK_MISSIONS' | 'NETWORK_ACTIVITY';

/** The digest's sections about the member network, offered while it is on. */
export const NETWORK_DIGEST_SECTIONS: readonly DigestSection[] = ['NETWORK_TAGS', 'NETWORK_FOLLOWED', 'NETWORK_MISSIONS', 'NETWORK_ACTIVITY'];

/** The digest's sections in the order the email gives them. */
export const DIGEST_SECTIONS: DigestSection[] = ['PIPELINE', 'OVERDUE_INVOICES', 'INTERVIEWS', 'FOLLOW_UPS', 'QUIET_OPPORTUNITIES',
  'MISSIONS_ENDING', 'OFFERS', 'NETWORK_TAGS', 'NETWORK_FOLLOWED', 'NETWORK_MISSIONS', 'NETWORK_ACTIVITY'];

/** Which notifications the account gets, by event and channel. */
export interface UserNotificationSettings {
  /** The weekly digest, by email on Mondays. */
  weeklyReports: boolean;
  /** The digest's sections kept; the others are left out. */
  weeklyDigestSections: DigestSection[];
  /** An email for each call a recruiter books through the booking link. */
  bookingEmails: boolean;
  /** The count of the saved searches' new offers next to Offers in the menu. */
  newOffersBadge: boolean;
  /** An email when member network messages stay unread for an hour. */
  messageEmails: boolean;
  /** Whether this deployment can send emails at all; read-only. */
  emailsAvailable: boolean;
  version?: number;
}

export interface UserPreferences {
  theme: 'light' | 'dark' | 'auto';
  language: string;
  inactivityDays: number;
  /** Days a message sent to a contact waits for an answer before the dashboard says to follow up. */
  followUpDays?: number;
  /** Archive opportunities idle for the inactivity period, every night. */
  autoArchive?: boolean;
  /** Years without exchange after which contacts are anonymized every night; 0 for never. */
  contactRetentionYears?: number;
  /** Let the won missions' rates count, anonymized, in the network's rate benchmark. */
  shareRates?: boolean;
  /** Whether the records of the ESNs dealt with count, anonymized, in the ESN scorecards across members; on unless turned off. */
  shareEsnRecords?: boolean;
  /** Whether the daily autopilot run triages the new offers that fit overnight, from the AI allowance; off unless turned on. */
  autopilot?: boolean;
  /** The car driven to missions, for the kilometre scale: its fiscal horsepower (3 for 3 CV and less, 7 for 7 CV and more), null when not given, and whether it is electric. */
  vehicleType?: VehicleType | null;
  vehicleHorsepower?: number | null;
  vehicleElectric?: boolean;
  /** The dashboard's blocks in the account's order, shown or hidden. */
  dashboardWidgets?: DashboardWidget[];
  version?: number;
}

/** The blocks of the dashboard's overview. */
export type DashboardWidgetId = 'STATS' | 'CHARTS' | 'REMINDERS' | 'OFFERS' | 'ANALYTICS' | 'RECENT';

export interface DashboardWidget {
  id: DashboardWidgetId;
  visible: boolean;
}

export interface PasswordChangeRequest {
  currentPassword: string;
  newPassword: string;
  confirmPassword: string;
  version?: number;
}

export type WorkspaceImportKind = 'SOURCES' | 'CLIENTS' | 'CONTACTS' | 'SEASONS' | 'PROJECTS' | 'PROJECT_NOTES'
  | 'BILLING' | 'INVOICES' | 'QUOTES' | 'EXPENSES' | 'ACTIVITY_REPORTS' | 'PURCHASE_ORDERS'
  | 'CONTACT_INTERACTIONS' | 'CONTACT_RELATIONS' | 'EXPERIENCES' | 'EDUCATIONS' | 'TRAININGS'
  | 'CV_PROFILES' | 'TESTIMONIALS' | 'EMAIL_TEMPLATES' | 'PIPELINE_TEMPLATES' | 'OFFER_SEARCHES'
  | 'SIMULATION_SCENARIOS' | 'RECURRING_EXPENSES' | 'UNAVAILABILITY_PERIODS' | 'PROJECT_REFERRALS'
  | 'PROJECT_MILESTONES' | 'PROJECT_TIME_ENTRIES' | 'MISSION_LOG_ENTRIES'
  | 'PROJECT_SUBCONTRACTORS' | 'SUBCONTRACTOR_ENTRIES' | 'MISSION_TRANSITION_PLANS';

/** One record of an imported file: new, already in the workspace, or left out with why. */
export interface WorkspaceImportItem {
  label: string;
  status: 'NEW' | 'DUPLICATE' | 'INVALID';
  reason?: string;
}

export interface WorkspaceImportSection {
  kind: WorkspaceImportKind;
  total: number;
  added: number;
  duplicates: number;
  invalid: number;
  /** The first 200 records; the counts cover them all. */
  items: WorkspaceImportItem[];
}

/** What importing an account export adds to the workspace; `applied` is false for a preview. */
export interface WorkspaceImportReport {
  applied: boolean;
  sections: WorkspaceImportSection[];
}

/** Per-category byte counts contributing to the account storage quota. */
export interface StorageBreakdown {
  projectAttachments: number;
  complianceDocuments: number;
  expenseReceipts: number;
  profileCv: number;
  billingDocuments: number;
  networkFiles: number;
  supportAttachments: number;
}

/** Live account + workspace storage consumption against the configured per-user quota. */
export interface StorageUsage {
  usedBytes: number;
  quotaBytes: number;
  remainingBytes: number;
  percentUsed: number;
  breakdown: StorageBreakdown;
}
