import { TranslateService } from '@ngx-translate/core';
import { NetworkPost, Poll, PostDetails, REACTIONS, Reaction } from '../../../models';

/** A piece of a post's text: plain text, a clickable URL, a member mentioned, or a #tag. */
export type PostSegment = { text: string } | { url: string } | { handle: string } | { tag: string };

/** URLs, @handles and #tags of a post's text, the rest kept as written (URLs matched first). */
const TOKEN = /(https?:\/\/[^\s<>"')\]\u200B]+)|(@[a-z][a-z0-9_]{2,29})|(#[\p{L}\p{N}][\p{L}\p{N}_-]{0,39})/gu;
export const POST_URL_CHECK = /https?:\/\/[^\s<>"')\]\u200B]+/i;

/** Splits a post's text into plain text, clickable URLs, mentions and #tags; nothing is read as HTML. */
export function segments(text: string): PostSegment[] {
  const parts: PostSegment[] = [];
  let last = 0;
  for (const match of text.matchAll(TOKEN)) {
    const start = match.index!;
    const before = start === 0 ? '' : text[start - 1];
    if (match[1]) {
      let end = match[1].length;
      while (end > 0 && '.,;:!?'.includes(match[1][end - 1])) {
        end--;
      }
      const cleaned = match[1].slice(0, end);
      if (start > last) {
        parts.push({ text: text.slice(last, start) });
      }
      parts.push({ url: cleaned });
      last = start + cleaned.length;
      continue;
    }
    if (/[\p{L}\p{N}_]/u.test(before)) {
      continue;
    }
    if (start > last) {
      parts.push({ text: text.slice(last, start) });
    }
    parts.push(match[2] ? { handle: match[2].slice(1) } : { tag: match[3].slice(1) });
    last = start + match[0].length;
  }
  if (last < text.length) {
    parts.push({ text: text.slice(last) });
  }
  return parts;
}

export function postReactionEmoji(reaction?: Reaction): string {
  return REACTIONS.find(known => known.reaction === (reaction ?? 'LIKE'))?.emoji ?? '❤️';
}

/** The emoji of the most frequent reactions, three at most. */
export function topPostReactions(post: NetworkPost): string[] {
  const shown = (post.reactions ?? []).slice(0, 3)
    .map(item => REACTIONS.find(known => known.reaction === item.reaction)?.emoji ?? '❤️');
  return shown.length ? shown : ['❤️'];
}

/** The daily rate range as read: "600–700 €", "from 600 €", "up to 700 €". */
export function formatPostRate(facts: PostDetails, translate: TranslateService): string {
  if (facts.rateMin !== null && facts.rateMax !== null) {
    return facts.rateMin === facts.rateMax ? `${facts.rateMin} €` : `${facts.rateMin}–${facts.rateMax} €`;
  }
  return facts.rateMin !== null
    ? translate.instant('network.kinds.rateFrom', { rate: facts.rateMin })
    : translate.instant('network.kinds.rateUpTo', { rate: facts.rateMax });
}

/** The share of the votes a choice has, in whole percents. */
export function pollChoiceShare(poll: Poll, index: number): number {
  return poll.total ? Math.round(100 * (poll.choices[index].votes ?? 0) / poll.total) : 0;
}

/** Combines a post body and optional structured details into text for confidentiality screening. */
export function buildPostReviewPayload(text: string, facts: PostDetails | null): string {
  return [text, facts?.role, facts?.client, facts?.city]
    .filter((part): part is string => !!part && part.trim().length > 0).join('\n');
}

/** Restores the post body lines from an anonymized confidentiality review response that may append structured details. */
export function extractAnonymizedPostBody(originalText: string, anonymizedText: string): string {
  const lineCount = originalText.split('\n').length;
  return anonymizedText.split('\n').slice(0, lineCount).join('\n') || originalText;
}
