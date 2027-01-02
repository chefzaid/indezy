import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import { UserProfile } from '../../models/user-management.models';
import { fromIsoDate } from '../../shared/locale/app-locale';
import { BIO_MAX } from '../../shared/utils/text-limits';
import { trimmed, trimmedEmail } from '../../shared/utils/trimmed-email';
import type { ProfileTab } from './privacy/profile-privacy.component';

/** The tabs before **Network** (personal information to billing), the public page aside when it shows. */
export const PROFILE_TABS_BEFORE_NETWORK = 7;

/** Resolves the numeric tab index accounting for optional feature-flagged tabs. */
export function resolveProfileTabIndex(
  tab: ProfileTab,
  features: { PUBLIC_PROFILES?: boolean; SOCIAL_NETWORK?: boolean }
): number {
  const publicPage = features.PUBLIC_PROFILES ? 1 : 0;
  const network = features.SOCIAL_NETWORK ? 1 : 0;
  switch (tab) {
    case 'preferences':
      return 2;
    case 'notifications':
      return 3;
    case 'offers':
      return 4;
    case 'publicPage':
      return PROFILE_TABS_BEFORE_NETWORK;
    case 'network':
      return PROFILE_TABS_BEFORE_NETWORK + publicPage;
    default:
      return PROFILE_TABS_BEFORE_NETWORK + publicPage + network + 1;
  }
}

/** Builds the personal-information and offer-matching reactive form group. */
export function createProfileForm(fb: FormBuilder): FormGroup {
  return fb.group({
    firstName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
    lastName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
    email: ['', [trimmed(Validators.required), trimmedEmail]],
    phone: ['', Validators.maxLength(255)],
    birthDate: [''],
    address: ['', Validators.maxLength(255)],
    city: ['', Validators.maxLength(255)],
    bio: ['', [Validators.maxLength(BIO_MAX)]],
    company: ['', Validators.maxLength(255)],
    position: ['', Validators.maxLength(255)],
    targetDailyRate: [null, [Validators.min(1), Validators.max(2147483647), Validators.pattern('^[0-9]+$')]],
    billedDaysTarget: [null, [Validators.min(1), Validators.max(366), Validators.pattern('^[0-9]+$')]],
    reversionRate: [null, [Validators.min(0), Validators.max(100)]],
    incomeTaxRate: [null, [Validators.min(0), Validators.max(50)]],
    maxDriveMinutes: [null, [Validators.min(1), Validators.max(600), Validators.pattern('^[0-9]+$')]],
    maxTransitMinutes: [null, [Validators.min(1), Validators.max(600), Validators.pattern('^[0-9]+$')]],
    matchWeightSkills: [1],
    matchWeightRate: [1],
    matchWeightPlace: [1],
    matchWeightStart: [1],
    kmRate: [null, [Validators.min(0), Validators.max(5), Validators.pattern('^[0-9]+([.,][0-9]{1,2})?$')]],
    transitPassMonthly: [null, [Validators.min(0), Validators.max(1000), Validators.pattern('^[0-9]+([.,][0-9]{1,2})?$')]],
    availabilityDate: [null],
    website: ['', Validators.maxLength(255)],
    linkedin: ['', Validators.maxLength(255)],
    github: ['', Validators.maxLength(255)],
    skills: [[]],
    skillDetails: [{}],
    languages: [[]]
  });
}

/** Patches the personal-information reactive form from a loaded {@link UserProfile}. */
export function patchProfileForm(profileForm: FormGroup, profile: UserProfile): void {
  profileForm.patchValue({
    firstName: profile.firstName,
    lastName: profile.lastName,
    email: profile.email,
    phone: profile.phone,
    birthDate: fromIsoDate(profile.birthDate),
    address: profile.address,
    city: profile.city,
    bio: profile.bio,
    company: profile.company,
    position: profile.position,
    targetDailyRate: profile.targetDailyRate ?? null,
    billedDaysTarget: profile.billedDaysTarget ?? null,
    reversionRate: profile.reversionRate ?? null,
    incomeTaxRate: profile.incomeTaxRate ?? null,
    maxDriveMinutes: profile.maxDriveMinutes ?? null,
    maxTransitMinutes: profile.maxTransitMinutes ?? null,
    matchWeightSkills: profile.matchWeightSkills ?? 1,
    matchWeightRate: profile.matchWeightRate ?? 1,
    matchWeightPlace: profile.matchWeightPlace ?? 1,
    matchWeightStart: profile.matchWeightStart ?? 1,
    kmRate: profile.kmRate ?? null,
    transitPassMonthly: profile.transitPassMonthly ?? null,
    availabilityDate: fromIsoDate(profile.availabilityDate),
    website: profile.website,
    linkedin: profile.linkedin,
    github: profile.github,
    skills: profile.skills || [],
    skillDetails: profile.skillDetails ?? {},
    languages: profile.languages || []
  });
}

/** Center-crops an image to a square and scales it down to size x size pixels (JPEG). */
export function downscaleAvatarImage(file: Blob, size: number): Promise<Blob> {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(file);
    const image = new Image();
    image.onload = (): void => {
      const side = Math.min(image.naturalWidth, image.naturalHeight);
      const canvas = document.createElement('canvas');
      canvas.width = size;
      canvas.height = size;
      const context = canvas.getContext('2d');
      if (!context || side === 0) {
        URL.revokeObjectURL(url);
        reject(new Error('Unreadable image'));
        return;
      }
      context.fillStyle = '#ffffff';
      context.fillRect(0, 0, size, size);
      context.drawImage(
        image,
        (image.naturalWidth - side) / 2, (image.naturalHeight - side) / 2, side, side,
        0, 0, size, size
      );
      URL.revokeObjectURL(url);
      canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('Encoding failed')), 'image/jpeg', 0.85);
    };
    image.onerror = (): void => {
      URL.revokeObjectURL(url);
      reject(new Error('Unreadable image'));
    };
    image.src = url;
  });
}

/** Whether the job title, skills, target daily rate or city changed: the offer feed suggests searches from them. */
export function profileSuggestionInputsChanged(before: UserProfile | null | undefined, after: UserProfile): boolean {
  const inputs = (profile: UserProfile | null | undefined): string => JSON.stringify([
    profile?.position?.trim() || null,
    [...(profile?.skills ?? [])].sort((a, b) => a.localeCompare(b)),
    profile?.targetDailyRate ?? null,
    profile?.city?.trim() || null
  ]);
  return inputs(before) !== inputs(after);
}
