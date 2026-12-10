import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockFeed } from './helpers/offer-feed';

const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice'];
const REVIEW = { fileName: 'Mon CV.docx', changes: [
  { number: 3, before: 'Développeur Java chez Banque Azur depuis 2019.', after: 'Développeur Java et Kafka chez Banque Azur depuis 2019.' },
  { number: 7, before: 'Refonte de la paie en microservices.', after: 'Refonte temps réel de la paie en microservices Kafka.' }] };

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`rewords the kept Word CV for a feed offer and downloads it, its layout kept (${language}, ${width}px)`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await mockFeed(page, language);
    await page.route('**/api/users/cv/info', route => route.fulfill({ json: { fileName: 'Mon CV.docx',
      contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', sizeBytes: 8, keptAt: '2026-11-20T10:00:00' } }));
    await page.route(/\/api\/ai\/offers\/1\/verdict/, route => route.fulfill({ status: 204, body: '' }));
    await page.route(/\/api\/users\/cv-profiles\/closest/, route => route.fulfill({ json: { id: 4, name: 'Backend Kafka', isDefault: true,
      language: 'FR', headline: null, summary: null, skills: null, missions: null, positions: null, updatedAt: null } }));
    let reviews = 0;
    await page.route('**/api/ai/kept-cv/offers/1/review', route => {
      reviews++;
      return route.fulfill({ json: REVIEW });
    });
    const written: unknown[] = [];
    await page.route('**/api/ai/kept-cv/docx', route => {
      written.push(route.request().postDataJSON());
      return route.fulfill({ body: 'PK', contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' });
    });

    await page.goto('/offers/1');
    await page.locator('[data-offer-pack] [data-dossier="offer"]').click();
    await page.locator('[data-dossier-kept-word]').click();
    await expect(page.locator('[data-kept-cv-paragraph]')).toHaveCount(2);
    expect(reviews).toBe(1);
    await expect(page.locator('[data-kept-cv-paragraph="3"] ins').first()).toContainText('Kafka');
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);

    // The second paragraph left as it is, the first edited.
    await page.locator('[data-kept-cv-keep="7"] input').uncheck();
    await page.locator('[data-kept-cv-text="3"]').fill('Développeur Java et Kafka chez Banque Azur depuis 2019, en temps réel.');
    const download = page.waitForEvent('download');
    await page.locator('[data-kept-cv-download]').click();
    expect((await download).suggestedFilename()).toBe('Mon CV-tailored.docx');
    expect(written).toEqual([{ paragraphs: [{ number: 3, before: 'Développeur Java chez Banque Azur depuis 2019.',
      text: 'Développeur Java et Kafka chez Banque Azur depuis 2019, en temps réel.' }] }]);
    await expect(page.locator('mat-dialog-container')).toHaveCount(0);
  });
}
