import { TranslateService } from '@ngx-translate/core';
import { AiDebrief, ProjectStatus } from '../../../models';

/** The stage an outcome moves the opportunity to, from the stages it may come from. */
const MOVES: Record<AiDebrief['outcome'], { to: ProjectStatus; from: ProjectStatus[] } | null> = {
  NEXT_ROUND: { to: ProjectStatus.INTERVIEW, from: [ProjectStatus.CONTACT] },
  OFFER: { to: ProjectStatus.OFFER, from: [ProjectStatus.CONTACT, ProjectStatus.INTERVIEW] },
  REJECTED: { to: ProjectStatus.LOST, from: [ProjectStatus.CONTACT, ProjectStatus.INTERVIEW, ProjectStatus.OFFER] },
  WAITING: null
};

export function resolveSuggestedDebriefMove(
  debrief: AiDebrief | null,
  status: ProjectStatus | undefined
): ProjectStatus | null {
  const move = debrief ? MOVES[debrief.outcome] : null;
  return move && status && move.from.includes(status) ? move.to : null;
}

export function buildRoundChecklist(nextSteps: string[] | undefined): { label: string; done: boolean }[] {
  return (nextSteps ?? [])
    .map(item => item.trim().slice(0, 200))
    .filter(Boolean)
    .slice(0, 20)
    .map(label => ({ label, done: false }));
}

export function formatDebriefMarkdownNote(
  translate: TranslateService,
  rawNotes: string,
  debrief: AiDebrief
): string {
  const t = (key: string, params?: Record<string, unknown>): string => translate.instant(`ai.debrief.${key}`, params);
  return [
    `## ${t('title')}`,
    rawNotes.trim(),
    `**${t('outcomes.' + debrief.outcome)}**`,
    ...(debrief.nextRound ? [t('nextRound', { round: debrief.nextRound })] : []),
    ...(debrief.nextSteps.length ? [`### ${t('nextSteps')}`, debrief.nextSteps.map(step => `- [ ] ${step}`).join('\n')] : []),
    ...(debrief.thankYouBody ? [`### ${t('thankYou')}`, `**${debrief.thankYouSubject}**`, debrief.thankYouBody] : [])
  ].join('\n\n');
}
