/**
 * Normalizes a user-supplied external URL for safe binding to `<a [href]>`.
 * Rejects non-HTTP(S) schemes (such as `javascript:`, `data:`, `vbscript:`) and
 * prepends `https://` when a bare domain (e.g. `example.com/jobs`) is provided.
 */
export function externalUrl(raw?: string | null): string | null {
  const trimmed = raw?.trim();
  if (!trimmed || trimmed.startsWith('/')) {
    return null;
  }
  const hasScheme = /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(trimmed);
  const candidate = hasScheme ? trimmed : `https://${trimmed}`;
  try {
    const parsed = new URL(candidate);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null;
    }
    return candidate;
  } catch {
    return null;
  }
}
