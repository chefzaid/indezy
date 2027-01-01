import { DocumentLanguage } from './activity-report.models';

/** A won mission or past position a CV profile shows, by its id, with its own wording or none. */
export interface CvProfileItem {
  id: number;
  text: string | null;
}

/** What a CV profile is set to; a list left null shows all of the profile's, in its order. */
export interface CvProfileDetails {
  name: string;
  language: DocumentLanguage;
  headline: string | null;
  summary: string | null;
  skills: string[] | null;
  missions: CvProfileItem[] | null;
  positions: CvProfileItem[] | null;
  /** Its dossier's layout: CLASSIC, COMPACT for one or two pages, or MODERN in two columns. */
  style?: CvStyle;
  /** Its headings' colour, as #RRGGBB; none for black. */
  accent?: string | null;
  /** Whether its named dossier shows the profile's photo; the anonymized one never does. */
  photo?: boolean;
  /** The availability its dossier states under the headline, such as "From 5 January, four days a week"; none by default. */
  availability?: string | null;
  /** The daily rate, excluding tax, in euros, its dossier states; none by default. */
  dailyRate?: number | null;
  showEducation?: boolean;
  showCertifications?: boolean;
  showLanguages?: boolean;
  showSummary?: boolean;
  version?: number;
}

/** How a CV profile's dossier is laid out. */
export type CvStyle = 'CLASSIC' | 'COMPACT' | 'MODERN';

/** A CV profile: one positioning of the profile, drawn as its own dossier de compétences. */
export interface CvProfile extends CvProfileDetails {
  id: number;
  isDefault: boolean;
  updatedAt: string | null;
  /** The same profile in the other language, kept in step by Translate (AI); none without one. */
  twinId?: number | null;
  /** Kept for what it was sent with, out of the default and of the limit. */
  archived?: boolean;
  /** Custom display order (lower first). */
  displayOrder?: number | null;
  /** What changed in the facts it relies on since it was last saved or reviewed; empty when it is in step. */
  changes?: CvProfileChange[];
}

/** A change in a fact a CV profile relies on. */
export interface CvProfileChange {
  kind: 'SKILL_REMOVED' | 'SKILL_ADDED' | 'CERTIFICATION_ADDED' | 'CERTIFICATION_REMOVED' | 'ITEM_CHANGED' | 'ITEM_REMOVED' | 'ITEM_ADDED';
  label: string | null;
  /** For an item changed: which of "title", "dates", "stack" did. */
  fields: string[];
}

/** A won mission or past position of the profile, to pick and word. */
export interface CvProfileSource {
  id: number;
  title: string | null;
  description: string | null;
}

/** What a CV profile is written from. */
export interface CvProfileSources {
  headline: string | null;
  summary: string | null;
  skills: string[];
  missions: CvProfileSource[];
  positions: CvProfileSource[];
}

/** A link a CV profile is shared through. */
/** What a link shares: a CV profile, or a CV version kept with an opportunity. */
export type CvShareTarget = { profileId: number } | { versionId: number };

export interface CvShare {
  id: number;
  /** The profile shared, or null when the link shares a CV version. */
  profileId: number | null;
  /** The profile's name, or the version's label. */
  profileName: string | null;
  /** The version shared and the opportunity it was kept with, when the link shares one. */
  versionId?: number | null;
  projectId?: number | null;
  recipient: string;
  layout: 'NAMED' | 'ANONYMOUS';
  createdAt: string;
  expiresAt: string;
  revokedAt: string | null;
  active: boolean;
  openCount: number;
  downloadCount: number;
  lastOpenedAt: string | null;
  version?: number;
}

/** A link just made, with its token shown this once. */
export interface CreatedCvShare {
  share: CvShare;
  token: string;
}

/** What a shared CV link shows, without an account. */
export interface PublicCvShare {
  name: string;
  headline: string | null;
  language: DocumentLanguage;
  layout: 'NAMED' | 'ANONYMOUS';
  expiresAt: string;
}

/** One finding of a CV's audit. */
export interface CvAuditFinding {
  check: 'LEAK' | 'WEAK_PHRASING' | 'NO_FIGURE' | 'DATE_GAP' | 'OTHER_LANGUAGE' | 'MISSING_SUMMARY' | 'NO_SKILLS' | 'MISSING_CITY'
    | 'MISSING_AVAILABILITY' | 'NO_DESCRIPTION' | 'LONG';
  severity: 'ERROR' | 'WARNING' | 'INFO';
  block: string | null;
  detail: string | null;
}

/** A CV's audit: its estimated length and its findings, the most serious first. */
export interface CvAudit {
  pages: number;
  findings: CvAuditFinding[];
}

/** The wording of a dossier tailored to an opportunity, kept and dated with it. */
export interface CvVersion {
  id: number;
  projectId: number;
  label: string | null;
  language: DocumentLanguage;
  createdAt: string;
  wording: { headline: string | null; summary: string | null; skills: string[]; missions: { number: number; description: string }[];
    positions: { number: number; description: string }[] };
  /** What changed since it was kept, or last marked as reviewed, in the facts its wording relies on. */
  changes?: CvProfileChange[];
  version?: number;
}


/** What came of a CV profile's emails: the contacts written to, those who answered, the opportunities opened since. */
export interface CvResult {
  /** The CV profile's; none on a CV version's line. */
  profileId: number | null;
  name: string;
  sent: number;
  contacts: number;
  answered: number;
  /** The opportunities whose application kept the profile's dossier. */
  applications?: number;
  opportunities: number;
  interviews: number;
  won: number;
  /** The average daily rate of the missions won, none without any won at a known rate. */
  wonRate?: number | null;
  /** Sent often enough for its rate to mean something. */
  enough: boolean;
  /** On a CV version's line: the version, and the opportunity it was tailored for. */
  versionId?: number | null;
  projectId?: number | null;
}

/** A CV profile as it was before a change: an edit, a translation written over it, or a restore. */
export interface CvProfileRevision {
  id: number;
  profileId: number;
  /** What replaced the profile as it was; EXPORT, the download that sent it as it was. */
  kind: 'EDIT' | 'TRANSLATION' | 'RESTORE' | 'EXPORT';
  createdAt: string;
  details: CvProfileDetails;
}
