import { DEFAULT_BASE, hostPermissionPattern, normalizeBase, resolveCvProfileSaveAction, resolveStoredCvProfileSelection, shouldPreserveCvProfileSelection } from './links.js';

for (const element of document.querySelectorAll('[data-i18n]')) {
  element.textContent = chrome.i18n.getMessage(element.dataset.i18n);
}
document.documentElement.lang = chrome.i18n.getUILanguage();

const input = document.getElementById('base');
const status = document.getElementById('status');
const token = document.getElementById('token');
const cvProfile = document.getElementById('cv-profile');
const { base } = await chrome.storage.sync.get('base');
let savedBase = normalizeBase(base) || DEFAULT_BASE;
input.value = savedBase;
// The token stays on this computer: never synced with the browser's account.
const storedLocal = await chrome.storage.local.get(['token', 'cvProfileId']);
let savedToken = storedLocal.token || '';
token.value = savedToken;
if (storedLocal.cvProfileId === 'kept') {
  cvProfile.value = 'kept';
}
/** Whether the CV profiles could be read, and for which (base, token) pair. */
let listed = false;
let listedForBase = '';
let listedForToken = '';
let cvChanged = false;
let listSeq = 0;
cvProfile.addEventListener('change', () => {
  cvChanged = true;
});

/** The CV profiles the token reads, offered after the default choice, the one picked before selected. */
async function listProfiles(address, secret, preserveSelection = false, clearOnUnreachable = false) {
  const seq = ++listSeq;
  listed = false;
  listedForBase = '';
  listedForToken = '';
  const clearDynamicProfiles = (resetKept = false) => {
    for (const option of [...cvProfile.options].slice(2)) {
      option.remove();
    }
    if (resetKept || cvProfile.value !== 'kept') {
      cvProfile.value = '';
      cvChanged = false;
    }
  };
  if (!secret) {
    clearDynamicProfiles(true);
    return 'none';
  }
  let profiles;
  try {
    const response = await fetch(`${address}/api/application-profile/cv-profiles`, {
      headers: { Authorization: `Bearer ${secret}`, Accept: 'application/json' },
      signal: AbortSignal.timeout(8000)
    });
    if (seq !== listSeq) {
      return 'stale';
    }
    if (response.status === 401 || response.status === 403) {
      clearDynamicProfiles();
      return 'invalid';
    }
    if (!response.ok) {
      if (clearOnUnreachable) {
        clearDynamicProfiles();
      }
      return 'unreachable';
    }
    profiles = await response.json();
    if (seq !== listSeq) {
      return 'stale';
    }
    if (!Array.isArray(profiles)) {
      if (clearOnUnreachable) {
        clearDynamicProfiles();
      }
      return 'unreachable';
    }
  } catch {
    if (seq !== listSeq) {
      return 'stale';
    }
    if (clearOnUnreachable) {
      clearDynamicProfiles();
    }
    return 'unreachable';
  }
  const liveChoice = cvProfile.value;
  for (const option of [...cvProfile.options].slice(2)) {
    option.remove();
  }
  for (const profile of profiles) {
    cvProfile.add(new Option(chrome.i18n.getMessage('optionsCvLanguage', [profile.name, profile.language]), String(profile.id)));
  }
  listed = true;
  listedForBase = address;
  listedForToken = secret;
  if (preserveSelection && cvChanged && [...cvProfile.options].some(option => option.value === liveChoice)) {
    cvProfile.value = liveChoice;
    return 'ok';
  }
  const { cvProfileId } = await chrome.storage.local.get('cvProfileId');
  if (seq !== listSeq) {
    return 'stale';
  }
  const sameAccount = address === savedBase && secret === savedToken;
  const availableOptionValues = [...cvProfile.options].map(option => option.value);
  const selected = resolveStoredCvProfileSelection({ storedCvProfileId: cvProfileId, sameAccount, availableOptionValues });
  if (sameAccount && !selected && /^\d+$/.test(String(cvProfileId ?? ''))) {
    await chrome.storage.local.remove('cvProfileId');
  }
  cvProfile.value = selected;
  return 'ok';
}

const testBtn = document.getElementById('test-btn');
const submitBtn = document.querySelector('#form button[type="submit"]');
let busy = false;

testBtn.addEventListener('click', async () => {
  if (busy) {
    return;
  }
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
  busy = true;
  testBtn.disabled = true;
  if (submitBtn) {
    submitBtn.disabled = true;
  }
  try {
    const pattern = hostPermissionPattern(normalized);
    if (pattern && !normalized.startsWith('http://localhost') && !normalized.startsWith('http://127.0.0.1') && normalized !== DEFAULT_BASE) {
      const granted = await chrome.permissions.request({ origins: [pattern] }).catch(() => false);
      if (!granted) {
        status.classList.add('error');
        status.textContent = chrome.i18n.getMessage('optionsPermissionDenied');
        return;
      }
    }
    const credentialsChanged = normalized !== savedBase || typed !== savedToken;
    const preserveSelection = shouldPreserveCvProfileSelection({
      normalizedBase: normalized,
      typed,
      savedBase,
      savedToken,
      listed,
      listedForBase,
      listedForToken,
      selectedValue: cvProfile.value
    });
    const verification = await listProfiles(normalized, typed, preserveSelection, credentialsChanged);
    if (verification === 'ok') {
      status.classList.remove('error');
      status.textContent = chrome.i18n.getMessage('optionsTestOk');
    } else if (verification === 'invalid') {
      status.classList.add('error');
      status.textContent = chrome.i18n.getMessage('optionsTestInvalidToken');
    } else if (verification !== 'stale') {
      status.classList.add('error');
      status.textContent = chrome.i18n.getMessage('optionsTestUnreachable');
    }
  } finally {
    busy = false;
    testBtn.disabled = false;
    if (submitBtn) {
      submitBtn.disabled = false;
    }
  }
});

document.getElementById('form').addEventListener('submit', async event => {
  event.preventDefault();
  if (busy) {
    return;
  }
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
  busy = true;
  testBtn.disabled = true;
  if (submitBtn) {
    submitBtn.disabled = true;
  }
  try {
    // Request host permission synchronously before any storage awaits so browsers preserve the user gesture.
    const pattern = hostPermissionPattern(normalized);
    if (pattern && !normalized.startsWith('http://localhost') && !normalized.startsWith('http://127.0.0.1') && normalized !== DEFAULT_BASE && typed) {
      const granted = await chrome.permissions.request({ origins: [pattern] }).catch(() => false);
      if (!granted) {
        status.classList.add('error');
        status.textContent = chrome.i18n.getMessage('optionsPermissionDenied');
        return;
      }
    }
    const cvAction = resolveCvProfileSaveAction({
      typed,
      selectedValue: cvProfile.value,
      listed,
      listedForBase,
      listedForToken,
      normalizedBase: normalized,
      savedBase,
      savedToken,
      cvChanged
    });
    const credentialsChanged = normalized !== savedBase || typed !== savedToken;
    await chrome.storage.sync.set({ base: normalized });
    if (typed) {
      await chrome.storage.local.set({ token: typed });
    } else {
      await chrome.storage.local.remove('token');
    }
    savedBase = normalized;
    savedToken = typed;
    if (cvAction.action === 'set') {
      await chrome.storage.local.set({ cvProfileId: cvAction.value });
    } else if (cvAction.action === 'remove') {
      await chrome.storage.local.remove('cvProfileId');
    }
    cvChanged = false;
    const verification = await listProfiles(normalized, typed, false, credentialsChanged);
    if (verification === 'ok') {
      status.classList.remove('error');
      status.textContent = chrome.i18n.getMessage('optionsSavedConnected');
    } else if (verification === 'invalid') {
      status.classList.add('error');
      status.textContent = chrome.i18n.getMessage('optionsSavedInvalidToken');
    } else if (verification === 'unreachable') {
      status.classList.add('error');
      status.textContent = chrome.i18n.getMessage('optionsSavedUnreachable');
    } else if (verification !== 'stale') {
      status.classList.remove('error');
      status.textContent = chrome.i18n.getMessage('optionsSaved');
    }
  } finally {
    busy = false;
    testBtn.disabled = false;
    if (submitBtn) {
      submitBtn.disabled = false;
    }
  }
});

void listProfiles(input.value, token.value, true);
