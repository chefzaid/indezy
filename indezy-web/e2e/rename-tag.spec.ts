import { expect, test } from './fixtures';
import { wcagViolations } from './helpers/axe';
import { settleDialog } from './helpers/dialog';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`renames one of an opportunity's skill tags across the projects, one skill at a time (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language, inactivityDays: 14 } }));
    let techStack = 'Java, Kafka';
    await page.route('**/api/projects/42', route => route.fulfill({ json: { id: 42, role: 'Java developer', status: 'CONTACT', clientId: 3,
      clientName: 'Acme', dailyRate: 650, freelanceId: 1, techStack } }));
    const renames: unknown[] = [];
    await page.route('**/api/projects/by-freelance/1/tags/rename', route => {
      const body = route.request().postDataJSON();
      renames.push(body);
      techStack = 'Java, Apache Kafka';
      return route.fulfill({ json: 3 });
    });

    await page.goto('/projects/42');
    await page.locator('.skill-rename-btn').click();
    const dialog = page.getByRole('dialog');
    await settleDialog(page);
    await expect(dialog.getByRole('heading')).toHaveText(en ? 'Rename skill tag' : 'Renommer une compétence');
    expect(await wcagViolations(page), 'rename tag').toEqual([]);

    const rename = dialog.getByRole('button', { name: en ? 'Rename' : 'Renommer' });
    await expect(rename).toBeDisabled();
    await dialog.getByRole('combobox').click();
    await page.getByRole('option', { name: 'Kafka', exact: true }).click();
    // A comma would make two skills: refused until the name is one.
    const to = dialog.getByRole('textbox', { name: en ? 'New name' : 'Nouveau nom' });
    await to.fill('Apache Kafka, Kafka Streams');
    await expect(dialog.locator('[data-rename-two-skills]')).toBeVisible();
    await expect(rename).toBeDisabled();
    await to.fill('Apache Kafka');
    await expect(dialog.locator('[data-rename-two-skills]')).toBeHidden();
    await rename.click();

    await expect.poll(() => renames).toEqual([{ from: 'Kafka', to: 'Apache Kafka' }]);
    await expect(dialog).toBeHidden();
    await expect(page.getByText(en ? 'Tag renamed on 3 project(s)' : 'Tag renommé sur 3 projet(s)')).toBeVisible();
    await expect(page.locator('.skill-tags mat-chip')).toHaveText(['Java', 'Apache Kafka']);
  });
}
