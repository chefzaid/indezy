import { expect, test } from './fixtures';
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
    await expect(page.getByRole('dialog')).toHaveCount(0);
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

    // The billing identity too, changed in its tab and not saved.
    await page.route('**/api/users/billing', route => route.fulfill({ json: { legalName: 'Workspace Test', vatExempt: true, vatRate: 20,
      paymentTermDays: 30, invoicePrefix: 'F', complete: false } }));
    await page.goto('/profile');
    await page.getByRole('tab', { name: en ? 'Billing' : 'Facturation' }).click();
    const legalName = page.locator('[data-billing]').getByLabel(en ? 'Legal name' : 'Dénomination');
    await expect(legalName).toHaveValue('Workspace Test');
    await legalName.fill('Workspace Conseil');
    await page.locator('a[href="/dashboard"]').first().click();
    await expect(page.getByRole('dialog')).toContainText(en ? 'Leave without saving?' : 'Quitter sans enregistrer ?');
    await page.getByRole('dialog').getByRole('button', { name: en ? 'Leave' : 'Quitter', exact: true }).click();
    await expect(page).toHaveURL(/\/dashboard$/);
  });

  test(`asks before a click beside a dialog loses what was typed in it, and closes an untouched one at once (${language})`, async ({ page }) => {
    const en = language === 'en';
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.goto('/expenses');
    const expense = page.locator('mat-dialog-container').filter({ has: page.locator('[data-expense-amount]') });

    // Untouched, Escape closes it at once.
    await page.locator('[data-new-expense]').click();
    await settleDialog(page);
    await page.keyboard.press('Escape');
    await expect(expense).toHaveCount(0);

    // Typed in, a click beside it asks first; staying keeps what was typed.
    await page.locator('[data-new-expense]').click();
    await settleDialog(page);
    await page.locator('[data-expense-notes]').fill('Train Paris-Lyon');
    await page.locator('.cdk-overlay-backdrop').first().click({ position: { x: 5, y: 5 } });
    const question = page.getByRole('dialog').filter({ hasText: en ? 'Leave without saving?' : 'Quitter sans enregistrer ?' });
    await expect(question).toBeVisible();
    await question.getByRole('button', { name: en ? 'Stay on the page' : 'Rester sur la page' }).click();
    await expect(page.locator('[data-expense-notes]')).toHaveValue('Train Paris-Lyon');

    await expect(question).toHaveCount(0);
    await page.keyboard.press('Escape');
    await expect(question).toBeVisible();
    await question.getByRole('button', { name: en ? 'Leave' : 'Quitter', exact: true }).click();
    await expect(expense).toHaveCount(0);
    await expect(question).toHaveCount(0);

    // A save that failed opens it again with what was written: a click beside it asks too.
    await page.route(/\/api\/expenses(\?year=\d+)?$/, route => route.request().method() === 'POST'
      ? route.fulfill({ status: 500, json: { message: 'down' } }) : route.fallback());
    await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language, inactivityDays: 14,
      vehicleHorsepower: 5, vehicleElectric: false } }));
    await page.locator('[data-new-expense]').click();
    await settleDialog(page);
    // A mileage allowance, saved without a receipt, by its distance with the profile's car.
    await page.locator('[data-expense-category]').click();
    await page.getByRole('option', { name: en ? 'Mileage allowances' : 'Indemnités kilométriques', exact: true }).click();
    await page.locator('[data-expense-notes]').fill('Train Paris-Lyon');
    await page.locator('[data-expense-distance]').fill('120');
    await page.locator('[data-save-expense]').click();
    await expect(page.locator('[data-expense-notes]')).toHaveValue('Train Paris-Lyon');
    await settleDialog(page);
    await page.locator('.cdk-overlay-backdrop').first().click({ position: { x: 5, y: 5 } });
    await expect(question).toBeVisible();
  });
}
