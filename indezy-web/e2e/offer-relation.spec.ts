import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { offer } from './helpers/offer-feed';

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`marks the offers of a publisher worked with or under a non-solicitation clause (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route(/\/api\/offers(\?.*)?$/, route => route.fulfill({ json: { content: [
      offer(1, { company: 'Conseil X', relation: { workedWith: true } }),
      offer(2, { company: 'Airbus', relation: { workedWith: true, clauseEsn: 'Conseil X', clauseUntil: '2027-08-31' } }),
      offer(3, { company: 'Conseil Muet', relation: { workedWith: false, unanswered: 4, endClient: 'Airbus' } })
    ], page: 0, size: 20, totalElements: 3, totalPages: 1, distanceAvailable: false, matchAvailable: false } }));

    await page.goto('/offers');
    await expect(page.locator('[data-offer="1"] [data-offer-worked-with]')).toContainText(en ? 'Worked with' : 'Déjà travaillé avec');
    const clause = page.locator('[data-offer="2"] [data-offer-clause]');
    await expect(clause).toHaveAccessibleDescription(/Conseil X/);
    await expect(page.locator('[data-offer="3"] [data-offer-unanswered]')).toHaveAccessibleDescription(/4 messages/);
    await expect(page.locator('[data-offer="3"] [data-offer-worked-with]')).toHaveCount(0);
    await expect(page.locator('[data-offer="3"] [data-offer-end-client]')).toContainText('Airbus');
    const audit = await new AxeBuilder({ page }).include('[data-offer="2"]').include('[data-offer="3"]').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
  });
}
