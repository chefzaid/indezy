import { TranslateService } from '@ngx-translate/core';
import { AvailabilityRecipient, BookingPage, DocumentLanguage, EmailTemplate } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { personaliseAvailabilityText } from './availability-email.util';

export interface AvailabilityPersonalisationContext {
  readonly language: DocumentLanguage;
  readonly availableFrom: string | null;
  readonly userProfile: UserProfile | null;
  readonly bookingPage: BookingPage | null;
  readonly translate: TranslateService;
}

export function partitionMissingClosestCvIds(
  recipients: AvailabilityRecipient[] | null,
  closestCv: ReadonlyMap<number, number>,
  batchSize: number
): number[][] {
  const ids = (recipients ?? []).map(recipient => recipient.id).filter(id => !closestCv.has(id));
  const batches: number[][] = [];
  for (let start = 0; start < ids.length; start += batchSize) {
    batches.push(ids.slice(start, start + batchSize));
  }
  return batches;
}

export function resolveTargetCvProfileId(
  recipientId: number,
  targetCvs: ReadonlyMap<number, number>,
  defaultCvProfileId: number | null,
  closestCv: ReadonlyMap<number, number>
): number | null {
  return targetCvs.get(recipientId) ?? defaultCvProfileId ?? closestCv.get(recipientId) ?? null;
}

export function sliceVisibleRecipients(
  filtered: AvailabilityRecipient[],
  showAll: boolean,
  recipientQuery: string,
  cap: number
): AvailabilityRecipient[] {
  return showAll || recipientQuery.trim() ? filtered : filtered.slice(0, cap);
}

export function findSortedEmailTemplates(templates: EmailTemplate[] | null | undefined): EmailTemplate[] {
  return Array.isArray(templates) ? [...templates].sort((a, b) => a.name.localeCompare(b.name)) : [];
}

export function updateOwnRecipientBody(own: Map<number, string>, recipientId: number, body: string): void {
  if (!body.trim()) {
    own.delete(recipientId);
    return;
  }
  own.set(recipientId, body);
}

export function personaliseRecipientText(
  text: string,
  recipient: AvailabilityRecipient,
  ctx: AvailabilityPersonalisationContext
): string {
  return personaliseAvailabilityText(text, recipient, {
    language: ctx.language,
    availableFrom: ctx.availableFrom,
    userProfile: ctx.userProfile,
    bookingPage: ctx.bookingPage,
    origin: globalThis.location.origin,
    translate: ctx.translate
  });
}
