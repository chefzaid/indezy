export type CampaignRecipientStatus = 'ACTIVE' | 'REPLIED' | 'PAUSED' | 'COMPLETED' | 'OPTED_OUT' | 'STOPPED_DNC';

export interface SequenceStepDraft {
  stepOrder: number;
  delayBusinessDays: number;
  subjectTemplate: string;
  bodyTemplate: string;
  includeBookingLink: boolean;
}

export interface SequenceStepView extends SequenceStepDraft {
  id: number;
}

export interface SequenceRecipientView {
  id: number;
  contactId: number;
  contactName: string;
  companyName: string;
  currentStep: number;
  nextSendAt: string | null;
  status: CampaignRecipientStatus;
  version?: number;
}

export interface ProspectionSequenceView {
  campaignId: number;
  campaignName: string;
  steps: SequenceStepView[];
  recipients: SequenceRecipientView[];
}
