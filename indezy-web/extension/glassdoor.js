import { DEFAULT_BASE, normalizeBase } from './links.js';

/**
 * User-initiated Glassdoor page summary parser for the Indezy browser extension.
 * Runs strictly on the page the user is currently viewing in their own browser — never scrapes or bypasses walls.
 */

const GLASSDOOR_TLDS = '(?:com|fr|co\\.uk|de|ca|nl|ch|be|es|it|ie|co\\.in|com\\.au|com\\.br|com\\.mx|sg|at|pl|co\\.nz|com\\.hk|co\\.jp)';
const GLASSDOOR_HOST_RE = new RegExp(`^(?:[a-z0-9-]+\\.)*glassdoor\\.${GLASSDOOR_TLDS}$`, 'i');

export function isGlassdoorUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') {
    return false;
  }
  try {
    const parsed = new URL(rawUrl);
    return (parsed.protocol === 'https:' || parsed.protocol === 'http:')
      && GLASSDOOR_HOST_RE.test(parsed.hostname);
  } catch {
    return false;
  }
}

function parseRating(raw) {
  if (!raw) {
    return null;
  }
  const normalized = String(raw).replace(',', '.').trim();
  const num = Number.parseFloat(normalized);
  if (!Number.isFinite(num) || num < 1 || num > 5) {
    return null;
  }
  return Math.round(num * 10) / 10;
}

function parsePercent(raw) {
  if (!raw) {
    return null;
  }
  const num = Number.parseInt(String(raw), 10);
  if (!Number.isFinite(num) || num < 0 || num > 100) {
    return null;
  }
  return num;
}

function parseReviewCount(raw) {
  if (!raw) {
    return null;
  }
  const compact = String(raw).toLowerCase().replace(/\s+/g, '').replace(',', '.');
  const mMatch = compact.match(/^(\d+(?:\.\d+)?)m$/);
  if (mMatch) {
    return Math.round(Number.parseFloat(mMatch[1]) * 1_000_000);
  }
  const kMatch = compact.match(/^(\d+(?:\.\d+)?)k$/);
  if (kMatch) {
    return Math.round(Number.parseFloat(kMatch[1]) * 1000);
  }
  const digits = compact.replace(/[^\d]/g, '');
  if (!digits) {
    return null;
  }
  const n = Number.parseInt(digits, 10);
  return Number.isFinite(n) && n >= 0 ? n : null;
}

/**
 * Extracts visible summary metrics (overall rating, review count, recommend %, CEO approval %, company name)
 * from a Glassdoor overview/reviews page's visible text and title.
 */
export function parseGlassdoorSnapshot({ title = '', text = '', url = '' }) {
  if (!isGlassdoorUrl(url)) {
    return null;
  }
  const cleanText = String(text || '').replace(/\u00a0/g, ' ');
  const cleanTitle = String(title || '').trim();
  const prefixMatch = cleanTitle.match(/^(?:Working at|Overview of|(?:(?:Employee\s+)?Reviews|Salaries|Interviews|Benefits|Jobs)\s+(?:for|at|of)|Travailler chez|Pr[ée]sentation\s+(?:de\s+|d['’])|(?:Avis\s+(?:des\s+(?:employ[ée]s|salari[ée]s)|d['’]employ[ée]s|de\s+salari[ée]s)|Salaires|Avantages|Entretiens|Questions\s+d['’]entretien|Offres\s+d['’]emploi)\s+(?:chez\s+|sur\s+(?:l['’]entreprise\s+|la\s+soci[ée]t[ée]\s+)?|de\s+(?:l['’]entreprise\s+|la\s+soci[ée]t[ée]\s+)?|d['’])|Avis(?:\s+(?:sur(?:\s+(?:l['’]entreprise|la\s+soci[ée]t[ée]))?\s+|chez\s+|de(?:\s+(?:l['’]entreprise|la\s+soci[ée]t[ée]))?\s+|d['’])|\s*:\s*|\s+))\s*([^|–—:]+)/i);
  const suffixMatch = cleanTitle.match(/^([^|–—:]+?)(?:\s*:\s*(?:\d[\d\s,.]*[km]?\+?\s+|(?:employee|company|job)\s+)?(?:salaires|avis|avantages|entretiens|pr[ée]sentation|reviews|salaries|overview|interviews|benefits|jobs)|\s*(?:[-–—]\s*)?(?:Avis|Reviews|Overview|Salaries|Pr[ée]sentation|Salaires|Entretiens|Interviews|Benefits|Avantages|Jobs))\b/i);
  const fallbackMatch = cleanTitle.match(/^([^|–—:]+?)(?:\s*:\s*[^|]+)?\s*\|\s*Glassdoor\b/i);
  const rawCompany = (prefixMatch?.[1] ?? suffixMatch?.[1] ?? fallbackMatch?.[1] ?? '').trim();
  const companyName = rawCompany.replace(/\s+[-–—]\s+.*$/, '').replace(/[\s\-–—:]+$/, '').trim() || null;

  const overallMatch = cleanText.match(/(?:Note globale|Overall rating)(?:\s*\([^)]{1,30}\))?[^\d\r\n]{0,20}([1-5](?:[.,]\d{1,2})?)\b/i)
    ?? cleanText.match(/\b([1-5](?:[.,]\d{1,2})?)\s*(?:\/\s*5|(?:[ée]toiles?\s+)?sur\s+5|(?:stars?\s+)?out\s+of\s+5)\b/i)
    ?? cleanText.match(/(?<!\b(?:filter|sort|your|my|by|star)\s)\bRating\b(?:\s*\([^)]{1,30}\))?[^\d\r\n]{0,20}([1-5](?:[.,]\d{1,2})?)\b/i)
    ?? cleanText.match(/\b([1-5][.,]\d{1,2})\s*(?:(?:[ée]toiles?|stars?)\b|[★⭐])/i)
    ?? cleanText.match(/\b([1-5])\s*(?:[★⭐]|(?:[ée]toiles?|stars?)\b)(?!\s*(?:\(\s*)?\d+\s*%)/i);
  const overallRating = parseRating(overallMatch?.[1]);

  const recommendMatch = cleanText.match(/(\d{1,3})\s*%\s*(?:(?:des\s+(?:employ[ée]s|salari[ée]s)\s+)?recommand(?:e|ent|erai(?:t|ent))|(?:de\s+)?recommandation\b|(?:of\s+employees\s+)?(?:would\s+)?recommend(?:\s+to\s+a\s+friend)?)/i)
    ?? cleanText.match(/(?:Recommand(?:e|ent|erai(?:t|ent))\s+[àa]\s+un\s+ami|Recommandation|Recommanderait|Recommend to a friend)[^\d\r\n]{0,20}(\d{1,3})\s*%/i);
  const recommendPercent = parsePercent(recommendMatch?.[1]);

  const ceoMatch = cleanText.match(/(\d{1,3})\s*%\s*(?:(?:des\s+(?:employ[ée]s|salari[ée]s)\s+)?approuv(?:ent|e)\s+(?:le|la|du|de\s+la)\s+(?:PDG|CEO|DG)\b|(?:d['’])?approbation\s+(?:(?:du|de\s+la)\s+)?(?:PDG|CEO|DG)\b|(?:of\s+employees\s+)?approve\s+of\s+(?:the\s+)?CEO\b|CEO\s+approval\b)/i)
    ?? cleanText.match(/(?:Approbation\s+(?:(?:du|de\s+la)\s+)?(?:PDG|CEO|DG)|Approuve(?:nt)?\s+(?:le|la)\s+(?:PDG|CEO|DG)|Approve\s+of\s+(?:the\s+)?CEO|CEO\s+approval)[^\d\r\n]{0,20}(\d{1,3})\s*%/i);
  const ceoApprovalPercent = parsePercent(ceoMatch?.[1]);

  const countMatch = cleanText.match(/(?:^|[^\d.,])(\d+(?:[.,]\d+)?[ \t\u202f]*[km]|\d{1,3}(?:[ \t\u202f.,]\d{3})+|\d+)\+?[ \t\u202f]*(?:(?:glassdoor|employee|company|total|verified|verified\s+employee|d['’]employ[ée]s|de\s+salari[ée]s)\s+)?(?:avis|reviews?)\b/i)
    ?? cleanText.match(/\b(?:avis|reviews?)[ \t\u202f]*\(\s*(\d+(?:[.,]\d+)?[ \t\u202f]*[km]|\d{1,3}(?:[ \t\u202f.,]\d{3})+|\d+)\+?\s*\)/i);
  const reviewCount = parseReviewCount(countMatch?.[1]);

  if (overallRating === null) {
    return null;
  }
  return {
    source: 'GLASSDOOR',
    companyName,
    overallRating,
    recommendPercent,
    ceoApprovalPercent,
    reviewCount,
    sourceUrl: url
  };
}

/**
 * Merges a primary Glassdoor snapshot (e.g. from {@code <main>}) with a broader fallback snapshot (from {@code <body>})
 * so fields living outside {@code <main>} (header/sidebar review count, recommend %, CEO approval, company name) are kept.
 */
export function mergeGlassdoorSnapshots(primary, fallback) {
  if (!primary) {
    return fallback ?? null;
  }
  if (!fallback) {
    return primary;
  }
  return {
    source: primary.source,
    companyName: primary.companyName ?? fallback.companyName ?? null,
    overallRating: primary.overallRating ?? fallback.overallRating,
    recommendPercent: primary.recommendPercent ?? fallback.recommendPercent ?? null,
    ceoApprovalPercent: primary.ceoApprovalPercent ?? fallback.ceoApprovalPercent ?? null,
    reviewCount: primary.reviewCount ?? fallback.reviewCount ?? null,
    sourceUrl: primary.sourceUrl || fallback.sourceUrl
  };
}

/** Builds an Indezy URL that opens the Clients directory with pre-filled Glassdoor snapshot parameters. */
export function buildGlassdoorImportUrl(baseUrl, snapshot) {
  const params = new URLSearchParams();
  params.set('gdRating', String(snapshot.overallRating));
  if (snapshot.companyName) {
    params.set('q', snapshot.companyName);
  }
  if (snapshot.recommendPercent !== null && snapshot.recommendPercent !== undefined) {
    params.set('gdRecommend', String(snapshot.recommendPercent));
  }
  if (snapshot.ceoApprovalPercent !== null && snapshot.ceoApprovalPercent !== undefined) {
    params.set('gdCeo', String(snapshot.ceoApprovalPercent));
  }
  if (snapshot.reviewCount !== null && snapshot.reviewCount !== undefined) {
    params.set('gdCount', String(snapshot.reviewCount));
  }
  if (snapshot.sourceUrl) {
    params.set('gdUrl', snapshot.sourceUrl);
  }
  const normalizedBase = normalizeBase(baseUrl) ?? DEFAULT_BASE;
  return `${normalizedBase}/clients?${params.toString()}`;
}
