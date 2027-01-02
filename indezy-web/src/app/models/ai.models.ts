import { LostReason, WorkMode } from './project.models';
import { DocumentLanguage } from './activity-report.models';
import { SkillLevel } from './user-management.models';

/** Whether AI can be used, through whose key, and this month's allowance in US dollars. */
export interface AiStatus {
  available: boolean;
  /** Why not: no key on the server, the account's or everyone's allowance used up. */
  reason: 'NO_KEY' | 'ACCOUNT_LIMIT' | 'MONTHLY_LIMIT' | null;
  ownKey: boolean;
  /** The model chosen with the member's own key; null when each task uses its own. */
  model: AiModel | null;
  /** The model each task uses. */
  models: Partial<Record<AiTask, AiModel>>;
  spentUsd: number;
  limitUsd: number;
  /** The models the member chose for some tasks with their own key. */
  chosen?: Partial<Record<AiTask, AiModel>>;
  /** Optimistic-lock version of the backing User row for BYOK AI settings writes. */
  userVersion?: number;
}

export type AiModel = 'claude-opus-5-5' | 'claude-sonnet-5-5' | 'claude-haiku-5-5';

export const AI_MODELS: AiModel[] = ['claude-opus-5-5', 'claude-sonnet-5-5', 'claude-haiku-5-5'];

/** A daily rate suggested for an opportunity being written, with its range, why, and the market median (0 without one). */
export interface AiRateSuggestion {
  rate: number;
  low: number;
  high: number;
  reasons: string[];
  marketMedian: number;
}

/** What the form says of an opportunity, to suggest a rate for. */
export interface AiRateRequest {
  role: string | null;
  techStack: string | null;
  workMode: WorkMode | null;
  remoteDaysPerMonth: number | null;
  place: string | null;
  durationInMonths: number | null;
  description: string | null;
  language: DocumentLanguage;
}

/** The announcement of the next availability: a LinkedIn post, a network post, and the day they announce. */
export interface AiAvailability {
  linkedin: string;
  network: string;
  availableFrom: string;
}

/** A rate negotiation prepared: the counter-offer, the walk-away rate, why, the ESN's margin (null without its client rate). */
export interface AiNegotiation {
  counterOffer: number;
  walkAway: number;
  strategy: string;
  arguments: string[];
  marginEuros: number | null;
  marginPercent: number | null;
  marketMedian: number;
}

/** The next interview prepared: likely questions with hints, a two-minute pitch, and questions to ask. */
export interface AiInterview {
  technical: { question: string; hint: string }[];
  behavioural: { question: string; hint: string }[];
  pitch: string;
  toAsk: string[];
}

/** How the whole CV is rewritten: short, outcomes first, technical depth, or for a non-technical reader. */
export type AiCvStyle = 'CONCISE' | 'IMPACT' | 'TECHNICAL' | 'EXECUTIVE';

/** A block of the CV as it is and as rewritten. */
export interface AiCvBlock {
  before: string | null;
  after: string | null;
}

/** A won mission or past position, by its number (a position with its id in the profile), as it is and as rewritten. */
export interface AiCvItem {
  number: number;
  id: number | null;
  title: string | null;
  before: string | null;
  after: string | null;
  /** What the rewording may name besides the item's own text. */
  stack?: string | null;
}

/** What an opportunity, an offer or a posting asks for, against the profile. */
export interface AiCvCoverage {
  /** Skills the profile lists. */
  covered: string[];
  /** Skills only a mission or a position names. */
  partial: string[];
  /** Skills the profile does not hold: never written into the CV. */
  gaps: string[];
}

/** A paragraph of the kept Word CV, by its number in the file, as it is and as the AI reworded it. */
export interface KeptCvChange {
  number: number;
  before: string;
  after: string;
}

/** The kept Word CV reworded or translated: its file's name, the paragraphs changed, and whether it held more than one request takes. */
export interface KeptCvReview {
  fileName: string;
  changes: KeptCvChange[];
  cut?: boolean;
}

/** A paragraph to write into the kept Word CV: its number, its text as reviewed and the text kept. */
export interface KeptCvParagraph {
  number: number;
  before: string;
  text: string;
}

/** The whole CV rewritten for a positioning, block by block, to review. */
export interface AiCvRewrite {
  headline: AiCvBlock;
  summary: AiCvBlock;
  skillsBefore: string[];
  skills: string[];
  missions: AiCvItem[];
  positions: AiCvItem[];
  /** Only when tailored to what something asks for. */
  coverage?: AiCvCoverage | null;
  /** The kept CV file's text the AI drew details from, names and contact taken out; none when it did not read it. */
  fileText?: string | null;
}

/** An impact question on a block of the review, by its key. */
export interface AiCvQuestion {
  key: string;
  question: string;
}

/** The wording kept, to render: a block left out stays as the profile says. */
export interface AiCvReviewed {
  headline: string | null;
  summary: string | null;
  skills: string[];
  missions: { number: number; description: string }[];
  positions: { number: number; description: string }[];
}

/** The wording approved for the profile: the headline, the summary and past positions' descriptions by id. */
export interface AiCvApproved {
  headline: string | null;
  summary: string | null;
  positions: { id: number; description: string }[];
  version?: number;
}

/** What an interview's debrief points to: another round announced, an offer coming, turned down, or waiting. */
export type AiDebriefOutcome = 'NEXT_ROUND' | 'OFFER' | 'REJECTED' | 'WAITING';

/** What comes of an interview, read from its debrief: the next round only when one was announced. */
export interface AiDebrief {
  outcome: AiDebriefOutcome;
  /** When turned down: the likely reason. */
  reason: LostReason | null;
  nextRound: string | null;
  nextSteps: string[];
  thankYouSubject: string;
  thankYouBody: string;
}

/** A CV read into the profile's fields; what it does not say is null. */
export interface AiProfileImport {
  firstName: string | null;
  lastName: string | null;
  phone: string | null;
  city: string | null;
  position: string | null;
  company: string | null;
  bio: string | null;
  website: string | null;
  linkedin: string | null;
  github: string | null;
  languages: string[];
  /** Each with its years, and the level the CV states when it states one. */
  skills: { name: string; years: number; level?: SkillLevel | null }[];
  /** Certifications named, their dates as YYYY-MM-DD. */
  certifications?: AiImportedCertification[];
  /** The positions listed, months as YYYY-MM-DD, the end empty while it runs. */
  positions?: AiImportedPosition[];
  /** The schools listed, a year 0 when unknown. */
  education?: AiImportedSchool[];
  address?: string | null;
  birthDate?: string | null;
  recommendations?: AiImportedRecommendation[];
}

/** A recommendation received (e.g. from LinkedIn), to import as a pending testimonial. */
export interface AiImportedRecommendation {
  authorName: string;
  authorTitle: string | null;
  text: string;
}

/** A position read from a CV or LinkedIn. */
export interface AiImportedPosition {
  employer: string;
  title: string;
  startsOn: string | null;
  endsOn: string | null;
  description: string | null;
  stack?: string | null;
}

/** A school read from a CV or LinkedIn. */
export interface AiImportedSchool {
  school: string;
  degree: string | null;
  startYear: number;
  endYear: number;
}

/** A certification read from a CV or LinkedIn's archive. */
export interface AiImportedCertification {
  name: string;
  authority: string | null;
  obtainedOn: string | null;
  expiresOn: string | null;
}

export interface AiOfferBrief {
  skills: string[];
  rateMin: number | null;
  rateMax?: number | null;
  minRemoteDays: number | null;
  workModes: WorkMode[];
  regions: string[];
  startBefore: string | null;
  durationMin: number | null;
  q: string | null;
  avoid: string[];
  pricingKind?: 'REGIE' | 'FORFAIT' | null;
  budgetMin?: number | null;
  budgetMax?: number | null;
  hideSuspicious?: boolean | null;
  withRateOnly?: boolean | null;
}

/** Where an application goes. */
export type AiPackChannel = 'ESN_EMAIL' | 'MALT' | 'LINKEDIN';

/** An application prepared for a feed offer: the channel's message, screening answers and a rate to propose. */
export interface AiApplicationPack {
  subject: string;
  message: string;
  screening: { question: string; answer: string }[];
  rate: number;
  rateReasons: string[];
}

/** How to polish a message: spelling and grammar only, more formal, warmer, or shorter. */
export type AiPolishTone = 'KEEP' | 'FORMAL' | 'FRIENDLY' | 'SHORTER';

export const AI_POLISH_TONES: AiPolishTone[] = ['KEEP', 'FORMAL', 'FRIENDLY', 'SHORTER'];

/** What an AI request is for, each on its own model unless one is chosen. */
export type AiTask = 'POSTING' | 'MESSAGE' | 'FIT' | 'CHAT' | 'TRIAGE' | 'DOSSIER' | 'RATE' | 'NEGOTIATION' | 'INTERVIEW' | 'SEARCH'
  | 'RECEIPT';

/** A record the AI search found: an opportunity, note, client, contact or interaction, what it opens, and why it fits. */
export interface AiSearchHit {
  kind: 'OPPORTUNITY' | 'NOTE' | 'CLIENT' | 'CONTACT' | 'INTERACTION';
  projectId: number | null;
  noteId: number | null;
  title: string;
  excerpt: string;
  why: string | null;
  clientId?: number | null;
  contactId?: number | null;
}

export const AI_TASKS: AiTask[] = ['POSTING', 'TRIAGE', 'MESSAGE', 'DOSSIER', 'RATE', 'FIT', 'NEGOTIATION', 'INTERVIEW', 'CHAT', 'SEARCH', 'RECEIPT'];

/** A job posting read into an opportunity's fields: null where it says nothing. */
export interface AiPosting {
  role: string | null;
  company: string | null;
  companyIsIntermediary: boolean;
  endClient: string | null;
  dailyRate: number | null;
  pricingKind?: 'REGIE' | 'FORFAIT' | null;
  fixedBudget?: number | null;
  techStack: string[];
  place: string | null;
  workMode: WorkMode | null;
  remoteDaysPerMonth: number | null;
  startDate: string | null;
  durationInMonths: number | null;
  summary: string | null;
}

export type AiMessageKind = 'APPLICATION' | 'FOLLOW_UP' | 'THANK_YOU' | 'DECLINE';

export const AI_MESSAGE_KINDS: AiMessageKind[] = ['APPLICATION', 'FOLLOW_UP', 'THANK_YOU', 'DECLINE'];

/** An opportunity weighed against the profile. */
export interface AiFit {
  score: number;
  verdict: string;
  pros: string[];
  cons: string[];
  softCriteria: string[];
  questions: string[];
  rateAdvice: string;
  /** 0 when the context allows no figure. */
  suggestedRate: number;
}

/** A turn of the AI conversation about an opportunity. */
export interface AiChatTurn {
  id: number;
  fromMember: boolean;
  text: string;
  createdAt: string;
}

/** An offer the daily autopilot run (or the member) triaged in the last day. */
export interface AiPreparedOffer {
  offerId: number;
  title: string | null;
  company: string | null;
  goodFit: boolean;
  verdict: string;
  dealBreakers: string[];
  at: string;
}

/** A follow-up the autopilot drafted overnight for a contact still waiting for an answer, kept a week. */
export interface AiDraftedFollowUp {
  id: number;
  contactId: number;
  contact: string;
  company: string | null;
  projectId: number | null;
  subject: string | null;
  body: string;
  at: string;
  /** The answer to an email forwarded to the inbox watcher, rather than a follow-up. */
  answer?: boolean;
}

/** The member's inbox watcher: whether Indezy can receive emails, their forwarding address (null until asked for) and what came through it. */
export interface InboxWatcher {
  available: boolean;
  address: string | null;
  recent: InboxHandled[];
}

/** An email forwarded to the inbox watcher and what was done with it. */
export interface InboxHandled {
  id: number;
  sender: string | null;
  subject: string | null;
  kind: 'INTERVIEW_INVITE' | 'REJECTION' | 'AVAILABILITY_ASK' | 'FORWARDING_CONFIRMATION' | 'OTHER';
  action: 'NONE' | 'INTERVIEW_STEP' | 'MARKED_LOST' | 'DRAFTED' | 'FORWARDED';
  contactId: number | null;
  projectId: number | null;
  receivedAt: string;
}

/** Whether the daily autopilot run is on, the offers triaged in the last day (worth applying to first) and the follow-ups drafted this week. */
export interface AiAutopilotQueue {
  on: boolean;
  offers: AiPreparedOffer[];
  drafts?: AiDraftedFollowUp[];
  packs?: AiPreparedPack[];
}

/** An application the autopilot prepared overnight for an offer worth applying to, kept a week. */
export interface AiPreparedPack {
  id: number;
  offerId: number;
  title: string | null;
  company: string | null;
  subject: string | null;
  message: string;
  /** "question — answer", one per screening question. */
  screening: string[];
  rate: number | null;
  at: string;
}

/** What the AI made of a feed offer for the workspace. */
export interface AiOfferVerdict {
  offerId: number;
  goodFit: boolean;
  verdict: string;
  dealBreakers: string[];
  createdAt: string;
  /** The end client an intermediary's offer is likely for, named or described by the AI from the offer's clues; null when unknown. */
  likelyClient?: string | null;
  /** True when the offer changed after this verdict was generated. */
  stale?: boolean;
}

export interface AiMessageDraft {
  subject: string;
  body: string;
}

/** A contact's own prospection message, written by AI from the shared one. */
export interface AiProspectionMessage {
  contactId: number;
  body: string;
}

/** A one-click refinement of a single block of the CV. */
export type AiCvRefinement = 'SHORTER' | 'TECHNICAL' | 'PLAIN' | 'TRANSLATE' | 'HIGHLIGHT' | 'WEAVE';

/** One block of the CV to refine, its locked phrases kept as written. */
export interface AiCvRefine {
  text: string;
  refinement: AiCvRefinement;
  focus: string | null;
  /** The freelancer's answer to an impact question, for WEAVE. */
  answer?: string | null;
  locked: string[];
  language: DocumentLanguage;
}

