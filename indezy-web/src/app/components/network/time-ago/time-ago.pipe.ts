import { Pipe, PipeTransform, inject } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { currentLanguage } from '../../../shared/locale/app-locale';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

const shortRelativeFormatters = new Map<string, Intl.RelativeTimeFormat>();
const sameYearDateFormatters = new Map<string, Intl.DateTimeFormat>();
const withYearDateFormatters = new Map<string, Intl.DateTimeFormat>();

function shortRelative(locale: string): Intl.RelativeTimeFormat {
  let fmt = shortRelativeFormatters.get(locale);
  if (!fmt) {
    fmt = new Intl.RelativeTimeFormat(locale, { numeric: 'always', style: 'short' });
    shortRelativeFormatters.set(locale, fmt);
  }
  return fmt;
}

function shortDate(locale: string, sameYear: boolean): Intl.DateTimeFormat {
  const cache = sameYear ? sameYearDateFormatters : withYearDateFormatters;
  let fmt = cache.get(locale);
  if (!fmt) {
    fmt = new Intl.DateTimeFormat(locale, sameYear ? { day: 'numeric', month: 'short' } :
      { day: 'numeric', month: 'short', year: 'numeric' });
    cache.set(locale, fmt);
  }
  return fmt;
}

/**
 * How long ago a moment was, as social feeds say it: "now", "5 min ago", "3 h ago", "2 days ago"; past a week, the date
 * ("12 Nov"), with its year when not this one. In the interface language.
 */
@Pipe({ name: 'timeAgo' })
export class TimeAgoPipe implements PipeTransform {
  private readonly translate = inject(TranslateService);

  transform(value: string | Date | null | undefined, now: Date = new Date()): string {
    if (!value) {
      return '';
    }
    const at = value instanceof Date ? value : new Date(value);
    // A date that does not read as one says nothing rather than breaking the template.
    if (Number.isNaN(at.getTime())) {
      return '';
    }
    const locale = currentLanguage(this.translate);
    const elapsed = now.getTime() - at.getTime();
    if (elapsed < MINUTE) {
      return this.translate.instant('network.time.now');
    }
    const relative = shortRelative(locale);
    if (elapsed < HOUR) {
      return relative.format(-Math.floor(elapsed / MINUTE), 'minute');
    }
    if (elapsed < DAY) {
      return relative.format(-Math.floor(elapsed / HOUR), 'hour');
    }
    if (elapsed < 7 * DAY) {
      return relative.format(-Math.floor(elapsed / DAY), 'day');
    }
    return shortDate(locale, at.getFullYear() === now.getFullYear()).format(at);
  }
}
