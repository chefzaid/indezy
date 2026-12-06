import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { settleDialog } from './helpers/dialog';

const today = new Date();
const year = today.getFullYear();
const month = today.getMonth();
const day = (dayOfMonth: number) => `${year}-${String(month + 1).padStart(2, '0')}-${String(dayOfMonth).padStart(2, '0')}`;
const months = (total: number) => Array.from({ length: 12 }, (_, index) => index === month ? total : 0);

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`records an expense of the month shown and says what it costs under the status (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    let expenses: Record<string, unknown>[] = [{ id: 1, spentOn: day(1), label: 'Laptop', category: 'EQUIPMENT', amount: 1200,
      vat: 200, vatRate: 20, projectId: null, projectRole: null, notes: null, receipt: null,
      rebillable: false, invoiceId: null }];
    const created: unknown[] = [];
    const summary = () => {
      const total = expenses.reduce((sum, expense) => sum + (expense['amount'] as number), 0);
      const vat = expenses.reduce((sum, expense) => sum + (expense['vat'] as number), 0);
      return { year, legalForm: 'SASU', treatment: 'DEDUCTIBLE', total, vat, deductible: total - vat, netCost: (total - vat) * 0.6,
        reversionRate: 60, months: months(total), byCategory: Object.fromEntries(expenses.map(expense => [expense['category'], expense['amount']])),
        rebilled: 0 };
    };
    await page.route(/\/api\/expenses\/summary\/\d+$/, route => route.fulfill({ json: summary() }));
    const billet = { id: 9, fileName: 'billet.pdf', contentType: 'application/pdf', sizeBytes: 8 };
    await page.route('**/api/expenses/receipts', route => route.fulfill({ status: 201, json: billet }));
    await page.route('**/api/expenses/receipts/9/content', route => route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.4' }));
    // Without AI, the receipt is not read.
    await page.route('**/api/expenses/receipts/9/reading', route => route.fulfill({ status: 409, json: { message: 'AI is not set up' } }));
    await page.route(/\/api\/expenses(\?year=\d+)?$/, route => {
      if (route.request().method() === 'GET') {
        return route.fulfill({ json: expenses });
      }
      const body = route.request().postDataJSON();
      created.push(body);
      const expense = { id: 2, ...body, vat: body.vat ?? 0, projectRole: null, receipt: body.receiptId === 9 ? billet : null,
        invoiceId: null };
      expenses = [expense, ...expenses];
      return route.fulfill({ status: 201, json: expense });
    });

    await page.goto('/expenses');
    await expect(page.locator('[data-expense="1"]')).toContainText(en ? 'Laptop' : 'Laptop');
    // Written before receipts were asked, it holds none.
    await expect(page.locator('[data-expense="1"] [data-expense-no-receipt]')).toHaveText(en ? 'no receipt' : 'sans justificatif');
    await expect(page.locator('[data-expense-net-cost]')).toContainText(en ? '600.00' : '600,00');
    await expect(page.locator('[data-expense-treatment="DEDUCTIBLE"]')).toContainText(en ? 'lower your taxable profit' : 'réduisent votre bénéfice');
    // Nothing rebilled to a client: nothing said about it.
    await expect(page.locator('[data-expense-rebilled-total]')).toHaveCount(0);

    await page.locator('[data-new-expense]').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: en ? 'New expense report' : 'Nouvelle note de frais' })).toBeVisible();
    await expect(dialog.locator('input[type="date"]')).toHaveValue(today.toLocaleDateString('sv'));
    await dialog.locator('input[type="date"]').fill(day(1));
    // The receipt comes first, and is asked for before saving.
    await settleDialog(page);
    await dialog.locator('[data-save-expense]').click();
    await expect(dialog.locator('[data-expense-receipt-missing]')).toHaveText(en ? 'Add this expense\'s receipt or invoice.'
      : 'Ajoutez le ticket ou la facture de ce frais.');
    await dialog.locator('[data-expense-receipt-input]').setInputFiles({ name: 'billet.pdf', mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4') });
    await expect(dialog.locator('[data-expense-receipt-name]')).toHaveText('billet.pdf');
    await expect(dialog.locator('[data-expense-receipt-missing]')).toHaveCount(0);
    // The categories come by group, none picked beforehand.
    await dialog.locator('[data-expense-category]').click();
    await expect(page.getByRole('group', { name: en ? 'Transport' : 'Transport' })).toBeVisible();
    await page.getByRole('option', { name: en ? 'Train' : 'Train', exact: true }).click();
    await dialog.locator('[data-expense-amount]').fill('120');
    // A train ticket's usual rate, 10%, and the VAT it computes; or the VAT typed, never more than the amount.
    await expect(dialog.locator('[data-expense-vat-rate]')).toContainText(en ? '10%' : '10 %');
    await expect(dialog.locator('[data-expense-vat]')).toHaveValue('10.91');
    await dialog.locator('[data-expense-vat-rate]').click();
    await page.getByRole('option', { name: en ? 'Several rates or other' : 'Plusieurs taux ou autre' }).click();
    // The list closed before it is opened again.
    await expect(page.getByRole('listbox')).toHaveCount(0);
    await dialog.locator('[data-expense-vat]').fill('200');
    await expect(dialog.locator('[data-vat-too-high]')).toBeVisible();
    await dialog.locator('[data-expense-vat-rate]').click();
    await page.getByRole('option', { name: en ? '10%' : '10 %', exact: true }).click();
    await expect(dialog.locator('[data-vat-too-high]')).toHaveCount(0);
    await expect(dialog.locator('[data-expense-vat]')).toHaveValue('10.91');
    await settleDialog(page);
    // The labels show whole: the date's, floating on its border, inside the scrolling content, and the VAT's hint
    // above the mission field rather than over it.
    const content = await dialog.locator('mat-dialog-content').boundingBox();
    const dateLabel = await dialog.locator('mat-form-field').first().locator('mat-label').boundingBox();
    expect(dateLabel!.y).toBeGreaterThanOrEqual(content!.y);
    const hint = await dialog.locator('mat-hint').boundingBox();
    const mission = await dialog.locator('mat-form-field').filter({ has: page.locator('mat-select:not([data-expense-category], [data-expense-vat-rate])') }).boundingBox();
    expect(hint!.y + hint!.height).toBeLessThanOrEqual(mission!.y);
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    await dialog.locator('[data-save-expense]').click();

    await expect(page.locator('[data-expense="2"]')).toContainText('Train');
    await expect(page.locator('[data-expense-total]')).toContainText(en ? '1,320.00' : '1 320,00');
    await expect.poll(() => created).toEqual([{ spentOn: day(1), label: null, category: 'TRAIN', amount: 120, vat: 10.91,
      vatRate: 10, projectId: null, notes: null, receiptId: 9, rebillable: false, distanceKm: null }]);
    await expect(page.locator('[data-expense-month-heading]')).toContainText(en ? '€1,320.00 incl. VAT' : '1 320,00 € TTC');
    await expect(dialog).toHaveCount(0);
    await expect(page.locator('[data-expense="2"] [data-expense-no-receipt]')).toHaveCount(0);
    // Its receipt, shown in the page.
    await page.locator('[data-expense="2"] button[mat-icon-button]').click();
    await page.locator('[data-expense-view-receipt]').click();
    await expect(page.getByRole('dialog').getByRole('heading', { name: 'billet.pdf' })).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('dialog')).toHaveCount(0);
    const pageAudit = await new AxeBuilder({ page }).include('.expenses-page').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
    expect(pageAudit.violations.map(violation => violation.id)).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);

    // The month before has none; nothing after this month.
    await expect(page.getByRole('button', { name: en ? 'Next month' : 'Mois suivant' })).toBeDisabled();
    await page.getByRole('button', { name: en ? 'Previous month' : 'Mois précédent' }).click();
    await expect(page.locator('[data-expense]')).toHaveCount(0);
    await expect(page.locator('.empty')).toContainText(en ? 'No expense report in' : 'Aucune note de frais en');
    await page.getByRole('button', { name: en ? 'Next month' : 'Mois suivant' }).click();
    await expect(page.locator('[data-expense]')).toHaveCount(2);
  });
}

for (const [language, width] of [['fr', 390], ['en', 1280]] as const) {
  test(`writes a mileage allowance by its distance, priced from the kilometre scale for the profile's car (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language, inactivityDays: 14,
      vehicleHorsepower: 5, vehicleElectric: false } }));
    // 4,000 km driven earlier this year with the same car.
    let expenses: Record<string, unknown>[] = [{ id: 1, spentOn: `${year}-01-01`, label: null, category: 'MILEAGE', amount: 2544, vat: 0,
      vatRate: 0, projectId: null, projectRole: null, notes: 'Clients de janvier', receipt: null, rebillable: false, invoiceId: null,
      distanceKm: 4000, vehicleHorsepower: 5, vehicleElectric: false }];
    const created: unknown[] = [];
    await page.route(/\/api\/expenses\/summary\/\d+$/, route => route.fulfill({ json: { year, legalForm: 'SASU', treatment: 'DEDUCTIBLE',
      total: 0, vat: 0, deductible: 0, netCost: 0, reversionRate: 60, months: months(0), byCategory: {}, rebilled: 0 } }));
    await page.route(/\/api\/expenses(\?year=\d+)?$/, route => {
      if (route.request().method() === 'GET') {
        return route.fulfill({ json: expenses });
      }
      const body = route.request().postDataJSON();
      created.push(body);
      const expense = { ...body, id: 2, amount: 993, vat: 0, vatRate: 0, projectRole: null, receipt: null, invoiceId: null,
        vehicleHorsepower: 5, vehicleElectric: false };
      expenses = [expense, ...expenses];
      return route.fulfill({ status: 201, json: expense });
    });

    await page.goto('/expenses');
    await page.locator('[data-new-expense]').click();
    const dialog = page.getByRole('dialog');
    await settleDialog(page);
    await dialog.locator('[data-expense-category]').click();
    await page.getByRole('option', { name: en ? 'Mileage allowances' : 'Indemnités kilométriques', exact: true }).click();
    await expect(page.getByRole('listbox')).toHaveCount(0);
    // The distance instead of the amount and its VAT; no receipt asked.
    await expect(dialog.locator('[data-expense-amount]')).toHaveCount(0);
    await expect(dialog.locator('[data-expense-vat-rate]')).toHaveCount(0);
    await dialog.locator('[data-expense-distance]').fill('2000');
    // Past 5,000 km in the year, the rate falls: 3,537 € for 6,000 km, less the 2,544 € of the first 4,000.
    await expect(dialog.locator('[data-expense-mileage-amount]')).toHaveValue(en ? '993.00' : '993,00');
    await expect(dialog.locator('[data-expense-mileage-car]')).toContainText(en ? 'Kilometre scale, 5 CV' : 'Barème kilométrique, 5 CV');
    await settleDialog(page);
    const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    // The hint stays above the mission field.
    const hint = await dialog.locator('[data-expense-mileage-car]').boundingBox();
    const mission = await dialog.locator('mat-form-field').filter({ has: page.locator('mat-select:not([data-expense-category])') }).boundingBox();
    expect(hint!.y + hint!.height).toBeLessThanOrEqual(mission!.y);
    await dialog.locator('[data-save-expense]').click();

    await expect.poll(() => created).toEqual([expect.objectContaining({ category: 'MILEAGE', amount: null, vat: null, vatRate: null,
      distanceKm: 2000, receiptId: null })]);
    await expect(page.locator('[data-expense="2"] [data-expense-distance-tag]')).toHaveText(en ? '2,000 km' : '2 000 km');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  });
}

test('says to set the car in the profile before a mileage allowance, and opens it there', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');
  await page.goto('/expenses');
  await page.locator('[data-new-expense]').click();
  const dialog = page.getByRole('dialog');
  await settleDialog(page);
  await dialog.locator('[data-expense-category]').click();
  await page.getByRole('option', { name: 'Mileage allowances', exact: true }).click();
  await expect(dialog.locator('[data-expense-no-car]')).toContainText('Set your vehicle and its fiscal horsepower in your profile');
  await dialog.locator('[data-expense-no-car] a').click();
  await expect(page).toHaveURL(/\/profile\?tab=preferences$/);
  await expect(page.locator('[data-profile-vehicle-horsepower]')).toBeVisible();
});

test('prices a motorcycle\'s allowance from its own scale, set in the profile by its band', async ({ page }) => {
  await mockWorkspaceSession(page, 'fr');
  await mockWorkspaceData(page, 'fr');
  let preferences: Record<string, unknown> = { theme: 'light', language: 'fr', inactivityDays: 14, followUpDays: 5, vehicleType: 'CAR',
    vehicleHorsepower: 4, vehicleElectric: false };
  const saved: Record<string, unknown>[] = [];
  await page.route('**/api/users/preferences', route => {
    if (route.request().method() === 'PUT') {
      saved.push(route.request().postDataJSON());
      preferences = { ...preferences, ...route.request().postDataJSON() };
    }
    return route.fulfill({ json: preferences });
  });
  await page.goto('/profile?tab=preferences');
  await page.locator('[data-profile-vehicle-type]').click();
  await page.getByRole('option', { name: 'Moto', exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
  // A car's 4 CV is no motorcycle band: its band is asked.
  await page.locator('mat-form-field').filter({ has: page.locator('[data-profile-vehicle-horsepower]') }).click();
  await expect(page.getByRole('option')).toHaveText(['1 ou 2 CV', '3 à 5 CV', 'Plus de 5 CV']);
  await page.getByRole('option', { name: '3 à 5 CV' }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
  const audit = await new AxeBuilder({ page }).include('[data-profile-vehicle]').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
  expect(audit.violations.map(violation => violation.id)).toEqual([]);
  await page.getByRole('button', { name: 'Sauvegarder' }).filter({ visible: true }).first().click();
  await expect.poll(() => saved).toEqual([expect.objectContaining({ vehicleType: 'MOTORCYCLE', vehicleHorsepower: 5 })]);

  await page.route(/\/api\/expenses\/summary\/\d+$/, route => route.fulfill({ json: { year, legalForm: 'SASU', treatment: 'DEDUCTIBLE',
    total: 0, vat: 0, deductible: 0, netCost: 0, reversionRate: 60, months: months(0), byCategory: {}, rebilled: 0 } }));
  await page.route(/\/api\/expenses(\?year=\d+)?$/, route => route.fulfill({ json: [] }));
  await page.goto('/expenses');
  await page.locator('[data-new-expense]').click();
  const dialog = page.getByRole('dialog');
  await settleDialog(page);
  await dialog.locator('[data-expense-category]').click();
  await page.getByRole('option', { name: 'Indemnités kilométriques', exact: true }).click();
  await dialog.locator('[data-expense-distance]').fill('4000');
  // 4,000 km past 3,000: d × 0.082 + 1,158.
  await expect(dialog.locator('[data-expense-mileage-amount]')).toHaveValue(/^1\s486,00$/);
  await expect(dialog.locator('[data-expense-mileage-car]')).toContainText('Barème kilométrique, moto 3 à 5 CV : au-delà de 3');
});

test('fills a new expense from its receipt as soon as it is added, to check before saving', async ({ page }) => {
  await mockWorkspaceSession(page, 'fr');
  await mockWorkspaceData(page, 'fr');
  const ticket = { id: 9, fileName: 'ticket.jpg', contentType: 'image/jpeg', sizeBytes: 8 };
  await page.route('**/api/expenses/receipts', route => route.fulfill({ status: 201, json: ticket }));
  let answer: () => void = () => undefined;
  const answered = new Promise<void>(resolve => answer = resolve);
  await page.route('**/api/expenses/receipts/9/reading', async route => {
    await answered;
    await route.fulfill({ json: { spentOn: day(1), amount: 84, vat: 7.64, vatRate: 10, merchant: 'SNCF Connect', category: 'TRAIN' } });
  });
  const created: unknown[] = [];
  await page.route(/\/api\/expenses(\?year=\d+)?$/, route => {
    if (route.request().method() === 'GET') {
      return route.fulfill({ json: [] });
    }
    created.push(route.request().postDataJSON());
    return route.fulfill({ status: 201, json: { id: 2, ...route.request().postDataJSON(), projectRole: null, receipt: ticket, invoiceId: null,
      vehicleHorsepower: null, vehicleElectric: false } });
  });
  await page.goto('/expenses');
  await page.locator('[data-new-expense]').click();
  const dialog = page.getByRole('dialog');
  await settleDialog(page);
  await dialog.locator('[data-expense-receipt-input]').setInputFiles({ name: 'ticket.jpg', mimeType: 'image/jpeg', buffer: Buffer.from('jpeg') });
  await expect(dialog.locator('[data-expense-receipt-reading-note]')).toHaveText('Lecture du justificatif…');
  answer();
  await expect(dialog.locator('[data-expense-receipt-read]')).toContainText('Rempli depuis le justificatif : vérifiez avant d\'enregistrer.');
  await expect(dialog.locator('input[type="date"]')).toHaveValue(day(1));
  await expect(dialog.locator('[data-expense-category]')).toContainText('Train');
  await expect(dialog.locator('[data-expense-amount]')).toHaveValue('84');
  await expect(dialog.locator('[data-expense-vat-rate]')).toContainText('10 %');
  await expect(dialog.locator('[data-expense-vat]')).toHaveValue('7.64');
  await expect(dialog.locator('[data-expense-notes]')).toHaveValue('SNCF Connect');
  await settleDialog(page);
  const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
  expect(audit.violations.map(violation => violation.id)).toEqual([]);
  await dialog.locator('[data-save-expense]').click();
  await expect.poll(() => created).toEqual([expect.objectContaining({ spentOn: day(1), category: 'TRAIN', amount: 84, vat: 7.64, vatRate: 10,
    notes: 'SNCF Connect', receiptId: 9 })]);
});

test('offers a mileage allowance its mission\'s round trip and the month\'s days on site', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');
  await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language: 'en', inactivityDays: 14,
    vehicleType: 'CAR', vehicleHorsepower: 5, vehicleElectric: false } }));
  await page.route(/\/api\/projects\/by-freelance\/1$/, route => route.fulfill({ json: [{ id: 42, role: 'Java developer', status: 'WON',
    clientId: 3, clientName: 'Acme', workMode: 'HYBRID', freelanceId: 1 }] }));
  await page.route(/\/api\/commute\/project\/42$/, route => route.fulfill({ json: [
    { projectId: 42, travelMode: 'DRIVING', distanceInMeters: 22800, remote: false, onsiteDaysPerMonth: 10, estimated: false },
    { projectId: 42, travelMode: 'TRANSIT', distanceInMeters: 25000, remote: false, onsiteDaysPerMonth: 10 }] }));
  await page.route(/\/api\/projects\/42\/activity-reports$/, route => route.fulfill({ json: [
    { year, month: month + 1, status: 'VALIDATED', days: [], publicHolidays: [], businessDays: 20, workedDays: 18, onsiteDays: 12,
      remoteDays: 6, absenceDays: 0 }] }));
  await page.goto('/expenses');
  await page.locator('[data-new-expense]').click();
  const dialog = page.getByRole('dialog');
  await settleDialog(page);
  await dialog.locator('[data-expense-category]').click();
  await page.getByRole('option', { name: 'Mileage allowances', exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
  await dialog.locator('mat-form-field').filter({ hasText: 'Mission' }).click();
  await page.getByRole('option', { name: 'Java developer' }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
  await expect(dialog.locator('[data-expense-mission-distance]')).toContainText('Distance from this mission, by road:');
  const monthName = today.toLocaleDateString('en', { month: 'long' });
  await expect(dialog.locator('[data-expense-distance-month]')).toHaveText(`${monthName}: 12 days on site, 552 km`);
  await dialog.locator('[data-expense-distance-month]').click();
  await expect(dialog.locator('[data-expense-distance]')).toHaveValue('552');
  await dialog.locator('[data-expense-distance-trip]').click();
  await expect(dialog.locator('[data-expense-distance]')).toHaveValue('46');
  await expect(dialog.locator('[data-expense-mileage-amount]')).toHaveValue('29.26');
  await settleDialog(page);
  const audit = await new AxeBuilder({ page }).include('mat-dialog-container').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
  expect(audit.violations.map(violation => violation.id)).toEqual([]);
});

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`downloads the month's expense report as a PDF in the page's language (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route(/\/api\/expenses\/summary\/\d+$/, route => route.fulfill({ json: { year, legalForm: 'SASU', treatment: 'DEDUCTIBLE',
      total: 120, vat: 20, deductible: 100, netCost: 60, reversionRate: 60, months: months(120), byCategory: { TRAIN: 120 }, rebilled: 0 } }));
    await page.route(/\/api\/expenses(\?year=\d+)?$/, route => route.fulfill({ json: [{ id: 1, spentOn: day(1), label: null, category: 'TRAIN',
      amount: 120, vat: 20, vatRate: 20, projectId: null, projectRole: null, notes: null,
      receipt: { id: 9, fileName: 'billet.pdf', contentType: 'application/pdf', sizeBytes: 8 }, rebillable: false, invoiceId: null }] }));
    const asked: string[] = [];
    await page.route(/\/api\/expenses\/report\/\d+\/\d+/, route => {
      asked.push(route.request().url());
      return route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.4' });
    });

    await page.goto('/expenses');
    const button = page.locator('[data-expense-report]');
    await expect(button).toHaveText(en ? /Expense report \(PDF\)/ : /Note de frais \(PDF\)/);
    const audit = await new AxeBuilder({ page }).include('.month-heading-row').analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    const download = page.waitForEvent('download');
    await button.click();
    const label = `${year}-${String(month + 1).padStart(2, '0')}`;
    expect((await download).suggestedFilename()).toBe(`${en ? 'expense-report' : 'note-de-frais'}-${label}.pdf`);
    expect(asked).toHaveLength(1);
    expect(asked[0]).toContain(`/expenses/report/${year}/${month + 1}?language=${en ? 'EN' : 'FR'}`);
  });
}

test('downloads one mission\'s expense report, picked from the missions the month\'s expenses went to', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');
  await page.route(/\/api\/expenses\/summary\/\d+$/, route => route.fulfill({ json: { year, legalForm: 'SASU', treatment: 'DEDUCTIBLE',
    total: 120, vat: 20, deductible: 100, netCost: 60, reversionRate: 60, months: months(120), byCategory: { TRAIN: 120 }, rebilled: 0 } }));
  await page.route(/\/api\/expenses(\?year=\d+)?$/, route => route.fulfill({ json: [{ id: 1, spentOn: day(1), label: null, category: 'TRAIN',
    amount: 120, vat: 20, vatRate: 20, projectId: 42, projectRole: 'Java developer', notes: null, receipt: null, rebillable: true, invoiceId: null }] }));
  const asked: string[] = [];
  await page.route(/\/api\/expenses\/report\/\d+\/\d+/, route => {
    asked.push(route.request().url());
    return route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.4' });
  });

  await page.goto('/expenses');
  await page.locator('[data-expense-report]').click();
  await expect(page.locator('[data-expense-report-all]')).toHaveText('All the month\'s expenses');
  const download = page.waitForEvent('download');
  await page.locator('[data-expense-report-mission="42"]').click();
  const label = `${year}-${String(month + 1).padStart(2, '0')}`;
  expect((await download).suggestedFilename()).toBe(`expense-report-${label}-java-developer.pdf`);
  expect(asked).toHaveLength(1);
  expect(asked[0]).toContain('language=EN&projectId=42');
});
