import { NewPoll, PostDetails } from '../../../models';

/** Combines main post text with optional mission/availability facts and poll choices for confidentiality scanning. */
export function buildFeedConfidentialityReview(
  text: string,
  facts: PostDetails | null,
  poll: NewPoll | null
): { reviewText: string; hasExtras: boolean } {
  const extras = [facts?.role, facts?.client, facts?.city, ...(poll?.choices ?? [])]
    .filter((part): part is string => !!part && part.trim().length > 0);
  return {
    reviewText: extras.length ? `${text}\n${extras.join('\n')}` : text,
    hasExtras: extras.length > 0
  };
}

/** Extracts the anonymized body text back out of a combined confidentiality review result. */
export function extractAnonymizedFeedDraft(originalText: string, reviewedText: string, hasExtras: boolean): string {
  if (!hasExtras) {
    return reviewedText;
  }
  const lineCount = originalText.split('\n').length;
  return reviewedText.split('\n').slice(0, lineCount).join('\n') || originalText;
}

/** Converts a local datetime-local input value into an ISO timestamp (or null when empty). */
export function resolveFeedScheduleIso(rawValue: string): string | null {
  return rawValue ? new Date(rawValue).toISOString() : null;
}

/** Maps HTTP error status codes when publishing a feed post to its i18n message key. */
export function feedPostErrorKey(status?: number): string {
  return status === 429 ? 'network.feed.tooManyPosts' : 'network.feed.postError';
}

/** Maps HTTP error status codes when saving/scheduling a draft post to its i18n message key. */
export function feedDraftErrorKey(status?: number): string {
  if (status === 400) {
    return 'network.drafts.scheduleError';
  }
  return status === 409 ? 'network.drafts.limit' : 'network.drafts.saveError';
}
