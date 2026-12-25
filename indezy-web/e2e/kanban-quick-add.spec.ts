import { expect, test } from './fixtures';
import { wcagViolations } from './helpers/axe';
import { settleDialog } from './helpers/dialog';
import { emptyDashboardStats, mockWorkspaceSession } from './helpers/workspace';

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`adds an opportunity straight into a column of the board (${language}, ${width}px)`, async ({ page }) => {
    test.setTimeout(60_000);
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language } }));
    await page.route('**/api/users/profile', route => route.fulfill({ json: { id: 1, skills: [] } }));
    await page.route('**/api/seasons/by-freelance/1', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/by-freelance/1', route => route.fulfill({ json: [] }));
    await page.route('**/api/sources/by-freelance/1', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/stats/dashboard/1*', route => route.fulfill({ json: emptyDashboardStats }));
    await page.route('**/api/clients/by-freelance/1', route => route.fulfill({ json: [{ id: 3, companyName: 'Acme' }] }));
    const columnOrder = ['CONTACT', 'INTERVIEW', 'OFFER', 'LOST', 'WITHDRAWN', 'WON'];
    const cards: Record<string, unknown>[] = [];
    await page.route('**/api/projects/kanban/1*', route => route.fulfill({ json: {
      inactivityDays: 14, columnOrder,
      columns: Object.fromEntries(columnOrder.map(status => [status, cards.filter(card => card.status === status)]))
    } }));
    const created: Record<string, unknown>[] = [];
    await page.route(/\/api\/projects$/, async route => {
      const body = route.request().postDataJSON();
      created.push(body);
      cards.push({ projectId: 50, role: body.role, status: body.status, clientName: 'Acme', totalSteps: 0, completedSteps: 0, failedSteps: 0 });
      await route.fulfill({ status: 201, json: { id: 50, ...body } });
    });

    await page.goto('/dashboard');
    await page.getByRole('radio', { name: /Kanban/ }).click();
    await page.locator('.kanban-column', { has: page.locator('[data-column-title="INTERVIEW"]') }).locator('.quick-add-btn').click();
    const dialog = page.getByRole('dialog');
    await settleDialog(page);
    await expect(dialog.getByRole('heading')).toContainText(en ? 'New opportunity' : 'Nouvelle opportunité');
    // The daily rate reads in the page's language.
    await expect(dialog.locator('.mat-mdc-form-field-text-suffix')).toHaveText(en ? '€/day' : '€/jour');
    expect(await wcagViolations(page), 'quick add').toEqual([]);

    const add = dialog.getByRole('button', { name: en ? 'Add' : 'Ajouter' });
    await expect(add).toBeDisabled();
    await dialog.getByRole('textbox', { name: en ? 'Role' : 'Poste' }).fill('Lead Kafka');
    await dialog.getByRole('combobox', { name: 'Client' }).click();
    await page.getByRole('option', { name: 'Acme' }).click();
    await dialog.getByRole('spinbutton').fill('700');
    await add.click();

    await expect.poll(() => created).toEqual([expect.objectContaining({ role: 'Lead Kafka', clientId: 3, dailyRate: 700,
      status: 'INTERVIEW', freelanceId: 1 })]);
    await expect(dialog).toBeHidden();
    await expect(page.locator('.kanban-column', { has: page.locator('[data-column-title="INTERVIEW"]') })).toContainText('Lead Kafka');
  });
}
