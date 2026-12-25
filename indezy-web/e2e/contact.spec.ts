import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { darkThemeChosen } from './helpers/workspace';

const AUDIT = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice'];

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`writes to the Indezy team without an account, from the footer's Contact (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    if (!en) {
      await darkThemeChosen(page);
    }
    await page.setViewportSize({ width, height: 900 });
    await page.addInitScript(lang => localStorage.setItem('indezy-lang', lang), language);
    const sent: Record<string, unknown>[] = [];
    await page.route('**/api/public/support/requests', route => {
      sent.push(route.request().postDataJSON());
      return route.fulfill(sent.length > 1 ? { status: 429, headers: { 'Retry-After': '3600' }, body: '' } : { status: 204, body: '' });
    });

    await page.goto('/legal/privacy');
    await page.locator('[data-footer-link="contact"]').click();
    await expect(page).toHaveURL(/\/contact$/);
    await expect(page.locator('[data-contact-address]')).toHaveAttribute('href', 'mailto:contact@swirlit.dev');
    const audit = await new AxeBuilder({ page }).include('.contact-page').withTags(AUDIT).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);

    // Nothing goes until the address has a domain.
    await page.locator('[data-contact-email]').fill('lea@example');
    await page.locator('[data-contact-subject]').fill(en ? 'Teams pricing' : 'Tarif équipe');
    await page.locator('[data-contact-description]').fill(en ? 'Do you have a plan for five freelancers?' : 'Une offre pour cinq freelances ?');
    await page.locator('[data-contact-send]').click();
    await expect(page.locator('mat-error')).toContainText(en ? 'Enter a valid email address' : 'Saisissez une adresse e-mail valide');
    expect(sent).toHaveLength(0);

    await page.locator('[data-contact-email]').fill('lea@example.org');
    await page.locator('[data-contact-send]').click();
    await expect(page.locator('[data-contact-sent]')).toContainText('lea@example.org');
    expect(sent[0]).toEqual({ email: 'lea@example.org', kind: 'QUESTION', subject: en ? 'Teams pricing' : 'Tarif équipe',
      description: en ? 'Do you have a plan for five freelancers?' : 'Une offre pour cinq freelances ?', language: en ? 'EN' : 'FR',
      website: null });

    // Past three an hour, the page says so and offers the address.
    await page.locator('[data-contact-again]').click();
    await expect(page.locator('[data-contact-email]')).toHaveValue('lea@example.org');
    await page.locator('[data-contact-subject]').fill('Again');
    await page.locator('[data-contact-description]').fill('?');
    await page.locator('[data-contact-send]').click();
    await expect(page.locator('[data-contact-error]')).toContainText(en ? 'Too many messages right now' : 'Trop de messages pour le moment');
  });
}
