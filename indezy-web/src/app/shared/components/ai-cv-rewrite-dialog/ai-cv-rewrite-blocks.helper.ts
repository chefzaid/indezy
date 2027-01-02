import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AiCvItem, AiCvRefinement, AiCvReviewed, AiCvRewrite, DocumentLanguage } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { newFacts } from '../../utils/fact-check';
import { DiffSegment, changed, wordDiff } from '../../utils/word-diff';

/** A block being reviewed: kept or not, its wording as edited, locked against refinements or not. */
export interface ReviewBlock {
  key: string;
  label: string;
  params?: Record<string, string>;
  before: string | null;
  text: string;
  keep: boolean;
  locked: boolean;
  refining: boolean;
  refinable: boolean;
  multiline: boolean;
  max: number;
  item?: AiCvItem;
  /** The diff last shown, for the text it was computed from. */
  shown?: { text: string; segments: DiffSegment[] };
  /** The new facts last checked, for the text they were found in. */
  checked?: { text: string; facts: string[] };
  /** The AI's impact question on the block, and the freelancer's answer to weave in. */
  question?: string;
  answer?: string;
}

export interface ReviewBlocksResult {
  blocks: ReviewBlock[];
  keepSkills: boolean;
  source: string;
}

export interface AiCvRewriteBlocksHost {
  readonly ai: AiService;
  readonly notifications: NotificationService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  language: DocumentLanguage;
  focus: string;
  lockedPhrases: string[];
  blocks: ReviewBlock[];
  asking: boolean;
}

/** Builds the editable review blocks and baseline fact-check source text from an AI rewrite response. */
export function buildReviewBlocks(rewrite: AiCvRewrite): ReviewBlocksResult {
  const block = (key: string, label: string, before: string | null, after: string, options: Partial<ReviewBlock>): ReviewBlock => ({
    key, label, before, text: after, keep: changed(before, after), locked: false, refining: false, refinable: true,
    multiline: true, max: 600, ...options
  });
  const items = (list: AiCvItem[], kind: 'mission' | 'position'): ReviewBlock[] => list
    .filter((item): item is AiCvItem & { after: string } => !!item.after && changed(item.before, item.after))
    .map(item => block(`${kind}-${item.number}`, `ai.cv.${kind}`, item.before, item.after, { params: { title: item.title ?? '' }, item }));
  const blocks: ReviewBlock[] = [
    ...(changed(rewrite.headline.before, rewrite.headline.after) && rewrite.headline.after ?
      [block('headline', 'ai.cv.headline', rewrite.headline.before, rewrite.headline.after, { refinable: false, multiline: false, max: 120 })] : []),
    ...(changed(rewrite.summary.before, rewrite.summary.after) && rewrite.summary.after ?
      [block('summary', 'ai.cv.summary', rewrite.summary.before, rewrite.summary.after, { max: 900 })] : []),
    ...items(rewrite.missions, 'mission'),
    ...items(rewrite.positions, 'position')
  ];
  const keepSkills = rewrite.skills.join() !== rewrite.skillsBefore.join();
  const source = [
    rewrite.headline.before,
    rewrite.summary.before,
    ...rewrite.skillsBefore,
    ...[...rewrite.missions, ...rewrite.positions].flatMap(item => [item.title, item.before, item.stack]),
    rewrite.fileText
  ].filter((text): text is string => !!text).join('. ');
  return { blocks, keepSkills, source };
}

/** Memoized fact-check of newly introduced numbers/names against the profile's baseline source. */
export function computeBlockFacts(block: ReviewBlock, source: string): string[] {
  if (block.checked?.text !== block.text) {
    block.checked = { text: block.text, facts: newFacts(block.text, source) };
  }
  return block.checked.facts;
}

/** Memoized word-level diff segments between the original and current block text. */
export function computeBlockSegments(block: ReviewBlock): DiffSegment[] {
  if (block.shown?.text !== block.text) {
    block.shown = { text: block.text, segments: wordDiff(block.before, block.text) };
  }
  return block.shown.segments;
}

export function keptBlockText(blocks: ReviewBlock[], key: string): string | null {
  const block = blocks.find(candidate => candidate.key === key);
  return block?.keep ? block.text.trim() || null : null;
}

export function keptBlockItems(blocks: ReviewBlock[], kind: 'mission' | 'position'): { block: ReviewBlock; item: AiCvItem; description: string }[] {
  return blocks
    .filter(block => block.item && block.key.startsWith(kind + '-') && block.keep && block.text.trim())
    .map(block => ({ block, item: block.item!, description: block.text.trim() }));
}

export function buildReviewedWording(blocks: ReviewBlock[], keepSkills: boolean, rewrite: AiCvRewrite | null): AiCvReviewed {
  return {
    headline: keptBlockText(blocks, 'headline'),
    summary: keptBlockText(blocks, 'summary'),
    skills: keepSkills && rewrite ? rewrite.skills : [],
    missions: keptBlockItems(blocks, 'mission').map(({ item, description }) => ({ number: item.number, description })),
    positions: keptBlockItems(blocks, 'position').map(({ item, description }) => ({ number: item.number, description }))
  };
}

/** Asks the AI for impact questions on the kept, unlocked blocks and attaches them in place. */
export function askReviewBlockQuestions(host: AiCvRewriteBlocksHost): void {
  const blocks = host.blocks
    .filter(block => block.keep && !block.locked && block.text.trim())
    .map(block => ({ key: block.key, text: block.text.trim() }));
  if (!blocks.length || host.asking) {
    return;
  }
  host.asking = true;
  host.ai.cvQuestions(blocks, host.language).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: questions => {
      host.asking = false;
      for (const { key, question } of questions) {
        const block = host.blocks.find(candidate => candidate.key === key);
        if (block) {
          block.question = question;
          block.answer = '';
        }
      }
      if (!questions.length) {
        host.notifications.success('ai.cv.noQuestions');
      }
      host.changes.markForCheck();
    },
    error: (error: HttpErrorResponse) => {
      host.asking = false;
      host.notifications.error(aiErrorKey(error));
      host.changes.markForCheck();
    }
  });
}

/** Refines a single review block via AI while respecting locked phrases and optional impact-question answers. */
export function refineReviewBlock(host: AiCvRewriteBlocksHost, block: ReviewBlock, refinement: AiCvRefinement, answer: string | null = null): void {
  const text = block.text.trim();
  if (block.locked || !block.keep || !text || block.refining) {
    return;
  }
  block.refining = true;
  host.ai.refineCv({
    text,
    refinement,
    focus: refinement === 'HIGHLIGHT' ? host.focus.trim() || null : null,
    ...(answer ? { answer } : {}),
    locked: host.lockedPhrases,
    language: host.language
  }).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: ({ text: refined }) => {
      block.refining = false;
      block.text = refined.slice(0, block.max);
      if (answer) {
        block.question = undefined;
        block.answer = undefined;
      }
      host.changes.markForCheck();
    },
    error: (error: HttpErrorResponse) => {
      block.refining = false;
      host.notifications.error(aiErrorKey(error));
      host.changes.markForCheck();
    }
  });
}
