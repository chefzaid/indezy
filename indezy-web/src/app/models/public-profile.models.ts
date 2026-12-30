import { dashedWords } from '../shared/utils/dashed-words';
import { SkillLevel } from './user-management.models';

/** Whether the public profile is shown, and the address name it has at /p/{slug}. */
export interface PublicProfileSettings {
  enabled: boolean;
  slug: string | null;
  cvProfileId?: number | null;
  useKeptCv?: boolean;
  version?: number;
}

/** A freelancer's profile as anyone with the link sees it. */
export interface PublicProfile {
  firstName: string;
  lastName: string;
  position?: string;
  city?: string;
  bio?: string;
  avatar?: string;
  skills: { name: string; level?: SkillLevel; years?: number }[];
  languages: string[];
  website?: string;
  linkedin?: string;
  github?: string;
  availableFrom?: string;
  availableNow: boolean;
  /** The training record's certifications still valid. */
  certifications?: string[];
  /** The testimonials the freelancer approved. */
  testimonials?: import('./testimonial.models').ShownTestimonial[];
  /** The past positions the freelancer chose to show. */
  experiences?: import('./career.models').Experience[];
  /** The schools the freelancer chose to show. */
  educations?: import('./career.models').Education[];
  /** Booking page slug when the freelancer enabled their booking link. */
  bookingSlug?: string | null;
  /** Whether the freelancer attached a downloadable public CV/dossier PDF. */
  hasPublicCv?: boolean;
}

/** An address name built from a name: lower case, no accents, words joined by dashes, at most 40 characters. */
export function slugFrom(text: string): string {
  const slug = dashedWords(text).slice(0, 40);
  // Without the dash a cut between two words leaves.
  return slug.endsWith('-') ? slug.slice(0, -1) : slug;
}

export const SLUG_PATTERN = /^[a-z0-9]+(-[a-z0-9]+)*$/;
