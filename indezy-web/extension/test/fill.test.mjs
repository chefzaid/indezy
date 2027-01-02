import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { fillFields, valuesOf } from '../fill.js';

test('takes the profile values a form asks for, empty ones left out', () => {
  assert.deepEqual(valuesOf({ firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test', phone: ' ', city: 'Lyon', targetDailyRate: 650,
    linkedin: 'https://www.linkedin.com/in/lea', position: 'Lead Java', availabilityDate: '2027-01-04', github: null }), {
    firstName: 'Léa', lastName: 'Martin', fullName: 'Léa Martin', email: 'lea@example.test', city: 'Lyon', linkedin: 'https://www.linkedin.com/in/lea',
    title: 'Lead Java', rate: '650', availability: '2027-01-04'
  });
  assert.deepEqual(valuesOf(null), {});
});

test('does not fill company or organization fields with the freelancer full name', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const company = makeField({ name: 'company_name', label: 'Company name' });
  const entreprise = makeField({ name: 'nom_entreprise', placeholder: 'Nom de votre société' });
  const societeOnly = makeField({ label: 'Nom de la société' });
  const ecoleOnly = makeField({ label: "Nom de l'école" });
  const org = makeField({ name: 'org', autocomplete: 'organization' });
  const textarea = { ...makeField({ name: 'full_name', label: 'Your name' }), tagName: 'TEXTAREA' };
  const fullName = makeField({ name: 'full_name', label: 'Your name' });
  const email = makeField({ name: 'email', type: 'email' });
  const city = makeField({ label: 'Localité' });
  const phone = makeField({ label: 'Téléphone' });
  globalThis.document = {
    querySelectorAll: selector => selector === 'input' ? [company, entreprise, societeOnly, ecoleOnly, org, textarea, fullName, email, city, phone] : []
  };
  try {
    const filled = fillFields(valuesOf({ firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test', city: 'Lyon', phone: '0601020304' }), null);
    assert.equal(filled, 4);
    assert.equal(company.value, '');
    assert.equal(entreprise.value, '');
    assert.equal(societeOnly.value, '');
    assert.equal(ecoleOnly.value, '');
    assert.equal(org.value, '');
    assert.equal(textarea.value, '');
    assert.equal(fullName.value, 'Léa Martin');
    assert.equal(email.value, 'lea@example.test');
    assert.equal(city.value, 'Lyon');
    assert.equal(phone.value, '0601020304');
  } finally {
    delete globalThis.document;
  }
});

test('fills bio/skills textareas, company, address, locale availability, and PDF/DOCX dropzone file input', () => {
  const makeField = (tagName, attrs = {}) => ({
    tagName,
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const bioArea = makeField('TEXTAREA', { name: 'cover_letter', label: 'Présentation' });
  const skillsArea = makeField('TEXTAREA', { name: 'tech_stack', label: 'Compétences' });
  const company = makeField('INPUT', { name: 'company', label: 'Société' });
  const address = makeField('INPUT', { name: 'address', label: 'Adresse' });
  const availabilityText = makeField('INPUT', { name: 'availability', label: 'Disponibilité' });
  const dropzone = makeField('INPUT', { type: 'file', accept: '.pdf,.docx' });
  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    documentElement: { lang: 'fr-FR' },
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [dropzone];
      if (selector === 'input') return [company, address, availabilityText];
      if (selector === 'textarea') return [bioArea, skillsArea];
      return [];
    }
  };
  try {
    const values = valuesOf({
      company: 'Swirl SASU',
      address: '10 rue de la Paix',
      bio: 'Senior full-stack freelance.',
      skills: ['Java', 'Angular'],
      availabilityDate: '2027-02-15',
      language: 'fr'
    });
    const filled = fillFields(values, { name: 'cv.pdf', type: 'application/pdf', base64: btoa('PDF') });
    assert.equal(filled, 6);
    assert.equal(bioArea.value, 'Senior full-stack freelance.');
    assert.equal(skillsArea.value, 'Java, Angular');
    assert.equal(company.value, 'Swirl SASU');
    assert.equal(address.value, '10 rue de la Paix');
    assert.equal(availabilityText.value, '15/02/2027');
    assert.equal(dropzone.files.length, 1);
    assert.equal(dropzone.files[0].name, 'cv.pdf');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});

test('parses multi-token autocomplete attributes and falls back to website on generic url inputs', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const firstName = makeField({ name: 'f1', autocomplete: 'section-contact given-name' });
  const email = makeField({ name: 'f2', autocomplete: 'section-contact work email' });
  const genericUrl = makeField({ name: 'homepage', type: 'url' });
  const linkedinUrl = makeField({ name: 'linkedin_profile', type: 'url', autocomplete: 'url' });
  const githubUrl = makeField({ id: 'gitHubUrl', type: 'url', autocomplete: 'url' });
  globalThis.document = {
    querySelectorAll: selector => selector === 'input' ? [firstName, email, genericUrl, linkedinUrl, githubUrl] : []
  };
  try {
    const filled = fillFields(valuesOf({
      firstName: 'Léa',
      email: 'lea@example.test',
      website: 'https://lea.dev',
      linkedin: 'https://linkedin.com/in/lea',
      github: 'https://github.com/lea'
    }), null);
    assert.equal(filled, 5);
    assert.equal(firstName.value, 'Léa');
    assert.equal(email.value, 'lea@example.test');
    assert.equal(genericUrl.value, 'https://lea.dev');
    assert.equal(linkedinUrl.value, 'https://linkedin.com/in/lea');
    assert.equal(githubUrl.value, 'https://github.com/lea');
  } finally {
    delete globalThis.document;
  }
});

test('fills company_name/nom_entreprise with company, splits camelCase names, and normalizes decimal commas on number inputs', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const companyName = makeField({ name: 'company_name', label: 'Company name' });
  const nomEntreprise = makeField({ name: 'nom_entreprise', label: 'Nom de votre société' });
  const phoneCamel = makeField({ name: 'phoneNumber' });
  const emailCamel = makeField({ id: 'emailAddress' });
  const portfolioCamel = makeField({ name: 'portfolioUrl' });
  const rateNumber = makeField({ name: 'dailyRate', type: 'number' });
  const linkedinLabel = makeField({ id: 'li', name: 'li', label: 'LinkedIn profile' });
  const githubCamel = makeField({ name: 'gitHubProfile', label: 'GitHub' });
  globalThis.document = {
    querySelectorAll: selector => selector === 'input'
      ? [companyName, nomEntreprise, phoneCamel, emailCamel, portfolioCamel, rateNumber, linkedinLabel, githubCamel]
      : []
  };
  try {
    const filled = fillFields({
      ...valuesOf({
        firstName: 'Léa',
        lastName: 'Martin',
        company: 'Swirl SASU',
        phone: '0601020304',
        email: 'lea@example.test',
        website: 'https://lea.dev',
        linkedin: 'https://www.linkedin.com/in/lea',
        github: 'https://github.com/lea'
      }),
      rate: '650,5'
    }, null);
    assert.equal(filled, 8);
    assert.equal(companyName.value, 'Swirl SASU');
    assert.equal(nomEntreprise.value, 'Swirl SASU');
    assert.equal(phoneCamel.value, '0601020304');
    assert.equal(emailCamel.value, 'lea@example.test');
    assert.equal(portfolioCamel.value, 'https://lea.dev');
    assert.equal(rateNumber.value, '650.5');
    assert.equal(linkedinLabel.value, 'https://www.linkedin.com/in/lea');
    assert.equal(githubCamel.value, 'https://github.com/lea');
  } finally {
    delete globalThis.document;
  }
});

test('matches MIME-only DOCX dropzones, guards date/number/hidden/readOnly inputs, and disambiguates email address labels', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: attrs.value ?? '',
    disabled: Boolean(attrs.disabled),
    readOnly: Boolean(attrs.readOnly),
    offsetParent: attrs.hidden ? null : {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const docxDropzone = makeField({ type: 'file', accept: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' });
  const availDate = makeField({ name: 'availability', type: 'date' });
  const birthDate = makeField({ name: 'first_name', type: 'date' });
  const invalidNum = makeField({ name: 'dailyRate', type: 'number' });
  const readOnlyEmail = makeField({ name: 'email', readOnly: true });
  const prefilledEmail = makeField({ name: 'email', value: 'keep@me.test' });
  const password = makeField({ name: 'email', type: 'password' });
  const hiddenHidden = makeField({ name: 'city', hidden: true });
  const fixedCity = makeField({ name: 'city', hidden: true, fixed: true });
  const emailAddress = makeField({ label: 'Adresse e-mail' });
  const streetAddress = makeField({ autocomplete: 'street-address', label: 'Adresse postale' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  const OriginalGetComputedStyle = globalThis.getComputedStyle;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.getComputedStyle = el => ({ position: el === fixedCity ? 'fixed' : 'static' });
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [docxDropzone];
      if (selector === 'input') {
        return [availDate, birthDate, invalidNum, readOnlyEmail, prefilledEmail, password, hiddenHidden, fixedCity, emailAddress, streetAddress];
      }
      return [];
    }
  };
  try {
    const filled = fillFields({
      ...valuesOf({
        firstName: 'Léa',
        email: 'lea@example.test',
        city: 'Lyon',
        address: '10 rue de la Paix',
        availabilityDate: '2027-03-01'
      }),
      rate: 'negotiable'
    }, { name: 'cv.docx', type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', base64: btoa('DOCX') });
    assert.equal(filled, 5);
    assert.equal(docxDropzone.files.length, 1);
    assert.equal(docxDropzone.files[0].name, 'cv.docx');
    assert.equal(availDate.value, '2027-03-01');
    assert.equal(birthDate.value, '');
    assert.equal(invalidNum.value, '');
    assert.equal(readOnlyEmail.value, '');
    assert.equal(prefilledEmail.value, 'keep@me.test');
    assert.equal(password.value, '');
    assert.equal(hiddenHidden.value, '');
    assert.equal(fixedCity.value, 'Lyon');
    assert.equal(emailAddress.value, 'lea@example.test');
    assert.equal(streetAddress.value, '10 rue de la Paix');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
    globalThis.getComputedStyle = OriginalGetComputedStyle;
  }
});

test('skips hidden fixed inputs, respects PDF vs DOCX accept, and tolerates malformed CV base64', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: attrs.hidden ? null : {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const pdfOnlyDropzone = makeField({ type: 'file', accept: '.pdf' });
  const hiddenFixedDisplay = makeField({ name: 'city', hidden: true });
  const hiddenFixedVis = makeField({ name: 'phone', hidden: true });
  const visibleEmail = makeField({ name: 'email', type: 'email' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  const OriginalGetComputedStyle = globalThis.getComputedStyle;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.getComputedStyle = el => {
    if (el === hiddenFixedDisplay) return { position: 'fixed', display: 'none', visibility: 'visible' };
    if (el === hiddenFixedVis) return { position: 'fixed', display: 'block', visibility: 'hidden' };
    return { position: 'static', display: 'block', visibility: 'visible' };
  };
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [pdfOnlyDropzone];
      if (selector === 'input') return [hiddenFixedDisplay, hiddenFixedVis, visibleEmail];
      return [];
    }
  };
  try {
    // DOCX CV should NOT be pushed into PDF-only dropzone; hidden fixed fields stay untouched; email still fills
    const filled = fillFields(
      valuesOf({ city: 'Paris', phone: '0600000000', email: 'a@b.test' }),
      { name: 'cv.docx', type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', base64: btoa('DOCX') }
    );
    assert.equal(filled, 1);
    assert.equal(pdfOnlyDropzone.files.length, 0);
    assert.equal(hiddenFixedDisplay.value, '');
    assert.equal(hiddenFixedVis.value, '');
    assert.equal(visibleEmail.value, 'a@b.test');

    // Malformed base64 on matching PDF dropzone does not abort text filling
    visibleEmail.value = '';
    const filledAfterBadCv = fillFields(
      valuesOf({ email: 'ok@b.test' }),
      { name: 'cv.pdf', type: 'application/pdf', base64: '!!!not-valid-base64!!!' }
    );
    assert.equal(filledAfterBadCv, 1);
    assert.equal(visibleEmail.value, 'ok@b.test');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
    globalThis.getComputedStyle = OriginalGetComputedStyle;
  }
});

test('guards name-matched CV accept, skips auth autocomplete & non-person names, and resolves aria-labelledby', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const cvPhoto = makeField({ type: 'file', name: 'cv_photo', accept: 'image/*' });
  const cvPdf = makeField({ type: 'file', name: 'cv', accept: '.pdf' });
  const cvDocx = makeField({ type: 'file', name: 'resume_file', accept: '.docx' });
  const userName = makeField({ name: 'user_name', autocomplete: 'username' });
  const otpPhone = makeField({ name: 'phone_code', autocomplete: 'one-time-code' });
  const domainName = makeField({ name: 'domain_name' });
  const labelledCity = makeField({ id: 'loc', 'aria-labelledby': 'lbl-city' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    getElementById: id => id === 'lbl-city' ? { textContent: 'City / Ville' } : null,
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [cvPhoto, cvPdf, cvDocx];
      if (selector === 'input') return [userName, otpPhone, domainName, labelledCity];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({ fullName: 'Léa Martin', phone: '0601020304', city: 'Lyon' }),
      { name: 'cv.docx', type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', base64: btoa('DOCX') }
    );
    assert.equal(filled, 2);
    assert.equal(cvPhoto.files.length, 0);
    assert.equal(cvPdf.files.length, 0);
    assert.equal(cvDocx.files.length, 1);
    assert.equal(userName.value, '');
    assert.equal(otpPhone.value, '');
    assert.equal(domainName.value, '');
    assert.equal(labelledCity.value, 'Lyon');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});

test('prioritizes city/title/skill rules over generic name, skips webauthn/cc-* autocomplete, and handles generic DOCX MIME & wildcard CV accept', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const cityName = makeField({ name: 'city_name', placeholder: 'Nom de la ville' });
  const jobTitleName = makeField({ name: 'job_title_name', placeholder: 'Nom du poste' });
  const skillName = makeField({ name: 'skill_name' });
  const passkeyLogin = makeField({ name: 'email', autocomplete: 'username webauthn' });
  const ccGivenName = makeField({ name: 'first_name', autocomplete: 'cc-given-name', placeholder: 'First name' });
  const namedWildcardCv = makeField({ type: 'file', name: 'cv', accept: '*/*' });
  const unnamedWildcard = makeField({ type: 'file', name: 'attachment', accept: '*/*' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [unnamedWildcard, namedWildcardCv];
      if (selector === 'input') return [cityName, jobTitleName, skillName, passkeyLogin, ccGivenName];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({ firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test', city: 'Lyon', position: 'Staff Java', skills: ['Java', 'Angular'] }),
      { name: 'cv.docx', type: 'application/octet-stream', base64: btoa('DOCX') }
    );
    assert.equal(filled, 4);
    assert.equal(cityName.value, 'Lyon');
    assert.equal(jobTitleName.value, 'Staff Java');
    assert.equal(skillName.value, 'Java, Angular');
    assert.equal(passkeyLogin.value, '');
    assert.equal(ccGivenName.value, '');
    assert.equal(unnamedWildcard.files.length, 0);
    assert.equal(namedWildcardCv.files.length, 1);
    assert.equal(namedWildcardCv.files[0].name, 'cv.docx');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});

test('skips visibility:hidden inputs, sub-field autocomplete tokens, cover-letter file inputs, and tax/vat/hourly rates', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const invisVisibleParent = makeField({ name: 'email', id: 'invisible_email' });
  const postalCode = makeField({ name: 'address_postal_code', autocomplete: 'postal-code' });
  const countryName = makeField({ id: 'countryName', autocomplete: 'country-name' });
  const plainCountryName = makeField({ id: 'countryName' });
  const telPrefix = makeField({ type: 'tel', autocomplete: 'tel-country-code' });
  const addressLine2 = makeField({ label: 'Complément d\'adresse', autocomplete: 'address-line2' });
  const taxRate = makeField({ name: 'tax_rate' });
  const vatRate = makeField({ name: 'vat_rate' });
  const hourlyRate = makeField({ name: 'hourly_rate' });
  const dailyRate = makeField({ name: 'daily_rate' });
  const plainRate = makeField({ name: 'rate' });
  const coverLetterFile = makeField({ type: 'file', name: 'cover_letter', accept: '.pdf' });
  const ribFile = makeField({ type: 'file', name: 'rib_document', accept: '.pdf' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  const OriginalGetComputedStyle = globalThis.getComputedStyle;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.getComputedStyle = el => ({
    position: 'relative',
    display: 'block',
    visibility: el === invisVisibleParent ? 'hidden' : 'visible'
  });
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [coverLetterFile, ribFile];
      if (selector === 'input') {
        return [invisVisibleParent, postalCode, countryName, plainCountryName, telPrefix, addressLine2, taxRate, vatRate, hourlyRate, dailyRate, plainRate];
      }
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({
        firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test',
        phone: '+33600000000', address: '10 rue de la Paix', targetDailyRate: 700
      }),
      { name: 'cv.pdf', type: 'application/pdf', base64: btoa('%PDF') }
    );
    assert.equal(filled, 2);
    assert.equal(invisVisibleParent.value, '');
    assert.equal(postalCode.value, '');
    assert.equal(countryName.value, '');
    assert.equal(plainCountryName.value, '');
    assert.equal(telPrefix.value, '');
    assert.equal(addressLine2.value, '');
    assert.equal(taxRate.value, '');
    assert.equal(vatRate.value, '');
    assert.equal(hourlyRate.value, '');
    assert.equal(dailyRate.value, '700');
    assert.equal(plainRate.value, '700');
    assert.equal(coverLetterFile.files.length, 0);
    assert.equal(ribFile.files.length, 0);
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
    globalThis.getComputedStyle = OriginalGetComputedStyle;
  }
});

test('skips temporal inputs, extended autocomplete sub-fields, non-TJM rates, and French compliance file inputs', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const monthInput = makeField({ type: 'month', name: 'start_date' });
  const weekInput = makeField({ type: 'week', name: 'availability' });
  const timeInput = makeField({ type: 'time', name: 'availability' });
  const dtInput = makeField({ type: 'datetime-local', name: 'availability' });
  const honorific = makeField({ name: 'title', autocomplete: 'honorific-prefix' });
  const middleName = makeField({ name: 'middle_name', autocomplete: 'additional-name' });
  const nick = makeField({ name: 'nick_name', autocomplete: 'nickname' });
  const addrLine1 = makeField({ name: 'line1', autocomplete: 'address-line1' });
  const rateCurrency = makeField({ name: 'rate_currency' });
  const rateUnit = makeField({ name: 'rate_unit' });
  const annualRate = makeField({ name: 'annual_rate' });
  const monthlyRate = makeField({ name: 'monthly_rate' });
  const salaryRate = makeField({ name: 'salary_rate' });
  const urssafFile = makeField({ type: 'file', name: 'attestation_urssaf', accept: '.pdf' });
  const rcProFile = makeField({ type: 'file', name: 'rc_pro_insurance', accept: '.pdf' });
  const diplomaFile = makeField({ type: 'file', name: 'diplome_master', accept: '.pdf' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  const OriginalGetComputedStyle = globalThis.getComputedStyle;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.getComputedStyle = () => ({ position: 'relative', display: 'block', visibility: 'visible' });
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [urssafFile, rcProFile, diplomaFile];
      if (selector === 'input') {
        return [
          monthInput, weekInput, timeInput, dtInput, honorific, middleName, nick,
          addrLine1, rateCurrency, rateUnit, annualRate, monthlyRate, salaryRate
        ];
      }
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({
        firstName: 'Léa', lastName: 'Martin', headline: 'Lead Java',
        address: '10 rue de la Paix', targetDailyRate: 700, availabilityDate: '2027-03-01'
      }),
      { name: 'cv.pdf', type: 'application/pdf', base64: btoa('%PDF') }
    );
    assert.equal(filled, 1);
    assert.equal(addrLine1.value, '10 rue de la Paix');
    assert.equal(monthInput.value, '');
    assert.equal(weekInput.value, '');
    assert.equal(timeInput.value, '');
    assert.equal(dtInput.value, '');
    assert.equal(honorific.value, '');
    assert.equal(middleName.value, '');
    assert.equal(nick.value, '');
    assert.equal(rateCurrency.value, '');
    assert.equal(rateUnit.value, '');
    assert.equal(annualRate.value, '');
    assert.equal(monthlyRate.value, '');
    assert.equal(salaryRate.value, '');
    assert.equal(urssafFile.files.length, 0);
    assert.equal(rcProFile.files.length, 0);
    assert.equal(diplomaFile.files.length, 0);
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
    globalThis.getComputedStyle = OriginalGetComputedStyle;
  }
});

test('guards primary CV matcher against NON_CV_FILE, narrows url/person-name heuristics, and traverses open shadow roots', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const cvCoverLetterFile = makeField({ type: 'file', name: 'cv_cover_letter', accept: '.pdf' });
  const cvPhotoFile = makeField({ type: 'file', name: 'cv_photo' });
  const realShadowCv = makeField({ type: 'file', name: 'resume_upload', accept: '.pdf' });
  const twitterUrl = makeField({ name: 'twitter_url', type: 'url' });
  const companyUrl = makeField({ name: 'company_url', type: 'url' });
  const personalUrl = makeField({ name: 'personal_url', type: 'url' });
  const streetName = makeField({ name: 'street_name' });
  const managerName = makeField({ name: 'manager_name' });
  const referenceName = makeField({ name: 'reference_name' });
  const shadowEmail = makeField({ name: 'email', type: 'email' });

  const shadowRoot = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [realShadowCv];
      if (selector === 'input') return [shadowEmail];
      return [];
    }
  };
  const shadowHost = { shadowRoot };

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  const OriginalGetComputedStyle = globalThis.getComputedStyle;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.getComputedStyle = () => ({ position: 'relative', display: 'block', visibility: 'visible' });
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [cvCoverLetterFile, cvPhotoFile];
      if (selector === 'input') return [twitterUrl, companyUrl, personalUrl, streetName, managerName, referenceName];
      if (selector === '*') return [shadowHost];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({
        firstName: 'Léa', lastName: 'Martin', email: 'lea@shadow.test', website: 'https://lea.dev'
      }),
      { name: 'cv.pdf', type: 'application/pdf', base64: btoa('%PDF') }
    );
    assert.equal(filled, 3);
    assert.equal(cvCoverLetterFile.files.length, 0);
    assert.equal(cvPhotoFile.files.length, 0);
    assert.equal(realShadowCv.files.length, 1);
    assert.equal(realShadowCv.files[0].name, 'cv.pdf');
    assert.equal(shadowEmail.value, 'lea@shadow.test');
    assert.equal(personalUrl.value, 'https://lea.dev');
    assert.equal(twitterUrl.value, '');
    assert.equal(companyUrl.value, '');
    assert.equal(streetName.value, '');
    assert.equal(managerName.value, '');
    assert.equal(referenceName.value, '');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
    globalThis.getComputedStyle = OriginalGetComputedStyle;
  }
});

test('matches ODT kept CVs, resolves Shadow DOM aria-labelledby, and skips visibility:collapse or checkVisibility()=false', () => {
  const makeField = (attrs = {}, extra = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true,
    ...extra
  });
  const pdfOnly = makeField({ type: 'file', name: 'cv_pdf', accept: '.pdf' });
  const odtAccept = makeField({ type: 'file', name: 'cv_odt', accept: '.odt' });
  const collapsedField = makeField({ name: 'phone', type: 'tel' });
  const hiddenModalFixed = makeField({ name: 'city', offsetParent: null }, {
    offsetParent: null,
    checkVisibility: () => false
  });
  const shadowRoot = {
    getElementById: id => id === 'shadow-lbl-city' ? { textContent: 'Ville / City' } : null,
    querySelectorAll: selector => selector === 'input' ? [shadowCity] : []
  };
  const shadowCity = makeField({ id: 'loc', 'aria-labelledby': 'shadow-lbl-city' }, {
    getRootNode: () => shadowRoot
  });
  const shadowHost = { shadowRoot };

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  const OriginalGetComputedStyle = globalThis.getComputedStyle;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.getComputedStyle = el => {
    if (el === collapsedField) return { position: 'static', display: 'block', visibility: 'collapse' };
    if (el === hiddenModalFixed) return { position: 'fixed', display: 'block', visibility: 'visible' };
    return { position: 'static', display: 'block', visibility: 'visible' };
  };
  globalThis.document = {
    getElementById: () => null,
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [pdfOnly, odtAccept];
      if (selector === 'input') return [collapsedField, hiddenModalFixed];
      if (selector === '*') return [shadowHost];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({ phone: '0611223344', city: 'Bordeaux' }),
      { name: 'cv.odt', type: 'application/vnd.oasis.opendocument.text', base64: btoa('PK\x03\x04') }
    );
    assert.equal(filled, 2);
    assert.equal(pdfOnly.files.length, 0);
    assert.equal(odtAccept.files.length, 1);
    assert.equal(odtAccept.files[0].name, 'cv.odt');
    assert.equal(collapsedField.value, '');
    assert.equal(hiddenModalFixed.value, '');
    assert.equal(shadowCity.value, 'Bordeaux');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
    globalThis.getComputedStyle = OriginalGetComputedStyle;
  }
});

test('dispatches composed input events in Shadow DOM, guards third-party firstName/email/tel, and skips fieldset-disabled inputs', () => {
  const dispatched = [];
  const makeField = (attrs = {}, extra = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: ev => { dispatched.push({ name: attrs.name ?? attrs.id, type: ev.type, bubbles: ev.bubbles, composed: ev.composed }); return true; },
    ...extra
  });
  const shadowCv = makeField({ type: 'file', name: 'cv', accept: '.pdf' });
  const shadowFirstName = makeField({ name: 'first_name' });
  const managerFirstName = makeField({ name: 'manager_first_name' });
  const recruiterFirstName = makeField({ name: 'recruiter_first_name' });
  const referenceEmail = makeField({ type: 'email', name: 'reference_email' });
  const emergencyPhone = makeField({ type: 'tel', name: 'emergency_phone' });
  const contactEmail = makeField({ type: 'email', name: 'contact_email' });
  const applicantPhone = makeField({ type: 'tel', name: 'phone' });
  const fieldsetDisabledText = makeField({ name: 'city' }, { matches: sel => sel === ':disabled' });
  const fieldsetDisabledFile = makeField({ type: 'file', name: 'resume', accept: '.pdf' }, { matches: sel => sel === ':disabled' });

  const shadowRoot = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [shadowCv];
      if (selector === 'input') return [shadowFirstName];
      return [];
    }
  };
  const shadowHost = { shadowRoot };

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [fieldsetDisabledFile];
      if (selector === 'input') return [managerFirstName, recruiterFirstName, referenceEmail, emergencyPhone, contactEmail, applicantPhone, fieldsetDisabledText];
      if (selector === '*') return [shadowHost];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({ firstName: 'Alice', email: 'alice@example.test', phone: '0601020304', city: 'Lyon' }),
      { name: 'cv.pdf', type: 'application/pdf', base64: btoa('%PDF-1.4') }
    );
    assert.equal(filled, 4);
    assert.equal(shadowCv.files.length, 1);
    assert.equal(shadowFirstName.value, 'Alice');
    assert.equal(contactEmail.value, 'alice@example.test');
    assert.equal(applicantPhone.value, '0601020304');
    assert.equal(managerFirstName.value, '');
    assert.equal(recruiterFirstName.value, '');
    assert.equal(referenceEmail.value, '');
    assert.equal(emergencyPhone.value, '');
    assert.equal(fieldsetDisabledText.value, '');
    assert.equal(fieldsetDisabledFile.files.length, 0);

    const cvInputEvent = dispatched.find(e => e.name === 'cv' && e.type === 'input');
    const textInputEvent = dispatched.find(e => e.name === 'first_name' && e.type === 'input');
    assert.equal(cvInputEvent?.bubbles, true);
    assert.equal(cvInputEvent?.composed, true);
    assert.equal(textInputEvent?.bubbles, true);
    assert.equal(textInputEvent?.composed, true);
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});

test('guards French third-party contacts, address-email ordering, TJM metadata fields, and rate_per_* fields', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const nomRecruteur = makeField({ label: 'Nom du recruteur' });
  const nomJeuneFille = makeField({ label: 'Nom de jeune fille' });
  const emailRecruteur = makeField({ label: 'Adresse email du recruteur' });
  const telUrgence = makeField({ type: 'tel', label: "Téléphone d'urgence" });
  const emailResponsable = makeField({ label: 'Email du responsable' });
  const tjmDevise = makeField({ name: 'tjm_devise' });
  const dailyRateCurrency = makeField({ name: 'daily_rate_currency' });
  const ratePerHour = makeField({ name: 'rate_per_hour' });
  const realTjm = makeField({ name: 'tjm' });
  const realEmail = makeField({ label: 'Adresse email' });

  globalThis.document = {
    querySelectorAll: selector => selector === 'input'
      ? [nomRecruteur, nomJeuneFille, emailRecruteur, telUrgence, emailResponsable, tjmDevise, dailyRateCurrency, ratePerHour, realTjm, realEmail]
      : []
  };
  try {
    const filled = fillFields(valuesOf({ lastName: 'Martin', email: 'lea@example.test', phone: '0601020304', targetDailyRate: 650 }));
    assert.equal(filled, 2);
    assert.equal(realTjm.value, '650');
    assert.equal(realEmail.value, 'lea@example.test');
    assert.equal(nomRecruteur.value, '');
    assert.equal(nomJeuneFille.value, '');
    assert.equal(emailRecruteur.value, '');
    assert.equal(telUrgence.value, '');
    assert.equal(emailResponsable.value, '');
    assert.equal(tjmDevise.value, '');
    assert.equal(dailyRateCurrency.value, '');
    assert.equal(ratePerHour.value, '');
  } finally {
    delete globalThis.document;
  }
});

test('guards third-party bio textareas, broadens NON_PERSONAL_URL, honors textarea autocomplete skips, and splits .doc vs .docx', () => {
  const makeField = (attrs = {}) => ({
    tagName: attrs.tagName ?? 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const companyDesc = makeField({ tagName: 'TEXTAREA', name: 'company_description', label: 'Company description' });
  const jobDesc = makeField({ tagName: 'TEXTAREA', name: 'job_description', label: 'Job description' });
  const personalBio = makeField({ tagName: 'TEXTAREA', name: 'presentation', label: 'Bio / presentation' });
  const xUrl = makeField({ type: 'url', name: 'x_url' });
  const employerSite = makeField({ type: 'url', name: 'employer_website' });
  const mySite = makeField({ type: 'url', name: 'portfolio_url' });
  const docxOnly = makeField({ type: 'file', name: 'cv', accept: '.docx' });
  const docOnly = makeField({ type: 'file', name: 'cv_legacy', accept: '.doc' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [docxOnly, docOnly];
      if (selector === 'input') return [xUrl, employerSite, mySite];
      if (selector === 'textarea') return [companyDesc, jobDesc, personalBio];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({ bio: 'Staff Java architect', website: 'https://lea.dev' }),
      { name: 'legacy.doc', type: 'application/msword', base64: btoa('DOC') }
    );
    assert.equal(filled, 3);
    assert.equal(companyDesc.value, '');
    assert.equal(jobDesc.value, '');
    assert.equal(personalBio.value, 'Staff Java architect');
    assert.equal(xUrl.value, '');
    assert.equal(employerSite.value, '');
    assert.equal(mySite.value, 'https://lea.dev');
    assert.equal(docxOnly.files.length, 0);
    assert.equal(docOnly.files.length, 1);
    assert.equal(docOnly.files[0].name, 'legacy.doc');
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});

test('guards third-party address/city/title/mission-name inputs and narrows NON_PERSONAL_BIO override to cover letters', () => {
  const makeField = (attrs = {}) => ({
    tagName: attrs.tagName ?? 'INPUT',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const companyAddr = makeField({ name: 'company_address' });
  const ipAddr = makeField({ name: 'ip_address' });
  const clientCity = makeField({ name: 'client_city' });
  const workCity = makeField({ name: 'work_city' });
  const missionTitle = makeField({ name: 'mission_title', label: 'Titre de la mission' });
  const civilityTitle = makeField({ name: 'civility_title', placeholder: 'Titre (M./Mme)' });
  const missionName = makeField({ name: 'mission_name', placeholder: 'Nom de la mission' });
  const teamName = makeField({ name: 'team_name' });
  const myAddr = makeField({ name: 'street_address' });
  const myCity = makeField({ name: 'city' });
  const myTitle = makeField({ name: 'job_title' });
  const companyPres = makeField({ tagName: 'TEXTAREA', name: 'company_presentation', placeholder: 'Présentation de la société' });
  const clientBio = makeField({ tagName: 'TEXTAREA', name: 'client_bio' });
  const coverLetter = makeField({ tagName: 'TEXTAREA', name: 'role_motivation', label: 'Lettre de motivation pour ce poste' });

  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input') return [companyAddr, ipAddr, clientCity, workCity, missionTitle, civilityTitle, missionName, teamName, myAddr, myCity, myTitle];
      if (selector === 'textarea') return [companyPres, clientBio, coverLetter];
      return [];
    }
  };
  try {
    const filled = fillFields(valuesOf({
      firstName: 'Léa', lastName: 'Martin', address: '12 Rue de la Paix', city: 'Lyon', position: 'Staff Architect', bio: 'Java 25 expert'
    }));
    assert.equal(filled, 4);
    assert.equal(companyAddr.value, '');
    assert.equal(ipAddr.value, '');
    assert.equal(clientCity.value, '');
    assert.equal(workCity.value, '');
    assert.equal(missionTitle.value, '');
    assert.equal(civilityTitle.value, '');
    assert.equal(missionName.value, '');
    assert.equal(teamName.value, '');
    assert.equal(companyPres.value, '');
    assert.equal(clientBio.value, '');
    assert.equal(myAddr.value, '12 Rue de la Paix');
    assert.equal(myCity.value, 'Lyon');
    assert.equal(myTitle.value, 'Staff Architect');
    assert.equal(coverLetter.value, 'Java 25 expert');
  } finally {
    delete globalThis.document;
  }
});

test('guards third-party company, period/currency rates, project start dates, non-personal URLs, and required skills', () => {
  const makeField = (attrs = {}) => ({
    tagName: attrs.tagName ?? 'INPUT',
    type: attrs.type ?? (attrs.tagName === 'TEXTAREA' ? 'textarea' : 'text'),
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const clientCompany = makeField({ name: 'client_company', label: 'Entreprise cliente' });
  const prevCompany = makeField({ name: 'previous_company' });
  const rateHourly = makeField({ name: 'rate_hourly' });
  const currencyTjm = makeField({ name: 'currency_tjm', label: 'Devise du TJM' });
  const projectStart = makeField({ type: 'date', name: 'project_start_date', label: 'Date de début du projet' });
  const cvUrl = makeField({ type: 'url', name: 'cv_url' });
  const gitlabUrl = makeField({ type: 'url', name: 'gitlab_url' });
  const reqSkills = makeField({ tagName: 'TEXTAREA', name: 'required_skills', label: 'Compétences recherchées' });
  const myCompany = makeField({ name: 'company' });
  const myRate = makeField({ name: 'tjm' });
  const myAvail = makeField({ type: 'date', name: 'availability_date' });
  const mySite = makeField({ type: 'url', name: 'portfolio_url' });
  const mySkills = makeField({ tagName: 'TEXTAREA', name: 'skills' });

  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input') return [clientCompany, prevCompany, rateHourly, currencyTjm, projectStart, cvUrl, gitlabUrl, myCompany, myRate, myAvail, mySite];
      if (selector === 'textarea') return [reqSkills, mySkills];
      return [];
    }
  };
  try {
    const filled = fillFields(valuesOf({
      company: 'Swirl SASU', targetDailyRate: 700, availabilityDate: '2026-05-01', website: 'https://swirl.dev', skills: ['Java', 'Angular']
    }));
    assert.equal(filled, 5);
    assert.equal(clientCompany.value, '');
    assert.equal(prevCompany.value, '');
    assert.equal(rateHourly.value, '');
    assert.equal(currencyTjm.value, '');
    assert.equal(projectStart.value, '');
    assert.equal(cvUrl.value, '');
    assert.equal(gitlabUrl.value, '');
    assert.equal(reqSkills.value, '');
    assert.equal(myCompany.value, 'Swirl SASU');
    assert.equal(myRate.value, '700');
    assert.equal(myAvail.value, '2026-05-01');
    assert.equal(mySite.value, 'https://swirl.dev');
    assert.equal(mySkills.value, 'Java, Angular');
  } finally {
    delete globalThis.document;
  }
});

test('guards type="tel" non-phone fields, company linkedin/github, billing/shipping/fax autocomplete, budget availability, and billing/client emails', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    type: attrs.type ?? 'text',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const tjmTel = makeField({ type: 'tel', name: 'tjm', placeholder: 'TJM souhaité' });
  const siretTel = makeField({ type: 'tel', name: 'siret' });
  const postalTel = makeField({ type: 'tel', name: 'postal_code' });
  const faxTel = makeField({ type: 'tel', name: 'fax' });
  const companyLinkedin = makeField({ type: 'url', name: 'company_linkedin' });
  const recruiterLinkedin = makeField({ name: 'recruiter_linkedin', label: 'LinkedIn du recruteur' });
  const companyGithub = makeField({ type: 'url', name: 'company_github' });
  const billingAddr = makeField({ name: 'addr', autocomplete: 'billing street-address' });
  const shippingCity = makeField({ name: 'city', autocomplete: 'shipping address-level2' });
  const faxAuto = makeField({ type: 'tel', name: 'contact', autocomplete: 'fax tel' });
  const availBudget = makeField({ name: 'available_budget', placeholder: 'Available budget' });
  const billingEmail = makeField({ type: 'email', name: 'billing_email', label: 'Email de facturation' });
  const clientEmail = makeField({ type: 'email', name: 'client_email', label: 'Client email' });
  const personalPhone = makeField({ type: 'tel', name: 'mobile' });
  const personalLinkedin = makeField({ type: 'url', name: 'linkedin_profile' });
  const personalEmail = makeField({ type: 'email', name: 'work_email' });

  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input') {
        return [
          tjmTel, siretTel, postalTel, faxTel, companyLinkedin, recruiterLinkedin, companyGithub,
          billingAddr, shippingCity, faxAuto, availBudget, billingEmail, clientEmail,
          personalPhone, personalLinkedin, personalEmail
        ];
      }
      return [];
    }
  };
  try {
    const filled = fillFields(valuesOf({
      phone: '+33612345678', targetDailyRate: 750, linkedin: 'https://linkedin.com/in/jean',
      github: 'https://github.com/jean', address: '10 rue de Paris', city: 'Lyon',
      availabilityDate: '2027-03-01', email: 'jean@dupont.fr'
    }));
    assert.equal(filled, 4);
    assert.equal(tjmTel.value, '750');
    assert.equal(siretTel.value, '');
    assert.equal(postalTel.value, '');
    assert.equal(faxTel.value, '');
    assert.equal(companyLinkedin.value, '');
    assert.equal(recruiterLinkedin.value, '');
    assert.equal(companyGithub.value, '');
    assert.equal(billingAddr.value, '');
    assert.equal(shippingCity.value, '');
    assert.equal(faxAuto.value, '');
    assert.equal(availBudget.value, '');
    assert.equal(billingEmail.value, '');
    assert.equal(clientEmail.value, '');
    assert.equal(personalPhone.value, '+33612345678');
    assert.equal(personalLinkedin.value, 'https://linkedin.com/in/jean');
    assert.equal(personalEmail.value, 'jean@dupont.fr');
  } finally {
    delete globalThis.document;
  }
});

test('skips billing/shipping autocomplete across all field kinds and guards metric/third-party rates, non-personal titles, and non-CV uploads', () => {
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    type: attrs.type ?? 'text',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: attrs.label ? [{ textContent: attrs.label }] : [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: () => true
  });
  const billingEmail = makeField({ name: 'b_mail', autocomplete: 'billing email' });
  const shippingTel = makeField({ name: 's_tel', autocomplete: 'shipping tel' });
  const billingOrg = makeField({ name: 'b_org', autocomplete: 'billing organization' });
  const shippingName = makeField({ name: 's_name', autocomplete: 'shipping name' });
  const clientRate = makeField({ name: 'client_daily_rate' });
  const errorRate = makeField({ name: 'error_rate' });
  const retentionRate = makeField({ name: 'retention_rate' });
  const posteTel = makeField({ name: 'poste_telephonique', placeholder: 'Numéro de poste' });
  const eventTitle = makeField({ name: 'event_title' });
  const sortPos = makeField({ name: 'sort_position' });
  const myRate = makeField({ name: 'daily_rate' });
  const myTitle = makeField({ name: 'poste_actuel' });
  const myEmail = makeField({ name: 'email', autocomplete: 'email' });
  const workPermit = makeField({ type: 'file', name: 'work_permit', accept: '.pdf' });
  const recLetter = makeField({ type: 'file', name: 'recommendation_letter', accept: '.pdf' });
  const coverImage = makeField({ type: 'file', name: 'cover_image', accept: '.pdf' });
  const realCv = makeField({ type: 'file', name: 'cv_file', accept: '.pdf' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [workPermit, recLetter, coverImage, realCv];
      if (selector === 'input') {
        return [
          billingEmail, shippingTel, billingOrg, shippingName,
          clientRate, errorRate, retentionRate, posteTel, eventTitle, sortPos,
          myRate, myTitle, myEmail
        ];
      }
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({
        firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test', phone: '+33601020304',
        company: 'Swirl SASU', position: 'Senior Java Architect', targetDailyRate: 650
      }),
      { name: 'cv.pdf', type: 'application/pdf', base64: btoa('%PDF') }
    );
    assert.equal(filled, 4);
    assert.equal(billingEmail.value, '');
    assert.equal(shippingTel.value, '');
    assert.equal(billingOrg.value, '');
    assert.equal(shippingName.value, '');
    assert.equal(clientRate.value, '');
    assert.equal(errorRate.value, '');
    assert.equal(retentionRate.value, '');
    assert.equal(posteTel.value, '');
    assert.equal(eventTitle.value, '');
    assert.equal(sortPos.value, '');
    assert.equal(myRate.value, '650');
    assert.equal(myTitle.value, 'Senior Java Architect');
    assert.equal(myEmail.value, 'lea@example.test');
    assert.equal(workPermit.files.length, 0);
    assert.equal(recLetter.files.length, 0);
    assert.equal(coverImage.files.length, 0);
    assert.equal(realCv.files.length, 1);
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});

test('splits uppercase-acronym camelCase, guards autocomplete="url" third-party links, and dispatches composed change events', () => {
  const dispatched = [];
  const makeField = (attrs = {}) => ({
    tagName: 'INPUT',
    type: attrs.type ?? 'text',
    name: attrs.name ?? '',
    id: attrs.id ?? '',
    placeholder: attrs.placeholder ?? '',
    value: '',
    disabled: false,
    readOnly: false,
    offsetParent: {},
    files: [],
    labels: [],
    getAttribute: key => attrs[key] ?? null,
    dispatchEvent: ev => {
      dispatched.push({ name: attrs.name ?? attrs.id, type: ev.type, bubbles: ev.bubbles, composed: ev.composed });
      return true;
    }
  });
  const hrContactEmail = makeField({ type: 'email', name: 'HRContactEmail' });
  const tjmExpected = makeField({ type: 'number', name: 'TJMExpected' });
  const cvFile = makeField({ type: 'file', name: 'CVFile' });
  const companyLinkedin = makeField({ type: 'url', autocomplete: 'url', name: 'company_linkedin' });
  const companyWebsite = makeField({ type: 'url', autocomplete: 'url', name: 'company_website' });
  const myWebsite = makeField({ type: 'url', autocomplete: 'url', name: 'personal_website' });

  const OriginalDataTransfer = globalThis.DataTransfer;
  const OriginalFile = globalThis.File;
  globalThis.DataTransfer = class {
    constructor() { this._items = []; }
    get items() { return { add: f => this._items.push(f) }; }
    get files() { return this._items; }
  };
  globalThis.File = class {
    constructor(parts, name, opts) { this.parts = parts; this.name = name; this.type = opts?.type; }
  };
  globalThis.document = {
    querySelectorAll: selector => {
      if (selector === 'input[type=file]') return [cvFile];
      if (selector === 'input') return [hrContactEmail, tjmExpected, companyLinkedin, companyWebsite, myWebsite];
      return [];
    }
  };
  try {
    const filled = fillFields(
      valuesOf({
        email: 'lea@example.test', targetDailyRate: 720,
        linkedin: 'https://linkedin.com/in/lea', website: 'https://lea.dev'
      }),
      { name: 'cv.pdf', type: 'application/pdf', base64: btoa('%PDF') }
    );
    assert.equal(filled, 3);
    assert.equal(hrContactEmail.value, '');
    assert.equal(tjmExpected.value, '720');
    assert.equal(cvFile.files.length, 1);
    assert.equal(companyLinkedin.value, '');
    assert.equal(companyWebsite.value, '');
    assert.equal(myWebsite.value, 'https://lea.dev');
    const cvChange = dispatched.find(e => e.name === 'CVFile' && e.type === 'change');
    const textChange = dispatched.find(e => e.name === 'TJMExpected' && e.type === 'change');
    assert.equal(cvChange?.composed, true);
    assert.equal(textChange?.composed, true);
  } finally {
    delete globalThis.document;
    globalThis.DataTransfer = OriginalDataTransfer;
    globalThis.File = OriginalFile;
  }
});
