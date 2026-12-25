// What changed on an offer, in words (see docs/features.md#mission-history)

import { TranslateService } from '@ngx-translate/core';
import { OfferChange } from '../../models/offer.models';

/** Parses a "min|max" value into its bounds. */
function parseBounds(value: string | undefined): { min?: number; max?: number } | null {
  if (!value) {
    return null;
  }
  const [min, max] = value.split('|').map(part => {
    if (!part) {
      return undefined;
    }
    const parsed = Number(part);
    return Number.isFinite(parsed) ? parsed : undefined;
  });
  if (min === undefined && max === undefined) {
    return null;
  }
  return { min, max };
}

/** Formats a single amount or a range "500–700 €" using the locale currency format. */
function formatBounds(bounds: { min?: number; max?: number }, euros: (v: number) => string): string {
  if (bounds.min !== undefined && bounds.max !== undefined && bounds.min !== bounds.max) {
    return `${euros(bounds.min)}–${euros(bounds.max)}`;
  }
  return euros((bounds.max ?? bounds.min)!);
}

/** "Rate raised from €500 to €550", "Start moved to Nov 2", "Description rewritten"... in the interface's language. */
export function describeOfferChange(change: OfferChange, translate: TranslateService, locale: string): string {
  const euros = (value: number): string => new Intl.NumberFormat(locale, { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 })
    .format(value);
  if (change.field === 'RATE' || change.field === 'BUDGET') {
    const prefix = change.field === 'BUDGET' ? 'budget' : 'rate';
    const before = parseBounds(change.before);
    const after = parseBounds(change.after);
    if (!after) {
      return translate.instant(`offers.history.${prefix}Changed`);
    }
    const afterLabel = formatBounds(after, euros);
    if (!before) {
      return translate.instant(`offers.history.${prefix}Stated`, { after: afterLabel });
    }
    const beforeLabel = formatBounds(before, euros);
    const beforeTop = before.max ?? before.min!;
    const afterTop = after.max ?? after.min!;
    const beforeFloor = before.min ?? before.max!;
    const afterFloor = after.min ?? after.max!;
    let direction: 'Raised' | 'Lowered' | 'Changed';
    if (afterTop > beforeTop) {
      direction = 'Raised';
    } else if (afterTop < beforeTop) {
      direction = 'Lowered';
    } else if (afterFloor > beforeFloor) {
      direction = 'Raised';
    } else if (afterFloor < beforeFloor) {
      direction = 'Lowered';
    } else {
      direction = 'Changed';
    }
    return translate.instant(`offers.history.${prefix}${direction}`, { before: beforeLabel, after: afterLabel });
  }
  if (change.field === 'START') {
    if (change.after === 'ASAP') {
      return translate.instant('offers.history.startAsap');
    }
    const day = change.after ? new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short', year: 'numeric' })
      .format(new Date(`${change.after}T00:00:00`)) : '';
    return translate.instant(change.before ? 'offers.history.startMoved' : 'offers.history.startStated', { day });
  }
  return translate.instant('offers.history.description');
}
