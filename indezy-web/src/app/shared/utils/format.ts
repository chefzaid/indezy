const currencyFormatters = new Map<string, Intl.NumberFormat>();
const dateFormatters = new Map<string, Intl.DateTimeFormat>();

/** Formats a numeric amount as a localized currency string (cached Intl.NumberFormat instances). */
export function formatCurrency(value: number, currency = 'EUR', locale = 'fr-FR', maximumFractionDigits?: number): string {
  const key = `${locale}|${currency}|${maximumFractionDigits ?? 'default'}`;
  let formatter = currencyFormatters.get(key);
  if (!formatter) {
    const options: Intl.NumberFormatOptions = { style: 'currency', currency };
    if (maximumFractionDigits !== undefined) {
      options.maximumFractionDigits = maximumFractionDigits;
    }
    formatter = new Intl.NumberFormat(locale, options);
    currencyFormatters.set(key, formatter);
  }
  return formatter.format(value);
}

/** Formats a YYYY-MM-DD ISO date string into a localized human-readable date, or '' when empty. */
export function formatIsoDate(iso: string | null | undefined, locale = 'fr-FR', dateStyle: 'short' | 'medium' | 'long' = 'long'): string {
  if (!iso) {
    return '';
  }
  const key = `${locale}|${dateStyle}`;
  let formatter = dateFormatters.get(key);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat(locale, { dateStyle });
    dateFormatters.set(key, formatter);
  }
  return formatter.format(new Date(`${iso}T12:00:00`));
}

/** Returns local calendar date as YYYY-MM-DD (avoids UTC off-by-one shifts around midnight). */
export function todayIsoDate(now = new Date()): string {
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  const d = String(now.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}
