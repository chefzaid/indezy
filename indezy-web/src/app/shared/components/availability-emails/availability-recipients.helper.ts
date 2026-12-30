import { TranslateService } from '@ngx-translate/core';
import { AvailabilityRecipient, DocumentLanguage, ProspectionCampaign } from '../../../models';

/** Pure helpers for recipient selection, availability email drafting, and reminder payload assembly. */
export function findNewCampaignTargets(
  recipients: readonly AvailabilityRecipient[] | null,
  campaign: ProspectionCampaign
): AvailabilityRecipient[] {
  const reached = new Set(campaign.contactIds ?? []);
  return (recipients ?? []).filter(recipient => !reached.has(recipient.id));
}

export function selectProspectAgainTargets(
  targets: readonly AvailabilityRecipient[],
  chosen: Set<number>,
  silentLimit: number
): { selectedCount: number; leftOutCount: number } {
  chosen.clear();
  targets.filter(recipient => (recipient.silentCampaigns ?? 0) < silentLimit).forEach(recipient => chosen.add(recipient.id));
  return { selectedCount: chosen.size, leftOutCount: targets.length - chosen.size };
}

export function addVisibleRecipientsUpToCap(
  visible: readonly AvailabilityRecipient[],
  chosen: Set<number>,
  maxSelected: number
): void {
  const remaining = Math.max(0, maxSelected - chosen.size);
  let added = 0;
  for (const recipient of visible) {
    if (added >= remaining) {
      break;
    }
    if (!chosen.has(recipient.id)) {
      chosen.add(recipient.id);
      added++;
    }
  }
}

export function composeDefaultAvailabilityDraft(params: {
  language: DocumentLanguage;
  availableFrom: string | null;
  text: string;
  dossier: boolean;
  translate: TranslateService;
}): { subject: string; body: string; reminderBody: string } {
  const english = params.language === 'EN';
  const from = params.availableFrom
    ? new Date(params.availableFrom + 'T00:00:00').toLocaleDateString(english ? 'en-GB' : 'fr-FR', {
        day: 'numeric',
        month: 'long',
        year: 'numeric'
      })
    : null;
  const subject = from
    ? (english ? `Available from ${from}` : `Disponible à partir du ${from}`)
    : (english ? 'My availability' : 'Ma disponibilité');
  const reminderBody = params.translate.instant('availabilityEmails.reminderText');
  const body = (english ? 'Hello {{firstName}},\n\n' : 'Bonjour {{firstName}},\n\n')
    + (params.text.trim() || params.translate.instant('availabilityEmails.defaultText'))
    + (params.dossier ? '\n\n' + params.translate.instant('availabilityEmails.attached') : '');
  return { subject, body, reminderBody };
}

export function computeRemainingDailyQuota(status: { dailyMax: number; sentToday: number } | null): number {
  if (!status) {
    return 50;
  }
  return Math.max(0, status.dailyMax - status.sentToday);
}

export function buildReminderEmailItems(
  recipients: readonly AvailabilityRecipient[],
  language: DocumentLanguage,
  rawSubject: string,
  reminderBody: string,
  personalise: (text: string, recipient: AvailabilityRecipient) => string
): { contactId: number; subject: string; body: string }[] {
  const prefix = language === 'EN' ? 'Re: ' : 'Re : ';
  return recipients.map(recipient => ({
    contactId: recipient.id,
    subject: prefix + personalise(rawSubject, recipient),
    body: personalise(reminderBody, recipient)
  }));
}
