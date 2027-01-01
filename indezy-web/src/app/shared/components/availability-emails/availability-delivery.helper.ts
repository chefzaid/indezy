import { AvailabilityRecipient, DocumentLanguage } from '../../../models';

export interface WrittenEmail {
  subject: string;
  body: string;
}

export interface DeliveryOutcome {
  recipient: AvailabilityRecipient;
  sent: boolean;
}

/** Clamps daily scheduled prospection send volume to the server's [1, 50] range. */
export function clampDailyMax(raw: number | string | null | undefined): number {
  return Math.min(50, Math.max(1, Math.round(Number(raw) || 1)));
}

/** Resolves the subject and body for one contact: custom body if edited, else personalised shared message. */
export function resolveWrittenEmail(
  recipient: AvailabilityRecipient,
  subject: string,
  body: string,
  ownBodies: Map<number, string>,
  personalise: (text: string, recipient: AvailabilityRecipient) => string
): WrittenEmail {
  const own = ownBodies.get(recipient.id);
  return {
    subject: personalise(subject.trim(), recipient),
    body: own?.trim() ? own : personalise(body, recipient)
  };
}

export interface ScheduledEmailsPayload {
  emails: { contactId: number; subject: string; body: string; cvProfileId?: number }[];
  dossier: boolean;
  language: DocumentLanguage;
  days: number;
  dailyMax: number;
  campaignId: number | null;
  cvProfileId: number | null;
}

/** Builds the request payload for scheduling availability/prospection emails across working days. */
export function buildScheduledEmailsPayload(options: {
  recipients: AvailabilityRecipient[];
  dossier: boolean;
  targetCvs: Map<number, number>;
  cvProfileId: number | null;
  language: DocumentLanguage;
  days: number;
  dailyMax: number;
  campaignId: number | null;
  written: (recipient: AvailabilityRecipient) => WrittenEmail;
}): ScheduledEmailsPayload {
  return {
    emails: options.recipients.map(recipient => ({
      contactId: recipient.id,
      ...options.written(recipient),
      ...(options.dossier && options.targetCvs.has(recipient.id) ? { cvProfileId: options.targetCvs.get(recipient.id) } : {})
    })),
    dossier: options.dossier,
    language: options.language,
    days: options.days,
    dailyMax: clampDailyMax(options.dailyMax),
    campaignId: options.campaignId,
    cvProfileId: options.dossier ? options.cvProfileId : null
  };
}

/** Splits sequential email delivery outcomes into sent recipients and failed display names. */
export function summarizeDeliveryResults(results: DeliveryOutcome[]): {
  sent: AvailabilityRecipient[];
  failedNames: string[];
} {
  const sent = results.filter(result => result.sent).map(result => result.recipient);
  const failedNames = results.filter(result => !result.sent).map(result => result.recipient.name);
  return { sent, failedNames };
}
