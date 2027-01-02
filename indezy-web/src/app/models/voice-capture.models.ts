import { InteractionChannel, InteractionDirection } from './contact.models';
import { ProjectStatus } from './project.models';

export interface VoiceCandidateRef {
  id: number;
  label: string;
  subtitle: string;
}

export interface VoiceClientProposal {
  matchedClientId: number | null;
  companyName: string | null;
  city: string | null;
  isFinal: boolean | null;
  candidates: VoiceCandidateRef[];
}

export interface VoiceContactProposal {
  matchedContactId: number | null;
  firstName: string | null;
  lastName: string | null;
  jobTitle: string | null;
  email: string | null;
  phone: string | null;
  candidates: VoiceCandidateRef[];
}

export interface VoiceProjectProposal {
  enabled: boolean;
  matchedProjectId: number | null;
  role: string | null;
  dailyRate: number | null;
  remoteDaysPerMonth: number | null;
  city: string | null;
  startDate: string | null;
  status: ProjectStatus | null;
  matchedProjectVersion?: number | null;
}

export interface VoiceInteractionProposal {
  channel: InteractionChannel;
  direction: InteractionDirection;
  summary: string | null;
  nextActionOn: string | null;
  nextActionLabel: string | null;
}

export interface VoiceParseResponse {
  usedAi: boolean;
  client: VoiceClientProposal;
  contact: VoiceContactProposal;
  project: VoiceProjectProposal;
  interaction: VoiceInteractionProposal;
}

export interface VoiceCommitRequest {
  includeClient: boolean;
  existingClientId: number | null;
  companyName: string | null;
  companyCity: string | null;
  companyIsFinal: boolean;
  includeContact: boolean;
  existingContactId: number | null;
  firstName: string | null;
  lastName: string | null;
  jobTitle: string | null;
  email: string | null;
  phone: string | null;
  includeProject: boolean;
  existingProjectId: number | null;
  role: string | null;
  dailyRate: number | null;
  remoteDaysPerMonth: number | null;
  workCity: string | null;
  startDate: string | null;
  status: ProjectStatus | null;
  logInteraction: boolean;
  channel: InteractionChannel;
  direction: InteractionDirection;
  summary: string | null;
  nextActionOn: string | null;
  nextActionLabel: string | null;
}

export interface VoiceCommitResponse {
  clientId: number | null;
  clientName: string | null;
  contactId: number | null;
  contactName: string | null;
  projectId: number | null;
  projectRole: string | null;
  interactionId: number | null;
  nextActionStepId: number | null;
}
