import {
  AiImportedCertification,
  AiImportedPosition,
  AiImportedRecommendation,
  AiImportedSchool,
  AiProfileImport,
  Education,
  Experience,
  SkillDetail,
  SkillLevel,
  Training,
  UserProfile
} from '../../../models';
import { toIsoDate } from '../../../shared/locale/app-locale';
import { SkillNames, skillKey } from '../../../shared/utils/skill-names';
import { BIO_MAX } from '../../../shared/utils/text-limits';

/** At most this many skills on a profile, as the skills editor keeps. */
export const CV_IMPORT_SKILLS_MAX = 50;

/** What the dialog is opened with: the profile as the form holds it, and the languages the profile offers. */
export interface CvImportData {
  current: Partial<UserProfile>;
  languages: string[];
}

export type TextField = 'firstName' | 'lastName' | 'phone' | 'address' | 'city' | 'birthDate' | 'position' | 'company' | 'bio' | 'website' | 'linkedin' | 'github';

/** A field the CV gives a value for that differs from the profile's, ticked to be taken. */
export interface CvImportRow {
  field: TextField;
  label: string;
  found: string;
  current: string | null;
  chosen: boolean;
}

/** A certification found, ticked to be added to the training record, or already there. */
export interface CvImportCertification extends AiImportedCertification {
  chosen: boolean;
  here: boolean;
}

/** A position found, ticked to be added to the profile's past positions, or already there. */
export interface CvImportPosition extends AiImportedPosition {
  chosen: boolean;
  here: boolean;
}

/** A school found, ticked to be added to the profile's education, or already there. */
export interface CvImportSchool extends AiImportedSchool {
  chosen: boolean;
  here: boolean;
}

/** A LinkedIn recommendation found, ticked to be imported as a pending testimonial. */
export interface CvImportRecommendation extends AiImportedRecommendation {
  chosen: boolean;
  here: boolean;
}

/** An existing skill whose missing years or level can be backfilled from the import. */
export interface CvImportSkillBackfill {
  name: string;
  years?: number;
  level?: SkillLevel | null;
  chosen: boolean;
}

export interface CvImportSkillChoice {
  name: string;
  years: number;
  level?: SkillLevel | null;
  chosen: boolean;
}

export interface CvImportDiffResult {
  rows: CvImportRow[];
  skills: CvImportSkillChoice[];
  skillsBackfill: CvImportSkillBackfill[];
  skillsHere: string[];
  room: number;
  languages: string[];
  languagesLeftOut: string[];
  certifications: CvImportCertification[];
  positions: CvImportPosition[];
  schools: CvImportSchool[];
  recommendations: CvImportRecommendation[];
}

const same = (one: string | null | undefined, other: string): boolean =>
  (one ?? '').trim().toLowerCase() === other.trim().toLowerCase();

const FIELDS: { field: TextField; label: string }[] = [
  { field: 'firstName', label: 'contacts.firstName' }, { field: 'lastName', label: 'common.name' },
  { field: 'phone', label: 'contacts.phone' }, { field: 'address', label: 'profile.address' },
  { field: 'city', label: 'clients.city' }, { field: 'birthDate', label: 'profile.birthDate' },
  { field: 'position', label: 'contacts.position' }, { field: 'company', label: 'profile.company' },
  { field: 'bio', label: 'profile.bio' }, { field: 'website', label: 'common.website' },
  { field: 'linkedin', label: 'LinkedIn' }, { field: 'github', label: 'GitHub' }
];

/** Compares a parsed CV/LinkedIn import against the user's current profile, trainings, experiences, and education. */
export function buildCvImportDiff(
  reading: AiProfileImport,
  current: Partial<UserProfile>,
  availableLanguages: readonly string[],
  trainings: readonly Training[],
  names: SkillNames,
  experiences: readonly Experience[],
  educations: readonly Education[]
): CvImportDiffResult {
  const rows = FIELDS.flatMap(({ field, label }) => {
    let found = reading[field]?.trim() ?? '';
    if (field === 'bio') {
      found = found.slice(0, BIO_MAX);
    }
    const raw: unknown = current[field];
    const now = raw instanceof Date ? (toIsoDate(raw) ?? null) : ((raw as string | null | undefined)?.trim() || null);
    return found && found !== now ? [{ field, label, found, current: now, chosen: !now }] : [];
  });

  const key = (skill: string): string => skillKey(names.canonical(skill));
  const listed = new Map((current.skills ?? []).map(skill => [key(skill), skill]));
  const seen = new Set<string>();
  const found = (reading.skills ?? [])
    .filter(skill => skill.name?.trim())
    .map(skill => ({ name: names.canonical(skill.name), years: skill.years, level: skill.level ?? null }))
    .filter(skill => !seen.has(key(skill.name)) && !!seen.add(key(skill.name)));

  const skillsHere = found.filter(skill => listed.has(key(skill.name))).map(skill => listed.get(key(skill.name)) as string);
  const currentDetails = current.skillDetails ?? {};
  const skillsBackfill: CvImportSkillBackfill[] = found
    .filter(skill => listed.has(key(skill.name)))
    .flatMap(skill => {
      const existingName = listed.get(key(skill.name)) as string;
      const existing = currentDetails[existingName] ?? {};
      const addYears = !existing.years && skill.years > 0 ? skill.years : undefined;
      const addLevel = !existing.level && skill.level ? skill.level : undefined;
      return addYears !== undefined || addLevel !== undefined
        ? [{ name: existingName, years: addYears, level: addLevel, chosen: false }]
        : [];
    });

  const room = Math.max(0, CV_IMPORT_SKILLS_MAX - listed.size);
  const skills: CvImportSkillChoice[] = room
    ? found.filter(skill => !listed.has(key(skill.name))).map((skill, index) => ({ ...skill, chosen: index < room }))
    : [];

  const spoken = new Set(current.languages ?? []);
  const allLanguages = [...new Set((reading.languages ?? []).map(language => language.trim()).filter(Boolean))];
  const languages = allLanguages.filter(language => availableLanguages.includes(language) && !spoken.has(language));
  const languagesLeftOut = allLanguages.filter(language => !availableLanguages.includes(language));

  const named = new Set(trainings.flatMap(training => [training.certification, training.title])
    .filter((name): name is string => !!name).map(name => name.trim().toLowerCase()));
  const certifications: CvImportCertification[] = (reading.certifications ?? [])
    .filter(certification => certification.name?.trim())
    .map(certification => {
      const here = named.has(certification.name.trim().toLowerCase());
      return { ...certification, name: certification.name.trim(), here, chosen: !here };
    });

  const positions: CvImportPosition[] = (reading.positions ?? [])
    .filter(position => position.employer?.trim() && position.title?.trim())
    .map(position => {
      const here = experiences.some(held => same(held.employer, position.employer) && same(held.title, position.title));
      return { ...position, here, chosen: !here };
    });

  const schools: CvImportSchool[] = (reading.education ?? [])
    .filter(school => school.school?.trim())
    .map(school => {
      const here = educations.some(studied => same(studied.school, school.school) && (!studied.degree || !school.degree ||
        same(studied.degree, school.degree)));
      return { ...school, here, chosen: !here };
    });

  const recommendations: CvImportRecommendation[] = (reading.recommendations ?? [])
    .filter(rec => rec.authorName?.trim() && rec.text?.trim() && rec.text.trim().length >= 20)
    .map(rec => ({ ...rec, chosen: true, here: false }));

  return { rows, skills, skillsBackfill, skillsHere, room, languages, languagesLeftOut, certifications, positions, schools, recommendations };
}

/** Builds the profile form patch from the user's chosen CV import rows, skills, backfill details, and languages. */
export function buildCvImportPatch(
  current: Partial<UserProfile>,
  rows: readonly CvImportRow[],
  skillsTaken: readonly { name: string; years: number; level?: SkillLevel | null }[],
  skillsBackfill: readonly CvImportSkillBackfill[],
  takeLanguages: boolean,
  languages: readonly string[]
): Partial<UserProfile> {
  const patch: Partial<UserProfile> = {};
  for (const row of rows.filter(chosen => chosen.chosen)) {
    patch[row.field] = row.found;
  }
  const backfill = skillsBackfill.filter(skill => skill.chosen);
  if (skillsTaken.length || backfill.length) {
    const details: Record<string, SkillDetail> = { ...current.skillDetails };
    skillsTaken.filter(skill => skill.years > 0 || skill.level).forEach(skill => {
      details[skill.name] = {
        ...(skill.years > 0 ? { years: skill.years } : {}),
        ...(skill.level ? { level: skill.level } : {})
      };
    });
    backfill.forEach(skill => {
      details[skill.name] = {
        ...(details[skill.name] ?? {}),
        ...(skill.years !== undefined ? { years: skill.years } : {}),
        ...(skill.level ? { level: skill.level } : {})
      };
    });
    if (skillsTaken.length) {
      patch.skills = [...(current.skills ?? []), ...skillsTaken.map(skill => skill.name)];
    }
    patch.skillDetails = details;
  }
  if (takeLanguages && languages.length) {
    patch.languages = [...(current.languages ?? []), ...languages];
  }
  return patch;
}
