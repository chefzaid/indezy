import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test('shows job title in columns, keeps long contact values inside boxes, and returns to the company page on Back', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');

  const longEmail = 'jean-baptiste.de.la.rochefoucauld.very.long.email@international-consulting-services-europe.example.com';
  let currentContact = {
    id: 2,
    firstName: 'Alice',
    lastName: 'Martin',
    jobTitle: 'VP of Platform Engineering',
    email: longEmail,
    phone: '+33 6 12 34 56 78',
    clientId: 3,
    clientName: 'Acme',
    notes: 'https://very-long-unbroken-reference-url.example.com/departments/engineering/platform/architecture/2026/details'
  };

  await page.route('**/api/contacts/by-freelance/1', route => route.fulfill({ json: [currentContact] }));
  await page.route('**/api/contacts/by-client/3', route => route.fulfill({ json: [currentContact] }));
  await page.route('**/api/contacts/2', route => {
    if (route.request().method() === 'PUT') {
      currentContact = { ...currentContact, ...route.request().postDataJSON() };
      return route.fulfill({ json: currentContact });
    }
    return route.fulfill({ json: currentContact });
  });

  // 1. Job title appears in the Contacts list column.
  await page.goto('/contacts');
  await expect(page.locator('td.mat-column-jobTitle')).toContainText('VP of Platform Engineering');

  // 2. Open the company's Contacts tab: job title appears in the company contacts column too.
  await page.goto('/clients/3?tab=contacts');
  await expect(page.locator('td.mat-column-jobTitle')).toContainText('VP of Platform Engineering');

  // 3. Open the contact from the company page.
  await page.locator('tr.clickable-row .row-link').first().click();
  await expect(page).toHaveURL(/\/contacts\/2$/);
  await expect(page.locator('.contact-detail-container')).toContainText('VP of Platform Engineering');

  // 4. Verify no box overflows horizontally on desktop and phone widths.
  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 900 });
    const overflow = await page.evaluate(() => {
      const pageOverflow = document.documentElement.scrollWidth - window.innerWidth;
      const cards = Array.from(document.querySelectorAll('.info-card')) as HTMLElement[];
      const cardOverflows = cards.map(card => ({
        text: card.innerText.slice(0, 40),
        delta: Math.ceil(card.scrollWidth - card.clientWidth)
      })).filter(item => item.delta > 1);
      const emailLink = document.querySelector('a[href^="mailto:"]') as HTMLElement | null;
      const emailCard = emailLink?.closest('.info-card') as HTMLElement | null;
      const emailOverflow = emailLink && emailCard
        ? Math.ceil(emailLink.getBoundingClientRect().right - emailCard.getBoundingClientRect().right)
        : 0;
      return { pageOverflow, cardOverflows, emailOverflow };
    });
    expect(overflow.pageOverflow, `page overflow at ${width}px`).toBeLessThanOrEqual(0);
    expect(overflow.cardOverflows, `card overflow at ${width}px`).toEqual([]);
    expect(overflow.emailOverflow, `email link overflow at ${width}px`).toBeLessThanOrEqual(0);
  }

  // 5. Edit the contact's optional job title, save, and verify Back still returns to the company page (not the edit form or /contacts).
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.getByRole('button', { name: 'Edit', exact: true }).click();
  await expect(page).toHaveURL(/\/contacts\/2\/edit$/);
  const jobTitleInput = page.locator('input[formControlName="jobTitle"]');
  await expect(jobTitleInput).toHaveValue('VP of Platform Engineering');
  await jobTitleInput.fill('Chief Technology Officer');
  await page.locator('button[type="submit"]').click();
  await expect(page).toHaveURL(/\/contacts\/2$/);
  await expect(page.locator('.contact-detail-container')).toContainText('Chief Technology Officer');

  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await expect(page).toHaveURL(/\/clients\/3\?tab=contacts$/);
});

test('preserves Back navigation across companies and projects, preselects company on new project, shows SIREN/VAT, and prevents card overflow', async ({ page }) => {
  test.setTimeout(60_000);
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');

  const longDomain = 'very-long-enterprise-subdivision-portal.international-technology-consulting-group.example.com';
  const acme = {
    id: 3, companyName: 'Acme', city: 'Lyon', isFinal: true, totalProjects: 2,
    domain: longDomain, siren: '552100554', vatNumber: 'FR40552100554',
    notes: 'https://very-long-unbroken-company-reference-url.example.com/contracts/framework/2026/master-services-agreement'
  };
  const esn = { id: 9, companyName: 'Capgemini', city: 'Paris', isFinal: false, totalProjects: 1 };
  let mission = {
    id: 42, role: 'Principal_Platform_Architect_With_A_Very_Long_Unbroken_Role_Title', status: 'INTERVIEW',
    clientId: 3, clientName: 'Acme', middlemanId: 9, middlemanName: 'Capgemini',
    dailyRate: 650, workMode: 'HYBRID', startDate: '2026-11-02', durationInMonths: 6,
    techStack: 'Java,SpringBoot,Kubernetes,OpenTelemetry,DistributedSystemsArchitectureWithoutSpaces',
    totalSteps: 1, completedSteps: 0, freelanceId: 1
  };

  await page.route('**/api/clients/by-freelance/1', route => route.fulfill({ json: [acme, esn] }));
  await page.route('**/api/clients/3', route => route.fulfill({ json: acme }));
  await page.route('**/api/clients/9', route => route.fulfill({ json: esn }));
  await page.route('**/api/projects/by-freelance/1', route => route.fulfill({ json: [mission] }));
  await page.route('**/api/projects/by-client/3', route => route.fulfill({ json: [mission] }));
  await page.route('**/api/projects/42', route => {
    if (route.request().method() === 'PUT') {
      mission = { ...mission, ...route.request().postDataJSON() };
      return route.fulfill({ json: mission });
    }
    return route.fulfill({ json: mission });
  });

  // 1. Company details shows SIREN and VAT, and long website/notes stay inside cards on desktop & phone.
  await page.goto('/clients/3');
  await expect(page.locator('[data-client-siren]')).toContainText('552100554');
  await expect(page.locator('[data-client-vat]')).toContainText('FR40552100554');

  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 900 });
    for (const path of ['/clients/3', '/projects/42', '/projects', '/dashboard']) {
      await page.goto(path);
      await expect(page.locator('main')).toBeVisible();
      await page.waitForTimeout(300);
      const overflow = await page.evaluate(() => {
        const pageOverflow = document.documentElement.scrollWidth - window.innerWidth;
        const cards = Array.from(document.querySelectorAll('.info-card, .project-card, .insight-card, .reminder-card')) as HTMLElement[];
        const cardOverflows = cards
          .filter(card => card.offsetWidth > 0)
          .map(card => {
            const offenders = Array.from(card.querySelectorAll('*'))
              .filter(el => el.scrollWidth > el.clientWidth + 1)
              .map(el => `${el.tagName}.${el.className}:${el.scrollWidth}/${el.clientWidth}`);
            return { text: card.innerText.slice(0, 40), delta: Math.ceil(card.scrollWidth - card.clientWidth), offenders };
          })
          .filter(item => item.delta > 1);
        return { pageOverflow, cardOverflows };
      });
      expect(overflow.pageOverflow, `page overflow on ${path} at ${width}px`).toBeLessThanOrEqual(0);
      expect(overflow.cardOverflows, `card overflow on ${path} at ${width}px`).toEqual([]);
    }
  }

  // 2. From Company's Projects tab -> open Project -> Edit -> Cancel -> Back returns to Company's Projects tab.
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/clients/3?tab=projects');
  await page.locator('tr.clickable-row').first().click();
  await expect(page).toHaveURL(/\/projects\/42$/);

  // Middleman link opens the ESN company page, and Back returns to the Project.
  await page.locator('.header-subtitle a', { hasText: 'Capgemini' }).click();
  await expect(page).toHaveURL(/\/clients\/9$/);
  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await expect(page).toHaveURL(/\/projects\/42$/);

  // Edit Project -> Cancel -> Back still returns to /clients/3?tab=projects (not the edit form or /projects).
  await page.locator('.header-card').getByRole('button', { name: 'Edit', exact: true }).click();
  await expect(page).toHaveURL(/\/projects\/42\/edit$/);
  await page.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(page).toHaveURL(/\/projects\/42$/);
  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await expect(page).toHaveURL(/\/clients\/3\?tab=projects$/);

  // 3. New project from Company page preselects the company, and Cancel returns to the Company page.
  await page.getByRole('button', { name: /New/i }).click();
  await expect(page).toHaveURL(/\/projects\/new\?clientId=3$/);
  await page.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(page).toHaveURL(/\/clients\/3\?tab=projects$/);
});
