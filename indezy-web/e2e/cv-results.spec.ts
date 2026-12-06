import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice'];

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`ranks the CV profiles by the answers their emails got (${language}, ${width}px)`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    const asked: string[] = [];
    await page.route('**/api/users/cv-profiles/results?*', route => {
      const months = new URL(route.request().url()).searchParams.get('months') ?? '';
      asked.push(months);
      return route.fulfill({ json: months === '6' ? [
        { profileId: 4, name: 'Backend Kafka', sent: 8, contacts: 8, answered: 3, opportunities: 2, interviews: 1, won: 1, wonRate: 650,
          enough: true },
        { profileId: 5, name: 'Front Angular', sent: 2, contacts: 2, answered: 0, opportunities: 0, interviews: 0, won: 0, enough: false },
        { profileId: 6, name: 'Data', sent: 0, contacts: 0, answered: 0, applications: 2, opportunities: 2, interviews: 1, won: 1, wonRate: 700,
          enough: false },
        { profileId: null, name: 'For Acme', sent: 1, contacts: 1, answered: 1, applications: 0, opportunities: 1, interviews: 0, won: 0,
          enough: false, versionId: 9, projectId: 42 }] : [] });
    });

    await page.goto('/dashboard');
    const card = page.locator('[data-cv-results]');
    await expect(card.locator('[data-cv-result="4"]')).toContainText(en(language) ? '8 sent · 38% answered' : '8 envoyés · 38 % de réponses');
    await expect(card.locator('[data-cv-result="4"] [data-cv-result-rate]')).toContainText(en(language) ? 'won at 650 €/day' : 'gagnées à 650 €/j');
    await expect(card.locator('[data-cv-result="5"]')).toContainText(en(language) ? 'too few to compare' : 'trop peu pour comparer');
    // Sent with applications only: what they came to.
    await expect(card.locator('[data-cv-result="6"]')).toContainText(en(language) ? '2 applications · 1 calls · 1 won' : '2 candidatures · 1 entretiens · 1 gagnées');
    // An opportunity's CV version on its own line, linking to the opportunity.
    const version = card.locator('[data-cv-result-version="9"]');
    await expect(version).toContainText('For Acme');
    await expect(version.getByRole('link', { name: en(language) ? 'tailored version, see the opportunity' : 'version adaptée, voir l\'opportunité' }))
      .toHaveAttribute('href', '/projects/42');
    await card.scrollIntoViewIfNeeded();
    const audit = await new AxeBuilder({ page }).include('[data-cv-results]').withTags(WCAG).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    await card.getByRole('radio', { name: en(language) ? '12 months' : '12 mois' }).click();
    await expect(card.locator('[data-cv-results-none]')).toBeVisible();
    await expect.poll(() => asked).toEqual(['6', '12']);
  });
}

function en(language: string): boolean {
  return language === 'en';
}
