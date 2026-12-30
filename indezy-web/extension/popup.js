import { DEFAULT_BASE, isWebPage, normalizeBase } from './links.js';
import { buildGlassdoorImportUrl, isGlassdoorUrl, parseGlassdoorSnapshot } from './glassdoor.js';

for (const element of document.querySelectorAll('[data-i18n]')) {
  element.textContent = chrome.i18n.getMessage(element.dataset.i18n);
}
document.documentElement.lang = chrome.i18n.getUILanguage();

const addBtn = document.getElementById('add-btn');
const fillBtn = document.getElementById('fill-btn');
const glassdoorBtn = document.getElementById('glassdoor-btn');
const optionsBtn = document.getElementById('options-btn');
const cvSection = document.getElementById('cv-section');
const cvSelect = document.getElementById('cv-profile');
const cvLayoutSelect = document.getElementById('cv-layout');
const cvFormatSelect = document.getElementById('cv-format');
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
const { token, cvProfileId, cvLayout, cvFormat } = await chrome.storage.local.get(['token', 'cvProfileId', 'cvLayout', 'cvFormat']);
cvLayoutSelect.value = cvLayout === 'ANONYMOUS' ? 'ANONYMOUS' : 'NAMED';
cvFormatSelect.value = cvFormat === 'DOCX' ? 'DOCX' : 'PDF';

if (token) {
  try {
    const response = await fetch(`${baseUrl}/api/application-profile/cv-profiles`, {
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' }
    });
    if (response.ok) {
      for (const profile of await response.json()) {
        cvSelect.add(new Option(chrome.i18n.getMessage('optionsCvLanguage', [profile.name, profile.language]), String(profile.id)));
      }
      const savedChoice = cvProfileId === 'kept' ? 'kept' : String(cvProfileId ?? '');
      cvSelect.value = [...cvSelect.options].some(option => option.value === savedChoice) ? savedChoice : '';
      cvSection.hidden = false;
    }
  } catch {
    // Popup stays usable for "Add to pipeline" even when the API is unreachable.
  }
} else {
  fillBtn.disabled = true;
  if (webPage) {
    status.textContent = chrome.i18n.getMessage('popupTokenMissing');
  }
}

cvSelect.addEventListener('change', async () => {
  if (cvSelect.value === 'kept') {
    await chrome.storage.local.set({ cvProfileId: 'kept' });
  } else if (cvSelect.value) {
    await chrome.storage.local.set({ cvProfileId: Number(cvSelect.value) });
  } else {
    await chrome.storage.local.remove('cvProfileId');
  }
});

cvLayoutSelect.addEventListener('change', async () => {
  await chrome.storage.local.set({ cvLayout: cvLayoutSelect.value });
});

cvFormatSelect.addEventListener('change', async () => {
  await chrome.storage.local.set({ cvFormat: cvFormatSelect.value });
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
    fillBtn.disabled = !token;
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

if (glassdoorBtn && isGlassdoorUrl(activeTab?.url)) {
  glassdoorBtn.hidden = false;
  glassdoorBtn.addEventListener('click', async () => {
    if (pending) {
      return;
    }
    pending = true;
    glassdoorBtn.disabled = true;
    try {
      const [{ result }] = await chrome.scripting.executeScript({
        target: { tabId: activeTab.id },
        func: () => ({ title: document.title, text: document.body?.innerText?.slice(0, 15000) ?? '' })
      });
      const snapshot = parseGlassdoorSnapshot({ title: result?.title, text: result?.text, url: activeTab.url });
      if (!snapshot) {
        status.textContent = chrome.i18n.getMessage('popupGlassdoorNotFound');
        return;
      }
      await chrome.tabs.create({ url: buildGlassdoorImportUrl(baseUrl, snapshot), index: activeTab.index + 1 });
      window.close();
    } catch {
      status.textContent = chrome.i18n.getMessage('popupGlassdoorNotFound');
    } finally {
      pending = false;
      glassdoorBtn.disabled = false;
    }
  });
}
