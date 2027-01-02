// Pure helpers of the extension, shared by its worker and options page, and tested with Node.

/** Where Indezy is unless the options say otherwise. */
export const DEFAULT_BASE = 'https://indezy.swirlit.dev';

/**
 * The Indezy address typed in the options, without a trailing slash, or null when it is not one: HTTPS only, except a
 * local server (http://localhost or 127.0.0.1) for development; no path, query, user or fragment.
 */
export function normalizeBase(text) {
  let url;
  try {
    url = new URL(String(text ?? '').trim());
  } catch {
    return null;
  }
  const local = url.hostname === 'localhost' || url.hostname === '127.0.0.1';
  if (!(url.protocol === 'https:' || (url.protocol === 'http:' && local)) || url.username || url.password || url.search || url.hash ||
      (url.pathname !== '/' && url.pathname !== '')) {
    return null;
  }
  return url.origin;
}

/**
 * Chrome MV3 host-permission match pattern for an Indezy base URL, stripping any explicit port (which MV3 rejects in
 * {@code chrome.permissions.request({ origins })}).
 */
export function hostPermissionPattern(base) {
  const normalized = normalizeBase(base);
  if (!normalized) {
    return null;
  }
  const url = new URL(normalized);
  return `${url.protocol}//${url.hostname}/*`;
}

/** Whether a page's address can be an offer: a web page, not the browser's own pages or a local file. */
export function isWebPage(address) {
  try {
    const url = new URL(address);
    return url.protocol === 'https:' || url.protocol === 'http:';
  } catch {
    return false;
  }
}

/** Indezy's new-opportunity form, opened to look the offer at {@code address} up (carrying optional captured page text in the URL fragment so it stays out of server/proxy logs and URI limits). */
export function addressOfForm(base, address, posting = '') {
  const query = postingQuery(posting);
  const fragment = query ? `#${query.slice(1)}` : '';
  return `${normalizeBase(base) ?? DEFAULT_BASE}/projects/new?from=link&url=${encodeURIComponent(address)}${fragment}`;
}

/** At most this many characters of the posting go in the CV's address, once encoded: the request stays within what a server reads. */
export const POSTING_ENCODED_MAX = 6000;

/**
 * The query that asks Indezy for the CV closest to the posting the form is on: its text, spaces collapsed, cut by whole
 * characters to fit {@link POSTING_ENCODED_MAX} once encoded; empty without any text.
 */
export function postingQuery(text) {
  let characters = Array.from(String(text ?? '').replace(/\s+/g, ' ').trim()).slice(0, 2000);
  while (characters.length && encodeURIComponent(characters.join('')).length > POSTING_ENCODED_MAX) {
    characters = characters.slice(0, Math.floor(characters.length * 0.9));
  }
  return characters.length ? `?posting=${encodeURIComponent(characters.join(''))}` : '';
}

/**
 * The query that asks Indezy for the CV a form takes: the CV profile picked in the options (a positive whole id, anything
 * else ignored) first, then the posting as {@link postingQuery} sends it, plus optional layout (`ANONYMOUS`) and format
 * (`DOCX`); empty without any of them.
 */
export function cvQuery(posting, profileId, layout = 'NAMED', format = 'PDF') {
  if (profileId === 'kept') {
    return '?kept=true';
  }
  const id = Number(profileId);
  const profile = profileId !== null && profileId !== '' && Number.isSafeInteger(id) && id > 0 ? `profileId=${id}` : '';
  const text = postingQuery(posting).slice(1);
  const layoutParam = layout === 'ANONYMOUS' ? 'layout=ANONYMOUS' : '';
  const formatParam = format === 'DOCX' ? 'format=DOCX' : '';
  const parts = [profile, text, layoutParam, formatParam].filter(Boolean);
  return parts.length ? `?${parts.join('&')}` : '';
}

/**
 * Decides how {@code options.js} should persist {@code cvProfileId} when saving settings.
 * Preserves a profile selected after testing a newly entered token/base, clears stale ids when switching base/token
 * without re-listing, and keeps the stored id untouched when the current server/token could not be listed.
 */
export function resolveCvProfileSaveAction({
  typed, selectedValue, listed, listedForBase, listedForToken, normalizedBase, savedBase, savedToken, cvChanged
}) {
  if (!typed) {
    return { action: 'remove' };
  }
  if (selectedValue === 'kept') {
    return { action: 'set', value: 'kept' };
  }
  const listedForCurrent = Boolean(listed && listedForBase === normalizedBase && listedForToken === typed);
  if (listedForCurrent && selectedValue) {
    const id = Number(selectedValue);
    if (Number.isSafeInteger(id) && id > 0) {
      return { action: 'set', value: id };
    }
  }
  if (listed || cvChanged || typed !== savedToken || normalizedBase !== savedBase) {
    return { action: 'remove' };
  }
  return { action: 'keep' };
}

/**
 * Extracts a safe download filename from an HTTP {@code Content-Disposition} header, preferring RFC 5987
 * {@code filename*=UTF-8'<lang>'...}, falling back to quoted or unquoted ASCII {@code filename=...} (ignoring RFC 2047
 * encoded-words), stripping path separators/leading dots/control characters, and returning {@code null} when absent or
 * malformed.
 */
function splitHeaderParams(header) {
  const parts = [];
  let current = '';
  let inQuotes = false;
  let escaped = false;
  for (const ch of header) {
    if (escaped) {
      current += ch;
      escaped = false;
    } else if (inQuotes && ch === '\\') {
      current += ch;
      escaped = true;
    } else if (ch === '"') {
      inQuotes = !inQuotes;
      current += ch;
    } else if (!inQuotes && ch === ';') {
      parts.push(current.trim());
      current = '';
    } else {
      current += ch;
    }
  }
  if (current.trim()) {
    parts.push(current.trim());
  }
  return parts;
}

export function parseContentDispositionFilename(disposition) {
  const header = String(disposition ?? '');
  let encoded;
  let plain;
  for (const part of splitHeaderParams(header)) {
    const extMatch = /^filename\*\s*=\s*UTF-8'[^']*'(.+)$/i.exec(part);
    if (extMatch && encoded === undefined) {
      encoded = extMatch[1];
      continue;
    }
    const quotedMatch = /^filename\s*=\s*"((?:\\.|[^"\\])+)"$/i.exec(part);
    if (quotedMatch && plain === undefined) {
      plain = quotedMatch[1].replace(/\\(.)/g, '$1');
      continue;
    }
    const unquotedMatch = /^filename\s*=\s*([^\s"]+)$/i.exec(part);
    if (unquotedMatch && plain === undefined) {
      plain = unquotedMatch[1];
    }
  }
  let decoded = null;
  if (encoded) {
    try {
      decoded = decodeURIComponent(encoded.trim());
    } catch {
      decoded = null;
    }
  }
  const sanitize = value => {
    if (!value) {
      return null;
    }
    return value
      .replace(/[\x00-\x1f\x7f]/g, '')
      .split(/[\\/]/)
      .pop()
      .trim()
      .replace(/^\.+/, '')
      .trim() || null;
  };
  const decodedSanitized = sanitize(decoded);
  if (decodedSanitized) {
    return decodedSanitized;
  }
  return plain && !plain.startsWith('=?') ? sanitize(plain) : null;
}

/**
 * Strips parameters (e.g. {@code ; charset=binary}) from a {@code Content-Type} header so ATS MIME validators checking
 * {@code file.type === 'application/pdf'} accept the attached CV.
 */
export function normalizeMimeType(header) {
  const bare = String(header ?? '').split(';')[0].trim().toLowerCase();
  return bare || 'application/pdf';
}

const CV_MIME_BY_EXTENSION = {
  pdf: 'application/pdf',
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  doc: 'application/msword',
  odt: 'application/vnd.oasis.opendocument.text'
};

const ALLOWED_CV_MIMES = new Set(Object.values(CV_MIME_BY_EXTENSION));

const CV_EXTENSION_BY_MIME = {
  'application/pdf': 'pdf',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document': 'docx',
  'application/msword': 'doc',
  'application/vnd.oasis.opendocument.text': 'odt'
};

/** Maximum CV byte length transferred from background worker to page frames (15 MiB). */
export const MAX_CV_BYTES = 15 * 1024 * 1024;

/**
 * Ensures the attached CV filename carries an extension matching {@code contentType} (so ATS filename-extension checks
 * never reject extensionless headers like {@code filename="Mon CV"}).
 */
export function ensureCvFilename(name, contentType) {
  const mime = String(contentType ?? '').split(';')[0].trim().toLowerCase();
  const ext = CV_EXTENSION_BY_MIME[mime] ?? 'pdf';
  const clean = String(name ?? '').trim().replace(/\.+$/, '');
  if (!clean) {
    return `cv.${ext}`;
  }
  const existingExt = /\.([a-z0-9]+)$/i.exec(clean)?.[1]?.toLowerCase() ?? '';
  if (existingExt && CV_MIME_BY_EXTENSION[existingExt] === mime) {
    const stem = clean.slice(0, -(existingExt.length + 1)).replace(/\.+$/, '');
    return `${stem || 'cv'}.${existingExt}`;
  }
  if (existingExt && Object.hasOwn(CV_MIME_BY_EXTENSION, existingExt)) {
    const stem = clean.slice(0, -(existingExt.length + 1)).replace(/\.+$/, '');
    return `${stem || 'cv'}.${ext}`;
  }
  return `${clean}.${ext}`;
}

/**
 * Resolves which CV profile option should remain selected in {@code options.js} after listing profiles:
 * preserves the account-agnostic {@code 'kept'} choice even across token/base changes, and only keeps a numeric
 * profile id when the listed account matches the saved account and still owns that id.
 */
export function resolveStoredCvProfileSelection({ storedCvProfileId, sameAccount, availableOptionValues }) {
  const stored = String(storedCvProfileId ?? '');
  if (stored === 'kept' && availableOptionValues.includes('kept')) {
    return 'kept';
  }
  if (sameAccount && stored && availableOptionValues.includes(stored)) {
    return stored;
  }
  return '';
}

/**
 * Decides whether {@code options.js} should keep the current dropdown selection when re-testing credentials:
 * preserves it when credentials are unchanged, when the current selection is account-agnostic ({@code ''} or {@code 'kept'}),
 * or when the dropdown already lists profiles for the exact same (normalizedBase, typed) credentials being re-tested.
 */
export function shouldPreserveCvProfileSelection({
  normalizedBase, typed, savedBase, savedToken, listed, listedForBase, listedForToken, selectedValue
}) {
  const credentialsChanged = normalizedBase !== savedBase || typed !== savedToken;
  return !credentialsChanged
    || selectedValue === 'kept'
    || selectedValue === ''
    || Boolean(listed && listedForBase === normalizedBase && listedForToken === typed);
}

/**
 * Resolves a validated CV document MIME type from the response {@code Content-Type} and optional filename:
 * strips parameters, upgrades {@code application/octet-stream} (or empty header) only when a known CV extension is
 * present, and accepts only canonical {@code application/*} CV document MIME types.
 */
export function resolveCvMimeType(contentTypeHeader, filename) {
  const bare = String(contentTypeHeader ?? '').split(';')[0].trim().toLowerCase();
  const cleanName = String(filename ?? '').trim().replace(/\.+$/, '');
  const ext = /\.([a-z0-9]+)$/i.exec(cleanName)?.[1]?.toLowerCase() ?? '';
  const inferred = CV_MIME_BY_EXTENSION[ext] ?? null;
  if (!bare || bare === 'application/octet-stream') {
    return inferred;
  }
  return ALLOWED_CV_MIMES.has(bare) ? bare : null;
}
