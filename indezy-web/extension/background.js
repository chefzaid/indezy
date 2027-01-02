import { DEFAULT_BASE, addressOfForm, cvQuery, isWebPage, normalizeBase, parseContentDispositionFilename, resolveCvMimeType } from './links.js';
import { fillFields, valuesOf } from './fill.js';

const MENU_ID = 'indezy-add-link';
const FILL_ID = 'indezy-fill-form';

async function base() {
  const { base: saved } = await chrome.storage.sync.get('base');
  return normalizeBase(saved) ?? DEFAULT_BASE;
}

/** Reads the main visible text of the active tab so login-walled postings can prefill Indezy's form. */
async function capturePageText(tabId) {
  if (tabId == null || tabId < 0) {
    return '';
  }
  const [page] = await chrome.scripting.executeScript({
    target: { tabId },
    func: () => {
      const main = document.querySelector('main, article, [role="main"]');
      const bodyText = (main && main.innerText && main.innerText.trim().length >= 120)
        ? main.innerText
        : (document.body?.innerText ?? '');
      return `${document.title}\n${bodyText}`.slice(0, 20000);
    }
  }).catch(() => []);
  return page?.result ?? '';
}

/** Opens Indezy's form for the offer at {@code address}, next to the current tab; a page that is not one is ignored. */
async function openInIndezy(address, index, active = true, posting = '') {
  if (!isWebPage(address)) {
    return null;
  }
  return chrome.tabs.create({ url: addressOfForm(await base(), address, posting), index: index === undefined ? undefined : index + 1, active });
}

/** What the page says once filled, shown in the page itself: there is no other place an extension's worker can write. */
function tell(message) {
  document.querySelector('[data-indezy-note]')?.remove();
  const note = document.createElement('div');
  note.setAttribute('data-indezy-note', '');
  note.setAttribute('role', 'status');
  note.textContent = message;
  note.style.cssText = 'position:fixed;z-index:2147483647;bottom:16px;right:16px;max-width:360px;padding:12px 16px;border-radius:8px;' +
    'background:#1f2937;color:#fff;font:14px/1.4 system-ui,sans-serif;box-shadow:0 4px 12px rgba(0,0,0,.3)';
  document.body.appendChild(note);
  setTimeout(() => note.remove(), 8000);
}

/**
 * Fills the application form of the tab with the Indezy profile read with the token of the options, then opens Indezy's
 * form for the page so the application is kept in the pipeline; the form is never sent. The number of fields filled,
 * or null when nothing could be read.
 */
async function fillForm(tab) {
  if (tab?.id == null || tab.id < 0 || !isWebPage(tab?.url)) {
    return null;
  }
  const { token } = await chrome.storage.local.get('token');
  const say = message => chrome.scripting.executeScript({ target: { tabId: tab.id }, func: tell, args: [message] }).catch(() => {});
  if (!token) {
    await say(chrome.i18n.getMessage('fillNoToken'));
    return null;
  }
  let profile;
  try {
    const response = await fetch(`${await base()}/api/application-profile`, {
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' },
      signal: AbortSignal.timeout(8000)
    });
    if (!response.ok) {
      throw new Error(String(response.status));
    }
    profile = await response.json();
  } catch {
    await say(chrome.i18n.getMessage('fillFailed'));
    return null;
  }
  // The page's text, so that Indezy picks the CV profile closest to the posting when no CV file is kept.
  const pageText = await capturePageText(tab.id);
  const cv = await readCv(token, pageText);
  const results = await chrome.scripting.executeScript({ target: { tabId: tab.id, allFrames: true }, func: fillFields, args: [valuesOf(profile), cv] })
    .catch(() => chrome.scripting.executeScript({ target: { tabId: tab.id }, func: fillFields, args: [valuesOf(profile), cv] }).catch(() => []));
  const filled = (results ?? []).reduce((sum, frame) => sum + (frame?.result ?? 0), 0);
  await say(filled ? chrome.i18n.getMessage('fillDone', [String(filled)]) : chrome.i18n.getMessage('fillNothing'));
  if (filled) {
    await openInIndezy(tab.url, tab.index, false, pageText);
  }
  return filled;
}

/**
 * The CV the form takes (the kept CV when explicitly chosen, else the CV profile picked in the options, else the CV
 * profile closest to the posting, else the kept CV, else the dossier de compétences), Base64 for the page; null when it
 * cannot be read.
 */
async function readCv(token, posting) {
  try {
    const { cvProfileId, cvLayout, cvFormat } = await chrome.storage.local.get(['cvProfileId', 'cvLayout', 'cvFormat']);
    const response = await fetch(`${await base()}/api/application-profile/cv${cvQuery(posting, cvProfileId, cvLayout, cvFormat)}`,
      { headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(8000) });
    if (!response.ok) {
      return null;
    }
    const name = parseContentDispositionFilename(response.headers.get('Content-Disposition'));
    const contentType = resolveCvMimeType(response.headers.get('Content-Type'), name);
    if (!contentType) {
      return null;
    }
    const fallbackName = /opendocument/i.test(contentType)
      ? 'cv.odt'
      : /wordprocessingml/i.test(contentType)
        ? 'cv.docx'
        : /msword/i.test(contentType)
          ? 'cv.doc'
          : 'cv.pdf';
    const bytes = new Uint8Array(await response.arrayBuffer());
    if (!bytes.length) {
      return null;
    }
    let binary = '';
    for (let index = 0; index < bytes.length; index += 0x8000) {
      binary += String.fromCharCode(...bytes.subarray(index, index + 0x8000));
    }
    return { name: name ?? fallbackName, type: contentType, base64: btoa(binary) };
  } catch {
    return null;
  }
}

// Exposed for the end-to-end test, which cannot click the toolbar or a menu.
globalThis.openInIndezy = openInIndezy;
globalThis.fillForm = fillForm;

chrome.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.removeAll(() => {
    chrome.contextMenus.create({ id: MENU_ID, title: chrome.i18n.getMessage('menuLink'), contexts: ['link'] });
    chrome.contextMenus.create({ id: FILL_ID, title: chrome.i18n.getMessage('menuFill'), contexts: ['page', 'editable'] });
  });
});

chrome.runtime.onMessage.addListener((message, _sender, sendResponse) => {
  if (message?.type === 'add-to-pipeline') {
    capturePageText(message.tabId)
      .then(text => openInIndezy(message.url, message.index, true, text))
      .then(tab => sendResponse({ ok: Boolean(tab) }))
      .catch(() => sendResponse({ ok: false }));
    return true;
  }
  if (message?.type === 'fill-form') {
    fillForm({ id: message.tabId, url: message.url, index: message.index })
      .then(filled => sendResponse({ ok: filled !== null, filled }))
      .catch(() => sendResponse({ ok: false }));
    return true;
  }
  return false;
});

chrome.contextMenus.onClicked.addListener((info, tab) => {
  if (info.menuItemId === MENU_ID) {
    openInIndezy(info.linkUrl, tab?.index);
  } else if (info.menuItemId === FILL_ID && tab) {
    fillForm(tab);
  }
});
