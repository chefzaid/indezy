import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { settleDialog } from './helpers/dialog';

const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice'];

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`reads the kept CV again for what the profile lacks (${language}, ${width}px)`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/cv/info', route => route.fulfill({ json: { fileName: 'cv-alice.pdf', contentType: 'application/pdf',
      sizeBytes: 8, keptAt: '2026-11-23T10:00:00' } }));
    await page.route(/\/api\/users\/cv$/, route => route.fulfill({ body: '%PDF-1.7', contentType: 'application/pdf' }));
    const uploaded: string[] = [];
    await page.route('**/api/ai/profile-import', route => {
      uploaded.push(route.request().postDataBuffer()?.toString('latin1') ?? '');
      return route.fulfill({ json: { firstName: null, lastName: null, phone: null, city: null, position: null, company: null, bio: null,
        website: null, linkedin: null, github: null, languages: [], skills: [], certifications: [], education: [],
        positions: [{ employer: 'Banque X', title: 'Développeuse', startsOn: '2015-09', endsOn: '2022-12', description: 'Paie en Java.' }] } });
    });

    await page.goto('/profile');
    await page.locator('[data-cv-import]').click();
    const dialog = page.getByRole('dialog');
    await settleDialog(page);
    await dialog.locator('[data-cv-import-kept]').click();
    await expect(dialog.locator('[data-cv-import-position="Développeuse · Banque X"] input')).toBeChecked();
    await expect(dialog.locator('[data-cv-import-keep]')).toHaveCount(0);
    expect(uploaded[0]).toContain('filename="cv-alice.pdf"');
    await settleDialog(page);
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
  });
}
