import { TranslateService } from '@ngx-translate/core';
import { AvailabilityRecipient, BookingPage, DocumentLanguage } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { EmailValues, fillTemplate } from '../../utils/email-template';

/** Filters availability recipients by name, company, or email substring. */
export function filterAvailabilityRecipients(
  recipients: AvailabilityRecipient[] | null,
  query: string
): AvailabilityRecipient[] {
  const all = recipients ?? [];
  const q = query.trim().toLowerCase();
  if (!q) {
    return all;
  }
  return all.filter(r =>
    (r.name ?? '').toLowerCase().includes(q) ||
    (r.company ?? '').toLowerCase().includes(q) ||
    (r.email ?? '').toLowerCase().includes(q));
}

export interface AvailabilityPersonaliseContext {
  language: DocumentLanguage;
  availableFrom: string | null;
  userProfile: UserProfile | null;
  bookingPage: BookingPage | null;
  origin: string;
  translate: TranslateService;
}

/** Replaces `{{mission}}` plus all standard `EMAIL_VARIABLES` for one availability email recipient. */
export function personaliseAvailabilityText(
  text: string,
  recipient: AvailabilityRecipient,
  ctx: AvailabilityPersonaliseContext
): string {
  const mission = recipient.mission?.trim();
  const withMission = mission ? text.replaceAll('{{mission}}', mission)
    : text.split('\n').filter(line => !line.includes('{{mission}}')).join('\n');
  const firstName = recipient.firstName?.trim() || recipient.name;
  const nameParts = recipient.name.trim().split(/\s+/);
  const lastName = nameParts.length > 1 ? nameParts.slice(1).join(' ') : undefined;
  const profile = ctx.userProfile;
  const english = ctx.language === 'EN';
  const availability = ctx.availableFrom
    ? new Date(ctx.availableFrom + 'T00:00:00').toLocaleDateString(english ? 'en-GB' : 'fr-FR',
      { day: 'numeric', month: 'long', year: 'numeric' })
    : undefined;
  const publicProfile = profile?.publicProfileSlug
    ? `${ctx.origin}/p/${profile.publicProfileSlug}` : undefined;
  const bookingLink = ctx.bookingPage?.settings.enabled && ctx.bookingPage.slug
    ? `${ctx.origin}/book/${ctx.bookingPage.slug}` : undefined;
  const values: EmailValues = {
    firstName,
    lastName,
    company: recipient.company,
    role: mission || undefined,
    rate: profile?.targetDailyRate ? `${profile.targetDailyRate} €` : undefined,
    availability,
    myName: profile ? `${profile.firstName ?? ''} ${profile.lastName ?? ''}`.trim() : undefined,
    myPhone: profile?.phone,
    myEmail: profile?.email,
    myTitle: profile?.position,
    publicProfile,
    bookingLink,
    privacyNotice: profile ? ctx.translate.instant('emails.privacyNotice', {
      name: `${profile.firstName ?? ''} ${profile.lastName ?? ''}`.trim(),
      basis: ctx.translate.instant('contacts.privacy.bases.LEGITIMATE_INTEREST').toLowerCase()
    }) : undefined
  };
  return fillTemplate(withMission, values);
}
