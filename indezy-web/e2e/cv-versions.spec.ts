import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { settleDialog } from './helpers/dialog';

const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice'];
const wording = (headline: string | null) => ({ headline, summary: null, skills: [], missions: [], positions: [] });
const versions = [
  { id: 2, projectId: 42, label: 'ESN Beta', language: 'EN', createdAt: '2026-11-28T11:00:00', wording: wording('Kafka streaming lead') },
  { id: 1, projectId: 42, label: 'ESN Alpha', language: 'EN', createdAt: '2026-11-27T10:00:00', wording: wording('Lead Kafka') }
];
const review = (headline: string, mission: string) => ({ headline: { before: 'Lead Java', after: headline },
  summary: { before: 'Ten years of Java.', after: 'Ten years of Java.' }, skillsBefore: ['Java', 'Kafka'], skills: ['Java', 'Kafka'],
  missions: [{ number: 1, id: 42, title: 'Lead Kafka', before: 'Streams.', after: mission }], positions: [] });

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`compares two CV versions side by side and opens one in the review again (${language}, ${width}px)`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route(/\/api\/projects\/42\/cv-versions$/, route => route.fulfill({ json: versions }));
    await page.route(/\/api\/projects\/42\/cv-versions\/1\/review$/, route => route.fulfill({ json: review('Lead Kafka', 'Real-time streams.') }));
    await page.route(/\/api\/projects\/42\/cv-versions\/2\/review$/, route =>
      route.fulfill({ json: review('Kafka streaming lead', 'Real-time critical streams.') }));

    await page.goto('/projects/42');
    await expect(page.locator('[data-cv-version="2"]')).toContainText('ESN Beta');
    await page.locator('[data-cv-version-menu="2"]').click();
    await page.locator('[data-cv-version-compare]').click();
    const compare = page.getByRole('dialog');
    await expect(compare.locator('[data-cv-compare-row="headline"] ins').first()).toContainText('streaming');
    await expect(compare.locator('[data-cv-compare-row="mission-1"] ins')).toContainText('critical');
    await expect(compare.locator('[data-cv-compare-row="summary"]')).toHaveCount(0);
    await expect(compare.locator('[data-cv-compare-unchanged]')).toBeVisible();
    await settleDialog(page);
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    await compare.getByRole('button', { name: language === 'en' ? 'Close' : 'Fermer' }).click();
    await expect(page.locator('mat-dialog-container')).toHaveCount(0);

    // Opened in the review again: the version's wording against the profile as it is now, under its label.
    await page.locator('[data-cv-version-menu="1"]').click();
    await page.locator('[data-cv-version-restore]').click();
    await expect(page.locator('[data-ai-cv-review]')).toBeVisible();
    await expect(page.locator('[data-ai-cv-block="mission-1"] [data-ai-cv-diff] ins')).toContainText('Real-time');
    await expect(page.locator('[data-ai-cv-version-label]')).toHaveValue('ESN Alpha');
  });
}

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`renames a CV version in place (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route(/\/api\/projects\/42\/cv-versions$/, route => route.fulfill({ json: versions }));
    const renamed: unknown[] = [];
    await page.route(/\/api\/projects\/42\/cv-versions\/2\/label$/, route => {
      renamed.push({ method: route.request().method(), body: route.request().postDataJSON() });
      return route.fulfill({ json: { ...versions[0], label: 'ESN Gamma' } });
    });

    await page.goto('/projects/42');
    await page.locator('[data-cv-version-menu="2"]').click();
    await page.locator('[data-cv-version-rename]').click();
    const field = page.locator('[data-cv-version-label-input]');
    await expect(field).toHaveValue('ESN Beta');
    const audit = await new AxeBuilder({ page }).include('[data-cv-versions]').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    await field.fill('ESN Gamma');
    await field.press('Enter');
    await expect.poll(() => renamed).toEqual([{ method: 'PUT', body: { label: 'ESN Gamma' } }]);
    await expect(page.locator('[data-cv-version="2"] strong')).toHaveText('ESN Gamma');
    await expect(page.getByText(en ? 'CV version renamed' : 'Version du CV renommée')).toBeVisible();

    // Escape leaves the label as it was.
    await page.locator('[data-cv-version-menu="1"]').click();
    await page.locator('[data-cv-version-rename]').click();
    await page.locator('[data-cv-version-label-input]').press('Escape');
    await expect(page.locator('[data-cv-version-rename-form]')).toHaveCount(0);
    await expect(page.locator('[data-cv-version="1"] strong')).toHaveText('ESN Alpha');
  });

  test(`flags a CV version whose facts changed since it was kept, until marked as reviewed (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    let reviewed = false;
    const marked: string[] = [];
    await page.route(/\/api\/projects\/42\/cv-versions$/, route => route.fulfill({ json: [{ ...versions[0], changes: reviewed ? [] : [
      { kind: 'ITEM_CHANGED', label: 'Lead Kafka', fields: ['dates'] }, { kind: 'ITEM_ADDED', label: 'Architecte data', fields: [] }] }, versions[1]] }));
    await page.route(/\/api\/projects\/42\/cv-versions\/2\/reviewed$/, route => {
      marked.push(route.request().method());
      reviewed = true;
      return route.fulfill({ json: { ...versions[0], changes: [] } });
    });

    await page.goto('/projects/42');
    const flag = page.locator('[data-cv-version-review="2"]');
    await expect(flag).toContainText(en ? 'Lead Kafka: its dates changed' : 'Lead Kafka : modifié (dates)');
    await expect(flag).toContainText(en ? 'Architecte data was added since' : 'Architecte data a été ajouté depuis');
    await expect(page.locator('[data-cv-version-review="1"]')).toHaveCount(0);
    const audit = await new AxeBuilder({ page }).include('[data-cv-versions]').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);

    await page.locator('[data-cv-version-reviewed="2"]').click();
    await expect.poll(() => marked).toEqual(['PUT']);
    await expect(flag).toHaveCount(0);
  });
}

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`shares a CV version through a link of its own, listing its links only (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route(/\/api\/projects\/42\/cv-versions$/, route => route.fulfill({ json: versions }));
    const link = (id: number, extra: object) => ({ id, profileId: null, profileName: 'ESN Beta', recipient: 'Recruiter', layout: 'NAMED',
      createdAt: '2026-11-28T08:00:00', expiresAt: '2026-12-05T08:00:00Z', revokedAt: null, active: true, openCount: 3, downloadCount: 1,
      lastOpenedAt: null, versionId: 2, projectId: 42, ...extra });
    const shared: unknown[] = [];
    await page.route(/\/api\/users\/cv-shares$/, route => {
      if (route.request().method() === 'POST') {
        shared.push(route.request().postDataJSON());
        return route.fulfill({ status: 201, json: { token: 'e2e-version-token', share: link(9, { recipient: 'ESN Beta' }) } });
      }
      // Another version's link and a profile's are not this version's.
      return route.fulfill({ json: [link(5, {}), link(6, { versionId: 1, recipient: 'Other' }), link(7, { versionId: null, profileId: 3 })] });
    });

    await page.goto('/projects/42');
    // Each version says who it was shared with, and how often.
    await expect(page.locator('[data-cv-version-shared="2"]')).toContainText(en ? 'Shared by link with Recruiter' : 'Partagée par lien avec Recruiter');
    await expect(page.locator('[data-cv-version-shared="1"]')).toContainText('Other');
    const listAudit = await new AxeBuilder({ page }).include('[data-cv-versions]').withTags(WCAG).analyze();
    expect(listAudit.violations.map(violation => violation.id)).toEqual([]);
    await page.locator('[data-cv-version-menu="2"]').click();
    await page.locator('[data-cv-version-share]').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.locator('h2')).toContainText('ESN Beta');
    await expect(dialog.locator('[data-cv-share]')).toHaveCount(1);
    await expect(dialog.locator('[data-cv-share="5"]')).toContainText('Recruiter');
    await settleDialog(page);
    await dialog.locator('[data-cv-share-recipient]').fill('ESN Beta');
    await dialog.locator('[data-cv-share-create]').click();
    await expect(dialog.locator('[data-cv-share-url]')).toHaveValue(/\/shared-cv#e2e-version-token$/);
    await expect.poll(() => shared).toEqual([{ versionId: 2, recipient: 'ESN Beta', layout: 'NAMED', days: 7 }]);
    await settleDialog(page);
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    await dialog.getByRole('button', { name: en ? 'Close' : 'Fermer' }).click();
    await expect(dialog).toHaveCount(0);
  });
}
