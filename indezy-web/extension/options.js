import { DEFAULT_BASE, normalizeBase } from './links.js';

for (const element of document.querySelectorAll('[data-i18n]')) {
  element.textContent = chrome.i18n.getMessage(element.dataset.i18n);
}
document.documentElement.lang = chrome.i18n.getUILanguage();

const input = document.getElementById('base');
const status = document.getElementById('status');
const token = document.getElementById('token');
const cvProfile = document.getElementById('cv-profile');
const { base } = await chrome.storage.sync.get('base');
input.value = base || DEFAULT_BASE;
// The token stays on this computer: never synced with the browser's account.
token.value = (await chrome.storage.local.get('token')).token || '';
/** Whether the CV profiles could be read: until they are, the one picked before is kept as it is. */
let listed = false;

/** The CV profiles the token reads, offered after the default choice, the one picked before selected. */
async function listProfiles(address, secret) {
  listed = false;
  for (const option of [...cvProfile.options].slice(1)) {
    option.remove();
  }
  if (!secret) {
    return;
  }
  try {
    const response = await fetch(`${address}/api/application-profile/cv-profiles`, { headers: { Authorization: `Bearer ${secret}`, Accept: 'application/json' } });
    if (!response.ok) {
      return;
    }
    for (const profile of await response.json()) {
      cvProfile.add(new Option(chrome.i18n.getMessage('optionsCvLanguage', [profile.name, profile.language]), String(profile.id)));
    }
    listed = true;
  } catch {
    return;
  }
  const { cvProfileId } = await chrome.storage.local.get('cvProfileId');
  cvProfile.value = [...cvProfile.options].some(option => option.value === String(cvProfileId)) ? String(cvProfileId) : '';
}

await listProfiles(input.value, token.value);

document.getElementById('form').addEventListener('submit', async event => {
  event.preventDefault();
  const normalized = normalizeBase(input.value);
  status.classList.toggle('error', !normalized);
  if (!normalized) {
    status.textContent = chrome.i18n.getMessage('optionsInvalid');
    input.setAttribute('aria-invalid', 'true');
    return;
  }
  input.removeAttribute('aria-invalid');
  input.value = normalized;
  await chrome.storage.sync.set({ base: normalized });
  const typed = token.value.trim();
  if (typed) {
    await chrome.storage.local.set({ token: typed });
  } else {
    await chrome.storage.local.remove('token');
  }
  if (listed && cvProfile.value) {
    await chrome.storage.local.set({ cvProfileId: Number(cvProfile.value) });
  } else if (listed || !typed) {
    await chrome.storage.local.remove('cvProfileId');
  }
  // Another Indezy than the usual one is reached only once allowed (a local one is allowed from the start).
  if (!normalized.startsWith('http://localhost') && !normalized.startsWith('http://127.0.0.1') && normalized !== DEFAULT_BASE && typed) {
    await chrome.permissions.request({ origins: [`${normalized}/*`] }).catch(() => false);
  }
  status.textContent = chrome.i18n.getMessage('optionsSaved');
  await listProfiles(normalized, typed);
});
