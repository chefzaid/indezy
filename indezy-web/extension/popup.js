import { DEFAULT_BASE, isWebPage, normalizeBase } from './links.js';

for (const element of document.querySelectorAll('[data-i18n]')) {
  element.textContent = chrome.i18n.getMessage(element.dataset.i18n);
}
document.documentElement.lang = chrome.i18n.getUILanguage();

const addBtn = document.getElementById('add-btn');
const fillBtn = document.getElementById('fill-btn');
const optionsBtn = document.getElementById('options-btn');
const cvSection = document.getElementById('cv-section');
const cvSelect = document.getElementById('cv-profile');
const status = document.getElementById('status');

const [activeTab] = await chrome.tabs.query({ active: true, currentWindow: true });
const webPage = isWebPage(activeTab?.url);
if (!webPage) {
  addBtn.disabled = true;
  fillBtn.disabled = true;
  status.textContent = chrome.i18n.getMessage('popupNoWebPage');
}

const { base: savedBase } = await chrome.storage.sync.get('base');
const baseUrl = normalizeBase(savedBase) ?? DEFAULT_BASE;
const { token, cvProfileId } = await chrome.storage.local.get(['token', 'cvProfileId']);

if (token) {
  try {
    const response = await fetch(`${baseUrl}/api/application-profile/cv-profiles`, {
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' }
    });
    if (response.ok) {
      for (const profile of await response.json()) {
        cvSelect.add(new Option(chrome.i18n.getMessage('optionsCvLanguage', [profile.name, profile.language]), String(profile.id)));
      }
      cvSelect.value = [...cvSelect.options].some(option => option.value === String(cvProfileId)) ? String(cvProfileId) : '';
      cvSection.hidden = false;
    }
  } catch {
    // Popup stays usable for "Add to pipeline" even when the API is unreachable.
  }
} else if (webPage) {
  status.textContent = chrome.i18n.getMessage('popupTokenMissing');
}

cvSelect.addEventListener('change', async () => {
  if (cvSelect.value) {
    await chrome.storage.local.set({ cvProfileId: Number(cvSelect.value) });
  } else {
    await chrome.storage.local.remove('cvProfileId');
  }
});

let pending = false;

addBtn.addEventListener('click', async () => {
  if (!webPage || pending) {
    return;
  }
  pending = true;
  addBtn.disabled = true;
  fillBtn.disabled = true;
  try {
    await chrome.runtime.sendMessage({ type: 'add-to-pipeline', tabId: activeTab.id, url: activeTab.url, index: activeTab.index });
    window.close();
  } finally {
    pending = false;
    addBtn.disabled = false;
    fillBtn.disabled = false;
  }
});

fillBtn.addEventListener('click', async () => {
  if (!webPage || pending) {
    return;
  }
  pending = true;
  addBtn.disabled = true;
  fillBtn.disabled = true;
  try {
    await chrome.runtime.sendMessage({ type: 'fill-form', tabId: activeTab.id, url: activeTab.url, index: activeTab.index });
    window.close();
  } finally {
    pending = false;
    addBtn.disabled = false;
    fillBtn.disabled = false;
  }
});

optionsBtn.addEventListener('click', () => {
  chrome.runtime.openOptionsPage();
});
