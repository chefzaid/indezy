// The form co-pilot: which profile value an application form's field asks for, and the filling itself, run in the page
// the freelancer chose (it never submits). Pure, so its matching is tested with Node.

/**
 * The profile values a form can be filled with, from Indezy's profile (GET /api/application-profile), empty ones left out.
 */
export function valuesOf(profile) {
  const skills = Array.isArray(profile?.skills) ? profile.skills.filter(Boolean).join(', ') : profile?.skills;
  const values = {
    firstName: profile?.firstName,
    lastName: profile?.lastName,
    fullName: [profile?.firstName, profile?.lastName].filter(Boolean).join(' '),
    email: profile?.email,
    phone: profile?.phone,
    city: profile?.city,
    address: profile?.address,
    company: profile?.company,
    bio: profile?.bio,
    skills,
    linkedin: profile?.linkedin,
    github: profile?.github,
    website: profile?.website,
    title: profile?.position,
    rate: profile?.targetDailyRate == null ? null : String(profile.targetDailyRate),
    availability: profile?.availabilityDate,
    language: profile?.language
  };
  return Object.fromEntries(Object.entries(values).filter(([, value]) => value !== null && value !== undefined && String(value).trim() !== ''));
}

/**
 * Fills the page's empty fields from the values, by what each field says it is (its autocomplete, name, id, placeholder,
 * label), in French or English; supports text inputs, bio/skills textareas, locale-formatted availability dates, and
 * CV file inputs (including dropzones accepting PDF/DOCX). Never fills passwords, hidden/disabled fields, or non-empty
 * fields. Self-contained so it can be injected directly via chrome.scripting.executeScript.
 */
export function fillFields(values, cv) {
  const RULES = [
    ['email', /\b(e-?mail|courriel|mail)\b/],
    ['phone', /\b(phone|telephone|tel|mobile|portable|gsm)\b/],
    ['linkedin', /linked\s?in/],
    ['github', /git\s?hub/],
    ['website', /\b(website|site web|site internet|portfolio)\b|(?<!\b(?:twitter|x|facebook|instagram|tiktok|youtube|company|entreprise|job|offer|offre|photo|avatar|image|logo|video|calendar|booking|meeting|profile|linkedin|github)\s)\burl\b/],
    ['company', /\b(company|entreprise|societe|organi[sz]ation)\b/],
    ['address', /\b(street.?address|adresse|address)\b/],
    ['city', /\b(city|ville|localite|town)\b/],
    ['skills', /\b(skills?|competences?|stack|technologies|tech.?stack)\b/],
    ['rate', /(?<!\b(?:currency|devise|unit|unite)\s+(?:du\s+|de\s+la\s+|de\s+|des\s+|of\s+|for\s+)?)\b(tjm|daily.?rate|day.?rate|taux journalier)\b(?!\s+(?:currency|devise|unit|unite|type|period|periode|mode|card|sheet|plan|table|code)\b)|(?<!\b(?:tax|vat|tva|hourly|hour|annual|monthly|weekly|salary|overtime|markup|interest|exchange|conversion|discount|commission|success|click|open|bounce|growth|flat|base|margin|currency|devise|unit|unite)\s)\brate\b(?!\s+(?:currency|devise|unit|unite|type|period|periode|mode|card|sheet|plan|table|code|hourly|monthly|annual|yearly|weekly|per\s+(?:hour|heure|month|mois|year|an|week|semaine))\b)/],
    ['availability', /\b(availab|disponib|start.?date|date de debut)/],
    ['title', /\b(job.?title|current.?title|position|poste|titre|headline)\b/],
    ['firstName', /\b(first.?name|given.?name|prenom|fname)\b/],
    ['lastName', /\b(last.?name|family.?name|surname|nom de famille|lname)\b|^nom\b|\bnom$/],
    ['fullName', /\b(full.?name|your name|nom complet|name)\b/]
  ];
  const TEXTAREA_RULES = [
    ['skills', /\b(skills?|competences?|stack|technologies|tech.?stack)\b/],
    ['bio', /\b(bio|about|summary|resume|presentation|profil|cover.?letter|lettre|motivation|message|experience|description)\b/]
  ];
  const NON_PERSONAL_BIO = /\b(company|entreprise|societe|job|offer|offre|mission|project|projet|role|poste|client|employer|employeur|agency|agence|error|bug|issue|problem|probleme|incident|ticket)\b/;
  const AUTOCOMPLETE = {
    'given-name': 'firstName',
    'family-name': 'lastName',
    name: 'fullName',
    email: 'email',
    tel: 'phone',
    'street-address': 'address',
    'address-line1': 'address',
    'address-level2': 'city',
    url: 'website',
    'organization-title': 'title',
    organization: 'company'
  };
  const SKIP_AUTOCOMPLETE = new Set([
    'username', 'current-password', 'new-password', 'one-time-code',
    'billing', 'shipping', 'fax', 'pager',
    'honorific-prefix', 'honorific-suffix', 'additional-name', 'nickname', 'sex', 'language', 'impp', 'photo',
    'postal-code', 'address-level1', 'address-level3', 'address-level4', 'address-line2', 'address-line3',
    'country', 'country-name', 'tel-country-code', 'tel-area-code', 'tel-extension',
    'tel-national', 'tel-local', 'tel-local-prefix', 'tel-local-suffix',
    'bday', 'bday-day', 'bday-month', 'bday-year'
  ]);
  const NON_PERSON_NAME = /\b(company|entreprise|societe|organi[sz]ation|client|employer|employeur|agency|agence|account|bank|banque|card|carte|file|fichier|project|projet|mission|offer|offre|job|team|equipe|product|produit|contract|contrat|school|ecole|user|login|identifiant|domain|domaine|country|pays|street|rue|voie|region|departe?ment|state|brand|business|commercial|legal|trade|reference|referee|manager|recruiter|recruteur|emergency|urgence|responsable|referent|middle|maiden|jeune fille|naissance)\b/;
  const NON_PERSONAL_LOCATION = /\b(company|entreprise|societe|organi[sz]ation|client|employer|employeur|agency|agence|office|bureau|work|travail|mission|project|projet|site|campus|branch|filiale|billing|facturation|shipping|livraison|delivery|headquarters|siege|ip|mac|wallet|web|url|server|serveur|host|hote|btc|eth|crypto|dns|network|reseau)\b/;
  const NON_PERSONAL_TITLE = /\b(mission|project|projet|offer|offre|document|doc|file|fichier|article|post|page|book|livre|course|formation|civilit[ey]|salutation|honorific|prefix|courtesy|courtoisie|m\.?\/?mme|mr\.?\/?ms|company|entreprise|client|ticket|issue|subject|objet|telephonique|telephone|budgetaire|comptable|event|evenement|meeting|reunion|video|note|task|tache|report|rapport|invoice|facture|review|avis|comment|commentaire|ad|annonce|card|carte|section|sort|tri|order|ordre|gps|map|seat|display|affichage|scroll|cursor)\b/;
  const THIRD_PARTY_CONTACT = /\b(manager|recruiter|recruteur|reference|referee|emergency|urgence|responsable|referent|employer|employeur)\b/;
  const NON_PERSONAL_CONTACT = /\b(billing|facturation|client|cliente|company|entreprise|societe|accounting|comptabilite|support|hr|rh|invoices?|factures?)\b/;
  const NON_PERSONAL_SOCIAL = /\b(company|entreprise|societe|organi[sz]ation|client|employer|employeur|agency|agence|recruiter|recruteur|manager|reference|referee)\b/;
  const NON_PERSONAL_PHONE = /\b(fax|telecopie|siret|siren|tva|vat|iban|bic|postal|zip|code.?postal|cp|naf|ape|tjm|rate|budget|salary|salaire|amount|montant)\b/;
  const NON_PERSONAL_COMPANY = /\b(client|cliente|target|cible|agency|agence|recruiter|recruteur|previous|former|past|precedente?|ancienne?|employer|employeur|partner|partenaire|customer|prospect|vendor|supplier|fournisseur|intermediaire|esn|ssii)\b/;
  const NON_PERSONAL_RATE = /\b(client|cliente|agency|agence|esn|ssii|employer|employeur|error|erreur|failure|echec|pass|reussite|response|reponse|completion|retention|churn|win|approval|approbation|acceptance|acceptation|rejection|rejet|cancellation|annulation|burn|engagement|turnover|utilization|utilisation|occupancy|occupation|delivery|livraison|defect|defaut|heart|cardiaque|frame|sample|bit|refresh|inflation|unemployment|chomage|star|etoile|score|rating|note)\b/;
  const NON_PERSONAL_AVAILABILITY = /\b(project|projet|mission|offer|offre|job|contract|contrat|education|formation|school|ecole|study|etude|experience|employment|emploi|course|degree|diplom[ae]|internship|stage|billing|facturation|invoice|facture|warranty|garantie|campaign|campagne|budget|spots?|seats?|slots?|places?|balance|solde|credit|stock|amount|montant|funds?|fonds|hours?|heures?|days?|jours?|status|statut|notes?|comments?|commentaires?)\b/;
  const NON_PERSONAL_SKILLS = /\b(required|requis(?:es?)?|wanted|recherchee?s?|expected|attendue?s?|desired|souhaitee?s?|mandatory|obligatoire|job|offer|offre|mission|position|poste|role)\b/;
  const NON_PERSONAL_URL = /\b(twitter|x|facebook|instagram|tiktok|youtube|company|entreprise|employer|employeur|client|agency|agence|school|ecole|recruiter|recruteur|job|offer|offre|photo|avatar|image|logo|video|calendar|calendly|booking|meeting|cv|resume|curriculum|gitlab|dribbble|behance|stackoverflow|mastodon|bluesky|threads|webhook|callback|api)\b/;
  const NON_CV_FILE = /\b(cover.?letter|lettre|motivation|portfolio|rib|iban|kbis|identity|identite|passport|passeport|id.?card|cni|photo|avatar|logo|invoice|facture|receipt|justificatif|attestation|urssaf|rc.?pro|insurance|assurance|contract|contrat|nda|diplom[ae]|certificat[e]?|transcript|releve|picture|image|screenshot|capture|banner|banniere|payslip|paie|bulletin|sirene|statuts|signature|tampon|stamp|letterhead|cgv|terms|reference|recommendation|recommandation|visa|permit|permis|sejour)\b/;
  const isDisabled = field => Boolean(field.disabled || (typeof field.matches === 'function' && field.matches(':disabled')));
  const splitCamel = value => value ? value.replace(/([A-Z]+)([A-Z][a-z])/g, '$1 $2').replace(/([a-z\d])([A-Z])/g, '$1 $2') : '';
  const describe = field => {
    const labels = [...(field.labels ?? [])].map(label => label.textContent).join(' ');
    const root = typeof field.getRootNode === 'function' ? field.getRootNode() : null;
    const labelledBy = (field.getAttribute('aria-labelledby') || '').trim().split(/\s+/).filter(Boolean)
      .map(id => {
        const inRoot = root && typeof root.getElementById === 'function' ? root.getElementById(id) : null;
        const inDoc = !inRoot && typeof document !== 'undefined' && typeof document.getElementById === 'function'
          ? document.getElementById(id)
          : null;
        return (inRoot ?? inDoc)?.textContent || '';
      })
      .join(' ');
    return [splitCamel(field.name), splitCamel(field.id), field.placeholder, field.getAttribute('aria-label'), labelledBy, labels]
      .filter(Boolean).join(' ')
      .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
      .toLowerCase().replace(/[_\-[\]]+/g, ' ');
  };
  const formatAvailability = (isoDate, isDateInput) => {
    if (isDateInput || !/^\d{4}-\d{2}-\d{2}$/.test(isoDate)) {
      return isoDate;
    }
    const pageLang = (typeof document !== 'undefined' && document.documentElement?.lang) || values?.language || '';
    if (String(pageLang).toLowerCase().startsWith('fr')) {
      const [y, m, d] = isoDate.split('-');
      return `${d}/${m}/${y}`;
    }
    return isoDate;
  };
  const collectElements = (root, selector) => {
    const out = [...(root?.querySelectorAll?.(selector) ?? [])];
    for (const host of root?.querySelectorAll?.('*') ?? []) {
      if (host?.shadowRoot) {
        out.push(...collectElements(host.shadowRoot, selector));
      }
    }
    return out;
  };
  let filled = 0;
  // The CV goes to the first empty file field asking for a CV or accepting matching PDF/DOCX/ODT dropzone uploads.
  if (cv?.base64) {
    const isOdt = /opendocument/i.test(String(cv.type || '')) || /\.odt$/i.test(String(cv.name || ''));
    const isDocx = !isOdt && (/wordprocessingml/i.test(String(cv.type || '')) || /\.docx$/i.test(String(cv.name || '')));
    const isDoc = !isOdt && !isDocx && (/msword/i.test(String(cv.type || '')) || /\.doc$/i.test(String(cv.name || '')));
    const acceptsCv = (accept, allowWildcard = false) => {
      if (!accept) {
        return false;
      }
      if (allowWildcard && /(?:^|,\s*)(?:\*\/\*|application\/\*)(?:$|,|\s)/i.test(accept)) {
        return true;
      }
      if (isOdt) {
        return /\.odt\b|application\/vnd\.oasis\.opendocument\.text/i.test(accept);
      }
      if (isDocx) {
        return /\.docx\b|application\/vnd\.openxmlformats-officedocument\.wordprocessingml\.document/i.test(accept);
      }
      if (isDoc) {
        return /\.doc\b|application\/msword\b/i.test(accept);
      }
      return /\.pdf\b|application\/pdf/i.test(accept);
    };
    const fileInputs = collectElements(document, 'input[type=file]').filter(field => !isDisabled(field) && !field.files?.length);
    const cvField = fileInputs.find(field => {
      const accept = field.getAttribute('accept') || '';
      const text = describe(field);
      return /\b(cv|resume|curriculum)\b/.test(text) && !NON_CV_FILE.test(text) && (!accept || acceptsCv(accept, true));
    }) ?? fileInputs.find(field => !NON_CV_FILE.test(describe(field)) && acceptsCv(field.getAttribute('accept') || '', false));
    if (cvField) {
      try {
        const bytes = Uint8Array.from(atob(cv.base64), character => character.charCodeAt(0));
        const transfer = new DataTransfer();
        transfer.items.add(new File([bytes], cv.name, { type: cv.type }));
        cvField.files = transfer.files;
        cvField.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
        cvField.dispatchEvent(new Event('change', { bubbles: true, composed: true }));
        filled++;
      } catch {
        // Malformed CV payload or restricted DataTransfer must not block filling the rest of the form.
      }
    }
  }
  const elements = [
    ...collectElements(document, 'input'),
    ...collectElements(document, 'textarea')
  ];
  const seen = new Set();
  for (const field of elements) {
    if (seen.has(field)) {
      continue;
    }
    seen.add(field);
    const isTextarea = field.tagName === 'TEXTAREA';
    const type = isTextarea ? 'textarea' : (field.getAttribute('type') || 'text').toLowerCase();
    const isHidden = (() => {
      const style = typeof getComputedStyle === 'function' ? getComputedStyle(field) : null;
      if (style && (style.display === 'none' || style.visibility === 'hidden' || style.visibility === 'collapse')) {
        return true;
      }
      if (typeof field.checkVisibility === 'function' && !field.checkVisibility({ checkOpacity: false, checkVisibilityCSS: true })) {
        return true;
      }
      if (field.offsetParent === null) {
        return !style || style.position !== 'fixed';
      }
      return false;
    })();
    if (isDisabled(field) || field.readOnly || field.value ||
        (!isTextarea && ['password', 'file', 'hidden', 'checkbox', 'radio', 'submit', 'button', 'search', 'reset', 'image', 'range', 'color', 'month', 'week', 'time', 'datetime-local'].includes(type)) ||
        isHidden) {
      continue;
    }
    const text = describe(field);
    const autoTokens = (field.getAttribute('autocomplete') || '').trim().toLowerCase().split(/\s+/).filter(Boolean);
    if (autoTokens.some(token => SKIP_AUTOCOMPLETE.has(token) || token.startsWith('cc-'))) {
      continue;
    }
    let kind;
    if (isTextarea) {
      kind = TEXTAREA_RULES.find(([, pattern]) => pattern.test(text))?.[0];
      if (kind === 'bio' && NON_PERSONAL_BIO.test(text) && !/\b(cover.?letter|lettre|motivation)\b/.test(text)) {
        kind = undefined;
      }
      if (kind === 'skills' && NON_PERSONAL_SKILLS.test(text)) {
        kind = undefined;
      }
    } else {
      const autoAttr = [...autoTokens].reverse().find(token => token !== 'webauthn' && Object.hasOwn(AUTOCOMPLETE, token)) || '';
      const auto = AUTOCOMPLETE[autoAttr];
      const ruleKind = RULES.find(([, pattern]) => pattern.test(text))?.[0];
      if (auto === 'website' && (ruleKind === 'linkedin' || ruleKind === 'github')) {
        kind = ruleKind;
      } else {
        kind = auto ?? (type === 'email' ? 'email'
          : ruleKind ?? (type === 'tel' && !NON_PERSONAL_PHONE.test(text) ? 'phone'
            : type === 'url' && !NON_PERSONAL_URL.test(text) ? 'website' : undefined));
      }
      if (kind === 'address' && /\b(e-?mail|courriel|mail)\b/.test(text)) {
        kind = 'email';
      }
      if ((kind === 'fullName' || kind === 'lastName' || kind === 'firstName') && !auto && NON_PERSON_NAME.test(text)) {
        kind = undefined;
      }
      if (kind === 'company' && !auto && (NON_PERSONAL_COMPANY.test(text) || THIRD_PARTY_CONTACT.test(text))) {
        kind = undefined;
      }
      if ((kind === 'address' || kind === 'city') && !auto && (NON_PERSONAL_LOCATION.test(text) || THIRD_PARTY_CONTACT.test(text))) {
        kind = undefined;
      }
      if (kind === 'rate' && !auto && (NON_PERSONAL_RATE.test(text) || THIRD_PARTY_CONTACT.test(text))) {
        kind = undefined;
      }
      if (kind === 'title' && !auto && (NON_PERSONAL_TITLE.test(text) || THIRD_PARTY_CONTACT.test(text))) {
        kind = undefined;
      }
      if (kind === 'availability' && !auto && NON_PERSONAL_AVAILABILITY.test(text)) {
        kind = undefined;
      }
      if (kind === 'skills' && !auto && NON_PERSONAL_SKILLS.test(text)) {
        kind = undefined;
      }
      if ((kind === 'email' || kind === 'phone') && (!auto || auto === 'address') &&
          (THIRD_PARTY_CONTACT.test(text) || NON_PERSONAL_CONTACT.test(text) || (kind === 'phone' && NON_PERSONAL_PHONE.test(text)))) {
        kind = undefined;
      }
      if ((kind === 'linkedin' || kind === 'github') && (!auto || auto === 'website') && NON_PERSONAL_SOCIAL.test(text)) {
        kind = undefined;
      }
      if (kind === 'website' && (!auto || auto === 'website') && NON_PERSONAL_URL.test(text)) {
        kind = undefined;
      }
    }
    let value = kind ? values[kind] : undefined;
    if (value === undefined) {
      continue;
    }
    if (type === 'date' && kind !== 'availability') {
      continue;
    }
    if (type === 'url' && kind !== 'website' && kind !== 'linkedin' && kind !== 'github') {
      continue;
    }
    if (kind === 'availability') {
      value = formatAvailability(String(value), type === 'date');
    }
    if (type === 'number') {
      if (!/^\d+([.,]\d+)?$/.test(String(value))) {
        continue;
      }
      value = String(value).replace(',', '.');
    }
    value = String(value);
    const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(field), 'value')?.set;
    if (setter) {
      setter.call(field, value);
    } else {
      field.value = value;
    }
    field.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
    field.dispatchEvent(new Event('change', { bubbles: true, composed: true }));
    filled++;
  }
  return filled;
}
