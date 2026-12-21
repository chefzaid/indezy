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
  const org = makeField({ name: 'org', autocomplete: 'organization' });
  const fullName = makeField({ name: 'full_name', label: 'Your name' });
  const email = makeField({ name: 'email', type: 'email' });
  globalThis.document = {
    querySelectorAll: selector => selector === 'input, textarea' ? [company, entreprise, org, fullName, email] : []
  };
  try {
    const filled = fillFields(valuesOf({ firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test' }), null);
    assert.equal(filled, 2);
    assert.equal(company.value, '');
    assert.equal(entreprise.value, '');
    assert.equal(org.value, '');
    assert.equal(fullName.value, 'Léa Martin');
    assert.equal(email.value, 'lea@example.test');
  } finally {
    delete globalThis.document;
  }
});
