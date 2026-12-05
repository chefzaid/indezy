import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { mockWorkspaceSession, darkThemeChosen } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { wcagViolations } from './helpers/axe';
import { settleDialog } from './helpers/dialog';

interface Day { date: string; type: string; halfDay: boolean; period?: string }

const holidays = [{ date: '2026-11-01', holiday: 'ALL_SAINTS' }, { date: '2026-11-11', holiday: 'ARMISTICE' }];

/** The month's report as the API answers it, totals computed from the days. */
function report(status: string, days: Day[], extra: Record<string, unknown> = {}): Record<string, unknown> {
  const sum = (filter: (day: Day) => boolean): number =>
    days.filter(filter).reduce((total, day) => total + (day.halfDay ? 0.5 : 1), 0);
  const worked = sum(day => day.type !== 'ABSENCE');
  return {
    id: days.length ? 7 : undefined, projectId: 42, year: 2026, month: 11, status, days, publicHolidays: holidays,
    businessDays: 20, workedDays: worked, onsiteDays: sum(day => day.type === 'ONSITE'),
    remoteDays: sum(day => day.type === 'REMOTE'), absenceDays: sum(day => day.type === 'ABSENCE'),
    dailyRate: 600, amount: worked * 600, missionStart: '2026-11-01', missionEnd: '2026-11-30', ...extra
  };
}

const texts = {
  en: {
    fill: 'Fill business days', remote: 'Remote', halfDay: 'Half day', submit: 'Send for approval', worked: 'Days worked',
    awaiting: 'Awaiting approval', copy: 'Copy link', thirteenth: /November 13, 2026/, page: 'Activity report approval',
    name: 'Your full name', reject: 'Request corrections', reasonRequired: 'Say which corrections to make',
    approve: 'Approve the report', approved: 'Activity report approved', invalid: 'Invalid or expired link', send: 'Send',
    emailed: 'Emailed to Paul Durand with the PDF', approval: 'Approval: Paul Durand',
    correctionsAsked: 'Say which corrections to make, then sign with your name.'
  },
  fr: {
    fill: 'Remplir les jours ouvrés', remote: 'Télétravail', halfDay: 'Demi-journée', submit: 'Envoyer pour validation',
    worked: 'Jours travaillés', awaiting: 'En attente de validation', copy: 'Copier le lien', thirteenth: /13 novembre 2026/,
    page: 'Validation du compte rendu d\'activité', name: 'Votre nom et prénom',
    reject: 'Demander des corrections', reasonRequired: 'Indiquez les corrections à apporter', approve: 'Valider le compte rendu',
    approved: 'Compte rendu validé', invalid: 'Lien invalide ou expiré', send: 'Envoyer',
    emailed: 'Envoyé par e-mail à Paul Durand, avec le PDF', approval: 'Validation : Paul Durand',
    correctionsAsked: 'Indiquez les corrections à apporter, puis signez de votre nom.'
  }
};

async function mockMission(page: Page, language: string): Promise<{ saved: () => Day[]; submitted: () => unknown }> {
  let savedDays: Day[] = [];
  let submitted: unknown;
  let status = 'DRAFT';
  await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language } }));
  await page.route('**/api/users/profile', route => route.fulfill({ json: { id: 1, skills: [] } }));
  await page.route('**/api/contacts/by-client/5', route => route.fulfill({ json: [
    { id: 8, firstName: 'Paul', lastName: 'Durand', email: 'paul@capgemini.example', clientId: 5, clientName: 'Capgemini' }] }));
  await page.route('**/api/contacts/by-client/3', route => route.fulfill({ json: [
    { id: 9, firstName: 'Léa', lastName: 'Martin', clientId: 3, clientName: 'Société Générale' }] }));
  await page.route('**/api/projects/42', route => route.fulfill({ json: {
    id: 42, role: 'Java developer', status: 'WON', clientId: 3, clientName: 'Société Générale', middlemanId: 5, middlemanName: 'Capgemini',
    dailyRate: 600, workMode: 'HYBRID', startDate: '2026-11-01', durationInMonths: 1
  } }));
  await page.route('**/api/projects/42/notes', route => route.fulfill({ json: [] }));
  await page.route('**/api/interview-steps/**', route => route.fulfill({ json: [] }));
  await page.route('**/api/projects/42/purchase-orders', route => route.fulfill({ json: [] }));
  await page.route('**/api/projects/42/activity-reports', route =>
    route.fulfill({ json: savedDays.length ? [report(status, savedDays)] : [] }));
  await page.route('**/api/projects/42/activity-reports/2026/11', async route => {
    if (route.request().method() === 'PUT') {
      savedDays = route.request().postDataJSON().days;
    }
    await route.fulfill({ json: report(status, savedDays) });
  });
  await page.route('**/api/projects/42/activity-reports/2026/11/submit', route => {
    status = 'SUBMITTED';
    submitted = route.request().postDataJSON();
    return route.fulfill({ json: {
      token: 'e2e-link-token', expiresAt: '2026-12-31T10:00:00Z', emailedTo: 'Paul Durand',
      report: report(status, savedDays, { validatorContactId: 8, validatorContactName: 'Paul Durand' })
    } });
  });
  return { saved: () => savedDays, submitted: () => submitted };
}

for (const language of ['en', 'fr'] as const) {
  test(`records, submits and approves a monthly activity report (${language})`, async ({ page, context, browser }) => {
    test.setTimeout(90_000);
    const t = texts[language];
    if (language === 'fr') { await page.setViewportSize({ width: 390, height: 844 }); }
    await mockWorkspaceSession(page, language);
    await context.grantPermissions(['clipboard-read', 'clipboard-write']);
    const mission = await mockMission(page, language);

    await page.goto('/projects/42');
    const card = page.locator('app-activity-report-card');
    await expect(card.getByRole('heading', { name: language === 'en' ? 'November 2026' : 'Novembre 2026' })).toBeVisible();
    await card.getByRole('button', { name: t.fill }).click();
    // The filled days say nothing of where; the 13th is picked remote, then tapped again to make it half a day.
    expect(mission.saved()).toHaveLength(0);
    await card.locator('[data-brush-kind="worked"]').click();
    await page.getByRole('menuitemradio', { name: t.remote }).click();
    await card.getByRole('button', { name: t.thirteenth }).click();
    await card.getByRole('button', { name: t.thirteenth }).click();
    // Its afternoon, a half day of absence.
    await card.locator('[data-brush-kind="absence"]').click();
    await page.getByRole('menuitemradio', { name: t.halfDay }).click();
    await card.getByRole('button', { name: t.thirteenth }).click();
    await expect(card.locator('[data-date="2026-11-13"]')).toHaveAttribute('data-type', 'SPLIT');
    await expect(card.locator('[data-total="worked"]')).toHaveText(language === 'en' ? '19.5' : '19,5');
    await card.screenshot({ path: test.info().outputPath(`activity-report-${language}.png`) });

    // The first month sent asks who validates: the ESN's contact with an email, the client's one without disabled.
    await card.getByRole('button', { name: t.submit }).click();
    const chooser = page.getByRole('dialog');
    await settleDialog(page);
    await expect(chooser.locator('[data-validator-contact="9"] input')).toBeDisabled();
    expect(await wcagViolations(page), 'validator dialog').toEqual([]);
    await chooser.getByRole('button', { name: t.send, exact: true }).click();
    await expect(card.locator('[data-report-status]')).toHaveText(t.awaiting);
    await expect.poll(() => mission.submitted()).toEqual({ validatorContactId: 8 });
    await expect(card.locator('[data-emailed-to]')).toContainText(t.emailed);
    await expect(card.locator('[data-validator]')).toContainText(t.approval);
    expect(mission.saved()).toHaveLength(21);
    expect(mission.saved().filter(day => day.date === '2026-11-13')).toEqual([
      { date: '2026-11-13', type: 'REMOTE', halfDay: true, period: 'MORNING' },
      { date: '2026-11-13', type: 'ABSENCE', halfDay: true, period: 'AFTERNOON' }
    ]);
    expect(mission.saved().some(day => day.date === '2026-11-11')).toBe(false);
    expect(mission.saved().find(day => day.date === '2026-11-12')).toEqual({ date: '2026-11-12', type: 'WORKED', halfDay: false });
    await card.getByRole('button', { name: t.copy }).click();
    const link = await page.evaluate(() => navigator.clipboard.readText());
    expect(link).toBe('http://127.0.0.1:4200/activity-report#e2e-link-token');
    await expect(card.locator('[data-validation-link]')).toHaveValue(link);
    // Emailed to the ESN's contact, the link in the message.
    await card.locator('[data-email-validation-link]').click();
    const email = page.getByRole('dialog');
    await expect(email.locator('[data-client-email-body]')).toHaveValue(new RegExp(`^${language === 'en' ? 'Hello Paul' : 'Bonjour Paul'},[\\s\\S]*e2e-link-token`));
    await page.keyboard.press('Escape');
    await expect(email).toHaveCount(0);

    // The ESN opens the link in a browser without an Indezy session.
    const validatorContext = await browser.newContext(language === 'fr' ? { viewport: { width: 390, height: 844 } } : {});
    const validator = await validatorContext.newPage();
    await validator.addInitScript(lang => localStorage.setItem('indezy-lang', lang), language);
    let decision: Record<string, unknown> | undefined;
    await validator.route('**/api/public/activity-reports', route => {
      expect(route.request().headers()['x-report-token']).toBe('e2e-link-token');
      expect(route.request().url()).not.toContain('e2e-link-token');
      return route.fulfill({ json: {
        consultantName: 'Workspace Test', clientName: 'Société Générale', middlemanName: 'Capgemini',
        missionRole: 'Java developer', showsLocation: true, report: report('SUBMITTED', mission.saved(), { id: undefined })
      } });
    });
    await validator.route('**/api/public/activity-reports/decision', route => {
      decision = route.request().postDataJSON();
      return route.fulfill({ json: {
        consultantName: 'Workspace Test', clientName: 'Société Générale', missionRole: 'Java developer', showsLocation: true,
        report: report('VALIDATED', mission.saved(), { validatorName: 'Jean Dupont', decidedAt: '2026-12-01T09:42:00Z' })
      } });
    });
    // Opened from the email's Request corrections link: the page starts at the corrections to describe.
    await validator.goto(link.replace('#', '?decision=corrections#'));
    await expect(validator.getByRole('heading', { name: t.page })).toBeVisible();
    await expect(validator.locator('[data-corrections-asked]')).toHaveText(t.correctionsAsked);
    await expect(validator.locator('textarea')).toBeFocused();
    await expect(validator.locator('[data-total="worked"]')).toHaveText(language === 'en' ? '19.5' : '19,5');
    await expect(validator.locator('app-activity-calendar button')).toHaveCount(0);
    // The page a client opens: read and decided by anyone, so audited too.
    expect(await wcagViolations(validator), 'validation page').toEqual([]);

    await validator.getByLabel(t.name).fill('Jean Dupont');
    await validator.getByRole('button', { name: t.reject }).click();
    await expect(validator.locator('mat-error', { hasText: t.reasonRequired })).toBeVisible();
    expect(decision).toBeUndefined();
    await validator.getByRole('button', { name: t.approve }).click();
    await expect(validator.getByRole('heading', { name: t.approved })).toBeVisible();
    expect(await wcagViolations(validator), 'approved').toEqual([]);
    await expect.poll(() => decision).toEqual({ approved: true, validatorName: 'Jean Dupont' });
    await validator.screenshot({ path: test.info().outputPath(`activity-report-approved-${language}.png`), fullPage: true });
    await validatorContext.close();
  });
}

for (const viewport of [{ width: 1280, height: 900 }, { width: 390, height: 844 }]) {
  test(`keeps the activity report card at one height from month to month (${viewport.width}px)`, async ({ page }) => {
    await page.setViewportSize(viewport);
    await page.clock.setFixedTime(new Date('2026-12-15T10:00:00'));
    await mockWorkspaceSession(page, 'fr');
    await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme: 'light', language: 'fr' } }));
    await page.route('**/api/users/profile', route => route.fulfill({ json: { id: 1, skills: [] } }));
    await page.route('**/api/projects/42', route => route.fulfill({ json: {
      id: 42, role: 'Java developer', status: 'WON', clientId: 3, clientName: 'Société Générale', middlemanId: 5,
      middlemanName: 'Capgemini', dailyRate: 600, workMode: 'HYBRID', startDate: '2026-09-01', durationInMonths: 6
    } }));
    await page.route('**/api/projects/42/notes', route => route.fulfill({ json: [] }));
    await page.route('**/api/interview-steps/**', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/42/purchase-orders', route => route.fulfill({ json: [] }));
    const days = (month: number): Day[] =>
      [2, 3, 4].map(day => ({ date: `2026-${String(month).padStart(2, '0')}-0${day}`, type: 'WORKED', halfDay: false }));
    const decided = { validatorName: 'Jean-Marc Dupont', decidedAt: '2026-11-03T10:00:00Z' };
    const mission = { missionStart: '2026-09-01', missionEnd: '2027-02-28', validatorContactId: 8, validatorContactName: 'Jean-Marc Dupont' };
    const months: Record<string, ReturnType<typeof report>> = {
      '2026/9': report('VALIDATED', days(9), { id: 9, ...mission, month: 9, ...decided,
        decisionComment: 'Merci, conforme au bon de commande. Le pont du 10 est bien noté côté client.' }),
      '2026/10': report('REJECTED', days(10), { id: 10, ...mission, month: 10, ...decided, comment: 'Formation le 4',
        decisionComment: 'Le 3 était férié côté client : merci de le retirer et de renvoyer le compte rendu avant le 25.' }),
      '2026/11': report('SUBMITTED', days(11), { id: 11, ...mission, linkExpiresAt: '2026-12-01T10:00:00Z' }),
      '2026/12': report('DRAFT', [], { id: 12, ...mission, month: 12 }),
      '2027/2': report('DRAFT', [], { id: 14, ...mission, year: 2027, month: 2 })
    };
    await page.route('**/api/projects/42/activity-reports', route => route.fulfill({ json: Object.values(months) }));
    await page.route(/\/api\/projects\/42\/activity-reports\/\d+\/\d+$/, route => {
      const [year, month] = new URL(route.request().url()).pathname.split('/').slice(-2);
      return route.fulfill({ json: months[`${year}/${month}`] ?? report('DRAFT', [], { ...mission, year: Number(year), month: Number(month) }) });
    });
    await page.route('**/api/projects/42/activity-reports/2026/12/submit', route => route.fulfill({ json: {
      token: 'e2e-link-token', expiresAt: '2026-12-31T10:00:00Z', report: { ...months['2026/12'], status: 'SUBMITTED' }
    } }));

    await page.goto('/projects/42');
    const card = page.locator('app-activity-report-card mat-card');
    const heading = page.locator('app-activity-report-card .month-label');
    await expect(heading).toHaveText('Décembre 2026');
    const heights: Record<string, number> = {};
    const measure = async (name: string): Promise<void> => {
      await expect(card.locator('mat-progress-bar')).toHaveCount(0);
      heights[name] = Math.round((await card.boundingBox())!.height);
    };
    await measure('draft');
    for (const [month, name] of [['Novembre 2026', 'submitted'], ['Octobre 2026', 'rejected'], ['Septembre 2026', 'validated']]) {
      await card.getByRole('button', { name: 'Mois précédent' }).click();
      await expect(heading).toHaveText(month);
      await measure(name);
    }
    await page.locator('app-activity-report-card .saved-month', { hasText: 'Février 2027' }).click();
    await expect(heading).toHaveText('Février 2027');
    await measure('four weeks');
    await page.locator('app-activity-report-card .saved-month', { hasText: 'Décembre 2026' }).click();
    await expect(heading).toHaveText('Décembre 2026');
    await card.getByRole('button', { name: 'Remplir les jours ouvrés' }).click();
    await card.getByRole('button', { name: 'Envoyer pour validation' }).click();
    await expect(card.locator('[data-validation-link]')).toBeVisible();
    await measure('link shown');

    expect(new Set(Object.values(heights)).size, JSON.stringify(heights)).toBe(1);
  });
}

test('explains an expired validation link and switches its language', async ({ page }) => {
  await darkThemeChosen(page);
  await page.addInitScript(() => {
    if (!sessionStorage.getItem('seeded')) {
      localStorage.setItem('indezy-lang', 'fr');
      sessionStorage.setItem('seeded', 'yes');
    }
  });
  await page.route('**/api/public/activity-reports', route => route.fulfill({ status: 404, json: {} }));
  await page.goto('/activity-report#expired-token');
  await expect(page.getByRole('heading', { name: texts.fr.invalid })).toBeVisible();
  expect(await wcagViolations(page), 'expired validation link').toEqual([]);
  await page.getByRole('button', { name: 'English' }).click();
  await expect(page.getByRole('heading', { name: texts.en.invalid })).toBeVisible();
  await expect(page).toHaveURL(/#expired-token$/);
});

test('saves an ESN activity report template from the client form', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await page.route('**/api/users/preferences', route => route.fulfill({ json: {} }));
  let created: Record<string, unknown> | undefined;
  await page.route('**/api/clients', route => {
    created = route.request().postDataJSON();
    return route.fulfill({ status: 201, json: { id: 9, ...created } });
  });
  await page.route('**/api/clients/9', route => route.fulfill({ json: { id: 9, companyName: 'Capgemini', city: 'Paris', isFinal: false } }));
  await page.route('**/api/projects/by-freelance/1', route => route.fulfill({ json: [] }));
  await page.route('**/api/contacts/by-client/9', route => route.fulfill({ json: [] }));
  // The ESN's figures across members, read on its page: none back it yet.
  await page.route('**/api/clients/9/scorecard/members', route => route.fulfill({ json: { company: 'Capgemini', freelancers: 0,
    threshold: 5, offerRate: null, processDays: null, marginLow: null, marginHigh: null, answerDays: null, paymentDays: null, sharing: true } }));

  await page.goto('/clients/new?type=esn');
  await page.getByLabel('Company name').fill('Capgemini');
  await page.getByLabel('City').fill('Paris');
  const template = page.locator('[data-activity-report-template]');
  await template.getByLabel('Document title').fill('Monthly timesheet');
  await template.getByRole('combobox', { name: 'Layout' }).click();
  await page.getByRole('option', { name: 'Month grid (landscape)' }).click();
  await template.getByRole('combobox', { name: 'PDF language' }).click();
  await page.getByRole('option', { name: 'English' }).click();
  await template.getByRole('switch', { name: 'Split on site and remote' }).click();
  await template.getByLabel('Footer note').fill('Return before the 25th');
  await page.getByRole('button', { name: 'Create' }).click();

  await expect(page).toHaveURL(/\/clients\/9$/);
  await expect.poll(() => created).toEqual(expect.objectContaining({
    companyName: 'Capgemini', isFinal: false, activityReportTitle: 'Monthly timesheet', activityReportLayout: 'CALENDAR_GRID',
    activityReportLanguage: 'EN', activityReportShowsLocation: false, activityReportFooter: 'Return before the 25th'
  }));
});

test('downloads the year\'s professional kilometres for the accountant', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');
  const year = new Date().getFullYear();
  let asked = '';
  await page.route(`**/api/commute/kilometres/1/${year}?*`, route => {
    asked = new URL(route.request().url()).search;
    return route.fulfill({ body: 'Month;Client;Mission;Days on site;Round trip (km);Kilometres\r\nTotal;;;;;0\r\n', contentType: 'text/csv' });
  });
  await page.goto('/activity-reports');
  await page.waitForLoadState('networkidle');
  expect(await wcagViolations(page), 'activity reports').toEqual([]);
  await page.locator('[data-export-kilometres]').click();
  const download = page.waitForEvent('download');
  await page.locator(`[data-kilometres-year="${year}"]`).click();
  expect((await download).suggestedFilename()).toBe(`kilometres-${year}.csv`);
  expect(asked).toBe('?language=EN');
});
