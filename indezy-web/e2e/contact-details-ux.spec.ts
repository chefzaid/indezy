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
  await page.locator('tr.clickable-row').first().click();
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
