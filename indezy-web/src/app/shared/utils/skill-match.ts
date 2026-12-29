const SKILL_ALIASES: Record<string, string> = {
  js: 'javascript',
  ts: 'typescript',
  k8s: 'kubernetes',
  postgres: 'postgresql',
  pg: 'postgresql',
  springboot: 'spring boot',
  nodejs: 'node.js',
  node: 'node.js',
  reactjs: 'react',
  vuejs: 'vue',
  angularjs: 'angular',
  csharp: 'c#',
  dotnet: '.net',
  golang: 'go',
  py: 'python'
};

/** Normalizes a skill name consistently with backend SkillNames (case, whitespace, common aliases). */
export function normalizeSkillKey(skill: string | undefined | null): string {
  const cleaned = (skill ?? '').trim().toLowerCase().replace(/\s+/g, ' ');
  if (!cleaned) {
    return '';
  }
  const compact = cleaned.replace(/[\s\-_.]+/g, '');
  return SKILL_ALIASES[cleaned] ?? SKILL_ALIASES[compact] ?? cleaned;
}

/** Splits a comma-separated tech stack into trimmed, non-empty tags. */
export function parseTechTags(techStack: string | undefined | null): string[] {
  return (techStack ?? '')
    .split(',')
    .map(tag => tag.trim())
    .filter(tag => tag.length > 0);
}

/** Percentage (0–100) of the opportunity's tags that appear in the freelancer's skills, normalizing case & aliases. */
export function skillMatchScore(techStack: string | undefined | null, skills: string[] | undefined | null): number {
  const tags = parseTechTags(techStack);
  if (tags.length === 0) {
    return 0;
  }
  const skillSet = new Set((skills ?? []).map(normalizeSkillKey).filter(skill => skill.length > 0));
  if (skillSet.size === 0) {
    return 0;
  }
  const matches = tags.filter(tag => skillSet.has(normalizeSkillKey(tag))).length;
  return Math.round((matches / tags.length) * 100);
}
