import { DEFAULT_BASE, isWebPage, normalizeBase } from './links.js';
import { buildGlassdoorImportUrl, isGlassdoorUrl, mergeGlassdoorSnapshots, parseGlassdoorSnapshot } from './glassdoor.js';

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
const webPage = activeTab?.id != null && activeTab.id >= 0 && isWebPage(activeTab?.url);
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

let tokenValid = Boolean(token);
const syncCvOptions = () => {
  const kept = cvSelect.value === 'kept';
  cvLayoutSelect.disabled = kept;
  cvFormatSelect.disabled = kept;
};

cvSelect.addEventListener('change', async () => {
  syncCvOptions();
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
const setBusy = busy => {
  pending = busy;
  addBtn.disabled = busy || !webPage;
  fillBtn.disabled = busy || !webPage || !tokenValid;
  if (glassdoorBtn) {
    glassdoorBtn.disabled = busy;
  }
};

addBtn.addEventListener('click', async () => {
  if (!webPage || pending) {
    return;
  }
  setBusy(true);
  try {
    const res = await chrome.runtime.sendMessage({ type: 'add-to-pipeline', tabId: activeTab.id, url: activeTab.url, index: activeTab.index });
    if (!res?.ok) {
      status.textContent = chrome.i18n.getMessage('addFailed');
      return;
    }
    window.close();
  } catch {
    status.textContent = chrome.i18n.getMessage('addFailed');
  } finally {
    setBusy(false);
  }
});

fillBtn.addEventListener('click', async () => {
  if (!webPage || pending || !tokenValid) {
    return;
  }
  setBusy(true);
  try {
    const res = await chrome.runtime.sendMessage({ type: 'fill-form', tabId: activeTab.id, url: activeTab.url, index: activeTab.index });
    if (!res?.ok) {
      status.textContent = chrome.i18n.getMessage('fillFailed');
      return;
    }
    window.close();
  } catch {
    status.textContent = chrome.i18n.getMessage('fillFailed');
  } finally {
    setBusy(false);
  }
});

optionsBtn.addEventListener('click', () => {
  chrome.runtime.openOptionsPage();
});

if (glassdoorBtn && webPage && isGlassdoorUrl(activeTab.url)) {
  glassdoorBtn.hidden = false;
  glassdoorBtn.addEventListener('click', async () => {
    if (pending) {
      return;
    }
    setBusy(true);
    try {
      const [frame] = await chrome.scripting.executeScript({
        target: { tabId: activeTab.id },
        func: () => {
          const mainText = (document.querySelector('main, [role="main"]')?.innerText?.trim() ?? '').slice(0, 30000);
          const bodyText = (document.body?.innerText ?? '').slice(0, 30000);
          return { title: document.title, mainText, bodyText };
        }
      });
      const result = frame?.result;
      const mainSnapshot = result?.mainText
        ? parseGlassdoorSnapshot({ title: result?.title, text: result.mainText, url: activeTab.url })
        : null;
      const bodySnapshot = result?.bodyText
        ? parseGlassdoorSnapshot({ title: result?.title, text: result.bodyText, url: activeTab.url })
        : null;
      const snapshot = mergeGlassdoorSnapshots(mainSnapshot, bodySnapshot);
      if (!snapshot) {
        status.textContent = chrome.i18n.getMessage('popupGlassdoorNotFound');
        return;
      }
      await chrome.tabs.create({
        url: buildGlassdoorImportUrl(baseUrl, snapshot),
        index: activeTab.index === undefined ? undefined : activeTab.index + 1
      });
      window.close();
    } catch {
      status.textContent = chrome.i18n.getMessage('popupGlassdoorNotFound');
    } finally {
      setBusy(false);
    }
  });
}

if (token) {
  try {
    const response = await fetch(`${baseUrl}/api/application-profile/cv-profiles`, {
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' },
      signal: AbortSignal.timeout(8000)
    });
    if (response.ok) {
      const profiles = await response.json();
      if (Array.isArray(profiles)) {
        for (const profile of profiles) {
          cvSelect.add(new Option(chrome.i18n.getMessage('optionsCvLanguage', [profile.name, profile.language]), String(profile.id)));
        }
        const savedChoice = cvProfileId === 'kept' ? 'kept' : String(cvProfileId ?? '');
        const hasSaved = [...cvSelect.options].some(option => option.value === savedChoice);
        cvSelect.value = hasSaved ? savedChoice : '';
        if (!hasSaved && cvProfileId !== undefined && cvProfileId !== null && cvProfileId !== '' && cvProfileId !== 'kept') {
          await chrome.storage.local.remove('cvProfileId');
        }
        syncCvOptions();
        cvSection.hidden = false;
      }
    } else if (response.status === 401 || response.status === 403) {
      tokenValid = false;
      fillBtn.disabled = true;
      if (webPage) {
        status.textContent = chrome.i18n.getMessage('optionsTestInvalidToken');
      }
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
