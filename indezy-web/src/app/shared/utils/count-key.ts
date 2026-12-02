/**
 * The translation key for a count: `<key>One` for one ("ends tomorrow", "1 day late"), `<key>Today` for none when
 * `today` says the key has such a form ("ends today"), else the key itself with its plural.
 */
export function countKey(key: string, count: number | null | undefined, today = false): string {
  if (today && count === 0) {
    return `${key}Today`;
  }
  return count === 1 ? `${key}One` : key;
}
