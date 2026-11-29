import { expect, test } from '@playwright/test';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { settleDialog } from './helpers/dialog';
import { wcagViolations } from './helpers/axe';

for (const language of ['en', 'fr'] as const) {
  test(`asks before leaving a form with what was typed, and leaves a saved or unchanged one at once (${language})`, async ({ page }) => {
    const en = language === 'en';
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);

    // Unchanged, the form is left at once.
    await page.goto('/projects/new');
    await page.locator('a[href="/dashboard"]').first().click();
    await expect(page).toHaveURL(/\/dashboard$/);

    await page.goto('/projects/new');
    await page.locator('input[formControlName="role"]').fill('Architecte Kafka');
    await page.locator('a[href="/dashboard"]').first().click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toContainText(en ? 'Leave without saving?' : 'Quitter sans enregistrer ?');
    await settleDialog(page);
    expect(await wcagViolations(page), 'unsaved changes dialog').toEqual([]);

    // Staying keeps the page and what was typed.
    await dialog.getByRole('button', { name: en ? 'Stay on the page' : 'Rester sur la page' }).click();
    await expect(page).toHaveURL(/\/projects\/new$/);
    await expect(page.locator('input[formControlName="role"]')).toHaveValue('Architecte Kafka');

    // Leaving goes where the link points.
    await page.locator('a[href="/dashboard"]').first().click();
    await page.getByRole('dialog').getByRole('button', { name: en ? 'Leave' : 'Quitter', exact: true }).click();
    await expect(page).toHaveURL(/\/dashboard$/);

    // The profile too: what was typed in it and not saved.
    await page.goto('/profile');
    await page.locator('input[formControlName="city"]').first().fill('Nantes');
    await page.locator('a[href="/dashboard"]').first().click();
    await expect(page.getByRole('dialog')).toContainText(en ? 'Leave without saving?' : 'Quitter sans enregistrer ?');
    await page.getByRole('dialog').getByRole('button', { name: en ? 'Stay on the page' : 'Rester sur la page' }).click();
    await expect(page).toHaveURL(/\/profile/);
  });
}
