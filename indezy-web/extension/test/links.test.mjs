import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { DEFAULT_BASE, MAX_CV_BYTES, addressOfForm, cvQuery, ensureCvFilename, hostPermissionPattern, isWebPage, normalizeBase, normalizeMimeType, parseContentDispositionFilename, postingQuery, POSTING_ENCODED_MAX, resolveCvMimeType, resolveCvProfileSaveAction, resolveStoredCvProfileSelection, shouldPreserveCvProfileSelection } from '../links.js';

test('keeps an Indezy address over HTTPS, or a local one, without path', () => {
  assert.equal(normalizeBase(' https://indezy.example.com/ '), 'https://indezy.example.com');
  assert.equal(normalizeBase('https://indezy.example.com:8443'), 'https://indezy.example.com:8443');
  assert.equal(normalizeBase('http://localhost:4200'), 'http://localhost:4200');
  assert.equal(normalizeBase('http://127.0.0.1:4200/'), 'http://127.0.0.1:4200');
  assert.equal(hostPermissionPattern('https://indezy.example.com:8443'), 'https://indezy.example.com/*');
  assert.equal(hostPermissionPattern('https://indezy.example.com/'), 'https://indezy.example.com/*');
  assert.equal(hostPermissionPattern('http://bad.example.com'), null);
  for (const refused of ['http://indezy.example.com', 'https://indezy.example.com/app', 'https://user:pw@indezy.example.com',
    'https://indezy.example.com/?a=1', 'https://indezy.example.com/#x', 'javascript:alert(1)', 'not an address', '', null, undefined]) {
    assert.equal(normalizeBase(refused), null, String(refused));
  }
});

test('takes web pages only', () => {
  assert.ok(isWebPage('https://www.welcometothejungle.com/fr/companies/x/jobs/y'));
  assert.ok(isWebPage('http://jobs.example/7'));
  for (const refused of ['chrome://extensions', 'file:///home/me/offer.html', 'about:blank', 'chrome-extension://abc/options.html', '', undefined]) {
    assert.equal(isWebPage(refused), false, String(refused));
  }
});

test('opens the new-opportunity form to look the offer up', () => {
  assert.equal(addressOfForm('https://indezy.example.com/', 'https://jobs.example/offer?id=7&utm=x#apply'),
    'https://indezy.example.com/projects/new?from=link&url=https%3A%2F%2Fjobs.example%2Foffer%3Fid%3D7%26utm%3Dx%23apply');
  assert.equal(addressOfForm('ftp://bad', 'https://jobs.example/7'), `${DEFAULT_BASE}/projects/new?from=link&url=https%3A%2F%2Fjobs.example%2F7`);
  assert.equal(addressOfForm('https://indezy.example.com', 'https://jobs.example/7', 'Lead   Java\nParis'),
    'https://indezy.example.com/projects/new?from=link&url=https%3A%2F%2Fjobs.example%2F7#posting=Lead%20Java%20Paris');
});

test('sends the posting the form is on, spaces collapsed, cut to fit an address', () => {
  assert.equal(postingQuery('  Lead   Angular\n\nTypeScript '), `?posting=${encodeURIComponent('Lead Angular TypeScript')}`);
  assert.equal(postingQuery(''), '');
  assert.equal(postingQuery(null), '');
  // Accents take six characters each once encoded: cut by whole characters, never inside one.
  const query = postingQuery('é'.repeat(3000) + '😀'.repeat(10));
  assert.ok(query.length <= POSTING_ENCODED_MAX + '?posting='.length);
  assert.doesNotThrow(() => decodeURIComponent(query.slice('?posting='.length)));
  assert.ok(postingQuery('a'.repeat(5000)).length <= 2000 + '?posting='.length);
});

test('asks for the CV profile picked in the options first, then sends the posting', () => {
  assert.equal(cvQuery('Lead Angular', 12), `?profileId=12&posting=${encodeURIComponent('Lead Angular')}`);
  assert.equal(cvQuery('', '12'), '?profileId=12');
  assert.equal(cvQuery('Kafka', undefined), `?posting=Kafka`);
  for (const ignored of [null, '', 0, -3, 1.5, 'abc', '12&x=1']) {
    assert.equal(cvQuery('', ignored), '', String(ignored));
  }
  assert.equal(cvQuery('Java', 5, 'ANONYMOUS', 'DOCX'), '?profileId=5&posting=Java&layout=ANONYMOUS&format=DOCX');
  assert.equal(cvQuery('', null, 'ANONYMOUS', 'PDF'), '?layout=ANONYMOUS');
  assert.equal(cvQuery('', null, 'NAMED', 'DOCX'), '?format=DOCX');
  assert.equal(cvQuery('Java', 'kept', 'ANONYMOUS', 'DOCX'), '?kept=true');
});

test('resolves CV profile persistence across token/base changes and test-connection previews', () => {
  // New token tested, profile chosen from newly listed account -> keep selected profile ID on Save
  assert.deepEqual(resolveCvProfileSaveAction({
    typed: 'idz_new', selectedValue: '42', listed: true, listedForBase: DEFAULT_BASE, listedForToken: 'idz_new',
    normalizedBase: DEFAULT_BASE, savedBase: DEFAULT_BASE, savedToken: 'idz_old', cvChanged: true
  }), { action: 'set', value: 42 });

  // Base URL changed without re-listing -> clear stale cvProfileId even if token text matches
  assert.deepEqual(resolveCvProfileSaveAction({
    typed: 'idz_same', selectedValue: '42', listed: true, listedForBase: DEFAULT_BASE, listedForToken: 'idz_same',
    normalizedBase: 'https://staging.example.com', savedBase: DEFAULT_BASE, savedToken: 'idz_same', cvChanged: false
  }), { action: 'remove' });

  // Same base and token, server unreachable on load -> keep previously saved cvProfileId untouched
  assert.deepEqual(resolveCvProfileSaveAction({
    typed: 'idz_same', selectedValue: '', listed: false, listedForBase: '', listedForToken: '',
    normalizedBase: DEFAULT_BASE, savedBase: DEFAULT_BASE, savedToken: 'idz_same', cvChanged: false
  }), { action: 'keep' });

  // Kept CV always persisted while a token is present; cleared when token is removed
  assert.deepEqual(resolveCvProfileSaveAction({
    typed: 'idz_new', selectedValue: 'kept', listed: false, listedForBase: '', listedForToken: '',
    normalizedBase: DEFAULT_BASE, savedBase: DEFAULT_BASE, savedToken: 'idz_old', cvChanged: true
  }), { action: 'set', value: 'kept' });
  assert.deepEqual(resolveCvProfileSaveAction({
    typed: '', selectedValue: 'kept', listed: false, listedForBase: '', listedForToken: '',
    normalizedBase: DEFAULT_BASE, savedBase: DEFAULT_BASE, savedToken: 'idz_old', cvChanged: false
  }), { action: 'remove' });
});

test('extracts safe filenames from RFC 5987 and quoted Content-Disposition headers', () => {
  assert.equal(parseContentDispositionFilename("attachment; filename=\"fallback.pdf\"; filename*=UTF-8''Dossier%20L%C3%A9a.pdf"), 'Dossier Léa.pdf');
  assert.equal(parseContentDispositionFilename("attachment; filename*=UTF-8'fr'CV%20Fran%C3%A7ais.docx"), 'CV Français.docx');
  assert.equal(parseContentDispositionFilename('attachment; filename="cv-lead-java.docx"'), 'cv-lead-java.docx');
  assert.equal(parseContentDispositionFilename('attachment; filename=plain-cv.pdf'), 'plain-cv.pdf');
  assert.equal(parseContentDispositionFilename('attachment; filename="../../.hidden/evil.pdf"'), 'evil.pdf');
  assert.equal(parseContentDispositionFilename('attachment; filename="..cv\r\n.pdf"'), 'cv.pdf');
  assert.equal(parseContentDispositionFilename('attachment; filename="=?UTF-8?B?Y3YucGRm?="'), null);
  assert.equal(parseContentDispositionFilename("attachment; filename*=UTF-8''%E0%A4%A; filename=\"safe.pdf\""), 'safe.pdf');
  assert.equal(parseContentDispositionFilename(''), null);
  assert.equal(parseContentDispositionFilename(null), null);
  // Ignores non-filename parameter substrings like x-filename=... or myfilename=...
  assert.equal(parseContentDispositionFilename('attachment; x-filename="wrong.pdf"'), null);
  assert.equal(parseContentDispositionFilename('attachment; myfilename=bad.pdf; filename="real.pdf"'), 'real.pdf');
});

test('ensures matching CV extensions and preserves kept CV across rotated token tests', () => {
  assert.equal(MAX_CV_BYTES, 15 * 1024 * 1024);
  assert.equal(ensureCvFilename('Mon CV', 'application/pdf'), 'Mon CV.pdf');
  assert.equal(ensureCvFilename('Mon CV.pdf', 'application/pdf'), 'Mon CV.pdf');
  assert.equal(ensureCvFilename('Dossier', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'), 'Dossier.docx');
  assert.equal(ensureCvFilename('Legacy', 'application/msword'), 'Legacy.doc');
  assert.equal(ensureCvFilename('Libre', 'application/vnd.oasis.opendocument.text'), 'Libre.odt');
  assert.equal(ensureCvFilename(null, 'application/vnd.oasis.opendocument.text'), 'cv.odt');
  assert.equal(ensureCvFilename('cv.bin', 'application/pdf'), 'cv.bin.pdf');
  assert.equal(ensureCvFilename('Jean-Dupont.pdf', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'), 'Jean-Dupont.docx');
  assert.equal(ensureCvFilename('Mon CV.', 'application/pdf'), 'Mon CV.pdf');

  assert.equal(resolveStoredCvProfileSelection({
    storedCvProfileId: 'kept', sameAccount: false, availableOptionValues: ['', 'kept', '42']
  }), 'kept');
  assert.equal(resolveStoredCvProfileSelection({
    storedCvProfileId: 42, sameAccount: false, availableOptionValues: ['', 'kept', '42']
  }), '');
  assert.equal(resolveStoredCvProfileSelection({
    storedCvProfileId: 42, sameAccount: true, availableOptionValues: ['', 'kept', '42']
  }), '42');
});

test('strips MIME type parameters and resolves validated CV MIME types', () => {
  assert.equal(normalizeMimeType('application/pdf; charset=binary'), 'application/pdf');
  assert.equal(normalizeMimeType('Application/Vnd.Oasis.OpenDocument.Text; charset=utf-8'), 'application/vnd.oasis.opendocument.text');
  assert.equal(normalizeMimeType(''), 'application/pdf');
  assert.equal(normalizeMimeType(null), 'application/pdf');

  assert.equal(resolveCvMimeType('application/octet-stream', 'cv.docx'), 'application/vnd.openxmlformats-officedocument.wordprocessingml.document');
  assert.equal(resolveCvMimeType('application/octet-stream; charset=binary', 'dossier.odt'), 'application/vnd.oasis.opendocument.text');
  assert.equal(resolveCvMimeType('application/octet-stream', 'cv.pdf'), 'application/pdf');
  assert.equal(resolveCvMimeType('application/octet-stream', 'cv.doc'), 'application/msword');
  assert.equal(resolveCvMimeType('application/octet-stream', 'evil.html'), null);
  assert.equal(resolveCvMimeType('application/octet-stream', null), null);
  assert.equal(resolveCvMimeType('text/pdf-error', null), null);
  assert.equal(resolveCvMimeType('application/pdf; charset=binary', 'cv.pdf'), 'application/pdf');
  assert.equal(resolveCvMimeType('', 'cv.docx'), 'application/vnd.openxmlformats-officedocument.wordprocessingml.document');
  assert.equal(resolveCvMimeType('', null), null);
  assert.equal(resolveCvMimeType('text/html; charset=utf-8', 'cv.pdf'), null);
  assert.equal(resolveCvMimeType('application/json', 'cv.pdf'), null);
});

test('handles parameterized MIME types, empty stems, trailing dots, and escaped quotes in CV filenames', () => {
  assert.equal(
    ensureCvFilename('cv.docx', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document; charset=binary'),
    'cv.docx'
  );
  assert.equal(ensureCvFilename('.docx', 'application/pdf'), 'cv.pdf');
  assert.equal(ensureCvFilename('Jean..docx', 'application/pdf'), 'Jean.pdf');
  assert.equal(parseContentDispositionFilename('attachment; filename="cv \\"2026\\".pdf"'), 'cv "2026".pdf');
  assert.equal(parseContentDispositionFilename('attachment; note="see filename=evil.pdf"; filename=real.pdf'), 'real.pdf');
  assert.equal(parseContentDispositionFilename('attachment; filename = "CV.pdf"'), 'CV.pdf');
  assert.equal(parseContentDispositionFilename("attachment; filename* = UTF-8''Mon%20CV.docx"), 'Mon CV.docx');
  assert.equal(parseContentDispositionFilename('attachment; filename="  ...cv.pdf"'), 'cv.pdf');
  assert.equal(parseContentDispositionFilename('attachment; filename="  ...  "'), null);
  assert.equal(parseContentDispositionFilename("attachment; filename=\"resume.pdf\"; filename*=UTF-8''%2F"), 'resume.pdf');
  assert.equal(resolveCvMimeType('application/octet-stream', 'CV.pdf.'), 'application/pdf');
  assert.equal(resolveCvMimeType('application/octet-stream', 'CV.docx..'), 'application/vnd.openxmlformats-officedocument.wordprocessingml.document');

  assert.equal(shouldPreserveCvProfileSelection({
    normalizedBase: DEFAULT_BASE, typed: 'idz_new', savedBase: DEFAULT_BASE, savedToken: 'idz_old',
    listed: true, listedForBase: DEFAULT_BASE, listedForToken: 'idz_new', selectedValue: '42'
  }), true);
  assert.equal(shouldPreserveCvProfileSelection({
    normalizedBase: DEFAULT_BASE, typed: 'idz_other', savedBase: DEFAULT_BASE, savedToken: 'idz_old',
    listed: true, listedForBase: DEFAULT_BASE, listedForToken: 'idz_new', selectedValue: '42'
  }), false);
});
