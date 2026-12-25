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
  for (const option of [...cvProfile.options].slice(2)) {
    option.remove();
  }
  if (!secret) {
    return 'none';
  }
  try {
    const response = await fetch(`${address}/api/application-profile/cv-profiles`, { headers: { Authorization: `Bearer ${secret}`, Accept: 'application/json' } });
    if (response.status === 401 || response.status === 403) {
      return 'invalid';
    }
    if (!response.ok) {
      return 'unreachable';
    }
    for (const profile of await response.json()) {
      cvProfile.add(new Option(chrome.i18n.getMessage('optionsCvLanguage', [profile.name, profile.language]), String(profile.id)));
    }
    listed = true;
  } catch {
    return 'unreachable';
  }
  const { cvProfileId } = await chrome.storage.local.get('cvProfileId');
  cvProfile.value = [...cvProfile.options].some(option => option.value === String(cvProfileId)) ? String(cvProfileId) : '';
  return 'ok';
}

await listProfiles(input.value, token.value);

document.getElementById('test-btn').addEventListener('click', async () => {
  const normalized = normalizeBase(input.value);
  status.classList.toggle('error', !normalized);
  if (!normalized) {
    status.textContent = chrome.i18n.getMessage('optionsInvalid');
    input.setAttribute('aria-invalid', 'true');
    return;
  }
  input.removeAttribute('aria-invalid');
  const typed = token.value.trim();
  if (!typed) {
    status.classList.remove('error');
    status.textContent = chrome.i18n.getMessage('optionsTestNoToken');
    return;
  }
  if (!normalized.startsWith('http://localhost') && !normalized.startsWith('http://127.0.0.1') && normalized !== DEFAULT_BASE) {
    await chrome.permissions.request({ origins: [`${normalized}/*`] }).catch(() => false);
  }
  const verification = await listProfiles(normalized, typed);
  if (verification === 'ok') {
    status.classList.remove('error');
    status.textContent = chrome.i18n.getMessage('optionsTestOk');
  } else if (verification === 'invalid') {
    status.classList.add('error');
    status.textContent = chrome.i18n.getMessage('optionsTestInvalidToken');
  } else {
    status.classList.add('error');
    status.textContent = chrome.i18n.getMessage('optionsTestUnreachable');
  }
});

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
  const typed = token.value.trim();
  // Request host permission synchronously before any storage awaits so browsers preserve the user gesture.
  if (!normalized.startsWith('http://localhost') && !normalized.startsWith('http://127.0.0.1') && normalized !== DEFAULT_BASE && typed) {
    await chrome.permissions.request({ origins: [`${normalized}/*`] }).catch(() => false);
  }
  await chrome.storage.sync.set({ base: normalized });
  if (typed) {
    await chrome.storage.local.set({ token: typed });
  } else {
    await chrome.storage.local.remove('token');
  }
  if (listed && cvProfile.value) {
    const val = cvProfile.value === 'kept' ? 'kept' : Number(cvProfile.value);
    await chrome.storage.local.set({ cvProfileId: val });
  } else if (listed || !typed) {
    await chrome.storage.local.remove('cvProfileId');
  }
  const verification = await listProfiles(normalized, typed);
  if (verification === 'ok') {
    status.classList.remove('error');
    status.textContent = chrome.i18n.getMessage('optionsSavedConnected');
  } else if (verification === 'invalid') {
    status.classList.add('error');
    status.textContent = chrome.i18n.getMessage('optionsSavedInvalidToken');
  } else if (verification === 'unreachable') {
    status.classList.add('error');
    status.textContent = chrome.i18n.getMessage('optionsSavedUnreachable');
  } else {
    status.classList.remove('error');
    status.textContent = chrome.i18n.getMessage('optionsSaved');
  }
});
