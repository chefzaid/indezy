import { ProjectStatus } from './project.models';
import { StepStatus } from './interview-step.models';

export interface CompanyBrief {
  id: number;
  name: string;
  city: string | null;
  domain: string | null;
  isFinal: boolean | null;
  notes: string | null;
}

export interface ContactBrief {
  id: number;
  firstName: string;
  lastName: string | null;
  jobTitle: string | null;
  email: string | null;
  phone: string | null;
  companyName: string | null;
}

export interface InteractionBrief {
  id: number;
  occurredOn: string | null;
  channel: string | null;
  contactName: string | null;
  summary: string | null;
}

export interface ChecklistItemBrief {
  text: string;
  done: boolean;
}

export interface CvBrief {
  kind: 'VERSION' | 'PROFILE' | 'ATTACHMENT';
  id: number;
  name: string;
  language: string | null;
}

export interface PeerReviewSnippet {
  processRating: number;
  rateRating: number;
  communicationRating: number | null;
  technicalRelevanceRating: number | null;
  processTags: string[];
  text: string;
  advice: string | null;
}

export interface PeerInterviewInsight {
  companyName: string;
  kind: 'CLIENT' | 'ESN';
  reviewCount: number;
  interviewOverall: number | null;
  tagCounts: Record<string, number>;
  snippets: PeerReviewSnippet[];
}

export interface StepBrief {
  id: number;
  title: string;
  date: string | null;
  status: StepStatus;
  notes: string | null;
  checklist: ChecklistItemBrief[];
  version: number | null;
}

export interface InterviewBrief {
  projectId: number;
  projectRole: string;
  projectStatus: ProjectStatus;
  dailyRate: number | null;
  askedDailyRate: number | null;
  offeredDailyRate: number | null;
  fixedBudget: number | null;
  workMode: string | null;
  place: string | null;
  techStack: string | null;
  description: string | null;
  advantages: string | null;
  projectNotes: string | null;
  link: string | null;
  client: CompanyBrief | null;
  middleman: CompanyBrief | null;
  contacts: ContactBrief[];
  recentInteractions: InteractionBrief[];
  step: StepBrief;
  cvs?: CvBrief[];
  peerInsights?: PeerInterviewInsight[];
}
