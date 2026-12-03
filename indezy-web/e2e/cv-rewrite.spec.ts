import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { settleDialog } from './helpers/dialog';

for (const language of ['en', 'fr']) {
  test(`rewrites the whole CV with AI, then downloads and applies the blocks kept (${language})`, async ({ page }) => {
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    const asked: unknown[] = [];
    await page.route('**/api/ai/cv/rewrite', route => {
      asked.push(route.request().postDataJSON());
      return route.fulfill({ json: {
        headline: { before: 'Développeur Java', after: 'Lead Java / Kafka' },
        summary: { before: 'Dix ans de Java.', after: 'Expert Java et Kafka, dix ans de SI bancaires.' },
        skillsBefore: ['Java', 'Kafka'], skills: ['Kafka', 'Java'],
        missions: [{ number: 1, id: 42, title: 'Lead Java', before: 'Migration vers Kafka.', after: 'Migration du SI vers Kafka.' }],
        positions: [{ number: 1, id: 70, title: 'Développeur', before: 'Paie en Java.', after: 'Logiciel de paie en Java.' }]
      } });
    });
    const pdf: { search: string; body: unknown }[] = [];
    await page.route('**/api/ai/cv/pdf?*', route => {
      pdf.push({ search: new URL(route.request().url()).search, body: route.request().postDataJSON() });
      return route.fulfill({ body: '%PDF-1.7', contentType: 'application/pdf' });
    });
    const approved: unknown[] = [];
    await page.route('**/api/ai/cv/profile', route => {
      approved.push(route.request().postDataJSON());
      return route.fulfill({ status: 204 });
    });

    await page.route('**/api/users/cv/info', route => route.fulfill({ json: { fileName: 'cv-alice.pdf', contentType: 'application/pdf',
      sizeBytes: 9, keptAt: '2026-11-28T10:00:00' } }));
    await page.goto('/profile');
    await page.locator('[data-ai-cv-open]').click();
    await page.locator('[data-ai-cv-positioning]').fill('Lead Java, Kafka');
    await page.locator('[data-ai-cv-from-file] input').check();
    await page.locator('[data-ai-cv-rewrite]').click();
    await expect(page.locator('[data-ai-cv-review]')).toBeVisible();
    await expect.poll(() => asked).toEqual([{ positioning: 'Lead Java, Kafka', style: 'IMPACT', language: 'FR', fromFile: true }]);
    await settleDialog(page);
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);

    await page.locator('[data-ai-cv-keep="summary"] input').uncheck();
    await page.locator('[data-ai-cv-text="headline"]').fill('Staff Java');
    await page.locator('[data-ai-cv-download]').click();
    const download = page.waitForEvent('download');
    await page.locator('[data-ai-cv-pdf="ANONYMOUS"]').click();
    expect((await download).suggestedFilename()).toBe('dossier-competences-anonymous.pdf');
    await expect.poll(() => pdf).toEqual([{ search: '?layout=ANONYMOUS&language=FR', body: { headline: 'Staff Java', summary: null, skills: ['Kafka', 'Java'],
      missions: [{ number: 1, description: 'Migration du SI vers Kafka.' }], positions: [{ number: 1, description: 'Logiciel de paie en Java.' }] } }]);

    await page.locator('[data-ai-cv-download]').click();
    const word = page.waitForEvent('download');
    await page.locator('[data-ai-cv-docx="NAMED"]').click();
    expect((await word).suggestedFilename()).toBe('dossier-competences.docx');
    expect(pdf[1].search).toBe('?layout=NAMED&language=FR&format=DOCX');

    // The review kept as a CV profile, named after the positioning.
    const saved: Record<string, unknown>[] = [];
    await page.route(/\/api\/users\/cv-profiles$/, route => {
      if (route.request().method() === 'POST') {
        saved.push(route.request().postDataJSON());
        return route.fulfill({ status: 201, json: { id: 9, name: 'Lead Java, Kafka', isDefault: true } });
      }
      return route.fulfill({ json: [] });
    });
    await expect(page.locator('[data-ai-cv-profile-name]')).toHaveValue('Lead Java, Kafka');
    await page.locator('[data-ai-cv-save-profile]').click();
    await expect.poll(() => saved.length).toBe(1);
    expect(saved[0]).toEqual(expect.objectContaining({ name: 'Lead Java, Kafka', headline: 'Staff Java', summary: null,
      missions: [{ id: 42, text: 'Migration du SI vers Kafka.' }], positions: [{ id: 70, text: 'Logiciel de paie en Java.' }] }));

    await page.locator('[data-ai-cv-approve]').click();
    await expect(page.locator('mat-dialog-container')).toHaveCount(0);
    await expect.poll(() => approved).toEqual([{ headline: 'Staff Java', summary: null, positions: [{ id: 70, description: 'Logiciel de paie en Java.' }] }]);
  });
}
